package com.vaultshot.app.ui.viewmodel

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import com.vaultshot.app.data.preferences.CloudBackupBackendKind
import com.vaultshot.app.data.preferences.CloudBackupFrequency
import com.vaultshot.app.data.preferences.CloudBackupProviderType
import com.vaultshot.app.data.preferences.CloudBackupQuality
import com.vaultshot.app.data.preferences.VaultSettingsState
import com.vaultshot.app.data.repository.ScreenshotRepository
import com.vaultshot.app.domain.backup.CloudBackupCredentialStore
import com.vaultshot.app.domain.backup.CloudBackupProviderFactory
import com.vaultshot.app.domain.backup.GoogleDriveAuthEvent
import com.vaultshot.app.domain.backup.GoogleDriveOAuthManager
import com.vaultshot.app.domain.backup.LocalFolderConfig
import com.vaultshot.app.domain.backup.S3Credentials
import com.vaultshot.app.domain.backup.WebDavCredentials
import com.vaultshot.app.domain.worker.CloudBackupWorkStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CloudBackupFormState(
    val s3Endpoint: String = "",
    val s3Region: String = "us-east-1",
    val s3Bucket: String = "",
    val s3AccessKey: String = "",
    val s3SecretKey: String = "",
    val s3UsePathStyle: Boolean = true,
    val webDavUrl: String = "",
    val webDavUsername: String = "",
    val webDavPassword: String = "",
    val localTreeUri: String = "",
    val localFolderName: String = "",
    val isTestingConnection: Boolean = false,
    val testResultMessage: String? = null,
    val testErrorMessage: String? = null
)

