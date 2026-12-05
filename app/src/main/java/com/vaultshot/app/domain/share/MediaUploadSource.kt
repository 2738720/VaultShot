package com.vaultshot.app.domain.share

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.vaultshot.app.data.local.ScreenshotEntity
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class ResolvedUploadFile(
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val openInputStream: () -> InputStream,
    val cleanup: () -> Unit = {}
)

object MediaUploadSource {

    private const val SHARE_TEMP_DIR = "share_temp"
    private const val BUFFER_SIZE = 32 * 1024

    fun prepareUploadPayload(
        context: Context,
        items: List<ScreenshotEntity>,
        stripExif: Boolean = false,
        onZipProgress: (completed: Int, total: Int) -> Unit = { _, _ -> }
    ): ResolvedUploadFile {
        require(items.isNotEmpty()) { "No items selected to upload" }
        if (items.size == 1) {
            return resolveFile(context, items.first(), stripExif = stripExif)
        }
        val zipFile = createZipArchive(
            context = context,
            items = items,
            stripExif = stripExif,
            onProgress = onZipProgress
        )
        val parentTempDir = zipFile.parentFile
        return ResolvedUploadFile(
            displayName = zipFile.name,
            mimeType = "application/zip",
            sizeBytes = zipFile.length(),
            openInputStream = { BufferedInputStream(FileInputStream(zipFile), BUFFER_SIZE) },
            cleanup = {
                runCatching { zipFile.delete() }
                runCatching {
                    if (parentTempDir != null && parentTempDir.name.startsWith("zip_")) {
                        parentTempDir.delete()
                    }
                }
            }
        )
    }

    fun estimateTotalBytes(context: Context?, items: List<ScreenshotEntity>): Long {
        if (items.isEmpty()) return 0L
        return items.sumOf { item ->
            when {
                item.fileSizeBytes > 0L -> item.fileSizeBytes
                context != null -> resolveItemSizeBytes(context, item)
                else -> 0L
            }
        }
    }

