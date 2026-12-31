package com.downloadmaster.core.engine

import com.downloadmaster.core.common.Download
import com.downloadmaster.core.common.DownloadError
import com.downloadmaster.core.common.DownloadStatus
import com.downloadmaster.core.common.EngineStore
import com.downloadmaster.core.common.LinkResolver
import com.downloadmaster.core.common.LiveStats
import com.downloadmaster.core.common.MediaBlock
import com.downloadmaster.core.common.StreamSpec
import com.downloadmaster.core.engine.media.StreamBlocked
import com.downloadmaster.core.common.Segment
import com.downloadmaster.core.security.FileNames
import com.downloadmaster.core.security.UrlValidator
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Response

private const val SYNC_EVERY = 4L * 1024 * 1024
private const val SAMPLE_BYTES = 32L * 1024
private val contentRange = Regex("""bytes (\d+)-(\d+)/(\d+)""")

/** Takes one download from its current state on disk to COMPLETED or FAILED. */
internal class TaskRunner(
    private val store: EngineStore,
    private val http: EngineHttp,
    private val parts: PartFiles,
    private val publisher: FilePublisher,
    private val network: NetworkMonitor,
    private val live: MutableStateFlow<Map<Long, LiveStats>>,
    private val config: EngineConfig,
    private val streams: StreamRunner,
    private val links: LinkResolver?,
) {
    suspend fun run(id: Long, defaultConnections: Int) {
        try {
            execute(id, defaultConnections)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            val error = when (failure) {
                is DownloadFailure -> failure.error
                is StreamBlocked ->
                    if (failure.block == MediaBlock.PROTECTED) DownloadError.PROTECTED else DownloadError.UNSUPPORTED
                else -> DownloadError.UNKNOWN
            }
            if (error == DownloadError.NETWORK && !network.state.value.connected) {
                store.setStatus(id, DownloadStatus.WAITING_NETWORK)
                return
            }
            val detail = failure.message ?: failure.javaClass.simpleName
            store.logError("download $id", "$error: $detail")
            store.setStatus(id, DownloadStatus.FAILED, error, detail)
        }
    }

    private suspend fun execute(id: Long, defaultConnections: Int) {
        var task = store.find(id) ?: return
        if (task.startedAt == null) store.markStarted(id, System.currentTimeMillis())
        store.setStatus(id, DownloadStatus.CONNECTING)
        task.stream?.let(StreamSpec::decode)?.let { spec ->
            streams.run(task, spec, task.connections.takeIf { it > 0 } ?: defaultConnections)
            return
        }
        var restarts = 0
        var refreshes = 0
        var current = withLink(task)
        while (true) {
            try {
                // A server that keeps breaking ranged requests gets a single connection.
                val connections = if (restarts >= 2) 1 else task.connections.takeIf { it > 0 } ?: defaultConnections
                attempt(current, connections, allowRanges = restarts < 2, trustValidators = restarts == 0)
                return
            } catch (_: RemoteChanged) {
                if (++restarts > 3) {
                    throw DownloadFailure(DownloadError.REMOTE_CHANGED, "The file keeps changing on the server")
                }
                task = store.find(id) ?: return
                current = withLink(task)
            } catch (failure: DownloadFailure) {
                // A cloud link or token that expired mid-way is renewed; the parts are kept.
                val expired = failure.error == DownloadError.LINK_EXPIRED || failure.error == DownloadError.AUTH_REQUIRED
                if (task.source == null || !expired || ++refreshes > 2) throw failure
                task = store.find(id) ?: return
                current = withLink(task)
            }
        }
    }

    /** The temporary address and token are used for this run only and never stored. */
    private suspend fun withLink(task: Download): Download {
        val source = task.source ?: return task
        val resolver = links ?: throw DownloadFailure(DownloadError.UNSUPPORTED, "This cloud service is not available")
        return try {
            val link = retrying { resolver.resolve(source) }
            task.copy(url = link.url, headers = link.headers)
        } catch (failure: DownloadFailure) {
            throw failure
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            throw DownloadFailure(DownloadError.AUTH_REQUIRED, error.message ?: "Sign in to the cloud account again")
        }
    }

    private suspend fun attempt(
        task: Download,
        connections: Int,
        allowRanges: Boolean,
        trustValidators: Boolean,
    ) {
        val id = task.id
        val probe = retrying { http.probe(task.url, task.headers) }
        val saved = store.segments(id)

        // An expired link often answers 200 with an HTML page; keep the parts for a new link.
        if (saved.isNotEmpty() && probe.mimeType == "text/html" && task.mimeType != "text/html") {
            throw DownloadFailure(DownloadError.LINK_EXPIRED, "The server returned a web page instead of the file")
        }
        val name = if (task.nameFixed) {
            task.fileName
        } else {
            probe.dispositionName ?: FileNames.fromUrl(probe.finalUrl).takeIf { it != "download" } ?: task.fileName
        }
        if (UrlValidator.isTorrent(name, probe.mimeType)) {
            throw DownloadFailure(DownloadError.TORRENT, "Torrent files are not supported")
        }

        // Without validators worth trusting, the saved bytes themselves are the evidence.
        var trusted = if (trustValidators) probe else probe.copy(etag = null, lastModified = null)
        val restored = if (saved.isEmpty()) saved else parts.progress(id, saved)
        var restartReason: String? = null
        var resumable = false
        if (restored.any { it.downloaded > 0 }) {
            when {
                !allowRanges || !probe.supportsRanges -> restartReason = "the server did not accept resuming"
                task.totalBytes != probe.totalBytes -> restartReason = "the file size on the server changed"
                trustValidators && sameValidators(task, probe) -> resumable = true
                savedBytesMatch(task, probe, restored) -> {
                    resumable = true
                    trusted = probe.copy(etag = null, lastModified = null)
                }
                else -> restartReason = "the saved data differs from the server"
            }
        }
        val segments = if (resumable) {
            saved
        } else {
            parts.clear(id)
            planSegments(probe.totalBytes, probe.supportsRanges && allowRanges, connections, config.minPartBytes)
                .also { store.replaceSegments(id, it) }
        }
        restartReason?.let { store.logError("download $id", "Restarted from zero: $it") }
        store.setMetadata(
            id, name, probe.mimeType, probe.totalBytes, probe.supportsRanges, probe.etag, probe.lastModified,
        )
        parts.prepare(id)
        val current = parts.progress(id, segments)
        val remaining = probe.totalBytes?.minus(current.sumOf { it.downloaded }) ?: 0
        val mergeSpace = if (current.size > 1) current.maxOf { it.length ?: 0 } else 0
        if (parts.usableSpace() < remaining + mergeSpace) {
            throw DownloadFailure(DownloadError.NO_SPACE, "Not enough free storage")
        }

        val note = restartReason?.let { "Restarted from zero: $it" }
        transfer(task, trusted, current, ranged = probe.supportsRanges && allowRanges, note = note)

        store.setStatus(id, DownloadStatus.MERGING)
        val merged = withContext(ioDispatcher) {
            storage { parts.merge(id, current) { ensureActive() } }
        }
        val size = merged.length()
        if (probe.totalBytes != null && size != probe.totalBytes) {
            parts.clear(id)
            store.replaceSegments(id, emptyList())
            throw DownloadFailure(DownloadError.SIZE_MISMATCH, "Expected ${probe.totalBytes} bytes, got $size")
        }
        // Publishing and recording must not be split, or a resume would publish twice.
        withContext(NonCancellable) {
            val location = try {
                publisher.publish(merged, name, task.destination)
            } catch (error: Exception) {
                throw DownloadFailure(DownloadError.STORAGE, "Cannot save the file: ${error.message}")
            }
            store.markCompleted(id, location, size, System.currentTimeMillis())
            parts.clear(id)
        }
    }

    private fun sameValidators(task: Download, probe: Probe): Boolean = when {
        task.etag != null || probe.etag != null -> task.etag == probe.etag
        else -> task.lastModified != null && task.lastModified == probe.lastModified
    }

    /**
     * Downloads again the last bytes saved in every part, plus the start of the file,
     * and compares them with the disk. Used when the server's validators are missing
     * or changed. A connection failure throws, which keeps the parts.
     */
    private suspend fun savedBytesMatch(task: Download, probe: Probe, segments: List<Segment>): Boolean {
        val started = segments.filter { it.downloaded > 0 }
        val samples = buildList {
            started.firstOrNull()?.let { add(Triple(it, 0L, minOf(SAMPLE_BYTES, it.downloaded))) }
            started.forEach {
                val count = minOf(SAMPLE_BYTES, it.downloaded)
                add(Triple(it, it.downloaded - count, count))
            }
        }
        return samples.all { (segment, offset, count) ->
            val from = segment.start + offset
            val local = parts.read(task.id, segment, offset, count.toInt())
            val range = mapOf("Range" to "bytes=$from-${from + count - 1}")
            retrying {
                http.get(task.url, task.headers, range) { response ->
                    when (response.code) {
                        206 -> {
                            val match = contentRange.find(response.header("Content-Range").orEmpty())
                            match != null && match.groupValues[1].toLong() == from &&
                                match.groupValues[3].toLong() == probe.totalBytes &&
                                response.body?.source()?.readByteArray(count)?.contentEquals(local) == true
                        }
                        200 -> false
                        else -> throw failureFor(response)
                    }
                }
            }
        }
    }

    private suspend fun transfer(
        task: Download,
        probe: Probe,
        segments: List<Segment>,
        ranged: Boolean,
        note: String?,
    ) {
        val id = task.id
        val counters = segments.map { AtomicLong(it.downloaded) }
        val active = AtomicInteger()
        fun snapshot() = segments.mapIndexed { index, segment -> segment.copy(downloaded = counters[index].get()) }
        fun total() = counters.sumOf { it.get() }

        store.saveProgress(id, total(), snapshot())
        store.setStatus(id, DownloadStatus.DOWNLOADING, detail = note)
        try {
            coroutineScope {
                val ticker = launch {
                    val window = ArrayDeque<Pair<Long, Long>>()
                    var savedAt = System.nanoTime()
                    while (isActive) {
                        val now = System.nanoTime()
                        val done = total()
                        window.addLast(now to done)
                        while (window.size > 2 && now - window.first().first > 3_000_000_000) window.removeFirst()
                        val (since, from) = window.first()
                        val speed = if (now > since) ((done - from) * 1e9 / (now - since)).toLong() else 0
                        val stats = LiveStats(done, speed.coerceAtLeast(0), active.get(), snapshot())
                        live.update { it + (id to stats) }
                        if (now - savedAt >= config.saveMillis * 1_000_000) {
                            store.saveProgress(id, done, snapshot())
                            savedAt = now
                        }
                        delay(config.tickMillis)
                    }
                }
                segments.indices.filter { !segments[it].isComplete }.map { index ->
                    launch {
                        retrying(progress = ::total) {
                            fetch(task, probe, segments[index], segments.size, ranged, counters[index], active)
                        }
                    }
                }.joinAll()
                ticker.cancel()
            }
        } finally {
            withContext(NonCancellable) { store.saveProgress(id, total(), snapshot()) }
            live.update { it - id }
        }
    }

    private suspend fun fetch(
        task: Download,
        probe: Probe,
        segment: Segment,
        segmentCount: Int,
        ranged: Boolean,
        counter: AtomicLong,
        active: AtomicInteger,
    ) {
        val file = parts.part(task.id, segment.index)
        val length = segment.length
        // Without ranges there is no way to continue, so the single part starts over.
        val offset = if (ranged) file.length() else 0
        counter.set(offset)
        if (ranged && length != null && offset >= length) return

        val extra = if (ranged) {
            buildMap {
                put("Range", "bytes=${segment.start + offset}-${segment.end}")
                val strong = probe.etag?.takeUnless { it.startsWith("W/") }
                (strong ?: probe.lastModified)?.let { put("If-Range", it) }
            }
        } else {
            emptyMap()
        }
        val context = currentCoroutineContext()
        http.get(task.url, task.headers, extra) { response ->
            // Some servers answer 403 to extra connections. The probe just accepted this link,
            // so wait for a free slot; report an expired link only if nothing moves.
            if (response.code == 403 && segmentCount > 1) {
                throw RetryLater("HTTP 403", null, DownloadError.LINK_EXPIRED)
            }
            validate(response, probe, segment.start + offset, offset == 0L && segmentCount == 1, ranged)
            active.incrementAndGet()
            try {
                write(response, file, offset, length, counter) { context.ensureActive() }
            } finally {
                active.decrementAndGet()
            }
        }
    }

    private fun validate(response: Response, probe: Probe, from: Long, wholeFile: Boolean, ranged: Boolean) {
        val etag = response.header("ETag")
        if (probe.etag != null && etag != null && etag != probe.etag) throw RemoteChanged()
        val length = response.body?.contentLength() ?: -1
        when {
            ranged && response.code == 206 -> {
                val match = contentRange.find(response.header("Content-Range").orEmpty()) ?: throw RemoteChanged()
                if (match.groupValues[1].toLong() != from) throw RemoteChanged()
                if (match.groupValues[3].toLong() != probe.totalBytes) throw RemoteChanged()
            }
            response.code == 200 && (!ranged || wholeFile) -> {
                if (probe.totalBytes != null && length >= 0 && length != probe.totalBytes) throw RemoteChanged()
            }
            response.code == 200 || response.code == 206 || response.code == 416 -> throw RemoteChanged()
            else -> throw failureFor(response)
        }
    }

    private fun write(
        response: Response,
        file: File,
        offset: Long,
        length: Long?,
        counter: AtomicLong,
        checkActive: () -> Unit,
    ) {
        val source = response.body?.source() ?: throw IOException("Empty response")
        val buffer = ByteArray(64 * 1024)
        var position = offset
        val output = storage { RandomAccessFile(file, "rw").apply { setLength(offset); seek(offset) } }
        output.use {
            var unsynced = 0L
            while (length == null || position < length) {
                checkActive()
                val wanted = if (length == null) buffer.size else minOf(buffer.size.toLong(), length - position).toInt()
                val read = source.read(buffer, 0, wanted)
                if (read < 0) break
                storage { output.write(buffer, 0, read) }
                position += read
                counter.set(position)
                unsynced += read
                if (unsynced >= SYNC_EVERY) {
                    storage { output.fd.sync() }
                    unsynced = 0
                }
            }
            storage { output.fd.sync() }
        }
        if (length != null && position < length) throw IOException("Connection closed early")
    }

    /** Disk errors must not be mistaken for network errors and retried. */
    private inline fun <T> storage(block: () -> T): T = try {
        block()
    } catch (error: IOException) {
        val kind = if (parts.usableSpace() < SYNC_EVERY) DownloadError.NO_SPACE else DownloadError.STORAGE
        throw DownloadFailure(kind, error.message ?: "Storage error")
    }

    private suspend fun <T> retrying(progress: () -> Long = { 0 }, block: suspend () -> T): T =
        retrying(config, progress, block)
}

/** Exponential back-off. The failure count resets whenever bytes arrived. */
internal suspend fun <T> retrying(config: EngineConfig, progress: () -> Long, block: suspend () -> T): T {
    var failures = 0
    var last = progress()
    while (true) {
        try {
            return block()
        } catch (error: IOException) {
            currentCoroutineContext().ensureActive()
            // Includes bytes that other parts received while this one was waiting.
            val now = progress()
            if (now > last) failures = 0
            last = now
            if (++failures > config.maxRetries) {
                val kind = (error as? RetryLater)?.exhausted ?: DownloadError.NETWORK
                throw DownloadFailure(kind, error.message ?: error.javaClass.simpleName)
            }
            val backoff = (config.retryBaseMillis shl (failures - 1).coerceAtMost(16))
                .coerceAtMost(config.retryMaxMillis)
            delay((error as? RetryLater)?.afterMillis ?: backoff)
        }
    }
}
