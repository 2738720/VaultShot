package com.vaultshot.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vaultshot.app.data.preferences.CloudBackupBackendKind
import com.vaultshot.app.data.preferences.CloudBackupFrequency
import com.vaultshot.app.data.preferences.CloudBackupProviderType
import com.vaultshot.app.data.preferences.CloudBackupQuality
import com.vaultshot.app.domain.backup.GoogleDriveAuthEvent
import com.vaultshot.app.ui.util.DateFormatters
import com.vaultshot.app.ui.viewmodel.CloudBackupViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloudBackupScreen(
    viewModel: CloudBackupViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val settings = uiState.settings
    val form = uiState.form
    val workStatus = uiState.workStatus

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.onLocalFolderSelected(treeUri)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.startManualBackup()
    }

    fun startBackupWithPermissionCheck() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.startManualBackup()
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Cloud Backup",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold)
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("cloud_backup_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.navigationBarsPadding()
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                // Status summary banner
                CloudBackupStatusCard(
                    statusText = settings.cloudBackupSettingsStatus,
                    isConnected = settings.cloudBackupConnected,
                    accountDetail = settings.cloudBackupAccountEmail,
                    backedUpCount = uiState.backedUpItemCount,
                    eligibleCount = uiState.eligibleItemCount,
                    lastBackupMillis = settings.lastCloudBackupMillis
                )

                // Provider Selection & Credentials
                BackupSectionCard(title = "Backup Destination") {
                    var providerExpanded by remember { mutableStateOf(false) }

                    ExposedDropdownMenuBox(
                        expanded = providerExpanded,
                        onExpandedChange = { providerExpanded = !providerExpanded },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = settings.cloudBackupProvider.label,
                            onValueChange = {},
                            readOnly = true,
                            singleLine = true,
                            label = { Text("Provider") },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (settings.cloudBackupConnected) {
                                        Icons.Rounded.CloudDone
                                    } else {
                                        Icons.Rounded.CloudUpload
                                    },
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = providerExpanded)
                            },
                            colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(
                                    type = MenuAnchorType.PrimaryNotEditable,
                                    enabled = true
                                )
                                .testTag("cloud_backup_provider_dropdown")
                        )

                        ExposedDropdownMenu(
                            expanded = providerExpanded,
                            onDismissRequest = { providerExpanded = false }
                        ) {
                            CloudBackupProviderType.entries.forEach { providerOption ->
                                val selected = providerOption == settings.cloudBackupProvider
                                val groupTag = when (providerOption.backendKind) {
                                    CloudBackupBackendKind.GOOGLE_DRIVE -> "Google OAuth"
                                    CloudBackupBackendKind.S3 -> "S3-Compatible"
                                    CloudBackupBackendKind.WEBDAV -> "WebDAV"
                                    CloudBackupBackendKind.LOCAL_FOLDER -> "Device / SAF"
                                }
                                DropdownMenuItem(
                                    text = {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = providerOption.label,
                                                style = MaterialTheme.typography.bodyLarge.copy(
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                                )
                                            )
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Text(
                                                text = groupTag,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    },
                                    onClick = {
                                        providerExpanded = false
                                        viewModel.selectProvider(providerOption)
                                    },
                                    modifier = Modifier.testTag(
                                        "cloud_provider_option_${providerOption.name.lowercase()}"
                                    )
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    when (settings.cloudBackupProvider.backendKind) {
                        CloudBackupBackendKind.GOOGLE_DRIVE -> {
                            val isExchanging = uiState.authEvent is GoogleDriveAuthEvent.ExchangingToken
                            val googleConnected = settings.cloudBackupConnected &&
                                settings.cloudBackupProvider == CloudBackupProviderType.GOOGLE_DRIVE &&
                                uiState.isGoogleSignedIn

                            if (googleConnected) {
                                if (settings.cloudBackupAccountEmail.isNotBlank()) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.padding(bottom = 10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = "Signed in as ${settings.cloudBackupAccountEmail}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                                OutlinedButton(
                                    onClick = { viewModel.signOutGoogleDrive() },
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("google_drive_sign_out_button")
                                ) {
                                    Text("Connected • Sign out")
                                }
                            } else {
                                Button(
                                    onClick = { viewModel.launchGoogleSignIn(context) },
                                    enabled = !isExchanging,
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("google_drive_sign_in_button")
                                ) {
                                    if (isExchanging) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Connecting to Google…")
                                    } else {
                                        Text("Sign in with Google")
                                    }
                                }
                            }
                        }

                        CloudBackupBackendKind.S3 -> {
                            var showSecretKey by remember { mutableStateOf(false) }

                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = form.s3Endpoint,
                                    onValueChange = { viewModel.updateS3Fields(endpoint = it) },
                                    singleLine = true,
                                    label = { Text("Endpoint URL") },
                                    placeholder = {
                                        Text(settings.cloudBackupProvider.endpointHint)
                                    },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("s3_endpoint_input")
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    OutlinedTextField(
                                        value = form.s3Bucket,
                                        onValueChange = { viewModel.updateS3Fields(bucket = it) },
                                        singleLine = true,
                                        label = { Text("Bucket") },
                                        placeholder = { Text("vaultshot-backups") },
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .weight(1.4f)
                                            .testTag("s3_bucket_input")
                                    )
                                    OutlinedTextField(
                                        value = form.s3Region,
                                        onValueChange = { viewModel.updateS3Fields(region = it) },
                                        singleLine = true,
                                        label = { Text("Region") },
                                        placeholder = { Text("us-east-1") },
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("s3_region_input")
                                    )
                                }
                                OutlinedTextField(
                                    value = form.s3AccessKey,
                                    onValueChange = { viewModel.updateS3Fields(accessKey = it) },
                                    singleLine = true,
                                    label = { Text("Access Key ID") },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("s3_access_key_input")
                                )
                                OutlinedTextField(
                                    value = form.s3SecretKey,
                                    onValueChange = { viewModel.updateS3Fields(secretKey = it) },
                                    singleLine = true,
                                    label = { Text("Secret Access Key") },
                                    visualTransformation = if (showSecretKey) {
                                        VisualTransformation.None
                                    } else {
                                        PasswordVisualTransformation()
                                    },
                                    trailingIcon = {
                                        IconButton(onClick = { showSecretKey = !showSecretKey }) {
                                            Icon(
                                                imageVector = if (showSecretKey) {
                                                    Icons.Rounded.VisibilityOff
                                                } else {
                                                    Icons.Rounded.Visibility
                                                },
                                                contentDescription = if (showSecretKey) {
                                                    "Hide secret key"
                                                } else {
                                                    "Show secret key"
                                                }
                                            )
                                        }
                                    },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("s3_secret_key_input")
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Path-style URLs",
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        Text(
                                            text = "Recommended for R2, MinIO, Wasabi, and custom S3",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = form.s3UsePathStyle,
                                        onCheckedChange = { viewModel.updateS3Fields(usePathStyle = it) },
                                        modifier = Modifier.testTag("s3_path_style_switch")
                                    )
                                }

                                TestAndConnectFooter(
                                    isTesting = form.isTestingConnection,
                                    successMessage = form.testResultMessage,
                                    errorMessage = form.testErrorMessage,
                                    onTestAndConnect = { viewModel.testAndConnectS3() }
                                )
                            }
                        }

                        CloudBackupBackendKind.WEBDAV -> {
                            var showPassword by remember { mutableStateOf(false) }

                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedTextField(
                                    value = form.webDavUrl,
                                    onValueChange = { viewModel.updateWebDavFields(serverUrl = it) },
                                    singleLine = true,
                                    label = { Text("Server URL") },
                                    placeholder = {
                                        Text(settings.cloudBackupProvider.endpointHint)
                                    },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("webdav_url_input")
                                )
                                OutlinedTextField(
                                    value = form.webDavUsername,
                                    onValueChange = { viewModel.updateWebDavFields(username = it) },
                                    singleLine = true,
                                    label = { Text("Username") },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("webdav_username_input")
                                )
                                OutlinedTextField(
                                    value = form.webDavPassword,
                                    onValueChange = { viewModel.updateWebDavFields(password = it) },
                                    singleLine = true,
                                    label = { Text("Password / App Password") },
                                    visualTransformation = if (showPassword) {
                                        VisualTransformation.None
                                    } else {
                                        PasswordVisualTransformation()
                                    },
                                    trailingIcon = {
                                        IconButton(onClick = { showPassword = !showPassword }) {
                                            Icon(
                                                imageVector = if (showPassword) {
                                                    Icons.Rounded.VisibilityOff
                                                } else {
                                                    Icons.Rounded.Visibility
                                                },
                                                contentDescription = if (showPassword) {
                                                    "Hide password"
                                                } else {
                                                    "Show password"
                                                }
                                            )
                                        }
                                    },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("webdav_password_input")
                                )

                                TestAndConnectFooter(
                                    isTesting = form.isTestingConnection,
                                    successMessage = form.testResultMessage,
                                    errorMessage = form.testErrorMessage,
                                    onTestAndConnect = { viewModel.testAndConnectWebDav() }
                                )
                            }
                        }

                        CloudBackupBackendKind.LOCAL_FOLDER -> {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (form.localTreeUri.isNotBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.FolderOpen,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = form.localFolderName.ifBlank { "Selected Folder" },
                                                    style = MaterialTheme.typography.titleSmall
                                                )
                                                Text(
                                                    text = form.localTreeUri,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }

                                FilledTonalButton(
                                    onClick = { folderPickerLauncher.launch(null) },
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("local_folder_choose_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.FolderOpen,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (form.localTreeUri.isBlank()) {
                                            "Choose Folder (SD / USB / Syncthing)"
                                        } else {
                                            "Change Folder"
                                        }
                                    )
                                }

                                if (form.localTreeUri.isNotBlank()) {
                                    TestAndConnectFooter(
                                        isTesting = form.isTestingConnection,
                                        successMessage = form.testResultMessage,
                                        errorMessage = form.testErrorMessage,
                                        onTestAndConnect = { viewModel.testAndConnectLocalFolder() }
                                    )
                                }
                            }
                        }
                    }

                    if (settings.cloudBackupConnected &&
                        settings.cloudBackupProvider != CloudBackupProviderType.GOOGLE_DRIVE
                    ) {
                        Spacer(modifier = Modifier.height(4.dp))
                        TextButton(
                            onClick = { viewModel.disconnectCurrentProvider() },
                            modifier = Modifier
                                .align(Alignment.End)
                                .testTag("cloud_backup_disconnect_button")
                        ) {
                            Text("Disconnect")
                        }
                    }
                }

                // Backup Quality & Schedule
                BackupSectionCard(title = "Quality & Schedule") {
                    var qualityExpanded by remember { mutableStateOf(false) }
                    ExposedDropdownMenuBox(
                        expanded = qualityExpanded,
                        onExpandedChange = { qualityExpanded = !qualityExpanded },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = settings.cloudBackupQuality.label,
                            onValueChange = {},
                            readOnly = true,
                            singleLine = true,
                            label = { Text("Backup Quality") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Storage,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = qualityExpanded)
                            },
                            colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(
                                    type = MenuAnchorType.PrimaryNotEditable,
                                    enabled = true
                                )
                                .testTag("cloud_backup_quality_dropdown")
                        )

                        ExposedDropdownMenu(
                            expanded = qualityExpanded,
                            onDismissRequest = { qualityExpanded = false }
                        ) {
                            CloudBackupQuality.entries.forEach { qualityOption ->
                                val selected = qualityOption == settings.cloudBackupQuality
                                DropdownMenuItem(
                                    text = {
                                        Column(
                                            modifier = Modifier.padding(vertical = 4.dp),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = qualityOption.label,
                                                style = MaterialTheme.typography.bodyLarge.copy(
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                                )
                                            )
                                            Text(
                                                text = qualityOption.description,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    },
                                    onClick = {
                                        qualityExpanded = false
                                        viewModel.setQuality(qualityOption)
                                    },
                                    modifier = Modifier.testTag(
                                        "cloud_quality_option_${qualityOption.name.lowercase()}"
                                    )
                                )
                            }
                        }
                    }

                    Text(
                        text = settings.cloudBackupQuality.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp)
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    var frequencyExpanded by remember { mutableStateOf(false) }
                    ExposedDropdownMenuBox(
                        expanded = frequencyExpanded,
                        onExpandedChange = { frequencyExpanded = !frequencyExpanded },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = settings.cloudBackupFrequency.label,
                            onValueChange = {},
                            readOnly = true,
                            singleLine = true,
                            label = { Text("Auto-Backup Frequency") },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Schedule,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = frequencyExpanded)
                            },
                            colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(
                                    type = MenuAnchorType.PrimaryNotEditable,
                                    enabled = true
                                )
                                .testTag("cloud_backup_frequency_dropdown")
                        )

                        ExposedDropdownMenu(
                            expanded = frequencyExpanded,
                            onDismissRequest = { frequencyExpanded = false }
                        ) {
                            CloudBackupFrequency.entries.forEach { freqOption ->
                                val selected = freqOption == settings.cloudBackupFrequency
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = freqOption.label,
                                            style = MaterialTheme.typography.bodyLarge.copy(
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                            )
                                        )
                                    },
                                    onClick = {
                                        frequencyExpanded = false
                                        viewModel.setFrequency(freqOption)
                                    },
                                    modifier = Modifier.testTag(
                                        "cloud_frequency_option_${freqOption.name.lowercase()}"
                                    )
                                )
                            }
                        }
                    }
                }

                // Backup Options (Switches)
                BackupSectionCard(title = "Backup Options", padded = false) {
                    BackupSwitchRow(
                        title = "Wi-Fi only",
                        subtitle = "Avoid mobile data usage during scheduled backups",
                        icon = Icons.Rounded.Wifi,
                        checked = settings.cloudBackupWifiOnly,
                        onCheckedChange = { viewModel.setWifiOnly(it) },
                        testTag = "switch_cloud_backup_wifi_only"
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    BackupSwitchRow(
                        title = "Only while charging",
                        subtitle = "Run scheduled backups only when plugged in",
                        icon = Icons.Rounded.BatteryChargingFull,
                        checked = settings.cloudBackupChargingOnly,
                        onCheckedChange = { viewModel.setChargingOnly(it) },
                        testTag = "switch_cloud_backup_charging_only"
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    BackupSwitchRow(
                        title = "Include videos",
                        subtitle = "Back up indexed videos alongside screenshots & photos",
                        icon = Icons.Rounded.VideoLibrary,
                        checked = settings.cloudBackupIncludeVideos,
                        onCheckedChange = { viewModel.setIncludeVideos(it) },
                        testTag = "switch_cloud_backup_include_videos"
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    BackupSwitchRow(
                        title = "Exclude Lockbox items",
                        subtitle = "Keep locked private items stored strictly on-device",
                        icon = Icons.Rounded.Lock,
                        checked = settings.cloudBackupExcludeLockbox,
                        onCheckedChange = { viewModel.setExcludeLockbox(it) },
                        testTag = "switch_cloud_backup_exclude_lockbox"
                    )
                }

                // Manual Controls & Progress
                BackupSectionCard(title = "Manual Backup") {
                    AnimatedVisibility(visible = workStatus.isRunning) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val progressFraction = if (workStatus.totalCount > 0) {
                                (workStatus.processedCount.toFloat() / workStatus.totalCount.toFloat())
                                    .coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = workStatus.statusMessage.ifBlank {
                                        "Backing up ${workStatus.processedCount} / ${workStatus.totalCount} items"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.testTag("cloud_backup_progress_text")
                                )
                                if (workStatus.totalCount > 0) {
                                    Text(
                                        text = "${(progressFraction * 100).toInt()}%",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            if (workStatus.totalCount > 0) {
                                LinearProgressIndicator(
                                    progress = { progressFraction },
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
                        }
                    }

                    if (!workStatus.isRunning && workStatus.errorMessage != null) {
                        Text(
                            text = workStatus.errorMessage!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(bottom = 10.dp)
                        )
                    } else if (!workStatus.isRunning && workStatus.statusMessage.isNotBlank()) {
                        Text(
                            text = workStatus.statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 10.dp)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { startBackupWithPermissionCheck() },
                            enabled = settings.cloudBackupConnected && !workStatus.isRunning,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("cloud_backup_now_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudUpload,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Back Up Now")
                        }

                        if (workStatus.isRunning) {
                            OutlinedButton(
                                onClick = { viewModel.cancelBackup() },
                                shape = RoundedCornerShape(999.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error
                                ),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("cloud_backup_cancel_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Cancel")
                            }
                        }
                    }
                }

                Spacer(
                    modifier = Modifier
                        .height(24.dp)
                        .navigationBarsPadding()
                )
            }
        }
    }
}

@Composable
private fun CloudBackupStatusCard(
    statusText: String,
    isConnected: Boolean,
    accountDetail: String,
    backedUpCount: Int,
    eligibleCount: Int,
    lastBackupMillis: Long
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (isConnected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("cloud_backup_status_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (isConnected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isConnected) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                    contentDescription = null,
                    tint = if (isConnected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (isConnected && accountDetail.isNotBlank()) {
                    Text(
                        text = accountDetail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                val progressLine = if (lastBackupMillis > 0L) {
                    "$backedUpCount / $eligibleCount backed up • Last: ${DateFormatters.formatTimestamp(lastBackupMillis)}"
                } else {
                    "$backedUpCount / $eligibleCount eligible items backed up"
                }
                Text(
                    text = progressLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun TestAndConnectFooter(
    isTesting: Boolean,
    successMessage: String?,
    errorMessage: String?,
    onTestAndConnect: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!successMessage.isNullOrBlank()) {
            Text(
                text = successMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        if (!errorMessage.isNullOrBlank()) {
            Text(
                text = errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        Button(
            onClick = onTestAndConnect,
            enabled = !isTesting,
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("cloud_backup_test_connect_button")
        ) {
            if (isTesting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Testing Connection…")
            } else {
                Text("Test & Connect")
            }
        }
    }
}

@Composable
private fun BackupSectionCard(
    title: String,
    padded: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = if (padded) {
                    Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                } else {
                    Modifier.fillMaxWidth()
                },
                content = content
            )
        }
    }
}

@Composable
private fun BackupSwitchRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
