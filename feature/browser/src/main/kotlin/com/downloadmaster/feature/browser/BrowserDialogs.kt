package com.downloadmaster.feature.browser

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.downloadmaster.core.common.SitePermissionKind

private fun SitePermissionKind.androidPermissions(): List<String> = when (this) {
    SitePermissionKind.LOCATION ->
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    SitePermissionKind.CAMERA -> listOf(Manifest.permission.CAMERA)
    SitePermissionKind.MICROPHONE -> listOf(Manifest.permission.RECORD_AUDIO)
    SitePermissionKind.PROTECTED_MEDIA -> emptyList()
}

@Composable
internal fun BrowserDialogs(
    viewModel: BrowserViewModel,
    activity: Activity,
    externalUrl: String?,
    onExternalDone: () -> Unit,
    headersFor: (String) -> Map<String, String>,
) {
    val prompt by viewModel.prompt.collectAsStateWithLifecycle()
    val auth by viewModel.auth.collectAsStateWithLifecycle()
    val pending by viewModel.pending.collectAsStateWithLifecycle()
    val link by viewModel.linkMenu.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()

    var rememberChoice by remember(prompt) { mutableStateOf(false) }
    var waitingForSystem by remember(prompt) { mutableStateOf(false) }
    val systemPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val request = viewModel.prompt.value ?: return@rememberLauncherForActivityResult
        // Every requested kind needs at least one of its Android permissions.
        val granted = request.kinds.all { kind ->
            val needed = kind.androidPermissions()
            needed.isEmpty() || needed.any { activity.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        }
        viewModel.resolvePermission(granted, rememberChoice && granted)
    }
    fun allow(request: PermissionPrompt) {
        val needed = request.kinds.flatMap { it.androidPermissions() }
        if (needed.isEmpty()) {
            viewModel.resolvePermission(true, rememberChoice)
        } else {
            waitingForSystem = true
            systemPermission.launch(needed.toTypedArray())
        }
    }

    LaunchedEffect(prompt) {
        prompt?.takeIf { it.preApproved }?.let(::allow)
    }
    prompt?.takeIf { !it.preApproved && !waitingForSystem }?.let { request ->
        val wanted = request.kinds.map { stringResource(it.label()) }.joinToString()
        AlertDialog(
            onDismissRequest = { viewModel.resolvePermission(false, false) },
            title = { Text(request.origin) },
            text = {
                Column {
                    Text(stringResource(R.string.browser_permission_ask, wanted))
                    if (request.canRemember) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(rememberChoice, onCheckedChange = { rememberChoice = it })
                            Text(stringResource(R.string.browser_remember))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { allow(request) }) { Text(stringResource(R.string.browser_allow)) }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.resolvePermission(false, rememberChoice) }) {
                    Text(stringResource(R.string.browser_block))
                }
            },
        )
    }

    auth?.let { request ->
        var user by remember(request) { mutableStateOf("") }
        var password by remember(request) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { viewModel.answerCredentials(null, "") },
            title = { Text(stringResource(R.string.browser_sign_in, request.host)) },
            text = {
                Column {
                    OutlinedTextField(user, { user = it }, label = { Text(stringResource(R.string.browser_user)) })
                    OutlinedTextField(
                        password,
                        { password = it },
                        label = { Text(stringResource(R.string.browser_password)) },
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.answerCredentials(user, password) }) {
                    Text(stringResource(R.string.browser_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.answerCredentials(null, "") }) {
                    Text(stringResource(R.string.browser_cancel))
                }
            },
        )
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

    link?.let { url ->
        fun then(action: () -> Unit) {
            viewModel.dismissLinkMenu()
            action()
        }
        AlertDialog(
            onDismissRequest = viewModel::dismissLinkMenu,
            title = { Text(url, maxLines = 2) },
            text = {
                Column {
                    TextButton(onClick = { then { viewModel.newTab(url) } }) {
                        Text(stringResource(R.string.browser_open_new_tab))
                    }
                    TextButton(onClick = { then { viewModel.newTab(url, private = true) } }) {
                        Text(stringResource(R.string.browser_open_private))
                    }
                    TextButton(onClick = { then { SystemActions.copy(activity, url) } }) {
                        Text(stringResource(R.string.browser_copy))
                    }
                    TextButton(onClick = { then { SystemActions.share(activity, url, "") } }) {
                        Text(stringResource(R.string.browser_share))
                    }
                    TextButton(
                        onClick = { then { viewModel.onDownloadRequested(url, null, null, headersFor(url)) } },
                    ) { Text(stringResource(R.string.browser_download_link)) }
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::dismissLinkMenu) { Text(stringResource(R.string.browser_cancel)) }
            },
        )
    }

    externalUrl?.let { url ->
        AlertDialog(
            onDismissRequest = onExternalDone,
            title = { Text(stringResource(R.string.browser_leave)) },
            text = { Text(url) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onExternalDone()
                        if (!SystemActions.openExternal(activity, url)) viewModel.notify(R.string.browser_no_app)
                    },
                ) { Text(stringResource(R.string.browser_ok)) }
            },
            dismissButton = {
                TextButton(onClick = onExternalDone) { Text(stringResource(R.string.browser_cancel)) }
            },
        )
    }

    notice?.let { message ->
        AlertDialog(
            onDismissRequest = viewModel::dismissNotice,
            text = { Text(stringResource(message)) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissNotice) { Text(stringResource(R.string.browser_ok)) }
            },
        )
    }
}
