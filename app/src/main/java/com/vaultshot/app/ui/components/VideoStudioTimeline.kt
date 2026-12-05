package com.vaultshot.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vaultshot.app.domain.video.VideoTimelineClip
import com.vaultshot.app.ui.util.DateFormatters
import kotlin.math.abs

private val TimelineAccent = Color(0xFF38BDF8)
private val TimelineTrimGold = Color(0xFFFBBF24)
private val TimelineCardBg = Color(0xFF131B2A)

private enum class TrimDragHandle { NONE, START, END, PLAYHEAD }

@Composable
fun VideoTimelineTrimPanel(
    clips: List<VideoTimelineClip>,
    activeClip: VideoTimelineClip?,
    filmstrip: List<Bitmap>,
    playheadPositionMs: Long,
    onSeekPlayhead: (Long) -> Unit,
    onUpdateTrim: (Long, Long) -> Unit,
    onSplitAtPlayhead: () -> Unit,
    onSelectClip: (Long) -> Unit,
    onMoveClipLeft: (Long) -> Unit,
    onMoveClipRight: (Long) -> Unit,
    onDeleteClip: (Long) -> Unit,
    onAddClipClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (activeClip != null) {
            // Header row: active clip timing + Split + Add Clip buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${DateFormatters.formatDuration(activeClip.trimStartMs)} – " +
                            "${DateFormatters.formatDuration(activeClip.trimEndMs)} " +
                            "(${DateFormatters.formatDuration(activeClip.trimmedDurationMs)})",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Drag yellow handles to trim • Drag bar to scrub",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF94A3B8),
                        fontSize = 10.5.sp
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilledTonalButton(
                        onClick = onSplitAtPlayhead,
                        enabled = !activeClip.isImage,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .height(36.dp)
                            .testTag("video_studio_split_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCut,
                            contentDescription = "Split clip",
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Split", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }

                    OutlinedButton(
                        onClick = onAddClipClick,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, TimelineAccent.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .height(36.dp)
                            .testTag("video_studio_add_clip_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Add clip",
                            tint = TimelineAccent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text("Add Clip", color = TimelineAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Visual Filmstrip Timeline Scrubber with Draggable Start / End Trim Handles
            ClipTrimScrubberBar(
                clip = activeClip,
                filmstrip = filmstrip,
                playheadMs = playheadPositionMs,
                onSeek = onSeekPlayhead,
                onUpdateTrim = onUpdateTrim
            )
        }

        // Multi-Clip Sequence Strip (reorder / switch / delete segments)
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("video_studio_clip_strip")
        ) {
            itemsIndexed(clips, key = { _, clip -> clip.id }) { index, clip ->
                val isSelected = clip.id == activeClip?.id
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) TimelineAccent.copy(alpha = 0.18f) else TimelineCardBg,
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) TimelineAccent else Color.White.copy(alpha = 0.12f)
                    ),
                    modifier = Modifier
                        .clickable { onSelectClip(clip.id) }
                        .testTag("video_studio_clip_card_$index")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = if (clip.isImage) Icons.Rounded.Image else Icons.Rounded.Movie,
                            contentDescription = null,
                            tint = if (isSelected) TimelineAccent else Color(0xFF94A3B8),
                            modifier = Modifier.size(16.dp)
                        )
                        Column {
                            Text(
                                text = "Clip ${index + 1}",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = Color.White
                            )
                            Text(
                                text = DateFormatters.formatDuration(clip.trimmedDurationMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF94A3B8),
                                fontSize = 10.sp
                            )
                        }

                        if (clips.size > 1) {
                            if (index > 0) {
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.08f))
                                        .clickable { onMoveClipLeft(clip.id) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                                        contentDescription = "Move clip left",
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            if (index < clips.lastIndex) {
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.08f))
                                        .clickable { onMoveClipRight(clip.id) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                        contentDescription = "Move clip right",
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(Color(0x33EF4444))
                                    .clickable { onDeleteClip(clip.id) },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Delete clip",
                                    tint = Color(0xFFFCA5A5),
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

@Composable
private fun ClipTrimScrubberBar(
    clip: VideoTimelineClip,
    filmstrip: List<Bitmap>,
    playheadMs: Long,
    onSeek: (Long) -> Unit,
    onUpdateTrim: (Long, Long) -> Unit
) {
    val totalMs = clip.sourceDurationMs.coerceAtLeast(VideoTimelineClip.MIN_CLIP_DURATION_MS)
    var activeHandle by remember(clip.id) { mutableStateOf(TrimDragHandle.NONE) }
    var draftStart by remember(clip.id, clip.trimStartMs) { mutableLongStateOf(clip.trimStartMs) }
    var draftEnd by remember(clip.id, clip.trimEndMs) { mutableLongStateOf(clip.trimEndMs) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF0E1624))
            .testTag("video_studio_trim_scrubber")
    ) {
        // Filmstrip thumbnails behind trim overlay
        if (filmstrip.isNotEmpty()) {
            Row(modifier = Modifier.fillMaxSize()) {
                filmstrip.forEach { frame ->
                    if (!frame.isRecycled) {
                        val img = remember(frame) { frame.asImageBitmap() }
                        Image(
                            bitmap = img,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }
                }
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(clip.id, totalMs) {
                    detectTapGestures { tap ->
                        val frac = (tap.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val target = (frac * totalMs).toLong().coerceIn(draftStart, draftEnd)
                        onSeek(target)
                    }
                }
                .pointerInput(clip.id, totalMs) {
                    detectHorizontalDragGestures(
                        onDragStart = { start ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val startX = (draftStart.toFloat() / totalMs) * w
                            val endX = (draftEnd.toFloat() / totalMs) * w
                            val hitTol = 30.dp.toPx()
                            activeHandle = when {
                                abs(start.x - startX) <= hitTol -> TrimDragHandle.START
                                abs(start.x - endX) <= hitTol -> TrimDragHandle.END
                                else -> TrimDragHandle.PLAYHEAD
                            }
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val posMs = ((change.position.x / w).coerceIn(0f, 1f) * totalMs).toLong()
                            val minDur = VideoTimelineClip.MIN_CLIP_DURATION_MS
                            when (activeHandle) {
                                TrimDragHandle.START -> {
                                    draftStart = posMs.coerceIn(0L, (draftEnd - minDur).coerceAtLeast(0L))
                                    onUpdateTrim(draftStart, draftEnd)
                                    onSeek(draftStart)
                                }
                                TrimDragHandle.END -> {
                                    draftEnd = posMs.coerceIn(draftStart + minDur, totalMs)
                                    onUpdateTrim(draftStart, draftEnd)
                                    onSeek((draftEnd - 150L).coerceAtLeast(draftStart))
                                }
                                TrimDragHandle.PLAYHEAD -> {
                                    onSeek(posMs.coerceIn(draftStart, draftEnd))
                                }
                                TrimDragHandle.NONE -> Unit
                            }
                        },
                        onDragEnd = { activeHandle = TrimDragHandle.NONE },
                        onDragCancel = { activeHandle = TrimDragHandle.NONE }
                    )
                }
        ) {
            val w = size.width
            val h = size.height
            val startX = (draftStart.toFloat() / totalMs).coerceIn(0f, 1f) * w
            val endX = (draftEnd.toFloat() / totalMs).coerceIn(0f, 1f) * w
            val playX = (playheadMs.toFloat() / totalMs).coerceIn(0f, 1f) * w
            val handleW = 14.dp.toPx()

            // Darken trimmed-out wings
            val scrim = Color(0xBB050911)
            if (startX > 0f) {
                drawRect(scrim, Offset.Zero, Size(startX, h))
            }
            if (endX < w) {
                drawRect(scrim, Offset(endX, 0f), Size(w - endX, h))
            }

            // Gold active trim frame
            drawRoundRect(
                color = TimelineTrimGold,
                topLeft = Offset(startX, 1.dp.toPx()),
                size = Size((endX - startX).coerceAtLeast(handleW), h - 2.dp.toPx()),
                cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                style = Stroke(width = 2.5.dp.toPx())
            )

            // Left trim handle bracket
            drawRoundRect(
                color = TimelineTrimGold,
                topLeft = Offset(startX, 0f),
                size = Size(handleW, h),
                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
            )
            drawLine(
                color = Color(0xFF0A0F18),
                start = Offset(startX + handleW * 0.5f, h * 0.30f),
                end = Offset(startX + handleW * 0.5f, h * 0.70f),
                strokeWidth = 2.dp.toPx()
            )

            // Right trim handle bracket
            val rightLeft = (endX - handleW).coerceAtLeast(startX + handleW)
            drawRoundRect(
                color = TimelineTrimGold,
                topLeft = Offset(rightLeft, 0f),
                size = Size(handleW, h),
                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
            )
            drawLine(
                color = Color(0xFF0A0F18),
                start = Offset(rightLeft + handleW * 0.5f, h * 0.30f),
                end = Offset(rightLeft + handleW * 0.5f, h * 0.70f),
                strokeWidth = 2.dp.toPx()
            )

            // Crisp white playhead needle
            drawLine(
                color = Color.White,
                start = Offset(playX, 0f),
                end = Offset(playX, h),
                strokeWidth = 2.5.dp.toPx()
            )
            drawCircle(
                color = Color.White,
                radius = 4.5.dp.toPx(),
                center = Offset(playX, 5.dp.toPx())
            )
        }
    }
}
