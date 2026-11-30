package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.AutoFixNormal
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Healing
import androidx.compose.material.icons.rounded.PhotoFilter
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.models.ModelCatalog
import com.example.domain.models.ModelDownloadProgress
import com.example.domain.studio.BgRemovalState
import com.example.domain.studio.BgReplacementMode
import com.example.domain.studio.CropAspectPreset
import com.example.domain.studio.GeometryState
import com.example.domain.studio.MarkupToolMode
import com.example.domain.studio.StudioFilterPreset
import com.example.domain.studio.StudioToolTab
import com.example.domain.studio.TuneAdjustments
import com.example.domain.studio.TuneParam
import kotlin.math.abs
import kotlin.math.roundToInt

private val StudioAccent = Color(0xFF38BDF8)
private val StudioPurple = Color(0xFFA855F7)
private val StudioRose = Color(0xFFFB7185)
private val StudioCardBg = Color(0xFF131B2A)

val STUDIO_MARKUP_COLORS: List<Int> = listOf(
    0xFFFFFFFF.toInt(),
    0xFF0F172A.toInt(),
    0xFF38BDF8.toInt(),
    0xFF22C55E.toInt(),
    0xFFFACC15.toInt(),
    0xFFF97316.toInt(),
    0xFFEF4444.toInt(),
    0xFFA855F7.toInt()
)

val STUDIO_BG_SOLID_COLORS: List<Int> = listOf(
    0xFFFFFFFF.toInt(),
    0xFF090D16.toInt(),
    0xFF0EA5E9.toInt(),
    0xFF6366F1.toInt(),
    0xFF10B981.toInt(),
    0xFFF59E0B.toInt(),
    0xFFF43F5E.toInt(),
    0xFFF1F5F9.toInt()
)

