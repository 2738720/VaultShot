package com.vaultshot.app.domain.lockbox

import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class LockboxStorageManager(private val context: Context) {

    fun lockboxDirectory(): File = File(context.filesDir, "lockbox").apply { mkdirs() }

    suspend fun copyToLockbox(
        contentUri: String,
        displayName: String,
        itemId: Long
    ): File = withContext(Dispatchers.IO) {
        val uri = Uri.parse(contentUri)
        val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifBlank { "locked_item_$itemId.jpg" }
        val destFile = File(lockboxDirectory(), "lock_${itemId}_$safeName")

        val inputStream = val filePath = uri.path; if (uri.scheme == "file" && filePath != null) {
            FileInputStream(File(filePath))
        } else {
            context.contentResolver.openInputStream(uri)
        } ?: throw IllegalStateException("Unable to read original media file")

        inputStream.use { input ->
            FileOutputStream(destFile).use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
            }
        }
        destFile
    }

    fun buildPublicDeleteIntentSender(contentUri: String): IntentSender? {
        return buildBatchPublicDeleteIntentSender(listOf(contentUri))
    }

    fun buildBatchPublicDeleteIntentSender(contentUris: List<String>): IntentSender? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val uris = contentUris
            .mapNotNull { raw -> runCatching { Uri.parse(raw) }.getOrNull() }
            .filter { it.scheme == "content" }
        if (uris.isEmpty()) return null
        return runCatching {
            MediaStore.createDeleteRequest(context.contentResolver, uris).intentSender
        }.getOrNull()
    }

    suspend fun deletePublicCopyLegacy(contentUri: String): Boolean = withContext(Dispatchers.IO) {
        val uri = Uri.parse(contentUri)
        runCatching {
            val filePath = uri.path; if (uri.scheme == "file" && filePath != null) {
                File(uri.path ?: return@runCatching false).delete()
            } else {
                context.contentResolver.delete(uri, null, null) > 0
            }
        }.getOrDefault(false)
    }

    suspend fun exportToGallery(
        lockboxFile: File,
        displayName: String,
        isVideo: Boolean
    ): Uri? = withContext(Dispatchers.IO) {
        if (!lockboxFile.exists()) return@withContext null

        val mimeType = guessMimeType(displayName, isVideo)
        val collection = if (isVideo) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val relDir = if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$relDir/VaultShot")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        val insertedUri = context.contentResolver.insert(collection, values) ?: return@withContext null
        try {
            context.contentResolver.openOutputStream(insertedUri)?.use { output ->
                FileInputStream(lockboxFile).use { input ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: throw IllegalStateException("Unable to write to gallery")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val doneValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                context.contentResolver.update(insertedUri, doneValues, null, null)
            }
            insertedUri
        } catch (e: Exception) {
            runCatching { context.contentResolver.delete(insertedUri, null, null) }
            null
        }
    }

    fun deleteLockboxFile(lockboxPath: String?) {
        if (lockboxPath.isNullOrBlank()) return
        runCatching {
            val file = File(lockboxPath)
            if (file.exists()) {
                file.delete()
            }
        }
    }

    private fun guessMimeType(displayName: String, isVideo: Boolean): String {
        val ext = displayName.substringAfterLast('.', "").lowercase()
        return if (isVideo) {
            when (ext) {
                "webm" -> "video/webm"
                "mkv" -> "video/x-matroska"
                "3gp" -> "video/3gpp"
                else -> "video/mp4"
            }
        } else {
            when (ext) {
                "png" -> "image/png"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                else -> "image/jpeg"
            }
        }
    }
}
