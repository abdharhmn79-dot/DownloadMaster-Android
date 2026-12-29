package com.downloadmaster.core.common

import kotlinx.coroutines.flow.Flow

data class Bookmark(val id: Long, val url: String, val title: String, val createdAt: Long)

data class HistoryEntry(val id: Long, val url: String, val title: String, val visitedAt: Long)

/** A normal (not private) tab, saved so it survives a restart. */
data class SavedTab(val id: Long, val url: String, val title: String, val active: Boolean)

enum class SitePermissionKind { LOCATION, CAMERA, MICROPHONE, PROTECTED_MEDIA }

data class SitePermission(val origin: String, val kind: SitePermissionKind, val allowed: Boolean)

data class BrowserPreferences(
    val javaScript: Boolean = true,
    val blockAds: Boolean = false,
    val blockPopups: Boolean = true,
    val thirdPartyCookies: Boolean = false,
    /** Address of an optional block list in hosts or Adblock format. */
    val blockListUrl: String = DEFAULT_BLOCK_LIST,
    val blockListUpdatedAt: Long = 0,
) {
    companion object {
        /** StevenBlack's unified hosts list (MIT licence). */
        const val DEFAULT_BLOCK_LIST = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
    }
}

interface BrowserRepository {
    val bookmarks: Flow<List<Bookmark>>
    val history: Flow<List<HistoryEntry>>
    val preferences: Flow<BrowserPreferences>
    val permissions: Flow<List<SitePermission>>
    val adExceptions: Flow<List<String>>

    suspend fun addBookmark(url: String, title: String)
    suspend fun removeBookmark(url: String)

    /** Reloading the page just visited updates that entry instead of adding another. */
    suspend fun recordVisit(url: String, title: String)
    suspend fun deleteHistory(id: Long)
    suspend fun clearHistory()

    suspend fun savePreferences(preferences: BrowserPreferences)
    suspend fun savePermission(permission: SitePermission)
    suspend fun deletePermission(origin: String, kind: SitePermissionKind)
    suspend fun setAdException(host: String, excepted: Boolean)

    suspend fun savedTabs(): List<SavedTab>
    suspend fun saveTabs(tabs: List<SavedTab>)
}

/** Downloads a text file such as a block list. */
interface WebTextFetcher {
    suspend fun fetchText(url: String): Result<String>
}

interface BlockListUpdater {
    /** Refreshes the subscribed list if blocking is on and the copy is old. */
    suspend fun updateIfStale()
}
