package com.downloadmaster.feature.filemanager

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.downloadmaster.core.storage.DownloadStorage
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class FilesViewModel @Inject constructor(
    private val storage: DownloadStorage,
) : ViewModel() {
    private val filesState = MutableStateFlow<List<File>?>(null)
    val files = filesState.asStateFlow()

    fun refresh() {
        viewModelScope.launch { filesState.value = storage.files() }
    }

    fun delete(file: File) {
        viewModelScope.launch {
            storage.delete(file)
            filesState.value = storage.files()
        }
    }
}
