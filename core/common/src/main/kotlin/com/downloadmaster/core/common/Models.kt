package com.downloadmaster.core.common

import java.io.Serializable

enum class DownloadStatus {
    QUEUED, CONNECTING, DOWNLOADING, MERGING, PAUSED, WAITING_NETWORK, COMPLETED, FAILED, CANCELLED;

    val isActive: Boolean get() = this == CONNECTING || this == DOWNLOADING || this == MERGING

    /** Running now or able to run without user action. */
    val isRunnable: Boolean get() = isActive || this == QUEUED
    val isPending: Boolean get() = isRunnable || this == WAITING_NETWORK
}

enum class DownloadError {
    NETWORK, LINK_EXPIRED, AUTH_REQUIRED, HTTP, REMOTE_CHANGED, SIZE_MISMATCH,
    NO_SPACE, STORAGE, TORRENT, BAD_REQUEST, PROTECTED, UNSUPPORTED, UNKNOWN,
}

/** Declaration order is the scheduling weight. */
enum class DownloadPriority { LOW, NORMAL, HIGH }

enum class FileCategory {
    VIDEO, AUDIO, IMAGE, DOCUMENT, ARCHIVE, APP, OTHER;

    companion object {
        private val byExtension: Map<String, FileCategory> = buildMap {
            listOf("mp4", "mkv", "webm", "avi", "mov", "3gp").forEach { put(it, VIDEO) }
            listOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus").forEach { put(it, AUDIO) }
            listOf("jpg", "jpeg", "png", "gif", "webp", "heic").forEach { put(it, IMAGE) }
            listOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "epub").forEach { put(it, DOCUMENT) }
            listOf("zip", "rar", "7z", "tar", "gz", "xz").forEach { put(it, ARCHIVE) }
            listOf("apk", "apks", "xapk", "apkm").forEach { put(it, APP) }
        }

        fun of(fileName: String, mimeType: String? = null): FileCategory {
            byExtension[fileName.substringAfterLast('.', "").lowercase()]?.let { return it }
            return when (mimeType?.substringBefore('/')) {
                "video" -> VIDEO
                "audio" -> AUDIO
                "image" -> IMAGE
                "text" -> DOCUMENT
                else -> OTHER
            }
        }
    }
}

data class Download(
    val id: Long,
    val url: String,
    val fileName: String,
    val totalBytes: Long?,
    val downloadedBytes: Long,
    val status: DownloadStatus,
    val category: FileCategory,
    val createdAt: Long,
    val mimeType: String? = null,
    /** True when the name was chosen by the user or page and must not be replaced. */
    val nameFixed: Boolean = false,
    val priority: DownloadPriority = DownloadPriority.NORMAL,
    /** 0 means the default from settings. */
    val connections: Int = 0,
    val headers: Map<String, String> = emptyMap(),
    /** Folder path or document tree URI; null is the app download folder. */
    val destination: String? = null,
    val supportsRanges: Boolean = false,
    val etag: String? = null,
    val lastModified: String? = null,
    val finalPath: String? = null,
    val error: DownloadError? = null,
    val errorDetail: String? = null,
    val startedAt: Long? = null,
    val completedAt: Long? = null,
    /** Set for HLS and DASH downloads; see [StreamSpec]. */
    val stream: String? = null,
    val partsDone: Int = 0,
    val partsTotal: Int = 0,
    /** Set for cloud files; the engine asks a [LinkResolver] for a fresh link on every run. */
    val source: String? = null,
) : Serializable {
    val progress: Float
        get() = when {
            status == DownloadStatus.COMPLETED -> 1f
            partsTotal > 0 -> (partsDone.toFloat() / partsTotal).coerceIn(0f, 1f)
            else -> totalBytes?.takeIf { it > 0 }?.let { (downloadedBytes.toFloat() / it).coerceIn(0f, 1f) } ?: 0f
        }
}

/** One byte range of a file. [end] is inclusive, or -1 when the size is unknown. */
data class Segment(
    val index: Int,
    val start: Long,
    val end: Long,
    val downloaded: Long = 0,
) : Serializable {
    val length: Long? get() = if (end >= 0) end - start + 1 else null
    val isComplete: Boolean get() = length != null && downloaded >= length!!
}

data class LiveStats(
    val downloadedBytes: Long,
    val bytesPerSecond: Long,
    val activeConnections: Int,
    val segments: List<Segment>,
    val partsDone: Int = 0,
    val partsTotal: Int = 0,
) {
    fun etaSeconds(totalBytes: Long?): Long? =
        if (totalBytes == null || bytesPerSecond <= 0) null
        else (totalBytes - downloadedBytes).coerceAtLeast(0) / bytesPerSecond
}

data class DownloadOptions(
    val connections: Int = 0,
    val headers: Map<String, String> = emptyMap(),
    val destination: String? = null,
    val priority: DownloadPriority = DownloadPriority.NORMAL,
    val startPaused: Boolean = false,
    val stream: String? = null,
    val source: String? = null,
)

data class NewDownload(
    val url: String,
    val fileName: String,
    val mimeType: String?,
    val totalBytes: Long?,
    val supportsRanges: Boolean,
    val nameFixed: Boolean = false,
    val options: DownloadOptions = DownloadOptions(),
)

data class RemoteFileInfo(
    val fileName: String?,
    val mimeType: String?,
    val totalBytes: Long?,
    val supportsRanges: Boolean,
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }

val CONNECTION_CHOICES: List<Int> = listOf(1, 2, 4, 8, 16, 32)

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val wifiOnly: Boolean = false,
    val maxConcurrent: Int = 3,
    val defaultConnections: Int = 8,
)
