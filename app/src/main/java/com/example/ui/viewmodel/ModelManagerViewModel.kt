package com.example.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import com.example.data.preferences.VaultSettingsState
import com.example.data.repository.ScreenshotRepository
import com.example.domain.ai.ModelStatus
import com.example.domain.models.DeviceCapabilityDetector
import com.example.domain.models.DeviceCapabilityReport
import com.example.domain.models.LocalModelSpec
import com.example.domain.models.ModelCatalog
import com.example.domain.models.ModelDownloadManager
import com.example.domain.models.ModelDownloadProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class CatalogModelCardStatus {
    NOT_DOWNLOADED,
    DOWNLOADING,
    READY,
    ACTIVE
}

data class CatalogModelUiItem(
    val spec: LocalModelSpec,
    val status: CatalogModelCardStatus,
    val sizeOnDiskBytes: Long,
    val isRecommended: Boolean,
    val exceedsDeviceRam: Boolean,
    val downloadProgress: ModelDownloadProgress?
)

data class CustomLocalModelItem(
    val fileName: String,
    val sizeBytes: Long,
    val isActive: Boolean
)

data class ModelManagerUiState(
    val catalogItems: List<CatalogModelUiItem> = emptyList(),
    val visionCatalogItems: List<CatalogModelUiItem> = emptyList(),
    val customModels: List<CustomLocalModelItem> = emptyList(),
    val totalStorageUsedBytes: Long = 0L,
    val activeModelName: String? = null,
    val engineStatus: ModelStatus = ModelStatus.NOT_INSTALLED,
    val capabilityReport: DeviceCapabilityReport? = null,
    val showAutoDetectBanner: Boolean = false,
    val switchingModelFileName: String? = null,
    val isImportingCustom: Boolean = false,
    val lowRamWarningTarget: LocalModelSpec? = null,
    val pendingDeleteTarget: Pair<String, Long>? = null, // fileName to sizeBytes
    val hasCompletedInitialSetup: Boolean = true,
    val lowRamCoolCpuMode: Boolean = true,
    val isLowRamDevice: Boolean = false,
    val snackbarMessage: String? = null
) {
    val totalStorageUsedLabel: String
        get() = ModelCatalog.formatBytes(totalStorageUsedBytes)
}

