package com.vaultshot.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vaultshot.app.R
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.domain.share.MediaUploadSource
import com.vaultshot.app.domain.share.ResolvedShareBackend
import com.vaultshot.app.domain.share.SelectionSensitivityResult
import com.vaultshot.app.domain.share.ShareExpiryOption
import com.vaultshot.app.domain.share.ShareLinkManager
import com.vaultshot.app.domain.share.ShareLinkUiState
import com.vaultshot.app.domain.share.SharingMode
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareLinkBottomSheet(
    itemCount: Int,
    sensitivity: SelectionSensitivityResult,
    uiState: ShareLinkUiState,
    onCreateLink: (SharingMode, ShareExpiryOption, Boolean) -> Unit,
    onCancelUpload: () -> Unit,
    onResetToConfigure: () -> Unit,
    items: List<ScreenshotEntity> = emptyList(),
    totalBytesOverride: Long? = null,
    hasVideoOverride: Boolean? = null,
    onLinkCopied: (String) -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedMode by remember { mutableStateOf(SharingMode.AUTO) }
    var selectedExpiry by remember { mutableStateOf(ShareExpiryOption.THREE_DAYS) }
    var stripExif by remember { mutableStateOf(true) }
    var modeMenuExpanded by remember { mutableStateOf(false) }
    var copiedFeedback by remember { mutableStateOf(false) }

    val totalBytes = remember(items, totalBytesOverride) {
        totalBytesOverride ?: MediaUploadSource.estimateTotalBytes(context, items)
    }
    val hasVideo = remember(items, hasVideoOverride) {
        hasVideoOverride ?: items.any { it.isVideo }
    }

    val expiryOptions = when (selectedMode) {
        SharingMode.AUTO, SharingMode.PRIVATE_ENCRYPTED -> ShareExpiryOption.entries
        SharingMode.QUICK_PREVIEW, SharingMode.LARGE_FILES -> listOf(ShareExpiryOption.THREE_DAYS)
        SharingMode.EXTENDED_LINK -> listOf(ShareExpiryOption.SEVEN_DAYS)
    }
    val effectiveExpiry = when (selectedMode) {
        SharingMode.AUTO, SharingMode.PRIVATE_ENCRYPTED -> selectedExpiry
        SharingMode.QUICK_PREVIEW, SharingMode.LARGE_FILES -> ShareExpiryOption.THREE_DAYS
        SharingMode.EXTENDED_LINK -> ShareExpiryOption.SEVEN_DAYS
    }

    val resolvedBackend = ShareLinkManager.resolveBackend(
        mode = selectedMode,
        sensitivity = sensitivity,
        totalBytes = totalBytes,
        expiry = effectiveExpiry
    )

    val isUploading = uiState is ShareLinkUiState.Uploading

    ModalBottomSheet(
        onDismissRequest = {
            if (isUploading) {
                onCancelUpload()
            }
            onDismiss()
        },
        sheetState = sheetState,
        dragHandle = { BottomSheetDefaults.DragHandle() },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        modifier = Modifier.testTag("share_link_bottom_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.share_link_sheet_title),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = buildString {
                            append(if (itemCount == 1) "1 item selected" else "$itemCount items selected")
                            if (totalBytes > 0L) {
                                append(" • ")
                                append(ShareLinkManager.formatSizeLabel(totalBytes))
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = if (resolvedBackend == ResolvedShareBackend.SEND_VIS_EE) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (resolvedBackend == ResolvedShareBackend.SEND_VIS_EE) {
                                Icons.Rounded.Lock
                            } else {
                                Icons.Rounded.Link
                            },
                            contentDescription = null,
                            tint = if (resolvedBackend == ResolvedShareBackend.SEND_VIS_EE) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            AnimatedContent(
                targetState = uiState,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "share_link_content_state"
            ) { state ->
                when (state) {
                    is ShareLinkUiState.Success -> {
                        ShareLinkResultContent(
                            state = state,
                            copiedFeedback = copiedFeedback,
                            onShare = { url ->
                                launchSystemShareSheet(context = context, url = url)
                            },
                            onCopy = { url ->
                                copyUrlToClipboard(context = context, url = url)
                                copiedFeedback = true
                                onLinkCopied(url)
                            },
                            onCreateAnother = {
                                copiedFeedback = false
                                onResetToConfigure()
                            }
                        )
                    }

                    else -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // Read-only ExposedDropdownMenuBox labeled "Sharing Mode"
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                ExposedDropdownMenuBox(
                                    expanded = modeMenuExpanded,
                                    onExpandedChange = {
                                        if (!isUploading) {
                                            modeMenuExpanded = !modeMenuExpanded
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    OutlinedTextField(
                                        value = modeTitle(selectedMode),
                                        onValueChange = {},
                                        readOnly = true,
                                        enabled = !isUploading,
                                        singleLine = true,
                                        label = { Text(stringResource(R.string.share_link_mode_label)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = modeIcon(selectedMode),
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        },
                                        trailingIcon = {
                                            ExposedDropdownMenuDefaults.TrailingIcon(
                                                expanded = modeMenuExpanded
                                            )
                                        },
                                        colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .menuAnchor(
                                                type = MenuAnchorType.PrimaryNotEditable,
                                                enabled = !isUploading
                                            )
                                            .testTag("share_link_mode_dropdown")
                                    )

                                    ExposedDropdownMenu(
                                        expanded = modeMenuExpanded,
                                        onDismissRequest = { modeMenuExpanded = false }
                                    ) {
                                        SharingMode.entries.forEach { mode ->
                                            val isSelected = mode == selectedMode
                                            DropdownMenuItem(
                                                text = {
                                                    Column(
                                                        modifier = Modifier.padding(vertical = 4.dp),
                                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                                    ) {
                                                        Text(
                                                            text = modeTitle(mode),
                                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                                fontWeight = if (isSelected) {
                                                                    FontWeight.SemiBold
                                                                } else {
                                                                    FontWeight.Medium
                                                                }
                                                            ),
                                                            color = if (isSelected) {
                                                                MaterialTheme.colorScheme.primary
                                                            } else {
                                                                MaterialTheme.colorScheme.onSurface
                                                            }
                                                        )
                                                        Text(
                                                            text = modeSubtitle(mode),
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                },
                                                leadingIcon = {
                                                    Icon(
                                                        imageVector = modeIcon(mode),
                                                        contentDescription = null,
                                                        tint = if (isSelected) {
                                                            MaterialTheme.colorScheme.primary
                                                        } else {
                                                            MaterialTheme.colorScheme.onSurfaceVariant
                                                        }
                                                    )
                                                },
                                                trailingIcon = if (isSelected) {
                                                    {
                                                        Icon(
                                                            imageVector = Icons.Rounded.Check,
                                                            contentDescription = "Selected",
                                                            tint = MaterialTheme.colorScheme.primary,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                } else null,
                                                contentPadding = PaddingValues(
                                                    horizontal = 16.dp,
                                                    vertical = 6.dp
                                                ),
                                                onClick = {
                                                    selectedMode = mode
                                                    modeMenuExpanded = false
                                                },
                                                modifier = Modifier.testTag(
                                                    "share_link_mode_option_${mode.name.lowercase()}"
                                                )
                                            )
                                        }
                                    }
                                }

                                // Live helper text directly below the dropdown
                                val statusText = when (selectedMode) {
                                    SharingMode.AUTO -> ShareLinkManager.buildAutoStatusText(
                                        sensitivity = sensitivity,
                                        totalBytes = totalBytes,
                                        expiry = effectiveExpiry,
                                        itemCount = itemCount,
                                        hasVideo = hasVideo
                                    )
                                    SharingMode.PRIVATE_ENCRYPTED ->
                                        stringResource(R.string.share_link_status_encrypted)
                                    SharingMode.QUICK_PREVIEW ->
                                        stringResource(R.string.share_link_status_preview)
                                    SharingMode.EXTENDED_LINK ->
                                        stringResource(R.string.share_link_status_extended)
                                    SharingMode.LARGE_FILES ->
                                        stringResource(R.string.share_link_status_large)
                                }
                                val statusTint = when {
                                    resolvedBackend == ResolvedShareBackend.SEND_VIS_EE ->
                                        MaterialTheme.colorScheme.primary
                                    else ->
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier
                                        .padding(horizontal = 4.dp)
                                        .testTag("share_link_mode_status_line")
                                ) {
                                    Icon(
                                        imageVector = backendIcon(resolvedBackend),
                                        contentDescription = null,
                                        tint = statusTint,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = statusText,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = statusTint
                                    )
                                }
                            }

                            // Optional Expiry Selector
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = stringResource(R.string.share_link_expiry_label),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    expiryOptions.forEach { option ->
                                        FilterChip(
                                            selected = effectiveExpiry == option,
                                            onClick = {
                                                if (!isUploading) {
                                                    selectedExpiry = option
                                                }
                                            },
                                            enabled = !isUploading,
                                            label = { Text(option.label) },
                                            modifier = Modifier.testTag(
                                                "share_link_expiry_${option.name.lowercase()}"
                                            )
                                        )
                                    }
                                }
                            }

                            // Compact privacy switch: Remove location & camera info (default ON)
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clickable(enabled = !isUploading) {
                                            stripExif = !stripExif
                                        }
                                        .padding(horizontal = 12.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Security,
                                            contentDescription = null,
                                            tint = if (stripExif) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = stringResource(R.string.share_link_strip_exif_label),
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontWeight = FontWeight.Medium
                                            ),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    Switch(
                                        checked = stripExif,
                                        onCheckedChange = { stripExif = it },
                                        enabled = !isUploading,
                                        modifier = Modifier.testTag("share_link_strip_exif_switch")
                                    )
                                }
                            }

                            if (state is ShareLinkUiState.Error) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("share_link_error_card")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.ErrorOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = state.message,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }

                            if (state is ShareLinkUiState.Uploading) {
                                val pct = (state.progress.fraction.coerceIn(0f, 1f) * 100f).roundToInt()
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("share_link_progress_card")
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = state.progress.stage,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    fontWeight = FontWeight.Medium
                                                ),
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "$pct%",
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    fontWeight = FontWeight.SemiBold
                                                ),
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        LinearProgressIndicator(
                                            progress = { state.progress.fraction.coerceIn(0.02f, 1f) },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp),
                                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                                        )
                                    }
                                }

                                OutlinedButton(
                                    onClick = onCancelUpload,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("share_link_cancel_upload_button")
                                ) {
                                    Text("Cancel Upload")
                                }
                            } else {
                                Button(
                                    onClick = {
                                        copiedFeedback = false
                                        onCreateLink(selectedMode, effectiveExpiry, stripExif)
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(50.dp)
                                        .testTag("share_link_create_button")
                                ) {
                                    Icon(
                                        imageVector = if (resolvedBackend == ResolvedShareBackend.SEND_VIS_EE) {
                                            Icons.Rounded.Lock
                                        } else {
                                            Icons.Rounded.Link
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (state is ShareLinkUiState.Error) {
                                            "Retry Create Link"
                                        } else {
                                            stringResource(R.string.share_link_create_button)
                                        }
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

@Composable
private fun ShareLinkResultContent(
    state: ShareLinkUiState.Success,
    copiedFeedback: Boolean,
    onShare: (String) -> Unit,
    onCopy: (String) -> Unit,
    onCreateAnother: () -> Unit
) {
    val result = state.result
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Short shareable URL card
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("share_link_result_url_card")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = backendIcon(result.backend),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = buildString {
                            append(result.backend.displayName)
                            append(" (${result.backend.hostName})")
                            append(" • ")
                            append(result.expiryLabel)
                        },
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                SelectionContainer {
                    Text(
                        text = result.url,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("share_link_result_url_text")
                    )
                }
            }
        }

        // Primary Share + Copy Link action row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = { onShare(result.url) },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("share_link_share_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.share_link_share_button))
            }

            FilledTonalButton(
                onClick = { onCopy(result.url) },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("share_link_copy_button")
            ) {
                Icon(
                    imageVector = if (copiedFeedback) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    if (copiedFeedback) {
                        "Copied"
                    } else {
                        stringResource(R.string.share_link_copy_button)
                    }
                )
            }
        }

        // Generated QR Code for quick phone-to-phone scanning
        val qrBitmap = state.qrBitmap
        if (qrBitmap != null) {
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color.White,
                    shadowElevation = 2.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                ) {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.share_link_qr_desc),
                        modifier = Modifier
                            .size(188.dp)
                            .padding(12.dp)
                            .testTag("share_link_qr_image")
                    )
                }
                Text(
                    text = "Scan with another device to open link",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        TextButton(
            onClick = onCreateAnother,
            modifier = Modifier.testTag("share_link_create_another_button")
        ) {
            Text("Create another link")
        }
    }
}

