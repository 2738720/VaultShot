package com.example.domain.cleanup

import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.example.data.local.ScreenshotEntity
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class BatchDeletePreparation(
    val intentSender: IntentSender?,
    val legacyDeletedIds: List<Long>,
    val alreadyMissingIds: List<Long>,
    val pendingConfirmationIds: List<Long>
)

class MediaCleanupManager(private val context: Context) {

    suspend fun resolveFileSizeBytes(item: ScreenshotEntity): Long = withContext(Dispatchers.IO) {
        if (item.fileSizeBytes > 0L) return@withContext item.fileSizeBytes

        val uri = Uri.parse(item.effectiveMediaUri)
        if (uri.scheme == "file" && uri.path != null) {
            return@withContext runCatching { File(uri.path!!).length() }.getOrDefault(0L)
        }

        val queriedSize = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else 0L
                } else {
                    0L
                }
            } ?: 0L
        }.getOrDefault(0L)

        if (queriedSize > 0L) return@withContext queriedSize

        runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                afd.length.coerceAtLeast(0L)
            } ?: 0L
        }.getOrDefault(0L)
    }

    suspend fun prepareBatchDelete(items: List<ScreenshotEntity>): BatchDeletePreparation =
        withContext(Dispatchers.IO) {
            if (items.isEmpty()) {
                return@withContext BatchDeletePreparation(null, emptyList(), emptyList(), emptyList())
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val existingContentUris = mutableListOf<Uri>()
                val pendingIds = mutableListOf<Long>()
                val missingOrNonMediaIds = mutableListOf<Long>()

                items.forEach { item ->
                    val uri = Uri.parse(item.contentUri)
                    if (uri.scheme == "content" && mediaUriExists(uri)) {
                        existingContentUris.add(uri)
                        pendingIds.add(item.id)
                    } else {
                        missingOrNonMediaIds.add(item.id)
                    }
                }

                if (existingContentUris.isEmpty()) {
                    return@withContext BatchDeletePreparation(
                        intentSender = null,
                        legacyDeletedIds = emptyList(),
                        alreadyMissingIds = missingOrNonMediaIds,
                        pendingConfirmationIds = emptyList()
                    )
                }

                val sender = runCatching {
                    MediaStore.createDeleteRequest(
                        context.contentResolver,
                        existingContentUris
                    ).intentSender
                }.getOrNull()

                if (sender != null) {
                    BatchDeletePreparation(
                        intentSender = sender,
                        legacyDeletedIds = emptyList(),
                        alreadyMissingIds = missingOrNonMediaIds,
                        pendingConfirmationIds = pendingIds
                    )
                } else {
                    val deleted = deleteLegacy(items)
                    BatchDeletePreparation(
                        intentSender = null,
                        legacyDeletedIds = deleted,
                        alreadyMissingIds = missingOrNonMediaIds,
                        pendingConfirmationIds = emptyList()
                    )
                }
            } else {
                val deleted = deleteLegacy(items)
                BatchDeletePreparation(
                    intentSender = null,
                    legacyDeletedIds = deleted,
                    alreadyMissingIds = emptyList(),
                    pendingConfirmationIds = emptyList()
                )
            }
        }

    private fun deleteLegacy(items: List<ScreenshotEntity>): List<Long> {
        val deletedIds = mutableListOf<Long>()
        items.forEach { item ->
            val uri = Uri.parse(item.contentUri)
            runCatching {
                if (uri.scheme == "file" && uri.path != null) {
                    File(uri.path!!).delete()
                } else if (uri.scheme == "content") {
                    context.contentResolver.delete(uri, null, null)
                }
            }
            deletedIds.add(item.id)
        }
        return deletedIds
    }

    private fun mediaUriExists(uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns._ID),
                null,
                null,
                null
            )?.use { cursor ->
                cursor.moveToFirst()
            } ?: false
        }.getOrDefault(false)
    }
}
