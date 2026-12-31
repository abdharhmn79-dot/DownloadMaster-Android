package com.downloadmaster.core.engine

import com.downloadmaster.core.common.AppSettings
import com.downloadmaster.core.common.Download
import com.downloadmaster.core.common.DownloadController
import com.downloadmaster.core.common.DownloadPriority
import com.downloadmaster.core.common.DownloadStatus
import com.downloadmaster.core.common.EngineStore
import com.downloadmaster.core.common.LinkResolver
import com.downloadmaster.core.common.LiveStats
import com.downloadmaster.core.common.MediaAnalyzer
import com.downloadmaster.core.common.WebTextFetcher
import com.downloadmaster.core.engine.media.StreamResolver
import com.downloadmaster.core.common.Segment
import com.downloadmaster.core.security.UrlCheck
import com.downloadmaster.core.security.UrlRejection
import com.downloadmaster.core.security.UrlValidator
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient

/**
 * Owns the queue. Commands and scheduling are serialized by one mutex; a running
 * task never takes it, so a command can safely wait for a task to stop.
 */
class DownloadEngine(
    private val store: EngineStore,
    client: OkHttpClient,
    workDirectory: File,
    private val publisher: FilePublisher,
    private val network: NetworkMonitor,
    private val settings: Flow<AppSettings>,
    private val scope: CoroutineScope,
    config: EngineConfig = EngineConfig(),
    muxer: TrackMuxer? = null,
    links: LinkResolver? = null,
) : DownloadController {
    private val parts = PartFiles(workDirectory)
    private val liveState = MutableStateFlow<Map<Long, LiveStats>>(emptyMap())
    override val live = liveState.asStateFlow()
    private val http = EngineHttp(client, config)
    private val resolver = StreamResolver(http)

    /** Lists the qualities behind a media link, using the same networking as downloads. */
    val analyzer: MediaAnalyzer get() = resolver
    val textFetcher: WebTextFetcher get() = resolver
    private val runner = TaskRunner(
        store, http, parts, publisher, network, liveState, config,
        StreamRunner(store, http, resolver, parts, publisher, muxer, liveState, config),
        links,
    )

    private val mutex = Mutex()
    private val running = mutableMapOf<Long, Job>()
    private val finished = MutableStateFlow(0)
    private var scheduler: Job? = null
    private var current = AppSettings()

    val downloads: Flow<List<Download>> get() = store.observeDownloads()

    /** True while something is queued or transferring. */
    val hasWork: Flow<Boolean>
        get() = store.observeDownloads().map { list -> list.any { it.status.isRunnable } }.distinctUntilChanged()

    override suspend fun segments(id: Long): List<Segment> = store.segments(id)

    /** Safe to call repeatedly. Recovers tasks interrupted by a crash or reboot. */
    @Synchronized
    fun start() {
        if (scheduler != null) return
        scheduler = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            mutex.withLock { recover() }
            val queue = store.observeDownloads()
                .map { list -> list.map { Triple(it.id, it.status, it.priority) } }
                .distinctUntilChanged()
            combine(queue, settings.distinctUntilChanged(), network.state, finished) { _, value, _, _ -> value }
                .collect { value ->
                    mutex.withLock {
                        current = value
                        dispatch()
                    }
                }
        }
    }

    suspend fun awaitIdle() {
        store.observeDownloads().first { list -> list.none { it.status.isPending } }
    }

    private suspend fun recover() {
        val all = store.observeDownloads().first()
        all.filter { it.status.isActive }.forEach { store.setStatus(it.id, DownloadStatus.QUEUED) }
        parts.removeOrphans(all.mapTo(mutableSetOf()) { it.id })
    }

    private suspend fun dispatch() {
        running.values.removeAll { it.isCompleted }
        val state = network.state.value
        val all = store.observeDownloads().first()
        if (!state.connected || (current.wifiOnly && !state.unmetered)) {
            running.keys.toList().forEach { stop(it) }
            all.filter { it.status.isRunnable }.forEach {
                if (store.find(it.id)?.status?.isRunnable == true) {
                    store.setStatus(it.id, DownloadStatus.WAITING_NETWORK)
                }
            }
            return
        }
        all.filter { it.status == DownloadStatus.WAITING_NETWORK }
            .forEach { store.setStatus(it.id, DownloadStatus.QUEUED) }

        store.observeDownloads().first()
            .filter { it.status == DownloadStatus.QUEUED && it.id !in running }
            .sortedWith(compareByDescending<Download> { it.priority }.thenBy { it.createdAt }.thenBy { it.id })
            .take((current.maxConcurrent - running.size).coerceAtLeast(0))
            .forEach { download ->
                val connections = current.defaultConnections
                val job = scope.launch(ioDispatcher) { runner.run(download.id, connections) }
                running[download.id] = job
                job.invokeOnCompletion { finished.update { it + 1 } }
            }
    }

    private suspend fun stop(id: Long) {
        running.remove(id)?.cancelAndJoin()
    }

    private suspend fun pauseLocked(id: Long) {
        stop(id)
        if (store.find(id)?.status?.isPending == true) store.setStatus(id, DownloadStatus.PAUSED)
    }

    override suspend fun pause(id: Long) = mutex.withLock { pauseLocked(id) }

    override suspend fun resume(id: Long) = mutex.withLock {
        if (store.find(id)?.status == DownloadStatus.PAUSED) store.setStatus(id, DownloadStatus.QUEUED)
    }

    override suspend fun cancel(id: Long) = mutex.withLock {
        stop(id)
        val task = store.find(id)
        if (task != null && task.status != DownloadStatus.COMPLETED) {
            parts.clear(id)
            store.replaceSegments(id, emptyList())
            store.saveProgress(id, 0, emptyList())
            store.setStatus(id, DownloadStatus.CANCELLED)
        }
    }

    override suspend fun retry(id: Long) = mutex.withLock {
        val status = store.find(id)?.status
        if (status == DownloadStatus.FAILED || status == DownloadStatus.CANCELLED) {
            store.setStatus(id, DownloadStatus.QUEUED)
        }
    }

    override suspend fun delete(id: Long, deleteFile: Boolean) = mutex.withLock {
        stop(id)
        val task = store.find(id)
        parts.clear(id)
        if (deleteFile) task?.finalPath?.let { publisher.delete(it) }
        store.remove(id)
    }

    override suspend fun setPriority(id: Long, priority: DownloadPriority) =
        mutex.withLock { store.setPriority(id, priority) }

    override suspend fun pauseAll() = mutex.withLock {
        store.observeDownloads().first().filter { it.status.isPending }.forEach { pauseLocked(it.id) }
    }

    override suspend fun resumeAll() = mutex.withLock {
        store.observeDownloads().first().filter { it.status == DownloadStatus.PAUSED }
            .forEach { store.setStatus(it.id, DownloadStatus.QUEUED) }
    }

    override suspend fun updateLink(id: Long, url: String): UrlRejection? {
        val valid = when (val check = UrlValidator.validate(url)) {
            is UrlCheck.Rejected -> return check.reason
            is UrlCheck.Valid -> check.url
        }
        mutex.withLock {
            if (store.find(id)?.status != DownloadStatus.COMPLETED) {
                stop(id)
                store.setUrl(id, valid)
                store.setStatus(id, DownloadStatus.QUEUED)
            }
        }
        return null
    }
}
