package com.vaultshot.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vaultshot.app.domain.translate.DetectedOcrBlock
import com.vaultshot.app.domain.translate.SupportedLanguage
import com.vaultshot.app.domain.translate.TranslateLanguageCatalog
import com.vaultshot.app.domain.translate.TranslatedBlock
import com.vaultshot.app.domain.translate.TranslatedOverlayRenderer
import com.vaultshot.app.ui.components.StructuredMarkdownDocument
import com.vaultshot.app.ui.components.formatStructuredMarkdownForClipboard
import com.vaultshot.app.ui.theme.SafeExpiryColor
import com.vaultshot.app.ui.viewmodel.SmartTranslateViewModel
import kotlin.math.min
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class LanguagePickerTarget {
    SOURCE,
    TARGET
}

private enum class TranslateViewMode {
    IMAGE,
    TEXT
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartTranslateScreen(
    viewModel: SmartTranslateViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var isPeekingOriginal by remember { mutableStateOf(false) }
    var activePicker by remember { mutableStateOf<LanguagePickerTarget?>(null) }
    var viewMode by rememberSaveable { mutableStateOf(TranslateViewMode.IMAGE) }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    fun copyTextToClipboard(text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Translated text", text))
        viewModel.showMessage("Translated text copied")
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF06090F))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // Compact Top Language Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier.testTag("translate_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White
                    )
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xFF131926),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Surface(
                            onClick = { activePicker = LanguagePickerTarget.SOURCE },
                            shape = RoundedCornerShape(999.dp),
                            color = Color.Transparent,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 40.dp)
                                .testTag("translate_source_lang_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = uiState.sourceLanguageLabel,
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = "Choose source language",
                                    tint = Color.White.copy(alpha = 0.7f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }

                        IconButton(
                            onClick = { viewModel.swapLanguages() },
                            modifier = Modifier
                                .size(38.dp)
                                .testTag("translate_swap_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SwapHoriz,
                                contentDescription = "Swap languages",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        Surface(
                            onClick = { activePicker = LanguagePickerTarget.TARGET },
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 40.dp)
                                .testTag("translate_target_lang_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = uiState.targetLanguageLabel,
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = "Choose target language",
                                    tint = Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Segmented Image / Text View Toggle
            TranslateViewModeToggle(
                selectedMode = viewMode,
                onSelectMode = { mode ->
                    viewMode = mode
                    if (mode == TranslateViewMode.TEXT) {
                        isPeekingOriginal = false
                        viewModel.selectBlock(null)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            )

            if (viewMode == TranslateViewMode.TEXT) {
                TranslateFullTextView(
                    translatedBlocks = uiState.translatedBlocks,
                    detectedBlocks = uiState.detectedBlocks,
                    structuredTranslatedText = uiState.structuredTranslatedText,
                    isLoadingStructuredText = uiState.isLoadingStructuredText,
                    isStructuredTextFromAi = uiState.isStructuredTextFromAi,
                    structuredTextProviderLabel = uiState.structuredTextProviderLabel,
                    sourceName = TranslateLanguageCatalog.displayNameFor(uiState.sourceLang),
                    targetName = TranslateLanguageCatalog.displayNameFor(uiState.targetLang),
                    isSameLanguage = uiState.isSameLanguage,
                    isBusy = uiState.isBusy,
                    statusMessage = uiState.statusMessage,
                    onCopyAll = { fullText -> copyTextToClipboard(fullText) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            } else {
                // Main Image + Seamless Translated Overlay Viewport
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                val density = LocalDensity.current
                val boxWidthPx = with(density) { maxWidth.toPx() }
                val boxHeightPx = with(density) { maxHeight.toPx() }

                val sourceBitmap = uiState.sourceBitmap
                val activeBitmap = when {
                    isPeekingOriginal -> sourceBitmap
                    uiState.renderedBitmap != null -> uiState.renderedBitmap
                    else -> sourceBitmap
                }

                if (uiState.errorMessage != null && sourceBitmap == null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Translate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            text = uiState.errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White
                        )
                    }
                } else if (activeBitmap != null && sourceBitmap != null) {
                    val bmpW = sourceBitmap.width.toFloat().coerceAtLeast(1f)
                    val bmpH = sourceBitmap.height.toFloat().coerceAtLeast(1f)
                    val fitScale = min(boxWidthPx / bmpW, boxHeightPx / bmpH)
                    val drawnW = bmpW * fitScale
                    val drawnH = bmpH * fitScale
                    val offsetX = (boxWidthPx - drawnW) / 2f
                    val offsetY = (boxHeightPx - drawnH) / 2f

                    val imageBitmap = remember(activeBitmap) { activeBitmap.asImageBitmap() }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(
                                uiState.translatedBlocks,
                                fitScale,
                                offsetX,
                                offsetY,
                                uiState.renderedBitmap != null
                            ) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    var didPeek = false
                                    val peekJob = scope.launch {
                                        delay(180L)
                                        if (uiState.renderedBitmap != null) {
                                            didPeek = true
                                            isPeekingOriginal = true
                                        }
                                    }

                                    while (true) {
                                        val event = awaitPointerEvent()
                                        if (event.changes.none { it.pressed }) {
                                            break
                                        }
                                    }

                                    peekJob.cancel()
                                    if (didPeek) {
                                        isPeekingOriginal = false
                                    } else {
                                        val tapImgX = ((down.position.x - offsetX) / fitScale).toInt()
                                        val tapImgY = ((down.position.y - offsetY) / fitScale).toInt()
                                        val hit = findTappedBlock(
                                            blocks = uiState.translatedBlocks,
                                            imgX = tapImgX,
                                            imgY = tapImgY
                                        )
                                        viewModel.selectBlock(hit)
                                    }
                                }
                            }
                            .testTag("translate_image_canvas")
                    ) {
                        Image(
                            bitmap = imageBitmap,
                            contentDescription = if (isPeekingOriginal) {
                                "Original image preview"
                            } else {
                                "Translated image overlay"
                            },
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )

                        // Highlight ring on tapped block
                        val selected = uiState.selectedBlock
                        if (selected != null && !isPeekingOriginal) {
                            val highlightColor = MaterialTheme.colorScheme.primary
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val r = selected.boundingBox
                                val left = offsetX + r.left * fitScale - 4f
                                val top = offsetY + r.top * fitScale - 4f
                                val width = r.width() * fitScale + 8f
                                val height = r.height() * fitScale + 8f
                                drawRoundRect(
                                    color = highlightColor.copy(alpha = 0.16f),
                                    topLeft = Offset(left, top),
                                    size = Size(width, height),
                                    cornerRadius = CornerRadius(12f, 12f)
                                )
                                drawRoundRect(
                                    color = highlightColor,
                                    topLeft = Offset(left, top),
                                    size = Size(width, height),
                                    cornerRadius = CornerRadius(12f, 12f),
                                    style = Stroke(width = 3.dp.toPx())
                                )
                            }
                        }
                    }

                    // Peek Original badge
                    androidx.compose.animation.AnimatedVisibility(
                        visible = isPeekingOriginal,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 10.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color(0xE6111827),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Visibility,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Peeking Original",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color.White
                                )
                            }
                        }
                    }

                    // Downloading / Translating status overlay pill
                    androidx.compose.animation.AnimatedVisibility(
                        visible = uiState.isBusy,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 12.dp, start = 16.dp, end = 16.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = Color(0xE6111827),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                            modifier = Modifier.testTag("translate_status_pill")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Column {
                                    Text(
                                        text = uiState.statusMessage,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Color.White
                                    )
                                    if (uiState.isDownloadingModel) {
                                        Text(
                                            text = "Saved locally for instant offline use next time",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White.copy(alpha = 0.72f)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Same-language or interaction hint pill at bottom of canvas
                    androidx.compose.animation.AnimatedVisibility(
                        visible = !uiState.isBusy && uiState.selectedBlock == null && !isPeekingOriginal,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 10.dp, start = 16.dp, end = 16.dp)
                    ) {
                        val hintText = when {
                            uiState.detectedBlocks.isEmpty() -> "No readable text found in this image"
                            uiState.isSameLanguage ->
                                "Same language (${uiState.targetLanguageLabel}) — tap target above to translate"
                            else -> "Hold image to peek original • Tap any block to compare"
                        }
                        Surface(
                            onClick = {
                                if (uiState.isSameLanguage) {
                                    activePicker = LanguagePickerTarget.TARGET
                                }
                            },
                            shape = RoundedCornerShape(999.dp),
                            color = Color(0xCC0D131F),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f))
                        ) {
                            Text(
                                text = hintText,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.88f),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                            )
                        }
                    }

                    // Floating Original vs. Translated Tooltip Card
                    androidx.compose.animation.AnimatedVisibility(
                        visible = uiState.selectedBlock != null && !isPeekingOriginal,
                        enter = slideInVertically { it / 2 } + fadeIn(),
                        exit = slideOutVertically { it / 2 } + fadeOut(),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 10.dp, vertical = 10.dp)
                    ) {
                        uiState.selectedBlock?.let { block ->
                            BlockCompareTooltipCard(
                                block = block,
                                sourceName = TranslateLanguageCatalog.displayNameFor(uiState.sourceLang),
                                targetName = TranslateLanguageCatalog.displayNameFor(uiState.targetLang),
                                onCopyTranslated = { copyTextToClipboard(block.translatedText) },
                                onDismiss = { viewModel.selectBlock(null) }
                            )
                        }
                    }
                } else {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }
            }

            // Bottom Export Action Bar: Copy Image, Share, Save Copy
            Surface(
                color = Color(0xFF0E1420),
                border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.1f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val canExport = uiState.sourceBitmap != null && !uiState.isBusy && !uiState.isExporting

                    OutlinedButton(
                        onClick = { viewModel.copyTranslatedImage() },
                        enabled = canExport,
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("translate_copy_image_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "Copy Image",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Button(
                        onClick = {
                            viewModel.shareTranslatedImage { shareUri ->
                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "image/jpeg"
                                    putExtra(Intent.EXTRA_STREAM, shareUri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(
                                    Intent.createChooser(shareIntent, "Share translated image")
                                )
                            }
                        },
                        enabled = canExport,
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("translate_share_button")
                    ) {
                        if (uiState.isExporting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Share",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1
                            )
                        }
                    }

                    FilledTonalButton(
                        onClick = { viewModel.saveTranslatedCopy() },
                        enabled = canExport,
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("translate_save_copy_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "Save Copy",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 78.dp)
        )
    }

    activePicker?.let { pickerTarget ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        LanguagePickerBottomSheet(
            title = if (pickerTarget == LanguagePickerTarget.SOURCE) {
                "Source Language"
            } else {
                "Translate To"
            },
            selectedCode = if (pickerTarget == LanguagePickerTarget.SOURCE) {
                uiState.sourceLang
            } else {
                uiState.targetLang
            },
            languages = uiState.supportedLanguages,
            downloadedCodes = uiState.downloadedLanguageCodes,
            sheetState = sheetState,
            onSelect = { code ->
                if (pickerTarget == LanguagePickerTarget.SOURCE) {
                    viewModel.selectSourceLanguage(code)
                } else {
                    viewModel.selectTargetLanguage(code)
                }
                activePicker = null
            },
            onDismiss = { activePicker = null }
        )
    }
}

private fun findTappedBlock(
    blocks: List<TranslatedBlock>,
    imgX: Int,
    imgY: Int
): TranslatedBlock? {
    val tapPad = 18
    return blocks
        .filter { block ->
            val r = block.boundingBox
            imgX >= (r.left - tapPad) &&
                imgX <= (r.right + tapPad) &&
                imgY >= (r.top - tapPad) &&
                imgY <= (r.bottom + tapPad)
        }
        .minByOrNull { it.boundingBox.width().toLong() * it.boundingBox.height().toLong() }
}

@Composable
private fun TranslateViewModeToggle(
    selectedMode: TranslateViewMode,
    onSelectMode: (TranslateViewMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = Color(0xFF131926),
        modifier = modifier
            .height(48.dp)
            .testTag("translate_view_mode_toggle")
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val imageSelected = selectedMode == TranslateViewMode.IMAGE
            Surface(
                onClick = { onSelectMode(TranslateViewMode.IMAGE) },
                shape = RoundedCornerShape(999.dp),
                color = if (imageSelected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    Color.Transparent
                },
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .testTag("translate_mode_image")
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Image,
                        contentDescription = null,
                        tint = if (imageSelected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            Color.White.copy(alpha = 0.72f)
                        },
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Image",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (imageSelected) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = if (imageSelected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            Color.White.copy(alpha = 0.78f)
                        }
                    )
                }
            }

            val textSelected = selectedMode == TranslateViewMode.TEXT
            Surface(
                onClick = { onSelectMode(TranslateViewMode.TEXT) },
                shape = RoundedCornerShape(999.dp),
                color = if (textSelected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    Color.Transparent
                },
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .testTag("translate_mode_text")
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Notes,
                        contentDescription = null,
                        tint = if (textSelected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            Color.White.copy(alpha = 0.72f)
                        },
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Text",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (textSelected) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = if (textSelected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            Color.White.copy(alpha = 0.78f)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun TranslateFullTextView(
    translatedBlocks: List<TranslatedBlock>,
    detectedBlocks: List<DetectedOcrBlock>,
    structuredTranslatedText: String?,
    isLoadingStructuredText: Boolean,
    isStructuredTextFromAi: Boolean,
    structuredTextProviderLabel: String?,
    sourceName: String,
    targetName: String,
    isSameLanguage: Boolean,
    isBusy: Boolean,
    statusMessage: String,
    onCopyAll: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var showOriginal by rememberSaveable { mutableStateOf(false) }

    val compactFallbackText = remember(translatedBlocks, detectedBlocks) {
        if (translatedBlocks.isNotEmpty()) {
            TranslatedOverlayRenderer.formatBlocksAsCompactParagraphs(
                blocks = translatedBlocks,
                useOriginalText = false
            )
        } else if (detectedBlocks.isNotEmpty()) {
            val asTranslated = detectedBlocks.map { block ->
                TranslatedBlock(
                    id = block.id,
                    originalText = block.originalText,
                    translatedText = block.originalText,
                    boundingBox = block.boundingBox,
                    sampledBgColor = block.sampledBgColor,
                    textColor = block.textColor,
                    estimatedLineHeightPx = block.estimatedLineHeightPx
                )
            }
            TranslatedOverlayRenderer.formatBlocksAsCompactParagraphs(
                blocks = asTranslated,
                useOriginalText = true
            )
        } else {
            ""
        }
    }

    val compactOriginalText = remember(translatedBlocks, detectedBlocks) {
        if (translatedBlocks.isNotEmpty()) {
            TranslatedOverlayRenderer.formatBlocksAsCompactParagraphs(
                blocks = translatedBlocks,
                useOriginalText = true
            )
        } else {
            compactFallbackText
        }
    }

    val useStructuredAiView = !isSameLanguage &&
        !showOriginal &&
        isStructuredTextFromAi &&
        !structuredTranslatedText.isNullOrBlank()

    val clipboardText = remember(
        useStructuredAiView,
        structuredTranslatedText,
        showOriginal,
        compactOriginalText,
        compactFallbackText
    ) {
        when {
            showOriginal -> compactOriginalText
            useStructuredAiView -> formatStructuredMarkdownForClipboard(structuredTranslatedText.orEmpty())
            else -> compactFallbackText
        }
    }

    val hasAnyContent = useStructuredAiView || compactFallbackText.isNotEmpty()

    Box(
        modifier = modifier
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("translate_full_text_view")
    ) {
        when {
            (isBusy || isLoadingStructuredText) && !hasAnyContent -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    Text(
                        text = if (isLoadingStructuredText) {
                            "Formatting structured translation…"
                        } else {
                            statusMessage
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.8f)
                    )
                }
            }

            !hasAnyContent -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Translate,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = "No readable text found in this image",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.8f)
                    )
                }
            }

            else -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isSameLanguage) sourceName else "$sourceName → $targetName",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = when {
                                    showOriginal -> "Original text • Long-press to select"
                                    useStructuredAiView && !structuredTextProviderLabel.isNullOrBlank() ->
                                        "Formatted by $structuredTextProviderLabel • Select to copy"
                                    useStructuredAiView ->
                                        "Structured translation • Select to copy"
                                    else ->
                                        "Long-press text to select"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.62f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (!isSameLanguage && translatedBlocks.isNotEmpty()) {
                                FilterChip(
                                    selected = showOriginal,
                                    onClick = { showOriginal = !showOriginal },
                                    label = {
                                        Text(
                                            text = "Original",
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    },
                                    shape = RoundedCornerShape(999.dp),
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = Color(0xFF131926),
                                        labelColor = Color.White.copy(alpha = 0.82f),
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    ),
                                    border = null,
                                    modifier = Modifier.testTag("translate_text_show_original_chip")
                                )
                            }

                            FilledTonalButton(
                                onClick = { onCopyAll(clipboardText) },
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .testTag("translate_text_copy_all_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Copy All",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = Color(0xFF131926),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (isLoadingStructuredText && !showOriginal && !isSameLanguage && !useStructuredAiView) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "Formatting structured layout with AI…",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = Color.White.copy(alpha = 0.85f)
                                        )
                                    }
                                }
                            }

                            SelectionContainer {
                                when {
                                    useStructuredAiView -> {
                                        StructuredMarkdownDocument(
                                            markdown = structuredTranslatedText.orEmpty(),
                                            modifier = Modifier.testTag("translate_structured_text_content")
                                        )
                                    }

                                    showOriginal && !isSameLanguage -> {
                                        Text(
                                            text = compactOriginalText,
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontSize = 15.sp,
                                                lineHeight = 22.sp
                                            ),
                                            color = Color.White.copy(alpha = 0.92f),
                                            modifier = Modifier.testTag("translate_original_text_content")
                                        )
                                    }

                                    else -> {
                                        Text(
                                            text = compactFallbackText,
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontSize = 15.sp,
                                                lineHeight = 22.sp
                                            ),
                                            color = Color.White.copy(alpha = 0.94f),
                                            modifier = Modifier.testTag("translate_full_text_content")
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
}

@Composable
private fun BlockCompareTooltipCard(
    block: TranslatedBlock,
    sourceName: String,
    targetName: String,
    onCopyTranslated: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color(0xF2121824),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        shadowElevation = 10.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("translate_block_tooltip")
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
                    text = "$sourceName → $targetName",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(28.dp)
                        .testTag("translate_tooltip_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close comparison tooltip",
                        tint = Color.White.copy(alpha = 0.75f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "ORIGINAL",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.55f)
                )
                Text(
                    text = block.originalText,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.82f),
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "TRANSLATED",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = block.translatedText,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                FilledTonalButton(
                    onClick = onCopyTranslated,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .heightIn(min = 42.dp)
                        .testTag("translate_tooltip_copy_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("Copy", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LanguagePickerBottomSheet(
    title: String,
    selectedCode: String,
    languages: List<SupportedLanguage>,
    downloadedCodes: Set<String>,
    sheetState: androidx.compose.material3.SheetState,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    val filtered = remember(searchQuery, languages) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            languages
        } else {
            languages.filter {
                it.displayName.contains(q, ignoreCase = true) ||
                    it.nativeName.contains(q, ignoreCase = true) ||
                    it.mlKitCode.equals(q, ignoreCase = true)
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search 59 offline languages…") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("translate_lang_search_input")
            )

            Spacer(modifier = Modifier.height(10.dp))

            LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(
                    items = filtered,
                    key = { it.mlKitCode }
                ) { lang ->
                    val isSelected = lang.mlKitCode == selectedCode
                    val isDownloaded = lang.mlKitCode in downloadedCodes || lang.mlKitCode == "en"

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                } else {
                                    Color.Transparent
                                }
                            )
                            .clickable { onSelect(lang.mlKitCode) }
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                            .testTag("translate_lang_option_${lang.mlKitCode}"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = lang.displayName,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (!lang.nativeName.equals(lang.displayName, ignoreCase = true)) {
                                Text(
                                    text = lang.nativeName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isDownloaded) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = SafeExpiryColor.copy(alpha = 0.16f)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.OfflinePin,
                                            contentDescription = "Downloaded offline",
                                            tint = SafeExpiryColor,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Text(
                                            text = "Offline",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = SafeExpiryColor
                                        )
                                    }
                                }
                            }

                            if (isSelected) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = "Selected",
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(14.dp)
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
}
