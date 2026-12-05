package com.vaultshot.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoDelete
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.LocalParking
import androidx.compose.material.icons.rounded.LocalShipping
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Face
import androidx.compose.ui.draw.clip
import com.vaultshot.app.R
import com.vaultshot.app.data.local.CustomCollectionEntity
import com.vaultshot.app.data.local.PersonClusterWithCover
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.model.QuickAction
import com.vaultshot.app.data.model.QuickActionType
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.ai.AskImageMessage
import com.vaultshot.app.domain.ai.AskImagePromptBuilder
import com.vaultshot.app.domain.cleanup.ItemLifespan
import com.vaultshot.app.domain.cleanup.SelfDestructPreset
import com.vaultshot.app.ui.theme.JetBrainsMonoFontFamily
import com.vaultshot.app.ui.util.DateFormatters
import kotlinx.coroutines.delay

enum class DetailSheetMode {
    NONE,
    INFO,
    ASK_AI
}

/**
 * Non-blocking half-height Info drawer (~52% max height) so the user can still see
 * the photo/video clearly at the top while reading summary, timer, OCR text, and tags.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DetailInfoSheet(
    screenshot: ScreenshotEntity,
    maxSheetHeight: Dp,
    quickActions: List<QuickAction>,
    isSensitiveDetected: Boolean,
    sensitiveReason: String?,
    isReanalyzing: Boolean,
    isExtractingText: Boolean,
    isLockboxBusy: Boolean,
    isCloudAiConfigured: Boolean,
    aiProviderLabel: String,
    customCollections: List<CustomCollectionEntity>,
    assignedCollectionIds: Set<Long>,
    peopleGroupingEnabled: Boolean,
    linkedPersonClusters: List<PersonClusterWithCover>,
    onPersonClusterClick: (Long) -> Unit,
    onRemovePersonCluster: (clusterId: Long, label: String) -> Unit,
    onAddPersonClusterClick: () -> Unit,
    onManageCollections: () -> Unit,
    onGenerateWithAi: () -> Unit,
    onEditSummary: () -> Unit,
    onUpdateUserNote: (String) -> Unit,
    onSetSelfDestruct: (SelfDestructPreset) -> Unit,
    onToggleReminder: (Boolean) -> Unit,
    onQuickAction: (QuickAction) -> Unit,
    onExtractAndCopyText: () -> Unit,
    onCopyAllOcr: () -> Unit,
    onMoveToLockbox: () -> Unit,
    onSetupCloudAi: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isTransientExternal = screenshot.id == ScreenshotRepository.EXTERNAL_VIEW_ITEM_ID
    var noteDraft by remember(screenshot.id) { mutableStateOf(screenshot.userNote.orEmpty()) }
    var lastSavedNote by remember(screenshot.id) { mutableStateOf(screenshot.userNote.orEmpty()) }
    var noteSaveStatus by remember(screenshot.id) { mutableStateOf("") }

    // Keep local draft synced if DB updates externally while user hasn't edited locally
    LaunchedEffect(screenshot.userNote, screenshot.id) {
        val persisted = screenshot.userNote.orEmpty()
        if (noteDraft == lastSavedNote && persisted != noteDraft) {
            noteDraft = persisted
            lastSavedNote = persisted
        }
    }

    // Debounced auto-save for Personal Note (450ms after typing pauses)
    LaunchedEffect(screenshot.id, noteDraft) {
        if (isTransientExternal) return@LaunchedEffect
        val trimmedDraft = noteDraft.trim()
        val trimmedSaved = lastSavedNote.trim()
        if (trimmedDraft == trimmedSaved) {
            if (noteSaveStatus == "Saving…") noteSaveStatus = "Saved"
            return@LaunchedEffect
        }
        noteSaveStatus = "Saving…"
        delay(450L)
        onUpdateUserNote(trimmedDraft)
        lastSavedNote = trimmedDraft
        noteSaveStatus = if (trimmedDraft.isEmpty()) "" else "Saved"
    }

    // Flush any unsaved note edits immediately when closing the sheet or switching items
    DisposableEffect(screenshot.id) {
        onDispose {
            if (!isTransientExternal) {
                val trimmedDraft = noteDraft.trim()
                if (trimmedDraft != lastSavedNote.trim()) {
                    onUpdateUserNote(trimmedDraft)
                }
            }
        }
    }

    val metadataSubtitle = remember(
        screenshot.capturedAtMillis,
        screenshot.width,
        screenshot.height,
        screenshot.fileSizeBytes,
        screenshot.durationMillis
    ) {
        buildList {
            add(DateFormatters.formatShortDate(screenshot.capturedAtMillis))
            if (screenshot.isVideo && (screenshot.durationMillis ?: 0L) > 0L) {
                add(DateFormatters.formatDuration(screenshot.durationMillis ?: 0L))
            }
            if (screenshot.width > 0 && screenshot.height > 0) {
                add("${screenshot.width}×${screenshot.height}")
            }
            if (screenshot.fileSizeBytes > 0L) {
                add(DateFormatters.formatStorageMb(screenshot.fileSizeBytes))
            }
        }.joinToString(" • ")
    }

    SheetSurfaceContainer(
        maxSheetHeight = maxSheetHeight,
        onDismiss = onDismiss,
        testTag = "detail_info_sheet",
        modifier = modifier
    ) {
        // Header Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Details",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (metadataSubtitle.isNotBlank()) {
                    Text(
                        text = metadataSubtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("detail_info_close_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close details",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            run {
                // Compact sensitive info prompt
                if (!screenshot.isLocked && isSensitiveDetected) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.4f)),
                        modifier = Modifier.testTag("sensitive_lockbox_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = sensitiveReason ?: "Sensitive info detected",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = onMoveToLockbox,
                                enabled = !isLockboxBusy,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.testTag("banner_move_to_lockbox_button")
                            ) {
                                Text("Lockbox", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }

                // 1-Tap Smart Action Chips (horizontal row: Open Link, Open in Maps, Add to Calendar, Call, Email, Copy Tracking #)
                if (quickActions.isNotEmpty()) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("smart_actions_row")
                    ) {
                        items(
                            items = quickActions,
                            key = { "${it.type.name}_${it.value}" }
                        ) { action ->
                            val icon = when (action.type) {
                                QuickActionType.OPEN_URL -> Icons.Rounded.OpenInNew
                                QuickActionType.OPEN_MAPS -> Icons.Rounded.Map
                                QuickActionType.ADD_TO_CALENDAR -> Icons.Rounded.Event
                                QuickActionType.CALL_PHONE -> Icons.Rounded.Call
                                QuickActionType.SEND_EMAIL -> Icons.Rounded.Email
                                QuickActionType.COPY_TRACKING -> Icons.Rounded.LocalShipping
                                QuickActionType.COPY_WIFI_PASSWORD -> Icons.Rounded.Password
                                QuickActionType.COPY_PARKING_SPOT -> Icons.Rounded.LocalParking
                                QuickActionType.COPY_CODE -> Icons.Rounded.ContentCopy
                            }
                            AssistChip(
                                onClick = { onQuickAction(action) },
                                label = {
                                    Text(
                                        text = action.label,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        maxLines = 1
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                shape = RoundedCornerShape(999.dp),
                                colors = AssistChipDefaults.assistChipColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                    labelColor = MaterialTheme.colorScheme.onSurface
                                ),
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                                ),
                                modifier = Modifier.testTag("quick_action_${action.type.name.lowercase()}")
                            )
                        }
                    }
                }

                // Personal Note (auto-saved locally & searchable via FTS4)
                if (!isTransientExternal) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.EditNote,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Text(
                                        text = "PERSONAL NOTE",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    text = noteSaveStatus.ifBlank { "Searchable offline" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (noteSaveStatus == "Saved") {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }

                            OutlinedTextField(
                                value = noteDraft,
                                onValueChange = { noteDraft = it },
                                placeholder = {
                                    Text(
                                        text = "Add context (e.g., Parking level 3B, Gift idea)…",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                },
                                textStyle = MaterialTheme.typography.bodyMedium,
                                minLines = 1,
                                maxLines = 3,
                                shape = RoundedCornerShape(12.dp),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(
                                    onDone = {
                                        val trimmed = noteDraft.trim()
                                        if (trimmed != lastSavedNote.trim()) {
                                            onUpdateUserNote(trimmed)
                                            lastSavedNote = trimmed
                                            noteSaveStatus = if (trimmed.isEmpty()) "" else "Saved"
                                        }
                                    }
                                ),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("detail_personal_note_input")
                            )
                        }
                    }

                    // Custom Collections Membership Card
                    val assignedCollections = remember(customCollections, assignedCollectionIds) {
                        customCollections.filter { it.id in assignedCollectionIds }
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CreateNewFolder,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "COLLECTIONS",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                FilledTonalButton(
                                    onClick = onManageCollections,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier
                                        .height(32.dp)
                                        .testTag("detail_manage_collections_button")
                                ) {
                                    Text(
                                        text = if (assignedCollections.isEmpty()) "+ Add" else "Manage",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
                                    )
                                }
                            }

                            if (assignedCollections.isEmpty()) {
                                Text(
                                    text = "Not in any custom collection yet",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    assignedCollections.forEach { col ->
                                        val accent = CollectionVisuals.colorFor(col.colorHex)
                                        Surface(
                                            onClick = onManageCollections,
                                            shape = RoundedCornerShape(999.dp),
                                            color = accent.copy(alpha = 0.16f),
                                            border = BorderStroke(1.dp, accent.copy(alpha = 0.5f))
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                Icon(
                                                    imageVector = CollectionVisuals.iconFor(col.iconKey),
                                                    contentDescription = null,
                                                    tint = accent,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Text(
                                                    text = col.name,
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // People & Pets Tags Row (clickable chips with x to remove + "+ Add" chip)
                    if (peopleGroupingEnabled && !screenshot.isLocked && !screenshot.isVideo) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                            ),
                            modifier = Modifier.testTag("detail_people_pets_card")
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Face,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.people_detail_section_title),
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }

                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("detail_people_pets_chips_row")
                                ) {
                                    linkedPersonClusters.forEach { person ->
                                        val isPet = person.cluster.isPet
                                        val label = person.displayName
                                            ?: stringResource(
                                                if (isPet) {
                                                    R.string.people_unnamed_pet
                                                } else {
                                                    R.string.people_unnamed_person
                                                }
                                            )
                                        val chipBg = if (isPet) {
                                            MaterialTheme.colorScheme.tertiaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.secondaryContainer
                                        }
                                        val chipFg = if (isPet) {
                                            MaterialTheme.colorScheme.onTertiaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSecondaryContainer
                                        }
                                        Surface(
                                            shape = CircleShape,
                                            color = chipBg,
                                            contentColor = chipFg,
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("detail_person_chip_${person.cluster.id}")
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(start = 8.dp, end = 2.dp)
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    modifier = Modifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .clip(CircleShape)
                                                        .clickable { onPersonClusterClick(person.cluster.id) }
                                                        .padding(horizontal = 4.dp, vertical = 6.dp)
                                                ) {
                                                    PersonClusterAvatar(
                                                        clusterWithCover = person,
                                                        size = 26.dp,
                                                        showPetBadge = false
                                                    )
                                                    Text(
                                                        text = label,
                                                        style = MaterialTheme.typography.labelMedium.copy(
                                                            fontWeight = FontWeight.SemiBold
                                                        ),
                                                        color = chipFg,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                IconButton(
                                                    onClick = { onRemovePersonCluster(person.cluster.id, label) },
                                                    modifier = Modifier
                                                        .size(48.dp)
                                                        .testTag("detail_remove_person_chip_${person.cluster.id}")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Close,
                                                        contentDescription = stringResource(
                                                            R.string.people_detail_remove_tag_desc,
                                                            label
                                                        ),
                                                        tint = chipFg,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    AssistChip(
                                        onClick = onAddPersonClusterClick,
                                        label = {
                                            Text(
                                                text = stringResource(R.string.people_detail_add_chip),
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Rounded.Add,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        shape = CircleShape,
                                        colors = AssistChipDefaults.assistChipColors(
                                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                            labelColor = MaterialTheme.colorScheme.onSurface
                                        ),
                                        border = BorderStroke(
                                            1.dp,
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                                        ),
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("detail_add_person_tag_chip")
                                    )
                                }
                            }
                        }
                    }
                }

                // 1. On-Device Summary + 1-tap "Generate with AI"
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (screenshot.aiIndexed || screenshot.analyzedByLlm) "AI SUMMARY" else "SUMMARY",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                TextButton(
                                    onClick = onEditSummary,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.testTag("detail_edit_summary_button")
                                ) {
                                    Text("Edit", style = MaterialTheme.typography.labelSmall)
                                }
                                FilledTonalButton(
                                    onClick = {
                                        if (isCloudAiConfigured) {
                                            onGenerateWithAi()
                                        } else {
                                            onSetupCloudAi()
                                        }
                                    },
                                    enabled = !isReanalyzing,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier
                                        .height(34.dp)
                                        .testTag("generate_ai_summary_button")
                                ) {
                                    if (isReanalyzing) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(13.dp),
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.AutoAwesome,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = if (isReanalyzing) {
                                            "Generating…"
                                        } else {
                                            "Generate with AI"
                                        },
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
                                    )
                                }
                            }
                        }

                        SelectionContainer {
                            Text(
                                text = screenshot.aiSummary.ifBlank { screenshot.displayName },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                // 2. Self-Destruct Timer (compact single-row chips: 24h, 7d, 30d, Never)
                if (!screenshot.isLocked) {
                    val lifespan = screenshot.lifespanEnum
                    val countdownLabel = remember(screenshot.selfDestructAtMillis, lifespan) {
                        DateFormatters.formatSelfDestructCountdown(screenshot.effectiveCleanupAtMillis)
                    }
                    val isReady = remember(screenshot.selfDestructAtMillis, lifespan) {
                        screenshot.isReadyForCleanup()
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            1.dp,
                            if (isReady) {
                                MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                            }
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoDelete,
                                        contentDescription = null,
                                        tint = if (isReady) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        },
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "SELF-DESTRUCT TIMER",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = countdownLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (isReady) {
                                        MaterialTheme.colorScheme.error
                                    } else if (lifespan == ItemLifespan.PERMANENT) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    }
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                SelfDestructPreset.entries.forEach { preset ->
                                    val selected = lifespan == preset.lifespan
                                    Surface(
                                        onClick = { onSetSelfDestruct(preset) },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                        },
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) {
                                                MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                                            } else {
                                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                                            }
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(36.dp)
                                            .testTag("timer_chip_${preset.label.lowercase()}")
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = preset.label,
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                                ),
                                                color = if (selected) {
                                                    MaterialTheme.colorScheme.onPrimaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Compact Deadline Reminder (only when an expiration date was detected)
                screenshot.expirationDateMillis?.let { expiryMillis ->
                    val countdown = remember(expiryMillis) { DateFormatters.buildCountdown(expiryMillis) }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, countdown.color.copy(alpha = 0.4f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.NotificationsActive,
                                    contentDescription = null,
                                    tint = countdown.color,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column {
                                    Text(
                                        text = screenshot.expirationLabel ?: "Detected Deadline",
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${DateFormatters.formatFullDate(expiryMillis)} • ${countdown.shortText}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Switch(
                                checked = screenshot.reminderEnabled,
                                onCheckedChange = onToggleReminder,
                                modifier = Modifier.testTag("detail_reminder_switch")
                            )
                        }
                    }
                }

                // 3. Extracted OCR Text (compact scrollable box + Copy All)
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (screenshot.isVideo) "KEYFRAME OCR TEXT" else "EXTRACTED TEXT",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                FilledTonalButton(
                                    onClick = onExtractAndCopyText,
                                    enabled = !isExtractingText,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier
                                        .height(32.dp)
                                        .testTag("extract_copy_ocr_button")
                                ) {
                                    if (isExtractingText) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(13.dp),
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Icon(
                                            imageVector = if (isCloudAiConfigured) {
                                                Icons.Rounded.AutoAwesome
                                            } else {
                                                Icons.Rounded.ContentCopy
                                            },
                                            contentDescription = null,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = if (isExtractingText) {
                                            "Extracting…"
                                        } else {
                                            "Extract & Copy"
                                        },
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
                                    )
                                }
                                if (screenshot.ocrText.isNotBlank() && !isExtractingText) {
                                    TextButton(
                                        onClick = onCopyAllOcr,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        modifier = Modifier
                                            .height(32.dp)
                                            .testTag("copy_all_ocr_button")
                                    ) {
                                        Text(
                                            text = "Copy",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 42.dp, max = 160.dp)
                                .verticalScroll(rememberScrollState())
                                .testTag("detail_ocr_text_box")
                        ) {
                            SelectionContainer {
                                Text(
                                    text = screenshot.ocrText.ifBlank {
                                        if (screenshot.isVideo) {
                                            "No readable text detected in the video keyframe."
                                        } else {
                                            "No readable text detected in this image."
                                        }
                                    },
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        color = if (screenshot.ocrText.isBlank()) {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                )
                            }
                        }
                    }
                }

                // 4. Smart Tags
                if (screenshot.tagList.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "SMART TAGS",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            screenshot.tagList.forEach { tag ->
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                                ) {
                                    Text(
                                        text = "#$tag",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Focused half-height "Ask This Image" modal sheet (~52% max height), keeping the top portion
 * of the photo visible above while letting the user tap quick prompts or type a question.
 */
