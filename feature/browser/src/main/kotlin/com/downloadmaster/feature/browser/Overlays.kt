package com.downloadmaster.feature.browser

import android.text.format.DateUtils
import android.webkit.CookieManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.downloadmaster.core.common.Bookmark
import com.downloadmaster.core.common.SitePermissionKind

@Composable
private fun Panel(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column {
            Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.browser_close))
                }
            }
            content()
        }
    }
}

@Composable
private fun LinkRow(title: String, url: String, onClick: () -> Unit, onDelete: (() -> Unit)? = null) {
    ListItem(
        headlineContent = { Text(title.ifBlank { url }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(url, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingContent = onDelete?.let { delete ->
            {
                IconButton(onClick = delete) { Icon(Icons.Outlined.Delete, stringResource(R.string.browser_delete)) }
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
internal fun StartPage(private: Boolean, bookmarks: List<Bookmark>, onOpen: (String) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Text(
            stringResource(if (private) R.string.browser_private_title else R.string.browser_start_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 24.dp),
        )
        Text(
            stringResource(if (private) R.string.browser_private_body else R.string.browser_start_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        LazyColumn {
            items(bookmarks, key = { it.id }) { LinkRow(it.title, it.url, onClick = { onOpen(it.url) }) }
        }
    }
}

@Composable
internal fun TabsOverlay(tabs: Tabs, viewModel: BrowserViewModel, onClose: () -> Unit) {
    Panel(stringResource(R.string.browser_tabs), onClose) {
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { viewModel.newTab(); onClose() }) {
                Text(stringResource(R.string.browser_new_tab))
            }
            TextButton(onClick = { viewModel.newTab(private = true); onClose() }) {
                Text(stringResource(R.string.browser_new_private))
            }
        }
        if (tabs.items.any { it.private }) {
            TextButton(onClick = viewModel::closeAllPrivate, modifier = Modifier.padding(horizontal = 12.dp)) {
                Text(stringResource(R.string.browser_close_private))
            }
        }
        LazyColumn {
            items(tabs.items, key = { it.id }) { tab ->
                val colors = if (tab.id == tabs.activeId) {
                    CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                } else {
                    CardDefaults.cardColors()
                }
                Card(
                    colors = colors,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                        .clickable { viewModel.selectTab(tab.id); onClose() },
                ) {
                    Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            val name = tab.title.ifBlank { tab.url.ifBlank { stringResource(R.string.browser_new_tab) } }
                            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (tab.private) {
                                Text(
                                    stringResource(R.string.browser_private_label),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                        IconButton(onClick = { viewModel.closeTab(tab.id) }) {
                            Icon(Icons.Outlined.Close, stringResource(R.string.browser_close_tab))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun LibraryOverlay(
    history: Boolean,
    viewModel: BrowserViewModel,
    onOpen: (String) -> Unit,
    onClose: () -> Unit,
) {
    val visits by viewModel.history.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    fun matches(title: String, url: String) = title.contains(query, true) || url.contains(query, true)

    Panel(stringResource(if (history) R.string.browser_history else R.string.browser_bookmarks), onClose) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            label = { Text(stringResource(R.string.browser_search)) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        if (history && visits.isNotEmpty()) {
            TextButton(
                onClick = {
                    if (confirmClear) viewModel.clearHistory()
                    confirmClear = !confirmClear
                },
                modifier = Modifier.padding(horizontal = 12.dp),
            ) {
                Text(stringResource(if (confirmClear) R.string.browser_confirm_clear else R.string.browser_clear_history))
            }
        }
        LazyColumn {
            if (history) {
                items(visits.filter { matches(it.title, it.url) }, key = { it.id }) { visit ->
                    LinkRow(visit.title, visit.url, { onOpen(visit.url) }) { viewModel.deleteHistory(visit.id) }
                }
            } else {
                items(bookmarks.filter { matches(it.title, it.url) }, key = { it.id }) { bookmark ->
                    LinkRow(bookmark.title, bookmark.url, { onOpen(bookmark.url) }) {
                        viewModel.removeBookmark(bookmark.url)
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsOverlay(
    viewModel: BrowserViewModel,
    url: String,
    private: Boolean,
    blocked: Int,
    onReload: () -> Unit,
    onClearCache: () -> Unit,
    onClose: () -> Unit,
) {
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val exceptions by viewModel.adExceptions.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val updating by viewModel.updatingList.collectAsStateWithLifecycle()
    var listUrl by remember(preferences.blockListUrl) { mutableStateOf(preferences.blockListUrl) }
    var cookieRevision by remember { mutableStateOf(0) }
    val cookies = remember(private) {
        if (private) PrivateProfile.cookieManager() else CookieManager.getInstance()
    }
    val names = remember(url, cookieRevision) { SystemActions.cookieNames(cookies, url) }
    val host = UrlSafety.host(url)
    val pad = Modifier.padding(horizontal = 16.dp)

    Panel(stringResource(R.string.browser_settings), onClose) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            SectionTitle(stringResource(R.string.browser_blocking))
            Toggle(R.string.browser_block_ads, preferences.blockAds) {
                viewModel.savePreferences(preferences.copy(blockAds = it))
            }
            Toggle(R.string.browser_block_popups, preferences.blockPopups) {
                viewModel.savePreferences(preferences.copy(blockPopups = it))
            }
            Text(stringResource(R.string.browser_blocked_count, blocked), pad)
            if (host.isNotEmpty()) {
                Toggle(R.string.browser_allow_site, host in exceptions) {
                    viewModel.setAdException(host, it)
                    onReload()
                }
            }
            exceptions.forEach { exception ->
                LinkRow(exception, stringResource(R.string.browser_exception), onClick = {}) {
                    viewModel.setAdException(exception, false)
                }
            }
            OutlinedTextField(
                value = listUrl,
                onValueChange = { listUrl = it },
                singleLine = true,
                label = { Text(stringResource(R.string.browser_list_url)) },
                textStyle = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                modifier = pad.fillMaxWidth(),
            )
            Row(pad) {
                TextButton(
                    onClick = { viewModel.savePreferences(preferences.copy(blockListUrl = listUrl.trim())) },
                    enabled = listUrl.trim() != preferences.blockListUrl && UrlSafety.isSecure(listUrl.trim()),
                ) { Text(stringResource(R.string.browser_save)) }
                TextButton(onClick = viewModel::updateBlockList, enabled = !updating) {
                    Text(stringResource(if (updating) R.string.browser_updating else R.string.browser_update_list))
                }
            }
            val updated = if (preferences.blockListUpdatedAt == 0L) {
                stringResource(R.string.browser_never)
            } else {
                DateUtils.getRelativeTimeSpanString(preferences.blockListUpdatedAt).toString()
            }
            Text(
                stringResource(R.string.browser_list_status, viewModel.blocker.filter.ruleCount, updated),
                style = MaterialTheme.typography.bodySmall,
                modifier = pad,
            )

            HorizontalDivider(Modifier.padding(top = 12.dp))
            SectionTitle(stringResource(R.string.browser_content))
            Toggle(R.string.browser_javascript, preferences.javaScript) {
                viewModel.savePreferences(preferences.copy(javaScript = it))
            }
            Toggle(R.string.browser_third_party, preferences.thirdPartyCookies) {
                viewModel.savePreferences(preferences.copy(thirdPartyCookies = it))
            }

            HorizontalDivider(Modifier.padding(top = 12.dp))
            SectionTitle(stringResource(R.string.browser_cookies))
            if (host.isNotEmpty()) {
                Text(stringResource(R.string.browser_cookie_count, host, names.size), pad)
                if (names.isNotEmpty()) {
                    Text(names.joinToString(), pad, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(
                    onClick = {
                        SystemActions.deleteSiteCookies(cookies, url)
                        cookieRevision++
                    },
                    enabled = names.isNotEmpty(),
                    modifier = pad,
                ) { Text(stringResource(R.string.browser_delete_site_cookies)) }
            }
            TextButton(
                onClick = {
                    SystemActions.deleteAllSiteData()
                    onClearCache()
                    cookieRevision++
                    viewModel.notify(R.string.browser_data_cleared)
                },
                modifier = pad,
            ) { Text(stringResource(R.string.browser_delete_all_data)) }

            HorizontalDivider(Modifier.padding(top = 12.dp))
            SectionTitle(stringResource(R.string.browser_permissions))
            if (permissions.isEmpty()) Text(stringResource(R.string.browser_no_permissions), pad)
            permissions.forEach { permission ->
                val state = stringResource(
                    if (permission.allowed) R.string.browser_allowed else R.string.browser_denied,
                )
                LinkRow("${stringResource(permission.kind.label())} · $state", permission.origin, onClick = {}) {
                    viewModel.deletePermission(permission)
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun Toggle(label: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(label)) },
        trailingContent = { Switch(checked, onCheckedChange = onChange) },
    )
}

internal fun SitePermissionKind.label(): Int = when (this) {
    SitePermissionKind.LOCATION -> R.string.permission_location
    SitePermissionKind.CAMERA -> R.string.permission_camera
    SitePermissionKind.MICROPHONE -> R.string.permission_microphone
    SitePermissionKind.PROTECTED_MEDIA -> R.string.permission_protected_media
}
