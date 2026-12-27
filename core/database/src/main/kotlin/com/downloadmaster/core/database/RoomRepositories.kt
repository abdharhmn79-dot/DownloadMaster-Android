package com.downloadmaster.core.database

import androidx.room.withTransaction
import com.downloadmaster.core.common.AppSettings
import com.downloadmaster.core.common.Download
import com.downloadmaster.core.common.DownloadRepository
import com.downloadmaster.core.common.DownloadStatus
import com.downloadmaster.core.common.FileCategory
import com.downloadmaster.core.common.NewDownload
import com.downloadmaster.core.common.SettingsRepository
import com.downloadmaster.core.common.ThemeMode
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private const val DEFAULT_QUEUE_ID = 1L

class RoomDownloadRepository @Inject constructor(
    private val database: AppDatabase,
) : DownloadRepository {

    override fun observeDownloads(): Flow<List<Download>> =
        database.downloads().observeAll().map { rows -> rows.map { it.toModel() } }

    override suspend fun add(download: NewDownload): Long = database.withTransaction {
        val now = System.currentTimeMillis()
        database.queues().insertQueue(QueueEntity(DEFAULT_QUEUE_ID, "default", 3, now))
        val id = database.downloads().insert(
            DownloadEntity(
                url = download.url,
                fileName = download.fileName,
                mimeType = download.mimeType,
                totalBytes = download.totalBytes,
                status = DownloadStatus.QUEUED.name,
                category = FileCategory.of(download.fileName, download.mimeType).name,
                supportsRanges = download.supportsRanges,
                createdAt = now,
                updatedAt = now,
            ),
        )
        val position = database.queues().nextPosition(DEFAULT_QUEUE_ID)
        database.queues().insertItem(QueueItemEntity(id, DEFAULT_QUEUE_ID, position))
        database.history().insert(
            HistoryEntity(
                downloadId = id,
                url = download.url,
                fileName = download.fileName,
                event = "ADDED",
                timestamp = now,
            ),
        )
        id
    }

    override suspend fun remove(id: Long) {
        database.withTransaction {
            val row = database.downloads().find(id) ?: return@withTransaction
            database.history().insert(
                HistoryEntity(
                    downloadId = id,
                    url = row.url,
                    fileName = row.fileName,
                    event = "REMOVED",
                    timestamp = System.currentTimeMillis(),
                ),
            )
            database.downloads().delete(id)
        }
    }

    override suspend fun logError(source: String, message: String) {
        database.errors().insert(
            ErrorLogEntity(source = source, message = message, timestamp = System.currentTimeMillis()),
        )
    }

    override suspend fun pruneErrorsBefore(timestamp: Long): Int = database.errors().deleteBefore(timestamp)

    private fun DownloadEntity.toModel() = Download(
        id = id,
        url = url,
        fileName = fileName,
        totalBytes = totalBytes,
        downloadedBytes = downloadedBytes,
        status = DownloadStatus.entries.firstOrNull { it.name == status } ?: DownloadStatus.FAILED,
        category = FileCategory.entries.firstOrNull { it.name == category } ?: FileCategory.OTHER,
        createdAt = createdAt,
    )
}

private const val KEY_THEME = "theme_mode"
private const val KEY_WIFI_ONLY = "wifi_only"
private const val KEY_MAX_CONCURRENT = "max_concurrent"

class RoomSettingsRepository @Inject constructor(
    private val database: AppDatabase,
) : SettingsRepository {

    override val settings: Flow<AppSettings> = database.settings().observeAll().map { rows ->
        val values = rows.associate { it.key to it.value }
        val defaults = AppSettings()
        AppSettings(
            themeMode = ThemeMode.entries.firstOrNull { it.name == values[KEY_THEME] } ?: defaults.themeMode,
            wifiOnly = values[KEY_WIFI_ONLY]?.toBooleanStrictOrNull() ?: defaults.wifiOnly,
            maxConcurrent = values[KEY_MAX_CONCURRENT]?.toIntOrNull() ?: defaults.maxConcurrent,
        )
    }.distinctUntilChanged()

    override suspend fun setThemeMode(mode: ThemeMode) = put(KEY_THEME, mode.name)

    override suspend fun setWifiOnly(enabled: Boolean) = put(KEY_WIFI_ONLY, enabled.toString())

    override suspend fun setMaxConcurrent(count: Int) = put(KEY_MAX_CONCURRENT, count.coerceIn(1, 8).toString())

    private suspend fun put(key: String, value: String) = database.settings().put(SettingEntity(key, value))
}
