package com.vaultshot.app.domain.share

import android.content.Context
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.preferences.VaultPreferences
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink

/**
 * 1-step ShareX endpoint client for `https://storage.to/api/sharex/upload`.
 */
class StorageToClient(
    private val context: Context,
    @Suppress("UNUSED_PARAMETER")
    preferences: VaultPreferences? = null,
    private val httpClient: OkHttpClient = defaultOkHttpClient()
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun upload(
        items: List<ScreenshotEntity>,
        @Suppress("UNUSED_PARAMETER")
        expiry: ShareExpiryOption = ShareExpiryOption.THREE_DAYS,
        stripExif: Boolean = true,
        onProgress: (ShareUploadProgress) -> Unit
    ): ShareLinkResult = withContext(Dispatchers.IO) {
        if (items.isEmpty()) {
            throw IllegalArgumentException("No items selected to upload")
        }

        val payload = MediaUploadSource.prepareUploadPayload(
            context = context,
            items = items,
            stripExif = stripExif
        ) { done, total ->
            onProgress(
                ShareUploadProgress(
                    stage = "Packaging $done of $total into ${MediaUploadSource.buildShareZipFileName()}…",
                    fraction = (0.04f + 0.14f * (done.toFloat() / total.coerceAtLeast(1))).coerceIn(0.04f, 0.18f),
                    currentItem = done,
                    totalItems = total
                )
            )
        }

        try {
            uploadPayload(
                payload = payload,
                itemCount = items.size,
                onProgress = onProgress
            )
        } finally {
            runCatching { payload.cleanup() }
        }
    }

    suspend fun uploadPayload(
        payload: ResolvedUploadFile,
        itemCount: Int,
        onProgress: (ShareUploadProgress) -> Unit
    ): ShareLinkResult = withContext(Dispatchers.IO) {
        val coroutineCtx = currentCoroutineContext()
        coroutineCtx.ensureActive()

        onProgress(
            ShareUploadProgress(
                stage = "Uploading to Quick Preview (storage.to)…",
                fraction = 0.20f,
                currentItem = 1,
                totalItems = itemCount
            )
        )

        val totalBytes = payload.sizeBytes.coerceAtLeast(1L)
        val resolvedMimeType = MediaUploadSource.resolveActualMimeType(
            explicitMime = payload.mimeType,
            fileName = payload.displayName,
            fallbackMime = "image/jpeg",
            openInputStream = payload.openInputStream
        )
        val uploadFileName = MediaUploadSource.ensureExtensionMatchesMime(
            fileName = payload.displayName,
            mimeType = resolvedMimeType
        )
        val mediaType = resolvedMimeType.toMediaTypeOrNull() ?: "image/jpeg".toMediaTypeOrNull()
        val fileBody = object : RequestBody() {
            override fun contentType() = mediaType
            override fun contentLength() = payload.sizeBytes

            override fun writeTo(sink: BufferedSink) {
                var sent = 0L
                val buffer = ByteArray(STREAM_BUFFER_BYTES)
                payload.openInputStream().use { input ->
                    while (true) {
                        coroutineCtx.ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        sink.write(buffer, 0, read)
                        sent += read
                        val frac = (0.20f + 0.74f * (sent.toFloat() / totalBytes.toFloat())).coerceIn(0.20f, 0.94f)
                        onProgress(
                            ShareUploadProgress(
                                stage = "Uploading to Quick Preview (storage.to)…",
                                fraction = frac,
                                currentItem = itemCount,
                                totalItems = itemCount
                            )
                        )
                    }
                }
            }
        }

        val multipartBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", uploadFileName, fileBody)
            .build()

        val request = Request.Builder()
            .url(SHAREX_UPLOAD_URL)
            .header("Accept", "application/json")
            .post(multipartBody)
            .build()

        val shareUrl = httpClient.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val msg = extractErrorMessage(raw) ?: "HTTP ${response.code}"
                throw IOException("storage.to upload failed (HTTP ${response.code}): $msg")
            }
            parseUrlFromResponse(raw)
                ?: throw IOException("storage.to did not return a url in response")
        }

        onProgress(
            ShareUploadProgress(
                stage = "Finalizing Quick Preview link…",
                fraction = 0.97f,
                currentItem = itemCount,
                totalItems = itemCount
            )
        )

        ShareLinkResult(
            url = shareUrl,
            backend = ResolvedShareBackend.STORAGE_TO,
            itemCount = itemCount,
            expiryLabel = "Expires in 3 days",
            isEncrypted = false,
            totalBytes = payload.sizeBytes
        )
    }

    internal fun parseUrlFromResponse(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val root = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull() ?: return null
        root.stringField("url", "short_url", "download_url", "link")?.let { return normalizePublicUrl(it) }
        (root["data"] as? JsonObject)?.stringField("url", "short_url", "download_url", "link")
            ?.let { return normalizePublicUrl(it) }
        (root["file"] as? JsonObject)?.stringField("url", "short_url", "download_url", "link")
            ?.let { return normalizePublicUrl(it) }
        return null
    }

    private fun extractErrorMessage(raw: String): String? {
        if (raw.isBlank()) return null
        return runCatching {
            val obj = json.parseToJsonElement(raw).jsonObject
            obj.stringField("error", "message", "detail")
        }.getOrNull() ?: raw.trim().take(160)
    }

    private fun normalizePublicUrl(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("/") -> "$PUBLIC_BASE_URL$trimmed"
            else -> "$PUBLIC_BASE_URL/$trimmed"
        }
    }

    private fun JsonObject.stringField(vararg keys: String): String? {
        for (k in keys) {
            val value: JsonElement = this[k] ?: continue
            val text = (value as? JsonPrimitive)?.contentOrNull?.trim()
            if (!text.isNullOrBlank()) return text
        }
        return null
    }

    companion object {
        const val SHAREX_UPLOAD_URL = "https://storage.to/api/sharex/upload"
        private const val PUBLIC_BASE_URL = "https://storage.to"
        private const val STREAM_BUFFER_BYTES = 32 * 1024

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(180, TimeUnit.SECONDS)
            .build()
    }
}
