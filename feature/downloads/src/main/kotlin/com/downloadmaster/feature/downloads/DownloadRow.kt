package com.downloadmaster.feature.downloads

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.downloadmaster.core.common.Download
import com.downloadmaster.core.common.DownloadError
import com.downloadmaster.core.common.DownloadPriority
import com.downloadmaster.core.common.DownloadStatus
import com.downloadmaster.core.common.Segment
import com.downloadmaster.core.designsystem.SegmentedBar

@Composable
internal fun DownloadRow(item: DownloadItem, viewModel: DownloadsViewModel, onOpen: (String) -> Unit) {
    val download = item.download
    val live = item.live
    val context = LocalContext.current
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)

    var expanded by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val done = live?.downloadedBytes ?: download.downloadedBytes
    val total = download.totalBytes
    val liveParts = live?.takeIf { it.partsTotal > 0 }
    val partsTotal = liveParts?.partsTotal ?: download.partsTotal
    val partsDone = liveParts?.partsDone ?: download.partsDone
    val fraction = when {
        download.status == DownloadStatus.COMPLETED -> 1f
        partsTotal > 0 -> (partsDone.toFloat() / partsTotal).coerceIn(0f, 1f)
        total != null && total > 0 -> (done.toFloat() / total).coerceIn(0f, 1f)
        else -> 0f
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodySmall

    Row(
        Modifier.fillMaxWidth()
            .clickable { expanded = !expanded }
            .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(download.fileName, maxLines = 2, overflow = TextOverflow.Ellipsis)
            SegmentedBar(fraction)
            Text(
                stringResource(
                    R.string.downloads_progress,
                    stringResource(download.status.label()),
                    size(done),
                    total?.let(::size) ?: stringResource(R.string.downloads_unknown_size),
                    (fraction * 100).toInt(),
                ),
                style = small,
                color = muted,
            )
            if (live != null) {
                val eta = live.etaSeconds(total)?.let(DateUtils::formatElapsedTime) ?: "—"
                Text(
                    stringResource(
                        R.string.downloads_speed,
                        size(live.bytesPerSecond),
                        eta,
                        live.activeConnections,
                        if (live.partsTotal > 0) maxOf(download.connections, live.activeConnections) else live.segments.size,
                    ),
                    style = small,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (partsTotal > 0 && download.status != DownloadStatus.COMPLETED) {
                Text(stringResource(R.string.downloads_stream_parts, partsDone, partsTotal), style = small, color = muted)
            }
            // A finished download may still carry a note, such as tracks saved as two files.
            if (download.status == DownloadStatus.COMPLETED) {
                download.errorDetail?.let { Text(stringResource(R.string.downloads_two_files), style = small) }
            }
            download.error?.let {
                Text(stringResource(it.message()), style = small, color = MaterialTheme.colorScheme.error)
            }
            if (expanded) {
                Details(download, live?.segments, viewModel)
            }
        }
        RowMenu(download, viewModel, onOpen, onDelete = { confirmDelete = true })
    }

    if (confirmDelete) {
        var deleteFile by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.action_delete)) },
            text = {
                Column {
                    Text(download.fileName)
                    if (download.finalPath != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(deleteFile, onCheckedChange = { deleteFile = it })
                            Text(stringResource(R.string.downloads_delete_file))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.delete(download.id, deleteFile); confirmDelete = false }) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.downloads_cancel)) }
            },
        )
    }
}

@Composable
private fun Details(download: Download, liveSegments: List<Segment>?, viewModel: DownloadsViewModel) {
    val context = LocalContext.current
    var saved by remember { mutableStateOf(emptyList<Segment>()) }
    LaunchedEffect(download.id, download.status) { saved = viewModel.segments(download.id) }
    val segments = liveSegments ?: saved
    val small = MaterialTheme.typography.bodySmall

    download.startedAt?.let {
        val time = DateUtils.formatDateTime(context, it, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
        Text(stringResource(R.string.downloads_started, time), style = small)
    }
    if (segments.isNotEmpty()) {
        Text(stringResource(R.string.downloads_parts, segments.size), style = small)
        segments.forEach { segment ->
            val length = segment.length
            val part = if (length != null && length > 0) segment.downloaded.toFloat() / length else 0f
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${segment.index + 1}", style = small)
                SegmentedBar(part, Modifier.weight(1f), segments = 10)
            }
        }
    }
    download.errorDetail?.let { Text(it, style = small) }
}

@Composable
private fun RowMenu(
    download: Download,
    viewModel: DownloadsViewModel,
    onOpen: (String) -> Unit,
    onDelete: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val status = download.status
    val id = download.id

    @Composable
    fun item(label: Int, action: () -> Unit) {
        DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = { open = false; action() })
    }

    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Outlined.MoreVert, stringResource(R.string.downloads_actions))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val location = download.finalPath
            if (status == DownloadStatus.COMPLETED && location != null) {
                item(R.string.action_open) { onOpen(location) }
            }
            if (status.isPending) item(R.string.action_pause) { viewModel.pause(id) }
            if (status == DownloadStatus.PAUSED) item(R.string.action_resume) { viewModel.resume(id) }
            if (status == DownloadStatus.FAILED || status == DownloadStatus.CANCELLED) {
                item(R.string.action_retry) { viewModel.retry(id) }
            }
            if (status != DownloadStatus.COMPLETED) {
                if (status != DownloadStatus.CANCELLED) item(R.string.action_cancel) { viewModel.cancel(id) }
                item(R.string.action_update_link) { viewModel.openLinkDialog(id) }
                DownloadPriority.entries.filter { it != download.priority }.forEach { priority ->
                    item(priority.label()) { viewModel.setPriority(id, priority) }
                }
            }
            item(R.string.action_delete, onDelete)
        }
    }
}

private fun DownloadPriority.label() = when (this) {
    DownloadPriority.HIGH -> R.string.priority_high
    DownloadPriority.NORMAL -> R.string.priority_normal
    DownloadPriority.LOW -> R.string.priority_low
}

private fun DownloadStatus.label() = when (this) {
    DownloadStatus.QUEUED -> R.string.status_queued
    DownloadStatus.CONNECTING -> R.string.status_connecting
    DownloadStatus.DOWNLOADING -> R.string.status_downloading
    DownloadStatus.MERGING -> R.string.status_merging
    DownloadStatus.PAUSED -> R.string.status_paused
    DownloadStatus.WAITING_NETWORK -> R.string.status_waiting
    DownloadStatus.COMPLETED -> R.string.status_completed
    DownloadStatus.FAILED -> R.string.status_failed
    DownloadStatus.CANCELLED -> R.string.status_cancelled
}

private fun DownloadError.message() = when (this) {
    DownloadError.NETWORK -> R.string.error_network
    DownloadError.LINK_EXPIRED -> R.string.error_expired
    DownloadError.AUTH_REQUIRED -> R.string.error_auth
    DownloadError.HTTP -> R.string.error_http
    DownloadError.REMOTE_CHANGED -> R.string.error_changed
    DownloadError.SIZE_MISMATCH -> R.string.error_size
    DownloadError.NO_SPACE -> R.string.error_space
    DownloadError.STORAGE -> R.string.error_storage
    DownloadError.TORRENT -> R.string.url_torrent
    DownloadError.PROTECTED -> R.string.error_protected
    DownloadError.UNSUPPORTED -> R.string.error_unsupported
    DownloadError.BAD_REQUEST -> R.string.error_request
    DownloadError.UNKNOWN -> R.string.error_unknown
}
