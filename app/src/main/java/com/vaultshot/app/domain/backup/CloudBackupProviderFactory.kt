package com.vaultshot.app.domain.backup

import android.content.Context
import com.vaultshot.app.data.preferences.CloudBackupBackendKind
import com.vaultshot.app.data.preferences.CloudBackupProviderType

/**
 * Creates the appropriate lightweight [CloudBackupProvider] for the selected provider type.
 */
object CloudBackupProviderFactory {

    fun create(
        context: Context,
        providerType: CloudBackupProviderType,
        credentialStore: CloudBackupCredentialStore,
        googleDriveOAuthManager: GoogleDriveOAuthManager
    ): CloudBackupProvider {
        return when (providerType.backendKind) {
            CloudBackupBackendKind.GOOGLE_DRIVE -> GoogleDriveBackupProvider(
                oauthManager = googleDriveOAuthManager,
                credentialStore = credentialStore
            )
            CloudBackupBackendKind.S3 -> S3BackupProvider(
                providerName = providerType.label,
                credentials = credentialStore.getS3Credentials()
            )
            CloudBackupBackendKind.WEBDAV -> WebDavBackupProvider(
                providerName = providerType.label,
                credentials = credentialStore.getWebDavCredentials()
            )
            CloudBackupBackendKind.LOCAL_FOLDER -> LocalFolderBackupProvider(
                context = context,
                config = credentialStore.getLocalFolderConfig()
            )
        }
    }

    fun createForS3Test(
        providerType: CloudBackupProviderType,
        credentials: S3Credentials
    ): CloudBackupProvider = S3BackupProvider(
        providerName = providerType.label,
        credentials = credentials
    )

    fun createForWebDavTest(
        providerType: CloudBackupProviderType,
        credentials: WebDavCredentials
    ): CloudBackupProvider = WebDavBackupProvider(
        providerName = providerType.label,
        credentials = credentials
    )

    fun createForLocalFolderTest(
        context: Context,
        config: LocalFolderConfig
    ): CloudBackupProvider = LocalFolderBackupProvider(
        context = context,
        config = config
    )
}
