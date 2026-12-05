package com.vaultshot.app.domain.backup

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody

/**
 * S3-compatible backup provider using OkHttp + AWS SigV4 HMAC-SHA256.
 * Supports Cloudflare R2, Backblaze B2, AWS S3, Wasabi, DigitalOcean Spaces,
 * Hetzner, Storj, MinIO, and Custom S3 endpoints.
 */
class S3BackupProvider(
    override val providerName: String,
    private val credentials: S3Credentials,
    private val httpClient: OkHttpClient = defaultOkHttpClient()
) : CloudBackupProvider {

    override suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val baseUrl = buildBucketUrl()
                ?: throw IllegalArgumentException("Invalid S3 endpoint URL or bucket name")
            validateCredentials()

            val listUrl = baseUrl.newBuilder()
                .addQueryParameter("list-type", "2")
                .addQueryParameter("max-keys", "1")
                .build()

            val signed = AwsSigV4Signer.signRequest(
                request = Request.Builder().url(listUrl).get().build(),
                accessKey = credentials.accessKey.trim(),
                secretKey = credentials.secretKey.trim(),
                region = effectiveRegion()
            )

            httpClient.newCall(signed).execute().use { response ->
                if (response.isSuccessful) {
                    "Connected to $providerName (${credentials.bucket.trim()})"
                } else {
                    val body = response.body?.string().orEmpty()
                    val detail = extractS3ErrorMessage(body) ?: "HTTP ${response.code}"
                    throw IOException("$providerName error: $detail")
                }
            }
        }
    }

    override suspend fun exists(remotePath: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            validateCredentials()
            val objectUrl = buildObjectUrl(remotePath)
                ?: throw IllegalArgumentException("Invalid S3 object URL")

            val signed = AwsSigV4Signer.signRequest(
                request = Request.Builder().url(objectUrl).head().build(),
                accessKey = credentials.accessKey.trim(),
                secretKey = credentials.secretKey.trim(),
                region = effectiveRegion()
            )

            httpClient.newCall(signed).execute().use { response ->
                when {
                    response.isSuccessful -> true
                    response.code == 404 -> false
                    else -> {
                        val body = response.body?.string().orEmpty()
                        val detail = extractS3ErrorMessage(body) ?: "HTTP ${response.code}"
                        throw IOException("S3 HEAD failed: $detail")
                    }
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
            validateCredentials()

            val objectUrl = buildObjectUrl(remotePath)
                ?: throw IllegalArgumentException("Invalid S3 object URL")
            val payloadHash = AwsSigV4Signer.sha256Hex(localFile)
            val mediaType = mimeType.toMediaTypeOrNull() ?: "application/octet-stream".toMediaTypeOrNull()
            val body = localFile.asRequestBody(mediaType)

            val rawRequest = Request.Builder()
                .url(objectUrl)
                .header("Content-Type", mimeType.ifBlank { "application/octet-stream" })
                .put(body)
                .build()

            val signed = AwsSigV4Signer.signRequest(
                request = rawRequest,
                accessKey = credentials.accessKey.trim(),
                secretKey = credentials.secretKey.trim(),
                region = effectiveRegion(),
                payloadSha256Hex = payloadHash
            )

            httpClient.newCall(signed).execute().use { response ->
                if (!response.isSuccessful) {
                    val errBody = response.body?.string().orEmpty()
                    val detail = extractS3ErrorMessage(errBody) ?: "HTTP ${response.code}"
                    throw IOException("S3 upload failed: $detail")
                }
            }
        }
    }

    private fun validateCredentials() {
        require(credentials.endpoint.isNotBlank()) { "Endpoint URL is required" }
        require(credentials.bucket.isNotBlank()) { "Bucket name is required" }
        require(credentials.accessKey.isNotBlank()) { "Access Key is required" }
        require(credentials.secretKey.isNotBlank()) { "Secret Key is required" }
        val parsed = normalizeEndpoint().toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Endpoint URL must start with https:// or http://")
        require(parsed.scheme == "https" || parsed.scheme == "http") {
            "Unsupported URL scheme"
        }
    }

    private fun effectiveRegion(): String = credentials.region.trim().ifBlank { "us-east-1" }

    private fun normalizeEndpoint(): String {
        val raw = credentials.endpoint.trim().trimEnd('/')
        return if (raw.startsWith("http://", ignoreCase = true) ||
            raw.startsWith("https://", ignoreCase = true)
        ) {
            raw
        } else {
            "https://$raw"
        }
    }

    internal fun buildBucketUrl(): HttpUrl? {
        val endpointUrl = normalizeEndpoint().toHttpUrlOrNull() ?: return null
        val bucket = credentials.bucket.trim()
        if (bucket.isEmpty()) return null

        return if (credentials.usePathStyle) {
            endpointUrl.newBuilder()
                .addPathSegment(bucket)
                .build()
        } else {
            val host = if (endpointUrl.host.startsWith("$bucket.", ignoreCase = true)) {
                endpointUrl.host
            } else {
                "$bucket.${endpointUrl.host}"
            }
            endpointUrl.newBuilder()
                .host(host)
                .build()
        }
    }

    internal fun buildObjectUrl(remotePath: String): HttpUrl? {
        val bucketUrl = buildBucketUrl() ?: return null
        val segments = BackupPathSanitizer.splitSegments(remotePath)
        if (segments.isEmpty()) return null
        val builder = bucketUrl.newBuilder()
        segments.forEach { builder.addPathSegment(it) }
        return builder.build()
    }

    private fun extractS3ErrorMessage(xml: String): String? {
        if (xml.isBlank()) return null
        val msgMatch = Regex("<Message>(.*?)</Message>", RegexOption.DOT_MATCHES_ALL).find(xml)
        val codeMatch = Regex("<Code>(.*?)</Code>", RegexOption.DOT_MATCHES_ALL).find(xml)
        val msg = msgMatch?.groupValues?.getOrNull(1)?.trim()
        val code = codeMatch?.groupValues?.getOrNull(1)?.trim()
        return when {
            !code.isNullOrBlank() && !msg.isNullOrBlank() -> "$code: $msg"
            !msg.isNullOrBlank() -> msg
            !code.isNullOrBlank() -> code
            else -> null
        }
    }

    companion object {
        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(300, TimeUnit.SECONDS)
            .build()
    }
}

object BackupPathSanitizer {
    private val UNSAFE_CHARS = Regex("[\\u0000-\\u001F\\\\:*?\"<>|]")

    fun splitSegments(remotePath: String): List<String> {
        return remotePath
            .replace('\\', '/')
            .split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." }
            .map { seg -> seg.replace(UNSAFE_CHARS, "_").ifBlank { "file" } }
    }

    fun sanitizeFileName(name: String, fallback: String = "media_file"): String {
        val cleaned = name.trim()
            .replace('/', '_')
            .replace('\\', '_')
            .replace("..", "_")
            .replace(UNSAFE_CHARS, "_")
            .trim('.')
        return cleaned.ifBlank { fallback }
    }
}
