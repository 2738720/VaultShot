package com.vaultshot.app.ui.screens

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoDelete
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FilterNone
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.vaultshot.app.R
import com.vaultshot.app.domain.cleanup.SmartCleanupCandidate
import com.vaultshot.app.domain.cleanup.SmartCleanupGroup
import com.vaultshot.app.ui.theme.SafeExpiryColor
import com.vaultshot.app.ui.theme.SoonExpiryColor
import com.vaultshot.app.ui.theme.UrgentExpiryColor
import com.vaultshot.app.ui.util.DateFormatters
import com.vaultshot.app.ui.viewmodel.SmartCleanupViewModel

@Composable
fun SmartCleanupScreen(
    viewModel: SmartCleanupViewModel,
    onNavigateBack: () -> Unit,
    onItemClick: (Long, List<Long>) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val trashLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.onTrashResult(result.resultCode == Activity.RESULT_OK)
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    fun triggerCleanChecked() {
        viewModel.requestCleanChecked { sender ->
            trashLauncher.launch(IntentSenderRequest.Builder(sender).build())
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
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("smart_cleanup_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.smart_cleanup_back_desc)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.smart_cleanup_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.smart_cleanup_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (uiState.totalFoundCount > 0) {
                    TextButton(
                        onClick = {
                            if (uiState.allChecked) {
                                viewModel.clearAllChecks()
                            } else {
                                viewModel.selectAll()
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("smart_cleanup_toggle_all_button")
                    ) {
                        Text(if (uiState.allChecked) "Uncheck All" else "Check All")
                    }
                }
            }

            if (uiState.isScanning) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                )
            }

            if (uiState.totalFoundCount == 0 && !uiState.isScanning) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding(),
                    contentAlignment = Alignment.Center
                ) {
                    SmartCleanupEmptyState(
                        totalTrashedCount = uiState.totalTrashedCount,
                        totalTrashedBytes = uiState.totalTrashedBytes,
                        onDone = onNavigateBack
                    )
                }
            } else {
                val grouped = uiState.groupedCandidates
                val orderedIds = remember(uiState.result.candidates) {
                    uiState.result.candidates.map { it.entity.id }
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
                        if (uiState.totalFoundCount > 0) {
                            SmartCleanupSummaryCard(
                                totalFoundCount = uiState.totalFoundCount,
                                totalReclaimableBytes = uiState.totalReclaimableBytes,
                                checkedCount = uiState.checkedCount,
                                checkedBytes = uiState.checkedBytes,
                                isCleaning = uiState.isCleaning,
                                onCleanAll = ::triggerCleanChecked,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                            )
                        }

                        LazyColumn(
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 8.dp,
                                bottom = 28.dp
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
                                    SmartCleanupGroupHeader(
                                        group = group,
                                        candidates = candidates,
                                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                                    )
                                }
                                items(
                                    items = candidates,
                                    key = { candidate -> candidate.entity.id }
                                ) { candidate ->
                                    SmartCleanupCandidateCard(
                                        candidate = candidate,
                                        checked = uiState.isChecked(candidate.entity.id),
                                        onToggleChecked = {
                                            viewModel.toggleItemChecked(candidate.entity.id)
                                        },
                                        onKeep = {
                                            viewModel.keepItem(candidate.entity.id)
                                        },
                                        onOpenDetail = {
                                            onItemClick(candidate.entity.id, orderedIds)
                                        }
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
                .navigationBarsPadding()
                .padding(16.dp)
        )
    }
}

@Composable
private fun SmartCleanupSummaryCard(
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
private fun SmartCleanupGroupHeader(
    group: SmartCleanupGroup,
    candidates: List<SmartCleanupCandidate>,
    modifier: Modifier = Modifier
) {
    val groupBytes = candidates.sumOf { it.entity.fileSizeBytes.coerceAtLeast(0L) }
    val groupColor = groupAccentColor(group)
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
                imageVector = groupIcon(group),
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
private fun SmartCleanupCandidateCard(
    candidate: SmartCleanupCandidate,
    checked: Boolean,
    onToggleChecked: () -> Unit,
    onKeep: () -> Unit,
    onOpenDetail: () -> Unit
) {
    val context = LocalContext.current
    val item = candidate.entity
    val accentColor = groupAccentColor(candidate.group)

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
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(item.previewUri)
                        .crossfade(true)
                        .build(),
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

@Composable
private fun SmartCleanupEmptyState(
    totalTrashedCount: Int,
    totalTrashedBytes: Long,
    onDone: () -> Unit
) {
    Column(
        modifier = Modifier
            .widthIn(max = 420.dp)
            .padding(horizontal = 28.dp),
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
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(36.dp)
                )
            }
        }

        Text(
            text = stringResource(R.string.smart_cleanup_empty_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )

        val subtitle = if (totalTrashedCount > 0) {
            "Moved $totalTrashedCount item${if (totalTrashedCount == 1) "" else "s"} " +
                "(${DateFormatters.formatStorageMb(totalTrashedBytes)}) to Trash with 30-day recovery."
        } else {
            stringResource(R.string.smart_cleanup_empty_subtitle)
        }
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(4.dp))

        OutlinedButton(
            onClick = onDone,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("smart_cleanup_done_button")
        ) {
            Text("Back to Vault")
        }
    }
}

private fun groupIcon(group: SmartCleanupGroup): ImageVector = when (group) {
    SmartCleanupGroup.EXPIRED_AND_ONE_TIME -> Icons.Rounded.Schedule
    SmartCleanupGroup.EXACT_DUPLICATES -> Icons.Rounded.FilterNone
    SmartCleanupGroup.THROWAWAY_SCREENSHOTS -> Icons.Rounded.AutoDelete
}

@Composable
private fun groupAccentColor(group: SmartCleanupGroup): Color = when (group) {
    SmartCleanupGroup.EXPIRED_AND_ONE_TIME -> UrgentExpiryColor
    SmartCleanupGroup.EXACT_DUPLICATES -> SoonExpiryColor
    SmartCleanupGroup.THROWAWAY_SCREENSHOTS -> MaterialTheme.colorScheme.primary
}
