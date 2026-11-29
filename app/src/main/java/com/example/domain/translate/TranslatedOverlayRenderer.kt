package com.example.domain.translate

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import androidx.core.graphics.ColorUtils
import com.google.mlkit.vision.text.Text
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Samples seamless background colors around OCR text boxes, picks high-contrast
 * foreground ink, auto-fits translated text via StaticLayout, renders the overlay
 * onto a clean bitmap copy, and handles Copy / Share / Save Copy exports.
 */
object TranslatedOverlayRenderer {

    private const val TRANSLATE_CACHE_DIR = "translated_images"
    private const val LIGHT_TEXT_ARGB = 0xFFF9FAFB.toInt()
    private const val DARK_TEXT_ARGB = 0xFF14181F.toInt()

    suspend fun extractDetectedBlocks(
        bitmap: Bitmap,
        visionText: Text
    ): List<DetectedOcrBlock> = withContext(Dispatchers.Default) {
        val result = mutableListOf<DetectedOcrBlock>()
        var nextId = 1

        for (block in visionText.textBlocks) {
            val rawText = block.text.trim()
            val rawBox = block.boundingBox ?: continue
            if (rawText.isEmpty() || rawBox.width() < 6 || rawBox.height() < 6) continue

            // Clamp bounding box safely inside bitmap bounds
            val box = Rect(
                rawBox.left.coerceIn(0, (bitmap.width - 1).coerceAtLeast(0)),
                rawBox.top.coerceIn(0, (bitmap.height - 1).coerceAtLeast(0)),
                rawBox.right.coerceIn(1, bitmap.width),
                rawBox.bottom.coerceIn(1, bitmap.height)
            )
            if (box.width() < 6 || box.height() < 6) continue

            val lineHeights = block.lines.mapNotNull { it.boundingBox?.height()?.toFloat() }
            val avgLineHeight = if (lineHeights.isNotEmpty()) {
                lineHeights.average().toFloat()
            } else {
                box.height().toFloat()
            }

            val sampledBg = sampleBorderBackgroundColor(bitmap, box)
            val textColor = chooseContrastTextColor(sampledBg)

            result.add(
                DetectedOcrBlock(
                    id = nextId++,
                    originalText = rawText,
                    boundingBox = box,
                    sampledBgColor = sampledBg,
                    textColor = textColor,
                    estimatedLineHeightPx = avgLineHeight.coerceAtLeast(10f)
                )
            )
        }
        result
    }

    /**
     * Samples pixels along the outer perimeter of [box] and computes the per-channel
     * median RGB so ink strokes or thin UI borders don't pollute the background fill.
     */
    fun sampleBorderBackgroundColor(bitmap: Bitmap, box: Rect): Int {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return Color.BLACK

        val pad = max(2, min(8, min(box.width(), box.height()) / 10))
        val left = (box.left - pad).coerceIn(0, w - 1)
        val right = (box.right + pad).coerceIn(0, w - 1)
        val top = (box.top - pad).coerceIn(0, h - 1)
        val bottom = (box.bottom + pad).coerceIn(0, h - 1)

        val reds = ArrayList<Int>(96)
        val greens = ArrayList<Int>(96)
        val blues = ArrayList<Int>(96)

        fun addSample(x: Int, y: Int) {
            val pixel = bitmap.getPixel(x.coerceIn(0, w - 1), y.coerceIn(0, h - 1))
            if (Color.alpha(pixel) < 32) return
            reds.add(Color.red(pixel))
            greens.add(Color.green(pixel))
            blues.add(Color.blue(pixel))
        }

        val stepX = max(1, (right - left) / 24)
        val stepY = max(1, (bottom - top) / 20)

        var x = left
        while (x <= right) {
            addSample(x, top)
            addSample(x, bottom)
            x += stepX
        }
        var y = top
        while (y <= bottom) {
            addSample(left, y)
            addSample(right, y)
            y += stepY
        }

        if (reds.isEmpty()) {
            return Color.DKGRAY
        }

        reds.sort()
        greens.sort()
        blues.sort()
        val mid = reds.size / 2
        return Color.rgb(reds[mid], greens[mid], blues[mid])
    }

    fun chooseContrastTextColor(bgArgb: Int): Int {
        val luminance = ColorUtils.calculateLuminance(bgArgb)
        return if (luminance > 0.44) DARK_TEXT_ARGB else LIGHT_TEXT_ARGB
    }

    /**
     * Renders every translated block directly onto a copy of [source], preserving
     * seamless sampled background patches and dynamically auto-fitted wrapped text.
     */
    suspend fun renderTranslatedBitmap(
        source: Bitmap,
        blocks: List<TranslatedBlock>
    ): Bitmap = withContext(Dispatchers.Default) {
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(output)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }

        val edgePad = max(2f, min(source.width, source.height) * 0.004f)

