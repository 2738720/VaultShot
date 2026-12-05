package com.vaultshot.app.ui.screens

import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.vaultshot.app.domain.video.VideoExportResolution
import com.vaultshot.app.domain.video.VideoStudioCompositionBuilder
import com.vaultshot.app.domain.video.VideoStudioToolTab
import com.vaultshot.app.domain.video.VideoTextOverlayItem
import com.vaultshot.app.ui.components.STUDIO_MARKUP_COLORS
import com.vaultshot.app.ui.components.VideoAudioMixPanel
import com.vaultshot.app.ui.components.VideoFrameAndTextPanel
import com.vaultshot.app.ui.components.VideoSpeedAndFilterPanel
import com.vaultshot.app.ui.components.VideoStudioBottomTabRail
import com.vaultshot.app.ui.components.VideoTimelineTrimPanel
import com.vaultshot.app.ui.util.DateFormatters
import com.vaultshot.app.ui.viewmodel.VideoStudioViewModel
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val VideoStudioBg = Color(0xFF06090F)
private val VideoPanelBg = Color(0xFF0C121E)
private val VideoAccentCyan = Color(0xFF38BDF8)

@OptIn(UnstableApi::class)
@Composable
fun VideoStudioScreen(
    viewModel: VideoStudioViewModel,
    onNavigateBack: () -> Unit,
    onExportedNewVideo: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }

    var showExportDialog by remember { mutableStateOf(false) }
    var selectedResolution by remember { mutableStateOf(VideoExportResolution.FHD_1080P) }
    var showTextDialog by remember { mutableStateOf(false) }
    var editingOverlay by remember { mutableStateOf<VideoTextOverlayItem?>(null) }

    var isPlaying by remember { mutableStateOf(false) }
    var playheadMs by remember { mutableLongStateOf(0L) }

    // Zero-permission Android Photo Picker for "+ Add Clip" (video or photo)
    val addClipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.appendClipFromUri(uri)
        }
    }

    // SAF OpenDocument for local background audio/music file
    val pickMusicLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.setBackgroundMusic(uri)
        }
    }

    // Main ExoPlayer for active video clip live preview (with real-time Media3 video effects)
    val exoPlayer = remember {
        ExoPlayer.Builder(context.applicationContext).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            playWhenReady = false
        }
    }

    // Lightweight companion ExoPlayer for live background music preview
    val musicPlayer = remember {
        ExoPlayer.Builder(context.applicationContext).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            playWhenReady = false
        }
    }

    // Strict release of both ExoPlayers on exit so hardware decoders never leak RAM on 4 GB devices
    DisposableEffect(exoPlayer, musicPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (playing && uiState.config.audioMix.backgroundMusicUri != null) {
                    musicPlayer.play()
                } else {
                    musicPlayer.pause()
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
            musicPlayer.release()
        }
    }

    // Auto-pause players when app goes to background
    DisposableEffect(lifecycleOwner, exoPlayer, musicPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                exoPlayer.pause()
                musicPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Pause preview players while Transformer is actively encoding to keep RAM & codec slots free
    LaunchedEffect(uiState.isExporting) {
        if (uiState.isExporting) {
            exoPlayer.pause()
            musicPlayer.pause()
        }
    }

    val activeClip = uiState.config.activeClip

    // Sync ExoPlayer media item & real-time Media3 Effects when active clip or visual effects change
    LaunchedEffect(
        activeClip?.id,
        activeClip?.uri,
        activeClip?.isImage,
        uiState.config.filterPreset,
        uiState.config.rotation90Steps,
        uiState.config.aspectRatio
    ) {
        val clip = activeClip ?: return@LaunchedEffect
        if (clip.isImage) {
            exoPlayer.pause()
            exoPlayer.clearMediaItems()
            playheadMs = clip.trimStartMs
        } else {
            val prevPos = exoPlayer.currentPosition.coerceIn(clip.trimStartMs, clip.trimEndMs)
            val wasPlaying = exoPlayer.isPlaying
            val previewEffects = VideoStudioCompositionBuilder.buildPreviewVideoEffects(uiState.config)
            exoPlayer.setVideoEffects(previewEffects)
            exoPlayer.setMediaItem(MediaItem.fromUri(Uri.parse(clip.uri)))
            exoPlayer.prepare()
            exoPlayer.seekTo(prevPos.coerceAtLeast(clip.trimStartMs))
            playheadMs = prevPos.coerceAtLeast(clip.trimStartMs)
            exoPlayer.playWhenReady = wasPlaying
        }
    }

    // Sync playback speed & original volume live
    LaunchedEffect(
        uiState.config.playbackSpeed,
        uiState.config.audioMix.isOriginalMuted,
        uiState.config.audioMix.originalVolume
    ) {
        exoPlayer.setPlaybackSpeed(uiState.config.playbackSpeed)
        exoPlayer.volume = uiState.config.audioMix.effectiveOriginalVolume.coerceIn(0f, 1f)
    }

    // Sync background music URI & volume live
    LaunchedEffect(
        uiState.config.audioMix.backgroundMusicUri,
        uiState.config.audioMix.musicVolume
    ) {
        val musicUri = uiState.config.audioMix.backgroundMusicUri
        musicPlayer.volume = uiState.config.audioMix.musicVolume.coerceIn(0f, 1f)
        if (musicUri.isNullOrBlank()) {
            musicPlayer.pause()
            musicPlayer.clearMediaItems()
        } else {
            musicPlayer.setMediaItem(MediaItem.fromUri(Uri.parse(musicUri)))
            musicPlayer.prepare()
            if (exoPlayer.isPlaying) {
                musicPlayer.play()
            }
        }
    }

    // Keep playhead polling & loop inside active clip's [trimStartMs..trimEndMs] window
    LaunchedEffect(exoPlayer, activeClip?.id, activeClip?.trimStartMs, activeClip?.trimEndMs) {
        while (true) {
            val clip = activeClip
            if (clip != null && !clip.isImage) {
                val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                if (exoPlayer.isPlaying && pos >= clip.trimEndMs) {
                    exoPlayer.seekTo(clip.trimStartMs)
                    playheadMs = clip.trimStartMs
                } else {
                    playheadMs = pos.coerceIn(0L, clip.sourceDurationMs)
                }
            }
            delay(100L)
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    BackHandler {
        if (uiState.isExporting) {
            viewModel.cancelExport()
        } else {
            onNavigateBack()
        }
    }

    fun togglePlayPause() {
        val clip = activeClip ?: return
        if (clip.isImage) return
        if (exoPlayer.isPlaying) {
            exoPlayer.pause()
        } else {
            if (exoPlayer.currentPosition < clip.trimStartMs || exoPlayer.currentPosition >= clip.trimEndMs) {
                exoPlayer.seekTo(clip.trimStartMs)
            }
            exoPlayer.play()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(VideoStudioBg)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. TOP BAR (Close, Total Duration pill, Export button)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(VideoPanelBg)
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            if (uiState.isExporting) viewModel.cancelExport()
                            onNavigateBack()
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("video_studio_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close Video Studio",
                            tint = Color.White
                        )
                    }
                    Column {
                        Text(
                            text = "Pro Video Studio",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = Color.White
                        )
                        Text(
                            text = "${uiState.config.clips.size} clip${if (uiState.config.clips.size == 1) "" else "s"} • " +
                                DateFormatters.formatDuration(uiState.config.totalEffectiveDurationMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = VideoAccentCyan
                        )
                    }
                }

                Button(
                    onClick = {
                        exoPlayer.pause()
                        musicPlayer.pause()
                        showExportDialog = true
                    },
                    enabled = !uiState.isLoading && !uiState.isExporting && uiState.config.clips.isNotEmpty(),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = VideoAccentCyan,
                        contentColor = Color(0xFF04101B)
                    ),
                    modifier = Modifier
                        .height(38.dp)
                        .testTag("video_studio_export_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SaveAlt,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Export",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                    )
                }
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

            // 2. LIVE EXOPLAYER PREVIEW + DRAGGABLE TEXT OVERLAYS
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                when {
                    uiState.isLoading -> {
                        CircularProgressIndicator(color = VideoAccentCyan)
                    }

                    uiState.loadError != null -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(uiState.loadError ?: "Unable to load video", color = Color.White)
                            OutlinedButton(onClick = onNavigateBack) {
                                Text("Go Back", color = VideoAccentCyan)
                            }
                        }
                    }

                    activeClip != null -> {
                        val density = LocalDensity.current
                        val targetRatio = uiState.config.aspectRatio.ratio
                        val previewFrameMod = if (targetRatio != null) {
                            Modifier.aspectRatio(targetRatio, matchHeightConstraintsFirst = maxWidth / maxHeight > targetRatio)
                        } else {
                            Modifier.fillMaxSize()
                        }

                        BoxWithConstraints(
                            modifier = previewFrameMod
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.Black)
                                .pointerInput(Unit) {
                                    detectTapGestures {
                                        viewModel.selectTextOverlay(null)
                                        togglePlayPause()
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            val frameW = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
                            val frameH = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
                            val minDim = min(frameW, frameH).coerceAtLeast(1f)

                            if (activeClip.isImage) {
                                AsyncImage(
                                    model = activeClip.uri,
                                    contentDescription = activeClip.displayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            rotationZ = (uiState.config.rotation90Steps * 90f)
                                        }
                                )
                            } else {
                                AndroidView(
                                    factory = { viewCtx ->
                                        PlayerView(viewCtx).apply {
                                            layoutParams = FrameLayout.LayoutParams(
                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                                ViewGroup.LayoutParams.MATCH_PARENT
                                            )
                                            useController = false
                                            resizeMode = if (targetRatio != null) {
                                                AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                            } else {
                                                AspectRatioFrameLayout.RESIZE_MODE_FIT
                                            }
                                            keepScreenOn = true
                                            player = exoPlayer
                                        }
                                    },
                                    update = { view ->
                                        if (view.player !== exoPlayer) view.player = exoPlayer
                                        view.resizeMode = if (targetRatio != null) {
                                            AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                        } else {
                                            AspectRatioFrameLayout.RESIZE_MODE_FIT
                                        }
                                        view.keepScreenOn = isPlaying
                                    },
                                    onRelease = { view -> view.player = null },
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("video_studio_exoplayer_preview")
                                )
                            }

                            // Draggable / Pinch-to-Zoom Text Overlays
                            uiState.config.textOverlays.forEach { layer ->
                                val isSel = layer.id == uiState.selectedTextOverlayId
                                val fontSp = ((minDim * 0.064f / density.density) * layer.scale).coerceIn(13f, 52f)
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .offset {
                                            IntOffset(
                                                x = (layer.xNorm * frameW).roundToInt(),
                                                y = (layer.yNorm * frameH).roundToInt()
                                            )
                                        }
                                        .graphicsLayer {
                                            translationX = -size.width / 2f
                                            translationY = -size.height / 2f
                                        }
                                        .pointerInput(layer.id, frameW, frameH) {
                                            awaitEachGesture {
                                                awaitFirstDown(requireUnconsumed = false)
                                                viewModel.selectTextOverlay(layer.id)
                                                do {
                                                    val event = awaitPointerEvent()
                                                    val pan = event.calculatePan()
                                                    val zoom = event.calculateZoom()
                                                    if (pan != Offset.Zero || abs(zoom - 1f) > 0.005f) {
                                                        viewModel.transformTextOverlay(
                                                            id = layer.id,
                                                            dxNorm = pan.x / frameW,
                                                            dyNorm = pan.y / frameH,
                                                            zoomFactor = zoom
                                                        )
                                                        event.changes.forEach { if (it.pressed) it.consume() }
                                                    }
                                                } while (event.changes.any { it.pressed })
                                            }
                                        }
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (layer.hasBackgroundPill) Color(layer.bgColorArgb) else Color.Transparent,
                                        border = if (isSel) BorderStroke(1.5.dp, VideoAccentCyan) else null
                                    ) {
                                        Text(
                                            text = layer.text,
                                            color = Color(layer.colorArgb),
                                            fontSize = fontSp.sp,
                                            fontWeight = FontWeight.Bold,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }

                                    if (isSel) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .offset(x = 8.dp, y = (-14).dp)
                                        ) {
                                            Surface(
                                                shape = CircleShape,
                                                color = Color(0xFF0EA5E9),
                                                modifier = Modifier
                                                    .size(22.dp)
                                                    .clickable {
                                                        editingOverlay = layer
                                                        showTextDialog = true
                                                    }
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        Icons.Rounded.Edit,
                                                        contentDescription = "Edit text",
                                                        tint = Color.White,
                                                        modifier = Modifier.size(13.dp)
                                                    )
                                                }
                                            }
                                            Surface(
                                                shape = CircleShape,
                                                color = Color(0xFFEF4444),
                                                modifier = Modifier
                                                    .size(22.dp)
                                                    .clickable { viewModel.deleteTextOverlay(layer.id) }
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(
                                                        Icons.Rounded.Close,
                                                        contentDescription = "Delete text",
                                                        tint = Color.White,
                                                        modifier = Modifier.size(13.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // Floating Play / Pause pill + live playhead badge
                            if (!activeClip.isImage) {
                                Surface(
                                    onClick = { togglePlayPause() },
                                    shape = CircleShape,
                                    color = Color(0xAA0A0F18),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(10.dp)
                                        .size(44.dp)
                                        .testTag("video_studio_play_pause_button")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                            contentDescription = if (isPlaying) "Pause" else "Play",
                                            tint = Color.White,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }

                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = Color(0xAA0A0F18),
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(10.dp)
                                ) {
                                    Text(
                                        text = "${DateFormatters.formatDuration(playheadMs)} / " +
                                            DateFormatters.formatDuration(activeClip.sourceDurationMs),
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. CONTEXTUAL TOOL DECK + 4-TAB RAIL
            Surface(
                color = VideoPanelBg,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                ) {
                    HorizontalDivider(color = Color.White.copy(alpha = 0.1f))

                    when (uiState.activeTab) {
                        VideoStudioToolTab.TRIM_CLIPS -> VideoTimelineTrimPanel(
                            clips = uiState.config.clips,
                            activeClip = activeClip,
                            filmstrip = uiState.activeClipFilmstrip,
                            playheadPositionMs = playheadMs,
                            onSeekPlayhead = { targetMs ->
                                playheadMs = targetMs
                                if (activeClip != null && !activeClip.isImage) {
                                    exoPlayer.seekTo(targetMs)
                                }
                            },
                            onUpdateTrim = { s, e -> viewModel.updateActiveClipTrim(s, e) },
                            onSplitAtPlayhead = { viewModel.splitActiveClipAt(playheadMs) },
                            onSelectClip = { id -> viewModel.selectClip(id) },
                            onMoveClipLeft = { id -> viewModel.moveClipLeft(id) },
                            onMoveClipRight = { id -> viewModel.moveClipRight(id) },
                            onDeleteClip = { id -> viewModel.deleteClip(id) },
                            onAddClipClick = {
                                addClipLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                )
                            }
                        )

                        VideoStudioToolTab.AUDIO -> VideoAudioMixPanel(
                            audioMix = uiState.config.audioMix,
                            onToggleMuteOriginal = { viewModel.toggleOriginalMute() },
                            onOriginalVolumeChange = { viewModel.setOriginalVolume(it) },
                            onPickMusicClick = { pickMusicLauncher.launch(arrayOf("audio/*")) },
                            onClearMusicClick = { viewModel.clearBackgroundMusic() },
                            onMusicVolumeChange = { viewModel.setMusicVolume(it) }
                        )

                        VideoStudioToolTab.FRAME_TEXT -> VideoFrameAndTextPanel(
                            selectedAspect = uiState.config.aspectRatio,
                            rotation90Steps = uiState.config.rotation90Steps,
                            textOverlayCount = uiState.config.textOverlays.size,
                            onSelectAspect = { viewModel.selectAspectRatio(it) },
                            onRotate90 = { viewModel.rotate90() },
                            onAddTextOverlay = {
                                editingOverlay = null
                                showTextDialog = true
                            }
                        )

                        VideoStudioToolTab.SPEED_FILTER -> VideoSpeedAndFilterPanel(
                            playbackSpeed = uiState.config.playbackSpeed,
                            activeFilter = uiState.config.filterPreset,
                            onSelectSpeed = { viewModel.setPlaybackSpeed(it) },
                            onSelectFilter = { viewModel.selectFilterPreset(it) }
                        )
                    }

                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))

                    VideoStudioBottomTabRail(
                        activeTab = uiState.activeTab,
                        onSelectTab = { viewModel.selectTab(it) }
                    )
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 190.dp)
        )
    }

    // Export Resolution Picker Dialog (720p vs 1080p)
    if (showExportDialog) {
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.HighQuality,
                    contentDescription = null,
                    tint = VideoAccentCyan
                )
            },
            title = { Text("Export Video (MP4)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Hardware-accelerated Media3 export saved to Movies/VaultShot and indexed automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    VideoExportResolution.entries.forEach { res ->
                        val isSel = selectedResolution == res
                        Surface(
                            onClick = { selectedResolution = res },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSel) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLow
                            },
                            border = BorderStroke(
                                1.dp,
                                if (isSel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("video_export_res_${res.shortSidePx}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = isSel, onClick = { selectedResolution = res })
                                Spacer(modifier = Modifier.width(6.dp))
                                Column {
                                    Text(res.label, fontWeight = FontWeight.Bold)
                                    Text(
                                        text = res.subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showExportDialog = false
                        viewModel.startExport(selectedResolution) { newId ->
                            if (newId != null) {
                                onExportedNewVideo(newId)
                            } else {
                                onNavigateBack()
                            }
                        }
                    },
                    modifier = Modifier.testTag("video_confirm_export_button")
                ) {
                    Text("Export ${selectedResolution.label}")
                }
            },
            dismissButton = {
                TextButton(onClick = { showExportDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Live Hardware-Accelerated Transformer Export Progress Dialog with Cancel Button
    if (uiState.isExporting) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Exporting Video…") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = uiState.exportStatusLabel.ifBlank { "Encoding MP4 on-device…" },
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (uiState.exportProgress > 0) {
                        LinearProgressIndicator(
                            progress = { (uiState.exportProgress / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(999.dp))
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(999.dp))
                        )
                    }
                    Text(
                        text = "${uiState.exportProgress}% • 100% offline hardware encoding",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                OutlinedButton(
                    onClick = { viewModel.cancelExport() },
                    modifier = Modifier.testTag("video_cancel_export_button")
                ) {
                    Text("Cancel Export", color = MaterialTheme.colorScheme.error)
                }
            }
        )
    }

    // Text Overlay Dialog
    if (showTextDialog) {
        VideoTextOverlayDialog(
            existing = editingOverlay,
            onSave = { text, colorArgb, hasPill, bgColorArgb ->
                val target = editingOverlay
                if (target == null) {
                    viewModel.addTextOverlay(text, colorArgb, hasPill, bgColorArgb)
                } else {
                    viewModel.updateTextOverlay(target.id, text, colorArgb, hasPill, bgColorArgb)
                }
                showTextDialog = false
                editingOverlay = null
            },
            onDismiss = {
                showTextDialog = false
                editingOverlay = null
            }
        )
    }
}

@Composable
private fun VideoTextOverlayDialog(
    existing: VideoTextOverlayItem?,
    onSave: (String, Int, Boolean, Int) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember(existing) { mutableStateOf(existing?.text.orEmpty()) }
    var textColor by remember(existing) { mutableIntStateOf(existing?.colorArgb ?: 0xFFFFFFFF.toInt()) }
    var hasPill by remember(existing) { mutableStateOf(existing?.hasBackgroundPill ?: true) }
    var bgColor by remember(existing) { mutableIntStateOf(existing?.bgColorArgb ?: 0xCC0B111A.toInt()) }

    val pillColors = listOf(
        0xCC0B111A.toInt(),
        0xE6FFFFFF.toInt(),
        0xCC0EA5E9.toInt(),
        0xCCEF4444.toInt(),
        0xCC22C55E.toInt(),
        0xCCF59E0B.toInt()
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add Video Text Overlay" else "Edit Text Overlay") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Overlay Text") },
                    placeholder = { Text("Enter title or caption…") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("video_text_overlay_input")
                )

                Text("Text Color", style = MaterialTheme.typography.labelSmall)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    STUDIO_MARKUP_COLORS.forEach { argb ->
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(argb))
                                .border(
                                    width = if (textColor == argb) 2.5.dp else 1.dp,
                                    color = if (textColor == argb) VideoAccentCyan else Color.Gray,
                                    shape = CircleShape
                                )
                                .clickable { textColor = argb }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Background Pill", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = hasPill, onCheckedChange = { hasPill = it })
                }

                if (hasPill) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pillColors.forEach { argb ->
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color(argb))
                                    .border(
                                        width = if (bgColor == argb) 2.5.dp else 1.dp,
                                        color = if (bgColor == argb) VideoAccentCyan else Color.Gray,
                                        shape = CircleShape
                                    )
                                    .clickable { bgColor = argb }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(text, textColor, hasPill, bgColor) },
                enabled = text.isNotBlank(),
                modifier = Modifier.testTag("video_text_overlay_confirm")
            ) {
                Text(if (existing == null) "Add" else "Update")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
