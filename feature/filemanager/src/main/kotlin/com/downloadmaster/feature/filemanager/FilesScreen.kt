package com.downloadmaster.feature.filemanager

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.SdCard
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.downloadmaster.core.common.FileCategory
import com.downloadmaster.core.designsystem.EmptyState
import com.downloadmaster.core.files.Node
import com.downloadmaster.core.files.SortKey
import com.downloadmaster.core.storage.RootKind
import com.downloadmaster.core.storage.StorageRoot

/** [requested] is a file to show at once, for example a finished download. */
@Composable
fun FilesScreen(
    onOpen: (String) -> Boolean,
    modifier: Modifier = Modifier,
    requested: String? = null,
    onRequestHandled: () -> Unit = {},
    onOpenCloud: () -> Unit = {},
    viewModel: FilesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.addRoot(uri)
    }
    var ask by remember { mutableStateOf<Ask?>(null) }

    // Files may have changed while the user was elsewhere.
    LaunchedEffect(Unit) { viewModel.refresh() }
    LaunchedEffect(requested) {
        if (requested != null) {
            viewModel.openFile(requested)
            onRequestHandled()
        }
    }
    LaunchedEffect(state.openRequest) {
        state.openRequest?.let { viewModel.openRequestHandled(onOpen(it)) }
    }

    val inside = state.crumbs.isNotEmpty() || state.category != null || state.results != null
    BackHandler(enabled = inside) {
        when {
            state.results != null -> viewModel.search("")
            state.category != null -> viewModel.up()
            else -> viewModel.up()
        }
    }
    BackHandler(enabled = state.selection.isNotEmpty()) { viewModel.clearSelection() }
    BackHandler(enabled = state.archive != null) { viewModel.closeArchive() }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (inside) {
                    IconButton(onClick = { if (state.results != null) viewModel.search("") else viewModel.up() }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.files_back))
                    }
                }
                val title = state.category?.let { stringResource(it.label()) }
                    ?: state.crumbs.lastOrNull()?.name
                    ?: stringResource(R.string.files_title)
                Text(
                    title,
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                )
                if (state.crumbs.isNotEmpty()) {
                    IconButton(onClick = { ask = Ask.NewFolder }) {
                        Icon(Icons.Outlined.CreateNewFolder, stringResource(R.string.files_new_folder))
                    }
                }
                SortMenu(state.sort, state.ascending, viewModel::sortBy)
            }
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::search,
                singleLine = true,
                label = { Text(stringResource(R.string.files_search)) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )

            if (state.selection.isNotEmpty()) {
                SelectionBar(state, viewModel, onShare = {
                    viewModel.shareIntent(state.selection.toList())?.let(context::startActivity)
                }, onAsk = { ask = it })
            }
            state.clipboard?.let { clipboard ->
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = viewModel::paste, enabled = state.crumbs.isNotEmpty()) {
                        Text(
                            stringResource(
                                if (clipboard.move) R.string.files_move_here else R.string.files_copy_here,
                                clipboard.refs.size,
                            ),
                        )
                    }
                    IconButton(onClick = viewModel::clearClipboard) {
                        Icon(Icons.Outlined.Close, stringResource(R.string.files_cancel))
                    }
                }
            }

            when {
                !inside -> Home(state, viewModel, onOpenCloud, onAdd = { pickFolder.launch(null) })
                state.visible.isEmpty() -> EmptyState(
                    Icons.Outlined.Folder,
                    stringResource(R.string.files_empty_title),
                    stringResource(R.string.files_empty_body),
                )
                else -> LazyColumn {
                    items(state.visible, key = { it.ref }) { node ->
                        NodeRow(
                            node = node,
                            selecting = state.selection.isNotEmpty(),
                            selected = node.ref in state.selection,
                            onClick = {
                                if (state.selection.isNotEmpty()) viewModel.toggle(node.ref) else viewModel.open(node)
                            },
                            onLongClick = { viewModel.toggle(node.ref) },
                        )
                    }
                }
            }
        }
        state.archive?.let { ArchivePanel(it, viewModel::browseArchive, viewModel::extract, viewModel::closeArchive) }
    }

    ask?.let { AskDialog(it, viewModel, onDone = { ask = null }) }
    FileDialogs(state, viewModel)
}

@Composable
private fun Home(state: FilesState, viewModel: FilesViewModel, onOpenCloud: () -> Unit, onAdd: () -> Unit) {
    val context = LocalContext.current
    LazyColumn {
        item {
            ListItem(
                leadingContent = { Icon(Icons.Outlined.Cloud, contentDescription = null) },
                headlineContent = { Text(stringResource(R.string.files_cloud)) },
                modifier = Modifier.clickable(onClick = onOpenCloud),
            )
        }
        items(FileCategory.entries) { category ->
            val files = state.categories[category].orEmpty()
            ListItem(
                leadingContent = { Icon(category.icon(), contentDescription = null) },
                headlineContent = { Text(stringResource(category.label())) },
                supportingContent = {
                    Text(
                        stringResource(
                            R.string.files_count,
                            files.size,
                            Formatter.formatShortFileSize(context, files.sumOf { it.size }),
                        ),
                    )
                },
                modifier = Modifier.clickable { viewModel.openCategory(category) },
            )
        }
        item { HorizontalDivider() }
        items(state.roots, key = { it.ref }) { root -> RootRow(root, viewModel) }
        item {
            TextButton(onClick = onAdd, modifier = Modifier.padding(12.dp)) {
                Text(stringResource(R.string.files_add_folder))
            }
        }
    }
}