    fun resolveItemSizeBytes(context: Context, entity: ScreenshotEntity): Long {
        if (entity.fileSizeBytes > 0L) return entity.fileSizeBytes
        return runCatching {
            val uri = Uri.parse(entity.effectiveMediaUri)
            if (uri.scheme == "file") {
                val f = File(uri.path ?: return@runCatching 0L)
                return@runCatching if (f.exists()) f.length() else 0L
            }
            val resolver = context.contentResolver
            var size = -1L
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !c.isNull(idx)) {
                        size = c.getLong(idx)
                    }
                }
            }
            if (size <= 0L) {
                size = resolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    afd.length.takeIf { it > 0L } ?: -1L
                } ?: -1L
            }
            size.coerceAtLeast(0L)
        }.getOrDefault(0L)
    }

    fun resolveFile(
        context: Context,
        entity: ScreenshotEntity,
        stripExif: Boolean = false
    ): ResolvedUploadFile {
        if (stripExif && !entity.isVideo) {
            val cleaned = ExifStripper.stripEntityToTempFile(context, entity)
            if (cleaned != null) {
                val actualMime = resolveActualMimeType(
                    explicitMime = cleaned.mimeType,
                    fileName = cleaned.displayName,
                    fallbackMime = "image/jpeg",
                    openInputStream = { BufferedInputStream(FileInputStream(cleaned.file), 64) }
                )
                val normalizedName = ensureExtensionMatchesMime(cleaned.displayName, actualMime)
                return ResolvedUploadFile(
                    displayName = normalizedName,
                    mimeType = actualMime,
                    sizeBytes = cleaned.file.length(),
                    openInputStream = { BufferedInputStream(FileInputStream(cleaned.file), BUFFER_SIZE) },
                    cleanup = { cleaned.file.delete() }
                )
            }
        }
        val uri = Uri.parse(entity.effectiveMediaUri)
        val fallbackExt = if (entity.isVideo) "mp4" else "jpg"
        val fallbackMime = if (entity.isVideo) "video/mp4" else "image/jpeg"

        if (uri.scheme == "file" || (uri.scheme.isNullOrBlank() && entity.effectiveMediaUri.startsWith("/"))) {
            val filePath = if (uri.scheme == "file") uri.path else entity.effectiveMediaUri
            val file = File(filePath ?: throw IOException("Invalid Lockbox file path"))
            if (!file.exists() || !file.isFile) {
                throw IOException("Media file not found: ${entity.displayName}")
            }
            val rawName = entity.displayName.ifBlank { file.name }
            val detectedMime = resolveActualMimeType(
                explicitMime = null,
                fileName = rawName.ifBlank { file.name },
                fallbackMime = fallbackMime,
                openInputStream = { BufferedInputStream(FileInputStream(file), 64) }
            )
            val preferredExt = extensionForMimeType(detectedMime) ?: fallbackExt
            val safeName = ensureExtensionMatchesMime(
                sanitizeFilename(rawName, preferredExt),
                detectedMime
            )
            return ResolvedUploadFile(
                displayName = safeName,
                mimeType = detectedMime,
                sizeBytes = file.length(),
                openInputStream = { BufferedInputStream(FileInputStream(file), BUFFER_SIZE) }
            )
        }

        val resolver = context.contentResolver
        var resolvedName = entity.displayName
        var resolvedSize = -1L

        runCatching {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) {
                        cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { resolvedName = it }
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        resolvedSize = cursor.getLong(sizeIdx)
                    }
                }
            }
        }

        val resolverMime = runCatching { resolver.getType(uri) }.getOrNull()
        val initialExt = extensionForMimeType(resolverMime) ?: fallbackExt
        val candidateName = sanitizeFilename(resolvedName, initialExt)
        val mime = resolveActualMimeType(
            explicitMime = resolverMime,
            fileName = candidateName,
            fallbackMime = fallbackMime,
            openInputStream = {
                resolver.openInputStream(uri)
                    ?: throw IOException("Unable to open ${entity.displayName}")
            }
        )
        val safeName = ensureExtensionMatchesMime(candidateName, mime)

        if (resolvedSize <= 0L) {
            resolvedSize = runCatching {
                resolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    afd.length.takeIf { it > 0L } ?: -1L
                } ?: -1L
            }.getOrDefault(-1L)
        }

        if (resolvedSize > 0L) {
            return ResolvedUploadFile(
                displayName = safeName,
                mimeType = mime,
                sizeBytes = resolvedSize,
                openInputStream = {
                    val stream = resolver.openInputStream(uri)
                        ?: throw IOException("Unable to open ${entity.displayName}")
                    BufferedInputStream(stream, BUFFER_SIZE)
                }
            )
        }

        // Unknown content:// length — spool once to temp file so Content-Length / ECE size is exact
        val tempExt = extensionForMimeType(mime) ?: fallbackExt
        val tempFile = createTempFile(context, "upload_", ".$tempExt")
        try {
            val input = resolver.openInputStream(uri)
                ?: throw IOException("Unable to read ${entity.displayName}")
            input.use { src ->
                FileOutputStream(tempFile).use { dst ->
                    src.copyTo(dst, BUFFER_SIZE)
                }
            }
            val finalMime = resolveActualMimeType(
                explicitMime = mime,
                fileName = safeName,
                fallbackMime = fallbackMime,
                openInputStream = { BufferedInputStream(FileInputStream(tempFile), 64) }
            )
            val finalName = ensureExtensionMatchesMime(safeName, finalMime)
            return ResolvedUploadFile(
                displayName = finalName,
                mimeType = finalMime,
                sizeBytes = tempFile.length(),
                openInputStream = { BufferedInputStream(FileInputStream(tempFile), BUFFER_SIZE) },
                cleanup = { tempFile.delete() }
            )
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        }
    }

    fun buildShareZipFileName(nowMillis: Long = System.currentTimeMillis()): String {
        val dateStamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(nowMillis))
        return "VaultShot_Share_${dateStamp}.zip"
    }

    fun createZipArchive(
        context: Context,
        items: List<ScreenshotEntity>,
        stripExif: Boolean = false,
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> }
    ): File {
        val baseDir = File(context.cacheDir, SHARE_TEMP_DIR)
        val uniqueDir = File(baseDir, "zip_${UUID.randomUUID().toString().replace("-", "").take(12)}")
        if (!uniqueDir.exists()) {
            uniqueDir.mkdirs()
        }
        val zipFile = File(uniqueDir, buildShareZipFileName())
        val usedEntryNames = HashSet<String>(items.size)
        val buffer = ByteArray(BUFFER_SIZE)

        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile), BUFFER_SIZE)).use { zos ->
                items.forEachIndexed { index, item ->
                    val resolved = resolveFile(context, item, stripExif = stripExif)
                    try {
                        val uniqueName = makeUniqueEntryName(resolved.displayName, usedEntryNames)
                        val entry = ZipEntry(uniqueName).apply {
                            if (resolved.sizeBytes >= 0L) {
                                size = resolved.sizeBytes
                            }
                        }
                        zos.putNextEntry(entry)
                        resolved.openInputStream().use { input ->
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                zos.write(buffer, 0, read)
                            }
                        }
                        zos.closeEntry()
                        onProgress(index + 1, items.size)
                    } finally {
                        resolved.cleanup()
                    }
                }
            }
            return zipFile
        } catch (t: Throwable) {
            zipFile.delete()
            uniqueDir.delete()
            throw t
        }
    }

    fun createTempFile(context: Context, prefix: String, suffix: String): File {
        val dir = File(context.cacheDir, SHARE_TEMP_DIR)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val unique = UUID.randomUUID().toString().replace("-", "").take(12)
        return File(dir, "$prefix$unique$suffix")
    }

    fun sanitizeFilename(raw: String, fallbackExt: String): String {
        val cleaned = raw
            .trim()
            .replace(Regex("""[/\\:*?"<>|\r\n\t]+"""), "_")
            .trim('.')
            .ifBlank { "vaultshot_media.$fallbackExt" }
        return if (cleaned.contains('.')) cleaned else "$cleaned.$fallbackExt"
    }

    private fun makeUniqueEntryName(candidate: String, usedNames: MutableSet<String>): String {
        if (usedNames.add(candidate)) return candidate
        val dotIndex = candidate.lastIndexOf('.')
        val stem = if (dotIndex > 0) candidate.substring(0, dotIndex) else candidate
        val ext = if (dotIndex > 0) candidate.substring(dotIndex) else ""
        var counter = 2
        while (true) {
            val next = "${stem}_$counter$ext"
            if (usedNames.add(next)) return next
            counter++
        }
    }

    private val EXTENSION_TO_MIME = mapOf(
        "png" to "image/png",
        "jpg" to "image/jpeg",
        "jpeg" to "image/jpeg",
        "jpe" to "image/jpeg",
        "jfif" to "image/jpeg",
        "webp" to "image/webp",
        "gif" to "image/gif",
        "bmp" to "image/bmp",
        "heic" to "image/heic",
        "heif" to "image/heif",
        "avif" to "image/avif",
        "svg" to "image/svg+xml",
        "mp4" to "video/mp4",
        "m4v" to "video/mp4",
        "mp4v" to "video/mp4",
        "mpg4" to "video/mp4",
        "mov" to "video/quicktime",
        "qt" to "video/quicktime",
        "webm" to "video/webm",
        "mkv" to "video/x-matroska",
        "3gp" to "video/3gpp",
        "3gpp" to "video/3gpp",
        "avi" to "video/x-msvideo",
        "zip" to "application/zip"
    )

    private val MIME_TO_CANONICAL_EXT = mapOf(
        "image/png" to "png",
        "image/jpeg" to "jpg",
        "image/jpg" to "jpg",
        "image/webp" to "webp",
        "image/gif" to "gif",
        "image/bmp" to "bmp",
        "image/heic" to "heic",
        "image/heif" to "heif",
        "image/avif" to "avif",
        "image/svg+xml" to "svg",
        "video/mp4" to "mp4",
        "video/quicktime" to "mov",
        "video/webm" to "webm",
        "video/x-matroska" to "mkv",
        "video/3gpp" to "3gp",
        "video/x-msvideo" to "avi",
        "application/zip" to "zip"
    )

    fun extensionForMimeType(mimeType: String?): String? {
        val normalized = normalizeSpecificMimeType(mimeType) ?: return null
        return MIME_TO_CANONICAL_EXT[normalized]
            ?: runCatching { MimeTypeMap.getSingleton().getExtensionFromMimeType(normalized) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
    }

    fun ensureExtensionMatchesMime(fileName: String, mimeType: String): String {
        val canonicalExt = extensionForMimeType(mimeType) ?: return fileName
        val currentExt = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        if (currentExt.isNotBlank()) {
            val currentExtMime = EXTENSION_TO_MIME[currentExt]
                ?: runCatching { MimeTypeMap.getSingleton().getMimeTypeFromExtension(currentExt) }.getOrNull()
            if (normalizeSpecificMimeType(currentExtMime) == normalizeSpecificMimeType(mimeType)) {
                return fileName
            }
        }
        val stem = if (fileName.contains('.')) fileName.substringBeforeLast('.') else fileName
        return "${stem.ifBlank { "vaultshot_media" }}.$canonicalExt"
    }

    fun resolveActualMimeType(
        explicitMime: String?,
        fileName: String?,
        fallbackMime: String = "image/jpeg",
        openInputStream: (() -> InputStream)? = null
    ): String {
        if (openInputStream != null) {
            val magicMime = detectMimeFromHeader(openInputStream, fileName)
            if (magicMime != null) {
                return magicMime
            }
        }
        normalizeSpecificMimeType(explicitMime)?.let { return it }
        val ext = fileName?.substringAfterLast('.', "")?.trim()?.lowercase(Locale.US).orEmpty()
        if (ext.isNotBlank()) {
            EXTENSION_TO_MIME[ext]?.let { return it }
            val systemMime = runCatching { MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) }.getOrNull()
            normalizeSpecificMimeType(systemMime)?.let { return it }
        }
        return normalizeSpecificMimeType(fallbackMime) ?: "image/jpeg"
    }

    private fun normalizeSpecificMimeType(rawMime: String?): String? {
        val cleaned = rawMime
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase(Locale.US)
            ?.takeIf { it.isNotBlank() }
            ?: return null
        if (cleaned.contains('*')) return null
        if (cleaned == "application/octet-stream" ||
            cleaned == "binary/octet-stream" ||
            cleaned == "application/unknown" ||
            cleaned == "content/unknown"
        ) {
            return null
        }
        return when (cleaned) {
            "image/jpg", "image/pjpeg" -> "image/jpeg"
            "image/x-png" -> "image/png"
            "application/x-zip-compressed" -> "application/zip"
            else -> cleaned
        }
    }

    private fun detectMimeFromHeader(
        openInputStream: () -> InputStream,
        fileName: String?
    ): String? {
        return runCatching {
            val header = ByteArray(16)
            var totalRead = 0
            openInputStream().use { stream ->
                while (totalRead < header.size) {
                    val r = stream.read(header, totalRead, header.size - totalRead)
                    if (r <= 0) break
                    totalRead += r
                }
            }
            if (totalRead < 4) return@runCatching null

            // PNG: 89 50 4E 47 0D 0A 1A 0A
            if (totalRead >= 8 &&
                header[0] == 0x89.toByte() &&
                header[1] == 0x50.toByte() &&
                header[2] == 0x4E.toByte() &&
                header[3] == 0x47.toByte()
            ) {
                return@runCatching "image/png"
            }

            // JPEG: FF D8 FF
            if (header[0] == 0xFF.toByte() &&
                header[1] == 0xD8.toByte() &&
                header[2] == 0xFF.toByte()
            ) {
                return@runCatching "image/jpeg"
            }

            // GIF: "GIF87a" or "GIF89a"
            if (totalRead >= 6 &&
                header[0] == 'G'.code.toByte() &&
                header[1] == 'I'.code.toByte() &&
                header[2] == 'F'.code.toByte() &&
                header[3] == '8'.code.toByte()
            ) {
                return@runCatching "image/gif"
            }

            // WEBP: "RIFF" .... "WEBP"
            if (totalRead >= 12 &&
                header[0] == 'R'.code.toByte() &&
                header[1] == 'I'.code.toByte() &&
                header[2] == 'F'.code.toByte() &&
                header[3] == 'F'.code.toByte() &&
                header[8] == 'W'.code.toByte() &&
                header[9] == 'E'.code.toByte() &&
                header[10] == 'B'.code.toByte() &&
                header[11] == 'P'.code.toByte()
            ) {
                return@runCatching "image/webp"
            }

            // ZIP: 50 4B 03 04
            if (header[0] == 0x50.toByte() &&
                header[1] == 0x4B.toByte() &&
                header[2] == 0x03.toByte() &&
                header[3] == 0x04.toByte()
            ) {
                return@runCatching "application/zip"
            }

            // ISO BMFF (MP4 / MOV / HEIC / AVIF): bytes 4..7 == "ftyp"
            if (totalRead >= 12 &&
                header[4] == 'f'.code.toByte() &&
                header[5] == 't'.code.toByte() &&
                header[6] == 'y'.code.toByte() &&
                header[7] == 'p'.code.toByte()
            ) {
                val brand = String(header, 8, 4, Charsets.US_ASCII).lowercase(Locale.US)
                val ext = fileName?.substringAfterLast('.', "")?.lowercase(Locale.US).orEmpty()
                return@runCatching when {
                    brand in setOf("heic", "heix", "hevc", "hevx") || ext == "heic" -> "image/heic"
                    brand in setOf("mif1", "msf1") && ext in setOf("heic", "heif") -> "image/heif"
                    brand in setOf("avif", "avis") || ext == "avif" -> "image/avif"
                    brand == "qt  " || ext == "mov" -> "video/quicktime"
                    brand.startsWith("3gp") || ext == "3gp" -> "video/3gpp"
                    else -> "video/mp4"
                }
            }

            // EBML (WebM / MKV): 1A 45 DF A3
            if (header[0] == 0x1A.toByte() &&
                header[1] == 0x45.toByte() &&
                header[2] == 0xDF.toByte() &&
                header[3] == 0xA3.toByte()
            ) {
                val ext = fileName?.substringAfterLast('.', "")?.lowercase(Locale.US).orEmpty()
                return@runCatching if (ext == "webm") "video/webm" else "video/x-matroska"
            }

            null
        }.getOrNull()
    }
}
