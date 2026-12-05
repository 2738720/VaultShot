package com.vaultshot.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vaultshot.app.domain.video.VideoAspectRatio
import com.vaultshot.app.domain.video.VideoAudioMixState
import com.vaultshot.app.domain.video.VideoFilterPreset
import com.vaultshot.app.domain.video.VideoStudioToolTab
import kotlin.math.abs
import kotlin.math.roundToInt

private val VideoAccent = Color(0xFF38BDF8)
private val VideoCardBg = Color(0xFF131B2A)

@Composable
fun VideoAudioMixPanel(
    audioMix: VideoAudioMixState,
    onToggleMuteOriginal: () -> Unit,
    onOriginalVolumeChange: (Float) -> Unit,
    onPickMusicClick: () -> Unit,
    onClearMusicClick: () -> Unit,
    onMusicVolumeChange: (Float) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Original video audio row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                onClick = onToggleMuteOriginal,
                shape = RoundedCornerShape(10.dp),
                color = if (audioMix.isOriginalMuted) Color(0x33EF4444) else VideoAccent.copy(alpha = 0.18f),
                border = BorderStroke(
                    1.dp,
                    if (audioMix.isOriginalMuted) Color(0xFFEF4444) else VideoAccent
                ),
                modifier = Modifier.testTag("video_studio_mute_original_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = if (audioMix.isOriginalMuted) {
                            Icons.AutoMirrored.Rounded.VolumeOff
                        } else {
                            Icons.AutoMirrored.Rounded.VolumeUp
                        },
                        contentDescription = "Mute original audio",
                        tint = if (audioMix.isOriginalMuted) Color(0xFFFCA5A5) else VideoAccent,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (audioMix.isOriginalMuted) "Muted" else "Original",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White
                    )
                }
            }

            Slider(
                value = if (audioMix.isOriginalMuted) 0f else audioMix.originalVolume,
                onValueChange = onOriginalVolumeChange,
                valueRange = 0f..1.2f,
                colors = SliderDefaults.colors(
                    thumbColor = VideoAccent,
                    activeTrackColor = VideoAccent,
                    inactiveTrackColor = Color.White.copy(alpha = 0.2f)
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(30.dp)
                    .testTag("video_studio_original_volume_slider")
            )

            Text(
                text = "${((if (audioMix.isOriginalMuted) 0f else audioMix.originalVolume) * 100).roundToInt()}%",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFCBD5E1),
                modifier = Modifier.width(38.dp)
            )
        }

        // Background music picker & volume row
        if (audioMix.backgroundMusicUri == null) {
            OutlinedButton(
                onClick = onPickMusicClick,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, VideoAccent.copy(alpha = 0.6f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .testTag("video_studio_pick_music_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.LibraryMusic,
                    contentDescription = null,
                    tint = VideoAccent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Add Background Music from Device",
                    color = VideoAccent,
                    fontWeight = FontWeight.SemiBold
                )
            }
        } else {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = VideoCardBg,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MusicNote,
                                contentDescription = null,
                                tint = VideoAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = audioMix.backgroundMusicName ?: "Background Music",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = onClearMusicClick,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Remove background music",
                                tint = Color(0xFFFCA5A5),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Music",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF94A3B8)
                        )
                        Slider(
                            value = audioMix.musicVolume,
                            onValueChange = onMusicVolumeChange,
                            valueRange = 0f..1.2f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color(0xFFA855F7),
                                activeTrackColor = Color(0xFFA855F7),
                                inactiveTrackColor = Color.White.copy(alpha = 0.2f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(28.dp)
                                .testTag("video_studio_music_volume_slider")
                        )
                        Text(
                            text = "${(audioMix.musicVolume * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFCBD5E1),
                            modifier = Modifier.width(38.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun VideoFrameAndTextPanel(
    selectedAspect: VideoAspectRatio,
    rotation90Steps: Int,
    textOverlayCount: Int,
    onSelectAspect: (VideoAspectRatio) -> Unit,
    onRotate90: () -> Unit,
    onAddTextOverlay: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Aspect Ratio chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            VideoAspectRatio.entries.forEach { preset ->
                val selected = preset == selectedAspect
                Surface(
                    onClick = { onSelectAspect(preset) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) VideoAccent.copy(alpha = 0.22f) else VideoCardBg,
                    border = BorderStroke(
                        1.dp,
                        if (selected) VideoAccent else Color.White.copy(alpha = 0.14f)
                    ),
                    modifier = Modifier.testTag("video_aspect_${preset.name.lowercase()}")
                ) {
                    Text(
                        text = preset.label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = if (selected) Color.White else Color(0xFFCBD5E1),
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
                    )
                }
            }
        }

        // Rotate 90° + Add Text Overlay actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onRotate90,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier
                    .height(44.dp)
                    .testTag("video_studio_rotate_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.RotateRight,
                    contentDescription = "Rotate 90 degrees",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Rotate (${rotation90Steps * 90}°)",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Button(
                onClick = onAddTextOverlay,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = VideoAccent,
                    contentColor = Color(0xFF04101B)
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .testTag("video_studio_add_text_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.TextFields,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (textOverlayCount > 0) "Add Text ($textOverlayCount)" else "Add Text Overlay",
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.5.sp
                )
            }
        }

        Text(
            text = "Drag text overlays directly on the video preview • Pinch to resize",
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFF94A3B8),
            fontSize = 10.5.sp
        )
    }
}

