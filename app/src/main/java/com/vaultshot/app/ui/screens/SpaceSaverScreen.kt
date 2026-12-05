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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.vaultshot.app.domain.spacesaver.SpaceSaverCandidate
import com.vaultshot.app.domain.spacesaver.SpaceSaverFilter
import com.vaultshot.app.ui.theme.SafeExpiryColor
import com.vaultshot.app.ui.util.DateFormatters
import com.vaultshot.app.ui.viewmodel.SpaceSaverViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpaceSaverScreen(
    viewModel: SpaceSaverViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var showCancelConfirmOnExit by remember { mutableStateOf(false) }

    val batchConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.onBatchWriteConsentResult(result.resultCode == Activity.RESULT_OK)
    }

    val itemConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.onItemWriteConsentResult(result.resultCode == Activity.RESULT_OK)
    }

    fun launchCompressionWithConsent() {
        viewModel.requestCompressSelected { sender ->
            batchConsentLauncher.launch(IntentSenderRequest.Builder(sender).build())
        }
    }

    val mediaLocationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        // Proceed with compression whether location EXIF access was granted or declined;
        // Date Taken and Orientation EXIF remain preserved regardless.
        launchCompressionWithConsent()
    }

    fun onTapCompressSelected() {
        if (uiState.progress.isRunning || uiState.selectedCount == 0) return
        val selectedHasPhotos = uiState.allCandidates.any {
            it.id in uiState.selectedIds && !it.isVideo
        }
        if (selectedHasPhotos && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val hasMediaLocation = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_MEDIA_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasMediaLocation) {
                mediaLocationLauncher.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
                return
            }
        }
        launchCompressionWithConsent()
    }

    LaunchedEffect(viewModel) {
        viewModel.itemConsentEvents.collect { sender ->
            itemConsentLauncher.launch(IntentSenderRequest.Builder(sender).build())
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    BackHandler(enabled = uiState.progress.isRunning) {
        showCancelConfirmOnExit = true
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top Header
            Row(
                modifier = Modifier
                    .widthIn(max = 880.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = {
                            if (uiState.progress.isRunning) {
                                showCancelConfirmOnExit = true
                            } else {
                                onNavigateBack()
                            }
                        },
                        modifier = Modifier.testTag("space_saver_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back"
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Space Saver",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Local compression • Lockbox excluded",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (uiState.filteredCandidates.isNotEmpty() && !uiState.progress.isRunning) {
                    val allVisibleSelected = uiState.filteredCandidates.all { it.id in uiState.selectedIds }
                    TextButton(
                        onClick = { viewModel.toggleSelectAllVisible() },
                        modifier = Modifier.testTag("space_saver_select_all_button")
                    ) {
                        Text(if (allVisibleSelected) "Clear" else "Select All")
                    }
                }
            }

            if (uiState.isScanning && uiState.allCandidates.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(36.dp),
                            strokeWidth = 3.dp
                        )
                        Text(
                            text = "Scanning library for large photos & videos…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else if (uiState.allCandidates.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding(),
                    contentAlignment = Alignment.Center
                ) {
                    SpaceSaverEmptyState(
                        sessionCompressedCount = uiState.sessionCompressedCount,
                        sessionSavedBytes = uiState.sessionSavedBytes,
                        onRescan = { viewModel.rescanCandidates() },
                        onDone = onNavigateBack
                    )
                }
            } else {
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    val columns = if (maxWidth >= 680.dp) 2 else 1

                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 4.dp,
                            bottom = 20.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .widthIn(max = 880.dp)
                            .fillMaxSize()
                            .testTag("space_saver_candidates_list")
                    ) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            SpaceSaverHeroSummaryCard(
                                totalEstimatedSavingsBytes = uiState.totalEstimatedSavingsBytes,
                                totalItemCount = uiState.allCandidates.size,
                                photoCount = uiState.photoCandidateCount,
                                videoCount = uiState.videoCandidateCount,
                                sessionSavedBytes = uiState.sessionSavedBytes,
                                sessionCompressedCount = uiState.sessionCompressedCount,
                                isScanning = uiState.isScanning
                            )
                        }

                        item(span = { GridItemSpan(maxLineSpan) }) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp)
                            ) {
                                SpaceSaverFilter.entries.forEach { filter ->
                                    val count = when (filter) {
                                        SpaceSaverFilter.ALL -> uiState.allCandidates.size
                                        SpaceSaverFilter.PHOTOS -> uiState.photoCandidateCount
                                        SpaceSaverFilter.VIDEOS -> uiState.videoCandidateCount
                                    }
                                    val selected = uiState.selectedFilter == filter
                                    FilterChip(
                                        selected = selected,
                                        onClick = { viewModel.setFilter(filter) },
                                        label = {
                                            Text("${filter.label} ($count)")
                                        },
                                        leadingIcon = {
                                            val icon = when (filter) {
                                                SpaceSaverFilter.ALL -> Icons.Rounded.AutoAwesome
                                                SpaceSaverFilter.PHOTOS -> Icons.Rounded.Photo
                                                SpaceSaverFilter.VIDEOS -> Icons.Rounded.Videocam
                                            }
                                            Icon(
                                                imageVector = icon,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer
                                        ),
                                        border = null,
                                        modifier = Modifier.testTag("space_saver_filter_${filter.name.lowercase()}")
                                    )
                                }
                            }
                        }

                        if (uiState.filteredCandidates.isEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp)
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            text = "No ${uiState.selectedFilter.label.lowercase()} need optimization",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            textAlign = TextAlign.Center
                                        )
                                        TextButton(onClick = { viewModel.setFilter(SpaceSaverFilter.ALL) }) {
                                            Text("Show All Items")
                                        }
                                    }
                                }
                            }
                        } else {
                            items(
                                items = uiState.filteredCandidates,
                                key = { it.id }
                            ) { candidate ->
                                val isSelected = candidate.id in uiState.selectedIds
                                SpaceSaverCandidateRow(
                                    candidate = candidate,
                                    selected = isSelected,
                                    interactionEnabled = !uiState.progress.isRunning,
                                    onToggle = { viewModel.toggleCandidateSelection(candidate.id) }
                                )
                            }
                        }
                    }
                }

                // Bottom Action / Live Progress Bar
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Column(
                            modifier = Modifier
                                .widthIn(max = 880.dp)
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (uiState.progress.isRunning) {
                                val batch = uiState.progress
                                val total = batch.totalCount.coerceAtLeast(1)
                                val completedFraction = ((batch.currentIndex - 1).coerceAtLeast(0) +
                                    (batch.currentItemPercent.coerceIn(0, 100) / 100f)) / total.toFloat()

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = "Compressing ${batch.currentIndex} / ${batch.totalCount} • Saved ${DateFormatters.formatStorageMb(batch.savedBytesSoFar)}",
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.testTag("space_saver_progress_text")
                                        )
                                        Text(
                                            text = batch.currentItemName,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = { viewModel.cancelCompression() },
                                        shape = RoundedCornerShape(999.dp),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("space_saver_cancel_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Cancel")
                                    }
                                }

                                LinearProgressIndicator(
                                    progress = { completedFraction.coerceIn(0.02f, 1f) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(999.dp)),
                                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                                )
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (uiState.selectedCount > 0) {
                                            "${uiState.selectedCount} item${if (uiState.selectedCount == 1) "" else "s"} selected"
                                        } else {
                                            "No items selected"
                                        },
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (uiState.selectedCount > 0) {
                                        Text(
                                            text = "Est. saving ~${DateFormatters.formatStorageMb(uiState.selectedEstimatedSavingsBytes)}",
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                            color = SafeExpiryColor
                                        )
                                    }
                                }

                                Button(
                                    onClick = { onTapCompressSelected() },
                                    enabled = uiState.selectedCount > 0,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .testTag("space_saver_compress_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Compress,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (uiState.selectedCount > 0) {
                                            "Compress Selected (~${DateFormatters.formatStorageMb(uiState.selectedEstimatedSavingsBytes)})"
                                        } else {
                                            "Compress Selected"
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
                .padding(bottom = if (uiState.allCandidates.isNotEmpty()) 104.dp else 16.dp)
        )
    }

    if (showCancelConfirmOnExit) {
        AlertDialog(
            onDismissRequest = { showCancelConfirmOnExit = false },
            title = { Text("Stop Compression?") },
            text = {
                Text(
                    "Any items already compressed will stay saved. The current file's temporary copy will be discarded safely without modifying the original."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showCancelConfirmOnExit = false
                        viewModel.cancelCompression()
                        onNavigateBack()
                    }
                ) {
                    Text("Stop & Exit")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCancelConfirmOnExit = false }) {
                    Text("Keep Compressing")
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpaceSaverHeroSummaryCard(
    totalEstimatedSavingsBytes: Long,
    totalItemCount: Int,
    photoCount: Int,
    videoCount: Int,
    sessionSavedBytes: Long,
    sessionCompressedCount: Int,
    isScanning: Boolean
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("space_saver_summary_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Compress,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Save ~${DateFormatters.formatStorageMb(totalEstimatedSavingsBytes)} across $totalItemCount ${if (totalItemCount == 1) "item" else "items"}",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "$photoCount photo${if (photoCount == 1) "" else "s"} (> 1.5 MB) • $videoCount video${if (videoCount == 1) "" else "s"} (> 25 MB)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (isScanning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SpaceSaverFeatureBadge(
                    icon = Icons.Rounded.Photo,
                    label = "WebP 85% + EXIF"
                )
                SpaceSaverFeatureBadge(
                    icon = Icons.Rounded.Videocam,
                    label = "H.265 / H.264"
                )
                SpaceSaverFeatureBadge(
                    icon = Icons.Rounded.Shield,
                    label = "Verified temp write"
                )
            }

            AnimatedVisibility(visible = sessionSavedBytes > 0L) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SafeExpiryColor.copy(alpha = 0.18f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = SafeExpiryColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Saved ${DateFormatters.formatStorageMb(sessionSavedBytes)} across $sessionCompressedCount item${if (sessionCompressedCount == 1) "" else "s"} this session",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SpaceSaverFeatureBadge(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SpaceSaverCandidateRow(
    candidate: SpaceSaverCandidate,
    selected: Boolean,
    interactionEnabled: Boolean,
    onToggle: () -> Unit
) {
    val context = LocalContext.current
    val entity = candidate.entity
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(enabled = interactionEnabled, onClick = onToggle)
            .testTag("space_saver_item_${candidate.id}"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.surfaceContainerHigh
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
            ) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(entity.previewUri)
                        .crossfade(true)
                        .build(),
                    contentDescription = entity.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )

                if (candidate.isVideo) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.6f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Video",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    val durationMs = entity.durationMillis
                    if (durationMs != null && durationMs > 0L) {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = Color.Black.copy(alpha = 0.72f),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(4.dp)
                        ) {
                            Text(
                                text = DateFormatters.formatDuration(durationMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = entity.displayName,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (candidate.isVideo) {
                            MaterialTheme.colorScheme.tertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        }
                    ) {
                        Text(
                            text = candidate.formatLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (candidate.isVideo) {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }

                    val metaParts = buildList {
                        if (entity.width > 0 && entity.height > 0) {
                            add("${entity.width}×${entity.height}")
                        }
                        if (entity.capturedAtMillis > 0L) {
                            add(DateFormatters.formatShortDate(entity.capturedAtMillis))
                        }
                    }
                    if (metaParts.isNotEmpty()) {
                        Text(
                            text = metaParts.joinToString(" • "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${DateFormatters.formatStorageMb(candidate.originalSizeBytes)} → ~${DateFormatters.formatStorageMb(candidate.estimatedCompressedBytes)}",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = SafeExpiryColor.copy(alpha = 0.20f)
                    ) {
                        Text(
                            text = "-${candidate.estimatedSavingsPercent}%",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = SafeExpiryColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Checkbox(
                checked = selected,
                onCheckedChange = if (interactionEnabled) {
                    { onToggle() }
                } else {
                    null
                },
                modifier = Modifier.size(48.dp)
            )
        }
    }
}

@Composable
private fun SpaceSaverEmptyState(
    sessionCompressedCount: Int,
    sessionSavedBytes: Long,
    onRescan: () -> Unit,
    onDone: () -> Unit
) {
    Column(
        modifier = Modifier
            .widthIn(max = 420.dp)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = SafeExpiryColor.copy(alpha = 0.16f),
            modifier = Modifier.size(72.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = SafeExpiryColor,
                    modifier = Modifier.size(36.dp)
                )
            }
        }

        val hasSessionSavings = sessionSavedBytes > 0L
        Text(
            text = if (hasSessionSavings) "Space Saved!" else "Your Library Is Optimized",
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )

        Text(
            text = if (hasSessionSavings) {
                "Freed ${DateFormatters.formatStorageMb(sessionSavedBytes)} locally across $sessionCompressedCount item${if (sessionCompressedCount == 1) "" else "s"} while keeping original resolutions and metadata intact."
            } else {
                "No non-Lockbox photos over 1.5 MB or videos over 25 MB need optimization right now."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Button(
            onClick = onDone,
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("space_saver_done_button")
        ) {
            Text("Done")
        }

        TextButton(
            onClick = onRescan,
            modifier = Modifier.testTag("space_saver_rescan_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text("Scan Again")
        }
    }
}
