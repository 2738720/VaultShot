package com.vaultshot.app.ui.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.ocr.MlKitOcrEngine
import com.vaultshot.app.domain.redaction.NormalizedRect
import com.vaultshot.app.domain.redaction.RedactionBox
import com.vaultshot.app.domain.redaction.RedactionRenderer
import com.vaultshot.app.domain.redaction.RedactionStyle
import com.vaultshot.app.domain.redaction.SensitiveRedactionDetector
import com.vaultshot.app.domain.redaction.SensitiveType
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class RedactionUiState(
    val isLoading: Boolean = true,
    val displayName: String = "",
    val sourceBitmap: Bitmap? = null,
    val blurredPreviewBitmap: Bitmap? = null,
    val boxes: List<RedactionBox> = emptyList(),
    val style: RedactionStyle = RedactionStyle.SOLID_BLACK,
    val isExporting: Boolean = false,
    val errorMessage: String? = null,
    val snackbarMessage: String? = null
) {
    val activeBoxCount: Int get() = boxes.count { it.isEnabled }
    val detectedCount: Int get() = boxes.count { !it.isManual }
    val manualCount: Int get() = boxes.count { it.isManual }
}

class RedactionViewModel(
    private val appContext: Context,
    private val screenshotId: Long,
    private val repository: ScreenshotRepository,
    private val ocrEngine: MlKitOcrEngine
) : ViewModel() {

    private val _uiState = MutableStateFlow(RedactionUiState())
    val uiState: StateFlow<RedactionUiState> = _uiState.asStateFlow()

    init {
        loadAndDetect()
    }

    private fun loadAndDetect() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val entity = repository.observeById(screenshotId).firstOrNull()
            if (entity == null) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = "Unable to find this item in VaultShot.")
                }
                return@launch
            }

            val bitmap = RedactionRenderer.loadNormalizedBitmap(appContext, entity.previewUri)
            if (bitmap == null) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        displayName = entity.displayName,
                        errorMessage = "Could not load image for redaction."
                    )
                }
                return@launch
            }

            val blurredPreview = withContext(Dispatchers.Default) {
                buildPixelatedPreview(bitmap)
            }

            val visionText = ocrEngine.extractStructuredText(bitmap)
            val detected = if (visionText != null) {
                withContext(Dispatchers.Default) {
                    SensitiveRedactionDetector.detect(
                        visionText = visionText,
                        imageWidth = bitmap.width,
                        imageHeight = bitmap.height
                    )
                }
            } else {
                emptyList()
            }

            _uiState.update {
                it.copy(
                    isLoading = false,
                    displayName = entity.displayName,
                    sourceBitmap = bitmap,
                    blurredPreviewBitmap = blurredPreview,
                    boxes = detected,
                    snackbarMessage = if (detected.isNotEmpty()) {
                        "Auto-redacted ${detected.size} sensitive item${if (detected.size == 1) "" else "s"}"
                    } else {
                        "No sensitive text auto-detected — drag on the image to add boxes"
                    }
                )
            }
        }
    }

    fun toggleBox(boxId: String) {
        _uiState.update { state ->
            state.copy(
                boxes = state.boxes.map { box ->
                    if (box.id == boxId) box.copy(isEnabled = !box.isEnabled) else box
                }
            )
        }
    }

    fun addManualBox(rect: NormalizedRect) {
        val box = RedactionBox(
            rect = rect,
            type = SensitiveType.MANUAL,
            matchedText = "Manual redaction",
            isEnabled = true,
            isManual = true
        )
        _uiState.update { state ->
            state.copy(boxes = state.boxes + box)
        }
    }

    fun undoLastManualBox() {
        _uiState.update { state ->
            val lastManualIdx = state.boxes.indexOfLast { it.isManual }
            if (lastManualIdx < 0) {
                state
            } else {
                val updated = state.boxes.toMutableList().apply { removeAt(lastManualIdx) }
                state.copy(boxes = updated)
            }
        }
    }

    fun toggleAllBoxes(enabled: Boolean) {
        _uiState.update { state ->
            state.copy(
                boxes = state.boxes.map { it.copy(isEnabled = enabled) }
            )
        }
    }

    fun setStyle(style: RedactionStyle) {
        _uiState.update { it.copy(style = style) }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun exportRedactedCopy(onUriReady: (Uri) -> Unit) {
        val current = _uiState.value
        val bitmap = current.sourceBitmap ?: return
        if (current.isExporting) return

        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            try {
                val uri = RedactionRenderer.renderAndSaveShareCopy(
                    context = appContext,
                    sourceBitmap = bitmap,
                    boxes = current.boxes,
                    style = current.style
                )
                onUriReady(uri)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(snackbarMessage = "Failed to export redacted copy: ${e.message ?: "error"}")
                }
            } finally {
                _uiState.update { it.copy(isExporting = false) }
            }
        }
    }

    private fun buildPixelatedPreview(source: Bitmap): Bitmap {
        val blockSize = max(18, minOf(source.width, source.height) / 36)
        val smallW = max(8, source.width / blockSize)
        val smallH = max(8, source.height / blockSize)
        val tiny = Bitmap.createScaledBitmap(source, smallW, smallH, true)
        val mosaic = Bitmap.createScaledBitmap(tiny, source.width, source.height, false)
        tiny.recycle()
        return mosaic
    }

    class Factory(
        private val appContext: Context,
        private val screenshotId: Long,
        private val repository: ScreenshotRepository,
        private val ocrEngine: MlKitOcrEngine
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return RedactionViewModel(appContext, screenshotId, repository, ocrEngine) as T
        }
    }
}