@Composable
fun VideoSpeedAndFilterPanel(
    playbackSpeed: Float,
    activeFilter: VideoFilterPreset,
    onSelectSpeed: (Float) -> Unit,
    onSelectFilter: (VideoFilterPreset) -> Unit
) {
    val speedOptions = listOf(0.5f, 1.0f, 1.5f, 2.0f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Speed row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Speed",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = Color(0xFF94A3B8),
                modifier = Modifier.width(44.dp)
            )
            speedOptions.forEach { spd ->
                val selected = abs(playbackSpeed - spd) < 0.05f
                val label = if (spd == 1.0f) "1x" else if (spd == 2.0f) "2x" else "${spd}x"
                Surface(
                    onClick = { onSelectSpeed(spd) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) VideoAccent.copy(alpha = 0.22f) else VideoCardBg,
                    border = BorderStroke(
                        1.dp,
                        if (selected) VideoAccent else Color.White.copy(alpha = 0.14f)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("video_speed_$label")
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = if (selected) Color.White else Color(0xFFCBD5E1),
                        modifier = Modifier.padding(vertical = 8.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        }

        // Color filter presets row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Filter",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = Color(0xFF94A3B8),
                modifier = Modifier.width(44.dp)
            )
            VideoFilterPreset.entries.forEach { preset ->
                val selected = preset == activeFilter
                Surface(
                    onClick = { onSelectFilter(preset) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) Color(0xFFA855F7).copy(alpha = 0.25f) else VideoCardBg,
                    border = BorderStroke(
                        1.dp,
                        if (selected) Color(0xFFA855F7) else Color.White.copy(alpha = 0.14f)
                    ),
                    modifier = Modifier.testTag("video_filter_${preset.name.lowercase()}")
                ) {
                    Text(
                        text = preset.label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = if (selected) Color.White else Color(0xFFCBD5E1),
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun VideoStudioBottomTabRail(
    activeTab: VideoStudioToolTab,
    onSelectTab: (VideoStudioToolTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .testTag("video_studio_bottom_rail"),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        VideoStudioToolTab.entries.forEach { tab ->
            val selected = tab == activeTab
            val icon = when (tab) {
                VideoStudioToolTab.TRIM_CLIPS -> Icons.Rounded.ContentCut
                VideoStudioToolTab.AUDIO -> Icons.Rounded.MusicNote
                VideoStudioToolTab.FRAME_TEXT -> Icons.Rounded.AspectRatio
                VideoStudioToolTab.SPEED_FILTER -> Icons.Rounded.Speed
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 54.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) VideoAccent.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable { onSelectTab(tab) }
                    .padding(horizontal = 4.dp, vertical = 6.dp)
                    .testTag("video_studio_tab_${tab.name.lowercase()}")
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = tab.label,
                    tint = if (selected) VideoAccent else Color(0xFF94A3B8),
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = tab.label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                    ),
                    color = if (selected) Color.White else Color(0xFF94A3B8),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
