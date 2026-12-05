package com.vaultshot.app.ui.components

import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.vaultshot.app.ui.util.DateFormatters
import kotlinx.coroutines.delay

fun computeVideoSeekLeadInMs(targetTimestampMs: Long, leadInMs: Long = 1_000L): Long {
    if (targetTimestampMs <= 0L) return 0L
    return (targetTimestampMs - leadInMs).coerceAtLeast(0L)
}

/**
 * Memory-safe in-app Media3 ExoPlayer video player designed for DetailScreen's HorizontalPager.
 *
 * - Only allocates an ExoPlayer instance while [isActivePage] is true so adjacent pager items
 *   do not hold hardware codecs in RAM on 4 GB devices.
 * - Automatically pauses on pager swipe-away, app backgrounding (ON_PAUSE / ON_STOP), or sheet open.
 * - Releases ExoPlayer deterministically via DisposableEffect.
 */
@OptIn(UnstableApi::class)
@Composable
fun InlineExoVideoPlayer(
    videoUri: String,
    previewUri: String,
    contentDescription: String,
    fallbackDurationMillis: Long,
    isActivePage: Boolean,
    controlsVisible: Boolean,
    isSheetOpen: Boolean,
    playToggleNonce: Int,
    onPlayingStateChanged: (Boolean) -> Unit,
    onToggleChrome: () -> Unit,
    modifier: Modifier = Modifier,
    bottomControlsPadding: Dp = 96.dp,
    initialTimestampMs: Long = -1L
) {
    val context = LocalContext.current

    // Non-active pages stay lightweight (thumbnail + duration badge only, zero ExoPlayer allocation)
    if (!isActivePage) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color(0xFF06090F)),
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(previewUri)
                    .crossfade(true)
                    .build(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color(0xCC0A0F18),
                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
                    modifier = Modifier.size(64.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Video",
                            tint = Color.White,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }
                if (fallbackDurationMillis > 0L) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0xCC0A0F18)
                    ) {
                        Text(
                            text = DateFormatters.formatDuration(fallbackDurationMillis),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }
        return
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val initialSeekTargetMs = remember(videoUri, initialTimestampMs) {
        if (initialTimestampMs >= 0L) computeVideoSeekLeadInMs(initialTimestampMs) else -1L
    }
    val exoPlayer = remember(videoUri) {
        ExoPlayer.Builder(context.applicationContext).build().apply {
            setMediaItem(MediaItem.fromUri(Uri.parse(videoUri)))
            repeatMode = Player.REPEAT_MODE_ONE
            if (initialSeekTargetMs > 0L) {
                seekTo(initialSeekTargetMs)
            }
            playWhenReady = true
            prepare()
        }
    }

    var isPlaying by remember(exoPlayer) { mutableStateOf(true) }
    var isBuffering by remember(exoPlayer) { mutableStateOf(true) }
    var isEnded by remember(exoPlayer) { mutableStateOf(false) }
    var isMuted by remember(exoPlayer) { mutableStateOf(false) }
    var playbackError by remember(exoPlayer) { mutableStateOf<String?>(null) }
    var currentPositionMs by remember(exoPlayer) {
        mutableLongStateOf(initialSeekTargetMs.coerceAtLeast(0L))
    }
    var durationMs by remember(exoPlayer) {
        mutableLongStateOf(fallbackDurationMillis.coerceAtLeast(0L))
    }
    var isScrubbing by remember(exoPlayer) { mutableStateOf(false) }
    var scrubFraction by remember(exoPlayer) { mutableFloatStateOf(0f) }

    var appliedInitialSeekTimestampMs by remember(exoPlayer) {
        mutableLongStateOf(if (initialTimestampMs >= 0L) initialTimestampMs else -1L)
    }
    LaunchedEffect(exoPlayer, isActivePage, initialTimestampMs) {
        if (isActivePage && initialTimestampMs >= 0L && appliedInitialSeekTimestampMs != initialTimestampMs) {
            appliedInitialSeekTimestampMs = initialTimestampMs
            val targetMs = computeVideoSeekLeadInMs(initialTimestampMs)
            exoPlayer.seekTo(targetMs)
            exoPlayer.playWhenReady = true
            exoPlayer.play()
            currentPositionMs = targetMs
        }
    }

    fun togglePlayPause() {
        if (playbackError != null) {
            playbackError = null
            exoPlayer.prepare()
            exoPlayer.playWhenReady = true
            exoPlayer.play()
            return
        }
        if (exoPlayer.playbackState == Player.STATE_ENDED) {
            exoPlayer.seekTo(0L)
            exoPlayer.play()
        } else if (exoPlayer.isPlaying) {
            exoPlayer.pause()
        } else {
            exoPlayer.play()
        }
    }

    // Listen for player state transitions and release cleanly on dispose
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                onPlayingStateChanged(playing)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                isEnded = playbackState == Player.STATE_ENDED
                val mediaDuration = exoPlayer.duration
                if (mediaDuration > 0L) {
                    durationMs = mediaDuration
                }
                if (playbackState == Player.STATE_ENDED) {
                    currentPositionMs = durationMs
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                isPlaying = false
                onPlayingStateChanged(false)
                playbackError = error.localizedMessage ?: "Unable to play this video"
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            onPlayingStateChanged(false)
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Auto-pause when the app moves into the background
    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Respond to Play/Pause taps from the bottom action bar
    var lastHandledNonce by remember(exoPlayer) { mutableStateOf(playToggleNonce) }
    LaunchedEffect(playToggleNonce) {
        if (playToggleNonce != lastHandledNonce) {
            lastHandledNonce = playToggleNonce
            togglePlayPause()
        }
    }

    // Smooth 250ms position polling while playing
    LaunchedEffect(exoPlayer, isPlaying, isScrubbing) {
        while (true) {
            val mediaDuration = exoPlayer.duration
            if (mediaDuration > 0L) {
                durationMs = mediaDuration
            }
            if (!isScrubbing) {
                currentPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            }
            delay(if (isPlaying) 250L else 600L)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF06090F))
            .pointerInput(exoPlayer) {
                detectTapGestures(
                    onTap = { onToggleChrome() },
                    onDoubleTap = { togglePlayPause() }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    keepScreenOn = true
                    player = exoPlayer
                }
            },
            update = { playerView ->
                if (playerView.player !== exoPlayer) {
                    playerView.player = exoPlayer
                }
                playerView.keepScreenOn = isPlaying
            },
            onRelease = { playerView ->
                playerView.player = null
            },
            modifier = Modifier
                .fillMaxSize()
                .testTag("detail_exoplayer_view")
        )

        if (isBuffering && playbackError == null) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp)
            )
        }

        if (playbackError != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xDD0D131F),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                modifier = Modifier.padding(24.dp)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Couldn't play video",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White
                    )
                    Text(
                        text = playbackError ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFCBD5E1)
                    )
                    Surface(
                        onClick = { togglePlayPause() },
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primary
                    ) {
                        Text(
                            text = "Retry",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        } else {
            // Center play/pause/replay button (visible when controls are shown or when paused/ended)
            AnimatedVisibility(
                visible = controlsVisible || !isPlaying || isEnded,
                enter = fadeIn(tween(150)),
                exit = fadeOut(tween(150))
            ) {
                Surface(
                    onClick = { togglePlayPause() },
                    shape = CircleShape,
                    color = Color(0xB80A0F18),
                    border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .size(68.dp)
                        .testTag("video_center_play_pause_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = when {
                                isEnded -> Icons.Rounded.Replay
                                isPlaying -> Icons.Rounded.Pause
                                else -> Icons.Rounded.PlayArrow
                            },
                            contentDescription = when {
                                isEnded -> "Replay video"
                                isPlaying -> "Pause video"
                                else -> "Play video"
                            },
                            tint = Color.White,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }
            }

            // Sleek bottom playback scrubber + timestamps + mute toggle (sits neatly above Detail bottom bar)
            AnimatedVisibility(
                visible = controlsVisible && !isSheetOpen,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(160)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 12.dp, end = 12.dp, bottom = bottomControlsPadding)
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color(0xCC0A0F18),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("video_controls_bar")
                ) {
                    val safeDuration = durationMs.coerceAtLeast(1L)
                    val displayedPosition = if (isScrubbing) {
                        (scrubFraction * safeDuration).toLong()
                    } else {
                        currentPositionMs.coerceIn(0L, safeDuration)
                    }
                    val sliderValue = if (isScrubbing) {
                        scrubFraction
                    } else {
                        (displayedPosition.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { togglePlayPause() },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("video_bar_play_pause_button")
                        ) {
                            Icon(
                                imageVector = when {
                                    isEnded -> Icons.Rounded.Replay
                                    isPlaying -> Icons.Rounded.Pause
                                    else -> Icons.Rounded.PlayArrow
                                },
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = Color.White
                            )
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp)
                        ) {
                            Slider(
                                value = sliderValue,
                                onValueChange = { fraction ->
                                    isScrubbing = true
                                    scrubFraction = fraction.coerceIn(0f, 1f)
                                },
                                onValueChangeFinished = {
                                    val targetMs = (scrubFraction * safeDuration).toLong()
                                    exoPlayer.seekTo(targetMs)
                                    currentPositionMs = targetMs
                                    isScrubbing = false
                                },
                                colors = SliderDefaults.colors(
                                    thumbColor = MaterialTheme.colorScheme.primary,
                                    activeTrackColor = MaterialTheme.colorScheme.primary,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(28.dp)
                                    .testTag("video_seek_slider")
                            )

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = DateFormatters.formatDuration(displayedPosition),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                    color = Color(0xFFE2E8F0)
                                )
                                Text(
                                    text = DateFormatters.formatDuration(durationMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF94A3B8)
                                )
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                        }

                        IconButton(
                            onClick = {
                                val nextMuted = !isMuted
                                isMuted = nextMuted
                                exoPlayer.volume = if (nextMuted) 0f else 1f
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("video_mute_toggle_button")
                        ) {
                            Icon(
                                imageVector = if (isMuted) {
                                    Icons.AutoMirrored.Rounded.VolumeOff
                                } else {
                                    Icons.AutoMirrored.Rounded.VolumeUp
                                },
                                contentDescription = if (isMuted) "Unmute" else "Mute",
                                tint = if (isMuted) MaterialTheme.colorScheme.primary else Color.White
                            )
                        }
                    }
                }
            }
        }
    }
}
