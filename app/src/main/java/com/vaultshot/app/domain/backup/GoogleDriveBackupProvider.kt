package com.vaultshot.app.domain.backup

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink

/**
 * Google Drive API v3 backup provider using OkHttp + [GoogleDriveOAuthManager].
 * Maintains a cached `VaultShot/YYYY/MM` folder hierarchy and supports multipart
 * upload for small files and chunked resumable upload for larger files/videos.
 */
class GoogleDriveBackupProvider(
    private val oauthManager: GoogleDriveOAuthManager,
    private val credentialStore: CloudBackupCredentialStore,
    private val httpClient: OkHttpClient = defaultOkHttpClient()
) : CloudBackupProvider {

    override val providerName: String = "Google Drive"

    private val json = Json { ignoreUnknownKeys = true }
    private val folderMutex = Mutex()

    override suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            executeAuthorized { accessToken ->
                val req = Request.Builder()
                    .url("$DRIVE_FILES_BASE/about?fields=user(displayName,emailAddress)")
                    .header("Authorization", "Bearer $accessToken")
                    .get()
                    .build()
                httpClient.newCall(req).execute()
            }.use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IOException(extractDriveError(body) ?: "Google Drive HTTP ${response.code}")
                }
                val userObj = json.parseToJsonElement(body).jsonObject["user"]?.jsonObject
                val email = userObj?.get("emailAddress")?.jsonPrimitive?.content
                if (!email.isNullOrBlank()) {
                    "Connected to Google Drive ($email)"
                } else {
                    "Connected to Google Drive"
                }
            }
        }
    }

    override suspend fun exists(remotePath: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val segments = BackupPathSanitizer.splitSegments(remotePath)
            if (segments.isEmpty()) return@runCatching false

            val dirSegments = segments.dropLast(1)
            val fileName = segments.last()

            val parentId = resolveFolderHierarchyReadOnly(dirSegments)
                ?: return@runCatching false

            findItemId(name = fileName, parentId = parentId, foldersOnly = false) != null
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
            val segments = BackupPathSanitizer.splitSegments(remotePath)
            if (segments.isEmpty()) throw IllegalArgumentException("Invalid remote path")

            val dirSegments = segments.dropLast(1)
            val fileName = segments.last()
            val parentId = ensureFolderHierarchy(dirSegments)
            val safeMime = mimeType.ifBlank { "application/octet-stream" }

            val fileSize = localFile.length()
            if (fileSize <= MULTIPART_THRESHOLD_BYTES) {
                uploadMultipart(localFile, fileName, parentId, safeMime)
            } else {
                uploadResumable(localFile, fileName, parentId, safeMime)
            }
        }
    }

    private suspend fun resolveFolderHierarchyReadOnly(dirSegments: List<String>): String? {
        if (dirSegments.isEmpty()) return "root"
        return folderMutex.withLock {
            val cache = credentialStore.getDriveFolderCache()
            var parentId = "root"
            val pathSoFar = mutableListOf<String>()
            var cacheDirty = false

            for (segment in dirSegments) {
                pathSoFar.add(segment)
                val key = pathSoFar.joinToString("/")
                val cachedId = cache[key]
                if (!cachedId.isNullOrBlank()) {
                    parentId = cachedId
                    continue
                }
                val foundId = findItemId(name = segment, parentId = parentId, foldersOnly = true)
                    ?: return@withLock null
                cache[key] = foundId
                cacheDirty = true
                parentId = foundId
            }

            if (cacheDirty) {
                credentialStore.saveDriveFolderCache(cache)
            }
            parentId
        }
    }

    private suspend fun ensureFolderHierarchy(dirSegments: List<String>): String {
        if (dirSegments.isEmpty()) return "root"
        return folderMutex.withLock {
            val cache = credentialStore.getDriveFolderCache()
            var parentId = "root"
            val pathSoFar = mutableListOf<String>()
            var cacheDirty = false

            for (segment in dirSegments) {
                pathSoFar.add(segment)
                val key = pathSoFar.joinToString("/")
                val cachedId = cache[key]
                if (!cachedId.isNullOrBlank() && verifyFolderExists(cachedId)) {
                    parentId = cachedId
                    continue
                }
                val existingId = findItemId(name = segment, parentId = parentId, foldersOnly = true)
                val resolvedId = existingId ?: createFolder(name = segment, parentId = parentId)
                cache[key] = resolvedId
                cacheDirty = true
                parentId = resolvedId
            }

            if (cacheDirty) {
                credentialStore.saveDriveFolderCache(cache)
            }
            parentId
        }
    }

    private suspend fun verifyFolderExists(folderId: String): Boolean {
        return runCatching {
            executeAuthorized { token ->
                val url = "$DRIVE_FILES_BASE/files/$folderId".toHttpUrl().newBuilder()
                    .addQueryParameter("fields", "id,trashed")
                    .build()
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                httpClient.newCall(req).execute()
            }.use { res ->
                if (!res.isSuccessful) return@use false
                val obj = json.parseToJsonElement(res.body?.string().orEmpty()).jsonObject
                val trashed = obj["trashed"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false
                !trashed
            }
        }.getOrDefault(false)
    }

    private suspend fun findItemId(
        name: String,
        parentId: String,
        foldersOnly: Boolean
    ): String? {
        val escapedName = name.replace("\\", "\\\\").replace("'", "\\'")
        val query = buildString {
            append("name = '").append(escapedName).append("'")
            append(" and '").append(parentId).append("' in parents")
            append(" and trashed = false")
            if (foldersOnly) {
                append(" and mimeType = '").append(DRIVE_FOLDER_MIME).append("'")
            } else {
                append(" and mimeType != '").append(DRIVE_FOLDER_MIME).append("'")
            }
        }
        val url = "$DRIVE_FILES_BASE/files".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("spaces", "drive")
            .addQueryParameter("fields", "files(id,name)")
            .addQueryParameter("pageSize", "1")
            .build()

        return executeAuthorized { token ->
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            httpClient.newCall(req).execute()
        }.use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                throw IOException(extractDriveError(body) ?: "Drive search failed (HTTP ${res.code})")
            }
            val files = json.parseToJsonElement(body).jsonObject["files"]?.jsonArray
            files?.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.content
        }
    }

    private suspend fun createFolder(name: String, parentId: String): String {
        val metadataJson = buildJsonObject {
            put("name", name)
            put("mimeType", DRIVE_FOLDER_MIME)
            put("parents", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(parentId)) })
        }.toString()

        return executeAuthorized { token ->
            val req = Request.Builder()
                .url("$DRIVE_FILES_BASE/files?fields=id")
                .header("Authorization", "Bearer $token")
                .post(metadataJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(req).execute()
        }.use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                throw IOException(extractDriveError(body) ?: "Failed creating folder '$name' (HTTP ${res.code})")
            }
            json.parseToJsonElement(body).jsonObject["id"]?.jsonPrimitive?.content
                ?: throw IOException("Drive folder creation returned no id")
        }
    }

    private suspend fun uploadMultipart(
        localFile: File,
        fileName: String,
        parentId: String,
        mimeType: String
    ) {
        val metadataJson = buildJsonObject {
            put("name", fileName)
            put("parents", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(parentId)) })
        }.toString()

        val multipartBody = MultipartBody.Builder()
            .setType("multipart/related".toMediaType())
            .addPart(metadataJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .addPart(localFile.asRequestBody(mimeType.toMediaTypeOrNull() ?: "application/octet-stream".toMediaType()))
            .build()

        executeAuthorized { token ->
            val req = Request.Builder()
                .url("$DRIVE_UPLOAD_BASE/files?uploadType=multipart&fields=id")
                .header("Authorization", "Bearer $token")
                .post(multipartBody)
                .build()
            httpClient.newCall(req).execute()
        }.use { res ->
            if (!res.isSuccessful) {
                val err = res.body?.string().orEmpty()
                throw IOException(extractDriveError(err) ?: "Google Drive upload failed (HTTP ${res.code})")
            }
        }
    }

    private suspend fun uploadResumable(
        localFile: File,
        fileName: String,
        parentId: String,
        mimeType: String
    ) {
        val totalSize = localFile.length()
        val metadataJson = buildJsonObject {
            put("name", fileName)
            put("parents", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(parentId)) })
        }.toString()

        val sessionUri = executeAuthorized { token ->
            val initReq = Request.Builder()
                .url("$DRIVE_UPLOAD_BASE/files?uploadType=resumable&fields=id")
                .header("Authorization", "Bearer $token")
                .header("X-Upload-Content-Type", mimeType)
                .header("X-Upload-Content-Length", totalSize.toString())
                .post(metadataJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(initReq).execute()
        }.use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                throw IOException(extractDriveError(body) ?: "Resumable upload init failed (HTTP ${res.code})")
            }
            res.header("Location")
                ?: throw IOException("Resumable upload session missing Location header")
        }

        val mediaType = mimeType.toMediaTypeOrNull() ?: "application/octet-stream".toMediaType()
        var offset = 0L
        while (offset < totalSize) {
            val chunkLen = minOf(RESUMABLE_CHUNK_BYTES, totalSize - offset)
            val endByte = offset + chunkLen - 1L
            val chunkBody = FileSliceRequestBody(
                file = localFile,
                offset = offset,
                length = chunkLen,
                contentType = mediaType
            )
            val putReq = Request.Builder()
                .url(sessionUri)
                .header("Content-Range", "bytes $offset-$endByte/$totalSize")
                .put(chunkBody)
                .build()

            httpClient.newCall(putReq).execute().use { res ->
                when (res.code) {
                    in 200..299 -> return
                    308 -> offset += chunkLen
                    else -> {
                        val err = res.body?.string().orEmpty()
                        throw IOException(extractDriveError(err) ?: "Resumable chunk failed (HTTP ${res.code})")
                    }
                }
            }
        }
    }

    private suspend fun executeAuthorized(call: (accessToken: String) -> Response): Response {
        val token = oauthManager.getValidAccessToken(forceRefresh = false).getOrThrow()
        val firstResponse = call(token)
        if (firstResponse.code != 401) {
            return firstResponse
        }
        firstResponse.close()
        val refreshedToken = oauthManager.getValidAccessToken(forceRefresh = true).getOrThrow()
        return call(refreshedToken)
    }

    private fun extractDriveError(body: String): String? {
        if (body.isBlank()) return null
        return runCatching {
            val obj = json.parseToJsonElement(body).jsonObject
            obj["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content
        }.getOrNull()
    }

    private class FileSliceRequestBody(
        private val file: File,
        private val offset: Long,
        private val length: Long,
        private val contentType: MediaType
    ) : RequestBody() {
        override fun contentType(): MediaType = contentType
        override fun contentLength(): Long = length

        override fun writeTo(sink: BufferedSink) {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(offset)
                val buffer = ByteArray(64 * 1024)
                var remaining = length
                while (remaining > 0L) {
                    val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                    val read = raf.read(buffer, 0, toRead)
                    if (read <= 0) break
                    sink.write(buffer, 0, read)
                    remaining -= read
                }
            }
        }
    }

    companion object {
        private const val DRIVE_FILES_BASE = "https://www.googleapis.com/drive/v3"
        private const val DRIVE_UPLOAD_BASE = "https://www.googleapis.com/upload/drive/v3"
        private const val DRIVE_FOLDER_MIME = "application/vnd.google-apps.folder"
        private const val MULTIPART_THRESHOLD_BYTES = 5L * 1024L * 1024L
        private const val RESUMABLE_CHUNK_BYTES = 4L * 1024L * 1024L

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(300, TimeUnit.SECONDS)
            .build()
    }
}
