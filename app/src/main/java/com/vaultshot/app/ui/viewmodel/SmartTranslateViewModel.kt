package com.vaultshot.app.ui.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vaultshot.app.data.preferences.TranslationEngineMode
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.ocr.MlKitOcrEngine
import com.vaultshot.app.domain.redaction.RedactionRenderer
import com.vaultshot.app.domain.translate.DetectedOcrBlock
import com.vaultshot.app.domain.translate.OnDeviceTranslateEngine
import com.vaultshot.app.domain.translate.SupportedLanguage
import com.vaultshot.app.domain.translate.TranslateLanguageCatalog
import com.vaultshot.app.domain.translate.TranslatedBlock
import com.vaultshot.app.domain.translate.TranslatedOverlayRenderer
import com.google.mlkit.nl.translate.TranslateLanguage
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SmartTranslateUiState(
    val isLoadingImage: Boolean = true,
    val isDownloadingModel: Boolean = false,
    val isTranslating: Boolean = false,
    val statusMessage: String = "Scanning text…",
    val displayName: String = "",
    val sourceBitmap: Bitmap? = null,
    val renderedBitmap: Bitmap? = null,
    val detectedBlocks: List<DetectedOcrBlock> = emptyList(),
    val translatedBlocks: List<TranslatedBlock> = emptyList(),
    val selectedBlock: TranslatedBlock? = null,
    val structuredTranslatedText: String? = null,
    val isLoadingStructuredText: Boolean = false,
    val isStructuredTextFromAi: Boolean = false,
    val structuredTextProviderLabel: String? = null,
    val sourceLang: String = TranslateLanguage.ENGLISH,
    val targetLang: String = TranslateLanguageCatalog.resolveSystemTargetLanguage(),
    val isAutoDetectedSource: Boolean = true,
    val supportedLanguages: List<SupportedLanguage> = TranslateLanguageCatalog.allLanguages,
    val downloadedLanguageCodes: Set<String> = emptySet(),
    val isExporting: Boolean = false,
    val errorMessage: String? = null,
    val snackbarMessage: String? = null
) {
    val isBusy: Boolean
        get() = isLoadingImage || isDownloadingModel || isTranslating

    val isSameLanguage: Boolean
        get() = sourceLang == targetLang

    val sourceLanguageLabel: String
        get() {
            val name = TranslateLanguageCatalog.displayNameFor(sourceLang)
            return if (isAutoDetectedSource) "Auto: $name" else name
        }

    val targetLanguageLabel: String
        get() = TranslateLanguageCatalog.displayNameFor(targetLang)
}

