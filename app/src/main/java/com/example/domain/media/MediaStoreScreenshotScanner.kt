package com.example.domain.media

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class MediaScreenshotItem(
    val contentUri: String,
    val displayName: String,
    val capturedAtMillis: Long,
    val width: Int,
    val height: Int
)

class MediaStoreScreenshotScanner(private val context: Context) {

    fun hasMediaPermission(): Boolean {
        val permission = requiredMediaPermission()
        return ContextCompat.checkSelfPermission(context, permission) ==
            PackageManager.PERMISSION_GRANTED
    }

    suspend fun scanNewScreenshots(
        alreadyIndexedUris: Set<String>,
        limit: Int = 60
    ): List<MediaScreenshotItem> = withContext(Dispatchers.IO) {
        if (!hasMediaPermission()) return@withContext emptyList()

        val results = mutableListOf<MediaScreenshotItem>()
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

        val projection = mutableListOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Images.Media.RELATIVE_PATH)
            } else {
                @Suppress("DEPRECATION")
                add(MediaStore.Images.Media.DATA)
            }
        }.toTypedArray()

        val selection: String
        val selectionArgs: Array<String>
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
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

                while (cursor.moveToNext() && results.size < limit) {
                    val id = cursor.getLong(idCol)
                    val uri = ContentUris.withAppendedId(collection, id).toString()
                    if (uri in alreadyIndexedUris) continue

                    val name = cursor.getString(nameCol) ?: "Screenshot_$id.png"
                    val dateAddedSec = cursor.getLong(dateCol)
                    val capturedMillis = if (dateAddedSec > 0L) dateAddedSec * 1000L else System.currentTimeMillis()
                    val width = cursor.getInt(widthCol).takeIf { it > 0 } ?: 1080
                    val height = cursor.getInt(heightCol).takeIf { it > 0 } ?: 1920

                    results.add(
                        MediaScreenshotItem(
                            contentUri = uri,
                            displayName = name,
                            capturedAtMillis = capturedMillis,
                            width = width,
                            height = height
                        )
                    )
                }
            }
        }

        results
    }

    companion object {
        fun requiredMediaPermission(): String {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.READ_MEDIA_IMAGES
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }
        }
    }
}
