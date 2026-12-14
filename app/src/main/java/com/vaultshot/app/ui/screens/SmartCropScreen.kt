package com.vaultshot.app.ui.screens

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vaultshot.app.domain.crop.CropAspectRatioPreset
import com.vaultshot.app.domain.crop.CropRect
import com.vaultshot.app.ui.viewmodel.SmartCropViewModel
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

private enum class CropDragHandle {
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
    TOP_EDGE,
    BOTTOM_EDGE,
    LEFT_EDGE,
    RIGHT_EDGE,
    MOVE_BOX
}

@Composable
fun SmartCropScreen(
    viewModel: SmartCropViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val density = LocalDensity.current
    val snackbarHostState = remember { SnackbarHostState() }

    var activeHandle by remember { mutableStateOf<CropDragHandle?>(null) }
    var draggingRect by remember { mutableStateOf<CropRect?>(null) }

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

    val targetRect = draggingRect ?: uiState.cropRect
    val springSpec = remember {
        spring<Float>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        )
    }
    val animLeft by animateFloatAsState(targetRect.left, springSpec, label = "crop_left")
    val animTop by animateFloatAsState(targetRect.top, springSpec, label = "crop_top")
    val animRight by animateFloatAsState(targetRect.right, springSpec, label = "crop_right")
    val animBottom by animateFloatAsState(targetRect.bottom, springSpec, label = "crop_bottom")

    val displayRect = draggingRect ?: CropRect(animLeft, animTop, animRight, animBottom)
    val latestCropRect by rememberUpdatedState(uiState.cropRect)
    val latestAspectPreset by rememberUpdatedState(uiState.selectedAspectPreset)

    fun launchShareSheet(uri: Uri) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, "VaultShot Smart Crop", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "Share Cropped Image")
        runCatching { context.startActivity(chooser) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF06090F))
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top bar: Back, Title, Engine Badge, Re-analyze, Copy & Share
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            IconButton(
                                onClick = onNavigateBack,
                                modifier = Modifier.testTag("smart_crop_back_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = "Back",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.Crop,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Smart Crop",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(0.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                                modifier = Modifier.testTag("smart_crop_detection_badge")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    if (uiState.isLoading || uiState.isAnalyzing) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(12.dp),
                                            strokeWidth = 1.8.dp,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.AutoAwesome,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                    Text(
                                        text = uiState.engineLabel,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        maxLines = 1
                                    )
                                }
                            }

                            IconButton(
                                onClick = { viewModel.reanalyze() },
                                enabled = !uiState.isLoading && !uiState.isAnalyzing && !uiState.isExporting && uiState.sourceBitmap != null,
                                modifier = Modifier.testTag("smart_crop_reanalyze_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Re-analyze Smart Crop",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            IconButton(
                                onClick = { viewModel.copyCropped() },
                                enabled = !uiState.isLoading && !uiState.isExporting && uiState.sourceBitmap != null,
                                modifier = Modifier.testTag("smart_crop_copy_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy cropped image",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            IconButton(
                                onClick = { viewModel.shareCropped(onUriReady = ::launchShareSheet) },
                                enabled = !uiState.isLoading && !uiState.isExporting && uiState.sourceBitmap != null,
                                modifier = Modifier.testTag("smart_crop_share_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = "Share cropped image",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            // Interactive Crop Canvas with generous inset so edge handles never clash with Android back-swipe
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                val bitmap = uiState.sourceBitmap
                when {
                    uiState.errorMessage != null -> {
                        Text(
                            text = uiState.errorMessage ?: "Unable to load image",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(24.dp)
                        )
                    }

                    bitmap == null -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                            Text(
                                text = "Preparing image for Smart Crop…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    else -> {
                        val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
                        val containerW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                        val containerH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                        val scale = min(
                            containerW / bitmap.width.toFloat(),
                            containerH / bitmap.height.toFloat()
                        )
                        val imgWidth = bitmap.width * scale
                        val imgHeight = bitmap.height * scale
                        val imgLeft = (containerW - imgWidth) * 0.5f
                        val imgTop = (containerH - imgHeight) * 0.5f
                        val imageAspect = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat()

                        val cornerHitRadiusPx = with(density) { 34.dp.toPx() }
                        val edgeHitRadiusPx = with(density) { 28.dp.toPx() }
                        val primaryColor = MaterialTheme.colorScheme.primary

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("smart_crop_canvas")
                                .pointerInput(bitmap, imgWidth, imgHeight, imgLeft, imgTop) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        val startPos = down.position

                                        fun toNormX(px: Float): Float =
                                            ((px - imgLeft) / imgWidth).coerceIn(0f, 1f)

                                        fun toNormY(py: Float): Float =
                                            ((py - imgTop) / imgHeight).coerceIn(0f, 1f)

                                        val currentRect = draggingRect ?: latestCropRect
                                        val cLeft = imgLeft + currentRect.left * imgWidth
                                        val cTop = imgTop + currentRect.top * imgHeight
                                        val cRight = imgLeft + currentRect.right * imgWidth
                                        val cBottom = imgTop + currentRect.bottom * imgHeight

                                        val hitHandle = hitTestCropHandle(
                                            pos = startPos,
                                            cLeft = cLeft,
                                            cTop = cTop,
                                            cRight = cRight,
                                            cBottom = cBottom,
                                            cornerHitPx = cornerHitRadiusPx,
                                            edgeHitPx = edgeHitRadiusPx
                                        ) ?: return@awaitEachGesture

                                        activeHandle = hitHandle
                                        var working = currentRect
                                        draggingRect = working
                                        down.consume()

                                        val minGap = CropRect.MIN_CROP_FRACTION
                                        val startNormX = toNormX(startPos.x)
                                        val startNormY = toNormY(startPos.y)
                                        val initialBox = currentRect

                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id }
                                                ?: break
                                            if (!change.pressed) {
                                                change.consume()
                                                break
                                            }
                                            val nx = toNormX(change.position.x)
                                            val ny = toNormY(change.position.y)
                                            val lockedAspect = latestAspectPreset.aspectRatio

                                            working = if (lockedAspect != null && hitHandle != CropDragHandle.MOVE_BOX) {
                                                resizeWithLockedAspect(
                                                    initial = initialBox,
                                                    handle = hitHandle,
                                                    nx = nx,
                                                    ny = ny,
                                                    targetAspect = lockedAspect,
                                                    imageAspect = imageAspect,
                                                    minGap = minGap
                                                )
                                            } else {
                                                when (hitHandle) {
                                                    CropDragHandle.TOP_LEFT -> working.copy(
                                                        left = nx.coerceIn(0f, working.right - minGap),
                                                        top = ny.coerceIn(0f, working.bottom - minGap)
                                                    )
                                                    CropDragHandle.TOP_RIGHT -> working.copy(
                                                        right = nx.coerceIn(working.left + minGap, 1f),
                                                        top = ny.coerceIn(0f, working.bottom - minGap)
                                                    )
                                                    CropDragHandle.BOTTOM_LEFT -> working.copy(
                                                        left = nx.coerceIn(0f, working.right - minGap),
                                                        bottom = ny.coerceIn(working.top + minGap, 1f)
                                                    )
                                                    CropDragHandle.BOTTOM_RIGHT -> working.copy(
                                                        right = nx.coerceIn(working.left + minGap, 1f),
                                                        bottom = ny.coerceIn(working.top + minGap, 1f)
                                                    )
                                                    CropDragHandle.TOP_EDGE -> working.copy(
                                                        top = ny.coerceIn(0f, working.bottom - minGap)
                                                    )
                                                    CropDragHandle.BOTTOM_EDGE -> working.copy(
                                                        bottom = ny.coerceIn(working.top + minGap, 1f)
                                                    )
                                                    CropDragHandle.LEFT_EDGE -> working.copy(
                                                        left = nx.coerceIn(0f, working.right - minGap)
                                                    )
                                                    CropDragHandle.RIGHT_EDGE -> working.copy(
                                                        right = nx.coerceIn(working.left + minGap, 1f)
                                                    )
                                                    CropDragHandle.MOVE_BOX -> {
                                                        val w = initialBox.width
                                                        val h = initialBox.height
                                                        val dx = nx - startNormX
                                                        val dy = ny - startNormY
                                                        val newLeft = (initialBox.left + dx).coerceIn(0f, (1f - w).coerceAtLeast(0f))
                                                        val newTop = (initialBox.top + dy).coerceIn(0f, (1f - h).coerceAtLeast(0f))
                                                        CropRect(
                                                            left = newLeft,
                                                            top = newTop,
                                                            right = (newLeft + w).coerceAtMost(1f),
                                                            bottom = (newTop + h).coerceAtMost(1f)
                                                        )
                                                    }
                                                }
                                            }
                                            draggingRect = working
                                            change.consume()
                                        }

                                        viewModel.updateCropRectManually(working)
                                        draggingRect = null
                                        activeHandle = null
                                    }
                                }
                        ) {
                            Image(
                                bitmap = imageBitmap,
                                contentDescription = "Image to smart crop",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )

                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val cropL = imgLeft + displayRect.left * imgWidth
                                val cropT = imgTop + displayRect.top * imgHeight
                                val cropR = imgLeft + displayRect.right * imgWidth
                                val cropB = imgTop + displayRect.bottom * imgHeight
                                val cropW = (cropR - cropL).coerceAtLeast(1f)
                                val cropH = (cropB - cropT).coerceAtLeast(1f)

                                val scrimColor = Color.Black.copy(alpha = 0.64f)
                                val imgRight = imgLeft + imgWidth
                                val imgBottom = imgTop + imgHeight

                                if (cropT > imgTop) {
                                    drawRect(
                                        color = scrimColor,
                                        topLeft = Offset(imgLeft, imgTop),
                                        size = Size(imgWidth, (cropT - imgTop).coerceAtLeast(0f))
                                    )
                                }
                                if (cropB < imgBottom) {
                                    drawRect(
                                        color = scrimColor,
                                        topLeft = Offset(imgLeft, cropB),
                                        size = Size(imgWidth, (imgBottom - cropB).coerceAtLeast(0f))
                                    )
                                }
                                if (cropL > imgLeft) {
                                    drawRect(
                                        color = scrimColor,
                                        topLeft = Offset(imgLeft, cropT),
                                        size = Size((cropL - imgLeft).coerceAtLeast(0f), cropH)
                                    )
                                }
                                if (cropR < imgRight) {
                                    drawRect(
                                        color = scrimColor,
                                        topLeft = Offset(cropR, cropT),
                                        size = Size((imgRight - cropR).coerceAtLeast(0f), cropH)
                                    )
                                }

                                // Rule-of-thirds grid inside crop box
                                val gridAlpha = if (activeHandle != null) 0.48f else 0.22f
                                val gridColor = Color.White.copy(alpha = gridAlpha)
                                for (i in 1..2) {
                                    val vx = cropL + cropW * (i / 3f)
                                    val hy = cropT + cropH * (i / 3f)
                                    drawLine(gridColor, Offset(vx, cropT), Offset(vx, cropB), strokeWidth = 1.dp.toPx())
                                    drawLine(gridColor, Offset(cropL, hy), Offset(cropR, hy), strokeWidth = 1.dp.toPx())
                                }

                                // Crisp outer crop border
                                drawRect(
                                    color = Color.White.copy(alpha = 0.94f),
                                    topLeft = Offset(cropL, cropT),
                                    size = Size(cropW, cropH),
                                    style = Stroke(width = 1.75.dp.toPx())
                                )

                                // Corner L-brackets
                                val armLen = min(22.dp.toPx(), min(cropW, cropH) * 0.26f)
                                val cornerStroke = 4.dp.toPx()

                                fun drawCornerBracket(
                                    x: Float,
                                    y: Float,
                                    dx: Float,
                                    dy: Float,
                                    active: Boolean
                                ) {
                                    val color = if (active) Color.White else primaryColor
                                    drawLine(
                                        color = color,
                                        start = Offset(x, y),
                                        end = Offset(x + dx * armLen, y),
                                        strokeWidth = cornerStroke,
                                        cap = StrokeCap.Round
                                    )
                                    drawLine(
                                        color = color,
                                        start = Offset(x, y),
                                        end = Offset(x, y + dy * armLen),
                                        strokeWidth = cornerStroke,
                                        cap = StrokeCap.Round
                                    )
                                    drawCircle(
                                        color = color.copy(alpha = if (active) 0.35f else 0.18f),
                                        radius = if (active) 13.dp.toPx() else 8.dp.toPx(),
                                        center = Offset(x, y)
                                    )
                                }

                                drawCornerBracket(cropL, cropT, 1f, 1f, activeHandle == CropDragHandle.TOP_LEFT)
                                drawCornerBracket(cropR, cropT, -1f, 1f, activeHandle == CropDragHandle.TOP_RIGHT)
                                drawCornerBracket(cropL, cropB, 1f, -1f, activeHandle == CropDragHandle.BOTTOM_LEFT)
                                drawCornerBracket(cropR, cropB, -1f, -1f, activeHandle == CropDragHandle.BOTTOM_RIGHT)

                                // Edge handles (pill bars centered on all 4 edges)
                                val hEdgeLen = min(28.dp.toPx(), cropW * 0.34f)
                                val vEdgeLen = min(28.dp.toPx(), cropH * 0.34f)
                                val edgeThickness = 4.5.dp.toPx()

                                fun drawEdgePill(
                                    cx: Float,
                                    cy: Float,
                                    horizontal: Boolean,
                                    active: Boolean
                                ) {
                                    val w = if (horizontal) hEdgeLen else edgeThickness
                                    val h = if (horizontal) edgeThickness else vEdgeLen
                                    val color = if (active) primaryColor else Color.White.copy(alpha = 0.95f)
                                    drawRoundRect(
                                        color = color,
                                        topLeft = Offset(cx - w * 0.5f, cy - h * 0.5f),
                                        size = Size(w, h),
                                        cornerRadius = CornerRadius(edgeThickness, edgeThickness)
                                    )
                                }

                                val midX = (cropL + cropR) * 0.5f
                                val midY = (cropT + cropB) * 0.5f
                                drawEdgePill(midX, cropT, horizontal = true, active = activeHandle == CropDragHandle.TOP_EDGE)
                                drawEdgePill(midX, cropB, horizontal = true, active = activeHandle == CropDragHandle.BOTTOM_EDGE)
                                drawEdgePill(cropL, midY, horizontal = false, active = activeHandle == CropDragHandle.LEFT_EDGE)
                                drawEdgePill(cropR, midY, horizontal = false, active = activeHandle == CropDragHandle.RIGHT_EDGE)
                            }
                        }
                    }
                }
            }

            // Bottom Panel: AI Crop Chips + Aspect Ratio Chips + Dimensions + Save Copy / Overwrite
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Row 1: AI Crop Option Chips + Reset / Free
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .testTag("smart_crop_options_row"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        uiState.cropOptions.forEach { option ->
                            val selected = uiState.selectedOptionId == option.id
                            CropOptionChip(
                                label = option.label,
                                selected = selected,
                                isAiIcon = true,
                                onClick = { viewModel.selectCropOption(option) },
                                testTag = "smart_crop_option_${option.id}"
                            )
                        }

                        val isFullFrame = uiState.cropRect == CropRect.FULL && uiState.selectedOptionId == null
                        CropOptionChip(
                            label = "Reset / Free",
                            selected = isFullFrame,
                            isAiIcon = false,
                            onClick = { viewModel.resetToFreeCrop() },
                            testTag = "smart_crop_reset_free_chip"
                        )
                    }

                    // Row 2: Aspect Ratio Presets (Free, 1:1, 4:5, 16:9, 9:16)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .testTag("smart_crop_aspect_row"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AspectRatio,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                        CropAspectRatioPreset.entries.forEach { preset ->
                            val selected = uiState.selectedAspectPreset == preset
                            Surface(
                                onClick = { viewModel.selectAspectPreset(preset) },
                                shape = RoundedCornerShape(8.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f)
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                                    }
                                ),
                                modifier = Modifier
                                    .height(28.dp)
                                    .testTag("smart_crop_aspect_${preset.name.lowercase()}")
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 10.dp)
                                ) {
                                    Text(
                                        text = preset.label,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                        ),
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                        }
                    }

                    val cropSizeText = uiState.sourceBitmap?.let { bmp ->
                        val cw = (displayRect.width * bmp.width).toInt().coerceAtLeast(1)
                        val ch = (displayRect.height * bmp.height).toInt().coerceAtLeast(1)
                        "${cw} × ${ch} px"
                    }.orEmpty()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = uiState.fallbackNote
                                ?: "Drag corners or edges to fine-tune",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (cropSizeText.isNotEmpty()) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = cropSizeText,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { viewModel.saveCroppedCopy() },
                            enabled = !uiState.isLoading && !uiState.isExporting && uiState.sourceBitmap != null,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1.15f)
                                .height(48.dp)
                                .testTag("smart_crop_save_button")
                        ) {
                            if (uiState.isExporting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.SaveAlt,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Save Copy",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1
                            )
                        }

                        if (!uiState.isLockedItem) {
                            OutlinedButton(
                                onClick = {
                                    viewModel.requestOverwriteOriginal(
                                        onNeedsWriteConsent = { intentSender ->
                                            overwriteConsentLauncher.launch(
                                                IntentSenderRequest.Builder(intentSender).build()
                                            )
                                        },
                                        onOverwritten = { onNavigateBack() }
                                    )
                                },
                                enabled = !uiState.isLoading && !uiState.isExporting && uiState.sourceBitmap != null,
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .weight(0.95f)
                                    .height(48.dp)
                                    .testTag("smart_crop_overwrite_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Save,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Overwrite",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 178.dp, start = 16.dp, end = 16.dp)
        )
    }
}

