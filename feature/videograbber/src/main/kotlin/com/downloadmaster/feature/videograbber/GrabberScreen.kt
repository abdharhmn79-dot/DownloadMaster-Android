package com.downloadmaster.feature.videograbber

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.downloadmaster.core.common.MediaBlock
import com.downloadmaster.core.common.MediaVariant
import com.downloadmaster.core.common.StreamType

@Composable
fun GrabberScreen(onClose: () -> Unit, modifier: Modifier = Modifier, viewModel: GrabberViewModel = hiltViewModel()) {
    val page by viewModel.page.collectAsStateWithLifecycle()
    val analyses by viewModel.analyses.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    var link by rememberSaveable { mutableStateOf("") }
    var linkError by rememberSaveable { mutableStateOf(false) }

    Surface(modifier.fillMaxSize()) {
        Column {
            Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.grabber_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.grabber_close))
                }
            }
            OutlinedTextField(
                value = link,
                onValueChange = { link = it; linkError = false },
                singleLine = true,
                label = { Text(stringResource(R.string.grabber_link)) },
                isError = linkError,
                textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
                trailingIcon = {
                    TextButton(
                        onClick = { if (viewModel.addLink(link)) link = "" else linkError = true },
                        enabled = link.isNotBlank(),
                    ) { Text(stringResource(R.string.grabber_analyze)) }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            if (page.items.isEmpty()) {
                Text(stringResource(R.string.grabber_empty), modifier = Modifier.padding(24.dp))
            }
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(page.items, key = { it.url }) { media ->
                    LaunchedEffect(media.url) { viewModel.analyze(media) }
                    MediaCard(media, analyses[media.url], viewModel)
                }
            }
        }
    }

    message?.let {
        AlertDialog(
            onDismissRequest = viewModel::dismissMessage,
            text = { Text(stringResource(it)) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissMessage) { Text(stringResource(R.string.grabber_ok)) }
            },
        )
    }
}

@Composable
private fun MediaCard(media: DetectedMedia, state: AnalysisState?, viewModel: GrabberViewModel) {
    val ready = state as? AnalysisState.Ready
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodySmall
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val thumbnail = ready?.thumbnail
                if (thumbnail != null) {
                    Image(
                        thumbnail.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.size(96.dp, 54.dp),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Icon(
                        if (media.type == MediaType.AUDIO) Icons.Outlined.MusicNote else Icons.Outlined.Movie,
                        contentDescription = null,
                        modifier = Modifier.size(54.dp),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(viewModel.titleFor(media), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val kind = when (ready?.analysis?.type) {
                        StreamType.HLS -> "HLS"
                        StreamType.DASH -> "DASH"
                        null -> stringResource(media.type.label())
                    }
                    val length = ready?.analysis?.durationSeconds?.let(DateUtils::formatElapsedTime)
                    Text(listOfNotNull(kind, length).joinToString(" · "), style = small, color = muted)
                    Text(media.url, style = small, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            when {
                state == null || state is AnalysisState.Loading -> CircularProgressIndicator(Modifier.size(24.dp))
                state is AnalysisState.Failed -> TextButton(onClick = { viewModel.analyze(media, again = true) }) {
                    Text(stringResource(R.string.grabber_retry))
                }
                ready != null -> {
                    val blocked = ready.analysis.blocked
                    if (blocked != null) {
                        Text(stringResource(blocked.message()), color = MaterialTheme.colorScheme.error)
                    } else {
                        ready.analysis.variants.forEach { variant ->
                            VariantRow(variant) { viewModel.download(media, variant) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VariantRow(variant: MediaVariant, onDownload: () -> Unit) {
    val context = LocalContext.current
    val quality = when {
        variant.audioOnly -> listOfNotNull(stringResource(R.string.grabber_audio_only), variant.language)
            .joinToString(" ")
        variant.height != null -> "${variant.height}p"
        else -> stringResource(R.string.grabber_original)
    }
    val resolution = if (variant.width != null && variant.height != null) "${variant.width}×${variant.height}" else null
    val size = variant.sizeBytes?.let {
        val text = Formatter.formatShortFileSize(context, it)
        if (variant.stream != null) stringResource(R.string.grabber_about, text) else text
    } ?: stringResource(R.string.grabber_unknown_size)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(quality, style = MaterialTheme.typography.titleSmall)
            Text(
                listOfNotNull(resolution, variant.extension.uppercase(), size).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        IconButton(onClick = onDownload) {
            Icon(Icons.Outlined.Download, stringResource(R.string.grabber_download))
        }
    }
}

private fun MediaType?.label() = when (this) {
    MediaType.VIDEO -> R.string.grabber_video
    MediaType.AUDIO -> R.string.grabber_audio
    MediaType.STREAM_PLAYLIST -> R.string.grabber_playlist
    null -> R.string.grabber_link_kind
}

private fun MediaBlock.message() = when (this) {
    MediaBlock.PROTECTED -> R.string.grabber_protected
    MediaBlock.LIVE -> R.string.grabber_live
    MediaBlock.UNSUPPORTED -> R.string.grabber_unsupported
}
