package com.downloadmaster.core.database

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "bookmarks", indices = [Index(value = ["url"], unique = true)])
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val title: String,
    val createdAt: Long,
)

@Entity(tableName = "browser_history", indices = [Index("visitedAt")])
data class VisitEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val title: String,
    val visitedAt: Long,
)

@Entity(tableName = "site_permissions", primaryKeys = ["origin", "kind"])
data class PermissionEntity(val origin: String, val kind: String, val allowed: Boolean)

@Entity(tableName = "browser_tabs")
data class BrowserTabEntity(
    @PrimaryKey val id: Long,
    val url: String,
    val title: String,
    val active: Boolean,
    val position: Int,
)

@Entity(tableName = "ad_exceptions")
data class AdExceptionEntity(@PrimaryKey val host: String)

@Dao
interface BrowserDao {
    @Query("SELECT * FROM bookmarks ORDER BY createdAt DESC")
    fun bookmarks(): Flow<List<BookmarkEntity>>

    @Upsert
    suspend fun putBookmark(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE url = :url")
    suspend fun deleteBookmark(url: String)

    @Query("SELECT * FROM browser_history ORDER BY visitedAt DESC LIMIT 1000")
    fun history(): Flow<List<VisitEntity>>

    @Query("SELECT * FROM browser_history ORDER BY visitedAt DESC LIMIT 1")
    suspend fun latestVisit(): VisitEntity?

    @Insert
    suspend fun insertVisit(visit: VisitEntity)

    @Query("UPDATE browser_history SET title = :title, visitedAt = :visitedAt WHERE id = :id")
    suspend fun touchVisit(id: Long, title: String, visitedAt: Long)

    @Query("DELETE FROM browser_history WHERE id = :id")
    suspend fun deleteVisit(id: Long)

    @Query("DELETE FROM browser_history")
    suspend fun clearHistory()

    @Query("DELETE FROM browser_history WHERE visitedAt < :before")
    suspend fun pruneHistory(before: Long)

    @Query("SELECT * FROM site_permissions ORDER BY origin")
    fun permissions(): Flow<List<PermissionEntity>>

    @Upsert
    suspend fun putPermission(permission: PermissionEntity)

    @Query("DELETE FROM site_permissions WHERE origin = :origin AND kind = :kind")
    suspend fun deletePermission(origin: String, kind: String)

    @Query("SELECT * FROM ad_exceptions ORDER BY host")
    fun adExceptions(): Flow<List<AdExceptionEntity>>

    @Upsert
    suspend fun putAdException(exception: AdExceptionEntity)

    @Query("DELETE FROM ad_exceptions WHERE host = :host")
    suspend fun deleteAdException(host: String)

    @Query("SELECT * FROM browser_tabs ORDER BY position")
    suspend fun tabs(): List<BrowserTabEntity>

    @Query("DELETE FROM browser_tabs")
    suspend fun clearTabs()

    @Insert
    suspend fun insertTabs(tabs: List<BrowserTabEntity>)
}
