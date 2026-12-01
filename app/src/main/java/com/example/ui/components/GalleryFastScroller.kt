package com.example.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.abs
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
            val maxScrollableIndex = (totalItems - visibleItems.size).coerceAtLeast(1)
            val itemHeight = first.size.height.coerceAtLeast(1)
            val subProgress = (-first.offset.y.toFloat() / itemHeight.toFloat()).coerceIn(0f, 1f)
            ((first.index.toFloat() + subProgress) / maxScrollableIndex.toFloat()).coerceIn(0f, 1f)
        }
    }

    GalleryFastScrollerCore(
        itemCount = itemCount,
        headerItemCount = headerItemCount,
        isScrollInProgress = gridState.isScrollInProgress,
        canScrollVertically = canScrollVertically,
        firstVisibleItemIndex = gridState.firstVisibleItemIndex,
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
            val maxScrollableIndex = (totalItems - visibleItems.size).coerceAtLeast(1)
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
        firstVisibleItemIndex = staggeredGridState.firstVisibleItemIndex,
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
    firstVisibleItemIndex: Int,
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

    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var isThumbVisible by remember { mutableStateOf(false) }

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

    val displayedFraction = if (isDragging) dragFraction else scrollFraction

    val dragTargetLayoutIndex = remember(isDragging, dragFraction, itemCount, headerItemCount) {
        if (!isDragging) return@remember -1
        val maxPhotoIndex = (itemCount - 1).coerceAtLeast(0)
        if (dragFraction <= 0.004f) {
            0
        } else {
            headerItemCount + (dragFraction * maxPhotoIndex).roundToInt().coerceIn(0, maxPhotoIndex)
        }
    }

    val latestOnScrollToLayoutIndex by rememberUpdatedState(onScrollToLayoutIndex)
    LaunchedEffect(isDragging, dragTargetLayoutIndex) {
        if (isDragging && dragTargetLayoutIndex >= 0) {
            latestOnScrollToLayoutIndex(dragTargetLayoutIndex)
        }
    }

    val visiblePhotoIndex = (firstVisibleItemIndex - headerItemCount)
        .coerceIn(0, (itemCount - 1).coerceAtLeast(0))
    val activeDateLabel = remember(visiblePhotoIndex, itemCount, labelForPhotoIndex) {
        if (itemCount > 0) labelForPhotoIndex(visiblePhotoIndex) else ""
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

    val latestDisplayedFraction by rememberUpdatedState(displayedFraction)
    val latestCanInteract by rememberUpdatedState(canScrollVertically && (isThumbVisible || isDragging))

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(top = topInsetPadding, bottom = bottomInsetPadding)
    ) {
        val trackHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val thumbHeightPx = with(density) { thumbHeight.toPx() }
        val scrollableTrackPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
        val thumbTopPx = (displayedFraction * scrollableTrackPx).roundToInt()
        val grabTolerancePx = with(density) { 44.dp.toPx() }
        val bubbleHeightApproxPx = with(density) { 40.dp.toPx() }

        val latestScrollableTrackPx by rememberUpdatedState(scrollableTrackPx)
        val latestThumbHeightPx by rememberUpdatedState(thumbHeightPx)
        val latestGrabTolerancePx by rememberUpdatedState(grabTolerancePx)

        // Right-edge 48dp touch zone that only grabs touches near the visible thumb
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(48.dp)
                .testTag("gallery_fast_scroller_track")
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (!latestCanInteract) return@awaitEachGesture

                        val currentFraction = latestDisplayedFraction
                        val currentTrackPx = latestScrollableTrackPx
                        val currentThumbPx = latestThumbHeightPx
                        val thumbCenterY = currentFraction * currentTrackPx + currentThumbPx / 2f
                        if (abs(down.position.y - thumbCenterY) > latestGrabTolerancePx) {
                            return@awaitEachGesture
                        }

                        down.consume()
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        dragFraction = ((down.position.y - currentThumbPx / 2f) / currentTrackPx)
                            .coerceIn(0f, 1f)
                        isDragging = true

                        val pointerId = down.id
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == pointerId }
                                    ?: event.changes.firstOrNull()
                                    ?: break
                                if (!change.pressed) {
                                    change.consume()
                                    break
                                }
                                if (change.positionChange().y != 0f) {
                                    change.consume()
                                    val liveTrackPx = latestScrollableTrackPx
                                    val liveThumbPx = latestThumbHeightPx
                                    dragFraction = ((change.position.y - liveThumbPx / 2f) / liveTrackPx)
                                        .coerceIn(0f, 1f)
                                }
                            }
                        } finally {
                            isDragging = false
                        }
                    }
                }
        )

        // Floating Month & Year pill to the left of the thumb (shown only while actively dragging)
        if (isDragging && activeDateLabel.isNotBlank()) {
            val bubbleTopPx = (
                thumbTopPx + (thumbHeightPx - bubbleHeightApproxPx) / 2f
            ).roundToInt().coerceIn(0, (trackHeightPx - bubbleHeightApproxPx).roundToInt().coerceAtLeast(0))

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

        // Sleek draggable fast-scroll thumb on the right edge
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
    }
}
