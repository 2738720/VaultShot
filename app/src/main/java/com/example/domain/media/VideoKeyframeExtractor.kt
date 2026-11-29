package com.example.domain.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class VideoKeyframeResult(
    val bitmap: Bitmap,
    val thumbnailUri: String,
    val width: Int,
    val height: Int,
    val durationMillis: Long
)

class VideoKeyframeExtractor(private val context: Context) {

    private fun thumbsDirectory(): File = File(context.filesDir, "video_thumbs").apply { mkdirs() }

    suspend fun extractKeyframe(
        contentUri: String,
        knownDurationMillis: Long?
    ): VideoKeyframeResult? = withContext(Dispatchers.IO) {
        val uri = Uri.parse(contentUri)
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)

            val durationMs = knownDurationMillis?.takeIf { it > 0L }
                ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
                    ?.coerceAtLeast(0L)
                ?: 0L

            val targetTimeUs = when {
                durationMs in 1L..1500L -> (durationMs / 2L) * 1000L
                durationMs > 1500L -> 1_000_000L
                else -> 1_000_000L
            }

            val rawFrame = extractScaledFrame(retriever, targetTimeUs)
                ?: extractScaledFrame(retriever, 0L)
                ?: return@withContext null

            val frame = downscaleIfNeeded(rawFrame, MAX_FRAME_DIMENSION)
            if (frame !== rawFrame) {
                rawFrame.recycle()
            }

            val thumbFile = File(thumbsDirectory(), "thumb_${contentUri.hashCode().toUInt().toString(16)}.jpg")
            FileOutputStream(thumbFile).use { out ->
                frame.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }

            VideoKeyframeResult(
                bitmap = frame,
                thumbnailUri = Uri.fromFile(thumbFile).toString(),
                width = frame.width.takeIf { it > 0 } ?: 1280,
                height = frame.height.takeIf { it > 0 } ?: 720,
                durationMillis = durationMs
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to extract keyframe for $contentUri: ${e.message}")
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun deleteCachedThumbnail(thumbnailUri: String?) {
        if (thumbnailUri.isNullOrBlank()) return
        runCatching {
            val uri = Uri.parse(thumbnailUri)
            if (uri.scheme == "file" && uri.path != null) {
                val file = File(uri.path!!)
                if (file.exists() && file.parentFile?.name == "video_thumbs") {
                    file.delete()
                }
            }
        }
    }

    private fun extractScaledFrame(
        retriever: MediaMetadataRetriever,
        timeUs: Long
    ): Bitmap? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                MAX_FRAME_DIMENSION,
                MAX_FRAME_DIMENSION
            )
        } else {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }
    }

    private fun downscaleIfNeeded(source: Bitmap, maxDim: Int): Bitmap {
        val longest = maxOf(source.width, source.height)
        if (longest <= maxDim || longest <= 0) return source
        val scale = maxDim.toFloat() / longest.toFloat()
        val targetW = (source.width * scale).toInt().coerceAtLeast(1)
        val targetH = (source.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    companion object {
        private const val TAG = "VideoKeyframeExtractor"
        private const val MAX_FRAME_DIMENSION = 960
    }
}
