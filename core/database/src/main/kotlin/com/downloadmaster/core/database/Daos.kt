package com.downloadmaster.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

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
}

@Dao
interface SegmentDao {
    @Query("SELECT * FROM download_segments WHERE downloadId = :downloadId ORDER BY segmentIndex")
    fun observe(downloadId: Long): Flow<List<DownloadSegmentEntity>>

    @Upsert
    suspend fun upsert(segments: List<DownloadSegmentEntity>)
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
