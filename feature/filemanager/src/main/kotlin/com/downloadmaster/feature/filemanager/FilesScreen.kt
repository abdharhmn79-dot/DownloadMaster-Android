package com.downloadmaster.feature.filemanager

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.downloadmaster.core.designsystem.EmptyState
import java.io.File

@Composable
fun FilesScreen(
    onOpen: (File) -> Boolean,
    modifier: Modifier = Modifier,
    viewModel: FilesViewModel = hiltViewModel(),
) {
    val files by viewModel.files.collectAsStateWithLifecycle()
    var toDelete by remember { mutableStateOf<File?>(null) }
    val context = LocalContext.current
    val noApp = stringResource(R.string.files_no_app)

    LaunchedEffect(Unit) { viewModel.refresh() }

    Column(modifier.fillMaxSize()) {
        Text(
            stringResource(R.string.files_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        )
        val list = files ?: return@Column
        if (list.isEmpty()) {
            EmptyState(
                Icons.Outlined.Folder,
                stringResource(R.string.files_empty_title),
                stringResource(R.string.files_empty_body),
            )
        } else {
            LazyColumn {
                items(list, key = { it.path }) { file ->
                    ListItem(
                        headlineContent = { Text(file.name) },
                        supportingContent = { Text(Formatter.formatShortFileSize(context, file.length())) },
                        trailingContent = {
                            IconButton(onClick = { toDelete = file }) {
                                Icon(Icons.Outlined.Delete, stringResource(R.string.files_delete))
                            }
                        },
                        modifier = Modifier.clickable {
                            if (!onOpen(file)) Toast.makeText(context, noApp, Toast.LENGTH_SHORT).show()
                        },
                    )
                }
            }
        }
    }

    toDelete?.let { file ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(stringResource(R.string.files_delete)) },
            text = { Text(file.name) },
            confirmButton = {
                TextButton(onClick = { viewModel.delete(file); toDelete = null }) {
                    Text(stringResource(R.string.files_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { toDelete = null }) { Text(stringResource(R.string.files_cancel)) }
            },
        )
    }
}
