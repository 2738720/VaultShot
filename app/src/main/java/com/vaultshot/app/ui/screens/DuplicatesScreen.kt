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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FilterNone
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.domain.cleanup.DuplicateGroup
import com.vaultshot.app.ui.theme.SafeExpiryColor
import com.vaultshot.app.ui.util.DateFormatters
import com.vaultshot.app.ui.viewmodel.DuplicatesViewModel

@Composable
fun DuplicatesScreen(
    viewModel: DuplicatesViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val batchDeleteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.onBatchDeleteResult(result.resultCode == Activity.RESULT_OK)
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    fun triggerBatchDelete() {
        viewModel.requestBatchDelete { sender ->
            batchDeleteLauncher.launch(IntentSenderRequest.Builder(sender).build())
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
                        modifier = Modifier.testTag("duplicates_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Duplicate Cleaner",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subtitle = when {
                            uiState.isScanningHashes -> "Fingerprinting library offline…"
                            uiState.groups.isNotEmpty() ->
                                "${uiState.groups.size} set${if (uiState.groups.size == 1) "" else "s"} • Tap any image to toggle Keep / Delete"
                            else -> "Exact & near-identical matches (dHash)"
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

                if (uiState.groups.isNotEmpty()) {
                    TextButton(
                        onClick = { viewModel.resetToBestOnly() },
                        modifier = Modifier.testTag("duplicates_reset_selection_button")
                    ) {
                        Text("Keep Best")
                    }
                }
            }

            if (uiState.isScanningHashes) {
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
                            text = "Comparing perceptual hashes across your vault…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            if (uiState.groups.isEmpty() && !uiState.isScanningHashes) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding(),
                    contentAlignment = Alignment.Center
                ) {
                    DuplicatesEmptyState(
                        totalDeletedCount = uiState.totalDeletedCount,
                        totalFreedBytes = uiState.totalFreedBytes,
                        onDone = onNavigateBack
                    )
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 6.dp,
                        bottom = 20.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("duplicates_list")
                ) {
                    itemsIndexed(
                        items = uiState.groups,
                        key = { _, group -> group.id }
                    ) { index, group ->
                        DuplicateGroupCard(
                            index = index,
                            group = group,
                            selectedForDeleteIds = uiState.selectedForDeleteIds,
                            onToggleItem = { itemId, isBest ->
                                viewModel.toggleItemSelection(itemId, isBest)
                            }
                        )
                    }
                }

                if (uiState.groups.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        tonalElevation = 6.dp,
                        shadowElevation = 8.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val selectedCount = uiState.selectedCount
                            val bytesLabel = DateFormatters.formatStorageMb(uiState.selectedBytesToFree)

                            Button(
                                onClick = { triggerBatchDelete() },
                                enabled = selectedCount > 0 && !uiState.isDeleting,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .testTag("duplicates_delete_button")
                            ) {
                                if (uiState.isDeleting) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onError
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteSweep,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (selectedCount > 0) {
                                            "Delete $selectedCount duplicate${if (selectedCount == 1) "" else "s"} • Free $bytesLabel"
                                        } else {
                                            "Select duplicates to delete"
                                        },
                                        style = MaterialTheme.typography.labelLarge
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
                .padding(bottom = if (uiState.groups.isNotEmpty()) 82.dp else 12.dp)
        )
    }
}

@Composable
private fun DuplicateGroupCard(
    index: Int,
    group: DuplicateGroup,
    selectedForDeleteIds: Set<Long>,
    onToggleItem: (itemId: Long, isBest: Boolean) -> Unit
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
                        color = if (group.isExactMatch) {
                            MaterialTheme.colorScheme.tertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        }
                    ) {
                        Text(
                            text = if (group.isExactMatch) "Exact Match" else "Near Match",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (group.isExactMatch) {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                        )
                    }
                }

                Text(
                    text = if (selectedInGroup.isNotEmpty()) {
                        "${selectedInGroup.size}/${group.items.size} deleting • ${DateFormatters.formatStorageMb(selectedGroupBytes)}"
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
                    val isBest = item.id == group.bestItemId
                    val isSelectedForDelete = item.id in selectedForDeleteIds
                    DuplicateCandidateTile(
                        item = item,
                        isBest = isBest,
                        isSelectedForDelete = isSelectedForDelete,
                        onClick = { onToggleItem(item.id, isBest) }
                    )
                }
            }
        }
    }
}

@Composable
private fun DuplicateCandidateTile(
    item: ScreenshotEntity,
    isBest: Boolean,
    isSelectedForDelete: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val borderColor = if (isSelectedForDelete) {
        MaterialTheme.colorScheme.error
    } else {
        SafeExpiryColor
    }
    val resolutionText = if (item.width > 0 && item.height > 0) {
        "${item.width} × ${item.height}"
    } else {
        "Original"
    }
    val sizeText = if (item.fileSizeBytes > 0L) {
        DateFormatters.formatStorageMb(item.fileSizeBytes)
    } else {
        "—"
    }

    Card(
        modifier = Modifier
            .width(166.dp)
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
                    .height(176.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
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

                if (isSelectedForDelete) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0x55991B1B))
                    )
                }

                if (isBest) {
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
                                text = "Best (Keep)",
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
                                "Marked for deletion"
                            } else {
                                "Keeping this copy"
                            },
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                if (item.isVideo) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0xCC0A0F18),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = DateFormatters.formatDuration(item.durationMillis ?: 0L),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White
                            )
                        }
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
                        text = if (isSelectedForDelete) "Delete" else "Keep",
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
                    text = resolutionText,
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

@Composable
private fun DuplicatesEmptyState(
    totalDeletedCount: Int,
    totalFreedBytes: Long,
    onDone: () -> Unit
) {
    Column(
        modifier = Modifier
            .widthIn(max = 360.dp)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = if (totalDeletedCount > 0) {
                SafeExpiryColor.copy(alpha = 0.16f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
            modifier = Modifier.size(76.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (totalDeletedCount > 0) {
                        Icons.Rounded.CheckCircle
                    } else {
                        Icons.Rounded.FilterNone
                    },
                    contentDescription = null,
                    tint = if (totalDeletedCount > 0) {
                        SafeExpiryColor
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(36.dp)
                )
            }
        }

        Text(
            text = if (totalDeletedCount > 0) "Duplicates Cleared!" else "No Duplicates Found",
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center
        )

        Text(
            text = if (totalDeletedCount > 0) {
                "Removed $totalDeletedCount duplicate${if (totalDeletedCount == 1) "" else "s"} and freed ${DateFormatters.formatStorageMb(totalFreedBytes)}."
            } else {
                "Your screenshots and photos have no exact or near-identical duplicates right now."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Button(
            onClick = onDone,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .testTag("duplicates_done_button")
        ) {
            Text("Done")
        }
    }
}
