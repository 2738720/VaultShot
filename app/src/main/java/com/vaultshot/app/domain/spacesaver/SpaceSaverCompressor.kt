package com.vaultshot.app.domain.spacesaver

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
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
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import coil.imageLoader
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.repository.ScreenshotRepository
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

object SpaceSaverCatalog {
    const val PHOTO_THRESHOLD_BYTES = 1_572_864L // 1.5 MiB
    const val VIDEO_THRESHOLD_BYTES = 26_214_400L // 25 MiB

    fun signatureFor(entity: ScreenshotEntity): String = "${entity.id}:${entity.fileSizeBytes}"

    fun buildCandidates(
        nonLockedItems: List<ScreenshotEntity>,
        optimizedSignatures: Set<String>
    ): List<SpaceSaverCandidate> {
        return nonLockedItems
            .asSequence()
            .filter { !it.isLocked && !it.isTrashed && it.fileSizeBytes > 0L }
            .filter { signatureFor(it) !in optimizedSignatures }
            .mapNotNull { entity -> toCandidateOrNull(entity) }
            .sortedByDescending { it.estimatedSavingsBytes }
            .toList()
    }

    private fun toCandidateOrNull(entity: ScreenshotEntity): SpaceSaverCandidate? {
        val ext = entity.displayName
            .substringAfterLast('.', "")
            .lowercase()
            .ifBlank {
                entity.contentUri.substringAfterLast('.', "").lowercase()
            }

        if (entity.isVideo) {
            if (entity.fileSizeBytes <= VIDEO_THRESHOLD_BYTES) return null
            val savingsRatio = 0.45
            val estSavings = (entity.fileSizeBytes * savingsRatio).toLong().coerceAtLeast(1L)
            val estCompressed = (entity.fileSizeBytes - estSavings).coerceAtLeast(1L)
            val formatLabel = ext.uppercase().ifBlank { "VIDEO" }
            return SpaceSaverCandidate(
                entity = entity,
                originalSizeBytes = entity.fileSizeBytes,
                estimatedCompressedBytes = estCompressed,
                estimatedSavingsBytes = estSavings,
                formatLabel = formatLabel
            )
        } else {
            if (entity.fileSizeBytes <= PHOTO_THRESHOLD_BYTES) return null
            if (ext in SKIP_IMAGE_EXTENSIONS) return null
            val savingsRatio = when (ext) {
                "png" -> 0.68
                "bmp", "tif", "tiff", "dng" -> 0.75
                else -> 0.45
            }
            val estSavings = (entity.fileSizeBytes * savingsRatio).toLong().coerceAtLeast(1L)
            val estCompressed = (entity.fileSizeBytes - estSavings).coerceAtLeast(1L)
            val formatLabel = ext.uppercase().ifBlank { "IMG" }
            return SpaceSaverCandidate(
                entity = entity,
                originalSizeBytes = entity.fileSizeBytes,
                estimatedCompressedBytes = estCompressed,
                estimatedSavingsBytes = estSavings,
                formatLabel = formatLabel
            )
        }
    }

    private val SKIP_IMAGE_EXTENSIONS = setOf("webp", "gif", "svg")
}

