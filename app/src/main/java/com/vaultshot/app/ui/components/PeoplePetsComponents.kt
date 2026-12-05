package com.vaultshot.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Merge
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.vaultshot.app.R
import com.vaultshot.app.data.local.PersonClusterEntity
import com.vaultshot.app.data.local.PersonClusterWithCover
import com.vaultshot.app.domain.worker.PeopleClusterProgress
import com.vaultshot.app.ui.util.FaceBoxCropTransformation

private enum class PeopleSheetFilter {
    ALL,
    PEOPLE,
    PETS,
    HIDDEN
}

/**
 * Circular cropped thumbnail for a detected person or pet cluster, using [FaceBoxCropTransformation]
 * so the face or pet stays centered and framed cleanly.
 */
@Composable
fun PersonClusterAvatar(
    clusterWithCover: PersonClusterWithCover,
    size: Dp = 64.dp,
    showPetBadge: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val cluster = clusterWithCover.cluster
    val coverUri = clusterWithCover.effectiveCoverUri
    val ringColor = when {
        cluster.isHidden -> MaterialTheme.colorScheme.outlineVariant
        clusterWithCover.hasAssignedName -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
    }

    val imageRequest = remember(coverUri, cluster.coverFaceBox, size) {
        if (coverUri.isNullOrBlank()) {
            null
        } else {
            ImageRequest.Builder(context)
                .data(coverUri)
                .transformations(
                    FaceBoxCropTransformation(
                        faceBoxRaw = cluster.coverFaceBox,
                        paddingFraction = if (cluster.isPet) 0.18f else 0.30f
                    )
                )
                .size(256)
                .crossfade(true)
                .build()
        }
    }

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .border(
                    width = if (clusterWithCover.hasAssignedName) 2.dp else 1.2.dp,
                    color = ringColor,
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (cluster.isPet) Icons.Rounded.Pets else Icons.Rounded.Person,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier.size(size * 0.44f)
            )
            if (imageRequest != null) {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = clusterWithCover.displayName
                        ?: stringResource(
                            if (cluster.isPet) R.string.people_unnamed_pet else R.string.people_unnamed_person
                        ),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                )
            }
        }

        if (cluster.isHidden) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(22.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.VisibilityOff,
                        contentDescription = stringResource(R.string.people_hidden_badge_desc),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        } else if (showPetBadge && cluster.isPet) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.tertiaryContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.surface),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(22.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Pets,
                        contentDescription = stringResource(R.string.people_pet_badge_desc),
                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }
    }
}

/**
 * Compact horizontal circular avatar strip displayed right under the filter chips in the Vault
 * tab, showing the top named/largest detected People & Pets with a "See all" button.
 */
