package com.vaultshot.app.ui.components

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoDelete
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.vaultshot.app.data.local.CustomCollectionEntity
import com.vaultshot.app.data.model.DynamicCategoryHelper
import com.vaultshot.app.domain.cleanup.SelfDestructPreset

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SaveSharedMediaSheet(
    uris: List<Uri>,
    initialNote: String,
    isSaving: Boolean,
    customCollections: List<CustomCollectionEntity> = emptyList(),
    availableDynamicCategories: List<String> = emptyList(),
    onSave: (categoryLabel: String?, collectionIds: Set<Long>, note: String, selfDestruct: SelfDestructPreset) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var selectedCategoryLabel by remember { mutableStateOf<String?>(null) }
    var selectedCollectionIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var noteDraft by remember(initialNote) { mutableStateOf(initialNote) }
    var selectedSelfDestruct by remember { mutableStateOf(SelfDestructPreset.NEVER) }

    ModalBottomSheet(
        onDismissRequest = { if (!isSaving) onDismiss() },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Save to VaultShot",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                    )
                    Text(
                        text = if (uris.size == 1) {
                            "1 item ready for instant offline OCR & indexing"
                        } else {
                            "${uris.size} items ready for instant offline OCR & indexing"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = "${uris.size} ${if (uris.size == 1) "file" else "files"}",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            // Thumbnail strip
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 2.dp)
            ) {
                items(uris) { uri ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .size(76.dp)
                            .clip(RoundedCornerShape(12.dp))
                    ) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data(uri)
                                .crossfade(true)
                                .build(),
                            contentDescription = "Shared media preview",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }

            // User Collections & Dynamic AI Categories (zero hardcoded preset categories)
            if (customCollections.isNotEmpty() || availableDynamicCategories.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Collections & Categories",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        customCollections.forEach { collection ->
                            val selected = collection.id in selectedCollectionIds
                            val accent = CollectionVisuals.colorFor(collection.colorHex)
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    if (!isSaving) {
                                        selectedCollectionIds = if (selected) {
                                            selectedCollectionIds - collection.id
                                        } else {
                                            selectedCollectionIds + collection.id
                                        }
                                    }
                                },
                                label = { Text(collection.name) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = CollectionVisuals.iconFor(collection.iconKey),
                                        contentDescription = null,
                                        tint = accent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                modifier = Modifier.testTag("share_col_${collection.id}")
                            )
                        }
                        availableDynamicCategories.forEach { categoryLabel ->
                            val selected = selectedCategoryLabel.equals(categoryLabel, ignoreCase = true)
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    if (!isSaving) {
                                        selectedCategoryLabel = if (selected) null else categoryLabel
                                    }
                                },
                                label = { Text(categoryLabel) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = DynamicCategoryHelper.iconFor(categoryLabel),
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                modifier = Modifier.testTag(
                                    "share_cat_${categoryLabel.lowercase().replace(Regex("[^a-z0-9]+"), "_")}"
                                )
                            )
                        }
                    }
                }
            }

            // Optional Quick Note
            OutlinedTextField(
                value = noteDraft,
                onValueChange = { if (!isSaving) noteDraft = it },
                label = { Text("Quick note (optional)") },
                placeholder = { Text("e.g., Return receipt for shoes, Gate B12…") },
                minLines = 2,
                maxLines = 3,
                enabled = !isSaving,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("share_note_input")
            )

            // Self-Destruct Timer presets
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoDelete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Self-Destruct Timer",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SelfDestructPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = selectedSelfDestruct == preset,
                            onClick = { if (!isSaving) selectedSelfDestruct = preset },
                            label = { Text(preset.label) },
                            leadingIcon = if (selectedSelfDestruct == preset) {
                                {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else {
                                null
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("share_timer_${preset.name.lowercase()}")
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onDismiss,
                    enabled = !isSaving,
                    modifier = Modifier
                        .weight(0.4f)
                        .height(48.dp)
                        .testTag("share_cancel_button")
                ) {
                    Text("Cancel")
                }

                Button(
                    onClick = { onSave(selectedCategoryLabel, selectedCollectionIds, noteDraft, selectedSelfDestruct) },
                    enabled = !isSaving && uris.isNotEmpty(),
                    modifier = Modifier
                        .weight(0.6f)
                        .height(48.dp)
                        .testTag("share_save_button")
                ) {
                    if (isSaving) {
                        Box(contentAlignment = Alignment.Center) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Indexing…")
                            }
                        }
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.SaveAlt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Save & Index",
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}
