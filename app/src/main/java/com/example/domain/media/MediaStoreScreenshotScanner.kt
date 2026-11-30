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
    val fileSizeBytes: Long = 0L,
    val bucketId: String? = null
)

data class DeviceMediaFolder(
    val bucketId: String,
    val displayName: String,
    val itemCount: Int,
    val imageCount: Int,
    val videoCount: Int,
    val coverUri: String?,
    val isScreenshotsFolder: Boolean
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
        if (settings.useMonitoredFolders) {
            return hasImagePermission() || hasVideoPermission()
        }
        val needsImages = settings.indexScreenshots || settings.indexAllPhotos
        val needsVideos = settings.indexVideos || settings.indexAllPhotos
        return (needsImages && hasImagePermission()) || (needsVideos && hasVideoPermission())
    }

    /**
     * Queries MediaStore for all device folders (buckets) containing images and/or videos,
     * returning folder name, item counts, latest cover thumbnail URI, and whether it is a
     * Screenshots folder. Sorted with Screenshots folders first, then by item count descending.
     */
    suspend fun queryDeviceFolders(): List<DeviceMediaFolder> = withContext(Dispatchers.IO) {
        data class MutableFolder(
            val bucketId: String,
            var displayName: String,
            var imageCount: Int = 0,
            var videoCount: Int = 0,
            var latestDateAdded: Long = -1L,
            var coverUri: String? = null,
            var isScreenshots: Boolean = false
        )

        val map = linkedMapOf<String, MutableFolder>()
        val activeFilter = buildActiveMediaFilter()

        fun scanCollection(isVideo: Boolean) {
            val collection = if (isVideo) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }

            val projection = mutableListOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.BUCKET_ID,
                MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
                MediaStore.MediaColumns.DATE_ADDED
            ).apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    add(MediaStore.MediaColumns.RELATIVE_PATH)
                }
            }.toTypedArray()

            val sortOrder = "${MediaStore.MediaColumns.DATE_ADDED} DESC"

            runCatching {
                context.contentResolver.query(
                    collection,
                    projection,
                    activeFilter,
                    null,
                    sortOrder
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val bucketIdCol = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_ID)
                    val bucketNameCol = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                    val dateCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
                    val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                    } else {
                        -1
                    }

                    while (cursor.moveToNext()) {
                        val bucketId = if (bucketIdCol >= 0 && !cursor.isNull(bucketIdCol)) {
                            cursor.getString(bucketIdCol)
                        } else {
                            null
                        } ?: continue

                        val bucketName = if (bucketNameCol >= 0 && !cursor.isNull(bucketNameCol)) {
                            cursor.getString(bucketNameCol)?.takeIf { it.isNotBlank() }
                        } else {
                            null
                        } ?: "Folder"

                        val relPath = if (relPathCol >= 0 && !cursor.isNull(relPathCol)) {
                            cursor.getString(relPathCol).orEmpty()
                        } else {
                            ""
                        }

                        val dateAdded = if (dateCol >= 0 && !cursor.isNull(dateCol)) {
                            cursor.getLong(dateCol)
                        } else {
                            0L
                        }

                        val id = cursor.getLong(idCol)
                        val uri = ContentUris.withAppendedId(collection, id).toString()
                        val looksLikeScreenshots = bucketName.contains("screenshot", ignoreCase = true) ||
                            relPath.contains("screenshot", ignoreCase = true)

                        val entry = map.getOrPut(bucketId) {
                            MutableFolder(
                                bucketId = bucketId,
                                displayName = bucketName,
                                isScreenshots = looksLikeScreenshots
                            )
                        }

                        if (isVideo) entry.videoCount++ else entry.imageCount++
                        if (looksLikeScreenshots) entry.isScreenshots = true
                        if (entry.coverUri == null || dateAdded > entry.latestDateAdded) {
                            entry.latestDateAdded = dateAdded
                            entry.coverUri = uri
                        }
                    }
                }
            }
        }

        if (hasImagePermission()) scanCollection(isVideo = false)
        if (hasVideoPermission()) scanCollection(isVideo = true)

        map.values
            .map { folder ->
                DeviceMediaFolder(
                    bucketId = folder.bucketId,
                    displayName = folder.displayName,
                    itemCount = folder.imageCount + folder.videoCount,
                    imageCount = folder.imageCount,
                    videoCount = folder.videoCount,
                    coverUri = folder.coverUri,
                    isScreenshotsFolder = folder.isScreenshots
                )
            }
            .sortedWith(
                compareByDescending<DeviceMediaFolder> { it.isScreenshotsFolder }
                    .thenByDescending { it.itemCount }
                    .thenBy { it.displayName.lowercase() }
            )
    }

    /**
     * Fast MediaStore lookup mapping contentUri -> bucketId so existing Room items without a
     * stored bucketId can be backfilled instantly when folder filtering is activated.
     */
    suspend fun queryBucketIdsByContentUri(): Map<String, String> = withContext(Dispatchers.IO) {
        val result = HashMap<String, String>()
        val activeFilter = buildActiveMediaFilter()

        fun scan(isVideo: Boolean) {
            val collection = if (isVideo) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.BUCKET_ID
            )
            runCatching {
                context.contentResolver.query(
                    collection,
                    projection,
                    activeFilter,
                    null,
                    null
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val bucketCol = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_ID)
                    if (bucketCol < 0) return@use
                    while (cursor.moveToNext()) {
                        if (cursor.isNull(bucketCol)) continue
                        val id = cursor.getLong(idCol)
                        val bucketId = cursor.getString(bucketCol) ?: continue
                        val uri = ContentUris.withAppendedId(collection, id).toString()
                        result[uri] = bucketId
                    }
                }
            }
        }

        if (hasImagePermission()) scan(isVideo = false)
        if (hasVideoPermission()) scan(isVideo = true)
        result
    }

    /**
     * Queries ALL matching unindexed images and videos on the device without any artificial cap.
     * - When [allowedBucketIds] is non-null, strictly scans only those selected MediaStore folders.
     * - Otherwise, when [includeAllPhotos] is true, drops Screenshots folder filters and scans all
     *   non-trashed, non-pending images and videos.
     */
    suspend fun scanNewMedia(
        alreadyIndexedUris: Set<String>,
        includeScreenshots: Boolean,
        includeAllPhotos: Boolean,
        includeVideos: Boolean,
        allowedBucketIds: Set<String>? = null
    ): List<MediaScreenshotItem> = withContext(Dispatchers.IO) {
        if (allowedBucketIds != null && allowedBucketIds.isEmpty()) {
            return@withContext emptyList()
        }

        val combined = mutableListOf<MediaScreenshotItem>()

        if (allowedBucketIds != null) {
            if (hasImagePermission()) {
                combined.addAll(
                    queryImages(
                        alreadyIndexedUris = alreadyIndexedUris,
                        includeAllPhotos = true,
                        allowedBucketIds = allowedBucketIds
                    )
                )
            }
            if (hasVideoPermission()) {
                combined.addAll(
                    queryVideos(
                        alreadyIndexedUris = alreadyIndexedUris,
                        allowedBucketIds = allowedBucketIds
                    )
                )
            }
        } else {
            if ((includeScreenshots || includeAllPhotos) && hasImagePermission()) {
                combined.addAll(
                    queryImages(
                        alreadyIndexedUris = alreadyIndexedUris,
                        includeAllPhotos = includeAllPhotos,
                        allowedBucketIds = null
                    )
                )
            }

            if ((includeVideos || includeAllPhotos) && hasVideoPermission()) {
                combined.addAll(
                    queryVideos(
                        alreadyIndexedUris = alreadyIndexedUris,
                        allowedBucketIds = null
                    )
                )
            }
        }

        combined.sortedByDescending { it.capturedAtMillis }
    }

    private fun buildActiveMediaFilter(): String? {
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                "${MediaStore.MediaColumns.IS_TRASHED} = 0 AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                "${MediaStore.MediaColumns.IS_PENDING} = 0"
            else -> null
        }
    }

    private fun buildBucketSelection(
        activeFilter: String?,
        allowedBucketIds: Set<String>
    ): Pair<String, Array<String>> {
        val placeholders = allowedBucketIds.joinToString(",") { "?" }
        val bucketClause = "${MediaStore.MediaColumns.BUCKET_ID} IN ($placeholders)"
        val selection = if (activeFilter != null) {
            "$activeFilter AND $bucketClause"
        } else {
            bucketClause
        }
        return selection to allowedBucketIds.toTypedArray()
    }

    private fun queryImages(
        alreadyIndexedUris: Set<String>,
        includeAllPhotos: Boolean,
        allowedBucketIds: Set<String>?
    ): List<MediaScreenshotItem> {
        val results = mutableListOf<MediaScreenshotItem>()
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

        val projection = mutableListOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.BUCKET_ID
        ).apply {
            if (allowedBucketIds == null && !includeAllPhotos) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    add(MediaStore.Images.Media.RELATIVE_PATH)
                } else {
                    @Suppress("DEPRECATION")
                    add(MediaStore.Images.Media.DATA)
                }
            }
        }.toTypedArray()

        val activeFilter = buildActiveMediaFilter()
        val selection: String?
        val selectionArgs: Array<String>?

        if (allowedBucketIds != null) {
            val (bucketSel, bucketArgs) = buildBucketSelection(activeFilter, allowedBucketIds)
            selection = bucketSel
            selectionArgs = bucketArgs
        } else if (includeAllPhotos) {
            selection = activeFilter
            selectionArgs = null
        } else {
            val screenshotClause = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                "(${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? OR ${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?)"
            } else {
                @Suppress("DEPRECATION")
                "(${MediaStore.Images.Media.DATA} LIKE ? OR ${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?)"
            }
            selection = if (activeFilter != null) {
                "$activeFilter AND $screenshotClause"
            } else {
                screenshotClause
            }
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
                val bucketCol = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_ID)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val uri = ContentUris.withAppendedId(collection, id).toString()
                    if (uri in alreadyIndexedUris) continue

                    val name = cursor.getString(nameCol) ?: "Photo_$id.jpg"
                    val dateAddedSec = cursor.getLong(dateCol)
                    val capturedMillis = if (dateAddedSec > 0L) dateAddedSec * 1000L else System.currentTimeMillis()
                    val width = cursor.getInt(widthCol).takeIf { it > 0 } ?: 1080
                    val height = cursor.getInt(heightCol).takeIf { it > 0 } ?: 1920
                    val sizeBytes = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol).coerceAtLeast(0L) else 0L
                    val bucketId = if (bucketCol >= 0 && !cursor.isNull(bucketCol)) cursor.getString(bucketCol) else null

                    results.add(
                        MediaScreenshotItem(
                            contentUri = uri,
                            displayName = name,
                            capturedAtMillis = capturedMillis,
                            width = width,
                            height = height,
                            isVideo = false,
                            durationMillis = null,
                            fileSizeBytes = sizeBytes,
                            bucketId = bucketId
                        )
                    )
                }
            }
        }

        return results
    }

    private fun queryVideos(
        alreadyIndexedUris: Set<String>,
        allowedBucketIds: Set<String>?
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
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.BUCKET_ID
        )

        val activeFilter = buildActiveMediaFilter()
        val selection: String?
        val selectionArgs: Array<String>?
        if (allowedBucketIds != null) {
            val (bucketSel, bucketArgs) = buildBucketSelection(activeFilter, allowedBucketIds)
            selection = bucketSel
            selectionArgs = bucketArgs
        } else {
            selection = activeFilter
            selectionArgs = null
        }

        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC"

        runCatching {
            context.contentResolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val widthCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                val heightCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                val sizeCol = cursor.getColumnIndex(MediaStore.Video.Media.SIZE)
                val bucketCol = cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_ID)

                while (cursor.moveToNext()) {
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
                    val bucketId = if (bucketCol >= 0 && !cursor.isNull(bucketCol)) cursor.getString(bucketCol) else null

                    results.add(
                        MediaScreenshotItem(
                            contentUri = uri,
                            displayName = name,
                            capturedAtMillis = capturedMillis,
                            width = width,
                            height = height,
                            isVideo = true,
                            durationMillis = durationMs,
                            fileSizeBytes = sizeBytes,
                            bucketId = bucketId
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
            if (settings.useMonitoredFolders) {
                perms.add(requiredMediaPermission())
                perms.add(requiredVideoPermission())
                return perms.toTypedArray()
            }
            if (settings.indexScreenshots || settings.indexAllPhotos) {
                perms.add(requiredMediaPermission())
            }
            if (settings.indexVideos || settings.indexAllPhotos) {
                perms.add(requiredVideoPermission())
            }
            if (perms.isEmpty()) {
                perms.add(requiredMediaPermission())
            }
            return perms.toTypedArray()
        }
    }
}