@Composable
fun PeoplePetsHorizontalStrip(
    clusters: List<PersonClusterWithCover>,
    clusterProgress: PeopleClusterProgress,
    horizontalEdgeInset: Dp,
    onClusterClick: (Long) -> Unit,
    onSeeAllClick: () -> Unit,
    onRenameCluster: (Long, String?) -> Unit = { _, _ -> },
    onMergeClusters: (Long, Long, String) -> Unit = { _, _, _ -> },
    onToggleClusterHidden: (Long, Boolean) -> Unit = { _, _ -> },
    onDeleteCluster: (Long) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val topClusters = remember(clusters) {
        clusters.filter { it.isSubstantialGroup }.take(12)
    }
    if (topClusters.isEmpty()) return

    var renamingCluster by remember { mutableStateOf<PersonClusterWithCover?>(null) }
    var mergingCluster by remember { mutableStateOf<PersonClusterWithCover?>(null) }
    var deletingCluster by remember { mutableStateOf<PersonClusterWithCover?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 6.dp)
            .testTag("people_pets_horizontal_strip")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalEdgeInset),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Face,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = stringResource(R.string.people_pets_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (clusterProgress.isRunning) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            CircularProgressIndicator(
                                strokeWidth = 1.8.dp,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = when {
                                    clusterProgress.totalCount > 0 ->
                                        "${clusterProgress.scannedCount}/${clusterProgress.totalCount}"
                                    clusterProgress.statusMessage.isNotBlank() ->
                                        clusterProgress.statusMessage
                                    else -> "Loading model..."
                                },
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }

            TextButton(
                onClick = onSeeAllClick,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("people_pets_see_all_button")
            ) {
                Text(
                    text = stringResource(R.string.people_see_all),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                )
            }
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = horizontalEdgeInset),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("people_pets_avatar_row")
        ) {
            items(
                items = topClusters,
                key = { "cluster_strip_${it.cluster.id}" }
            ) { item ->
                PersonAvatarTile(
                    item = item,
                    avatarSize = 58.dp,
                    showCountSubtext = false,
                    onClick = { onClusterClick(item.cluster.id) },
                    onRenameClick = { renamingCluster = item },
                    onMergeClick = { mergingCluster = item },
                    onToggleHiddenClick = {
                        onToggleClusterHidden(item.cluster.id, !item.cluster.isHidden)
                    },
                    onDeleteClick = { deletingCluster = item }
                )
            }
        }
    }

    PersonClusterQuickManageDialogs(
        allClusters = clusters,
        renamingCluster = renamingCluster,
        mergingCluster = mergingCluster,
        deletingCluster = deletingCluster,
        onConfirmRename = { id, newName ->
            renamingCluster = null
            onRenameCluster(id, newName)
        },
        onConfirmMerge = { targetId, sourceId, sourceLabel ->
            mergingCluster = null
            onMergeClusters(targetId, sourceId, sourceLabel)
        },
        onConfirmDelete = { id ->
            deletingCluster = null
            onDeleteCluster(id)
        },
        onDismissRename = { renamingCluster = null },
        onDismissMerge = { mergingCluster = null },
        onDismissDelete = { deletingCluster = null }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PersonAvatarTile(
    item: PersonClusterWithCover,
    avatarSize: Dp,
    showCountSubtext: Boolean,
    onClick: () -> Unit,
    onRenameClick: () -> Unit = {},
    onMergeClick: () -> Unit = {},
    onToggleHiddenClick: () -> Unit = {},
    onDeleteClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val assignedName = item.displayName
    var showContextMenu by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .width(avatarSize + 14.dp)
                .clip(RoundedCornerShape(14.dp))
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = { showContextMenu = true }
                )
                .padding(vertical = 4.dp, horizontal = 2.dp)
                .testTag("person_cluster_avatar_${item.cluster.id}")
        ) {
            PersonClusterAvatar(
                clusterWithCover = item,
                size = avatarSize
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = assignedName ?: stringResource(R.string.people_add_name),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (assignedName != null) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (assignedName != null) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.primary
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            if (showCountSubtext) {
                val count = item.cluster.photoCount
                Text(
                    text = if (count == 1) "1 photo" else "$count photos",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    textAlign = TextAlign.Center
                )
            }
        }

        DropdownMenu(
            expanded = showContextMenu,
            onDismissRequest = { showContextMenu = false }
        ) {
            DropdownMenuItem(
                text = { Text("Rename") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = null
                    )
                },
                onClick = {
                    showContextMenu = false
                    onRenameClick()
                },
                modifier = Modifier.testTag("person_menu_rename_${item.cluster.id}")
            )
            DropdownMenuItem(
                text = { Text("Merge with another group") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Merge,
                        contentDescription = null
                    )
                },
                onClick = {
                    showContextMenu = false
                    onMergeClick()
                },
                modifier = Modifier.testTag("person_menu_merge_${item.cluster.id}")
            )
            DropdownMenuItem(
                text = { Text(if (item.cluster.isHidden) "Unhide group" else "Hide group") },
                leadingIcon = {
                    Icon(
                        imageVector = if (item.cluster.isHidden) {
                            Icons.Rounded.Visibility
                        } else {
                            Icons.Rounded.VisibilityOff
                        },
                        contentDescription = null
                    )
                },
                onClick = {
                    showContextMenu = false
                    onToggleHiddenClick()
                },
                modifier = Modifier.testTag("person_menu_hide_${item.cluster.id}")
            )
            DropdownMenuItem(
                text = {
                    Text(
                        text = "Delete group",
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
                    showContextMenu = false
                    onDeleteClick()
                },
                modifier = Modifier.testTag("person_menu_delete_${item.cluster.id}")
            )
        }
    }
}

