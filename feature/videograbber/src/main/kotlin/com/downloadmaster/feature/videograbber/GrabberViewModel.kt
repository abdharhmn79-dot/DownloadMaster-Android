package com.downloadmaster.feature.videograbber

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.downloadmaster.core.common.AddDownloadResult
import com.downloadmaster.core.common.AddDownloadUseCase
import com.downloadmaster.core.common.DownloadOptions
import com.downloadmaster.core.common.MediaAnalysis
import com.downloadmaster.core.common.MediaAnalyzer
import com.downloadmaster.core.common.MediaVariant
import com.downloadmaster.core.security.FileNames
import com.downloadmaster.core.security.UrlCheck
import com.downloadmaster.core.security.UrlValidator
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private const val THUMBNAIL_WIDTH = 320

sealed interface AnalysisState {
    data object Loading : AnalysisState
    data object Failed : AnalysisState
    data class Ready(val analysis: MediaAnalysis, val thumbnail: Bitmap?) : AnalysisState
}

@HiltViewModel
class GrabberViewModel @Inject constructor(
    private val catalogs: MediaCatalogs,
    private val analyzer: MediaAnalyzer,
    private val addDownload: AddDownloadUseCase,
) : ViewModel() {
    @OptIn(ExperimentalCoroutinesApi::class)
    val page = catalogs.active.flatMapLatest { it.state }
        .stateIn(viewModelScope, SharingStarted.Eagerly, CatalogState())

    private val analysisState = MutableStateFlow<Map<String, AnalysisState>>(emptyMap())
    val analyses = analysisState.asStateFlow()

    private val messageState = MutableStateFlow<Int?>(null)
    val message = messageState.asStateFlow()

    private val gate = Semaphore(2)

    fun analyze(media: DetectedMedia, again: Boolean = false) {
        if (!again && media.url in analysisState.value) return
        analysisState.update { it + (media.url to AnalysisState.Loading) }
        viewModelScope.launch {
            gate.withPermit {
                val result = analyzer.analyze(media.url, media.headers).getOrNull()
                val state = if (result == null) {
                    AnalysisState.Failed
                } else {
                    catalogs.active.value.hide(result.children.filter { it != media.url })
                    enrich(media, result)
                }
                analysisState.update { it + (media.url to state) }
            }
        }
    }

    /** Adds a thumbnail and, for plain video files, the resolution read from the file itself. */
    private suspend fun enrich(media: DetectedMedia, analysis: MediaAnalysis): AnalysisState.Ready {
        var result = analysis
        var picture: Bitmap? = null
        val file = analysis.variants.singleOrNull()?.takeIf { analysis.type == null && !it.audioOnly }
        if (file != null) {
            withContext(Dispatchers.IO) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(media.url, media.headers)
                    fun number(key: Int) = retriever.extractMetadata(key)?.toLongOrNull()
                    result = analysis.copy(
                        variants = listOf(
                            file.copy(
                                width = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt(),
                                height = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt(),
                            ),
                        ),
                        durationSeconds = number(MediaMetadataRetriever.METADATA_KEY_DURATION)?.div(1000),
                    )
                    picture = retriever.getFrameAtTime(1_000_000)?.let { frame ->
                        val height = frame.height * THUMBNAIL_WIDTH / frame.width.coerceAtLeast(1)
                        Bitmap.createScaledBitmap(frame, THUMBNAIL_WIDTH, height.coerceAtLeast(1), true)
                    }
                } catch (_: RuntimeException) {
                    // Unreadable or unsupported: the list still shows size and format.
                } finally {
                    retriever.release()
                }
            }
        }
        return AnalysisState.Ready(result, picture ?: poster(media))
    }

    private suspend fun poster(media: DetectedMedia): Bitmap? {
        val url = page.value.thumbnailUrl ?: return null
        val bytes = analyzer.fetchImage(url, media.headers.filterKeys { it == "User-Agent" || it == "Referer" })
            ?: return null
        return withContext(Dispatchers.Default) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val options = BitmapFactory.Options().apply {
                inSampleSize = (bounds.outWidth / THUMBNAIL_WIDTH).coerceAtLeast(1)
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }
    }

    fun titleFor(media: DetectedMedia): String = page.value.title.ifBlank {
        FileNames.fromUrl(media.url).substringBeforeLast('.')
    }

    fun download(media: DetectedMedia, variant: MediaVariant) {
        val quality = variant.height?.let { " ${it}p" } ?: variant.language?.let { " $it" }.orEmpty()
        val name = "${titleFor(media).take(80)}$quality.${variant.extension}"
        viewModelScope.launch {
            val options = DownloadOptions(headers = media.headers, stream = variant.stream)
            messageState.value = when (addDownload(media.url, name, null, options)) {
                is AddDownloadResult.Added -> R.string.grabber_added
                is AddDownloadResult.Rejected -> R.string.grabber_rejected
            }
        }
    }

    fun addLink(text: String): Boolean {
        val url = (UrlValidator.validate(text) as? UrlCheck.Valid)?.url ?: return false
        catalogs.active.value.addManual(url)
        return true
    }

    fun dismissMessage() {
        messageState.value = null
    }
}
