package com.vaultshot.app.ui.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.crop.CropRect
import com.vaultshot.app.domain.crop.SmartCropAnalysis
import com.vaultshot.app.domain.crop.SmartCropDetector
import com.vaultshot.app.domain.crop.SmartCropExporter
import com.vaultshot.app.domain.crop.SmartCropMode
import com.vaultshot.app.domain.ocr.MlKitOcrEngine
import com.vaultshot.app.domain.redaction.RedactionRenderer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SmartCropUiState(
    val isLoading: Boolean = true,
    val displayName: String = "",
    val sourceBitmap: Bitmap? = null,
    val analysis: SmartCropAnalysis? = null,
    val mode: SmartCropMode = SmartCropMode.AUTO,
    val cropRect: CropRect = CropRect.FULL,
    val badgeLabel: String = "Analyzing image…",
    val isSnapping: Boolean = false,
    val isExporting: Boolean = false,
    val errorMessage: String? = null,
    val snackbarMessage: String? = null
)

class SmartCropViewModel(
    private val appContext: Context,
    private val screenshotId: Long,
    private val repository: ScreenshotRepository,
    private val ocrEngine: MlKitOcrEngine
) : ViewModel() {

    private val _uiState = MutableStateFlow(SmartCropUiState())
    val uiState: StateFlow<SmartCropUiState> = _uiState.asStateFlow()

    init {
        loadAndAnalyze()
    }

    private fun loadAndAnalyze() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val entity = repository.observeById(screenshotId).firstOrNull()
            if (entity == null) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = "Unable to find this item in VaultShot."
                    )
                }
                return@launch
            }

            val bitmap = RedactionRenderer.loadNormalizedBitmap(appContext, entity.previewUri)
            if (bitmap == null) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        displayName = entity.displayName,
                        errorMessage = "Could not load image for Smart Crop."
                    )
                }
                return@launch
            }

            // Show image immediately while on-device detection runs in background
            _uiState.update {
                it.copy(
                    displayName = entity.displayName,
                    sourceBitmap = bitmap,
                    badgeLabel = "Detecting subjects & text…"
                )
            }

            val analysis = SmartCropDetector.analyze(
                bitmap = bitmap,
                ocrEngine = ocrEngine
            )

            _uiState.update {
                it.copy(
                    isLoading = false,
                    analysis = analysis,
                    mode = SmartCropMode.AUTO,
                    cropRect = analysis.autoCropRect,
                    badgeLabel = analysis.autoBadgeLabel
                )
            }
        }
    }

    fun setMode(mode: SmartCropMode) {
        val current = _uiState.value
        if (current.mode == mode) return
        val analysis = current.analysis
        if (mode == SmartCropMode.AUTO && analysis != null) {
            _uiState.update {
                it.copy(
                    mode = SmartCropMode.AUTO,
                    cropRect = analysis.autoCropRect,
                    badgeLabel = analysis.autoBadgeLabel
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    mode = SmartCropMode.CIRCLE,
                    badgeLabel = "Circle anything to snap-crop"
                )
            }
        }
    }

    fun onLassoCompleted(normalizedPoints: List<Pair<Float, Float>>) {
        val current = _uiState.value
        val analysis = current.analysis ?: return
        val bitmap = current.sourceBitmap ?: return
        if (normalizedPoints.size < 3) return

        // Start animation from the rough stroke bounding box before snapping to detected elements
        var minX = 1f
        var minY = 1f
        var maxX = 0f
        var maxY = 0f
        for ((x, y) in normalizedPoints) {
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
        }
        val roughRect = CropRect(minX, minY, maxX, maxY)
            .clamped(CropRect.FULL)
            .ensureMinSize(minSize = 0.08f, bounds = CropRect.FULL)

        _uiState.update {
            it.copy(
                cropRect = roughRect,
                isSnapping = true,
                badgeLabel = "Snapping crop…"
            )
        }

        viewModelScope.launch {
            val result = SmartCropDetector.snapLassoToRect(
                analysis = analysis,
                bitmap = bitmap,
                normalizedPoints = normalizedPoints
            )
            _uiState.update {
                it.copy(
                    cropRect = result.rect,
                    badgeLabel = result.badgeLabel,
                    isSnapping = false
                )
            }
        }
    }

    fun updateCropRectManually(rect: CropRect) {
        val clamped = rect.clamped(CropRect.FULL).ensureMinSize(minSize = 0.08f, bounds = CropRect.FULL)
        _uiState.update {
            it.copy(
                cropRect = clamped,
                badgeLabel = "Custom Crop"
            )
        }
    }

    fun resetCrop() {
        val current = _uiState.value
        val analysis = current.analysis
        if (current.mode == SmartCropMode.AUTO && analysis != null) {
            val isAlreadyAuto = current.cropRect == analysis.autoCropRect
            _uiState.update {
                if (isAlreadyAuto) {
                    it.copy(
                        cropRect = CropRect.FULL,
                        badgeLabel = "Full Frame"
                    )
                } else {
                    it.copy(
                        cropRect = analysis.autoCropRect,
                        badgeLabel = analysis.autoBadgeLabel
                    )
                }
            }
        } else {
            _uiState.update {
                it.copy(
                    cropRect = CropRect.FULL,
                    badgeLabel = if (current.mode == SmartCropMode.CIRCLE) {
                        "Circle anything to snap-crop"
                    } else {
                        "Full Frame"
                    }
                )
            }
        }
    }

    fun copyCropped() {
        val current = _uiState.value
        val bitmap = current.sourceBitmap ?: return
        if (current.isExporting) return

        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            val ok = SmartCropExporter.copyCroppedToClipboard(
                context = appContext,
                source = bitmap,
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
        }
    }

    fun shareCropped(onUriReady: (Uri) -> Unit) {
        val current = _uiState.value
        val bitmap = current.sourceBitmap ?: return
        if (current.isExporting) return

        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            try {
                val uri = SmartCropExporter.exportToShareCacheUri(
                    context = appContext,
                    source = bitmap,
                    rect = current.cropRect
                )
                onUriReady(uri)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(snackbarMessage = "Failed to prepare cropped share: ${e.message ?: "error"}")
                }
            } finally {
                _uiState.update { it.copy(isExporting = false) }
            }
        }
    }

    fun saveCroppedCopy() {
        val current = _uiState.value
        val bitmap = current.sourceBitmap ?: return
        if (current.isExporting) return

        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            val savedUri = SmartCropExporter.saveCroppedCopyToGallery(
                context = appContext,
                source = bitmap,
                rect = current.cropRect,
                originalDisplayName = current.displayName
            )
            _uiState.update {
                it.copy(
                    isExporting = false,
                    snackbarMessage = if (savedUri != null) {
                        "Saved cropped copy to Pictures/VaultShot"
                    } else {
                        "Could not save cropped copy"
                    }
                )
            }
        }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    class Factory(
        private val appContext: Context,
        private val screenshotId: Long,
        private val repository: ScreenshotRepository,
        private val ocrEngine: MlKitOcrEngine
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SmartCropViewModel(appContext, screenshotId, repository, ocrEngine) as T
        }
    }
}
