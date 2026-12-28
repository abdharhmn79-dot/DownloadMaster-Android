package com.downloadmaster.feature.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.downloadmaster.core.common.AddDownloadResult
import com.downloadmaster.core.common.AddDownloadUseCase
import com.downloadmaster.core.common.Download
import com.downloadmaster.core.common.DownloadController
import com.downloadmaster.core.common.DownloadOptions
import com.downloadmaster.core.common.DownloadPriority
import com.downloadmaster.core.common.DownloadRepository
import com.downloadmaster.core.common.DownloadStatus
import com.downloadmaster.core.common.LiveStats
import com.downloadmaster.core.common.Segment
import com.downloadmaster.core.common.SettingsRepository
import com.downloadmaster.core.security.RequestHeaders
import com.downloadmaster.core.security.UrlRejection
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class DownloadFilter { ALL, UNFINISHED, COMPLETED }

data class DownloadItem(val download: Download, val live: LiveStats?)

data class DownloadsUiState(
    val items: List<DownloadItem> = emptyList(),
    val filter: DownloadFilter = DownloadFilter.ALL,
    val loading: Boolean = true,
)

data class AddForm(
    val url: String = "",
    val name: String = "",
    val connections: Int = 0,
    val startNow: Boolean = true,
    val destination: String? = null,
    val referer: String = "",
    val cookie: String = "",
    val authorization: String = "",
    val custom: String = "",
)

data class AddDialogState(
    val busy: Boolean = false,
    val urlError: UrlRejection? = null,
    val headerError: Boolean = false,
)

data class LinkDialogState(val id: Long, val error: UrlRejection? = null)

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val repository: DownloadRepository,
    private val controller: DownloadController,
    private val addDownload: AddDownloadUseCase,
    settings: SettingsRepository,
) : ViewModel() {
    private val filter = MutableStateFlow(DownloadFilter.ALL)
    private val addState = MutableStateFlow<AddDialogState?>(null)
    val addDialog = addState.asStateFlow()
    private val linkState = MutableStateFlow<LinkDialogState?>(null)
    val linkDialog = linkState.asStateFlow()

    val defaultConnections: StateFlow<Int> = settings.settings.map { it.defaultConnections }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 8)

    val state: StateFlow<DownloadsUiState> =
        combine(repository.observeDownloads(), controller.live, filter) { all, live, selected ->
            val visible = all.filter {
                when (selected) {
                    DownloadFilter.ALL -> true
                    DownloadFilter.UNFINISHED -> it.status != DownloadStatus.COMPLETED
                    DownloadFilter.COMPLETED -> it.status == DownloadStatus.COMPLETED
                }
            }
            DownloadsUiState(visible.map { DownloadItem(it, live[it.id]) }, selected, loading = false)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadsUiState())

    fun select(value: DownloadFilter) {
        filter.value = value
    }

    fun openAddDialog() {
        addState.value = AddDialogState()
    }

    fun closeAddDialog() {
        addState.value = null
    }

    fun submit(form: AddForm) {
        if (addState.value?.busy != false) return
        val headers = RequestHeaders.build(form.referer, form.cookie, form.authorization, form.custom)
        if (headers == null) {
            addState.value = AddDialogState(headerError = true)
            return
        }
        addState.value = AddDialogState(busy = true)
        viewModelScope.launch {
            val options = DownloadOptions(
                connections = form.connections,
                headers = headers,
                destination = form.destination,
                startPaused = !form.startNow,
            )
            addState.value = when (val result = addDownload(form.url, form.name.trim().ifEmpty { null }, null, options)) {
                is AddDownloadResult.Added -> null
                is AddDownloadResult.Rejected -> AddDialogState(urlError = result.reason)
            }
        }
    }

    fun pause(id: Long) = command { controller.pause(id) }
    fun resume(id: Long) = command { controller.resume(id) }
    fun retry(id: Long) = command { controller.retry(id) }
    fun cancel(id: Long) = command { controller.cancel(id) }
    fun delete(id: Long, deleteFile: Boolean) = command { controller.delete(id, deleteFile) }
    fun setPriority(id: Long, priority: DownloadPriority) = command { controller.setPriority(id, priority) }
    fun pauseAll() = command { controller.pauseAll() }
    fun resumeAll() = command { controller.resumeAll() }

    suspend fun segments(id: Long): List<Segment> = controller.segments(id)

    fun openLinkDialog(id: Long) {
        linkState.value = LinkDialogState(id)
    }

    fun closeLinkDialog() {
        linkState.value = null
    }

    fun updateLink(url: String) {
        val id = linkState.value?.id ?: return
        viewModelScope.launch {
            linkState.value = controller.updateLink(id, url)?.let { LinkDialogState(id, it) }
        }
    }

    private fun command(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }
}
