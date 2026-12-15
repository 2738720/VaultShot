package com.vaultshot.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vaultshot.app.domain.studio.CropAspectPreset
import com.vaultshot.app.domain.studio.GeometryState
import com.vaultshot.app.domain.studio.MarkupStroke
import com.vaultshot.app.domain.studio.MarkupToolMode
import com.vaultshot.app.domain.studio.NormPoint
import com.vaultshot.app.domain.studio.PendingRetouchStroke
import com.vaultshot.app.domain.studio.RetouchToolMode
import com.vaultshot.app.domain.studio.StudioToolTab
import com.vaultshot.app.domain.studio.TextOverlayLayer
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private enum class CropDragTarget {
    NONE, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT, MOVE
}

private const val MIN_ZOOM = 1f
private const val MAX_ZOOM = 6f

@Composable
fun StudioCanvasView(
    bitmap: Bitmap?,
    originalBitmap: Bitmap?,
    isComparingOriginal: Boolean,
    showTransparencyGrid: Boolean,
    activeTab: StudioToolTab,
    geometry: GeometryState,
    selectedRetouchTool: RetouchToolMode,
    retouchBrushWidthNorm: Float,
    pendingRetouchStrokes: List<PendingRetouchStroke> = emptyList(),
    isAdjustingRetouchBrush: Boolean = false,
    selectedMarkupTool: MarkupToolMode,
    selectedMarkupColorArgb: Int,
    markupBrushWidthNorm: Float,
    markupStrokes: List<MarkupStroke>,
    renderedPixelMarkupStrokeIds: Set<Long>,
    textLayers: List<TextOverlayLayer>,
    selectedTextLayerId: Long?,
    isProcessing: Boolean,
    processingLabel: String,
    onUpdateCrop: (Float, Float, Float, Float, Boolean) -> Unit,
    onApplyRetouchHealStroke: (List<NormPoint>) -> Unit,
    onAddMarkupStroke: (List<NormPoint>) -> Unit,
    onSelectTextLayer: (Long?) -> Unit,
    onEditTextLayer: (TextOverlayLayer) -> Unit,
    onDeleteTextLayer: (Long) -> Unit,
    onTransformTextLayer: (Long, Float, Float, Float, Float, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeBitmap = if (isComparingOriginal) originalBitmap ?: bitmap else bitmap
    val density = LocalDensity.current

    val liveDrawPoints = remember { mutableStateListOf<NormPoint>() }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    val currentTab by rememberUpdatedState(activeTab)
    val currentRetouchTool by rememberUpdatedState(selectedRetouchTool)
    val currentMarkupTool by rememberUpdatedState(selectedMarkupTool)
    val currentComparing by rememberUpdatedState(isComparingOriginal)
    val currentOnApplyRetouchHeal by rememberUpdatedState(onApplyRetouchHealStroke)
    val currentOnAddMarkup by rememberUpdatedState(onAddMarkupStroke)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .clipToBounds(),
        contentAlignment = Alignment.Center
    ) {
        if (activeBitmap == null || activeBitmap.isRecycled) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            return@BoxWithConstraints
        }

        val containerW = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val containerH = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val bmpAspect = activeBitmap.width.toFloat() / activeBitmap.height.coerceAtLeast(1).toFloat()
        val boxAspect = containerW / containerH

        val imgW: Float
        val imgH: Float
        if (bmpAspect > boxAspect) {
            imgW = containerW
            imgH = containerW / bmpAspect
        } else {
            imgH = containerH
            imgW = containerH * bmpAspect
        }
        val minImgDim = min(imgW, imgH).coerceAtLeast(1f)
        val imgWidthDp = with(density) { imgW.toDp() }
        val imgHeightDp = with(density) { imgH.toDp() }

        val latestContainerW by rememberUpdatedState(containerW)
        val latestContainerH by rememberUpdatedState(containerH)
        val latestImgW by rememberUpdatedState(imgW)
        val latestImgH by rememberUpdatedState(imgH)

        fun clampPan(offset: Offset, scale: Float, cw: Float, ch: Float, iw: Float, ih: Float): Offset {
            if (scale <= 1.005f) return Offset.Zero
            val maxX = max(0f, (iw * scale - cw) * 0.5f + cw * 0.35f)
            val maxY = max(0f, (ih * scale - ch) * 0.5f + ch * 0.35f)
            return Offset(
                x = offset.x.coerceIn(-maxX, maxX),
                y = offset.y.coerceIn(-maxY, maxY)
            )
        }

        fun viewportToNorm(pos: Offset): NormPoint {
            val cw = latestContainerW
            val ch = latestContainerH
            val iw = latestImgW.coerceAtLeast(1f)
            val ih = latestImgH.coerceAtLeast(1f)
            val u = 0.5f + (pos.x - cw * 0.5f - panOffset.x) / (iw * zoomScale)
            val v = 0.5f + (pos.y - ch * 0.5f - panOffset.y) / (ih * zoomScale)
            return NormPoint(u.coerceIn(0f, 1f), v.coerceIn(0f, 1f))
        }

        fun isInsideImageViewport(pos: Offset): Boolean {
            val cw = latestContainerW
            val ch = latestContainerH
            val iw = latestImgW.coerceAtLeast(1f)
            val ih = latestImgH.coerceAtLeast(1f)
            val u = 0.5f + (pos.x - cw * 0.5f - panOffset.x) / (iw * zoomScale)
            val v = 0.5f + (pos.y - ch * 0.5f - panOffset.y) / (ih * zoomScale)
            return u in -0.06f..1.06f && v in -0.06f..1.06f
        }

        // Unified viewport gesture layer:
        // - Two-finger pinch-to-zoom (1x..6x) & two-finger pan work across ALL tabs.
        // - Single-finger drag draws in Markup mode using the exact inverse zoom/pan matrix,
        //   and automatically cancels any draft if a second finger lands for zoom/pan.
        // - Single-finger drag pans smoothly when zoomed in during non-drawing tabs.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        val tab = currentTab
                        val comparing = currentComparing
                        val isMarkupDraw = !comparing &&
                            tab == StudioToolTab.MARKUP &&
                            currentMarkupTool != MarkupToolMode.TEXT
                        val isRetouchHealDraw = !comparing &&
                            tab == StudioToolTab.RETOUCH &&
                            (currentRetouchTool == RetouchToolMode.SPOT_HEAL ||
                                currentRetouchTool == RetouchToolMode.OBJECT_REMOVE)
                        val isSingleFingerDrawMode = isMarkupDraw || isRetouchHealDraw

                        var isMultiTouch = false
                        var startedStroke = false

                        if (isSingleFingerDrawMode && isInsideImageViewport(firstDown.position)) {
                            liveDrawPoints.clear()
                            liveDrawPoints.add(viewportToNorm(firstDown.position))
                            startedStroke = true
                        }

                        do {
                            val event = awaitPointerEvent()
                            val pressedChanges = event.changes.filter { it.pressed }
                            val pressedCount = pressedChanges.size

                            if (pressedCount >= 2) {
                                // Transition cleanly into two-finger zoom & pan; discard any accidental draft
                                if (!isMultiTouch) {
                                    isMultiTouch = true
                                    if (startedStroke) {
                                        liveDrawPoints.clear()
                                        startedStroke = false
                                    }
                                }
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val centroid = event.calculateCentroid(useCurrent = true)

                                val oldScale = zoomScale
                                val newScale = (oldScale * zoomChange).coerceIn(MIN_ZOOM, MAX_ZOOM)
                                val scaleRatio = if (oldScale > 0f) newScale / oldScale else 1f

                                val nextPan = if (centroid != Offset.Unspecified) {
                                    val focus = centroid - Offset(latestContainerW * 0.5f, latestContainerH * 0.5f)
                                    (panOffset - focus) * scaleRatio + focus + panChange
                                } else {
                                    panOffset * scaleRatio + panChange
                                }

                                zoomScale = newScale
                                panOffset = clampPan(
                                    nextPan,
                                    newScale,
                                    latestContainerW,
                                    latestContainerH,
                                    latestImgW,
                                    latestImgH
                                )
                                event.changes.forEach { if (it.pressed) it.consume() }
                            } else if (pressedCount == 1 && !isMultiTouch) {
                                val change = pressedChanges.first()
                                if (startedStroke) {
                                    change.consume()
                                    val pt = viewportToNorm(change.position)
                                    val isShape = isMarkupDraw && (
                                        currentMarkupTool == MarkupToolMode.ARROW ||
                                            currentMarkupTool == MarkupToolMode.RECTANGLE ||
                                            currentMarkupTool == MarkupToolMode.CIRCLE
                                        )
                                    if (isShape && liveDrawPoints.size >= 2) {
                                        liveDrawPoints[liveDrawPoints.lastIndex] = pt
                                    } else {
                                        val prev = liveDrawPoints.lastOrNull()
                                        if (prev == null || hypot(pt.x - prev.x, pt.y - prev.y) > 0.002f) {
                                            liveDrawPoints.add(pt)
                                        }
                                    }
                                } else if (!isSingleFingerDrawMode && zoomScale > 1.01f) {
                                    // Pan with one finger when zoomed in on Tune/Filters/Cutout/etc.
                                    val panDelta = event.calculatePan()
                                    if (panDelta != Offset.Zero && !change.isConsumed) {
                                        panOffset = clampPan(
                                            panOffset + panDelta,
                                            zoomScale,
                                            latestContainerW,
                                            latestContainerH,
                                            latestImgW,
                                            latestImgH
                                        )
                                        change.consume()
                                    }
                                }
                            }
                        } while (event.changes.any { it.pressed })

                        // Finger lifted: commit stroke immediately if it was a single-finger draw gesture
                        if (!isMultiTouch && startedStroke && liveDrawPoints.isNotEmpty()) {
                            val committed = liveDrawPoints.toList()
                            if (isMarkupDraw) {
                                currentOnAddMarkup(committed)
                            } else if (isRetouchHealDraw) {
                                currentOnApplyRetouchHeal(committed)
                            }
                            liveDrawPoints.clear()
                        } else {
                            liveDrawPoints.clear()
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            // Zoomed & Panned Image + Overlays Stage
            Box(
                modifier = Modifier
                    .size(width = imgWidthDp, height = imgHeightDp)
                    .graphicsLayer {
                        scaleX = zoomScale
                        scaleY = zoomScale
                        translationX = panOffset.x
                        translationY = panOffset.y
                    }
            ) {
                // 1. Transparency checkerboard background when Cutout PNG mode is active
                if (showTransparencyGrid && !isComparingOriginal) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val cell = 14.dp.toPx()
                        val cols = (size.width / cell).toInt() + 1
                        val rows = (size.height / cell).toInt() + 1
                        for (r in 0 until rows) {
                            for (c in 0 until cols) {
                                drawRect(
                                    color = if ((r + c) % 2 == 0) Color(0xFF1F2937) else Color(0xFF111827),
                                    topLeft = Offset(c * cell, r * cell),
                                    size = Size(cell, cell)
                                )
                            }
                        }
                    }
                }

                // 2. Rendered ImageBitmap
                val imageBitmap = remember(activeBitmap) { activeBitmap.asImageBitmap() }
                Image(
                    bitmap = imageBitmap,
                    contentDescription = "Photo preview",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )

                // 3. Vector Markup Strokes + Pending Pixel-Effect Strokes + Live In-Progress Stroke
                val showMarkupLayer = !isComparingOriginal && activeTab != StudioToolTab.GEOMETRY
                if (showMarkupLayer) {
                    val isLiveMarkupStroke = activeTab == StudioToolTab.MARKUP &&
                        selectedMarkupTool != MarkupToolMode.TEXT &&
                        liveDrawPoints.isNotEmpty()

                    Canvas(modifier = Modifier.fillMaxSize()) {
                        markupStrokes.forEach { stroke ->
                            val isPixelBrush = stroke.mode == MarkupToolMode.BLUR_BRUSH ||
                                stroke.mode == MarkupToolMode.PIXELATE_BRUSH
                            if (!isPixelBrush || stroke.id !in renderedPixelMarkupStrokeIds) {
                                drawMarkupStrokeOnCanvas(
                                    mode = stroke.mode,
                                    points = stroke.points,
                                    colorArgb = stroke.colorArgb,
                                    strokeWidthNorm = stroke.strokeWidthNorm
                                )
                            }
                        }

                        if (isLiveMarkupStroke) {
                            drawMarkupStrokeOnCanvas(
                                mode = selectedMarkupTool,
                                points = liveDrawPoints,
                                colorArgb = selectedMarkupColorArgb,
                                strokeWidthNorm = markupBrushWidthNorm
                            )
                        }
                    }
                }

                // 3b. High-contrast Retouch mask overlay (pending batch marks, active stroke, dual-ring reticle & live size preview)
                val isRetouchBrushTab = !isComparingOriginal &&
                    activeTab == StudioToolTab.RETOUCH &&
                    (selectedRetouchTool == RetouchToolMode.SPOT_HEAL ||
                        selectedRetouchTool == RetouchToolMode.OBJECT_REMOVE)
                val showRetouchOverlay = isRetouchBrushTab && (
                    pendingRetouchStrokes.isNotEmpty() ||
                        liveDrawPoints.isNotEmpty() ||
                        isAdjustingRetouchBrush
                    )
                if (showRetouchOverlay) {
                    val isObjectMode = selectedRetouchTool == RetouchToolMode.OBJECT_REMOVE
                    // Vivid rose-magenta for Blemish Heal (pops on all skin tones), electric violet for Object Erase
                    val maskFillColor = if (isObjectMode) Color(0x78A855F7) else Color(0x78FF2D95)
                    val maskOutlineColor = if (isObjectMode) Color(0xFFE9D5FF) else Color(0xFFFFB3D9)
                    val maskFillArgb = if (isObjectMode) 0x78A855F7.toInt() else 0x78FF2D95.toInt()
                    val maskRimArgb = if (isObjectMode) 0xDDD8B4FE.toInt() else 0xDDFF7AC6.toInt()

                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val minSide = min(size.width, size.height).coerceAtLeast(1f)
                        val invZoom = 1f / zoomScale.coerceAtLeast(1f)
                        val thinRingPx = 1.5.dp.toPx() * invZoom
                        val shadowRingPx = 3.0.dp.toPx() * invZoom
                        val dotPx = 1.8.dp.toPx() * invZoom

                        fun drawMaskStroke(points: List<NormPoint>, widthNorm: Float) {
                            if (points.isEmpty()) return
                            val rPx = (widthNorm * minSide * 0.5f).coerceAtLeast(2.5f)
                            if (points.size == 1) {
                                val c = Offset(points[0].x * size.width, points[0].y * size.height)
                                drawCircle(color = maskFillColor, radius = rPx, center = c)
                                drawCircle(
                                    color = maskOutlineColor,
                                    radius = rPx,
                                    center = c,
                                    style = Stroke(width = thinRingPx)
                                )
                            } else {
                                // Outer crisp halo + vibrant inner mask fill so marked area is unmistakable
                                drawMarkupStrokeOnCanvas(
                                    mode = MarkupToolMode.PEN,
                                    points = points,
                                    colorArgb = maskRimArgb,
                                    strokeWidthNorm = widthNorm + (2.5f * invZoom / minSide)
                                )
                                drawMarkupStrokeOnCanvas(
                                    mode = MarkupToolMode.PEN,
                                    points = points,
                                    colorArgb = maskFillArgb,
                                    strokeWidthNorm = widthNorm
                                )
                            }
                        }

                        // 1) All previously marked pending batch strokes
                        pendingRetouchStrokes.forEach { stroke ->
                            drawMaskStroke(stroke.points, stroke.brushWidthNorm)
                        }

                        // 2) Active stroke + high-contrast dual-ring reticle at fingertip
                        if (liveDrawPoints.isNotEmpty()) {
                            drawMaskStroke(liveDrawPoints, retouchBrushWidthNorm)
                            val radiusPx = (retouchBrushWidthNorm * minSide * 0.5f).coerceAtLeast(2.5f)
                            val tip = liveDrawPoints.last()
                            val center = Offset(tip.x * size.width, tip.y * size.height)
                            drawCircle(
                                color = Color.Black.copy(alpha = 0.65f),
                                radius = radiusPx,
                                center = center,
                                style = Stroke(width = shadowRingPx)
                            )
                            drawCircle(
                                color = Color.White,
                                radius = radiusPx,
                                center = center,
                                style = Stroke(width = thinRingPx)
                            )
                            drawCircle(
                                color = Color.White,
                                radius = dotPx,
                                center = center
                            )
                        }

                        // 3) Live true-to-scale center preview ring while dragging the brush size slider
                        if (isAdjustingRetouchBrush && liveDrawPoints.isEmpty()) {
                            val radiusPx = (retouchBrushWidthNorm * minSide * 0.5f).coerceAtLeast(2.5f)
                            val center = Offset(size.width * 0.5f, size.height * 0.5f)
                            drawCircle(
                                color = maskFillColor.copy(alpha = 0.40f),
                                radius = radiusPx,
                                center = center
                            )
                            drawCircle(
                                color = Color.Black.copy(alpha = 0.70f),
                                radius = radiusPx,
                                center = center,
                                style = Stroke(width = shadowRingPx)
                            )
                            drawCircle(
                                color = Color.White,
                                radius = radiusPx,
                                center = center,
                                style = Stroke(width = thinRingPx)
                            )
                            drawCircle(
                                color = Color.White,
                                radius = dotPx,
                                center = center
                            )
                        }
                    }
                }

                // 4. Interactive Crop overlay when Geometry tab is active
                if (!isComparingOriginal && activeTab == StudioToolTab.GEOMETRY) {
                    GeometryCropOverlay(
                        geometry = geometry,
                        imageAspect = bmpAspect,
                        zoomScale = zoomScale,
                        onUpdateCrop = onUpdateCrop,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // 5. Draggable / Pinch-to-Zoom Text Overlays when Markup tab is active
                if (!isComparingOriginal && activeTab == StudioToolTab.MARKUP && textLayers.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (selectedMarkupTool == MarkupToolMode.TEXT) {
                                    Modifier.pointerInput(Unit) {
                                        detectTapGestures { onSelectTextLayer(null) }
                                    }
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                        textLayers.forEach { layer ->
                            val isSelected = layer.id == selectedTextLayerId
                            val fontSp = ((minImgDim * 0.056f / density.density) * layer.scale).coerceIn(12f, 64f)
                            Box(
                                modifier = Modifier
                                    .offset {
                                        IntOffset(
                                            x = (layer.xNorm * imgW).roundToInt(),
                                            y = (layer.yNorm * imgH).roundToInt()
                                        )
                                    }
                                    .graphicsLayer {
                                        translationX = -size.width / 2f
                                        translationY = -size.height / 2f
                                        rotationZ = layer.rotationDeg
                                    }
                                    .pointerInput(layer.id, imgW, imgH) {
                                        awaitEachGesture {
                                            awaitFirstDown(requireUnconsumed = false)
                                            onSelectTextLayer(layer.id)
                                            var moved = false
                                            do {
                                                val event = awaitPointerEvent()
                                                val pan = event.calculatePan()
                                                val zoom = event.calculateZoom()
                                                val rot = event.calculateRotation()
                                                if (pan != Offset.Zero || abs(zoom - 1f) > 0.005f || abs(rot) > 0.2f) {
                                                    moved = true
                                                    onTransformTextLayer(
                                                        layer.id,
                                                        pan.x / imgW.coerceAtLeast(1f),
                                                        pan.y / imgH.coerceAtLeast(1f),
                                                        zoom,
                                                        rot,
                                                        false
                                                    )
                                                    event.changes.forEach { if (it.pressed) it.consume() }
                                                }
                                            } while (event.changes.any { it.pressed })
                                            if (moved) {
                                                onTransformTextLayer(layer.id, 0f, 0f, 1f, 0f, true)
                                            }
                                        }
                                    }
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (layer.hasBackgroundPill) Color(layer.bgColorArgb) else Color.Transparent,
                                    border = if (isSelected) {
                                        BorderStroke(1.5.dp, Color(0xFF38BDF8))
                                    } else {
                                        null
                                    }
                                ) {
                                    Text(
                                        text = layer.text,
                                        color = Color(layer.colorArgb),
                                        fontSize = fontSp.sp,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }

                                if (isSelected) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .offset(x = 8.dp, y = (-16).dp)
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            color = Color(0xFF0EA5E9),
                                            modifier = Modifier
                                                .size(24.dp)
                                                .clickable { onEditTextLayer(layer) }
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Edit,
                                                    contentDescription = "Edit text",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }
                                        Surface(
                                            shape = CircleShape,
                                            color = Color(0xFFEF4444),
                                            modifier = Modifier
                                                .size(24.dp)
                                                .clickable { onDeleteTextLayer(layer.id) }
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Close,
                                                    contentDescription = "Remove text",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Quick "Reset Zoom" floating chip whenever zoomed in
        if (zoomScale > 1.03f) {
            Surface(
                onClick = {
                    zoomScale = 1f
                    panOffset = Offset.Zero
                },
                shape = RoundedCornerShape(999.dp),
                color = Color(0xE00B111A),
                border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.7f)),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 6.dp, end = 6.dp)
                    .testTag("studio_reset_zoom_chip")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = "Reset zoom",
                        tint = Color(0xFF38BDF8),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = String.format(Locale.US, "%.1f× • Reset Zoom", zoomScale),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = Color.White
                    )
                }
            }
        }

        // Top badge when press-and-hold "Compare Original" is active
        if (isComparingOriginal) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color(0xDD0B111A),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 6.dp)
            ) {
                Text(
                    text = "BEFORE · ORIGINAL",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.1.sp
                    ),
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
        }

        // Floating AI processing overlay pill
        if (isProcessing) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color(0xEE0D1524),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
                modifier = Modifier.align(Alignment.Center)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        strokeWidth = 2.5.dp,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = processingLabel.ifBlank { "Processing on-device…" },
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawMarkupStrokeOnCanvas(
    mode: MarkupToolMode,
    points: List<NormPoint>,
    colorArgb: Int,
    strokeWidthNorm: Float
) {
    if (points.isEmpty() || mode == MarkupToolMode.TEXT) return
    val minDim = min(size.width, size.height).coerceAtLeast(1f)
    val pxW = (strokeWidthNorm * minDim).coerceAtLeast(4f)

    val strokeColor = when (mode) {
        MarkupToolMode.HIGHLIGHTER -> Color(colorArgb).copy(alpha = 0.45f)
        MarkupToolMode.BLUR_BRUSH -> Color(0x9938BDF8)
        MarkupToolMode.PIXELATE_BRUSH -> Color(0x99A855F7)
        else -> Color(colorArgb)
    }
    val width = when (mode) {
        MarkupToolMode.HIGHLIGHTER -> pxW * 2.1f
        MarkupToolMode.BLUR_BRUSH,
        MarkupToolMode.PIXELATE_BRUSH -> pxW * 2.2f
        else -> pxW
    }

    when (mode) {
        MarkupToolMode.ARROW -> {
            val s = Offset(points.first().x * size.width, points.first().y * size.height)
            val e = Offset(points.last().x * size.width, points.last().y * size.height)
            drawLine(strokeColor, s, e, strokeWidth = width, cap = StrokeCap.Round)
            val angle = atan2((e.y - s.y).toDouble(), (e.x - s.x).toDouble())
            val head = (width * 3.4f).coerceAtLeast(22f)
            drawLine(
                strokeColor,
                e,
                Offset(
                    (e.x - head * cos(angle - PI / 6.0)).toFloat(),
                    (e.y - head * sin(angle - PI / 6.0)).toFloat()
                ),
                strokeWidth = width,
                cap = StrokeCap.Round
            )
            drawLine(
                strokeColor,
                e,
                Offset(
                    (e.x - head * cos(angle + PI / 6.0)).toFloat(),
                    (e.y - head * sin(angle + PI / 6.0)).toFloat()
                ),
                strokeWidth = width,
                cap = StrokeCap.Round
            )
        }

        MarkupToolMode.RECTANGLE -> {
            val s = points.first()
            val e = points.last()
            val left = min(s.x, e.x) * size.width
            val top = min(s.y, e.y) * size.height
            val rw = abs(e.x - s.x) * size.width
            val rh = abs(e.y - s.y) * size.height
            val corner = width * 0.8f
            drawRoundRect(
                color = strokeColor,
                topLeft = Offset(left, top),
                size = Size(rw, rh),
                cornerRadius = CornerRadius(corner, corner),
                style = Stroke(width = width)
            )
        }

        MarkupToolMode.CIRCLE -> {
            val s = points.first()
            val e = points.last()
            val left = min(s.x, e.x) * size.width
            val top = min(s.y, e.y) * size.height
            val rw = abs(e.x - s.x) * size.width
            val rh = abs(e.y - s.y) * size.height
            drawOval(
                color = strokeColor,
                topLeft = Offset(left, top),
                size = Size(rw, rh),
                style = Stroke(width = width)
            )
        }

        else -> {
            if (points.size == 1) {
                val p = points.first()
                drawCircle(
                    color = strokeColor,
                    radius = width * 0.5f,
                    center = Offset(p.x * size.width, p.y * size.height)
                )
            } else {
                val path = Path().apply {
                    moveTo(points.first().x * size.width, points.first().y * size.height)
                    for (i in 1 until points.size) {
                        val prev = points[i - 1]
                        val curr = points[i]
                        val midX = ((prev.x + curr.x) * 0.5f) * size.width
                        val midY = ((prev.y + curr.y) * 0.5f) * size.height
                        quadraticTo(prev.x * size.width, prev.y * size.height, midX, midY)
                    }
                    val last = points.last()
                    lineTo(last.x * size.width, last.y * size.height)
                }
                drawPath(
                    path = path,
                    color = strokeColor,
                    style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }
    }
}

@Composable
private fun GeometryCropOverlay(
    geometry: GeometryState,
    imageAspect: Float,
    zoomScale: Float,
    onUpdateCrop: (Float, Float, Float, Float, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var activeHandle by remember { mutableStateOf(CropDragTarget.NONE) }
    var draftLeft by remember(geometry.cropLeft) { mutableStateOf(geometry.cropLeft) }
    var draftTop by remember(geometry.cropTop) { mutableStateOf(geometry.cropTop) }
    var draftRight by remember(geometry.cropRight) { mutableStateOf(geometry.cropRight) }
    var draftBottom by remember(geometry.cropBottom) { mutableStateOf(geometry.cropBottom) }

    val latestZoom by rememberUpdatedState(zoomScale)
    val lockedRatio = when (geometry.aspectPreset) {
        CropAspectPreset.FREEFORM -> null
        CropAspectPreset.ORIGINAL -> imageAspect
        else -> geometry.aspectPreset.ratio
    }

    Canvas(
        modifier = modifier.pointerInput(geometry.aspectPreset, imageAspect) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val w = size.width.toFloat().coerceAtLeast(1f)
                val h = size.height.toFloat().coerceAtLeast(1f)
                val l = draftLeft * w
                val t = draftTop * h
                val r = draftRight * w
                val b = draftBottom * h
                val hitRadius = 38.dp.toPx() / latestZoom.coerceAtLeast(1f)

                activeHandle = when {
                    hypot(down.position.x - l, down.position.y - t) <= hitRadius -> CropDragTarget.TOP_LEFT
                    hypot(down.position.x - r, down.position.y - t) <= hitRadius -> CropDragTarget.TOP_RIGHT
                    hypot(down.position.x - l, down.position.y - b) <= hitRadius -> CropDragTarget.BOTTOM_LEFT
                    hypot(down.position.x - r, down.position.y - b) <= hitRadius -> CropDragTarget.BOTTOM_RIGHT
                    down.position.x in l..r && down.position.y in t..b -> CropDragTarget.MOVE
                    else -> CropDragTarget.NONE
                }

                var dragged = false
                do {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.size >= 2) {
                        activeHandle = CropDragTarget.NONE
                        break
                    }
                    if (pressed.size == 1 && activeHandle != CropDragTarget.NONE) {
                        val change = pressed.first()
                        val drag = change.position - change.previousPosition
                        if (drag != Offset.Zero) {
                            change.consume()
                            dragged = true
                            val dx = drag.x / w
                            val dy = drag.y / h
                            val minSpan = 0.14f

                            var nl = draftLeft
                            var nt = draftTop
                            var nr = draftRight
                            var nb = draftBottom

                            when (activeHandle) {
                                CropDragTarget.MOVE -> {
                                    val cw = nr - nl
                                    val ch = nb - nt
                                    nl = (nl + dx).coerceIn(0f, 1f - cw)
                                    nt = (nt + dy).coerceIn(0f, 1f - ch)
                                    nr = nl + cw
                                    nb = nt + ch
                                }
                                CropDragTarget.TOP_LEFT -> {
                                    nl = (nl + dx).coerceIn(0f, nr - minSpan)
                                    nt = (nt + dy).coerceIn(0f, nb - minSpan)
                                    if (lockedRatio != null) {
                                        val desiredH = ((nr - nl) * imageAspect) / lockedRatio
                                        nt = (nb - desiredH).coerceIn(0f, nb - minSpan)
                                        val actualW = ((nb - nt) * lockedRatio) / imageAspect
                                        nl = (nr - actualW).coerceIn(0f, nr - minSpan)
                                    }
                                }
                                CropDragTarget.TOP_RIGHT -> {
                                    nr = (nr + dx).coerceIn(nl + minSpan, 1f)
                                    nt = (nt + dy).coerceIn(0f, nb - minSpan)
                                    if (lockedRatio != null) {
                                        val desiredH = ((nr - nl) * imageAspect) / lockedRatio
                                        nt = (nb - desiredH).coerceIn(0f, nb - minSpan)
                                        val actualW = ((nb - nt) * lockedRatio) / imageAspect
                                        nr = (nl + actualW).coerceIn(nl + minSpan, 1f)
                                    }
                                }
                                CropDragTarget.BOTTOM_LEFT -> {
                                    nl = (nl + dx).coerceIn(0f, nr - minSpan)
                                    nb = (nb + dy).coerceIn(nt + minSpan, 1f)
                                    if (lockedRatio != null) {
                                        val desiredH = ((nr - nl) * imageAspect) / lockedRatio
                                        nb = (nt + desiredH).coerceIn(nt + minSpan, 1f)
                                        val actualW = ((nb - nt) * lockedRatio) / imageAspect
                                        nl = (nr - actualW).coerceIn(0f, nr - minSpan)
                                    }
                                }
                                CropDragTarget.BOTTOM_RIGHT -> {
                                    nr = (nr + dx).coerceIn(nl + minSpan, 1f)
                                    nb = (nb + dy).coerceIn(nt + minSpan, 1f)
                                    if (lockedRatio != null) {
                                        val desiredH = ((nr - nl) * imageAspect) / lockedRatio
                                        nb = (nt + desiredH).coerceIn(nt + minSpan, 1f)
                                        val actualW = ((nb - nt) * lockedRatio) / imageAspect
                                        nr = (nl + actualW).coerceIn(nl + minSpan, 1f)
                                    }
                                }
                                CropDragTarget.NONE -> Unit
                            }

                            draftLeft = nl
                            draftTop = nt
                            draftRight = nr
                            draftBottom = nb
                            onUpdateCrop(nl, nt, nr, nb, false)
                        }
                    }
                } while (event.changes.any { it.pressed })

                if (dragged && activeHandle != CropDragTarget.NONE) {
                    onUpdateCrop(draftLeft, draftTop, draftRight, draftBottom, true)
                }
                activeHandle = CropDragTarget.NONE
            }
        }
    ) {
        val l = draftLeft * size.width
        val t = draftTop * size.height
        val r = draftRight * size.width
        val b = draftBottom * size.height
        val scrim = Color(0xAA04070D)

        drawRect(scrim, Offset(0f, 0f), Size(size.width, t))
        drawRect(scrim, Offset(0f, b), Size(size.width, size.height - b))
        drawRect(scrim, Offset(0f, t), Size(l, b - t))
        drawRect(scrim, Offset(r, t), Size(size.width - r, b - t))

        val gridColor = Color.White.copy(alpha = 0.35f)
        val thirdW = (r - l) / 3f
        val thirdH = (b - t) / 3f
        val invScale = 1f / zoomScale.coerceAtLeast(1f)
        for (i in 1..2) {
            drawLine(gridColor, Offset(l + thirdW * i, t), Offset(l + thirdW * i, b), strokeWidth = 1.dp.toPx() * invScale)
            drawLine(gridColor, Offset(l, t + thirdH * i), Offset(r, t + thirdH * i), strokeWidth = 1.dp.toPx() * invScale)
        }

        drawRect(
            color = Color.White,
            topLeft = Offset(l, t),
            size = Size(r - l, b - t),
            style = Stroke(width = 1.8.dp.toPx() * invScale)
        )

        val handleLen = 18.dp.toPx() * invScale
        val strokeW = 3.5.dp.toPx() * invScale
        val accent = Color(0xFF38BDF8)
        drawLine(accent, Offset(l, t), Offset(l + handleLen, t), strokeW, StrokeCap.Round)
        drawLine(accent, Offset(l, t), Offset(l, t + handleLen), strokeW, StrokeCap.Round)
        drawLine(accent, Offset(r, t), Offset(r - handleLen, t), strokeW, StrokeCap.Round)
        drawLine(accent, Offset(r, t), Offset(r, t + handleLen), strokeW, StrokeCap.Round)
        drawLine(accent, Offset(l, b), Offset(l + handleLen, b), strokeW, StrokeCap.Round)
        drawLine(accent, Offset(l, b), Offset(l, b - handleLen), strokeW, StrokeCap.Round)
        drawLine(accent, Offset(r, b), Offset(r - handleLen, b), strokeW, StrokeCap.Round)
        drawLine(accent, Offset(r, b), Offset(r, b - handleLen), strokeW, StrokeCap.Round)
    }
}
