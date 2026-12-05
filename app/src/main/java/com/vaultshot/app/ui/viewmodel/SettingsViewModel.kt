package com.vaultshot.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.preferences.AiProviderMode
import com.vaultshot.app.data.preferences.BackgroundIndexFrequency
import com.vaultshot.app.data.preferences.ExpiredHandlingMode
import com.vaultshot.app.data.preferences.OtherAiProviderPreset
import com.vaultshot.app.data.preferences.TranslationEngineMode
import com.vaultshot.app.data.preferences.VaultSettingsState
import com.vaultshot.app.data.repository.IndexingProgress
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.ai.CloudAiConfig
import com.vaultshot.app.domain.cleanup.SmartCleanupResult
import com.vaultshot.app.domain.spacesaver.SpaceSaverCatalog
import com.vaultshot.app.domain.translate.OnDeviceTranslateEngine
import com.vaultshot.app.domain.update.GitHubUpdateManager
import com.vaultshot.app.domain.worker.CloudAiIndexStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val isSettingsLoaded: Boolean = false,
    val settings: VaultSettingsState = VaultSettingsState(),
    val indexingProgress: IndexingProgress = IndexingProgress(),
    val cloudAiIndexStatus: CloudAiIndexStatus = CloudAiIndexStatus(),
    val totalIndexedCount: Int = 0,
    val aiIndexableTotalCount: Int = 0,
    val aiIndexedCount: Int = 0,
    val unindexedAiCount: Int = 0,
    val archivedCount: Int = 0,
    val trashedCount: Int = 0,
    val spaceSaverCandidateCount: Int = 0,
    val spaceSaverEstimatedSavingsBytes: Long = 0L,
    val smartCleanupCount: Int = 0,
    val smartCleanupReclaimableBytes: Long = 0L,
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
        viewModelScope.launch {
            var initialized = false
            var lastWorkId: String? = null
            var lastState: WorkInfo.State? = null
            repository.cloudAiIndexStatus.collect { status ->
                if (!initialized) {
                    initialized = true
                    lastWorkId = status.workId
                    lastState = status.workState
                    return@collect
                }
                val wasActive = lastState == WorkInfo.State.ENQUEUED || lastState == WorkInfo.State.RUNNING
                val failedNow = status.workState == WorkInfo.State.FAILED &&
                    (wasActive || status.workId != lastWorkId)
                lastWorkId = status.workId
                lastState = status.workState

                if (failedNow) {
                    val err = status.errorMessage?.takeIf { it.isNotBlank() } ?: "Smart AI Indexing failed"
                    snackbarMessage.value = "AI Indexing error: $err"
                }
            }
        }
    }

    private val countsBundleFlow = combine(
        repository.activeMediaCount,
        repository.aiIndexableTotalCount,
        repository.aiIndexedCount,
        repository.unindexedAiCount,
        repository.archivedScreenshots,
        repository.trashedCount
    ) { values ->
        val activeCount = values[0] as Int
        val aiIndexableTotal = values[1] as Int
        val aiIndexed = values[2] as Int
        val aiUnindexed = values[3] as Int
        @Suppress("UNCHECKED_CAST")
        val archived = values[4] as List<*>
        val trashed = values[5] as Int
        CountsBundle(
            activeCount = activeCount,
            aiIndexableTotalCount = aiIndexableTotal,
            aiIndexedCount = aiIndexed,
            unindexedAiCount = aiUnindexed,
            archivedCount = archived.size,
            trashedCount = trashed
        )
    }

    private data class CountsBundle(
        val activeCount: Int,
        val aiIndexableTotalCount: Int,
        val aiIndexedCount: Int,
        val unindexedAiCount: Int,
        val archivedCount: Int,
        val trashedCount: Int
    )

    private data class SpaceSaverSummary(
        val candidateCount: Int = 0,
        val estimatedSavingsBytes: Long = 0L
    )

    private val spaceSaverSummaryFlow = combine(
        repository.nonLockedMedia,
        repository.settings
    ) { nonLocked: List<ScreenshotEntity>, settings: VaultSettingsState ->
        val candidates = SpaceSaverCatalog.buildCandidates(
            nonLockedItems = nonLocked,
            optimizedSignatures = settings.spaceSaverOptimizedSignatures
        )
        SpaceSaverSummary(
            candidateCount = candidates.size,
            estimatedSavingsBytes = candidates.sumOf { it.estimatedSavingsBytes }
        )
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        repository.settings,
        repository.indexingProgress,
        repository.cloudAiIndexStatus,
        countsBundleFlow,
        permissionRefreshTrigger,
        installedTranslateLanguagesCount,
        updateManager.isChecking,
        snackbarMessage,
        spaceSaverSummaryFlow,
        repository.smartCleanupResult
    ) { values ->
        val settings = values[0] as VaultSettingsState
        val progress = values[1] as IndexingProgress
        val cloudAiStatus = values[2] as CloudAiIndexStatus
        val counts = values[3] as CountsBundle
        val translatePackCount = values[5] as Int
        val checkingUpdates = values[6] as Boolean
        val message = values[7] as String?
        val spaceSaverSummary = values[8] as SpaceSaverSummary
        val smartCleanup = values[9] as SmartCleanupResult

        SettingsUiState(
            isSettingsLoaded = true,
            settings = settings,
            indexingProgress = progress,
            cloudAiIndexStatus = cloudAiStatus,
            totalIndexedCount = counts.activeCount,
            aiIndexableTotalCount = counts.aiIndexableTotalCount,
            aiIndexedCount = counts.aiIndexedCount,
            unindexedAiCount = counts.unindexedAiCount,
            archivedCount = counts.archivedCount,
            trashedCount = counts.trashedCount,
            spaceSaverCandidateCount = spaceSaverSummary.candidateCount,
            spaceSaverEstimatedSavingsBytes = spaceSaverSummary.estimatedSavingsBytes,
            smartCleanupCount = smartCleanup.totalCount,
            smartCleanupReclaimableBytes = smartCleanup.totalReclaimableBytes,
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

    suspend fun testAndSaveCloudAi(config: CloudAiConfig): Result<String> {
        val result = repository.testCloudAiConnection(config)
        if (result.isSuccess) {
            repository.saveCloudAiConfiguration(
                mode = config.mode,
                otherPreset = config.otherPreset,
                apiKey = config.apiKey,
                verified = true,
                indexingModel = config.effectiveIndexingModel,
                askModel = config.effectiveAskModel,
                customBaseUrl = config.customBaseUrl,
                indexingBatchSize = config.indexingBatchSizeOverride
            )
            snackbarMessage.value = "Connected to ${config.providerDisplayLabel}!"
        }
        return result
    }

    suspend fun saveOfflineOnlyAi() {
        val current = uiState.value.settings
        repository.saveCloudAiConfiguration(
            mode = AiProviderMode.OFFLINE_ONLY,
            otherPreset = current.otherAiProviderPreset,
            apiKey = current.aiApiKey,
            verified = false,
            indexingModel = current.aiIndexingModel,
            askModel = current.aiAskModel,
            customBaseUrl = current.aiCustomBaseUrl,
            indexingBatchSize = current.aiIndexingBatchSize
        )
        snackbarMessage.value = "Switched to 100% Offline Only mode"
    }

    fun setAiIndexingBatchSize(batchSize: Int) {
        viewModelScope.launch {
            repository.updateAiIndexingBatchSize(batchSize)
        }
    }

    fun setSmartAiIndexingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateSmartAiIndexingEnabled(enabled)
            if (!enabled) {
                snackbarMessage.value = "Smart AI Indexing turned off"
            }
        }
    }

    fun startCloudAiIndexing() {
        viewModelScope.launch {
            val latestSettings = repository.settings.first()
            val state = uiState.value
            if (!latestSettings.isCloudAiConfigured) {
                snackbarMessage.value = "Connect an AI API key above first"
                return@launch
            }
            if (state.unindexedAiCount == 0 && state.aiIndexableTotalCount > 0) {
                snackbarMessage.value = "All ${state.aiIndexableTotalCount} photos are already AI indexed"
                return@launch
            }
            repository.updateSmartAiIndexingEnabled(true)
            repository.startCloudAiIndexing()
            snackbarMessage.value = "Smart AI Indexing started in background…"
        }
    }

    fun cancelCloudAiIndexing() {
        repository.cancelCloudAiIndexing()
        snackbarMessage.value = "Smart AI Indexing paused"
    }

    fun reindexAllPhotosWithAi() {
        viewModelScope.launch {
            val latestSettings = repository.settings.first()
            if (!latestSettings.isCloudAiConfigured) {
                snackbarMessage.value = "Connect an AI API key above first"
                return@launch
            }
            repository.reindexAllPhotosWithAi()
            snackbarMessage.value = "Cleared old AI metadata — re-indexing all photos…"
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

    fun setPeopleGroupingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.updatePeopleGroupingEnabled(enabled)
            if (!enabled) {
                snackbarMessage.value = "People & Pets grouping turned off"
            }
        }
    }

    fun setLockboxAutoPrompt(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateLockboxAutoPrompt(enabled)
        }
    }

    fun setStripExifOnShare(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateStripExifOnShare(enabled)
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

    fun setFloatingBottomBarEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateFloatingBottomBarEnabled(enabled)
        }
    }

    fun setTranslationEngineMode(mode: TranslationEngineMode) {
        viewModelScope.launch {
            repository.updateTranslationEngineMode(mode)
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
