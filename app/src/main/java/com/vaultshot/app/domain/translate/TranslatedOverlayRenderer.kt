package com.vaultshot.app.domain.translate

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
import android.text.TextUtils
import androidx.core.content.FileProvider
import androidx.core.graphics.ColorUtils
import com.google.mlkit.vision.text.Text
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Splits OCR lines/elements along background color boundaries, runs a strict 2-pass
 * overlay renderer (Pass 1: erase all original text with outer-perimeter median colors;
 * Pass 2: draw word-boundary auto-fitted & clipped translated text), groups offline
 * blocks into compact reading paragraphs, and handles Copy / Share / Save exports.
 */
object TranslatedOverlayRenderer {

    private const val TRANSLATE_CACHE_DIR = "translated_images"
    private const val LIGHT_TEXT_ARGB = 0xFFF8FAFC.toInt()
    private const val DARK_TEXT_ARGB = 0xFF1C2026.toInt()
    private const val MASK_PAD_PX = 3
    private const val MASK_CORNER_RADIUS_PX = 2f
    private const val HORIZONTAL_COLOR_SPLIT_THRESHOLD = 36.0
    private const val VERTICAL_COLOR_MERGE_THRESHOLD = 32.0

    private data class ElementCluster(
        val text: String,
        val box: Rect,
        val bgColor: Int,
        val lineHeightPx: Float
    )

    private data class PreparedRenderBlock(
        val block: TranslatedBlock,
        val paddedRect: RectF,
        val bgColor: Int,
        val textColor: Int
    )

