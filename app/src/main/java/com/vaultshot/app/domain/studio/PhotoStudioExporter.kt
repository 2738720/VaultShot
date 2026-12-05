package com.vaultshot.app.domain.studio

import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SavedStudioCopy(
    val uri: Uri,
    val displayName: String,
    val width: Int,
    val height: Int,
    val fileSizeBytes: Long,
    val isPng: Boolean
)

/**
 * Handles saving Pro Photo Studio edits via MediaStore:
 * - Save as Copy (default): saves PNG when transparency is present or JPEG 95 otherwise.
 * - Overwrite Original: uses MediaStore.createWriteRequest on API 30+ (or direct file write for app-owned files).
 */
object PhotoStudioExporter {

    suspend fun saveAsCopy(
        context: Context,
        bitmap: Bitmap,
        originalDisplayName: String,
        usePng: Boolean
    ): Result<SavedStudioCopy> = withContext(Dispatchers.IO) {
        runCatching {
            val baseName = originalDisplayName
                .substringBeforeLast('.')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .take(44)
                .ifBlank { "VaultShot_Edit" }
            val ext = if (usePng) "png" else "jpg"
            val mime = if (usePng) "image/png" else "image/jpeg"
            val fileName = "${baseName}_studio_${System.currentTimeMillis()}.$ext"

            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/VaultShot")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }

            val insertedUri = context.contentResolver.insert(collection, values)
                ?: throw IllegalStateException("Could not create MediaStore entry")

            try {
                context.contentResolver.openOutputStream(insertedUri)?.use { out ->
                    val ok = if (usePng) {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    } else {
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
                    }
                    if (!ok) throw IllegalStateException("Failed to encode image")
                } ?: throw IllegalStateException("Could not open output stream")

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val done = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    context.contentResolver.update(insertedUri, done, null, null)
                }

                val size = runCatching {
                    context.contentResolver.openAssetFileDescriptor(insertedUri, "r")?.use { it.length } ?: 0L
                }.getOrDefault(0L)

                SavedStudioCopy(
                    uri = insertedUri,
                    displayName = fileName,
                    width = bitmap.width,
                    height = bitmap.height,
                    fileSizeBytes = size,
                    isPng = usePng
                )
            } catch (e: Exception) {
                runCatching { context.contentResolver.delete(insertedUri, null, null) }
                throw e
            }
        }
    }

    /**
     * Returns an IntentSender for MediaStore.createWriteRequest on API 30+ when overwriting
     * a shared gallery MediaStore URI. Returns null if direct overwrite can proceed (e.g. file://
     * app-private file or API < 30).
     */
    fun createOverwriteWriteRequest(context: Context, targetUriString: String): IntentSender? {
        val uri = runCatching { Uri.parse(targetUriString) }.getOrNull() ?: return null
        if (uri.scheme == "file") return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && uri.scheme == "content") {
            return runCatching {
                MediaStore.createWriteRequest(context.contentResolver, listOf(uri)).intentSender
            }.getOrNull()
        }
        return null
    }

    suspend fun overwriteOriginal(
        context: Context,
        targetUriString: String,
        bitmap: Bitmap,
        usePng: Boolean
    ): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val uri = Uri.parse(targetUriString)
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
            val writePng = usePng || mime.contains("png", ignoreCase = true) ||
                targetUriString.endsWith(".png", ignoreCase = true)

            if (uri.scheme == "file") {
                val path = uri.path ?: throw IllegalArgumentException("Invalid file path")
                val file = File(path)
                FileOutputStream(file, false).use { out ->
                    if (writePng) {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    } else {
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
                    }
                }
                file.length()
            } else {
                val stream = runCatching {
                    context.contentResolver.openOutputStream(uri, "wt")
                }.getOrNull() ?: context.contentResolver.openOutputStream(uri, "w")
                    ?: throw IllegalStateException("Cannot open original image for writing")

                stream.use { out ->
                    val ok = if (writePng) {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    } else {
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
                    }
                    if (!ok) throw IllegalStateException("Failed to write overwritten image")
                }

                runCatching {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DATE_MODIFIED, System.currentTimeMillis() / 1000L)
                    }
                    context.contentResolver.update(uri, values, null, null)
                }

                runCatching {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
                }.getOrDefault(0L)
            }
        }
    }
}
