package com.vaultshot.app.domain.cleanup

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import com.vaultshot.app.data.local.ScreenshotEntity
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

    fun canManageMedia(): Boolean = Companion.canManageMedia(context)

    fun createManageMediaIntent(): Intent = Companion.createManageMediaIntent(context)

    suspend fun resolveFileSizeBytes(item: ScreenshotEntity): Long = withContext(Dispatchers.IO) {
        if (item.fileSizeBytes > 0L) return@withContext item.fileSizeBytes

        val uri = Uri.parse(item.effectiveMediaUri)
        if (uri.scheme == "file" && uri.path != null) {
            return@withContext runCatching { File(uri.path ?: return@runCatching 0L).length() }.getOrDefault(0L)
        }

        val queriedSize = runCatching {
            val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val args = Bundle().apply {
                    putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                }
                context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), args, null)
            } else {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            }
            cursor?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !c.isNull(idx)) c.getLong(idx) else 0L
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

    suspend fun prepareBatchTrash(items: List<ScreenshotEntity>): BatchDeletePreparation =
        withContext(Dispatchers.IO) {
            val candidates = items.filter { !it.isLocked }
            if (candidates.isEmpty()) {
                return@withContext BatchDeletePreparation(null, emptyList(), emptyList(), emptyList())
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val existingMediaStoreUris = mutableListOf<Uri>()
                val pendingIds = mutableListOf<Long>()
                val directTrashIds = mutableListOf<Long>()
                val hasManageMedia = canManageMedia()

                candidates.forEach { item ->
                    val uri = Uri.parse(item.contentUri)
                    if (isMediaStoreUri(uri)) {
                        when (queryMediaStoreTrashState(uri)) {
                            MediaStoreTrashState.ACTIVE -> {
                                if (hasManageMedia && trySetMediaStoreTrashedSilently(uri, trashed = true)) {
                                    directTrashIds.add(item.id)
                                } else {
                                    existingMediaStoreUris.add(uri)
                                    pendingIds.add(item.id)
                                }
                            }
                            MediaStoreTrashState.TRASHED -> {
                                directTrashIds.add(item.id)
                            }
                            MediaStoreTrashState.MISSING -> {
                                directTrashIds.add(item.id)
                            }
                        }
                    } else {
                        directTrashIds.add(item.id)
                    }
                }

                if (existingMediaStoreUris.isEmpty()) {
                    return@withContext BatchDeletePreparation(
                        intentSender = null,
                        legacyDeletedIds = directTrashIds,
                        alreadyMissingIds = emptyList(),
                        pendingConfirmationIds = emptyList()
                    )
                }

                val sender = runCatching {
                    MediaStore.createTrashRequest(
                        context.contentResolver,
                        existingMediaStoreUris,
                        true
                    ).intentSender
                }.getOrNull()

                if (sender != null) {
                    BatchDeletePreparation(
                        intentSender = sender,
                        legacyDeletedIds = directTrashIds,
                        alreadyMissingIds = emptyList(),
                        pendingConfirmationIds = pendingIds
                    )
                } else {
                    BatchDeletePreparation(
                        intentSender = null,
                        legacyDeletedIds = candidates.map { it.id },
                        alreadyMissingIds = emptyList(),
                        pendingConfirmationIds = emptyList()
                    )
                }
            } else {
                BatchDeletePreparation(
                    intentSender = null,
                    legacyDeletedIds = candidates.map { it.id },
                    alreadyMissingIds = emptyList(),
                    pendingConfirmationIds = emptyList()
                )
            }
        }

    suspend fun prepareBatchRestoreFromTrash(items: List<ScreenshotEntity>): BatchDeletePreparation =
        withContext(Dispatchers.IO) {
            val candidates = items.filter { !it.isLocked }
            if (candidates.isEmpty()) {
                return@withContext BatchDeletePreparation(null, emptyList(), emptyList(), emptyList())
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val trashedMediaStoreUris = mutableListOf<Uri>()
                val pendingRestoreIds = mutableListOf<Long>()
                val directRestoreIds = mutableListOf<Long>()
                val missingIds = mutableListOf<Long>()
                val hasManageMedia = canManageMedia()

                candidates.forEach { item ->
                    val uri = Uri.parse(item.contentUri)
                    when {
                        isMediaStoreUri(uri) -> {
                            when (queryMediaStoreTrashState(uri)) {
                                MediaStoreTrashState.TRASHED -> {
                                    if (hasManageMedia && trySetMediaStoreTrashedSilently(uri, trashed = false)) {
                                        directRestoreIds.add(item.id)
                                    } else {
                                        trashedMediaStoreUris.add(uri)
                                        pendingRestoreIds.add(item.id)
                                    }
                                }
                                MediaStoreTrashState.ACTIVE -> {
                                    directRestoreIds.add(item.id)
                                }
                                MediaStoreTrashState.MISSING -> {
                                    missingIds.add(item.id)
                                }
                            }
                        }
                        uri.scheme == "file" && uri.path != null -> {
                            if (uri.path?.let { File(it).exists() } == true) {
                                directRestoreIds.add(item.id)
                            } else {
                                missingIds.add(item.id)
                            }
                        }
                        else -> directRestoreIds.add(item.id)
                    }
                }

                if (trashedMediaStoreUris.isEmpty()) {
                    return@withContext BatchDeletePreparation(
                        intentSender = null,
                        legacyDeletedIds = directRestoreIds,
                        alreadyMissingIds = missingIds,
                        pendingConfirmationIds = emptyList()
                    )
                }

                val sender = runCatching {
                    MediaStore.createTrashRequest(
                        context.contentResolver,
                        trashedMediaStoreUris,
                        false
                    ).intentSender
                }.getOrNull()

                if (sender != null) {
                    BatchDeletePreparation(
                        intentSender = sender,
                        legacyDeletedIds = directRestoreIds,
                        alreadyMissingIds = missingIds,
                        pendingConfirmationIds = pendingRestoreIds
                    )
                } else {
                    BatchDeletePreparation(
                        intentSender = null,
                        legacyDeletedIds = directRestoreIds,
                        alreadyMissingIds = missingIds,
                        pendingConfirmationIds = emptyList()
                    )
                }
            } else {
                val directRestoreIds = mutableListOf<Long>()
                val missingIds = mutableListOf<Long>()
                candidates.forEach { item ->
                    val uri = Uri.parse(item.contentUri)
                    val exists = when {
                        uri.scheme == "file" -> uri.path?.let { File(it).exists() } == true
                        uri.scheme == "content" -> mediaUriExists(uri, includeTrashed = false)
                        else -> false
                    }
                    if (exists) {
                        directRestoreIds.add(item.id)
                    } else {
                        missingIds.add(item.id)
                    }
                }
                BatchDeletePreparation(
                    intentSender = null,
                    legacyDeletedIds = directRestoreIds,
                    alreadyMissingIds = missingIds,
                    pendingConfirmationIds = emptyList()
                )
            }
        }

    suspend fun prepareBatchDelete(
        items: List<ScreenshotEntity>,
        includeTrashed: Boolean = false
    ): BatchDeletePreparation =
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
                    if (isMediaStoreUri(uri) && mediaUriExists(uri, includeTrashed = includeTrashed)) {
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
                    uri.path?.let { File(it).delete() }
                } else if (uri.scheme == "content") {
                    context.contentResolver.delete(uri, null, null)
                }
            }
            deletedIds.add(item.id)
        }
        return deletedIds
    }

    private fun isMediaStoreUri(uri: Uri): Boolean =
        uri.scheme == "content" && uri.authority == MediaStore.AUTHORITY

    private enum class MediaStoreTrashState {
        ACTIVE,
        TRASHED,
        MISSING
    }

    private fun queryMediaStoreTrashState(uri: Uri): MediaStoreTrashState {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return if (mediaUriExists(uri, includeTrashed = false)) {
                MediaStoreTrashState.ACTIVE
            } else {
                MediaStoreTrashState.MISSING
            }
        }
        return runCatching {
            val args = Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
            }
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.IS_TRASHED),
                args,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val trashedIdx = cursor.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
                    val isTrashed = trashedIdx >= 0 && !cursor.isNull(trashedIdx) && cursor.getInt(trashedIdx) == 1
                    if (isTrashed) MediaStoreTrashState.TRASHED else MediaStoreTrashState.ACTIVE
                } else {
                    MediaStoreTrashState.MISSING
                }
            } ?: MediaStoreTrashState.MISSING
        }.getOrDefault(MediaStoreTrashState.MISSING)
    }

    private fun trySetMediaStoreTrashedSilently(uri: Uri, trashed: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_TRASHED, if (trashed) 1 else 0)
            }
            val updatedRows = if (!trashed) {
                val extras = Bundle().apply {
                    putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                }
                context.contentResolver.update(uri, values, extras)
            } else {
                context.contentResolver.update(uri, values, null, null)
            }
            updatedRows > 0
        }.getOrDefault(false)
    }

    private fun mediaUriExists(uri: Uri, includeTrashed: Boolean = false): Boolean {
        return runCatching {
            val cursor = if (includeTrashed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val args = Bundle().apply {
                    putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                }
                context.contentResolver.query(
                    uri,
                    arrayOf(MediaStore.MediaColumns._ID),
                    args,
                    null
                )
            } else {
                context.contentResolver.query(
                    uri,
                    arrayOf(MediaStore.MediaColumns._ID),
                    null,
                    null,
                    null
                )
            }
            cursor?.use { it.moveToFirst() } ?: false
        }.getOrDefault(false)
    }

    companion object {
        fun canManageMedia(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { MediaStore.canManageMedia(context) }.getOrDefault(false)
            } else {
                false
            }
        }

        fun createManageMediaIntent(context: Context): Intent {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA).apply {
                    data = Uri.parse("package:${context.packageName}")
                }
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:${context.packageName}")
                }
            }
        }
    }
}
