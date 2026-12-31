package com.downloadmaster.core.database

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        DownloadEntity::class,
        DownloadSegmentEntity::class,
        HistoryEntity::class,
        SettingEntity::class,
        QueueEntity::class,
        QueueItemEntity::class,
        ErrorLogEntity::class,
        BookmarkEntity::class,
        VisitEntity::class,
        PermissionEntity::class,
        BrowserTabEntity::class,
        AdExceptionEntity::class,
        PlaybackEntity::class,
    ],
    version = 5,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun downloads(): DownloadDao
    abstract fun segments(): SegmentDao
    abstract fun history(): HistoryDao
    abstract fun settings(): SettingsDao
    abstract fun queues(): QueueDao
    abstract fun errors(): ErrorLogDao
    abstract fun browser(): BrowserDao
    abstract fun playback(): PlaybackDao
}
