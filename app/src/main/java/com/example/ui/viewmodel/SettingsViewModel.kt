package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import com.example.data.preferences.BackgroundIndexFrequency
import com.example.data.preferences.ExpiredHandlingMode
import com.example.data.preferences.VaultSettingsState
import com.example.data.repository.IndexingProgress
import com.example.data.repository.ScreenshotRepository
import com.example.domain.ai.ModelStatus
import com.example.domain.translate.OnDeviceTranslateEngine
import com.example.domain.update.GitHubUpdateManager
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
    val hasVideoPermission: Boolean = false,
    val installedTranslateLanguagesCount: Int = 0,
    val isCheckingForUpdates: Boolean = false,
    val snackbarMessage: String? = null
)

class SettingsViewModel(
    private val repository: ScreenshotRepository,
    private val updateManager: GitHubUpdateManager
) : ViewModel() {

    private val isImportingModel = MutableStateFlow(false)
    private val snackbarMessage = MutableStateFlow<String?>(null)
    private val permissionRefreshTrigger = MutableStateFlow(0)
    private val installedTranslateLanguagesCount = MutableStateFlow(0)

    init {
        refreshInstalledTranslateLanguages()
        viewModelScope.launch {
            updateManager.statusMessages.collect { message ->
                snackbarMessage.value = message
            }
        }
        viewModelScope.launch {
            var initialized = false
            var lastWorkId: String? = null
            var lastState: WorkInfo.State? = null
            repository.backgroundScanSnapshots.collect { snapshot ->
                if (!initialized) {
                    initialized = true
                    lastWorkId = snapshot.workId
                    lastState = snapshot.state
                    return@collect
                }
                val wasActive = lastState == WorkInfo.State.ENQUEUED || lastState == WorkInfo.State.RUNNING
                val finishedNow = snapshot.state == WorkInfo.State.SUCCEEDED &&
                    (wasActive || snapshot.workId != lastWorkId)
                lastWorkId = snapshot.workId
                lastState = snapshot.state

                if (finishedNow) {
                    val count = snapshot.indexedCount
                    snackbarMessage.value = if (count > 0) {
                        "Indexed $count new media item${if (count == 1) "" else "s"} on-device"
                    } else {
                        "No new items found in enabled media sources"
                    }
                }
            }
        }
    }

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
        installedTranslateLanguagesCount,
        updateManager.isChecking,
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
        val translatePackCount = values[9] as Int
        val checkingUpdates = values[10] as Boolean
        val message = values[11] as String?

        SettingsUiState(
            settings = settings,
            modelStatus = status,
            loadedModelName = modelName ?: settings.installedModelName,
            modelStatusMessage = statusMsg,
            isImportingModel = importing,
            indexingProgress = progress,
            totalIndexedCount = active.size,
            archivedCount = archived.size,
            hasMediaPermission = repository.hasPermissionForEnabledSources(settings),
            hasVideoPermission = repository.hasVideoPermission(),
            installedTranslateLanguagesCount = translatePackCount,
            isCheckingForUpdates = checkingUpdates,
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

    fun refreshInstalledTranslateLanguages() {
        viewModelScope.launch {
            installedTranslateLanguagesCount.value =
                OnDeviceTranslateEngine.getDownloadedLanguageCodes().size
        }
    }

    fun setIndexScreenshots(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateIndexScreenshots(enabled)
        }
    }

    fun setIndexAllPhotos(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateIndexAllPhotos(enabled)
            if (enabled && uiState.value.settings.useMonitoredFolders) {
                repository.updateMonitoredFolders(
                    useCustomFilter = false,
                    bucketIds = emptySet(),
                    folderNames = emptySet(),
                    triggerScan = false
                )
            }
            permissionRefreshTrigger.value++
            if (enabled) {
                val updatedSettings = uiState.value.settings.copy(
                    indexAllPhotos = true,
                    useMonitoredFolders = false
                )
                if (!updatedSettings.hasCompletedInitialSetup) {
                    repository.completeInitialSetup()
                }
                if (repository.hasPermissionForEnabledSources(updatedSettings)) {
                    repository.enqueueBackgroundScan(replaceExisting = true)
                    snackbarMessage.value = "Scanning all device photos & videos…"
                }
            }
        }
    }

    fun setIndexVideos(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateIndexVideos(enabled)
            permissionRefreshTrigger.value++
            if (enabled && repository.hasVideoPermission()) {
                val updatedSettings = uiState.value.settings.copy(indexVideos = true)
                if (!updatedSettings.hasCompletedInitialSetup) {
                    repository.completeInitialSetup()
                }
                repository.enqueueBackgroundScan(replaceExisting = true)
            }
        }
    }

    fun setLockboxAutoPrompt(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateLockboxAutoPrompt(enabled)
        }
    }

    fun showMessage(message: String) {
        snackbarMessage.value = message
    }

    fun setAutoIndex(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateAutoIndex(enabled)
        }
    }

    fun setIndexFrequency(frequency: BackgroundIndexFrequency) {
        viewModelScope.launch {
            repository.updateIndexFrequency(frequency)
            snackbarMessage.value = "Background check set to ${frequency.label}"
        }
    }

    fun setChargeOnly(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateChargeOnlyIndexing(enabled)
        }
    }

    fun setPauseOnLowBattery(enabled: Boolean) {
        viewModelScope.launch {
            repository.updatePauseOnLowBattery(enabled)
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

    fun setAutoCheckUpdates(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateAutoCheckUpdates(enabled)
        }
    }

    fun checkForUpdatesManually() {
        updateManager.checkForUpdateManually()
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

    fun reindexLibraryWithActiveModel() {
        viewModelScope.launch {
            if (uiState.value.indexingProgress.isRunning) return@launch
            if (uiState.value.modelStatus != ModelStatus.READY) {
                snackbarMessage.value = "Download and activate a local AI model first"
                return@launch
            }
            if (uiState.value.totalIndexedCount == 0) {
                snackbarMessage.value = "No indexed items in your vault yet"
                return@launch
            }
            val count = repository.reindexLibraryWithActiveModel()
            snackbarMessage.value = if (count > 0) {
                "Re-indexed $count item${if (count == 1) "" else "s"} with local AI"
            } else {
                "Nothing to re-index"
            }
        }
    }

    fun cancelIndexing() {
        repository.cancelIndexing()
        snackbarMessage.value = "Indexing stopped"
    }

    fun scanNow() {
        viewModelScope.launch {
            val currentSettings = uiState.value.settings
            val anySourceEnabled = if (currentSettings.useMonitoredFolders) {
                currentSettings.monitoredBucketIds.isNotEmpty()
            } else {
                currentSettings.indexScreenshots ||
                    currentSettings.indexAllPhotos ||
                    currentSettings.indexVideos
            }
            if (!anySourceEnabled) {
                snackbarMessage.value = if (currentSettings.useMonitoredFolders) {
                    "Enable at least one folder in Monitored Folders to scan"
                } else {
                    "Enable at least one Media Source above to scan"
                }
                return@launch
            }
            if (!repository.hasPermissionForEnabledSources(currentSettings)) {
                snackbarMessage.value = "Grant media access first to scan selected sources"
                return@launch
            }
            if (!currentSettings.hasCompletedInitialSetup) {
                repository.completeInitialSetup()
            }
            repository.enqueueBackgroundScan()
        }
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    class Factory(
        private val repository: ScreenshotRepository,
        private val updateManager: GitHubUpdateManager
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(repository, updateManager) as T
        }
    }
}
