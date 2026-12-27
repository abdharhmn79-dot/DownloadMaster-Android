package com.downloadmaster.feature.downloads

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.downloadmaster.core.common.Download
import com.downloadmaster.core.common.DownloadStatus
import com.downloadmaster.core.designsystem.EmptyState
import com.downloadmaster.core.designsystem.SegmentedBar
import com.downloadmaster.core.security.UrlRejection

@Composable
fun DownloadsScreen(modifier: Modifier = Modifier, viewModel: DownloadsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val dialog by viewModel.dialog.collectAsStateWithLifecycle()

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Text(
                stringResource(R.string.downloads_title),
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
            Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DownloadFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = state.filter == filter,
                        onClick = { viewModel.select(filter) },
                        label = { Text(stringResource(filter.label())) },
                    )
                }
            }
            if (!state.loading && state.items.isEmpty()) {
                EmptyState(
                    Icons.Outlined.Download,
                    stringResource(R.string.downloads_empty_title),
                    stringResource(R.string.downloads_empty_body),
                )
            } else {
                LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
                    items(state.items, key = { it.id }) { download ->
                        DownloadRow(download, onRemove = { viewModel.remove(download.id) })
                        HorizontalDivider()
                    }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = viewModel::openDialog,
            icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
            text = { Text(stringResource(R.string.downloads_add)) },
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
        )
    }
    dialog?.let { AddDownloadDialog(it, onSubmit = viewModel::submit, onDismiss = viewModel::closeDialog) }
}

@Composable
private fun DownloadRow(download: Download, onRemove: () -> Unit) {
    val context = LocalContext.current
    val size = download.totalBytes?.let { Formatter.formatShortFileSize(context, it) }
        ?: stringResource(R.string.downloads_unknown_size)
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(download.fileName, maxLines = 2, overflow = TextOverflow.Ellipsis)
            SegmentedBar(download.progress)
            Text(
                stringResource(R.string.downloads_row_meta, stringResource(download.status.label()), size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Outlined.Delete, stringResource(R.string.downloads_remove))
        }
    }
}

@Composable
private fun AddDownloadDialog(state: AddDialogState, onSubmit: (String) -> Unit, onDismiss: () -> Unit) {
    var url by rememberSaveable { mutableStateOf("") }
    val error = state.error
    AlertDialog(
        onDismissRequest = { if (!state.busy) onDismiss() },
        title = { Text(stringResource(R.string.downloads_add)) },
        text = {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                enabled = !state.busy,
                singleLine = true,
                label = { Text(stringResource(R.string.downloads_url)) },
                textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
                isError = error != null,
                supportingText = error?.let { { Text(stringResource(it.message())) } },
            )
        },
        confirmButton = {
            TextButton(onClick = { onSubmit(url) }, enabled = !state.busy && url.isNotBlank()) {
                Text(stringResource(if (state.busy) R.string.downloads_checking else R.string.downloads_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !state.busy) {
                Text(stringResource(R.string.downloads_cancel))
            }
        },
    )
}

private fun DownloadFilter.label() = when (this) {
    DownloadFilter.ALL -> R.string.downloads_filter_all
    DownloadFilter.UNFINISHED -> R.string.downloads_filter_unfinished
    DownloadFilter.COMPLETED -> R.string.downloads_filter_completed
}

private fun DownloadStatus.label() = when (this) {
    DownloadStatus.QUEUED -> R.string.status_queued
    DownloadStatus.DOWNLOADING -> R.string.status_downloading
    DownloadStatus.PAUSED -> R.string.status_paused
    DownloadStatus.COMPLETED -> R.string.status_completed
    DownloadStatus.FAILED -> R.string.status_failed
}

private fun UrlRejection.message() = when (this) {
    UrlRejection.EMPTY -> R.string.url_empty
    UrlRejection.INVALID -> R.string.url_invalid
    UrlRejection.UNSUPPORTED_SCHEME -> R.string.url_scheme
    UrlRejection.TORRENT -> R.string.url_torrent
}
