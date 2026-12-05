package com.vaultshot.app.domain.media

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.vaultshot.app.data.preferences.VaultSettingsState
import java.io.File
import java.io.FileNotFoundException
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

data class TrashedMediaStoreItem(
    val contentUri: String,
    val mediaStoreId: Long,
    val displayName: String,
    val capturedAtMillis: Long,
    val trashedAtMillis: Long,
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

/**
 * Snapshot of all non-trashed, non-pending MediaStore image and video URIs/IDs currently present
 * on the device. Tracks per-collection query success so pruning never removes items whose
 * media permission wasn't granted or whose query failed.
 */
data class ActiveMediaStoreSnapshot(
    val imageUris: Set<String>,
    val imageIds: Set<Long>,
    val videoUris: Set<String>,
    val videoIds: Set<Long>,
    val imagesQueriedSuccessfully: Boolean,
    val videosQueriedSuccessfully: Boolean
) {
    /**
     * Returns `true` if [uriString] is a verified live MediaStore item, `false` if it is a
     * MediaStore URI that no longer exists (or was trashed), or `null` if [uriString] is not a
     * MediaStore URI or its corresponding collection could not be queried.
     */
    fun isMediaStoreUriPresent(uriString: String, isVideoHint: Boolean): Boolean? {
        val parsed = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        if (!parsed.scheme.equals("content", ignoreCase = true) || parsed.authority != "media") {
            return null
        }
        val path = parsed.path.orEmpty()
        val isVideoUri = path.contains("/video/", ignoreCase = true) ||
            (isVideoHint && !path.contains("/images/", ignoreCase = true))
        val isImageUri = path.contains("/images/", ignoreCase = true) ||
            (!isVideoHint && !path.contains("/video/", ignoreCase = true))
        val numericId = runCatching { ContentUris.parseId(parsed) }.getOrNull()

        return when {
            isVideoUri -> {
                if (!videosQueriedSuccessfully) null
                else uriString in videoUris || (numericId != null && numericId in videoIds)
            }
            isImageUri -> {
                if (!imagesQueriedSuccessfully) null
                else uriString in imageUris || (numericId != null && numericId in imageIds)
            }
            else -> null
        }
    }
}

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
     * Fast MediaStore lookup mapping image contentUri -> normalized folder path (e.g.
     * "dcim/camera/", "pictures/screenshots/", "download/") for local Smart Cleanup rules.
     */
    suspend fun queryImagePathsByContentUri(): Map<String, String> = withContext(Dispatchers.IO) {
        if (!hasImagePermission()) return@withContext emptyMap()
        val result = HashMap<String, String>()
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val activeFilter = buildActiveMediaFilter()
        val projection = mutableListOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Images.Media.RELATIVE_PATH)
            } else {
                @Suppress("DEPRECATION")
                add(MediaStore.Images.Media.DATA)
            }
        }.toTypedArray()

        runCatching {
            context.contentResolver.query(
                collection,
                projection,
                activeFilter,
                null,
                null
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val bucketNameCol = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                val pathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                } else {
                    @Suppress("DEPRECATION")
                    cursor.getColumnIndex(MediaStore.Images.Media.DATA)
                }
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val uri = ContentUris.withAppendedId(collection, id).toString()
                    val relPath = if (pathCol >= 0 && !cursor.isNull(pathCol)) {
                        cursor.getString(pathCol).orEmpty()
                    } else {
                        ""
                    }
                    val bucketName = if (bucketNameCol >= 0 && !cursor.isNull(bucketNameCol)) {
                        cursor.getString(bucketNameCol).orEmpty()
                    } else {
                        ""
                    }
                    val normalized = (relPath.ifBlank { bucketName })
                        .replace('\\', '/')
                        .trim()
                    if (normalized.isNotEmpty()) {
                        result[uri] = normalized
                    }
                }
            }
        }
        result
    }

    /**
     * Collects the complete set of currently valid (non-trashed, non-pending) MediaStore image
     * and video URIs/IDs on the device for fast ghost-image pruning.
     */
    suspend fun queryActiveMediaStoreSnapshot(): ActiveMediaStoreSnapshot = withContext(Dispatchers.IO) {
        val imageUris = HashSet<String>()
        val imageIds = HashSet<Long>()
        val videoUris = HashSet<String>()
        val videoIds = HashSet<Long>()
        var imagesOk = false
        var videosOk = false

        val activeFilter = buildActiveMediaFilter()

        fun scanCollection(
            collection: Uri,
            uriOut: MutableSet<String>,
            idOut: MutableSet<Long>
        ): Boolean {
            val projection = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                @Suppress("DEPRECATION")
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA)
            } else {
                arrayOf(MediaStore.MediaColumns._ID)
            }
            return runCatching {
                context.contentResolver.query(
                    collection,
                    projection,
                    activeFilter,
                    null,
                    null
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val dataCol = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        @Suppress("DEPRECATION")
                        cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                    } else {
                        -1
                    }
                    while (cursor.moveToNext()) {
                        if (dataCol >= 0 && !cursor.isNull(dataCol)) {
                            val path = cursor.getString(dataCol)
                            if (!path.isNullOrBlank() && !File(path).exists()) {
                                continue
                            }
                        }
                        val id = cursor.getLong(idCol)
                        idOut.add(id)
                        uriOut.add(ContentUris.withAppendedId(collection, id).toString())
                    }
                    true
                } ?: false
            }.getOrDefault(false)
        }

        if (hasImagePermission()) {
            imagesOk = scanCollection(
                collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                uriOut = imageUris,
                idOut = imageIds
            )
        }
        if (hasVideoPermission()) {
            videosOk = scanCollection(
                collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                uriOut = videoUris,
                idOut = videoIds
            )
        }

        ActiveMediaStoreSnapshot(
            imageUris = imageUris,
            imageIds = imageIds,
            videoUris = videoUris,
            videoIds = videoIds,
            imagesQueriedSuccessfully = imagesOk,
            videosQueriedSuccessfully = videosOk
        )
    }

    /**
     * Queries MediaStore for all currently trashed images and videos using
     * [MediaStore.QUERY_ARG_MATCH_TRASHED] set to [MediaStore.MATCH_ONLY] so the Trash screen
     * reliably displays all system-trashed media combined with Room metadata.
     */
    suspend fun queryTrashedMediaStoreItems(): List<TrashedMediaStoreItem> = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return@withContext emptyList()
        }
        val results = mutableListOf<TrashedMediaStoreItem>()

        fun scanTrashedCollection(isVideo: Boolean) {
            val collection = if (isVideo) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.DATE_ADDED,
                MediaStore.MediaColumns.DATE_MODIFIED,
                MediaStore.MediaColumns.DATE_EXPIRES,
                MediaStore.MediaColumns.WIDTH,
                MediaStore.MediaColumns.HEIGHT,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.BUCKET_ID,
                MediaStore.MediaColumns.DURATION
            )
            val queryArgs = android.os.Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
                putString(
                    android.content.ContentResolver.QUERY_ARG_SQL_SORT_ORDER,
                    "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
                )
            }
            runCatching {
                context.contentResolver.query(
                    collection,
                    projection,
                    queryArgs,
                    null
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val nameCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                    val dateAddedCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
                    val dateModifiedCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                    val dateExpiresCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_EXPIRES)
                    val widthCol = cursor.getColumnIndex(MediaStore.MediaColumns.WIDTH)
                    val heightCol = cursor.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
                    val sizeCol = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                    val bucketCol = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_ID)
                    val durationCol = cursor.getColumnIndex(MediaStore.MediaColumns.DURATION)

                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        val uri = ContentUris.withAppendedId(collection, id).toString()
                        val displayName = if (nameCol >= 0 && !cursor.isNull(nameCol)) {
                            cursor.getString(nameCol)
                        } else {
                            null
                        } ?: if (isVideo) "Video_$id.mp4" else "Photo_$id.jpg"

                        val dateAddedSec = if (dateAddedCol >= 0 && !cursor.isNull(dateAddedCol)) {
                            cursor.getLong(dateAddedCol)
                        } else {
                            0L
                        }
                        val capturedAtMillis = if (dateAddedSec > 0L) {
                            dateAddedSec * 1000L
                        } else {
                            System.currentTimeMillis()
                        }

                        val dateModifiedSec = if (dateModifiedCol >= 0 && !cursor.isNull(dateModifiedCol)) {
                            cursor.getLong(dateModifiedCol)
                        } else {
                            0L
                        }
                        val dateExpiresSec = if (dateExpiresCol >= 0 && !cursor.isNull(dateExpiresCol)) {
                            cursor.getLong(dateExpiresCol)
                        } else {
                            0L
                        }
                        val retentionMillis = 30L * 86_400_000L
                        val trashedAtMillis = when {
                            dateExpiresSec > 0L -> (dateExpiresSec * 1000L - retentionMillis).coerceAtLeast(1L)
                            dateModifiedSec > 0L -> dateModifiedSec * 1000L
                            else -> System.currentTimeMillis()
                        }

                        val width = if (widthCol >= 0 && !cursor.isNull(widthCol)) {
                            cursor.getInt(widthCol).takeIf { it > 0 } ?: 1080
                        } else {
                            1080
                        }
                        val height = if (heightCol >= 0 && !cursor.isNull(heightCol)) {
                            cursor.getInt(heightCol).takeIf { it > 0 } ?: 1920
                        } else {
                            1920
                        }
                        val sizeBytes = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) {
                            cursor.getLong(sizeCol).coerceAtLeast(0L)
                        } else {
                            0L
                        }
                        val bucketId = if (bucketCol >= 0 && !cursor.isNull(bucketCol)) {
                            cursor.getString(bucketCol)
                        } else {
                            null
                        }
                        val durationMillis = if (isVideo && durationCol >= 0 && !cursor.isNull(durationCol)) {
                            cursor.getLong(durationCol).coerceAtLeast(0L)
                        } else {
                            null
                        }

                        results.add(
                            TrashedMediaStoreItem(
                                contentUri = uri,
                                mediaStoreId = id,
                                displayName = displayName,
                                capturedAtMillis = capturedAtMillis,
                                trashedAtMillis = trashedAtMillis,
                                width = width,
                                height = height,
                                isVideo = isVideo,
                                durationMillis = durationMillis,
                                fileSizeBytes = sizeBytes,
                                bucketId = bucketId
                            )
                        )
                    }
                }
            }
        }

        if (hasImagePermission()) scanTrashedCollection(isVideo = false)
        if (hasVideoPermission()) scanTrashedCollection(isVideo = true)
        results.sortedByDescending { it.trashedAtMillis }
    }

    /**
     * Checks whether a single non-Lockbox media URI still points to an existing, readable file.
     * Returns `true` on SecurityException / missing permission so items are never falsely pruned
     * when permission is revoked.
     */
    fun isMediaUriAccessible(
        uriString: String,
        isVideoHint: Boolean = false,
        includeTrashed: Boolean = false
    ): Boolean {
        if (uriString.isBlank()) return false
        val parsed = runCatching { Uri.parse(uriString) }.getOrNull() ?: return false
        return when (parsed.scheme?.lowercase()) {
            "file" -> {
                val path = parsed.path ?: return false
                val file = File(path)
                file.exists() && file.isFile && file.canRead() && file.length() > 0L
            }
            "content" -> {
                if (parsed.authority == "media") {
                    val path = parsed.path.orEmpty()
                    val isVideo = path.contains("/video/", ignoreCase = true) ||
                        (isVideoHint && !path.contains("/images/", ignoreCase = true))
                    if (isVideo && !hasVideoPermission()) return true
                    if (!isVideo && !hasImagePermission()) return true

                    val projection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.IS_TRASHED)
                    } else {
                        arrayOf(MediaStore.MediaColumns._ID)
                    }
                    val existsInMediaStore = try {
                        val cursor = if (includeTrashed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            val args = android.os.Bundle().apply {
                                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                            }
                            context.contentResolver.query(parsed, projection, args, null)
                        } else {
                            context.contentResolver.query(parsed, projection, null, null, null)
                        }
                        cursor?.use { c ->
                            if (!c.moveToFirst()) return@use false
                            if (!includeTrashed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                val trashedCol = c.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
                                if (trashedCol >= 0 && !c.isNull(trashedCol) && c.getInt(trashedCol) != 0) {
                                    return@use false
                                }
                            }
                            true
                        } ?: false
                    } catch (_: SecurityException) {
                        return true
                    } catch (_: Exception) {
                        false
                    }
                    if (!existsInMediaStore) return false
                }

                try {
                    context.contentResolver.openAssetFileDescriptor(parsed, "r")?.use { afd ->
                        afd.length != 0L
                    } ?: false
                } catch (_: FileNotFoundException) {
                    false
                } catch (_: SecurityException) {
                    true
                } catch (_: IllegalArgumentException) {
                    false
                } catch (_: Exception) {
                    false
                }
            }
            else -> true
        }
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
