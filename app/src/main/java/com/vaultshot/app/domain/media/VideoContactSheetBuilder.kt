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
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class BuiltVideoContactSheet(
    val jpegBytes: ByteArray,
    val frameTimestampsMs: List<Long>,
    val durationMs: Long,
    val cachedThumbnailUri: String? = null
)

class VideoContactSheetBuilder(private val context: Context) {

    private fun thumbsDirectory(): File = File(context.filesDir, "video_thumbs").apply { mkdirs() }

    /**
     * Extracts 3 to 6 evenly spaced keyframes from a video via [MediaMetadataRetriever],
     * stitches them into a single labeled contact sheet with each frame's `MM:SS` timestamp
     * drawn in the top-left corner, and returns compressed JPEG bytes ready for one Vision AI call.
     */
    suspend fun buildContactSheet(
        contentUri: String,
        knownDurationMillis: Long?,
        needsCachedThumbnail: Boolean = false
    ): BuiltVideoContactSheet? = withContext(Dispatchers.IO) {
        if (contentUri.isBlank()) return@withContext null
        val uri = Uri.parse(contentUri)
        val retriever = MediaMetadataRetriever()
        val extractedFrames = mutableListOf<Pair<Long, Bitmap>>()
        try {
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                retriever.setDataSource(uri.path)
            } else {
                retriever.setDataSource(context, uri)
            }

            val probedDuration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L)
                ?: 0L
            val durationMs = when {
                probedDuration > 0L -> probedDuration
                knownDurationMillis != null && knownDurationMillis > 0L -> knownDurationMillis
                else -> 0L
            }

            val sampleTimestamps = computeSampleTimestampsMs(durationMs)
            for (timestampMs in sampleTimestamps) {
                val frame = extractScaledFrame(retriever, timestampMs * 1000L)
                if (frame != null) {
                    extractedFrames.add(timestampMs to frame)
                }
            }

            // Fallback to first frame if evenly spaced seeks failed on an unusual container
            if (extractedFrames.isEmpty()) {
                val fallbackFrame = extractScaledFrame(retriever, 0L) ?: return@withContext null
                extractedFrames.add(0L to fallbackFrame)
            }

            val cachedThumbUri = if (needsCachedThumbnail) {
                saveThumbnail(contentUri, extractedFrames.first().second)
            } else {
                null
            }

            val sheetBitmap = composeContactSheetBitmap(extractedFrames)
            val jpegBytes = try {
                ByteArrayOutputStream().use { out ->
                    sheetBitmap.compress(Bitmap.CompressFormat.JPEG, SHEET_JPEG_QUALITY, out)
                    out.toByteArray()
                }
            } finally {
                if (!sheetBitmap.isRecycled) {
                    sheetBitmap.recycle()
                }
            }

            if (jpegBytes.isEmpty()) return@withContext null

