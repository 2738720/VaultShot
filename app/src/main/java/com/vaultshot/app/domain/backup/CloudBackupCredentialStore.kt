package com.vaultshot.app.domain.backup

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class S3Credentials(
    val endpoint: String = "",
    val region: String = "us-east-1",
    val bucket: String = "",
    val accessKey: String = "",
    val secretKey: String = "",
    val usePathStyle: Boolean = true
)

data class WebDavCredentials(
    val serverUrl: String = "",
    val username: String = "",
    val password: String = ""
)

data class GoogleDriveTokens(
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAtMillis: Long = 0L,
    val userEmail: String = ""
)

data class LocalFolderConfig(
    val treeUri: String = "",
    val folderName: String = ""
)

/**
 * Secure credential and OAuth token store backed by AndroidX [EncryptedSharedPreferences]
 * (AES256-GCM values, AES256-SIV keys, hardware-backed MasterKey when available).
 */
class CloudBackupCredentialStore(
    context: Context,
    prefsOverride: SharedPreferences? = null
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val prefs: SharedPreferences by lazy {
        prefsOverride ?: createEncryptedPrefs(context.applicationContext)
    }

    private fun createEncryptedPrefs(appContext: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            appContext,
            PREFS_FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    // --- Google Drive OAuth & Folder Cache ---

    fun savePkcePending(verifier: String, state: String) {
        prefs.edit()
            .putString(KEY_GDRIVE_PKCE_VERIFIER, verifier)
            .putString(KEY_GDRIVE_OAUTH_STATE, state)
            .apply()
    }

    fun getPkceVerifier(): String = prefs.getString(KEY_GDRIVE_PKCE_VERIFIER, "").orEmpty()

    fun getOAuthState(): String = prefs.getString(KEY_GDRIVE_OAUTH_STATE, "").orEmpty()

    fun clearPkcePending() {
        prefs.edit()
            .remove(KEY_GDRIVE_PKCE_VERIFIER)
            .remove(KEY_GDRIVE_OAUTH_STATE)
            .apply()
    }

    fun saveGoogleDriveTokens(tokens: GoogleDriveTokens) {
        prefs.edit()
            .putString(KEY_GDRIVE_ACCESS_TOKEN, tokens.accessToken)
            .putString(KEY_GDRIVE_REFRESH_TOKEN, tokens.refreshToken)
            .putLong(KEY_GDRIVE_EXPIRES_AT, tokens.expiresAtMillis)
            .putString(KEY_GDRIVE_USER_EMAIL, tokens.userEmail)
            .apply()
    }

    fun getGoogleDriveTokens(): GoogleDriveTokens {
        return GoogleDriveTokens(
            accessToken = prefs.getString(KEY_GDRIVE_ACCESS_TOKEN, "").orEmpty(),
            refreshToken = prefs.getString(KEY_GDRIVE_REFRESH_TOKEN, "").orEmpty(),
            expiresAtMillis = prefs.getLong(KEY_GDRIVE_EXPIRES_AT, 0L),
            userEmail = prefs.getString(KEY_GDRIVE_USER_EMAIL, "").orEmpty()
        )
    }

    fun clearGoogleDriveTokens() {
        prefs.edit()
            .remove(KEY_GDRIVE_ACCESS_TOKEN)
            .remove(KEY_GDRIVE_REFRESH_TOKEN)
            .remove(KEY_GDRIVE_EXPIRES_AT)
            .remove(KEY_GDRIVE_USER_EMAIL)
            .remove(KEY_GDRIVE_FOLDER_CACHE)
            .remove(KEY_GDRIVE_PKCE_VERIFIER)
            .remove(KEY_GDRIVE_OAUTH_STATE)
            .apply()
    }

    fun getDriveFolderCache(): MutableMap<String, String> {
        val raw = prefs.getString(KEY_GDRIVE_FOLDER_CACHE, "").orEmpty()
        if (raw.isBlank()) return mutableMapOf()
        return runCatching {
            json.decodeFromString<Map<String, String>>(raw).toMutableMap()
        }.getOrDefault(mutableMapOf())
    }

    fun saveDriveFolderCache(cache: Map<String, String>) {
        val encoded = json.encodeToString(cache)
        prefs.edit().putString(KEY_GDRIVE_FOLDER_CACHE, encoded).apply()
    }

    // --- S3-Compatible ---

    fun saveS3Credentials(creds: S3Credentials) {
        prefs.edit()
            .putString(KEY_S3_ENDPOINT, creds.endpoint.trim())
            .putString(KEY_S3_REGION, creds.region.trim())
            .putString(KEY_S3_BUCKET, creds.bucket.trim())
            .putString(KEY_S3_ACCESS_KEY, creds.accessKey.trim())
            .putString(KEY_S3_SECRET_KEY, creds.secretKey.trim())
            .putBoolean(KEY_S3_PATH_STYLE, creds.usePathStyle)
            .apply()
    }

    fun getS3Credentials(): S3Credentials {
        return S3Credentials(
            endpoint = prefs.getString(KEY_S3_ENDPOINT, "").orEmpty(),
            region = prefs.getString(KEY_S3_REGION, "us-east-1").orEmpty(),
            bucket = prefs.getString(KEY_S3_BUCKET, "").orEmpty(),
            accessKey = prefs.getString(KEY_S3_ACCESS_KEY, "").orEmpty(),
            secretKey = prefs.getString(KEY_S3_SECRET_KEY, "").orEmpty(),
            usePathStyle = prefs.getBoolean(KEY_S3_PATH_STYLE, true)
        )
    }

    // --- WebDAV ---

    fun saveWebDavCredentials(creds: WebDavCredentials) {
        prefs.edit()
            .putString(KEY_WEBDAV_URL, creds.serverUrl.trim())
            .putString(KEY_WEBDAV_USERNAME, creds.username.trim())
            .putString(KEY_WEBDAV_PASSWORD, creds.password)
            .apply()
    }

    fun getWebDavCredentials(): WebDavCredentials {
        return WebDavCredentials(
            serverUrl = prefs.getString(KEY_WEBDAV_URL, "").orEmpty(),
            username = prefs.getString(KEY_WEBDAV_USERNAME, "").orEmpty(),
            password = prefs.getString(KEY_WEBDAV_PASSWORD, "").orEmpty()
        )
    }

    // --- Local / External Folder (SAF) ---

    fun saveLocalFolderConfig(config: LocalFolderConfig) {
        prefs.edit()
            .putString(KEY_LOCAL_TREE_URI, config.treeUri)
            .putString(KEY_LOCAL_FOLDER_NAME, config.folderName)
            .apply()
    }

    fun getLocalFolderConfig(): LocalFolderConfig {
        return LocalFolderConfig(
            treeUri = prefs.getString(KEY_LOCAL_TREE_URI, "").orEmpty(),
            folderName = prefs.getString(KEY_LOCAL_FOLDER_NAME, "").orEmpty()
        )
    }

    companion object {
        private const val PREFS_FILE_NAME = "vaultshot_cloud_backup_secrets"

        private const val KEY_GDRIVE_PKCE_VERIFIER = "gdrive_pkce_verifier"
        private const val KEY_GDRIVE_OAUTH_STATE = "gdrive_oauth_state"
        private const val KEY_GDRIVE_ACCESS_TOKEN = "gdrive_access_token"
        private const val KEY_GDRIVE_REFRESH_TOKEN = "gdrive_refresh_token"
        private const val KEY_GDRIVE_EXPIRES_AT = "gdrive_expires_at"
        private const val KEY_GDRIVE_USER_EMAIL = "gdrive_user_email"
        private const val KEY_GDRIVE_FOLDER_CACHE = "gdrive_folder_cache"

        private const val KEY_S3_ENDPOINT = "s3_endpoint"
        private const val KEY_S3_REGION = "s3_region"
        private const val KEY_S3_BUCKET = "s3_bucket"
        private const val KEY_S3_ACCESS_KEY = "s3_access_key"
        private const val KEY_S3_SECRET_KEY = "s3_secret_key"
        private const val KEY_S3_PATH_STYLE = "s3_path_style"

        private const val KEY_WEBDAV_URL = "webdav_url"
        private const val KEY_WEBDAV_USERNAME = "webdav_username"
        private const val KEY_WEBDAV_PASSWORD = "webdav_password"

        private const val KEY_LOCAL_TREE_URI = "local_tree_uri"
        private const val KEY_LOCAL_FOLDER_NAME = "local_folder_name"
    }
}