/**
 * Dedicated Material 3 bottom sheet accessible from the top "People & Pets" filter chip (and
 * "See all" in the avatar strip), showing all detected people and pets in a circular avatar grid.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeoplePetsBottomSheet(
    allClusters: List<PersonClusterWithCover>,
    clusterProgress: PeopleClusterProgress,
    unscannedCount: Int,
    onClusterClick: (Long) -> Unit,
    onTriggerScan: () -> Unit,
    onStopScan: () -> Unit,
    onResetAndRescan: () -> Unit = {},
    onRenameCluster: (Long, String?) -> Unit = { _, _ -> },
    onMergeClusters: (Long, Long, String) -> Unit = { _, _, _ -> },
    onToggleClusterHidden: (Long, Boolean) -> Unit = { _, _ -> },
    onDeleteCluster: (Long) -> Unit = {},
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activeFilter by rememberSaveable { mutableStateOf(PeopleSheetFilter.ALL) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showResetConfirmDialog by rememberSaveable { mutableStateOf(false) }
    var renamingCluster by remember { mutableStateOf<PersonClusterWithCover?>(null) }
    var mergingCluster by remember { mutableStateOf<PersonClusterWithCover?>(null) }
    var deletingCluster by remember { mutableStateOf<PersonClusterWithCover?>(null) }

    val visibleClusters = remember(allClusters) {
        allClusters.filter { !it.cluster.isHidden && it.isSubstantialGroup }
    }
    val hiddenClusters = remember(allClusters) {
        allClusters.filter { it.cluster.isHidden && it.isSubstantialGroup }
    }
    val peopleCount = remember(visibleClusters) {
        visibleClusters.count { it.cluster.type == PersonClusterEntity.TYPE_PERSON }
    }
    val petsCount = remember(visibleClusters) {
        visibleClusters.count { it.cluster.type == PersonClusterEntity.TYPE_PET }
    }

    val displayedClusters = remember(activeFilter, visibleClusters, hiddenClusters) {
        when (activeFilter) {
            PeopleSheetFilter.ALL -> visibleClusters
            PeopleSheetFilter.PEOPLE -> visibleClusters.filter { it.cluster.type == PersonClusterEntity.TYPE_PERSON }
            PeopleSheetFilter.PETS -> visibleClusters.filter { it.cluster.type == PersonClusterEntity.TYPE_PET }
            PeopleSheetFilter.HIDDEN -> hiddenClusters
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.testTag("people_pets_bottom_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
        ) {
            // Sheet Header with Scan Now / Stop action & Overflow Menu (Reset & Re-scan)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.people_pets_title),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val subtitle = when {
                        clusterProgress.isRunning && clusterProgress.statusMessage.isNotBlank() ->
                            clusterProgress.statusMessage
                        clusterProgress.isRunning && clusterProgress.totalCount > 0 ->
                            "Scanning ${clusterProgress.scannedCount} / ${clusterProgress.totalCount}..."
                        clusterProgress.isRunning ->
                            "Loading model..."
                        !clusterProgress.errorMessage.isNullOrBlank() ->
                            stringResource(R.string.people_scan_error_title)
                        visibleClusters.isEmpty() ->
                            stringResource(R.string.people_on_device_subtitle)
                        else ->
                            "${visibleClusters.size} group${if (visibleClusters.size == 1) "" else "s"} • Tap an avatar to view or name"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (!clusterProgress.errorMessage.isNullOrBlank() && !clusterProgress.isRunning) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("people_sheet_status_subtitle")
                    )
                }

                Spacer(Modifier.width(8.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (clusterProgress.isRunning) {
                        FilledTonalButton(
                            onClick = onStopScan,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("people_sheet_stop_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.people_stop_scan_action),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    } else {
                        FilledTonalButton(
                            onClick = onTriggerScan,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("people_sheet_scan_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.people_scan_now_action),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }

                    Box {
                        IconButton(
                            onClick = { showOverflowMenu = true },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("people_sheet_overflow_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = stringResource(R.string.people_action_more_options),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(stringResource(R.string.people_reset_rescan_action))
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.RestartAlt,
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    showResetConfirmDialog = true
                                },
                                modifier = Modifier.testTag("people_sheet_reset_rescan_menu_item")
                            )
                        }
                    }
                }
            }

            // Live scan progress bar (appears immediately while scanning; avatars still render below)
            if (clusterProgress.isRunning) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp)
                        .testTag("people_sheet_live_progress"),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (clusterProgress.totalCount > 0) {
                        val fraction = (clusterProgress.scannedCount.toFloat() / clusterProgress.totalCount.toFloat())
                            .coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp))
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp))
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val liveStatusText = when {
                            clusterProgress.statusMessage.isNotBlank() -> clusterProgress.statusMessage
                            clusterProgress.totalCount > 0 ->
                                "Scanning ${clusterProgress.scannedCount} / ${clusterProgress.totalCount}..."
                            else -> "Loading model..."
                        }
                        Text(
                            text = liveStatusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("people_sheet_live_status")
                        )
                        if (visibleClusters.isNotEmpty()) {
                            Text(
                                text = "${visibleClusters.size} found",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            } else if (!clusterProgress.errorMessage.isNullOrBlank()) {
                // Stop progress bar immediately and display exact error class + message in red
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.error,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp)
                        .testTag("people_sheet_error_card")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(20.dp)
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.people_scan_error_title),
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = clusterProgress.errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.testTag("people_sheet_error_message")
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Filter Pills inside sheet
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                item(key = "sheet_filter_all") {
                    FilterChip(
                        selected = activeFilter == PeopleSheetFilter.ALL,
                        onClick = { activeFilter = PeopleSheetFilter.ALL },
                        label = { Text("All (${visibleClusters.size})") },
                        shape = RoundedCornerShape(999.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier.testTag("people_sheet_filter_all")
                    )
                }
                item(key = "sheet_filter_people") {
                    FilterChip(
                        selected = activeFilter == PeopleSheetFilter.PEOPLE,
                        onClick = { activeFilter = PeopleSheetFilter.PEOPLE },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text("People ($peopleCount)") },
                        shape = RoundedCornerShape(999.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier.testTag("people_sheet_filter_people")
                    )
                }
                item(key = "sheet_filter_pets") {
                    FilterChip(
                        selected = activeFilter == PeopleSheetFilter.PETS,
                        onClick = { activeFilter = PeopleSheetFilter.PETS },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Pets,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text("Pets ($petsCount)") },
                        shape = RoundedCornerShape(999.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onTertiaryContainer
                        ),
                        modifier = Modifier.testTag("people_sheet_filter_pets")
                    )
                }
                if (hiddenClusters.isNotEmpty()) {
                    item(key = "sheet_filter_hidden") {
                        FilterChip(
                            selected = activeFilter == PeopleSheetFilter.HIDDEN,
                            onClick = { activeFilter = PeopleSheetFilter.HIDDEN },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.VisibilityOff,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text("Hidden (${hiddenClusters.size})") },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.testTag("people_sheet_filter_hidden")
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            if (displayedClusters.isEmpty()) {
                PeoplePetsEmptyState(
                    filter = activeFilter,
                    isScanning = clusterProgress.isRunning,
                    hasUnscannedPhotos = unscannedCount > 0,
                    onTriggerScan = onTriggerScan
                )
            } else {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 160.dp, max = 420.dp)
                ) {
                    val columns = when {
                        maxWidth >= 600.dp -> 6
                        maxWidth >= 420.dp -> 4
                        else -> 3
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("people_pets_sheet_grid")
                    ) {
                        items(
                            items = displayedClusters,
                            key = { "sheet_cluster_${it.cluster.id}" }
                        ) { item ->
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                PersonAvatarTile(
                                    item = item,
                                    avatarSize = 72.dp,
                                    showCountSubtext = true,
                                    onClick = { onClusterClick(item.cluster.id) },
                                    onRenameClick = { renamingCluster = item },
                                    onMergeClick = { mergingCluster = item },
                                    onToggleHiddenClick = {
                                        onToggleClusterHidden(item.cluster.id, !item.cluster.isHidden)
                                    },
                                    onDeleteClick = { deletingCluster = item }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    PersonClusterQuickManageDialogs(
        allClusters = allClusters,
        renamingCluster = renamingCluster,
        mergingCluster = mergingCluster,
        deletingCluster = deletingCluster,
        onConfirmRename = { id, newName ->
            renamingCluster = null
            onRenameCluster(id, newName)
        },
        onConfirmMerge = { targetId, sourceId, sourceLabel ->
            mergingCluster = null
            onMergeClusters(targetId, sourceId, sourceLabel)
        },
        onConfirmDelete = { id ->
            deletingCluster = null
            onDeleteCluster(id)
        },
        onDismissRename = { renamingCluster = null },
        onDismissMerge = { mergingCluster = null },
        onDismissDelete = { deletingCluster = null }
    )

    if (showResetConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showResetConfirmDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.RestartAlt,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = {
                Text(stringResource(R.string.people_reset_rescan_dialog_title))
            },
            text = {
                Text(stringResource(R.string.people_reset_rescan_dialog_body))
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        showResetConfirmDialog = false
                        onResetAndRescan()
                    },
                    modifier = Modifier.testTag("confirm_reset_rescan_people_button")
                ) {
                    Text(stringResource(R.string.people_reset_rescan_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirmDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun PersonClusterQuickManageDialogs(
    allClusters: List<PersonClusterWithCover>,
    renamingCluster: PersonClusterWithCover?,
    mergingCluster: PersonClusterWithCover?,
    deletingCluster: PersonClusterWithCover?,
    onConfirmRename: (Long, String?) -> Unit,
    onConfirmMerge: (Long, Long, String) -> Unit,
    onConfirmDelete: (Long) -> Unit,
    onDismissRename: () -> Unit,
    onDismissMerge: () -> Unit,
    onDismissDelete: () -> Unit
) {
    renamingCluster?.let { target ->
        var nameDraft by remember(target.cluster.id) {
            mutableStateOf(target.cluster.name?.trim().orEmpty())
        }
        AlertDialog(
            onDismissRequest = onDismissRename,
            title = {
                Text(if (target.cluster.isPet) "Name Pet" else "Name Person")
            },
            text = {
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = { nameDraft = it },
                    label = { Text("Name") },
                    placeholder = { Text(if (target.cluster.isPet) "e.g., Milo" else "e.g., Alex") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("person_quick_rename_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = { onConfirmRename(target.cluster.id, nameDraft.trim().ifBlank { null }) },
                    modifier = Modifier.testTag("person_quick_rename_confirm_button")
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissRename) {
                    Text("Cancel")
                }
            }
        )
    }

    mergingCluster?.let { target ->
        val candidates = remember(allClusters, target.cluster.id) {
            allClusters.filter {
                it.cluster.id != target.cluster.id && !it.cluster.isHidden && it.isSubstantialGroup
            }
        }
        val targetLabel = target.displayName
            ?: if (target.cluster.isPet) "Unnamed pet" else "Unnamed person"
        AlertDialog(
            onDismissRequest = onDismissMerge,
            title = { Text("Merge with $targetLabel") },
            text = {
                if (candidates.isEmpty()) {
                    Text("No other People & Pets groups available to merge.")
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(candidates, key = { it.cluster.id }) { candidate ->
                            val candidateLabel = candidate.displayName
                                ?: if (candidate.cluster.isPet) "Unnamed pet" else "Unnamed person"
                            Surface(
                                onClick = {
                                    onConfirmMerge(target.cluster.id, candidate.cluster.id, candidateLabel)
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("person_quick_merge_candidate_${candidate.cluster.id}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    PersonClusterAvatar(
                                        clusterWithCover = candidate,
                                        size = 44.dp
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = candidateLabel,
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${candidate.cluster.photoCount} photo${if (candidate.cluster.photoCount == 1) "" else "s"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Rounded.Merge,
                                        contentDescription = "Merge",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissMerge) {
                    Text("Close")
                }
            }
        )
    }

    deletingCluster?.let { target ->
        val targetLabel = target.displayName
            ?: if (target.cluster.isPet) "Unnamed pet" else "Unnamed person"
        AlertDialog(
            onDismissRequest = onDismissDelete,
            title = { Text("Delete \"$targetLabel\" Group?") },
            text = {
                Text("This removes the face/pet grouping only. Your photos will remain untouched in VaultShot.")
            },
            confirmButton = {
                Button(
                    onClick = { onConfirmDelete(target.cluster.id) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("person_quick_delete_confirm_button")
                ) {
                    Text("Delete Group")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissDelete) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun PeoplePetsEmptyState(
    filter: PeopleSheetFilter,
    isScanning: Boolean,
    hasUnscannedPhotos: Boolean,
    onTriggerScan: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
            modifier = Modifier.size(64.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = when (filter) {
                        PeopleSheetFilter.PETS -> Icons.Rounded.Pets
                        PeopleSheetFilter.HIDDEN -> Icons.Rounded.VisibilityOff
                        else -> Icons.Rounded.People
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(30.dp)
                )
            }
        }
        val title = when {
            isScanning -> stringResource(R.string.people_scanning_title)
            filter == PeopleSheetFilter.PETS -> stringResource(R.string.people_empty_pets_title)
            filter == PeopleSheetFilter.HIDDEN -> stringResource(R.string.people_empty_hidden_title)
            else -> stringResource(R.string.people_empty_title)
        }
        val subtitle = when {
            isScanning -> stringResource(R.string.people_scanning_subtitle)
            filter == PeopleSheetFilter.PETS -> stringResource(R.string.people_empty_pets_subtitle)
            filter == PeopleSheetFilter.HIDDEN -> stringResource(R.string.people_empty_hidden_subtitle)
            else -> stringResource(R.string.people_empty_subtitle)
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (!isScanning && filter != PeopleSheetFilter.HIDDEN) {
            Spacer(Modifier.height(4.dp))
            FilledTonalButton(
                onClick = onTriggerScan,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("people_empty_scan_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Face,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.people_scan_photos_now))
            }
        }
    }
}

/**
 * Horizontal row of removable Material 3 [InputChip]s displayed directly beneath the search bar
 * whenever the active search query matches one or more named People or Pets.
 */
