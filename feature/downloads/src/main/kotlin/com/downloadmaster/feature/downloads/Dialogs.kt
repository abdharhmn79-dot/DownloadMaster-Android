package com.downloadmaster.feature.downloads

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.unit.dp
import com.downloadmaster.core.common.CONNECTION_CHOICES
import com.downloadmaster.core.security.UrlRejection

@Composable
internal fun AddDownloadDialog(
    state: AddDialogState,
    defaultConnections: Int,
    onSubmit: (AddForm) -> Unit,
    onDismiss: () -> Unit,
) {
    var url by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var connections by rememberSaveable { mutableStateOf(0) }
    var startNow by rememberSaveable { mutableStateOf(true) }
    var destination by rememberSaveable { mutableStateOf<String?>(null) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var referer by rememberSaveable { mutableStateOf("") }
    var cookie by rememberSaveable { mutableStateOf("") }
    var authorization by rememberSaveable { mutableStateOf("") }
    var custom by rememberSaveable { mutableStateOf("") }

    val context = LocalContext.current
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            // Keeps access after a restart, so the download can still be saved there.
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            destination = uri.toString()
        }
    }

    AlertDialog(
        onDismissRequest = { if (!state.busy) onDismiss() },
        title = { Text(stringResource(R.string.downloads_add)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(url, { url = it }, R.string.downloads_url, state.urlError?.let { it.message() })
                Field(name, { name = it }, R.string.downloads_name, ltr = false)
                Text(stringResource(R.string.downloads_connections))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CONNECTION_CHOICES.forEach { count ->
                        FilterChip(
                            selected = (if (connections == 0) defaultConnections else connections) == count,
                            onClick = { connections = count },
                            label = { Text(count.toString()) },
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.downloads_start_now))
                    Switch(startNow, onCheckedChange = { startNow = it })
                }
                TextButton(onClick = { pickFolder.launch(null) }) {
                    Text(
                        stringResource(
                            if (destination == null) R.string.downloads_choose_folder
                            else R.string.downloads_folder_chosen,
                        ),
                    )
                }
                TextButton(onClick = { advanced = !advanced }) {
                    Text(stringResource(R.string.downloads_advanced))
                }
                if (advanced || state.headerError) {
                    Field(referer, { referer = it }, R.string.header_referer)
                    Field(cookie, { cookie = it }, R.string.header_cookie)
                    Field(authorization, { authorization = it }, R.string.header_authorization)
                    Field(custom, { custom = it }, R.string.header_custom, singleLine = false)
                }
                if (state.headerError) {
                    Text(stringResource(R.string.header_invalid), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSubmit(
                        AddForm(url, name, connections, startNow, destination, referer, cookie, authorization, custom),
                    )
                },
                enabled = !state.busy && url.isNotBlank(),
            ) {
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

@Composable
internal fun LinkDialog(state: LinkDialogState, onSubmit: (String) -> Unit, onDismiss: () -> Unit) {
    var url by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.action_update_link)) },
        text = { Field(url, { url = it }, R.string.downloads_url, state.error?.let { it.message() }) },
        confirmButton = {
            TextButton(onClick = { onSubmit(url) }, enabled = url.isNotBlank()) {
                Text(stringResource(R.string.action_resume))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.downloads_cancel)) }
        },
    )
}

@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: Int,
    error: Int? = null,
    ltr: Boolean = true,
    singleLine: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        singleLine = singleLine,
        label = { Text(stringResource(label)) },
        textStyle = MaterialTheme.typography.bodyLarge.copy(
            textDirection = if (ltr) TextDirection.Ltr else TextDirection.Content,
        ),
        isError = error != null,
        supportingText = if (error != null) {
            { Text(stringResource(error)) }
        } else {
            null
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

private fun UrlRejection.message() = when (this) {
    UrlRejection.EMPTY -> R.string.url_empty
    UrlRejection.INVALID -> R.string.url_invalid
    UrlRejection.UNSUPPORTED_SCHEME -> R.string.url_scheme
    UrlRejection.TORRENT -> R.string.url_torrent
}