@Composable
fun TuneToolPanel(
    tune: TuneAdjustments,
    selectedParam: TuneParam,
    isProcessingAi: Boolean,
    onSelectParam: (TuneParam) -> Unit,
    onSliderChange: (TuneParam, Float) -> Unit,
    onSliderFinished: () -> Unit,
    onAutoEnhance: () -> Unit,
    onResetTune: () -> Unit
) {
    val currentVal = tune.getValue(selectedParam)
    val displayInt = (currentVal * 100f).roundToInt()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // AI Auto-Enhance & Reset header row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = onAutoEnhance,
                enabled = !isProcessingAi,
                shape = RoundedCornerShape(999.dp),
                color = Color.Transparent,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(Color(0xFF0EA5E9), Color(0xFF8B5CF6))
                        )
                    )
                    .testTag("studio_ai_auto_enhance_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "AI Auto-Enhance",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = Color.White
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "${selectedParam.label}: ${if (displayInt > 0) "+$displayInt" else "$displayInt"}",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = Color(0xFFE2E8F0)
                )
                if (!tune.isIdentity) {
                    TextButton(
                        onClick = onResetTune,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.testTag("studio_reset_tune_button")
                    ) {
                        Text("Reset", color = StudioAccent, fontSize = 12.sp)
                    }
                }
            }
        }

        // Precision slider
        Slider(
            value = currentVal,
            onValueChange = { onSliderChange(selectedParam, it) },
            onValueChangeFinished = onSliderFinished,
            valueRange = selectedParam.min..selectedParam.max,
            colors = SliderDefaults.colors(
                thumbColor = StudioAccent,
                activeTrackColor = StudioAccent,
                inactiveTrackColor = Color.White.copy(alpha = 0.2f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .testTag("studio_tune_slider")
        )

        // All 10 tune parameter pills
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(TuneParam.entries, key = { it.name }) { param ->
                val isSelected = param == selectedParam
                val valNum = (tune.getValue(param) * 100f).roundToInt()
                val isActive = abs(valNum) > 0
                Surface(
                    onClick = { onSelectParam(param) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (isSelected) StudioAccent.copy(alpha = 0.2f) else StudioCardBg,
                    border = BorderStroke(
                        width = if (isSelected) 1.3.dp else 1.dp,
                        color = if (isSelected) StudioAccent else Color.White.copy(alpha = 0.1f)
                    ),
                    modifier = Modifier.testTag("studio_tune_param_${param.name.lowercase()}")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (isActive) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(StudioAccent)
                            )
                        }
                        Text(
                            text = param.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (isSelected) Color.White else Color(0xFFCBD5E1)
                        )
                        if (isActive) {
                            Text(
                                text = if (valNum > 0) "+$valNum" else "$valNum",
                                style = MaterialTheme.typography.labelSmall,
                                color = StudioAccent,
                                fontSize = 10.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun GeometryToolPanel(
    geometry: GeometryState,
    onSelectAspect: (CropAspectPreset) -> Unit,
    onStraightenChange: (Float) -> Unit,
    onStraightenFinished: () -> Unit,
    onRotate90: () -> Unit,
    onFlipH: () -> Unit,
    onFlipV: () -> Unit,
    onResetGeometry: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Straighten readout & quick transforms
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val deg = geometry.straightenDegrees.roundToInt()
            Text(
                text = "Straighten: ${if (deg > 0) "+$deg°" else "$deg°"}",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MiniGeometryIconButton(
                    icon = Icons.AutoMirrored.Rounded.RotateRight,
                    label = "90°",
                    onClick = onRotate90,
                    testTag = "studio_rotate_90_button"
                )
                MiniGeometryIconButton(
                    icon = Icons.Rounded.Flip,
                    label = "Flip H",
                    active = geometry.flipHorizontal,
                    onClick = onFlipH,
                    testTag = "studio_flip_h_button"
                )
                MiniGeometryIconButton(
                    icon = Icons.Rounded.Flip,
                    label = "Flip V",
                    active = geometry.flipVertical,
                    onClick = onFlipV,
                    testTag = "studio_flip_v_button"
                )
                if (!geometry.isIdentity) {
                    MiniGeometryIconButton(
                        icon = Icons.Rounded.Refresh,
                        label = "Reset",
                        onClick = onResetGeometry,
                        testTag = "studio_reset_geometry_button"
                    )
                }
            }
        }

        // Fine-angle Straighten slider (-45° to +45°)
        Slider(
            value = geometry.straightenDegrees,
            onValueChange = onStraightenChange,
            onValueChangeFinished = onStraightenFinished,
            valueRange = -45f..45f,
            colors = SliderDefaults.colors(
                thumbColor = StudioAccent,
                activeTrackColor = StudioAccent,
                inactiveTrackColor = Color.White.copy(alpha = 0.2f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .testTag("studio_straighten_slider")
        )

        // Aspect ratio preset chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CropAspectPreset.entries.forEach { preset ->
                val selected = geometry.aspectPreset == preset
                Surface(
                    onClick = { onSelectAspect(preset) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) StudioAccent.copy(alpha = 0.22f) else StudioCardBg,
                    border = BorderStroke(
                        1.dp,
                        if (selected) StudioAccent else Color.White.copy(alpha = 0.12f)
                    ),
                    modifier = Modifier.testTag("studio_aspect_${preset.name.lowercase()}")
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
    }
}

@Composable
private fun MiniGeometryIconButton(
    icon: ImageVector,
    label: String,
    active: Boolean = false,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (active) StudioAccent.copy(alpha = 0.22f) else StudioCardBg,
        border = BorderStroke(1.dp, if (active) StudioAccent else Color.White.copy(alpha = 0.12f)),
        modifier = Modifier.testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) StudioAccent else Color.White,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
fun FiltersToolPanel(
    activeFilter: StudioFilterPreset,
    thumbnails: Map<StudioFilterPreset, Bitmap>,
    onSelectFilter: (StudioFilterPreset) -> Unit
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("studio_filters_row")
    ) {
        items(StudioFilterPreset.entries, key = { it.name }) { preset ->
            val selected = preset == activeFilter
            val thumb = thumbnails[preset]
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .width(72.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onSelectFilter(preset) }
                    .padding(vertical = 2.dp)
                    .testTag("studio_filter_${preset.name.lowercase()}")
            ) {
                Box(
                    modifier = Modifier
                        .size(62.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(StudioCardBg)
                        .border(
                            width = if (selected) 2.dp else 1.dp,
                            color = if (selected) StudioAccent else Color.White.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(12.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (thumb != null && !thumb.isRecycled) {
                        val img = remember(thumb) { thumb.asImageBitmap() }
                        Image(
                            bitmap = img,
                            contentDescription = preset.label,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.PhotoFilter,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.5f)
                        )
                    }
                    if (selected) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp)
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(StudioAccent),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = Color(0xFF04101B),
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
                Text(
                    text = preset.label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 11.sp
                    ),
                    color = if (selected) StudioAccent else Color(0xFFCBD5E1),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun MarkupToolPanel(
    selectedTool: MarkupToolMode,
    selectedColorArgb: Int,
    brushWidthNorm: Float,
    hasAnyMarkup: Boolean,
    onSelectTool: (MarkupToolMode) -> Unit,
    onSelectColor: (Int) -> Unit,
    onBrushWidthChange: (Float) -> Unit,
    onAddTextClick: () -> Unit,
    onClearMarkup: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Tool chips (Text, Pen, Highlighter, Arrow, Rect, Circle, Blur, Pixelate)
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(MarkupToolMode.entries, key = { it.name }) { mode ->
                val selected = mode == selectedTool
                Surface(
                    onClick = { onSelectTool(mode) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) StudioAccent.copy(alpha = 0.22f) else StudioCardBg,
                    border = BorderStroke(
                        1.dp,
                        if (selected) StudioAccent else Color.White.copy(alpha = 0.12f)
                    ),
                    modifier = Modifier.testTag("studio_markup_tool_${mode.name.lowercase()}")
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = if (selected) Color.White else Color(0xFFCBD5E1),
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                    )
                }
            }
        }

        if (selectedTool == MarkupToolMode.TEXT) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onAddTextClick,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StudioAccent,
                        contentColor = Color(0xFF04101B)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .testTag("studio_add_text_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.TextFields,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Add Text Overlay", fontWeight = FontWeight.Bold)
                }
                if (hasAnyMarkup) {
                    OutlinedButton(
                        onClick = onClearMarkup,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                        modifier = Modifier.height(44.dp)
                    ) {
                        Text("Clear", color = Color(0xFFFCA5A5))
                    }
                }
            }
            Text(
                text = "Drag text anywhere on the image • Pinch with two fingers to resize or rotate",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF94A3B8)
            )
        } else {
            // Color swatches (for non-blur/pixelate) + size slider
            val needsColor = selectedTool != MarkupToolMode.BLUR_BRUSH &&
                selectedTool != MarkupToolMode.PIXELATE_BRUSH

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (needsColor) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState())
                    ) {
                        STUDIO_MARKUP_COLORS.forEach { argb ->
                            val isSel = argb == selectedColorArgb
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color(argb))
                                    .border(
                                        width = if (isSel) 2.5.dp else 1.dp,
                                        color = if (isSel) StudioAccent else Color.White.copy(alpha = 0.35f),
                                        shape = CircleShape
                                    )
                                    .clickable { onSelectColor(argb) }
                            )
                        }
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = if (selectedTool == MarkupToolMode.BLUR_BRUSH) {
                                Icons.Rounded.BlurOn
                            } else {
                                Icons.Rounded.GridOn
                            },
                            contentDescription = null,
                            tint = StudioAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Paint over areas to ${selectedTool.label.lowercase()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFCBD5E1)
                        )
                    }
                }

                if (hasAnyMarkup) {
                    TextButton(
                        onClick = onClearMarkup,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("Clear", color = Color(0xFFFCA5A5), fontSize = 12.sp)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Size",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF94A3B8)
                )
                Slider(
                    value = brushWidthNorm,
                    onValueChange = onBrushWidthChange,
                    valueRange = 0.006f..0.042f,
                    colors = SliderDefaults.colors(
                        thumbColor = StudioAccent,
                        activeTrackColor = StudioAccent,
                        inactiveTrackColor = Color.White.copy(alpha = 0.2f)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(30.dp)
                )
            }
        }
    }
}

