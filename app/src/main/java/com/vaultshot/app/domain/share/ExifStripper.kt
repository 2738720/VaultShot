package com.vaultshot.app.domain.share

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.vaultshot.app.data.local.ScreenshotEntity
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.lang.reflect.Modifier
import java.util.Locale
import java.util.UUID

/**
 * Strips sensitive EXIF metadata (all GPS location tags, camera make/model, software,
 * artist, copyright, user comment, image unique ID, body/lens serial numbers) into a
 * temporary copy under `context.cacheDir/shared_clean/` while preserving `TAG_ORIENTATION`
 * and never modifying the original file.
 *
 * Videos and unsupported image formats pass through safely using their original file/URI.
 */
object ExifStripper {

    const val SHARED_CLEAN_DIR = "shared_clean"
    const val DEFAULT_MAX_AGE_MILLIS = 60L * 60L * 1000L
    private const val BUFFER_SIZE = 32 * 1024

    private val SUPPORTED_IMAGE_MIME_TYPES = setOf(
        "image/jpeg",
        "image/jpg",
        "image/png",
        "image/webp"
    )

    private val SUPPORTED_IMAGE_EXTENSIONS = setOf(
        "jpg",
        "jpeg",
        "png",
        "webp"
    )

    private val VIDEO_EXTENSIONS = setOf(
        "mp4",
        "mov",
        "mkv",
        "webm",
        "avi",
        "3gp",
        "m4v"
    )

    private val EXPLICIT_GPS_TAGS = listOf(
        ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF,
        ExifInterface.TAG_GPS_AREA_INFORMATION,
        ExifInterface.TAG_GPS_DATESTAMP,
        ExifInterface.TAG_GPS_DEST_BEARING,
        ExifInterface.TAG_GPS_DEST_BEARING_REF,
        ExifInterface.TAG_GPS_DEST_DISTANCE,
        ExifInterface.TAG_GPS_DEST_DISTANCE_REF,
        ExifInterface.TAG_GPS_DEST_LATITUDE,
        ExifInterface.TAG_GPS_DEST_LATITUDE_REF,
        ExifInterface.TAG_GPS_DEST_LONGITUDE,
        ExifInterface.TAG_GPS_DEST_LONGITUDE_REF,
        ExifInterface.TAG_GPS_DIFFERENTIAL,
        ExifInterface.TAG_GPS_DOP,
        ExifInterface.TAG_GPS_H_POSITIONING_ERROR,
        ExifInterface.TAG_GPS_IMG_DIRECTION,
        ExifInterface.TAG_GPS_IMG_DIRECTION_REF,
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_GPS_MAP_DATUM,
        ExifInterface.TAG_GPS_MEASURE_MODE,
        ExifInterface.TAG_GPS_PROCESSING_METHOD,
        ExifInterface.TAG_GPS_SATELLITES,
        ExifInterface.TAG_GPS_SPEED,
        ExifInterface.TAG_GPS_SPEED_REF,
        ExifInterface.TAG_GPS_STATUS,
        ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_GPS_TRACK,
        ExifInterface.TAG_GPS_TRACK_REF,
        ExifInterface.TAG_GPS_VERSION_ID
    )

    private val CAMERA_AND_IDENTITY_TAGS = listOf(
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_SOFTWARE,
        ExifInterface.TAG_ARTIST,
        ExifInterface.TAG_COPYRIGHT,
        ExifInterface.TAG_USER_COMMENT,
        ExifInterface.TAG_IMAGE_UNIQUE_ID,
        ExifInterface.TAG_BODY_SERIAL_NUMBER,
        ExifInterface.TAG_LENS_SERIAL_NUMBER
    )

    val SENSITIVE_EXIF_TAGS: Set<String> by lazy {
        val tags = LinkedHashSet<String>()
        ExifInterface::class.java.fields.forEach { field ->
            if (field.name.startsWith("TAG_GPS_") &&
                field.type == String::class.java &&
                Modifier.isStatic(field.modifiers)
            ) {
                runCatching { field.get(null) as? String }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?.let { tags.add(it) }
            }
        }
        tags.addAll(EXPLICIT_GPS_TAGS)
        tags.addAll(CAMERA_AND_IDENTITY_TAGS)
        tags
    }

