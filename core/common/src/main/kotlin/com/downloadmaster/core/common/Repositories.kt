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
}

interface RemoteFileInspector {
    suspend fun inspect(url: String): Result<RemoteFileInfo>
}
