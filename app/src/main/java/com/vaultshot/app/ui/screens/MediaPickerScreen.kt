package com.vaultshot.app.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.model.DynamicCategoryHelper
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.media.MediaClipboardHelper
import com.vaultshot.app.ui.util.DateFormatters

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaPickerScreen(
    repository: ScreenshotRepository,
    allowMultiple: Boolean,
    mimeType: String?,
    onMediaPicked: (List<Uri>) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val allActive by repository.activeScreenshots.collectAsStateWithLifecycle(initialValue = emptyList())

    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var searchResults by remember { mutableStateOf<List<ScreenshotEntity>>(emptyList()) }
    val selectedIds = remember { mutableStateListOf<Long>() }

    BackHandler(onBack = onCancel)

    LaunchedEffect(searchQuery, allActive) {
        searchResults = if (searchQuery.isBlank()) {
            allActive
        } else {
            repository.searchActive(searchQuery)
        }
    }

    val availableCategories = remember(allActive) {
        allActive.mapNotNull { it.dynamicCategoryLabel }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key }
    }

    val wantsImagesOnly = mimeType?.startsWith("image/", ignoreCase = true) == true
    val wantsVideosOnly = mimeType?.startsWith("video/", ignoreCase = true) == true

    val filteredItems = remember(searchResults, selectedCategory, wantsImagesOnly, wantsVideosOnly) {
        searchResults.filter { item ->
            val matchesMime = when {
                wantsImagesOnly -> !item.isVideo
                wantsVideosOnly -> item.isVideo
                else -> true
            }
            val matchesCategory = selectedCategory == null ||
                item.dynamicCategoryLabel.equals(selectedCategory, ignoreCase = true)
            matchesMime && matchesCategory
        }
    }

    val titleText = when {
        allowMultiple && selectedIds.isNotEmpty() -> "${selectedIds.size} selected"
        wantsImagesOnly -> "Select photo"
        wantsVideosOnly -> "Select video"
        else -> "Select media"
    }

    fun finishWithSelection(items: List<ScreenshotEntity>) {
        val uris = items.mapNotNull { MediaClipboardHelper.resolveClipboardUri(context, it) }
        if (uris.isNotEmpty()) {
            onMediaPicked(uris)
        } else {
            onCancel()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = titleText,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onCancel,
                        modifier = Modifier.testTag("picker_cancel_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cancel selection"
                        )
                    }
                },
                actions = {
                    if (allowMultiple) {
                        Button(
                            onClick = {
                                val chosen = allActive.filter { it.id in selectedIds }
                                finishWithSelection(chosen)
                            },
                            enabled = selectedIds.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .testTag("picker_done_button")
                        ) {
                            Text(
                                text = if (selectedIds.isEmpty()) "Done" else "Done (${selectedIds.size})",
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
        ) {
            // OCR, tag, and visual label search bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(
                        text = "Search OCR text, labels, receipts, QR…",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear search"
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .testTag("picker_search_input")
            )

            // Dynamic AI category filter chips (only categories that actually exist in the gallery)
            if (availableCategories.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        FilterChip(
                            selected = selectedCategory == null,
                            onClick = { selectedCategory = null },
                            label = { Text("All") },
                            modifier = Modifier.testTag("picker_cat_all")
                        )
                    }
                    items(availableCategories) { categoryLabel ->
                        val isSelected = selectedCategory.equals(categoryLabel, ignoreCase = true)
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                selectedCategory = if (isSelected) null else categoryLabel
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
                                "picker_cat_${categoryLabel.lowercase().replace(Regex("[^a-z0-9]+"), "_")}"
                            )
                        )
                    }
                }
            }

            if (filteredItems.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PhotoLibrary,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(48.dp)
                        )
                        Text(
                            text = if (searchQuery.isNotBlank() || selectedCategory != null) {
                                "No matching media found"
                            } else {
                                "No indexed media available yet"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (searchQuery.isNotBlank() || selectedCategory != null) {
                                "Try a different keyword or clear the category filter."
                            } else {
                                "Open VaultShot to scan your device photos and screenshots."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val columns = if (maxWidth >= 600.dp) 4 else 3
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("picker_media_grid")
                    ) {
                        items(filteredItems, key = { it.id }) { item ->
                            val selectionOrder = selectedIds.indexOf(item.id)
                            val isSelected = selectionOrder >= 0

                            PickerGridTile(
                                item = item,
                                allowMultiple = allowMultiple,
                                isSelected = isSelected,
                                selectionNumber = if (isSelected) selectionOrder + 1 else null,
                                onClick = {
                                    if (!allowMultiple) {
                                        finishWithSelection(listOf(item))
                                    } else {
                                        if (isSelected) {
                                            selectedIds.remove(item.id)
                                        } else {
                                            selectedIds.add(item.id)
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickerGridTile(
    item: ScreenshotEntity,
    allowMultiple: Boolean,
    isSelected: Boolean,
    selectionNumber: Int?,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val borderColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(if (isSelected) 2.5.dp else 1.dp, borderColor),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag("picker_item_${item.id}")
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(item.previewUri)
                    .crossfade(true)
                    .build(),
                contentDescription = item.displayName,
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

            if (allowMultiple) {
                Surface(
                    shape = CircleShape,
                    color = if (isSelected) MaterialTheme.colorScheme.primary else Color(0x990A0F18),
                    border = BorderStroke(1.5.dp, Color.White),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(26.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (selectionNumber != null) {
                            Text(
                                text = selectionNumber.toString(),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else if (isSelected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "Selected",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            if (item.isVideo) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xCC0A0F18),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Video",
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
    }
}
