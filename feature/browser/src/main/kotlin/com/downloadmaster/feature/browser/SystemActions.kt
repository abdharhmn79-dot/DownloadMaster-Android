package com.downloadmaster.feature.browser

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.print.PrintAttributes
import android.print.PrintManager
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.FrameLayout

/** Calls into Android that the browser's menu needs. */
object SystemActions {
    fun share(context: Context, url: String, title: String) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, url)
            .putExtra(Intent.EXTRA_SUBJECT, title)
        context.startActivity(Intent.createChooser(send, null))
    }

    fun copy(context: Context, url: String) {
        context.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("link", url))
    }

    /** Opens the system print dialog, where "Save as PDF" writes the file. Needs an Activity context. */
    fun saveAsPdf(activity: Context, view: WebView) {
        val name = view.title?.ifBlank { null } ?: "page"
        activity.getSystemService(PrintManager::class.java)
            .print(name, view.createPrintDocumentAdapter(name), PrintAttributes.Builder().build())
    }

    /** For mailto:, tel: and the like, after the user asked for it. */
    fun openExternal(context: Context, url: String): Boolean = try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    /** Stops screenshots and the recent-apps preview while a private tab is shown. */
    fun setSecureWindow(activity: Activity, secure: Boolean) {
        if (secure) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    fun cookieNames(cookies: CookieManager, url: String): List<String> =
        cookies.getCookie(url).orEmpty().split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }

    fun deleteSiteCookies(cookies: CookieManager, url: String) {
        val header = cookies.getCookie(url) ?: return
        UrlSafety.expiredCookies(header, UrlSafety.host(url)).forEach { cookies.setCookie(url, it) }
        cookies.flush()
    }

    fun deleteAllSiteData() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
    }
}

/** Shows a page's full-screen video on top of the whole window. */
class Fullscreen(private val activity: Activity) {
    private var view: View? = null
    private var callback: WebChromeClient.CustomViewCallback? = null
    private var orientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    val active: Boolean get() = view != null

    fun enter(content: View, onHidden: WebChromeClient.CustomViewCallback) {
        if (view != null) return onHidden.onCustomViewHidden()
        view = content
        callback = onHidden
        content.setBackgroundColor(Color.BLACK)
        (activity.window.decorView as ViewGroup).addView(
            content,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        orientation = activity.requestedOrientation
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
        systemBars(false)
    }

    fun exit() {
        val content = view ?: return
        view = null
        (activity.window.decorView as ViewGroup).removeView(content)
        activity.requestedOrientation = orientation
        systemBars(true)
        callback?.onCustomViewHidden()
        callback = null
    }

    @Suppress("DEPRECATION")
    private fun systemBars(visible: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val controller = activity.window.insetsController ?: return
            if (visible) controller.show(WindowInsets.Type.systemBars()) else controller.hide(WindowInsets.Type.systemBars())
        } else {
            activity.window.decorView.systemUiVisibility = if (visible) {
                View.SYSTEM_UI_FLAG_VISIBLE
            } else {
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            }
        }
    }
}
