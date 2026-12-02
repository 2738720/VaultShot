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
     * Expands [box] by 2–4px on all sides (clamped strictly to image bounds) so
     * background masking completely covers serifs, descenders, and anti-aliased edges
     * of the original text without bleeding outside the bitmap.
     */
    private fun computePaddedBox(box: Rect, imageWidth: Int, imageHeight: Int): Rect {
        val padPx = (min(imageWidth, imageHeight) * 0.0035f)
            .toInt()
            .coerceIn(2, 4)
        val left = (box.left - padPx).coerceIn(0, imageWidth)
        val top = (box.top - padPx).coerceIn(0, imageHeight)
        val right = (box.right + padPx).coerceIn(left, imageWidth)
        val bottom = (box.bottom + padPx).coerceIn(top, imageHeight)
        return Rect(left, top, right, bottom)
    }

    /**
     * Samples pixels along the outer edges of the padded box and computes the per-channel
     * median RGB so ink strokes or thin UI borders don't pollute the background fill.
     */
    fun sampleBorderBackgroundColor(bitmap: Bitmap, box: Rect): Int {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return Color.BLACK

        val padded = computePaddedBox(box, w, h)
        val left = padded.left.coerceIn(0, w - 1)
        val right = (padded.right - 1).coerceIn(0, w - 1)
        val top = padded.top.coerceIn(0, h - 1)
        val bottom = (padded.bottom - 1).coerceIn(0, h - 1)

        val reds = ArrayList<Int>(128)
        val greens = ArrayList<Int>(128)
        val blues = ArrayList<Int>(128)

        fun addSample(x: Int, y: Int) {
            val pixel = bitmap.getPixel(x.coerceIn(0, w - 1), y.coerceIn(0, h - 1))
            if (Color.alpha(pixel) < 32) return
            reds.add(Color.red(pixel))
            greens.add(Color.green(pixel))
            blues.add(Color.blue(pixel))
        }

        val stepX = max(1, (right - left) / 28)
        val stepY = max(1, (bottom - top) / 24)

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

        for (block in blocks) {
            val b = block.boundingBox
            if (b.width() <= 2 || b.height() <= 2) continue

            val paddedRect = computePaddedBox(b, source.width, source.height)
            if (paddedRect.width() <= 2 || paddedRect.height() <= 2) continue
            val expanded = RectF(paddedRect)

            // Re-sample median edge color from the clean source bitmap on the exact padded box
            val sampledBg = sampleBorderBackgroundColor(source, b)
            val resolvedTextColor = chooseContrastTextColor(sampledBg)

            // Solid opaque rectangle guarantees 100% coverage of original characters (no rounded-corner bleed)
            bgPaint.color = sampledBg
            bgPaint.alpha = 255
            canvas.drawRect(expanded, bgPaint)

            val padX = min(3f, expanded.width() * 0.04f).coerceAtLeast(1f)
            val padY = min(2f, expanded.height() * 0.04f).coerceAtLeast(1f)
            val availWidth = (expanded.width() - padX * 2f).toInt().coerceAtLeast(4)
            val availHeight = (expanded.height() - padY * 2f).coerceAtLeast(4f)

            textPaint.color = resolvedTextColor
            textPaint.typeface = if (block.estimatedLineHeightPx > 34f && block.translatedText.length < 48) {
                Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            } else {
                Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }

            val fittedLayout = buildAutoFitStaticLayout(
                text = block.translatedText.trim(),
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
        val minSize = 4f
        // Start near the original line height, capped to available box height
        val maxSize = min(
            maxHeightPx * 0.94f,
            max(minSize + 2f, preferredLineHeightPx * 1.05f)
        ).coerceAtLeast(minSize)

        val nonBreakableWords = extractNonBreakableWords(text)

        fun fitsCleanly(sizePx: Float): StaticLayout? {
            paint.textSize = sizePx
            // Guarantee no non-CJK word is wider than the bounding box so StaticLayout never splits mid-word
            for (word in nonBreakableWords) {
                if (paint.measureText(word) > maxWidthPx.toFloat()) {
                    return null
                }
            }
            val layout = createStaticLayout(text, paint, maxWidthPx)
            if (layout.height > maxHeightPx) return null
            if (hasOverflowingLine(layout, maxWidthPx.toFloat())) return null
            if (hasMidWordBreak(text, layout)) return null
            return layout
        }

        // Binary search to find the largest font size that fits cleanly inside width & height
        var low = minSize
        var high = maxSize
        var bestSize = minSize
        var bestLayout: StaticLayout? = null

        repeat(14) {
            val mid = (low + high) / 2f
            val candidate = fitsCleanly(mid)
            if (candidate != null) {
                bestSize = mid
                bestLayout = candidate
                low = mid
            } else {
                high = mid
            }
        }

        // Explicit shrink loop fallback if the binary search never found a clean fit above minSize
        if (bestLayout == null) {
            var currentSize = bestSize
            while (currentSize > minSize) {
                val candidate = fitsCleanly(currentSize)
                if (candidate != null) {
                    return candidate
                }
                currentSize = (currentSize - 0.5f).coerceAtLeast(minSize)
            }
            paint.textSize = minSize
            return createStaticLayout(text, paint, maxWidthPx)
        }

        paint.textSize = bestSize
        return bestLayout!!
    }

    private fun createStaticLayout(
        text: String,
        paint: TextPaint,
        widthPx: Int
    ): StaticLayout {
        return StaticLayout.Builder
            .obtain(text, 0, text.length, paint, widthPx.coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.02f)
            .setIncludePad(false)
            .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .build()
    }

    /**
     * Extracts contiguous runs of non-whitespace, non-CJK characters (words) so we can
     * ensure every word fits horizontally without ever being split mid-word, while still
     * allowing CJK/ideographic scripts to wrap naturally between characters.
     */
    private fun extractNonBreakableWords(text: String): List<String> {
        val words = ArrayList<String>()
        val current = StringBuilder()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            val isBreakable = Character.isWhitespace(cp) || isCjkOrIdeograph(cp)
            if (isBreakable) {
                if (current.isNotEmpty()) {
                    words.add(current.toString())
                    current.setLength(0)
                }
            } else {
                current.appendCodePoint(cp)
            }
            i += charCount
        }
        if (current.isNotEmpty()) {
            words.add(current.toString())
        }
        return words
    }

    private fun isCjkOrIdeograph(codePoint: Int): Boolean {
        if (Character.isIdeographic(codePoint)) return true
        val block = Character.UnicodeBlock.of(codePoint)
        return block == Character.UnicodeBlock.HIRAGANA ||
            block == Character.UnicodeBlock.KATAKANA ||
            block == Character.UnicodeBlock.KATAKANA_PHONETIC_EXTENSIONS ||
            block == Character.UnicodeBlock.HANGUL_SYLLABLES ||
            block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
            block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A ||
            block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS ||
            block == Character.UnicodeBlock.THAI
    }

    private fun hasOverflowingLine(layout: StaticLayout, maxWidthPx: Float): Boolean {
        for (i in 0 until layout.lineCount) {
            if (layout.getLineWidth(i) > maxWidthPx + 0.5f) {
                return true
            }
        }
        return false
    }

    /**
     * Detects whether StaticLayout split a non-CJK word across two consecutive lines.
     */
    private fun hasMidWordBreak(text: String, layout: StaticLayout): Boolean {
        if (layout.lineCount <= 1) return false
        for (i in 0 until layout.lineCount - 1) {
            val lineEnd = layout.getLineEnd(i)
            if (lineEnd <= 0 || lineEnd >= text.length) continue
            val prevCp = Character.codePointBefore(text, lineEnd)
            val nextCp = Character.codePointAt(text, lineEnd)
            val prevIsWordChar = !Character.isWhitespace(prevCp) && !isCjkOrIdeograph(prevCp) && prevCp != '-'.code && prevCp != '/'.code
            val nextIsWordChar = !Character.isWhitespace(nextCp) && !isCjkOrIdeograph(nextCp)
            if (prevIsWordChar && nextIsWordChar) {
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