@Composable
fun BgRemoveToolPanel(
    bgState: BgRemovalState,
    hasSubjectMask: Boolean,
    isProcessingAi: Boolean,
    onRemoveBackground: () -> Unit,
    onSelectMode: (BgReplacementMode) -> Unit,
    onSelectSolidColor: (Int) -> Unit,
    onBlurStrengthChange: (Float) -> Unit,
    onBlurStrengthFinished: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!hasSubjectMask) {
            Button(
                onClick = onRemoveBackground,
                enabled = !isProcessingAi,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = StudioAccent,
                    contentColor = Color(0xFF04101B)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("studio_remove_bg_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.ContentCut,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Remove Background (On-Device ML Kit)",
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = "1-tap subject isolation • Export transparent PNG, swap background color, or apply portrait bokeh blur",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF94A3B8)
            )
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BgReplacementMode.entries.forEach { mode ->
                    val selected = bgState.mode == mode
                    Surface(
                        onClick = { onSelectMode(mode) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) StudioAccent.copy(alpha = 0.22f) else StudioCardBg,
                        border = BorderStroke(
                            1.dp,
                            if (selected) StudioAccent else Color.White.copy(alpha = 0.14f)
                        ),
                        modifier = Modifier.testTag("studio_bg_mode_${mode.name.lowercase()}")
                    ) {
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (selected) Color.White else Color(0xFFCBD5E1),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            when (bgState.mode) {
                BgReplacementMode.SOLID_COLOR -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        STUDIO_BG_SOLID_COLORS.forEach { argb ->
                            val isSel = bgState.solidColorArgb == argb
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(Color(argb))
                                    .border(
                                        width = if (isSel) 2.5.dp else 1.dp,
                                        color = if (isSel) StudioAccent else Color.White.copy(alpha = 0.3f),
                                        shape = CircleShape
                                    )
                                    .clickable { onSelectSolidColor(argb) }
                            )
                        }
                    }
                }

                BgReplacementMode.BLUR_BG -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Blur ${(bgState.blurStrength * 100).roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White
                        )
                        Slider(
                            value = bgState.blurStrength,
                            onValueChange = onBlurStrengthChange,
                            onValueChangeFinished = onBlurStrengthFinished,
                            valueRange = 0.2f..1f,
                            colors = SliderDefaults.colors(
                                thumbColor = StudioAccent,
                                activeTrackColor = StudioAccent,
                                inactiveTrackColor = Color.White.copy(alpha = 0.2f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp)
                        )
                    }
                }

                BgReplacementMode.TRANSPARENT -> {
                    Text(
                        text = "Transparent cutout active — saving automatically exports a crisp PNG with alpha.",
                        style = MaterialTheme.typography.labelSmall,
                        color = StudioAccent
                    )
                }

                BgReplacementMode.NONE -> {
                    Text(
                        text = "Showing original background. Tap Transparent, Solid Color, or Blur BG above anytime.",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF94A3B8)
                    )
                }
            }
        }
    }
}

