package com.vaultshot.app.ui.viewmodel

import android.content.Context
import android.content.IntentSender
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import coil.imageLoader
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.crop.CropAspectRatioPreset
import com.vaultshot.app.domain.crop.CropRect
import com.vaultshot.app.domain.crop.SmartCropAnalysis
import com.vaultshot.app.domain.crop.SmartCropEngine
import com.vaultshot.app.domain.crop.SmartCropExporter
import com.vaultshot.app.domain.crop.SmartCropOption
import com.vaultshot.app.domain.redaction.RedactionRenderer
import com.vaultshot.app.domain.studio.PhotoStudioExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SmartCropUiState(
    val isLoading: Boolean = true,
    val isAnalyzing: Boolean = true,
    val displayName: String = "",
    val sourceUri: String = "",
    val isLockedItem: Boolean = false,
    val sourceBitmap: Bitmap? = null,
    val analysis: SmartCropAnalysis? = null,
    val cropOptions: List<SmartCropOption> = emptyList(),
    val selectedOptionId: String? = null,
    val selectedAspectPreset: CropAspectRatioPreset = CropAspectRatioPreset.FREE,
    val cropRect: CropRect = CropRect.FULL,
    val engineLabel: String = "Analyzing…",
    val usedVisionAi: Boolean = false,
    val fallbackNote: String? = null,
    val isExporting: Boolean = false,
    val errorMessage: String? = null,
    val snackbarMessage: String? = null
)

