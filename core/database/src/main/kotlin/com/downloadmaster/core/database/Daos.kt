package com.downloadmaster.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

data class HeaderRow(val id: Long, val headers: String)

data class LocationRow(val id: Long, val destinationPath: String)

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC, id DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun find(id: Long): DownloadEntity?

    @Insert
    suspend fun insert(download: DownloadEntity): Long

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE downloads SET status = :status, errorCode = :code, errorDetail = :detail, updatedAt = :now WHERE id = :id")
    suspend fun setStatus(id: Long, status: String, code: String?, detail: String?, now: Long)

    @Query(
        "UPDATE downloads SET fileName = :fileName, mimeType = :mimeType, category = :category, " +
            "totalBytes = :totalBytes, supportsRanges = :supportsRanges, etag = :etag, " +
            "lastModified = :lastModified, updatedAt = :now WHERE id = :id",
    )
    suspend fun setMetadata(
        id: Long,
        fileName: String,
        mimeType: String?,
        category: String,
        totalBytes: Long?,
        supportsRanges: Boolean,
        etag: String?,
        lastModified: String?,
        now: Long,
    )

    @Query("UPDATE downloads SET downloadedBytes = :bytes, updatedAt = :now WHERE id = :id")
    suspend fun setDownloaded(id: Long, bytes: Long, now: Long)

    @Query(
        "UPDATE downloads SET downloadedBytes = :bytes, partsDone = :done, partsTotal = :total, " +
            "updatedAt = :now WHERE id = :id",
    )
    suspend fun setStreamProgress(id: Long, bytes: Long, done: Int, total: Int, now: Long)

    @Query("SELECT id, headers FROM downloads WHERE headers != '' AND headers NOT LIKE 'enc1:%'")
    suspend fun plainHeaders(): List<HeaderRow>

    @Query("UPDATE downloads SET headers = :headers WHERE id = :id")
    suspend fun setHeaders(id: Long, headers: String)

    @Query("SELECT id, destinationPath FROM downloads WHERE destinationPath IS NOT NULL")
    suspend fun locations(): List<LocationRow>

    @Query("UPDATE downloads SET destinationPath = :path WHERE id = :id")
    suspend fun setLocation(id: Long, path: String?)

    @Query("UPDATE downloads SET startedAt = :time WHERE id = :id")
    suspend fun setStarted(id: Long, time: Long)

    @Query(
        "UPDATE downloads SET status = 'COMPLETED', destinationPath = :path, totalBytes = :size, " +
            "downloadedBytes = :size, completedAt = :time, errorCode = NULL, errorDetail = NULL, " +
            "updatedAt = :time WHERE id = :id",
    )
    suspend fun setCompleted(id: Long, path: String, size: Long, time: Long)

    @Query("UPDATE downloads SET priority = :priority WHERE id = :id")
    suspend fun setPriority(id: Long, priority: Int)

    @Query("UPDATE downloads SET url = :url WHERE id = :id")
    suspend fun setUrl(id: Long, url: String)
}

@Dao
interface SegmentDao {
    @Query("SELECT * FROM download_segments WHERE downloadId = :downloadId ORDER BY segmentIndex")
    fun observe(downloadId: Long): Flow<List<DownloadSegmentEntity>>

    @Upsert
    suspend fun upsert(segments: List<DownloadSegmentEntity>)

    @Query("SELECT * FROM download_segments WHERE downloadId = :downloadId ORDER BY segmentIndex")
    suspend fun list(downloadId: Long): List<DownloadSegmentEntity>

    @Query("DELETE FROM download_segments WHERE downloadId = :downloadId")
    suspend fun deleteFor(downloadId: Long)

    @Query(
        "UPDATE download_segments SET downloadedBytes = :bytes " +
            "WHERE downloadId = :downloadId AND segmentIndex = :index",
    )
    suspend fun setDownloaded(downloadId: Long, index: Int, bytes: Long)
}

@Dao
interface HistoryDao {
    @Insert
    suspend fun insert(entry: HistoryEntity)

    @Query("SELECT * FROM download_history ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<HistoryEntity>>
}

@Dao
interface SettingsDao {
    @Query("SELECT * FROM user_settings")
    fun observeAll(): Flow<List<SettingEntity>>

    @Upsert
    suspend fun put(setting: SettingEntity)

    @Query("SELECT value FROM user_settings WHERE `key` = :key")
    suspend fun value(key: String): String?

    @Query("DELETE FROM user_settings WHERE `key` = :key")
    suspend fun delete(key: String)
}

@Dao
interface QueueDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertQueue(queue: QueueEntity)

    @Insert
    suspend fun insertItem(item: QueueItemEntity)

    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM download_queue WHERE queueId = :queueId")
    suspend fun nextPosition(queueId: Long): Int
}

@Dao
interface ErrorLogDao {
    @Insert
    suspend fun insert(entry: ErrorLogEntity)

    @Query("DELETE FROM error_logs WHERE timestamp < :timestamp")
    suspend fun deleteBefore(timestamp: Long): Int
}