        for (block in blocks) {
            val b = block.boundingBox
            if (b.width() <= 2 || b.height() <= 2) continue

            val expanded = RectF(
                (b.left - edgePad).coerceAtLeast(0f),
                (b.top - edgePad).coerceAtLeast(0f),
                (b.right + edgePad).coerceAtMost(source.width.toFloat()),
                (b.bottom + edgePad).coerceAtMost(source.height.toFloat())
            )
            val cornerRadius = (min(expanded.width(), expanded.height()) * 0.14f)
                .coerceIn(4f, 16f)

            bgPaint.color = block.sampledBgColor
            canvas.drawRoundRect(expanded, cornerRadius, cornerRadius, bgPaint)

            val padX = max(2f, min(8f, expanded.width() * 0.04f))
            val padY = max(1f, min(6f, expanded.height() * 0.04f))
            val availWidth = (expanded.width() - padX * 2f).toInt().coerceAtLeast(4)
            val availHeight = (expanded.height() - padY * 2f).coerceAtLeast(4f)

            textPaint.color = block.textColor
            textPaint.typeface = if (block.estimatedLineHeightPx > 34f && block.translatedText.length < 48) {
                Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            } else {
                Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }

            val fittedLayout = buildAutoFitStaticLayout(
                text = block.translatedText,
                paint = textPaint,
                maxWidthPx = availWidth,
                maxHeightPx = availHeight,
                preferredLineHeightPx = block.estimatedLineHeightPx
            )

            canvas.save()
            canvas.clipRect(expanded)
            val verticalOffset = ((availHeight - fittedLayout.height) / 2f).coerceAtLeast(0f)
            canvas.translate(expanded.left + padX, expanded.top + padY + verticalOffset)
            fittedLayout.draw(canvas)
            canvas.restore()
        }

        output
    }

    private fun buildAutoFitStaticLayout(
        text: String,
        paint: TextPaint,
        maxWidthPx: Int,
        maxHeightPx: Float,
        preferredLineHeightPx: Float
    ): StaticLayout {
        val minSize = 8f
        // Cap max font size near the original line height so short translations match original scale
        val maxSize = min(
            maxHeightPx * 0.92f,
            max(minSize + 2f, preferredLineHeightPx * 1.05f)
        ).coerceAtLeast(minSize)

        var low = minSize
        var high = maxSize
        var bestSize = minSize

        repeat(11) {
            val mid = (low + high) / 2f
            paint.textSize = mid
            val layout = createStaticLayout(text, paint, maxWidthPx)
            val fitsHeight = layout.height <= maxHeightPx * 1.02f
            val fitsWidth = !hasOverflowingLine(layout, maxWidthPx.toFloat())
            if (fitsHeight && fitsWidth) {
                bestSize = mid
                low = mid
            } else {
                high = mid
            }
        }

        paint.textSize = bestSize
        return createStaticLayout(text, paint, maxWidthPx)
    }

    private fun createStaticLayout(
        text: String,
        paint: TextPaint,
        widthPx: Int
    ): StaticLayout {
        return StaticLayout.Builder
            .obtain(text, 0, text.length, paint, widthPx.coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.04f)
            .setIncludePad(false)
            .build()
    }

    private fun hasOverflowingLine(layout: StaticLayout, maxWidthPx: Float): Boolean {
        for (i in 0 until layout.lineCount) {
            if (layout.getLineWidth(i) > maxWidthPx + 1.5f) {
                return true
            }
        }
        return false
    }

    suspend fun exportToShareCacheUri(
        context: Context,
        renderedBitmap: Bitmap
    ): Uri = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, TRANSLATE_CACHE_DIR).apply { mkdirs() }
        cleanupOldCacheFiles(dir)

        val outFile = File(dir, "vaultshot_translated_${System.currentTimeMillis()}.jpg")
        FileOutputStream(outFile).use { stream ->
            renderedBitmap.compress(Bitmap.CompressFormat.JPEG, 95, stream)
        }

        FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            outFile
        )
    }

    suspend fun copyTranslatedImageToClipboard(
        context: Context,
        renderedBitmap: Bitmap
    ): Boolean {
        val uri = runCatching {
            exportToShareCacheUri(context, renderedBitmap)
        }.getOrNull() ?: return false

        return withContext(Dispatchers.Main) {
            runCatching {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    ?: return@runCatching false
                val clip = ClipData.newUri(context.contentResolver, "VaultShot Translated Image", uri)
                clipboard.setPrimaryClip(clip)
                true
            }.getOrDefault(false)
        }
    }

    suspend fun saveTranslatedCopyToGallery(
        context: Context,
        renderedBitmap: Bitmap,
        originalDisplayName: String
    ): Uri? = withContext(Dispatchers.IO) {
        val baseName = originalDisplayName
            .substringBeforeLast('.')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifBlank { "VaultShot" }
        val fileName = "${baseName}_translated_${System.currentTimeMillis()}.jpg"

        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/VaultShot")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        val insertedUri = context.contentResolver.insert(collection, values) ?: return@withContext null
        try {
            context.contentResolver.openOutputStream(insertedUri)?.use { output ->
                renderedBitmap.compress(Bitmap.CompressFormat.JPEG, 95, output)
            } ?: throw IllegalStateException("Unable to write translated copy")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val doneValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                context.contentResolver.update(insertedUri, doneValues, null, null)
            }
            insertedUri
        } catch (_: Exception) {
            runCatching { context.contentResolver.delete(insertedUri, null, null) }
            null
        }
    }

    private fun cleanupOldCacheFiles(dir: File) {
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) {
                file.delete()
            }
        }
    }
}
