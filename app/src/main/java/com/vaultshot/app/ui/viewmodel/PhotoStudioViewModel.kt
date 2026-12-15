package com.vaultshot.app.ui.viewmodel

import android.content.Context
import android.content.IntentSender
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import coil.imageLoader
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.redaction.RedactionRenderer
import com.vaultshot.app.domain.studio.AiEnhancementResult
import com.vaultshot.app.domain.studio.AiPhotoEditor
import com.vaultshot.app.domain.studio.BgRemovalState
import com.vaultshot.app.domain.studio.BgReplacementMode
import com.vaultshot.app.domain.studio.CropAspectPreset
import com.vaultshot.app.domain.studio.GeometryState
import com.vaultshot.app.domain.studio.MarkupStroke
import com.vaultshot.app.domain.studio.MarkupToolMode
import com.vaultshot.app.domain.studio.NormPoint
import com.vaultshot.app.domain.studio.PendingRetouchStroke
import com.vaultshot.app.domain.studio.PhotoRetouchEngine
import com.vaultshot.app.domain.studio.PhotoStudioExporter
import com.vaultshot.app.domain.studio.PhotoStudioProcessor
import com.vaultshot.app.domain.studio.RetouchToolMode
import com.vaultshot.app.domain.studio.StudioEditSnapshot
import com.vaultshot.app.domain.studio.StudioFilterPreset
import com.vaultshot.app.domain.studio.StudioToolTab
import com.vaultshot.app.domain.studio.SubjectMaskData
import com.vaultshot.app.domain.studio.SubjectSegmentationEngine
import com.vaultshot.app.domain.studio.TextOverlayLayer
import com.vaultshot.app.domain.studio.TuneAdjustments
import com.vaultshot.app.domain.studio.TuneParam
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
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
    val selectedRetouchTool: RetouchToolMode = RetouchToolMode.SPOT_HEAL,
    val retouchBrushWidthNorm: Float = 0.014f,
    val objectBrushWidthNorm: Float = 0.028f,
    val pendingRetouchStrokes: List<PendingRetouchStroke> = emptyList(),
    val isAdjustingRetouchBrush: Boolean = false,
    val skinSmoothStrength: Float = 0.45f,
    val useGenerativeRetouch: Boolean = true,
    val canUseGenerativeRetouch: Boolean = false,
    val selectedMarkupTool: MarkupToolMode = MarkupToolMode.PEN,
    val selectedMarkupColorArgb: Int = 0xFF38BDF8.toInt(),
    val markupBrushWidthNorm: Float = 0.014f,
    val selectedTextLayerId: Long? = null,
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
    val aiEditSummary: String? = null,
    val aiEngineLabel: String? = null,
    val aiEnhanceStrength: Float = 1.0f,
    val hasAiEnhanceApplied: Boolean = false,
    val isSaving: Boolean = false,
    val snackbarMessage: String? = null,
    val savedCopyId: Long? = null
) {
    val activeRetouchBrushWidthNorm: Float
        get() = if (selectedRetouchTool == RetouchToolMode.OBJECT_REMOVE) {
            objectBrushWidthNorm
        } else {
            retouchBrushWidthNorm
        }

    val isRetouchBatchMode: Boolean
        get() = when (selectedRetouchTool) {
            RetouchToolMode.OBJECT_REMOVE -> true
            RetouchToolMode.SPOT_HEAL -> useGenerativeRetouch && canUseGenerativeRetouch
            RetouchToolMode.SKIN_SMOOTH -> false
        }
}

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
    private var lastAiResult: AiEnhancementResult? = null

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

            withContext(Dispatchers.IO) {
                saveRevisionBitmapToDisk(0, loaded)
            }

            workingBaseBitmap = loaded
            currentBaseRevisionId = 0

            val originalCopy = loaded.copy(Bitmap.Config.ARGB_8888, false)
            val initialPreview = loaded.copy(Bitmap.Config.ARGB_8888, false)
            val canGenRetouch = runCatching {
                repository.currentCloudAiConfig().supportsGenerativeImageEdit
            }.getOrDefault(false)

            _uiState.update {
                it.copy(
                    isLoading = false,
                    displayName = item.displayName,
                    sourceUri = item.effectiveMediaUri,
                    isLockedItem = item.isLocked,
                    canUseGenerativeRetouch = canGenRetouch,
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
        val previous = _uiState.value.activeTab
        val hasTextLayers = _uiState.value.snapshot.textLayers.isNotEmpty()
        _uiState.update {
            it.copy(
                activeTab = tab,
                pendingRetouchStrokes = if (tab == StudioToolTab.RETOUCH) it.pendingRetouchStrokes else emptyList(),
                isAdjustingRetouchBrush = false
            )
        }
        val toggledGeometry = (previous == StudioToolTab.GEOMETRY) != (tab == StudioToolTab.GEOMETRY)
        val toggledMarkupText = hasTextLayers &&
            ((previous == StudioToolTab.MARKUP) != (tab == StudioToolTab.MARKUP))
        if (toggledGeometry || toggledMarkupText) {
            schedulePreviewRender(debounceMs = 0L)
        }
    }

    fun selectTuneParam(param: TuneParam) {
        _uiState.update { it.copy(selectedTuneParam = param) }
    }

    fun setComparingOriginal(comparing: Boolean) {
        _uiState.update { it.copy(isComparingOriginal = comparing) }
    }

    // TUNE & AI AUTO-ENHANCE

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
        lastAiResult = null
        _uiState.update {
            it.copy(
                aiEditSummary = null,
                aiEngineLabel = null,
                aiEnhanceStrength = 1.0f,
                hasAiEnhanceApplied = false
            )
        }
        if (current.tune.isIdentity) return
        commitSnapshot(current.copy(tune = TuneAdjustments()))
    }

    fun runAiAutoEnhance() {
        val base = workingBaseBitmap ?: return
        if (_uiState.value.isProcessingAi) return

        viewModelScope.launch {
            val config = repository.currentCloudAiConfig()
            val isOnline = withContext(Dispatchers.IO) { repository.isDeviceOnline() }
            val loadingText = if (config.isConfigured && isOnline) {
                "Vision AI colorist grading…"
            } else {
                "Auto-grading dynamic range & color…"
            }
            _uiState.update {
                it.copy(isProcessingAi = true, processingLabel = loadingText)
            }
            try {
                val result = AiPhotoEditor.analyze(
                    source = base,
                    cloudAiClient = repository.getCloudAiClient(),
                    cloudAiConfig = config,
                    isOnline = isOnline
                )
                lastAiResult = result
                val optimalTune = result.toTuneAdjustments()
                val next = _uiState.value.snapshot.copy(tune = optimalTune)
                commitSnapshot(next)
                _uiState.update {
                    it.copy(
                        aiEditSummary = result.reason,
                        aiEngineLabel = result.engineLabel,
                        aiEnhanceStrength = 1.0f,
                        hasAiEnhanceApplied = true,
                        snackbarMessage = "${result.engineLabel}: ${result.reason}"
                    )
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

    fun onAiEnhanceStrengthChange(strength: Float) {
        val baseAi = lastAiResult ?: return
        if (preDragSnapshot == null) {
            preDragSnapshot = _uiState.value.snapshot
        }
        val clamped = strength.coerceIn(0.25f, 1.50f)
        val scaledTune = baseAi.scaledBy(clamped).toTuneAdjustments()
        _uiState.update {
            it.copy(
                aiEnhanceStrength = clamped,
                snapshot = it.snapshot.copy(tune = scaledTune)
            )
        }
        schedulePreviewRender(debounceMs = 20L)
    }

    fun onAiEnhanceStrengthFinished() {
        val before = preDragSnapshot ?: return
        preDragSnapshot = null
        if (before != _uiState.value.snapshot) {
            pushUndo(before)
        }
        schedulePreviewRender(debounceMs = 0L)
    }

    // RETOUCH (BLEMISH HEAL, AI OBJECT ERASE, AI AUTO-BLEMISH & SKIN SMOOTH)

    fun selectRetouchTool(tool: RetouchToolMode) {
        _uiState.update {
            it.copy(
                selectedRetouchTool = tool,
                pendingRetouchStrokes = emptyList(),
                isAdjustingRetouchBrush = false
            )
        }
    }

    fun setRetouchBrushWidth(widthNorm: Float) {
        _uiState.update { state ->
            if (state.selectedRetouchTool == RetouchToolMode.OBJECT_REMOVE) {
                state.copy(
                    objectBrushWidthNorm = widthNorm.coerceIn(0.010f, 0.070f),
                    isAdjustingRetouchBrush = true
                )
            } else {
                state.copy(
                    retouchBrushWidthNorm = widthNorm.coerceIn(0.004f, 0.042f),
                    isAdjustingRetouchBrush = true
                )
            }
        }
    }

    fun onRetouchBrushWidthFinished() {
        _uiState.update { it.copy(isAdjustingRetouchBrush = false) }
    }

    fun setSkinSmoothStrength(strength: Float) {
        _uiState.update { it.copy(skinSmoothStrength = strength.coerceIn(0.10f, 1.0f)) }
    }

    fun setUseGenerativeRetouch(enabled: Boolean) {
        _uiState.update { it.copy(useGenerativeRetouch = enabled) }
    }

    fun undoPendingRetouchStroke() {
        _uiState.update { state ->
            if (state.pendingRetouchStrokes.isEmpty()) state
            else state.copy(pendingRetouchStrokes = state.pendingRetouchStrokes.dropLast(1))
        }
    }

    fun clearPendingRetouchStrokes() {
        _uiState.update { it.copy(pendingRetouchStrokes = emptyList()) }
    }

    fun applyRetouchHealStroke(previewPoints: List<NormPoint>) {
        val base = workingBaseBitmap ?: return
        val state = _uiState.value
        if (previewPoints.isEmpty() || state.isProcessingAi) return

        // Batch mode (AI Gen Blemish Heal, or Object Erase):
        // Accumulate strokes on canvas first so ALL marked spots/objects go in ONE single API call!
        if (state.isRetouchBatchMode || state.pendingRetouchStrokes.isNotEmpty()) {
            val stroke = PendingRetouchStroke(
                id = nextLayerId++,
                points = previewPoints,
                brushWidthNorm = state.activeRetouchBrushWidthNorm
            )
            _uiState.update {
                it.copy(
                    pendingRetouchStrokes = it.pendingRetouchStrokes + stroke,
                    isAdjustingRetouchBrush = false
                )
            }
            return
        }

        // Instant free on-device Poisson heal when in Local Blemish Heal mode
        val geo = state.snapshot.geometry
        val mappedPoints = previewPoints.map { pt ->
            geo.mapPreviewNormToBaseNorm(pt.x, pt.y, base.width, base.height)
        }
        val brushNorm = state.retouchBrushWidthNorm

        viewModelScope.launch {
            _uiState.update {
                it.copy(isProcessingAi = true, processingLabel = "Healing blemish…")
            }
            try {
                val healed = PhotoRetouchEngine.healStroke(
                    source = base,
                    points = mappedPoints,
                    brushRadiusNorm = brushNorm
                )
                commitNewBaseRevision(healed)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(snackbarMessage = "Heal failed: ${e.message ?: "error"}")
                }
            } finally {
                _uiState.update { it.copy(isProcessingAi = false, processingLabel = "") }
            }
        }
    }

    fun applyPendingRetouchStrokes() {
        val base = workingBaseBitmap ?: return
        val state = _uiState.value
        val pending = state.pendingRetouchStrokes
        if (pending.isEmpty() || state.isProcessingAi) return

        val geo = state.snapshot.geometry
        val mappedStrokes = pending.map { stroke ->
            stroke.copy(
                points = stroke.points.map { pt ->
                    geo.mapPreviewNormToBaseNorm(pt.x, pt.y, base.width, base.height)
                }
            )
        }
        val tool = state.selectedRetouchTool
        val wantGenerative = state.useGenerativeRetouch

        viewModelScope.launch {
            val config = repository.currentCloudAiConfig()
            val isOnline = withContext(Dispatchers.IO) { repository.isDeviceOnline() }
            val willUseAi = wantGenerative && isOnline && config.supportsGenerativeImageEdit
            val label = when {
                tool == RetouchToolMode.OBJECT_REMOVE && willUseAi -> "AI removing object & rebuilding background…"
                tool == RetouchToolMode.OBJECT_REMOVE -> "Erasing selected object…"
                willUseAi -> "AI reconstructing natural skin (${pending.size} ${if (pending.size == 1) "mark" else "marks"})…"
                else -> "Healing ${pending.size} ${if (pending.size == 1) "spot" else "spots"}…"
            }
            _uiState.update {
                it.copy(
                    canUseGenerativeRetouch = config.supportsGenerativeImageEdit,
                    isProcessingAi = true,
                    processingLabel = label,
                    isAdjustingRetouchBrush = false
                )
            }
            try {
                val result = if (tool == RetouchToolMode.OBJECT_REMOVE) {
                    PhotoRetouchEngine.generativeRemoveObjectBatch(
                        source = base,
                        strokes = mappedStrokes,
                        cloudAiClient = repository.getCloudAiClient(),
                        cloudAiConfig = config,
                        isOnline = isOnline,
                        allowCloudGenerative = wantGenerative
                    )
                } else {
                    PhotoRetouchEngine.generativeHealBatch(
                        source = base,
                        strokes = mappedStrokes,
                        cloudAiClient = repository.getCloudAiClient(),
                        cloudAiConfig = config,
                        isOnline = isOnline,
                        allowCloudGenerative = wantGenerative
                    )
                }
                commitNewBaseRevision(result.bitmap)
                val count = pending.size
                val doneMsg = when {
                    tool == RetouchToolMode.OBJECT_REMOVE && result.usedGenerativeAi ->
                        "${result.engineLabel}: removed naturally"
                    tool == RetouchToolMode.OBJECT_REMOVE ->
                        "Erased selection on-device"
                    result.usedGenerativeAi ->
                        "${result.engineLabel}: healed $count marked ${if (count == 1) "spot" else "spots"} in 1 call"
                    else ->
                        "Healed $count ${if (count == 1) "spot" else "spots"} on-device"
                }
                _uiState.update {
                    it.copy(
                        pendingRetouchStrokes = emptyList(),
                        snackbarMessage = doneMsg
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        snackbarMessage = if (tool == RetouchToolMode.OBJECT_REMOVE) {
                            "Object erase failed: ${e.message ?: "error"}"
                        } else {
                            "Heal failed: ${e.message ?: "error"}"
                        }
                    )
                }
            } finally {
                _uiState.update { it.copy(isProcessingAi = false, processingLabel = "") }
            }
        }
    }

    fun runAutoBlemishCleanup() {
        val base = workingBaseBitmap ?: return
        if (_uiState.value.isProcessingAi) return
        val wantGenerative = _uiState.value.useGenerativeRetouch

        viewModelScope.launch {
            val config = repository.currentCloudAiConfig()
            val isOnline = withContext(Dispatchers.IO) { repository.isDeviceOnline() }
            val willUseAi = wantGenerative && isOnline && config.supportsGenerativeImageEdit
            _uiState.update {
                it.copy(
                    canUseGenerativeRetouch = config.supportsGenerativeImageEdit,
                    isProcessingAi = true,
                    processingLabel = if (willUseAi) {
                        "AI removing blemishes & restoring skin…"
                    } else {
                        "Detecting & healing blemishes…"
                    }
                )
            }
            try {
                val res = PhotoRetouchEngine.generativeAutoHealBlemishes(
                    source = base,
                    cloudAiClient = repository.getCloudAiClient(),
                    cloudAiConfig = config,
                    isOnline = isOnline,
                    allowCloudGenerative = wantGenerative
                )
                res.fold(
                    onSuccess = { healResult ->
                        if (healResult.healedCount == 0) {
                            if (healResult.bitmap !== base && !healResult.bitmap.isRecycled) {
                                healResult.bitmap.recycle()
                            }
                            _uiState.update {
                                it.copy(snackbarMessage = "Skin looks clear! Tap any spot manually to touch up.")
                            }
                        } else {
                            commitNewBaseRevision(healResult.bitmap)
                            val msg = if (healResult.usedGenerativeAi) {
                                "${healResult.engineLabel}: removed blemishes naturally"
                            } else {
                                "Healed ${healResult.healedCount} blemish${if (healResult.healedCount == 1) "" else "es"} on-device"
                            }
                            _uiState.update { it.copy(snackbarMessage = msg) }
                        }
                    },
                    onFailure = { err ->
                        _uiState.update {
                            it.copy(snackbarMessage = err.message ?: "Auto-blemish scan failed")
                        }
                    }
                )
            } finally {
                _uiState.update { it.copy(isProcessingAi = false, processingLabel = "") }
            }
        }
    }

    fun applySkinSmoothing() {
        val base = workingBaseBitmap ?: return
        if (_uiState.value.isProcessingAi) return
        val strength = _uiState.value.skinSmoothStrength

        viewModelScope.launch {
            _uiState.update {
                it.copy(isProcessingAi = true, processingLabel = "Smoothing skin texture…")
            }
            try {
                val res = PhotoRetouchEngine.applySkinSmoothing(base, strength)
                res.fold(
                    onSuccess = { smoothedBitmap ->
                        commitNewBaseRevision(smoothedBitmap)
                        _uiState.update {
                            it.copy(snackbarMessage = "Applied natural skin smoothing")
                        }
                    },
                    onFailure = { err ->
                        _uiState.update {
                            it.copy(snackbarMessage = err.message ?: "Skin smoothing failed")
                        }
                    }
                )
            } finally {
                _uiState.update { it.copy(isProcessingAi = false, processingLabel = "") }
            }
        }
    }

    private suspend fun commitNewBaseRevision(newBase: Bitmap) {
        val newRevId = nextRevisionCounter++
        withContext(Dispatchers.IO) {
            saveRevisionBitmapToDisk(newRevId, newBase)
        }
        val oldBase = workingBaseBitmap
        workingBaseBitmap = newBase
        currentBaseRevisionId = newRevId
        if (oldBase != null && oldBase !== newBase && !oldBase.isRecycled) {
            oldBase.recycle()
        }
        val nextSnap = _uiState.value.snapshot.copy(baseRevisionId = newRevId)
        commitSnapshot(nextSnap)
    }

    // GEOMETRY (CROP, STRAIGHTEN, ROTATE 90°, FLIP)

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

    // FILTERS (8 ONE-TAP PRESETS)

    fun selectFilterPreset(preset: StudioFilterPreset) {
        val current = _uiState.value.snapshot
        if (current.filter == preset) return
        commitSnapshot(current.copy(filter = preset))
    }

    // LAYERS & MARKUP (TEXT, SHAPES, ARROWS, PEN, HIGHLIGHTER, BLUR/PIXELATE)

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
            commitSnapshot(nextSnap)
        } else {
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

    // REMOVE BACKGROUND (ML KIT SUBJECT SEGMENTATION)

    fun runSubjectSegmentation(targetMode: BgReplacementMode = BgReplacementMode.TRANSPARENT) {
        val base = workingBaseBitmap ?: return
        if (_uiState.value.isProcessingAi) return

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

    // NON-DESTRUCTIVE UNDO / REDO STACK

    fun undo() {
        if (_uiState.value.pendingRetouchStrokes.isNotEmpty()) {
            undoPendingRetouchStroke()
            return
        }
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
                delay(120L)
                if (!previousPreview.isRecycled) previousPreview.recycle()
            }
        }
    }

    // SAVING (SAVE AS COPY & OVERWRITE ORIGINAL)

    fun saveAsCopy(onSaved: (Long?) -> Unit) {
        val base = workingBaseBitmap ?: return
        if (_uiState.value.isSaving) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, processingLabel = "Rendering full-res copy…") }
            val fullResBase = loadFullResBaseOrFallback(base)
            var finalBitmap: Bitmap? = null
            try {
                val snap = _uiState.value.snapshot
                finalBitmap = PhotoStudioProcessor.renderEditedBitmap(
                    baseBitmap = fullResBase,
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
                if (fullResBase !== base && !fullResBase.isRecycled) {
                    fullResBase.recycle()
                }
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
            val fullResBase = loadFullResBaseOrFallback(base)
            val rendered = try {
                PhotoStudioProcessor.renderEditedBitmap(
                    baseBitmap = fullResBase,
                    snapshot = snap,
                    subjectMask = subjectMask,
                    includeCrop = true,
                    includeMarkup = true
                )
            } finally {
                if (fullResBase !== base && !fullResBase.isRecycled) {
                    fullResBase.recycle()
                }
            }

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

    private suspend fun loadFullResBaseOrFallback(workingFallback: Bitmap): Bitmap {
        val uri = _uiState.value.sourceUri
        if (currentBaseRevisionId != 0 || uri.isBlank()) return workingFallback
        return withContext(Dispatchers.IO) {
            runCatching {
                RedactionRenderer.loadNormalizedBitmap(
                    context = appContext,
                    contentUri = uri,
                    maxDimension = FULL_RES_EXPORT_MAX_DIM
                )
            }.getOrNull() ?: workingFallback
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

    override fun onCleared() {
        super.onCleared()
        renderJob?.cancel()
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
        private const val FULL_RES_EXPORT_MAX_DIM = 4096
        private const val MAX_HISTORY_STEPS = 40
    }
}