class ModelManagerViewModel(
    private val appContext: Context,
    private val repository: ScreenshotRepository,
    private val capabilityDetector: DeviceCapabilityDetector
) : ViewModel() {

    private val capabilityReport = MutableStateFlow(capabilityDetector.detect())
    private val showAutoDetectBanner = MutableStateFlow(false)
    private val switchingModelFileName = MutableStateFlow<String?>(null)
    private val isImportingCustom = MutableStateFlow(false)
    private val lowRamWarningTarget = MutableStateFlow<LocalModelSpec?>(null)
    private val pendingDeleteTarget = MutableStateFlow<Pair<String, Long>?>(null)
    private val snackbarMessage = MutableStateFlow<String?>(null)

    private val downloadsFlow = ModelDownloadManager.observeDownloads(appContext)

    init {
        viewModelScope.launch {
            repository.refreshDownloadedModels()
        }
        viewModelScope.launch {
            var previousStates: Map<String, WorkInfo.State> = emptyMap()
            downloadsFlow.collect { map ->
                val justFinished = map.any { (id, prog) ->
                    prog.state == WorkInfo.State.SUCCEEDED &&
                        previousStates[id] != WorkInfo.State.SUCCEEDED
                }
                val justFailed = map.entries.firstOrNull { (id, prog) ->
                    prog.state == WorkInfo.State.FAILED &&
                        previousStates[id] != WorkInfo.State.FAILED
                }
                previousStates = map.mapValues { it.value.state }

                if (justFinished) {
                    repository.refreshDownloadedModels()
                    capabilityReport.value = capabilityDetector.detect()
                }
                if (justFailed != null) {
                    val modelName = ModelCatalog.findById(justFailed.key)?.shortName ?: "Model"
                    val reason = justFailed.value.errorMessage ?: "Network error"
                    snackbarMessage.value = "$modelName download failed: $reason"
                }
            }
        }
    }

    val uiState: StateFlow<ModelManagerUiState> = combine(
        repository.downloadedModels,
        repository.settings,
        repository.aiAnalyzer.modelStatus,
        downloadsFlow,
        capabilityReport,
        showAutoDetectBanner,
        switchingModelFileName,
        isImportingCustom,
        lowRamWarningTarget,
        pendingDeleteTarget,
        snackbarMessage
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val downloadedMap = values[0] as Map<String, Long>
        val settings = values[1] as VaultSettingsState
        val engineStatus = values[2] as ModelStatus
        @Suppress("UNCHECKED_CAST")
        val downloads = values[3] as Map<String, ModelDownloadProgress>
        val report = values[4] as DeviceCapabilityReport
        val showBanner = values[5] as Boolean
        val switching = values[6] as String?
        val importing = values[7] as Boolean
        val lowRamTarget = values[8] as LocalModelSpec?
        @Suppress("UNCHECKED_CAST")
        val deleteTarget = values[9] as Pair<String, Long>?
        val message = values[10] as String?

        val activeFileName = settings.installedModelName
        val catalogFileNames = ModelCatalog.allCatalogModels.map { it.fileName }.toSet()

        val catalogItems = ModelCatalog.allModels.map { spec ->
            val diskSize = downloadedMap[spec.fileName] ?: 0L
            val download = downloads[spec.id]
            val status = when {
                download != null && download.isActive -> CatalogModelCardStatus.DOWNLOADING
                diskSize > 0L && activeFileName == spec.fileName -> CatalogModelCardStatus.ACTIVE
                diskSize > 0L -> CatalogModelCardStatus.READY
                else -> CatalogModelCardStatus.NOT_DOWNLOADED
            }
            CatalogModelUiItem(
                spec = spec,
                status = status,
                sizeOnDiskBytes = diskSize,
                isRecommended = report.recommendedModel.id == spec.id,
                exceedsDeviceRam = capabilityDetector.exceedsDeviceRam(spec, report.detectedRamGb),
                downloadProgress = if (download?.isActive == true) download else null
            )
        }

        val visionCatalogItems = ModelCatalog.visionModels.map { spec ->
            val diskSize = downloadedMap[spec.fileName] ?: 0L
            val download = downloads[spec.id]
            val status = when {
                download != null && download.isActive -> CatalogModelCardStatus.DOWNLOADING
                diskSize > 0L -> CatalogModelCardStatus.ACTIVE
                else -> CatalogModelCardStatus.NOT_DOWNLOADED
            }
            CatalogModelUiItem(
                spec = spec,
                status = status,
                sizeOnDiskBytes = diskSize,
                isRecommended = false,
                exceedsDeviceRam = capabilityDetector.exceedsDeviceRam(spec, report.detectedRamGb),
                downloadProgress = if (download?.isActive == true) download else null
            )
        }

        val customItems = downloadedMap
            .filterKeys { it !in catalogFileNames }
            .map { (name, bytes) ->
                CustomLocalModelItem(
                    fileName = name,
                    sizeBytes = bytes,
                    isActive = activeFileName == name
                )
            }
            .sortedBy { it.fileName }

        val totalUsed = downloadedMap.values.sum()

        ModelManagerUiState(
            catalogItems = catalogItems,
            visionCatalogItems = visionCatalogItems,
            customModels = customItems,
            totalStorageUsedBytes = totalUsed,
            activeModelName = activeFileName,
            engineStatus = engineStatus,
            capabilityReport = report,
            showAutoDetectBanner = showBanner,
            switchingModelFileName = switching,
            isImportingCustom = importing,
            lowRamWarningTarget = lowRamTarget,
            pendingDeleteTarget = deleteTarget,
            hasCompletedInitialSetup = settings.hasCompletedInitialSetup,
            lowRamCoolCpuMode = settings.lowRamCoolCpuMode,
            isLowRamDevice = report.detectedRamGb <= 4,
            snackbarMessage = message
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ModelManagerUiState()
    )

    fun runAutoDetect() {
        val fresh = capabilityDetector.detect()
        capabilityReport.value = fresh
        showAutoDetectBanner.value = true
    }

    fun requestDownload(model: LocalModelSpec) {
        val report = capabilityDetector.detect()
        capabilityReport.value = report

        val safetyBuffer = 100L * 1024L * 1024L
        if (report.freeStorageBytes > 0L && report.freeStorageBytes < model.expectedBytes + safetyBuffer) {
            snackbarMessage.value =
                "Low storage: ${model.shortName} needs ${model.sizeLabel}, but only ${report.freeStorageLabel} is free."
            return
        }

        if (capabilityDetector.exceedsDeviceRam(model, report.detectedRamGb)) {
            lowRamWarningTarget.value = model
        } else {
            startDownloadConfirmed(model)
        }
    }

    fun dismissLowRamWarning() {
        lowRamWarningTarget.value = null
    }

    fun confirmLowRamDownload() {
        val model = lowRamWarningTarget.value ?: return
        lowRamWarningTarget.value = null
        startDownloadConfirmed(model)
    }

    private fun startDownloadConfirmed(model: LocalModelSpec) {
        ModelDownloadManager.enqueueDownload(appContext, model)
        snackbarMessage.value = "Downloading ${model.shortName} in the background…"
    }

    fun cancelDownload(model: LocalModelSpec) {
        ModelDownloadManager.cancelDownload(appContext, model)
        snackbarMessage.value = "Cancelled ${model.shortName} download"
    }

    fun useModel(fileName: String) {
        viewModelScope.launch {
            switchingModelFileName.value = fileName
            try {
                val label = ModelCatalog.findByFileName(fileName)?.shortName ?: fileName
                val result = repository.selectModel(fileName)
                val modeNote = if (uiState.value.lowRamCoolCpuMode) {
                    "Low-RAM / Cool CPU"
                } else {
                    "CPU backend"
                }
                snackbarMessage.value = result.fold(
                    onSuccess = { "$label is now active ($modeNote)" },
                    onFailure = { err ->
                        "$label selected (${err.message ?: "verified on next run"}). Heuristic fallback stays ready."
                    }
                )
            } finally {
                switchingModelFileName.value = null
            }
        }
    }

    fun requestDeleteModel(fileName: String, sizeBytes: Long) {
        pendingDeleteTarget.value = fileName to sizeBytes
    }

    fun dismissDeleteDialog() {
        pendingDeleteTarget.value = null
    }

    fun confirmDeleteModel() {
        val target = pendingDeleteTarget.value ?: return
        pendingDeleteTarget.value = null
        viewModelScope.launch {
            val freed = repository.deleteModel(target.first)
            capabilityReport.value = capabilityDetector.detect()
            val label = ModelCatalog.findByFileName(target.first)?.shortName ?: target.first
            snackbarMessage.value = "Deleted $label • Freed ${ModelCatalog.formatBytes(freed)}"
        }
    }

    fun importCustomModel(uri: Uri) {
        viewModelScope.launch {
            isImportingCustom.value = true
            try {
                val result = repository.importAndLoadModelFromUri(uri)
                capabilityReport.value = capabilityDetector.detect()
                snackbarMessage.value = result.fold(
                    onSuccess = { name -> "Imported & activated $name" },
                    onFailure = { err ->
                        "Imported model, but init reported: ${err.message ?: "check format"}"
                    }
                )
            } finally {
                isImportingCustom.value = false
            }
        }
    }

    fun setLowRamCoolCpuMode(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateLowRamCoolCpuMode(enabled)
            snackbarMessage.value = if (enabled) {
                "Low-RAM / Cool CPU Mode enabled (1024 token cap)"
            } else {
                "Low-RAM / Cool CPU Mode turned off (2048 token cap)"
            }
        }
    }

    fun completeSetupAndStartIndexing(onStarted: () -> Unit) {
        repository.startInitialIndexingAsync()
        onStarted()
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    class Factory(
        private val appContext: Context,
        private val repository: ScreenshotRepository,
        private val capabilityDetector: DeviceCapabilityDetector
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ModelManagerViewModel(appContext, repository, capabilityDetector) as T
        }
    }
}
