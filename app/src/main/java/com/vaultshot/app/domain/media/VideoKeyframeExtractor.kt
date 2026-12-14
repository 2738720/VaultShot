package com.vaultshot.app.domain.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class VideoKeyframeResult(
    val bitmap: Bitmap,
    val thumbnailUri: String,
    val width: Int,
    val height: Int,
    val durationMillis: Long
)

data class VideoContactSheetResult(
    val jpegBytes: ByteArray,
    val frameTimestampsMs: List<Long>,
    val durationMillis: Long,
    val generatedThumbnailUri: String? = null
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

            val rawFrame = extractScaledFrame(retriever, targetTimeUs, MAX_FRAME_DIMENSION)
                ?: extractScaledFrame(retriever, 0L, MAX_FRAME_DIMENSION)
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

    /**
     * Extracts 3 to 6 evenly spaced keyframes from [contentUri] and combines them into a single
     * labeled JPEG contact sheet with each frame's `MM:SS` timestamp drawn in the corner.
     */
    suspend fun extractContactSheet(
        contentUri: String,
        knownDurationMillis: Long? = null,
        saveThumbnailIfMissing: Boolean = false
    ): VideoContactSheetResult? = withContext(Dispatchers.IO) {
        val uri = Uri.parse(contentUri)
        val retriever = MediaMetadataRetriever()
        val extractedFrames = mutableListOf<Pair<Long, Bitmap>>()
        var sheetBitmap: Bitmap? = null
        try {
            retriever.setDataSource(context, uri)

            val durationMs = knownDurationMillis?.takeIf { it > 0L }
                ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
                    ?.coerceAtLeast(0L)
                ?: 0L

            val targetTimestamps = computeKeyframeTimestampsMs(durationMs)
            for (timestampMs in targetTimestamps) {
                val timeUs = timestampMs.coerceAtLeast(0L) * 1_000L
                val raw = extractScaledFrame(retriever, timeUs, CONTACT_TILE_MAX_DIM)
                    ?: if (extractedFrames.isEmpty()) extractScaledFrame(retriever, 0L, CONTACT_TILE_MAX_DIM) else null
                if (raw != null) {
                    val scaled = downscaleIfNeeded(raw, CONTACT_TILE_MAX_DIM)
                    if (scaled !== raw && !raw.isRecycled) {
                        raw.recycle()
                    }
                    extractedFrames += timestampMs to scaled
                }
            }

            if (extractedFrames.isEmpty()) {
                return@withContext null
            }

            var generatedThumbUri: String? = null
            if (saveThumbnailIfMissing) {
                runCatching {
                    val thumbFile = File(
                        thumbsDirectory(),
                        "thumb_${contentUri.hashCode().toUInt().toString(16)}.jpg"
                    )
                    if (!thumbFile.exists() || thumbFile.length() == 0L) {
                        val coverBitmap = extractedFrames[extractedFrames.size / 2].second
                        FileOutputStream(thumbFile).use { out ->
                            coverBitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
                        }
                    }
                    generatedThumbUri = Uri.fromFile(thumbFile).toString()
                }
            }

            sheetBitmap = composeContactSheetBitmap(extractedFrames)
            val jpegBytes = ByteArrayOutputStream().use { out ->
                sheetBitmap.compress(Bitmap.CompressFormat.JPEG, CONTACT_SHEET_JPEG_QUALITY, out)
                out.toByteArray()
            }
            if (jpegBytes.isEmpty()) return@withContext null

            VideoContactSheetResult(
                jpegBytes = jpegBytes,
                frameTimestampsMs = extractedFrames.map { it.first },
                durationMillis = durationMs,
                generatedThumbnailUri = generatedThumbUri
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to extract contact sheet for $contentUri: ${e.message}")
            null
        } finally {
            extractedFrames.forEach { (_, bmp) ->
                if (!bmp.isRecycled) bmp.recycle()
            }
            if (sheetBitmap != null && !sheetBitmap.isRecycled) {
                sheetBitmap.recycle()
            }
            runCatching { retriever.release() }
        }
    }

    fun deleteCachedThumbnail(thumbnailUri: String?) {
        if (thumbnailUri.isNullOrBlank()) return
        runCatching {
            val uri = Uri.parse(thumbnailUri)
            if (uri.scheme == "file" && uri.path != null) {
                val file = File(requireNotNull(uri.path))
                if (file.exists() && file.parentFile?.name == "video_thumbs") {
                    file.delete()
                }
            }
        }
    }

    private fun extractScaledFrame(
        retriever: MediaMetadataRetriever,
        timeUs: Long,
        maxDimension: Int
    ): Bitmap? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                maxDimension,
                maxDimension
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
        private const val CONTACT_TILE_MAX_DIM = 460
        private const val CONTACT_SHEET_JPEG_QUALITY = 82
        private const val GRID_GAP_PX = 12

        /**
         * Computes 3 to 6 evenly spaced keyframe timestamps (e.g., ~10–15s apart, capped at 6)
         * within `[0, durationMillis]`.
         */
        fun computeKeyframeTimestampsMs(durationMillis: Long): List<Long> {
            if (durationMillis <= 0L) return listOf(0L)
            if (durationMillis < 1_500L) {
                val q1 = (durationMillis * 0.15).toLong().coerceAtLeast(0L)
                val q2 = (durationMillis * 0.50).toLong().coerceAtLeast(q1)
                val q3 = (durationMillis * 0.85).toLong().coerceAtMost((durationMillis - 1L).coerceAtLeast(0L))
                return listOf(q1, q2, q3).distinct()
            }

            val targetCount = when {
                durationMillis <= 36_000L -> 3
                durationMillis <= 50_000L -> 4
                durationMillis <= 65_000L -> 5
                else -> 6
            }

            val edgePad = minOf(1_000L, (durationMillis * 0.08).toLong())
            val startMs = edgePad
            val endMs = (durationMillis - edgePad).coerceAtLeast(startMs + 500L).coerceAtMost(durationMillis)
            val span = (endMs - startMs).coerceAtLeast(0L)
            val snapToWholeSeconds = durationMillis >= 6_000L

            val rawList = ArrayList<Long>(targetCount)
            for (i in 0 until targetCount) {
                val fraction = if (targetCount == 1) 0.5 else i.toDouble() / (targetCount - 1).toDouble()
                val rawMs = startMs + (span * fraction).toLong()
                val alignedMs = if (snapToWholeSeconds) {
                    ((rawMs + 500L) / 1_000L) * 1_000L
                } else {
                    rawMs
                }
                rawList += alignedMs.coerceIn(0L, durationMillis)
            }
            return rawList.distinct()
        }

        fun formatContactSheetTimestamp(timestampMs: Long): String {
            val totalSeconds = (timestampMs.coerceAtLeast(0L) / 1_000L)
            val hours = totalSeconds / 3_600L
            val minutes = (totalSeconds % 3_600L) / 60L
            val seconds = totalSeconds % 60L
            return if (hours > 0L) {
                String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format(Locale.US, "%02d:%02d", minutes, seconds)
            }
        }

        internal fun composeContactSheetBitmap(frames: List<Pair<Long, Bitmap>>): Bitmap {
            require(frames.isNotEmpty()) { "Cannot compose contact sheet from empty frames" }
            val sampleW = frames.maxOf { it.second.width.coerceAtLeast(1) }
            val sampleH = frames.maxOf { it.second.height.coerceAtLeast(1) }
            val isPortrait = sampleH > sampleW

            val columns = when {
                frames.size == 1 -> 1
                frames.size <= 3 -> if (isPortrait) frames.size else 2
                frames.size == 4 -> 2
                else -> if (isPortrait) 3 else 2
            }
            val rows = (frames.size + columns - 1) / columns

            val cellW = sampleW.coerceIn(200, CONTACT_TILE_MAX_DIM)
            val cellH = sampleH.coerceIn(200, CONTACT_TILE_MAX_DIM)
            val sheetW = columns * cellW + (columns + 1) * GRID_GAP_PX
            val sheetH = rows * cellH + (rows + 1) * GRID_GAP_PX

            val sheet = Bitmap.createBitmap(sheetW, sheetH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(sheet)
            canvas.drawColor(Color.rgb(11, 15, 23))

            val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(225, 8, 12, 20)
                style = Paint.Style.FILL
            }
            val badgeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(160, 255, 255, 255)
                style = Paint.Style.STROKE
                strokeWidth = 1.5f
            }
            val textSizePx = (minOf(cellW, cellH) * 0.085f).coerceIn(18f, 28f)
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = textSizePx
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }
            val textBounds = Rect()

            frames.forEachIndexed { index, (timestampMs, frame) ->
                val col = index % columns
                val row = index / columns
                val cellLeft = GRID_GAP_PX + col * (cellW + GRID_GAP_PX)
                val cellTop = GRID_GAP_PX + row * (cellH + GRID_GAP_PX)

                // Fit frame cleanly preserving aspect ratio inside cell
                val scale = minOf(
                    cellW.toFloat() / frame.width.coerceAtLeast(1).toFloat(),
                    cellH.toFloat() / frame.height.coerceAtLeast(1).toFloat()
                )
                val drawW = (frame.width * scale).toInt().coerceAtLeast(1)
                val drawH = (frame.height * scale).toInt().coerceAtLeast(1)
                val drawLeft = cellLeft + (cellW - drawW) / 2f
                val drawTop = cellTop + (cellH - drawH) / 2f
                val destRect = RectF(drawLeft, drawTop, drawLeft + drawW, drawTop + drawH)
                canvas.drawBitmap(frame, null, destRect, bitmapPaint)

                // Draw crisp MM:SS badge in top-left corner of the frame
                val label = formatContactSheetTimestamp(timestampMs)
                textPaint.getTextBounds(label, 0, label.length, textBounds)
                val padX = textSizePx * 0.45f
                val padY = textSizePx * 0.30f
                val badgeLeft = drawLeft + 8f
                val badgeTop = drawTop + 8f
                val badgeW = textBounds.width() + padX * 2f
                val badgeH = textBounds.height() + padY * 2f
                val badgeRect = RectF(badgeLeft, badgeTop, badgeLeft + badgeW, badgeTop + badgeH)
                val radius = badgeH * 0.35f

                canvas.drawRoundRect(badgeRect, radius, radius, badgeBgPaint)
                canvas.drawRoundRect(badgeRect, radius, radius, badgeBorderPaint)
                canvas.drawText(
                    label,
                    badgeLeft + padX - textBounds.left,
                    badgeTop + padY - textBounds.top,
                    textPaint
                )
            }

            return sheet
        }
    }
}
