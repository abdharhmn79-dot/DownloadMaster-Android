package com.downloadmaster.feature.browser

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.downloadmaster.core.designsystem.EmptyState

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(modifier: Modifier = Modifier, viewModel: BrowserViewModel = hiltViewModel()) {
    val pending by viewModel.pending.collectAsStateWithLifecycle()
    val result by viewModel.resultMessage.collectAsStateWithLifecycle()
    var address by remember { mutableStateOf(viewModel.currentUrl) }
    var pageUrl by remember { mutableStateOf(viewModel.currentUrl) }
    var loadProgress by remember { mutableIntStateOf(100) }
    var canGoBack by remember { mutableStateOf(false) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    val focus = LocalFocusManager.current

    fun open() {
        val url = AddressResolver.resolve(address) ?: return
        focus.clearFocus()
        pageUrl = url
        viewModel.currentUrl = url
        webView?.loadUrl(url)
    }

    BackHandler(enabled = canGoBack) { webView?.goBack() }

    Column(modifier.fillMaxSize()) {
        OutlinedTextField(
            value = address,
            onValueChange = { address = it },
            singleLine = true,
            placeholder = { Text(stringResource(R.string.browser_address)) },
            textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.ContentOrLtr),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { open() }),
            trailingIcon = {
                IconButton(onClick = { webView?.reload() }) {
                    Icon(Icons.Outlined.Refresh, stringResource(R.string.browser_reload))
                }
            },
            modifier = Modifier.fillMaxWidth().padding(12.dp),
        )
        if (loadProgress < 100) {
            LinearProgressIndicator(progress = { loadProgress / 100f }, modifier = Modifier.fillMaxWidth())
        }
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        webViewClient = object : WebViewClient() {
                            // Anything that is not a web page (magnet, intent, file) is blocked.
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                                request.url.scheme?.lowercase() !in setOf("http", "https")

                            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                                address = url
                                pageUrl = url
                                viewModel.currentUrl = url
                                canGoBack = view.canGoBack()
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView, newProgress: Int) {
                                loadProgress = newProgress
                            }
                        }
                        setDownloadListener { url, userAgent, disposition, mimeType, _ ->
                            // The session that could see the link is needed to fetch it.
                            val headers = buildMap {
                                CookieManager.getInstance().getCookie(url)?.let { put("Cookie", it) }
                                this@apply.url?.takeIf { it.startsWith("http") }?.let { put("Referer", it) }
                                if (!userAgent.isNullOrBlank()) put("User-Agent", userAgent)
                            }
                            viewModel.onDownloadRequested(url, disposition, mimeType, headers)
                        }
                        if (viewModel.currentUrl.isNotEmpty()) loadUrl(viewModel.currentUrl)
                        webView = this
                    }
                },
                onRelease = { it.destroy() },
            )
            if (pageUrl.isEmpty()) {
                EmptyState(
                    Icons.Outlined.Language,
                    stringResource(R.string.browser_start_title),
                    stringResource(R.string.browser_start_body),
                    Modifier.background(MaterialTheme.colorScheme.background),
                )
            }
        }
    }

    pending?.let { request ->
        AlertDialog(
            onDismissRequest = viewModel::dismissPending,
            title = { Text(stringResource(R.string.browser_confirm_title)) },
            text = { Text(request.fileName) },
            confirmButton = {
                TextButton(onClick = viewModel::confirmPending) { Text(stringResource(R.string.browser_add)) }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissPending) { Text(stringResource(R.string.browser_cancel)) }
            },
        )
    }
    result?.let { message ->
        AlertDialog(
            onDismissRequest = viewModel::dismissResult,
            text = { Text(stringResource(message)) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissResult) { Text(stringResource(R.string.browser_ok)) }
            },
        )
    }
}
