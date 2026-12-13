package com.vaultshot.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.vaultshot.app.R
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.domain.media.VaultShotImagePipeline
import com.vaultshot.app.ui.util.DateFormatters

sealed interface GalleryGridEntry {
    val key: String

    data class DateHeader(
        val title: String,
        val monthYearLabel: String,
        override val key: String
    ) : GalleryGridEntry

    data class MediaItem(
        val item: ScreenshotEntity,
        override val key: String = "media_${item.id}"
    ) : GalleryGridEntry
}

fun buildGalleryGridEntries(
    items: List<ScreenshotEntity>,
    groupByDate: Boolean,
    nowMillis: Long = System.currentTimeMillis()
): List<GalleryGridEntry> {
    if (!groupByDate) {
        return items.map { GalleryGridEntry.MediaItem(it) }
    }
    val entries = ArrayList<GalleryGridEntry>(items.size + 12)
    var currentSection: String? = null
    var headerIndex = 0
    for (item in items) {
        val sectionTitle = DateFormatters.formatGallerySectionHeader(
            millis = item.capturedAtMillis,
            nowMillis = nowMillis
        )
        if (sectionTitle != currentSection) {
            currentSection = sectionTitle
            entries.add(
                GalleryGridEntry.DateHeader(
                    title = sectionTitle,
                    monthYearLabel = DateFormatters.formatMonthYear(item.capturedAtMillis),
                    key = "date_header_${sectionTitle}_$headerIndex"
                )
            )
            headerIndex++
        }
        entries.add(GalleryGridEntry.MediaItem(item))
    }
    return entries
}

@Composable
fun GalleryDateSectionHeader(
    title: String,
    horizontalInset: Dp = 0.dp,
    modifier: Modifier = Modifier
) {
    val safeTag = remember(title) {
        title.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = horizontalInset,
                end = horizontalInset,
                top = 12.dp,
                bottom = 4.dp
            )
            .testTag("gallery_date_header_$safeTag"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun SearchResultsCountHeader(
    count: Int,
    horizontalInset: Dp = 0.dp,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = horizontalInset,
                end = horizontalInset,
                top = 8.dp,
                bottom = 4.dp
            )
            .testTag("search_results_count_header"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = pluralStringResource(R.plurals.search_results_count, count, count),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun VideoMomentTimestampChip(
    mediaId: Long,
    timestampMs: Long,
    compact: Boolean = false,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val formatted = remember(timestampMs) { DateFormatters.formatDuration(timestampMs) }
    val chipShape = RoundedCornerShape(999.dp)
    Surface(
        shape = chipShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
        shadowElevation = 2.dp,
        modifier = modifier
            .clip(chipShape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                }
            )
            .testTag("video_moment_chip_$mediaId")
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 5.dp else 8.dp,
                vertical = if (compact) 2.dp else 4.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 3.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = "Jump to matching moment at $formatted",
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(if (compact) 11.dp else 13.dp)
            )
            Text(
                text = formatted,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaListDetailsRow(
    item: ScreenshotEntity,
    selectionOrder: Int?,
    inSelectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onThumbnailError: (Throwable) -> Unit = {},
    matchedTimestampMs: Long? = null,
    onTimestampClick: ((Long) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val countdown = remember(item.expirationDateMillis) {
        item.expirationDateMillis?.let { DateFormatters.buildCountdown(it) }
    }
    val isSelected = selectionOrder != null
    val headlineText = remember(item.aiSummary, item.displayName) {
        item.aiSummary.trim().ifBlank { item.displayName }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .testTag("screenshot_card_${item.id}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        border = if (isSelected) {
            BorderStroke(width = 2.dp, color = MaterialTheme.colorScheme.primary)
        } else {
            null
        },
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            ) {
                val thumbPx = with(LocalDensity.current) { 72.dp.roundToPx() }
                val thumbRequest = remember(item.previewUri, thumbPx, item.isVideo) {
                    VaultShotImagePipeline.buildThumbnailRequest(
                        context = context,
                        uri = item.previewUri,
                        widthPx = thumbPx,
                        heightPx = thumbPx,
                        isVideo = item.isVideo,
                        crossfadeMs = 0
                    )
                }
                AsyncImage(
                    model = thumbRequest,
                    contentDescription = headlineText,
                    contentScale = ContentScale.Crop,
                    onError = { errorState ->
                        onThumbnailError(errorState.result.throwable)
                    },
                    modifier = Modifier.fillMaxSize()
                )

                if (item.isVideo && matchedTimestampMs != null) {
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

                if (item.isVideo) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0xCC070B12),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp)
                            .testTag("video_duration_badge_${item.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Video",
                                tint = Color.White,
                                modifier = Modifier.size(10.dp)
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
                            color = if (isSelected) Color.White else Color.White.copy(alpha = 0.75f)
                        ),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp)
                            .size(22.dp)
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

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = headlineText,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (item.dynamicCategoryLabel != null) {
                        DynamicCategoryBadgePill(
                            rawCategory = item.category,
                            onDarkOverlay = false
                        )
                    }

                    Text(
                        text = DateFormatters.formatShortDate(item.capturedAtMillis),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (countdown != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Schedule,
                                contentDescription = countdown.shortText,
                                tint = countdown.color,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = countdown.shortText,
                                style = MaterialTheme.typography.labelSmall,
                                color = countdown.color,
                                maxLines = 1
                            )
                        }
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    if (item.analyzedByLlm) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = "Analyzed by AI",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
    }
}