    /**
     * Extracts color-consistent OCR clusters at the line/element-cluster level so text
     * sitting on different background colors (e.g. a white time column next to a colored
     * schedule cell) is NEVER merged into a single box.
     */
    suspend fun extractDetectedBlocks(
        bitmap: Bitmap,
        visionText: Text
    ): List<DetectedOcrBlock> = withContext(Dispatchers.Default) {
        val result = mutableListOf<DetectedOcrBlock>()
        var nextId = 1

        for (block in visionText.textBlocks) {
            val lineClusters = mutableListOf<ElementCluster>()

            for (line in block.lines) {
                val lineRaw = line.text.trim()
                val lineRawBox = line.boundingBox ?: continue
                if (lineRaw.isEmpty() || lineRawBox.width() < 4 || lineRawBox.height() < 4) continue

                val lineBox = clampRect(lineRawBox, bitmap.width, bitmap.height)
                if (lineBox.width() < 4 || lineBox.height() < 4) continue

                val elements = line.elements
                    .mapNotNull { elem ->
                        val t = elem.text.trim()
                        val raw = elem.boundingBox ?: return@mapNotNull null
                        if (t.isEmpty()) return@mapNotNull null
                        val clamped = clampRect(raw, bitmap.width, bitmap.height)
                        if (clamped.width() < 2 || clamped.height() < 2) return@mapNotNull null
                        t to clamped
                    }
                    .sortedBy { it.second.left }

                if (elements.size <= 1) {
                    val bg = sampleOutsideBackgroundColor(bitmap, lineBox)
                    lineClusters.add(
                        ElementCluster(
                            text = lineRaw,
                            box = lineBox,
                            bgColor = bg,
                            lineHeightPx = lineBox.height().toFloat().coerceAtLeast(8f)
                        )
                    )
                    continue
                }

                // Split elements on the same OCR line whenever background color or column gap changes
                var curText = StringBuilder(elements[0].first)
                var curBox = Rect(elements[0].second)
                var curBg = sampleOutsideBackgroundColor(bitmap, curBox)
                var curHeight = curBox.height().toFloat().coerceAtLeast(8f)

                for (i in 1 until elements.size) {
                    val (elemText, elemBox) = elements[i]
                    val elemBg = sampleOutsideBackgroundColor(bitmap, elemBox)
                    val gapPx = elemBox.left - curBox.right
                    val refHeight = max(curHeight, elemBox.height().toFloat())
                    val sameColor = colorDistance(curBg, elemBg) <= HORIZONTAL_COLOR_SPLIT_THRESHOLD
                    val smallHorizontalGap = gapPx <= refHeight * 1.45f
                    val gapHasSameBg = if (gapPx > 2 && sameColor && smallHorizontalGap) {
                        val gapMidX = (curBox.right + elemBox.left) / 2
                        val gapMidY = ((curBox.centerY() + elemBox.centerY()) / 2).coerceIn(0, bitmap.height - 1)
                        val midPixel = bitmap.getPixel(gapMidX.coerceIn(0, bitmap.width - 1), gapMidY)
                        colorDistance(curBg, midPixel) <= HORIZONTAL_COLOR_SPLIT_THRESHOLD + 12.0
                    } else {
                        true
                    }

                    if (sameColor && smallHorizontalGap && gapHasSameBg) {
                        curText.append(' ').append(elemText)
                        curBox.union(elemBox)
                        curHeight = (curHeight + elemBox.height().toFloat()) / 2f
                        curBg = sampleOutsideBackgroundColor(bitmap, curBox)
                    } else {
                        lineClusters.add(
                            ElementCluster(
                                text = curText.toString().trim(),
                                box = Rect(curBox),
                                bgColor = curBg,
                                lineHeightPx = curHeight.coerceAtLeast(8f)
                            )
                        )
                        curText = StringBuilder(elemText)
                        curBox = Rect(elemBox)
                        curBg = elemBg
                        curHeight = elemBox.height().toFloat().coerceAtLeast(8f)
                    }
                }

                lineClusters.add(
                    ElementCluster(
                        text = curText.toString().trim(),
                        box = Rect(curBox),
                        bgColor = curBg,
                        lineHeightPx = curHeight.coerceAtLeast(8f)
                    )
                )
            }

            // Carefully merge vertically stacked wrapped lines ONLY when they share the exact
            // same uniform background color, column alignment, and font height with no divider between them.
            val mergedClusters = mergeSameColorParagraphLines(bitmap, lineClusters)

            for (cluster in mergedClusters) {
                val box = cluster.box
                if (cluster.text.isBlank() || box.width() < 4 || box.height() < 4) continue
                val sampledBg = sampleOutsideBackgroundColor(bitmap, box)
                val textColor = chooseContrastTextColor(sampledBg)
                result.add(
                    DetectedOcrBlock(
                        id = nextId++,
                        originalText = cluster.text,
                        boundingBox = box,
                        sampledBgColor = sampledBg,
                        textColor = textColor,
                        estimatedLineHeightPx = cluster.lineHeightPx.coerceAtLeast(8f)
                    )
                )
            }
        }

        result
    }

    private fun mergeSameColorParagraphLines(
        bitmap: Bitmap,
        clusters: List<ElementCluster>
    ): List<ElementCluster> {
        if (clusters.size <= 1) return clusters
        val sorted = clusters.sortedWith(compareBy<ElementCluster> { it.box.top }.thenBy { it.box.left })
        val merged = mutableListOf<ElementCluster>()

        for (next in sorted) {
            val matchIndex = merged.indexOfLast { prev ->
                canMergeVertically(bitmap, prev, next)
            }
            if (matchIndex >= 0) {
                val prev = merged[matchIndex]
                val combinedBox = Rect(prev.box).apply { union(next.box) }
                val avgHeight = (prev.lineHeightPx + next.lineHeightPx) / 2f
                merged[matchIndex] = ElementCluster(
                    text = "${prev.text}\n${next.text}",
                    box = combinedBox,
                    bgColor = prev.bgColor,
                    lineHeightPx = avgHeight
                )
            } else {
                merged.add(next)
            }
        }
        return merged
    }

