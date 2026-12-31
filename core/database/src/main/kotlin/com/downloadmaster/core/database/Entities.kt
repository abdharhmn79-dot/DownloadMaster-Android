package com.downloadmaster.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "downloads", indices = [Index("status"), Index("createdAt")])
data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val fileName: String,
    val mimeType: String?,
    val totalBytes: Long?,
    val downloadedBytes: Long = 0,
    val status: String,
    val category: String,
    val supportsRanges: Boolean,
    val destinationPath: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "1") val priority: Int = 1,
    @ColumnInfo(defaultValue = "0") val connections: Int = 0,
    @ColumnInfo(defaultValue = "0") val nameFixed: Boolean = false,
    @ColumnInfo(defaultValue = "''") val headers: String = "",
    val destination: String? = null,
    val etag: String? = null,
    val lastModified: String? = null,
    val errorCode: String? = null,
    val errorDetail: String? = null,
    val startedAt: Long? = null,
    val completedAt: Long? = null,
    val stream: String? = null,
    @ColumnInfo(defaultValue = "0") val partsDone: Int = 0,
    @ColumnInfo(defaultValue = "0") val partsTotal: Int = 0,
    val source: String? = null,
)

@Entity(
    tableName = "download_segments",
    foreignKeys = [
        ForeignKey(
            entity = DownloadEntity::class,
            parentColumns = ["id"],
            childColumns = ["downloadId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["downloadId", "segmentIndex"], unique = true)],
)
data class DownloadSegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val downloadId: Long,
    val segmentIndex: Int,
    val startByte: Long,
    val endByte: Long,
    val downloadedBytes: Long = 0,
)

/** No foreign key: history must survive removal of the download. */
@Entity(tableName = "download_history", indices = [Index("downloadId"), Index("timestamp")])
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val downloadId: Long,
    val url: String,
    val fileName: String,
    val event: String,
    val timestamp: Long,
)

@Entity(tableName = "user_settings")
data class SettingEntity(
    @PrimaryKey val key: String,
    val value: String,
)

@Entity(tableName = "queues")
data class QueueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val maxConcurrent: Int,
    val createdAt: Long,
)

@Entity(
    tableName = "download_queue",
    foreignKeys = [
        ForeignKey(
            entity = DownloadEntity::class,
            parentColumns = ["id"],
            childColumns = ["downloadId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = QueueEntity::class,
            parentColumns = ["id"],
            childColumns = ["queueId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("queueId")],
)
data class QueueItemEntity(
    @PrimaryKey val downloadId: Long,
    val queueId: Long,
    val position: Int,
)

@Entity(tableName = "error_logs", indices = [Index("timestamp")])
data class ErrorLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val source: String,
    val message: String,
    val timestamp: Long,
)