private fun resizeWithLockedAspect(
    initial: CropRect,
    handle: CropDragHandle,
    nx: Float,
    ny: Float,
    targetAspect: Float,
    imageAspect: Float,
    minGap: Float
): CropRect {
    val normRatio = (targetAspect / imageAspect.coerceAtLeast(0.05f)).coerceIn(0.05f, 20f)
    val anchorX = when (handle) {
        CropDragHandle.TOP_LEFT, CropDragHandle.BOTTOM_LEFT, CropDragHandle.LEFT_EDGE -> initial.right
        CropDragHandle.TOP_RIGHT, CropDragHandle.BOTTOM_RIGHT, CropDragHandle.RIGHT_EDGE -> initial.left
        else -> initial.centerX
    }
    val anchorY = when (handle) {
        CropDragHandle.TOP_LEFT, CropDragHandle.TOP_RIGHT, CropDragHandle.TOP_EDGE -> initial.bottom
        CropDragHandle.BOTTOM_LEFT, CropDragHandle.BOTTOM_RIGHT, CropDragHandle.BOTTOM_EDGE -> initial.top
        else -> initial.centerY
    }

    val rawW = when (handle) {
        CropDragHandle.TOP_LEFT, CropDragHandle.BOTTOM_LEFT, CropDragHandle.LEFT_EDGE -> (anchorX - nx).coerceAtLeast(minGap)
        CropDragHandle.TOP_RIGHT, CropDragHandle.BOTTOM_RIGHT, CropDragHandle.RIGHT_EDGE -> (nx - anchorX).coerceAtLeast(minGap)
        CropDragHandle.TOP_EDGE -> ((anchorY - ny).coerceAtLeast(minGap)) * normRatio
        CropDragHandle.BOTTOM_EDGE -> ((ny - anchorY).coerceAtLeast(minGap)) * normRatio
        else -> initial.width
    }

    val maxAvailW = when (handle) {
        CropDragHandle.TOP_LEFT, CropDragHandle.BOTTOM_LEFT, CropDragHandle.LEFT_EDGE -> anchorX
        CropDragHandle.TOP_RIGHT, CropDragHandle.BOTTOM_RIGHT, CropDragHandle.RIGHT_EDGE -> 1f - anchorX
        else -> 1f
    }.coerceAtLeast(minGap)

    val maxAvailH = when (handle) {
        CropDragHandle.TOP_LEFT, CropDragHandle.TOP_RIGHT, CropDragHandle.TOP_EDGE -> anchorY
        CropDragHandle.BOTTOM_LEFT, CropDragHandle.BOTTOM_RIGHT, CropDragHandle.BOTTOM_EDGE -> 1f - anchorY
        else -> 1f
    }.coerceAtLeast(minGap)

    var w = rawW.coerceIn(minGap, maxAvailW)
    var h = w / normRatio
    if (h > maxAvailH) {
        h = maxAvailH
        w = (h * normRatio).coerceIn(minGap, maxAvailW)
    }
    if (h < minGap) {
        h = minGap.coerceAtMost(maxAvailH)
        w = (h * normRatio).coerceIn(minGap.coerceAtMost(maxAvailW), maxAvailW)
    }

    val newLeft = when (handle) {
        CropDragHandle.TOP_LEFT, CropDragHandle.BOTTOM_LEFT, CropDragHandle.LEFT_EDGE -> (anchorX - w).coerceAtLeast(0f)
        CropDragHandle.TOP_RIGHT, CropDragHandle.BOTTOM_RIGHT, CropDragHandle.RIGHT_EDGE -> anchorX
        else -> (anchorX - w * 0.5f).coerceIn(0f, (1f - w).coerceAtLeast(0f))
    }
    val newTop = when (handle) {
        CropDragHandle.TOP_LEFT, CropDragHandle.TOP_RIGHT, CropDragHandle.TOP_EDGE -> (anchorY - h).coerceAtLeast(0f)
        CropDragHandle.BOTTOM_LEFT, CropDragHandle.BOTTOM_RIGHT, CropDragHandle.BOTTOM_EDGE -> anchorY
        else -> (anchorY - h * 0.5f).coerceIn(0f, (1f - h).coerceAtLeast(0f))
    }

    return CropRect(
        left = newLeft,
        top = newTop,
        right = (newLeft + w).coerceAtMost(1f),
        bottom = (newTop + h).coerceAtMost(1f)
    )
}