@OptIn(UnstableApi::class)
class SpaceSaverCompressor(
    private val context: Context,
    private val repository: ScreenshotRepository
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val tempRootDir: File = File(context.cacheDir, "space_saver_tmp").apply { mkdirs() }

    /**
     * On API 30+, builds a single batch MediaStore write consent request covering all
     * non-app-owned MediaStore URIs so replacement can occur in one tap without per-file prompts.
     */
    fun createBatchWriteConsentSender(candidates: List<SpaceSaverCandidate>): IntentSender? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val uris = candidates.mapNotNull { candidate ->
            val parsed = runCatching { Uri.parse(candidate.entity.contentUri) }.getOrNull()
            if (parsed != null && isMediaStoreUri(parsed)) parsed else null
        }.distinct()
        if (uris.isEmpty()) return null
        return runCatching {
            MediaStore.createWriteRequest(context.contentResolver, uris).intentSender
        }.getOrNull()
    }

    suspend fun compressCandidate(
        candidate: SpaceSaverCandidate,
        onVideoProgress: (Int) -> Unit
    ): SpaceSaverItemOutcome {
        val entity = candidate.entity
        val originalSize = resolveCurrentByteSize(entity).takeIf { it > 0L } ?: candidate.originalSizeBytes
        if (originalSize <= 0L) {
            return SpaceSaverItemOutcome.Failed(entity.id, "Original file is empty or missing")
        }

        return if (entity.isVideo) {
            compressAndReplaceVideo(entity, originalSize, onVideoProgress)
        } else {
            compressAndReplacePhoto(entity, originalSize)
        }
    }

    // =========================================================================
    // PHOTO COMPRESSION -> HIGH-QUALITY WEBP (~85%) WITH EXIF PRESERVATION
    // =========================================================================

    private suspend fun compressAndReplacePhoto(
        entity: ScreenshotEntity,
        originalSize: Long
    ): SpaceSaverItemOutcome = withContext(Dispatchers.IO) {
        val tempFile = File(tempRootDir, "photo_${entity.id}_${System.currentTimeMillis()}.webp")
        try {
            val sourceUri = Uri.parse(entity.effectiveMediaUri)
            val sourceExifSnapshot = readEssentialExif(sourceUri)
            val decoded = decodeOriginalResolutionBitmap(sourceUri)
                ?: return@withContext SpaceSaverItemOutcome.Failed(entity.id, "Unable to decode photo")

            val width = decoded.bitmap.width
            val height = decoded.bitmap.height
            try {
                FileOutputStream(tempFile, false).use { out ->
                    val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Bitmap.CompressFormat.WEBP_LOSSY
                    } else {
                        @Suppress("DEPRECATION")
                        Bitmap.CompressFormat.WEBP
                    }
                    val ok = decoded.bitmap.compress(format, WEBP_QUALITY, out)
                    if (!ok) {
                        return@withContext SpaceSaverItemOutcome.Failed(entity.id, "WebP compression failed")
                    }
                }
            } finally {
                if (!decoded.bitmap.isRecycled) decoded.bitmap.recycle()
            }

            if (sourceExifSnapshot != null) {
                writeEssentialExif(
                    targetFile = tempFile,
                    snapshot = sourceExifSnapshot,
                    overrideOrientationNormal = decoded.orientationAppliedToPixels
                )
            }

            if (!isValidImageFile(tempFile)) {
                return@withContext SpaceSaverItemOutcome.Failed(entity.id, "Compressed WebP failed verification")
            }

            val compressedSize = tempFile.length()
            if (compressedSize <= 0L || compressedSize >= originalSize) {
                return@withContext SpaceSaverItemOutcome.SkippedNotSmaller(
                    itemId = entity.id,
                    reason = "Already smaller than WebP output"
                )
            }

            replaceOriginalWithCompressedFile(
                entity = entity,
                originalSize = originalSize,
                compressedTempFile = tempFile,
                targetExtension = "webp",
                targetMimeType = "image/webp",
                isVideo = false,
                width = width,
                height = height,
                usedCodecLabel = "WebP 85%"
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (oom: OutOfMemoryError) {
            SpaceSaverItemOutcome.Failed(entity.id, "Image too large for device memory")
        } catch (e: Exception) {
            SpaceSaverItemOutcome.Failed(entity.id, e.localizedMessage ?: "Photo compression failed")
        } finally {
            runCatching { if (tempFile.exists()) tempFile.delete() }
        }
    }

    private data class DecodedBitmapResult(
        val bitmap: Bitmap,
        val orientationAppliedToPixels: Boolean
    )

    private fun decodeOriginalResolutionBitmap(uri: Uri): DecodedBitmapResult? {
        val rawDecoded = runCatching {
            openReadStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(
                    stream,
                    null,
                    BitmapFactory.Options().apply {
                        inSampleSize = 1
                        inMutable = false
                    }
                )
            }
        }.getOrNull()

        if (rawDecoded != null) {
            return DecodedBitmapResult(bitmap = rawDecoded, orientationAppliedToPixels = false)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoderBmp = runCatching {
                val source = if (uri.scheme == "file" && uri.path != null) {
                    ImageDecoder.createSource(File(uri.path!!))
                } else {
                    ImageDecoder.createSource(context.contentResolver, uri)
                }
                ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }.getOrNull()
            if (decoderBmp != null) {
                return DecodedBitmapResult(bitmap = decoderBmp, orientationAppliedToPixels = true)
            }
        }
        return null
    }

    private fun readEssentialExif(uri: Uri): Map<String, String>? {
        val exifUri = resolveOriginalUriForLocationExif(uri)
        return runCatching {
            val exif = if (exifUri.scheme == "file" && exifUri.path != null) {
                ExifInterface(exifUri.path!!)
            } else {
                openReadStream(exifUri)?.use { stream -> ExifInterface(stream) }
            } ?: return@runCatching null

            val map = LinkedHashMap<String, String>()
            ESSENTIAL_EXIF_TAGS.forEach { tag ->
                val value = exif.getAttribute(tag)
                if (!value.isNullOrBlank()) {
                    map[tag] = value
                }
            }
            map.takeIf { it.isNotEmpty() }
        }.getOrNull() ?: run {
            if (exifUri != uri) {
                runCatching {
                    openReadStream(uri)?.use { stream ->
                        val exif = ExifInterface(stream)
                        val map = LinkedHashMap<String, String>()
                        ESSENTIAL_EXIF_TAGS.forEach { tag ->
                            val value = exif.getAttribute(tag)
                            if (!value.isNullOrBlank()) {
                                map[tag] = value
                            }
                        }
                        map.takeIf { it.isNotEmpty() }
                    }
                }.getOrNull()
            } else {
                null
            }
        }
    }

    private fun resolveOriginalUriForLocationExif(uri: Uri): Uri {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isMediaStoreUri(uri)) {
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

    private fun isValidImageFile(file: File): Boolean {
        if (!file.exists() || file.length() <= 0L) return false
        return runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            opts.outWidth > 0 && opts.outHeight > 0
        }.getOrDefault(false)
    }

    // =========================================================================
    // VIDEO TRANSCODING -> H.265/HEVC (AUTO FALLBACK TO H.264) VIA MEDIA3
    // =========================================================================

    private data class VideoProbeInfo(
        val durationMs: Long,
        val width: Int,
        val height: Int,
        val sourceBitrateBps: Int,
        val hasAudio: Boolean
    )

    private suspend fun compressAndReplaceVideo(
        entity: ScreenshotEntity,
        originalSize: Long,
        onVideoProgress: (Int) -> Unit
    ): SpaceSaverItemOutcome {
        val sourceUri = Uri.parse(entity.effectiveMediaUri)
        val probe = withContext(Dispatchers.IO) {
            probeVideo(sourceUri, entity, originalSize)
        }

        val targetHevcBitrate = computeTargetBitrate(
            sourceBitrateBps = probe.sourceBitrateBps,
            width = probe.width,
            height = probe.height,
            isHevc = true
        )
        val targetAvcBitrate = computeTargetBitrate(
            sourceBitrateBps = probe.sourceBitrateBps,
            width = probe.width,
            height = probe.height,
            isHevc = false
        )

        val tempFile = File(tempRootDir, "video_${entity.id}_${System.currentTimeMillis()}.mp4")
        try {
            var usedCodecLabel = "H.265 / HEVC"
            val hevcSupported = hasEncoderForMime(MimeTypes.VIDEO_H265)
            val hevcResult = if (hevcSupported) {
                runTransformerTranscode(
                    sourceUri = sourceUri,
                    outputFile = tempFile,
                    videoMimeType = MimeTypes.VIDEO_H265,
                    targetBitrateBps = targetHevcBitrate,
                    hasAudio = probe.hasAudio,
                    onProgress = onVideoProgress
                )
            } else {
                Result.failure(IllegalStateException("HEVC encoder unavailable"))
            }

            val finalTranscodeResult = if (hevcResult.isSuccess) {
                hevcResult
            } else {
                // Automatic fallback to H.264 if HEVC is unsupported or fails on device codec
                runCatching { if (tempFile.exists()) tempFile.delete() }
                usedCodecLabel = "H.264"
                onVideoProgress(0)
                runTransformerTranscode(
                    sourceUri = sourceUri,
                    outputFile = tempFile,
                    videoMimeType = MimeTypes.VIDEO_H264,
                    targetBitrateBps = targetAvcBitrate,
                    hasAudio = probe.hasAudio,
                    onProgress = onVideoProgress
                )
            }

            if (finalTranscodeResult.isFailure) {
                val err = finalTranscodeResult.exceptionOrNull()
                if (err is CancellationException) throw err
                return SpaceSaverItemOutcome.Failed(
                    entity.id,
                    err?.localizedMessage ?: "Video compression failed"
                )
            }

            val verified = withContext(Dispatchers.IO) {
                isValidVideoFile(tempFile)
            }
            if (!verified) {
                return SpaceSaverItemOutcome.Failed(entity.id, "Compressed video failed verification")
            }

            val compressedSize = tempFile.length()
            if (compressedSize <= 0L || compressedSize >= originalSize) {
                return SpaceSaverItemOutcome.SkippedNotSmaller(
                    itemId = entity.id,
                    reason = "Already smaller than transcoded output"
                )
            }

            return replaceOriginalWithCompressedFile(
                entity = entity,
                originalSize = originalSize,
                compressedTempFile = tempFile,
                targetExtension = "mp4",
                targetMimeType = "video/mp4",
                isVideo = true,
                width = probe.width,
                height = probe.height,
                usedCodecLabel = usedCodecLabel
            )
        } finally {
            runCatching { if (tempFile.exists()) tempFile.delete() }
        }
    }

    private suspend fun runTransformerTranscode(
        sourceUri: Uri,
        outputFile: File,
        videoMimeType: String,
        targetBitrateBps: Int,
        hasAudio: Boolean,
        onProgress: (Int) -> Unit
    ): Result<Unit> = suspendCancellableCoroutine { continuation ->
        var activeTransformer: Transformer? = null
        var progressRunnable: Runnable? = null
        var completed = false

        fun stopPolling() {
            progressRunnable?.let { mainHandler.removeCallbacks(it) }
            progressRunnable = null
        }

        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                stopPolling()
                activeTransformer = null
                if (!completed && continuation.isActive) {
                    completed = true
                    onProgress(100)
                    continuation.resume(Result.success(Unit))
                }
            }

            override fun onError(
                composition: Composition,
                exportResult: ExportResult,
                exportException: ExportException
            ) {
                stopPolling()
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

        val editedMediaItem = EditedMediaItem.Builder(MediaItem.fromUri(sourceUri))
            .setRemoveAudio(!hasAudio)
            .build()

        continuation.invokeOnCancellation {
            stopPolling()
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
                val holder = ProgressHolder()
                val poller = object : Runnable {
                    override fun run() {
                        if (completed || !continuation.isActive || activeTransformer !== transformer) {
                            return
                        }
                        val state = runCatching { transformer.getProgress(holder) }
                            .getOrDefault(Transformer.PROGRESS_STATE_NOT_STARTED)
                        if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                            onProgress(holder.progress.coerceIn(0, 99))
                        }
                        mainHandler.postDelayed(this, 180L)
                    }
                }
                progressRunnable = poller
                mainHandler.postDelayed(poller, 180L)
            } catch (e: Exception) {
                stopPolling()
                activeTransformer = null
                if (!completed && continuation.isActive) {
                    completed = true
                    continuation.resume(Result.failure(e))
                }
            }
        }
    }

    private fun hasEncoderForMime(mimeType: String): Boolean {
        return runCatching {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            list.codecInfos.any { info ->
                info.isEncoder && info.supportedTypes.any { it.equals(mimeType, ignoreCase = true) }
            }
        }.getOrDefault(false)
    }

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
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                retriever.setDataSource(uri.path)
            } else {
                retriever.setDataSource(context, uri)
            }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
                ?.let { durationMs = it }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull()
                ?.takeIf { it > 0 }
                ?.let { width = it }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull()
                ?.takeIf { it > 0 }
                ?.let { height = it }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                ?.toIntOrNull()
                ?.takeIf { it > 0 }
                ?.let { bitrate = it }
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
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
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
            durationMs = durationMs,
            width = width,
            height = height,
            sourceBitrateBps = bitrate,
            hasAudio = hasAudio
        )
    }

    private fun computeTargetBitrate(
        sourceBitrateBps: Int,
        width: Int,
        height: Int,
        isHevc: Boolean
    ): Int {
        val shortSide = min(width, height)
        val (minBps, maxBps) = when {
            shortSide >= 2160 -> if (isHevc) 3_500_000 to 9_000_000 else 5_000_000 to 12_000_000
            shortSide >= 1080 -> if (isHevc) 1_600_000 to 4_800_000 else 2_400_000 to 6_500_000
            shortSide >= 720 -> if (isHevc) 950_000 to 2_600_000 else 1_400_000 to 3_600_000
            else -> if (isHevc) 650_000 to 1_600_000 else 900_000 to 2_200_000
        }
        val ratio = if (isHevc) 0.50 else 0.62
        val desired = (sourceBitrateBps * ratio).toInt().coerceIn(minBps, maxBps)
        val ceiling = (sourceBitrateBps * 0.80).toInt().coerceAtLeast(minBps)
        return min(desired, ceiling)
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

    // =========================================================================
    // SAFE IN-PLACE REPLACEMENT VIA MEDIASTORE / APP FILE & ROOM UPDATE
    // =========================================================================

    private suspend fun replaceOriginalWithCompressedFile(
        entity: ScreenshotEntity,
        originalSize: Long,
        compressedTempFile: File,
        targetExtension: String,
        targetMimeType: String,
        isVideo: Boolean,
        width: Int,
        height: Int,
        usedCodecLabel: String
    ): SpaceSaverItemOutcome = repository.withMediaStoreSyncLock {
        val compressedSize = compressedTempFile.length()
        if (compressedSize <= 0L || compressedSize >= originalSize) {
            return@withMediaStoreSyncLock SpaceSaverItemOutcome.SkippedNotSmaller(
                entity.id,
                "Compressed file is not smaller than original"
            )
        }

        val uri = Uri.parse(entity.contentUri)
        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            return@withMediaStoreSyncLock replaceLocalFileSafely(
                entity = entity,
                originalFile = File(uri.path!!),
                originalSize = originalSize,
                compressedTempFile = compressedTempFile,
                targetExtension = targetExtension,
                width = width,
                height = height,
                usedCodecLabel = usedCodecLabel
            )
        }

        val currentMime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
        val canOverwriteInPlace = if (isVideo) {
            currentMime.equals("video/mp4", ignoreCase = true) ||
                entity.displayName.endsWith(".mp4", ignoreCase = true)
        } else {
            currentMime.equals("image/webp", ignoreCase = true) ||
                entity.displayName.endsWith(".webp", ignoreCase = true)
        }

        if (canOverwriteInPlace) {
            try {
                val stream = runCatching {
                    context.contentResolver.openOutputStream(uri, "wt")
                }.getOrNull() ?: context.contentResolver.openOutputStream(uri, "w")
                    ?: return@withMediaStoreSyncLock SpaceSaverItemOutcome.Failed(
                        entity.id,
                        "Cannot open media file for writing"
                    )

                stream.use { output ->
                    FileInputStream(compressedTempFile).use { input ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }

                runCatching {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DATE_MODIFIED, System.currentTimeMillis() / 1000L)
                    }
                    context.contentResolver.update(uri, values, null, null)
                }

                val verifiedSize = queryUriSize(uri).takeIf { it > 0L } ?: compressedSize
                repository.commitCompressedMediaReplacement(
                    itemId = entity.id,
                    newContentUri = entity.contentUri,
                    newDisplayName = entity.displayName,
                    newFileSizeBytes = verifiedSize,
                    width = width,
                    height = height
                )
                clearCoilCaches()

                val saved = (originalSize - verifiedSize).coerceAtLeast(0L)
                return@withMediaStoreSyncLock SpaceSaverItemOutcome.Compressed(
                    itemId = entity.id,
                    originalSizeBytes = originalSize,
                    newSizeBytes = verifiedSize,
                    savedBytes = saved,
                    newContentUri = entity.contentUri,
                    newDisplayName = entity.displayName,
                    usedCodecLabel = usedCodecLabel
                )
            } catch (sec: SecurityException) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && sec is RecoverableSecurityException) {
                    return@withMediaStoreSyncLock SpaceSaverItemOutcome.NeedsConsent(
                        itemId = entity.id,
                        intentSender = sec.userAction.actionIntent.intentSender
                    )
                }
                return@withMediaStoreSyncLock SpaceSaverItemOutcome.Failed(
                    entity.id,
                    sec.localizedMessage ?: "Write permission denied"
                )
            }
        }

        // Format changed (e.g. PNG/JPG -> WebP, or MKV/MOV -> MP4):
        // Insert new MediaStore entry in the exact same album/folder, verify it, delete old entry,
        // and update the existing Room row in-place (preserving id, tags, notes, collections, etc.).
        val originalMeta = queryOriginalMediaStoreMetadata(uri)
        val cleanBase = entity.displayName
            .substringBeforeLast('.')
            .ifBlank { if (isVideo) "VaultShot_Video" else "VaultShot_Photo" }
        val targetDisplayName = "${cleanBase}.$targetExtension"

        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (isVideo) {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }
        } else {
            if (isVideo) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
        }

        val defaultRelativePath = if (isVideo) {
            "${Environment.DIRECTORY_MOVIES}/VaultShot"
        } else {
            "${Environment.DIRECTORY_PICTURES}/VaultShot"
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, targetDisplayName)
            put(MediaStore.MediaColumns.MIME_TYPE, targetMimeType)
            if (originalMeta.dateTakenMillis > 0L) {
                put(MediaStore.MediaColumns.DATE_TAKEN, originalMeta.dateTakenMillis)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    originalMeta.relativePath?.takeIf { it.isNotBlank() } ?: defaultRelativePath
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        val insertedUri = context.contentResolver.insert(collection, values)
            ?: return@withMediaStoreSyncLock SpaceSaverItemOutcome.Failed(
                entity.id,
                "Could not create compressed MediaStore item"
            )

        try {
            context.contentResolver.openOutputStream(insertedUri)?.use { output ->
                FileInputStream(compressedTempFile).use { input ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: throw IllegalStateException("Could not open compressed MediaStore stream")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val publish = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                context.contentResolver.update(insertedUri, publish, null, null)
            }

            val verifiedSize = queryUriSize(insertedUri).takeIf { it > 0L } ?: compressedSize
            if (verifiedSize <= 0L || verifiedSize >= originalSize) {
                runCatching { context.contentResolver.delete(insertedUri, null, null) }
                return@withMediaStoreSyncLock SpaceSaverItemOutcome.SkippedNotSmaller(
                    entity.id,
                    "Compressed MediaStore item was not smaller"
                )
            }

            // Delete old MediaStore item; if consent is needed or delete fails, roll back new item cleanly
            val deletedOld = try {
                val rows = context.contentResolver.delete(uri, null, null)
                rows > 0 || !mediaUriExists(uri)
            } catch (sec: SecurityException) {
                runCatching { context.contentResolver.delete(insertedUri, null, null) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && sec is RecoverableSecurityException) {
                    return@withMediaStoreSyncLock SpaceSaverItemOutcome.NeedsConsent(
                        itemId = entity.id,
                        intentSender = sec.userAction.actionIntent.intentSender
                    )
                }
                return@withMediaStoreSyncLock SpaceSaverItemOutcome.Failed(
                    entity.id,
                    "Permission required to replace original file"
                )
            }

            if (!deletedOld) {
                runCatching { context.contentResolver.delete(insertedUri, null, null) }
                return@withMediaStoreSyncLock SpaceSaverItemOutcome.Failed(
                    entity.id,
                    "Could not replace original MediaStore file"
                )
            }

            val finalDisplayName = resolveDisplayName(insertedUri) ?: targetDisplayName
            val finalUriStr = insertedUri.toString()
            repository.commitCompressedMediaReplacement(
                itemId = entity.id,
                newContentUri = finalUriStr,
                newDisplayName = finalDisplayName,
                newFileSizeBytes = verifiedSize,
                width = width,
                height = height
            )
            clearCoilCaches()

            val saved = (originalSize - verifiedSize).coerceAtLeast(0L)
            SpaceSaverItemOutcome.Compressed(
                itemId = entity.id,
                originalSizeBytes = originalSize,
                newSizeBytes = verifiedSize,
                savedBytes = saved,
                newContentUri = finalUriStr,
                newDisplayName = finalDisplayName,
                usedCodecLabel = usedCodecLabel
            )
        } catch (e: Exception) {
            runCatching { context.contentResolver.delete(insertedUri, null, null) }
            SpaceSaverItemOutcome.Failed(
                entity.id,
                e.localizedMessage ?: "Failed writing compressed MediaStore item"
            )
        }
    }

    private suspend fun replaceLocalFileSafely(
        entity: ScreenshotEntity,
        originalFile: File,
        originalSize: Long,
        compressedTempFile: File,
        targetExtension: String,
        width: Int,
        height: Int,
        usedCodecLabel: String
    ): SpaceSaverItemOutcome {
        val parentDir = originalFile.parentFile
            ?: return SpaceSaverItemOutcome.Failed(entity.id, "Invalid storage directory")
        val baseName = originalFile.nameWithoutExtension.ifBlank { "vaultshot_${entity.id}" }
        val targetFile = File(parentDir, "${baseName}.$targetExtension")
        val stagingFile = File(parentDir, ".staging_${System.currentTimeMillis()}_${targetFile.name}")

        return try {
            FileInputStream(compressedTempFile).use { input ->
                FileOutputStream(stagingFile, false).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            }
            if (!stagingFile.exists() || stagingFile.length() <= 0L || stagingFile.length() >= originalSize) {
                runCatching { stagingFile.delete() }
                return SpaceSaverItemOutcome.SkippedNotSmaller(entity.id, "Compressed file was not smaller")
            }

            if (targetFile.exists() && targetFile.absolutePath != originalFile.absolutePath) {
                val uniqueTarget = File(parentDir, "${baseName}_${System.currentTimeMillis()}.$targetExtension")
                if (!stagingFile.renameTo(uniqueTarget)) {
                    stagingFile.copyTo(uniqueTarget, overwrite = true)
                    stagingFile.delete()
                }
                val newSize = uniqueTarget.length()
                if (newSize > 0L && newSize < originalSize) {
                    if (originalFile.exists()) originalFile.delete()
                    val newUri = Uri.fromFile(uniqueTarget).toString()
                    repository.commitCompressedMediaReplacement(
                        itemId = entity.id,
                        newContentUri = newUri,
                        newDisplayName = uniqueTarget.name,
                        newFileSizeBytes = newSize,
                        width = width,
                        height = height
                    )
                    clearCoilCaches()
                    SpaceSaverItemOutcome.Compressed(
                        itemId = entity.id,
                        originalSizeBytes = originalSize,
                        newSizeBytes = newSize,
                        savedBytes = (originalSize - newSize).coerceAtLeast(0L),
                        newContentUri = newUri,
                        newDisplayName = uniqueTarget.name,
                        usedCodecLabel = usedCodecLabel
                    )
                } else {
                    runCatching { uniqueTarget.delete() }
                    SpaceSaverItemOutcome.Failed(entity.id, "Verification failed after file write")
                }
            } else {
                if (targetFile.exists() && !targetFile.delete()) {
                    stagingFile.copyTo(targetFile, overwrite = true)
                    stagingFile.delete()
                } else if (!stagingFile.renameTo(targetFile)) {
                    stagingFile.copyTo(targetFile, overwrite = true)
                    stagingFile.delete()
                }

                val newSize = targetFile.length()
                if (newSize <= 0L || newSize >= originalSize) {
                    return SpaceSaverItemOutcome.Failed(entity.id, "Replacement file invalid")
                }
                if (originalFile.absolutePath != targetFile.absolutePath && originalFile.exists()) {
                    originalFile.delete()
                }
                val newUri = Uri.fromFile(targetFile).toString()
                repository.commitCompressedMediaReplacement(
                    itemId = entity.id,
                    newContentUri = newUri,
                    newDisplayName = targetFile.name,
                    newFileSizeBytes = newSize,
                    width = width,
                    height = height
                )
                clearCoilCaches()
                SpaceSaverItemOutcome.Compressed(
                    itemId = entity.id,
                    originalSizeBytes = originalSize,
                    newSizeBytes = newSize,
                    savedBytes = (originalSize - newSize).coerceAtLeast(0L),
                    newContentUri = newUri,
                    newDisplayName = targetFile.name,
                    usedCodecLabel = usedCodecLabel
                )
            }
        } catch (e: Exception) {
            runCatching { if (stagingFile.exists()) stagingFile.delete() }
            SpaceSaverItemOutcome.Failed(entity.id, e.localizedMessage ?: "Failed replacing local file")
        }
    }

    private data class OriginalMediaStoreMeta(
        val relativePath: String?,
        val dateTakenMillis: Long
    )

    private fun queryOriginalMediaStoreMetadata(uri: Uri): OriginalMediaStoreMeta {
        val projection = mutableListOf(MediaStore.MediaColumns.DATE_TAKEN).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.RELATIVE_PATH)
            }
        }.toTypedArray()

        return runCatching {
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val dateIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN)
                    val dateTaken = if (dateIdx >= 0 && !cursor.isNull(dateIdx)) cursor.getLong(dateIdx) else 0L
                    val relIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                    } else {
                        -1
                    }
                    val relPath = if (relIdx >= 0 && !cursor.isNull(relIdx)) cursor.getString(relIdx) else null
                    OriginalMediaStoreMeta(relativePath = relPath, dateTakenMillis = dateTaken)
                } else {
                    OriginalMediaStoreMeta(null, 0L)
                }
            } ?: OriginalMediaStoreMeta(null, 0L)
        }.getOrDefault(OriginalMediaStoreMeta(null, 0L))
    }

    private fun resolveCurrentByteSize(entity: ScreenshotEntity): Long {
        val uri = Uri.parse(entity.effectiveMediaUri)
        if (uri.scheme == "file" && uri.path != null) {
            return runCatching { File(uri.path!!).length() }.getOrDefault(entity.fileSizeBytes)
        }
        return queryUriSize(uri).takeIf { it > 0L } ?: entity.fileSizeBytes
    }

    private fun queryUriSize(uri: Uri): Long {
        val fromQuery = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else 0L
            } ?: 0L
        }.getOrDefault(0L)
        if (fromQuery > 0L) return fromQuery

        return runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length.coerceAtLeast(0L) } ?: 0L
        }.getOrDefault(0L)
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    private fun mediaUriExists(uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)
                ?.use { it.moveToFirst() } ?: false
        }.getOrDefault(false)
    }

    private fun openReadStream(uri: Uri) =
        if (uri.scheme == "file" && uri.path != null) {
            File(uri.path!!).inputStream()
        } else {
            context.contentResolver.openInputStream(uri)
        }

    private fun isMediaStoreUri(uri: Uri): Boolean =
        uri.scheme.equals("content", ignoreCase = true) && uri.authority == MediaStore.AUTHORITY

    private fun clearCoilCaches() {
        runCatching { context.imageLoader.memoryCache?.clear() }
    }

    fun cleanupTempCache() {
        runCatching {
            tempRootDir.listFiles()?.forEach { file ->
                if (file.isFile) file.delete()
            }
        }
    }

    companion object {
        private const val WEBP_QUALITY = 85

        private val ESSENTIAL_EXIF_TAGS = listOf(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_SUBSEC_TIME,
            ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
            ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
            ExifInterface.TAG_OFFSET_TIME,
            ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
            ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE,
            ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP,
            ExifInterface.TAG_GPS_DATESTAMP,
            ExifInterface.TAG_GPS_PROCESSING_METHOD,
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL
        )
    }
}
