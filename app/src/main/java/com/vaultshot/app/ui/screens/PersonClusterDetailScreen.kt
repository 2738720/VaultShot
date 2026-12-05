package com.vaultshot.app.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Merge
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.vaultshot.app.R
import com.vaultshot.app.data.local.PersonClusterWithCover
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.ui.components.AddPhotosToClusterBottomSheet
import com.vaultshot.app.ui.components.PersonClusterAvatar
import com.vaultshot.app.ui.viewmodel.PersonClusterDetailViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonClusterDetailScreen(
    viewModel: PersonClusterDetailViewModel,
    onNavigateBack: () -> Unit,
    onPhotoClick: (Long) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var showRenameDialog by rememberSaveable { mutableStateOf(false) }
    var showMergeSheet by rememberSaveable { mutableStateOf(false) }
    var showHideDialog by rememberSaveable { mutableStateOf(false) }
    var showDeleteDialog by rememberSaveable { mutableStateOf(false) }
    var showAddPhotosSheet by rememberSaveable { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var pendingMergeCandidate by remember { mutableStateOf<PersonClusterWithCover?>(null) }
    var selectedPhotoIds by remember { mutableStateOf(emptySet<Long>()) }

    val isSelectionMode = selectedPhotoIds.isNotEmpty()

    // Prune any selected photo IDs that were removed from this cluster
    LaunchedEffect(uiState.photos) {
        if (selectedPhotoIds.isNotEmpty()) {
            val validIds = uiState.photos.mapTo(HashSet(uiState.photos.size)) { it.id }
            val pruned = selectedPhotoIds.intersect(validIds)
            if (pruned.size != selectedPhotoIds.size) {
                selectedPhotoIds = pruned
            }
        }
    }

    BackHandler(enabled = isSelectionMode) {
        selectedPhotoIds = emptySet()
    }

    LaunchedEffect(uiState.shouldNavigateBack) {
        if (uiState.shouldNavigateBack) {
            onNavigateBack()
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearSnackbar()
    }

    val clusterWithCover = uiState.cluster
    val cluster = clusterWithCover?.cluster
    val resolvedTitle = clusterWithCover?.displayName
        ?: stringResource(
            if (cluster?.isPet == true) R.string.people_unnamed_pet else R.string.people_unnamed_person
        )
    val photoCount = uiState.photos.size

    Scaffold(
        topBar = {
            if (isSelectionMode) {
                TopAppBar(
                    title = {
                        Text(
                            text = "${selectedPhotoIds.size} selected",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = { selectedPhotoIds = emptySet() },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("cluster_selection_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear selection"
                            )
                        }
                    },
                    actions = {
                        val allSelected = uiState.photos.isNotEmpty() && selectedPhotoIds.size == uiState.photos.size
                        IconButton(
                            onClick = {
                                selectedPhotoIds = if (allSelected) {
                                    emptySet()
                                } else {
                                    uiState.photos.map { it.id }.toSet()
                                }
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("cluster_selection_toggle_all_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DoneAll,
                                contentDescription = if (allSelected) "Deselect all" else "Select all"
                            )
                        }

                        FilledTonalButton(
                            onClick = {
                                val idsToRemove = selectedPhotoIds.toList()
                                selectedPhotoIds = emptySet()
                                viewModel.removePhotos(idsToRemove)
                            },
                            enabled = !uiState.isBusy,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("cluster_selection_remove_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PersonRemove,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.people_action_remove_from_group),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    )
                )
            } else {
                TopAppBar(
                    title = {
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = cluster != null) { showRenameDialog = true }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                                .testTag("cluster_detail_title_clickable")
                        ) {
                            Text(
                                text = clusterWithCover?.displayName
                                    ?: stringResource(R.string.people_add_name),
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                color = if (clusterWithCover?.hasAssignedName == true) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (photoCount == 1) "1 photo" else "$photoCount photos",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = onNavigateBack,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("cluster_detail_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back"
                            )
                        }
                    },
                    actions = {
                        if (cluster != null) {
                            FilledTonalButton(
                                onClick = { showAddPhotosSheet = true },
                                enabled = !uiState.isBusy,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("cluster_action_add_photos_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AddPhotoAlternate,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = stringResource(R.string.people_action_add_photos),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }

                            Box {
                                IconButton(
                                    onClick = { showOverflowMenu = true },
                                    enabled = !uiState.isBusy,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("cluster_action_overflow_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = stringResource(R.string.people_action_more_options)
                                    )
                                }

                                DropdownMenu(
                                    expanded = showOverflowMenu,
                                    onDismissRequest = { showOverflowMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.people_action_rename)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Rounded.Edit,
                                                contentDescription = null
                                            )
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            showRenameDialog = true
                                        },
                                        modifier = Modifier.testTag("cluster_action_rename_button")
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.people_action_merge)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Rounded.Merge,
                                                contentDescription = null
                                            )
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            showMergeSheet = true
                                        },
                                        modifier = Modifier.testTag("cluster_action_merge_button")
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                stringResource(
                                                    if (cluster.isHidden) {
                                                        R.string.people_action_unhide
                                                    } else {
                                                        R.string.people_action_hide
                                                    }
                                                )
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (cluster.isHidden) {
                                                    Icons.Rounded.Visibility
                                                } else {
                                                    Icons.Rounded.VisibilityOff
                                                },
                                                contentDescription = null
                                            )
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            if (cluster.isHidden) {
                                                viewModel.setHidden(false)
                                            } else {
                                                showHideDialog = true
                                            }
                                        },
                                        modifier = Modifier.testTag("cluster_action_hide_button")
                                    )
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.people_action_delete_group)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Rounded.DeleteOutline,
                                                contentDescription = null
                                            )
                                        },
                                        colors = MenuDefaults.itemColors(
                                            textColor = MaterialTheme.colorScheme.error,
                                            leadingIconColor = MaterialTheme.colorScheme.error
                                        ),
                                        onClick = {
                                            showOverflowMenu = false
                                            showDeleteDialog = true
                                        },
                                        modifier = Modifier.testTag("cluster_action_delete_group_button")
                                    )
                                }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            }
        },
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.navigationBarsPadding()
            )
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val columns = when {
                maxWidth >= 840.dp -> 5
                maxWidth >= 600.dp -> 4
                else -> 3
            }

            if (uiState.photos.isEmpty() && !uiState.isLoading) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    if (clusterWithCover != null) {
                        PersonClusterAvatar(
                            clusterWithCover = clusterWithCover,
                            size = 84.dp
                        )
                        Spacer(Modifier.height(16.dp))
                    }
                    Icon(
                        imageVector = Icons.Rounded.PhotoLibrary,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(32.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.people_cluster_empty_photos),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    if (cluster != null) {
                        Spacer(Modifier.height(16.dp))
                        FilledTonalButton(
                            onClick = { showAddPhotosSheet = true },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("cluster_empty_add_photos_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AddPhotoAlternate,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.people_action_add_photos))
                        }
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = 8.dp,
                        bottom = 24.dp
                    ),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding()
                        .testTag("cluster_detail_photos_grid")
                ) {
                    if (clusterWithCover != null) {
                        item(
                            key = "cluster_hero_header",
                            span = { GridItemSpan(maxLineSpan) }
                        ) {
                            ClusterDetailHeaderCard(
                                clusterWithCover = clusterWithCover,
                                photoCount = photoCount,
                                onRenameClick = { showRenameDialog = true },
                                modifier = Modifier.padding(bottom = 10.dp)
                            )
                        }
                    }

                    items(
                        items = uiState.photos,
                        key = { "cluster_photo_${it.id}" }
                    ) { photo ->
                        val isSelected = photo.id in selectedPhotoIds
                        ClusterPhotoTile(
                            photo = photo,
                            isSelectionMode = isSelectionMode,
                            isSelected = isSelected,
                            onClick = {
                                if (isSelectionMode) {
                                    selectedPhotoIds = if (isSelected) {
                                        selectedPhotoIds - photo.id
                                    } else {
                                        selectedPhotoIds + photo.id
                                    }
                                } else {
                                    onPhotoClick(photo.id)
                                }
                            },
                            onLongClick = {
                                selectedPhotoIds = if (isSelected) {
                                    selectedPhotoIds - photo.id
                                } else {
                                    selectedPhotoIds + photo.id
                                }
                            },
                            onRemoveFromGroup = {
                                viewModel.removePhotos(listOf(photo.id))
                            },
                            onStartMultiSelect = {
                                selectedPhotoIds = selectedPhotoIds + photo.id
                            }
                        )
                    }
                }
            }
        }
    }

    if (showAddPhotosSheet && cluster != null) {
        AddPhotosToClusterBottomSheet(
            clusterLabel = resolvedTitle,
            availablePhotos = uiState.availablePhotosToAdd,
            onConfirmAdd = { selectedIds ->
                showAddPhotosSheet = false
                viewModel.addPhotos(selectedIds)
            },
            onDismiss = { showAddPhotosSheet = false }
        )
    }

    if (showRenameDialog && cluster != null) {
        RenameClusterDialog(
            initialName = cluster.name.orEmpty(),
            isPet = cluster.isPet,
            onSave = { entered ->
                showRenameDialog = false
                viewModel.renameCluster(entered)
            },
            onDismiss = { showRenameDialog = false }
        )
    }

    if (showMergeSheet && cluster != null) {
        MergeClusterBottomSheet(
            candidates = uiState.mergeCandidates,
            onSelectCandidate = { selected ->
                showMergeSheet = false
                pendingMergeCandidate = selected
            },
            onDismiss = { showMergeSheet = false }
        )
    }

    val mergeTarget = pendingMergeCandidate
    if (mergeTarget != null && cluster != null) {
        val candidateLabel = mergeTarget.displayName
            ?: stringResource(
                if (mergeTarget.cluster.isPet) R.string.people_unnamed_pet else R.string.people_unnamed_person
            )
        AlertDialog(
            onDismissRequest = { pendingMergeCandidate = null },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.Merge,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = { Text("Merge groups?") },
            text = {
                Text(
                    "All ${mergeTarget.cluster.photoCount} photo${if (mergeTarget.cluster.photoCount == 1) "" else "s"} from \"$candidateLabel\" will be combined into \"$resolvedTitle\", and the duplicate group will be removed."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingMergeCandidate = null
                        viewModel.mergeWithCluster(
                            sourceClusterId = mergeTarget.cluster.id,
                            sourceDisplayLabel = candidateLabel
                        )
                    },
                    modifier = Modifier.testTag("confirm_merge_cluster_button")
                ) {
                    Text("Merge")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingMergeCandidate = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showHideDialog && cluster != null) {
        AlertDialog(
            onDismissRequest = { showHideDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.VisibilityOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            title = { Text(stringResource(R.string.people_hide_dialog_title)) },
            text = { Text(stringResource(R.string.people_hide_dialog_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showHideDialog = false
                        viewModel.setHidden(true)
                    },
                    modifier = Modifier.testTag("confirm_hide_cluster_button")
                ) {
                    Text(stringResource(R.string.people_action_hide))
                }
            },
            dismissButton = {
                TextButton(onClick = { showHideDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showDeleteDialog && cluster != null) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = { Text(stringResource(R.string.people_delete_dialog_title)) },
            text = { Text(stringResource(R.string.people_delete_dialog_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteDialog = false
                        viewModel.deleteCluster()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_delete_cluster_button")
                ) {
                    Text(stringResource(R.string.people_action_delete_group))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun ClusterDetailHeaderCard(
    clusterWithCover: PersonClusterWithCover,
    photoCount: Int,
    onRenameClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cluster = clusterWithCover.cluster
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("cluster_detail_hero_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            PersonClusterAvatar(
                clusterWithCover = clusterWithCover,
                size = 76.dp
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (cluster.isPet) {
                            MaterialTheme.colorScheme.tertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (cluster.isPet) Icons.Rounded.Pets else Icons.Rounded.Person,
                                contentDescription = null,
                                tint = if (cluster.isPet) {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                },
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = if (cluster.isPet) "Pet" else "Person",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (cluster.isPet) {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                }
                            )
                        }
                    }

                    if (cluster.isHidden) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest
                        ) {
                            Text(
                                text = "Hidden",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                Text(
                    text = clusterWithCover.displayName
                        ?: stringResource(
                            if (cluster.isPet) R.string.people_unnamed_pet else R.string.people_unnamed_person
                        ),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = if (photoCount == 1) {
                        "1 photo • Long-press photos to remove"
                    } else {
                        "$photoCount photos • Long-press photos to remove"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (!clusterWithCover.hasAssignedName) {
                    FilledTonalButton(
                        onClick = onRenameClick,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("cluster_hero_add_name_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.people_add_name),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ClusterPhotoTile(
    photo: ScreenshotEntity,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onRemoveFromGroup: () -> Unit,
    onStartMultiSelect: () -> Unit
) {
    val context = LocalContext.current
    var showItemMenu by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(
                if (isSelected) {
                    Modifier.border(
                        width = 3.dp,
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(12.dp)
                    )
                } else {
                    Modifier
                }
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .testTag("cluster_photo_tile_${photo.id}")
    ) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(photo.previewUri)
                .crossfade(true)
                .build(),
            contentDescription = photo.displayName,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )

        if (isSelected) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f))
            )
        }

        if (isSelectionMode) {
            Surface(
                shape = CircleShape,
                color = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f)
                },
                border = BorderStroke(
                    width = 1.5.dp,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        Color.White.copy(alpha = 0.85f)
                    }
                ),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .size(24.dp)
            ) {
                if (isSelected) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Selected",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier.align(Alignment.TopEnd)
            ) {
                IconButton(
                    onClick = { showItemMenu = true },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("cluster_photo_menu_button_${photo.id}")
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.52f),
                        modifier = Modifier.size(28.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = stringResource(R.string.people_action_more_options),
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                DropdownMenu(
                    expanded = showItemMenu,
                    onDismissRequest = { showItemMenu = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.people_action_remove_from_group)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.PersonRemove,
                                contentDescription = null
                            )
                        },
                        onClick = {
                            showItemMenu = false
                            onRemoveFromGroup()
                        },
                        modifier = Modifier.testTag("cluster_photo_remove_menu_item_${photo.id}")
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.people_action_select_photos)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null
                            )
                        },
                        onClick = {
                            showItemMenu = false
                            onStartMultiSelect()
                        },
                        modifier = Modifier.testTag("cluster_photo_select_menu_item_${photo.id}")
                    )
                }
            }
        }
    }
}

@Composable
private fun RenameClusterDialog(
    initialName: String,
    isPet: Boolean,
    onSave: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    var text by rememberSaveable(initialName) { mutableStateOf(initialName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = if (isPet) Icons.Rounded.Pets else Icons.Rounded.Person,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = if (initialName.isBlank()) {
                    stringResource(R.string.people_rename_dialog_title)
                } else {
                    stringResource(R.string.people_action_rename)
                }
            )
        },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(48) },
                placeholder = { Text(stringResource(R.string.people_rename_placeholder)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = { onSave(text) }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rename_cluster_text_field")
            )
        },
        confirmButton = {
            Button(
                onClick = { onSave(text) },
                modifier = Modifier.testTag("rename_cluster_save_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (initialName.isNotBlank()) {
                    TextButton(
                        onClick = { onSave(null) },
                        modifier = Modifier.testTag("rename_cluster_clear_button")
                    ) {
                        Text("Clear")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MergeClusterBottomSheet(
    candidates: List<PersonClusterWithCover>,
    onSelectCandidate: (PersonClusterWithCover) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.testTag("merge_cluster_bottom_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 20.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = stringResource(R.string.people_merge_sheet_title),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.people_merge_sheet_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(12.dp))

            if (candidates.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.people_merge_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .testTag("merge_cluster_candidates_list")
                ) {
                    items(
                        items = candidates,
                        key = { "merge_candidate_${it.cluster.id}" }
                    ) { candidate ->
                        val label = candidate.displayName
                            ?: stringResource(
                                if (candidate.cluster.isPet) {
                                    R.string.people_unnamed_pet
                                } else {
                                    R.string.people_unnamed_person
                                }
                            )
                        val count = candidate.cluster.photoCount
                        ListItem(
                            headlineContent = {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontWeight = if (candidate.hasAssignedName) {
                                            FontWeight.SemiBold
                                        } else {
                                            FontWeight.Medium
                                        }
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            supportingContent = {
                                val typeText = if (candidate.cluster.isPet) "Pet" else "Person"
                                val countText = if (count == 1) "1 photo" else "$count photos"
                                Text("$typeText • $countText")
                            },
                            leadingContent = {
                                PersonClusterAvatar(
                                    clusterWithCover = candidate,
                                    size = 52.dp
                                )
                            },
                            trailingContent = {
                                Icon(
                                    imageVector = Icons.Rounded.Merge,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier
                                .clickable { onSelectCandidate(candidate) }
                                .testTag("merge_candidate_row_${candidate.cluster.id}")
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                            modifier = Modifier.padding(horizontal = 20.dp)
                        )
                    }
                }
            }
        }
    }
}