class SmartCropViewModel(
    private val appContext: Context,
    private val screenshotId: Long,
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(SmartCropUiState())
    val uiState: StateFlow<SmartCropUiState> = _uiState.asStateFlow()

    private var sourceEntity: ScreenshotEntity? = null
    private var pendingOverwriteBitmap: Bitmap? = null
    private var analysisJob: Job? = null

    init {
        loadAndAnalyze()
    }

    private fun loadAndAnalyze() {
        analysisJob?.cancel()
        analysisJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = it.sourceBitmap == null,
                    isAnalyzing = true,
                    errorMessage = null,
                    fallbackNote = null,
                    engineLabel = "Loading…"
                )
            }
            val entity = sourceEntity ?: repository.observeById(screenshotId).firstOrNull()
            if (entity == null) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isAnalyzing = false,
                        errorMessage = "Unable to find this item in VaultShot."
                    )
                }
                return@launch
            }
            sourceEntity = entity

            val bitmap = _uiState.value.sourceBitmap ?: withContext(Dispatchers.IO) {
                RedactionRenderer.loadNormalizedBitmap(
                    context = appContext,
                    contentUri = entity.effectiveMediaUri,
                    maxDimension = PREVIEW_MAX_DIM
                )
            }
            if (bitmap == null) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isAnalyzing = false,
                        displayName = entity.displayName,
                        errorMessage = "Could not load image for Smart Crop."
                    )
                }
                return@launch
            }

            val config = repository.currentCloudAiConfig()
            val isOnline = withContext(Dispatchers.IO) { repository.isDeviceOnline() }
            val analyzingLabel = if (config.isConfigured && isOnline) {
                "Vision AI analyzing…"
            } else {
                "Smart detecting…"
            }

            _uiState.update {
                it.copy(
                    isLoading = false,
                    isAnalyzing = true,
                    displayName = entity.displayName,
                    sourceUri = entity.effectiveMediaUri,
                    isLockedItem = entity.isLocked,
                    sourceBitmap = bitmap,
                    engineLabel = analyzingLabel
                )
            }

            val analysis = SmartCropEngine.analyze(
                bitmap = bitmap,
                cloudAiClient = repository.getCloudAiClient(),
                cloudAiConfig = config,
                isOnline = isOnline
            )

            val firstOption = analysis.options.firstOrNull()
            _uiState.update {
                it.copy(
                    isAnalyzing = false,
                    analysis = analysis,
                    cropOptions = analysis.options,
                    selectedOptionId = firstOption?.id,
                    selectedAspectPreset = CropAspectRatioPreset.FREE,
                    cropRect = firstOption?.rect ?: CropRect.FULL,
                    engineLabel = analysis.engineLabel,
                    usedVisionAi = analysis.usedVisionAi,
                    fallbackNote = analysis.fallbackNote
                )
            }
        }
    }

    fun reanalyze() {
        if (_uiState.value.isAnalyzing || _uiState.value.isExporting) return
        loadAndAnalyze()
    }

    fun selectCropOption(option: SmartCropOption) {
        _uiState.update {
            it.copy(
                selectedOptionId = option.id,
                selectedAspectPreset = CropAspectRatioPreset.FREE,
                cropRect = option.rect
            )
        }
    }

    fun selectAspectPreset(preset: CropAspectRatioPreset) {
        val current = _uiState.value
        val bitmap = current.sourceBitmap
        val ratio = preset.aspectRatio
        if (ratio == null || bitmap == null) {
            _uiState.update {
                it.copy(selectedAspectPreset = CropAspectRatioPreset.FREE)
            }
            return
        }

        val imageAspect = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat()
        val anchorRect = if (current.cropRect.area > 0.96f) {
            current.analysis?.bestCrop ?: current.cropRect
        } else {
            current.cropRect
        }

        val fitted = current.cropRect.fitAspectAround(
            targetAspect = ratio,
            imageAspect = imageAspect,
            anchorX = anchorRect.centerX,
            anchorY = anchorRect.centerY
        )

        _uiState.update {
            it.copy(
                selectedOptionId = null,
                selectedAspectPreset = preset,
                cropRect = fitted
            )
        }
    }

    fun resetToFreeCrop() {
        _uiState.update {
            it.copy(
                selectedOptionId = null,
                selectedAspectPreset = CropAspectRatioPreset.FREE,
                cropRect = CropRect.FULL
            )
        }
    }

    fun updateCropRectManually(rect: CropRect) {
        val clamped = rect
            .clamped(CropRect.FULL)
            .ensureMinSize(minSize = CropRect.MIN_CROP_FRACTION, bounds = CropRect.FULL)
        _uiState.update {
            it.copy(
                selectedOptionId = null,
                cropRect = clamped
            )
        }
    }

    fun copyCropped() {
        val current = _uiState.value
        val previewBitmap = current.sourceBitmap ?: return
        if (current.isExporting) return

        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            val highRes = loadHighResSourceOrFallback(previewBitmap)
            try {
                val ok = SmartCropExporter.copyCroppedToClipboard(
                    context = appContext,
                    source = highRes,
                    rect = current.cropRect
                )
                _uiState.update {
                    it.copy(
                        isExporting = false,
                        snackbarMessage = if (ok) {
                            "Cropped image copied to clipboard"
                        } else {
                            "Unable to copy cropped image"
                        }
                    )
                }
            } finally {
                if (highRes !== previewBitmap && !highRes.isRecycled) {
                    highRes.recycle()
                }
            }
        }
    }

    fun shareCropped(onUriReady: (Uri) -> Unit) {
        val current = _uiState.value
        val previewBitmap = current.sourceBitmap ?: return
        if (current.isExporting) return

        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            val highRes = loadHighResSourceOrFallback(previewBitmap)
            try {
                val uri = SmartCropExporter.exportToShareCacheUri(
                    context = appContext,
                    source = highRes,
                    rect = current.cropRect
                )
                onUriReady(uri)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(snackbarMessage = "Failed to prepare cropped share: ${e.message ?: "error"}")
                }
            } finally {
                if (highRes !== previewBitmap && !highRes.isRecycled) {
                    highRes.recycle()
                }
                _uiState.update { it.copy(isExporting = false) }
            }
        }
    }

    fun saveCroppedCopy() {
        val current = _uiState.value
        val previewBitmap = current.sourceBitmap ?: return
        if (current.isExporting) return

        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            val highRes = loadHighResSourceOrFallback(previewBitmap)
            try {
                val saved = SmartCropExporter.saveCroppedCopyToGallery(
                    context = appContext,
                    source = highRes,
                    rect = current.cropRect,
                    originalDisplayName = current.displayName
                )
                if (saved != null) {
                    repository.indexEditedMediaCopy(
                        savedUri = saved.uri,
                        displayName = saved.displayName,
                        width = saved.width,
                        height = saved.height,
                        fileSizeBytes = saved.fileSizeBytes,
                        sourceItem = sourceEntity
                    )
                    _uiState.update {
                        it.copy(
                            isExporting = false,
                            snackbarMessage = "Saved cropped copy to Pictures/VaultShot"
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isExporting = false,
                            snackbarMessage = "Could not save cropped copy"
                        )
                    }
                }
            } finally {
                if (highRes !== previewBitmap && !highRes.isRecycled) {
                    highRes.recycle()
                }
            }
        }
    }

    fun requestOverwriteOriginal(
        onNeedsWriteConsent: (IntentSender) -> Unit,
        onOverwritten: () -> Unit
    ) {
        val current = _uiState.value
        val previewBitmap = current.sourceBitmap ?: return
        val targetUri = current.sourceUri
        if (targetUri.isBlank() || current.isExporting || current.isLockedItem) return

        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            val highRes = loadHighResSourceOrFallback(previewBitmap)
            val cropped = try {
                withContext(Dispatchers.Default) {
                    SmartCropExporter.cropBitmap(highRes, current.cropRect)
                }
            } finally {
                if (highRes !== previewBitmap && !highRes.isRecycled) {
                    highRes.recycle()
                }
            }

            val writeRequest = PhotoStudioExporter.createOverwriteWriteRequest(appContext, targetUri)
            if (writeRequest != null) {
                pendingOverwriteBitmap?.let { if (!it.isRecycled) it.recycle() }
                pendingOverwriteBitmap = cropped
                _uiState.update { it.copy(isExporting = false) }
                onNeedsWriteConsent(writeRequest)
            } else {
                performOverwriteWithBitmap(cropped, onOverwritten)
            }
        }
    }

    fun onOverwriteConsentResult(granted: Boolean, onOverwritten: () -> Unit) {
        val bitmap = pendingOverwriteBitmap
        pendingOverwriteBitmap = null
        if (!granted || bitmap == null) {
            if (bitmap != null && !bitmap.isRecycled) bitmap.recycle()
            _uiState.update { it.copy(snackbarMessage = "Overwrite cancelled") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            performOverwriteWithBitmap(bitmap, onOverwritten)
        }
    }

    private suspend fun performOverwriteWithBitmap(bitmap: Bitmap, onOverwritten: () -> Unit) {
        val targetUri = _uiState.value.sourceUri
        try {
            val result = PhotoStudioExporter.overwriteOriginal(
                context = appContext,
                targetUriString = targetUri,
                bitmap = bitmap,
                usePng = false
            )
            result.fold(
                onSuccess = { sizeBytes ->
                    runCatching { appContext.imageLoader.memoryCache?.clear() }
                    sourceEntity?.let { entity ->
                        repository.refreshOverwrittenMedia(
                            item = entity,
                            width = bitmap.width,
                            height = bitmap.height,
                            fileSizeBytes = sizeBytes
                        )
                    }
                    _uiState.update { it.copy(snackbarMessage = "Original photo overwritten") }
                    onOverwritten()
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(snackbarMessage = "Overwrite failed: ${err.message ?: "Save Copy instead"}")
                    }
                }
            )
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
            _uiState.update { it.copy(isExporting = false) }
        }
    }

    private suspend fun loadHighResSourceOrFallback(previewBitmap: Bitmap): Bitmap {
        val uri = _uiState.value.sourceUri
        if (uri.isBlank()) return previewBitmap
        return withContext(Dispatchers.IO) {
            runCatching {
                RedactionRenderer.loadNormalizedBitmap(
                    context = appContext,
                    contentUri = uri,
                    maxDimension = EXPORT_MAX_DIM
                )
            }.getOrNull() ?: previewBitmap
        }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    override fun onCleared() {
        super.onCleared()
        analysisJob?.cancel()
        pendingOverwriteBitmap?.let { if (!it.isRecycled) it.recycle() }
        pendingOverwriteBitmap = null
        _uiState.value.sourceBitmap?.let { if (!it.isRecycled) it.recycle() }
    }

    class Factory(
        private val appContext: Context,
        private val screenshotId: Long,
        private val repository: ScreenshotRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SmartCropViewModel(appContext, screenshotId, repository) as T
        }
    }

    companion object {
        private const val PREVIEW_MAX_DIM = 2048
        private const val EXPORT_MAX_DIM = 4096
    }
}