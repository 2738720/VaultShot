package com.vaultshot.app.domain.share

import android.content.Context
import com.vaultshot.app.data.local.ScreenshotEntity
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody

/**
 * Client for `https://litterbox.catbox.moe/resources/internals/api.php` (up to 1 GB, 72h expiry).
 */
class LitterboxClient(
    private val context: Context,
    private val httpClient: OkHttpClient = defaultOkHttpClient()
) {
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
                stage = "Uploading to Large Files (litterbox.catbox.moe)…",
                fraction = 0.20f,
                currentItem = 1,
                totalItems = itemCount
            )
        )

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
        val mediaType = resolvedMimeType.toMediaTypeOrNull() ?: "application/octet-stream".toMediaType()

        val (plainUrl, actualBytes) = withResolvedUploadFile(
            context = context,
            payload = payload,
            fileName = uploadFileName
        ) { uploadFile ->
            val requestBody = ProgressRequestBody(
                delegate = uploadFile.asRequestBody(mediaType),
                coroutineContext = coroutineCtx
            ) { sent, total ->
                val frac = (0.20f + 0.74f * (sent.toFloat() / total.coerceAtLeast(1L).toFloat()))
                    .coerceIn(0.20f, 0.94f)
                onProgress(
                    ShareUploadProgress(
                        stage = "Uploading to Large Files (litterbox.catbox.moe)…",
                        fraction = frac,
                        currentItem = itemCount,
                        totalItems = itemCount
                    )
                )
            }

            val multipartBody = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("reqtype", "fileupload")
                .addFormDataPart("time", DEFAULT_TIME_LIMIT)
                .addFormDataPart("fileToUpload", uploadFileName, requestBody)
                .build()

            val request = Request.Builder()
                .url(UPLOAD_URL)
                .header("User-Agent", BROWSER_USER_AGENT)
                .header("Connection", "close")
                .post(multipartBody)
                .build()

            val url = try {
                httpClient.newCall(request).execute().use { response ->
                    val raw = response.body?.string()?.trim().orEmpty()
                    if (!response.isSuccessful) {
                        throw IOException(
                            "litterbox.catbox.moe upload failed (HTTP ${response.code})${if (raw.isNotBlank()) ": ${raw.take(160)}" else ""}"
                        )
                    }
                    parsePlainTextUrl(raw)
                        ?: throw IOException(
                            "litterbox.catbox.moe did not return a valid URL${if (raw.isNotBlank()) ": ${raw.take(160)}" else ""}"
                        )
                }
            } catch (e: SocketTimeoutException) {
                throw IOException(
                    "litterbox.catbox.moe timed out waiting for server response. Try again or use Extended Link (gofile.io).",
                    e
                )
            }
            url to uploadFile.length()
        }

        onProgress(
            ShareUploadProgress(
                stage = "Finalizing Large Files link…",
                fraction = 0.97f,
                currentItem = itemCount,
                totalItems = itemCount
            )
        )

        ShareLinkResult(
            url = plainUrl,
            backend = ResolvedShareBackend.LITTERBOX,
            itemCount = itemCount,
            expiryLabel = "Expires in 3 days",
            isEncrypted = false,
            totalBytes = actualBytes
        )
    }

    internal fun parsePlainTextUrl(raw: String): String? {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("https://") || trimmed.startsWith("http://")) {
            trimmed
        } else {
            null
        }
    }

    companion object {
        const val UPLOAD_URL = "https://litterbox.catbox.moe/resources/internals/api.php"
        const val DEFAULT_TIME_LIMIT = "72h"
        const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
        const val CONNECT_TIMEOUT_SECONDS = 20L
        const val WRITE_TIMEOUT_SECONDS = 60L
        const val READ_TIMEOUT_SECONDS = 30L

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val req = chain.request()
                val requestWithUa = if (req.header("User-Agent").isNullOrBlank()) {
                    req.newBuilder()
                        .header("User-Agent", BROWSER_USER_AGENT)
                        .build()
                } else {
                    req
                }
                chain.proceed(requestWithUa)
            }
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }
}
