package com.vaultshot.app.ui.screens

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CompareArrows
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.ViewComfy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import com.vaultshot.app.R
import com.vaultshot.app.data.local.CustomCollectionEntity
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.model.DynamicCategoryHelper
import com.vaultshot.app.data.preferences.VaultGridLayout
import com.vaultshot.app.domain.export.VaultMediaExporter
import com.vaultshot.app.domain.lockbox.BiometricAuthHelper
import com.vaultshot.app.domain.media.MediaClipboardHelper
import com.vaultshot.app.domain.media.MediaStoreScreenshotScanner
import com.vaultshot.app.domain.media.VaultShotImagePipeline
import com.vaultshot.app.domain.share.ExifStripper
import com.vaultshot.app.ui.components.AssignCollectionsSheet
import com.vaultshot.app.ui.components.CollectionEditorDialog
import com.vaultshot.app.ui.components.CollectionVisuals
import com.vaultshot.app.ui.components.FoldersAndAnalysisBottomSheet
import com.vaultshot.app.ui.components.ShareLinkBottomSheet
import com.vaultshot.app.ui.components.CountdownPill
import com.vaultshot.app.ui.components.DynamicCategoryBadgePill
import com.vaultshot.app.ui.components.ExportSelectionSheet
import com.vaultshot.app.ui.components.GalleryDateSectionHeader
import com.vaultshot.app.ui.components.SearchResultsCountHeader
import com.vaultshot.app.ui.components.GalleryFastScroller
import com.vaultshot.app.ui.components.GalleryGridEntry
import com.vaultshot.app.ui.components.GuidedAiSetupBottomSheet
import com.vaultshot.app.ui.components.IndexingBanner
import com.vaultshot.app.ui.components.MatchedPeopleSearchChipsRow
import com.vaultshot.app.ui.components.MediaListDetailsRow
import com.vaultshot.app.ui.components.PeoplePetsBottomSheet
import com.vaultshot.app.ui.components.PeoplePetsHorizontalStrip
import com.vaultshot.app.ui.components.SearchPeopleSuggestionsRow
import com.vaultshot.app.ui.components.VideoMomentTimestampChip
import com.vaultshot.app.ui.components.buildGalleryGridEntries
import com.vaultshot.app.ui.navigation.LocalBottomNavContentPadding
import com.vaultshot.app.ui.util.DateFormatters
import com.vaultshot.app.ui.viewmodel.OnThisDayMemory
import com.vaultshot.app.ui.viewmodel.VaultViewModel
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val QUICK_SEARCH_PROMPTS = listOf(
    "parking spot",
    "wifi",
    "recipe with lemon",
    "receipts",
    "concert",
    "tracking"
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun VaultScreen(
    viewModel: VaultViewModel,
    onScreenshotClick: (Long, Long?) -> Unit,
    onCompareItems: (List<Long>) -> Unit,
    onSwipeLockItems: (List<Long>) -> Unit = {},
    onOpenArchived: () -> Unit = {},
    onOpenTrash: () -> Unit = {},
    onOpenSmartCleanup: () -> Unit = {},
    onPersonClusterClick: (Long) -> Unit = {},
    searchFocusNonce: Int = 0,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val hasLoadedInitialMedia by viewModel.hasLoadedInitialMedia.collectAsStateWithLifecycle()
    val shareLinkState by viewModel.shareLinkState.collectAsStateWithLifecycle()
    val deviceFolders by viewModel.deviceFolders.collectAsStateWithLifecycle()
    val isLoadingFolders by viewModel.isLoadingFolders.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val bottomNavPadding = LocalBottomNavContentPadding.current
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var showAiSetupSheet by rememberSaveable { mutableStateOf(false) }
    var showPeoplePetsSheet by rememberSaveable { mutableStateOf(false) }
    var showFoldersAnalysisSheet by rememberSaveable { mutableStateOf(false) }
    var showLayoutMenu by remember { mutableStateOf(false) }
    var showVaultOverflowMenu by remember { mutableStateOf(false) }
    var showExportSheet by remember { mutableStateOf(false) }
    var shareLinkItemsSnapshot by remember { mutableStateOf<List<ScreenshotEntity>>(emptyList()) }
    var showBulkCollectionsSheet by remember { mutableStateOf(false) }
    var showCollectionEditor by remember { mutableStateOf(false) }
    var editingCollection by remember { mutableStateOf<CustomCollectionEntity?>(null) }
    var assignSelectionAfterCreate by remember { mutableStateOf(false) }
    var renamingCategoryLabel by remember { mutableStateOf<String?>(null) }
    var deletingCategoryLabel by remember { mutableStateOf<String?>(null) }
    var pendingSaveFile by remember { mutableStateOf<File?>(null) }
    var showSwipeLockTipDialog by remember { mutableStateOf(false) }
    var pendingSwipeLockIds by remember { mutableStateOf<List<Long>>(emptyList()) }
    var isPreparingShare by remember { mutableStateOf(false) }

    val savePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { destUri ->
        val src = pendingSaveFile
        pendingSaveFile = null
        if (destUri != null && src != null) {
            coroutineScope.launch {
                val ok = VaultMediaExporter.copyFileToUri(context, src, destUri)
                viewModel.showMessage(if (ok) "PDF saved to device" else "Could not save PDF")
                if (ok) viewModel.clearSelection()
            }
        }
    }

    val saveMarkdownLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/markdown")
    ) { destUri ->
        val src = pendingSaveFile
        pendingSaveFile = null
        if (destUri != null && src != null) {
            coroutineScope.launch {
                val ok = VaultMediaExporter.copyFileToUri(context, src, destUri)
                viewModel.showMessage(if (ok) "Markdown (.md) saved to device" else "Could not save Markdown file")
                if (ok) viewModel.clearSelection()
            }
        }
    }

    LaunchedEffect(searchFocusNonce) {
        if (searchFocusNonce > 0) {
            searchExpanded = true
        }
    }

    BackHandler(enabled = uiState.isMultiSelectMode) {
        viewModel.clearSelection()
    }

    BackHandler(enabled = !uiState.isMultiSelectMode && (uiState.searchQuery.isNotEmpty() || searchExpanded)) {
        viewModel.onSearchQueryChange("")
        searchExpanded = false
        keyboardController?.hide()
        focusManager.clearFocus()
    }

    val mediaPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        viewModel.refreshMediaPermission()
        viewModel.loadDeviceFolders()
        if (results.values.any { it } && uiState.settings.hasCompletedInitialSetup) {
            viewModel.scanDeviceScreenshots()
        }
    }

    val videoPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshMediaPermission()
        if (granted) {
            viewModel.setAnalyzeVideos(true)
            viewModel.loadDeviceFolders()
        } else {
            viewModel.setAnalyzeVideos(false)
            viewModel.showMessage("Video access permission is required to analyze videos")
        }
    }

    val lockboxPublicDeleteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { _ ->
        viewModel.refreshMediaPermission()
    }

    val batchDeleteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.onBatchDeleteResult(result.resultCode == Activity.RESULT_OK)
    }

    LaunchedEffect(Unit) {
        viewModel.refreshMediaPermission()
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Always proceed with background indexing whether notification permission was granted or denied
        viewModel.scanDeviceScreenshots()
    }

    fun triggerScanWithPermission() {
        val perms = MediaStoreScreenshotScanner.requiredPermissionsFor(uiState.settings)
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            mediaPermissionLauncher.launch(missing.toTypedArray())
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.scanDeviceScreenshots()
        }
    }

    LaunchedEffect(uiState.undoTrashIds) {
        val trashedIds = uiState.undoTrashIds
        if (trashedIds.isNotEmpty()) {
            val count = trashedIds.size
            val result = kotlinx.coroutines.withTimeoutOrNull(4000L) {
                snackbarHostState.showSnackbar(
                    message = "Moved $count item${if (count == 1) "" else "s"} to Trash",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Indefinite
                )
            }
            if (result == SnackbarResult.ActionPerformed) {
                viewModel.undoLastTrash()
            } else {
                snackbarHostState.currentSnackbarData?.dismiss()
                viewModel.clearUndoTrash()
            }
        }
    }

    LaunchedEffect(uiState.undoCategoryRemoval) {
        val undo = uiState.undoCategoryRemoval ?: return@LaunchedEffect
        val count = undo.removedIds.size
        val result = kotlinx.coroutines.withTimeoutOrNull(4000L) {
            snackbarHostState.showSnackbar(
                message = "Removed $count item${if (count == 1) "" else "s"} from \"${undo.categoryName}\"",
                actionLabel = "Undo",
                duration = SnackbarDuration.Indefinite
            )
        }
        if (result == SnackbarResult.ActionPerformed) {
            viewModel.undoLastCategoryRemoval()
        } else {
            snackbarHostState.currentSnackbarData?.dismiss()
            viewModel.clearUndoCategoryRemoval()
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    val primaryGlow = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    val secondaryGlow = MaterialTheme.colorScheme.secondary.copy(alpha = 0.08f)
    val currentLayout = uiState.settings.gridLayout

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(primaryGlow, Color.Transparent),
                        center = Offset(size.width * 0.85f, 0f),
                        radius = size.width * 0.85f
                    ),
                    radius = size.width * 0.85f,
                    center = Offset(size.width * 0.85f, 0f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(secondaryGlow, Color.Transparent),
                        center = Offset(size.width * 0.1f, size.height * 0.25f),
                        radius = size.width * 0.7f
                    ),
                    radius = size.width * 0.7f,
                    center = Offset(size.width * 0.1f, size.height * 0.25f)
                )
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            if (uiState.isMultiSelectMode) {
                val allSelectedFavorited = uiState.selectedItems.isNotEmpty() &&
                    uiState.selectedItems.all { it.isFavorite }
                MultiSelectTopActionBar(
                    selectedCount = uiState.selectedIds.size,
                    allSelectedFavorited = allSelectedFavorited,
                    activeCategoryName = uiState.activeCategoryOrCollectionName,
                    isDeleting = uiState.isDeletingSelection,
                    isSharing = isPreparingShare,
                    onCancel = { viewModel.clearSelection() },
                    onRemoveFromCategory = { viewModel.removeSelectedFromActiveCategory() },
                    onToggleFavorite = { viewModel.toggleFavoriteSelected() },
                    onShare = {
                        val selected = uiState.selectedItems
                        if (selected.isEmpty() || isPreparingShare) return@MultiSelectTopActionBar
                        val stripExif = uiState.settings.stripExifOnShare
                        isPreparingShare = true
                        coroutineScope.launch {
                            try {
                                val preparedItems = withContext(Dispatchers.IO) {
                                    ExifStripper.cleanupOldFiles(context)
                                    selected.mapNotNull { item ->
                                        ExifStripper.prepareShareableMedia(
                                            context = context,
                                            entity = item,
                                            stripExif = stripExif
                                        )
                                    }
                                }
                                if (preparedItems.isEmpty()) {
                                    viewModel.showMessage("Unable to prepare selected items for sharing")
                                    return@launch
                                }
                                val chooser = ExifStripper.buildShareIntent(context, preparedItems)
                                if (chooser == null) {
                                    viewModel.showMessage("No app available to share")
                                    return@launch
                                }
                                val launched = runCatching { context.startActivity(chooser) }.isSuccess
                                if (launched) {
                                    viewModel.clearSelection()
                                } else {
                                    viewModel.showMessage("No app available to share")
                                }
                            } finally {
                                isPreparingShare = false
                            }
                        }
                    },
                    onShareLink = {
                        val selected = uiState.selectedItems
                        if (selected.isNotEmpty()) {
                            viewModel.resetShareLinkState()
                            shareLinkItemsSnapshot = selected
                        }
                    },
                    onCompare = {
                        val ids = uiState.selectedIds
                        if (ids.size in 2..3) {
                            viewModel.clearSelection()
                            onCompareItems(ids)
                        } else {
                            viewModel.showMessage("Select 2 or 3 items to compare")
                        }
                    },
                    onCopy = {
                        val copied = MediaClipboardHelper.copyMediaToClipboard(
                            context,
                            uiState.selectedItems
                        )
                        viewModel.clearSelection()
                        viewModel.showMessage(
                            when {
                                copied <= 0 -> "Unable to copy selected items"
                                copied == 1 -> "Copied to clipboard"
                                else -> "Copied $copied items to clipboard"
                            }
                        )
                    },
                    onMoveToLockbox = {
                        viewModel.moveSelectedToLockbox { sender ->
                            lockboxPublicDeleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
                        }
                    },
                    onAddToCategory = { showBulkCollectionsSheet = true },
                    onArchive = { viewModel.archiveSelected() },
                    onDelete = {
                        viewModel.requestDeleteSelected { sender ->
                            batchDeleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
                        }
                    }
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f)
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box {
                            val layoutIcon = when (currentLayout) {
                                VaultGridLayout.MASONRY_2 -> Icons.Rounded.Dashboard
                                VaultGridLayout.COMFORTABLE_3 -> Icons.Rounded.GridView
                                VaultGridLayout.COMPACT_4 -> Icons.Rounded.ViewComfy
                                VaultGridLayout.LIST_DETAILS -> Icons.AutoMirrored.Rounded.ViewList
                            }
                            FilledTonalIconButton(
                                onClick = { showLayoutMenu = true },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("vault_layout_switcher_button"),
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    contentColor = MaterialTheme.colorScheme.onSurface
                                )
                            ) {
                                Icon(
                                    imageVector = layoutIcon,
                                    contentDescription = "Switch feed layout"
                                )
                            }

                            DropdownMenu(
                                expanded = showLayoutMenu,
                                onDismissRequest = { showLayoutMenu = false }
                            ) {
                                VaultGridLayout.entries.forEach { layout ->
                                    val icon = when (layout) {
                                        VaultGridLayout.MASONRY_2 -> Icons.Rounded.Dashboard
                                        VaultGridLayout.COMFORTABLE_3 -> Icons.Rounded.GridView
                                        VaultGridLayout.COMPACT_4 -> Icons.Rounded.ViewComfy
                                        VaultGridLayout.LIST_DETAILS -> Icons.AutoMirrored.Rounded.ViewList
                                    }
                                    val isSelected = layout == currentLayout
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(
                                                    text = layout.label,
                                                    style = MaterialTheme.typography.bodyMedium.copy(
                                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                                    )
                                                )
                                                Text(
                                                    text = layout.subtitle,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = icon,
                                                contentDescription = null,
                                                tint = if (isSelected) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                }
                                            )
                                        },
                                        trailingIcon = if (isSelected) {
                                            {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = "Selected",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        } else null,
                                        onClick = {
                                            viewModel.updateGridLayout(layout)
                                            showLayoutMenu = false
                                        },
                                        modifier = Modifier.testTag("layout_option_${layout.name.lowercase()}")
                                    )
                                }

                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 4.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                                )

                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "Group by date",
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                    },
                                    trailingIcon = {
                                        Switch(
                                            checked = uiState.settings.groupByDate,
                                            onCheckedChange = { enabled ->
                                                viewModel.updateGroupByDate(enabled)
                                            },
                                            modifier = Modifier.testTag("layout_group_by_date_switch")
                                        )
                                    },
                                    onClick = {
                                        viewModel.updateGroupByDate(!uiState.settings.groupByDate)
                                    },
                                    modifier = Modifier.testTag("layout_group_by_date_toggle")
                                )
                            }
                        }

                        FilledTonalIconButton(
                            onClick = {
                                showFoldersAnalysisSheet = true
                                viewModel.loadDeviceFolders()
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("vault_folders_analysis_button"),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.FolderOpen,
                                contentDescription = "Folders & AI Analysis"
                            )
                        }

                        FilledTonalIconButton(
                            onClick = { triggerScanWithPermission() },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("header_scan_button"),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.primary
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DocumentScanner,
                                contentDescription = stringResource(R.string.action_scan_screenshots)
                            )
                        }

                        Box {
                            FilledTonalIconButton(
                                onClick = { showVaultOverflowMenu = true },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("vault_overflow_menu_button"),
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    contentColor = MaterialTheme.colorScheme.onSurface
                                )
                            ) {
                                BadgedBox(
                                    badge = {
                                        if (uiState.smartCleanupCount > 0) {
                                            Badge(
                                                containerColor = MaterialTheme.colorScheme.primary,
                                                contentColor = MaterialTheme.colorScheme.onPrimary,
                                                modifier = Modifier.testTag("vault_overflow_smart_cleanup_dot_badge")
                                            ) {
                                                Text(
                                                    text = if (uiState.smartCleanupCount > 99) {
                                                        "99+"
                                                    } else {
                                                        uiState.smartCleanupCount.toString()
                                                    }
                                                )
                                            }
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = "More Vault options"
                                    )
                                }
                            }

                            DropdownMenu(
                                expanded = showVaultOverflowMenu,
                                onDismissRequest = { showVaultOverflowMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(stringResource(R.string.smart_cleanup_title))
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.CleaningServices,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    },
                                    trailingIcon = if (uiState.smartCleanupCount > 0) {
                                        {
                                            Badge(
                                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.testTag("vault_overflow_smart_cleanup_badge")
                                            ) {
                                                Text(uiState.smartCleanupCount.toString())
                                            }
                                        }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        showVaultOverflowMenu = false
                                        onOpenSmartCleanup()
                                    },
                                    modifier = Modifier.testTag("vault_overflow_smart_cleanup_item")
                                )
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (uiState.trashedCount > 0) {
                                                "Trash (${uiState.trashedCount})"
                                            } else {
                                                "Trash"
                                            }
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        showVaultOverflowMenu = false
                                        onOpenTrash()
                                    },
                                    modifier = Modifier.testTag("vault_overflow_trash_item")
                                )
                                DropdownMenuItem(
                                    text = { Text("Archived") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Archive,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        showVaultOverflowMenu = false
                                        onOpenArchived()
                                    },
                                    modifier = Modifier.testTag("vault_overflow_archived_item")
                                )
                            }
                        }
                    }
                }
            }

            if (!uiState.isMultiSelectMode) {
                SearchBar(
                    inputField = {
                        SearchBarDefaults.InputField(
                            query = uiState.searchQuery,
                            onQueryChange = { viewModel.onSearchQueryChange(it) },
                            onSearch = { submitted ->
                                viewModel.onSearchSubmitted(submitted)
                                searchExpanded = false
                                keyboardController?.hide()
                                focusManager.clearFocus()
                            },
                            expanded = searchExpanded,
                            onExpandedChange = { searchExpanded = it },
                            placeholder = {
                                Text(
                                    text = stringResource(R.string.search_placeholder),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = "Search screenshots",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            trailingIcon = {
                                if (uiState.isAiExpandingSearch || uiState.searchQuery.isNotEmpty() || searchExpanded) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        AnimatedVisibility(visible = uiState.isAiExpandingSearch) {
                                            CircularProgressIndicator(
                                                modifier = Modifier
                                                    .padding(
                                                        start = 6.dp,
                                                        end = if (uiState.searchQuery.isNotEmpty() || searchExpanded) 2.dp else 12.dp
                                                    )
                                                    .size(16.dp)
                                                    .testTag("search_ai_expanding_indicator"),
                                                strokeWidth = 2.dp,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        if (uiState.searchQuery.isNotEmpty() || searchExpanded) {
                                            IconButton(
                                                onClick = {
                                                    viewModel.onSearchQueryChange("")
                                                    searchExpanded = false
                                                    keyboardController?.hide()
                                                    focusManager.clearFocus()
                                                },
                                                modifier = Modifier.testTag("clear_search_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Close,
                                                    contentDescription = stringResource(R.string.action_clear_search)
                                                )
                                            }
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.testTag("vault_search_input")
                        )
                    },
                    expanded = searchExpanded,
                    onExpandedChange = { searchExpanded = it },
                    windowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = if (searchExpanded) 0.dp else 16.dp),
                    shape = RoundedCornerShape(18.dp),
                    colors = SearchBarDefaults.colors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        dividerColor = MaterialTheme.colorScheme.outlineVariant
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AnimatedVisibility(visible = uiState.matchedSearchPeople.isNotEmpty()) {
                            MatchedPeopleSearchChipsRow(
                                matchedPeople = uiState.matchedSearchPeople,
                                onRemoveCluster = { clusterId ->
                                    viewModel.removeMatchedSearchPerson(clusterId)
                                },
                                contentPadding = PaddingValues(0.dp)
                            )
                        }

                        if (uiState.settings.peopleGroupingEnabled) {
                            val alreadyMatchedIds = remember(uiState.matchedSearchPeople) {
                                uiState.matchedSearchPeople.mapTo(HashSet()) { it.cluster.id }
                            }
                            SearchPeopleSuggestionsRow(
                                namedClusters = uiState.personClusters,
                                alreadyMatchedIds = alreadyMatchedIds,
                                onSelectPersonName = { name ->
                                    viewModel.appendPersonNameToSearch(name)
                                }
                            )
                        }

                        Text(
                            text = "Try natural-language queries",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(QUICK_SEARCH_PROMPTS) { prompt ->
                                SuggestionChip(
                                    onClick = {
                                        viewModel.onSearchQueryChange(prompt)
                                        viewModel.onSearchSubmitted(prompt)
                                        searchExpanded = false
                                        keyboardController?.hide()
                                        focusManager.clearFocus()
                                    },
                                    label = { Text(prompt) },
                                    icon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Search,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    colors = SuggestionChipDefaults.suggestionChipColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                                    )
                                )
                            }
                        }

                        if (uiState.screenshots.isNotEmpty() && uiState.searchQuery.isNotBlank()) {
                            Text(
                                text = "${uiState.screenshots.size} matching result${if (uiState.screenshots.size == 1) "" else "s"}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            uiState.screenshots.take(4).forEach { match ->
                                val matchedTs = if (match.isVideo) {
                                    uiState.matchedVideoTimestamps[match.id]
                                } else {
                                    null
                                }
                                Surface(
                                    onClick = {
                                        searchExpanded = false
                                        keyboardController?.hide()
                                        focusManager.clearFocus()
                                        onScreenshotClick(match.id, matchedTs)
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        val suggestionThumbPx = with(LocalDensity.current) { 48.dp.roundToPx() }
                                        val suggestionRequest = remember(match.previewUri, suggestionThumbPx, match.isVideo) {
                                            VaultShotImagePipeline.buildThumbnailRequest(
                                                context = context,
                                                uri = match.previewUri,
                                                widthPx = suggestionThumbPx,
                                                heightPx = suggestionThumbPx,
                                                isVideo = match.isVideo
                                            )
                                        }
                                        AsyncImage(
                                            model = suggestionRequest,
                                            contentDescription = match.displayName,
                                            contentScale = ContentScale.Crop,
                                            onError = { errorState ->
                                                viewModel.onMediaThumbnailError(match.id, errorState.result.throwable)
                                            },
                                            modifier = Modifier
                                                .size(48.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = match.aiSummary,
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = if (match.isVideo && match.durationMillis != null) {
                                                    "${match.displayCategoryLabel} • Video ${DateFormatters.formatDuration(match.durationMillis)}"
                                                } else {
                                                    match.displayCategoryLabel
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = DynamicCategoryHelper.accentColorFor(match.category)
                                            )
                                        }
                                        if (matchedTs != null) {
                                            VideoMomentTimestampChip(
                                                mediaId = match.id,
                                                timestampMs = matchedTs,
                                                onClick = {
                                                    searchExpanded = false
                                                    keyboardController?.hide()
                                                    focusManager.clearFocus()
                                                    onScreenshotClick(match.id, matchedTs)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = !searchExpanded && uiState.matchedSearchPeople.isNotEmpty()
                ) {
                    MatchedPeopleSearchChipsRow(
                        matchedPeople = uiState.matchedSearchPeople,
                        onRemoveCluster = { clusterId ->
                            viewModel.removeMatchedSearchPerson(clusterId)
                        },
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))
            }

            val substantialPersonClusters = remember(uiState.personClusters) {
                uiState.personClusters.filter { it.isSubstantialGroup }
            }

            // Single unified Categories + Custom Collections bar with pinned "+" button on the left
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Compact pinned "+" button fixed on the left edge while chips scroll
                Box(
                    modifier = Modifier.padding(start = 12.dp, end = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    FilledTonalIconButton(
                        onClick = {
                            editingCollection = null
                            assignSelectionAfterCreate = false
                            showCollectionEditor = true
                        },
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("vault_new_collection_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "New collection",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                LazyRow(
                    contentPadding = PaddingValues(start = 4.dp, end = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("vault_categories_row")
                ) {
                    // 1. "All" chip always first
                    item(key = "filter_all") {
                        val selected = uiState.isAllSelected
                        FilterChip(
                            selected = selected,
                            onClick = { viewModel.selectAll() },
                            label = {
                                Text(
                                    text = "All",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            shape = RoundedCornerShape(999.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ),
                            border = null,
                            modifier = Modifier.testTag("filter_chip_all")
                        )
                    }

                    // 1a. "Favorites" chip
                    item(key = "filter_favorites") {
                        val selected = uiState.showFavoritesOnly
                        FilterChip(
                            selected = selected,
                            onClick = { viewModel.selectFavorites() },
                            label = {
                                Text(
                                    text = "Favorites (${uiState.favoriteCount})",
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (selected) {
                                        Icons.Filled.Favorite
                                    } else {
                                        Icons.Outlined.FavoriteBorder
                                    },
                                    contentDescription = null,
                                    tint = if (selected) {
                                        Color(0xFFFF4D6D)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            shape = RoundedCornerShape(999.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ),
                            border = null,
                            modifier = Modifier.testTag("filter_chip_favorites")
                        )
                    }

                    // 2. User-created custom collections (long-press for Rename/Delete context menu)
                    items(
                        items = uiState.customCollections,
                        key = { "col_${it.id}" }
                    ) { collection ->
                        val isSelected = uiState.selectedCollectionId == collection.id
                        val accent = CollectionVisuals.colorFor(collection.colorHex)
                        val count = uiState.collectionItemCounts[collection.id] ?: 0
                        var showCollectionMenu by remember { mutableStateOf(false) }
                        Box {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .combinedClickable(
                                        onClick = { viewModel.onCollectionSelected(collection.id) },
                                        onLongClick = { showCollectionMenu = true }
                                    )
                                    .testTag("collection_chip_${collection.id}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = CollectionVisuals.iconFor(collection.iconKey),
                                        contentDescription = null,
                                        tint = accent,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = collection.name,
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = count.toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isSelected) accent else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            DropdownMenu(
                                expanded = showCollectionMenu,
                                onDismissRequest = { showCollectionMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Rename") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Edit,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        showCollectionMenu = false
                                        editingCollection = collection
                                        assignSelectionAfterCreate = false
                                        showCollectionEditor = true
                                    },
                                    modifier = Modifier.testTag("collection_menu_rename_${collection.id}")
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "Delete",
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    onClick = {
                                        showCollectionMenu = false
                                        viewModel.deleteCollection(collection.id)
                                    },
                                    modifier = Modifier.testTag("collection_menu_delete_${collection.id}")
                                )
                            }
                        }
                    }

                    // 3. Dynamic / Custom categories (long-press for Rename/Delete context menu)
                    items(
                        items = uiState.availableCategories,
                        key = { "cat_${it.label.lowercase()}" }
                    ) { categoryChip ->
                        val selected = uiState.selectedCategory.equals(categoryChip.label, ignoreCase = true)
                        val catIcon = DynamicCategoryHelper.iconFor(categoryChip.label)
                        val slug = categoryChip.label.lowercase().replace(Regex("[^a-z0-9]+"), "_")
                        var showCategoryMenu by remember { mutableStateOf(false) }

                        Box {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                },
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .combinedClickable(
                                        onClick = { viewModel.onCategorySelected(categoryChip.label) },
                                        onLongClick = { showCategoryMenu = true }
                                    )
                                    .testTag("filter_chip_$slug")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = catIcon,
                                        contentDescription = null,
                                        tint = if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "${categoryChip.label} (${categoryChip.count})",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                        ),
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        maxLines = 1
                                    )
                                }
                            }

                            DropdownMenu(
                                expanded = showCategoryMenu,
                                onDismissRequest = { showCategoryMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Rename") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Edit,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        showCategoryMenu = false
                                        renamingCategoryLabel = categoryChip.label
                                    },
                                    modifier = Modifier.testTag("category_menu_rename_$slug")
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "Delete",
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    onClick = {
                                        showCategoryMenu = false
                                        deletingCategoryLabel = categoryChip.label
                                    },
                                    modifier = Modifier.testTag("category_menu_delete_$slug")
                                )
                            }
                        }
                    }
                }
            }

            // Active Custom Collection Banner (shows Auto-Sort rule & quick Edit / Clear actions)
            uiState.selectedCollection?.let { activeCol ->
                val accent = CollectionVisuals.colorFor(activeCol.colorHex)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("active_collection_banner")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = CollectionVisuals.iconFor(activeCol.iconKey),
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeCol.name,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (activeCol.keywordList.isNotEmpty()) {
                                    "Auto-sort: ${activeCol.keywordList.joinToString(", ")}"
                                } else {
                                    "Tap edit to rename or add auto-sort keywords"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (uiState.isMultiSelectMode) {
                            FilledTonalButton(
                                onClick = { viewModel.removeSelectedFromActiveCategory() },
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .widthIn(max = 210.dp)
                                    .defaultMinSize(minHeight = 36.dp)
                                    .testTag("active_collection_remove_selected_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.RemoveCircleOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Remove from ${activeCol.name}",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        } else {
                            IconButton(
                                onClick = {
                                    editingCollection = activeCol
                                    assignSelectionAfterCreate = false
                                    showCollectionEditor = true
                                },
                                modifier = Modifier
                                    .size(40.dp)
                                    .testTag("active_collection_edit_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = "Edit collection",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = { viewModel.onCollectionSelected(null) },
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("active_collection_clear_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Show all items",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            IndexingBanner(
                progress = uiState.indexingProgress,
                onCancel = { viewModel.cancelIndexing() }
            )

            val cloudAiError = uiState.cloudAiIndexStatus.errorMessage?.takeIf {
                !uiState.cloudAiIndexStatus.isRunning && it.isNotBlank()
            }
            val showCloudIndexingBanner = uiState.settings.isCloudAiConfigured &&
                !uiState.isMultiSelectMode &&
                uiState.aiIndexableTotalCount > 0 &&
                (uiState.cloudAiIndexStatus.isRunning ||
                    uiState.cloudAiIndexStatus.rateLimitPaused ||
                    cloudAiError != null ||
                    (!uiState.settings.dismissedVaultAiBanner && uiState.unindexedAiCount > 0))

            AnimatedVisibility(visible = showCloudIndexingBanner) {
                val total = uiState.aiIndexableTotalCount
                val indexed = uiState.aiIndexedCount.coerceAtMost(total)
                val progressFraction = if (total > 0) {
                    (indexed.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (cloudAiError != null) {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("home_smart_ai_indexing_banner")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = if (uiState.cloudAiIndexStatus.rateLimitPaused || cloudAiError != null) {
                                    Icons.Rounded.WarningAmber
                                } else {
                                    Icons.Rounded.AutoAwesome
                                },
                                contentDescription = null,
                                tint = when {
                                    cloudAiError != null -> MaterialTheme.colorScheme.error
                                    uiState.cloudAiIndexStatus.rateLimitPaused -> MaterialTheme.colorScheme.tertiary
                                    else -> MaterialTheme.colorScheme.primary
                                },
                                modifier = Modifier.size(20.dp)
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = when {
                                            uiState.cloudAiIndexStatus.isRunning -> "Indexing photos"
                                            uiState.cloudAiIndexStatus.rateLimitPaused -> "Indexing paused"
                                            cloudAiError != null -> "Indexing paused"
                                            else -> "Index photos"
                                        },
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "$indexed / $total",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                val secondaryLine = when {
                                    uiState.cloudAiIndexStatus.rateLimitPaused ->
                                        uiState.cloudAiIndexStatus.statusMessage
                                    !uiState.cloudAiIndexStatus.isRunning && cloudAiError == null ->
                                        "${uiState.unindexedAiCount} photo${if (uiState.unindexedAiCount == 1) "" else "s"} ready"
                                    else -> null
                                }
                                if (secondaryLine != null) {
                                    Text(
                                        text = secondaryLine,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (uiState.cloudAiIndexStatus.rateLimitPaused) {
                                            MaterialTheme.colorScheme.tertiary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            if (uiState.cloudAiIndexStatus.isRunning) {
                                FilledTonalButton(
                                    onClick = { viewModel.cancelCloudAiIndexing() },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.testTag("home_pause_ai_indexing_button")
                                ) {
                                    Text("Pause")
                                }
                            } else {
                                FilledTonalButton(
                                    onClick = { viewModel.startCloudAiIndexing() },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.testTag("home_start_ai_indexing_button")
                                ) {
                                    Text(
                                        when {
                                            uiState.cloudAiIndexStatus.rateLimitPaused -> "Resume"
                                            cloudAiError != null -> "Retry"
                                            indexed > 0 -> "Resume"
                                            else -> "Start"
                                        }
                                    )
                                }
                                IconButton(
                                    onClick = { viewModel.dismissVaultAiBanner() },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Dismiss AI indexing banner",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        if (cloudAiError != null) {
                            Text(
                                text = cloudAiError,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("home_smart_ai_indexing_error")
                            )
                        }

                        if (uiState.cloudAiIndexStatus.isRunning || indexed > 0) {
                            LinearProgressIndicator(
                                progress = { progressFraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = hasLoadedInitialMedia &&
                    !uiState.settings.isCloudAiConfigured &&
                    !uiState.settings.dismissedVaultAiBanner &&
                    !uiState.isMultiSelectMode &&
                    (uiState.settings.hasCompletedInitialSetup || uiState.totalVaultCount > 0)
            ) {
                Surface(
                    onClick = { showAiSetupSheet = true },
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("home_setup_cloud_ai_card")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Connect Free AI (Google Gemini)",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "30-second setup for instant Ask AI & smart summaries — or stay 100% offline",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = "Set up AI Assistant",
                            tint = MaterialTheme.colorScheme.primary
                        )
                        IconButton(
                            onClick = { viewModel.dismissVaultAiBanner() },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss setup prompt",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            when {
                !hasLoadedInitialMedia -> {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.testTag("vault_initial_loading_indicator"),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                uiState.totalVaultCount == 0 && !uiState.indexingProgress.isRunning -> {
                    if (hasLoadedInitialMedia &&
                        uiState.screenshots.isEmpty() &&
                        uiState.hasMediaPermission &&
                        !uiState.settings.hasCompletedInitialSetup
                    ) {
                        InitialIndexingSetupState(
                            isCloudAiConfigured = uiState.settings.isCloudAiConfigured,
                            providerLabel = uiState.settings.aiProviderDisplayLabel,
                            onSetupFreeAi = { showAiSetupSheet = true },
                            onStartNow = { viewModel.completeSetupAndStartIndexing() },
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        EmptyVaultState(
                            hasMediaPermission = uiState.hasMediaPermission,
                            onPrimaryAction = { triggerScanWithPermission() },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                uiState.screenshots.isEmpty() && !uiState.indexingProgress.isRunning -> {
                    EmptyFilterResultState(
                        query = uiState.searchQuery,
                        isExpanding = uiState.isAiExpandingSearch,
                        showFavoritesOnly = uiState.showFavoritesOnly,
                        onReset = {
                            viewModel.onSearchQueryChange("")
                            viewModel.selectAll()
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                else -> {
                    val isSearching = uiState.searchQuery.isNotBlank()
                    val showPeopleStrip = uiState.settings.peopleGroupingEnabled &&
                        substantialPersonClusters.isNotEmpty() &&
                        !isSearching &&
                        !uiState.isMultiSelectMode &&
                        (
                            uiState.isAllSelected ||
                                uiState.selectedCategory.equals("People", ignoreCase = true) ||
                                uiState.selectedCategory.equals("Pets", ignoreCase = true)
                            )
                    val showOnThisDay = uiState.onThisDayMemories.isNotEmpty() &&
                        !isSearching &&
                        uiState.isAllSelected &&
                        !uiState.isMultiSelectMode
                    val headerItemCount =
                        (if (showPeopleStrip) 1 else 0) +
                            (if (showOnThisDay) 1 else 0) +
                            (if (isSearching) 1 else 0)
                    val effectiveGroupByDate = uiState.settings.groupByDate && !isSearching
                    val gridEntries = remember(uiState.screenshots, effectiveGroupByDate) {
                        buildGalleryGridEntries(
                            items = uiState.screenshots,
                            groupByDate = effectiveGroupByDate
                        )
                    }
                    val fastScrollDateLabel: (Int) -> String = remember(gridEntries, isSearching) {
                        { index ->
                            if (isSearching) {
                                ""
                            } else {
                                when (val entry = gridEntries.getOrNull(index)) {
                                    is GalleryGridEntry.MediaItem ->
                                        DateFormatters.formatMonthYear(entry.item.capturedAtMillis)
                                    is GalleryGridEntry.DateHeader ->
                                        entry.monthYearLabel.ifBlank { entry.title }
                                    null -> ""
                                }
                            }
                        }
                    }

                    val pullToRefreshState = rememberPullToRefreshState()
                    PullToRefreshBox(
                        isRefreshing = uiState.isPullRefreshing,
                        onRefresh = { viewModel.pullToRefreshVault() },
                        state = pullToRefreshState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("vault_pull_to_refresh_box")
                    ) {
                        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                            val isWide = maxWidth >= 680.dp
                            val density = LocalDensity.current
                            val prefetchCellWidthPx = remember(currentLayout, maxWidth, isWide, density) {
                                with(density) {
                                    when (currentLayout) {
                                        VaultGridLayout.MASONRY_2 -> {
                                            val cols = if (isWide) 3 else 2
                                            ((maxWidth - 32.dp - 12.dp * (cols - 1)) / cols).toPx().toInt().coerceAtLeast(128)
                                        }
                                        VaultGridLayout.COMFORTABLE_3 -> {
                                            val cols = if (isWide) 4 else 3
                                            ((maxWidth - 20.dp - 6.dp * (cols - 1)) / cols).toPx().toInt().coerceAtLeast(128)
                                        }
                                        VaultGridLayout.COMPACT_4 -> {
                                            val cols = if (isWide) 6 else 4
                                            ((maxWidth - 4.dp - 2.dp * (cols - 1)) / cols).toPx().toInt().coerceIn(96, 220)
                                        }
                                        VaultGridLayout.LIST_DETAILS -> 72.dp.roundToPx()
                                    }
                                }
                            }
                            var didPrefetchInitial by rememberSaveable { mutableStateOf(false) }
                            LaunchedEffect(hasLoadedInitialMedia, uiState.screenshots.isNotEmpty(), prefetchCellWidthPx) {
                                if (!didPrefetchInitial && hasLoadedInitialMedia && uiState.screenshots.isNotEmpty()) {
                                    didPrefetchInitial = true
                                    VaultShotImagePipeline.prefetchThumbnails(
                                        context = context,
                                        items = uiState.screenshots,
                                        cellWidthPx = prefetchCellWidthPx,
                                        cellHeightPx = if (currentLayout == VaultGridLayout.MASONRY_2) 0 else prefetchCellWidthPx,
                                        maxCount = 30
                                    )
                                }
                            }
                        when (currentLayout) {
                            VaultGridLayout.MASONRY_2 -> {
                                val columns = if (isWide) 3 else 2
                                val cellWidthPx = prefetchCellWidthPx
                                val masonryGridState = rememberLazyStaggeredGridState()
                                LazyVerticalStaggeredGrid(
                                    state = masonryGridState,
                                    columns = StaggeredGridCells.Fixed(columns),
                                    contentPadding = PaddingValues(
                                        start = 16.dp,
                                        end = 16.dp,
                                        top = 6.dp,
                                        bottom = 24.dp + bottomNavPadding
                                    ),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalItemSpacing = 12.dp,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("vault_masonry_grid")
                                ) {
                                    if (showPeopleStrip) {
                                        item(
                                            key = "people_pets_strip",
                                            span = StaggeredGridItemSpan.FullLine
                                        ) {
                                            PeoplePetsHorizontalStrip(
                                                clusters = substantialPersonClusters,
                                                clusterProgress = uiState.peopleClusterProgress,
                                                horizontalEdgeInset = 0.dp,
                                                onClusterClick = onPersonClusterClick,
                                                onSeeAllClick = {
                                                    showPeoplePetsSheet = true
                                                    viewModel.triggerPeopleClusteringIfIdle()
                                                },
                                                onRenameCluster = { id, newName ->
                                                    viewModel.renamePersonCluster(id, newName)
                                                },
                                                onMergeClusters = { targetId, sourceId, label ->
                                                    viewModel.mergePersonClusters(targetId, sourceId, label)
                                                },
                                                onToggleClusterHidden = { id, hidden ->
                                                    viewModel.setPersonClusterHidden(id, hidden)
                                                },
                                                onDeleteCluster = { id ->
                                                    viewModel.deletePersonCluster(id)
                                                }
                                            )
                                        }
                                    }
                                    if (showOnThisDay) {
                                        item(
                                            key = "on_this_day_strip",
                                            span = StaggeredGridItemSpan.FullLine
                                        ) {
                                            OnThisDayMemoriesStrip(
                                                memories = uiState.onThisDayMemories,
                                                horizontalEdgeInset = 0.dp,
                                                onMemoryClick = { id -> onScreenshotClick(id, null) },
                                                onThumbnailError = { id, err -> viewModel.onMediaThumbnailError(id, err) }
                                            )
                                        }
                                    }
                                    if (isSearching) {
                                        item(
                                            key = "search_results_header",
                                            span = StaggeredGridItemSpan.FullLine
                                        ) {
                                            SearchResultsCountHeader(
                                                count = uiState.screenshots.size,
                                                horizontalInset = 0.dp
                                            )
                                        }
                                    }
                                        items(
                                            items = gridEntries,
                                            key = { it.key },
                                            contentType = { entry ->
                                                when (entry) {
                                                    is GalleryGridEntry.DateHeader -> "date_header"
                                                    is GalleryGridEntry.MediaItem -> if (entry.item.isVideo) "video_item" else "photo_item"
                                                }
                                            },
                                            span = { entry ->
                                                if (entry is GalleryGridEntry.DateHeader) {
                                                    StaggeredGridItemSpan.FullLine
                                                } else {
                                                    StaggeredGridItemSpan.SingleLane
                                                }
                                            }
                                        ) { entry ->
                                            when (entry) {
                                                is GalleryGridEntry.DateHeader -> {
                                                    GalleryDateSectionHeader(
                                                        title = entry.title,
                                                        horizontalInset = 0.dp
                                                    )
                                                }
                                                is GalleryGridEntry.MediaItem -> {
                                                    val item = entry.item
                                                    val selectedIdx = if (uiState.isMultiSelectMode) uiState.selectedIds.indexOf(item.id) else -1
                                                    val matchedTs = if (isSearching && item.isVideo) {
                                                        uiState.matchedVideoTimestamps[item.id]
                                                    } else {
                                                        null
                                                    }
                                                    ScreenshotMasonryCard(
                                                        item = item,
                                                        thumbnailWidthPx = cellWidthPx,
                                                        selectionOrder = if (selectedIdx >= 0) selectedIdx + 1 else null,
                                                        inSelectionMode = uiState.isMultiSelectMode,
                                                        matchedTimestampMs = matchedTs,
                                                        onClick = {
                                                            if (uiState.isMultiSelectMode) {
                                                                viewModel.toggleSelection(item.id)
                                                            } else {
                                                                onScreenshotClick(item.id, matchedTs)
                                                            }
                                                        },
                                                        onTimestampClick = { ts ->
                                                            onScreenshotClick(item.id, ts)
                                                        },
                                                        onLongClick = { viewModel.toggleSelection(item.id) },
                                                        onThumbnailError = { err ->
                                                            viewModel.onMediaThumbnailError(item.id, err)
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                }
                                GalleryFastScroller(
                                    staggeredGridState = masonryGridState,
                                    itemCount = gridEntries.size,
                                    headerItemCount = headerItemCount,
                                    labelForPhotoIndex = fastScrollDateLabel,
                                    topInsetPadding = 8.dp,
                                    bottomInsetPadding = 12.dp + bottomNavPadding
                                )
                            }

                            VaultGridLayout.COMFORTABLE_3 -> {
                                val columns = if (isWide) 4 else 3
                                val cellWidthPx = prefetchCellWidthPx
                                val comfortableGridState = rememberLazyGridState()
                                LazyVerticalGrid(
                                    state = comfortableGridState,
                                    columns = GridCells.Fixed(columns),
                                    contentPadding = PaddingValues(
                                        start = 10.dp,
                                        end = 10.dp,
                                        top = 6.dp,
                                        bottom = 24.dp + bottomNavPadding
                                    ),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("vault_comfortable_grid")
                                ) {
                                    if (showPeopleStrip) {
                                        item(
                                            key = "people_pets_strip",
                                            span = { GridItemSpan(maxLineSpan) }
                                        ) {
                                            PeoplePetsHorizontalStrip(
                                                clusters = substantialPersonClusters,
                                                clusterProgress = uiState.peopleClusterProgress,
                                                horizontalEdgeInset = 4.dp,
                                                onClusterClick = onPersonClusterClick,
                                                onSeeAllClick = {
                                                    showPeoplePetsSheet = true
                                                    viewModel.triggerPeopleClusteringIfIdle()
                                                },
                                                onRenameCluster = { id, newName ->
                                                    viewModel.renamePersonCluster(id, newName)
                                                },
                                                onMergeClusters = { targetId, sourceId, label ->
                                                    viewModel.mergePersonClusters(targetId, sourceId, label)
                                                },
                                                onToggleClusterHidden = { id, hidden ->
                                                    viewModel.setPersonClusterHidden(id, hidden)
                                                },
                                                onDeleteCluster = { id ->
                                                    viewModel.deletePersonCluster(id)
                                                }
                                            )
                                        }
                                    }
                                    if (showOnThisDay) {
                                        item(
                                            key = "on_this_day_strip",
                                            span = { GridItemSpan(maxLineSpan) }
                                        ) {
                                            OnThisDayMemoriesStrip(
                                                memories = uiState.onThisDayMemories,
                                                horizontalEdgeInset = 4.dp,
                                                onMemoryClick = { id -> onScreenshotClick(id, null) },
                                                onThumbnailError = { id, err -> viewModel.onMediaThumbnailError(id, err) },
                                                modifier = Modifier.padding(bottom = 8.dp)
                                            )
                                        }
                                    }
                                    if (isSearching) {
                                        item(
                                            key = "search_results_header",
                                            span = { GridItemSpan(maxLineSpan) }
                                        ) {
                                            SearchResultsCountHeader(
                                                count = uiState.screenshots.size,
                                                horizontalInset = 4.dp
                                            )
                                        }
                                    }
                                    items(
                                        items = gridEntries,
                                        key = { it.key },
                                        contentType = { entry ->
                                            when (entry) {
                                                is GalleryGridEntry.DateHeader -> "date_header"
                                                is GalleryGridEntry.MediaItem -> if (entry.item.isVideo) "video_item" else "photo_item"
                                            }
                                        },
                                        span = { entry ->
                                            if (entry is GalleryGridEntry.DateHeader) {
                                                GridItemSpan(maxLineSpan)
                                            } else {
                                                GridItemSpan(1)
                                            }
                                        }
                                    ) { entry ->
                                        when (entry) {
                                            is GalleryGridEntry.DateHeader -> {
                                                GalleryDateSectionHeader(
                                                    title = entry.title,
                                                    horizontalInset = 4.dp
                                                )
                                            }
                                            is GalleryGridEntry.MediaItem -> {
                                                val item = entry.item
                                                val selectedIdx = if (uiState.isMultiSelectMode) uiState.selectedIds.indexOf(item.id) else -1
                                                val matchedTs = if (isSearching && item.isVideo) {
                                                    uiState.matchedVideoTimestamps[item.id]
                                                } else {
                                                    null
                                                }
                                                SquareMediaTile(
                                                    item = item,
                                                    isCompact = false,
                                                    thumbnailSizePx = cellWidthPx,
                                                    selectionOrder = if (selectedIdx >= 0) selectedIdx + 1 else null,
                                                    inSelectionMode = uiState.isMultiSelectMode,
                                                    matchedTimestampMs = matchedTs,
                                                    onClick = {
                                                        if (uiState.isMultiSelectMode) {
                                                            viewModel.toggleSelection(item.id)
                                                        } else {
                                                            onScreenshotClick(item.id, matchedTs)
                                                        }
                                                    },
                                                    onTimestampClick = { ts ->
                                                        onScreenshotClick(item.id, ts)
                                                    },
                                                    onLongClick = { viewModel.toggleSelection(item.id) },
                                                    onThumbnailError = { err ->
                                                        viewModel.onMediaThumbnailError(item.id, err)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                                GalleryFastScroller(
                                    gridState = comfortableGridState,
                                    itemCount = gridEntries.size,
                                    headerItemCount = headerItemCount,
                                    labelForPhotoIndex = fastScrollDateLabel,
                                    topInsetPadding = 8.dp,
                                    bottomInsetPadding = 12.dp + bottomNavPadding
                                )
                            }

                            VaultGridLayout.COMPACT_4 -> {
                                val columns = if (isWide) 6 else 4
                                val cellWidthPx = prefetchCellWidthPx
                                val compactGridState = rememberLazyGridState()
                                LazyVerticalGrid(
                                    state = compactGridState,
                                    columns = GridCells.Fixed(columns),
                                    contentPadding = PaddingValues(
                                        start = 2.dp,
                                        end = 2.dp,
                                        top = 4.dp,
                                        bottom = 24.dp + bottomNavPadding
                                    ),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("vault_compact_grid")
                                ) {
                                    if (showPeopleStrip) {
                                        item(
                                            key = "people_pets_strip",
                                            span = { GridItemSpan(maxLineSpan) }
                                        ) {
                                            PeoplePetsHorizontalStrip(
                                                clusters = substantialPersonClusters,
                                                clusterProgress = uiState.peopleClusterProgress,
                                                horizontalEdgeInset = 12.dp,
                                                onClusterClick = onPersonClusterClick,
                                                onSeeAllClick = {
                                                    showPeoplePetsSheet = true
                                                    viewModel.triggerPeopleClusteringIfIdle()
                                                },
                                                onRenameCluster = { id, newName ->
                                                    viewModel.renamePersonCluster(id, newName)
                                                },
                                                onMergeClusters = { targetId, sourceId, label ->
                                                    viewModel.mergePersonClusters(targetId, sourceId, label)
                                                },
                                                onToggleClusterHidden = { id, hidden ->
                                                    viewModel.setPersonClusterHidden(id, hidden)
                                                },
                                                onDeleteCluster = { id ->
                                                    viewModel.deletePersonCluster(id)
                                                }
                                            )
                                        }
                                    }
                                    if (showOnThisDay) {
                                        item(
                                            key = "on_this_day_strip",
                                            span = { GridItemSpan(maxLineSpan) }
                                        ) {
                                            OnThisDayMemoriesStrip(
                                                memories = uiState.onThisDayMemories,
                                                horizontalEdgeInset = 12.dp,
                                                onMemoryClick = { id -> onScreenshotClick(id, null) },
                                                onThumbnailError = { id, err -> viewModel.onMediaThumbnailError(id, err) },
                                                modifier = Modifier.padding(bottom = 8.dp)
                                            )
                                        }
                                    }
                                    if (isSearching) {
                                        item(
                                            key = "search_results_header",
                                            span = { GridItemSpan(maxLineSpan) }
                                        ) {
                                            SearchResultsCountHeader(
                                                count = uiState.screenshots.size,
                                                horizontalInset = 12.dp
                                            )
                                        }
                                    }
                                    items(
                                        items = gridEntries,
                                        key = { it.key },
                                        contentType = { entry ->
                                            when (entry) {
                                                is GalleryGridEntry.DateHeader -> "date_header"
                                                is GalleryGridEntry.MediaItem -> if (entry.item.isVideo) "video_item" else "photo_item"
                                            }
                                        },
                                        span = { entry ->
                                            if (entry is GalleryGridEntry.DateHeader) {
                                                GridItemSpan(maxLineSpan)
                                            } else {
                                                GridItemSpan(1)
                                            }
                                        }
                                    ) { entry ->
                                        when (entry) {
                                            is GalleryGridEntry.DateHeader -> {
                                                GalleryDateSectionHeader(
                                                    title = entry.title,
                                                    horizontalInset = 12.dp
                                                )
                                            }
                                            is GalleryGridEntry.MediaItem -> {
                                                val item = entry.item
                                                val selectedIdx = if (uiState.isMultiSelectMode) uiState.selectedIds.indexOf(item.id) else -1
                                                val matchedTs = if (isSearching && item.isVideo) {
                                                    uiState.matchedVideoTimestamps[item.id]
                                                } else {
                                                    null
                                                }
                                                val onTileClick = remember(item.id, uiState.isMultiSelectMode, matchedTs) {
                                                    {
                                                        if (uiState.isMultiSelectMode) {
                                                            viewModel.toggleSelection(item.id)
                                                        } else {
                                                            onScreenshotClick(item.id, matchedTs)
                                                        }
                                                    }
                                                }
                                                val onTileTimestampClick = remember(item.id) {
                                                    { ts: Long -> onScreenshotClick(item.id, ts) }
                                                }
                                                val onTileLongClick = remember(item.id) {
                                                    { viewModel.toggleSelection(item.id) }
                                                }
                                                val onTileThumbError = remember(item.id) {
                                                    { err: Throwable -> viewModel.onMediaThumbnailError(item.id, err) }
                                                }
                                                SquareMediaTile(
                                                    item = item,
                                                    isCompact = true,
                                                    thumbnailSizePx = cellWidthPx,
                                                    selectionOrder = if (selectedIdx >= 0) selectedIdx + 1 else null,
                                                    inSelectionMode = uiState.isMultiSelectMode,
                                                    matchedTimestampMs = matchedTs,
                                                    onClick = onTileClick,
                                                    onTimestampClick = onTileTimestampClick,
                                                    onLongClick = onTileLongClick,
                                                    onThumbnailError = onTileThumbError
                                                )
                                            }
                                        }
                                    }
                                }
                                GalleryFastScroller(
                                    gridState = compactGridState,
                                    itemCount = gridEntries.size,
                                    headerItemCount = headerItemCount,
                                    labelForPhotoIndex = fastScrollDateLabel,
                                    topInsetPadding = 6.dp,
                                    bottomInsetPadding = 12.dp + bottomNavPadding
                                )
                            }

                            VaultGridLayout.LIST_DETAILS -> {
                                val listGridState = rememberLazyGridState()
                                LazyVerticalGrid(
                                    state = listGridState,
                                    columns = GridCells.Fixed(1),
                                    contentPadding = PaddingValues(
                                        start = 16.dp,
                                        end = 16.dp,
                                        top = 6.dp,
                                        bottom = 24.dp + bottomNavPadding
                                    ),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("vault_list_details_grid")
                                ) {
                                    if (showPeopleStrip) {
                                        item(
                                            key = "people_pets_strip",
                                            span = { GridItemSpan(maxLineSpan) }
                                        ) {
                                            PeoplePetsHorizontalStrip(
                                                clusters = substantialPersonClusters,
                                                clusterProgress = uiState.peopleClusterProgress,
                                                horizontalEdgeInset = 0.dp,
                                                onClusterClick = onPersonClusterClick,
                                                onSeeAllClick = {
                                                    showPeoplePetsSheet = true
                                                    viewModel.triggerPeopleClusteringIfIdle()
                                                },
                                                onRenameCluster = { id, newName ->
                                                    viewModel.renamePersonCluster(id, newName)
                                                },
                                                onMergeClusters = { targetId, sourceId, label ->
                                                    viewModel.mergePersonClusters(targetId, sourceId, label)
                                                },
                                                onToggleClusterHidden = { id, hidden ->
                                                    viewModel.setPersonClusterHidden(id, hidden)
                                                },
                                                onDeleteCluster = { id ->
                                                    viewModel.deletePersonCluster(id)
                                                }
                                            )
                                        }
                                    }
                                    if (showOnThisDay) {
                                        item(
                                            key = "on_this_day_strip",
                                            span = { GridItemSpan(maxLineSpan) }
                                        ) {
                                            OnThisDayMemoriesStrip(
                                                memories = uiState.onThisDayMemories,
                                                horizontalEdgeInset = 0.dp,
                                                onMemoryClick = { id -> onScreenshotClick(id, null) },
                                                onThumbnailError = { id, err -> viewModel.onMediaThumbnailError(id, err) },
                                                modifier = Modifier.padding(bottom = 4.dp)
                                            )
                                        }
                                    }
                                    if (isSearching) {
                                        item(
                                            key = "search_results_header",
                                            span = { GridItemSpan(maxLineSpan) }
                                        ) {
                                            SearchResultsCountHeader(
                                                count = uiState.screenshots.size,
                                                horizontalInset = 0.dp
                                            )
                                        }
                                    }
                                    items(
                                        items = gridEntries,
                                        key = { it.key },
                                        contentType = { entry ->
                                            when (entry) {
                                                is GalleryGridEntry.DateHeader -> "date_header"
                                                is GalleryGridEntry.MediaItem -> if (entry.item.isVideo) "video_item" else "photo_item"
                                            }
                                        },
                                        span = { GridItemSpan(maxLineSpan) }
                                    ) { entry ->
                                        when (entry) {
                                            is GalleryGridEntry.DateHeader -> {
                                                GalleryDateSectionHeader(
                                                    title = entry.title,
                                                    horizontalInset = 0.dp
                                                )
                                            }
                                            is GalleryGridEntry.MediaItem -> {
                                                val item = entry.item
                                                val selectedIdx = if (uiState.isMultiSelectMode) uiState.selectedIds.indexOf(item.id) else -1
                                                val matchedTs = if (isSearching && item.isVideo) {
                                                    uiState.matchedVideoTimestamps[item.id]
                                                } else {
                                                    null
                                                }
                                                MediaListDetailsRow(
                                                    item = item,
                                                    selectionOrder = if (selectedIdx >= 0) selectedIdx + 1 else null,
                                                    inSelectionMode = uiState.isMultiSelectMode,
                                                    matchedTimestampMs = matchedTs,
                                                    onClick = {
                                                        if (uiState.isMultiSelectMode) {
                                                            viewModel.toggleSelection(item.id)
                                                        } else {
                                                            onScreenshotClick(item.id, matchedTs)
                                                        }
                                                    },
                                                    onTimestampClick = { ts ->
                                                        if (uiState.isMultiSelectMode) {
                                                            viewModel.toggleSelection(item.id)
                                                        } else {
                                                            onScreenshotClick(item.id, ts)
                                                        }
                                                    },
                                                    onLongClick = { viewModel.toggleSelection(item.id) },
                                                    onThumbnailError = { err ->
                                                        viewModel.onMediaThumbnailError(item.id, err)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                                GalleryFastScroller(
                                    gridState = listGridState,
                                    itemCount = gridEntries.size,
                                    headerItemCount = headerItemCount,
                                    labelForPhotoIndex = fastScrollDateLabel,
                                    topInsetPadding = 8.dp,
                                    bottomInsetPadding = 12.dp + bottomNavPadding
                                )
                            }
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
                .padding(bottom = 12.dp + bottomNavPadding)
        )
    }

    LaunchedEffect(uiState.settings.peopleGroupingEnabled) {
        if (!uiState.settings.peopleGroupingEnabled && showPeoplePetsSheet) {
            showPeoplePetsSheet = false
        }
    }

    if (showPeoplePetsSheet && uiState.settings.peopleGroupingEnabled) {
        PeoplePetsBottomSheet(
            allClusters = uiState.allPersonClusters,
            clusterProgress = uiState.peopleClusterProgress,
            unscannedCount = uiState.unscannedPeopleCount,
            onClusterClick = { clusterId ->
                showPeoplePetsSheet = false
                onPersonClusterClick(clusterId)
            },
            onTriggerScan = { viewModel.triggerPeopleClustering() },
            onStopScan = { viewModel.stopPeopleClustering() },
            onResetAndRescan = { viewModel.resetAndRescanPeople() },
            onRenameCluster = { id, newName -> viewModel.renamePersonCluster(id, newName) },
            onMergeClusters = { targetId, sourceId, label ->
                viewModel.mergePersonClusters(targetId, sourceId, label)
            },
            onToggleClusterHidden = { id, hidden -> viewModel.setPersonClusterHidden(id, hidden) },
            onDeleteCluster = { id -> viewModel.deletePersonCluster(id) },
            onDismiss = { showPeoplePetsSheet = false }
        )
    }

    renamingCategoryLabel?.let { oldLabel ->
        var newLabelDraft by remember(oldLabel) { mutableStateOf(oldLabel) }
        AlertDialog(
            onDismissRequest = { renamingCategoryLabel = null },
            title = { Text("Rename Category") },
            text = {
                OutlinedTextField(
                    value = newLabelDraft,
                    onValueChange = { newLabelDraft = it },
                    label = { Text("Category name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rename_category_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = newLabelDraft.trim()
                        if (trimmed.isNotEmpty()) {
                            viewModel.renameCustomCategory(oldLabel, trimmed)
                        }
                        renamingCategoryLabel = null
                    },
                    enabled = newLabelDraft.trim().isNotEmpty(),
                    modifier = Modifier.testTag("confirm_rename_category_button")
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingCategoryLabel = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    deletingCategoryLabel?.let { targetLabel ->
        AlertDialog(
            onDismissRequest = { deletingCategoryLabel = null },
            title = { Text("Delete \"$targetLabel\" Category?") },
            text = {
                Text("This removes the \"$targetLabel\" category tag from items in this category. Your photos will remain untouched in VaultShot.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteCustomCategory(targetLabel)
                        deletingCategoryLabel = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_delete_category_button")
                ) {
                    Text("Delete Category")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingCategoryLabel = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showAiSetupSheet) {
        GuidedAiSetupBottomSheet(
            settings = uiState.settings,
            onTestAndSave = { config -> viewModel.testAndSaveCloudAi(config) },
            onSaveOfflineOnly = { viewModel.saveOfflineOnlyAi() },
            onDismiss = { showAiSetupSheet = false },
            onConnected = { showAiSetupSheet = false }
        )
    }

    if (showExportSheet && uiState.selectedItems.isNotEmpty()) {
        val itemsToExport = uiState.selectedItems
        ExportSelectionSheet(
            selectedCount = itemsToExport.size,
            isExporting = uiState.isExporting,
            onSharePdf = { includeOcr ->
                coroutineScope.launch {
                    viewModel.setExporting(true)
                    try {
                        val pdfFile = VaultMediaExporter.exportToPdf(
                            context = context,
                            items = itemsToExport,
                            includeOcrText = includeOcr
                        )
                        showExportSheet = false
                        val launched = VaultMediaExporter.launchShareSheet(
                            context = context,
                            file = pdfFile,
                            mimeType = "application/pdf",
                            chooserTitle = "Share PDF Export"
                        )
                        if (launched) {
                            viewModel.clearSelection()
                        } else {
                            viewModel.showMessage("No app available to share PDF")
                        }
                    } catch (e: Exception) {
                        viewModel.showMessage("PDF export failed: ${e.message ?: "error"}")
                    } finally {
                        viewModel.setExporting(false)
                    }
                }
            },
            onSavePdf = { includeOcr ->
                coroutineScope.launch {
                    viewModel.setExporting(true)
                    try {
                        val pdfFile = VaultMediaExporter.exportToPdf(
                            context = context,
                            items = itemsToExport,
                            includeOcrText = includeOcr
                        )
                        pendingSaveFile = pdfFile
                        showExportSheet = false
                        savePdfLauncher.launch(pdfFile.name)
                    } catch (e: Exception) {
                        viewModel.showMessage("PDF export failed: ${e.message ?: "error"}")
                    } finally {
                        viewModel.setExporting(false)
                    }
                }
            },
            onShareMarkdown = {
                coroutineScope.launch {
                    viewModel.setExporting(true)
                    try {
                        val mdFile = VaultMediaExporter.exportToMarkdown(
                            context = context,
                            items = itemsToExport
                        )
                        showExportSheet = false
                        val launched = VaultMediaExporter.launchShareSheet(
                            context = context,
                            file = mdFile,
                            mimeType = "text/markdown",
                            chooserTitle = "Share Markdown Export"
                        )
                        if (launched) {
                            viewModel.clearSelection()
                        } else {
                            viewModel.showMessage("No app available to share Markdown")
                        }
                    } catch (e: Exception) {
                        viewModel.showMessage("Markdown export failed: ${e.message ?: "error"}")
                    } finally {
                        viewModel.setExporting(false)
                    }
                }
            },
            onSaveMarkdown = {
                coroutineScope.launch {
                    viewModel.setExporting(true)
                    try {
                        val mdFile = VaultMediaExporter.exportToMarkdown(
                            context = context,
                            items = itemsToExport
                        )
                        pendingSaveFile = mdFile
                        showExportSheet = false
                        saveMarkdownLauncher.launch(mdFile.name)
                    } catch (e: Exception) {
                        viewModel.showMessage("Markdown export failed: ${e.message ?: "error"}")
                    } finally {
                        viewModel.setExporting(false)
                    }
                }
            },
            onDismiss = { showExportSheet = false }
        )
    }

    if (shareLinkItemsSnapshot.isNotEmpty()) {
        val itemsToShare = shareLinkItemsSnapshot
        val sensitivity = remember(itemsToShare) {
            viewModel.evaluateSensitivity(itemsToShare)
        }
        ShareLinkBottomSheet(
            itemCount = itemsToShare.size,
            sensitivity = sensitivity,
            uiState = shareLinkState,
            items = itemsToShare,
            onCreateLink = { mode, expiry, stripExif ->
                viewModel.startShareLink(
                    items = itemsToShare,
                    mode = mode,
                    expiry = expiry,
                    stripExif = stripExif
                )
            },
            onCancelUpload = { viewModel.cancelShareLinkUpload() },
            onResetToConfigure = { viewModel.resetShareLinkState() },
            onLinkCopied = {
                viewModel.showMessage(context.getString(R.string.share_link_copied_toast))
            },
            onDismiss = {
                shareLinkItemsSnapshot = emptyList()
                viewModel.resetShareLinkState()
            }
        )
    }

    if (showFoldersAnalysisSheet) {
        val galleryBucketIds = remember(uiState.settings, deviceFolders) {
            uiState.settings.resolveGalleryBucketIds(deviceFolders)
        }
        val aiAnalyzedBucketIds = remember(uiState.settings, deviceFolders) {
            uiState.settings.resolveAiAnalyzedBucketIds(deviceFolders)
        }
        FoldersAndAnalysisBottomSheet(
            folders = deviceFolders,
            galleryBucketIds = galleryBucketIds,
            aiAnalyzedBucketIds = aiAnalyzedBucketIds,
            analyzeVideos = uiState.settings.indexVideos,
            isLoading = isLoadingFolders,
            hasMediaPermission = uiState.hasMediaPermission,
            onToggleAnalyzeVideos = { enabled ->
                if (!enabled) {
                    viewModel.setAnalyzeVideos(false)
                } else {
                    val videoPerm = MediaStoreScreenshotScanner.requiredVideoPermission()
                    if (ContextCompat.checkSelfPermission(context, videoPerm) == PackageManager.PERMISSION_GRANTED) {
                        viewModel.setAnalyzeVideos(true)
                    } else {
                        videoPermissionLauncher.launch(videoPerm)
                    }
                }
            },
            onToggleShowInGallery = { folder, enabled ->
                viewModel.toggleFolderShowInGallery(folder, enabled)
            },
            onToggleAiAnalyze = { folder, enabled ->
                viewModel.toggleFolderAiAnalyze(folder, enabled)
            },
            onRefreshFolders = { viewModel.loadDeviceFolders() },
            onRequestMediaPermission = {
                val perms = linkedSetOf(
                    MediaStoreScreenshotScanner.requiredMediaPermission(),
                    MediaStoreScreenshotScanner.requiredVideoPermission()
                ).filter {
                    ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                }
                if (perms.isNotEmpty()) {
                    mediaPermissionLauncher.launch(perms.toTypedArray())
                } else {
                    viewModel.loadDeviceFolders()
                }
            },
            onDismiss = { showFoldersAnalysisSheet = false }
        )
    }

    if (showBulkCollectionsSheet && uiState.isMultiSelectMode) {
        AssignCollectionsSheet(
            title = "Add to Category",
            subtitle = "Assign ${uiState.selectedIds.size} selected item${if (uiState.selectedIds.size == 1) "" else "s"} to a category or collection",
            collections = uiState.customCollections,
            assignedCollectionIds = emptySet(),
            onToggleCollection = { col ->
                showBulkCollectionsSheet = false
                viewModel.addSelectedItemsToCollection(col.id)
            },
            onCreateNewClick = {
                showBulkCollectionsSheet = false
                editingCollection = null
                assignSelectionAfterCreate = true
                showCollectionEditor = true
            },
            onEditCollection = { col ->
                showBulkCollectionsSheet = false
                editingCollection = col
                assignSelectionAfterCreate = false
                showCollectionEditor = true
            },
            onAssignCategory = { categoryLabel ->
                showBulkCollectionsSheet = false
                viewModel.assignCategoryToSelected(categoryLabel)
            },
            onDismiss = { showBulkCollectionsSheet = false }
        )
    }

    if (showCollectionEditor) {
        CollectionEditorDialog(
            existing = editingCollection,
            onSave = { name, iconKey, colorHex, keywords, applyToExisting ->
                val target = editingCollection
                if (target == null) {
                    viewModel.createCollection(
                        name = name,
                        iconKey = iconKey,
                        colorHex = colorHex,
                        autoSortKeywords = keywords,
                        applyToExisting = applyToExisting,
                        assignCurrentSelection = assignSelectionAfterCreate
                    )
                } else {
                    viewModel.updateCollection(
                        collection = target.copy(
                            name = name,
                            iconKey = iconKey,
                            colorHex = colorHex,
                            autoSortKeywords = keywords
                        ),
                        applyToExisting = applyToExisting
                    )
                }
            },
            onDelete = { colId -> viewModel.deleteCollection(colId) },
            onDismiss = {
                showCollectionEditor = false
                editingCollection = null
                assignSelectionAfterCreate = false
            }
        )
    }

    if (showSwipeLockTipDialog) {
        AlertDialog(
            onDismissRequest = {
                showSwipeLockTipDialog = false
                pendingSwipeLockIds = emptyList()
            },
            icon = {
                Icon(
                    imageVector = Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            title = {
                Text(stringResource(R.string.swipe_lock_tip_title))
            },
            text = {
                Text(stringResource(R.string.swipe_lock_tip_body))
            },
            confirmButton = {
                Button(
                    onClick = {
                        val idsToLock = pendingSwipeLockIds
                        showSwipeLockTipDialog = false
                        pendingSwipeLockIds = emptyList()
                        viewModel.markSwipeLockTipSeen()
                        if (idsToLock.isNotEmpty()) {
                            viewModel.clearSelection()
                            onSwipeLockItems(idsToLock)
                        }
                    },
                    modifier = Modifier.testTag("confirm_swipe_lock_tip_button")
                ) {
                    Text(stringResource(R.string.swipe_lock_tip_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showSwipeLockTipDialog = false
                        pendingSwipeLockIds = emptyList()
                    },
                    modifier = Modifier.testTag("cancel_swipe_lock_tip_button")
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun MultiSelectTopActionBar(
    selectedCount: Int,
    allSelectedFavorited: Boolean,
    activeCategoryName: String?,
    isDeleting: Boolean,
    isSharing: Boolean,
    onCancel: () -> Unit,
    onRemoveFromCategory: () -> Unit,
    onToggleFavorite: () -> Unit,
    onShare: () -> Unit,
    onShareLink: () -> Unit,
    onCompare: () -> Unit,
    onCopy: () -> Unit,
    onMoveToLockbox: () -> Unit,
    onAddToCategory: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit
) {
    val canCompare = selectedCount in 2..3
    var showMoreMenu by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("vault_multiselect_top_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("vault_multiselect_cancel_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Exit multi-select"
                    )
                }
                Text(
                    text = "$selectedCount",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                IconButton(
                    onClick = onCopy,
                    enabled = !isDeleting,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("vault_multiselect_copy_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "Copy",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }

                IconButton(
                    onClick = onShare,
                    enabled = !isSharing && !isDeleting,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("vault_multiselect_share_button")
                ) {
                    if (isSharing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = stringResource(R.string.share_selected_action),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                IconButton(
                    onClick = onShareLink,
                    enabled = !isDeleting,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("vault_multiselect_share_link_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Link,
                        contentDescription = stringResource(R.string.share_link_action),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }

                IconButton(
                    onClick = onDelete,
                    enabled = !isDeleting,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("vault_multiselect_delete_button")
                ) {
                    if (isDeleting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Move to Trash",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }

                Box {
                    IconButton(
                        onClick = { showMoreMenu = true },
                        enabled = !isDeleting,
                        modifier = Modifier
                            .size(44.dp)
                            .testTag("vault_multiselect_more_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "More actions",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    DropdownMenu(
                        expanded = showMoreMenu,
                        onDismissRequest = { showMoreMenu = false }
                    ) {
                        if (activeCategoryName != null) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "Remove from $activeCategoryName",
                                        color = MaterialTheme.colorScheme.error,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.RemoveCircleOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                },
                                onClick = {
                                    showMoreMenu = false
                                    onRemoveFromCategory()
                                },
                                modifier = Modifier.testTag("vault_multiselect_remove_from_category_button")
                            )
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Favorite") },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (allSelectedFavorited) {
                                        Icons.Filled.Favorite
                                    } else {
                                        Icons.Outlined.FavoriteBorder
                                    },
                                    contentDescription = if (allSelectedFavorited) {
                                        stringResource(R.string.favorite_remove_desc)
                                    } else {
                                        stringResource(R.string.favorite_add_desc)
                                    },
                                    tint = if (allSelectedFavorited) {
                                        Color(0xFFFF4D6D)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            },
                            onClick = {
                                showMoreMenu = false
                                onToggleFavorite()
                            },
                            modifier = Modifier.testTag("vault_multiselect_favorite_button")
                        )
                        DropdownMenuItem(
                            text = { Text("AI Compare") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.CompareArrows,
                                    contentDescription = null,
                                    tint = if (canCompare) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                    }
                                )
                            },
                            onClick = {
                                showMoreMenu = false
                                onCompare()
                            },
                            modifier = Modifier.testTag("vault_compare_button")
                        )
                        DropdownMenuItem(
                            text = { Text("Move to Lockbox") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Lock,
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                showMoreMenu = false
                                onMoveToLockbox()
                            },
                            modifier = Modifier.testTag("vault_multiselect_lockbox_button")
                        )
                        DropdownMenuItem(
                            text = { Text("Add to Category") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.CreateNewFolder,
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                showMoreMenu = false
                                onAddToCategory()
                            },
                            modifier = Modifier.testTag("vault_multiselect_category_button")
                        )
                        DropdownMenuItem(
                            text = { Text("Archive") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Archive,
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                showMoreMenu = false
                                onArchive()
                            },
                            modifier = Modifier.testTag("vault_multiselect_archive_button")
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SquareMediaTile(
    item: ScreenshotEntity,
    isCompact: Boolean,
    thumbnailSizePx: Int = 320,
    selectionOrder: Int?,
    inSelectionMode: Boolean,
    matchedTimestampMs: Long? = null,
    onClick: () -> Unit,
    onTimestampClick: ((Long) -> Unit)? = null,
    onLongClick: () -> Unit,
    onThumbnailError: (Throwable) -> Unit = {}
) {
    val context = LocalContext.current
    val countdown = remember(item.expirationDateMillis) {
        item.expirationDateMillis?.let { DateFormatters.buildCountdown(it) }
    }
    val isSelected = selectionOrder != null
    val cornerRadius = if (isCompact) 0.dp else 10.dp
    val thumbnailRequest = remember(item.previewUri, thumbnailSizePx, item.isVideo) {
        VaultShotImagePipeline.buildThumbnailRequest(
            context = context,
            uri = item.previewUri,
            widthPx = thumbnailSizePx,
            heightPx = thumbnailSizePx,
            isVideo = item.isVideo,
            crossfadeMs = 0
        )
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .then(if (!isCompact) Modifier.clip(RoundedCornerShape(cornerRadius)) else Modifier)
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .testTag("screenshot_card_${item.id}")
    ) {
        AsyncImage(
            model = thumbnailRequest,
            contentDescription = item.aiSummary,
            contentScale = ContentScale.Crop,
            onError = { errorState ->
                onThumbnailError(errorState.result.throwable)
            },
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (isSelected) {
                        Modifier
                            .padding(3.dp)
                            .clip(RoundedCornerShape(if (isCompact) 4.dp else 8.dp))
                    } else {
                        Modifier
                    }
                )
        )

        if (isSelected) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
            )
            Surface(
                shape = RoundedCornerShape(cornerRadius),
                color = Color.Transparent,
                border = BorderStroke(2.5.dp, MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxSize()
            ) {}
        }

        if (item.isVideo) {
            val formattedDuration = remember(item.durationMillis) {
                DateFormatters.formatDuration(item.durationMillis ?: 0L)
            }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(if (isCompact) 4.dp else 6.dp)
                    .background(Color(0xCC070B12), RoundedCornerShape(999.dp))
                    .padding(
                        horizontal = if (isCompact) 4.dp else 6.dp,
                        vertical = if (isCompact) 2.dp else 3.dp
                    )
                    .testTag("video_duration_badge_${item.id}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Video",
                    tint = Color.White,
                    modifier = Modifier.size(if (isCompact) 11.dp else 12.dp)
                )
                Text(
                    text = formattedDuration,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White
                )
            }
        }

        if (item.isVideo && matchedTimestampMs != null && isCompact) {
            VideoMomentTimestampChip(
                mediaId = item.id,
                timestampMs = matchedTimestampMs,
                compact = true,
                onClick = if (!inSelectionMode && onTimestampClick != null) {
                    { onTimestampClick(matchedTimestampMs) }
                } else {
                    null
                },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp)
            )
        }

        if (item.isVideo && matchedTimestampMs != null && !isCompact) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                VideoMomentTimestampChip(
                    mediaId = item.id,
                    timestampMs = matchedTimestampMs,
                    compact = true,
                    onClick = if (!inSelectionMode && onTimestampClick != null) {
                        { onTimestampClick(matchedTimestampMs) }
                    } else {
                        null
                    }
                )
                if (countdown != null) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0xCC070B12)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = countdown.color,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = countdown.shortText,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        } else if (countdown != null) {
            if (isCompact) {
                Surface(
                    shape = CircleShape,
                    color = Color(0xCC070B12),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(4.dp)
                        .size(20.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Schedule,
                            contentDescription = countdown.shortText,
                            tint = countdown.color,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xCC070B12),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Schedule,
                            contentDescription = null,
                            tint = countdown.color,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = countdown.shortText,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        val tileCategory = item.dynamicCategoryLabel
        if (!isCompact && !inSelectionMode && tileCategory != null) {
            Surface(
                shape = CircleShape,
                color = Color(0xBF070B12),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .size(24.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = DynamicCategoryHelper.iconFor(tileCategory),
                        contentDescription = tileCategory,
                        tint = DynamicCategoryHelper.accentColorFor(tileCategory),
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }

        if (inSelectionMode) {
            val badgeSize = if (isCompact) 22.dp else 26.dp
            Surface(
                shape = CircleShape,
                color = if (isSelected) MaterialTheme.colorScheme.primary else Color(0x99070B12),
                border = BorderStroke(
                    width = 1.5.dp,
                    color = if (isSelected) Color.White else Color.White.copy(alpha = 0.75f)
                ),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(if (isCompact) 4.dp else 6.dp)
                    .size(badgeSize)
                    .testTag("select_badge_${item.id}")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (selectionOrder != null) {
                        Text(
                            text = selectionOrder.toString(),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ScreenshotMasonryCard(
    item: ScreenshotEntity,
    thumbnailWidthPx: Int = 480,
    selectionOrder: Int?,
    inSelectionMode: Boolean,
    matchedTimestampMs: Long? = null,
    onClick: () -> Unit,
    onTimestampClick: ((Long) -> Unit)? = null,
    onLongClick: () -> Unit,
    onThumbnailError: (Throwable) -> Unit = {}
) {
    val context = LocalContext.current
    val countdown = remember(item.expirationDateMillis) {
        item.expirationDateMillis?.let { DateFormatters.buildCountdown(it) }
    }
    val isSelected = selectionOrder != null
    val thumbnailHeightPx = remember(thumbnailWidthPx, item.aspectRatio) {
        (thumbnailWidthPx / item.aspectRatio).toInt().coerceIn(thumbnailWidthPx / 2, thumbnailWidthPx * 2)
    }
    val thumbnailRequest = remember(item.previewUri, thumbnailWidthPx, thumbnailHeightPx, item.isVideo) {
        VaultShotImagePipeline.buildThumbnailRequest(
            context = context,
            uri = item.previewUri,
            widthPx = thumbnailWidthPx,
            heightPx = thumbnailHeightPx,
            isVideo = item.isVideo,
            crossfadeMs = 0
        )
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .testTag("screenshot_card_${item.id}"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        border = if (isSelected) {
            BorderStroke(width = 2.dp, color = MaterialTheme.colorScheme.primary)
        } else {
            null
        },
        elevation = CardDefaults.cardElevation(defaultElevation = if (isSelected) 4.dp else 0.dp)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(item.aspectRatio)
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            ) {
                AsyncImage(
                    model = thumbnailRequest,
                    contentDescription = item.aiSummary,
                    contentScale = ContentScale.Crop,
                    onError = { errorState ->
                        onThumbnailError(errorState.result.throwable)
                    },
                    modifier = Modifier.fillMaxSize()
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(68.dp)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color(0xB8070B12), Color.Transparent)
                            )
                        )
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color(0x99070B12))
                            )
                        )
                )

                DynamicCategoryBadgePill(
                    rawCategory = item.category,
                    onDarkOverlay = true,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                )

                if (item.isVideo && matchedTimestampMs != null) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        VideoMomentTimestampChip(
                            mediaId = item.id,
                            timestampMs = matchedTimestampMs,
                            compact = false,
                            onClick = if (!inSelectionMode && onTimestampClick != null) {
                                { onTimestampClick(matchedTimestampMs) }
                            } else {
                                null
                            }
                        )
                        if (countdown != null) {
                            CountdownPill(
                                badge = countdown,
                                onDarkOverlay = true
                            )
                        }
                    }
                } else if (countdown != null) {
                    CountdownPill(
                        badge = countdown,
                        onDarkOverlay = true,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp)
                    )
                }

                if (item.isVideo) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0xCC070B12),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                            .testTag("video_duration_badge_${item.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Video",
                                tint = Color.White,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = DateFormatters.formatDuration(item.durationMillis ?: 0L),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White
                            )
                        }
                    }
                }

                if (inSelectionMode) {
                    Surface(
                        shape = CircleShape,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else Color(0x99070B12),
                        border = BorderStroke(
                            width = 1.5.dp,
                            color = if (isSelected) Color.White else Color.White.copy(alpha = 0.7f)
                        ),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(28.dp)
                            .testTag("select_badge_${item.id}")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (selectionOrder != null) {
                                Text(
                                    text = selectionOrder.toString(),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                    }
                } else if (item.reminderEnabled) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(24.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.NotificationsActive,
                                contentDescription = "Reminder active",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 11.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = item.aiSummary,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = DateFormatters.formatShortDate(item.capturedAtMillis),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (item.analyzedByLlm) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = "Analyzed by AI",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InitialIndexingSetupState(
    isCloudAiConfigured: Boolean,
    providerLabel: String,
    onSetupFreeAi: () -> Unit,
    onStartNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 480.dp)
                .testTag("initial_setup_card")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(56.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isCloudAiConfigured) {
                                Icons.Rounded.CheckCircle
                            } else {
                                Icons.Rounded.AutoAwesome
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                Text(
                    text = "Ready to Scan Your Vault",
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )

                Text(
                    text = if (isCloudAiConfigured) {
                        "$providerLabel is connected. Start scanning your photos for instant search, smart categories, and Ask AI."
                    } else {
                        "VaultShot indexes your photos offline on your device. You can also connect a free Google Gemini API key anytime for smart summaries and Ask AI."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    onClick = onStartNow,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("initial_setup_start_now_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Start Scanning Vault",
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                if (!isCloudAiConfigured) {
                    OutlinedButton(
                        onClick = onSetupFreeAi,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("initial_setup_free_ai_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Connect Free AI (Optional)",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyVaultState(
    hasMediaPermission: Boolean,
    onPrimaryAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Column(
            modifier = Modifier.widthIn(max = 460.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_vault_empty_state_1795913635796),
                    contentDescription = "VaultShot offline screenshot memory illustration",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Spacer(modifier = Modifier.height(22.dp))

            Text(
                text = stringResource(R.string.empty_vault_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = if (hasMediaPermission) {
                    stringResource(R.string.empty_vault_ready_subtitle)
                } else {
                    stringResource(R.string.empty_vault_permission_subtitle)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = onPrimaryAction,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag(
                        if (hasMediaPermission) "scan_screenshots_button" else "grant_media_permission_button"
                    ),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Icon(
                    imageVector = if (hasMediaPermission) Icons.Rounded.DocumentScanner else Icons.Rounded.PhotoLibrary,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (hasMediaPermission) {
                        stringResource(R.string.action_scan_screenshots)
                    } else {
                        stringResource(R.string.action_grant_photo_access)
                    },
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@Composable
private fun EmptyFilterResultState(
    query: String,
    isExpanding: Boolean = false,
    showFavoritesOnly: Boolean = false,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.size(68.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (isExpanding) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(28.dp),
                        strokeWidth = 2.5.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Icon(
                        imageVector = if (showFavoritesOnly && query.isBlank()) {
                            Icons.Outlined.FavoriteBorder
                        } else {
                            Icons.Rounded.SearchOff
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = when {
                isExpanding -> stringResource(R.string.search_expanding_title)
                showFavoritesOnly && query.isBlank() -> stringResource(R.string.favorites_empty_title)
                else -> stringResource(R.string.empty_search_title)
            },
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = when {
                isExpanding && query.isNotBlank() ->
                    stringResource(R.string.search_expanding_subtitle, query)
                query.isNotBlank() ->
                    "No screenshots matched \"$query\"."
                showFavoritesOnly ->
                    stringResource(R.string.favorites_empty_subtitle)
                else ->
                    stringResource(R.string.empty_search_subtitle)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(16.dp))
        AnimatedVisibility(visible = !isExpanding) {
            OutlinedButton(
                onClick = onReset,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.testTag("reset_filters_button")
            ) {
                Text("Clear Search & Filters")
            }
        }
    }
}

@Composable
private fun OnThisDayMemoriesStrip(
    memories: List<OnThisDayMemory>,
    horizontalEdgeInset: Dp,
    onMemoryClick: (Long) -> Unit,
    onThumbnailError: (Long, Throwable) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    if (memories.isEmpty()) return
    val context = LocalContext.current
    val todayLabel = remember {
        SimpleDateFormat("MMM d", Locale.getDefault()).format(Date())
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 6.dp)
            .testTag("on_this_day_strip"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalEdgeInset),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.History,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = "On This Day",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = todayLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = horizontalEdgeInset),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(
                items = memories,
                key = { "memory_${it.item.id}" }
            ) { memory ->
                val yearsLabel = if (memory.yearsAgo == 1) {
                    "1 year ago"
                } else {
                    "${memory.yearsAgo} years ago"
                }
                Surface(
                    onClick = { onMemoryClick(memory.item.id) },
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .width(136.dp)
                        .height(172.dp)
                        .testTag("on_this_day_card_${memory.item.id}")
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        val memoryWidthPx = with(LocalDensity.current) { 136.dp.roundToPx() }
                        val memoryHeightPx = with(LocalDensity.current) { 172.dp.roundToPx() }
                        val memoryRequest = remember(memory.item.previewUri, memoryWidthPx, memoryHeightPx, memory.item.isVideo) {
                            VaultShotImagePipeline.buildThumbnailRequest(
                                context = context,
                                uri = memory.item.previewUri,
                                widthPx = memoryWidthPx,
                                heightPx = memoryHeightPx,
                                isVideo = memory.item.isVideo
                            )
                        }
                        AsyncImage(
                            model = memoryRequest,
                            contentDescription = "Memory from $yearsLabel",
                            contentScale = ContentScale.Crop,
                            onError = { errorState ->
                                onThumbnailError(memory.item.id, errorState.result.throwable)
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        colorStops = arrayOf(
                                            0.0f to Color.Black.copy(alpha = 0.08f),
                                            0.48f to Color.Transparent,
                                            1.0f to Color.Black.copy(alpha = 0.78f)
                                        )
                                    )
                                )
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color.Black.copy(alpha = 0.45f),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                        ) {
                            Text(
                                text = memory.year.toString(),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(horizontal = 10.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = yearsLabel,
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = FontWeight.Bold
                                ),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