data class CloudBackupUiState(
    val isLoaded: Boolean = false,
    val settings: VaultSettingsState = VaultSettingsState(),
    val form: CloudBackupFormState = CloudBackupFormState(),
    val workStatus: CloudBackupWorkStatus = CloudBackupWorkStatus(),
    val authEvent: GoogleDriveAuthEvent = GoogleDriveAuthEvent.Idle,
    val isGoogleSignedIn: Boolean = false,
    val eligibleItemCount: Int = 0,
    val backedUpItemCount: Int = 0,
    val snackbarMessage: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class CloudBackupViewModel(
    private val appContext: Context,
    private val repository: ScreenshotRepository,
    private val credentialStore: CloudBackupCredentialStore,
    private val googleDriveOAuthManager: GoogleDriveOAuthManager
) : ViewModel() {

    private val formState = MutableStateFlow(loadInitialFormState())
    private val snackbarMessage = MutableStateFlow<String?>(null)

    private val backupCountsFlow = repository.settings
        .map { it.cloudBackupIncludeVideos to it.cloudBackupExcludeLockbox }
        .flatMapLatest { (includeVideos, excludeLockbox) ->
            combine(
                repository.observeBackupEligibleCount(includeVideos, excludeLockbox),
                repository.observeBackedUpCount(includeVideos, excludeLockbox)
            ) { eligible, backedUp ->
                eligible to backedUp
            }
        }

    val uiState: StateFlow<CloudBackupUiState> = combine(
        repository.settings,
        formState,
        repository.cloudBackupWorkStatus,
        googleDriveOAuthManager.authEvents,
        backupCountsFlow,
        snackbarMessage
    ) { values ->
        val settings = values[0] as VaultSettingsState
        val form = values[1] as CloudBackupFormState
        val workStatus = values[2] as CloudBackupWorkStatus
        val authEvent = values[3] as GoogleDriveAuthEvent
        @Suppress("UNCHECKED_CAST")
        val counts = values[4] as Pair<Int, Int>
        val message = values[5] as String?

        CloudBackupUiState(
            isLoaded = true,
            settings = settings,
            form = form,
            workStatus = workStatus,
            authEvent = authEvent,
            isGoogleSignedIn = googleDriveOAuthManager.isSignedIn(),
            eligibleItemCount = counts.first,
            backedUpItemCount = counts.second.coerceAtMost(counts.first),
            snackbarMessage = message
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = CloudBackupUiState()
    )

    init {
        viewModelScope.launch {
            var initialized = false
            var lastWorkId: String? = null
            var lastState: WorkInfo.State? = null
            repository.cloudBackupWorkStatus.collect { status ->
                if (!initialized) {
                    initialized = true
                    lastWorkId = status.workId
                    lastState = status.workState
                    return@collect
                }
                val wasActive = lastState == WorkInfo.State.ENQUEUED || lastState == WorkInfo.State.RUNNING
                val finishedNow = (status.workState == WorkInfo.State.SUCCEEDED || status.workState == WorkInfo.State.FAILED) &&
                    (wasActive || status.workId != lastWorkId)
                lastWorkId = status.workId
                lastState = status.workState
                if (finishedNow) {
                    if (status.workState == WorkInfo.State.SUCCEEDED && status.statusMessage.isNotBlank()) {
                        snackbarMessage.value = status.statusMessage
                    } else if (status.workState == WorkInfo.State.FAILED) {
                        snackbarMessage.value = status.errorMessage ?: "Cloud backup failed"
                    }
                }
            }
        }

        viewModelScope.launch {
            googleDriveOAuthManager.authEvents.collect { event ->
                when (event) {
                    is GoogleDriveAuthEvent.Success -> {
                        repository.rescheduleCloudBackupWork()
                        snackbarMessage.value = event.message
                    }
                    is GoogleDriveAuthEvent.Error -> {
                        snackbarMessage.value = event.message
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun loadInitialFormState(): CloudBackupFormState {
        val s3 = credentialStore.getS3Credentials()
        val webdav = credentialStore.getWebDavCredentials()
        val local = credentialStore.getLocalFolderConfig()
        return CloudBackupFormState(
            s3Endpoint = s3.endpoint,
            s3Region = s3.region.ifBlank { "us-east-1" },
            s3Bucket = s3.bucket,
            s3AccessKey = s3.accessKey,
            s3SecretKey = s3.secretKey,
            s3UsePathStyle = s3.usePathStyle,
            webDavUrl = webdav.serverUrl,
            webDavUsername = webdav.username,
            webDavPassword = webdav.password,
            localTreeUri = local.treeUri,
            localFolderName = local.folderName
        )
    }

    fun selectProvider(provider: CloudBackupProviderType) {
        viewModelScope.launch {
            repository.updateCloudBackupProvider(provider)
            val allDefaultUrls = CloudBackupProviderType.entries
                .map { it.defaultEndpointOrUrl }
                .filter { it.isNotBlank() }
                .toSet()

            formState.update { current ->
                when (provider.backendKind) {
                    CloudBackupBackendKind.S3 -> {
                        val shouldReplaceEndpoint = current.s3Endpoint.isBlank() ||
                            current.s3Endpoint in allDefaultUrls
                        current.copy(
                            s3Endpoint = if (shouldReplaceEndpoint) provider.defaultEndpointOrUrl else current.s3Endpoint,
                            s3Region = provider.defaultRegion.ifBlank { current.s3Region.ifBlank { "us-east-1" } },
                            s3UsePathStyle = provider.defaultUsePathStyle,
                            testResultMessage = null,
                            testErrorMessage = null
                        )
                    }
                    CloudBackupBackendKind.WEBDAV -> {
                        val shouldReplaceUrl = current.webDavUrl.isBlank() ||
                            current.webDavUrl in allDefaultUrls
                        current.copy(
                            webDavUrl = if (shouldReplaceUrl) provider.defaultEndpointOrUrl else current.webDavUrl,
                            testResultMessage = null,
                            testErrorMessage = null
                        )
                    }
                    else -> current.copy(
                        testResultMessage = null,
                        testErrorMessage = null
                    )
                }
            }

            if (provider == CloudBackupProviderType.GOOGLE_DRIVE && googleDriveOAuthManager.isSignedIn()) {
                val email = credentialStore.getGoogleDriveTokens().userEmail
                repository.saveCloudBackupConnection(
                    provider = CloudBackupProviderType.GOOGLE_DRIVE,
                    connected = true,
                    connectedLabel = provider.label,
                    accountEmail = email
                )
            }
        }
    }

    fun updateS3Fields(
        endpoint: String? = null,
        region: String? = null,
        bucket: String? = null,
        accessKey: String? = null,
        secretKey: String? = null,
        usePathStyle: Boolean? = null
    ) {
        formState.update {
            it.copy(
                s3Endpoint = endpoint ?: it.s3Endpoint,
                s3Region = region ?: it.s3Region,
                s3Bucket = bucket ?: it.s3Bucket,
                s3AccessKey = accessKey ?: it.s3AccessKey,
                s3SecretKey = secretKey ?: it.s3SecretKey,
                s3UsePathStyle = usePathStyle ?: it.s3UsePathStyle,
                testResultMessage = null,
                testErrorMessage = null
            )
        }
    }

    fun updateWebDavFields(
        serverUrl: String? = null,
        username: String? = null,
        password: String? = null
    ) {
        formState.update {
            it.copy(
                webDavUrl = serverUrl ?: it.webDavUrl,
                webDavUsername = username ?: it.webDavUsername,
                webDavPassword = password ?: it.webDavPassword,
                testResultMessage = null,
                testErrorMessage = null
            )
        }
    }

    fun launchGoogleSignIn(launcherContext: Context) {
        googleDriveOAuthManager.launchSignIn(launcherContext)
    }

    fun signOutGoogleDrive() {
        viewModelScope.launch {
            googleDriveOAuthManager.signOut()
            repository.rescheduleCloudBackupWork()
            snackbarMessage.value = "Signed out of Google Drive"
        }
    }

    fun testAndConnectS3() {
        val currentProvider = uiState.value.settings.cloudBackupProvider
        if (currentProvider.backendKind != CloudBackupBackendKind.S3) return
        val form = formState.value
        val creds = S3Credentials(
            endpoint = form.s3Endpoint.trim(),
            region = form.s3Region.trim().ifBlank { currentProvider.defaultRegion.ifBlank { "us-east-1" } },
            bucket = form.s3Bucket.trim(),
            accessKey = form.s3AccessKey.trim(),
            secretKey = form.s3SecretKey.trim(),
            usePathStyle = form.s3UsePathStyle
        )

        viewModelScope.launch {
            formState.update {
                it.copy(isTestingConnection = true, testResultMessage = null, testErrorMessage = null)
            }
            val provider = CloudBackupProviderFactory.createForS3Test(currentProvider, creds)
            val result = provider.testConnection()
            result.fold(
                onSuccess = { statusMsg ->
                    credentialStore.saveS3Credentials(creds)
                    repository.saveCloudBackupConnection(
                        provider = currentProvider,
                        connected = true,
                        connectedLabel = currentProvider.label,
                        accountEmail = creds.bucket
                    )
                    formState.update {
                        it.copy(
                            isTestingConnection = false,
                            testResultMessage = statusMsg,
                            testErrorMessage = null
                        )
                    }
                    snackbarMessage.value = statusMsg
                },
                onFailure = { err ->
                    val errText = err.message ?: "Failed to connect to ${currentProvider.label}"
                    formState.update {
                        it.copy(
                            isTestingConnection = false,
                            testResultMessage = null,
                            testErrorMessage = errText
                        )
                    }
                }
            )
        }
    }

    fun testAndConnectWebDav() {
        val currentProvider = uiState.value.settings.cloudBackupProvider
        if (currentProvider.backendKind != CloudBackupBackendKind.WEBDAV) return
        val form = formState.value
        val creds = WebDavCredentials(
            serverUrl = form.webDavUrl.trim(),
            username = form.webDavUsername.trim(),
            password = form.webDavPassword
        )

        viewModelScope.launch {
            formState.update {
                it.copy(isTestingConnection = true, testResultMessage = null, testErrorMessage = null)
            }
            val provider = CloudBackupProviderFactory.createForWebDavTest(currentProvider, creds)
            val result = provider.testConnection()
            result.fold(
                onSuccess = { statusMsg ->
                    credentialStore.saveWebDavCredentials(creds)
                    repository.saveCloudBackupConnection(
                        provider = currentProvider,
                        connected = true,
                        connectedLabel = currentProvider.label,
                        accountEmail = creds.username
                    )
                    formState.update {
                        it.copy(
                            isTestingConnection = false,
                            testResultMessage = statusMsg,
                            testErrorMessage = null
                        )
                    }
                    snackbarMessage.value = statusMsg
                },
                onFailure = { err ->
                    val errText = err.message ?: "Failed to connect to ${currentProvider.label}"
                    formState.update {
                        it.copy(
                            isTestingConnection = false,
                            testResultMessage = null,
                            testErrorMessage = errText
                        )
                    }
                }
            )
        }
    }

    fun onLocalFolderSelected(treeUri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            appContext.contentResolver.takePersistableUriPermission(treeUri, flags)
        }
        val docName = runCatching {
            DocumentFile.fromTreeUri(appContext, treeUri)?.name
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: treeUri.lastPathSegment?.substringAfterLast(':')
            ?: "Selected Folder"

        formState.update {
            it.copy(
                localTreeUri = treeUri.toString(),
                localFolderName = docName,
                testResultMessage = null,
                testErrorMessage = null
            )
        }
        testAndConnectLocalFolder(treeUri.toString(), docName)
    }

    fun testAndConnectLocalFolder(
        uriOverride: String? = null,
        nameOverride: String? = null
    ) {
        val uri = uriOverride ?: formState.value.localTreeUri
        val folderName = nameOverride ?: formState.value.localFolderName
        if (uri.isBlank()) {
            formState.update {
                it.copy(testErrorMessage = "Choose a folder first")
            }
            return
        }

        val config = LocalFolderConfig(treeUri = uri, folderName = folderName)
        viewModelScope.launch {
            formState.update {
                it.copy(isTestingConnection = true, testResultMessage = null, testErrorMessage = null)
            }
            val provider = CloudBackupProviderFactory.createForLocalFolderTest(appContext, config)
            val result = provider.testConnection()
            result.fold(
                onSuccess = { statusMsg ->
                    credentialStore.saveLocalFolderConfig(config)
                    repository.saveCloudBackupConnection(
                        provider = CloudBackupProviderType.LOCAL_FOLDER,
                        connected = true,
                        connectedLabel = CloudBackupProviderType.LOCAL_FOLDER.label,
                        accountEmail = folderName
                    )
                    formState.update {
                        it.copy(
                            isTestingConnection = false,
                            testResultMessage = statusMsg,
                            testErrorMessage = null
                        )
                    }
                    snackbarMessage.value = statusMsg
                },
                onFailure = { err ->
                    val errText = err.message ?: "Selected folder is not accessible"
                    formState.update {
                        it.copy(
                            isTestingConnection = false,
                            testResultMessage = null,
                            testErrorMessage = errText
                        )
                    }
                }
            )
        }
    }

    fun disconnectCurrentProvider() {
        val current = uiState.value.settings.cloudBackupProvider
        viewModelScope.launch {
            if (current == CloudBackupProviderType.GOOGLE_DRIVE) {
                googleDriveOAuthManager.signOut()
            } else {
                repository.saveCloudBackupConnection(
                    provider = current,
                    connected = false,
                    connectedLabel = "",
                    accountEmail = ""
                )
            }
            snackbarMessage.value = "Disconnected from ${current.label}"
        }
    }

    fun setQuality(quality: CloudBackupQuality) {
        viewModelScope.launch { repository.updateCloudBackupQuality(quality) }
    }

    fun setFrequency(frequency: CloudBackupFrequency) {
        viewModelScope.launch { repository.updateCloudBackupFrequency(frequency) }
    }

    fun setWifiOnly(wifiOnly: Boolean) {
        viewModelScope.launch { repository.updateCloudBackupWifiOnly(wifiOnly) }
    }

    fun setChargingOnly(chargingOnly: Boolean) {
        viewModelScope.launch { repository.updateCloudBackupChargingOnly(chargingOnly) }
    }

    fun setIncludeVideos(includeVideos: Boolean) {
        viewModelScope.launch { repository.updateCloudBackupIncludeVideos(includeVideos) }
    }

    fun setExcludeLockbox(excludeLockbox: Boolean) {
        viewModelScope.launch { repository.updateCloudBackupExcludeLockbox(excludeLockbox) }
    }

    fun startManualBackup() {
        viewModelScope.launch {
            val started = repository.startManualCloudBackup()
            if (!started) {
                snackbarMessage.value = "Connect a backup destination first"
            }
        }
    }

    fun cancelBackup() {
        viewModelScope.launch {
            repository.cancelCloudBackup()
            snackbarMessage.value = "Cloud backup cancelled"
        }
    }

    fun clearSnackbar() {
        snackbarMessage.value = null
    }

    class Factory(
        private val appContext: Context,
        private val repository: ScreenshotRepository,
        private val credentialStore: CloudBackupCredentialStore,
        private val googleDriveOAuthManager: GoogleDriveOAuthManager
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return CloudBackupViewModel(
                appContext = appContext,
                repository = repository,
                credentialStore = credentialStore,
                googleDriveOAuthManager = googleDriveOAuthManager
            ) as T
        }
    }
}
