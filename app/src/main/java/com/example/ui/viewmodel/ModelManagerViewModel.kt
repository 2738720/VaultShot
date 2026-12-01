package com.example.ui.viewmodel

import android.content.Context
import android.os.StatFs
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import com.example.data.repository.ScreenshotRepository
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
    ACTIVE
}

data class CatalogModelUiItem(
    val spec: LocalModelSpec,
    val status: CatalogModelCardStatus,
    val sizeOnDiskBytes: Long,
    val downloadProgress: ModelDownloadProgress?
)

data class ModelManagerUiState(
    val visionCatalogItems: List<CatalogModelUiItem> = emptyList(),
    val totalStorageUsedBytes: Long = 0L,
    val freeStorageBytes: Long = 0L,
    val pendingDeleteTarget: Pair<String, Long>? = null,
    val snackbarMessage: String? = null
) {
    val totalStorageUsedLabel: String
        get() = ModelCatalog.formatBytes(totalStorageUsedBytes)

    val freeStorageLabel: String
        get() = ModelCatalog.formatBytes(freeStorageBytes)
}

class ModelManagerViewModel(
    private val appContext: Context,
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val freeStorageBytes = MutableStateFlow(queryFreeStorageBytes())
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
                    freeStorageBytes.value = queryFreeStorageBytes()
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
        downloadsFlow,
        freeStorageBytes,
        pendingDeleteTarget,
        snackbarMessage
    ) { downloadedMap, downloads, freeBytes, deleteTarget, message ->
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
                downloadProgress = if (download?.isActive == true) download else null
            )
        }

        val totalUsed = ModelCatalog.visionModels.sumOf { downloadedMap[it.fileName] ?: 0L }

        ModelManagerUiState(
            visionCatalogItems = visionCatalogItems,
            totalStorageUsedBytes = totalUsed,
            freeStorageBytes = freeBytes,
            pendingDeleteTarget = deleteTarget,
            snackbarMessage = message
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ModelManagerUiState()
    )

    fun requestDownload(model: LocalModelSpec) {
        val freeBytes = queryFreeStorageBytes()
        freeStorageBytes.value = freeBytes

        val safetyBuffer = 100L * 1024L * 1024L
        if (freeBytes > 0L && freeBytes < model.expectedBytes + safetyBuffer) {
            snackbarMessage.value =
                "Low storage: ${model.shortName} needs ${model.sizeLabel}, but only ${ModelCatalog.formatBytes(freeBytes)} is free."
            return
        }

        ModelDownloadManager.enqueueDownload(appContext, model)
        snackbarMessage.value = "Downloading ${model.shortName} in the background…"
    }

    fun cancelDownload(model: LocalModelSpec) {
        ModelDownloadManager.cancelDownload(appContext, model)
        snackbarMessage.value = "Cancelled ${model.shortName} download"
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
            freeStorageBytes.value = queryFreeStorageBytes()
            val label = ModelCatalog.findByFileName(target.first)?.shortName ?: target.first
            snackbarMessage.value = "Deleted $label • Freed ${ModelCatalog.formatBytes(freed)}"
        }
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    private fun queryFreeStorageBytes(): Long = runCatching {
        StatFs(appContext.filesDir.absolutePath).availableBytes
    }.getOrDefault(0L)

    class Factory(
        private val appContext: Context,
        private val repository: ScreenshotRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ModelManagerViewModel(appContext, repository) as T
        }
    }
}
