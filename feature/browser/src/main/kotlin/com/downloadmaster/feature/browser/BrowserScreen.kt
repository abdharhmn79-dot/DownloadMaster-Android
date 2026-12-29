package com.downloadmaster.feature.browser

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.downloadmaster.feature.videograbber.GrabberScreen
import kotlinx.coroutines.delay

enum class Overlay { NONE, TABS, BOOKMARKS, HISTORY, SETTINGS, MEDIA }

private fun Context.findActivity(): Activity =
    generateSequence(this) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().first()

@Composable
fun BrowserScreen(
    onOpenDownloads: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: BrowserViewModel = hiltViewModel(),
) {
    val loadedTabs by viewModel.tabs.collectAsStateWithLifecycle()
    val tabs = loadedTabs ?: return
    val active = tabs.active
    val pages by viewModel.pages.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val media by viewModel.media.collectAsStateWithLifecycle()
    val downloadCount by viewModel.activeDownloads.collectAsStateWithLifecycle()
    val page = pages[active.id] ?: TabPage()

    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val focus = LocalFocusManager.current
    var overlay by rememberSaveable { mutableStateOf(Overlay.NONE) }
    var menuOpen by remember { mutableStateOf(false) }
    var externalUrl by remember { mutableStateOf<String?>(null) }
    var inFullscreen by remember { mutableStateOf(false) }

    val fullscreen = remember(activity) { Fullscreen(activity) }
    var fileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
        fileCallback = null
    }
    val ui = remember(activity) {
        object : PageUi {
            override fun enterFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) {
                fullscreen.enter(view, callback)
                inFullscreen = fullscreen.active
            }

            override fun exitFullscreen() {
                fullscreen.exit()
                inFullscreen = false
            }

            override fun chooseFiles(
                callback: ValueCallback<Array<Uri>>,
                params: WebChromeClient.FileChooserParams,
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                return runCatching { chooser.launch(params.createIntent()) }
                    .onFailure { fileCallback = null }
                    .isSuccess
            }

            override fun openExternal(url: String) {
                externalUrl = url
            }
        }
    }
    val web = remember(activity) { TabWebViews(activity, viewModel, ui) }
    DisposableEffect(web) {
        onDispose {
            ui.exitFullscreen()
            web.release()
        }
    }

    val view = if (active.url.isNotEmpty() || web.peek(active.id) != null) web.obtain(active) else null
    val ids = tabs.items.map { it.id }.toSet()
    LaunchedEffect(ids) { web.retain(ids) }
    LaunchedEffect(active.id, view) { web.show(active.id) }
    LaunchedEffect(preferences) { web.applyPreferences(preferences) }
    // Players often set their sources after the page has loaded.
    LaunchedEffect(active.id) {
        while (true) {
            delay(3_000)
            web.scan(active.id)
        }
    }
    DisposableEffect(active.private) {
        SystemActions.setSecureWindow(activity, active.private)
        onDispose { SystemActions.setSecureWindow(activity, false) }
    }

    fun open(url: String) {
        focus.clearFocus()
        overlay = Overlay.NONE
        val existing = web.peek(active.id)
        viewModel.load(active.id, url)
        existing?.loadUrl(url)
    }

    // The last registered handler wins.
    BackHandler(enabled = page.canGoBack) { view?.goBack() }
    BackHandler(enabled = overlay != Overlay.NONE) { overlay = Overlay.NONE }
    BackHandler(enabled = inFullscreen) { ui.exitFullscreen() }

    var address by remember(active.id, active.url) { mutableStateOf(active.url) }
    val bookmarked = bookmarks.any { it.url == UrlSafety.withoutCredentials(active.url) }
    val loading = page.progress < 100

    Surface(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Surface(
                    color = if (active.private) MaterialTheme.colorScheme.surfaceVariant
                    else MaterialTheme.colorScheme.surface,
                ) {
                    Column {
                        Row(
                            Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = address,
                                onValueChange = { address = it },
                                singleLine = true,
                                placeholder = {
                                    Text(
                                        stringResource(
                                            if (active.private) R.string.browser_address_private
                                            else R.string.browser_address,
                                        ),
                                    )
                                },
                                leadingIcon = if (active.url.isEmpty()) {
                                    null
                                } else {
                                    { SecurityIcon(active.url) }
                                },
                                trailingIcon = {
                                    IconButton(
                                        onClick = { if (loading) view?.stopLoading() else view?.reload() },
                                        enabled = view != null,
                                    ) {
                                        if (loading) {
                                            Icon(Icons.Outlined.Close, stringResource(R.string.browser_stop))
                                        } else {
                                            Icon(Icons.Outlined.Refresh, stringResource(R.string.browser_reload))
                                        }
                                    }
                                },
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    textDirection = TextDirection.ContentOrLtr,
                                ),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(
                                    onGo = { AddressResolver.resolve(address)?.let(::open) },
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { overlay = Overlay.TABS }) {
                                Surface(
                                    shape = MaterialTheme.shapes.extraSmall,
                                    border = BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface),
                                ) {
                                    Text(tabs.items.size.toString(), Modifier.padding(horizontal = 6.dp))
                                }
                            }
                            Box {
                                IconButton(onClick = { menuOpen = true }) {
                                    Icon(Icons.Outlined.MoreVert, stringResource(R.string.browser_menu))
                                }
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                    @Composable
                                    fun item(label: String, enabled: Boolean = true, action: () -> Unit) {
                                        DropdownMenuItem(
                                            text = { Text(label) },
                                            enabled = enabled,
                                            onClick = { menuOpen = false; action() },
                                        )
                                    }
                                    val onPage = active.url.isNotEmpty()
                                    item(stringResource(R.string.browser_new_tab)) { viewModel.newTab() }
                                    item(stringResource(R.string.browser_new_private)) {
                                        viewModel.newTab(private = true)
                                    }
                                    item(stringResource(R.string.browser_bookmarks)) { overlay = Overlay.BOOKMARKS }
                                    item(stringResource(R.string.browser_history)) { overlay = Overlay.HISTORY }
                                    item(stringResource(R.string.browser_downloads, downloadCount)) { onOpenDownloads() }
                                    item(stringResource(R.string.browser_share), onPage) {
                                        SystemActions.share(activity, active.url, active.title)
                                    }
                                    item(stringResource(R.string.browser_copy), onPage) {
                                        SystemActions.copy(activity, active.url)
                                        viewModel.notify(R.string.browser_copied)
                                    }
                                    item(stringResource(R.string.browser_save_pdf), view != null) {
                                        view?.let { SystemActions.saveAsPdf(activity, it) }
                                    }
                                    item(
                                        stringResource(
                                            if (preferences.blockAds) R.string.browser_ads_on
                                            else R.string.browser_ads_off,
                                        ),
                                    ) {
                                        viewModel.savePreferences(preferences.copy(blockAds = !preferences.blockAds))
                                        view?.reload()
                                    }
                                    item(stringResource(R.string.browser_settings)) { overlay = Overlay.SETTINGS }
                                }
                            }
                        }
                        if (loading) {
                            LinearProgressIndicator(
                                progress = { page.progress / 100f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                    if (view != null) {
                        AndroidView(
                            factory = { FrameLayout(it) },
                            update = { host ->
                                if (host.getChildAt(0) !== view) {
                                    host.removeAllViews()
                                    (view.parent as? ViewGroup)?.removeView(view)
                                    host.addView(
                                        view,
                                        FrameLayout.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                        ),
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        StartPage(active.private, bookmarks, onOpen = ::open)
                    }
                    if (media.items.isNotEmpty() && view != null) {
                        ExtendedFloatingActionButton(
                            onClick = { overlay = Overlay.MEDIA },
                            icon = { Icon(Icons.Outlined.Download, contentDescription = null) },
                            text = { Text(stringResource(R.string.browser_media_count, media.items.size)) },
                            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    IconButton(onClick = { view?.goBack() }, enabled = page.canGoBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.browser_back))
                    }
                    IconButton(onClick = { view?.goForward() }, enabled = page.canGoForward) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowForward, stringResource(R.string.browser_forward))
                    }
                    IconButton(
                        onClick = {
                            web.destroy(active.id)
                            viewModel.goHome(active.id)
                        },
                        enabled = view != null,
                    ) {
                        Icon(Icons.Outlined.Home, stringResource(R.string.browser_home))
                    }
                    IconButton(onClick = viewModel::toggleBookmark, enabled = active.url.isNotEmpty()) {
                        Icon(
                            if (bookmarked) Icons.Filled.Star else Icons.Outlined.StarBorder,
                            stringResource(if (bookmarked) R.string.browser_unbookmark else R.string.browser_bookmark),
                        )
                    }
                    IconButton(onClick = { web.scan(active.id); overlay = Overlay.MEDIA }) {
                        Icon(Icons.Outlined.VideoLibrary, stringResource(R.string.browser_media))
                    }
                }
            }

            when (overlay) {
                Overlay.NONE -> Unit
                Overlay.TABS -> TabsOverlay(tabs, viewModel, onClose = { overlay = Overlay.NONE })
                Overlay.BOOKMARKS -> LibraryOverlay(false, viewModel, ::open, onClose = { overlay = Overlay.NONE })
                Overlay.HISTORY -> LibraryOverlay(true, viewModel, ::open, onClose = { overlay = Overlay.NONE })
                Overlay.SETTINGS -> SettingsOverlay(
                    viewModel = viewModel,
                    url = active.url,
                    private = active.private,
                    blocked = page.blocked,
                    onReload = { view?.reload() },
                    onClearCache = { view?.clearCache(true) },
                    onClose = { overlay = Overlay.NONE },
                )
                Overlay.MEDIA -> GrabberScreen(onClose = { overlay = Overlay.NONE })
            }
        }
    }

    BrowserDialogs(
        viewModel = viewModel,
        activity = activity,
        externalUrl = externalUrl,
        onExternalDone = { externalUrl = null },
        headersFor = { web.downloadHeaders(active.id, it) },
    )
}

@Composable
private fun SecurityIcon(url: String) {
    val safe = UrlSafety.isSecure(url) && !UrlSafety.isSuspicious(url)
    Icon(
        if (safe) Icons.Outlined.Lock else Icons.Outlined.Warning,
        stringResource(if (safe) R.string.browser_secure else R.string.browser_insecure),
        tint = if (safe) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
    )
}