    data class CleanCopyResult(
        val file: File,
        val mimeType: String,
        val displayName: String,
        val isSanitizedCopy: Boolean
    )

    data class ShareableMediaItem(
        val uri: Uri,
        val mimeType: String,
        val displayName: String,
        val isSanitized: Boolean
    )

    fun cleanCacheDir(context: Context): File {
        return File(context.cacheDir, SHARED_CLEAN_DIR).apply {
            if (!exists()) {
                mkdirs()
            }
        }
    }

    /**
     * Removes old temporary files in `context.cacheDir/shared_clean/`.
     * When [maxAgeMillis] <= 0, deletes all files currently in `shared_clean/`.
     */
    fun cleanupOldFiles(
        context: Context,
        maxAgeMillis: Long = DEFAULT_MAX_AGE_MILLIS
    ) {
        runCatching {
            val dir = File(context.cacheDir, SHARED_CLEAN_DIR)
            if (!dir.exists() || !dir.isDirectory) return
            val now = System.currentTimeMillis()
            dir.listFiles()?.forEach { child ->
                if (child.isFile) {
                    val age = now - child.lastModified()
                    if (maxAgeMillis <= 0L || age >= maxAgeMillis) {
                        runCatching { child.delete() }
                    }
                }
            }
        }
    }

