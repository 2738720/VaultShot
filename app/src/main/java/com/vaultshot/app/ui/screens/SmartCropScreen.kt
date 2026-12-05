package com.vaultshot.app.ui.screens

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Gesture
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vaultshot.app.domain.crop.CropRect
import com.vaultshot.app.domain.crop.SmartCropMode
import com.vaultshot.app.ui.viewmodel.SmartCropViewModel
import kotlin.math.hypot
import kotlin.math.min
import kotlinx.coroutines.delay

private enum class CornerHandle {
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT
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

    // Manual handle drag override for zero-latency corner tweaking
    var activeHandle by remember { mutableStateOf<CornerHandle?>(null) }
    var draggingRect by remember { mutableStateOf<CropRect?>(null) }

    // Freehand Circle-to-Crop stroke points in normalized [0..1] image space
    var activeStrokePoints by remember { mutableStateOf<List<Pair<Float, Float>>>(emptyList()) }
    var fadingStrokePoints by remember { mutableStateOf<List<Pair<Float, Float>>>(emptyList()) }
    var showFadingStroke by remember { mutableStateOf(false) }

    val strokeFadeAlpha by animateFloatAsState(
        targetValue = if (showFadingStroke) 0f else 1f,
        animationSpec = tween(durationMillis = 360),
        label = "lasso_fade"
    )

