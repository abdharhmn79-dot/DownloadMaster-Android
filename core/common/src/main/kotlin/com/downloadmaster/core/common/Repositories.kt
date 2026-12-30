package com.downloadmaster.core.common

import kotlinx.coroutines.flow.Flow

interface DownloadRepository {
    fun observeDownloads(): Flow<List<Download>>
    suspend fun add(download: NewDownload): Long
    suspend fun remove(id: Long)
    suspend fun logError(source: String, message: String)
    suspend fun pruneErrorsBefore(timestamp: Long): Int
}

interface SettingsRepository {
    val settings: Flow<AppSettings>
    suspend fun setThemeMode(mode: ThemeMode)
    suspend fun setWifiOnly(enabled: Boolean)
    suspend fun setMaxConcurrent(count: Int)
    suspend fun setDefaultConnections(count: Int)
}

interface RemoteFileInspector {
    suspend fun inspect(url: String): Result<RemoteFileInfo>
}

/** Persistence needed by the download engine. */
interface EngineStore : DownloadRepository {
    suspend fun find(id: Long): Download?
    suspend fun segments(id: Long): List<Segment>
    suspend fun replaceSegments(id: Long, segments: List<Segment>)
    suspend fun saveProgress(id: Long, downloadedBytes: Long, segments: List<Segment>)
    suspend fun saveStreamProgress(id: Long, downloadedBytes: Long, partsDone: Int, partsTotal: Int)
    suspend fun setStatus(id: Long, status: DownloadStatus, error: DownloadError? = null, detail: String? = null)
    suspend fun setMetadata(
        id: Long,
        fileName: String,
        mimeType: String?,
        totalBytes: Long?,
        supportsRanges: Boolean,
        etag: String?,
        lastModified: String?,
    )
    suspend fun markStarted(id: Long, time: Long)
    suspend fun markCompleted(id: Long, finalPath: String, size: Long, time: Long)
    suspend fun setPriority(id: Long, priority: DownloadPriority)
    suspend fun setUrl(id: Long, url: String)
}

/** Keeps download records in step when the file manager moves or deletes their files. */
interface DownloadLocations {
    /** [new] is null when the item was deleted. Items inside a moved folder follow it. */
    suspend fun relocate(old: String, new: String?)
}