@Composable
private fun CropOptionChip(
    label: String,
    selected: Boolean,
    isAiIcon: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = Modifier
            .height(36.dp)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = if (isAiIcon) Icons.Rounded.AutoAwesome else Icons.Rounded.CropFree,
                contentDescription = null,
                tint = if (selected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1
            )
        }
    }
}

private fun hitTestCropHandle(
    pos: Offset,
    cLeft: Float,
    cTop: Float,
    cRight: Float,
    cBottom: Float,
    cornerHitPx: Float,
    edgeHitPx: Float
): CropDragHandle? {
    val corners = listOf(
        CropDragHandle.TOP_LEFT to Offset(cLeft, cTop),
        CropDragHandle.TOP_RIGHT to Offset(cRight, cTop),
        CropDragHandle.BOTTOM_LEFT to Offset(cLeft, cBottom),
        CropDragHandle.BOTTOM_RIGHT to Offset(cRight, cBottom)
    )
    val nearestCorner = corners.minByOrNull { (_, pt) -> hypot(pos.x - pt.x, pos.y - pt.y) }
    if (nearestCorner != null && hypot(pos.x - nearestCorner.second.x, pos.y - nearestCorner.second.y) <= cornerHitPx) {
        return nearestCorner.first
    }

    val withinX = pos.x in (cLeft - edgeHitPx)..(cRight + edgeHitPx)
    val withinY = pos.y in (cTop - edgeHitPx)..(cBottom + edgeHitPx)
    val edgeDistances = buildList {
        if (withinX) {
            add(CropDragHandle.TOP_EDGE to abs(pos.y - cTop))
            add(CropDragHandle.BOTTOM_EDGE to abs(pos.y - cBottom))
        }
        if (withinY) {
            add(CropDragHandle.LEFT_EDGE to abs(pos.x - cLeft))
            add(CropDragHandle.RIGHT_EDGE to abs(pos.x - cRight))
        }
    }
    val nearestEdge = edgeDistances.minByOrNull { it.second }
    if (nearestEdge != null && nearestEdge.second <= edgeHitPx) {
        return nearestEdge.first
    }

    if (pos.x in cLeft..cRight && pos.y in cTop..cBottom) {
        return CropDragHandle.MOVE_BOX
    }

    return null
}