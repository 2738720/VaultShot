package com.vaultshot.app.domain.share

import android.content.Context
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.preferences.VaultPreferences
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink

class StorageToClient(
    private val context: Context,
    private val preferences: VaultPreferences,
    private val httpClient: OkHttpClient = defaultOkHttpClient()
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun upload(
        items: List<ScreenshotEntity>,
        expiry: ShareExpiryOption,
        stripExif: Boolean = true,
        onProgress: (ShareUploadProgress) -> Unit
    ): ShareLinkResult = withContext(Dispatchers.IO) {
        if (items.isEmpty()) {
            throw IllegalArgumentException("No items selected to upload")
        }

        val visitorToken = preferences.getOrCreateStorageToVisitorToken()
        val resolvedFiles = ArrayList<ResolvedUploadFile>(items.size)

        try {
            onProgress(
                ShareUploadProgress(
                    stage = "Preparing ${items.size} file${if (items.size == 1) "" else "s"}…",
                    fraction = 0.04f,
                    currentItem = 0,
                    totalItems = items.size
                )
            )

            for (item in items) {
                currentCoroutineContext().ensureActive()
                resolvedFiles += MediaUploadSource.resolveFile(context, item, stripExif = stripExif)
            }

            val totalBytes = resolvedFiles.sumOf { it.sizeBytes.coerceAtLeast(1L) }.coerceAtLeast(1L)
            var uploadedBytesBeforeCurrent = 0L

            var collectionId: String? = null
            var collectionUrl: String? = null
            if (resolvedFiles.size >= 2) {
                onProgress(
                    ShareUploadProgress(
                        stage = "Creating web gallery…",
                        fraction = 0.08f,
                        currentItem = 0,
                        totalItems = resolvedFiles.size
                    )
                )
                val collection = createCollection(
                    visitorToken = visitorToken,
                    expectedCount = resolvedFiles.size
                )
                collectionId = collection.first
                collectionUrl = collection.second
            }

            var singleFileUrl: String? = null
            val coroutineCtx = currentCoroutineContext()

            resolvedFiles.forEachIndexed { index, file ->
                coroutineCtx.ensureActive()

                onProgress(
                    ShareUploadProgress(
                        stage = if (resolvedFiles.size == 1) {
                            "Initializing upload…"
                        } else {
                            "Uploading ${index + 1} of ${resolvedFiles.size}…"
                        },
                        fraction = (0.08f + 0.84f * (uploadedBytesBeforeCurrent.toFloat() / totalBytes.toFloat()))
                            .coerceIn(0.08f, 0.94f),
                        currentItem = index + 1,
                        totalItems = resolvedFiles.size
                    )
                )

                val initResult = initUpload(
                    visitorToken = visitorToken,
                    filename = file.displayName,
                    contentType = file.mimeType,
                    sizeBytes = file.sizeBytes,
                    expiryDays = expiry.storageToDays
                )

                val confirmedParts = if (initResult.parts.isNotEmpty()) {
                    uploadMultipart(
                        file = file,
                        parts = initResult.parts,
                        chunkSize = initResult.chunkSize,
                        onBytesUploaded = { fileBytesSent ->
                            val globalFraction = ((uploadedBytesBeforeCurrent + fileBytesSent).toFloat() / totalBytes.toFloat())
                                .coerceIn(0f, 1f)
                            onProgress(
                                ShareUploadProgress(
                                    stage = if (resolvedFiles.size == 1) {
                                        "Uploading to Quick Gallery…"
                                    } else {
                                        "Uploading ${index + 1} of ${resolvedFiles.size}…"
                                    },
                                    fraction = (0.10f + 0.82f * globalFraction).coerceIn(0.10f, 0.94f),
                                    currentItem = index + 1,
                                    totalItems = resolvedFiles.size
                                )
                            )
                        }
                    )
                } else {
                    val uploadUrl = initResult.uploadUrl
                        ?: throw IOException("storage.to did not return an upload URL")
                    uploadSinglePut(
                        uploadUrl = uploadUrl,
                        file = file,
                        onBytesUploaded = { fileBytesSent ->
                            val globalFraction = ((uploadedBytesBeforeCurrent + fileBytesSent).toFloat() / totalBytes.toFloat())
                                .coerceIn(0f, 1f)
                            onProgress(
                                ShareUploadProgress(
                                    stage = if (resolvedFiles.size == 1) {
                                        "Uploading to Quick Gallery…"
                                    } else {
                                        "Uploading ${index + 1} of ${resolvedFiles.size}…"
                                    },
                                    fraction = (0.10f + 0.82f * globalFraction).coerceIn(0.10f, 0.94f),
                                    currentItem = index + 1,
                                    totalItems = resolvedFiles.size
                                )
                            )
                        }
                    )
                    emptyList()
                }

                coroutineCtx.ensureActive()
                val confirmedUrl = confirmUpload(
                    visitorToken = visitorToken,
                    uploadId = initResult.uploadId,
                    collectionId = collectionId,
                    parts = confirmedParts
                )
                if (resolvedFiles.size == 1) {
                    singleFileUrl = confirmedUrl
                }

                uploadedBytesBeforeCurrent += file.sizeBytes.coerceAtLeast(1L)
            }

            onProgress(
                ShareUploadProgress(
                    stage = "Finalizing gallery link…",
                    fraction = 0.97f,
                    currentItem = resolvedFiles.size,
                    totalItems = resolvedFiles.size
                )
            )

            val finalUrl = if (resolvedFiles.size >= 2) {
                collectionUrl ?: collectionId?.let { "$PUBLIC_BASE_URL/c/$it" }
                    ?: throw IOException("storage.to collection link was not returned")
            } else {
                singleFileUrl ?: throw IOException("storage.to file link was not returned")
            }

            ShareLinkResult(
                url = finalUrl,
                backend = ResolvedShareBackend.STORAGE_TO,
                itemCount = resolvedFiles.size,
                expiryLabel = "Expires in 3 days",
                isEncrypted = false,
                totalBytes = totalBytes
            )
        } finally {
            resolvedFiles.forEach { file -> runCatching { file.cleanup() } }
        }
    }

    private fun createCollection(
        visitorToken: String,
        expectedCount: Int
    ): Pair<String, String?> {
        val payload = buildJsonObject {
            put("expected_file_count", expectedCount)
        }.toString()

        val root = postJson(
            url = "$API_BASE_URL/collection",
            visitorToken = visitorToken,
            jsonBody = payload
        )

        val collectionObj = root["collection"] as? JsonObject ?: root
        val id = collectionObj.stringField("id", "collection_id")
            ?: throw IOException("Missing collection ID from storage.to")
        val url = normalizePublicUrl(collectionObj.stringField("url", "collection_url"))
            ?: "$PUBLIC_BASE_URL/c/$id"
        return id to url
    }

    private fun initUpload(
        visitorToken: String,
        filename: String,
        contentType: String,
        sizeBytes: Long,
        expiryDays: Int
    ): InitUploadResponse {
        val withExpiryPayload = buildJsonObject {
            put("filename", filename)
            put("content_type", contentType)
            put("size", sizeBytes)
            put("expiry_days", expiryDays)
        }.toString()

        val root = try {
            postJson(
                url = "$API_BASE_URL/upload/init",
                visitorToken = visitorToken,
                jsonBody = withExpiryPayload
            )
        } catch (e: HttpStatusException) {
            if (e.code == 400 || e.code == 422) {
                // Retry with minimal schema in case anonymous tier locks expiry
                val fallbackPayload = buildJsonObject {
                    put("filename", filename)
                    put("content_type", contentType)
                    put("size", sizeBytes)
                }.toString()
                postJson(
                    url = "$API_BASE_URL/upload/init",
                    visitorToken = visitorToken,
                    jsonBody = fallbackPayload
                )
            } else {
                throw e
            }
        }

        val uploadId = root.stringField("upload_id", "uploadId", "id")
            ?: throw IOException("Missing upload_id from storage.to")
        val uploadUrl = root.stringField("upload_url", "uploadUrl", "url", "presigned_url")
        val chunkSize = root["chunk_size"]?.jsonPrimitive?.longOrNull
            ?: root["part_size"]?.jsonPrimitive?.longOrNull
            ?: DEFAULT_MULTIPART_CHUNK_BYTES

        val rawParts = (root["parts"] as? JsonArray) ?: (root["urls"] as? JsonArray)
        val parsedParts = rawParts?.mapIndexedNotNull { idx, elem ->
            when (elem) {
                is JsonPrimitive -> elem.contentOrNull?.let { UploadPartInfo(idx + 1, it) }
                is JsonObject -> {
                    val url = elem.stringField("url", "upload_url", "presigned_url")
                    val partNumber = elem["part_number"]?.jsonPrimitive?.intOrNull
                        ?: elem["partNumber"]?.jsonPrimitive?.intOrNull
                        ?: (idx + 1)
                    if (url != null) UploadPartInfo(partNumber, url) else null
                }
                else -> null
            }
        }.orEmpty()

        return InitUploadResponse(
            uploadId = uploadId,
            uploadUrl = uploadUrl,
            parts = parsedParts,
            chunkSize = chunkSize
        )
    }

    private suspend fun uploadSinglePut(
        uploadUrl: String,
        file: ResolvedUploadFile,
        onBytesUploaded: (Long) -> Unit
    ) {
        val coroutineCtx = currentCoroutineContext()
        val mediaType = file.mimeType.toMediaType()
        val body = object : RequestBody() {
            override fun contentType() = mediaType
            override fun contentLength() = file.sizeBytes

            override fun writeTo(sink: BufferedSink) {
                var sent = 0L
                val buffer = ByteArray(STREAM_BUFFER_BYTES)
                file.openInputStream().use { input ->
                    while (true) {
                        coroutineCtx.ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        sink.write(buffer, 0, read)
                        sent += read
                        onBytesUploaded(sent)
                    }
                }
            }
        }

        val request = Request.Builder()
            .url(uploadUrl)
            .put(body)
            .header("Content-Type", file.mimeType)
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val errBody = response.body?.string().orEmpty()
                throw IOException(
                    "storage.to upload failed (HTTP ${response.code})${if (errBody.isNotBlank()) ": ${errBody.take(180)}" else ""}"
                )
            }
        }
    }

    private suspend fun uploadMultipart(
        file: ResolvedUploadFile,
        parts: List<UploadPartInfo>,
        chunkSize: Long,
        onBytesUploaded: (Long) -> Unit
    ): List<ConfirmedPart> {
        val coroutineCtx = currentCoroutineContext()
        val confirmed = ArrayList<ConfirmedPart>(parts.size)
        var totalSent = 0L

        file.openInputStream().use { input ->
            val sortedParts = parts.sortedBy { it.partNumber }
            for (part in sortedParts) {
                coroutineCtx.ensureActive()
                val targetBytes = chunkSize.coerceAtLeast(1024L).toInt()
                val chunkBytes = readUpTo(input, targetBytes)
                if (chunkBytes.isEmpty()) break

                val body = object : RequestBody() {
                    override fun contentType() = "application/octet-stream".toMediaType()
                    override fun contentLength() = chunkBytes.size.toLong()
                    override fun writeTo(sink: BufferedSink) {
                        var offset = 0
                        while (offset < chunkBytes.size) {
                            coroutineCtx.ensureActive()
                            val count = minOf(STREAM_BUFFER_BYTES, chunkBytes.size - offset)
                            sink.write(chunkBytes, offset, count)
                            offset += count
                            onBytesUploaded(totalSent + offset)
                        }
                    }
                }

                val request = Request.Builder()
                    .url(part.url)
                    .put(body)
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("storage.to part ${part.partNumber} failed (HTTP ${response.code})")
                    }
                    val etag = response.header("ETag")?.trim()?.trim('"')
                    if (!etag.isNullOrBlank()) {
                        confirmed += ConfirmedPart(part.partNumber, etag)
                    }
                }
                totalSent += chunkBytes.size
            }
        }

        return confirmed
    }

    private fun confirmUpload(
        visitorToken: String,
        uploadId: String,
        collectionId: String?,
        parts: List<ConfirmedPart>
    ): String? {
        val payload = buildJsonObject {
            put("upload_id", uploadId)
            if (!collectionId.isNullOrBlank()) {
                put("collection_id", collectionId)
            }
            if (parts.isNotEmpty()) {
                put(
                    "parts",
                    buildJsonArray {
                        parts.forEach { p ->
                            add(
                                buildJsonObject {
                                    put("part_number", p.partNumber)
                                    put("etag", p.etag)
                                }
                            )
                        }
                    }
                )
            }
        }.toString()

        val root = postJson(
            url = "$API_BASE_URL/upload/confirm",
            visitorToken = visitorToken,
            jsonBody = payload
        )

        val fileObj = root["file"] as? JsonObject ?: root
        val directUrl = normalizePublicUrl(fileObj.stringField("url", "short_url", "download_url"))
        if (directUrl != null) return directUrl
        val fileId = fileObj.stringField("id", "file_id")
        return fileId?.let { "$PUBLIC_BASE_URL/$it" }
    }

    private fun postJson(
        url: String,
        visitorToken: String,
        jsonBody: String
    ): JsonObject {
        val request = Request.Builder()
            .url(url)
            .header("X-Visitor-Token", visitorToken)
            .header("Accept", "application/json")
            .post(
                object : RequestBody() {
                    private val bytes = jsonBody.toByteArray(Charsets.UTF_8)
                    override fun contentType() = JSON_MEDIA_TYPE
                    override fun contentLength() = bytes.size.toLong()
                    override fun writeTo(sink: BufferedSink) {
                        sink.write(bytes)
                    }
                }
            )
            .build()

        httpClient.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val msg = extractErrorMessage(raw) ?: "HTTP ${response.code}"
                throw HttpStatusException(response.code, "storage.to error: $msg")
            }
            if (raw.isBlank()) {
                return JsonObject(emptyMap())
            }
            return runCatching {
                json.parseToJsonElement(raw).jsonObject
            }.getOrElse {
                throw IOException("Unexpected response from storage.to")
            }
        }
    }

    private fun extractErrorMessage(raw: String): String? {
        if (raw.isBlank()) return null
        return runCatching {
            val obj = json.parseToJsonElement(raw).jsonObject
            obj.stringField("error", "message", "detail")
        }.getOrNull() ?: raw.take(160)
    }

    private fun normalizePublicUrl(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("/") -> "$PUBLIC_BASE_URL$trimmed"
            else -> "$PUBLIC_BASE_URL/$trimmed"
        }
    }

    private fun readUpTo(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArray(maxBytes)
        var offset = 0
        while (offset < maxBytes) {
            val read = input.read(out, offset, maxBytes - offset)
            if (read <= 0) break
            offset += read
        }
        return if (offset == maxBytes) out else out.copyOf(offset)
    }

    private fun JsonObject.stringField(vararg keys: String): String? {
        for (k in keys) {
            val value: JsonElement = this[k] ?: continue
            val text = (value as? JsonPrimitive)?.contentOrNull?.trim()
            if (!text.isNullOrBlank()) return text
        }
        return null
    }

    private data class UploadPartInfo(
        val partNumber: Int,
        val url: String
    )

    private data class ConfirmedPart(
        val partNumber: Int,
        val etag: String
    )

    private data class InitUploadResponse(
        val uploadId: String,
        val uploadUrl: String?,
        val parts: List<UploadPartInfo>,
        val chunkSize: Long
    )

    private class HttpStatusException(
        val code: Int,
        message: String
    ) : IOException(message)

    companion object {
        private const val API_BASE_URL = "https://storage.to/api"
        private const val PUBLIC_BASE_URL = "https://storage.to"
        private const val STREAM_BUFFER_BYTES = 32 * 1024
        private const val DEFAULT_MULTIPART_CHUNK_BYTES = 10L * 1024L * 1024L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(180, TimeUnit.SECONDS)
            .build()
    }
}