    private fun canMergeVertically(
        bitmap: Bitmap,
        upper: ElementCluster,
        lower: ElementCluster
    ): Boolean {
        val verticalGap = lower.box.top - upper.box.bottom
        val refHeight = max(upper.lineHeightPx, lower.lineHeightPx)
        // Must be directly below (tight paragraph leading, not a separate row/cell)
        if (verticalGap < -refHeight * 0.25f || verticalGap > refHeight * 0.65f) return false

        // Must have similar font size (keep headings separate from body lines)
        val heightRatio = max(upper.lineHeightPx, lower.lineHeightPx) /
            min(upper.lineHeightPx, lower.lineHeightPx).coerceAtLeast(1f)
        if (heightRatio > 1.32f) return false

        // Must sit on the same background color
        if (colorDistance(upper.bgColor, lower.bgColor) > VERTICAL_COLOR_MERGE_THRESHOLD) return false

        // Must overlap substantially horizontally and share a similar left column edge
        val overlapLeft = max(upper.box.left, lower.box.left)
        val overlapRight = min(upper.box.right, lower.box.right)
        val overlapWidth = (overlapRight - overlapLeft).coerceAtLeast(0)
        val minWidth = min(upper.box.width(), lower.box.width()).coerceAtLeast(1)
        if (overlapWidth.toFloat() / minWidth.toFloat() < 0.45f) return false
        if (abs(upper.box.left - lower.box.left) > refHeight * 1.6f) return false

        // Verify there is no horizontal border/divider or background shift between the two lines
        if (verticalGap >= 2 && overlapWidth >= 4) {
            val midY = ((upper.box.bottom + lower.box.top) / 2).coerceIn(0, bitmap.height - 1)
            val samples = 5
            var mismatched = 0
            for (s in 0 until samples) {
                val sampleX = (overlapLeft + (overlapWidth * (s + 0.5f) / samples).toInt())
                    .coerceIn(0, bitmap.width - 1)
                val pixel = bitmap.getPixel(sampleX, midY)
                if (colorDistance(upper.bgColor, pixel) > VERTICAL_COLOR_MERGE_THRESHOLD + 12.0) {
                    mismatched++
                }
            }
            if (mismatched >= 2) return false
        }

        return true
    }

    private fun clampRect(raw: Rect, width: Int, height: Int): Rect {
        val left = raw.left.coerceIn(0, (width - 1).coerceAtLeast(0))
        val top = raw.top.coerceIn(0, (height - 1).coerceAtLeast(0))
        val right = raw.right.coerceIn(left, width)
        val bottom = raw.bottom.coerceIn(top, height)
        return Rect(left, top, right, bottom)
    }

    private fun colorDistance(c1: Int, c2: Int): Double {
        val dr = (Color.red(c1) - Color.red(c2)).toDouble()
        val dg = (Color.green(c1) - Color.green(c2)).toDouble()
        val db = (Color.blue(c1) - Color.blue(c2)).toDouble()
        return sqrt(dr * dr + dg * dg + db * db)
    }

    /**
     * Expands [box] by 3px on all sides (clamped strictly to image bounds) so background
     * masking covers serifs, descenders, and anti-aliased edges of the original text.
     */
    private fun computeMaskBox(box: Rect, imageWidth: Int, imageHeight: Int): Rect {
        val left = (box.left - MASK_PAD_PX).coerceIn(0, imageWidth)
        val top = (box.top - MASK_PAD_PX).coerceIn(0, imageHeight)
        val right = (box.right + MASK_PAD_PX).coerceIn(left, imageWidth)
        val bottom = (box.bottom + MASK_PAD_PX).coerceIn(top, imageHeight)
        return Rect(left, top, right, bottom)
    }

