package com.downloadmaster.feature.downloads

import android.widget.Toast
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
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.downloadmaster.core.designsystem.EmptyState

@Composable
fun DownloadsScreen(
    onOpen: (location: String) -> Boolean,
    modifier: Modifier = Modifier,
    viewModel: DownloadsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val addDialog by viewModel.addDialog.collectAsStateWithLifecycle()
    val linkDialog by viewModel.linkDialog.collectAsStateWithLifecycle()
    val defaultConnections by viewModel.defaultConnections.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val cannotOpen = stringResource(R.string.downloads_cannot_open)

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
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = viewModel::resumeAll) { Text(stringResource(R.string.downloads_resume_all)) }
                TextButton(onClick = viewModel::pauseAll) { Text(stringResource(R.string.downloads_pause_all)) }
            }
            if (!state.loading && state.items.isEmpty()) {
                EmptyState(
                    Icons.Outlined.Download,
                    stringResource(R.string.downloads_empty_title),
                    stringResource(R.string.downloads_empty_body),
                )
            } else {
                LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
                    items(state.items, key = { it.download.id }) { item ->
                        DownloadRow(
                            item = item,
                            viewModel = viewModel,
                            onOpen = { location ->
                                if (!onOpen(location)) Toast.makeText(context, cannotOpen, Toast.LENGTH_SHORT).show()
                            },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = viewModel::openAddDialog,
            icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
            text = { Text(stringResource(R.string.downloads_add)) },
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
        )
    }
    addDialog?.let {
        AddDownloadDialog(it, defaultConnections, viewModel::submit, viewModel::closeAddDialog)
    }
    linkDialog?.let { LinkDialog(it, viewModel::updateLink, viewModel::closeLinkDialog) }
}

private fun DownloadFilter.label() = when (this) {
    DownloadFilter.ALL -> R.string.downloads_filter_all
    DownloadFilter.UNFINISHED -> R.string.downloads_filter_unfinished
    DownloadFilter.COMPLETED -> R.string.downloads_filter_completed
}
