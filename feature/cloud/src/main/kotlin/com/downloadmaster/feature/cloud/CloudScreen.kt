package com.downloadmaster.feature.cloud

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.downloadmaster.core.cloud.CloudService

@Composable
fun CloudScreen(modifier: Modifier = Modifier, viewModel: CloudViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        viewModel.onConsentResult(it.data)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshAccounts() }
    LaunchedEffect(state.consent) {
        state.consent?.let {
            viewModel.consentShown()
            consent.launch(IntentSenderRequest.Builder(it.intentSender).build())
        }
    }
    LaunchedEffect(state.browse) {
        state.browse?.let { url ->
            // The system browser, not a WebView, so the app never sees the password.
            val opened = try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                true
            } catch (_: ActivityNotFoundException) {
                false
            }
            viewModel.browserOpened(opened)
        }
    }
    BackHandler(enabled = state.service != null) { viewModel.up() }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (state.service != null) {
                IconButton(onClick = viewModel::up) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.cloud_back))
                }
            }
            val root = when (state.service) {
                CloudService.DRIVE -> "Google Drive"
                CloudService.DROPBOX -> "Dropbox"
                null -> stringResource(R.string.cloud_title)
            }
            Text(
                state.folders.lastOrNull()?.name?.ifEmpty { null } ?: root,
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state.service == null) {
            Accounts(state, viewModel)
        } else {
            LazyColumn {
                items(state.items, key = { it.id }) { item ->
                    ListItem(
                        leadingContent = {
                            Icon(if (item.isFolder) Icons.Outlined.Folder else Icons.Outlined.InsertDriveFile, null)
                        },
                        headlineContent = { Text(item.name) },
                        supportingContent = {
                            item.size?.let { Text(Formatter.formatShortFileSize(context, it)) }
                        },
                        trailingContent = if (item.isFolder) {
                            null
                        } else {
                            {
                                IconButton(onClick = { viewModel.download(item) }) {
                                    Icon(Icons.Outlined.Download, stringResource(R.string.cloud_download))
                                }
                            }
                        },
                        modifier = Modifier.clickable(enabled = item.isFolder) { viewModel.openFolder(item) },
                    )
                }
                if (state.nextCursor != null) {
                    item {
                        TextButton(onClick = viewModel::loadMore, modifier = Modifier.padding(12.dp)) {
                            Text(stringResource(R.string.cloud_more))
                        }
                    }
                }
            }
        }
    }

    state.message?.let { message ->
        AlertDialog(
            onDismissRequest = viewModel::dismissMessage,
            text = { Text(stringResource(message)) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissMessage) { Text(stringResource(R.string.cloud_ok)) }
            },
        )
    }
}

@Composable
private fun Accounts(state: CloudState, viewModel: CloudViewModel) {
    var key by remember(state.dropboxKey) { mutableStateOf(state.dropboxKey) }
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Account("Google Drive", stringResource(R.string.cloud_drive_note)) {
            if (state.googleConnected) {
                Button(onClick = { viewModel.openService(CloudService.DRIVE) }) {
                    Text(stringResource(R.string.cloud_browse))
                }
                TextButton(onClick = { viewModel.disconnect(CloudService.DRIVE) }) {
                    Text(stringResource(R.string.cloud_disconnect))
                }
            } else {
                Button(onClick = { viewModel.connectGoogle() }) { Text(stringResource(R.string.cloud_connect)) }
            }
        }
        Account("Dropbox", stringResource(R.string.cloud_dropbox_note, DROPBOX_REDIRECT)) {
            if (state.dropboxConnected) {
                Button(onClick = { viewModel.openService(CloudService.DROPBOX) }) {
                    Text(stringResource(R.string.cloud_browse))
                }
                TextButton(onClick = { viewModel.disconnect(CloudService.DROPBOX) }) {
                    Text(stringResource(R.string.cloud_disconnect))
                }
            } else {
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.cloud_app_key)) },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { viewModel.connectDropbox(key) }, enabled = key.isNotBlank()) {
                    Text(stringResource(R.string.cloud_connect))
                }
            }
        }
        Account("MEGA", stringResource(R.string.cloud_mega_note)) {}
    }
}

@Composable
private fun Account(name: String, note: String, actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium)
            Text(note, style = MaterialTheme.typography.bodySmall)
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        }
    }
}
