package com.vaultshot.app.domain.backup

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import androidx.browser.customtabs.CustomTabsIntent
import com.vaultshot.app.data.preferences.CloudBackupProviderType
import com.vaultshot.app.data.preferences.VaultPreferences
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

sealed interface GoogleDriveAuthEvent {
    data object Idle : GoogleDriveAuthEvent
    data object ExchangingToken : GoogleDriveAuthEvent
    data class Success(val message: String, val nonce: Long = System.nanoTime()) : GoogleDriveAuthEvent
    data class Error(val message: String, val nonce: Long = System.nanoTime()) : GoogleDriveAuthEvent
}

/**
 * Manages OAuth 2.0 Authorization Code + PKCE flow for Google Drive using Chrome Custom Tabs
 * and secures access/refresh tokens in [EncryptedSharedPreferences] via [CloudBackupCredentialStore].
 */
class GoogleDriveOAuthManager(
    private val context: Context,
    private val credentialStore: CloudBackupCredentialStore,
    private val preferences: VaultPreferences,
    private val httpClient: OkHttpClient = defaultOkHttpClient()
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val tokenMutex = Mutex()

    private val _authEvents = MutableStateFlow<GoogleDriveAuthEvent>(GoogleDriveAuthEvent.Idle)
    val authEvents: StateFlow<GoogleDriveAuthEvent> = _authEvents.asStateFlow()

    fun isSignedIn(): Boolean {
        val tokens = credentialStore.getGoogleDriveTokens()
        return tokens.accessToken.isNotBlank() || tokens.refreshToken.isNotBlank()
    }

    fun launchSignIn(launcherContext: Context) {
        val codeVerifier = generateRandomUrlSafe(64)
        val codeChallenge = computeS256Challenge(codeVerifier)
        val state = generateRandomUrlSafe(32)

        credentialStore.savePkcePending(verifier = codeVerifier, state = state)

        val authUri = Uri.parse(AUTH_ENDPOINT).buildUpon()
            .appendQueryParameter("client_id", CLIENT_ID)
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", SCOPE)
            .appendQueryParameter("code_challenge", codeChallenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("prompt", "consent")
            .appendQueryParameter("state", state)
            .build()

        val customTabsIntent = CustomTabsIntent.Builder()
            .setShowTitle(true)
            .build()
        if (launcherContext !is Activity) {
            customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            customTabsIntent.launchUrl(launcherContext, authUri)
        }.onFailure {
            val fallback = Intent(Intent.ACTION_VIEW, authUri).apply {
                if (launcherContext !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            launcherContext.startActivity(fallback)
        }
    }

    suspend fun handleAuthRedirect(redirectUri: Uri): Result<String> = withContext(Dispatchers.IO) {
        _authEvents.value = GoogleDriveAuthEvent.ExchangingToken
        val result = runCatching {
            val oauthError = redirectUri.getQueryParameter("error")
            if (!oauthError.isNullOrBlank()) {
                val desc = redirectUri.getQueryParameter("error_description")
                throw IOException(desc ?: "Google sign-in cancelled ($oauthError)")
            }

            val returnedState = redirectUri.getQueryParameter("state").orEmpty()
            val expectedState = credentialStore.getOAuthState()
            if (expectedState.isBlank() || returnedState != expectedState) {
                throw SecurityException("OAuth state mismatch — please try signing in again")
            }

            val code = redirectUri.getQueryParameter("code").orEmpty()
            val verifier = credentialStore.getPkceVerifier()
            if (code.isBlank() || verifier.isBlank()) {
                throw IOException("Missing OAuth authorization code")
            }

            val formBody = FormBody.Builder()
                .add("client_id", CLIENT_ID)
                .add("code", code)
                .add("code_verifier", verifier)
                .add("grant_type", "authorization_code")
                .add("redirect_uri", REDIRECT_URI)
                .build()

            val tokenRequest = Request.Builder()
                .url(TOKEN_ENDPOINT)
                .post(formBody)
                .build()

            val tokens = httpClient.newCall(tokenRequest).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val errDesc = parseOAuthError(body) ?: "HTTP ${response.code}"
                    throw IOException("Token exchange failed: $errDesc")
                }
                parseTokenResponse(body, existingRefreshToken = "")
            }

            credentialStore.clearPkcePending()
            val userEmail = fetchUserEmail(tokens.accessToken).orEmpty()
            val finalTokens = tokens.copy(userEmail = userEmail)
            credentialStore.saveGoogleDriveTokens(finalTokens)

            preferences.setCloudBackupConnection(
                provider = CloudBackupProviderType.GOOGLE_DRIVE,
                connected = true,
                connectedLabel = "Google Drive",
                accountEmail = userEmail
            )
            if (userEmail.isNotBlank()) {
                "Connected to Google Drive ($userEmail)"
            } else {
                "Connected to Google Drive"
            }
        }

        result.fold(
            onSuccess = { msg -> _authEvents.value = GoogleDriveAuthEvent.Success(msg) },
            onFailure = { err ->
                credentialStore.clearPkcePending()
                _authEvents.value = GoogleDriveAuthEvent.Error(err.message ?: "Google sign-in failed")
            }
        )
        result
    }

    suspend fun getValidAccessToken(forceRefresh: Boolean = false): Result<String> = withContext(Dispatchers.IO) {
        tokenMutex.withLock {
            runCatching {
                val current = credentialStore.getGoogleDriveTokens()
                if (current.accessToken.isBlank() && current.refreshToken.isBlank()) {
                    throw IOException("Not signed in to Google Drive")
                }

                val now = System.currentTimeMillis()
                val stillValid = !forceRefresh &&
                    current.accessToken.isNotBlank() &&
                    current.expiresAtMillis > now + TOKEN_EXPIRY_BUFFER_MS

                if (stillValid) {
                    return@runCatching current.accessToken
                }

                if (current.refreshToken.isBlank()) {
                    throw IOException("Google Drive session expired — please sign in again")
                }

                val formBody = FormBody.Builder()
                    .add("client_id", CLIENT_ID)
                    .add("refresh_token", current.refreshToken)
                    .add("grant_type", "refresh_token")
                    .build()

                val refreshRequest = Request.Builder()
                    .url(TOKEN_ENDPOINT)
                    .post(formBody)
                    .build()

                val refreshed = httpClient.newCall(refreshRequest).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val errDesc = parseOAuthError(body) ?: "HTTP ${response.code}"
                        throw IOException("Token refresh failed: $errDesc")
                    }
                    parseTokenResponse(body, existingRefreshToken = current.refreshToken)
                        .copy(userEmail = current.userEmail)
                }

                credentialStore.saveGoogleDriveTokens(refreshed)
                refreshed.accessToken
            }
        }
    }

    suspend fun signOut() = withContext(Dispatchers.IO) {
        tokenMutex.withLock {
            credentialStore.clearGoogleDriveTokens()
            preferences.setCloudBackupConnection(
                provider = CloudBackupProviderType.GOOGLE_DRIVE,
                connected = false,
                connectedLabel = "",
                accountEmail = ""
            )
            _authEvents.value = GoogleDriveAuthEvent.Idle
        }
    }

    fun clearAuthEvent() {
        _authEvents.value = GoogleDriveAuthEvent.Idle
    }

    private fun fetchUserEmail(accessToken: String): String? {
        if (accessToken.isBlank()) return null
        return runCatching {
            val req = Request.Builder()
                .url("https://www.googleapis.com/drive/v3/about?fields=user(emailAddress)")
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val body = res.body?.string().orEmpty()
                val root = json.parseToJsonElement(body).jsonObject
                root["user"]?.jsonObject?.get("emailAddress")?.jsonPrimitive?.content
            }
        }.getOrNull()
    }

    private fun parseTokenResponse(body: String, existingRefreshToken: String): GoogleDriveTokens {
        val obj = json.parseToJsonElement(body).jsonObject
        val access = obj["access_token"]?.jsonPrimitive?.content.orEmpty()
        if (access.isBlank()) {
            throw IOException("OAuth response missing access_token")
        }
        val refresh = obj["refresh_token"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            ?: existingRefreshToken
        val expiresInSec = obj["expires_in"]?.jsonPrimitive?.content?.toLongOrNull() ?: 3600L
        val expiresAt = System.currentTimeMillis() + (expiresInSec * 1000L)
        return GoogleDriveTokens(
            accessToken = access,
            refreshToken = refresh,
            expiresAtMillis = expiresAt
        )
    }

    private fun parseOAuthError(body: String): String? {
        if (body.isBlank()) return null
        return runCatching {
            val obj = json.parseToJsonElement(body).jsonObject
            val desc = obj["error_description"]?.jsonPrimitive?.content
            val err = obj["error"]?.jsonPrimitive?.content
            desc ?: err
        }.getOrNull()
    }

    private fun generateRandomUrlSafe(byteLength: Int): String {
        val bytes = ByteArray(byteLength)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    private fun computeS256Challenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    companion object {
        const val CLIENT_ID = "948823807312-h90gaoapc0l2sujagvjndqceshp6f4mf.apps.googleusercontent.com"
        const val REDIRECT_SCHEME = "com.googleusercontent.apps.948823807312-h90gaoapc0l2sujagvjndqceshp6f4mf"
        const val REDIRECT_URI = "$REDIRECT_SCHEME:/oauth2redirect"
        const val AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
        const val TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
        const val SCOPE = "https://www.googleapis.com/auth/drive.file"

        private const val TOKEN_EXPIRY_BUFFER_MS = 60_000L

        fun isOAuthRedirectUri(uri: Uri?): Boolean {
            if (uri == null) return false
            return uri.scheme.equals(REDIRECT_SCHEME, ignoreCase = true) &&
                uri.path == "/oauth2redirect"
        }

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(300, TimeUnit.SECONDS)
            .build()
    }
}
