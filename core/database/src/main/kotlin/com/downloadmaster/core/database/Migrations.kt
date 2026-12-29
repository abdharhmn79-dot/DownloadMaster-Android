package com.downloadmaster.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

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
