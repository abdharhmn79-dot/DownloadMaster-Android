package com.downloadmaster.core.database

import androidx.room.withTransaction
import com.downloadmaster.core.common.AppSettings
import com.downloadmaster.core.common.Download
import com.downloadmaster.core.common.DownloadError
import com.downloadmaster.core.common.DownloadLocations
import com.downloadmaster.core.common.DownloadPriority
import com.downloadmaster.core.common.EngineStore
import com.downloadmaster.core.common.Segment
import com.downloadmaster.core.common.DownloadStatus
import com.downloadmaster.core.common.FileCategory
import com.downloadmaster.core.common.NewDownload
import com.downloadmaster.core.common.SettingsRepository
import com.downloadmaster.core.common.ThemeMode
import com.downloadmaster.core.common.relocatedPath
import com.downloadmaster.core.security.SecretCipher
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private const val DEFAULT_QUEUE_ID = 1L

class RoomDownloadRepository @Inject constructor(
    private val database: AppDatabase,
    private val cipher: SecretCipher,
) : EngineStore, DownloadLocations {

    override suspend fun relocate(old: String, new: String?) {
        database.withTransaction {
            database.downloads().locations().forEach { row ->
                val path = relocatedPath(row.destinationPath, old, new)
                if (path != row.destinationPath) database.downloads().setLocation(row.id, path)
            }
        }
    }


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
                status = if (download.options.startPaused) DownloadStatus.PAUSED.name else DownloadStatus.QUEUED.name,
                category = FileCategory.of(download.fileName, download.mimeType).name,
                supportsRanges = download.supportsRanges,
                createdAt = now,
                updatedAt = now,
                priority = download.options.priority.ordinal,
                connections = download.options.connections,
                nameFixed = download.nameFixed,
                // Headers carry cookies and authorization, so they are encrypted at rest.
                headers = cipher.encrypt(
                    download.options.headers.entries.joinToString("\n") { "${it.key}: ${it.value}" },
                ),
                destination = download.options.destination,
                stream = download.options.stream,
                source = download.options.source,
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

    override suspend fun find(id: Long): Download? = database.downloads().find(id)?.toModel()

    override suspend fun segments(id: Long): List<Segment> = database.segments().list(id)
        .map { Segment(it.segmentIndex, it.startByte, it.endByte, it.downloadedBytes) }

    override suspend fun replaceSegments(id: Long, segments: List<Segment>) {
        database.withTransaction {
            database.segments().deleteFor(id)
            database.segments().upsert(
                segments.map {
                    DownloadSegmentEntity(
                        downloadId = id,
                        segmentIndex = it.index,
                        startByte = it.start,
                        endByte = it.end,
                        downloadedBytes = it.downloaded,
                    )
                },
            )
        }
    }

    override suspend fun saveProgress(id: Long, downloadedBytes: Long, segments: List<Segment>) {
        database.withTransaction {
            database.downloads().setDownloaded(id, downloadedBytes, System.currentTimeMillis())
            segments.forEach { database.segments().setDownloaded(id, it.index, it.downloaded) }
        }
    }

    override suspend fun saveStreamProgress(id: Long, downloadedBytes: Long, partsDone: Int, partsTotal: Int) =
        database.downloads().setStreamProgress(id, downloadedBytes, partsDone, partsTotal, System.currentTimeMillis())

    override suspend fun setStatus(id: Long, status: DownloadStatus, error: DownloadError?, detail: String?) {
        database.downloads().setStatus(id, status.name, error?.name, detail, System.currentTimeMillis())
    }

    override suspend fun setMetadata(
        id: Long,
        fileName: String,
        mimeType: String?,
        totalBytes: Long?,
        supportsRanges: Boolean,
        etag: String?,
        lastModified: String?,
    ) {
        database.downloads().setMetadata(
            id, fileName, mimeType, FileCategory.of(fileName, mimeType).name, totalBytes,
            supportsRanges, etag, lastModified, System.currentTimeMillis(),
        )
    }

    override suspend fun markStarted(id: Long, time: Long) = database.downloads().setStarted(id, time)

    override suspend fun markCompleted(id: Long, finalPath: String, size: Long, time: Long) {
        database.withTransaction {
            database.downloads().setCompleted(id, finalPath, size, time)
            val row = database.downloads().find(id) ?: return@withTransaction
            database.history().insert(
                HistoryEntity(downloadId = id, url = row.url, fileName = row.fileName, event = "COMPLETED", timestamp = time),
            )
        }
    }

    override suspend fun setPriority(id: Long, priority: DownloadPriority) =
        database.downloads().setPriority(id, priority.ordinal)

    override suspend fun setUrl(id: Long, url: String) = database.downloads().setUrl(id, url)

    private fun DownloadEntity.toModel() = Download(
        id = id,
        url = url,
        fileName = fileName,
        totalBytes = totalBytes,
        downloadedBytes = downloadedBytes,
        status = DownloadStatus.entries.firstOrNull { it.name == status } ?: DownloadStatus.FAILED,
        category = FileCategory.entries.firstOrNull { it.name == category } ?: FileCategory.OTHER,
        createdAt = createdAt,
        mimeType = mimeType,
        nameFixed = nameFixed,
        priority = DownloadPriority.entries.getOrElse(priority) { DownloadPriority.NORMAL },
        connections = connections,
        headers = cipher.decrypt(headers).lineSequence().filter { ": " in it }
            .associate { it.substringBefore(": ") to it.substringAfter(": ") },
        destination = destination,
        supportsRanges = supportsRanges,
        etag = etag,
        lastModified = lastModified,
        finalPath = destinationPath,
        error = DownloadError.entries.firstOrNull { it.name == errorCode },
        errorDetail = errorDetail,
        startedAt = startedAt,
        completedAt = completedAt,
        stream = stream,
        partsDone = partsDone,
        partsTotal = partsTotal,
        source = source,
    )
}

private const val KEY_THEME = "theme_mode"
private const val KEY_WIFI_ONLY = "wifi_only"
private const val KEY_MAX_CONCURRENT = "max_concurrent"
private const val KEY_CONNECTIONS = "default_connections"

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
            defaultConnections = values[KEY_CONNECTIONS]?.toIntOrNull() ?: defaults.defaultConnections,
        )
    }.distinctUntilChanged()

    override suspend fun setThemeMode(mode: ThemeMode) = put(KEY_THEME, mode.name)

    override suspend fun setWifiOnly(enabled: Boolean) = put(KEY_WIFI_ONLY, enabled.toString())

    override suspend fun setMaxConcurrent(count: Int) = put(KEY_MAX_CONCURRENT, count.coerceIn(1, 8).toString())

    override suspend fun setDefaultConnections(count: Int) = put(KEY_CONNECTIONS, count.coerceIn(1, 32).toString())

    private suspend fun put(key: String, value: String) = database.settings().put(SettingEntity(key, value))
}