@Composable
fun DetailAskAiSheet(
    itemId: Long,
    isVideo: Boolean,
    maxSheetHeight: Dp,
    isCloudAiConfigured: Boolean,
    aiProviderLabel: String,
    messages: List<AskImageMessage>,
    isGenerating: Boolean,
    onAskQuestion: (String) -> Unit,
    onCopyAnswer: (String) -> Unit,
    onClearChat: () -> Unit,
    onSetupCloudAi: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    var inputText by rememberSaveable(itemId) { mutableStateOf("") }
    val chatScrollState = rememberScrollState()

    LaunchedEffect(messages.size, isGenerating) {
        if (messages.isNotEmpty() || isGenerating) {
            chatScrollState.animateScrollTo(chatScrollState.maxValue)
        }
    }

    fun submitCurrentInput() {
        val trimmed = inputText.trim()
        if (trimmed.isNotEmpty() && !isGenerating && isCloudAiConfigured) {
            onAskQuestion(trimmed)
            inputText = ""
        }
    }

    SheetSurfaceContainer(
        maxSheetHeight = maxSheetHeight,
        onDismiss = onDismiss,
        testTag = "detail_ask_sheet",
        modifier = modifier.imePadding()
    ) {
        // Header Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = if (isVideo) "Ask This Video" else "Ask This Image",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (isCloudAiConfigured) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = if (isCloudAiConfigured) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = if (isCloudAiConfigured) aiProviderLabel else "Setup AI",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (isCloudAiConfigured) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (messages.isNotEmpty() && !isGenerating) {
                    TextButton(
                        onClick = onClearChat,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.testTag("detail_ask_clear_button")
                    ) {
                        Text("Clear", style = MaterialTheme.typography.labelSmall)
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("detail_ask_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close Ask AI",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (!isCloudAiConfigured) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Connect a free Google Gemini key (no credit card) or another AI provider to ask visual questions about this item instantly.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onSetupCloudAi,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("detail_ask_setup_ai_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Connect Free AI (30s Setup)", style = MaterialTheme.typography.labelLarge)
                }
            }
        } else {
            // Single-row scrollable quick prompt chips
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(AskImagePromptBuilder.SUGGESTION_CHIPS) { chip ->
                    AssistChip(
                        onClick = { if (!isGenerating) onAskQuestion(chip) },
                        enabled = !isGenerating,
                        label = {
                            Text(
                                text = chip,
                                style = MaterialTheme.typography.labelMedium
                            )
                        },
                        shape = RoundedCornerShape(999.dp),
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        ),
                        modifier = Modifier.testTag(
                            "detail_ask_chip_${chip.lowercase().replace(' ', '_')}"
                        )
                    )
                }
            }

            // Scrollable Q&A messages
            AnimatedVisibility(
                visible = messages.isNotEmpty() || isGenerating,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(chatScrollState)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    messages.forEach { msg ->
                        if (msg.isUser) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(
                                        topStart = 14.dp,
                                        topEnd = 14.dp,
                                        bottomStart = 14.dp,
                                        bottomEnd = 4.dp
                                    ),
                                    color = MaterialTheme.colorScheme.primaryContainer
                                ) {
                                    Text(
                                        text = msg.text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(
                                    topStart = 14.dp,
                                    topEnd = 14.dp,
                                    bottomStart = 4.dp,
                                    bottomEnd = 14.dp
                                ),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    SelectionContainer {
                                        Text(
                                            text = msg.text,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End
                                    ) {
                                        TextButton(
                                            onClick = { onCopyAnswer(msg.text) },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                            modifier = Modifier.testTag("detail_ask_copy_answer_${msg.id}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.ContentCopy,
                                                contentDescription = "Copy answer",
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Copy", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (isGenerating) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("detail_ask_loading_indicator")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(15.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "Thinking with $aiProviderLabel…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Input bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = {
                        Text(
                            text = if (isVideo) {
                                "Ask about this video…"
                            } else {
                                "Ask about this image…"
                            },
                            style = MaterialTheme.typography.bodyMedium
                        )
                    },
                    singleLine = true,
                    enabled = !isGenerating,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitCurrentInput() }),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("detail_ask_input")
                )

                Surface(
                    shape = CircleShape,
                    color = if (inputText.isNotBlank() && !isGenerating) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    }
                ) {
                    IconButton(
                        onClick = { submitCurrentInput() },
                        enabled = inputText.isNotBlank() && !isGenerating,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("detail_ask_send_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "Send question",
                            tint = if (inputText.isNotBlank() && !isGenerating) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SheetSurfaceContainer(
    maxSheetHeight: Dp,
    onDismiss: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = { BottomSheetDefaults.DragHandle() },
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        scrimColor = Color.Black.copy(alpha = 0.35f),
        tonalElevation = 6.dp,
        modifier = modifier.testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxSheetHeight * 1.45f)
        ) {
            content()
        }
    }
}
