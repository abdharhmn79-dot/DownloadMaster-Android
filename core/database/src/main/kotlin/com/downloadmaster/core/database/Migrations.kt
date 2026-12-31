package com.downloadmaster.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Phase 6 adds cloud downloads and playback positions. */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE downloads ADD COLUMN source TEXT")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `playback_positions` (`uri` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                "`positionMs` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`uri`))",
        )
    }
}

/** Phase 4 adds the browser's tables. The SQL matches what Room generates for the entities. */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        listOf(
            "CREATE TABLE IF NOT EXISTS `bookmarks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`url` TEXT NOT NULL, `title` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_bookmarks_url` ON `bookmarks` (`url`)",
            "CREATE TABLE IF NOT EXISTS `browser_history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`url` TEXT NOT NULL, `title` TEXT NOT NULL, `visitedAt` INTEGER NOT NULL)",
            "CREATE INDEX IF NOT EXISTS `index_browser_history_visitedAt` ON `browser_history` (`visitedAt`)",
            "CREATE TABLE IF NOT EXISTS `site_permissions` (`origin` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                "`allowed` INTEGER NOT NULL, PRIMARY KEY(`origin`, `kind`))",
            "CREATE TABLE IF NOT EXISTS `browser_tabs` (`id` INTEGER NOT NULL, `url` TEXT NOT NULL, " +
                "`title` TEXT NOT NULL, `active` INTEGER NOT NULL, `position` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `ad_exceptions` (`host` TEXT NOT NULL, PRIMARY KEY(`host`))",
        ).forEach(db::execSQL)
    }
}

/** Phase 3 adds HLS and DASH downloads. */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        listOf(
            "stream TEXT",
            "partsDone INTEGER NOT NULL DEFAULT 0",
            "partsTotal INTEGER NOT NULL DEFAULT 0",
        ).forEach { column -> db.execSQL("ALTER TABLE downloads ADD COLUMN $column") }
    }
}

/** Phase 2 adds the columns the download engine needs; existing rows are kept. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        listOf(
            "priority INTEGER NOT NULL DEFAULT 1",
            "connections INTEGER NOT NULL DEFAULT 0",
            "nameFixed INTEGER NOT NULL DEFAULT 0",
            "headers TEXT NOT NULL DEFAULT ''",
            "destination TEXT",
            "etag TEXT",
            "lastModified TEXT",
            "errorCode TEXT",
            "errorDetail TEXT",
            "startedAt INTEGER",
            "completedAt INTEGER",
        ).forEach { column -> db.execSQL("ALTER TABLE downloads ADD COLUMN $column") }
    }
}