@Composable
private fun modeTitle(mode: SharingMode): String = when (mode) {
    SharingMode.AUTO -> stringResource(R.string.share_link_mode_auto_title)
    SharingMode.PRIVATE_ENCRYPTED -> stringResource(R.string.share_link_mode_encrypted_title)
    SharingMode.QUICK_PREVIEW -> stringResource(R.string.share_link_mode_preview_title)
    SharingMode.EXTENDED_LINK -> stringResource(R.string.share_link_mode_extended_title)
    SharingMode.LARGE_FILES -> stringResource(R.string.share_link_mode_large_title)
}

@Composable
private fun modeSubtitle(mode: SharingMode): String = when (mode) {
    SharingMode.AUTO -> stringResource(R.string.share_link_mode_auto_subtitle)
    SharingMode.PRIVATE_ENCRYPTED -> stringResource(R.string.share_link_mode_encrypted_subtitle)
    SharingMode.QUICK_PREVIEW -> stringResource(R.string.share_link_mode_preview_subtitle)
    SharingMode.EXTENDED_LINK -> stringResource(R.string.share_link_mode_extended_subtitle)
    SharingMode.LARGE_FILES -> stringResource(R.string.share_link_mode_large_subtitle)
}

private fun modeIcon(mode: SharingMode): ImageVector = when (mode) {
    SharingMode.AUTO -> Icons.Rounded.AutoAwesome
    SharingMode.PRIVATE_ENCRYPTED -> Icons.Rounded.Lock
    SharingMode.QUICK_PREVIEW -> Icons.Rounded.PhotoLibrary
    SharingMode.EXTENDED_LINK -> Icons.Rounded.Schedule
    SharingMode.LARGE_FILES -> Icons.Rounded.CloudUpload
}

private fun backendIcon(backend: ResolvedShareBackend): ImageVector = when (backend) {
    ResolvedShareBackend.SEND_VIS_EE -> Icons.Rounded.Shield
    ResolvedShareBackend.STORAGE_TO -> Icons.Rounded.PhotoLibrary
    ResolvedShareBackend.TMPFILE_LINK -> Icons.Rounded.Schedule
    ResolvedShareBackend.LITTERBOX -> Icons.Rounded.CloudUpload
}

private fun copyUrlToClipboard(context: Context, url: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("Share link", url))
}

private fun launchSystemShareSheet(context: Context, url: String) {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, url)
    }
    val chooser = Intent.createChooser(sendIntent, "Share Link").apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(chooser) }
}
