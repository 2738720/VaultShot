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
                return ResolvedUploadFile(
                    displayName = cleaned.displayName,
                    mimeType = cleaned.mimeType,
                    sizeBytes = cleaned.file.length(),
                    openInputStream = { BufferedInputStream(FileInputStream(cleaned.file), BUFFER_SIZE) },
                    cleanup = { cleaned.file.delete() }
                )
            }
        }
        val uri = Uri.parse(entity.effectiveMediaUri)
        val fallbackExt = if (entity.isVideo) "mp4" else "jpg"
        val fallbackMime = if (entity.isVideo) "video/mp4" else "image/jpeg"

        if (uri.scheme == "file") {
            val file = File(uri.path ?: throw IOException("Invalid Lockbox file path"))
            if (!file.exists() || !file.isFile) {
                throw IOException("Media file not found: ${entity.displayName}")
            }
            val safeName = sanitizeFilename(entity.displayName.ifBlank { file.name }, fallbackExt)
            val mime = guessMimeType(safeName, fallbackMime)
            return ResolvedUploadFile(
                displayName = safeName,
                mimeType = mime,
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

        val safeName = sanitizeFilename(resolvedName, fallbackExt)
        val mime = resolver.getType(uri)?.takeIf { it.isNotBlank() }
            ?: guessMimeType(safeName, fallbackMime)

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
        val tempFile = createTempFile(context, "upload_", ".$fallbackExt")
        try {
            val input = resolver.openInputStream(uri)
                ?: throw IOException("Unable to read ${entity.displayName}")
            input.use { src ->
                FileOutputStream(tempFile).use { dst ->
                    src.copyTo(dst, BUFFER_SIZE)
                }
            }
            return ResolvedUploadFile(
                displayName = safeName,
                mimeType = mime,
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

    private fun guessMimeType(filename: String, fallback: String): String {
        val ext = filename.substringAfterLast('.', "").lowercase()
        if (ext.isBlank()) return fallback
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: fallback
    }
}
