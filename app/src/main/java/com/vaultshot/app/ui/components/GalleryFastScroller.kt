package com.vaultshot.app.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val AUTO_HIDE_DELAY_MS = 1500L

@Composable
fun GalleryFastScroller(
    gridState: LazyGridState,
    itemCount: Int,
    headerItemCount: Int,
    labelForPhotoIndex: (Int) -> String,
    modifier: Modifier = Modifier,
    topInsetPadding: Dp = 8.dp,
    bottomInsetPadding: Dp = 12.dp
) {
    val canScrollVertically by remember(gridState) {
        derivedStateOf {
            gridState.canScrollForward || gridState.canScrollBackward
        }
    }
    val scrollFraction by remember(gridState) {
        derivedStateOf {
            val layoutInfo = gridState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val visibleItems = layoutInfo.visibleItemsInfo
            if (totalItems <= 1 || visibleItems.isEmpty()) return@derivedStateOf 0f
            if (!gridState.canScrollForward && gridState.canScrollBackward) return@derivedStateOf 1f
            if (!gridState.canScrollBackward) return@derivedStateOf 0f

            val first = visibleItems.first()
            val viewportHeight = (layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset).coerceAtLeast(1)
            val minWidth = visibleItems.minOf { it.size.width }
            val tileItem = visibleItems.firstOrNull { it.size.width <= minWidth + 4 } ?: first
            val rowHeight = tileItem.size.height.coerceAtLeast(1)
            val cols = visibleItems.count { it.row == tileItem.row }.coerceAtLeast(1)
            val estimatedVisibleItems = ((viewportHeight.toFloat() / rowHeight.toFloat()) * cols).roundToInt().coerceAtLeast(1)
            val maxScrollableIndex = (totalItems - estimatedVisibleItems).coerceAtLeast(1)
            val subProgress = (-first.offset.y.toFloat() / first.size.height.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
            ((first.index.toFloat() + subProgress) / maxScrollableIndex.toFloat()).coerceIn(0f, 1f)
        }
    }

    GalleryFastScrollerCore(
        itemCount = itemCount,
        headerItemCount = headerItemCount,
        isScrollInProgress = gridState.isScrollInProgress,
        canScrollVertically = canScrollVertically,
        scrollFraction = scrollFraction,
        labelForPhotoIndex = labelForPhotoIndex,
        onScrollToLayoutIndex = { index -> gridState.scrollToItem(index) },
        topInsetPadding = topInsetPadding,
        bottomInsetPadding = bottomInsetPadding,
        modifier = modifier
    )
}

@Composable
fun GalleryFastScroller(
    staggeredGridState: LazyStaggeredGridState,
    itemCount: Int,
    headerItemCount: Int,
    labelForPhotoIndex: (Int) -> String,
    modifier: Modifier = Modifier,
    topInsetPadding: Dp = 8.dp,
    bottomInsetPadding: Dp = 12.dp
) {
    val canScrollVertically by remember(staggeredGridState) {
        derivedStateOf {
            staggeredGridState.canScrollForward || staggeredGridState.canScrollBackward
        }
    }
    val scrollFraction by remember(staggeredGridState) {
        derivedStateOf {
            val layoutInfo = staggeredGridState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val visibleItems = layoutInfo.visibleItemsInfo
            if (totalItems <= 1 || visibleItems.isEmpty()) return@derivedStateOf 0f
            if (!staggeredGridState.canScrollForward && staggeredGridState.canScrollBackward) {
                return@derivedStateOf 1f
            }
            if (!staggeredGridState.canScrollBackward) return@derivedStateOf 0f

            val first = visibleItems.minByOrNull { it.index } ?: visibleItems.first()
            val viewportHeight = (layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset).coerceAtLeast(1)
            val avgHeight = (visibleItems.sumOf { it.size.height } / visibleItems.size).coerceAtLeast(1)
            val estimatedVisibleItems = ((viewportHeight.toFloat() / avgHeight.toFloat()) * 2f).roundToInt().coerceAtLeast(1)
            val maxScrollableIndex = (totalItems - estimatedVisibleItems).coerceAtLeast(1)
            val itemHeight = first.size.height.coerceAtLeast(1)
            val subProgress = (-first.offset.y.toFloat() / itemHeight.toFloat()).coerceIn(0f, 1f)
            ((first.index.toFloat() + subProgress) / maxScrollableIndex.toFloat()).coerceIn(0f, 1f)
        }
    }

    GalleryFastScrollerCore(
        itemCount = itemCount,
        headerItemCount = headerItemCount,
        isScrollInProgress = staggeredGridState.isScrollInProgress,
        canScrollVertically = canScrollVertically,
        scrollFraction = scrollFraction,
        labelForPhotoIndex = labelForPhotoIndex,
        onScrollToLayoutIndex = { index -> staggeredGridState.scrollToItem(index) },
        topInsetPadding = topInsetPadding,
        bottomInsetPadding = bottomInsetPadding,
        modifier = modifier
    )
}

@Composable
private fun GalleryFastScrollerCore(
    itemCount: Int,
    headerItemCount: Int,
    isScrollInProgress: Boolean,
    canScrollVertically: Boolean,
    scrollFraction: Float,
    labelForPhotoIndex: (Int) -> String,
    onScrollToLayoutIndex: suspend (Int) -> Unit,
    topInsetPadding: Dp,
    bottomInsetPadding: Dp,
    modifier: Modifier = Modifier
) {
    if (itemCount <= 0) return

    val density = LocalDensity.current
    val view = LocalView.current
    val coroutineScope = rememberCoroutineScope()

    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var isThumbVisible by remember { mutableStateOf(false) }
    var activeScrollJob by remember { mutableStateOf<Job?>(null) }
    var pendingLayoutIndex by remember { mutableIntStateOf(-1) }
    var lastJumpedLayoutIndex by remember { mutableIntStateOf(-1) }

    LaunchedEffect(isScrollInProgress, isDragging, canScrollVertically) {
        if (!canScrollVertically) {
            isThumbVisible = false
            isDragging = false
        } else if (isScrollInProgress || isDragging) {
            isThumbVisible = true
        } else if (isThumbVisible) {
            delay(AUTO_HIDE_DELAY_MS)
            isThumbVisible = false
        }
    }

    val thumbAlpha by animateFloatAsState(
        targetValue = if (isThumbVisible || isDragging) 1f else 0f,
        animationSpec = tween(durationMillis = if (isThumbVisible || isDragging) 130 else 300),
        label = "fast_scroller_alpha"
    )
    val thumbSlideOffsetPx by animateFloatAsState(
        targetValue = if (isThumbVisible || isDragging) 0f else with(density) { 28.dp.toPx() },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "fast_scroller_slide"
    )

    // Follow finger directly while dragging; follow LazyGridState only when not dragging
    val displayedFraction = if (isDragging) dragFraction else scrollFraction

    val dragPhotoIndex = remember(dragFraction, itemCount) {
        val maxPhotoIndex = (itemCount - 1).coerceAtLeast(0)
        (dragFraction * maxPhotoIndex).roundToInt().coerceIn(0, maxPhotoIndex)
    }
    val activeDateLabel = remember(isDragging, dragPhotoIndex, itemCount, labelForPhotoIndex) {
        if (isDragging && itemCount > 0) labelForPhotoIndex(dragPhotoIndex) else ""
    }

    // Subtle haptic tick whenever scrubbing crosses into a different month
    var lastHapticMonthLabel by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(isDragging, activeDateLabel) {
        if (!isDragging) {
            lastHapticMonthLabel = null
        } else if (activeDateLabel.isNotBlank()) {
            if (lastHapticMonthLabel != null && lastHapticMonthLabel != activeDateLabel) {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            lastHapticMonthLabel = activeDateLabel
        }
    }

    val thumbWidth by animateDpAsState(
        targetValue = if (isDragging) 34.dp else 28.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "fast_scroller_thumb_width"
    )
    val thumbHeight by animateDpAsState(
        targetValue = if (isDragging) 52.dp else 46.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "fast_scroller_thumb_height"
    )

    val latestOnScrollToLayoutIndex by rememberUpdatedState(onScrollToLayoutIndex)
    val latestHeaderItemCount by rememberUpdatedState(headerItemCount)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .zIndex(10f)
            .padding(top = topInsetPadding, bottom = bottomInsetPadding)
    ) {
        val trackHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val thumbHeightPx = with(density) { thumbHeight.toPx() }
        val scrollableTrackPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
        val thumbTopPx = (displayedFraction * scrollableTrackPx).roundToInt()
        val bubbleHeightApproxPx = with(density) { 40.dp.toPx() }

        val latestScrollableTrackPx by rememberUpdatedState(scrollableTrackPx)
        val latestThumbHeightPx by rememberUpdatedState(thumbHeightPx)

        fun fractionFromTouchY(touchY: Float): Float {
            val liveTrack = latestScrollableTrackPx
            val liveThumb = latestThumbHeightPx
            return ((touchY - liveThumb / 2f) / liveTrack).coerceIn(0f, 1f)
        }

        fun jumpToFraction(fraction: Float) {
            val clamped = fraction.coerceIn(0f, 1f)
            val maxPhotoIndex = (itemCount - 1).coerceAtLeast(0)
            val targetPhotoIndex = (clamped * maxPhotoIndex).roundToInt().coerceIn(0, maxPhotoIndex)
            val targetLayoutIndex = if (clamped <= 0.004f) {
                0
            } else {
                latestHeaderItemCount + targetPhotoIndex
            }
            if (targetLayoutIndex == lastJumpedLayoutIndex && activeScrollJob?.isActive != true) return
            pendingLayoutIndex = targetLayoutIndex
            if (activeScrollJob?.isActive == true) return
            activeScrollJob = coroutineScope.launch {
                while (pendingLayoutIndex >= 0) {
                    val nextIndex = pendingLayoutIndex
                    pendingLayoutIndex = -1
                    if (nextIndex != lastJumpedLayoutIndex) {
                        lastJumpedLayoutIndex = nextIndex
                        latestOnScrollToLayoutIndex(nextIndex)
                    }
                }
            }
        }

        // Floating Month & Year pill to the left of the thumb (shown only while actively dragging)
        if (isDragging && activeDateLabel.isNotBlank()) {
            val bubbleTopPx = (
                thumbTopPx + (thumbHeightPx - bubbleHeightApproxPx) / 2f
            ).roundToInt().coerceIn(
                0,
                (trackHeightPx - bubbleHeightApproxPx).roundToInt().coerceAtLeast(0)
            )

            Surface(
                shape = RoundedCornerShape(
                    topStart = 24.dp,
                    bottomStart = 24.dp,
                    topEnd = 24.dp,
                    bottomEnd = 8.dp
                ),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                border = BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                ),
                shadowElevation = 6.dp,
                tonalElevation = 4.dp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = thumbWidth + 16.dp)
                    .offset { IntOffset(x = 0, y = bubbleTopPx) }
                    .testTag("gallery_fast_scroller_date_bubble")
            ) {
                Text(
                    text = activeDateLabel,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
        }

        // Visual fast-scroll thumb on the right edge
        if (thumbAlpha > 0.01f) {
            Surface(
                shape = RoundedCornerShape(
                    topStart = 22.dp,
                    bottomStart = 22.dp,
                    topEnd = 6.dp,
                    bottomEnd = 6.dp
                ),
                color = if (isDragging) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.94f)
                },
                contentColor = if (isDragging) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isDragging) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                    }
                ),
                shadowElevation = if (isDragging) 8.dp else 4.dp,
                tonalElevation = if (isDragging) 6.dp else 3.dp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 2.dp)
                    .offset { IntOffset(x = 0, y = thumbTopPx) }
                    .graphicsLayer {
                        alpha = thumbAlpha
                        translationX = thumbSlideOffsetPx
                    }
                    .width(thumbWidth)
                    .height(thumbHeight)
                    .testTag("gallery_fast_scroller_thumb")
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize()
                ) {
                    Icon(
                        imageVector = Icons.Rounded.UnfoldMore,
                        contentDescription = "Fast scroll timeline handle",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // Invisible 48dp right-edge touch overlay on top (zIndex 10f) so it always wins touches over the grid
        if (canScrollVertically && (isThumbVisible || isDragging)) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(48.dp)
                    .zIndex(10f)
                    .testTag("gallery_fast_scroller_track")
                    .pointerInput(itemCount) {
                        detectVerticalDragGestures(
                            onDragStart = { startOffset ->
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                isDragging = true
                                val fraction = fractionFromTouchY(startOffset.y)
                                dragFraction = fraction
                                jumpToFraction(fraction)
                            },
                            onDragEnd = {
                                isDragging = false
                                lastJumpedLayoutIndex = -1
                            },
                            onDragCancel = {
                                isDragging = false
                                lastJumpedLayoutIndex = -1
                            },
                            onVerticalDrag = { change, _ ->
                                change.consume()
                                val fraction = fractionFromTouchY(change.position.y)
                                dragFraction = fraction
                                jumpToFraction(fraction)
                            }
                        )
                    }
                    .pointerInput(itemCount) {
                        detectTapGestures(
                            onTap = { tapOffset ->
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                val fraction = fractionFromTouchY(tapOffset.y)
                                dragFraction = fraction
                                jumpToFraction(fraction)
                            }
                        )
                    }
            )
        }
    }
}