@Composable
fun MatchedPeopleSearchChipsRow(
    matchedPeople: List<PersonClusterWithCover>,
    onRemoveCluster: (Long) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp)
) {
    if (matchedPeople.isEmpty()) return

    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .testTag("search_matched_people_chips"),
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items(matchedPeople, key = { it.cluster.id }) { person ->
            val isPet = person.cluster.isPet
            val label = person.displayName
                ?: person.cluster.name?.trim()?.takeIf { it.isNotEmpty() }
                ?: stringResource(if (isPet) R.string.people_unnamed_pet else R.string.people_unnamed_person)
            val containerColor = if (isPet) {
                MaterialTheme.colorScheme.tertiaryContainer
            } else {
                MaterialTheme.colorScheme.primaryContainer
            }
            val contentColor = if (isPet) {
                MaterialTheme.colorScheme.onTertiaryContainer
            } else {
                MaterialTheme.colorScheme.onPrimaryContainer
            }
            InputChip(
                selected = true,
                onClick = { onRemoveCluster(person.cluster.id) },
                label = {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                avatar = {
                    PersonClusterAvatar(
                        clusterWithCover = person,
                        size = 24.dp,
                        showPetBadge = false
                    )
                },
                trailingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(
                            R.string.people_search_remove_chip_desc,
                            label
                        ),
                        modifier = Modifier.size(16.dp)
                    )
                },
                shape = CircleShape,
                colors = InputChipDefaults.inputChipColors(
                    selectedContainerColor = containerColor,
                    selectedLabelColor = contentColor,
                    selectedTrailingIconColor = contentColor
                ),
                border = null,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("matched_search_person_chip_${person.cluster.id}")
            )
        }

        if (matchedPeople.size >= 2) {
            item(key = "people_search_together_indicator") {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.testTag("search_people_together_badge")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.People,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = stringResource(R.string.people_search_together_badge),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Quick-tap row of named People & Pets shown inside the expanded search bar so users can
 * combine 1 or more names with a single tap.
 */
@Composable
fun SearchPeopleSuggestionsRow(
    namedClusters: List<PersonClusterWithCover>,
    alreadyMatchedIds: Set<Long>,
    onSelectPersonName: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val suggestions = remember(namedClusters, alreadyMatchedIds) {
        namedClusters
            .filter { it.hasAssignedName && it.cluster.id !in alreadyMatchedIds }
            .take(12)
    }
    if (suggestions.isEmpty()) return

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = stringResource(R.string.people_search_suggestions_label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.testTag("search_people_suggestions_row")
        ) {
            items(suggestions, key = { it.cluster.id }) { person ->
                val name = person.cluster.name?.trim().orEmpty()
                if (name.isNotEmpty()) {
                    AssistChip(
                        onClick = { onSelectPersonName(name) },
                        label = {
                            Text(
                                text = name,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            PersonClusterAvatar(
                                clusterWithCover = person,
                                size = 24.dp,
                                showPetBadge = false
                            )
                        },
                        shape = CircleShape,
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("search_person_suggestion_${person.cluster.id}")
                    )
                }
            }
        }
    }
}