    LaunchedEffect(showFadingStroke) {
        if (showFadingStroke) {
            delay(380)
            fadingStrokePoints = emptyList()
            showFadingStroke = false
        }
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

    val displayRect = if (draggingRect != null) {
        draggingRect!!
    } else {
        CropRect(animLeft, animTop, animRight, animBottom)
    }

    val latestCropRect by rememberUpdatedState(uiState.cropRect)
    val latestMode by rememberUpdatedState(uiState.mode)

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
            // Top bar with mode segmented toggle and Reset
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Crop,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "AI Smart Crop",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        Surface(
                            onClick = { viewModel.resetCrop() },
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .padding(end = 6.dp)
                                .testTag("smart_crop_reset_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Reset crop",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "Reset",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    // Segmented Toggle: [ Auto | Circle ] + Detection Badge
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        ModeSegmentedToggle(
                            mode = uiState.mode,
                            onSelectMode = { viewModel.setMode(it) }
                        )

                        Spacer(modifier = Modifier.width(8.dp))

                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                            modifier = Modifier.testTag("smart_crop_detection_badge")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                if (uiState.isLoading || uiState.isSnapping) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
                                        strokeWidth = 1.8.dp,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (uiState.mode == SmartCropMode.AUTO) {
                                            Icons.Rounded.AutoAwesome
                                        } else {
                                            Icons.Rounded.Gesture
                                        },
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                                Text(
                                    text = uiState.badgeLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            // Interactive image + crop / lasso overlay
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 14.dp),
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
                                text = "Analyzing subjects, text & layout…",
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

                        val handleHitRadiusPx = with(density) { 34.dp.toPx() }
                        val primaryColor = MaterialTheme.colorScheme.primary
                        val glowColor = MaterialTheme.colorScheme.tertiary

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

                                        val corners = listOf(
                                            CornerHandle.TOP_LEFT to Offset(cLeft, cTop),
                                            CornerHandle.TOP_RIGHT to Offset(cRight, cTop),
                                            CornerHandle.BOTTOM_LEFT to Offset(cLeft, cBottom),
                                            CornerHandle.BOTTOM_RIGHT to Offset(cRight, cBottom)
                                        )
                                        val nearest = corners.minByOrNull { (_, pt) ->
                                            hypot(startPos.x - pt.x, startPos.y - pt.y)
                                        }
                                        val hitHandle = nearest?.takeIf { (_, pt) ->
                                            hypot(startPos.x - pt.x, startPos.y - pt.y) <= handleHitRadiusPx
                                        }?.first

                                        if (hitHandle != null) {
                                            // Dragging one of the 4 corner handles (works in BOTH Auto and Circle modes)
                                            activeHandle = hitHandle
                                            var working = currentRect
                                            draggingRect = working
                                            down.consume()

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
                                                val minGap = 0.08f
                                                working = when (hitHandle) {
                                                    CornerHandle.TOP_LEFT -> working.copy(
                                                        left = nx.coerceIn(0f, working.right - minGap),
                                                        top = ny.coerceIn(0f, working.bottom - minGap)
                                                    )
                                                    CornerHandle.TOP_RIGHT -> working.copy(
                                                        right = nx.coerceIn(working.left + minGap, 1f),
                                                        top = ny.coerceIn(0f, working.bottom - minGap)
                                                    )
                                                    CornerHandle.BOTTOM_LEFT -> working.copy(
                                                        left = nx.coerceIn(0f, working.right - minGap),
                                                        bottom = ny.coerceIn(working.top + minGap, 1f)
                                                    )
                                                    CornerHandle.BOTTOM_RIGHT -> working.copy(
                                                        right = nx.coerceIn(working.left + minGap, 1f),
                                                        bottom = ny.coerceIn(working.top + minGap, 1f)
                                                    )
                                                }
                                                draggingRect = working
                                                change.consume()
                                            }

                                            viewModel.updateCropRectManually(working)
                                            draggingRect = null
                                            activeHandle = null
                                        } else if (latestMode == SmartCropMode.CIRCLE) {
                                            // Freehand Circle-to-Crop lasso gesture
                                            val points = mutableListOf(toNormX(startPos.x) to toNormY(startPos.y))
                                            activeStrokePoints = points.toList()
                                            fadingStrokePoints = emptyList()
                                            showFadingStroke = false
                                            down.consume()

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
                                                val last = points.last()
                                                if (hypot(nx - last.first, ny - last.second) >= 0.006f) {
                                                    points.add(nx to ny)
                                                    activeStrokePoints = points.toList()
                                                }
                                                change.consume()
                                            }

                                            val finishedPoints = points.toList()
                                            activeStrokePoints = emptyList()
                                            if (finishedPoints.size >= 4) {
                                                fadingStrokePoints = finishedPoints
                                                showFadingStroke = true
                                                viewModel.onLassoCompleted(finishedPoints)
                                            }
                                        }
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

                                // Dimmed scrim outside the active crop rectangle (within image bounds)
                                val scrimColor = Color.Black.copy(alpha = 0.62f)
                                val imgRight = imgLeft + imgWidth
                                val imgBottom = imgTop + imgHeight

                                // Top scrim
                                if (cropT > imgTop) {
                                    drawRect(
                                        color = scrimColor,
                                        topLeft = Offset(imgLeft, imgTop),
                                        size = Size(imgWidth, (cropT - imgTop).coerceAtLeast(0f))
                                    )
                                }
                                // Bottom scrim
                                if (cropB < imgBottom) {
                                    drawRect(
                                        color = scrimColor,
                                        topLeft = Offset(imgLeft, cropB),
                                        size = Size(imgWidth, (imgBottom - cropB).coerceAtLeast(0f))
                                    )
                                }
                                // Left scrim
                                if (cropL > imgLeft) {
                                    drawRect(
                                        color = scrimColor,
                                        topLeft = Offset(imgLeft, cropT),
                                        size = Size((cropL - imgLeft).coerceAtLeast(0f), cropH)
                                    )
                                }
                                // Right scrim
                                if (cropR < imgRight) {
                                    drawRect(
                                        color = scrimColor,
                                        topLeft = Offset(cropR, cropT),
                                        size = Size((imgRight - cropR).coerceAtLeast(0f), cropH)
                                    )
                                }

                                // Rule-of-thirds subtle grid lines inside crop box
                                val gridAlpha = if (activeHandle != null) 0.42f else 0.18f
                                val gridColor = Color.White.copy(alpha = gridAlpha)
                                for (i in 1..2) {
                                    val vx = cropL + cropW * (i / 3f)
                                    val hy = cropT + cropH * (i / 3f)
                                    drawLine(gridColor, Offset(vx, cropT), Offset(vx, cropB), strokeWidth = 1.dp.toPx())
                                    drawLine(gridColor, Offset(cropL, hy), Offset(cropR, hy), strokeWidth = 1.dp.toPx())
                                }

                                // Crisp outer crop border
                                drawRect(
                                    color = Color.White.copy(alpha = 0.95f),
                                    topLeft = Offset(cropL, cropT),
                                    size = Size(cropW, cropH),
                                    style = Stroke(width = 2.dp.toPx())
                                )

                                // Bold corner L-handles for effortless manual fine-tuning
                                val armLen = min(22.dp.toPx(), min(cropW, cropH) * 0.28f)
                                val handleStroke = 4.dp.toPx()
                                val cornerColor = primaryColor

                                fun drawCornerBracket(x: Float, y: Float, dx: Float, dy: Float, active: Boolean) {
                                    val color = if (active) Color.White else cornerColor
                                    drawLine(
                                        color = color,
                                        start = Offset(x, y),
                                        end = Offset(x + dx * armLen, y),
                                        strokeWidth = handleStroke,
                                        cap = StrokeCap.Round
                                    )
                                    drawLine(
                                        color = color,
                                        start = Offset(x, y),
                                        end = Offset(x, y + dy * armLen),
                                        strokeWidth = handleStroke,
                                        cap = StrokeCap.Round
                                    )
                                    drawCircle(
                                        color = color.copy(alpha = if (active) 0.35f else 0.2f),
                                        radius = if (active) 14.dp.toPx() else 9.dp.toPx(),
                                        center = Offset(x, y)
                                    )
                                }

                                drawCornerBracket(cropL, cropT, 1f, 1f, activeHandle == CornerHandle.TOP_LEFT)
                                drawCornerBracket(cropR, cropT, -1f, 1f, activeHandle == CornerHandle.TOP_RIGHT)
                                drawCornerBracket(cropL, cropB, 1f, -1f, activeHandle == CornerHandle.BOTTOM_LEFT)
                                drawCornerBracket(cropR, cropB, -1f, -1f, activeHandle == CornerHandle.BOTTOM_RIGHT)

                                // Glowing freehand Circle-to-Crop stroke (active or smoothly fading after lift)
                                val strokePoints = if (activeStrokePoints.size >= 2) {
                                    activeStrokePoints
                                } else if (fadingStrokePoints.size >= 2) {
                                    fadingStrokePoints
                                } else {
                                    emptyList()
                                }
                                val strokeAlpha = if (activeStrokePoints.size >= 2) 1f else strokeFadeAlpha

                                if (strokePoints.size >= 2 && strokeAlpha > 0.02f) {
                                    val path = Path()
                                    val first = strokePoints.first()
                                    path.moveTo(imgLeft + first.first * imgWidth, imgTop + first.second * imgHeight)
                                    for (i in 1 until strokePoints.size) {
                                        val prev = strokePoints[i - 1]
                                        val curr = strokePoints[i]
                                        val px = imgLeft + prev.first * imgWidth
                                        val py = imgTop + prev.second * imgHeight
                                        val cx = imgLeft + curr.first * imgWidth
                                        val cy = imgTop + curr.second * imgHeight
                                        path.quadraticTo(px, py, (px + cx) * 0.5f, (py + cy) * 0.5f)
                                    }
                                    val last = strokePoints.last()
                                    path.lineTo(imgLeft + last.first * imgWidth, imgTop + last.second * imgHeight)

                                    // Multi-layered glowing lasso stroke
                                    drawPath(
                                        path = path,
                                        color = primaryColor.copy(alpha = 0.22f * strokeAlpha),
                                        style = Stroke(
                                            width = 20.dp.toPx(),
                                            cap = StrokeCap.Round,
                                            join = StrokeJoin.Round
                                        )
                                    )
                                    drawPath(
                                        path = path,
                                        color = glowColor.copy(alpha = 0.45f * strokeAlpha),
                                        style = Stroke(
                                            width = 10.dp.toPx(),
                                            cap = StrokeCap.Round,
                                            join = StrokeJoin.Round
                                        )
                                    )
                                    drawPath(
                                        path = path,
                                        color = Color.White.copy(alpha = 0.95f * strokeAlpha),
                                        style = Stroke(
                                            width = 3.5.dp.toPx(),
                                            cap = StrokeCap.Round,
                                            join = StrokeJoin.Round
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Hint + Bottom Action Bar (Copy Cropped / Share / Save Copy)
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val cropSizeText = uiState.sourceBitmap?.let { bmp ->
                        val cw = ((displayRect.width) * bmp.width).toInt().coerceAtLeast(1)
                        val ch = ((displayRect.height) * bmp.height).toInt().coerceAtLeast(1)
                        "${cw} × ${ch} px"
                    }.orEmpty()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (uiState.mode == SmartCropMode.CIRCLE) {
                                "Draw a rough circle anywhere, or drag corners to refine"
                            } else {
                                "Drag any corner handle to fine-tune the auto crop"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { viewModel.copyCropped() },
                            enabled = !uiState.isLoading && !uiState.isExporting && uiState.sourceBitmap != null,
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1.15f)
                                .height(48.dp)
                                .testTag("smart_crop_copy_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Copy Cropped",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1
                            )
                        }

                        Button(
                            onClick = {
                                viewModel.shareCropped(onUriReady = ::launchShareSheet)
                            },
                            enabled = !uiState.isLoading && !uiState.isExporting && uiState.sourceBitmap != null,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(0.85f)
                                .height(48.dp)
                                .testTag("smart_crop_share_button")
                        ) {
                            if (uiState.isExporting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Share",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1
                            )
                        }

                        OutlinedButton(
                            onClick = { viewModel.saveCroppedCopy() },
                            enabled = !uiState.isLoading && !uiState.isExporting && uiState.sourceBitmap != null,
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("smart_crop_save_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SaveAlt,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Save Copy",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1
                            )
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
                .padding(bottom = 106.dp, start = 16.dp, end = 16.dp)
        )
    }
}

@Composable
private fun ModeSegmentedToggle(
    mode: SmartCropMode,
    onSelectMode: (SmartCropMode) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SegmentPill(
                label = "Auto",
                icon = Icons.Rounded.AutoAwesome,
                selected = mode == SmartCropMode.AUTO,
                onClick = { onSelectMode(SmartCropMode.AUTO) },
                testTag = "smart_crop_mode_auto"
            )
            SegmentPill(
                label = "Circle",
                icon = Icons.Rounded.Gesture,
                selected = mode == SmartCropMode.CIRCLE,
                onClick = { onSelectMode(SmartCropMode.CIRCLE) },
                testTag = "smart_crop_mode_circle"
            )
        }
    }
}

@Composable
private fun SegmentPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        modifier = Modifier.testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
