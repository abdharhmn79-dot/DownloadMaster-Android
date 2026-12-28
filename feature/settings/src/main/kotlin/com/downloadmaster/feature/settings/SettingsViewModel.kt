package com.downloadmaster.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.downloadmaster.core.common.AppSettings
import com.downloadmaster.core.common.SettingsRepository
import com.downloadmaster.core.common.ThemeMode
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repository: SettingsRepository,
) : ViewModel() {
    val settings = repository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    fun setTheme(mode: ThemeMode) {
        viewModelScope.launch { repository.setThemeMode(mode) }
    }

    fun setWifiOnly(enabled: Boolean) {
        viewModelScope.launch { repository.setWifiOnly(enabled) }
    }

    fun setDefaultConnections(count: Int) {
        viewModelScope.launch { repository.setDefaultConnections(count) }
    }

    fun setMaxConcurrent(count: Int) {
        viewModelScope.launch { repository.setMaxConcurrent(count) }
    }
}
