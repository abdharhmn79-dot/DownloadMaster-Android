package com.downloadmaster.feature.videograbber

import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView

/** Connects a WebView to the catalog: watches its requests and scans its pages. */
class WebMediaSniffer(
    private val catalog: MediaCatalog,
    /** Private tabs keep their cookies in another profile. */
    private val cookies: (String) -> String? = { CookieManager.getInstance().getCookie(it) },
) {

    fun onPageStarted(url: String) = catalog.startPage(url)

    /** Called on WebView background threads, for the page and all of its iframes. Never blocks a request. */
    fun onRequest(request: WebResourceRequest, userAgent: String) {
        if (!request.method.equals("GET", ignoreCase = true)) return
        val url = request.url.toString()
        val sent = request.requestHeaders.orEmpty()
        val accept = sent.entries.firstOrNull { it.key.equals("Accept", true) }?.value.orEmpty()
        val type = when {
            accept.startsWith("video/") -> MediaType.VIDEO
            accept.startsWith("audio/") -> MediaType.AUDIO
            else -> null
        }
        if (type == null && MediaDetector.detect(url) == null) return
        val forwarded = sent.filterKeys { key -> listOf("Referer", "Origin").any { it.equals(key, true) } }
        catalog.add(url, headersFor(url, userAgent, catalog.state.value.pageUrl) + forwarded, type)
    }

    /** Must be called on the main thread. */
    fun scan(webView: WebView) {
        val page = webView.url?.takeIf { it.startsWith("http") } ?: return
        val userAgent = webView.settings.userAgentString
        webView.evaluateJavascript(PageScanner.SCRIPT) { result ->
            // The user may have moved on while the script ran.
            if (webView.url != page) return@evaluateJavascript
            val scan = PageScanner.parse(result) ?: return@evaluateJavascript
            catalog.describePage(page, scan.title, scan.posterUrl)
            scan.media.forEach { catalog.add(it.url, headersFor(it.url, userAgent, page), it.type) }
        }
    }

    private fun headersFor(url: String, userAgent: String, page: String): Map<String, String> = buildMap {
        if (userAgent.isNotBlank()) put("User-Agent", userAgent)
        if (page.startsWith("http")) put("Referer", page)
        cookies(url)?.let { put("Cookie", it) }
    }
}
