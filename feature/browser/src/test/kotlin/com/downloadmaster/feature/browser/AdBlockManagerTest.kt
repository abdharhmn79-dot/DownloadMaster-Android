package com.downloadmaster.feature.browser

import com.downloadmaster.core.common.Bookmark
import com.downloadmaster.core.common.BrowserPreferences
import com.downloadmaster.core.common.BrowserRepository
import com.downloadmaster.core.common.HistoryEntry
import com.downloadmaster.core.common.SavedTab
import com.downloadmaster.core.common.SitePermission
import com.downloadmaster.core.common.SitePermissionKind
import com.downloadmaster.core.common.WebTextFetcher
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AdBlockManagerTest {
    @get:Rule val folder = TemporaryFolder()

    private class Repository : BrowserRepository {
        override val bookmarks = emptyFlow<List<Bookmark>>()
        override val history = emptyFlow<List<HistoryEntry>>()
        override val preferences = MutableStateFlow(BrowserPreferences())
        override val permissions = emptyFlow<List<SitePermission>>()
        override val adExceptions = MutableStateFlow<List<String>>(emptyList())
        override suspend fun addBookmark(url: String, title: String) = Unit
        override suspend fun removeBookmark(url: String) = Unit
        override suspend fun recordVisit(url: String, title: String) = Unit
        override suspend fun deleteHistory(id: Long) = Unit
        override suspend fun clearHistory() = Unit
        override suspend fun savePreferences(preferences: BrowserPreferences) {
            this.preferences.value = preferences
        }
        override suspend fun savePermission(permission: SitePermission) = Unit
        override suspend fun deletePermission(origin: String, kind: SitePermissionKind) = Unit
        override suspend fun setAdException(host: String, excepted: Boolean) {
            adExceptions.value = if (excepted) adExceptions.value + host else adExceptions.value - host
        }
        override suspend fun savedTabs() = emptyList<SavedTab>()
        override suspend fun saveTabs(tabs: List<SavedTab>) = Unit
    }

    private fun fetcher(result: () -> Result<String>) = object : WebTextFetcher {
        override suspend fun fetchText(url: String) = result()
    }

    @Test fun togglesExceptionsAndUpdates() = runBlocking {
        val repository = Repository()
        var list = Result.success((1..20).joinToString("\n") { "0.0.0.0 ad$it.test" })
        val scope = CoroutineScope(Dispatchers.Default)
        val file = File(folder.root, "list.txt")
        val manager = AdBlockManager(file, repository, fetcher { list }, scope, clock = { 1_000_000_000 })
        delay(100)
        assertFalse("off by default", manager.shouldBlock("https://doubleclick.net/x", "https://site.test/"))
        repository.preferences.value = BrowserPreferences(blockAds = true)
        delay(100)
        assertTrue(manager.shouldBlock("https://doubleclick.net/x", "https://site.test/"))
        repository.setAdException("site.test", true)
        delay(100)
        assertFalse(manager.shouldBlock("https://doubleclick.net/x", "https://site.test/"))
        repository.setAdException("site.test", false)
        delay(100)

        assertTrue(manager.update().isSuccess)
        assertTrue(manager.shouldBlock("https://ad7.test/a", "https://site.test/"))
        assertEquals(1_000_000_000, repository.preferences.value.blockListUpdatedAt)

        // A broken download keeps the previous list.
        list = Result.success("<html>Not found</html>")
        assertTrue(manager.update().isFailure)
        list = Result.failure(IOException("offline"))
        assertTrue(manager.update().isFailure)
        assertTrue(manager.shouldBlock("https://ad7.test/a", "https://site.test/"))
        assertTrue(file.readText().contains("ad20.test"))

        repository.preferences.value = BrowserPreferences(blockAds = true, blockListUrl = "http://insecure.test/l")
        assertTrue(manager.update().isFailure)
        scope.cancel()
    }
}
