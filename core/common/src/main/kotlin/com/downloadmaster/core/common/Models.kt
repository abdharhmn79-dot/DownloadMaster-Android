package com.downloadmaster.core.common

enum class DownloadStatus { QUEUED, DOWNLOADING, PAUSED, COMPLETED, FAILED }

enum class FileCategory {
    VIDEO, AUDIO, IMAGE, DOCUMENT, ARCHIVE, APP, OTHER;

    companion object {
        private val byExtension: Map<String, FileCategory> = buildMap {
            listOf("mp4", "mkv", "webm", "avi", "mov", "3gp").forEach { put(it, VIDEO) }
            listOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus").forEach { put(it, AUDIO) }
            listOf("jpg", "jpeg", "png", "gif", "webp", "heic").forEach { put(it, IMAGE) }
            listOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "epub").forEach { put(it, DOCUMENT) }
            listOf("zip", "rar", "7z", "tar", "gz", "xz").forEach { put(it, ARCHIVE) }
            listOf("apk", "apks", "xapk").forEach { put(it, APP) }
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
) {
    val progress: Float
        get() = totalBytes?.takeIf { it > 0 }
            ?.let { (downloadedBytes.toFloat() / it).coerceIn(0f, 1f) } ?: 0f
}

data class NewDownload(
    val url: String,
    val fileName: String,
    val mimeType: String?,
    val totalBytes: Long?,
    val supportsRanges: Boolean,
)

data class RemoteFileInfo(
    val fileName: String?,
    val mimeType: String?,
    val totalBytes: Long?,
    val supportsRanges: Boolean,
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val wifiOnly: Boolean = false,
    val maxConcurrent: Int = 3,
)
