package com.downloadmaster.feature.cloud

import android.app.PendingIntent
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.downloadmaster.core.cloud.CloudException
import com.downloadmaster.core.cloud.CloudItem
import com.downloadmaster.core.cloud.CloudPage
import com.downloadmaster.core.cloud.CloudProblem
import com.downloadmaster.core.cloud.CloudService
import com.downloadmaster.core.cloud.CloudSource
import com.downloadmaster.core.cloud.DriveClient
import com.downloadmaster.core.cloud.DropboxClient
import com.downloadmaster.core.cloud.DropboxSession
import com.downloadmaster.core.common.AddDownloadResult
import com.downloadmaster.core.common.AddDownloadUseCase
import com.downloadmaster.core.common.DownloadOptions
import com.downloadmaster.core.common.SecretStore
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val GOOGLE_FLAG = "google.connected"

data class CloudFolder(val id: String, val name: String)

data class CloudState(
    val googleConnected: Boolean = false,
    val dropboxConnected: Boolean = false,
    val dropboxKey: String = "",
    /** Null on the accounts page. */
    val service: CloudService? = null,
    val folders: List<CloudFolder> = emptyList(),
    val items: List<CloudItem> = emptyList(),
    val nextCursor: String? = null,
    val loading: Boolean = false,
    val message: Int? = null,
    val consent: PendingIntent? = null,
    val browse: String? = null,
)

@HiltViewModel
class CloudViewModel @Inject constructor(
    private val google: GoogleAccess,
    private val drive: DriveClient,
    private val dropboxSession: DropboxSession,
    private val dropbox: DropboxClient,
    private val secrets: SecretStore,
    private val addDownload: AddDownloadUseCase,
) : ViewModel() {
    private val mutableState = MutableStateFlow(CloudState())
    val state = mutableState.asStateFlow()
    private var loading: Job? = null

    /** Called whenever the screen is shown, because sign-in finishes outside it. */
    fun refreshAccounts() {
        viewModelScope.launch {
            val googleConnected = secrets.get(GOOGLE_FLAG) != null
            val dropboxConnected = dropboxSession.connected()
            val key = dropboxSession.appKey()
            mutableState.update {
                it.copy(
                    googleConnected = googleConnected,
                    dropboxConnected = dropboxConnected,
                    dropboxKey = key,
                )
            }
        }
    }

    fun connectGoogle() = guarded {
        when (val grant = google.grant()) {
            is GoogleGrant.Token -> googleReady()
            is GoogleGrant.NeedsConsent -> mutableState.update { it.copy(consent = grant.intent) }
        }
    }

    fun consentShown() {
        mutableState.update { it.copy(consent = null) }
    }

    fun onConsentResult(data: Intent?) = guarded {
        if (google.tokenFromConsent(data) == null) throw CloudException(CloudProblem.AUTH, "Denied")
        googleReady()
    }

    private suspend fun googleReady() {
        secrets.put(GOOGLE_FLAG, "yes")
        mutableState.update { it.copy(googleConnected = true) }
    }

    fun connectDropbox(appKey: String) {
        viewModelScope.launch {
            try {
                val url = dropboxSession.begin(appKey, DROPBOX_REDIRECT)
                mutableState.update { it.copy(browse = url) }
            } catch (_: IllegalArgumentException) {
                mutableState.update { it.copy(message = R.string.cloud_bad_key) }
            }
        }
    }

    fun browserOpened(opened: Boolean) {
        mutableState.update { it.copy(browse = null, message = if (opened) null else R.string.cloud_no_browser) }
    }

    fun disconnect(service: CloudService) {
        viewModelScope.launch {
            if (service == CloudService.DRIVE) secrets.put(GOOGLE_FLAG, null) else dropboxSession.disconnect()
            refreshAccounts()
        }
    }

    fun openService(service: CloudService) {
        val root = if (service == CloudService.DRIVE) "root" else ""
        load(service, listOf(CloudFolder(root, "")))
    }

    fun openFolder(item: CloudItem) {
        val current = state.value
        val service = current.service ?: return
        load(service, current.folders + CloudFolder(item.id, item.name))
    }

    fun up() {
        val current = state.value
        val service = current.service ?: return
        if (current.folders.size <= 1) {
            loading?.cancel()
            mutableState.update {
                it.copy(service = null, folders = emptyList(), items = emptyList(), loading = false)
            }
        } else {
            load(service, current.folders.dropLast(1))
        }
    }

    private suspend fun page(service: CloudService, folder: String, cursor: String?): CloudPage =
        if (service == CloudService.DRIVE) {
            drive.list(google.token(), folder, cursor)
        } else {
            dropbox.list(dropboxSession.accessToken(), folder, cursor)
        }

    private fun load(service: CloudService, folders: List<CloudFolder>, cursor: String? = null) {
        loading?.cancel()
        mutableState.update {
            it.copy(
                service = service, folders = folders, loading = true,
                items = if (cursor == null) emptyList() else it.items,
                nextCursor = null,
            )
        }
        loading = guarded {
            val page = page(service, folders.last().id, cursor)
            // A Drive shortcut and its target share an id, and list keys must be unique.
            mutableState.update {
                it.copy(items = (it.items + page.items).distinctBy(CloudItem::id), nextCursor = page.nextCursor, loading = false)
            }
        }
    }

    fun loadMore() {
        val current = state.value
        val service = current.service ?: return
        load(service, current.folders, current.nextCursor ?: return)
    }

    fun download(item: CloudItem) {
        val service = state.value.service ?: return
        viewModelScope.launch {
            // The engine replaces this address with a fresh authorized link when it starts.
            val placeholder = if (service == CloudService.DRIVE) {
                drive.downloadUrl(item.id, item.exportType)
            } else {
                "https://content.dropboxapi.com/file"
            }
            val options = DownloadOptions(source = CloudSource(service, item.id, item.exportType).encode())
            val result = addDownload(placeholder, item.name, item.mimeType, options)
            mutableState.update {
                it.copy(
                    message = if (result is AddDownloadResult.Added) R.string.cloud_added else R.string.cloud_rejected,
                )
            }
        }
    }

    fun dismissMessage() {
        mutableState.update { it.copy(message = null) }
    }

    private fun guarded(block: suspend () -> Unit): Job = viewModelScope.launch {
        try {
            block()
        } catch (error: CloudException) {
            val message = when (error.problem) {
                CloudProblem.AUTH -> R.string.cloud_sign_in_failed
                CloudProblem.NETWORK -> R.string.cloud_network
                CloudProblem.REFUSED -> R.string.cloud_refused
            }
            mutableState.update { it.copy(loading = false, message = message) }
        }
    }
}