            BuiltVideoContactSheet(
                jpegBytes = jpegBytes,
                frameTimestampsMs = extractedFrames.map { it.first },
                durationMs = durationMs,
                cachedThumbnailUri = cachedThumbUri
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to build video contact sheet for $contentUri: ${e.message}")
            null
        } finally {
            extractedFrames.forEach { (_, bmp) ->
                if (!bmp.isRecycled) bmp.recycle()
            }
            runCatching { retriever.release() }
        }
    }

    private fun extractScaledFrame(
        retriever: MediaMetadataRetriever,
        timeUs: Long
    ): Bitmap? {
        val primary = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            runCatching {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    TILE_WIDTH_PX,
                    TILE_HEIGHT_PX
                )
            }.getOrNull()
        } else {
            runCatching {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }.getOrNull()
        }
        if (primary != null) return primary

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            runCatching {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST,
                    TILE_WIDTH_PX,
                    TILE_HEIGHT_PX
                )
            }.getOrNull()
        } else {
            runCatching {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
            }.getOrNull()
        }
    }

    private fun saveThumbnail(contentUri: String, frame: Bitmap): String? {
        return runCatching {
            val thumbFile = File(
                thumbsDirectory(),
                "thumb_${contentUri.hashCode().toUInt().toString(16)}.jpg"
            )
            FileOutputStream(thumbFile).use { out ->
                frame.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
            Uri.fromFile(thumbFile).toString()
        }.getOrNull()
    }

    companion object {
        private const val TAG = "VideoContactSheet"
        private const val MIN_KEYFRAMES = 3
        private const val MAX_KEYFRAMES = 6
        private const val TARGET_INTERVAL_MS = 12_000.0
        private const val TILE_WIDTH_PX = 384
        private const val TILE_HEIGHT_PX = 288
        private const val TILE_GAP_PX = 6
        private const val SHEET_JPEG_QUALITY = 82

        /**
         * Computes 3 to 6 evenly spaced sample timestamps (every ~10–15 seconds, capped at 6 frames)
         * centered inside equal temporal segments so fade-ins and trailing black frames are avoided.
         */
        fun computeSampleTimestampsMs(durationMs: Long): List<Long> {
            if (durationMs <= 0L) return listOf(0L)
            if (durationMs < 1_000L) return listOf((durationMs / 2L).coerceAtLeast(0L))

            val targetCount = ceil(durationMs / TARGET_INTERVAL_MS)
                .toInt()
                .coerceIn(MIN_KEYFRAMES, MAX_KEYFRAMES)

            val rawTimestamps = (0 until targetCount).map { idx ->
                val centerMs = ((idx + 0.5) / targetCount.toDouble() * durationMs.toDouble()).roundToLong()
                val clamped = centerMs.coerceIn(0L, (durationMs - 100L).coerceAtLeast(0L))
                if (durationMs >= 6_000L) {
                    // Align to whole seconds so drawn MM:SS corner labels match exact millisecond values
                    ((clamped + 500L) / 1000L) * 1000L
                } else {
                    clamped
                }
            }

            return rawTimestamps
                .map { it.coerceIn(0L, (durationMs - 100L).coerceAtLeast(0L)) }
                .distinct()
                .sorted()
        }

        /**
         * Formats a millisecond timestamp as `MM:SS` (or `HH:MM:SS` for videos >= 1 hour)
         * for contact-sheet corner badges.
         */
        fun formatContactSheetTimestamp(timestampMs: Long): String {
            val totalSeconds = (timestampMs.coerceAtLeast(0L) / 1000L)
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return if (hours > 0L) {
                String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format(Locale.US, "%02d:%02d", minutes, seconds)
            }
        }

        /**
         * Stitches labeled keyframes into a single contact sheet bitmap with each tile's
         * `MM:SS` timestamp drawn clearly in the top-left corner.
         */
        fun composeContactSheetBitmap(frames: List<Pair<Long, Bitmap>>): Bitmap {
            require(frames.isNotEmpty()) { "At least one frame is required to build a contact sheet." }

            val cols = when {
                frames.size == 1 -> 1
                frames.size == 2 -> 2
                frames.size == 3 -> 3
                frames.size == 4 -> 2
                else -> 3
            }
            val rows = ceil(frames.size / cols.toDouble()).toInt().coerceAtLeast(1)

            val sheetWidth = cols * TILE_WIDTH_PX + (cols + 1) * TILE_GAP_PX
            val sheetHeight = rows * TILE_HEIGHT_PX + (rows + 1) * TILE_GAP_PX
            val sheet = Bitmap.createBitmap(sheetWidth, sheetHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(sheet)
            canvas.drawColor(Color.parseColor("#0B0F17"))

            val tileBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#111827")
                style = Paint.Style.FILL
            }
            val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(220, 7, 11, 18)
                style = Paint.Style.FILL
            }
            val badgeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(120, 255, 255, 255)
                style = Paint.Style.STROKE
                strokeWidth = 1.5f
            }
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 24f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }

            val textBounds = Rect()
            frames.forEachIndexed { index, (timestampMs, frame) ->
                val col = index % cols
                val row = index / cols
                val tileLeft = TILE_GAP_PX + col * (TILE_WIDTH_PX + TILE_GAP_PX)
                val tileTop = TILE_GAP_PX + row * (TILE_HEIGHT_PX + TILE_GAP_PX)
                val tileRect = RectF(
                    tileLeft.toFloat(),
                    tileTop.toFloat(),
                    (tileLeft + TILE_WIDTH_PX).toFloat(),
                    (tileTop + TILE_HEIGHT_PX).toFloat()
                )
                canvas.drawRect(tileRect, tileBgPaint)

                // Fit frame inside tile preserving aspect ratio so edge text/OCR is never clipped
                if (frame.width > 0 && frame.height > 0) {
                    val scale = min(
                        TILE_WIDTH_PX.toFloat() / frame.width.toFloat(),
                        TILE_HEIGHT_PX.toFloat() / frame.height.toFloat()
                    )
                    val drawW = frame.width * scale
                    val drawH = frame.height * scale
                    val drawLeft = tileRect.left + (TILE_WIDTH_PX - drawW) / 2f
                    val drawTop = tileRect.top + (TILE_HEIGHT_PX - drawH) / 2f
                    val dstRect = RectF(drawLeft, drawTop, drawLeft + drawW, drawTop + drawH)
                    canvas.drawBitmap(frame, null, dstRect, bitmapPaint)
                }

                // Draw crisp MM:SS timestamp pill in the top-left corner of the tile
                val label = formatContactSheetTimestamp(timestampMs)
                textPaint.getTextBounds(label, 0, label.length, textBounds)
                val padX = 10f
                val padY = 6f
                val badgeLeft = tileRect.left + 8f
                val badgeTop = tileRect.top + 8f
                val badgeWidth = textPaint.measureText(label) + padX * 2f
                val badgeHeight = textBounds.height().coerceAtLeast(18) + padY * 2f
                val badgeRect = RectF(
                    badgeLeft,
                    badgeTop,
                    badgeLeft + badgeWidth,
                    badgeTop + badgeHeight
                )
                canvas.drawRoundRect(badgeRect, 10f, 10f, badgeBgPaint)
                canvas.drawRoundRect(badgeRect, 10f, 10f, badgeBorderPaint)
                val textX = badgeLeft + padX
                val textY = badgeRect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(label, textX, textY, textPaint)
            }

            return sheet
        }
    }
}
