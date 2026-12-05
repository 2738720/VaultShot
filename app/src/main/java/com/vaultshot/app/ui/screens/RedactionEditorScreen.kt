package com.vaultshot.app.ui.screens

import android.content.ClipData
import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Square
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vaultshot.app.domain.redaction.NormalizedRect
import com.vaultshot.app.domain.redaction.RedactionStyle
import com.vaultshot.app.ui.viewmodel.RedactionViewModel
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

@Composable
fun RedactionEditorScreen(
    viewModel: RedactionViewModel,
    onNavigateBack: () -> Unit,
    onOpenSmartCrop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var activeDragRect by remember { mutableStateOf<NormalizedRect?>(null) }

    val latestBoxes by rememberUpdatedState(uiState.boxes)

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    fun launchShareSheet(uri: Uri) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, "Redacted Copy", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "Share Redacted Copy")
        runCatching { context.startActivity(chooser) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF06090F))
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        IconButton(
                            onClick = onNavigateBack,
                            modifier = Modifier.testTag("redaction_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Column {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Shield,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Share Safe",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Text(
                                text = if (uiState.isLoading) {
                                    "Scanning sensitive text…"
                                } else {
                                    "${uiState.activeBoxCount} of ${uiState.boxes.size} box${if (uiState.boxes.size == 1) "" else "es"} active"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (uiState.manualCount > 0) {
                            IconButton(
                                onClick = { viewModel.undoLastManualBox() },
                                modifier = Modifier.testTag("redaction_undo_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Undo,
                                    contentDescription = "Undo manual redaction",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        Surface(
                            onClick = onOpenSmartCrop,
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.testTag("redaction_smart_crop_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Crop,
                                    contentDescription = "Open Smart Crop",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "Crop",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        val nextStyle = if (uiState.style == RedactionStyle.SOLID_BLACK) {
                            RedactionStyle.BLUR
                        } else {
                            RedactionStyle.SOLID_BLACK
                        }
                        Surface(
                            onClick = { viewModel.setStyle(nextStyle) },
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .padding(end = 6.dp)
                                .testTag("redaction_style_toggle")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = if (uiState.style == RedactionStyle.SOLID_BLACK) {
                                        Icons.Rounded.Square
                                    } else {
                                        Icons.Rounded.BlurOn
                                    },
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = if (uiState.style == RedactionStyle.SOLID_BLACK) "Black" else "Blur",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                val bitmap = uiState.sourceBitmap
                when {
                    uiState.isLoading -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                            Text(
                                text = "Detecting sensitive details on-device…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.85f)
                            )
                        }
                    }

                    uiState.errorMessage != null || bitmap == null -> {
                        Text(
                            text = uiState.errorMessage ?: "Unable to open image.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(24.dp)
                        )
                    }

                    else -> {
                        val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
                        val blurredImageBitmap = remember(uiState.blurredPreviewBitmap) {
                            uiState.blurredPreviewBitmap?.asImageBitmap()
                        }

                        val imgAspect = bitmap.width.toFloat() / bitmap.height.toFloat().coerceAtLeast(1f)
                        val containerAspect = maxWidth.value / maxHeight.value.coerceAtLeast(1f)
                        val (boxW, boxH) = if (imgAspect > containerAspect) {
                            maxWidth to (maxWidth / imgAspect)
                        } else {
                            (maxHeight * imgAspect) to maxHeight
                        }

                        val primaryAccent = MaterialTheme.colorScheme.primary
                        val manualAccent = MaterialTheme.colorScheme.tertiary

                        Box(
                            modifier = Modifier
                                .size(boxW, boxH)
                                .clip(RoundedCornerShape(10.dp))
                                .testTag("redaction_canvas_container")
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        val startPos = down.position
                                        var currentPos = startPos
                                        var isDragging = false
                                        val slop = viewConfiguration.touchSlop

                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id }
                                                ?: break
                                            if (!change.pressed) {
                                                change.consume()
                                                break
                                            }
                                            currentPos = change.position
                                            val distance = hypot(
                                                (currentPos.x - startPos.x).toDouble(),
                                                (currentPos.y - startPos.y).toDouble()
                                            ).toFloat()
                                            if (!isDragging && distance > slop) {
                                                isDragging = true
                                            }
                                            if (isDragging) {
                                                change.consume()
                                                val w = size.width.toFloat().coerceAtLeast(1f)
                                                val h = size.height.toFloat().coerceAtLeast(1f)
                                                val x1 = (startPos.x / w).coerceIn(0f, 1f)
                                                val y1 = (startPos.y / h).coerceIn(0f, 1f)
                                                val x2 = (currentPos.x / w).coerceIn(0f, 1f)
                                                val y2 = (currentPos.y / h).coerceIn(0f, 1f)
                                                activeDragRect = NormalizedRect(
                                                    left = min(x1, x2),
                                                    top = min(y1, y2),
                                                    right = max(x1, x2),
                                                    bottom = max(y1, y2)
                                                )
                                            }
                                        }

                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        val h = size.height.toFloat().coerceAtLeast(1f)
                                        if (isDragging) {
                                            val committed = activeDragRect
                                            activeDragRect = null
                                            if (committed != null && committed.width >= 0.02f && committed.height >= 0.015f) {
                                                viewModel.addManualBox(committed)
                                            }
                                        } else {
                                            val nx = (startPos.x / w).coerceIn(0f, 1f)
                                            val ny = (startPos.y / h).coerceIn(0f, 1f)
                                            val hit = latestBoxes
                                                .asReversed()
                                                .firstOrNull { it.rect.contains(nx, ny) }
                                            if (hit != null) {
                                                viewModel.toggleBox(hit.id)
                                            }
                                        }
                                    }
                                }
                        ) {
                            Image(
                                bitmap = imageBitmap,
                                contentDescription = uiState.displayName,
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize()
                            )

                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val canvasW = size.width
                                val canvasH = size.height
                                val dashedStroke = Stroke(
                                    width = 2.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                                )

                                uiState.boxes.forEach { box ->
                                    val left = box.rect.left * canvasW
                                    val top = box.rect.top * canvasH
                                    val right = box.rect.right * canvasW
                                    val bottom = box.rect.bottom * canvasH
                                    val boxWidth = (right - left).coerceAtLeast(1f)
                                    val boxHeight = (bottom - top).coerceAtLeast(1f)
                                    val corner = minOf(boxWidth, boxHeight) * 0.12f
                                    val borderColor = if (box.isManual) manualAccent else primaryAccent

                                    if (box.isEnabled) {
                                        if (uiState.style == RedactionStyle.BLUR && blurredImageBitmap != null) {
                                            clipRect(left = left, top = top, right = right, bottom = bottom) {
                                                drawImage(
                                                    image = blurredImageBitmap,
                                                    dstSize = IntSize(canvasW.toInt(), canvasH.toInt())
                                                )
                                            }
                                            drawRoundRect(
                                                color = borderColor.copy(alpha = 0.7f),
                                                topLeft = Offset(left, top),
                                                size = Size(boxWidth, boxHeight),
                                                cornerRadius = CornerRadius(corner, corner),
                                                style = Stroke(width = 1.5.dp.toPx())
                                            )
                                        } else {
                                            drawRoundRect(
                                                color = Color.Black,
                                                topLeft = Offset(left, top),
                                                size = Size(boxWidth, boxHeight),
                                                cornerRadius = CornerRadius(corner, corner)
                                            )
                                            drawRoundRect(
                                                color = borderColor.copy(alpha = 0.55f),
                                                topLeft = Offset(left, top),
                                                size = Size(boxWidth, boxHeight),
                                                cornerRadius = CornerRadius(corner, corner),
                                                style = Stroke(width = 1.25.dp.toPx())
                                            )
                                        }
                                    } else {
                                        drawRoundRect(
                                            color = borderColor.copy(alpha = 0.14f),
                                            topLeft = Offset(left, top),
                                            size = Size(boxWidth, boxHeight),
                                            cornerRadius = CornerRadius(corner, corner)
                                        )
                                        drawRoundRect(
                                            color = borderColor.copy(alpha = 0.85f),
                                            topLeft = Offset(left, top),
                                            size = Size(boxWidth, boxHeight),
                                            cornerRadius = CornerRadius(corner, corner),
                                            style = dashedStroke
                                        )
                                    }
                                }

                                activeDragRect?.let { drag ->
                                    val left = drag.left * canvasW
                                    val top = drag.top * canvasH
                                    val boxWidth = (drag.width * canvasW).coerceAtLeast(1f)
                                    val boxHeight = (drag.height * canvasH).coerceAtLeast(1f)
                                    drawRect(
                                        color = Color.Black.copy(alpha = 0.7f),
                                        topLeft = Offset(left, top),
                                        size = Size(boxWidth, boxHeight)
                                    )
                                    drawRect(
                                        color = manualAccent,
                                        topLeft = Offset(left, top),
                                        size = Size(boxWidth, boxHeight),
                                        style = dashedStroke
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val groupedCounts = remember(uiState.boxes) {
                        uiState.boxes
                            .groupBy { it.type }
                            .entries
                            .sortedBy { it.key.ordinal }
                            .map { (type, list) ->
                                Triple(type, list.count { it.isEnabled }, list.size)
                            }
                    }

                    if (groupedCounts.isNotEmpty()) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(vertical = 2.dp)
                        ) {
                            item {
                                val allActive = uiState.activeBoxCount == uiState.boxes.size
                                Surface(
                                    onClick = { viewModel.toggleAllBoxes(!allActive) },
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.testTag("redaction_toggle_all_chip")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (allActive) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = if (allActive) "Show All" else "Hide All",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }

                            items(groupedCounts, key = { it.first.name }) { (type, enabledCount, totalCount) ->
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                                ) {
                                    Text(
                                        text = "$enabledCount/$totalCount ${type.label}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Draw,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "Tap any box to toggle • Drag on image to draw extra redactions • Original stays untouched",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Button(
                        onClick = { viewModel.exportRedactedCopy { uri -> launchShareSheet(uri) } },
                        enabled = !uiState.isLoading && !uiState.isExporting && uiState.sourceBitmap != null,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("share_redacted_copy_button")
                    ) {
                        if (uiState.isExporting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Preparing Redacted Copy…")
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = null,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Share Redacted Copy",
                                style = MaterialTheme.typography.labelLarge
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
                .padding(bottom = 110.dp)
        )
    }
}
