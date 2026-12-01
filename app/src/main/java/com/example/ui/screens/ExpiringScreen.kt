package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.AutoDelete
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.FilterNone
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.local.ScreenshotEntity
import com.example.ui.components.CategoryBadgePill
import com.example.ui.components.CountdownPill
import com.example.ui.components.PrivacyBadgePill
import com.example.ui.util.DateFormatters
import com.example.ui.viewmodel.ExpiringViewModel

@Composable
fun ExpiringScreen(
    viewModel: ExpiringViewModel,
    onScreenshotClick: (Long) -> Unit,
    onOpenCleanupQueue: () -> Unit,
    onOpenDuplicates: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingReminderItem by remember { mutableStateOf<ScreenshotEntity?>(null) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val item = pendingReminderItem
        pendingReminderItem = null
        if (item != null && granted) {
            viewModel.toggleReminder(item)
        }
    }

    fun requestReminderToggle(item: ScreenshotEntity, leadHours: Int? = null) {
        val turningOn = !item.reminderEnabled || (leadHours != null && leadHours != item.reminderLeadHours)
        if (turningOn && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                pendingReminderItem = item
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        viewModel.toggleReminder(item, leadHours)
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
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
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Expiring & Deadlines",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${uiState.upcomingItems.size} upcoming • ${uiState.expiredItems.size} expired • Local alerts",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                PrivacyBadgePill(compact = true)
            }

            if (uiState.upcomingItems.isEmpty() && uiState.expiredItems.isEmpty()) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    CleanupQueueCard(
                        readyCount = uiState.cleanupReadyCount,
                        readyBytes = uiState.cleanupReadyBytes,
                        scheduledCount = uiState.cleanupScheduledCount,
                        scheduledBytes = uiState.cleanupScheduledBytes,
                        onReviewClick = onOpenCleanupQueue,
                        modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
                    )

                    DuplicatesCleanerCard(
                        groupCount = uiState.duplicateGroupCount,
                        duplicateCount = uiState.duplicateExtraCount,
                        reclaimableBytes = uiState.duplicateReclaimableBytes,
                        isScanning = uiState.isScanningDuplicates,
                        onReviewClick = onOpenDuplicates,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            modifier = Modifier
                                .widthIn(max = 360.dp)
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.size(72.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.EventAvailable,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(34.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = stringResource(R.string.empty_expiring_title),
                                style = MaterialTheme.typography.titleLarge,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.empty_expiring_subtitle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                val bottomNavPadding = com.example.ui.navigation.LocalBottomNavContentPadding.current
                LazyColumn(
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 8.dp,
                        bottom = 16.dp + bottomNavPadding
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("expiring_list")
                ) {
                    item(key = "cleanup_queue_card") {
                        CleanupQueueCard(
                            readyCount = uiState.cleanupReadyCount,
                            readyBytes = uiState.cleanupReadyBytes,
                            scheduledCount = uiState.cleanupScheduledCount,
                            scheduledBytes = uiState.cleanupScheduledBytes,
                            onReviewClick = onOpenCleanupQueue
                        )
                    }

                    item(key = "duplicates_cleaner_card") {
                        DuplicatesCleanerCard(
                            groupCount = uiState.duplicateGroupCount,
                            duplicateCount = uiState.duplicateExtraCount,
                            reclaimableBytes = uiState.duplicateReclaimableBytes,
                            isScanning = uiState.isScanningDuplicates,
                            onReviewClick = onOpenDuplicates
                        )
                    }

                    if (uiState.upcomingItems.isNotEmpty()) {
                        item(key = "section_upcoming") {
                            Text(
                                text = "UPCOMING DEADLINES",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                            )
                        }

                        items(
                            items = uiState.upcomingItems,
                            key = { "upcoming_${it.id}" }
                        ) { item ->
                            ExpiringTimelineCard(
                                item = item,
                                isExpired = false,
                                onClick = { onScreenshotClick(item.id) },
                                onToggleReminder = { hours -> requestReminderToggle(item, hours) },
                                onArchive = { viewModel.archiveItem(item.id) },
                                onDelete = { viewModel.deleteItem(item.id) }
                            )
                        }
                    }

                    if (uiState.expiredItems.isNotEmpty()) {
                        item(key = "section_expired") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 12.dp, bottom = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "EXPIRED (${uiState.expiredItems.size})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TextButton(
                                        onClick = { viewModel.archiveAllExpired() },
                                        modifier = Modifier.testTag("archive_all_expired_button")
                                    ) {
                                        Text("Archive All")
                                    }
                                    TextButton(
                                        onClick = { viewModel.deleteAllExpired() },
                                        modifier = Modifier.testTag("delete_all_expired_button")
                                    ) {
                                        Text(
                                            text = "Delete All",
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }

                        items(
                            items = uiState.expiredItems,
                            key = { "expired_${it.id}" }
                        ) { item ->
                            ExpiringTimelineCard(
                                item = item,
                                isExpired = true,
                                onClick = { onScreenshotClick(item.id) },
                                onToggleReminder = {},
                                onArchive = { viewModel.archiveItem(item.id) },
                                onDelete = { viewModel.deleteItem(item.id) }
                            )
                        }
                    }

                    item { Spacer(modifier = Modifier.height(16.dp)) }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp + com.example.ui.navigation.LocalBottomNavContentPadding.current)
        )
    }
}

@Composable
private fun CleanupQueueCard(
    readyCount: Int,
    readyBytes: Long,
    scheduledCount: Int,
    scheduledBytes: Long,
    onReviewClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasReady = readyCount > 0
    val hasAny = readyCount > 0 || scheduledCount > 0
    val displayCount = if (hasReady) readyCount else scheduledCount
    val displayBytes = if (hasReady) readyBytes else scheduledBytes
    val sizeLabel = DateFormatters.formatStorageMb(displayBytes)

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("cleanup_queue_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (hasReady) {
                MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (hasReady) {
                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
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
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (hasReady) {
                        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.2f)
                    } else {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                    },
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (hasReady) Icons.Rounded.AutoDelete else Icons.Rounded.CleaningServices,
                            contentDescription = null,
                            tint = if (hasReady) {
                                MaterialTheme.colorScheme.tertiary
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Smart Cleanup Queue",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    val detailLine = when {
                        hasReady -> "$readyCount expired/temporary item${if (readyCount == 1) "" else "s"} ready • Free $sizeLabel"
                        scheduledCount > 0 -> "$scheduledCount temporary item${if (scheduledCount == 1) "" else "s"} counting down • $sizeLabel"
                        else -> "0 items ready to clear • 0 MB reclaimable"
                    }
                    Text(
                        text = detailLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (hasReady && scheduledCount > 0) {
                Text(
                    text = "+ $scheduledCount more temporary item${if (scheduledCount == 1) "" else "s"} scheduled (${DateFormatters.formatStorageMb(scheduledBytes)})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Button(
                onClick = onReviewClick,
                enabled = hasAny,
                shape = RoundedCornerShape(14.dp),
                colors = if (hasReady) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.tertiary,
                        contentColor = MaterialTheme.colorScheme.onTertiary
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("review_cleanup_queue_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoDelete,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when {
                        hasReady -> "Review Cleanup Queue ($displayCount • $sizeLabel)"
                        scheduledCount > 0 -> "Review Temporary Items ($displayCount)"
                        else -> "Nothing to Clean Up"
                    },
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@Composable
private fun DuplicatesCleanerCard(
    groupCount: Int,
    duplicateCount: Int,
    reclaimableBytes: Long,
    isScanning: Boolean,
    onReviewClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasDuplicates = duplicateCount > 0
    val sizeLabel = DateFormatters.formatStorageMb(reclaimableBytes)

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("duplicates_cleaner_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (hasDuplicates) {
                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.48f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (hasDuplicates) {
                MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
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
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (hasDuplicates) {
                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f)
                    } else {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                    },
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isScanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.FilterNone,
                                contentDescription = null,
                                tint = if (hasDuplicates) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                                modifier = Modifier.size(23.dp)
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Duplicates & Near-Matches",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    val detailLine = when {
                        isScanning -> "Scanning library hashes offline…"
                        hasDuplicates ->
                            "$duplicateCount duplicate${if (duplicateCount == 1) "" else "s"} in $groupCount set${if (groupCount == 1) "" else "s"} • Free $sizeLabel"
                        else -> "0 duplicates found • Exact & near-match check"
                    }
                    Text(
                        text = detailLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (hasDuplicates) {
                Button(
                    onClick = onReviewClick,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondary,
                        contentColor = MaterialTheme.colorScheme.onSecondary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("review_duplicates_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FilterNone,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Review Duplicates ($duplicateCount • $sizeLabel)",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            } else {
                FilledTonalButton(
                    onClick = onReviewClick,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("review_duplicates_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FilterNone,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isScanning) "Scanning Duplicates…" else "Review Duplicates",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

@Composable
private fun ExpiringTimelineCard(
    item: ScreenshotEntity,
    isExpired: Boolean,
    onClick: () -> Unit,
    onToggleReminder: (Int?) -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val expiryMillis = item.expirationDateMillis ?: return
    val countdown = remember(expiryMillis) { DateFormatters.buildCountdown(expiryMillis) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag("expiring_card_${item.id}"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        border = BorderStroke(
            width = 1.dp,
            color = countdown.color.copy(alpha = if (isExpired) 0.45f else 0.3f)
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(item.previewUri)
                        .crossfade(true)
                        .build(),
                    contentDescription = item.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 74.dp, height = 92.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CountdownPill(badge = countdown, useDetailed = true)
                        CategoryBadgePill(category = item.categoryEnum)
                    }

                    Text(
                        text = item.expirationLabel ?: "Deadline Detected",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Text(
                        text = item.aiSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Schedule,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = DateFormatters.formatFullDate(expiryMillis),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (!isExpired) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (item.reminderEnabled) {
                        FilledTonalButton(
                            onClick = { onToggleReminder(null) },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ),
                            modifier = Modifier.testTag("reminder_button_${item.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.NotificationsActive,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Reminder On (${item.reminderLeadHours}h)",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    } else {
                        Button(
                            onClick = { onToggleReminder(24) },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("reminder_button_${item.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.NotificationsNone,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.action_set_reminder),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = {
                                val nextLead = if (item.reminderLeadHours == 24) 48 else 24
                                onToggleReminder(nextLead)
                            }
                        ) {
                            Text(
                                text = if (item.reminderLeadHours == 24) "Switch 48h" else "Switch 24h",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        IconButton(onClick = onArchive) {
                            Icon(
                                imageVector = Icons.Rounded.Archive,
                                contentDescription = "Archive screenshot",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onArchive,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Archive,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Archive")
                    }
                    OutlinedButton(
                        onClick = onDelete,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Delete")
                    }
                }
            }
        }
    }
}
