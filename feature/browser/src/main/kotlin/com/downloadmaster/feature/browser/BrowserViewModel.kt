package com.downloadmaster.feature.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.downloadmaster.core.common.AddDownloadResult
import com.downloadmaster.core.common.AddDownloadUseCase
import com.downloadmaster.core.common.DownloadOptions
import com.downloadmaster.core.security.FileNames
import com.downloadmaster.feature.videograbber.MediaCatalog
import com.downloadmaster.feature.videograbber.WebMediaSniffer
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class PendingDownload(
    val url: String,
    val fileName: String,
    /** Set only when the server named the file; otherwise the engine chooses. */
    val suggestedName: String?,
    val mimeType: String?,
    val headers: Map<String, String>,
)

@HiltViewModel
class BrowserViewModel @Inject constructor(
    private val addDownload: AddDownloadUseCase,
    catalog: MediaCatalog,
) : ViewModel() {
    var currentUrl: String = ""
    val media = catalog.state
    val sniffer = WebMediaSniffer(catalog)

    private val pendingState = MutableStateFlow<PendingDownload?>(null)
    val pending = pendingState.asStateFlow()

    private val resultState = MutableStateFlow<Int?>(null)
    val resultMessage = resultState.asStateFlow()

    fun onDownloadRequested(url: String, contentDisposition: String?, mimeType: String?, headers: Map<String, String>) {
        val suggested = FileNames.fromContentDisposition(contentDisposition)
        pendingState.value =
            PendingDownload(url, suggested ?: FileNames.fromUrl(url), suggested, mimeType, headers)
    }

    fun dismissPending() {
        pendingState.value = null
    }

    fun confirmPending() {
        val request = pendingState.value ?: return
        pendingState.value = null
        viewModelScope.launch {
            resultState.value = when (addDownload(
                request.url,
                request.suggestedName,
                request.mimeType,
                DownloadOptions(headers = request.headers),
            )) {
                is AddDownloadResult.Added -> R.string.browser_added
                is AddDownloadResult.Rejected -> R.string.browser_rejected
            }
        }
    }

    fun dismissResult() {
        resultState.value = null
    }
}