@Composable
fun InpaintingToolPanel(
    isRetouchMode: Boolean,
    brushSizeNorm: Float,
    hasPendingMask: Boolean,
    isProcessingAi: Boolean,
    isModelInstalled: Boolean,
    downloadProgress: ModelDownloadProgress?,
    onBrushSizeChange: (Float) -> Unit,
    onApply: () -> Unit,
    onClearMask: () -> Unit,
    onDownloadModel: () -> Unit,
    onCancelDownload: () -> Unit,
    onOpenModelManager: () -> Unit
) {
    val accentColor = if (isRetouchMode) StudioAccent else StudioRose
    val showEraserDownloadGate = !isRetouchMode && !isModelInstalled

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (showEraserDownloadGate) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = StudioCardBg,
                border = BorderStroke(1.dp, StudioRose.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "LaMa-Dilated AI Required (~174 MB)",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = Color.White
                        )
                        TextButton(
                            onClick = onOpenModelManager,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                        ) {
                            Text("Models", color = StudioAccent, fontSize = 12.sp)
                        }
                    }

                    if (downloadProgress != null && downloadProgress.isActive) {
                        val pct = downloadProgress.percent
                        Text(
                            text = "Downloading: ${ModelCatalog.formatBytes(downloadProgress.downloadedBytes)} / " +
                                "${ModelCatalog.formatBytes(downloadProgress.totalBytes.takeIf { it > 0L } ?: ModelCatalog.LAMA_DILATED_INPAINTING.expectedBytes)} • $pct%",
                            style = MaterialTheme.typography.labelSmall,
                            color = StudioAccent
                        )
                        LinearProgressIndicator(
                            progress = { (pct / 100f).coerceIn(0f, 1f) },
                            color = StudioAccent,
                            trackColor = Color.White.copy(alpha = 0.14f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp))
                        )
                        OutlinedButton(
                            onClick = onCancelDownload,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, StudioRose.copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = null, tint = StudioRose, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Cancel Download", color = StudioRose)
                        }
                    } else {
                        Text(
                            text = "Download the 100% offline LaMa-Dilated LiteRT model once to erase unwanted objects cleanly on-device.",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF94A3B8)
                        )
                        Button(
                            onClick = onDownloadModel,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = StudioRose,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                                .testTag("studio_download_lama_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Download LaMa-Dilated (~174 MB)", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            return
        }

        // Status pill for AI Retouch fallback vs LaMa-Dilated installed
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (isModelInstalled) Color(0xFF22C55E) else StudioAccent)
                )
                Text(
                    text = when {
                        isModelInstalled && isRetouchMode -> "LaMa-Dilated AI • Tap/brush blemishes"
                        isModelInstalled -> "LaMa-Dilated AI • Paint object to erase"
                        else -> "Fast Local Healer • Tap spots to retouch"
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                    color = Color(0xFFCBD5E1)
                )
            }
            if (isRetouchMode && !isModelInstalled && downloadProgress == null) {
                TextButton(
                    onClick = onDownloadModel,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                ) {
                    Text("Get AI (174 MB)", color = StudioPurple, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Brush size slider
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Brush",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF94A3B8)
            )
            Slider(
                value = brushSizeNorm,
                onValueChange = onBrushSizeChange,
                valueRange = 0.014f..0.115f,
                colors = SliderDefaults.colors(
                    thumbColor = accentColor,
                    activeTrackColor = accentColor,
                    inactiveTrackColor = Color.White.copy(alpha = 0.2f)
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(30.dp)
                    .testTag("studio_ai_brush_slider")
            )
            Box(
                modifier = Modifier
                    .size((12f + brushSizeNorm * 180f).dp.coerceIn(12.dp, 30.dp))
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.35f))
                    .border(1.5.dp, accentColor, CircleShape)
            )
        }

        // Apply / Clear action buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onClearMask,
                enabled = hasPendingMask && !isProcessingAi,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                modifier = Modifier.height(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Clear mask",
                    tint = Color.White,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Clear", color = Color.White)
            }

            Button(
                onClick = onApply,
                enabled = hasPendingMask && !isProcessingAi,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = accentColor,
                    contentColor = if (isRetouchMode) Color(0xFF04101B) else Color.White
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .testTag(if (isRetouchMode) "studio_apply_retouch_button" else "studio_apply_eraser_button")
            ) {
                Icon(
                    imageVector = if (isRetouchMode) Icons.Rounded.Healing else Icons.Rounded.AutoFixNormal,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isRetouchMode) "Apply AI Retouch" else "Erase Object",
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
fun StudioBottomToolRail(
    activeTab: StudioToolTab,
    onSelectTab: (StudioToolTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .testTag("studio_bottom_tool_rail"),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StudioToolTab.entries.forEach { tab ->
            val selected = tab == activeTab
            val icon = when (tab) {
                StudioToolTab.TUNE -> Icons.Rounded.Tune
                StudioToolTab.GEOMETRY -> Icons.Rounded.Crop
                StudioToolTab.FILTERS -> Icons.Rounded.PhotoFilter
                StudioToolTab.MARKUP -> Icons.Rounded.Draw
                StudioToolTab.BG_REMOVE -> Icons.Rounded.ContentCut
                StudioToolTab.RETOUCH -> Icons.Rounded.Healing
                StudioToolTab.ERASER -> Icons.Rounded.AutoFixHigh
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .defaultMinSize(minWidth = 62.dp, minHeight = 54.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) StudioAccent.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable { onSelectTab(tab) }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .testTag("studio_tab_${tab.name.lowercase()}")
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = tab.label,
                    tint = if (selected) StudioAccent else Color(0xFF94A3B8),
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
                    maxLines = 1
                )
            }
        }
    }
}
