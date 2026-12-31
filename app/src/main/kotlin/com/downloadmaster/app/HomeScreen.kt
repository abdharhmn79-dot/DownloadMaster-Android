package com.downloadmaster.app

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.downloadmaster.core.designsystem.SegmentedBar

@Composable
fun HomeScreen(
    onDownloads: () -> Unit,
    onBrowser: () -> Unit,
    onContinue: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val counts by viewModel.counts.collectAsStateWithLifecycle()
    val usage by viewModel.usage.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val unfinished by viewModel.unfinished.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.refreshStorage() }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
        Text(
            counts.unfinished.toString(),
            style = MaterialTheme.typography.displayLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(stringResource(R.string.home_waiting), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.home_completed, counts.completed))
        usage?.let {
            SegmentedBar(it.usedFraction, Modifier.padding(top = 16.dp))
            Text(
                stringResource(
                    R.string.home_storage,
                    Formatter.formatShortFileSize(context, it.freeBytes),
                    Formatter.formatShortFileSize(context, it.totalBytes),
                ),
            )
        }
        if (unfinished.isNotEmpty()) {
            Text(stringResource(R.string.home_continue), style = MaterialTheme.typography.titleMedium)
            unfinished.forEach { item ->
                TextButton(onClick = { onContinue(item.uri) }, modifier = Modifier.fillMaxWidth()) {
                    Text(item.title, maxLines = 1)
                }
                SegmentedBar(item.positionMs.toFloat() / item.durationMs.coerceAtLeast(1))
            }
        }
        Button(onClick = onDownloads, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
            Text(stringResource(R.string.home_add))
        }
        OutlinedButton(onClick = onBrowser, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.home_browse))
        }
    }
}
