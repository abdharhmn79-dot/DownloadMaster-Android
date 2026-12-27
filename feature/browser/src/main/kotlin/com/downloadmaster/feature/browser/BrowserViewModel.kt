package com.downloadmaster.feature.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.downloadmaster.core.common.AddDownloadResult
import com.downloadmaster.core.common.AddDownloadUseCase
import com.downloadmaster.core.security.FileNames
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class PendingDownload(val url: String, val fileName: String, val mimeType: String?)

@HiltViewModel
class BrowserViewModel @Inject constructor(
    private val addDownload: AddDownloadUseCase,
) : ViewModel() {
    var currentUrl: String = ""

    private val pendingState = MutableStateFlow<PendingDownload?>(null)
    val pending = pendingState.asStateFlow()

    private val resultState = MutableStateFlow<Int?>(null)
    val resultMessage = resultState.asStateFlow()

    fun onDownloadRequested(url: String, contentDisposition: String?, mimeType: String?) {
        val name = FileNames.fromContentDisposition(contentDisposition) ?: FileNames.fromUrl(url)
        pendingState.value = PendingDownload(url, name, mimeType)
    }

    fun dismissPending() {
        pendingState.value = null
    }

    fun confirmPending() {
        val request = pendingState.value ?: return
        pendingState.value = null
        viewModelScope.launch {
            resultState.value = when (addDownload(request.url, request.fileName, request.mimeType)) {
                is AddDownloadResult.Added -> R.string.browser_added
                is AddDownloadResult.Rejected -> R.string.browser_rejected
            }
        }
    }

    fun dismissResult() {
        resultState.value = null
    }
}
