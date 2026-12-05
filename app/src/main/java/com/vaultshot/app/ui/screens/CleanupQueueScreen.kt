package com.vaultshot.app.ui.screens

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoDelete
import androidx.compose.material.icons.rounded.BookmarkAdded
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.ui.components.CategoryBadgePill
import com.vaultshot.app.ui.theme.SafeExpiryColor
import com.vaultshot.app.ui.theme.UrgentExpiryColor
import com.vaultshot.app.ui.util.DateFormatters
import com.vaultshot.app.ui.viewmodel.CleanupQueueViewModel
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@Composable
fun CleanupQueueScreen(
    viewModel: CleanupQueueViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val batchDeleteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.onBatchDeleteResult(result.resultCode == Activity.RESULT_OK)
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    fun triggerBatchDelete() {
        viewModel.requestBatchDelete { sender ->
            batchDeleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("cleanup_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                    Column {
                        Text(
                            text = "Cleanup Queue",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        val subtitle = when {
                            uiState.deck.isNotEmpty() -> "${uiState.deck.size} left to review • Swipe left to trash, right to keep"
                            uiState.queuedForDelete.isNotEmpty() -> "Ready to clear ${uiState.queuedForDelete.size} item${if (uiState.queuedForDelete.size == 1) "" else "s"}"
                            else -> "All temporary items reviewed"
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (uiState.scheduledCount > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = uiState.includeUpcoming,
                        onClick = { viewModel.toggleIncludeUpcoming() },
                        label = {
                            Text(
                                text = "Include upcoming timers (${uiState.scheduledCount})",
                                style = MaterialTheme.typography.labelMedium
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Schedule,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        modifier = Modifier.testTag("cleanup_include_upcoming_chip")
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                val topItem = uiState.deck.firstOrNull()
                val nextItem = uiState.deck.getOrNull(1)

                if (topItem != null) {
                    val density = LocalDensity.current
                    val swipeThresholdPx = with(density) { 115.dp.toPx() }
                    val flyOutDistancePx = with(density) { 520.dp.toPx() }

                    key(topItem.id) {
                        val offsetX = remember { Animatable(0f) }

                        fun animateAndCommit(toRight: Boolean) {
                            scope.launch {
                                offsetX.animateTo(
                                    targetValue = if (toRight) flyOutDistancePx else -flyOutDistancePx,
                                    animationSpec = tween(durationMillis = 190)
                                )
                                if (toRight) {
                                    viewModel.swipeRightKeep(topItem)
                                } else {
                                    viewModel.swipeLeftTrash(topItem)
                                }
                            }
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 520.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                if (nextItem != null) {
                                    CleanupPreviewCard(
                                        item = nextItem,
                                        dragProgress = 0f,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .scale(0.94f)
                                            .alpha(0.55f)
                                            .offset(y = 14.dp)
                                    )
                                }

                                val dragFraction = (offsetX.value / swipeThresholdPx).coerceIn(-1f, 1f)
                                CleanupPreviewCard(
                                    item = topItem,
                                    dragProgress = dragFraction,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                                        .rotate((offsetX.value / 28f).coerceIn(-16f, 16f))
                                        .pointerInput(topItem.id) {
                                            detectHorizontalDragGestures(
                                                onDragEnd = {
                                                    scope.launch {
                                                        when {
                                                            offsetX.value <= -swipeThresholdPx -> animateAndCommit(toRight = false)
                                                            offsetX.value >= swipeThresholdPx -> animateAndCommit(toRight = true)
                                                            else -> offsetX.animateTo(
                                                                targetValue = 0f,
                                                                animationSpec = spring(
                                                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                                                    stiffness = Spring.StiffnessMedium
                                                                )
                                                            )
                                                        }
                                                    }
                                                },
                                                onDragCancel = {
                                                    scope.launch {
                                                        offsetX.animateTo(0f, spring())
                                                    }
                                                },
                                                onHorizontalDrag = { change, dragAmount ->
                                                    change.consume()
                                                    scope.launch {
                                                        offsetX.snapTo(offsetX.value + dragAmount)
                                                    }
                                                }
                                            )
                                        }
                                        .testTag("cleanup_active_card")
                                )
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    FilledTonalIconButton(
                                        onClick = { animateAndCommit(toRight = false) },
                                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                                            containerColor = MaterialTheme.colorScheme.errorContainer,
                                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                                        ),
                                        modifier = Modifier
                                            .size(62.dp)
                                            .testTag("cleanup_swipe_trash_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "Trash item",
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "Trash",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }

                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    FilledTonalIconButton(
                                        onClick = { viewModel.undoLast() },
                                        enabled = uiState.canUndo,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("cleanup_undo_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.Undo,
                                            contentDescription = "Undo last swipe",
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "Undo",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    FilledTonalIconButton(
                                        onClick = { animateAndCommit(toRight = true) },
                                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                                            containerColor = SafeExpiryColor.copy(alpha = 0.2f),
                                            contentColor = SafeExpiryColor
                                        ),
                                        modifier = Modifier
                                            .size(62.dp)
                                            .testTag("cleanup_swipe_keep_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.BookmarkAdded,
                                            contentDescription = "Keep permanently",
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "Keep",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = SafeExpiryColor
                                    )
                                }
                            }
                        }
                    }
                } else if (uiState.queuedForDelete.isNotEmpty()) {
                    CleanupConfirmBatchView(
                        count = uiState.queuedForDelete.size,
                        bytesToFree = uiState.queuedBytes,
                        isDeleting = uiState.isDeleting,
                        canUndo = uiState.canUndo,
                        onConfirmDelete = { triggerBatchDelete() },
                        onUndo = { viewModel.undoLast() }
                    )
                } else {
                    CleanupFinishedView(
                        totalDeleted = uiState.totalDeletedCount,
                        totalFreedBytes = uiState.totalFreedBytes,
                        canUndo = uiState.canUndo,
                        onUndo = { viewModel.undoLast() },
                        onDone = onNavigateBack
                    )
                }
            }

            AnimatedVisibility(visible = uiState.queuedForDelete.isNotEmpty() && uiState.deck.isNotEmpty()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${uiState.queuedForDelete.size} queued for trash",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Frees ${DateFormatters.formatStorageMb(uiState.queuedBytes)} from device",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(
                            onClick = { triggerBatchDelete() },
                            enabled = !uiState.isDeleting,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier.testTag("cleanup_commit_delete_button")
                        ) {
                            if (uiState.isDeleting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onError
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteSweep,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Delete Batch")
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
                .padding(bottom = 12.dp)
        )
    }
}

@Composable
private fun CleanupPreviewCard(
    item: ScreenshotEntity,
    dragProgress: Float,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isReadyNow = remember(item.selfDestructAtMillis) { item.isReadyForCleanup() }
    val countdownText = remember(item.selfDestructAtMillis) {
        DateFormatters.formatSelfDestructCountdown(item.effectiveCleanupAtMillis)
    }
    val sizeText = remember(item.fileSizeBytes) {
        if (item.fileSizeBytes > 0L) DateFormatters.formatStorageMb(item.fileSizeBytes) else null
    }

    val borderColor = when {
        dragProgress < -0.15f -> UrgentExpiryColor.copy(alpha = (abs(dragProgress)).coerceIn(0.3f, 1f))
        dragProgress > 0.15f -> SafeExpiryColor.copy(alpha = dragProgress.coerceIn(0.3f, 1f))
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Card(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ),
        border = BorderStroke(if (abs(dragProgress) > 0.15f) 2.dp else 1.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(item.previewUri)
                    .crossfade(true)
                    .build(),
                contentDescription = item.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xCC0A0F18), Color.Transparent)
                        )
                    )
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color(0xE60A0F18), Color(0xFA0A0F18))
                        )
                    )
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopStart)
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (isReadyNow) UrgentExpiryColor.copy(alpha = 0.9f) else Color(0xCC111827)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoDelete,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = item.lifespanEnum.label,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (item.isVideo && (item.durationMillis ?: 0L) > 0L) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color(0xCC111827)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = DateFormatters.formatDuration(item.durationMillis ?: 0L),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White
                                )
                            }
                        }
                    }

                    if (sizeText != null) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color(0xCC111827)
                        ) {
                            Text(
                                text = sizeText,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }

            if (dragProgress < -0.15f) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = UrgentExpiryColor.copy(alpha = 0.92f),
                    border = BorderStroke(2.dp, Color.White),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 64.dp, end = 22.dp)
                        .rotate(10f)
                        .alpha(abs(dragProgress).coerceIn(0f, 1f))
                ) {
                    Text(
                        text = "TRASH",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }

            if (dragProgress > 0.15f) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = SafeExpiryColor.copy(alpha = 0.92f),
                    border = BorderStroke(2.dp, Color.White),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(top = 64.dp, start = 22.dp)
                        .rotate(-10f)
                        .alpha(dragProgress.coerceIn(0f, 1f))
                ) {
                    Text(
                        text = "KEEP FOREVER",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomStart)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CategoryBadgePill(category = item.categoryEnum)
                    Text(
                        text = countdownText,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (isReadyNow) UrgentExpiryColor else Color(0xFFE5E7EB)
                    )
                }

                Text(
                    text = item.aiSummary,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = "${item.displayName} • ${DateFormatters.formatShortDate(item.capturedAtMillis)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFB8C2CC),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun CleanupConfirmBatchView(
    count: Int,
    bytesToFree: Long,
    isDeleting: Boolean,
    canUndo: Boolean,
    onConfirmDelete: () -> Unit,
    onUndo: () -> Unit
) {
    Column(
        modifier = Modifier
            .widthIn(max = 380.dp)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.errorContainer,
            modifier = Modifier.size(76.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.DeleteSweep,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(36.dp)
                )
            }
        }

        Text(
            text = "Ready to Free ${DateFormatters.formatStorageMb(bytesToFree)}",
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center
        )

        Text(
            text = "You marked $count temporary item${if (count == 1) "" else "s"} for deletion. Android will ask you once to confirm deleting them from your gallery.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Button(
            onClick = onConfirmDelete,
            enabled = !isDeleting,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("cleanup_confirm_batch_button")
        ) {
            if (isDeleting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onError
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.DeleteSweep,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Delete $count Item${if (count == 1) "" else "s"} (${DateFormatters.formatStorageMb(bytesToFree)})")
            }
        }

        if (canUndo) {
            OutlinedButton(
                onClick = onUndo,
                enabled = !isDeleting,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Undo,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Undo Last Swipe")
            }
        }
    }
}

@Composable
private fun CleanupFinishedView(
    totalDeleted: Int,
    totalFreedBytes: Long,
    canUndo: Boolean,
    onUndo: () -> Unit,
    onDone: () -> Unit
) {
    Column(
        modifier = Modifier
            .widthIn(max = 360.dp)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = SafeExpiryColor.copy(alpha = 0.16f),
            modifier = Modifier.size(76.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = SafeExpiryColor,
                    modifier = Modifier.size(38.dp)
                )
            }
        }

        Text(
            text = if (totalDeleted > 0) "Storage Cleared!" else "Queue All Clear",
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center
        )

        Text(
            text = if (totalDeleted > 0) {
                "Cleared $totalDeleted item${if (totalDeleted == 1) "" else "s"} and freed ${DateFormatters.formatStorageMb(totalFreedBytes)}."
            } else {
                "No expired or temporary screenshots are waiting to be cleaned up right now."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Button(
            onClick = onDone,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .testTag("cleanup_done_button")
        ) {
            Text("Done")
        }

        if (canUndo) {
            OutlinedButton(
                onClick = onUndo,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Undo,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Undo Last Keep")
            }
        }
    }
}
