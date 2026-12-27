package com.downloadmaster.feature.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.downloadmaster.core.common.AddDownloadResult
import com.downloadmaster.core.common.AddDownloadUseCase
import com.downloadmaster.core.common.Download
import com.downloadmaster.core.common.DownloadRepository
import com.downloadmaster.core.common.DownloadStatus
import com.downloadmaster.core.security.UrlRejection
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class DownloadFilter { ALL, UNFINISHED, COMPLETED }

data class DownloadsUiState(
    val items: List<Download> = emptyList(),
    val filter: DownloadFilter = DownloadFilter.ALL,
    val loading: Boolean = true,
)

data class AddDialogState(val busy: Boolean = false, val error: UrlRejection? = null)

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val repository: DownloadRepository,
    private val addDownload: AddDownloadUseCase,
) : ViewModel() {
    private val filter = MutableStateFlow(DownloadFilter.ALL)
    private val dialogState = MutableStateFlow<AddDialogState?>(null)
    val dialog = dialogState.asStateFlow()

    val state: StateFlow<DownloadsUiState> =
        combine(repository.observeDownloads(), filter) { all, selected ->
            val visible = all.filter {
                when (selected) {
                    DownloadFilter.ALL -> true
                    DownloadFilter.UNFINISHED -> it.status != DownloadStatus.COMPLETED
                    DownloadFilter.COMPLETED -> it.status == DownloadStatus.COMPLETED
                }
            }
            DownloadsUiState(visible, selected, loading = false)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadsUiState())

    fun select(value: DownloadFilter) {
        filter.value = value
    }

    fun openDialog() {
        dialogState.value = AddDialogState()
    }

    fun closeDialog() {
        dialogState.value = null
    }

    fun submit(url: String) {
        if (dialogState.value?.busy != false) return
        dialogState.value = AddDialogState(busy = true)
        viewModelScope.launch {
            dialogState.value = when (val result = addDownload(url)) {
                is AddDownloadResult.Added -> null
                is AddDownloadResult.Rejected -> AddDialogState(error = result.reason)
            }
        }
    }

    fun remove(id: Long) {
        viewModelScope.launch { repository.remove(id) }
    }
}
