package com.downloadmaster.feature.filemanager

import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.downloadmaster.core.files.ArchiveEntry

/** A question to put to the user before an operation. */
internal sealed interface Ask {
    data object NewFolder : Ask
    data class Rename(val ref: String, val current: String) : Ask
    data class Zip(val refs: List<String>) : Ask
    data class Delete(val refs: List<String>) : Ask
}

@Composable
internal fun AskDialog(ask: Ask, viewModel: FilesViewModel, onDone: () -> Unit) {
    var text by remember(ask) { mutableStateOf((ask as? Ask.Rename)?.current.orEmpty()) }
    val title = when (ask) {
        Ask.NewFolder -> R.string.files_new_folder
        is Ask.Rename -> R.string.files_rename
        is Ask.Zip -> R.string.files_zip
        is Ask.Delete -> R.string.files_delete
    }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(title)) },
        text = {
            if (ask is Ask.Delete) {
                Text(stringResource(R.string.files_delete_confirm, ask.refs.size))
            } else {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.files_name)) },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = ask is Ask.Delete || text.isNotBlank(),
                onClick = {
                    when (ask) {
                        Ask.NewFolder -> viewModel.createFolder(text)
                        is Ask.Rename -> viewModel.rename(ask.ref, text)
                        is Ask.Zip -> viewModel.zip(ask.refs, text)
                        is Ask.Delete -> viewModel.delete(ask.refs)
                    }
                    onDone()
                },
            ) { Text(stringResource(R.string.files_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.files_cancel)) } },
    )
}

/** The direct children of [path], including folders the archive only implies. */
private fun childrenOf(entries: List<ArchiveEntry>, path: String): List<ArchiveEntry> {
    val prefix = if (path.isEmpty()) "" else "$path/"
    return entries.filter { it.path.startsWith(prefix) && it.path != path }
        .map { entry ->
            val rest = entry.path.removePrefix(prefix)
            if ('/' in rest) ArchiveEntry(prefix + rest.substringBefore('/'), true, 0) else entry
        }
        .distinctBy { it.path }
        .sortedWith(compareByDescending<ArchiveEntry> { it.isDirectory }.thenBy { it.path })
}

@Composable
internal fun ArchivePanel(
    archive: ArchiveView,
    onBrowse: (String) -> Unit,
    onExtract: (String) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val children = remember(archive.entries, archive.path) { childrenOf(archive.entries, archive.path) }
    Surface(Modifier.fillMaxSize()) {
        Column {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (archive.path.isNotEmpty()) {
                    IconButton(onClick = { onBrowse(archive.path.substringBeforeLast('/', "")) }) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.files_back))
                    }
                }
                Text(
                    archive.path.substringAfterLast('/').ifEmpty { archive.name },
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                )
                IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, stringResource(R.string.files_cancel)) }
            }
            TextButton(onClick = { onExtract(archive.path) }, modifier = Modifier.padding(horizontal = 12.dp)) {
                Text(
                    stringResource(
                        if (archive.path.isEmpty()) R.string.files_extract_all else R.string.files_extract_folder,
                    ),
                )
            }
            LazyColumn {
                items(children, key = { it.path }) { entry ->
                    ListItem(
                        leadingContent = {
                            Icon(if (entry.isDirectory) Icons.Outlined.Folder else Icons.Outlined.InsertDriveFile, null)
                        },
                        headlineContent = { Text(entry.path.substringAfterLast('/')) },
                        supportingContent = {
                            if (!entry.isDirectory) Text(Formatter.formatShortFileSize(context, entry.size))
                        },
                        modifier = Modifier.clickable(enabled = entry.isDirectory) { onBrowse(entry.path) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun FileDialogs(state: FilesState, viewModel: FilesViewModel) {
    val context = LocalContext.current
    val ltr = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr)

    state.busy?.let { busy ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.files_working)) },
            text = {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(32.dp))
                    Text("${busy.name}\n${Formatter.formatShortFileSize(context, busy.bytes)}")
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::cancelWork) { Text(stringResource(R.string.files_cancel)) }
            },
        )
    }

    state.pkg?.let { view ->
        val details = view.details
        val bundle = view.bundle
        AlertDialog(
            onDismissRequest = viewModel::closePackage,
            title = { Text(bundle?.label ?: details?.label ?: view.name) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    (view.bundleIcon ?: details?.icon)?.let {
                        Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.size(64.dp))
                    }
                    Text(bundle?.packageName ?: details?.packageName.orEmpty(), style = ltr)
                    val version = bundle?.versionName ?: details?.versionName
                    val code = bundle?.versionCode ?: details?.versionCode
                    if (version != null) {
                        Text(stringResource(R.string.files_version, version, code?.toString().orEmpty()))
                    }
                    Text(stringResource(R.string.files_size, Formatter.formatShortFileSize(context, view.file.length())))
                    details?.installedVersion?.let { Text(stringResource(R.string.files_installed_version, it)) }
                    if (details == null) {
                        Text(stringResource(R.string.files_unreadable_apk), color = MaterialTheme.colorScheme.error)
                    } else {
                        Text(
                            stringResource(details.signature.label()),
                            color = if (details.signature == SignatureState.DIFFERS_FROM_INSTALLED ||
                                details.signature == SignatureState.NOT_VERIFIED
                            ) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.tertiary
                            },
                        )
                        details.certificates.forEach { Text("SHA-256 $it", style = ltr) }
                    }
                    if (bundle != null) {
                        Text(stringResource(R.string.files_splits, view.splits.size, bundle.apks.size))
                        if (bundle.hasExpansionFiles) {
                            Text(stringResource(R.string.files_obb), color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::install, enabled = details != null || bundle != null) {
                    Text(stringResource(R.string.files_install))
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = { viewModel.shareIntent(listOf(view.source))?.let(context::startActivity) },
                    ) { Text(stringResource(R.string.files_share)) }
                    TextButton(onClick = viewModel::closePackage) { Text(stringResource(R.string.files_cancel)) }
                }
            },
        )
    }

    if (state.needsInstallPermission) {
        AlertDialog(
            onDismissRequest = viewModel::installPermissionHandled,
            title = { Text(stringResource(R.string.files_allow_install_title)) },
            text = { Text(stringResource(R.string.files_allow_install_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.installPermissionHandled()
                        context.startActivity(Installer.permissionSettings(context))
                    },
                ) { Text(stringResource(R.string.files_open_settings)) }
            },
            dismissButton = {
                TextButton(onClick = viewModel::installPermissionHandled) {
                    Text(stringResource(R.string.files_cancel))
                }
            },
        )
    }

    state.message?.let { message ->
        AlertDialog(
            onDismissRequest = viewModel::dismissMessage,
            text = { Text(stringResource(message)) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissMessage) { Text(stringResource(R.string.files_ok)) }
            },
        )
    }
}

private fun SignatureState.label() = when (this) {
    SignatureState.VERIFIED_NEW -> R.string.signature_new
    SignatureState.VERIFIED_MATCHES_INSTALLED -> R.string.signature_match
    SignatureState.DIFFERS_FROM_INSTALLED -> R.string.signature_differs
    SignatureState.NOT_VERIFIED -> R.string.signature_unverified
}
