package com.vaultshot.app.ui.screens

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.FileCopy
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vaultshot.app.domain.studio.StudioToolTab
import com.vaultshot.app.domain.studio.TextOverlayLayer
import com.vaultshot.app.ui.components.BgRemoveToolPanel
import com.vaultshot.app.ui.components.FiltersToolPanel
import com.vaultshot.app.ui.components.GeometryToolPanel
import com.vaultshot.app.ui.components.MarkupToolPanel
import com.vaultshot.app.ui.components.RetouchToolPanel
import com.vaultshot.app.ui.components.STUDIO_MARKUP_COLORS
import com.vaultshot.app.ui.components.StudioBottomToolRail
import com.vaultshot.app.ui.components.StudioCanvasView
import com.vaultshot.app.ui.components.TuneToolPanel
import com.vaultshot.app.ui.viewmodel.PhotoStudioViewModel

private val StudioCanvasBg = Color(0xFF06090F)
private val StudioPanelBg = Color(0xFF0C121E)
private val StudioAccentCyan = Color(0xFF38BDF8)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoStudioScreen(
    viewModel: PhotoStudioViewModel,
    onNavigateBack: () -> Unit,
    onSavedNewCopy: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var showSaveSheet by remember { mutableStateOf(false) }
    var showDiscardDialog by remember { mutableStateOf(false) }
    var showTextDialog by remember { mutableStateOf(false) }
    var editingTextLayer by remember { mutableStateOf<TextOverlayLayer?>(null) }

    val overwriteConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.onOverwriteConsentResult(
            granted = result.resultCode == Activity.RESULT_OK,
            onOverwritten = { onNavigateBack() }
        )
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    fun handleCloseRequest() {
        if (uiState.snapshot.hasAnyEdits && !uiState.isSaving) {
            showDiscardDialog = true
        } else {
            onNavigateBack()
        }
    }

    BackHandler {
        handleCloseRequest()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(StudioCanvasBg)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. TOP BAR (Close, Undo, Redo, Press-and-Hold Compare, Save)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioPanelBg)
                    .statusBarsPadding()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { handleCloseRequest() },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("studio_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close studio",
                            tint = Color.White
                        )
                    }

                    IconButton(
                        onClick = { viewModel.undo() },
                        enabled = (uiState.canUndo || uiState.pendingRetouchStrokes.isNotEmpty()) && !uiState.isProcessingAi && !uiState.isSaving,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("studio_undo_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Undo,
                            contentDescription = "Undo",
                            tint = if (uiState.canUndo || uiState.pendingRetouchStrokes.isNotEmpty()) Color.White else Color.White.copy(alpha = 0.28f)
                        )
                    }

                    IconButton(
                        onClick = { viewModel.redo() },
                        enabled = uiState.canRedo && !uiState.isProcessingAi && !uiState.isSaving,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("studio_redo_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Redo,
                            contentDescription = "Redo",
                            tint = if (uiState.canRedo) Color.White else Color.White.copy(alpha = 0.28f)
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(end = 4.dp)
                ) {
                    // Direct 1-tap Save Copy pill
                    Button(
                        onClick = {
                            viewModel.saveAsCopy { newId ->
                                if (newId != null) {
                                    onSavedNewCopy(newId)
                                } else {
                                    onNavigateBack()
                                }
                            }
                        },
                        enabled = !uiState.isLoading && !uiState.isSaving && !uiState.isProcessingAi && uiState.loadError == null,
                        shape = RoundedCornerShape(999.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = StudioAccentCyan,
                            contentColor = Color(0xFF04101B)
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .height(38.dp)
                            .testTag("studio_save_button")
                    ) {
                        if (uiState.isSaving) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = Color(0xFF04101B),
                                modifier = Modifier.size(15.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.FileCopy,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Save Copy",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    // Overflow sheet for Overwrite Original / format details
                    IconButton(
                        onClick = { showSaveSheet = true },
                        enabled = !uiState.isLoading && !uiState.isSaving && !uiState.isProcessingAi && uiState.loadError == null,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("studio_save_options_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "More save options",
                            tint = Color.White
                        )
                    }
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            // 2. CENTER PHOTO CANVAS
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                when {
                    uiState.isLoading -> {
                        CircularProgressIndicator(color = StudioAccentCyan)
                    }

                    uiState.loadError != null -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Text(
                                text = uiState.loadError ?: "Unable to open photo",
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            OutlinedButton(onClick = onNavigateBack) {
                                Text("Go Back", color = StudioAccentCyan)
                            }
                        }
                    }

                    else -> {
                        StudioCanvasView(
                            bitmap = uiState.renderedPreviewBitmap,
                            originalBitmap = uiState.originalPreviewBitmap,
                            isComparingOriginal = uiState.isComparingOriginal,
                            showTransparencyGrid = uiState.snapshot.bgRemoval.isTransparentOutput,
                            activeTab = uiState.activeTab,
                            geometry = uiState.snapshot.geometry,
                            selectedRetouchTool = uiState.selectedRetouchTool,
                            retouchBrushWidthNorm = uiState.activeRetouchBrushWidthNorm,
                            pendingRetouchStrokes = uiState.pendingRetouchStrokes,
                            isAdjustingRetouchBrush = uiState.isAdjustingRetouchBrush,
                            selectedMarkupTool = uiState.selectedMarkupTool,
                            selectedMarkupColorArgb = uiState.selectedMarkupColorArgb,
                            markupBrushWidthNorm = uiState.markupBrushWidthNorm,
                            markupStrokes = uiState.snapshot.markupStrokes,
                            renderedPixelMarkupStrokeIds = uiState.renderedPixelMarkupStrokeIds,
                            textLayers = uiState.snapshot.textLayers,
                            selectedTextLayerId = uiState.selectedTextLayerId,
                            isProcessing = uiState.isProcessingAi || uiState.isSaving,
                            processingLabel = uiState.processingLabel,
                            onUpdateCrop = { l, t, r, b, commit ->
                                viewModel.updateCropRect(l, t, r, b, commit)
                            },
                            onApplyRetouchHealStroke = { pts -> viewModel.applyRetouchHealStroke(pts) },
                            onAddMarkupStroke = { pts -> viewModel.addMarkupStroke(pts) },
                            onSelectTextLayer = { id -> viewModel.selectTextLayer(id) },
                            onEditTextLayer = { layer ->
                                editingTextLayer = layer
                                showTextDialog = true
                            },
                            onDeleteTextLayer = { id -> viewModel.deleteTextOverlay(id) },
                            onTransformTextLayer = { id, dx, dy, zoom, rot, commit ->
                                viewModel.transformTextOverlay(id, dx, dy, zoom, rot, commit)
                            }
                        )

                        // Press-and-hold "Before / After" comparison pill
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(10.dp)
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onPress = {
                                            viewModel.setComparingOriginal(true)
                                            try {
                                                tryAwaitRelease()
                                            } finally {
                                                viewModel.setComparingOriginal(false)
                                            }
                                        }
                                    )
                                }
                                .testTag("studio_compare_original_button")
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (uiState.isComparingOriginal) {
                                    StudioAccentCyan.copy(alpha = 0.28f)
                                } else {
                                    Color(0xDD0D1524)
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (uiState.isComparingOriginal) StudioAccentCyan else Color.White.copy(alpha = 0.22f)
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Compare,
                                        contentDescription = "Hold for Before and After comparison",
                                        tint = if (uiState.isComparingOriginal) StudioAccentCyan else Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Before / After",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = Color.White,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. BOTTOM CONTEXTUAL TOOL PANEL + 5-TAB TOOL RAIL
            Surface(
                color = StudioPanelBg,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                ) {
                    HorizontalDivider(color = Color.White.copy(alpha = 0.1f))

                    when (uiState.activeTab) {
                        StudioToolTab.TUNE -> TuneToolPanel(
                            tune = uiState.snapshot.tune,
                            selectedParam = uiState.selectedTuneParam,
                            isProcessingAi = uiState.isProcessingAi,
                            aiEditSummary = uiState.aiEditSummary,
                            aiEngineLabel = uiState.aiEngineLabel,
                            hasAiEnhanceApplied = uiState.hasAiEnhanceApplied,
                            aiEnhanceStrength = uiState.aiEnhanceStrength,
                            onSelectParam = { viewModel.selectTuneParam(it) },
                            onSliderChange = { p, v -> viewModel.onTuneSliderChange(p, v) },
                            onSliderFinished = { viewModel.onTuneSliderFinished() },
                            onAiEnhanceStrengthChange = { viewModel.onAiEnhanceStrengthChange(it) },
                            onAiEnhanceStrengthFinished = { viewModel.onAiEnhanceStrengthFinished() },
                            onAutoEnhance = { viewModel.runAiAutoEnhance() },
                            onResetTune = { viewModel.resetTune() }
                        )

                        StudioToolTab.RETOUCH -> RetouchToolPanel(
                            selectedTool = uiState.selectedRetouchTool,
                            brushWidthNorm = uiState.activeRetouchBrushWidthNorm,
                            skinSmoothStrength = uiState.skinSmoothStrength,
                            useGenerativeRetouch = uiState.useGenerativeRetouch,
                            canUseGenerativeRetouch = uiState.canUseGenerativeRetouch,
                            pendingStrokeCount = uiState.pendingRetouchStrokes.size,
                            isProcessingAi = uiState.isProcessingAi,
                            onSelectTool = { viewModel.selectRetouchTool(it) },
                            onBrushWidthChange = { viewModel.setRetouchBrushWidth(it) },
                            onBrushWidthChangeFinished = { viewModel.onRetouchBrushWidthFinished() },
                            onSkinSmoothStrengthChange = { viewModel.setSkinSmoothStrength(it) },
                            onToggleGenerativeRetouch = { viewModel.setUseGenerativeRetouch(it) },
                            onUndoPendingStroke = { viewModel.undoPendingRetouchStroke() },
                            onClearPendingStrokes = { viewModel.clearPendingRetouchStrokes() },
                            onApplyPendingStrokes = { viewModel.applyPendingRetouchStrokes() },
                            onAutoBlemishCleanup = { viewModel.runAutoBlemishCleanup() },
                            onApplySkinSmooth = { viewModel.applySkinSmoothing() }
                        )

                        StudioToolTab.GEOMETRY -> GeometryToolPanel(
                            geometry = uiState.snapshot.geometry,
                            onSelectAspect = { viewModel.selectAspectPreset(it) },
                            onStraightenChange = { viewModel.onStraightenChange(it) },
                            onStraightenFinished = { viewModel.onStraightenFinished() },
                            onRotate90 = { viewModel.rotate90() },
                            onFlipH = { viewModel.flipHorizontal() },
                            onFlipV = { viewModel.flipVertical() },
                            onResetGeometry = { viewModel.resetGeometry() }
                        )

                        StudioToolTab.FILTERS -> FiltersToolPanel(
                            activeFilter = uiState.snapshot.filter,
                            thumbnails = uiState.filterThumbnails,
                            onSelectFilter = { viewModel.selectFilterPreset(it) }
                        )

                        StudioToolTab.MARKUP -> MarkupToolPanel(
                            selectedTool = uiState.selectedMarkupTool,
                            selectedColorArgb = uiState.selectedMarkupColorArgb,
                            brushWidthNorm = uiState.markupBrushWidthNorm,
                            hasAnyMarkup = uiState.snapshot.markupStrokes.isNotEmpty() ||
                                uiState.snapshot.textLayers.isNotEmpty(),
                            onSelectTool = { viewModel.selectMarkupTool(it) },
                            onSelectColor = { viewModel.selectMarkupColor(it) },
                            onBrushWidthChange = { viewModel.setMarkupBrushWidth(it) },
                            onAddTextClick = {
                                editingTextLayer = null
                                showTextDialog = true
                            },
                            onClearMarkup = { viewModel.clearAllMarkup() }
                        )

                        StudioToolTab.BG_REMOVE -> BgRemoveToolPanel(
                            bgState = uiState.snapshot.bgRemoval,
                            hasSubjectMask = uiState.hasSubjectMask,
                            isProcessingAi = uiState.isProcessingAi,
                            onRemoveBackground = { viewModel.runSubjectSegmentation() },
                            onSelectMode = { viewModel.setBackgroundMode(it) },
                            onSelectSolidColor = { viewModel.setBackgroundSolidColor(it) },
                            onBlurStrengthChange = { viewModel.onBackgroundBlurChange(it) },
                            onBlurStrengthFinished = { viewModel.onBackgroundBlurFinished() }
                        )
                    }

                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

                    StudioBottomToolRail(
                        activeTab = uiState.activeTab,
                        onSelectTab = { viewModel.selectTab(it) }
                    )
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 175.dp)
        )
    }

    // Save Options Bottom Sheet (Save as Copy [Default] vs Overwrite Original)
    if (showSaveSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showSaveSheet = false },
            sheetState = sheetState,
            containerColor = Color(0xFF101827)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Save Edited Photo",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = Color.White
                )

                val formatLabel = if (uiState.snapshot.bgRemoval.isTransparentOutput) {
                    "Lossless PNG (preserves transparent background)"
                } else {
                    "High-quality JPEG (95%) • Indexed immediately"
                }

                // Default: Save as Copy
                Button(
                    onClick = {
                        showSaveSheet = false
                        viewModel.saveAsCopy { newId ->
                            if (newId != null) {
                                onSavedNewCopy(newId)
                            } else {
                                onNavigateBack()
                            }
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StudioAccentCyan,
                        contentColor = Color(0xFF04101B)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("studio_save_as_copy_button")
                ) {
                    Icon(Icons.Rounded.FileCopy, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(horizontalAlignment = Alignment.Start) {
                        Text("Save as Copy (Recommended)", fontWeight = FontWeight.Bold)
                        Text(formatLabel, fontSize = 11.sp)
                    }
                }

                // Secondary: Overwrite Original
                OutlinedButton(
                    onClick = {
                        showSaveSheet = false
                        viewModel.requestOverwriteOriginal(
                            onNeedsWriteConsent = { intentSender ->
                                overwriteConsentLauncher.launch(
                                    IntentSenderRequest.Builder(intentSender).build()
                                )
                            },
                            onOverwritten = { onNavigateBack() }
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("studio_overwrite_original_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Save,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Overwrite Original", color = Color.White, fontWeight = FontWeight.SemiBold)
                }

                Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }

    // Text Overlay Creator / Editor Dialog
    if (showTextDialog) {
        TextOverlayEditorDialog(
            existing = editingTextLayer,
            onSave = { text, colorArgb, hasPill, bgColorArgb ->
                val target = editingTextLayer
                if (target == null) {
                    viewModel.addTextOverlay(text, colorArgb, hasPill, bgColorArgb)
                } else {
                    viewModel.updateTextOverlayContent(target.id, text, colorArgb, hasPill, bgColorArgb)
                }
                showTextDialog = false
                editingTextLayer = null
            },
            onDismiss = {
                showTextDialog = false
                editingTextLayer = null
            }
        )
    }

    // Discard Changes Confirmation Dialog
    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text("Discard Edits?") },
            text = { Text("You have unsaved edits in Pro Photo Studio. Leave without saving?") },
            confirmButton = {
                Button(
                    onClick = {
                        showDiscardDialog = false
                        onNavigateBack()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Discard")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) {
                    Text("Keep Editing")
                }
            }
        )
    }
}

@Composable
private fun TextOverlayEditorDialog(
    existing: TextOverlayLayer?,
    onSave: (String, Int, Boolean, Int) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember(existing) { mutableStateOf(existing?.text.orEmpty()) }
    var textColor by remember(existing) {
        mutableIntStateOf(existing?.colorArgb ?: 0xFFFFFFFF.toInt())
    }
    var hasPill by remember(existing) { mutableStateOf(existing?.hasBackgroundPill ?: true) }
    var bgColor by remember(existing) {
        mutableIntStateOf(existing?.bgColorArgb ?: 0xCC0B111A.toInt())
    }

    val pillColors = listOf(
        0xCC0B111A.toInt(),
        0xE6FFFFFF.toInt(),
        0xCC0EA5E9.toInt(),
        0xCCEF4444.toInt(),
        0xCC22C55E.toInt(),
        0xCCF59E0B.toInt()
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add Text Overlay" else "Edit Text Overlay") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Text") },
                    placeholder = { Text("Type caption or callout…") },
                    minLines = 1,
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("studio_text_overlay_input")
                )

                Text("Text Color", style = MaterialTheme.typography.labelSmall)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    STUDIO_MARKUP_COLORS.forEach { argb ->
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(argb))
                                .border(
                                    width = if (textColor == argb) 2.5.dp else 1.dp,
                                    color = if (textColor == argb) StudioAccentCyan else Color.Gray,
                                    shape = CircleShape
                                )
                                .clickable { textColor = argb }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Background Pill", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = hasPill, onCheckedChange = { hasPill = it })
                }

                if (hasPill) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pillColors.forEach { argb ->
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color(argb))
                                    .border(
                                        width = if (bgColor == argb) 2.5.dp else 1.dp,
                                        color = if (bgColor == argb) StudioAccentCyan else Color.Gray,
                                        shape = CircleShape
                                    )
                                    .clickable { bgColor = argb }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(text, textColor, hasPill, bgColor) },
                enabled = text.isNotBlank(),
                modifier = Modifier.testTag("studio_text_overlay_confirm")
            ) {
                Text(if (existing == null) "Add" else "Update")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
