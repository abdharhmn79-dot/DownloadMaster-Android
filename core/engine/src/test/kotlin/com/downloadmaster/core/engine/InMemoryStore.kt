package com.downloadmaster.core.engine

import com.downloadmaster.core.common.Download
import com.downloadmaster.core.common.DownloadError
import com.downloadmaster.core.common.DownloadPriority
import com.downloadmaster.core.common.DownloadStatus
import com.downloadmaster.core.common.EngineStore
import com.downloadmaster.core.common.FileCategory
import com.downloadmaster.core.common.NewDownload
import com.downloadmaster.core.common.Segment
import java.io.File
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.flow.MutableStateFlow

/** Test double for the Room store; optionally persisted so a killed process can be resumed. */
class InMemoryStore(private val file: File? = null) : EngineStore {
    private val rows = MutableStateFlow<List<Download>>(emptyList())
    private val parts = HashMap<Long, ArrayList<Segment>>()
    val errors = mutableListOf<String>()

    init {
        if (file != null && file.exists()) {
            ObjectInputStream(file.inputStream()).use {
                @Suppress("UNCHECKED_CAST")
                rows.value = it.readObject() as ArrayList<Download>
                @Suppress("UNCHECKED_CAST")
                parts.putAll(it.readObject() as HashMap<Long, ArrayList<Segment>>)
            }
        }
    }

    @Synchronized
    private fun persist() {
        val target = file ?: return
        val temp = File(target.path + ".tmp")
        ObjectOutputStream(temp.outputStream()).use {
            it.writeObject(ArrayList(rows.value))
            it.writeObject(HashMap(parts))
        }
        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }

    @Synchronized
    private fun change(id: Long, edit: (Download) -> Download) {
        rows.value = rows.value.map { if (it.id == id) edit(it) else it }
        persist()
    }

    override fun observeDownloads() = rows

    override suspend fun add(download: NewDownload): Long = synchronized(this) {
        val id = (rows.value.maxOfOrNull { it.id } ?: 0) + 1
        val options = download.options
        rows.value = rows.value + Download(
            id, download.url, download.fileName, download.totalBytes, 0,
            if (options.startPaused) DownloadStatus.PAUSED else DownloadStatus.QUEUED,
            FileCategory.of(download.fileName), id,
            nameFixed = download.nameFixed, priority = options.priority, connections = options.connections,
            headers = options.headers, destination = options.destination, stream = options.stream, source = options.source,
        )
        persist()
        id
    }

    override suspend fun remove(id: Long) = synchronized(this) {
        rows.value = rows.value.filter { it.id != id }
        parts.remove(id)
        persist()
    }

    override suspend fun logError(source: String, message: String) {
        synchronized(errors) { errors += "$source $message" }
    }

    override suspend fun pruneErrorsBefore(timestamp: Long) = 0
    override suspend fun find(id: Long) = rows.value.firstOrNull { it.id == id }

    override suspend fun segments(id: Long): List<Segment> = synchronized(this) { parts[id]?.toList().orEmpty() }

    override suspend fun replaceSegments(id: Long, segments: List<Segment>) = synchronized(this) {
        parts[id] = ArrayList(segments)
        persist()
    }

    override suspend fun saveProgress(id: Long, downloadedBytes: Long, segments: List<Segment>) {
        synchronized(this) { parts[id] = ArrayList(segments) }
        change(id) { it.copy(downloadedBytes = downloadedBytes) }
    }

    override suspend fun saveStreamProgress(id: Long, downloadedBytes: Long, partsDone: Int, partsTotal: Int) =
        change(id) { it.copy(downloadedBytes = downloadedBytes, partsDone = partsDone, partsTotal = partsTotal) }

    override suspend fun setStatus(id: Long, status: DownloadStatus, error: DownloadError?, detail: String?) =
        change(id) { it.copy(status = status, error = error, errorDetail = detail) }

    override suspend fun setMetadata(
        id: Long,
        fileName: String,
        mimeType: String?,
        totalBytes: Long?,
        supportsRanges: Boolean,
        etag: String?,
        lastModified: String?,
    ) = change(id) {
        it.copy(
            fileName = fileName, mimeType = mimeType, totalBytes = totalBytes,
            supportsRanges = supportsRanges, etag = etag, lastModified = lastModified,
        )
    }

    override suspend fun markStarted(id: Long, time: Long) = change(id) { it.copy(startedAt = time) }

    override suspend fun markCompleted(id: Long, finalPath: String, size: Long, time: Long) = change(id) {
        it.copy(
            status = DownloadStatus.COMPLETED, finalPath = finalPath, totalBytes = size,
            downloadedBytes = size, completedAt = time, error = null, errorDetail = null,
        )
    }

    override suspend fun setPriority(id: Long, priority: DownloadPriority) = change(id) { it.copy(priority = priority) }
    override suspend fun setUrl(id: Long, url: String) = change(id) { it.copy(url = url) }
}