class SmartTranslateViewModel(
    private val appContext: Context,
    private val screenshotId: Long,
    private val repository: ScreenshotRepository,
    private val ocrEngine: MlKitOcrEngine
) : ViewModel() {

    private val _uiState = MutableStateFlow(SmartTranslateUiState())
    val uiState: StateFlow<SmartTranslateUiState> = _uiState.asStateFlow()

    private var translationJob: Job? = null
    private var structuredTextJob: Job? = null

    init {
        loadAndDetect()
    }

    private fun loadAndDetect() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingImage = true,
                    statusMessage = "Loading image & recognizing text…",
                    errorMessage = null
                )
            }

            val downloaded = OnDeviceTranslateEngine.getDownloadedLanguageCodes()
            val entity = repository.observeById(screenshotId).firstOrNull()
            if (entity == null) {
                _uiState.update {
                    it.copy(
                        isLoadingImage = false,
                        downloadedLanguageCodes = downloaded,
                        errorMessage = "Unable to find this item in VaultShot."
                    )
                }
                return@launch
            }

            val bitmap = RedactionRenderer.loadNormalizedBitmap(appContext, entity.previewUri)
            if (bitmap == null) {
                _uiState.update {
                    it.copy(
                        isLoadingImage = false,
                        displayName = entity.displayName,
                        downloadedLanguageCodes = downloaded,
                        errorMessage = "Could not load image for Smart Translate."
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    displayName = entity.displayName,
                    sourceBitmap = bitmap,
                    downloadedLanguageCodes = downloaded,
                    statusMessage = "Detecting text & language…"
                )
            }

            val visionText = ocrEngine.extractStructuredText(bitmap)
            val blocks = if (visionText != null) {
                TranslatedOverlayRenderer.extractDetectedBlocks(bitmap, visionText)
            } else {
                emptyList()
            }

            if (blocks.isEmpty()) {
                _uiState.update {
                    it.copy(
                        isLoadingImage = false,
                        detectedBlocks = emptyList(),
                        translatedBlocks = emptyList(),
                        renderedBitmap = null,
                        statusMessage = "No readable text found in this image."
                    )
                }
                return@launch
            }

            val combinedText = blocks.joinToString("\n") { it.originalText }
            val detectedLang = OnDeviceTranslateEngine.detectLanguage(combinedText)
            val systemTarget = TranslateLanguageCatalog.resolveSystemTargetLanguage()
            val resolvedSource = detectedLang ?: TranslateLanguage.ENGLISH

            _uiState.update {
                it.copy(
                    isLoadingImage = false,
                    detectedBlocks = blocks,
                    sourceLang = resolvedSource,
                    targetLang = systemTarget,
                    isAutoDetectedSource = detectedLang != null
                )
            }

            runTranslation(
                sourceLang = resolvedSource,
                targetLang = systemTarget
            )
        }
    }

    fun selectSourceLanguage(languageCode: String) {
        val current = _uiState.value
        if (current.sourceLang == languageCode && !current.isAutoDetectedSource) return
        _uiState.update {
            it.copy(
                sourceLang = languageCode,
                isAutoDetectedSource = false,
                selectedBlock = null
            )
        }
        runTranslation(sourceLang = languageCode, targetLang = current.targetLang)
    }

    fun selectTargetLanguage(languageCode: String) {
        val current = _uiState.value
        if (current.targetLang == languageCode) return
        _uiState.update {
            it.copy(
                targetLang = languageCode,
                selectedBlock = null
            )
        }
        runTranslation(sourceLang = current.sourceLang, targetLang = languageCode)
    }

    fun swapLanguages() {
        val current = _uiState.value
        val newSource = current.targetLang
        val newTarget = current.sourceLang
        _uiState.update {
            it.copy(
                sourceLang = newSource,
                targetLang = newTarget,
                isAutoDetectedSource = false,
                selectedBlock = null
            )
        }
        runTranslation(sourceLang = newSource, targetLang = newTarget)
    }

    fun retryTranslation() {
        val current = _uiState.value
        if (current.detectedBlocks.isEmpty()) {
            loadAndDetect()
        } else {
            runTranslation(sourceLang = current.sourceLang, targetLang = current.targetLang)
        }
    }

    private fun runTranslation(sourceLang: String, targetLang: String) {
        translationJob?.cancel()
        structuredTextJob?.cancel()
        val current = _uiState.value
        val bitmap = current.sourceBitmap ?: return
        val blocks = current.detectedBlocks
        if (blocks.isEmpty()) return

        translationJob = viewModelScope.launch {
            val settings = repository.settings.firstOrNull()
            val shouldUseCloudAi = sourceLang != targetLang &&
                settings != null &&
                settings.translationEngineMode == TranslationEngineMode.AUTO &&
                settings.isCloudAiConfigured &&
                isDeviceOnline(appContext)

            _uiState.update {
                it.copy(
                    isTranslating = true,
                    isDownloadingModel = false,
                    errorMessage = null,
                    selectedBlock = null,
                    structuredTranslatedText = null,
                    isLoadingStructuredText = shouldUseCloudAi,
                    isStructuredTextFromAi = false,
                    structuredTextProviderLabel = null,
                    statusMessage = when {
                        sourceLang == targetLang ->
                            "Same language detected — tap target language to translate"
                        shouldUseCloudAi ->
                            "Translating with ${settings?.aiProviderDisplayLabel ?: "AI"}…"
                        else ->
                            "Checking offline language pack…"
                    }
                )
            }

            if (shouldUseCloudAi && settings != null) {
                val providerLabel = settings.aiProviderDisplayLabel
                structuredTextJob = viewModelScope.launch {
                    val structuredResult = repository.translateImageToStructuredText(
                        bitmap = bitmap,
                        sourceLang = sourceLang,
                        targetLang = targetLang
                    )
                    structuredResult.fold(
                        onSuccess = { markdown ->
                            _uiState.update { state ->
                                state.copy(
                                    structuredTranslatedText = markdown,
                                    isLoadingStructuredText = false,
                                    isStructuredTextFromAi = true,
                                    structuredTextProviderLabel = providerLabel
                                )
                            }
                        },
                        onFailure = {
                            _uiState.update { state ->
                                state.copy(
                                    isLoadingStructuredText = false
                                )
                            }
                        }
                    )
                }
            }

            var usedAiProviderLabel: String? = null
            var result: Result<List<TranslatedBlock>>? = null

            if (shouldUseCloudAi && settings != null) {
                val aiResult = repository.translateBlocksWithCloudAi(
                    blocks = blocks,
                    sourceLang = sourceLang,
                    targetLang = targetLang
                )
                if (aiResult.isSuccess) {
                    result = aiResult
                    usedAiProviderLabel = settings.aiProviderDisplayLabel
                } else {
                    _uiState.update {
                        it.copy(
                            statusMessage = "AI unavailable — falling back to offline translation…"
                        )
                    }
                }
            }

            if (result == null) {
                val wifiOnly = settings?.translateWifiOnly ?: false
                result = OnDeviceTranslateEngine.translateBlocks(
                    blocks = blocks,
                    sourceLang = sourceLang,
                    targetLang = targetLang,
                    requireWifi = wifiOnly,
                    onDownloadStateChange = { downloading, label ->
                        _uiState.update {
                            it.copy(
                                isDownloadingModel = downloading,
                                statusMessage = label
                            )
                        }
                    }
                )
            }

            val refreshedDownloaded = OnDeviceTranslateEngine.getDownloadedLanguageCodes()

            result.fold(
                onSuccess = { translated ->
                    val rendered = if (sourceLang == targetLang) {
                        null
                    } else {
                        _uiState.update {
                            it.copy(
                                isDownloadingModel = false,
                                statusMessage = "Rendering overlay…"
                            )
                        }
                        TranslatedOverlayRenderer.renderTranslatedBitmap(bitmap, translated)
                    }

                    val oldRendered = _uiState.value.renderedBitmap
                    val blockLabel = "${translated.size} text block${if (translated.size == 1) "" else "s"}"
                    _uiState.update {
                        it.copy(
                            isTranslating = false,
                            isDownloadingModel = false,
                            translatedBlocks = translated,
                            renderedBitmap = rendered,
                            downloadedLanguageCodes = refreshedDownloaded,
                            statusMessage = when {
                                sourceLang == targetLang ->
                                    "Detected ${TranslateLanguageCatalog.displayNameFor(sourceLang)} — tap target to translate"
                                usedAiProviderLabel != null ->
                                    "Translated $blockLabel via $usedAiProviderLabel"
                                else ->
                                    "Translated $blockLabel offline"
                            }
                        )
                    }
                    if (oldRendered != null && oldRendered !== rendered && !oldRendered.isRecycled) {
                        oldRendered.recycle()
                    }
                },
                onFailure = { error ->
                    val exactMsg = error.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: error.message?.takeIf { it.isNotBlank() }
                        ?: "Check connection for first-time model download"
                    _uiState.update {
                        it.copy(
                            isTranslating = false,
                            isDownloadingModel = false,
                            downloadedLanguageCodes = refreshedDownloaded,
                            snackbarMessage = "Translation failed: $exactMsg"
                        )
                    }
                }
            )
        }
    }

    private fun isDeviceOnline(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val activeNetwork = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun selectBlock(block: TranslatedBlock?) {
        _uiState.update { it.copy(selectedBlock = block) }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
    }

    fun copyTranslatedImage() {
        val current = _uiState.value
        val exportBitmap = current.renderedBitmap ?: current.sourceBitmap ?: return
        if (current.isExporting) return

        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            val ok = TranslatedOverlayRenderer.copyTranslatedImageToClipboard(
                context = appContext,
                renderedBitmap = exportBitmap
            )
            _uiState.update {
                it.copy(
                    isExporting = false,
                    snackbarMessage = if (ok) {
                        "Translated image copied to clipboard"
                    } else {
                        "Unable to copy translated image"
                    }
                )
            }
        }
    }

    fun shareTranslatedImage(onUriReady: (Uri) -> Unit) {
        val current = _uiState.value
        val exportBitmap = current.renderedBitmap ?: current.sourceBitmap ?: return
        if (current.isExporting) return

        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            try {
                val uri = TranslatedOverlayRenderer.exportToShareCacheUri(
                    context = appContext,
                    renderedBitmap = exportBitmap
                )
                onUriReady(uri)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(snackbarMessage = "Failed to prepare share copy: ${e.message ?: "error"}")
                }
            } finally {
                _uiState.update { it.copy(isExporting = false) }
            }
        }
    }

    fun saveTranslatedCopy() {
        val current = _uiState.value
        val exportBitmap = current.renderedBitmap ?: current.sourceBitmap ?: return
        if (current.isExporting) return

        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            val saved = TranslatedOverlayRenderer.saveTranslatedCopyToGallery(
                context = appContext,
                renderedBitmap = exportBitmap,
                originalDisplayName = current.displayName
            )
            _uiState.update {
                it.copy(
                    isExporting = false,
                    snackbarMessage = if (saved != null) {
                        "Saved translated copy to Pictures/VaultShot"
                    } else {
                        "Unable to save translated copy"
                    }
                )
            }
        }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    override fun onCleared() {
        super.onCleared()
        translationJob?.cancel()
        structuredTextJob?.cancel()
        _uiState.value.renderedBitmap?.let { if (!it.isRecycled) it.recycle() }
        _uiState.value.sourceBitmap?.let { if (!it.isRecycled) it.recycle() }
    }

    class Factory(
        private val appContext: Context,
        private val screenshotId: Long,
        private val repository: ScreenshotRepository,
        private val ocrEngine: MlKitOcrEngine
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SmartTranslateViewModel(appContext, screenshotId, repository, ocrEngine) as T
        }
    }
}
