package com.vaultshot.app.ui.screens

import android.app.Activity
import android.net.Uri
import android.view.LayoutInflater
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoDelete
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FilterNone
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Swipe
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.vaultshot.app.R
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.domain.cleanup.DuplicateGroup
import com.vaultshot.app.domain.cleanup.SmartCleanupCandidate
import com.vaultshot.app.domain.cleanup.SmartCleanupGroup
import com.vaultshot.app.domain.media.VaultShotImagePipeline
import com.vaultshot.app.ui.navigation.LocalBottomNavContentPadding
import com.vaultshot.app.ui.theme.SafeExpiryColor
import com.vaultshot.app.ui.theme.SoonExpiryColor
import com.vaultshot.app.ui.theme.UrgentExpiryColor
import com.vaultshot.app.ui.util.DateFormatters
import com.vaultshot.app.ui.viewmodel.CleanupSectionTab
import com.vaultshot.app.ui.viewmodel.CleanupUiState
import com.vaultshot.app.ui.viewmodel.CleanupViewModel
import com.vaultshot.app.ui.viewmodel.SwipeCleanScope
import kotlin.math.abs
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun CleanupScreen(
    viewModel: CleanupViewModel,
    onNavigateBack: (() -> Unit)? = null,
    onItemClick: (Long, List<Long>) -> Unit = { _, _ -> },
    onOpenTrash: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val bottomNavPadding = LocalBottomNavContentPadding.current

    val trashIntentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.onTrashIntentResult(result.resultCode == Activity.RESULT_OK)
    }

    val manageMediaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshManageMediaPermission()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshManageMediaPermission()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage ?: return@LaunchedEffect
        val canUndo = uiState.canUndoLastTrash
        viewModel.clearSnackbar()
        if (canUndo) {
            val result = withTimeoutOrNull(4_000L) {
                snackbarHostState.showSnackbar(
                    message = msg,
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Indefinite
                )
            }
            if (result == SnackbarResult.ActionPerformed) {
                viewModel.undoLastTrash()
            } else {
                snackbarHostState.currentSnackbarData?.dismiss()
            }
        } else {
            snackbarHostState.showSnackbar(msg)
        }
    }

    fun launchIntentSender(sender: android.content.IntentSender) {
        trashIntentLauncher.launch(IntentSenderRequest.Builder(sender).build())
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
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (onNavigateBack != null) 8.dp else 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (onNavigateBack != null) {
                        IconButton(
                            onClick = onNavigateBack,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("cleanup_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.smart_cleanup_back_desc)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Cleanup Studio",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subtitle = when (uiState.selectedTab) {
                            CleanupSectionTab.SMART_JUNK ->
                                "Expired codes, old passes & throwaway screenshots"
                            CleanupSectionTab.DUPLICATES ->
                                "Exact duplicate copies"
                            CleanupSectionTab.SWIPE_CLEAN ->
                                "Swipe Left to Trash • Swipe Right to Keep"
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

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    when (uiState.selectedTab) {
                        CleanupSectionTab.SMART_JUNK -> {
                            if (uiState.smartFoundCount > 0) {
                                TextButton(
                                    onClick = {
                                        if (uiState.smartAllChecked) {
                                            viewModel.clearAllSmartJunkChecks()
                                        } else {
                                            viewModel.selectAllSmartJunk()
                                        }
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("smart_cleanup_toggle_all_button")
                                ) {
                                    Text(if (uiState.smartAllChecked) "Uncheck All" else "Check All")
                                }
                            }
                        }

                        CleanupSectionTab.DUPLICATES -> {
                            if (uiState.duplicateGroups.isNotEmpty()) {
                                TextButton(
                                    onClick = { viewModel.resetDuplicateSelectionToOldestOnly() },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("duplicates_reset_selection_button")
                                ) {
                                    Text("Keep Oldest")
                                }
                            }
                        }

                        CleanupSectionTab.SWIPE_CLEAN -> {
                            if (onOpenTrash != null) {
                                IconButton(
                                    onClick = onOpenTrash,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("cleanup_open_trash_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = "Open Trash"
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // One-time silent system Trash permission banner if MANAGE_MEDIA is not granted
            if (!uiState.canManageMedia && !uiState.dismissedManageMediaBanner) {
                ManageMediaPermissionBanner(
                    onEnableClick = {
                        runCatching {
                            manageMediaLauncher.launch(viewModel.createManageMediaIntent())
                        }
                    },
                    onDismissClick = { viewModel.dismissManageMediaBanner() },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            // 3 Top Segmented Tabs
            CleanupSegmentedTabRow(
                selectedTab = uiState.selectedTab,
                smartCount = uiState.smartFoundCount,
                duplicateExtrasCount = uiState.totalDuplicateExtrasCount,
                swipeDeckCount = uiState.swipeDeck.size,
                onSelectTab = { viewModel.selectTab(it) },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )

            // Active Section Content
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when (uiState.selectedTab) {
                    CleanupSectionTab.SMART_JUNK -> {
                        SmartJunkSection(
                            uiState = uiState,
                            bottomNavPadding = bottomNavPadding,
                            onToggleChecked = { viewModel.toggleSmartJunkChecked(it) },
                            onKeepItem = { viewModel.keepSmartJunkItem(it) },
                            onCleanChecked = {
                                viewModel.requestCleanSmartJunk(::launchIntentSender)
                            },
                            onItemClick = onItemClick
                        )
                    }

                    CleanupSectionTab.DUPLICATES -> {
                        ExactDuplicatesSection(
                            uiState = uiState,
                            bottomNavPadding = bottomNavPadding,
                            onToggleDuplicate = { itemId, isOldest ->
                                viewModel.toggleDuplicateSelection(itemId, isOldest)
                            },
                            onCleanAllDuplicates = {
                                viewModel.requestCleanAllDuplicates(::launchIntentSender)
                            },
                            onCleanSelectedDuplicates = {
                                viewModel.requestCleanSelectedDuplicates(::launchIntentSender)
                            },
                            onItemClick = onItemClick
                        )
                    }

                    CleanupSectionTab.SWIPE_CLEAN -> {
                        SwipeCleanSection(
                            uiState = uiState,
                            bottomNavPadding = bottomNavPadding,
                            onSelectScope = { viewModel.selectSwipeScope(it) },
                            onSelectMonth = { viewModel.selectSwipeMonth(it) },
                            onSelectFolder = { viewModel.selectSwipeFolder(it) },
                            onReshuffle = { viewModel.reshuffleRandomMix() },
                            onSwipeTrash = { item ->
                                viewModel.swipeTrashCard(item, ::launchIntentSender)
                            },
                            onSwipeKeep = { item ->
                                viewModel.swipeKeepCard(item)
                            },
                            onUndoSwipe = { viewModel.undoLastSwipe() },
                            onResetDeck = { viewModel.resetSwipeCleanDeck() },
                            onInspectItem = { item ->
                                onItemClick(item.id, uiState.swipeDeck.map { it.id })
                            }
                        )
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = 16.dp + bottomNavPadding
                )
        )
    }
}

@Composable
private fun CleanupSegmentedTabRow(
    selectedTab: CleanupSectionTab,
    smartCount: Int,
    duplicateExtrasCount: Int,
    swipeDeckCount: Int,
    onSelectTab: (CleanupSectionTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("cleanup_segmented_tabs"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CleanupSectionTab.entries.forEach { tab ->
                val selected = tab == selectedTab
                val countBadge = when (tab) {
                    CleanupSectionTab.SMART_JUNK -> smartCount
                    CleanupSectionTab.DUPLICATES -> duplicateExtrasCount
                    CleanupSectionTab.SWIPE_CLEAN -> swipeDeckCount
                }
                val tabTag = when (tab) {
                    CleanupSectionTab.SMART_JUNK -> "cleanup_tab_smart_junk"
                    CleanupSectionTab.DUPLICATES -> "cleanup_tab_duplicates"
                    CleanupSectionTab.SWIPE_CLEAN -> "cleanup_tab_swipe_clean"
                }
                val bgColor by animateColorAsState(
                    targetValue = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        Color.Transparent
                    },
                    label = "cleanup_tab_bg"
                )
                val contentColor by animateColorAsState(
                    targetValue = if (selected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    label = "cleanup_tab_content"
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = bgColor,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelectTab(tab) }
                        .testTag(tabTag)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (countBadge > 0) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHighest
                                },
                                modifier = Modifier.widthIn(min = 22.dp)
                            ) {
                                Text(
                                    text = if (countBadge > 99) "99+" else countBadge.toString(),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 10.sp
                                    ),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    softWrap = false,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// =============================================================================
// 1. SMART JUNK SECTION
// =============================================================================

@Composable
private fun SmartJunkSection(
    uiState: CleanupUiState,
    bottomNavPadding: androidx.compose.ui.unit.Dp,
    onToggleChecked: (Long) -> Unit,
    onKeepItem: (Long) -> Unit,
    onCleanChecked: () -> Unit,
    onItemClick: (Long, List<Long>) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (uiState.isScanningSmartJunk) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        if (uiState.smartFoundCount == 0 && !uiState.isScanningSmartJunk) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(bottom = bottomNavPadding),
                contentAlignment = Alignment.Center
            ) {
                CleanupEmptyStateCard(
                    icon = Icons.Rounded.CheckCircle,
                    title = stringResource(R.string.smart_cleanup_empty_title),
                    subtitle = if (uiState.totalTrashedCount > 0) {
                        "Moved ${uiState.totalTrashedCount} item${if (uiState.totalTrashedCount == 1) "" else "s"} " +
                            "(${DateFormatters.formatStorageMb(uiState.totalTrashedBytes)}) to Trash."
                    } else {
                        stringResource(R.string.smart_cleanup_empty_subtitle)
                    }
                )
            }
        } else {
            val grouped = uiState.smartGroupedCandidates
            val orderedIds = remember(uiState.smartResult.candidates) {
                uiState.smartResult.candidates.map { it.entity.id }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 600.dp)
                        .fillMaxSize()
                ) {
                    if (uiState.smartFoundCount > 0) {
                        SmartJunkSummaryCard(
                            totalFoundCount = uiState.smartFoundCount,
                            totalReclaimableBytes = uiState.smartReclaimableBytes,
                            checkedCount = uiState.smartCheckedCount,
                            checkedBytes = uiState.smartCheckedBytes,
                            isCleaning = uiState.isWorking,
                            onCleanAll = onCleanChecked,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                    }

                    LazyColumn(
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 8.dp,
                            bottom = 28.dp + bottomNavPadding
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .testTag("smart_cleanup_list")
                    ) {
                        grouped.forEach { (group, candidates) ->
                            item(key = "header_${group.name}") {
                                SmartJunkGroupHeader(
                                    group = group,
                                    candidates = candidates,
                                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                                )
                            }
                            items(
                                items = candidates,
                                key = { candidate -> candidate.entity.id }
                            ) { candidate ->
                                SmartJunkCandidateCard(
                                    candidate = candidate,
                                    checked = uiState.isSmartChecked(candidate.entity.id),
                                    onToggleChecked = { onToggleChecked(candidate.entity.id) },
                                    onKeep = { onKeepItem(candidate.entity.id) },
                                    onOpenDetail = { onItemClick(candidate.entity.id, orderedIds) }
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
private fun SmartJunkSummaryCard(
    totalFoundCount: Int,
    totalReclaimableBytes: Long,
    checkedCount: Int,
    checkedBytes: Long,
    isCleaning: Boolean,
    onCleanAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val totalItemLabel = if (totalFoundCount == 1) "1 item" else "$totalFoundCount items"
    val totalMbLabel = DateFormatters.formatStorageMb(totalReclaimableBytes)
    val selectedMbLabel = DateFormatters.formatStorageMb(checkedBytes)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("smart_cleanup_summary_card"),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "$totalItemLabel • $totalMbLabel",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("smart_cleanup_summary_metrics")
                    )
                    Text(
                        text = if (checkedCount < totalFoundCount) {
                            "$checkedCount of $totalFoundCount selected • $selectedMbLabel reclaimable"
                        } else {
                            stringResource(R.string.smart_cleanup_recovery_note)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.CleaningServices,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.75f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = null,
                        tint = SafeExpiryColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Favorites, Lockbox, People & Pets, Camera photos & important docs are protected",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Button(
                onClick = onCleanAll,
                enabled = checkedCount > 0 && !isCleaning,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 50.dp)
                    .testTag("smart_cleanup_clean_all_button")
            ) {
                if (isCleaning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.size(10.dp))
                    Text("Moving to Trash…")
                } else {
                    Icon(
                        imageVector = Icons.Rounded.DeleteSweep,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    val buttonLabel = if (checkedCount == totalFoundCount || checkedCount == 0) {
                        stringResource(R.string.smart_cleanup_clean_all_button)
                    } else {
                        "Clean $checkedCount Selected (Move to Trash)"
                    }
                    Text(
                        text = buttonLabel,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

@Composable
private fun SmartJunkGroupHeader(
    group: SmartCleanupGroup,
    candidates: List<SmartCleanupCandidate>,
    modifier: Modifier = Modifier
) {
    val groupBytes = candidates.sumOf { it.entity.fileSizeBytes.coerceAtLeast(0L) }
    val groupColor = smartGroupAccentColor(group)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("smart_cleanup_group_${group.name.lowercase()}"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = smartGroupIcon(group),
                contentDescription = null,
                tint = groupColor,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = group.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Text(
                text = "${candidates.size} • ${DateFormatters.formatStorageMb(groupBytes)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun SmartJunkCandidateCard(
    candidate: SmartCleanupCandidate,
    checked: Boolean,
    onToggleChecked: () -> Unit,
    onKeep: () -> Unit,
    onOpenDetail: () -> Unit
) {
    val context = LocalContext.current
    val item = candidate.entity
    val accentColor = smartGroupAccentColor(candidate.group)

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        border = BorderStroke(
            width = if (checked) 1.dp else 0.75.dp,
            color = if (checked) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("smart_cleanup_item_${item.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleChecked)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable(onClick = onOpenDetail)
            ) {
                val thumbPx = with(LocalDensity.current) { 72.dp.roundToPx() }
                val thumbRequest = remember(item.previewUri, thumbPx, item.isVideo) {
                    VaultShotImagePipeline.buildThumbnailRequest(
                        context = context,
                        uri = item.previewUri,
                        widthPx = thumbPx,
                        heightPx = thumbPx,
                        isVideo = item.isVideo
                    )
                }
                AsyncImage(
                    model = thumbRequest,
                    contentDescription = item.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = accentColor.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = candidate.cleanupReason,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = accentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                            .testTag("smart_cleanup_reason_${item.id}")
                    )
                }

                val sizeText = if (item.fileSizeBytes > 0L) {
                    DateFormatters.formatStorageMb(item.fileSizeBytes)
                } else {
                    "Unknown size"
                }
                Text(
                    text = "$sizeText • ${DateFormatters.formatShortDate(item.capturedAtMillis)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Box(
                    modifier = Modifier.size(48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { onToggleChecked() },
                        modifier = Modifier.testTag("smart_cleanup_checkbox_${item.id}")
                    )
                }

                OutlinedButton(
                    onClick = onKeep,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("smart_cleanup_keep_${item.id}")
                ) {
                    Text(
                        text = stringResource(R.string.smart_cleanup_keep_button),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }
}

// =============================================================================
// 2. DUPLICATES (EXACT ONLY) SECTION
// =============================================================================

@Composable
private fun ExactDuplicatesSection(
    uiState: CleanupUiState,
    bottomNavPadding: androidx.compose.ui.unit.Dp,
    onToggleDuplicate: (Long, Boolean) -> Unit,
    onCleanAllDuplicates: () -> Unit,
    onCleanSelectedDuplicates: () -> Unit,
    onItemClick: (Long, List<Long>) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (uiState.isScanningDuplicates) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Scanning for exact duplicate files…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        if (uiState.duplicateGroups.isEmpty() && !uiState.isScanningDuplicates) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(bottom = bottomNavPadding),
                contentAlignment = Alignment.Center
            ) {
                CleanupEmptyStateCard(
                    icon = Icons.Rounded.FilterNone,
                    title = "No Exact Duplicates Found",
                    subtitle = "No exact duplicate files found in your vault."
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 600.dp)
                        .fillMaxSize()
                ) {
                    if (uiState.duplicateGroups.isNotEmpty()) {
                        ExactDuplicatesSummaryCard(
                            setCount = uiState.duplicateGroups.size,
                            totalExtrasCount = uiState.totalDuplicateExtrasCount,
                            totalReclaimableBytes = uiState.totalDuplicateReclaimableBytes,
                            selectedCount = uiState.duplicateSelectedCount,
                            selectedBytes = uiState.duplicateSelectedBytesToFree,
                            isCleaning = uiState.isWorking,
                            onCleanAllDuplicates = onCleanAllDuplicates,
                            onCleanSelectedDuplicates = onCleanSelectedDuplicates,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                    }

                    LazyColumn(
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 8.dp,
                            bottom = 28.dp + bottomNavPadding
                        ),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .testTag("duplicates_list")
                    ) {
                        itemsIndexed(
                            items = uiState.duplicateGroups,
                            key = { _, group -> group.id }
                        ) { index, group ->
                            ExactDuplicateGroupCard(
                                index = index,
                                group = group,
                                selectedForDeleteIds = uiState.duplicateSelectedIds,
                                onToggleItem = onToggleDuplicate,
                                onInspectItem = { itemId ->
                                    onItemClick(itemId, group.items.map { it.id })
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExactDuplicatesSummaryCard(
    setCount: Int,
    totalExtrasCount: Int,
    totalReclaimableBytes: Long,
    selectedCount: Int,
    selectedBytes: Long,
    isCleaning: Boolean,
    onCleanAllDuplicates: () -> Unit,
    onCleanSelectedDuplicates: () -> Unit,
    modifier: Modifier = Modifier
) {
    val totalMbLabel = DateFormatters.formatStorageMb(totalReclaimableBytes)
    val selectedMbLabel = DateFormatters.formatStorageMb(selectedBytes)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("duplicates_summary_card"),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "$totalExtrasCount extra cop${if (totalExtrasCount == 1) "y" else "ies"} • $totalMbLabel",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "$setCount duplicate set${if (setCount == 1) "" else "s"} • Oldest original auto-kept",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.75f),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.FilterNone,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            Button(
                onClick = {
                    if (selectedCount == totalExtrasCount) {
                        onCleanAllDuplicates()
                    } else {
                        onCleanSelectedDuplicates()
                    }
                },
                enabled = (selectedCount > 0 || totalExtrasCount > 0) && !isCleaning,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 50.dp)
                    .testTag("cleanup_clean_all_duplicates_button")
            ) {
                if (isCleaning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onError
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Moving Duplicates to Trash…")
                } else {
                    Icon(
                        imageVector = Icons.Rounded.DeleteSweep,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    val label = if (selectedCount == totalExtrasCount || selectedCount == 0) {
                        "Clean All Duplicates ($totalExtrasCount) • Free $totalMbLabel"
                    } else {
                        "Clean $selectedCount Selected • Free $selectedMbLabel"
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

@Composable
private fun ExactDuplicateGroupCard(
    index: Int,
    group: DuplicateGroup,
    selectedForDeleteIds: Set<Long>,
    onToggleItem: (itemId: Long, isOldestOriginal: Boolean) -> Unit,
    onInspectItem: (Long) -> Unit
) {
    val selectedInGroup = group.items.filter { it.id in selectedForDeleteIds }
    val selectedGroupBytes = selectedInGroup.sumOf { it.fileSizeBytes.coerceAtLeast(0L) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("duplicate_group_${group.id}"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Set ${index + 1}",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer
                    ) {
                        Text(
                            text = "Exact Match",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                        )
                    }
                }

                Text(
                    text = if (selectedInGroup.isNotEmpty()) {
                        "${selectedInGroup.size}/${group.items.size} trashing • ${DateFormatters.formatStorageMb(selectedGroupBytes)}"
                    } else {
                        "Keeping all ${group.items.size}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selectedInGroup.isNotEmpty()) {
                        MaterialTheme.colorScheme.error
                    } else {
                        SafeExpiryColor
                    }
                )
            }

            LazyRow(
                contentPadding = PaddingValues(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(
                    items = group.items,
                    key = { it.id }
                ) { item ->
                    val isOldestOriginal = item.id == group.bestItemId
                    val isSelectedForDelete = item.id in selectedForDeleteIds
                    ExactDuplicateCandidateTile(
                        item = item,
                        isOldestOriginal = isOldestOriginal,
                        isSelectedForDelete = isSelectedForDelete,
                        onClick = { onToggleItem(item.id, isOldestOriginal) },
                        onInspect = { onInspectItem(item.id) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ExactDuplicateCandidateTile(
    item: ScreenshotEntity,
    isOldestOriginal: Boolean,
    isSelectedForDelete: Boolean,
    onClick: () -> Unit,
    onInspect: () -> Unit
) {
    val context = LocalContext.current
    val borderColor = if (isSelectedForDelete) {
        MaterialTheme.colorScheme.error
    } else {
        SafeExpiryColor
    }
    val sizeText = if (item.fileSizeBytes > 0L) {
        DateFormatters.formatStorageMb(item.fileSizeBytes)
    } else {
        "—"
    }

    Card(
        modifier = Modifier
            .width(168.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag("duplicate_item_${item.id}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        ),
        border = BorderStroke(2.dp, borderColor)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(174.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            ) {
                val dupWidthPx = with(LocalDensity.current) { 168.dp.roundToPx() }
                val dupHeightPx = with(LocalDensity.current) { 174.dp.roundToPx() }
                val dupRequest = remember(item.previewUri, dupWidthPx, dupHeightPx, item.isVideo) {
                    VaultShotImagePipeline.buildThumbnailRequest(
                        context = context,
                        uri = item.previewUri,
                        widthPx = dupWidthPx,
                        heightPx = dupHeightPx,
                        isVideo = item.isVideo
                    )
                }
                AsyncImage(
                    model = dupRequest,
                    contentDescription = item.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )

                if (isSelectedForDelete) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0x55991B1B))
                    )
                }

                if (isOldestOriginal) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = SafeExpiryColor,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "Original (Keep)",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = Color.White
                            )
                        }
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = if (isSelectedForDelete) {
                        MaterialTheme.colorScheme.error
                    } else {
                        SafeExpiryColor
                    },
                    border = BorderStroke(1.5.dp, Color.White),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(28.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isSelectedForDelete) {
                                Icons.Rounded.DeleteOutline
                            } else {
                                Icons.Rounded.Check
                            },
                            contentDescription = if (isSelectedForDelete) {
                                "Marked for Trash"
                            } else {
                                "Keeping this copy"
                            },
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = Color(0xAA0A0F18),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .size(30.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onInspect)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInFull,
                            contentDescription = "Inspect item",
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isSelectedForDelete) "Trash" else "Keep",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = if (isSelectedForDelete) {
                            MaterialTheme.colorScheme.error
                        } else {
                            SafeExpiryColor
                        }
                    )
                    Text(
                        text = sizeText,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = DateFormatters.formatShortDate(item.capturedAtMillis),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// =============================================================================
// 3. SWIPE CLEAN (TINDER-STYLE CLEANER) SECTION
// =============================================================================

@Composable
private fun SwipeCleanSection(
    uiState: CleanupUiState,
    bottomNavPadding: androidx.compose.ui.unit.Dp,
    onSelectScope: (SwipeCleanScope) -> Unit,
    onSelectMonth: (String) -> Unit,
    onSelectFolder: (String) -> Unit,
    onReshuffle: () -> Unit,
    onSwipeTrash: (ScreenshotEntity) -> Unit,
    onSwipeKeep: (ScreenshotEntity) -> Unit,
    onUndoSwipe: () -> Unit,
    onResetDeck: () -> Unit,
    onInspectItem: (ScreenshotEntity) -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val swipeThresholdPx = with(density) { 115.dp.toPx() }
    val flyOutDistancePx = with(density) { 460.dp.toPx() }

    val topCard = uiState.swipeDeck.firstOrNull()
    val nextCard = uiState.swipeDeck.getOrNull(1)

    val offsetX = remember(topCard?.id) { Animatable(0f) }
    val offsetY = remember(topCard?.id) { Animatable(0f) }

    fun animateAndTrash(item: ScreenshotEntity) {
        coroutineScope.launch {
            offsetX.animateTo(
                targetValue = -flyOutDistancePx,
                animationSpec = tween(durationMillis = 210)
            )
            onSwipeTrash(item)
        }
    }

    fun animateAndKeep(item: ScreenshotEntity) {
        coroutineScope.launch {
            offsetX.animateTo(
                targetValue = flyOutDistancePx,
                animationSpec = tween(durationMillis = 210)
            )
            onSwipeKeep(item)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(bottom = bottomNavPadding),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Scope Selector Row: All Unreviewed | Month | Folder | Random Mix
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("swipe_clean_scope_row")
        ) {
            items(SwipeCleanScope.entries) { scope ->
                val selected = uiState.swipeScope == scope
                val tag = when (scope) {
                    SwipeCleanScope.ALL_UNREVIEWED -> "swipe_scope_all_unreviewed"
                    SwipeCleanScope.BY_MONTH -> "swipe_scope_by_month"
                    SwipeCleanScope.BY_FOLDER -> "swipe_scope_by_folder"
                    SwipeCleanScope.RANDOM_MIX -> "swipe_scope_random_mix"
                }
                FilterChip(
                    selected = selected,
                    onClick = { onSelectScope(scope) },
                    label = {
                        Text(
                            text = scope.label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer
                    ),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 40.dp)
                        .testTag(tag)
                )
            }

            if (uiState.swipeScope == SwipeCleanScope.RANDOM_MIX) {
                item(key = "reshuffle_chip") {
                    FilterChip(
                        selected = false,
                        onClick = onReshuffle,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Shuffle,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text("Reshuffle") },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 40.dp)
                            .testTag("swipe_clean_reshuffle_button")
                    )
                }
            }
        }

        // Secondary Month or Folder filter chips when Month or Folder scope is selected
        if (uiState.swipeScope == SwipeCleanScope.BY_MONTH && uiState.availableMonths.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp)
                    .testTag("swipe_clean_month_picker")
            ) {
                items(
                    items = uiState.availableMonths,
                    key = { it.key }
                ) { month ->
                    val selected = month.key == uiState.selectedMonthKey
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectMonth(month.key) },
                        label = {
                            Text("${month.label} (${month.count})")
                        },
                        modifier = Modifier.testTag("swipe_month_${month.key}")
                    )
                }
            }
        } else if (uiState.swipeScope == SwipeCleanScope.BY_FOLDER && uiState.availableFolders.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp)
                    .testTag("swipe_clean_folder_picker")
            ) {
                items(
                    items = uiState.availableFolders,
                    key = { it.key }
                ) { folder ->
                    val selected = folder.key == uiState.selectedFolderKey
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectFolder(folder.key) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.FolderOpen,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = {
                            Text("${folder.label} (${folder.count})")
                        },
                        modifier = Modifier.testTag("swipe_folder_${folder.key}")
                    )
                }
            }
        }

        // Card Deck Area
        Box(
            modifier = Modifier
                .weight(1f)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            if (topCard == null) {
                SwipeCleanEmptyDeckState(
                    sessionTrashedCount = uiState.sessionTrashedCount,
                    sessionFreedBytes = uiState.sessionFreedBytes,
                    sessionKeptCount = uiState.sessionKeptCount,
                    canUndo = uiState.canUndoSwipe,
                    onUndo = onUndoSwipe,
                    onResetDeck = onResetDeck
                )
            } else {
                val dragProgress = (abs(offsetX.value) / swipeThresholdPx).coerceIn(0f, 1f)

                // Background card in stack for depth
                if (nextCard != null) {
                    val backScale = 0.93f + (0.07f * dragProgress)
                    val backTranslationY = with(density) { (14.dp * (1f - dragProgress)).toPx() }
                    key(nextCard.id) {
                        SwipeMediaCardContent(
                            item = nextCard,
                            folderLabel = uiState.folderLabelByItemId[nextCard.id] ?: "Vault",
                            dragOffsetX = 0f,
                            swipeThresholdPx = swipeThresholdPx,
                            isTopCard = false,
                            onInspect = {},
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = backScale
                                    scaleY = backScale
                                    translationY = backTranslationY
                                    alpha = 0.72f + (0.28f * dragProgress)
                                }
                        )
                    }
                }

                // Active draggable top card
                key(topCard.id) {
                    SwipeMediaCardContent(
                        item = topCard,
                        folderLabel = uiState.folderLabelByItemId[topCard.id] ?: "Vault",
                        dragOffsetX = offsetX.value,
                        swipeThresholdPx = swipeThresholdPx,
                        isTopCard = true,
                        onInspect = { onInspectItem(topCard) },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                translationX = offsetX.value
                                translationY = offsetY.value
                                rotationZ = (offsetX.value / 24f).coerceIn(-16f, 16f)
                            }
                            .pointerInput(topCard.id) {
                                detectDragGestures(
                                    onDragEnd = {
                                        val finalX = offsetX.value
                                        when {
                                            finalX <= -swipeThresholdPx -> {
                                                animateAndTrash(topCard)
                                            }
                                            finalX >= swipeThresholdPx -> {
                                                animateAndKeep(topCard)
                                            }
                                            else -> {
                                                coroutineScope.launch {
                                                    offsetX.animateTo(
                                                        targetValue = 0f,
                                                        animationSpec = spring(
                                                            dampingRatio = Spring.DampingRatioMediumBouncy,
                                                            stiffness = Spring.StiffnessMedium
                                                        )
                                                    )
                                                }
                                                coroutineScope.launch {
                                                    offsetY.animateTo(
                                                        targetValue = 0f,
                                                        animationSpec = spring(
                                                            dampingRatio = Spring.DampingRatioMediumBouncy,
                                                            stiffness = Spring.StiffnessMedium
                                                        )
                                                    )
                                                }
                                            }
                                        }
                                    },
                                    onDragCancel = {
                                        coroutineScope.launch { offsetX.animateTo(0f) }
                                        coroutineScope.launch { offsetY.animateTo(0f) }
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        coroutineScope.launch {
                                            offsetX.snapTo(offsetX.value + dragAmount.x)
                                            offsetY.snapTo((offsetY.value + dragAmount.y * 0.35f).coerceIn(-160f, 160f))
                                        }
                                    }
                                )
                            }
                            .testTag("swipe_clean_top_card")
                    )
                }
            }
        }

        // Bottom Controls + Live Session Counter
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Live Session Counter Pill
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier.testTag("swipe_clean_session_counter")
            ) {
                val freedLabel = DateFormatters.formatStorageMb(uiState.sessionFreedBytes)
                val remainingCount = uiState.swipeDeck.size
                Text(
                    text = "${uiState.sessionTrashedCount} trashed • $freedLabel freed • $remainingCount left",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }

            // Circular Action Buttons: Undo | Trash | Keep
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Undo button
                Surface(
                    shape = CircleShape,
                    color = if (uiState.canUndoSwipe) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    border = BorderStroke(
                        1.dp,
                        if (uiState.canUndoSwipe) {
                            MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                        }
                    ),
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .clickable(enabled = uiState.canUndoSwipe, onClick = onUndoSwipe)
                        .testTag("swipe_clean_undo_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Undo,
                            contentDescription = "Undo last swipe",
                            tint = if (uiState.canUndoSwipe) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                            },
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                // Trash (Swipe Left) button
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.65f)),
                    shadowElevation = if (topCard != null) 4.dp else 0.dp,
                    modifier = Modifier
                        .size(68.dp)
                        .clip(CircleShape)
                        .clickable(
                            enabled = topCard != null && !uiState.isWorking,
                            onClick = { topCard?.let(::animateAndTrash) }
                        )
                        .testTag("swipe_clean_trash_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Trash item",
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }

                // Keep (Swipe Right) button
                Surface(
                    shape = CircleShape,
                    color = SafeExpiryColor.copy(alpha = 0.2f),
                    border = BorderStroke(1.5.dp, SafeExpiryColor),
                    shadowElevation = if (topCard != null) 4.dp else 0.dp,
                    modifier = Modifier
                        .size(68.dp)
                        .clip(CircleShape)
                        .clickable(
                            enabled = topCard != null && !uiState.isWorking,
                            onClick = { topCard?.let(::animateAndKeep) }
                        )
                        .testTag("swipe_clean_keep_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Favorite,
                            contentDescription = "Keep item",
                            tint = SafeExpiryColor,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SwipeMediaCardContent(
    item: ScreenshotEntity,
    folderLabel: String,
    dragOffsetX: Float,
    swipeThresholdPx: Float,
    isTopCard: Boolean,
    onInspect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val trashAlpha = ((-dragOffsetX) / swipeThresholdPx).coerceIn(0f, 1f)
    val keepAlpha = (dragOffsetX / swipeThresholdPx).coerceIn(0f, 1f)
    val cardPreviewRequest = remember(item.previewUri, item.isVideo) {
        VaultShotImagePipeline.buildThumbnailRequest(
            context = context,
            uri = item.previewUri,
            widthPx = 1080,
            heightPx = 1440,
            isVideo = item.isVideo
        )
    }

    Card(
        modifier = modifier,
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
        border = BorderStroke(
            width = 1.5.dp,
            color = when {
                trashAlpha > 0.15f -> Color(0xFFEF4444).copy(alpha = 0.4f + 0.6f * trashAlpha)
                keepAlpha > 0.15f -> SafeExpiryColor.copy(alpha = 0.4f + 0.6f * keepAlpha)
                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            }
        )
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Full-bleed image or decoded video poster frame (instant first-frame display)
            AsyncImage(
                model = cardPreviewRequest,
                contentDescription = item.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )

            // Active top video card auto-plays muted in a loop over the poster frame
            if (item.isVideo && isTopCard) {
                SwipeCleanVideoPlayer(
                    videoUri = item.effectiveMediaUri,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Bottom gradient legibility scrim
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color(0xCC060911)
                            )
                        )
                    )
            )

            // Red tint overlay when swiping left (TRASH)
            if (trashAlpha > 0.02f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFFDC2626).copy(alpha = 0.38f * trashAlpha))
                )
            }

            // Green tint overlay when swiping right (KEEP)
            if (keepAlpha > 0.02f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF16A34A).copy(alpha = 0.35f * keepAlpha))
                )
            }

            // Top metadata bar + Inspect button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xBB0A0F18)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = folderLabel,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = Color(0xBB0A0F18),
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onInspect)
                        .testTag("swipe_clean_inspect_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInFull,
                            contentDescription = "Inspect full photo",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Bold "KEEP" stamp (top-left, rotated -14 deg) when swiping right
            if (keepAlpha > 0.05f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 22.dp, top = 66.dp)
                        .rotate(-14f)
                        .graphicsLayer { alpha = keepAlpha }
                        .border(
                            width = 4.dp,
                            color = Color(0xFF22C55E),
                            shape = RoundedCornerShape(12.dp)
                        )
                        .background(
                            color = Color(0x3316A34A),
                            shape = RoundedCornerShape(12.dp)
                        )
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("swipe_stamp_keep")
                ) {
                    Text(
                        text = "KEEP",
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 2.sp
                        ),
                        color = Color(0xFF4ADE80)
                    )
                }
            }

            // Bold "TRASH" stamp (top-right, rotated +14 deg) when swiping left
            if (trashAlpha > 0.05f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 22.dp, top = 66.dp)
                        .rotate(14f)
                        .graphicsLayer { alpha = trashAlpha }
                        .border(
                            width = 4.dp,
                            color = Color(0xFFEF4444),
                            shape = RoundedCornerShape(12.dp)
                        )
                        .background(
                            color = Color(0x33DC2626),
                            shape = RoundedCornerShape(12.dp)
                        )
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("swipe_stamp_trash")
                ) {
                    Text(
                        text = "TRASH",
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 2.sp
                        ),
                        color = Color(0xFFF87171)
                    )
                }
            }

            // Bottom details overlay
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomStart)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (item.isVideo) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0xCC0A0F18)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = DateFormatters.formatDuration(item.durationMillis ?: 0L),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White
                            )
                        }
                    }
                }

                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                val sizeText = if (item.fileSizeBytes > 0L) {
                    DateFormatters.formatStorageMb(item.fileSizeBytes)
                } else {
                    "Unknown size"
                }
                val resolutionText = if (item.width > 0 && item.height > 0) {
                    " • ${item.width}×${item.height}"
                } else {
                    ""
                }
                Text(
                    text = "${DateFormatters.formatShortDate(item.capturedAtMillis)} • $sizeText$resolutionText",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SwipeCleanVideoPlayer(
    videoUri: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val exoPlayer = remember(videoUri) {
        ExoPlayer.Builder(context.applicationContext).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.parse(videoUri)))
            repeatMode = Player.REPEAT_MODE_ONE
            volume = 0f
            playWhenReady = true
            prepare()
        }
    }
    var hasRenderedFirstFrame by remember(exoPlayer) { mutableStateOf(false) }
    var hasPlaybackError by remember(exoPlayer) { mutableStateOf(false) }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                hasRenderedFirstFrame = true
            }

            override fun onPlayerError(error: PlaybackException) {
                hasPlaybackError = true
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> exoPlayer.pause()
                Lifecycle.Event.ON_RESUME -> if (!hasPlaybackError) exoPlayer.play()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    if (!hasPlaybackError) {
        AndroidView(
            factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(
                    R.layout.swipe_clean_texture_player_view,
                    null,
                    false
                ) as PlayerView).apply {
                    player = exoPlayer
                    useController = false
                }
            },
            update = { playerView ->
                if (playerView.player !== exoPlayer) {
                    playerView.player = exoPlayer
                }
            },
            onRelease = { playerView ->
                playerView.player = null
            },
            modifier = modifier
                .graphicsLayer { alpha = if (hasRenderedFirstFrame) 1f else 0f }
                .testTag("swipe_clean_video_player")
        )
    }
}

@Composable
private fun SwipeCleanEmptyDeckState(
    sessionTrashedCount: Int,
    sessionFreedBytes: Long,
    sessionKeptCount: Int,
    canUndo: Boolean,
    onUndo: () -> Unit,
    onResetDeck: () -> Unit
) {
    Column(
        modifier = Modifier
            .widthIn(max = 380.dp)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
            modifier = Modifier.size(72.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.Swipe,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(34.dp)
                )
            }
        }

        Text(
            text = "All Caught Up!",
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )

        val summary = if (sessionTrashedCount > 0 || sessionKeptCount > 0) {
            "This session: $sessionTrashedCount trashed (${DateFormatters.formatStorageMb(sessionFreedBytes)} freed) • $sessionKeptCount kept."
        } else {
            "You've reviewed all items in this scope. Switch scopes above or reset reviewed items to swipe again."
        }
        Text(
            text = summary,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (canUndo) {
                OutlinedButton(
                    onClick = onUndo,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Undo,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Undo Last")
                }
            }

            Button(
                onClick = onResetDeck,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("swipe_clean_reset_deck_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Review Again")
            }
        }
    }
}

@Composable
private fun CleanupEmptyStateCard(
    icon: ImageVector,
    title: String,
    subtitle: String
) {
    Column(
        modifier = Modifier
            .widthIn(max = 380.dp)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
            modifier = Modifier.size(72.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(34.dp)
                )
            }
        }

        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )

        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

private fun smartGroupIcon(group: SmartCleanupGroup): ImageVector = when (group) {
    SmartCleanupGroup.EXPIRED_AND_ONE_TIME -> Icons.Rounded.Schedule
    SmartCleanupGroup.EXACT_DUPLICATES -> Icons.Rounded.FilterNone
    SmartCleanupGroup.THROWAWAY_SCREENSHOTS -> Icons.Rounded.AutoDelete
}

@Composable
private fun smartGroupAccentColor(group: SmartCleanupGroup): Color = when (group) {
    SmartCleanupGroup.EXPIRED_AND_ONE_TIME -> UrgentExpiryColor
    SmartCleanupGroup.EXACT_DUPLICATES -> SoonExpiryColor
    SmartCleanupGroup.THROWAWAY_SCREENSHOTS -> MaterialTheme.colorScheme.primary
}
