package com.example.ui.components

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.preferences.AiDefaults
import com.example.data.preferences.AiIndexingBatchSizeOption
import com.example.data.preferences.AiProviderMode
import com.example.data.preferences.OtherAiProviderPreset
import com.example.data.preferences.VaultSettingsState
import com.example.domain.ai.CloudAiConfig
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GuidedAiSetupBottomSheet(
    settings: VaultSettingsState,
    headline: String = "Connect Free AI in 30 Seconds",
    subtitle: String = "Bring your own free Google Gemini key (no credit card) or pick another provider. Your key stays strictly on this phone.",
    onTestAndSave: suspend (CloudAiConfig) -> Result<String>,
    onSaveOfflineOnly: suspend () -> Unit,
    onDismiss: () -> Unit,
    onConnected: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                Text(
                    text = headline,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            GuidedAiSetupWizard(
                settings = settings,
                defaultToGeminiWhenOffline = true,
                onTestAndSave = onTestAndSave,
                onSaveOfflineOnly = {
                    onSaveOfflineOnly()
                    onDismiss()
                },
                onConnectedSuccess = onConnected
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GuidedAiSetupWizard(
    settings: VaultSettingsState,
    onTestAndSave: suspend (CloudAiConfig) -> Result<String>,
    onSaveOfflineOnly: suspend () -> Unit,
    onConnectedSuccess: () -> Unit = {},
    onBatchSizeChanged: ((Int) -> Unit)? = null,
    defaultToGeminiWhenOffline: Boolean = false,
    settingsLoaded: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun resolveInitialMode(state: VaultSettingsState): AiProviderMode =
        if (defaultToGeminiWhenOffline && state.aiProviderMode == AiProviderMode.OFFLINE_ONLY) {
            AiProviderMode.GEMINI
        } else {
            state.aiProviderMode
        }

    fun resolveInitialBaseUrl(state: VaultSettingsState): String =
        state.aiCustomBaseUrl.trim().ifBlank {
            if (state.aiProviderMode == AiProviderMode.OTHER_PROVIDER) {
                state.otherAiProviderPreset.defaultBaseUrl
            } else {
                ""
            }
        }

    var selectedMode by remember { mutableStateOf(resolveInitialMode(settings)) }
    var selectedOtherPreset by remember { mutableStateOf(settings.otherAiProviderPreset) }
    var apiKey by remember { mutableStateOf(settings.aiApiKey) }
    var indexingModel by remember { mutableStateOf(settings.effectiveIndexingModel) }
    var askModel by remember { mutableStateOf(settings.effectiveAskModel) }
    var customBaseUrl by remember { mutableStateOf(resolveInitialBaseUrl(settings)) }
    var indexingBatchSize by remember { mutableStateOf(settings.aiIndexingBatchSize) }

    var showApiKey by rememberSaveable { mutableStateOf(false) }
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    var isTesting by remember { mutableStateOf(false) }
    var connectedMessage by remember {
        mutableStateOf(
            if (settings.isCloudAiConfigured && settings.aiConnectionVerified) {
                "Connected to ${settings.aiProviderDisplayLabel}"
            } else {
                null
            }
        )
    }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    // Hydrate local form state from persisted DataStore settings once loaded or updated externally
    LaunchedEffect(
        settingsLoaded,
        settings.aiProviderMode,
        settings.otherAiProviderPreset,
        settings.aiApiKey,
        settings.aiIndexingModel,
        settings.aiAskModel,
        settings.aiCustomBaseUrl,
        settings.aiIndexingBatchSize,
        settings.aiConnectionVerified
    ) {
        if (!settingsLoaded || isTesting) return@LaunchedEffect
        selectedMode = resolveInitialMode(settings)
        selectedOtherPreset = settings.otherAiProviderPreset
        apiKey = settings.aiApiKey
        indexingModel = settings.effectiveIndexingModel
        askModel = settings.effectiveAskModel
        customBaseUrl = resolveInitialBaseUrl(settings)
        indexingBatchSize = settings.aiIndexingBatchSize
        connectedMessage = if (settings.isCloudAiConfigured && settings.aiConnectionVerified) {
            "Connected to ${settings.aiProviderDisplayLabel}"
        } else {
            null
        }
    }

    fun applyModeDefaults(mode: AiProviderMode, preset: OtherAiProviderPreset) {
        when (mode) {
            AiProviderMode.GEMINI -> {
                indexingModel = AiDefaults.GEMINI_INDEXING_MODEL
                askModel = AiDefaults.GEMINI_ASK_MODEL
                customBaseUrl = ""
            }
            AiProviderMode.OTHER_PROVIDER -> {
                indexingModel = preset.defaultIndexingModel
                askModel = preset.defaultAskModel
                customBaseUrl = preset.defaultBaseUrl
            }
            AiProviderMode.OFFLINE_ONLY -> Unit
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Status pill when already connected
        if (connectedMessage != null && selectedMode != AiProviderMode.OFFLINE_ONLY) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFF1B5E20).copy(alpha = 0.16f),
                border = BorderStroke(1.dp, Color(0xFF4CAF50).copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_connected_badge")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "Connected",
                        tint = Color(0xFF4CAF50),
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Connected! $connectedMessage",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = Color(0xFF4CAF50)
                    )
                }
            }
        }

        // STEP 1: Pick a mode
        StepHeader(number = "1", title = "Pick your AI mode")

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AiProviderMode.entries.forEach { mode ->
                val isSelected = selectedMode == mode
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    },
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            selectedMode = mode
                            errorMessage = null
                            if (mode == AiProviderMode.OFFLINE_ONLY) {
                                connectedMessage = null
                                scope.launch { onSaveOfflineOnly() }
                            } else {
                                applyModeDefaults(mode, selectedOtherPreset)
                            }
                        }
                        .testTag("ai_mode_${mode.name.lowercase()}")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = {
                                selectedMode = mode
                                errorMessage = null
                                if (mode == AiProviderMode.OFFLINE_ONLY) {
                                    connectedMessage = null
                                    scope.launch { onSaveOfflineOnly() }
                                } else {
                                    applyModeDefaults(mode, selectedOtherPreset)
                                }
                            }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = mode.title,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = mode.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        if (selectedMode == AiProviderMode.OFFLINE_ONLY) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CloudOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "VaultShot stays 100% offline using on-device ML Kit OCR, image labels, and Room FTS4 search. Zero cloud AI requests are ever sent.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // STEP 2: Get your free key (Gemini) OR choose provider preset (Other Provider)
        AnimatedVisibility(
            visible = selectedMode == AiProviderMode.GEMINI,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                StepHeader(number = "2", title = "Get your free Google Gemini key")

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "1. Tap the button below & sign in with Google.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "2. Tap 'Create API key'.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "3. Copy it and come back here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        Spacer(modifier = Modifier.height(2.dp))

                        FilledTonalButton(
                            onClick = {
                                val intent = Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse(AiDefaults.GOOGLE_AI_STUDIO_KEYS_URL)
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                runCatching { context.startActivity(intent) }
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("open_google_ai_studio_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Open Google AI Studio",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = selectedMode == AiProviderMode.OTHER_PROVIDER,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StepHeader(number = "2", title = "Choose your AI provider")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OtherAiProviderPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = selectedOtherPreset == preset,
                            onClick = {
                                selectedOtherPreset = preset
                                applyModeDefaults(AiProviderMode.OTHER_PROVIDER, preset)
                                errorMessage = null
                                connectedMessage = null
                            },
                            label = { Text(preset.label) },
                            modifier = Modifier.testTag("ai_preset_${preset.name.lowercase()}")
                        )
                    }
                }
            }
        }

        // STEP 3: Connect (shown for Gemini & Other Provider)
        AnimatedVisibility(
            visible = selectedMode != AiProviderMode.OFFLINE_ONLY,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                StepHeader(number = "3", title = "Paste key & connect")

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = {
                            apiKey = it
                            errorMessage = null
                        },
                        label = { Text("API Key") },
                        placeholder = {
                            Text(
                                if (selectedMode == AiProviderMode.GEMINI) {
                                    "Paste your API key..."
                                } else {
                                    selectedOtherPreset.keyHint
                                }
                            )
                        },
                        singleLine = true,
                        visualTransformation = if (showApiKey) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Key,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        trailingIcon = {
                            IconButton(
                                onClick = { showApiKey = !showApiKey },
                                modifier = Modifier.testTag("toggle_api_key_visibility")
                            ) {
                                Icon(
                                    imageVector = if (showApiKey) {
                                        Icons.Rounded.VisibilityOff
                                    } else {
                                        Icons.Rounded.Visibility
                                    },
                                    contentDescription = if (showApiKey) "Hide key" else "Show key"
                                )
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ai_api_key_input")
                    )

                    FilledTonalButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val pasted = clipboard?.primaryClip?.getItemAt(0)
                                ?.coerceToText(context)
                                ?.toString()
                                ?.let { AiDefaults.sanitizeApiKey(it) }
                            if (!pasted.isNullOrBlank()) {
                                apiKey = pasted
                                errorMessage = null
                            } else {
                                errorMessage = "Clipboard is empty — copy your API key first."
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .height(54.dp)
                            .testTag("ai_paste_key_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentPaste,
                            contentDescription = "Paste API Key",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Paste")
                    }
                }

                if (errorMessage != null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = errorMessage.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }

                Button(
                    onClick = {
                        val cleanKey = AiDefaults.sanitizeApiKey(apiKey)
                        apiKey = cleanKey
                        if (cleanKey.isBlank()) {
                            errorMessage = "Paste your API key above before connecting."
                            return@Button
                        }
                        isTesting = true
                        errorMessage = null
                        val config = CloudAiConfig(
                            mode = selectedMode,
                            otherPreset = selectedOtherPreset,
                            apiKey = cleanKey,
                            indexingModel = indexingModel.trim(),
                            askModel = askModel.trim(),
                            customBaseUrl = customBaseUrl.trim(),
                            indexingBatchSizeOverride = indexingBatchSize
                        )
                        scope.launch {
                            val result = onTestAndSave(config)
                            isTesting = false
                            result.fold(
                                onSuccess = { msg ->
                                    connectedMessage = msg
                                    errorMessage = null
                                    onConnectedSuccess()
                                },
                                onFailure = { err ->
                                    connectedMessage = null
                                    errorMessage = err.message ?: "Could not connect. Check your API key and internet."
                                }
                            )
                        }
                    },
                    enabled = !isTesting && apiKey.isNotBlank(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("ai_test_connect_button")
                ) {
                    if (isTesting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Testing connection…")
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Test & Connect",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                // Collapsed Advanced Settings section
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showAdvanced = !showAdvanced }
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                                .testTag("ai_advanced_settings_toggle"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Advanced Settings",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Icon(
                                imageVector = if (showAdvanced) {
                                    Icons.Rounded.ExpandLess
                                } else {
                                    Icons.Rounded.ExpandMore
                                },
                                contentDescription = if (showAdvanced) "Collapse" else "Expand",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        AnimatedVisibility(visible = showAdvanced) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp)
                                    .padding(bottom = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedTextField(
                                    value = askModel,
                                    onValueChange = { askModel = it },
                                    label = { Text("Ask AI Model ID") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("ai_ask_model_input")
                                )

                                OutlinedTextField(
                                    value = indexingModel,
                                    onValueChange = { indexingModel = it },
                                    label = { Text("Fast Indexing Model ID") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("ai_indexing_model_input")
                                )

                                if (selectedMode == AiProviderMode.OTHER_PROVIDER) {
                                    OutlinedTextField(
                                        value = customBaseUrl,
                                        onValueChange = { customBaseUrl = it },
                                        label = { Text("Custom Base URL") },
                                        placeholder = { Text(selectedOtherPreset.defaultBaseUrl.ifBlank { "https://api.openai.com/v1" }) },
                                        singleLine = true,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("ai_custom_base_url_input")
                                    )
                                }

                                val effectiveDraftBaseUrl = if (selectedMode == AiProviderMode.GEMINI) {
                                    ""
                                } else {
                                    customBaseUrl.trim().ifBlank { selectedOtherPreset.defaultBaseUrl }
                                }
                                val effectiveDraftIndexModel = indexingModel.trim().ifBlank {
                                    if (selectedMode == AiProviderMode.GEMINI) {
                                        AiDefaults.GEMINI_INDEXING_MODEL
                                    } else {
                                        selectedOtherPreset.defaultIndexingModel
                                    }
                                }
                                val autoResolvedBatchSize = AiDefaults.resolveAutoIndexingBatchSize(
                                    baseUrl = effectiveDraftBaseUrl,
                                    indexingModel = effectiveDraftIndexModel
                                )

                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "Indexing Batch Size",
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = if (indexingBatchSize == AiIndexingBatchSizeOption.AUTO.value) {
                                            "Auto currently uses $autoResolvedBatchSize photos/batch for this provider and lowers automatically if a model rejects the batch."
                                        } else {
                                            "Manually sending $indexingBatchSize photo${if (indexingBatchSize == 1) "" else "s"} per indexing request."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        AiIndexingBatchSizeOption.entries.forEach { option ->
                                            FilterChip(
                                                selected = indexingBatchSize == option.value,
                                                onClick = {
                                                    indexingBatchSize = option.value
                                                    onBatchSizeChanged?.invoke(option.value)
                                                },
                                                label = { Text(option.label) },
                                                modifier = Modifier.testTag("ai_batch_size_${option.value}")
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    TextButton(
                                        onClick = {
                                            applyModeDefaults(selectedMode, selectedOtherPreset)
                                            indexingBatchSize = AiIndexingBatchSizeOption.AUTO.value
                                            onBatchSizeChanged?.invoke(AiIndexingBatchSizeOption.AUTO.value)
                                        }
                                    ) {
                                        Text("Reset to defaults")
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
private fun StepHeader(
    number: String,
    title: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.primary
        ) {
            Text(
                text = number,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
