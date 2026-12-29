package com.downloadmaster.feature.browser

import android.os.Bundle
import android.webkit.HttpAuthHandler
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.downloadmaster.core.common.AddDownloadResult
import com.downloadmaster.core.common.AddDownloadUseCase
import com.downloadmaster.core.common.BrowserPreferences
import com.downloadmaster.core.common.BrowserRepository
import com.downloadmaster.core.common.DownloadOptions
import com.downloadmaster.core.common.DownloadRepository
import com.downloadmaster.core.common.SavedTab
import com.downloadmaster.core.common.SitePermission
import com.downloadmaster.core.common.SitePermissionKind
import com.downloadmaster.core.security.FileNames
import com.downloadmaster.feature.videograbber.CatalogState
import com.downloadmaster.feature.videograbber.MediaCatalogs
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class BrowserViewModel @Inject constructor(
    private val repository: BrowserRepository,
    downloads: DownloadRepository,
    private val addDownload: AddDownloadUseCase,
    val catalogs: MediaCatalogs,
    val blocker: AdBlockManager,
) : ViewModel() {
    private val tabState = MutableStateFlow<Tabs?>(null)

    /** Null until the saved tabs have been read. */
    val tabs = tabState.asStateFlow()

    private val pageState = MutableStateFlow<Map<Long, TabPage>>(emptyMap())
    val pages = pageState.asStateFlow()

    /** Back stacks of tabs whose WebView was freed. */
    val savedStates = HashMap<Long, Bundle>()

    private val preferenceState = MutableStateFlow(BrowserPreferences())
    val preferences = preferenceState.asStateFlow()
    val bookmarks = repository.bookmarks.stateNow(emptyList())
    val history = repository.history.stateNow(emptyList())
    val permissions = repository.permissions.stateNow(emptyList())
    val adExceptions = repository.adExceptions.stateNow(emptyList())
    val activeDownloads = downloads.observeDownloads().map { list -> list.count { it.status.isPending } }
        .stateNow(0)

    @OptIn(ExperimentalCoroutinesApi::class)
    val media = catalogs.active.flatMapLatest { it.state }.stateNow(CatalogState())

    private val promptState = MutableStateFlow<PermissionPrompt?>(null)
    val prompt = promptState.asStateFlow()
    private val authState = MutableStateFlow<AuthPrompt?>(null)
    val auth = authState.asStateFlow()
    private val pendingState = MutableStateFlow<PendingDownload?>(null)
    val pending = pendingState.asStateFlow()
    private val linkState = MutableStateFlow<String?>(null)
    val linkMenu = linkState.asStateFlow()
    private val noticeState = MutableStateFlow<Int?>(null)
    val notice = noticeState.asStateFlow()
    private val updateState = MutableStateFlow(false)
    val updatingList = updateState.asStateFlow()

    init {
        viewModelScope.launch {
            preferenceState.value = repository.preferences.first()
            launch { repository.preferences.collect { preferenceState.value = it } }
            val saved = repository.savedTabs()
            tabState.value = Tabs.restore(
                saved.map { Tab(it.id, it.url, it.title) },
                saved.firstOrNull { it.active }?.id,
            )
            launch {
                tabState.filterNotNull().map { it.activeId }.distinctUntilChanged().collect(catalogs::select)
            }
            // Private tabs are never written to disk.
            tabState.filterNotNull()
                .map { state ->
                    state.items.filter { !it.private }.map {
                        SavedTab(it.id, UrlSafety.withoutCredentials(it.url), it.title, it.id == state.activeId)
                    }
                }
                .distinctUntilChanged()
                .collect(repository::saveTabs)
        }
    }

    private fun <T> Flow<T>.stateNow(initial: T): StateFlow<T> =
        stateIn(viewModelScope, SharingStarted.Eagerly, initial)

    private fun change(edit: (Tabs) -> Tabs) = tabState.update { it?.let(edit) }

    private fun tab(id: Long): Tab? = tabState.value?.items?.firstOrNull { it.id == id }

    private fun page(id: Long, edit: (TabPage) -> TabPage) =
        pageState.update { it + (id to edit(it[id] ?: TabPage())) }

    fun newTab(url: String = "", private: Boolean = false) {
        if (private && !PrivateProfile.supported) return notify(R.string.browser_private_unsupported)
        change { it.open(url, private) }
    }

    fun selectTab(id: Long) = change { it.select(id) }

    fun closeTab(id: Long) {
        val hadPrivate = tabState.value?.items?.any { it.private } == true
        change { it.close(id) }
        savedStates.remove(id)
        catalogs.remove(id)
        pageState.update { it - id }
        if (hadPrivate && tabState.value?.items?.none { it.private } == true) PrivateProfile.wipe()
    }

    fun closeAllPrivate() {
        tabState.value?.items?.filter { it.private }?.forEach { closeTab(it.id) }
    }

    fun openPopup(from: Long): Tab? {
        val parent = tab(from) ?: return null
        change { it.select(from).open(private = parent.private) }
        return tabState.value?.active
    }

    fun onPopupBlocked(id: Long) {
        closeTab(id)
        notify(R.string.browser_popup_blocked)
    }

    fun load(id: Long, url: String) {
        change { it.update(id, url = url) }
    }

    /** Back to the start page: the tab forgets its page. */
    fun goHome(id: Long) {
        savedStates.remove(id)
        catalogs.of(id).startPage("")
        change { it.update(id, url = "", title = "") }
        pageState.update { it - id }
    }

    fun onPageStarted(id: Long, url: String) {
        change { it.update(id, url = url, title = "") }
        page(id) { it.copy(blocked = 0) }
    }

    fun onUrlChanged(id: Long, url: String, canGoBack: Boolean, canGoForward: Boolean) {
        if (url.startsWith("http")) change { it.update(id, url = url) }
        page(id) { it.copy(canGoBack = canGoBack, canGoForward = canGoForward) }
    }

    fun onPageFinished(id: Long, url: String, title: String, canGoBack: Boolean, canGoForward: Boolean) {
        change { it.update(id, title = title) }
        page(id) { it.copy(progress = 100, canGoBack = canGoBack, canGoForward = canGoForward) }
        record(id, url, title)
    }

    fun onTitle(id: Long, url: String, title: String) {
        change { it.update(id, title = title) }
        record(id, url, title)
    }

    private fun record(id: Long, url: String, title: String) {
        if (tab(id)?.private != false || !url.startsWith("http")) return
        viewModelScope.launch { repository.recordVisit(UrlSafety.withoutCredentials(url), title) }
    }

    fun onProgress(id: Long, progress: Int) = page(id) { it.copy(progress = progress) }

    /** Safe from WebView background threads. */
    fun onBlocked(id: Long) = page(id) { it.copy(blocked = it.blocked + 1) }

    fun toggleBookmark() {
        val current = tabState.value?.active ?: return
        if (current.url.isEmpty()) return
        val url = UrlSafety.withoutCredentials(current.url)
        viewModelScope.launch {
            if (bookmarks.value.any { it.url == url }) {
                repository.removeBookmark(url)
            } else {
                repository.addBookmark(url, current.title.ifBlank { url })
            }
        }
    }

    fun removeBookmark(url: String) = persist { repository.removeBookmark(url) }
    fun deleteHistory(id: Long) = persist { repository.deleteHistory(id) }
    fun clearHistory() = persist { repository.clearHistory() }
    fun savePreferences(value: BrowserPreferences) = persist { repository.savePreferences(value) }
    fun setAdException(host: String, excepted: Boolean) = persist { repository.setAdException(host, excepted) }
    fun deletePermission(permission: SitePermission) =
        persist { repository.deletePermission(permission.origin, permission.kind) }

    private fun persist(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    fun updateBlockList() {
        if (updateState.value) return
        updateState.value = true
        viewModelScope.launch {
            val result = blocker.update()
            updateState.value = false
            notify(if (result.isSuccess) R.string.browser_list_updated else R.string.browser_list_failed)
        }
    }

    fun requestPermission(
        private: Boolean,
        origin: String,
        kinds: List<SitePermissionKind>,
        answer: (Boolean) -> Unit,
    ) {
        // Private tabs neither use nor keep remembered decisions.
        val stored = if (private) emptyList() else permissions.value.filter { it.origin == origin }
        val decisions = kinds.map { kind -> stored.firstOrNull { it.kind == kind }?.allowed }
        if (promptState.value != null || decisions.any { it == false }) return answer(false)
        promptState.value = PermissionPrompt(origin, kinds, decisions.all { it == true }, !private, answer)
    }

    fun resolvePermission(allowed: Boolean, remember: Boolean) {
        val request = promptState.value ?: return
        promptState.value = null
        if (remember && request.canRemember) {
            persist {
                request.kinds.forEach { repository.savePermission(SitePermission(request.origin, it, allowed)) }
            }
        }
        request.answer(allowed)
    }

    fun askCredentials(host: String, handler: HttpAuthHandler) {
        if (authState.value != null) return handler.cancel()
        authState.value = AuthPrompt(host, handler)
    }

    /** The credentials go to the server and are not stored by the app. */
    fun answerCredentials(user: String?, password: String) {
        val request = authState.value ?: return
        authState.value = null
        if (user == null) request.handler.cancel() else request.handler.proceed(user, password)
    }

    fun showLinkMenu(url: String) {
        if (url.startsWith("http")) linkState.value = url
    }

    fun dismissLinkMenu() {
        linkState.value = null
    }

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
            val result = addDownload(
                request.url,
                request.suggestedName,
                request.mimeType,
                DownloadOptions(headers = request.headers),
            )
            notify(if (result is AddDownloadResult.Added) R.string.browser_added else R.string.browser_rejected)
        }
    }

    fun notify(message: Int) {
        noticeState.value = message
    }

    fun dismissNotice() {
        noticeState.value = null
    }
}
