package com.vaultshot.app.domain.crop

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SavedCroppedCopy(
    val uri: Uri,
    val displayName: String,
    val width: Int,
    val height: Int,
    val fileSizeBytes: Long
)

/**
 * Renders cropped bitmaps and handles Copy to Clipboard, Share via FileProvider,
 * and Save Copy to the device gallery without altering the original file.
 */
object SmartCropExporter {

    private const val CROP_CACHE_DIR = "smart_crops"

    fun cropBitmap(source: Bitmap, rect: CropRect): Bitmap {
        val clamped = rect.clamped(CropRect.FULL)
        val x = (clamped.left * source.width).toInt().coerceIn(0, (source.width - 1).coerceAtLeast(0))
        val y = (clamped.top * source.height).toInt().coerceIn(0, (source.height - 1).coerceAtLeast(0))
        val w = ((clamped.right - clamped.left) * source.width).toInt()
            .coerceIn(1, (source.width - x).coerceAtLeast(1))
        val h = ((clamped.bottom - clamped.top) * source.height).toInt()
            .coerceIn(1, (source.height - y).coerceAtLeast(1))
        return Bitmap.createBitmap(source, x, y, w, h)
    }

    suspend fun exportToShareCacheUri(
        context: Context,
        source: Bitmap,
        rect: CropRect
    ): Uri = withContext(Dispatchers.IO) {
        val cropped = cropBitmap(source, rect)
        try {
            val dir = File(context.cacheDir, CROP_CACHE_DIR).apply { mkdirs() }
            cleanupOldCacheFiles(dir)

            val outFile = File(dir, "vaultshot_crop_${System.currentTimeMillis()}.jpg")
            FileOutputStream(outFile).use { stream ->
                cropped.compress(Bitmap.CompressFormat.JPEG, 95, stream)
            }

            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outFile
            )
        } finally {
            if (cropped !== source && !cropped.isRecycled) {
                cropped.recycle()
            }
        }
    }

    suspend fun copyCroppedToClipboard(
        context: Context,
        source: Bitmap,
        rect: CropRect
    ): Boolean {
        val uri = runCatching {
            exportToShareCacheUri(context, source, rect)
        }.getOrNull() ?: return false

        return withContext(Dispatchers.Main) {
            runCatching {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    ?: return@runCatching false
                val clip = ClipData.newUri(context.contentResolver, "VaultShot Smart Crop", uri)
                clipboard.setPrimaryClip(clip)
                true
            }.getOrDefault(false)
        }
    }

    suspend fun saveCroppedCopyToGallery(
        context: Context,
        source: Bitmap,
        rect: CropRect,
        originalDisplayName: String
    ): SavedCroppedCopy? = withContext(Dispatchers.IO) {
        val cropped = cropBitmap(source, rect)
        try {
            val baseName = originalDisplayName
                .substringBeforeLast('.')
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .take(44)
                .ifBlank { "VaultShot" }
            val fileName = "${baseName}_crop_${System.currentTimeMillis()}.jpg"

            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/VaultShot")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }

            val insertedUri = context.contentResolver.insert(collection, values) ?: return@withContext null
            try {
                context.contentResolver.openOutputStream(insertedUri)?.use { output ->
                    val ok = cropped.compress(Bitmap.CompressFormat.JPEG, 95, output)
                    if (!ok) throw IllegalStateException("Unable to encode cropped copy")
                } ?: throw IllegalStateException("Unable to write cropped copy")

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val doneValues = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                    }
                    context.contentResolver.update(insertedUri, doneValues, null, null)
                }

                val sizeBytes = runCatching {
                    context.contentResolver.openAssetFileDescriptor(insertedUri, "r")?.use { it.length } ?: 0L
                }.getOrDefault(0L)

                SavedCroppedCopy(
                    uri = insertedUri,
                    displayName = fileName,
                    width = cropped.width,
                    height = cropped.height,
                    fileSizeBytes = sizeBytes
                )
            } catch (_: Exception) {
                runCatching { context.contentResolver.delete(insertedUri, null, null) }
                null
            }
        } finally {
            if (cropped !== source && !cropped.isRecycled) {
                cropped.recycle()
            }
        }
    }

    private fun cleanupOldCacheFiles(dir: File) {
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) {
                file.delete()
            }
        }
    }
}
