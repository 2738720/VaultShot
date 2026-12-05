package com.vaultshot.app.domain.backup

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * WebDAV backup provider using OkHttp + Basic Auth.
 * Supports Nextcloud, ownCloud, Koofr, pCloud, Synology NAS, and Custom WebDAV servers.
 */
class WebDavBackupProvider(
    override val providerName: String,
    private val credentials: WebDavCredentials,
    private val httpClient: OkHttpClient = defaultOkHttpClient()
) : CloudBackupProvider {

    private val dirMutex = Mutex()
    private val verifiedDirs = mutableSetOf<String>()

    private val authHeader: String
        get() = Credentials.basic(credentials.username.trim(), credentials.password, Charsets.UTF_8)

    override suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val baseUrl = parseBaseUrl()
            require(credentials.username.isNotBlank()) { "Username is required" }
            require(credentials.password.isNotBlank()) { "Password is required" }

            val propfindBody = PROPFIND_XML.toRequestBody("application/xml; charset=utf-8".toMediaType())
            val request = Request.Builder()
                .url(baseUrl)
                .header("Authorization", authHeader)
                .header("Depth", "0")
                .method("PROPFIND", propfindBody)
                .build()

            httpClient.newCall(request).execute().use { response ->
                when {
                    response.code in 200..299 -> {
                        "Connected to $providerName"
                    }
                    response.code == 401 || response.code == 403 -> {
                        throw IOException("Authentication failed (HTTP ${response.code}) — check username/password")
                    }
                    response.code == 405 -> {
                        // Fallback OPTIONS check for servers disallowing root PROPFIND
                        val optionsReq = Request.Builder()
                            .url(baseUrl)
                            .header("Authorization", authHeader)
                            .method("OPTIONS", null)
                            .build()
                        httpClient.newCall(optionsReq).execute().use { optRes ->
                            if (optRes.isSuccessful) {
                                "Connected to $providerName"
                            } else {
                                throw IOException("WebDAV server returned HTTP ${optRes.code}")
                            }
                        }
                    }
                    else -> throw IOException("WebDAV connection failed (HTTP ${response.code})")
                }
            }
        }
    }

    override suspend fun exists(remotePath: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val baseUrl = parseBaseUrl()
            val segments = BackupPathSanitizer.splitSegments(remotePath)
            if (segments.isEmpty()) return@runCatching false

            val targetUrl = buildTargetUrl(baseUrl, segments, trailingSlash = false)
            val headReq = Request.Builder()
                .url(targetUrl)
                .header("Authorization", authHeader)
                .head()
                .build()

            httpClient.newCall(headReq).execute().use { response ->
                when {
                    response.code in 200..299 -> true
                    response.code == 404 -> false
                    response.code == 405 || response.code == 501 -> {
                        val propReq = Request.Builder()
                            .url(targetUrl)
                            .header("Authorization", authHeader)
                            .header("Depth", "0")
                            .method("PROPFIND", PROPFIND_XML.toRequestBody("application/xml; charset=utf-8".toMediaType()))
                            .build()
                        httpClient.newCall(propReq).execute().use { propRes ->
                            when {
                                propRes.code in 200..299 -> true
                                propRes.code == 404 -> false
                                else -> throw IOException("WebDAV exists check failed (HTTP ${propRes.code})")
                            }
                        }
                    }
                    else -> throw IOException("WebDAV exists check failed (HTTP ${response.code})")
                }
            }
        }
    }

    override suspend fun uploadFile(
        localFile: File,
        remotePath: String,
        mimeType: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (!localFile.exists() || !localFile.isFile) {
                throw IOException("Source file does not exist: ${localFile.name}")
            }
            val baseUrl = parseBaseUrl()
            val segments = BackupPathSanitizer.splitSegments(remotePath)
            if (segments.isEmpty()) throw IllegalArgumentException("Invalid remote path")

            if (segments.size > 1) {
                ensureDirectories(baseUrl, segments.dropLast(1))
            }

            val fileUrl = buildTargetUrl(baseUrl, segments, trailingSlash = false)
            val mediaType = mimeType.toMediaTypeOrNull() ?: "application/octet-stream".toMediaTypeOrNull()
            val body = localFile.asRequestBody(mediaType)

            val putReq = Request.Builder()
                .url(fileUrl)
                .header("Authorization", authHeader)
                .put(body)
                .build()

            httpClient.newCall(putReq).execute().use { response ->
                if (response.code !in 200..299) {
                    throw IOException("WebDAV upload failed (HTTP ${response.code})")
                }
            }
        }
    }

    private suspend fun ensureDirectories(baseUrl: HttpUrl, dirSegments: List<String>) {
        dirMutex.withLock {
            val prefix = mutableListOf<String>()
            for (segment in dirSegments) {
                prefix.add(segment)
                val cacheKey = prefix.joinToString("/")
                if (cacheKey in verifiedDirs) continue

                val dirUrl = buildTargetUrl(baseUrl, prefix, trailingSlash = true)
                val mkcolReq = Request.Builder()
                    .url(dirUrl)
                    .header("Authorization", authHeader)
                    .method("MKCOL", ByteArray(0).toRequestBody(null))
                    .build()

                val createdOrExists = httpClient.newCall(mkcolReq).execute().use { response ->
                    when (response.code) {
                        in 200..299, 405, 301, 302 -> true
                        401, 403 -> throw IOException("WebDAV directory permission denied (HTTP ${response.code})")
                        else -> checkDirExists(dirUrl)
                    }
                }
                if (!createdOrExists) {
                    throw IOException("Unable to create WebDAV directory: $cacheKey")
                }
                verifiedDirs.add(cacheKey)
            }
        }
    }

    private fun checkDirExists(dirUrl: HttpUrl): Boolean {
        val propReq = Request.Builder()
            .url(dirUrl)
            .header("Authorization", authHeader)
            .header("Depth", "0")
            .method("PROPFIND", PROPFIND_XML.toRequestBody("application/xml; charset=utf-8".toMediaType()))
            .build()
        return httpClient.newCall(propReq).execute().use { it.code in 200..299 }
    }

    private fun parseBaseUrl(): HttpUrl {
        val raw = credentials.serverUrl.trim().trimEnd('/')
        require(raw.isNotBlank()) { "WebDAV server URL is required" }
        val normalized = if (raw.startsWith("http://", ignoreCase = true) ||
            raw.startsWith("https://", ignoreCase = true)
        ) {
            raw
        } else {
            "https://$raw"
        }
        return normalized.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid WebDAV server URL")
    }

    private fun buildTargetUrl(baseUrl: HttpUrl, segments: List<String>, trailingSlash: Boolean): HttpUrl {
        val builder = baseUrl.newBuilder()
        segments.forEach { builder.addPathSegment(it) }
        if (trailingSlash) {
            builder.addPathSegment("")
        }
        return builder.build()
    }

    companion object {
        private const val PROPFIND_XML =
            """<?xml version="1.0" encoding="utf-8"?><propfind xmlns="DAV:"><prop/></propfind>"""

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(300, TimeUnit.SECONDS)
            .build()
    }
}
