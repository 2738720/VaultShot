package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.studio.BrushMaskStroke
import com.example.domain.studio.CropAspectPreset
import com.example.domain.studio.GeometryState
import com.example.domain.studio.MarkupToolMode
import com.example.domain.studio.NormPoint
import com.example.domain.studio.StudioToolTab
import com.example.domain.studio.TextOverlayLayer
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

@Composable
fun StudioCanvasView(
    bitmap: Bitmap?,
    originalBitmap: Bitmap?,
    isComparingOriginal: Boolean,
    showTransparencyGrid: Boolean,
    activeTab: StudioToolTab,
    geometry: GeometryState,
    selectedMarkupTool: MarkupToolMode,
    selectedMarkupColorArgb: Int,
    markupBrushWidthNorm: Float,
    textLayers: List<TextOverlayLayer>,
    selectedTextLayerId: Long?,
    aiBrushSizeNorm: Float,
    pendingMaskStrokes: List<BrushMaskStroke>,
    isProcessing: Boolean,
    processingLabel: String,
    onUpdateCrop: (Float, Float, Float, Float, Boolean) -> Unit,
    onAddMarkupStroke: (List<NormPoint>) -> Unit,
    onSelectTextLayer: (Long?) -> Unit,
    onEditTextLayer: (TextOverlayLayer) -> Unit,
    onDeleteTextLayer: (Long) -> Unit,
    onTransformTextLayer: (Long, Float, Float, Float, Float, Boolean) -> Unit,
    onAddAiMaskStroke: (List<NormPoint>) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeBitmap = if (isComparingOriginal) originalBitmap ?: bitmap else bitmap
    val density = LocalDensity.current

    val liveDrawPoints = remember { mutableStateListOf<NormPoint>() }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 10.dp),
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
        val imgLeft = (containerW - imgW) * 0.5f
        val imgTop = (containerH - imgH) * 0.5f
        val imgRect = Rect(imgLeft, imgTop, imgLeft + imgW, imgTop + imgH)
        val minImgDim = min(imgW, imgH).coerceAtLeast(1f)

        val imgWidthDp = with(density) { imgW.toDp() }
        val imgHeightDp = with(density) { imgH.toDp() }

        Box(
            modifier = Modifier
                .size(width = imgWidthDp, height = imgHeightDp)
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

            // 3. Interactive Crop overlay when Geometry tab is active
            if (!isComparingOriginal && activeTab == StudioToolTab.GEOMETRY) {
                GeometryCropOverlay(
                    geometry = geometry,
                    imageAspect = bmpAspect,
                    onUpdateCrop = onUpdateCrop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // 4. Interactive Markup Drawing Canvas (Pen, Highlighter, Shapes, Arrows, Blur, Pixelate)
            if (!isComparingOriginal &&
                activeTab == StudioToolTab.MARKUP &&
                selectedMarkupTool != MarkupToolMode.TEXT
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(selectedMarkupTool, selectedMarkupColorArgb, markupBrushWidthNorm, imgW, imgH) {
                            detectDragGestures(
                                onDragStart = { start ->
                                    liveDrawPoints.clear()
                                    liveDrawPoints.add(
                                        NormPoint(
                                            (start.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                                            (start.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                        )
                                    )
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val pt = NormPoint(
                                        (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                                        (change.position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    )
                                    val isShape = selectedMarkupTool == MarkupToolMode.ARROW ||
                                        selectedMarkupTool == MarkupToolMode.RECTANGLE ||
                                        selectedMarkupTool == MarkupToolMode.CIRCLE
                                    if (isShape && liveDrawPoints.size >= 2) {
                                        liveDrawPoints[liveDrawPoints.lastIndex] = pt
                                    } else {
                                        liveDrawPoints.add(pt)
                                    }
                                },
                                onDragEnd = {
                                    if (liveDrawPoints.isNotEmpty()) {
                                        onAddMarkupStroke(liveDrawPoints.toList())
                                        liveDrawPoints.clear()
                                    }
                                },
                                onDragCancel = {
                                    liveDrawPoints.clear()
                                }
                            )
                        }
                ) {
                    if (liveDrawPoints.isNotEmpty()) {
                        val pxW = (markupBrushWidthNorm * min(size.width, size.height)).coerceAtLeast(4f)
                        val strokeColor = when (selectedMarkupTool) {
                            MarkupToolMode.HIGHLIGHTER -> Color(selectedMarkupColorArgb).copy(alpha = 0.45f)
                            MarkupToolMode.BLUR_BRUSH -> Color(0x9938BDF8)
                            MarkupToolMode.PIXELATE_BRUSH -> Color(0x99A855F7)
                            else -> Color(selectedMarkupColorArgb)
                        }
                        val width = when (selectedMarkupTool) {
                            MarkupToolMode.HIGHLIGHTER,
                            MarkupToolMode.BLUR_BRUSH,
                            MarkupToolMode.PIXELATE_BRUSH -> pxW * 2.1f
                            else -> pxW
                        }

                        when (selectedMarkupTool) {
                            MarkupToolMode.ARROW -> {
                                val s = Offset(liveDrawPoints.first().x * size.width, liveDrawPoints.first().y * size.height)
                                val e = Offset(liveDrawPoints.last().x * size.width, liveDrawPoints.last().y * size.height)
                                drawLine(strokeColor, s, e, strokeWidth = width, cap = StrokeCap.Round)
                                val angle = atan2((e.y - s.y).toDouble(), (e.x - s.x).toDouble())
                                val head = (width * 3.2f).coerceAtLeast(18f)
                                drawLine(
                                    strokeColor,
                                    e,
                                    Offset(
                                        (e.x - head * cos(angle - PI / 6)).toFloat(),
                                        (e.y - head * sin(angle - PI / 6)).toFloat()
                                    ),
                                    strokeWidth = width,
                                    cap = StrokeCap.Round
                                )
                                drawLine(
                                    strokeColor,
                                    e,
                                    Offset(
                                        (e.x - head * cos(angle + PI / 6)).toFloat(),
                                        (e.y - head * sin(angle + PI / 6)).toFloat()
                                    ),
                                    strokeWidth = width,
                                    cap = StrokeCap.Round
                                )
                            }

                            MarkupToolMode.RECTANGLE -> {
                                val s = liveDrawPoints.first()
                                val e = liveDrawPoints.last()
                                val left = min(s.x, e.x) * size.width
                                val top = min(s.y, e.y) * size.height
                                val rw = abs(e.x - s.x) * size.width
                                val rh = abs(e.y - s.y) * size.height
                                drawRect(
                                    color = strokeColor,
                                    topLeft = Offset(left, top),
                                    size = Size(rw, rh),
                                    style = Stroke(width = width)
                                )
                            }

                            MarkupToolMode.CIRCLE -> {
                                val s = liveDrawPoints.first()
                                val e = liveDrawPoints.last()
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
                                if (liveDrawPoints.size == 1) {
                                    val p = liveDrawPoints.first()
                                    drawCircle(strokeColor, radius = width * 0.5f, center = Offset(p.x * size.width, p.y * size.height))
                                } else {
                                    val path = Path().apply {
                                        moveTo(liveDrawPoints.first().x * size.width, liveDrawPoints.first().y * size.height)
                                        for (i in 1 until liveDrawPoints.size) {
                                            lineTo(liveDrawPoints[i].x * size.width, liveDrawPoints[i].y * size.height)
                                        }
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
                }
            }

            // 5. Draggable / Pinch-to-Zoom Text Overlays when Markup tab is active
            if (!isComparingOriginal && activeTab == StudioToolTab.MARKUP && textLayers.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures { onSelectTextLayer(null) }
                        }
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

            // 6. AI Retouch & Magic Eraser Brush Mask Painting Canvas
            if (!isComparingOriginal && (activeTab == StudioToolTab.RETOUCH || activeTab == StudioToolTab.ERASER)) {
                val maskTint = if (activeTab == StudioToolTab.RETOUCH) {
                    Color(0x9938BDF8)
                } else {
                    Color(0x99F43F5E)
                }
                val maskEdge = if (activeTab == StudioToolTab.RETOUCH) {
                    Color(0xFF38BDF8)
                } else {
                    Color(0xFFFB7185)
                }

                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(activeTab, aiBrushSizeNorm) {
                            detectTapGestures { tap ->
                                val pt = NormPoint(
                                    (tap.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                                    (tap.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                )
                                onAddAiMaskStroke(listOf(pt))
                            }
                        }
                        .pointerInput(activeTab, aiBrushSizeNorm) {
                            detectDragGestures(
                                onDragStart = { start ->
                                    liveDrawPoints.clear()
                                    liveDrawPoints.add(
                                        NormPoint(
                                            (start.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                                            (start.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                        )
                                    )
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    liveDrawPoints.add(
                                        NormPoint(
                                            (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f),
                                            (change.position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                        )
                                    )
                                },
                                onDragEnd = {
                                    if (liveDrawPoints.isNotEmpty()) {
                                        onAddAiMaskStroke(liveDrawPoints.toList())
                                        liveDrawPoints.clear()
                                    }
                                },
                                onDragCancel = { liveDrawPoints.clear() }
                            )
                        }
                ) {
                    val mDim = min(size.width, size.height)

                    fun drawMaskStroke(points: List<NormPoint>, radiusNorm: Float) {
                        val diameter = (radiusNorm * 2f * mDim).coerceAtLeast(10f)
                        if (points.size == 1) {
                            val p = points.first()
                            drawCircle(
                                color = maskTint,
                                radius = diameter * 0.5f,
                                center = Offset(p.x * size.width, p.y * size.height)
                            )
                            drawCircle(
                                color = maskEdge,
                                radius = diameter * 0.5f,
                                center = Offset(p.x * size.width, p.y * size.height),
                                style = Stroke(width = 1.5.dp.toPx())
                            )
                        } else if (points.size > 1) {
                            val path = Path().apply {
                                moveTo(points.first().x * size.width, points.first().y * size.height)
                                for (i in 1 until points.size) {
                                    lineTo(points[i].x * size.width, points[i].y * size.height)
                                }
                            }
                            drawPath(
                                path = path,
                                color = maskTint,
                                style = Stroke(width = diameter, cap = StrokeCap.Round, join = StrokeJoin.Round)
                            )
                        }
                    }

                    pendingMaskStrokes.forEach { stroke ->
                        drawMaskStroke(stroke.points, stroke.radiusNorm)
                    }
                    if (liveDrawPoints.isNotEmpty()) {
                        drawMaskStroke(liveDrawPoints, aiBrushSizeNorm)
                    }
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
                    .padding(top = 8.dp)
            ) {
                Text(
                    text = "ORIGINAL",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp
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

        // Keep imgRect referenced cleanly
        @Suppress("UNUSED_VARIABLE")
        val unused = imgRect
    }
}

@Composable
private fun GeometryCropOverlay(
    geometry: GeometryState,
    imageAspect: Float,
    onUpdateCrop: (Float, Float, Float, Float, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var activeHandle by remember { mutableStateOf(CropDragTarget.NONE) }
    var draftLeft by remember(geometry.cropLeft) { mutableStateOf(geometry.cropLeft) }
    var draftTop by remember(geometry.cropTop) { mutableStateOf(geometry.cropTop) }
    var draftRight by remember(geometry.cropRight) { mutableStateOf(geometry.cropRight) }
    var draftBottom by remember(geometry.cropBottom) { mutableStateOf(geometry.cropBottom) }

    val lockedRatio = when (geometry.aspectPreset) {
        CropAspectPreset.FREEFORM -> null
        CropAspectPreset.ORIGINAL -> imageAspect
        else -> geometry.aspectPreset.ratio
    }

    Canvas(
        modifier = modifier.pointerInput(geometry.aspectPreset, imageAspect) {
            detectDragGestures(
                onDragStart = { start ->
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    val l = draftLeft * w
                    val t = draftTop * h
                    val r = draftRight * w
                    val b = draftBottom * h
                    val hitRadius = 38.dp.toPx()

                    activeHandle = when {
                        hypot(start.x - l, start.y - t) <= hitRadius -> CropDragTarget.TOP_LEFT
                        hypot(start.x - r, start.y - t) <= hitRadius -> CropDragTarget.TOP_RIGHT
                        hypot(start.x - l, start.y - b) <= hitRadius -> CropDragTarget.BOTTOM_LEFT
                        hypot(start.x - r, start.y - b) <= hitRadius -> CropDragTarget.BOTTOM_RIGHT
                        start.x in l..r && start.y in t..b -> CropDragTarget.MOVE
                        else -> CropDragTarget.NONE
                    }
                },
                onDrag = { change, drag ->
                    if (activeHandle == CropDragTarget.NONE) return@detectDragGestures
                    change.consume()
                    val dx = drag.x / size.width.toFloat().coerceAtLeast(1f)
                    val dy = drag.y / size.height.toFloat().coerceAtLeast(1f)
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
                },
                onDragEnd = {
                    if (activeHandle != CropDragTarget.NONE) {
                        onUpdateCrop(draftLeft, draftTop, draftRight, draftBottom, true)
                    }
                    activeHandle = CropDragTarget.NONE
                },
                onDragCancel = { activeHandle = CropDragTarget.NONE }
            )
        }
    ) {
        val l = draftLeft * size.width
        val t = draftTop * size.height
        val r = draftRight * size.width
        val b = draftBottom * size.height
        val scrim = Color(0xAA04070D)

        // Dim outside regions
        drawRect(scrim, Offset(0f, 0f), Size(size.width, t))
        drawRect(scrim, Offset(0f, b), Size(size.width, size.height - b))
        drawRect(scrim, Offset(0f, t), Size(l, b - t))
        drawRect(scrim, Offset(r, t), Size(size.width - r, b - t))

        // Rule-of-thirds grid
        val gridColor = Color.White.copy(alpha = 0.35f)
        val thirdW = (r - l) / 3f
        val thirdH = (b - t) / 3f
        for (i in 1..2) {
            drawLine(gridColor, Offset(l + thirdW * i, t), Offset(l + thirdW * i, b), strokeWidth = 1.dp.toPx())
            drawLine(gridColor, Offset(l, t + thirdH * i), Offset(r, t + thirdH * i), strokeWidth = 1.dp.toPx())
        }

        // Crop border
        drawRect(
            color = Color.White,
            topLeft = Offset(l, t),
            size = Size(r - l, b - t),
            style = Stroke(width = 1.8.dp.toPx())
        )

        // Crisp L-shaped corner handles
        val handleLen = 18.dp.toPx()
        val strokeW = 3.5.dp.toPx()
        val accent = Color(0xFF38BDF8)
        // Top-left
        drawLine(accent, Offset(l, t), Offset(l + handleLen, t), strokeW, StrokeCap.Round)
        drawLine(accent, Offset(l, t), Offset(l, t + handleLen), strokeW, StrokeCap.Round)
        // Top-right
        drawLine(accent, Offset(r, t), Offset(r - handleLen, t), strokeW, StrokeCap.Round)
        drawLine(accent, Offset(r, t), Offset(r, t + handleLen), strokeW, StrokeCap.Round)
        // Bottom-left
        drawLine(accent, Offset(l, b), Offset(l + handleLen, b), strokeW, StrokeCap.Round)
        drawLine(accent, Offset(l, b), Offset(l, b - handleLen), strokeW, StrokeCap.Round)
        // Bottom-right
        drawLine(accent, Offset(r, b), Offset(r - handleLen, b), strokeW, StrokeCap.Round)
        drawLine(accent, Offset(r, b), Offset(r, b - handleLen), strokeW, StrokeCap.Round)
    }
}