@Composable
private fun RootRow(root: StorageRoot, viewModel: FilesViewModel) {
    val name = when (root.kind) {
        RootKind.DOWNLOADS -> stringResource(R.string.files_root_downloads)
        RootKind.SD_CARD -> stringResource(R.string.files_root_card)
        RootKind.PICKED -> root.name
    }
    ListItem(
        leadingContent = {
            Icon(if (root.kind == RootKind.SD_CARD) Icons.Outlined.SdCard else Icons.Outlined.Folder, null)
        },
        headlineContent = { Text(name) },
        trailingContent = if (root.kind == RootKind.PICKED) {
            {
                IconButton(onClick = { viewModel.removeRoot(root) }) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.files_remove_folder))
                }
            }
        } else {
            null
        },
        modifier = Modifier.clickable { viewModel.openRoot(root, name) },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NodeRow(node: Node, selecting: Boolean, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val context = LocalContext.current
    ListItem(
        leadingContent = {
            if (selecting) {
                Checkbox(selected, onCheckedChange = { onClick() })
            } else {
                Icon(
                    if (node.isDirectory) Icons.Outlined.Folder else FileCategory.of(node.name).icon(),
                    contentDescription = null,
                )
            }
        },
        headlineContent = { Text(node.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            val date = if (node.modified > 0) {
                DateUtils.formatDateTime(context, node.modified, DateUtils.FORMAT_SHOW_DATE)
            } else {
                ""
            }
            val size = if (node.isDirectory) "" else Formatter.formatShortFileSize(context, node.size)
            Text(listOf(size, date).filter { it.isNotEmpty() }.joinToString(" · "))
        },
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
    )
}

@Composable
private fun SelectionBar(state: FilesState, viewModel: FilesViewModel, onShare: () -> Unit, onAsk: (Ask) -> Unit) {
    val refs = state.selection.toList()
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = viewModel::clearSelection) {
                Icon(Icons.Outlined.Close, stringResource(R.string.files_cancel))
            }
            Text(refs.size.toString())
            TextButton(onClick = { viewModel.copySelection(move = false) }) { Text(stringResource(R.string.files_copy)) }
            TextButton(onClick = { viewModel.copySelection(move = true) }) { Text(stringResource(R.string.files_move)) }
            TextButton(onClick = { onAsk(Ask.Delete(refs)) }) { Text(stringResource(R.string.files_delete)) }
            if (refs.size == 1) {
                val current = state.visible.firstOrNull { it.ref == refs.first() }?.name.orEmpty()
                TextButton(onClick = { onAsk(Ask.Rename(refs.first(), current)) }) {
                    Text(stringResource(R.string.files_rename))
                }
            }
            TextButton(onClick = onShare) { Text(stringResource(R.string.files_share)) }
            TextButton(onClick = { onAsk(Ask.Zip(refs)) }) { Text(stringResource(R.string.files_zip)) }
            TextButton(onClick = viewModel::selectAll) { Text(stringResource(R.string.files_select_all)) }
        }
    }
}

@Composable
private fun SortMenu(sort: SortKey, ascending: Boolean, onSort: (SortKey) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text(stringResource(sort.label()) + if (ascending) " ↑" else " ↓") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            SortKey.entries.forEach { key ->
                DropdownMenuItem(
                    text = { Text(stringResource(key.label())) },
                    onClick = { open = false; onSort(key) },
                )
            }
        }
    }
}

private fun SortKey.label() = when (this) {
    SortKey.NAME -> R.string.sort_name
    SortKey.SIZE -> R.string.sort_size
    SortKey.DATE -> R.string.sort_date
    SortKey.TYPE -> R.string.sort_type
}

internal fun FileCategory.label() = when (this) {
    FileCategory.VIDEO -> R.string.category_video
    FileCategory.AUDIO -> R.string.category_audio
    FileCategory.IMAGE -> R.string.category_image
    FileCategory.DOCUMENT -> R.string.category_document
    FileCategory.ARCHIVE -> R.string.category_archive
    FileCategory.APP -> R.string.category_app
    FileCategory.OTHER -> R.string.category_other
}

internal fun FileCategory.icon(): ImageVector = when (this) {
    FileCategory.VIDEO -> Icons.Outlined.Movie
    FileCategory.AUDIO -> Icons.Outlined.MusicNote
    FileCategory.IMAGE -> Icons.Outlined.Image
    FileCategory.DOCUMENT -> Icons.Outlined.Description
    FileCategory.ARCHIVE -> Icons.Outlined.FolderZip
    FileCategory.APP -> Icons.Outlined.Android
    FileCategory.OTHER -> Icons.Outlined.InsertDriveFile
}
