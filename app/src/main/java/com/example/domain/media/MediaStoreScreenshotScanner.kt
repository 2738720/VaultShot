package com.example.domain.media

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.example.data.preferences.VaultSettingsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class MediaScreenshotItem(
    val contentUri: String,
    val displayName: String,
    val capturedAtMillis: Long,
    val width: Int,
    val height: Int,
    val isVideo: Boolean = false,
    val durationMillis: Long? = null,
    val fileSizeBytes: Long = 0L
)

class MediaStoreScreenshotScanner(private val context: Context) {

    fun hasImagePermission(): Boolean {
        return ContextCompat.checkSelfPermission(context, requiredMediaPermission()) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun hasVideoPermission(): Boolean {
        return ContextCompat.checkSelfPermission(context, requiredVideoPermission()) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun hasMediaPermission(): Boolean = hasImagePermission()

    fun hasPermissionForEnabledSources(settings: VaultSettingsState): Boolean {
        val needsImages = settings.indexScreenshots || settings.indexAllPhotos
        val needsVideos = settings.indexVideos
        return (needsImages && hasImagePermission()) || (needsVideos && hasVideoPermission())
    }

    suspend fun scanNewMedia(
        alreadyIndexedUris: Set<String>,
        includeScreenshots: Boolean,
        includeAllPhotos: Boolean,
        includeVideos: Boolean,
        limit: Int = 60
    ): List<MediaScreenshotItem> = withContext(Dispatchers.IO) {
        val combined = mutableListOf<MediaScreenshotItem>()

        if ((includeScreenshots || includeAllPhotos) && hasImagePermission()) {
            combined.addAll(
                queryImages(
                    alreadyIndexedUris = alreadyIndexedUris,
                    includeAllPhotos = includeAllPhotos,
                    limit = limit
                )
            )
        }

        if (includeVideos && hasVideoPermission()) {
            combined.addAll(
                queryVideos(
                    alreadyIndexedUris = alreadyIndexedUris,
                    limit = limit
                )
            )
        }

        combined
            .sortedByDescending { it.capturedAtMillis }
            .take(limit)
    }

    private fun queryImages(
        alreadyIndexedUris: Set<String>,
        includeAllPhotos: Boolean,
        limit: Int
    ): List<MediaScreenshotItem> {
        val results = mutableListOf<MediaScreenshotItem>()
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

        val projection = mutableListOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.SIZE
        ).apply {
            if (!includeAllPhotos) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    add(MediaStore.Images.Media.RELATIVE_PATH)
                } else {
                    @Suppress("DEPRECATION")
                    add(MediaStore.Images.Media.DATA)
                }
            }
        }.toTypedArray()

        val selection: String?
        val selectionArgs: Array<String>?
        if (includeAllPhotos) {
            selection = null
            selectionArgs = null
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? OR ${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?"
            selectionArgs = arrayOf("%Screenshots%", "%Screenshot%")
        } else {
            @Suppress("DEPRECATION")
            selection = "${MediaStore.Images.Media.DATA} LIKE ? OR ${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?"
            selectionArgs = arrayOf("%Screenshots%", "%Screenshot%")
        }

        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"

        runCatching {
            context.contentResolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
                val widthCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
                val heightCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
                val sizeCol = cursor.getColumnIndex(MediaStore.Images.Media.SIZE)

                while (cursor.moveToNext() && results.size < limit) {
                    val id = cursor.getLong(idCol)
                    val uri = ContentUris.withAppendedId(collection, id).toString()
                    if (uri in alreadyIndexedUris) continue

                    val name = cursor.getString(nameCol) ?: "Photo_$id.jpg"
                    val dateAddedSec = cursor.getLong(dateCol)
                    val capturedMillis = if (dateAddedSec > 0L) dateAddedSec * 1000L else System.currentTimeMillis()
                    val width = cursor.getInt(widthCol).takeIf { it > 0 } ?: 1080
                    val height = cursor.getInt(heightCol).takeIf { it > 0 } ?: 1920
                    val sizeBytes = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol).coerceAtLeast(0L) else 0L

                    results.add(
                        MediaScreenshotItem(
                            contentUri = uri,
                            displayName = name,
                            capturedAtMillis = capturedMillis,
                            width = width,
                            height = height,
                            isVideo = false,
                            durationMillis = null,
                            fileSizeBytes = sizeBytes
                        )
                    )
                }
            }
        }

        return results
    }

    private fun queryVideos(
        alreadyIndexedUris: Set<String>,
        limit: Int
    ): List<MediaScreenshotItem> {
        val results = mutableListOf<MediaScreenshotItem>()
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI

        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.SIZE
        )

        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC"

        runCatching {
            context.contentResolver.query(
                collection,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val widthCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                val heightCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                val sizeCol = cursor.getColumnIndex(MediaStore.Video.Media.SIZE)

                while (cursor.moveToNext() && results.size < limit) {
                    val id = cursor.getLong(idCol)
                    val uri = ContentUris.withAppendedId(collection, id).toString()
                    if (uri in alreadyIndexedUris) continue

                    val name = cursor.getString(nameCol) ?: "Video_$id.mp4"
                    val dateAddedSec = cursor.getLong(dateCol)
                    val capturedMillis = if (dateAddedSec > 0L) dateAddedSec * 1000L else System.currentTimeMillis()
                    val durationMs = cursor.getLong(durationCol).coerceAtLeast(0L)
                    val width = cursor.getInt(widthCol).takeIf { it > 0 } ?: 1280
                    val height = cursor.getInt(heightCol).takeIf { it > 0 } ?: 720
                    val sizeBytes = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol).coerceAtLeast(0L) else 0L

                    results.add(
                        MediaScreenshotItem(
                            contentUri = uri,
                            displayName = name,
                            capturedAtMillis = capturedMillis,
                            width = width,
                            height = height,
                            isVideo = true,
                            durationMillis = durationMs,
                            fileSizeBytes = sizeBytes
                        )
                    )
                }
            }
        }

        return results
    }

    companion object {
        fun requiredMediaPermission(): String {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.READ_MEDIA_IMAGES
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }
        }

        fun requiredVideoPermission(): String {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.READ_MEDIA_VIDEO
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }
        }

        fun requiredPermissionsFor(settings: VaultSettingsState): Array<String> {
            val perms = linkedSetOf<String>()
            if (settings.indexScreenshots || settings.indexAllPhotos) {
                perms.add(requiredMediaPermission())
            }
            if (settings.indexVideos) {
                perms.add(requiredVideoPermission())
            }
            if (perms.isEmpty()) {
                perms.add(requiredMediaPermission())
            }
            return perms.toTypedArray()
        }
    }
}
