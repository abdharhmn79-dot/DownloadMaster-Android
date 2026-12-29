package com.downloadmaster.feature.videograbber

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class DetectedMedia(
    val url: String,
    val type: MediaType?,
    /** What the page sent, needed to fetch the same resource. */
    val headers: Map<String, String>,
)

data class CatalogState(
    val pageUrl: String = "",
    val title: String = "",
    val thumbnailUrl: String? = null,
    val items: List<DetectedMedia> = emptyList(),
)

private const val MAX_ITEMS = 60

/** Media seen on one tab's page. Filled from WebView threads, read by the grabber screen. */
class MediaCatalog {
    private val mutableState = MutableStateFlow(CatalogState())
    val state = mutableState.asStateFlow()
    private val hidden = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    fun startPage(url: String) {
        hidden.clear()
        mutableState.value = CatalogState(pageUrl = url)
    }

    fun describePage(url: String, title: String, thumbnailUrl: String?) {
        mutableState.update {
            it.copy(pageUrl = url, title = title.ifBlank { it.title }, thumbnailUrl = thumbnailUrl ?: it.thumbnailUrl)
        }
    }

    /** [type] comes from the page or request when the address alone does not show it. */
    fun add(url: String, headers: Map<String, String>, type: MediaType? = null) {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return
        if (MediaDetector.isSegment(url) || url in hidden) return
        val kind = MediaDetector.detect(url) ?: type ?: return
        insert(DetectedMedia(url, kind, headers))
    }

    /** A link typed by the user is analyzed whatever it looks like. */
    fun addManual(url: String) = insert(DetectedMedia(url, MediaDetector.detect(url), emptyMap()))

    /** Drops playlists that another playlist already lists. */
    fun hide(urls: Collection<String>) {
        hidden.addAll(urls)
        mutableState.update { state -> state.copy(items = state.items.filter { it.url !in urls }) }
    }

    private fun insert(media: DetectedMedia) {
        mutableState.update { state ->
            if (state.items.size >= MAX_ITEMS || state.items.any { it.url == media.url }) {
                state
            } else {
                // Playlists and manifests first: they carry the quality choices.
                val items = (state.items + media).sortedBy { it.type != MediaType.STREAM_PLAYLIST }
                state.copy(items = items)
            }
        }
    }
}

/** One catalog per browser tab, so background tabs never mix into the visible one. */
@Singleton
class MediaCatalogs @Inject constructor() {
    private val byTab = java.util.concurrent.ConcurrentHashMap<Long, MediaCatalog>()
    private val current = MutableStateFlow(MediaCatalog())
    val active = current.asStateFlow()

    fun of(tab: Long): MediaCatalog = byTab.getOrPut(tab) { MediaCatalog() }

    fun select(tab: Long) {
        current.value = of(tab)
    }

    fun remove(tab: Long) {
        byTab.remove(tab)
    }
}
