package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.preferences.ExpiredHandlingMode
import com.example.data.preferences.VaultSettingsState
import com.example.data.repository.IndexingProgress
import com.example.data.repository.ScreenshotRepository
import com.example.domain.ai.ModelStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val settings: VaultSettingsState = VaultSettingsState(),
    val modelStatus: ModelStatus = ModelStatus.NOT_INSTALLED,
    val loadedModelName: String? = null,
    val modelStatusMessage: String? = null,
    val isImportingModel: Boolean = false,
    val indexingProgress: IndexingProgress = IndexingProgress(),
    val totalIndexedCount: Int = 0,
    val archivedCount: Int = 0,
    val hasMediaPermission: Boolean = false,
    val snackbarMessage: String? = null
)

class SettingsViewModel(
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val isImportingModel = MutableStateFlow(false)
    private val snackbarMessage = MutableStateFlow<String?>(null)
    private val permissionRefreshTrigger = MutableStateFlow(0)

    val uiState: StateFlow<SettingsUiState> = combine(
        repository.settings,
        repository.aiAnalyzer.modelStatus,
        repository.aiAnalyzer.loadedModelName,
        repository.aiAnalyzer.statusMessage,
        isImportingModel,
        repository.indexingProgress,
        repository.activeScreenshots,
        repository.archivedScreenshots,
        permissionRefreshTrigger,
        snackbarMessage
    ) { values ->
        val settings = values[0] as VaultSettingsState
        val status = values[1] as ModelStatus
        val modelName = values[2] as String?
        val statusMsg = values[3] as String?
        val importing = values[4] as Boolean
        val progress = values[5] as IndexingProgress
        @Suppress("UNCHECKED_CAST")
        val active = values[6] as List<*>
        @Suppress("UNCHECKED_CAST")
        val archived = values[7] as List<*>
        val message = values[9] as String?

        SettingsUiState(
            settings = settings,
            modelStatus = status,
            loadedModelName = modelName ?: settings.installedModelName,
            modelStatusMessage = statusMsg,
            isImportingModel = importing,
            indexingProgress = progress,
            totalIndexedCount = active.size,
            archivedCount = archived.size,
            hasMediaPermission = repository.hasMediaPermission(),
            snackbarMessage = message
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SettingsUiState()
    )

    fun refreshPermissionState() {
        permissionRefreshTrigger.value++
    }

    fun setAutoIndex(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateAutoIndex(enabled)
        }
    }

    fun setChargeOnly(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateChargeOnlyIndexing(enabled)
        }
    }

    fun setExpiredHandlingMode(mode: ExpiredHandlingMode) {
        viewModelScope.launch {
            repository.updateExpiredHandlingMode(mode)
            snackbarMessage.value = "Expired policy set to ${mode.label}"
        }
    }

    fun setDefaultReminderLeadHours(hours: Int) {
        viewModelScope.launch {
            repository.updateDefaultReminderLeadHours(hours)
        }
    }

    fun setDarkMode(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateDarkMode(enabled)
        }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateDynamicColor(enabled)
        }
    }

    fun importLocalModel(uri: Uri) {
        viewModelScope.launch {
            isImportingModel.value = true
            try {
                val result = repository.importAndLoadModelFromUri(uri)
                snackbarMessage.value = result.fold(
                    onSuccess = { name -> "LiteRT-LM model ready: $name" },
                    onFailure = { err ->
                        "Model saved, but init failed (${err.message ?: "check format"}). Heuristic NLP remains active."
                    }
                )
            } finally {
                isImportingModel.value = false
            }
        }
    }

    fun removeLocalModel() {
        viewModelScope.launch {
            repository.removeInstalledModel()
            snackbarMessage.value = "Removed local .litertlm model"
        }
    }

    fun loadDemoScreenshots() {
        viewModelScope.launch {
            val count = repository.loadDemoScreenshots()
            snackbarMessage.value = "Loaded & indexed $count demo screenshots locally"
        }
    }

    fun clearDemoScreenshots() {
        viewModelScope.launch {
            repository.clearDemoScreenshots()
            snackbarMessage.value = "Cleared demo screenshots"
        }
    }

    fun scanNow() {
        viewModelScope.launch {
            if (!repository.hasMediaPermission()) {
                snackbarMessage.value = "Grant media access first to scan device Screenshots"
                return@launch
            }
            val count = repository.scanAndIndexDeviceScreenshots()
            snackbarMessage.value = if (count > 0) {
                "Indexed $count new screenshots on-device"
            } else {
                "No new screenshots found in Screenshots folder"
            }
        }
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    class Factory(private val repository: ScreenshotRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(repository) as T
        }
    }
}
