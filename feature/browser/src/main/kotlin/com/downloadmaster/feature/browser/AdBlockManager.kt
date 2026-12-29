package com.downloadmaster.feature.browser

import com.downloadmaster.core.common.BlockListUpdater
import com.downloadmaster.core.common.BrowserRepository
import com.downloadmaster.core.common.WebTextFetcher
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val STALE_AFTER = 7L * 24 * 60 * 60 * 1000
private const val MINIMUM_RULES = 10

/** Keeps the parsed filter and the current settings ready for WebView background threads. */
class AdBlockManager(
    private val file: File,
    private val repository: BrowserRepository,
    private val fetcher: WebTextFetcher,
    scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) : BlockListUpdater {
    @Volatile var filter: AdFilter = AdFilter.parse()
        private set
    @Volatile private var enabled = false
    @Volatile private var exceptions: Set<String> = emptySet()
    private val updating = Mutex()

    init {
        scope.launch(Dispatchers.IO) { if (file.isFile) filter = AdFilter.parse(file.readText()) }
        scope.launch { repository.preferences.collect { enabled = it.blockAds } }
        scope.launch { repository.adExceptions.collect { exceptions = it.toSet() } }
    }

    /** True if a request from the page should be dropped. Safe to call from any thread. */
    fun shouldBlock(requestUrl: String, pageUrl: String): Boolean {
        if (!enabled) return false
        val page = UrlSafety.host(pageUrl)
        if (page in exceptions) return false
        return filter.blocks(UrlSafety.host(requestUrl), page)
    }

    /** Downloads the subscribed list. A failed or implausible download keeps the old one. */
    suspend fun update(): Result<Int> = updating.withLock {
        val preferences = repository.preferences.first()
        val address = preferences.blockListUrl
        if (!UrlSafety.isSecure(address)) return Result.failure(IOException("The list address must use https"))
        fetcher.fetchText(address).mapCatching { text ->
            withContext(Dispatchers.IO) {
                val parsed = AdFilter.parse(text)
                if (parsed.ruleCount - AdFilter.builtIn.size < MINIMUM_RULES) throw IOException("This is not a block list")
                file.parentFile?.mkdirs()
                val temporary = File(file.path + ".tmp")
                temporary.writeText(text)
                if (!temporary.renameTo(file)) throw IOException("Cannot save the list")
                filter = parsed
                parsed.ruleCount
            }
        }.onSuccess {
            repository.savePreferences(repository.preferences.first().copy(blockListUpdatedAt = clock()))
        }
    }

    override suspend fun updateIfStale() {
        val preferences = repository.preferences.first()
        if (preferences.blockAds && clock() - preferences.blockListUpdatedAt > STALE_AFTER) update()
    }
}
