package com.vaultshot.app.domain.backup

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.preferences.CloudBackupQuality
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Result of preparing a media item for cloud upload.
 * Always invoke [cleanup] in a `finally` block immediately after the upload completes.
 */
data class PreparedBackupUpload(
    val file: File,
    val mimeType: String,
    val remoteFileName: String,
    val compressed: Boolean,
    val cleanup: () -> Unit
)

/**
 * Prepares media files for cloud backup according to the selected [CloudBackupQuality].
 *
 * - [CloudBackupQuality.ORIGINAL]: uploads the untouched original file (only copying `content://`
 *   streams to a temporary cache file and deleting it in [PreparedBackupUpload.cleanup]).
 * - [CloudBackupQuality.STORAGE_SAVER]: compresses a temporary copy in cache without ever altering
 *   the original file on disk, then deletes the temp copy immediately after upload.
 *   - Photos: downscales only if > 16 MP (or > 4000px long edge) and re-encodes at 82% quality
 *     JPEG/WebP while preserving EXIF metadata (date taken, orientation, GPS). Falls back to
 *     original if the compressed copy is not smaller.
 *   - Videos: transcodes via Media3 Transformer to H.265/HEVC (with H.264 fallback) + AAC audio,
 *     capping resolution at 1080p for 4K/high-res videos. Falls back to original if transcoding
 *     fails or isn't smaller.
 */
