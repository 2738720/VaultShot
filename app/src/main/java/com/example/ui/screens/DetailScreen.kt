package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.local.CustomCollectionEntity
import com.example.data.local.ScreenshotEntity
import com.example.data.model.DynamicCategoryHelper
import com.example.data.model.QuickAction
import com.example.data.model.QuickActionType
import com.example.data.repository.ScreenshotRepository
import com.example.domain.media.MediaClipboardHelper
import com.example.ui.components.AssignCollectionsSheet
import com.example.ui.components.CollectionEditorDialog
import com.example.ui.components.CollectionVisuals
import com.example.ui.components.DetailAskAiSheet
import com.example.ui.components.DetailInfoSheet
import com.example.ui.components.DetailSheetMode
import com.example.ui.components.GuidedAiSetupBottomSheet
import com.example.ui.components.InlineExoVideoPlayer
import com.example.ui.components.ShowPassFullScreenModal
import com.example.ui.components.TagPhotoToClusterBottomSheet
import com.example.ui.viewmodel.DetailViewModel
import kotlinx.coroutines.flow.distinctUntilChanged

private val CanvasDarkBackground = Color(0xFF06090F)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DetailScreen(
    viewModel: DetailViewModel,
    onNavigateBack: () -> Unit,
    onEditPhoto: (Long) -> Unit,
    onEditVideo: (Long) -> Unit,
    onShareSafe: (Long) -> Unit,
    onSmartCrop: (Long) -> Unit,
    onSmartTranslate: (Long) -> Unit,
    onOpenPersonCluster: (Long) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var chromeVisible by remember { mutableStateOf(true) }
    var sheetMode by remember { mutableStateOf(DetailSheetMode.NONE) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showCategoryDialog by remember { mutableStateOf(false) }
    var showSummaryDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showSensitiveAutoPrompt by remember { mutableStateOf(false) }
    var promptedSensitiveIds by remember { mutableStateOf(emptySet<Long>()) }
    var showPassModal by remember { mutableStateOf(false) }
    var showAssignCollectionsSheet by remember { mutableStateOf(false) }
    var showTagPersonSheet by remember { mutableStateOf(false) }
    var showCollectionEditor by remember { mutableStateOf(false) }
    var editingCollection by remember { mutableStateOf<CustomCollectionEntity?>(null) }
    var showAiSetupSheet by remember { mutableStateOf(false) }
    var pendingAiActionAfterSetup by remember { mutableStateOf<String?>(null) }

    var activeScale by remember { mutableFloatStateOf(1f) }
    var activeOffset by remember { mutableStateOf(Offset.Zero) }
    var videoPlayToggleNonce by remember { mutableIntStateOf(0) }
    var isActiveVideoPlaying by remember { mutableStateOf(false) }

    BackHandler(enabled = sheetMode != DetailSheetMode.NONE) {
        sheetMode = DetailSheetMode.NONE
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.toggleReminder(enabled = true)
        }
    }

    val publicDeleteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.showMessage("Moved to Lockbox and removed public gallery copy")
        } else {
            viewModel.showMessage("Moved to Lockbox (public copy kept in gallery)")
        }
    }

    fun triggerMoveToLockbox() {
        viewModel.moveToLockbox(
            onNeedsPublicDeletePrompt = { intentSender ->
                publicDeleteLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
            },
            onMovedWithoutPrompt = { deletedLegacy ->
                viewModel.showMessage(
                    if (deletedLegacy) {
                        "Moved to Lockbox and removed public copy"
                    } else {
                        "Moved to private Lockbox"
                    }
                )
            }
        )
    }

    LaunchedEffect(uiState.shouldNavigateBack) {
        if (uiState.shouldNavigateBack) {
            onNavigateBack()
        }
    }

    LaunchedEffect(
        uiState.screenshot?.id,
        uiState.screenshot?.isLocked,
        uiState.isSensitiveDetected,
        uiState.lockboxAutoPromptEnabled
    ) {
        val item = uiState.screenshot
        if (item != null &&
            !item.isLocked &&
            uiState.isSensitiveDetected &&
            uiState.lockboxAutoPromptEnabled &&
            item.id !in promptedSensitiveIds
        ) {
            promptedSensitiveIds = promptedSensitiveIds + item.id
            showSensitiveAutoPrompt = true
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    val screenshot = uiState.screenshot
    val mediaItems = uiState.mediaItems

    if (screenshot == null || mediaItems.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(CanvasDarkBackground),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        }
        return
    }

    val initialPageIndex = remember(mediaItems.isNotEmpty()) {
        mediaItems.indexOfFirst { it.id == uiState.activeItemId }.coerceAtLeast(0)
    }

    val pagerState = rememberPagerState(
        initialPage = initialPageIndex.coerceIn(0, (mediaItems.size - 1).coerceAtLeast(0)),
        pageCount = { mediaItems.size }
    )

    // Keep ViewModel synced when the user swipes left/right
    LaunchedEffect(pagerState, mediaItems) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect { page ->
                val item = mediaItems.getOrNull(page)
                if (item != null) {
                    activeScale = 1f
                    activeOffset = Offset.Zero
                    isActiveVideoPlaying = false
                    viewModel.setActiveItem(item.id)
                }
            }
    }

    // Re-sync pager if activeItemId changes due to deletion/lockbox removal
    LaunchedEffect(uiState.activeItemId, mediaItems.size) {
        val targetIndex = mediaItems.indexOfFirst { it.id == uiState.activeItemId }
        if (targetIndex >= 0 && targetIndex != pagerState.currentPage) {
            pagerState.scrollToPage(targetIndex)
        }
    }

    fun copyToClipboard(label: String, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        viewModel.showMessage("$label copied to clipboard")
    }

    fun handleQuickAction(action: QuickAction) {
        when (action.type) {
            QuickActionType.OPEN_URL -> {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(action.value))
                runCatching { context.startActivity(intent) }
                    .onFailure { copyToClipboard("Link", action.value) }
            }
            QuickActionType.OPEN_MAPS -> {
                val geoIntent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("geo:0,0?q=${Uri.encode(action.value)}")
                )
                val opened = runCatching { context.startActivity(geoIntent) }.isSuccess
                if (!opened) {
                    val webMaps = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://maps.google.com/?q=${Uri.encode(action.value)}")
                    )
                    runCatching { context.startActivity(webMaps) }
                        .onFailure { copyToClipboard("Address", action.value) }
                }
            }
            QuickActionType.ADD_TO_CALENDAR -> {
                val eventTitle = action.subtitle?.takeIf { it.isNotBlank() }
                    ?: screenshot.aiSummary.ifBlank { screenshot.displayName }
                val calIntent = Intent(Intent.ACTION_INSERT).apply {
                    data = CalendarContract.Events.CONTENT_URI
                    putExtra(CalendarContract.Events.TITLE, eventTitle)
                    action.eventTimeMillis?.let { startMillis ->
                        putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
                        putExtra(CalendarContract.EXTRA_EVENT_END_TIME, startMillis + 3_600_000L)
                    }
                    val desc = screenshot.userNote?.takeIf { it.isNotBlank() }
                        ?: screenshot.ocrText.take(300)
                    if (desc.isNotBlank()) {
                        putExtra(CalendarContract.Events.DESCRIPTION, desc)
                    }
                }
                runCatching { context.startActivity(calIntent) }
                    .onFailure { copyToClipboard("Event date", action.value) }
            }
            QuickActionType.CALL_PHONE -> {
                val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${action.value}"))
                runCatching { context.startActivity(intent) }
                    .onFailure { copyToClipboard("Phone", action.value) }
            }
            QuickActionType.SEND_EMAIL -> {
                val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${action.value}"))
                runCatching { context.startActivity(intent) }
                    .onFailure { copyToClipboard("Email", action.value) }
            }
            QuickActionType.COPY_WIFI_PASSWORD -> copyToClipboard("Wi-Fi password", action.value)
            QuickActionType.COPY_TRACKING -> copyToClipboard("Tracking number", action.value)
            QuickActionType.COPY_CODE -> copyToClipboard("Code", action.value)
            QuickActionType.COPY_PARKING_SPOT -> copyToClipboard("Parking spot", action.value)
        }
    }

    fun onReminderSwitchChanged(checked: Boolean) {
        if (checked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        viewModel.toggleReminder(enabled = checked)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(CanvasDarkBackground)
    ) {
        val screenHeight = maxHeight
        val maxSheetHeight = (screenHeight * 0.56f).coerceAtLeast(320.dp)
        val mediaBottomPadding by animateDpAsState(
            targetValue = 0.dp,
            animationSpec = tween(durationMillis = 200),
            label = "media_bottom_inset"
        )

        // 1. SWIPEABLE DARK CANVAS PAGER
        HorizontalPager(
            state = pagerState,
            key = { index -> mediaItems[index].id },
            userScrollEnabled = activeScale <= 1.05f,
            beyondViewportPageCount = 1,
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = mediaBottomPadding)
                .testTag("detail_media_pager")
        ) { page ->
            val pageItem = mediaItems[page]
            val isCurrentPage = page == pagerState.currentPage
            val pageScale = if (isCurrentPage) activeScale else 1f
            val pageOffset = if (isCurrentPage) activeOffset else Offset.Zero

            if (pageItem.isVideo) {
                InlineExoVideoPlayer(
                    videoUri = pageItem.effectiveMediaUri,
                    previewUri = pageItem.previewUri,
                    contentDescription = pageItem.displayName,
                    fallbackDurationMillis = pageItem.durationMillis ?: 0L,
                    isActivePage = isCurrentPage,
                    controlsVisible = chromeVisible,
                    isSheetOpen = sheetMode != DetailSheetMode.NONE,
                    playToggleNonce = if (isCurrentPage) videoPlayToggleNonce else 0,
                    onPlayingStateChanged = { playing ->
                        if (isCurrentPage) {
                            isActiveVideoPlaying = playing
                        }
                    },
                    onToggleChrome = {
                        if (sheetMode != DetailSheetMode.NONE) {
                            sheetMode = DetailSheetMode.NONE
                        } else {
                            chromeVisible = !chromeVisible
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (isCurrentPage) {
                                Modifier
                                    .pointerInput(pageItem.id, sheetMode) {
                                        awaitEachGesture {
                                            awaitFirstDown(requireUnconsumed = false)
                                            var totalDx = 0f
                                            var totalDy = 0f
                                            var multiTouchUsed = false

                                            do {
                                                val event = awaitPointerEvent()
                                                val pressedCount = event.changes.count { it.pressed }
                                                if (pressedCount >= 2) {
                                                    multiTouchUsed = true
                                                    val zoomChange = event.calculateZoom()
                                                    val panChange = event.calculatePan()
                                                    val nextScale = (activeScale * zoomChange).coerceIn(1f, 4f)
                                                    activeScale = nextScale
                                                    activeOffset = if (nextScale > 1.02f) {
                                                        Offset(
                                                            x = (activeOffset.x + panChange.x).coerceIn(-650f, 650f),
                                                            y = (activeOffset.y + panChange.y).coerceIn(-850f, 850f)
                                                        )
                                                    } else {
                                                        Offset.Zero
                                                    }
                                                    event.changes.forEach { if (it.pressed) it.consume() }
                                                } else if (pressedCount == 1) {
                                                    val panChange = event.calculatePan()
                                                    if (activeScale > 1.05f) {
                                                        activeOffset = Offset(
                                                            x = (activeOffset.x + panChange.x).coerceIn(-650f, 650f),
                                                            y = (activeOffset.y + panChange.y).coerceIn(-850f, 850f)
                                                        )
                                                        event.changes.forEach { if (it.pressed) it.consume() }
                                                    } else {
                                                        // Leave horizontal drag unconsumed so HorizontalPager swipes smoothly!
                                                        totalDx += panChange.x
                                                        totalDy += panChange.y
                                                    }
                                                }
                                            } while (event.changes.any { it.pressed })

                                            if (!multiTouchUsed &&
                                                activeScale <= 1.05f &&
                                                sheetMode == DetailSheetMode.NONE &&
                                                totalDy < -72f &&
                                                kotlin.math.abs(totalDy) > kotlin.math.abs(totalDx) * 1.35f
                                            ) {
                                                chromeVisible = true
                                                sheetMode = DetailSheetMode.INFO
                                            }
                                        }
                                    }
                                    .pointerInput(pageItem.id, sheetMode) {
                                        detectTapGestures(
                                            onTap = {
                                                if (sheetMode != DetailSheetMode.NONE) {
                                                    sheetMode = DetailSheetMode.NONE
                                                } else {
                                                    chromeVisible = !chromeVisible
                                                }
                                            },
                                            onDoubleTap = {
                                                if (activeScale > 1.1f) {
                                                    activeScale = 1f
                                                    activeOffset = Offset.Zero
                                                } else {
                                                    activeScale = 2.25f
                                                }
                                            }
                                        )
                                    }
                            } else {
                                Modifier
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(pageItem.previewUri)
                            .crossfade(true)
                            .build(),
                        contentDescription = pageItem.displayName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = pageScale,
                                scaleY = pageScale,
                                translationX = pageOffset.x,
                                translationY = pageOffset.y
                            )
                    )
                }
            }
        }

        // 2. MINIMALIST GOOGLE PHOTOS-STYLE TOP BAR
        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { -it / 2 },
            exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { -it / 2 },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xCC05080E),
                                Color(0x5505080E),
                                Color.Transparent
                            )
                        )
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Left: Back button
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("detail_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White
                    )
                }

                val isExternalTransient = screenshot.id == ScreenshotRepository.EXTERNAL_VIEW_ITEM_ID

                // Center/Right: Optional zoom reset OR Save-to-Vault / Category chip + Overflow menu
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (activeScale > 1.05f) {
                        Surface(
                            onClick = {
                                activeScale = 1f
                                activeOffset = Offset.Zero
                            },
                            shape = RoundedCornerShape(999.dp),
                            color = Color(0xCC0A0F18),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ZoomOutMap,
                                    contentDescription = "Reset zoom",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "${(activeScale * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color.White
                                )
                            }
                        }
                    }

                    if (isExternalTransient) {
                        Surface(
                            onClick = { viewModel.saveExternalToVault() },
                            enabled = !uiState.isReanalyzing,
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 36.dp)
                                .testTag("detail_save_external_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (uiState.isReanalyzing) {
                                    CircularProgressIndicator(
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.SaveAlt,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                                Text(
                                    text = if (uiState.isReanalyzing) "Saving…" else "Save to Vault",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                    } else {
                        // Tappable Category chip
                        val catAccent = com.example.data.model.DynamicCategoryHelper.accentColorFor(screenshot.category)
                        val catIcon = com.example.data.model.DynamicCategoryHelper.iconFor(screenshot.category)
                        Surface(
                            onClick = { showCategoryDialog = true },
                            shape = RoundedCornerShape(999.dp),
                            color = Color(0xCC0D131F),
                            border = BorderStroke(
                                1.dp,
                                catAccent.copy(alpha = 0.65f)
                            ),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 36.dp)
                                .testTag("edit_category_chip")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = catIcon,
                                    contentDescription = null,
                                    tint = catAccent,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = screenshot.displayCategoryLabel,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color(0xFFF8FAFC),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = "Change category",
                                    tint = Color.White.copy(alpha = 0.72f),
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }

                        // Single Lockbox / Archive / Delete overflow menu
                        Box {
                            IconButton(
                                onClick = { showOverflowMenu = true },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("detail_overflow_menu_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MoreVert,
                                    contentDescription = "More options",
                                    tint = Color.White
                                )
                            }

                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (uiState.isExtractingText) "Extracting Text…" else "Extract / Copy Text"
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.ContentCopy,
                                            contentDescription = null
                                        )
                                    },
                                    enabled = !uiState.isExtractingText,
                                    onClick = {
                                        showOverflowMenu = false
                                        viewModel.extractAndCopyText { extractedText ->
                                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                            cm.setPrimaryClip(ClipData.newPlainText("Extracted text", extractedText))
                                        }
                                    },
                                    modifier = Modifier.testTag("detail_extract_copy_text_menu_item")
                                )

                                if (screenshot.isLocked) {
                                    DropdownMenuItem(
                                        text = { Text("Export Back to Gallery") },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Rounded.FileUpload,
                                                contentDescription = null
                                            )
                                        },
                                        enabled = !uiState.isLockboxBusy,
                                        onClick = {
                                            showOverflowMenu = false
                                            viewModel.exportFromLockboxToGallery()
                                        },
                                        modifier = Modifier.testTag("detail_export_gallery_button")
                                    )
                                } else {
                                    DropdownMenuItem(
                                        text = { Text("Move to Lockbox") },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Rounded.Lock,
                                                contentDescription = null
                                            )
                                        },
                                        enabled = !uiState.isLockboxBusy,
                                        onClick = {
                                            showOverflowMenu = false
                                            triggerMoveToLockbox()
                                        },
                                        modifier = Modifier.testTag("detail_move_to_lockbox_button")
                                    )

                                    DropdownMenuItem(
                                        text = { Text(if (screenshot.isArchived) "Unarchive" else "Archive") },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (screenshot.isArchived) {
                                                    Icons.Rounded.Unarchive
                                                } else {
                                                    Icons.Rounded.Archive
                                                },
                                                contentDescription = null
                                            )
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            viewModel.toggleArchive()
                                        },
                                        modifier = Modifier.testTag("detail_archive_button")
                                    )
                                }

                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (screenshot.isLocked) "Delete Permanently" else "Delete",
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
                                        showOverflowMenu = false
                                        showDeleteConfirm = true
                                    },
                                    modifier = Modifier.testTag("detail_delete_button")
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. HIGH-CONTRAST SOLID DARK TRANSLUCENT BOTTOM ACTION BAR (+ floating Show Pass pill if QR detected)
        AnimatedVisibility(
            visible = chromeVisible && sheetMode == DetailSheetMode.NONE,
            enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 2 },
            exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val detectedPass = uiState.barcodePass
                if (!screenshot.isVideo && detectedPass != null) {
                    Surface(
                        onClick = { showPassModal = true },
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.tertiary,
                        shadowElevation = 4.dp,
                        modifier = Modifier
                            .padding(bottom = 10.dp)
                            .testTag("detail_show_pass_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.QrCode2,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Show Pass (${detectedPass.formatLabel})",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onTertiary
                            )
                        }
                    }
                }

                Surface(
                    color = Color(0xE60B111A),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                    ) {
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = Color.White.copy(alpha = 0.12f)
                        )
                        DetailBottomActionBar(
                            isVideo = screenshot.isVideo,
                            isVideoPlaying = isActiveVideoPlaying,
                            onEditPhoto = { onEditPhoto(screenshot.id) },
                            onEditVideo = { onEditVideo(screenshot.id) },
                            onShareSafe = { onShareSafe(screenshot.id) },
                            onSmartCrop = { onSmartCrop(screenshot.id) },
                            onTranslate = { onSmartTranslate(screenshot.id) },
                            onCopy = {
                                val copied = MediaClipboardHelper.copyMediaToClipboard(
                                    context,
                                    listOf(screenshot)
                                )
                                viewModel.showMessage(
                                    if (copied > 0) "Copied to clipboard" else "Unable to copy media"
                                )
                            },
                            onToggleVideoPlay = { videoPlayToggleNonce += 1 },
                            onAskAi = {
                                if (uiState.isCloudAiConfigured) {
                                    sheetMode = DetailSheetMode.ASK_AI
                                } else {
                                    pendingAiActionAfterSetup = "ask"
                                    showAiSetupSheet = true
                                }
                            },
                            onInfo = { sheetMode = DetailSheetMode.INFO }
                        )
                    }
                }
            }
        }

        // 4. MATERIAL 3 MODAL BOTTOM SHEET FOR DETAILS / INFO (swipe down anywhere to dismiss)
        if (sheetMode == DetailSheetMode.INFO) {
            DetailInfoSheet(
                screenshot = screenshot,
                maxSheetHeight = maxSheetHeight,
                quickActions = uiState.quickActions,
                isSensitiveDetected = uiState.isSensitiveDetected,
                sensitiveReason = uiState.sensitiveReason,
                isReanalyzing = uiState.isReanalyzing,
                isExtractingText = uiState.isExtractingText,
                isLockboxBusy = uiState.isLockboxBusy,
                isCloudAiConfigured = uiState.isCloudAiConfigured,
                aiProviderLabel = uiState.aiProviderLabel,
                customCollections = uiState.customCollections,
                assignedCollectionIds = uiState.assignedCollectionIds,
                peopleGroupingEnabled = uiState.settings.peopleGroupingEnabled,
                linkedPersonClusters = uiState.linkedPersonClusters,
                onPersonClusterClick = { clusterId ->
                    sheetMode = DetailSheetMode.NONE
                    onOpenPersonCluster(clusterId)
                },
                onRemovePersonCluster = { clusterId, label ->
                    viewModel.removePhotoFromPersonCluster(clusterId, label)
                },
                onAddPersonClusterClick = { showTagPersonSheet = true },
                onManageCollections = { showAssignCollectionsSheet = true },
                onGenerateWithAi = { viewModel.generateAiSummary() },
                onEditSummary = { showSummaryDialog = true },
                onUpdateUserNote = { note -> viewModel.updateUserNote(note) },
                onSetSelfDestruct = { preset -> viewModel.setSelfDestructPreset(preset) },
                onToggleReminder = { enabled -> onReminderSwitchChanged(enabled) },
                onQuickAction = { action -> handleQuickAction(action) },
                onExtractAndCopyText = {
                    viewModel.extractAndCopyText { extractedText ->
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Extracted text", extractedText))
                    }
                },
                onCopyAllOcr = { copyToClipboard("OCR text", screenshot.ocrText) },
                onMoveToLockbox = { triggerMoveToLockbox() },
                onSetupCloudAi = {
                    pendingAiActionAfterSetup = "summary"
                    showAiSetupSheet = true
                },
                onDismiss = { sheetMode = DetailSheetMode.NONE }
            )
        }

        // 5. MATERIAL 3 MODAL BOTTOM SHEET FOR ASK AI (swipe down anywhere to dismiss)
        if (sheetMode == DetailSheetMode.ASK_AI) {
            DetailAskAiSheet(
                itemId = screenshot.id,
                isVideo = screenshot.isVideo,
                maxSheetHeight = maxSheetHeight,
                isCloudAiConfigured = uiState.isCloudAiConfigured,
                aiProviderLabel = uiState.aiProviderLabel,
                messages = uiState.askMessages,
                isGenerating = uiState.isAskingAi,
                onAskQuestion = { q -> viewModel.askQuestion(q) },
                onCopyAnswer = { answer -> copyToClipboard("Answer", answer) },
                onClearChat = { viewModel.clearAskChat() },
                onSetupCloudAi = {
                    pendingAiActionAfterSetup = "ask"
                    showAiSetupSheet = true
                },
                onDismiss = { sheetMode = DetailSheetMode.NONE }
            )
        }

        // Floating Snackbar positioned above bottom chrome
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = if (sheetMode == DetailSheetMode.NONE) 96.dp else 16.dp)
        )
    }

    // Dynamic Category & Collections Picker Dialog (exclusively user collections & dynamic AI categories)
    if (showCategoryDialog) {
        var customCategoryDraft by remember(screenshot.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCategoryDialog = false },
            title = { Text("Category & Collections") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (uiState.customCollections.isNotEmpty()) {
                        Text(
                            text = "YOUR COLLECTIONS",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            uiState.customCollections.forEach { collection ->
                                val isAssigned = collection.id in uiState.assignedCollectionIds
                                val accent = CollectionVisuals.colorFor(collection.colorHex)
                                FilterChip(
                                    selected = isAssigned,
                                    onClick = { viewModel.toggleCollectionMembership(collection.id) },
                                    label = { Text(collection.name) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = CollectionVisuals.iconFor(collection.iconKey),
                                            contentDescription = null,
                                            tint = accent,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    modifier = Modifier.testTag("category_picker_col_${collection.id}")
                                )
                            }
                        }
                    }

                    if (uiState.availableDynamicCategories.isNotEmpty()) {
                        Text(
                            text = "AI CATEGORIES",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            uiState.availableDynamicCategories.forEach { categoryLabel ->
                                val isSelected = screenshot.displayCategoryLabel.equals(categoryLabel, ignoreCase = true)
                                FilterChip(
                                    selected = isSelected,
                                    onClick = {
                                        viewModel.updateCategoryLabel(categoryLabel)
                                        showCategoryDialog = false
                                    },
                                    label = { Text(categoryLabel) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = DynamicCategoryHelper.iconFor(categoryLabel),
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    modifier = Modifier.testTag(
                                        "category_option_${categoryLabel.lowercase().replace(Regex("[^a-z0-9]+"), "_")}"
                                    )
                                )
                            }
                        }
                    } else if (uiState.customCollections.isEmpty()) {
                        Text(
                            text = "Run Smart AI Indexing or create a collection to organize photos automatically, or type a category below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    OutlinedTextField(
                        value = customCategoryDraft,
                        onValueChange = { customCategoryDraft = it },
                        label = { Text("Custom category") },
                        placeholder = { Text("e.g., Travel, Pets, Work…") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("custom_category_input")
                    )
                }
            },
            confirmButton = {
                if (customCategoryDraft.trim().isNotEmpty()) {
                    Button(
                        onClick = {
                            viewModel.updateCategoryLabel(customCategoryDraft.trim())
                            showCategoryDialog = false
                        },
                        modifier = Modifier.testTag("apply_custom_category_button")
                    ) {
                        Text("Apply")
                    }
                } else {
                    TextButton(onClick = { showCategoryDialog = false }) {
                        Text("Done")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showCategoryDialog = false
                        showAssignCollectionsSheet = true
                    }
                ) {
                    Text("+ New Collection")
                }
            }
        )
    }

    // Edit Summary Dialog
    if (showSummaryDialog) {
        var draft by remember(screenshot.id, screenshot.aiSummary) {
            mutableStateOf(screenshot.aiSummary)
        }
        AlertDialog(
            onDismissRequest = { showSummaryDialog = false },
            title = { Text("Edit Summary") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("Summary") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.updateSummary(draft)
                        showSummaryDialog = false
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSummaryDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Delete Confirmation Dialog
    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = {
                Text(if (screenshot.isLocked) "Delete Permanently?" else "Remove from VaultShot?")
            },
            text = {
                Text(
                    if (screenshot.isLocked) {
                        "This permanently deletes the private Lockbox copy and cannot be undone."
                    } else {
                        "This removes the item and its extracted index from VaultShot. Your original device gallery file is not deleted."
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        viewModel.delete()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text(if (screenshot.isLocked) "Delete Permanently" else "Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Sensitive Item Lockbox Prompt
    if (showSensitiveAutoPrompt) {
        AlertDialog(
            onDismissRequest = { showSensitiveAutoPrompt = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = { Text("Move Sensitive Item to Lockbox?") },
            text = {
                Text(
                    "${uiState.sensitiveReason ?: "Sensitive info was detected in this image."} Moving it to the biometric Lockbox stores a private copy inside the app, hides it from Vault & search, and lets you remove the public gallery copy."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSensitiveAutoPrompt = false
                        triggerMoveToLockbox()
                    },
                    modifier = Modifier.testTag("confirm_move_to_lockbox_dialog_button")
                ) {
                    Text("Move to Lockbox")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSensitiveAutoPrompt = false }) {
                    Text("Keep in Vault")
                }
            }
        )
    }

    val activePass = uiState.barcodePass
    if (showPassModal && activePass != null) {
        ShowPassFullScreenModal(
            pass = activePass,
            title = screenshot.aiSummary.ifBlank { screenshot.displayName },
            onCopyCode = { value -> copyToClipboard(activePass.formatLabel, value) },
            onDismiss = { showPassModal = false }
        )
    }

    if (showAssignCollectionsSheet) {
        AssignCollectionsSheet(
            title = "Custom Collections",
            subtitle = "Toggle collections for this item or create a new auto-sort rule",
            collections = uiState.customCollections,
            assignedCollectionIds = uiState.assignedCollectionIds,
            onToggleCollection = { col ->
                viewModel.toggleCollectionMembership(col.id)
            },
            onCreateNewClick = {
                showAssignCollectionsSheet = false
                editingCollection = null
                showCollectionEditor = true
            },
            onEditCollection = { col ->
                showAssignCollectionsSheet = false
                editingCollection = col
                showCollectionEditor = true
            },
            onDismiss = { showAssignCollectionsSheet = false }
        )
    }

    if (showTagPersonSheet) {
        TagPhotoToClusterBottomSheet(
            availableClusters = uiState.availablePersonClustersToTag,
            onSelectCluster = { chosen ->
                showTagPersonSheet = false
                val label = chosen.displayName
                    ?: if (chosen.cluster.isPet) "Unnamed pet" else "Unnamed person"
                viewModel.addPhotoToPersonCluster(chosen.cluster.id, label)
            },
            onDismiss = { showTagPersonSheet = false }
        )
    }

    if (showCollectionEditor) {
        CollectionEditorDialog(
            existing = editingCollection,
            onSave = { name, iconKey, colorHex, keywords, applyToExisting ->
                val target = editingCollection
                if (target == null) {
                    viewModel.createCollectionAndAssign(
                        name = name,
                        iconKey = iconKey,
                        colorHex = colorHex,
                        autoSortKeywords = keywords,
                        applyToExisting = applyToExisting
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
            }
        )
    }

    if (showAiSetupSheet) {
        GuidedAiSetupBottomSheet(
            settings = uiState.settings,
            headline = "Connect Free AI in 30 Seconds",
            subtitle = "Use a free Google Gemini key (no credit card) or your own provider for instant visual Ask AI and smart summaries.",
            onTestAndSave = { config -> viewModel.testAndSaveCloudAi(config) },
            onSaveOfflineOnly = { viewModel.saveOfflineOnlyAi() },
            onDismiss = {
                showAiSetupSheet = false
                pendingAiActionAfterSetup = null
            },
            onConnected = {
                val nextAction = pendingAiActionAfterSetup
                showAiSetupSheet = false
                pendingAiActionAfterSetup = null
                when (nextAction) {
                    "ask" -> sheetMode = DetailSheetMode.ASK_AI
                    "summary" -> viewModel.generateAiSummary()
                }
            }
        )
    }
}

@Composable
private fun DetailBottomActionBar(
    isVideo: Boolean,
    isVideoPlaying: Boolean,
    onEditPhoto: () -> Unit,
    onEditVideo: () -> Unit,
    onShareSafe: () -> Unit,
    onSmartCrop: () -> Unit,
    onTranslate: () -> Unit,
    onCopy: () -> Unit,
    onToggleVideoPlay: () -> Unit,
    onAskAi: () -> Unit,
    onInfo: () -> Unit
) {
    val fontScale = LocalDensity.current.fontScale
    val needsHorizontalScroll = !isVideo || fontScale > 1.15f

    val rowModifier = Modifier
        .fillMaxWidth()
        .then(
            if (needsHorizontalScroll) {
                Modifier.horizontalScroll(rememberScrollState())
            } else {
                Modifier
            }
        )
        .padding(horizontal = 8.dp, vertical = 12.dp)
        .testTag("detail_bottom_action_bar")

    Row(
        modifier = rowModifier,
        horizontalArrangement = if (needsHorizontalScroll) {
            Arrangement.spacedBy(8.dp)
        } else {
            Arrangement.SpaceEvenly
        },
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!isVideo) {
            BottomActionItem(
                icon = Icons.Rounded.Tune,
                label = "Edit",
                onClick = onEditPhoto,
                testTag = "detail_edit_photo_button",
                modifier = if (needsHorizontalScroll) Modifier else Modifier.weight(1f)
            )
            BottomActionItem(
                icon = Icons.Rounded.Shield,
                label = "Share Safe",
                onClick = onShareSafe,
                testTag = "detail_share_safe_button",
                modifier = if (needsHorizontalScroll) Modifier else Modifier.weight(1f)
            )
            BottomActionItem(
                icon = Icons.Rounded.Crop,
                label = "Smart Crop",
                onClick = onSmartCrop,
                testTag = "detail_smart_crop_button",
                modifier = if (needsHorizontalScroll) Modifier else Modifier.weight(1f)
            )
            BottomActionItem(
                icon = Icons.Rounded.Translate,
                label = "Translate",
                onClick = onTranslate,
                testTag = "detail_translate_button",
                modifier = if (needsHorizontalScroll) Modifier else Modifier.weight(1f)
            )
        } else {
            BottomActionItem(
                icon = Icons.Rounded.Tune,
                label = "Edit",
                onClick = onEditVideo,
                testTag = "detail_edit_video_button",
                modifier = if (needsHorizontalScroll) Modifier else Modifier.weight(1f)
            )
            BottomActionItem(
                icon = if (isVideoPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                label = if (isVideoPlaying) "Pause" else "Play",
                onClick = onToggleVideoPlay,
                testTag = "detail_toggle_video_playback_button",
                modifier = if (needsHorizontalScroll) Modifier else Modifier.weight(1f)
            )
        }

        BottomActionItem(
            icon = Icons.Rounded.ContentCopy,
            label = "Copy",
            onClick = onCopy,
            testTag = "detail_copy_media_button",
            modifier = if (needsHorizontalScroll) Modifier else Modifier.weight(1f)
        )
        BottomActionItem(
            icon = Icons.Rounded.AutoAwesome,
            label = "Ask AI",
            onClick = onAskAi,
            testTag = "detail_ask_ai_button",
            modifier = if (needsHorizontalScroll) Modifier else Modifier.weight(1f)
        )
        BottomActionItem(
            icon = Icons.Rounded.Info,
            label = "Info",
            onClick = onInfo,
            testTag = "detail_info_button",
            modifier = if (needsHorizontalScroll) Modifier else Modifier.weight(1f)
        )
    }
}

@Composable
private fun BottomActionItem(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .defaultMinSize(minWidth = 54.dp, minHeight = 60.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 3.dp, vertical = 8.dp)
            .testTag(testTag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = Color(0xFFFFFFFF),
            modifier = Modifier.size(25.dp)
        )
        Spacer(modifier = Modifier.height(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = Color(0xFFF1F5F9),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}
