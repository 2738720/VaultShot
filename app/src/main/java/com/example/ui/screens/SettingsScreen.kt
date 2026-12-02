package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.draw.clip
import com.example.BuildConfig
import com.example.R
import com.example.data.preferences.BackgroundIndexFrequency
import com.example.data.preferences.ExpiredHandlingMode
import com.example.data.preferences.TranslationEngineMode
import com.example.domain.media.MediaStoreScreenshotScanner
import com.example.ui.components.GuidedAiSetupWizard
import com.example.ui.components.IndexingBanner
import com.example.ui.components.PrivacyBadgePill
import com.example.ui.util.DateFormatters
import com.example.ui.viewmodel.SettingsViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onOpenTranslationLanguages: () -> Unit,
    onOpenMonitoredFolders: () -> Unit,
    onOpenArchived: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }

    var showAllPhotosWarning by remember { mutableStateOf(false) }
    var showReindexAllConfirm by remember { mutableStateOf(false) }

    fun checkBatteryUnrestricted(): Boolean {
        val pm = context.getSystemService(PowerManager::class.java)
        return pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    }

    var isBatteryUnrestricted by remember { mutableStateOf(checkBatteryUnrestricted()) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isBatteryUnrestricted = checkBatteryUnrestricted()
                viewModel.refreshInstalledTranslateLanguages()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    fun requestIgnoreBatteryOptimizations() {
        val directIntent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        )
        val launched = runCatching { context.startActivity(directIntent) }.isSuccess
        if (!launched) {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }.onFailure {
                viewModel.showMessage("Open Android Settings → Apps → VaultShot → Battery to allow unrestricted background use")
            }
        }
    }


    val mediaPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        viewModel.refreshPermissionState()
        if (results.values.any { it }) {
            viewModel.scanNow()
        }
    }

    val videoPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshPermissionState()
        if (granted) {
            viewModel.setIndexVideos(true)
            viewModel.showMessage("Video keyframe indexing enabled")
        } else {
            viewModel.setIndexVideos(false)
            viewModel.showMessage("Video access permission is required to index videos")
        }
    }

    fun onToggleVideos(enabled: Boolean) {
        if (!enabled) {
            viewModel.setIndexVideos(false)
            return
        }
        val videoPerm = MediaStoreScreenshotScanner.requiredVideoPermission()
        if (ContextCompat.checkSelfPermission(context, videoPerm) == PackageManager.PERMISSION_GRANTED) {
            viewModel.setIndexVideos(true)
        } else {
            videoPermissionLauncher.launch(videoPerm)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.scanNow()
    }

    fun scanWithPermission() {
        val perms = MediaStoreScreenshotScanner.requiredPermissionsFor(uiState.settings)
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            mediaPermissionLauncher.launch(missing.toTypedArray())
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.scanNow()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.refreshInstalledTranslateLanguages()
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier.widthIn(max = 600.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.tab_settings),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    PrivacyBadgePill(compact = true)
                }

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Private by Default",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Screenshots, ML Kit OCR, Room FTS4 search, and reminders run 100% on-device. Cloud AI is strictly opt-in using your own API key, and can be switched to Offline Only anytime.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "${uiState.totalIndexedCount} active • ${uiState.archivedCount} archived • Last scan: ${DateFormatters.formatTimestamp(uiState.settings.lastScanMillis)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                IndexingBanner(
                    progress = uiState.indexingProgress,
                    onCancel = { viewModel.cancelIndexing() }
                )

                Surface(
                    onClick = onOpenArchived,
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_archived_row")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Archive,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "Archived Photos",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (uiState.archivedCount > 0) {
                                    "${uiState.archivedCount} archived item${if (uiState.archivedCount == 1) "" else "s"} • View, restore, or delete"
                                } else {
                                    "0 archived items • View or restore archived photos"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = "Open Archived Photos",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                SettingsSectionCard(
                    title = "Media Sources",
                    icon = Icons.Rounded.PhotoLibrary
                ) {
                    val monitoredFoldersSubtitle = remember(
                        uiState.settings.useMonitoredFolders,
                        uiState.settings.monitoredBucketIds,
                        uiState.settings.monitoredFolderNames
                    ) {
                        if (uiState.settings.useMonitoredFolders) {
                            val names = uiState.settings.monitoredFolderNames.sorted()
                            val count = uiState.settings.monitoredBucketIds.size
                            when {
                                count == 0 -> "No folders selected — tap to pick folders"
                                names.size == 1 && names.first().contains("screenshot", ignoreCase = true) ->
                                    "Screenshots Only (${names.first()})"
                                names.isNotEmpty() ->
                                    "$count folder${if (count == 1) "" else "s"}: ${names.take(3).joinToString(", ")}" +
                                        if (names.size > 3) " +${names.size - 3}" else ""
                                else -> "$count folder${if (count == 1) "" else "s"} selected"
                            }
                        } else {
                            "Choose exact folders (Screenshots, Downloads, Camera…)"
                        }
                    }

                    Surface(
                        onClick = onOpenMonitoredFolders,
                        shape = RoundedCornerShape(12.dp),
                        color = if (uiState.settings.useMonitoredFolders) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                        border = BorderStroke(
                            1.dp,
                            if (uiState.settings.useMonitoredFolders) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .testTag("settings_monitored_folders_row")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FolderOpen,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = "Monitored Folders",
                                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = monitoredFoldersSubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = "Open Monitored Folders",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsSwitchRow(
                        title = "Screenshots",
                        subtitle = "Index images from your device Screenshots folder",
                        icon = Icons.Rounded.Screenshot,
                        checked = uiState.settings.indexScreenshots,
                        onCheckedChange = { viewModel.setIndexScreenshots(it) },
                        testTag = "switch_source_screenshots"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsSwitchRow(
                        title = "All Photos / Camera Roll",
                        subtitle = "Scan your entire photo library (initial indexing may take longer)",
                        icon = Icons.Rounded.PhotoLibrary,
                        checked = uiState.settings.indexAllPhotos,
                        onCheckedChange = { enabled ->
                            if (enabled) {
                                showAllPhotosWarning = true
                            } else {
                                viewModel.setIndexAllPhotos(false)
                            }
                        },
                        testTag = "switch_source_all_photos"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsSwitchRow(
                        title = "Videos (Smart Keyframe Indexing)",
                        subtitle = "Extracts a single 1s keyframe for OCR plus filename, duration & date",
                        icon = Icons.Rounded.VideoLibrary,
                        checked = uiState.settings.indexVideos,
                        onCheckedChange = { onToggleVideos(it) },
                        testTag = "switch_source_videos"
                    )
                }

                SettingsSectionCard(
                    title = "Background Indexing",
                    icon = Icons.Rounded.Schedule,
                    modifier = Modifier.testTag("background_indexing_section")
                ) {
                    SettingsSwitchRow(
                        title = "Auto-run in background",
                        subtitle = if (uiState.settings.autoIndexEnabled) {
                            "Periodically scans enabled sources via WorkManager"
                        } else {
                            "Paused — only scans when you tap Scan Media Now"
                        },
                        checked = uiState.settings.autoIndexEnabled,
                        onCheckedChange = { viewModel.setAutoIndex(it) },
                        testTag = "switch_auto_index"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(modifier = Modifier.height(10.dp))

                    val frequencyEnabled = uiState.settings.autoIndexEnabled
                    Text(
                        text = "Check frequency",
                        style = MaterialTheme.typography.titleSmall,
                        color = if (frequencyEnabled) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        }
                    )
                    Text(
                        text = "How often Android wakes VaultShot to index new items",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        BackgroundIndexFrequency.entries.forEach { freq ->
                            FilterChip(
                                selected = uiState.settings.indexFrequency == freq,
                                onClick = { viewModel.setIndexFrequency(freq) },
                                enabled = frequencyEnabled,
                                label = { Text(freq.label) },
                                modifier = Modifier.testTag("index_freq_${freq.name.lowercase()}")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingsSwitchRow(
                        title = "Only while charging",
                        subtitle = "Wait until your phone is plugged in before background indexing",
                        icon = Icons.Rounded.BatteryChargingFull,
                        checked = uiState.settings.chargeOnlyIndexing,
                        onCheckedChange = { viewModel.setChargeOnly(it) },
                        enabled = frequencyEnabled,
                        testTag = "switch_charging_only"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsSwitchRow(
                        title = "Pause on low battery",
                        subtitle = "Skip background indexing whenever device battery is low",
                        icon = Icons.Rounded.BatterySaver,
                        checked = uiState.settings.pauseOnLowBattery,
                        onCheckedChange = { viewModel.setPauseOnLowBattery(it) },
                        enabled = frequencyEnabled,
                        testTag = "switch_pause_low_battery"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = if (isBatteryUnrestricted) {
                                        Icons.Rounded.CheckCircle
                                    } else {
                                        Icons.Rounded.BatteryAlert
                                    },
                                    contentDescription = null,
                                    tint = if (isBatteryUnrestricted) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.tertiary
                                    },
                                    modifier = Modifier.size(20.dp)
                                )
                                Column {
                                    Text(
                                        text = "Battery Restriction",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = if (isBatteryUnrestricted) {
                                            "Android lets VaultShot index reliably in the background"
                                        } else {
                                            "System battery optimization may delay scheduled indexing"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            if (isBatteryUnrestricted) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                    ),
                                    modifier = Modifier.testTag("battery_unrestricted_badge")
                                ) {
                                    Text(
                                        text = "Unrestricted (Active)",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }

                        if (!isBatteryUnrestricted) {
                            OutlinedButton(
                                onClick = { requestIgnoreBatteryOptimizations() },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("remove_battery_restriction_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.BatteryAlert,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Remove Battery Restriction")
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsSwitchRow(
                        title = "Prompt Lockbox for Sensitive Items",
                        subtitle = "Offer to lock items containing passwords, 2FA, bank, or ID info",
                        icon = Icons.Rounded.Lock,
                        checked = uiState.settings.lockboxAutoPromptEnabled,
                        onCheckedChange = { viewModel.setLockboxAutoPrompt(it) },
                        testTag = "switch_lockbox_auto_prompt"
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = { scanWithPermission() },
                        enabled = !uiState.indexingProgress.isRunning,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("settings_scan_now_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DocumentScanner,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (uiState.hasMediaPermission) {
                                "Scan Media Now"
                            } else {
                                "Grant Media Access & Scan"
                            }
                        )
                    }
                }

                SettingsSectionCard(
                    title = "AI Assistant",
                    icon = Icons.Rounded.AutoAwesome,
                    modifier = Modifier.testTag("settings_ai_assistant_section")
                ) {
                    if (uiState.isSettingsLoaded) {
                        GuidedAiSetupWizard(
                            settings = uiState.settings,
                            settingsLoaded = uiState.isSettingsLoaded,
                            onTestAndSave = { config -> viewModel.testAndSaveCloudAi(config) },
                            onSaveOfflineOnly = { viewModel.saveOfflineOnlyAi() },
                            onBatchSizeChanged = { viewModel.setAiIndexingBatchSize(it) }
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 18.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.dp
                            )
                        }
                    }

                    if (uiState.settings.isCloudAiConfigured) {
                        Spacer(modifier = Modifier.height(14.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Spacer(modifier = Modifier.height(8.dp))

                        SettingsSwitchRow(
                            title = "Smart AI Indexing",
                            subtitle = "Opt-in: sends tiny compressed thumbnails (max 384px) & OCR snippets to ${uiState.settings.aiProviderDisplayLabel} for smarter summaries & tags. Turn off anytime to stay 100% offline.",
                            icon = Icons.Rounded.AutoAwesome,
                            checked = uiState.settings.smartAiIndexingEnabled,
                            onCheckedChange = { viewModel.setSmartAiIndexingEnabled(it) },
                            testTag = "switch_smart_ai_indexing"
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        val totalCount = uiState.totalIndexedCount
                        val aiCount = uiState.aiIndexedCount.coerceAtMost(totalCount)
                        val progressFraction = if (totalCount > 0) {
                            (aiCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "AI Indexed: $aiCount / $totalCount",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.testTag("settings_ai_indexed_progress_text")
                                    )
                                    if (uiState.cloudAiIndexStatus.isRunning) {
                                        Text(
                                            text = "Running…",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    } else if (totalCount > 0 && uiState.unindexedAiCount == 0) {
                                        Text(
                                            text = "Complete",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }

                                LinearProgressIndicator(
                                    progress = { progressFraction },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                )

                                if (uiState.cloudAiIndexStatus.statusMessage.isNotBlank()) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (uiState.cloudAiIndexStatus.rateLimitPaused) {
                                            Icon(
                                                imageVector = Icons.Rounded.WarningAmber,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.tertiary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        Text(
                                            text = uiState.cloudAiIndexStatus.statusMessage,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (uiState.cloudAiIndexStatus.rateLimitPaused) {
                                                MaterialTheme.colorScheme.tertiary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                }

                                uiState.cloudAiIndexStatus.errorMessage?.let { err ->
                                    Text(
                                        text = err,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }

                                if (uiState.cloudAiIndexStatus.isRunning) {
                                    OutlinedButton(
                                        onClick = { viewModel.cancelCloudAiIndexing() },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("settings_pause_cloud_ai_index_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Pause,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Pause / Cancel Indexing")
                                    }
                                } else {
                                    FilledTonalButton(
                                        onClick = { viewModel.startCloudAiIndexing() },
                                        enabled = uiState.unindexedAiCount > 0,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("settings_index_unindexed_ai_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.PlayArrow,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = when {
                                                uiState.unindexedAiCount == 0 && totalCount > 0 ->
                                                    "All Photos AI Indexed"
                                                uiState.cloudAiIndexStatus.rateLimitPaused ->
                                                    "Resume AI Indexing (${uiState.unindexedAiCount} left)"
                                                else ->
                                                    "Index Unindexed Photos with AI (${uiState.unindexedAiCount})"
                                            }
                                        )
                                    }

                                    if (totalCount > 0) {
                                        OutlinedButton(
                                            onClick = { showReindexAllConfirm = true },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                                .testTag("settings_reindex_all_ai_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Refresh,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Re-index All Photos")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                SettingsSectionCard(
                    title = "Translation",
                    icon = Icons.Rounded.Translate
                ) {
                    val count = uiState.installedTranslateLanguagesCount
                    val mb = count * 30
                    val summaryLine = if (count > 0) {
                        "$count offline pack${if (count == 1) "" else "s"} installed • ~$mb MB"
                    } else {
                        "0 offline packs installed • ~30 MB per pack"
                    }

                    Text(
                        text = "Translation Engine",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TranslationEngineMode.entries.forEach { engineMode ->
                            val isSelected = uiState.settings.translationEngineMode == engineMode
                            Surface(
                                onClick = { viewModel.setTranslationEngineMode(engineMode) },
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
                                    .testTag("translation_engine_${engineMode.name.lowercase()}")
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
                                        onClick = { viewModel.setTranslationEngineMode(engineMode) }
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = engineMode.label,
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontWeight = FontWeight.SemiBold
                                            ),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = engineMode.subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = "Manage offline ML Kit language packs for airplane mode or on-device translation. Zero packs are bundled inside the APK.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        onClick = onOpenTranslationLanguages,
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("open_translation_languages_button")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Translate,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column {
                                    Text(
                                        text = "Offline Language Packs (ML Kit)",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = summaryLine,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = "Open Translation Languages",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                SettingsSectionCard(
                    title = "Deadlines & Expired Items",
                    icon = Icons.Rounded.DeleteSweep
                ) {
                    Text(
                        text = "Default Reminder Lead Time",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(24, 48).forEach { hours ->
                            FilterChip(
                                selected = uiState.settings.defaultReminderLeadHours == hours,
                                onClick = { viewModel.setDefaultReminderLeadHours(hours) },
                                label = { Text("$hours hours before") }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "When Screenshots Expire",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    ExpiredHandlingMode.entries.forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = uiState.settings.expiredHandlingMode == mode,
                                onClick = { viewModel.setExpiredHandlingMode(mode) },
                                modifier = Modifier.testTag("expired_mode_${mode.name.lowercase()}")
                            )
                            Column(modifier = Modifier.padding(start = 6.dp)) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = mode.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                SettingsSectionCard(
                    title = "Appearance",
                    icon = Icons.Rounded.Palette
                ) {
                    SettingsSwitchRow(
                        title = "Dark Mode",
                        subtitle = "Crisp Obsidian Vault dark theme",
                        icon = Icons.Rounded.DarkMode,
                        checked = uiState.settings.darkModeEnabled,
                        onCheckedChange = { viewModel.setDarkMode(it) },
                        testTag = "switch_dark_mode"
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        SettingsSwitchRow(
                            title = "Dynamic Color (Material You)",
                            subtitle = "Adapt VaultShot accents to your device wallpaper",
                            checked = uiState.settings.dynamicColorEnabled,
                            onCheckedChange = { viewModel.setDynamicColor(it) },
                            testTag = "switch_dynamic_color"
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsSwitchRow(
                        title = "Floating Bottom Bar",
                        subtitle = "Float the navigation bar as a compact pill over your gallery",
                        checked = uiState.settings.floatingBottomBarEnabled,
                        onCheckedChange = { viewModel.setFloatingBottomBarEnabled(it) },
                        testTag = "switch_floating_bottom_bar"
                    )
                }

                SettingsSectionCard(
                    title = "About & Updates",
                    icon = Icons.Rounded.SystemUpdate,
                    modifier = Modifier.testTag("settings_about_updates_section")
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Installed Version",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "GitHub Releases • ${Build.SUPPORTED_ABIS.firstOrNull() ?: "Android"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                            )
                        ) {
                            Text(
                                text = "v${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .padding(horizontal = 12.dp, vertical = 5.dp)
                                    .testTag("settings_installed_version_badge")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingsSwitchRow(
                        title = "Automatically check for updates",
                        subtitle = if (uiState.settings.autoCheckUpdates) {
                            "Checks GitHub Releases on launch for newer VaultShot versions"
                        } else {
                            "Off — VaultShot makes zero network requests to GitHub"
                        },
                        icon = Icons.Rounded.Update,
                        checked = uiState.settings.autoCheckUpdates,
                        onCheckedChange = { viewModel.setAutoCheckUpdates(it) },
                        testTag = "switch_auto_check_updates"
                    )

                    if (uiState.settings.skippedUpdateVersion.isNotBlank()) {
                        Text(
                            text = "Skipped auto-prompt for v${uiState.settings.skippedUpdateVersion} (manual checks still show it)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    } else {
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    FilledTonalButton(
                        onClick = { viewModel.checkForUpdatesManually() },
                        enabled = !uiState.isCheckingForUpdates,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("settings_check_updates_button")
                    ) {
                        if (uiState.isCheckingForUpdates) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Checking GitHub Releases…")
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.SystemUpdate,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Check for Updates (v${BuildConfig.VERSION_NAME})")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp + com.example.ui.navigation.LocalBottomNavContentPadding.current))
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp + com.example.ui.navigation.LocalBottomNavContentPadding.current)
        )
    }

    if (showAllPhotosWarning) {
        AlertDialog(
            onDismissRequest = { showAllPhotosWarning = false },
            title = { Text("Index All Photos?") },
            text = {
                Text(
                    "Scanning your entire Camera Roll runs 100% on-device, so initial indexing may take longer if you have thousands of photos. Consider enabling \"Index Only While Charging\" to save battery."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showAllPhotosWarning = false
                        viewModel.setIndexAllPhotos(true)
                        val neededPerms = MediaStoreScreenshotScanner.requiredPermissionsFor(
                            uiState.settings.copy(indexAllPhotos = true)
                        )
                        val missing = neededPerms.filter {
                            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                        }
                        if (missing.isNotEmpty()) {
                            mediaPermissionLauncher.launch(missing.toTypedArray())
                        }
                    },
                    modifier = Modifier.testTag("confirm_enable_all_photos_button")
                ) {
                    Text("Enable All Photos")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAllPhotosWarning = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showReindexAllConfirm) {
        AlertDialog(
            onDismissRequest = { showReindexAllConfirm = false },
            title = { Text("Re-index All Photos?") },
            text = {
                Text(
                    "This will clear existing AI summaries, tags, dynamic categories, and stale deadline flags across your gallery, then run a fresh Smart AI Indexing pass using ${uiState.settings.aiProviderDisplayLabel} (${uiState.settings.effectiveIndexingModel})."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showReindexAllConfirm = false
                        viewModel.reindexAllPhotosWithAi()
                    },
                    modifier = Modifier.testTag("confirm_reindex_all_ai_button")
                ) {
                    Text("Re-index All")
                }
            },
            dismissButton = {
                TextButton(onClick = { showReindexAllConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
    icon: ImageVector? = null,
    enabled: Boolean = true
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (enabled) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                    },
                    modifier = Modifier.size(20.dp)
                )
            }
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (enabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                    }
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (enabled) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                    }
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            modifier = Modifier.testTag(testTag)
        )
    }
}