@OptIn(UnstableApi::class)
class BackupMediaCompressor(
    private val context: Context
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val tempRootDir: File
        get() = File(context.cacheDir, TEMP_DIR_NAME).apply { mkdirs() }

    suspend fun prepareForUpload(
        entity: ScreenshotEntity,
        quality: CloudBackupQuality
    ): PreparedBackupUpload {
        val rawUri = entity.effectiveMediaUri
        val sourceUri = Uri.parse(rawUri)
        val originalMime = resolveOriginalMimeType(sourceUri, entity)
        val originalFileName = resolveSafeRemoteFileName(entity, originalMime)

        if (quality == CloudBackupQuality.ORIGINAL) {
            return prepareOriginalUpload(
                sourceUri = sourceUri,
                remoteFileName = originalFileName,
                mimeType = originalMime
            )
        }

        // Prepare a concrete original fallback/reference so Storage Saver never mutates source media.
        val originalRef = prepareOriginalUpload(
            sourceUri = sourceUri,
            remoteFileName = originalFileName,
            mimeType = originalMime
        )
        val originalSizeBytes = originalRef.file.length().takeIf { it > 0L } ?: entity.fileSizeBytes

        if (entity.isVideo) {
            val transcoded = runCatching {
                compressVideoCopy(
                    sourceUri = sourceUri,
                    entity = entity,
                    originalSizeBytes = originalSizeBytes
                )
            }.getOrElse { err ->
                if (err is CancellationException) {
                    originalRef.cleanup()
                    throw err
                }
                null
            }

            if (transcoded != null &&
                transcoded.exists() &&
                transcoded.length() in 1 until originalSizeBytes
            ) {
                originalRef.cleanup()
                val baseName = originalFileName.substringBeforeLast('.')
                    .ifBlank { "VaultShot_${entity.id}" }
                return PreparedBackupUpload(
                    file = transcoded,
                    mimeType = "video/mp4",
                    remoteFileName = "$baseName.mp4",
                    compressed = true,
                    cleanup = { runCatching { if (transcoded.exists()) transcoded.delete() } }
                )
            } else {
                transcoded?.let { runCatching { if (it.exists()) it.delete() } }
                return originalRef
            }
        } else {
            val ext = originalFileName.substringAfterLast('.', "").lowercase(Locale.US)
            if (ext in SKIP_COMPRESS_IMAGE_EXTENSIONS) {
                return originalRef
            }

            val compressedPhoto = runCatching {
                compressPhotoFile(
                    sourceFile = originalRef.file,
                    sourceUri = sourceUri,
                    entityId = entity.id,
                    originalExt = ext,
                    originalSizeBytes = originalSizeBytes
                )
            }.getOrElse { err ->
                if (err is CancellationException) {
                    originalRef.cleanup()
                    throw err
                }
                null
            }

            if (compressedPhoto != null &&
                compressedPhoto.file.exists() &&
                compressedPhoto.file.length() in 1 until originalSizeBytes
            ) {
                originalRef.cleanup()
                val baseName = originalFileName.substringBeforeLast('.')
                    .ifBlank { "VaultShot_${entity.id}" }
                return PreparedBackupUpload(
                    file = compressedPhoto.file,
                    mimeType = compressedPhoto.mimeType,
                    remoteFileName = "$baseName.${compressedPhoto.extension}",
                    compressed = true,
                    cleanup = {
                        runCatching {
                            if (compressedPhoto.file.exists()) compressedPhoto.file.delete()
                        }
                    }
                )
            } else {
                compressedPhoto?.file?.let { runCatching { if (it.exists()) it.delete() } }
                return originalRef
            }
        }
    }

    /**
     * Returns candidate remote paths to check with [CloudBackupProvider.exists] prior to upload,
     * covering both the original filename and potential Storage Saver re-encoded filenames.
     */
    fun candidateRemoteFileNames(
        entity: ScreenshotEntity,
        quality: CloudBackupQuality
    ): List<String> {
        val rawUri = Uri.parse(entity.effectiveMediaUri)
        val mime = resolveOriginalMimeType(rawUri, entity)
        val origName = resolveSafeRemoteFileName(entity, mime)
        if (quality == CloudBackupQuality.ORIGINAL) {
            return listOf(origName)
        }
        val base = origName.substringBeforeLast('.').ifBlank { "VaultShot_${entity.id}" }
        return if (entity.isVideo) {
            listOf("$base.mp4", origName).distinct()
        } else {
            listOf("$base.jpg", "$base.webp", origName).distinct()
        }
    }

    fun cleanupStaleTempFiles() {
        runCatching {
            tempRootDir.listFiles()?.forEach { child ->
                child.delete()
            }
        }
    }

    private suspend fun prepareOriginalUpload(
        sourceUri: Uri,
        remoteFileName: String,
        mimeType: String
    ): PreparedBackupUpload = withContext(Dispatchers.IO) {
        if (sourceUri.scheme.equals("file", ignoreCase = true) && !sourceUri.path.isNullOrBlank()) {
            val localFile = File(sourceUri.path!!)
            if (localFile.exists() && localFile.isFile && localFile.canRead()) {
                return@withContext PreparedBackupUpload(
                    file = localFile,
                    mimeType = mimeType,
                    remoteFileName = remoteFileName,
                    compressed = false,
                    cleanup = {} // Never delete original file on disk
                )
            }
        }

        val ext = remoteFileName.substringAfterLast('.', "bin").ifBlank { "bin" }
        val tempFile = File(tempRootDir, "orig_${System.nanoTime()}.$ext")
        val readableUri = resolveOriginalUriForLocationExif(sourceUri)
        val copied = copyUriToFile(readableUri, tempFile) ||
            (readableUri != sourceUri && copyUriToFile(sourceUri, tempFile))

        if (!copied || !tempFile.exists() || tempFile.length() <= 0L) {
            runCatching { if (tempFile.exists()) tempFile.delete() }
            throw IOException("Unable to read media file for backup")
        }

        PreparedBackupUpload(
            file = tempFile,
            mimeType = mimeType,
            remoteFileName = remoteFileName,
            compressed = false,
            cleanup = { runCatching { if (tempFile.exists()) tempFile.delete() } }
        )
    }

    private data class CompressedPhotoOutput(
        val file: File,
        val mimeType: String,
        val extension: String
    )

    private suspend fun compressPhotoFile(
        sourceFile: File,
        sourceUri: Uri,
        entityId: Long,
        originalExt: String,
        originalSizeBytes: Long
    ): CompressedPhotoOutput? = withContext(Dispatchers.IO) {
        val exifSnapshot = readEssentialExifFromFile(sourceFile)
            ?: readEssentialExifFromUri(sourceUri)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(sourceFile.absolutePath, bounds)
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight

        val decoded = if (srcW > 0 && srcH > 0) {
            val (targetW, targetH) = computePhotoTargetDimensions(srcW, srcH)
            val sampleSize = calculateInSampleSize(srcW, srcH, targetW, targetH)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inMutable = false
            }
            val sampled = BitmapFactory.decodeFile(sourceFile.absolutePath, opts)
            if (sampled != null) {
                if (sampled.width > targetW || sampled.height > targetH) {
                    val (fitW, fitH) = fitWithinBounds(sampled.width, sampled.height, targetW, targetH)
                    if (fitW < sampled.width || fitH < sampled.height) {
                        val scaled = Bitmap.createScaledBitmap(sampled, fitW, fitH, true)
                        if (scaled !== sampled && !sampled.isRecycled) sampled.recycle()
                        DecodedPhoto(scaled, orientationAppliedToPixels = false)
                    } else {
                        DecodedPhoto(sampled, orientationAppliedToPixels = false)
                    }
                } else {
                    DecodedPhoto(sampled, orientationAppliedToPixels = false)
                }
            } else {
                decodeWithImageDecoderFallback(sourceFile)
            }
        } else {
            decodeWithImageDecoderFallback(sourceFile)
        } ?: return@withContext null

        val useWebP = decoded.bitmap.hasAlpha() || originalExt == "webp"
        val outExt = if (useWebP) "webp" else "jpg"
        val outMime = if (useWebP) "image/webp" else "image/jpeg"
        val compressFormat = when {
            !useWebP -> Bitmap.CompressFormat.JPEG
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> Bitmap.CompressFormat.WEBP_LOSSY
            else -> @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
        }

        val tempOut = File(tempRootDir, "photo_saver_${entityId}_${System.nanoTime()}.$outExt")
        try {
            FileOutputStream(tempOut, false).use { out ->
                val ok = decoded.bitmap.compress(compressFormat, PHOTO_QUALITY_PERCENT, out)
                if (!ok) {
                    runCatching { if (tempOut.exists()) tempOut.delete() }
                    return@withContext null
                }
            }
        } finally {
            if (!decoded.bitmap.isRecycled) decoded.bitmap.recycle()
        }

        if (exifSnapshot != null) {
            writeEssentialExif(
                targetFile = tempOut,
                snapshot = exifSnapshot,
                overrideOrientationNormal = decoded.orientationAppliedToPixels
            )
        }

        val verifyBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(tempOut.absolutePath, verifyBounds)
        if (verifyBounds.outWidth <= 0 || verifyBounds.outHeight <= 0 ||
            tempOut.length() <= 0L || tempOut.length() >= originalSizeBytes
        ) {
            runCatching { if (tempOut.exists()) tempOut.delete() }
            return@withContext null
        }

        CompressedPhotoOutput(
            file = tempOut,
            mimeType = outMime,
            extension = outExt
        )
    }

    private data class DecodedPhoto(
        val bitmap: Bitmap,
        val orientationAppliedToPixels: Boolean
    )

    private fun decodeWithImageDecoderFallback(file: File): DecodedPhoto? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val bmp = runCatching {
            val source = ImageDecoder.createSource(file)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                if (w > 0 && h > 0) {
                    val (targetW, targetH) = computePhotoTargetDimensions(w, h)
                    if (targetW < w || targetH < h) {
                        decoder.setTargetSize(targetW, targetH)
                    }
                }
            }
        }.getOrNull() ?: return null
        return DecodedPhoto(bmp, orientationAppliedToPixels = true)
    }

    private suspend fun compressVideoCopy(
        sourceUri: Uri,
        entity: ScreenshotEntity,
        originalSizeBytes: Long
    ): File? {
        val probe = withContext(Dispatchers.IO) { probeVideo(sourceUri, entity, originalSizeBytes) }
        val shortSide = min(probe.width, probe.height)
        val capTo1080p = shortSide > MAX_VIDEO_SHORT_SIDE_PX
        val effectiveShortSide = if (capTo1080p) MAX_VIDEO_SHORT_SIDE_PX else shortSide

        val hevcTargetBitrate = computeTargetVideoBitrate(
            sourceBitrateBps = probe.sourceBitrateBps,
            shortSidePx = effectiveShortSide,
            isHevc = true
        )
        val avcTargetBitrate = computeTargetVideoBitrate(
            sourceBitrateBps = probe.sourceBitrateBps,
            shortSidePx = effectiveShortSide,
            isHevc = false
        )

        val tempVideo = File(tempRootDir, "video_saver_${entity.id}_${System.nanoTime()}.mp4")
        val hevcSupported = hasEncoderForMime(MimeTypes.VIDEO_H265)
        val hevcOk = if (hevcSupported) {
            runTransformerTranscode(
                sourceUri = sourceUri,
                outputFile = tempVideo,
                videoMimeType = MimeTypes.VIDEO_H265,
                targetBitrateBps = hevcTargetBitrate,
                hasAudio = probe.hasAudio,
                capTo1080p = capTo1080p
            ).isSuccess
        } else {
            false
        }

        val finalOk = if (hevcOk) {
            true
        } else {
            runCatching { if (tempVideo.exists()) tempVideo.delete() }
            runTransformerTranscode(
                sourceUri = sourceUri,
                outputFile = tempVideo,
                videoMimeType = MimeTypes.VIDEO_H264,
                targetBitrateBps = avcTargetBitrate,
                hasAudio = probe.hasAudio,
                capTo1080p = capTo1080p
            ).isSuccess
        }

        if (!finalOk) {
            runCatching { if (tempVideo.exists()) tempVideo.delete() }
            return null
        }

        val valid = withContext(Dispatchers.IO) { isValidVideoFile(tempVideo) }
        if (!valid || tempVideo.length() <= 0L || tempVideo.length() >= originalSizeBytes) {
            runCatching { if (tempVideo.exists()) tempVideo.delete() }
            return null
        }
        return tempVideo
    }

    private suspend fun runTransformerTranscode(
        sourceUri: Uri,
        outputFile: File,
        videoMimeType: String,
        targetBitrateBps: Int,
        hasAudio: Boolean,
        capTo1080p: Boolean
    ): Result<Unit> = suspendCancellableCoroutine { continuation ->
        var activeTransformer: Transformer? = null
        var completed = false

        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                activeTransformer = null
                if (!completed && continuation.isActive) {
                    completed = true
                    continuation.resume(Result.success(Unit))
                }
            }

            override fun onError(
                composition: Composition,
                exportResult: ExportResult,
                exportException: ExportException
            ) {
                activeTransformer = null
                if (!completed && continuation.isActive) {
                    completed = true
                    continuation.resume(Result.failure(exportException))
                }
            }
        }

        val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setEnableFallback(true)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder()
                    .setBitrate(targetBitrateBps)
                    .build()
            )
            .build()

        val transformerBuilder = Transformer.Builder(context)
            .setVideoMimeType(videoMimeType)
            .setEncoderFactory(encoderFactory)
            .addListener(listener)

        if (hasAudio) {
            transformerBuilder.setAudioMimeType(MimeTypes.AUDIO_AAC)
        }

        val transformer = transformerBuilder.build()
        activeTransformer = transformer

        val itemBuilder = EditedMediaItem.Builder(MediaItem.fromUri(sourceUri))
            .setRemoveAudio(!hasAudio)
        if (capTo1080p) {
            itemBuilder.setEffects(
                Effects(
                    emptyList(),
                    listOf(Presentation.createForShortSide(MAX_VIDEO_SHORT_SIDE_PX))
                )
            )
        }
        val editedMediaItem = itemBuilder.build()

        continuation.invokeOnCancellation {
            mainHandler.post {
                runCatching { activeTransformer?.cancel() }
                activeTransformer = null
                runCatching { if (outputFile.exists()) outputFile.delete() }
            }
        }

        mainHandler.post {
            if (!continuation.isActive) return@post
            try {
                if (outputFile.exists()) outputFile.delete()
                transformer.start(editedMediaItem, outputFile.absolutePath)
            } catch (e: Exception) {
                activeTransformer = null
                if (!completed && continuation.isActive) {
                    completed = true
                    continuation.resume(Result.failure(e))
                }
            }
        }
    }

    private data class VideoProbeInfo(
        val width: Int,
        val height: Int,
        val durationMs: Long,
        val sourceBitrateBps: Int,
        val hasAudio: Boolean
    )

    private fun probeVideo(
        uri: Uri,
        entity: ScreenshotEntity,
        originalSize: Long
    ): VideoProbeInfo {
        val retriever = MediaMetadataRetriever()
        var durationMs = (entity.durationMillis ?: 0L).coerceAtLeast(1_000L)
        var width = entity.width.takeIf { it > 0 } ?: 1080
        var height = entity.height.takeIf { it > 0 } ?: 1920
        var bitrate = 0
        try {
            if (uri.scheme.equals("file", ignoreCase = true) && !uri.path.isNullOrBlank()) {
                retriever.setDataSource(uri.path)
            } else {
                retriever.setDataSource(context, uri)
            }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.takeIf { it > 0L }?.let { durationMs = it }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull()?.takeIf { it > 0 }?.let { width = it }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull()?.takeIf { it > 0 }?.let { height = it }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                ?.toIntOrNull()?.takeIf { it > 0 }?.let { bitrate = it }
        } catch (_: Exception) {
        } finally {
            runCatching { retriever.release() }
        }

        if (bitrate <= 0) {
            bitrate = ((originalSize * 8_000L) / durationMs.coerceAtLeast(1_000L))
                .toInt()
                .coerceAtLeast(1_500_000)
        }

        var hasAudio = false
        val extractor = MediaExtractor()
        try {
            if (uri.scheme.equals("file", ignoreCase = true) && !uri.path.isNullOrBlank()) {
                extractor.setDataSource(uri.path!!)
            } else {
                extractor.setDataSource(context, uri, null)
            }
            for (i in 0 until extractor.trackCount) {
                val format: MediaFormat = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/", ignoreCase = true)) {
                    hasAudio = true
                    break
                }
            }
        } catch (_: Exception) {
            hasAudio = true
        } finally {
            runCatching { extractor.release() }
        }

        return VideoProbeInfo(
            width = width,
            height = height,
            durationMs = durationMs,
            sourceBitrateBps = bitrate,
            hasAudio = hasAudio
        )
    }

    private fun computeTargetVideoBitrate(
        sourceBitrateBps: Int,
        shortSidePx: Int,
        isHevc: Boolean
    ): Int {
        val (minBps, maxBps) = when {
            shortSidePx >= 1080 -> if (isHevc) 1_600_000 to 4_800_000 else 2_400_000 to 6_500_000
            shortSidePx >= 720 -> if (isHevc) 950_000 to 2_600_000 else 1_400_000 to 3_600_000
            else -> if (isHevc) 650_000 to 1_600_000 else 900_000 to 2_200_000
        }
        val desired = (sourceBitrateBps * if (isHevc) 0.50 else 0.62).toInt().coerceIn(minBps, maxBps)
        val ceiling = (sourceBitrateBps * 0.80).toInt().coerceAtLeast(minBps)
        return min(desired, ceiling)
    }

    private fun hasEncoderForMime(mimeType: String): Boolean {
        return runCatching {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            list.codecInfos.any { info ->
                info.isEncoder && info.supportedTypes.any { it.equals(mimeType, ignoreCase = true) }
            }
        }.getOrDefault(false)
    }

    private fun isValidVideoFile(file: File): Boolean {
        if (!file.exists() || file.length() <= 0L) return false
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            hasVideo.equals("yes", ignoreCase = true) && duration > 0L
        } catch (_: Exception) {
            false
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun readEssentialExifFromFile(file: File): Map<String, String>? {
        return runCatching {
            val exif = ExifInterface(file.absolutePath)
            extractExifAttributes(exif)
        }.getOrNull()
    }

    private fun readEssentialExifFromUri(uri: Uri): Map<String, String>? {
        val originalUri = resolveOriginalUriForLocationExif(uri)
        return runCatching {
            openStream(originalUri)?.use { ExifInterface(it) }?.let(::extractExifAttributes)
        }.getOrNull() ?: run {
            if (originalUri != uri) {
                runCatching {
                    openStream(uri)?.use { ExifInterface(it) }?.let(::extractExifAttributes)
                }.getOrNull()
            } else {
                null
            }
        }
    }

    private fun extractExifAttributes(exif: ExifInterface): Map<String, String>? {
        val map = LinkedHashMap<String, String>()
        ESSENTIAL_EXIF_TAGS.forEach { tag ->
            val value = exif.getAttribute(tag)
            if (!value.isNullOrBlank()) {
                map[tag] = value
            }
        }
        return map.takeIf { it.isNotEmpty() }
    }

    private fun writeEssentialExif(
        targetFile: File,
        snapshot: Map<String, String>,
        overrideOrientationNormal: Boolean
    ) {
        runCatching {
            val destExif = ExifInterface(targetFile.absolutePath)
            snapshot.forEach { (tag, value) ->
                if (tag == ExifInterface.TAG_ORIENTATION && overrideOrientationNormal) {
                    destExif.setAttribute(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL.toString()
                    )
                } else {
                    destExif.setAttribute(tag, value)
                }
            }
            if (overrideOrientationNormal && ExifInterface.TAG_ORIENTATION !in snapshot) {
                destExif.setAttribute(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL.toString()
                )
            }
            destExif.saveAttributes()
        }
    }

    private fun resolveOriginalUriForLocationExif(uri: Uri): Uri {
        val isMediaStore = uri.scheme.equals("content", ignoreCase = true) &&
            uri.authority == MediaStore.AUTHORITY
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isMediaStore) {
            val hasMediaLocation = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_MEDIA_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            if (hasMediaLocation) {
                return runCatching { MediaStore.setRequireOriginal(uri) }.getOrDefault(uri)
            }
        }
        return uri
    }

    private fun copyUriToFile(uri: Uri, dest: File): Boolean {
        return runCatching {
            openStream(uri)?.use { input ->
                FileOutputStream(dest, false).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } != null && dest.exists() && dest.length() > 0L
        }.getOrDefault(false)
    }

    private fun openStream(uri: Uri): InputStream? {
        return if (uri.scheme.equals("file", ignoreCase = true) && !uri.path.isNullOrBlank()) {
            File(uri.path!!).inputStream()
        } else {
            context.contentResolver.openInputStream(uri)
        }
    }

    private fun resolveOriginalMimeType(uri: Uri, entity: ScreenshotEntity): String {
        val fromResolver = if (uri.scheme.equals("content", ignoreCase = true)) {
            runCatching { context.contentResolver.getType(uri) }.getOrNull()
        } else {
            null
        }
        if (!fromResolver.isNullOrBlank() && !fromResolver.endsWith("/*")) {
            return fromResolver
        }
        val ext = entity.displayName.substringAfterLast('.', "").lowercase(Locale.US)
            .ifBlank { uri.lastPathSegment?.substringAfterLast('.', "").orEmpty().lowercase(Locale.US) }
        val fromExt = if (ext.isNotBlank()) {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        } else {
            null
        }
        if (!fromExt.isNullOrBlank()) return fromExt
        return if (entity.isVideo) "video/mp4" else "image/jpeg"
    }

    private fun resolveSafeRemoteFileName(entity: ScreenshotEntity, mimeType: String): String {
        val raw = entity.displayName.trim()
            .substringAfterLast('/')
            .substringAfterLast('\\')
        val sanitized = raw.replace(Regex("[^A-Za-z0-9._-]"), "_")
        if (sanitized.isNotBlank() && sanitized.contains('.')) {
            return sanitized
        }
        val fallbackExt = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
            ?.takeIf { it.isNotBlank() }
            ?: if (entity.isVideo) "mp4" else "jpg"
        val base = sanitized.ifBlank { "VaultShot_${entity.id}" }
        return "$base.$fallbackExt"
    }

    companion object {
        const val TEMP_DIR_NAME = "cloud_backup_tmp"
        const val MAX_PHOTO_PIXELS = 16_000_000L
        const val MAX_PHOTO_EDGE_PX = 4000
        const val PHOTO_QUALITY_PERCENT = 82
        const val MAX_VIDEO_SHORT_SIDE_PX = 1080

        private val SKIP_COMPRESS_IMAGE_EXTENSIONS = setOf("gif", "svg")

        private val ESSENTIAL_EXIF_TAGS = listOf(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_OFFSET_TIME,
            ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
            ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
            ExifInterface.TAG_SUBSEC_TIME,
            ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
            ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_LENS_MAKE,
            ExifInterface.TAG_LENS_MODEL,
            ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_ISO_SPEED_RATINGS,
            ExifInterface.TAG_WHITE_BALANCE,
            ExifInterface.TAG_FLASH,
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE,
            ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP,
            ExifInterface.TAG_GPS_DATESTAMP
        )

        /**
         * Downscales only if the photo exceeds 16 MP OR 4000px on the long edge,
         * capping both constraints cleanly while preserving aspect ratio.
         */
        fun computePhotoTargetDimensions(width: Int, height: Int): Pair<Int, Int> {
            if (width <= 0 || height <= 0) return width to height
            val pixels = width.toLong() * height.toLong()
            val maxEdge = max(width, height)
            if (pixels <= MAX_PHOTO_PIXELS && maxEdge <= MAX_PHOTO_EDGE_PX) {
                return width to height
            }
            val edgeScale = if (maxEdge > MAX_PHOTO_EDGE_PX) {
                MAX_PHOTO_EDGE_PX.toDouble() / maxEdge.toDouble()
            } else {
                1.0
            }
            val mpScale = if (pixels > MAX_PHOTO_PIXELS) {
                sqrt(MAX_PHOTO_PIXELS.toDouble() / pixels.toDouble())
            } else {
                1.0
            }
            val scale = min(edgeScale, mpScale)
            val targetW = floor(width * scale).toInt().coerceAtLeast(1)
            val targetH = floor(height * scale).toInt().coerceAtLeast(1)
            return targetW to targetH
        }

        private fun fitWithinBounds(
            width: Int,
            height: Int,
            maxW: Int,
            maxH: Int
        ): Pair<Int, Int> {
            if (width <= maxW && height <= maxH) return width to height
            val scale = min(maxW.toDouble() / width.toDouble(), maxH.toDouble() / height.toDouble())
            return floor(width * scale).toInt().coerceAtLeast(1) to
                floor(height * scale).toInt().coerceAtLeast(1)
        }

        private fun calculateInSampleSize(
            srcWidth: Int,
            srcHeight: Int,
            reqWidth: Int,
            reqHeight: Int
        ): Int {
            var inSampleSize = 1
            if (srcHeight > reqHeight || srcWidth > reqWidth) {
                val halfHeight = srcHeight / 2
                val halfWidth = srcWidth / 2
                while ((halfHeight / inSampleSize) >= reqHeight &&
                    (halfWidth / inSampleSize) >= reqWidth
                ) {
                    inSampleSize *= 2
                }
            }
            return inSampleSize.coerceAtLeast(1)
        }
    }
}
