package com.vaultshot.app.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Screenshot
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vaultshot.app.BuildConfig
import com.vaultshot.app.R
import com.vaultshot.app.data.preferences.BackgroundIndexFrequency
import com.vaultshot.app.data.preferences.ExpiredHandlingMode
import com.vaultshot.app.data.preferences.TranslationEngineMode
import com.vaultshot.app.domain.media.MediaStoreScreenshotScanner
import com.vaultshot.app.ui.components.GuidedAiSetupWizard
import com.vaultshot.app.ui.components.IndexingBanner
import com.vaultshot.app.ui.util.DateFormatters
import com.vaultshot.app.ui.viewmodel.SettingsViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onOpenTranslationLanguages: () -> Unit,
    onOpenMonitoredFolders: () -> Unit,
    onOpenArchived: () -> Unit,
    onOpenTrash: () -> Unit = {},
    onOpenSpaceSaver: () -> Unit = {},
    onOpenCloudBackup: () -> Unit = {},
    onOpenSmartCleanup: () -> Unit = {},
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
            viewModel.showMessage("Video indexing enabled")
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
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Text(
                    text = stringResource(R.string.tab_settings),
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                )

                IndexingBanner(
                    progress = uiState.indexingProgress,
                    onCancel = { viewModel.cancelIndexing() }
                )

                // Library & Storage quick access
                SettingsGroup(title = "Library & Storage") {
                    SettingsNavRow(
                        title = stringResource(R.string.smart_cleanup_title),
                        subtitle = if (uiState.smartCleanupCount > 0) {
                            "${uiState.smartCleanupCount} item${if (uiState.smartCleanupCount == 1) "" else "s"} • ${DateFormatters.formatStorageMb(uiState.smartCleanupReclaimableBytes)} reclaimable"
                        } else {
                            "Find expired codes, duplicates & throwaway screenshots"
                        },
                        icon = Icons.Rounded.CleaningServices,
                        onClick = onOpenSmartCleanup,
                        testTag = "settings_smart_cleanup_row",
                        badgeCount = uiState.smartCleanupCount
                    )
                    SettingsListDivider()
                    SettingsNavRow(
                        title = "Space Saver",
                        subtitle = if (uiState.spaceSaverCandidateCount > 0) {
                            "Save ~${DateFormatters.formatStorageMb(uiState.spaceSaverEstimatedSavingsBytes)} across ${uiState.spaceSaverCandidateCount} ${if (uiState.spaceSaverCandidateCount == 1) "item" else "items"}"
                        } else {
                            "Compress large photos & videos locally"
                        },
                        icon = Icons.Rounded.Compress,
                        onClick = onOpenSpaceSaver,
                        testTag = "settings_space_saver_row"
                    )
                    SettingsListDivider()
                    SettingsNavRow(
                        title = "Cloud Backup",
                        subtitle = uiState.settings.cloudBackupSettingsStatus,
                        icon = Icons.Rounded.CloudUpload,
                        onClick = onOpenCloudBackup,
                        testTag = "settings_cloud_backup_row"
                    )
                    SettingsListDivider()
                    SettingsNavRow(
                        title = "Archived Photos",
                        subtitle = if (uiState.archivedCount > 0) {
                            "${uiState.archivedCount} archived item${if (uiState.archivedCount == 1) "" else "s"}"
                        } else {
                            "View or restore archived photos"
                        },
                        icon = Icons.Rounded.Archive,
                        onClick = onOpenArchived,
                        testTag = "settings_archived_row"
                    )
                    SettingsListDivider()
                    SettingsNavRow(
                        title = "Trash",
                        subtitle = if (uiState.trashedCount > 0) {
                            "${uiState.trashedCount} item${if (uiState.trashedCount == 1) "" else "s"} • 30-day recovery"
                        } else {
                            "Recover or permanently delete items"
                        },
                        icon = Icons.Rounded.DeleteOutline,
                        onClick = onOpenTrash,
                        testTag = "settings_trash_row"
                    )
                    SettingsListDivider()
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_people_grouping_title),
                        subtitle = stringResource(R.string.settings_people_grouping_subtitle),
                        icon = Icons.Rounded.Face,
                        checked = uiState.settings.peopleGroupingEnabled,
                        onCheckedChange = { viewModel.setPeopleGroupingEnabled(it) },
                        testTag = "switch_people_grouping"
                    )
                }

                // Privacy
                SettingsGroup(
                    title = stringResource(R.string.settings_privacy_section_title),
                    modifier = Modifier.testTag("settings_privacy_section")
                ) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_strip_exif_title),
                        subtitle = stringResource(R.string.settings_strip_exif_subtitle),
                        icon = Icons.Rounded.Security,
                        checked = uiState.settings.stripExifOnShare,
                        onCheckedChange = { viewModel.setStripExifOnShare(it) },
                        testTag = "switch_strip_exif_on_share"
                    )
                }

                // Media Sources
                SettingsGroup(title = "Media Sources") {
                    val monitoredFoldersSubtitle = remember(
                        uiState.settings.useMonitoredFolders,
                        uiState.settings.monitoredBucketIds,
                        uiState.settings.monitoredFolderNames,
                        uiState.settings.useAiAnalyzedFolders,
                        uiState.settings.aiAnalyzedBucketIds
                    ) {
                        val aiSuffix = if (uiState.settings.useAiAnalyzedFolders) {
                            val aiCount = if (uiState.settings.useMonitoredFolders) {
                                uiState.settings.aiAnalyzedBucketIds.intersect(uiState.settings.monitoredBucketIds).size
                            } else {
                                uiState.settings.aiAnalyzedBucketIds.size
                            }
                            " • $aiCount AI analyzed"
                        } else {
                            ""
                        }
                        if (uiState.settings.useMonitoredFolders) {
                            val names = uiState.settings.monitoredFolderNames.sorted()
                            val count = uiState.settings.monitoredBucketIds.size
                            val base = when {
                                count == 0 -> "No folders selected"
                                names.size == 1 && names.first().contains("screenshot", ignoreCase = true) ->
                                    "Screenshots Only (${names.first()})"
                                names.isNotEmpty() ->
                                    "$count folder${if (count == 1) "" else "s"}: ${names.take(3).joinToString(", ")}" +
                                        if (names.size > 3) " +${names.size - 3}" else ""
                                else -> "$count folder${if (count == 1) "" else "s"} selected"
                            }
                            base + aiSuffix
                        } else {
                            "Choose which folders appear in Gallery and get AI analyzed$aiSuffix"
                        }
                    }

                    SettingsNavRow(
                        title = "Folders & AI Analysis",
                        subtitle = monitoredFoldersSubtitle,
                        icon = Icons.Rounded.FolderOpen,
                        onClick = onOpenMonitoredFolders,
                        testTag = "settings_monitored_folders_row"
                    )
                    SettingsListDivider()
                    SettingsSwitchRow(
                        title = "Screenshots",
                        subtitle = "Include your Screenshots folder",
                        icon = Icons.Rounded.Screenshot,
                        checked = uiState.settings.indexScreenshots,
                        onCheckedChange = { viewModel.setIndexScreenshots(it) },
                        testTag = "switch_source_screenshots"
                    )
                    SettingsListDivider()
                    SettingsSwitchRow(
                        title = "All Photos / Camera Roll",
                        subtitle = "Include your full photo library",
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
                    SettingsListDivider()
                    SettingsSwitchRow(
                        title = "Analyze Videos",
                        subtitle = "Include videos in gallery and run AI keyframe indexing",
                        icon = Icons.Rounded.VideoLibrary,
                        checked = uiState.settings.indexVideos,
                        onCheckedChange = { onToggleVideos(it) },
                        testTag = "switch_source_videos"
                    )
                }

                // Background Indexing
                SettingsGroup(
                    title = "Background Indexing",
                    modifier = Modifier.testTag("background_indexing_section")
                ) {
                    SettingsSwitchRow(
                        title = "Auto-run in background",
                        subtitle = if (uiState.settings.autoIndexEnabled) {
                            "Automatically index new photos in the background"
                        } else {
                            "Paused — scan manually when needed"
                        },
                        checked = uiState.settings.autoIndexEnabled,
                        onCheckedChange = { viewModel.setAutoIndex(it) },
                        testTag = "switch_auto_index"
                    )

                    SettingsListDivider()

                    val frequencyEnabled = uiState.settings.autoIndexEnabled
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Check frequency",
                            style = MaterialTheme.typography.titleMedium,
                            color = if (frequencyEnabled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                            }
                        )
                        Text(
                            text = "How often to check for new photos",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            BackgroundIndexFrequency.entries.forEach { freq ->
                                val selected = uiState.settings.indexFrequency == freq
                                FilterChip(
                                    selected = selected,
                                    onClick = { viewModel.setIndexFrequency(freq) },
                                    enabled = frequencyEnabled,
                                    label = { Text(freq.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    ),
                                    border = null,
                                    modifier = Modifier.testTag("index_freq_${freq.name.lowercase()}")
                                )
                            }
                        }
                    }

                    SettingsListDivider()
                    SettingsSwitchRow(
                        title = "Only while charging",
                        subtitle = "Wait until your phone is plugged in before indexing",
                        icon = Icons.Rounded.BatteryChargingFull,
                        checked = uiState.settings.chargeOnlyIndexing,
                        onCheckedChange = { viewModel.setChargeOnly(it) },
                        enabled = frequencyEnabled,
                        testTag = "switch_charging_only"
                    )
                    SettingsListDivider()
                    SettingsSwitchRow(
                        title = "Pause on low battery",
                        subtitle = "Skip background indexing when battery is low",
                        icon = Icons.Rounded.BatterySaver,
                        checked = uiState.settings.pauseOnLowBattery,
                        onCheckedChange = { viewModel.setPauseOnLowBattery(it) },
                        enabled = frequencyEnabled,
                        testTag = "switch_pause_low_battery"
                    )
                    SettingsListDivider()

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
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
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(22.dp)
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "Battery Restriction",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = if (isBatteryUnrestricted) {
                                            "Unrestricted background indexing enabled"
                                        } else {
                                            "Battery optimization may delay background indexing"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            if (isBatteryUnrestricted) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    modifier = Modifier.testTag("battery_unrestricted_badge")
                                ) {
                                    Text(
                                        text = "Unrestricted",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }

                        if (!isBatteryUnrestricted) {
                            FilledTonalButton(
                                onClick = { requestIgnoreBatteryOptimizations() },
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("remove_battery_restriction_button")
                            ) {
                                Text("Remove Battery Restriction")
                            }
                        }
                    }

                    SettingsListDivider()
                    SettingsSwitchRow(
                        title = "Lockbox suggestions",
                        subtitle = "Suggest locking items with passwords, codes, or IDs",
                        icon = Icons.Rounded.Lock,
                        checked = uiState.settings.lockboxAutoPromptEnabled,
                        onCheckedChange = { viewModel.setLockboxAutoPrompt(it) },
                        testTag = "switch_lockbox_auto_prompt"
                    )
                    SettingsListDivider()
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        Button(
                            onClick = { scanWithPermission() },
                            enabled = !uiState.indexingProgress.isRunning,
                            shape = RoundedCornerShape(999.dp),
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
                                    "Scan Photos Now"
                                } else {
                                    "Grant Photo Access & Scan"
                                }
                            )
                        }
                    }
                }

                // AI Assistant
                SettingsGroup(
                    title = "AI Assistant",
                    modifier = Modifier.testTag("settings_ai_assistant_section")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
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
                    }

                    if (uiState.settings.isCloudAiConfigured) {
                        SettingsListDivider()
                        SettingsSwitchRow(
                            title = "Smart AI Indexing",
                            subtitle = "Sends compressed thumbnails to your AI provider for smarter search, summaries, and tags.",
                            icon = Icons.Rounded.AutoAwesome,
                            checked = uiState.settings.smartAiIndexingEnabled,
                            onCheckedChange = { viewModel.setSmartAiIndexingEnabled(it) },
                            testTag = "switch_smart_ai_indexing"
                        )

                        SettingsListDivider()

                        val totalCount = uiState.aiIndexableTotalCount
                        val aiCount = uiState.aiIndexedCount.coerceAtMost(totalCount)
                        val progressFraction = if (totalCount > 0) {
                            (aiCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Indexed photos",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "$aiCount / $totalCount",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("settings_ai_indexed_progress_text")
                                )
                            }

                            LinearProgressIndicator(
                                progress = { progressFraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                            )

                            if (uiState.cloudAiIndexStatus.rateLimitPaused &&
                                uiState.cloudAiIndexStatus.statusMessage.isNotBlank()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.WarningAmber,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.tertiary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = uiState.cloudAiIndexStatus.statusMessage,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.tertiary
                                    )
                                }
                            }

                            if (!uiState.cloudAiIndexStatus.isRunning &&
                                uiState.cloudAiIndexStatus.skippedCount > 0 &&
                                uiState.cloudAiIndexStatus.statusMessage.isNotBlank()
                            ) {
                                Text(
                                    text = uiState.cloudAiIndexStatus.statusMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            uiState.cloudAiIndexStatus.errorMessage?.let { err ->
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }

                            if (uiState.cloudAiIndexStatus.isRunning) {
                                FilledTonalButton(
                                    onClick = { viewModel.cancelCloudAiIndexing() },
                                    shape = RoundedCornerShape(999.dp),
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
                                    Text("Pause Indexing")
                                }
                            } else {
                                FilledTonalButton(
                                    onClick = { viewModel.startCloudAiIndexing() },
                                    enabled = uiState.unindexedAiCount > 0,
                                    shape = RoundedCornerShape(999.dp),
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
                                                "All Photos Indexed"
                                            uiState.cloudAiIndexStatus.rateLimitPaused ->
                                                "Resume Indexing (${uiState.unindexedAiCount} left)"
                                            else ->
                                                "Index Remaining Photos (${uiState.unindexedAiCount})"
                                        }
                                    )
                                }

                                if (totalCount > 0) {
                                    TextButton(
                                        onClick = { showReindexAllConfirm = true },
                                        shape = RoundedCornerShape(999.dp),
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

                // Translation
                SettingsGroup(title = "Translation") {
                    val count = uiState.installedTranslateLanguagesCount
                    val mb = count * 30
                    val summaryLine = if (count > 0) {
                        "$count offline pack${if (count == 1) "" else "s"} installed • ~$mb MB"
                    } else {
                        "Download language packs for offline translation"
                    }

                    TranslationEngineMode.entries.forEachIndexed { index, engineMode ->
                        if (index > 0) SettingsListDivider()
                        val isSelected = uiState.settings.translationEngineMode == engineMode
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 64.dp)
                                .clickable { viewModel.setTranslationEngineMode(engineMode) }
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                .testTag("translation_engine_${engineMode.name.lowercase()}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            RadioButton(
                                selected = isSelected,
                                onClick = { viewModel.setTranslationEngineMode(engineMode) }
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = engineMode.label,
                                    style = MaterialTheme.typography.titleMedium,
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

                    SettingsListDivider()
                    SettingsNavRow(
                        title = "Offline Language Packs",
                        subtitle = summaryLine,
                        icon = Icons.Rounded.Translate,
                        onClick = onOpenTranslationLanguages,
                        testTag = "open_translation_languages_button"
                    )
                }

                // Deadlines & Expired Items
                SettingsGroup(title = "Deadlines & Expired Items") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Default Reminder Lead Time",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(24, 48).forEach { hours ->
                                FilterChip(
                                    selected = uiState.settings.defaultReminderLeadHours == hours,
                                    onClick = { viewModel.setDefaultReminderLeadHours(hours) },
                                    label = { Text("$hours hours before") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    ),
                                    border = null
                                )
                            }
                        }
                    }

                    SettingsListDivider()

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp, bottom = 6.dp)
                    ) {
                        Text(
                            text = "When Items Expire",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                        )
                        ExpiredHandlingMode.entries.forEach { mode ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 56.dp)
                                    .clickable { viewModel.setExpiredHandlingMode(mode) }
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                RadioButton(
                                    selected = uiState.settings.expiredHandlingMode == mode,
                                    onClick = { viewModel.setExpiredHandlingMode(mode) },
                                    modifier = Modifier.testTag("expired_mode_${mode.name.lowercase()}")
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = mode.label,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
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
                }

                // Appearance
                SettingsGroup(title = "Appearance") {
                    SettingsSwitchRow(
                        title = "Dark Mode",
                        subtitle = "Use dark theme",
                        icon = Icons.Rounded.DarkMode,
                        checked = uiState.settings.darkModeEnabled,
                        onCheckedChange = { viewModel.setDarkMode(it) },
                        testTag = "switch_dark_mode"
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        SettingsListDivider()
                        SettingsSwitchRow(
                            title = "Dynamic Color",
                            subtitle = "Match app accents to your device wallpaper",
                            checked = uiState.settings.dynamicColorEnabled,
                            onCheckedChange = { viewModel.setDynamicColor(it) },
                            testTag = "switch_dynamic_color"
                        )
                    }
                    SettingsListDivider()
                    SettingsSwitchRow(
                        title = "Floating Bottom Bar",
                        subtitle = "Float the navigation bar as a pill over your gallery",
                        checked = uiState.settings.floatingBottomBarEnabled,
                        onCheckedChange = { viewModel.setFloatingBottomBarEnabled(it) },
                        testTag = "switch_floating_bottom_bar"
                    )
                }

                // About & Updates
                SettingsGroup(
                    title = "About & Updates",
                    modifier = Modifier.testTag("settings_about_updates_section")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Installed Version",
                                style = MaterialTheme.typography.titleMedium,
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
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = "v${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier
                                    .padding(horizontal = 12.dp, vertical = 5.dp)
                                    .testTag("settings_installed_version_badge")
                            )
                        }
                    }

                    SettingsListDivider()

                    SettingsSwitchRow(
                        title = "Automatically check for updates",
                        subtitle = if (uiState.settings.autoCheckUpdates) {
                            "Check for new versions when you open VaultShot"
                        } else {
                            "Off — only check when you tap below"
                        },
                        icon = Icons.Rounded.Update,
                        checked = uiState.settings.autoCheckUpdates,
                        onCheckedChange = { viewModel.setAutoCheckUpdates(it) },
                        testTag = "switch_auto_check_updates"
                    )

                    SettingsListDivider()

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (uiState.settings.skippedUpdateVersion.isNotBlank()) {
                            Text(
                                text = "Skipped update prompt for v${uiState.settings.skippedUpdateVersion}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        FilledTonalButton(
                            onClick = { viewModel.checkForUpdatesManually() },
                            enabled = !uiState.isCheckingForUpdates,
                            shape = RoundedCornerShape(999.dp),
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
                                Text("Checking for updates…")
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.SystemUpdate,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Check for Updates")
                            }
                        }
                    }
                }

                // Subtle library stats footer at the very bottom
                Text(
                    text = "${uiState.totalIndexedCount} photos • ${uiState.archivedCount} archived • Last scan ${DateFormatters.formatTimestamp(uiState.settings.lastScanMillis)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                )

                Spacer(modifier = Modifier.height(18.dp + com.vaultshot.app.ui.navigation.LocalBottomNavContentPadding.current))
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp + com.vaultshot.app.ui.navigation.LocalBottomNavContentPadding.current)
        )
    }

    if (showAllPhotosWarning) {
        AlertDialog(
            onDismissRequest = { showAllPhotosWarning = false },
            title = { Text("Include All Photos?") },
            text = {
                Text(
                    "Scanning your full photo library runs on-device, so the first scan may take a bit longer if you have thousands of photos. You can turn on \"Only while charging\" to save battery."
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
                    Text("Include All Photos")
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
                    "This clears existing AI summaries, tags, categories, and outdated deadline flags, then runs a fresh pass using ${uiState.settings.aiProviderDisplayLabel}."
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
private fun SettingsGroup(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 12.dp)
        )
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                content = content
            )
        }
    }
}

@Composable
private fun SettingsListDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
        modifier = Modifier.padding(horizontal = 16.dp)
    )
}

@Composable
private fun SettingsNavRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    testTag: String,
    badgeCount: Int = 0
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (badgeCount > 0) {
            Badge(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.testTag("${testTag}_badge")
            ) {
                Text(badgeCount.toString())
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = title,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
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
            .defaultMinSize(minHeight = 64.dp)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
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
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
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
