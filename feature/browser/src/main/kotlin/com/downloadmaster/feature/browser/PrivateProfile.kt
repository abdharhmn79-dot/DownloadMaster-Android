package com.downloadmaster.feature.browser

import android.webkit.CookieManager
import android.webkit.ServiceWorkerClient
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

private const val PREFIX = "private-"

/**
 * Private tabs use a separate WebView profile with its own cookies and site storage.
 * Without that support private tabs are unavailable rather than only looking private.
 */
object PrivateProfile {
    val supported: Boolean get() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    private var name: String? = null
    private var cleaned = false

    private fun current(): String = name ?: (PREFIX + System.currentTimeMillis()).also { name = it }

    /** Must be the first call made on a new private WebView. */
    fun attach(webView: WebView, serviceWorkers: ServiceWorkerClient) {
        deleteLeftovers()
        val profile = ProfileStore.getInstance().getOrCreateProfile(current())
        WebViewCompat.setProfile(webView, profile.name)
        profile.serviceWorkerController.setServiceWorkerClient(serviceWorkers)
    }

    fun cookieManager(): CookieManager = ProfileStore.getInstance().getOrCreateProfile(current()).cookieManager

    /** Called when the last private tab closes. */
    fun wipe() {
        val used = name ?: return
        ProfileStore.getInstance().getProfile(used)?.let { profile ->
            profile.cookieManager.removeAllCookies(null)
            profile.webStorage.deleteAllData()
            profile.geolocationPermissions.clearAll()
        }
        name = null
    }

    /** A profile can only be deleted before it is loaded, so old ones go at the next start. */
    fun deleteLeftovers() {
        if (cleaned || !supported) return
        cleaned = true
        val store = ProfileStore.getInstance()
        store.allProfileNames.filter { it.startsWith(PREFIX) && it != name }.forEach {
            runCatching { store.deleteProfile(it) }
        }
    }
}
