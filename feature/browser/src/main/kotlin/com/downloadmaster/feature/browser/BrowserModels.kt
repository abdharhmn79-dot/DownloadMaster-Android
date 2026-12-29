package com.downloadmaster.feature.browser

import android.net.Uri
import android.view.View
import android.webkit.HttpAuthHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import com.downloadmaster.core.common.SitePermissionKind

data class TabPage(
    val progress: Int = 100,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val blocked: Int = 0,
)

class PermissionPrompt(
    val origin: String,
    val kinds: List<SitePermissionKind>,
    /** The user already allowed this site; only Android's own permission may still be needed. */
    val preApproved: Boolean,
    val canRemember: Boolean,
    val answer: (Boolean) -> Unit,
)

class AuthPrompt(val host: String, val handler: HttpAuthHandler)

data class PendingDownload(
    val url: String,
    val fileName: String,
    /** Set only when the server named the file; otherwise the engine chooses. */
    val suggestedName: String?,
    val mimeType: String?,
    val headers: Map<String, String>,
)

/** Things only the visible screen can do for a page. */
interface PageUi {
    fun enterFullscreen(view: View, callback: WebChromeClient.CustomViewCallback)
    fun exitFullscreen()
    fun chooseFiles(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean
    fun openExternal(url: String)
}
