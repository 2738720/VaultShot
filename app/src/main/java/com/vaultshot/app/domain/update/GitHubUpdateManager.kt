package com.vaultshot.app.domain.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.vaultshot.app.BuildConfig
import com.vaultshot.app.data.preferences.VaultPreferences
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

class GitHubUpdateManager(
    private val context: Context,
    private val preferences: VaultPreferences,
    private val appScope: CoroutineScope
) {

    private val _uiState = MutableStateFlow<AppUpdateUiState>(AppUpdateUiState.Idle)
    val uiState: StateFlow<AppUpdateUiState> = _uiState.asStateFlow()

    private val _isChecking = MutableStateFlow(false)
    val isChecking: StateFlow<Boolean> = _isChecking.asStateFlow()

    private val _statusMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val statusMessages: SharedFlow<String> = _statusMessages.asSharedFlow()

    private val hasAutoCheckedSession = AtomicBoolean(false)

    @Volatile
    private var activeDownloadCall: Call? = null
    private var activeDownloadJob: Job? = null

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun checkForUpdateOnStartupIfEnabled() {
        if (!hasAutoCheckedSession.compareAndSet(false, true)) return
        appScope.launch {
            val settings = preferences.settingsFlow.first()
            if (!settings.autoCheckUpdates) {
                // Respect offline preference strictly: zero network requests.
                return@launch
            }
            checkForUpdateInternal(
                isManual = false,
                skippedVersion = settings.skippedUpdateVersion
            )
        }
    }

    fun checkForUpdateManually() {
        if (_isChecking.value) return
        if (_uiState.value is AppUpdateUiState.Downloading) {
            _statusMessages.tryEmit("An update download is already in progress")
            return
        }
        appScope.launch {
            checkForUpdateInternal(isManual = true, skippedVersion = "")
        }
    }

    private suspend fun checkForUpdateInternal(
        isManual: Boolean,
        skippedVersion: String
    ) {
        if (_uiState.value is AppUpdateUiState.Downloading) return
        _isChecking.value = true
        try {
            val outcome = withContext(Dispatchers.IO) {
                fetchLatestRelease()
            }
            when (outcome) {
                is FetchOutcome.Success -> {
                    val info = outcome.info
                    val isStrictlyNewer = compareSemVer(info.versionName, BuildConfig.VERSION_NAME) > 0
                    if (!isStrictlyNewer) {
                        if (isManual) {
                            _statusMessages.tryEmit("VaultShot v${BuildConfig.VERSION_NAME} is up to date")
                        }
                        return
                    }
                    if (!isManual && skippedVersion.isNotBlank() &&
                        normalizeVersion(skippedVersion) == normalizeVersion(info.versionName)
                    ) {
                        return
                    }
                    _uiState.value = AppUpdateUiState.UpdateAvailableDialog(info)
                }

                is FetchOutcome.NoCompatibleAsset -> {
                    if (isManual) {
                        _statusMessages.tryEmit(
                            "Version v${outcome.versionName} is out, but no compatible APK was found yet"
                        )
                    }
                }

                is FetchOutcome.RateLimited -> {
                    if (isManual) {
                        _statusMessages.tryEmit(
                            "GitHub API rate limit reached. Please try again in a little while."
                        )
                    }
                }

                is FetchOutcome.Failure -> {
                    if (isManual) {
                        _statusMessages.tryEmit(outcome.message)
                    }
                }
            }
        } finally {
            _isChecking.value = false
        }
    }

    private sealed interface FetchOutcome {
        data class Success(val info: AppUpdateInfo) : FetchOutcome
        data class NoCompatibleAsset(val versionName: String) : FetchOutcome
        data object RateLimited : FetchOutcome
        data class Failure(val message: String) : FetchOutcome
    }

    private fun fetchLatestRelease(): FetchOutcome {
        val request = Request.Builder()
            .url(LATEST_RELEASE_URL)
            .header("Accept", GITHUB_ACCEPT_HEADER)
            .header("User-Agent", "VaultShot-Android/${BuildConfig.VERSION_NAME}")
            .get()
            .build()

        return try {
            httpClient.newCall(request).execute().use { response ->
                val rateRemaining = response.header("X-RateLimit-Remaining")
                if (response.code == 429 || (response.code == 403 && rateRemaining == "0")) {
                    return FetchOutcome.RateLimited
                }
                if (response.code == 403) {
                    return FetchOutcome.RateLimited
                }
                if (response.code == 404) {
                    return FetchOutcome.Failure("No published GitHub release found yet.")
                }
                if (!response.isSuccessful) {
                    return FetchOutcome.Failure("Couldn't check GitHub Releases (HTTP ${response.code}).")
                }

                val bodyString = response.body?.string().orEmpty()
                if (bodyString.isBlank()) {
                    return FetchOutcome.Failure("Received an empty response from GitHub.")
                }

                val json = JSONObject(bodyString)
                val tagName = json.optString("tag_name").trim()
                if (tagName.isBlank()) {
                    return FetchOutcome.Failure("Latest GitHub release is missing a version tag.")
                }
                val cleanVersion = normalizeVersion(tagName)
                val releaseTitle = json.optString("name").trim().ifBlank { "VaultShot v$cleanVersion" }
                val releaseNotes = json.optString("body").trim()
                    .ifBlank { "Bug fixes and improvements." }
                val htmlUrl = json.optString("html_url").trim()

                val assetsJson = json.optJSONArray("assets")
                val assets = buildList {
                    if (assetsJson != null) {
                        for (i in 0 until assetsJson.length()) {
                            val item = assetsJson.optJSONObject(i) ?: continue
                            val assetName = item.optString("name").trim()
                            val downloadUrl = item.optString("browser_download_url").trim()
                            val size = item.optLong("size", -1L)
                            if (assetName.isNotBlank() && isTrustedHttpsGitHubUrl(downloadUrl)) {
                                add(
                                    GitHubReleaseAsset(
                                        name = assetName,
                                        downloadUrl = downloadUrl,
                                        sizeBytes = size
                                    )
                                )
                            }
                        }
                    }
                }

                val matchedAsset = selectBestApkAsset(assets, Build.SUPPORTED_ABIS)
                    ?: return FetchOutcome.NoCompatibleAsset(cleanVersion)

                FetchOutcome.Success(
                    AppUpdateInfo(
                        versionName = cleanVersion,
                        tagName = tagName,
                        releaseTitle = releaseTitle,
                        releaseNotes = releaseNotes,
                        asset = matchedAsset,
                        htmlUrl = htmlUrl
                    )
                )
            }
        } catch (_: IOException) {
            FetchOutcome.Failure("Unable to reach GitHub. Check your internet connection.")
        } catch (_: Exception) {
            FetchOutcome.Failure("Failed to read update information from GitHub.")
        }
    }

    fun dismissForLater() {
        if (_uiState.value !is AppUpdateUiState.Downloading) {
            _uiState.value = AppUpdateUiState.Idle
        }
    }

    fun skipVersion(versionName: String) {
        val clean = normalizeVersion(versionName)
        appScope.launch {
            preferences.setSkippedUpdateVersion(clean)
        }
        _uiState.value = AppUpdateUiState.Idle
        _statusMessages.tryEmit("Skipped v$clean")
    }

    fun startDownload(info: AppUpdateInfo) {
        cancelDownloadInternal(clearState = false)

        val totalHint = info.asset.sizeBytes.coerceAtLeast(0L)
        _uiState.value = AppUpdateUiState.Downloading(
            info = info,
            downloadedBytes = 0L,
            totalBytes = totalHint,
            progressPercent = 0
        )

        activeDownloadJob = appScope.launch(Dispatchers.IO) {
            var targetFile: File? = null
            try {
                val updatesDir = File(context.cacheDir, UPDATES_SUBDIR).apply { mkdirs() }
                // Clean any previous downloaded APKs before starting
                updatesDir.listFiles()?.forEach { old ->
                    runCatching { old.delete() }
                }

                val safeVersion = info.versionName.replace(Regex("[^0-9A-Za-z._-]"), "_")
                val apkFile = File(updatesDir, "vaultshot-$safeVersion.apk")
                targetFile = apkFile

                if (!isTrustedHttpsGitHubUrl(info.asset.downloadUrl)) {
                    throw IOException("Untrusted download URL")
                }

                val request = Request.Builder()
                    .url(info.asset.downloadUrl)
                    .header("User-Agent", "VaultShot-Android/${BuildConfig.VERSION_NAME}")
                    .get()
                    .build()

                val call = httpClient.newCall(request)
                activeDownloadCall = call

                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Download failed (HTTP ${response.code})")
                    }
                    val body = response.body ?: throw IOException("Empty download body")
                    val contentLength = body.contentLength().takeIf { it > 0L } ?: totalHint

                    body.byteStream().use { input ->
                        FileOutputStream(apkFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            var downloaded = 0L
                            var lastUiUpdateMs = 0L

                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                downloaded += read

                                val now = System.currentTimeMillis()
                                if (now - lastUiUpdateMs >= 100L || (contentLength > 0L && downloaded >= contentLength)) {
                                    lastUiUpdateMs = now
                                    val pct = if (contentLength > 0L) {
                                        ((downloaded * 100L) / contentLength).toInt().coerceIn(0, 100)
                                    } else {
                                        0
                                    }
                                    _uiState.value = AppUpdateUiState.Downloading(
                                        info = info,
                                        downloadedBytes = downloaded,
                                        totalBytes = contentLength,
                                        progressPercent = pct
                                    )
                                }
                            }
                            output.flush()
                        }
                    }
                }

                if (!apkFile.exists() || apkFile.length() <= 0L) {
                    throw IOException("Downloaded APK file is empty")
                }

                if (canInstallPackages(context)) {
                    val launched = withContext(Dispatchers.Main) {
                        launchApkInstaller(context, apkFile)
                    }
                    _uiState.value = AppUpdateUiState.Idle
                    if (!launched) {
                        _statusMessages.tryEmit("Unable to open the Android package installer")
                    }
                } else {
                    _uiState.value = AppUpdateUiState.NeedsInstallPermission(
                        info = info,
                        apkFile = apkFile
                    )
                }
            } catch (ce: CancellationException) {
                targetFile?.let { runCatching { it.delete() } }
                throw ce
            } catch (e: Exception) {
                targetFile?.let { runCatching { it.delete() } }
                _uiState.value = AppUpdateUiState.Idle
                _statusMessages.tryEmit(
                    e.message?.takeIf { it.isNotBlank() }
                        ?: "Update download failed. Please check your connection."
                )
            } finally {
                activeDownloadCall = null
            }
        }
    }

    fun cancelDownload() {
        cancelDownloadInternal(clearState = true)
        _statusMessages.tryEmit("Update download cancelled")
    }

    private fun cancelDownloadInternal(clearState: Boolean) {
        activeDownloadCall?.cancel()
        activeDownloadCall = null
        activeDownloadJob?.cancel()
        activeDownloadJob = null
        if (clearState) {
            _uiState.value = AppUpdateUiState.Idle
        }
        appScope.launch(Dispatchers.IO) {
            val updatesDir = File(context.cacheDir, UPDATES_SUBDIR)
            updatesDir.listFiles()?.forEach { runCatching { it.delete() } }
        }
    }

    fun onInstallPermissionFlowReturned(activityContext: Context) {
        val current = _uiState.value
        if (current !is AppUpdateUiState.NeedsInstallPermission) return
        if (canInstallPackages(activityContext)) {
            val launched = launchApkInstaller(activityContext, current.apkFile)
            _uiState.value = AppUpdateUiState.Idle
            if (!launched) {
                _statusMessages.tryEmit("Unable to open the Android package installer")
            }
        }
    }

    fun canInstallPackages(ctx: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun createUnknownAppSourcesIntent(ctx: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${ctx.packageName}")
            )
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }
    }

    fun launchApkInstaller(ctx: Context, apkFile: File): Boolean {
        return runCatching {
            val apkUri = FileProvider.getUriForFile(
                ctx,
                "${ctx.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(installIntent)
            true
        }.getOrDefault(false)
    }

    companion object {
        const val LATEST_RELEASE_URL =
            "https://api.github.com/repos/2738720/VaultShot/releases/latest"
        private const val GITHUB_ACCEPT_HEADER = "application/vnd.github+json"
        private const val UPDATES_SUBDIR = "updates"

        fun normalizeVersion(raw: String): String {
            return raw.trim().removePrefix("v").removePrefix("V").trim()
        }

        /**
         * Numeric semantic version comparison (major.minor.patch).
         * Returns > 0 if [latest] is strictly newer than [current], 0 if equal, < 0 if older.
         */
        fun compareSemVer(latest: String, current: String): Int {
            val latestParts = parseSemVerParts(latest)
            val currentParts = parseSemVerParts(current)
            val maxLen = maxOf(latestParts.size, currentParts.size)
            for (i in 0 until maxLen) {
                val a = latestParts.getOrElse(i) { 0 }
                val b = currentParts.getOrElse(i) { 0 }
                if (a != b) return a.compareTo(b)
            }
            return 0
        }

        private fun parseSemVerParts(raw: String): List<Int> {
            val clean = normalizeVersion(raw)
                .substringBefore('-')
                .substringBefore('+')
            if (clean.isBlank()) return listOf(0, 0, 0)
            val nums = clean.split('.').map { segment ->
                segment.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
            }
            return if (nums.size >= 3) {
                nums.take(3)
            } else {
                nums + List(3 - nums.size) { 0 }
            }
        }

        fun selectBestApkAsset(
            assets: List<GitHubReleaseAsset>,
            supportedAbis: Array<String>
        ): GitHubReleaseAsset? {
            val apkAssets = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
            if (apkAssets.isEmpty()) return null

            val supportsArm64 = supportedAbis.any { it.equals("arm64-v8a", ignoreCase = true) }
            if (supportsArm64) {
                apkAssets.firstOrNull { it.name.endsWith("-arm64.apk", ignoreCase = true) }
                    ?.let { return it }
                apkAssets.firstOrNull { it.name.contains("arm64", ignoreCase = true) }
                    ?.let { return it }
            } else {
                apkAssets.firstOrNull { it.name.endsWith("-arm32.apk", ignoreCase = true) }
                    ?.let { return it }
                apkAssets.firstOrNull {
                    it.name.contains("arm32", ignoreCase = true) ||
                        it.name.contains("armeabi-v7a", ignoreCase = true)
                }?.let { return it }
            }
            return apkAssets.first()
        }

        fun isTrustedHttpsGitHubUrl(url: String): Boolean {
            val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return false
            if (!parsed.scheme.equals("https", ignoreCase = true)) return false
            val host = parsed.host?.lowercase() ?: return false
            return host == "github.com" ||
                host.endsWith(".github.com") ||
                host == "githubusercontent.com" ||
                host.endsWith(".githubusercontent.com")
        }
    }
}
