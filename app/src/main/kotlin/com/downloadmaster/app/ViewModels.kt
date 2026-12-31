package com.downloadmaster.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.downloadmaster.core.common.DownloadRepository
import com.downloadmaster.core.common.DownloadStatus
import com.downloadmaster.core.common.PlaybackRepository
import com.downloadmaster.core.common.SettingsRepository
import com.downloadmaster.core.common.ThemeMode
import com.downloadmaster.core.storage.DownloadStorage
import com.downloadmaster.core.storage.StorageUsage
import com.downloadmaster.feature.mediaplayer.PlayerLogic
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class MainViewModel @Inject constructor(settings: SettingsRepository) : ViewModel() {
    val themeMode: StateFlow<ThemeMode?> = settings.settings
        .map<_, ThemeMode?> { it.themeMode }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
}

data class DownloadCounts(val unfinished: Int = 0, val completed: Int = 0)

@HiltViewModel
class HomeViewModel @Inject constructor(
    repository: DownloadRepository,
    private val storage: DownloadStorage,
    playback: PlaybackRepository,
) : ViewModel() {
    /** Videos and audio stopped partway through. */
    val unfinished = playback.recent
        .map { list -> list.filter { PlayerLogic.resumeAt(it.positionMs, it.durationMs) > 0 }.take(3) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val counts = repository.observeDownloads()
        .map { items ->
            val completed = items.count { it.status == DownloadStatus.COMPLETED }
            DownloadCounts(items.size - completed, completed)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadCounts())

    private val usageState = MutableStateFlow<StorageUsage?>(null)
    val usage = usageState.asStateFlow()

    fun refreshStorage() {
        viewModelScope.launch { usageState.value = storage.usage() }
    }
}
