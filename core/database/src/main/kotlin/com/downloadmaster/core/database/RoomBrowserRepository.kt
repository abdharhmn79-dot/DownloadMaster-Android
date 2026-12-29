package com.downloadmaster.core.database

import androidx.room.withTransaction
import com.downloadmaster.core.common.Bookmark
import com.downloadmaster.core.common.BrowserPreferences
import com.downloadmaster.core.common.BrowserRepository
import com.downloadmaster.core.common.HistoryEntry
import com.downloadmaster.core.common.SavedTab
import com.downloadmaster.core.common.SitePermission
import com.downloadmaster.core.common.SitePermissionKind
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private const val HISTORY_DAYS = 90L
private const val KEY_JAVASCRIPT = "browser_javascript"
private const val KEY_BLOCK_ADS = "browser_block_ads"
private const val KEY_BLOCK_POPUPS = "browser_block_popups"
private const val KEY_THIRD_PARTY = "browser_third_party_cookies"
private const val KEY_LIST_URL = "browser_block_list_url"
private const val KEY_LIST_TIME = "browser_block_list_time"

class RoomBrowserRepository @Inject constructor(
    private val database: AppDatabase,
) : BrowserRepository {
    private val dao get() = database.browser()

    override val bookmarks: Flow<List<Bookmark>> = database.browser().bookmarks().map { rows ->
        rows.map { Bookmark(it.id, it.url, it.title, it.createdAt) }
    }

    override val history: Flow<List<HistoryEntry>> = database.browser().history().map { rows ->
        rows.map { HistoryEntry(it.id, it.url, it.title, it.visitedAt) }
    }

    override val preferences: Flow<BrowserPreferences> = database.settings().observeAll().map { rows ->
        val values = rows.associate { it.key to it.value }
        val defaults = BrowserPreferences()
        fun flag(key: String, fallback: Boolean) = values[key]?.toBooleanStrictOrNull() ?: fallback
        BrowserPreferences(
            javaScript = flag(KEY_JAVASCRIPT, defaults.javaScript),
            blockAds = flag(KEY_BLOCK_ADS, defaults.blockAds),
            blockPopups = flag(KEY_BLOCK_POPUPS, defaults.blockPopups),
            thirdPartyCookies = flag(KEY_THIRD_PARTY, defaults.thirdPartyCookies),
            blockListUrl = values[KEY_LIST_URL] ?: defaults.blockListUrl,
            blockListUpdatedAt = values[KEY_LIST_TIME]?.toLongOrNull() ?: 0,
        )
    }.distinctUntilChanged()

    override val permissions: Flow<List<SitePermission>> = database.browser().permissions().map { rows ->
        rows.mapNotNull { row ->
            SitePermissionKind.entries.firstOrNull { it.name == row.kind }
                ?.let { SitePermission(row.origin, it, row.allowed) }
        }
    }

    override val adExceptions: Flow<List<String>> =
        database.browser().adExceptions().map { rows -> rows.map { it.host } }

    override suspend fun addBookmark(url: String, title: String) {
        dao.deleteBookmark(url)
        dao.putBookmark(BookmarkEntity(url = url, title = title, createdAt = System.currentTimeMillis()))
    }

    override suspend fun removeBookmark(url: String) = dao.deleteBookmark(url)

    override suspend fun recordVisit(url: String, title: String) {
        database.withTransaction {
            val now = System.currentTimeMillis()
            val latest = dao.latestVisit()
            if (latest?.url == url) {
                dao.touchVisit(latest.id, title.ifBlank { latest.title }, now)
            } else {
                dao.insertVisit(VisitEntity(url = url, title = title, visitedAt = now))
                dao.pruneHistory(now - HISTORY_DAYS * 24 * 60 * 60 * 1000)
            }
        }
    }

    override suspend fun deleteHistory(id: Long) = dao.deleteVisit(id)

    override suspend fun clearHistory() = dao.clearHistory()

    override suspend fun savePreferences(preferences: BrowserPreferences) {
        database.withTransaction {
            listOf(
                KEY_JAVASCRIPT to preferences.javaScript.toString(),
                KEY_BLOCK_ADS to preferences.blockAds.toString(),
                KEY_BLOCK_POPUPS to preferences.blockPopups.toString(),
                KEY_THIRD_PARTY to preferences.thirdPartyCookies.toString(),
                KEY_LIST_URL to preferences.blockListUrl,
                KEY_LIST_TIME to preferences.blockListUpdatedAt.toString(),
            ).forEach { (key, value) -> database.settings().put(SettingEntity(key, value)) }
        }
    }

    override suspend fun savePermission(permission: SitePermission) =
        dao.putPermission(PermissionEntity(permission.origin, permission.kind.name, permission.allowed))

    override suspend fun deletePermission(origin: String, kind: SitePermissionKind) =
        dao.deletePermission(origin, kind.name)

    override suspend fun setAdException(host: String, excepted: Boolean) {
        if (excepted) dao.putAdException(AdExceptionEntity(host)) else dao.deleteAdException(host)
    }

    override suspend fun savedTabs(): List<SavedTab> =
        dao.tabs().map { SavedTab(it.id, it.url, it.title, it.active) }

    override suspend fun saveTabs(tabs: List<SavedTab>) {
        database.withTransaction {
            dao.clearTabs()
            dao.insertTabs(tabs.mapIndexed { index, tab -> BrowserTabEntity(tab.id, tab.url, tab.title, tab.active, index) })
        }
    }
}