    /**
     * Samples pixels strictly 2–4px OUTSIDE [box]'s perimeter, filters out dark ink /
     * contrasting text outlier pixels, and computes the per-channel median RGB color.
     */
    fun sampleOutsideBackgroundColor(bitmap: Bitmap, box: Rect): Int {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return Color.BLACK

        val pixels = ArrayList<Int>(192)
        val lums = ArrayList<Double>(192)

        fun addSample(x: Int, y: Int) {
            if (x < 0 || x >= w || y < 0 || y >= h) return
            val pixel = bitmap.getPixel(x, y)
            if (Color.alpha(pixel) < 32) return
            pixels.add(pixel)
            lums.add(ColorUtils.calculateLuminance(pixel))
        }

        val stepX = max(1, box.width() / 20)
        val stepY = max(1, box.height() / 16)

        // Sample rings 2px, 3px, and 4px outside the perimeter
        for (offset in 2..4) {
            val outerLeft = box.left - offset
            val outerRight = box.right + offset
            val outerTop = box.top - offset
            val outerBottom = box.bottom + offset

            var x = max(0, outerLeft)
            val endX = min(w - 1, outerRight)
            while (x <= endX) {
                addSample(x, outerTop)
                addSample(x, outerBottom)
                x += stepX
            }

            var y = max(0, outerTop + 1)
            val endY = min(h - 1, outerBottom - 1)
            while (y <= endY) {
                addSample(outerLeft, y)
                addSample(outerRight, y)
                y += stepY
            }
        }

        // Fallback if box touches all 4 image edges
        if (pixels.isEmpty()) {
            val clamped = clampRect(box, w, h)
            val edgeL = clamped.left.coerceIn(0, w - 1)
            val edgeR = (clamped.right - 1).coerceIn(0, w - 1)
            val edgeT = clamped.top.coerceIn(0, h - 1)
            val edgeB = (clamped.bottom - 1).coerceIn(0, h - 1)
            addSample(edgeL, edgeT)
            addSample(edgeR, edgeT)
            addSample(edgeL, edgeB)
            addSample(edgeR, edgeB)
        }

        if (pixels.isEmpty()) return Color.DKGRAY

        val sortedLums = lums.sorted()
        val p75Lum = sortedLums[(sortedLums.size * 3 / 4).coerceAtMost(sortedLums.lastIndex)]
        val p25Lum = sortedLums[(sortedLums.size / 4).coerceAtMost(sortedLums.lastIndex)]

        val reds = ArrayList<Int>(pixels.size)
        val greens = ArrayList<Int>(pixels.size)
        val blues = ArrayList<Int>(pixels.size)

        // Filter out dark text pixels on light backgrounds (or bright text pixels on dark backgrounds)
        for (i in pixels.indices) {
            val lum = lums[i]
            val keep = when {
                p75Lum >= 0.45 -> lum >= max(0.28, p75Lum - 0.24)
                p25Lum <= 0.28 -> lum <= min(0.55, p25Lum + 0.24)
                else -> true
            }
            if (keep) {
                val px = pixels[i]
                reds.add(Color.red(px))
                greens.add(Color.green(px))
                blues.add(Color.blue(px))
            }
        }

        if (reds.isEmpty()) {
            for (px in pixels) {
                reds.add(Color.red(px))
                greens.add(Color.green(px))
                blues.add(Color.blue(px))
            }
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
     * Strict 2-pass overlay renderer (used identically for both live preview and exported bitmaps):
     * - PASS 1: Erase ALL original text boxes using their outer-perimeter median background color.
     * - PASS 2: Draw auto-fitted, word-wrapped, strictly clipped translated text inside every box.
     */
    suspend fun renderTranslatedBitmap(
        source: Bitmap,
        blocks: List<TranslatedBlock>
    ): Bitmap = withContext(Dispatchers.Default) {
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(output)

        val prepared = ArrayList<PreparedRenderBlock>(blocks.size)
        for (block in blocks) {
            val b = block.boundingBox
            if (b.width() <= 2 || b.height() <= 2) continue
            val maskRect = computeMaskBox(b, source.width, source.height)
            if (maskRect.width() <= 2 || maskRect.height() <= 2) continue

            // Always sample from the clean untouched source bitmap
            val sampledBg = sampleOutsideBackgroundColor(source, b)
            val resolvedTextColor = chooseContrastTextColor(sampledBg)
            prepared.add(
                PreparedRenderBlock(
                    block = block,
                    paddedRect = RectF(maskRect),
                    bgColor = sampledBg,
                    textColor = resolvedTextColor
                )
            )
        }

        // PASS 1: Cleanly erase ALL original text boxes before any translated text is drawn
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        for (item in prepared) {
            bgPaint.color = item.bgColor
            bgPaint.alpha = 255
            canvas.drawRoundRect(
                item.paddedRect,
                MASK_CORNER_RADIUS_PX,
                MASK_CORNER_RADIUS_PX,
                bgPaint
            )
        }

        // PASS 2: Draw word-wrapped, auto-fitted translated text clipped strictly to each box
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        for (item in prepared) {
            val expanded = item.paddedRect
            val block = item.block
            val text = block.translatedText.trim()
            if (text.isEmpty()) continue

            val innerPadX = min(2f, expanded.width() * 0.03f)
            val innerPadY = min(1.5f, expanded.height() * 0.03f)
            val availWidth = (expanded.width() - innerPadX * 2f).toInt().coerceAtLeast(4)
            val availHeight = (expanded.height() - innerPadY * 2f).coerceAtLeast(4f)

            textPaint.color = item.textColor
            textPaint.typeface = if (block.estimatedLineHeightPx > 34f && text.length < 44) {
                Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            } else {
                Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }

            val fittedLayout = buildAutoFitStaticLayout(
                text = text,
                paint = textPaint,
                maxWidthPx = availWidth,
                maxHeightPx = availHeight,
                preferredLineHeightPx = block.estimatedLineHeightPx
            )

            canvas.save()
            canvas.clipRect(expanded)
            val verticalOffset = ((availHeight - fittedLayout.height) / 2f).coerceAtLeast(0f)
            canvas.translate(expanded.left + innerPadX, expanded.top + innerPadY + verticalOffset)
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
        // Keep a readable floor scaled gracefully for small cells, ellipsizing if still too long
        val minReadableSize = min(9f, max(6.5f, maxHeightPx * 0.58f))
        val maxSize = min(
            maxHeightPx * 0.92f,
            max(minReadableSize + 2f, preferredLineHeightPx * 1.02f)
        ).coerceAtLeast(minReadableSize)

        val nonBreakableWords = extractNonBreakableWords(text)

        fun fitsCleanly(sizePx: Float): StaticLayout? {
            paint.textSize = sizePx
            // Prevent mid-word splits by verifying every non-CJK word fits horizontally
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

        // Binary-search font-sizing loop to find the largest size fitting both width & height
        var low = minReadableSize
        var high = maxSize
        var bestSize = minReadableSize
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

        if (bestLayout != null) {
            paint.textSize = bestSize
            return bestLayout!!
        }

        // At minimum readable floor and still too long: ellipsize cleanly within max fitting lines
        paint.textSize = minReadableSize
        val probeLine = createStaticLayout("Ag", paint, maxWidthPx)
        val singleLineHeight = probeLine.height.toFloat().coerceAtLeast(minReadableSize)
        val maxLines = max(1, (maxHeightPx / singleLineHeight).toInt())
        return createStaticLayout(
            text = text,
            paint = paint,
            widthPx = maxWidthPx,
            maxLines = maxLines,
            ellipsize = true
        )
    }

    private fun createStaticLayout(
        text: String,
        paint: TextPaint,
        widthPx: Int,
        maxLines: Int = Int.MAX_VALUE,
        ellipsize: Boolean = false
    ): StaticLayout {
        val builder = StaticLayout.Builder
            .obtain(text, 0, text.length, paint, widthPx.coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.02f)
            .setIncludePad(false)
            .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
        if (maxLines < Int.MAX_VALUE) {
            builder.setMaxLines(maxLines)
        }
        if (ellipsize) {
            builder.setEllipsize(TextUtils.TruncateAt.END)
        }
        return builder.build()
    }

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

    private fun hasMidWordBreak(text: String, layout: StaticLayout): Boolean {
        if (layout.lineCount <= 1) return false
        for (i in 0 until layout.lineCount - 1) {
            val lineEnd = layout.getLineEnd(i)
            if (lineEnd <= 0 || lineEnd >= text.length) continue
            val prevCp = Character.codePointBefore(text, lineEnd)
            val nextCp = Character.codePointAt(text, lineEnd)
            val prevIsWordChar = !Character.isWhitespace(prevCp) &&
                !isCjkOrIdeograph(prevCp) &&
                prevCp != '-'.code &&
                prevCp != '/'.code
            val nextIsWordChar = !Character.isWhitespace(nextCp) && !isCjkOrIdeograph(nextCp)
            if (prevIsWordChar && nextIsWordChar) {
                return true
            }
        }
        return false
    }

    /**
     * Groups translated OCR blocks by spatial proximity into clean, compact rows and
     * paragraphs for the offline Text tab fallback (avoiding isolated lines with huge gaps).
     */
    fun formatBlocksAsCompactParagraphs(
        blocks: List<TranslatedBlock>,
        useOriginalText: Boolean = false
    ): String {
        if (blocks.isEmpty()) return ""
        val ordered = blocks.sortedWith(
            compareBy<TranslatedBlock> { it.boundingBox.top }.thenBy { it.boundingBox.left }
        )

        // Group blocks sharing the same visual horizontal row (e.g. time + event label)
        val rows = mutableListOf<MutableList<TranslatedBlock>>()
        for (block in ordered) {
            val row = rows.lastOrNull { existingRow ->
                val anchor = existingRow.first()
                val overlapTop = max(anchor.boundingBox.top, block.boundingBox.top)
                val overlapBottom = min(anchor.boundingBox.bottom, block.boundingBox.bottom)
                val overlapH = (overlapBottom - overlapTop).coerceAtLeast(0)
                val minH = min(anchor.boundingBox.height(), block.boundingBox.height()).coerceAtLeast(1)
                overlapH.toFloat() / minH.toFloat() >= 0.45f
            }
            if (row != null) {
                row.add(block)
            } else {
                rows.add(mutableListOf(block))
            }
        }

        val sb = StringBuilder()
        var prevBottom: Int? = null
        var prevLineHeight = 20f

        for (row in rows) {
            row.sortBy { it.boundingBox.left }
            val rowTop = row.minOf { it.boundingBox.top }
            val rowBottom = row.maxOf { it.boundingBox.bottom }
            val rowLineHeight = row.map { it.estimatedLineHeightPx }.average().toFloat().coerceAtLeast(12f)

            val rowText = buildString {
                row.forEachIndexed { idx, block ->
                    val piece = (if (useOriginalText) block.originalText else block.translatedText)
                        .lines()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .joinToString(" ")
                    if (piece.isEmpty()) return@forEachIndexed
                    if (isNotEmpty()) {
                        val prevRight = row[idx - 1].boundingBox.right
                        val hGap = block.boundingBox.left - prevRight
                        if (hGap > rowLineHeight * 1.8f) {
                            append(" — ")
                        } else {
                            append(" ")
                        }
                    }
                    append(piece)
                }
            }.trim()

            if (rowText.isEmpty()) continue

            if (sb.isNotEmpty() && prevBottom != null) {
                val vGap = rowTop - prevBottom
                val refH = max(prevLineHeight, rowLineHeight)
                if (vGap > refH * 1.35f) {
                    sb.append("\n\n")
                } else {
                    sb.append("\n")
                }
            }
            sb.append(rowText)
            prevBottom = rowBottom
            prevLineHeight = rowLineHeight
        }

        return sb.toString().trim()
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