    /**
     * Creates a sanitized temporary copy of [sourceFile] in `context.cacheDir/shared_clean/`
     * when it is a supported image format. For videos, unsupported formats, or unreadable/corrupt
     * files, safely returns [sourceFile] untouched without crashing.
     */
    fun stripFile(
        context: Context,
        sourceFile: File,
        mimeType: String? = null,
        displayName: String? = null
    ): File {
        if (!sourceFile.exists() || !sourceFile.isFile) {
            return sourceFile
        }
        val effectiveName = (displayName?.takeIf { it.isNotBlank() } ?: sourceFile.name)
        val effectiveMime = resolveMimeType(
            explicitMime = mimeType,
            filename = effectiveName,
            fallback = ""
        )
        if (!isSupportedImageFormat(effectiveMime, effectiveName)) {
            return sourceFile
        }

        val destFile = createCleanTempFile(context, effectiveName)
        return try {
            FileInputStream(sourceFile).use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output, BUFFER_SIZE)
                    output.flush()
                    runCatching { output.fd.sync() }
                }
            }
            if (!destFile.exists() || destFile.length() <= 0L || !isValidImageFile(destFile)) {
                runCatching { destFile.delete() }
                return sourceFile
            }
            if (stripSensitiveAttributes(destFile)) {
                destFile
            } else {
                runCatching { destFile.delete() }
                sourceFile
            }
        } catch (_: Throwable) {
            runCatching { destFile.delete() }
            sourceFile
        }
    }

    /**
     * Strips sensitive EXIF metadata from [entity] into a temp file under `shared_clean/`.
     * Returns `null` for videos, unsupported formats, or if stripping fails so the caller can
     * safely pass through the original file/stream.
     */
    fun stripEntityToTempFile(
        context: Context,
        entity: ScreenshotEntity
    ): CleanCopyResult? {
        if (entity.isVideo) return null

        val uri = Uri.parse(entity.effectiveMediaUri)
        val resolver = context.contentResolver
        var resolvedName = entity.displayName
        if (uri.scheme == "content") {
            runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            c.getString(idx)?.takeIf { it.isNotBlank() }?.let { resolvedName = it }
                        }
                    }
                }
            }
        } else if (uri.scheme == "file" && resolvedName.isBlank()) {
            resolvedName = uri.path?.let { File(it).name }.orEmpty()
        }

        val resolverMime = if (uri.scheme == "content") {
            runCatching { resolver.getType(uri) }.getOrNull()
        } else {
            null
        }
        val fallbackExt = MediaUploadSource.extensionForMimeType(resolverMime) ?: "jpg"
        val safeName = MediaUploadSource.sanitizeFilename(resolvedName, fallbackExt)
        val mime = resolveMimeType(
            explicitMime = resolverMime,
            filename = safeName,
            fallback = "image/jpeg"
        )

        if (!isSupportedImageFormat(mime, safeName)) {
            return null
        }

        val destFile = createCleanTempFile(context, safeName)
        return try {
            val copied = when (uri.scheme) {
                "file" -> {
                    val srcPath = uri.path
                    val srcFile = srcPath?.let { File(it) }
                    if (srcFile != null && srcFile.exists() && srcFile.isFile) {
                        FileInputStream(srcFile).use { input ->
                            FileOutputStream(destFile).use { output ->
                                input.copyTo(output, BUFFER_SIZE)
                                output.flush()
                                runCatching { output.fd.sync() }
                            }
                        }
                        true
                    } else {
                        false
                    }
                }
                else -> {
                    resolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(destFile).use { output ->
                            input.copyTo(output, BUFFER_SIZE)
                            output.flush()
                            runCatching { output.fd.sync() }
                        }
                        true
                    } ?: false
                }
            }

            if (!copied || !destFile.exists() || destFile.length() <= 0L || !isValidImageFile(destFile)) {
                runCatching { destFile.delete() }
                return null
            }

            val actualMime = MediaUploadSource.resolveActualMimeType(
                explicitMime = mime,
                fileName = safeName,
                fallbackMime = "image/jpeg",
                openInputStream = { FileInputStream(destFile) }
            )
            val normalizedName = MediaUploadSource.ensureExtensionMatchesMime(safeName, actualMime)

            if (stripSensitiveAttributes(destFile)) {
                CleanCopyResult(
                    file = destFile,
                    mimeType = actualMime,
                    displayName = normalizedName,
                    isSanitizedCopy = true
                )
            } else {
                runCatching { destFile.delete() }
                null
            }
        } catch (_: Throwable) {
            runCatching { destFile.delete() }
            null
        }
    }

    /**
     * Resolves a shareable URI for [entity] suitable for Android `ACTION_SEND` / `ACTION_SEND_MULTIPLE`.
     * When [stripExif] is `true`, supported photos are copied to `cacheDir/shared_clean/` with
     * sensitive EXIF metadata removed and returned as a `FileProvider` URI. Videos, unsupported
     * formats, or items shared with [stripExif] = `false` fall back safely to their original URI
     * (wrapped in `FileProvider` when backed by a local `file://` path).
     */
    fun prepareShareableMedia(
        context: Context,
        entity: ScreenshotEntity,
        stripExif: Boolean
    ): ShareableMediaItem? {
        if (stripExif && !entity.isVideo) {
            val cleaned = stripEntityToTempFile(context, entity)
            if (cleaned != null) {
                val providerUri = runCatching {
                    FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        cleaned.file
                    )
                }.getOrNull()
                if (providerUri != null) {
                    return ShareableMediaItem(
                        uri = providerUri,
                        mimeType = cleaned.mimeType,
                        displayName = cleaned.displayName,
                        isSanitized = true
                    )
                } else {
                    runCatching { cleaned.file.delete() }
                }
            }
        }

        val rawUri = Uri.parse(entity.effectiveMediaUri)
        val fallbackExt = if (entity.isVideo) "mp4" else "jpg"
        val fallbackMime = if (entity.isVideo) "video/mp4" else "image/jpeg"
        val safeName = MediaUploadSource.sanitizeFilename(entity.displayName, fallbackExt)

        if (rawUri.scheme == "file") {
            val file = rawUri.path?.let { File(it) } ?: return null
            if (!file.exists() || !file.isFile) return null
            val mime = resolveMimeType(null, safeName, fallbackMime)
            val providerUri = runCatching {
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )
            }.getOrNull() ?: return null
            return ShareableMediaItem(
                uri = providerUri,
                mimeType = mime,
                displayName = safeName,
                isSanitized = false
            )
        }

        val resolverMime = runCatching { context.contentResolver.getType(rawUri) }.getOrNull()
        val mime = resolveMimeType(resolverMime, safeName, fallbackMime)
        return ShareableMediaItem(
            uri = rawUri,
            mimeType = mime,
            displayName = safeName,
            isSanitized = false
        )
    }

    /**
     * Prepares all [items] and launches the Android system share sheet (`ACTION_SEND` or
     * `ACTION_SEND_MULTIPLE`). Must be called from a coroutine or after [prepareShareItems] on IO.
     */
    fun buildShareIntent(
        context: Context,
        items: List<ShareableMediaItem>
    ): Intent? {
        if (items.isEmpty()) return null
        val intent = if (items.size == 1) {
            val single = items.first()
            Intent(Intent.ACTION_SEND).apply {
                type = single.mimeType
                putExtra(Intent.EXTRA_STREAM, single.uri)
                putExtra(Intent.EXTRA_SUBJECT, single.displayName.substringBeforeLast('.'))
                clipData = ClipData.newRawUri(single.displayName, single.uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            val uris = ArrayList<Uri>(items.size)
            items.forEach { uris.add(it.uri) }
            val allImages = items.all { it.mimeType.startsWith("image/", ignoreCase = true) }
            val allVideos = items.all { it.mimeType.startsWith("video/", ignoreCase = true) }
            val aggregateMime = when {
                allImages -> "image/*"
                allVideos -> "video/*"
                else -> "*/*"
            }
            val clip = ClipData.newUri(context.contentResolver, "VaultShot Media", uris.first()).apply {
                uris.drop(1).forEach { uri -> addItem(ClipData.Item(uri)) }
            }
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = aggregateMime
                if (!allImages && !allVideos) {
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
                }
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        return Intent.createChooser(intent, "Share").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun isSupportedImageFormat(mimeType: String?, filename: String?): Boolean {
        val normalizedMime = mimeType?.trim()?.lowercase(Locale.US).orEmpty()
        if (normalizedMime.startsWith("video/")) return false
        val ext = filename?.substringAfterLast('.', "")?.trim()?.lowercase(Locale.US).orEmpty()
        if (ext in VIDEO_EXTENSIONS) return false
        if (normalizedMime in SUPPORTED_IMAGE_MIME_TYPES) return true
        if (normalizedMime.isNotBlank() &&
            normalizedMime != "image/*" &&
            normalizedMime != "application/octet-stream"
        ) {
            return false
        }
        return ext in SUPPORTED_IMAGE_EXTENSIONS
    }

    internal fun isValidImageFile(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() <= 0L) return false
        val detectedMime = MediaUploadSource.resolveActualMimeType(
            explicitMime = null,
            fileName = null,
            fallbackMime = "",
            openInputStream = { FileInputStream(file) }
        )
        if (detectedMime !in SUPPORTED_IMAGE_MIME_TYPES) return false
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, options)
        return options.outWidth > 0 && options.outHeight > 0
    }

    internal fun stripSensitiveAttributes(file: File): Boolean {
        if (!isValidImageFile(file)) return false
        return runCatching {
            val exif = ExifInterface(file.absolutePath)
            val hasSensitiveTag = SENSITIVE_EXIF_TAGS.any { tag ->
                exif.getAttribute(tag) != null
            }
            if (hasSensitiveTag) {
                val orientation = exif.getAttribute(ExifInterface.TAG_ORIENTATION)
                SENSITIVE_EXIF_TAGS.forEach { tag ->
                    exif.setAttribute(tag, null)
                }
                if (!orientation.isNullOrBlank()) {
                    exif.setAttribute(ExifInterface.TAG_ORIENTATION, orientation)
                }
                exif.saveAttributes()
            }
            file.exists() && file.length() > 0L && isValidImageFile(file)
        }.getOrDefault(false)
    }

    private fun createCleanTempFile(context: Context, originalName: String): File {
        val dir = cleanCacheDir(context)
        val dotIndex = originalName.lastIndexOf('.')
        val ext = if (dotIndex > 0) {
            originalName.substring(dotIndex).lowercase(Locale.US).replace(Regex("[^a-z0-9.]"), "")
        } else {
            ".jpg"
        }
        val rawStem = if (dotIndex > 0) originalName.substring(0, dotIndex) else originalName
        val safeStem = rawStem
            .replace(Regex("[^A-Za-z0-9_-]"), "_")
            .trim('_')
            .take(40)
            .ifBlank { "clean" }
        val unique = UUID.randomUUID().toString().replace("-", "").take(10)
        return File(dir, "${safeStem}_$unique$ext")
    }

    private fun resolveMimeType(
        explicitMime: String?,
        filename: String,
        fallback: String
    ): String {
        if (explicitMime.isNullOrBlank() && !filename.contains('.') && fallback.isBlank()) {
            return ""
        }
        return MediaUploadSource.resolveActualMimeType(
            explicitMime = explicitMime,
            fileName = filename,
            fallbackMime = fallback
        )
    }
}
