package com.example.ui.viewmodel

import android.content.Context
import android.content.IntentSender
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import coil.imageLoader
import com.example.data.local.ScreenshotEntity
import com.example.data.repository.ScreenshotRepository
import com.example.domain.models.ModelCatalog
import com.example.domain.models.ModelDownloadManager
import com.example.domain.models.ModelDownloadProgress
import com.example.domain.redaction.RedactionRenderer
import com.example.domain.studio.BgRemovalState
import com.example.domain.studio.BgReplacementMode
import com.example.domain.studio.BrushMaskStroke
import com.example.domain.studio.CropAspectPreset
import com.example.domain.studio.GeometryState
import com.example.domain.studio.LamaInpaintingEngine
import com.example.domain.studio.MarkupStroke
import com.example.domain.studio.MarkupToolMode
import com.example.domain.studio.NormPoint
import com.example.domain.studio.PhotoStudioExporter
import com.example.domain.studio.PhotoStudioProcessor
import com.example.domain.studio.StudioEditSnapshot
import com.example.domain.studio.StudioFilterPreset
import com.example.domain.studio.StudioToolTab
import com.example.domain.studio.SubjectMaskData
import com.example.domain.studio.SubjectSegmentationEngine
import com.example.domain.studio.TextOverlayLayer
import com.example.domain.studio.TuneAdjustments
import com.example.domain.studio.TuneParam
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.abs
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PhotoStudioUiState(
    val isLoading: Boolean = true,
    val loadError: String? = null,
    val displayName: String = "",
    val sourceUri: String = "",
    val isLockedItem: Boolean = false,
    val activeTab: StudioToolTab = StudioToolTab.TUNE,
    val selectedTuneParam: TuneParam = TuneParam.EXPOSURE,
    val selectedMarkupTool: MarkupToolMode = MarkupToolMode.PEN,
    val selectedMarkupColorArgb: Int = 0xFF38BDF8.toInt(),
    val markupBrushWidthNorm: Float = 0.014f,
    val selectedTextLayerId: Long? = null,
    val aiBrushSizeNorm: Float = 0.042f,
    val pendingMaskStrokes: List<BrushMaskStroke> = emptyList(),
    val snapshot: StudioEditSnapshot = StudioEditSnapshot(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val isComparingOriginal: Boolean = false,
    val originalPreviewBitmap: Bitmap? = null,
    val renderedPreviewBitmap: Bitmap? = null,
    val renderedPixelMarkupStrokeIds: Set<Long> = emptySet(),
    val filterThumbnails: Map<StudioFilterPreset, Bitmap> = emptyMap(),
    val hasSubjectMask: Boolean = false,
    val isProcessingAi: Boolean = false,
    val processingLabel: String = "",
    val isSaving: Boolean = false,
    val isInpaintingModelInstalled: Boolean = false,
    val inpaintingDownloadProgress: ModelDownloadProgress? = null,
    val showInpaintingChoiceDialogForTab: StudioToolTab? = null,
    val sessionUseQuickNonAiHealer: Boolean = false,
    val snackbarMessage: String? = null,
    val savedCopyId: Long? = null
)

class PhotoStudioViewModel(
    private val appContext: Context,
    private val screenshotId: Long,
    private val repository: ScreenshotRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(PhotoStudioUiState())
    val uiState: StateFlow<PhotoStudioUiState> = _uiState.asStateFlow()

    private var sourceEntity: ScreenshotEntity? = null
    private var workingBaseBitmap: Bitmap? = null
    private var currentBaseRevisionId: Int = 0
    private var nextRevisionCounter: Int = 1
    private var subjectMask: SubjectMaskData? = null
    private var nextLayerId: Long = 1L

    private val sessionDir: File = File(
        File(appContext.cacheDir, "studio_sessions"),
        UUID.randomUUID().toString()
    ).apply { mkdirs() }

    private val undoStack = ArrayDeque<StudioEditSnapshot>()
    private val redoStack = ArrayDeque<StudioEditSnapshot>()
    private var preDragSnapshot: StudioEditSnapshot? = null
    private var renderJob: Job? = null

    private var pendingOverwriteBitmap: Bitmap? = null

    init {
        loadSourceImage()
        observeInpaintingModelStatus()
    }

    private fun observeInpaintingModelStatus() {
        viewModelScope.launch {
            repository.refreshDownloadedModels()
            repository.downloadedModels.collect { map ->
                val installed = (map[ModelCatalog.LAMA_DILATED_INPAINTING.fileName] ?: 0L) > 1_000_000L
                _uiState.update { it.copy(isInpaintingModelInstalled = installed) }
            }
        }
        viewModelScope.launch {
            var sawActiveDownload = false
            ModelDownloadManager.observeDownloads(appContext).collect { map ->
                val prog = map[ModelCatalog.LAMA_DILATED_INPAINTING.id]
                if (prog?.isActive == true) {
                    sawActiveDownload = true
                } else if (sawActiveDownload && prog?.state == WorkInfo.State.SUCCEEDED) {
                    sawActiveDownload = false
                    repository.refreshDownloadedModels()
                    _uiState.update {
                        it.copy(
                            isInpaintingModelInstalled = true,
                            snackbarMessage = "LaMa-Dilated AI ready for Retouch & Magic Eraser"
                        )
                    }
                } else if (sawActiveDownload && prog?.state == WorkInfo.State.FAILED) {
                    sawActiveDownload = false
                    _uiState.update {
                        it.copy(snackbarMessage = "Download failed: ${prog.errorMessage ?: "Check network"}")
                    }
                }
                _uiState.update {
                    it.copy(inpaintingDownloadProgress = if (prog?.isActive == true) prog else null)
                }
            }
        }
    }

    private fun loadSourceImage() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, loadError = null) }
            val item = repository.observeById(screenshotId).firstOrNull()
            if (item == null) {
                _uiState.update { it.copy(isLoading = false, loadError = "Photo could not be found.") }
                return@launch
            }
            sourceEntity = item

            val loaded = withContext(Dispatchers.IO) {
                RedactionRenderer.loadNormalizedBitmap(
                    context = appContext,
                    contentUri = item.effectiveMediaUri,
                    maxDimension = WORKING_MAX_DIM
                )
            }

            if (loaded == null) {
                _uiState.update {
                    it.copy(isLoading = false, loadError = "Unable to decode this image for editing.")
                }
                return@launch
            }

            // Persist revision 0 to session cache for lossless Undo/Redo across AI inpainting
            withContext(Dispatchers.IO) {
                saveRevisionBitmapToDisk(0, loaded)
            }

            workingBaseBitmap = loaded
            currentBaseRevisionId = 0

            val originalCopy = loaded.copy(Bitmap.Config.ARGB_8888, false)
            val initialPreview = loaded.copy(Bitmap.Config.ARGB_8888, false)

            _uiState.update {
                it.copy(
                    isLoading = false,
                    displayName = item.displayName,
                    sourceUri = item.effectiveMediaUri,
                    isLockedItem = item.isLocked,
                    originalPreviewBitmap = originalCopy,
                    renderedPreviewBitmap = initialPreview
                )
            }

            generateFilterThumbnails(loaded)
        }
    }

    private fun generateFilterThumbnails(source: Bitmap) {
        viewModelScope.launch(Dispatchers.Default) {
            val thumbSize = 112
            val scale = min(
                thumbSize.toFloat() / source.width.coerceAtLeast(1),
                thumbSize.toFloat() / source.height.coerceAtLeast(1)
            ).coerceAtMost(1f)
            val tw = (source.width * scale).toInt().coerceAtLeast(32)
            val th = (source.height * scale).toInt().coerceAtLeast(32)
            val mini = Bitmap.createScaledBitmap(source, tw, th, true)
            val map = linkedMapOf<StudioFilterPreset, Bitmap>()
            try {
                StudioFilterPreset.entries.forEach { preset ->
                    map[preset] = PhotoStudioProcessor.renderFilterThumbnail(mini, preset)
                }
            } finally {
                if (!mini.isRecycled) mini.recycle()
            }
            _uiState.update { it.copy(filterThumbnails = map) }
        }
    }

    fun selectTab(tab: StudioToolTab) {
        val state = _uiState.value
        val isAiInpaintTab = tab == StudioToolTab.RETOUCH || tab == StudioToolTab.ERASER
        if (isAiInpaintTab &&
            !state.isInpaintingModelInstalled &&
            !state.sessionUseQuickNonAiHealer &&
            state.inpaintingDownloadProgress == null
        ) {
            _uiState.update { it.copy(showInpaintingChoiceDialogForTab = tab) }
            return
        }
        applyTabSwitch(tab)
    }

    private fun applyTabSwitch(tab: StudioToolTab) {
        val previous = _uiState.value.activeTab
        val hasTextLayers = _uiState.value.snapshot.textLayers.isNotEmpty()
        _uiState.update {
            it.copy(
                activeTab = tab,
                showInpaintingChoiceDialogForTab = null,
                pendingMaskStrokes = if (tab != StudioToolTab.RETOUCH && tab != StudioToolTab.ERASER) {
                    emptyList()
                } else {
                    it.pendingMaskStrokes
                }
            )
        }
        val toggledGeometry = (previous == StudioToolTab.GEOMETRY) != (tab == StudioToolTab.GEOMETRY)
        val toggledMarkupText = hasTextLayers &&
            ((previous == StudioToolTab.MARKUP) != (tab == StudioToolTab.MARKUP))
        if (toggledGeometry || toggledMarkupText) {
            schedulePreviewRender(debounceMs = 0L)
        }
    }

    fun chooseDownloadInpaintingModel() {
        val targetTab = _uiState.value.showInpaintingChoiceDialogForTab ?: StudioToolTab.RETOUCH
        applyTabSwitch(targetTab)
        downloadInpaintingModel()
    }

    fun chooseQuickNonAiMode() {
        val targetTab = _uiState.value.showInpaintingChoiceDialogForTab ?: StudioToolTab.RETOUCH
        _uiState.update { it.copy(sessionUseQuickNonAiHealer = true) }
        applyTabSwitch(targetTab)
    }

    fun dismissInpaintingChoiceDialog() {
        _uiState.update { it.copy(showInpaintingChoiceDialogForTab = null) }
    }

    fun releaseInpaintingEngine() {
        LamaInpaintingEngine.closeCachedInterpreter()
    }

    fun selectTuneParam(param: TuneParam) {
        _uiState.update { it.copy(selectedTuneParam = param) }
    }

    fun setComparingOriginal(comparing: Boolean) {
        _uiState.update { it.copy(isComparingOriginal = comparing) }
    }

    // =========================================================================
    // TUNE & AI AUTO-ENHANCE
    // =========================================================================

    fun onTuneSliderChange(param: TuneParam, value: Float) {
        if (preDragSnapshot == null) {
            preDragSnapshot = _uiState.value.snapshot
        }
        val nextSnap = _uiState.value.snapshot.copy(
            tune = _uiState.value.snapshot.tune.withValue(param, value)
        )
        _uiState.update { it.copy(snapshot = nextSnap) }
        schedulePreviewRender(debounceMs = 20L)
    }

    fun onTuneSliderFinished() {
        val before = preDragSnapshot ?: return
        preDragSnapshot = null
        if (before != _uiState.value.snapshot) {
            pushUndo(before)
        }
        schedulePreviewRender(debounceMs = 0L)
    }

    fun resetTune() {
        val current = _uiState.value.snapshot
        if (current.tune.isIdentity) return
        commitSnapshot(current.copy(tune = TuneAdjustments()))
    }

    fun runAiAutoEnhance() {
        val base = workingBaseBitmap ?: return
        if (_uiState.value.isProcessingAi) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(isProcessingAi = true, processingLabel = "Analyzing histogram & color balance…")
            }
            try {
                val optimalTune = PhotoStudioProcessor.computeAutoEnhance(base)
                val next = _uiState.value.snapshot.copy(tune = optimalTune)
                commitSnapshot(next)
                _uiState.update {
                    it.copy(snackbarMessage = "AI Auto-Enhance applied — fine-tune any slider anytime")
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(snackbarMessage = "Auto-Enhance failed: ${e.message ?: "error"}")
                }
            } finally {
                _uiState.update { it.copy(isProcessingAi = false, processingLabel = "") }
            }
        }
    }

    // =========================================================================
    // GEOMETRY (CROP, STRAIGHTEN, ROTATE 90°, FLIP)
    // =========================================================================

    fun selectAspectPreset(preset: CropAspectPreset) {
        val current = _uiState.value.snapshot
        val base = workingBaseBitmap ?: return
        val effectiveW = if (current.geometry.rotation90Steps % 2 == 1) base.height else base.width
        val effectiveH = if (current.geometry.rotation90Steps % 2 == 1) base.width else base.height
        val imgAspect = effectiveW.toFloat() / effectiveH.coerceAtLeast(1).toFloat()

        val targetRatio = when (preset) {
            CropAspectPreset.FREEFORM -> null
            CropAspectPreset.ORIGINAL -> imgAspect
            else -> preset.ratio
        }

        val nextGeo = if (targetRatio == null) {
            current.geometry.copy(aspectPreset = preset)
        } else {
            val normalizedBox = fitAspectRatioRect(imgAspect, targetRatio)
            current.geometry.copy(
                cropLeft = normalizedBox[0],
                cropTop = normalizedBox[1],
                cropRight = normalizedBox[2],
                cropBottom = normalizedBox[3],
                aspectPreset = preset
            )
        }
        commitSnapshot(current.copy(geometry = nextGeo.normalizedCrop()))
    }

    fun updateCropRect(left: Float, top: Float, right: Float, bottom: Float, commit: Boolean) {
        if (!commit && preDragSnapshot == null) {
            preDragSnapshot = _uiState.value.snapshot
        }
        val nextGeo = _uiState.value.snapshot.geometry.copy(
            cropLeft = left,
            cropTop = top,
            cropRight = right,
            cropBottom = bottom
        ).normalizedCrop()
        _uiState.update { it.copy(snapshot = it.snapshot.copy(geometry = nextGeo)) }
        if (commit) {
            val before = preDragSnapshot
            preDragSnapshot = null
            if (before != null && before != _uiState.value.snapshot) {
                pushUndo(before)
            }
        }
    }

    fun onStraightenChange(degrees: Float) {
        if (preDragSnapshot == null) {
            preDragSnapshot = _uiState.value.snapshot
        }
        val nextGeo = _uiState.value.snapshot.geometry.copy(
            straightenDegrees = degrees.coerceIn(-45f, 45f)
        )
        _uiState.update { it.copy(snapshot = it.snapshot.copy(geometry = nextGeo)) }
        schedulePreviewRender(debounceMs = 20L)
    }

    fun onStraightenFinished() {
        val before = preDragSnapshot ?: return
        preDragSnapshot = null
        if (before != _uiState.value.snapshot) {
            pushUndo(before)
        }
        schedulePreviewRender(debounceMs = 0L)
    }

    fun rotate90() {
        val current = _uiState.value.snapshot
        val nextSteps = (current.geometry.rotation90Steps + 1) % 4
        commitSnapshot(current.copy(geometry = current.geometry.copy(rotation90Steps = nextSteps)))
    }

    fun flipHorizontal() {
        val current = _uiState.value.snapshot
        commitSnapshot(
            current.copy(
                geometry = current.geometry.copy(flipHorizontal = !current.geometry.flipHorizontal)
            )
        )
    }

    fun flipVertical() {
        val current = _uiState.value.snapshot
        commitSnapshot(
            current.copy(
                geometry = current.geometry.copy(flipVertical = !current.geometry.flipVertical)
            )
        )
    }

    fun resetGeometry() {
        val current = _uiState.value.snapshot
        if (current.geometry.isIdentity) return
        commitSnapshot(current.copy(geometry = GeometryState()))
    }

    // =========================================================================
    // FILTERS (8 ONE-TAP PRESETS)
    // =========================================================================

    fun selectFilterPreset(preset: StudioFilterPreset) {
        val current = _uiState.value.snapshot
        if (current.filter == preset) return
        commitSnapshot(current.copy(filter = preset))
    }

    // =========================================================================
    // LAYERS & MARKUP (TEXT, SHAPES, ARROWS, PEN, HIGHLIGHTER, BLUR/PIXELATE)
    // =========================================================================

    fun selectMarkupTool(tool: MarkupToolMode) {
        _uiState.update { it.copy(selectedMarkupTool = tool) }
    }

    fun selectMarkupColor(colorArgb: Int) {
        _uiState.update { it.copy(selectedMarkupColorArgb = colorArgb) }
    }

    fun setMarkupBrushWidth(widthNorm: Float) {
        _uiState.update { it.copy(markupBrushWidthNorm = widthNorm.coerceIn(0.005f, 0.045f)) }
    }

    fun addMarkupStroke(points: List<NormPoint>) {
        if (points.isEmpty()) return
        val state = _uiState.value
        if (state.selectedMarkupTool == MarkupToolMode.TEXT) return
        val stroke = MarkupStroke(
            id = nextLayerId++,
            mode = state.selectedMarkupTool,
            points = points,
            colorArgb = state.selectedMarkupColorArgb,
            strokeWidthNorm = state.markupBrushWidthNorm
        )
        val nextSnap = state.snapshot.copy(markupStrokes = state.snapshot.markupStrokes + stroke)
        if (stroke.mode.isPixelEffectStroke()) {
            // Blur & Pixelate strokes need a bitmap bake pass; UI keeps showing preview until baked IDs update
            commitSnapshot(nextSnap)
        } else {
            // Vector strokes render directly on the Compose Canvas with zero lag and razor-sharp zoom
            pushUndo(state.snapshot)
            _uiState.update {
                it.copy(
                    snapshot = nextSnap,
                    canUndo = undoStack.isNotEmpty(),
                    canRedo = redoStack.isNotEmpty()
                )
            }
        }
    }

    private fun MarkupToolMode.isPixelEffectStroke(): Boolean =
        this == MarkupToolMode.BLUR_BRUSH || this == MarkupToolMode.PIXELATE_BRUSH

    fun addTextOverlay(
        text: String,
        colorArgb: Int,
        hasBackgroundPill: Boolean,
        bgColorArgb: Int
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val id = nextLayerId++
        val layer = TextOverlayLayer(
            id = id,
            text = clean,
            xNorm = 0.5f,
            yNorm = 0.45f,
            scale = 1f,
            rotationDeg = 0f,
            colorArgb = colorArgb,
            hasBackgroundPill = hasBackgroundPill,
            bgColorArgb = bgColorArgb
        )
        val current = _uiState.value.snapshot
        _uiState.update { it.copy(selectedTextLayerId = id) }
        commitSnapshot(current.copy(textLayers = current.textLayers + layer))
    }

    fun updateTextOverlayContent(
        layerId: Long,
        text: String,
        colorArgb: Int,
        hasBackgroundPill: Boolean,
        bgColorArgb: Int
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) {
            deleteTextOverlay(layerId)
            return
        }
        val current = _uiState.value.snapshot
        val updated = current.textLayers.map {
            if (it.id == layerId) {
                it.copy(
                    text = clean,
                    colorArgb = colorArgb,
                    hasBackgroundPill = hasBackgroundPill,
                    bgColorArgb = bgColorArgb
                )
            } else {
                it
            }
        }
        commitSnapshot(current.copy(textLayers = updated))
    }

    fun transformTextOverlay(
        layerId: Long,
        dxNorm: Float,
        dyNorm: Float,
        zoomFactor: Float,
        rotationDelta: Float,
        commit: Boolean
    ) {
        if (!commit && preDragSnapshot == null) {
            preDragSnapshot = _uiState.value.snapshot
        }
        val current = _uiState.value.snapshot
        val updated = current.textLayers.map { layer ->
            if (layer.id == layerId) {
                layer.copy(
                    xNorm = (layer.xNorm + dxNorm).coerceIn(0.05f, 0.95f),
                    yNorm = (layer.yNorm + dyNorm).coerceIn(0.05f, 0.95f),
                    scale = (layer.scale * zoomFactor).coerceIn(0.45f, 3.2f),
                    rotationDeg = layer.rotationDeg + rotationDelta
                )
            } else {
                layer
            }
        }
        _uiState.update {
            it.copy(
                selectedTextLayerId = layerId,
                snapshot = current.copy(textLayers = updated)
            )
        }
        if (commit) {
            val before = preDragSnapshot
            preDragSnapshot = null
            if (before != null && before != _uiState.value.snapshot) {
                pushUndo(before)
            }
            schedulePreviewRender(debounceMs = 0L)
        }
    }

    fun selectTextLayer(layerId: Long?) {
        _uiState.update { it.copy(selectedTextLayerId = layerId) }
    }

    fun deleteTextOverlay(layerId: Long) {
        val current = _uiState.value.snapshot
        val updated = current.textLayers.filterNot { it.id == layerId }
        _uiState.update {
            it.copy(selectedTextLayerId = if (it.selectedTextLayerId == layerId) null else it.selectedTextLayerId)
        }
        commitSnapshot(current.copy(textLayers = updated))
    }

    fun clearAllMarkup() {
        val current = _uiState.value.snapshot
        if (current.markupStrokes.isEmpty() && current.textLayers.isEmpty()) return
        _uiState.update { it.copy(selectedTextLayerId = null) }
        commitSnapshot(current.copy(markupStrokes = emptyList(), textLayers = emptyList()))
    }

    // =========================================================================
    // REMOVE BACKGROUND (ML KIT SUBJECT SEGMENTATION)
    // =========================================================================

    fun runSubjectSegmentation(targetMode: BgReplacementMode = BgReplacementMode.TRANSPARENT) {
        val base = workingBaseBitmap ?: return
        if (_uiState.value.isProcessingAi) return

        // Reuse existing mask if already extracted for current base revision
        if (subjectMask != null) {
            setBackgroundMode(targetMode)
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(isProcessingAi = true, processingLabel = "Isolating foreground subject…")
            }
            val result = SubjectSegmentationEngine.extractForegroundMask(base)
            result.fold(
                onSuccess = { mask ->
                    subjectMask = mask
                    _uiState.update { it.copy(hasSubjectMask = true) }
                    val next = _uiState.value.snapshot.copy(
                        bgRemoval = _uiState.value.snapshot.bgRemoval.copy(mode = targetMode)
                    )
                    commitSnapshot(next)
                    _uiState.update {
                        it.copy(snackbarMessage = "Subject isolated! Pick Transparent PNG, Solid Color, or Blur BG.")
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(snackbarMessage = err.message ?: "Subject segmentation failed")
                    }
                }
            )
            _uiState.update { it.copy(isProcessingAi = false, processingLabel = "") }
        }
    }

    fun setBackgroundMode(mode: BgReplacementMode) {
        if (mode != BgReplacementMode.NONE && subjectMask == null) {
            runSubjectSegmentation(mode)
            return
        }
        val current = _uiState.value.snapshot
        commitSnapshot(current.copy(bgRemoval = current.bgRemoval.copy(mode = mode)))
    }

    fun setBackgroundSolidColor(colorArgb: Int) {
        if (subjectMask == null) {
            runSubjectSegmentation(BgReplacementMode.SOLID_COLOR)
            return
        }
        val current = _uiState.value.snapshot
        commitSnapshot(
            current.copy(
                bgRemoval = current.bgRemoval.copy(
                    mode = BgReplacementMode.SOLID_COLOR,
                    solidColorArgb = colorArgb
                )
            )
        )
    }

    fun onBackgroundBlurChange(strength: Float) {
        if (preDragSnapshot == null) preDragSnapshot = _uiState.value.snapshot
        val current = _uiState.value.snapshot
        _uiState.update {
            it.copy(
                snapshot = current.copy(
                    bgRemoval = current.bgRemoval.copy(
                        mode = BgReplacementMode.BLUR_BG,
                        blurStrength = strength.coerceIn(0.15f, 1f)
                    )
                )
            )
        }
        schedulePreviewRender(debounceMs = 25L)
    }

    fun onBackgroundBlurFinished() {
        val before = preDragSnapshot ?: return
        preDragSnapshot = null
        if (before != _uiState.value.snapshot) pushUndo(before)
        schedulePreviewRender(debounceMs = 0L)
    }

    // =========================================================================
    // AI RETOUCH (BLEMISHES) & MAGIC ERASER (OBJECT REMOVAL)
    // =========================================================================

    fun setAiBrushSize(sizeNorm: Float) {
        _uiState.update { it.copy(aiBrushSizeNorm = sizeNorm.coerceIn(0.014f, 0.12f)) }
    }

    fun addAiMaskStroke(points: List<NormPoint>) {
        if (points.isEmpty()) return
        val stroke = BrushMaskStroke(
            points = points,
            radiusNorm = _uiState.value.aiBrushSizeNorm
        )
        _uiState.update { it.copy(pendingMaskStrokes = it.pendingMaskStrokes + stroke) }
    }

    fun clearAiMask() {
        _uiState.update { it.copy(pendingMaskStrokes = emptyList()) }
    }

    fun downloadInpaintingModel() {
        ModelDownloadManager.enqueueDownload(appContext, ModelCatalog.LAMA_DILATED_INPAINTING)
        _uiState.update {
            it.copy(snackbarMessage = "Downloading LaMa-Dilated (~174 MB) in background…")
        }
    }

    fun cancelInpaintingDownload() {
        ModelDownloadManager.cancelDownload(appContext, ModelCatalog.LAMA_DILATED_INPAINTING)
        _uiState.update { it.copy(snackbarMessage = "Download cancelled") }
    }

    fun applyInpainting(isRetouchMode: Boolean) {
        val base = workingBaseBitmap ?: return
        val strokes = _uiState.value.pendingMaskStrokes
        if (strokes.isEmpty()) {
            _uiState.update {
                it.copy(
                    snackbarMessage = if (isRetouchMode) {
                        "Tap or brush over blemishes first"
                    } else {
                        "Paint over the object you want to erase first"
                    }
                )
            }
            return
        }
        if (_uiState.value.isProcessingAi) return

        val modelFile = repository.getInpaintingModelFile()
        val allowNonAi = _uiState.value.sessionUseQuickNonAiHealer
        if (modelFile == null && !allowNonAi) {
            _uiState.update {
                it.copy(
                    showInpaintingChoiceDialogForTab = if (isRetouchMode) {
                        StudioToolTab.RETOUCH
                    } else {
                        StudioToolTab.ERASER
                    }
                )
            }
            return
        }

        // Map screen-space brush strokes back into base-bitmap coordinates if geometry was rotated/cropped
        val mappedStrokes = mapStrokesToBaseSpace(strokes, _uiState.value.snapshot.geometry)

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isProcessingAi = true,
                    processingLabel = when {
                        modelFile != null && isRetouchMode -> "AI Retouch (LaMa-Dilated)…"
                        modelFile != null -> "Magic Eraser (LaMa-Dilated)…"
                        else -> "Quick healing…"
                    }
                )
            }

            val result = LamaInpaintingEngine.runRetouchOrErase(
                source = base,
                strokes = mappedStrokes,
                modelFile = modelFile,
                isRetouchMode = isRetouchMode,
                allowNonAiFallback = allowNonAi
            )

            result.fold(
                onSuccess = { outcome ->
                    val newRevId = nextRevisionCounter++
                    withContext(Dispatchers.IO) {
                        saveRevisionBitmapToDisk(newRevId, outcome.bitmap)
                    }
                    val oldBase = workingBaseBitmap
                    workingBaseBitmap = outcome.bitmap
                    currentBaseRevisionId = newRevId
                    // Clear subject mask since pixels changed
                    subjectMask = null
                    if (oldBase != null && oldBase !== outcome.bitmap && !oldBase.isRecycled) {
                        oldBase.recycle()
                    }

                    val nextSnapshot = _uiState.value.snapshot.copy(baseRevisionId = newRevId)
                    _uiState.update {
                        it.copy(
                            pendingMaskStrokes = emptyList(),
                            hasSubjectMask = false,
                            snackbarMessage = when {
                                outcome.usedNeuralModel && isRetouchMode -> "AI Retouch applied"
                                outcome.usedNeuralModel -> "Object erased with LaMa AI"
                                else -> "Applied Quick Non-AI heal"
                            }
                        )
                    }
                    commitSnapshot(nextSnapshot)
                },
                onFailure = { err ->
                    val prefix = if (modelFile != null) "LaMa AI error: " else ""
                    _uiState.update {
                        it.copy(snackbarMessage = "$prefix${err.message ?: "Inpainting failed"}")
                    }
                }
            )

            _uiState.update { it.copy(isProcessingAi = false, processingLabel = "") }
        }
    }

    // =========================================================================
    // NON-DESTRUCTIVE UNDO / REDO STACK
    // =========================================================================

    fun undo() {
        if (undoStack.isEmpty()) return
        val current = _uiState.value.snapshot
        val prev = undoStack.removeLast()
        redoStack.addLast(current)
        restoreSnapshot(prev)
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        val current = _uiState.value.snapshot
        val next = redoStack.removeLast()
        undoStack.addLast(current)
        restoreSnapshot(next)
    }

    private fun pushUndo(previous: StudioEditSnapshot) {
        if (undoStack.size >= MAX_HISTORY_STEPS) {
            undoStack.removeFirst()
        }
        undoStack.addLast(previous)
        redoStack.clear()
        _uiState.update {
            it.copy(
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
    }

    private fun commitSnapshot(next: StudioEditSnapshot) {
        val current = _uiState.value.snapshot
        if (current == next) return
        pushUndo(current)
        _uiState.update {
            it.copy(
                snapshot = next,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        schedulePreviewRender(debounceMs = 0L)
    }

    private fun restoreSnapshot(target: StudioEditSnapshot) {
        viewModelScope.launch {
            if (target.baseRevisionId != currentBaseRevisionId) {
                val restoredBase = withContext(Dispatchers.IO) {
                    loadRevisionBitmapFromDisk(target.baseRevisionId)
                }
                if (restoredBase != null) {
                    val old = workingBaseBitmap
                    workingBaseBitmap = restoredBase
                    currentBaseRevisionId = target.baseRevisionId
                    if (old != null && old !== restoredBase && !old.isRecycled) {
                        old.recycle()
                    }
                }
            }
            _uiState.update {
                it.copy(
                    snapshot = target,
                    pendingMaskStrokes = emptyList(),
                    canUndo = undoStack.isNotEmpty(),
                    canRedo = redoStack.isNotEmpty()
                )
            }
            schedulePreviewRender(debounceMs = 0L)
        }
    }

    private fun schedulePreviewRender(debounceMs: Long) {
        renderJob?.cancel()
        renderJob = viewModelScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            val base = workingBaseBitmap ?: return@launch
            if (base.isRecycled) return@launch
            val state = _uiState.value
            val includeCrop = state.activeTab != StudioToolTab.GEOMETRY
            val includeTextLayers = state.activeTab != StudioToolTab.MARKUP
            val bakedPixelIds = if (includeCrop) {
                state.snapshot.markupStrokes
                    .filter { it.mode.isPixelEffectStroke() }
                    .map { it.id }
                    .toSet()
            } else {
                emptySet()
            }

            // Vector strokes stay as live Compose Canvas paths during editing (0ms flicker, sharp at 6x zoom)
            // and are baked into the final Bitmap on save/export.
            val finalPreview = PhotoStudioProcessor.renderEditedBitmap(
                baseBitmap = base,
                snapshot = state.snapshot,
                subjectMask = subjectMask,
                includeCrop = includeCrop,
                includeMarkup = includeCrop,
                includeVectorMarkup = false,
                includeTextLayers = includeTextLayers
            )

            val previousPreview = _uiState.value.renderedPreviewBitmap
            _uiState.update {
                it.copy(
                    renderedPreviewBitmap = finalPreview,
                    renderedPixelMarkupStrokeIds = bakedPixelIds
                )
            }
            if (previousPreview != null && previousPreview !== finalPreview && !previousPreview.isRecycled) {
                // Slight delay before recycling old Compose ImageBitmap reference to prevent draw race
                delay(120L)
                if (!previousPreview.isRecycled) previousPreview.recycle()
            }
        }
    }

    // =========================================================================
    // SAVING (SAVE AS COPY & OVERWRITE ORIGINAL)
    // =========================================================================

    fun saveAsCopy(onSaved: (Long?) -> Unit) {
        val base = workingBaseBitmap ?: return
        if (_uiState.value.isSaving) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, processingLabel = "Rendering & saving copy…") }
            var finalBitmap: Bitmap? = null
            try {
                val snap = _uiState.value.snapshot
                finalBitmap = PhotoStudioProcessor.renderEditedBitmap(
                    baseBitmap = base,
                    snapshot = snap,
                    subjectMask = subjectMask,
                    includeCrop = true,
                    includeMarkup = true
                )
                val usePng = snap.bgRemoval.isTransparentOutput
                val saveResult = PhotoStudioExporter.saveAsCopy(
                    context = appContext,
                    bitmap = finalBitmap,
                    originalDisplayName = _uiState.value.displayName,
                    usePng = usePng
                )
                saveResult.fold(
                    onSuccess = { saved ->
                        val indexedId = repository.indexEditedMediaCopy(
                            savedUri = saved.uri,
                            displayName = saved.displayName,
                            width = saved.width,
                            height = saved.height,
                            fileSizeBytes = saved.fileSizeBytes,
                            sourceItem = sourceEntity
                        )
                        _uiState.update {
                            it.copy(
                                savedCopyId = indexedId,
                                snackbarMessage = "Saved ${if (saved.isPng) "PNG" else "JPEG"} copy to VaultShot"
                            )
                        }
                        onSaved(indexedId.takeIf { id -> id > 0L })
                    },
                    onFailure = { err ->
                        _uiState.update {
                            it.copy(snackbarMessage = "Could not save copy: ${err.message ?: "error"}")
                        }
                    }
                )
            } finally {
                if (finalBitmap != null && !finalBitmap.isRecycled) {
                    finalBitmap.recycle()
                }
                _uiState.update { it.copy(isSaving = false, processingLabel = "") }
            }
        }
    }

    fun requestOverwriteOriginal(
        onNeedsWriteConsent: (IntentSender) -> Unit,
        onOverwritten: () -> Unit
    ) {
        val base = workingBaseBitmap ?: return
        val targetUri = _uiState.value.sourceUri
        if (targetUri.isBlank() || _uiState.value.isSaving) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, processingLabel = "Preparing overwrite…") }
            val snap = _uiState.value.snapshot
            val rendered = PhotoStudioProcessor.renderEditedBitmap(
                baseBitmap = base,
                snapshot = snap,
                subjectMask = subjectMask,
                includeCrop = true,
                includeMarkup = true
            )

            val writeRequest = PhotoStudioExporter.createOverwriteWriteRequest(appContext, targetUri)
            if (writeRequest != null) {
                pendingOverwriteBitmap?.recycle()
                pendingOverwriteBitmap = rendered
                _uiState.update { it.copy(isSaving = false, processingLabel = "") }
                onNeedsWriteConsent(writeRequest)
            } else {
                performOverwriteWithBitmap(rendered, onOverwritten)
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
            _uiState.update { it.copy(isSaving = true, processingLabel = "Overwriting original…") }
            performOverwriteWithBitmap(bitmap, onOverwritten)
        }
    }

    private suspend fun performOverwriteWithBitmap(bitmap: Bitmap, onOverwritten: () -> Unit) {
        val snap = _uiState.value.snapshot
        val targetUri = _uiState.value.sourceUri
        try {
            val result = PhotoStudioExporter.overwriteOriginal(
                context = appContext,
                targetUriString = targetUri,
                bitmap = bitmap,
                usePng = snap.bgRemoval.isTransparentOutput
            )
            result.fold(
                onSuccess = { sizeBytes ->
                    // Clear Coil caches so Detail & Vault immediately show updated pixels
                    runCatching { appContext.imageLoader.memoryCache?.clear() }
                    sourceEntity?.let { entity ->
                        repository.refreshOverwrittenMedia(
                            item = entity,
                            width = bitmap.width,
                            height = bitmap.height,
                            fileSizeBytes = sizeBytes
                        )
                    }
                    _uiState.update { it.copy(snackbarMessage = "Original photo updated") }
                    onOverwritten()
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(snackbarMessage = "Overwrite failed: ${err.message ?: "Save as Copy instead"}")
                    }
                }
            )
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
            _uiState.update { it.copy(isSaving = false, processingLabel = "") }
        }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    private fun saveRevisionBitmapToDisk(revId: Int, bitmap: Bitmap) {
        runCatching {
            val file = File(sessionDir, "rev_$revId.png")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            // Keep at most 12 revision files on disk for bounded cache usage
            val files = sessionDir.listFiles()?.sortedBy { it.lastModified() }.orEmpty()
            if (files.size > 12) {
                files.take(files.size - 12).forEach { old ->
                    if (old.name != "rev_0.png") old.delete()
                }
            }
        }.onFailure {
            Log.w(TAG, "Failed to cache revision $revId: ${it.message}")
        }
    }

    private fun loadRevisionBitmapFromDisk(revId: Int): Bitmap? {
        val file = File(sessionDir, "rev_$revId.png")
        if (!file.exists()) return null
        return runCatching {
            BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            )
        }.getOrNull()
    }

    private fun fitAspectRatioRect(imgAspect: Float, targetRatio: Float): FloatArray {
        return if (imgAspect > targetRatio) {
            val widthFrac = (targetRatio / imgAspect).coerceIn(0.15f, 1f)
            val margin = (1f - widthFrac) * 0.5f
            floatArrayOf(margin, 0f, 1f - margin, 1f)
        } else {
            val heightFrac = (imgAspect / targetRatio).coerceIn(0.15f, 1f)
            val margin = (1f - heightFrac) * 0.5f
            floatArrayOf(0f, margin, 1f, 1f - margin)
        }
    }

    private fun mapStrokesToBaseSpace(
        strokes: List<BrushMaskStroke>,
        geo: GeometryState
    ): List<BrushMaskStroke> {
        val g = geo.normalizedCrop()
        if (g.isIdentity) return strokes
        return strokes.map { stroke ->
            val mappedPoints = stroke.points.map { pt ->
                // Undo crop first
                var x = g.cropLeft + pt.x * (g.cropRight - g.cropLeft)
                var y = g.cropTop + pt.y * (g.cropBottom - g.cropTop)
                // Undo 90-degree rotations
                val invSteps = (4 - (g.rotation90Steps % 4)) % 4
                repeat(invSteps) {
                    val nx = 1f - y
                    val ny = x
                    x = nx
                    y = ny
                }
                // Undo flips
                if (g.flipHorizontal) x = 1f - x
                if (g.flipVertical) y = 1f - y
                NormPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
            }
            val cropScale = ((g.cropRight - g.cropLeft) + (g.cropBottom - g.cropTop)) * 0.5f
            stroke.copy(
                points = mappedPoints,
                radiusNorm = (stroke.radiusNorm * cropScale).coerceIn(0.008f, 0.14f)
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        renderJob?.cancel()
        LamaInpaintingEngine.closeCachedInterpreter()
        workingBaseBitmap?.let { if (!it.isRecycled) it.recycle() }
        workingBaseBitmap = null
        pendingOverwriteBitmap?.let { if (!it.isRecycled) it.recycle() }
        pendingOverwriteBitmap = null
        _uiState.value.originalPreviewBitmap?.let { if (!it.isRecycled) it.recycle() }
        _uiState.value.renderedPreviewBitmap?.let { if (!it.isRecycled) it.recycle() }
        _uiState.value.filterThumbnails.values.forEach { if (!it.isRecycled) it.recycle() }
        subjectMask = null
        runCatching { sessionDir.deleteRecursively() }
    }

    class Factory(
        private val appContext: Context,
        private val screenshotId: Long,
        private val repository: ScreenshotRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return PhotoStudioViewModel(appContext, screenshotId, repository) as T
        }
    }

    companion object {
        private const val TAG = "PhotoStudioViewModel"
        private const val WORKING_MAX_DIM = 2048
        private const val MAX_HISTORY_STEPS = 40
    }
}
