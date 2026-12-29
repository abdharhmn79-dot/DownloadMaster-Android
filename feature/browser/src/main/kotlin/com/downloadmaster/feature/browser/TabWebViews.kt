package com.downloadmaster.feature.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.downloadmaster.core.common.BrowserPreferences
import com.downloadmaster.core.common.SitePermissionKind
import com.downloadmaster.feature.videograbber.WebMediaSniffer
import java.io.ByteArrayInputStream

private const val MAX_LIVE = 6

/** The live WebViews, one per tab. Views beyond the limit are saved and rebuilt on demand. */
class TabWebViews(
    private val context: Context,
    private val model: BrowserViewModel,
    private val ui: PageUi,
) {
    private class Entry(val view: WebView, val sniffer: WebMediaSniffer, val private: Boolean)

    private val entries = LinkedHashMap<Long, Entry>(16, 0.75f, true)
    private val main = Handler(Looper.getMainLooper())
    private var activeId = -1L
    private val preferences: BrowserPreferences get() = model.preferences.value

    init {
        PrivateProfile.deleteLeftovers()
        // Requests made by service workers bypass the WebViewClient.
        ServiceWorkerController.getInstance().setServiceWorkerClient(serviceWorkers(private = false))
    }

    private fun serviceWorkers(private: Boolean) = object : ServiceWorkerClient() {
        override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
            val entry = synchronized(entries) { entries[activeId] }?.takeIf { it.private == private } ?: return null
            entry.sniffer.onRequest(request, userAgent)
            return null
        }
    }

    private var userAgent = ""

    fun peek(id: Long): WebView? = synchronized(entries) { entries[id] }?.view

    fun obtain(tab: Tab, load: Boolean = true, opener: String? = null): WebView {
        synchronized(entries) { entries[tab.id] }?.let { return it.view }
        val view = WebView(context)
        // The profile has to be chosen before the WebView is used for anything.
        if (tab.private) PrivateProfile.attach(view, serviceWorkers(private = true))
        val cookies: CookieManager = if (tab.private) PrivateProfile.cookieManager() else CookieManager.getInstance()
        val sniffer = WebMediaSniffer(model.catalogs.of(tab.id)) { cookies.getCookie(it) }
        configure(view, tab, sniffer, opener)
        synchronized(entries) { entries[tab.id] = Entry(view, sniffer, tab.private) }
        val saved = model.savedStates.remove(tab.id)
        if (load) {
            val restored = saved != null && view.restoreState(saved) != null
            if (!restored && tab.url.isNotEmpty()) view.loadUrl(tab.url)
        }
        trim(tab.id)
        return view
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure(view: WebView, tab: Tab, sniffer: WebMediaSniffer, opener: String?) {
        view.settings.apply {
            domStorageEnabled = true
            // Web content never gets at local files or other apps' content.
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            setSupportMultipleWindows(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            if (tab.private) cacheMode = WebSettings.LOAD_NO_CACHE
        }
        apply(view, tab.private, preferences)
        userAgent = view.settings.userAgentString
        view.webViewClient = PageClient(tab.id, sniffer, opener)
        view.webChromeClient = ChromeClient(tab.id, tab.private)
        view.setDownloadListener { url, agent, disposition, mimeType, _ ->
            val cookies = if (tab.private) PrivateProfile.cookieManager() else CookieManager.getInstance()
            // The session that could see the link is needed to fetch it.
            val headers = buildMap {
                cookies.getCookie(url)?.let { put("Cookie", it) }
                view.url?.takeIf { it.startsWith("http") }?.let { put("Referer", it) }
                if (!agent.isNullOrBlank()) put("User-Agent", agent)
            }
            model.onDownloadRequested(url, disposition, mimeType, headers)
        }
        view.setOnLongClickListener { onLongPress(view) }
    }

    private fun apply(view: WebView, private: Boolean, value: BrowserPreferences) {
        view.settings.javaScriptEnabled = value.javaScript
        view.settings.javaScriptCanOpenWindowsAutomatically = !value.blockPopups
        val cookies = if (private) PrivateProfile.cookieManager() else CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        cookies.setAcceptThirdPartyCookies(view, value.thirdPartyCookies)
    }

    fun applyPreferences(value: BrowserPreferences) {
        synchronized(entries) { entries.values.toList() }.forEach { apply(it.view, it.private, value) }
    }

    /** What a request for [url] made by this tab would carry. */
    fun downloadHeaders(id: Long, url: String): Map<String, String> {
        val entry = synchronized(entries) { entries[id] } ?: return emptyMap()
        val cookies = if (entry.private) PrivateProfile.cookieManager() else CookieManager.getInstance()
        return buildMap {
            cookies.getCookie(url)?.let { put("Cookie", it) }
            entry.view.url?.takeIf { it.startsWith("http") }?.let { put("Referer", it) }
            put("User-Agent", entry.view.settings.userAgentString)
        }
    }

    /** Only the visible tab keeps playing and running timers. */
    fun show(id: Long) {
        activeId = id
        synchronized(entries) { entries.entries.map { it.key to it.value.view } }.forEach { (tab, view) ->
            if (tab == id) view.onResume() else view.onPause()
        }
    }

    fun scan(id: Long) {
        synchronized(entries) { entries[id] }?.let { it.sniffer.scan(it.view) }
    }

    /** Destroys the views of tabs that no longer exist. */
    fun retain(ids: Set<Long>) {
        synchronized(entries) { entries.keys.filter { it !in ids } }.forEach(::destroy)
    }

    fun destroy(id: Long) {
        val entry = synchronized(entries) { entries.remove(id) } ?: return
        (entry.view.parent as? android.view.ViewGroup)?.removeView(entry.view)
        entry.view.stopLoading()
        entry.view.destroy()
    }

    private fun save(id: Long, view: WebView) {
        val bundle = android.os.Bundle()
        if (view.saveState(bundle) != null) model.savedStates[id] = bundle
    }

    private fun trim(keep: Long) {
        while (synchronized(entries) { entries.size } > MAX_LIVE) {
            val eldest = synchronized(entries) {
                entries.entries.first { it.key != keep && it.key != activeId }.let { it.key to it.value.view }
            }
            save(eldest.first, eldest.second)
            destroy(eldest.first)
        }
    }

    /** Called when the screen goes away: keep each tab's back stack, then free the views. */
    fun release() {
        synchronized(entries) { entries.entries.map { it.key to it.value.view } }.forEach { (id, view) ->
            save(id, view)
            destroy(id)
        }
    }

    private fun onLongPress(view: WebView): Boolean {
        val hit = view.hitTestResult
        return when (hit.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE, WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                val reply = Handler(Looper.getMainLooper()) { message: Message ->
                    message.data.getString("url")?.let(model::showLinkMenu)
                    true
                }
                view.requestFocusNodeHref(reply.obtainMessage())
                true
            }
            WebView.HitTestResult.IMAGE_TYPE -> {
                hit.extra?.let(model::showLinkMenu)
                true
            }
            else -> false
        }
    }

    private inner class PageClient(
        private val tabId: Long,
        private val sniffer: WebMediaSniffer,
        /** The page that opened this window, until its first load. */
        private var opener: String?,
    ) : WebViewClient() {
        @Volatile private var pageUrl = ""

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            val from = opener
            opener = null
            // A pop-up leading to an advertiser is closed again.
            if (from != null && model.blocker.shouldBlock(url, from)) {
                main.post { model.onPopupBlocked(tabId) }
                return
            }
            pageUrl = url
            sniffer.onPageStarted(url)
            model.onPageStarted(tabId, url)
        }

        override fun onPageFinished(view: WebView, url: String) {
            sniffer.scan(view)
            model.onPageFinished(tabId, url, view.title.orEmpty(), view.canGoBack(), view.canGoForward())
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            model.onUrlChanged(tabId, url, view.canGoBack(), view.canGoForward())
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            return when (UrlSafety.classify(url)) {
                // Redirects to advertisers that the user did not ask for are stopped.
                Navigation.LOAD -> {
                    val block = request.isForMainFrame && !request.hasGesture() &&
                        model.blocker.shouldBlock(url, pageUrl)
                    if (block) model.onBlocked(tabId)
                    block
                }
                Navigation.ASK_EXTERNAL -> {
                    if (request.hasGesture()) ui.openExternal(url)
                    true
                }
                Navigation.BLOCK -> true
            }
        }

        // Runs on a background thread for every resource of the page and its iframes.
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            if (!request.isForMainFrame && model.blocker.shouldBlock(request.url.toString(), pageUrl)) {
                model.onBlocked(tabId)
                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            }
            sniffer.onRequest(request, userAgent)
            return null
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            // Never continue past an invalid certificate.
            handler.cancel()
            model.notify(R.string.browser_ssl_error)
        }

        override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) {
            model.askCredentials(host, handler)
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            destroy(tabId)
            // Forget the address, or the screen would rebuild the view and load it again.
            model.goHome(tabId)
            model.notify(R.string.browser_page_crashed)
            return true
        }
    }

    private inner class ChromeClient(private val tabId: Long, private val private: Boolean) : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) = model.onProgress(tabId, newProgress)

        override fun onReceivedTitle(view: WebView, title: String?) {
            model.onTitle(tabId, view.url.orEmpty(), title.orEmpty())
        }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isUserGesture && preferences.blockPopups) {
                model.onBlocked(tabId)
                return false
            }
            val tab = model.openPopup(tabId) ?: return false
            val child = obtain(tab, load = false, opener = view.url.orEmpty())
            (resultMsg.obj as WebView.WebViewTransport).webView = child
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView) = model.closeTab(tabId)

        override fun onPermissionRequest(request: PermissionRequest) {
            val known = request.resources.mapNotNull { resource ->
                when (resource) {
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE -> resource to SitePermissionKind.CAMERA
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE -> resource to SitePermissionKind.MICROPHONE
                    PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID -> resource to SitePermissionKind.PROTECTED_MEDIA
                    else -> null
                }
            }
            val origin = UrlSafety.origin(request.origin.toString())
            if (known.isEmpty() || origin == null) return request.deny()
            model.requestPermission(private, origin, known.map { it.second }) { allowed ->
                if (allowed) request.grant(known.map { it.first }.toTypedArray()) else request.deny()
            }
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
            val site = UrlSafety.origin(origin) ?: return callback.invoke(origin, false, false)
            model.requestPermission(private, site, listOf(SitePermissionKind.LOCATION)) { allowed ->
                // The app, not the WebView, remembers the decision.
                callback.invoke(origin, allowed, false)
            }
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) = ui.enterFullscreen(view, callback)

        override fun onHideCustomView() = ui.exitFullscreen()

        override fun onShowFileChooser(
            webView: WebView,
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: FileChooserParams,
        ): Boolean = ui.chooseFiles(filePathCallback, fileChooserParams)
    }
}
