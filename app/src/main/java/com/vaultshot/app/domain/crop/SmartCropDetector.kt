package com.vaultshot.app.domain.crop

import android.graphics.Bitmap
import android.graphics.Rect
import com.vaultshot.app.domain.ocr.MlKitOcrEngine
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * On-device Smart Crop detection engine combining:
 * 1) Status bar & navigation bar chrome stripping
 * 2) ML Kit Object Detection (SINGLE_IMAGE_MODE, multiple objects)
 * 3) ML Kit Text Recognition (blocks / paragraphs)
 * 4) ML Kit Barcode Scanning (QR & 1D barcodes)
 * 5) Lightweight luminance-gradient edge/frame detection & contrast snapping
 */
object SmartCropDetector {

    private val PRICE_REGEX = Regex(
        """([$€£¥]\s?\d[\d,]*(?:\.\d{2})?|\b\d[\d,]*\.\d{2}\s?(?:USD|CAD|EUR|GBP)\b)""",
        RegexOption.IGNORE_CASE
    )
    private val SHOPPING_KEYWORDS = listOf(
        "add to cart", "buy now", "in stock", "free shipping", "free delivery",
        "add to bag", "checkout", "order now", "reviews", "sold by", "qty"
    )
    private val RECEIPT_KEYWORDS = listOf(
        "subtotal", "total", "tax", "receipt", "invoice", "order #",
        "order number", "payment", "visa", "mastercard", "thank you for"
    )
    private val PASS_KEYWORDS = listOf(
        "boarding", "gate", "seat", "ticket", "pass", "admit", "coupon",
        "promo", "redeem", "check-in", "confirmation", "qr", "scan"
    )

    suspend fun analyze(
        bitmap: Bitmap,
        ocrEngine: MlKitOcrEngine
    ): SmartCropAnalysis = withContext(Dispatchers.Default) {
        val width = bitmap.width.coerceAtLeast(1)
        val height = bitmap.height.coerceAtLeast(1)

        coroutineScope {
            val grayJob = async { buildDownscaledGrayscale(bitmap, maxWidth = 240) }
            val objectsJob = async { detectObjects(bitmap, width, height) }
            val textJob = async { detectTextBlocks(bitmap, ocrEngine, width, height) }
            val barcodesJob = async { detectBarcodes(bitmap, width, height) }

            val gray = grayJob.await()
            val safeBounds = detectContentSafeBounds(gray, width, height)
            val frames = detectEmbeddedFrames(gray, safeBounds)

            val objects = objectsJob.await()
                .filter { isInsideSafeArea(it.rect, safeBounds) }
            val textBlocks = textJob.await()
                .filter { isInsideSafeArea(it.rect, safeBounds) }
            val barcodes = barcodesJob.await()
                .filter { isInsideSafeArea(it.rect, safeBounds) }

            val (autoRect, autoLabel) = inferAutoCrop(
                safeBounds = safeBounds,
                objects = objects,
                textBlocks = textBlocks,
                barcodes = barcodes,
                frames = frames
            )

            SmartCropAnalysis(
                contentSafeBounds = safeBounds,
                objects = objects,
                textBlocks = textBlocks,
                barcodes = barcodes,
                frames = frames,
                autoCropRect = autoRect,
                autoBadgeLabel = autoLabel
            )
        }
    }

    /**
     * Circle-to-Crop lasso snap:
     * Computes bounding box of user's rough stroke, finds significantly overlapping detected
     * regions, unions them cleanly with balanced padding, or falls back to snapping edges
     * onto the strongest nearby contrast/border lines for plain photo regions.
     */
    suspend fun snapLassoToRect(
        analysis: SmartCropAnalysis,
        bitmap: Bitmap,
        normalizedPoints: List<Pair<Float, Float>>
    ): LassoSnapResult = withContext(Dispatchers.Default) {
        if (normalizedPoints.isEmpty()) {
            return@withContext LassoSnapResult(
                rect = analysis.autoCropRect,
                badgeLabel = analysis.autoBadgeLabel,
                matchedCount = 0
            )
        }

        var minX = 1f
        var minY = 1f
        var maxX = 0f
        var maxY = 0f
        for ((x, y) in normalizedPoints) {
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
        }

        val rawRect = CropRect(minX, minY, maxX, maxY)
            .clamped(CropRect.FULL)
            .ensureMinSize(minSize = 0.08f, bounds = CropRect.FULL)

        // Exclude full-screen container frames so circling a small part doesn't snap to the whole screen.
        val candidates = analysis.allRegions.filter { region ->
            val r = region.rect
            val isHugeFrame = region.source == RegionSource.FRAME && r.area > 0.80f
            val isTinyNoise = r.width < 0.02f || r.height < 0.012f
            !isHugeFrame && !isTinyNoise
        }

        val matched = candidates.filter { region ->
            val r = region.rect
            val insideRatio = r.overlapFractionOfSelf(rawRect)
            val iou = r.iou(rawRect)
            val centerInside = rawRect.containsPoint(r.centerX, r.centerY) && r.area <= rawRect.area * 2.1f
            val overlapsSignificantly = insideRatio >= 0.34f || iou >= 0.24f || centerInside
            // Don't let an oversized frame pull the box massively wider than what the user drew
            val reasonableSize = r.area <= max(rawRect.area * 2.6f, 0.28f)
            overlapsSignificantly && reasonableSize
        }

        if (matched.isNotEmpty()) {
            // Prefer specific elements (barcodes, objects, text) over broad frames if both matched
            val specific = matched.filter { it.source != RegionSource.FRAME }
            val chosen = if (specific.isNotEmpty()) specific else matched
            val union = CropRect.unionAll(chosen.map { it.rect }) ?: rawRect
            val snapped = union
                .padded(padX = 0.024f, padY = 0.020f, bounds = CropRect.FULL)
                .ensureMinSize(minSize = 0.08f, bounds = CropRect.FULL)

            val sources = chosen.map { it.source }.toSet()
            val label = when {
                RegionSource.BARCODE in sources -> "Snapped: Pass / Barcode"
                RegionSource.OBJECT in sources && RegionSource.TEXT in sources -> "Snapped: Subject + Text"
                RegionSource.OBJECT in sources -> "Snapped: Subject"
                RegionSource.FRAME in sources -> "Snapped: Card Frame"
                chosen.size == 1 -> "Snapped: Text Block"
                else -> "Snapped: ${chosen.size} Text Blocks"
            }

            LassoSnapResult(
                rect = snapped,
                badgeLabel = label,
                matchedCount = chosen.size
            )
        } else {
            val gray = buildDownscaledGrayscale(bitmap, maxWidth = 240)
            val contrastSnapped = snapEdgesToContrast(gray, rawRect)
            LassoSnapResult(
                rect = contrastSnapped,
                badgeLabel = "Snapped: Contrast Edges",
                matchedCount = 0
            )
        }
    }

    private fun inferAutoCrop(
        safeBounds: CropRect,
        objects: List<DetectedRegion>,
        textBlocks: List<DetectedRegion>,
        barcodes: List<DetectedRegion>,
        frames: List<DetectedRegion>
    ): Pair<CropRect, String> {
        val allTextLower = textBlocks.joinToString(" ") { it.text }.lowercase()

        // 1. Ticket / Pass (QR or Barcode present)
        if (barcodes.isNotEmpty()) {
            val primaryBarcode = barcodes.maxByOrNull { it.rect.area }!!
            val enclosingFrame = frames
                .filter { it.rect.area in 0.12f..0.88f && primaryBarcode.rect.overlapFractionOfSelf(it.rect) > 0.7f }
                .minByOrNull { it.rect.area }

            if (enclosingFrame != null) {
                return enclosingFrame.rect.padded(0.015f, 0.015f, safeBounds) to "Auto: Ticket / Pass"
            }

            val nearbyText = textBlocks.filter { tb ->
                val verticalGap = verticalDistance(tb.rect, primaryBarcode.rect)
                verticalGap <= 0.26f
            }
            val union = CropRect.unionAll(listOf(primaryBarcode.rect) + nearbyText.map { it.rect })
                ?: primaryBarcode.rect
            val badge = if (PASS_KEYWORDS.any { allTextLower.contains(it) }) {
                "Auto: Ticket / Pass"
            } else {
                "Auto: QR / Barcode"
            }
            return union.padded(0.032f, 0.028f, safeBounds) to badge
        }

        // 2. Product / Shopping (price or shopping signals + visual object or embedded product frame)
        val hasPrice = PRICE_REGEX.containsMatchIn(allTextLower)
        val hasShoppingKeyword = SHOPPING_KEYWORDS.any { allTextLower.contains(it) }
        val visualCandidates = (objects + frames.filter { it.rect.area in 0.10f..0.72f })
            .sortedByDescending { it.rect.area }

        if ((hasPrice || hasShoppingKeyword) && visualCandidates.isNotEmpty()) {
            val heroVisual = visualCandidates.first()
            val productText = textBlocks.filter { tb ->
                val textLower = tb.text.lowercase()
                val isPriceOrTitle = PRICE_REGEX.containsMatchIn(tb.text) ||
                    SHOPPING_KEYWORDS.any { textLower.contains(it) } ||
                    tb.text.length in 6..120
                val nearVisual = verticalDistance(tb.rect, heroVisual.rect) <= 0.24f
                isPriceOrTitle && nearVisual
            }
            val union = CropRect.unionAll(listOf(heroVisual.rect) + productText.map { it.rect })
                ?: heroVisual.rect
            return union.padded(0.028f, 0.024f, safeBounds) to "Auto: Product Card"
        }

        // 3. Receipt / Document / Text Post
        val substantiveText = textBlocks.filter { it.text.trim().length >= 3 }
        val totalTextArea = substantiveText.sumOf { it.rect.area.toDouble() }.toFloat()
        val isReceipt = RECEIPT_KEYWORDS.count { allTextLower.contains(it) } >= 2
        val isTextHeavy = substantiveText.size >= 4 || totalTextArea >= 0.11f

        if (isReceipt && substantiveText.isNotEmpty()) {
            val union = CropRect.unionAll(substantiveText.map { it.rect }) ?: safeBounds
            return union.padded(0.032f, 0.026f, safeBounds) to "Auto: Receipt"
        }

        // 4. Embedded Photo / Meme / Visual Subject (when a strong frame or visual subject dominates)
        val bestFrame = frames
            .filter { it.rect.area in 0.16f..0.82f }
            .maxByOrNull { it.rect.area }
        val bestObject = objects
            .filter { it.rect.area in 0.08f..0.85f }
            .maxByOrNull { it.rect.area }

        if (bestFrame != null && !isTextHeavy) {
            // For memes or social posts, include tight caption text immediately above/below the frame
            val captions = substantiveText.filter { tb ->
                val dist = verticalDistance(tb.rect, bestFrame.rect)
                dist <= 0.09f && tb.rect.width >= bestFrame.rect.width * 0.35f
            }
            val union = CropRect.unionAll(listOf(bestFrame.rect) + captions.map { it.rect }) ?: bestFrame.rect
            val label = if (captions.isNotEmpty()) "Auto: Post / Meme" else "Auto: Embedded Frame"
            return union.padded(0.018f, 0.018f, safeBounds) to label
        }

        if (bestObject != null && !isTextHeavy) {
            return bestObject.rect.padded(0.035f, 0.035f, safeBounds) to "Auto: Main Subject"
        }

        // 5. Document / Post body text
        if (substantiveText.size >= 2) {
            val union = CropRect.unionAll(substantiveText.map { it.rect }) ?: safeBounds
            return union.padded(0.030f, 0.025f, safeBounds) to "Auto: Document"
        }

        if (bestFrame != null) {
            return bestFrame.rect.padded(0.016f, 0.016f, safeBounds) to "Auto: Embedded Frame"
        }

        if (bestObject != null) {
            return bestObject.rect.padded(0.035f, 0.035f, safeBounds) to "Auto: Main Subject"
        }

        // 6. Clean fallback with status/nav bars stripped
        return safeBounds to "Auto: Clean Frame"
    }

    private suspend fun detectObjects(
        bitmap: Bitmap,
        width: Int,
        height: Int
    ): List<DetectedRegion> {
        val options = ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build()
        val detector = ObjectDetection.getClient(options)
        return try {
            val inputImage = InputImage.fromBitmap(bitmap, 0)
            val results = detector.process(inputImage).awaitResult().orEmpty()
            results.mapNotNull { obj ->
                val rect = normalizeRect(obj.boundingBox, width, height) ?: return@mapNotNull null
                val label = obj.labels.maxByOrNull { it.confidence }?.text.orEmpty()
                DetectedRegion(
                    rect = rect,
                    source = RegionSource.OBJECT,
                    label = label
                )
            }
        } catch (_: Exception) {
            emptyList()
        } finally {
            runCatching { detector.close() }
        }
    }

    private suspend fun detectTextBlocks(
        bitmap: Bitmap,
        ocrEngine: MlKitOcrEngine,
        width: Int,
        height: Int
    ): List<DetectedRegion> {
        val visionText = ocrEngine.extractStructuredText(bitmap) ?: return emptyList()
        return visionText.textBlocks.mapNotNull { block ->
            val box = block.boundingBox ?: return@mapNotNull null
            val rect = normalizeRect(box, width, height) ?: return@mapNotNull null
            val cleaned = block.text.trim()
            if (cleaned.isEmpty()) return@mapNotNull null
            DetectedRegion(
                rect = rect,
                source = RegionSource.TEXT,
                text = cleaned
            )
        }
    }

    private suspend fun detectBarcodes(
        bitmap: Bitmap,
        width: Int,
        height: Int
    ): List<DetectedRegion> {
        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
            .build()
        val scanner = BarcodeScanning.getClient(options)
        return try {
            val inputImage = InputImage.fromBitmap(bitmap, 0)
            val barcodes = scanner.process(inputImage).awaitResult().orEmpty()
            barcodes.mapNotNull { code ->
                val box = code.boundingBox ?: return@mapNotNull null
                val rect = normalizeRect(box, width, height) ?: return@mapNotNull null
                DetectedRegion(
                    rect = rect,
                    source = RegionSource.BARCODE,
                    label = "Barcode"
                )
            }
        } catch (_: Exception) {
            emptyList()
        } finally {
            runCatching { scanner.close() }
        }
    }

    private data class GrayImage(
        val width: Int,
        val height: Int,
        val luma: FloatArray
    ) {
        fun at(x: Int, y: Int): Float =
            luma[y.coerceIn(0, height - 1) * width + x.coerceIn(0, width - 1)]
    }

    private fun buildDownscaledGrayscale(bitmap: Bitmap, maxWidth: Int): GrayImage {
        val scale = if (bitmap.width > maxWidth) maxWidth.toFloat() / bitmap.width.toFloat() else 1f
        val w = (bitmap.width * scale).toInt().coerceAtLeast(16)
        val h = (bitmap.height * scale).toInt().coerceAtLeast(16)
        val scaled = if (w != bitmap.width || h != bitmap.height) {
            Bitmap.createScaledBitmap(bitmap, w, h, true)
        } else {
            bitmap
        }
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== bitmap) {
            scaled.recycle()
        }
        val luma = FloatArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            luma[i] = 0.299f * r + 0.587f * g + 0.114f * b
        }
        return GrayImage(w, h, luma)
    }

    /**
     * Strips top status bar and bottom navigation bar on mobile screenshots while leaving
     * standard camera photos intact.
     */
    private fun detectContentSafeBounds(
        gray: GrayImage,
        origWidth: Int,
        origHeight: Int
    ): CropRect {
        val aspect = origHeight.toFloat() / origWidth.toFloat().coerceAtLeast(1f)
        val isPhoneScreenshotLike = aspect >= 1.50f

        var topCrop = 0f
        var bottomCrop = 1f

        val maxTopScan = (gray.height * 0.085f).toInt().coerceAtLeast(4)
        val maxBottomScan = (gray.height * 0.075f).toInt().coerceAtLeast(4)

        // Check if top rows look like a uniform status bar band or transition across a crisp header divider
        var uniformTopRows = 0
        for (y in 0 until maxTopScan) {
            val rowStd = rowVariance(gray, y)
            if (rowStd < 16f) {
                uniformTopRows = y + 1
            } else if (y > (gray.height * 0.025f).toInt()) {
                break
            }
        }
        if (uniformTopRows >= (gray.height * 0.025f).toInt()) {
            topCrop = (uniformTopRows.toFloat() / gray.height.toFloat()).coerceIn(0.03f, 0.08f)
        } else if (isPhoneScreenshotLike) {
            topCrop = 0.045f
        }

        // Check bottom navigation bar band
        var uniformBottomRows = 0
        for (offset in 0 until maxBottomScan) {
            val y = gray.height - 1 - offset
            val rowStd = rowVariance(gray, y)
            if (rowStd < 16f) {
                uniformBottomRows = offset + 1
            } else if (offset > (gray.height * 0.02f).toInt()) {
                break
            }
        }
        if (uniformBottomRows >= (gray.height * 0.02f).toInt()) {
            bottomCrop = (1f - uniformBottomRows.toFloat() / gray.height.toFloat()).coerceIn(0.92f, 0.975f)
        } else if (isPhoneScreenshotLike) {
            bottomCrop = 0.955f
        }

        return CropRect(0f, topCrop, 1f, bottomCrop)
    }

    private fun rowVariance(gray: GrayImage, y: Int): Float {
        val startX = (gray.width * 0.12f).toInt()
        val endX = (gray.width * 0.88f).toInt().coerceAtLeast(startX + 1)
        var sum = 0f
        var count = 0
        for (x in startX until endX) {
            sum += gray.at(x, y)
            count++
        }
        val mean = sum / count.coerceAtLeast(1)
        var diffSum = 0f
        for (x in startX until endX) {
            diffSum += abs(gray.at(x, y) - mean)
        }
        return diffSum / count.coerceAtLeast(1)
    }

    /**
     * Lightweight rectangular card / embedded photo frame detector using horizontal & vertical
     * luminance gradient projections.
     */
    private fun detectEmbeddedFrames(
        gray: GrayImage,
        safeBounds: CropRect
    ): List<DetectedRegion> {
        val minY = (safeBounds.top * gray.height).toInt().coerceIn(2, gray.height - 3)
        val maxY = (safeBounds.bottom * gray.height).toInt().coerceIn(minY + 1, gray.height - 2)
        val minX = 2
        val maxX = gray.width - 2

        val horizEdge = FloatArray(gray.height)
        for (y in minY until maxY) {
            var sum = 0f
            for (x in minX until maxX) {
                sum += abs(gray.at(x, y + 1) - gray.at(x, y - 1))
            }
            horizEdge[y] = sum / (maxX - minX).coerceAtLeast(1)
        }

        val vertEdge = FloatArray(gray.width)
        for (x in minX until maxX) {
            var sum = 0f
            for (y in minY until maxY) {
                sum += abs(gray.at(x + 1, y) - gray.at(x - 1, y))
            }
            vertEdge[x] = sum / (maxY - minY).coerceAtLeast(1)
        }

        val hPeaks = findStrongLinePeaks(horizEdge, minY, maxY, minSpacing = (gray.height * 0.10f).toInt().coerceAtLeast(6))
        val vPeaks = findStrongLinePeaks(vertEdge, minX, maxX, minSpacing = (gray.width * 0.10f).toInt().coerceAtLeast(6))

        if (hPeaks.size < 2) return emptyList()

        val leftBound = vPeaks.firstOrNull()?.takeIf { it < gray.width * 0.35f } ?: 0
        val rightBound = vPeaks.lastOrNull()?.takeIf { it > gray.width * 0.65f } ?: (gray.width - 1)

        val regions = mutableListOf<DetectedRegion>()
        for (i in 0 until hPeaks.size - 1) {
            for (j in i + 1 until hPeaks.size) {
                val top = hPeaks[i].toFloat() / gray.height.toFloat()
                val bottom = hPeaks[j].toFloat() / gray.height.toFloat()
                val heightFrac = bottom - top
                if (heightFrac !in 0.18f..0.82f) continue

                val left = leftBound.toFloat() / gray.width.toFloat()
                val right = rightBound.toFloat() / gray.width.toFloat()
                if (right - left < 0.35f) continue

                val candidate = CropRect(left, top, right, bottom).clamped(safeBounds)
                if (candidate.area in 0.12f..0.85f) {
                    regions += DetectedRegion(
                        rect = candidate,
                        source = RegionSource.FRAME,
                        label = "Frame"
                    )
                }
            }
        }

        // Keep top 4 most distinct frames
        return regions.sortedByDescending { it.rect.area }.take(4)
    }

    private fun findStrongLinePeaks(
        profile: FloatArray,
        start: Int,
        end: Int,
        minSpacing: Int
    ): List<Int> {
        if (end <= start + 2) return emptyList()
        var mean = 0f
        for (i in start until end) mean += profile[i]
        mean /= (end - start).coerceAtLeast(1)
        val threshold = max(14f, mean * 1.85f)

        val rawPeaks = mutableListOf<Pair<Int, Float>>()
        for (i in (start + 1) until (end - 1)) {
            val v = profile[i]
            if (v >= threshold && v >= profile[i - 1] && v >= profile[i + 1]) {
                rawPeaks += i to v
            }
        }

        val selected = mutableListOf<Int>()
        for ((idx, _) in rawPeaks.sortedByDescending { it.second }) {
            if (selected.none { abs(it - idx) < minSpacing }) {
                selected += idx
            }
            if (selected.size >= 6) break
        }
        return selected.sorted()
    }

    /**
     * Snaps each of the 4 edges of [rawRect] within a local search band to the strongest
     * luminance-contrast line (great for circling plain photos or borderless embeds).
     */
    private fun snapEdgesToContrast(gray: GrayImage, rawRect: CropRect): CropRect {
        val x1 = (rawRect.left * gray.width).toInt().coerceIn(2, gray.width - 3)
        val x2 = (rawRect.right * gray.width).toInt().coerceIn(x1 + 2, gray.width - 2)
        val y1 = (rawRect.top * gray.height).toInt().coerceIn(2, gray.height - 3)
        val y2 = (rawRect.bottom * gray.height).toInt().coerceIn(y1 + 2, gray.height - 2)

        val bandX = max(4, (gray.width * 0.065f).toInt())
        val bandY = max(4, (gray.height * 0.065f).toInt())

        val snappedLeft = findBestVerticalEdge(gray, x1, bandX, y1, y2)
        val snappedRight = findBestVerticalEdge(gray, x2, bandX, y1, y2)
        val snappedTop = findBestHorizontalEdge(gray, y1, bandY, x1, x2)
        val snappedBottom = findBestHorizontalEdge(gray, y2, bandY, x1, x2)

        return CropRect(
            left = snappedLeft.toFloat() / gray.width.toFloat(),
            top = snappedTop.toFloat() / gray.height.toFloat(),
            right = snappedRight.toFloat() / gray.width.toFloat(),
            bottom = snappedBottom.toFloat() / gray.height.toFloat()
        ).clamped(CropRect.FULL).ensureMinSize(minSize = 0.08f, bounds = CropRect.FULL)
    }

    private fun findBestVerticalEdge(
        gray: GrayImage,
        targetX: Int,
        band: Int,
        yStart: Int,
        yEnd: Int
    ): Int {
        val fromX = (targetX - band).coerceAtLeast(1)
        val toX = (targetX + band).coerceAtMost(gray.width - 2)
        var bestX = targetX
        var bestScore = 18f // minimum gradient threshold to actually snap
        for (x in fromX..toX) {
            var sum = 0f
            for (y in yStart..yEnd) {
                sum += abs(gray.at(x + 1, y) - gray.at(x - 1, y))
            }
            val avg = sum / (yEnd - yStart + 1).coerceAtLeast(1)
            if (avg > bestScore) {
                bestScore = avg
                bestX = x
            }
        }
        return bestX
    }

    private fun findBestHorizontalEdge(
        gray: GrayImage,
        targetY: Int,
        band: Int,
        xStart: Int,
        xEnd: Int
    ): Int {
        val fromY = (targetY - band).coerceAtLeast(1)
        val toY = (targetY + band).coerceAtMost(gray.height - 2)
        var bestY = targetY
        var bestScore = 18f
        for (y in fromY..toY) {
            var sum = 0f
            for (x in xStart..xEnd) {
                sum += abs(gray.at(x, y + 1) - gray.at(x, y - 1))
            }
            val avg = sum / (xEnd - xStart + 1).coerceAtLeast(1)
            if (avg > bestScore) {
                bestScore = avg
                bestY = y
            }
        }
        return bestY
    }

    private fun isInsideSafeArea(rect: CropRect, safeBounds: CropRect): Boolean {
        val overlap = rect.overlapFractionOfSelf(safeBounds)
        return overlap >= 0.45f
    }

    private fun verticalDistance(a: CropRect, b: CropRect): Float = when {
        a.bottom < b.top -> b.top - a.bottom
        b.bottom < a.top -> a.top - b.bottom
        else -> 0f
    }

    private fun normalizeRect(box: Rect, imgWidth: Int, imgHeight: Int): CropRect? {
        val l = (box.left.toFloat() / imgWidth.toFloat()).coerceIn(0f, 1f)
        val t = (box.top.toFloat() / imgHeight.toFloat()).coerceIn(0f, 1f)
        val r = (box.right.toFloat() / imgWidth.toFloat()).coerceIn(0f, 1f)
        val b = (box.bottom.toFloat() / imgHeight.toFloat()).coerceIn(0f, 1f)
        if (r - l <= 0.005f || b - t <= 0.005f) return null
        return CropRect(l, t, r, b)
    }

    private suspend fun <T> Task<T>.awaitResult(): T? =
        suspendCancellableCoroutine { cont ->
            addOnSuccessListener { result ->
                if (cont.isActive) cont.resume(result)
            }
            addOnFailureListener {
                if (cont.isActive) cont.resume(null)
            }
            addOnCanceledListener {
                if (cont.isActive) cont.resume(null)
            }
        }
}
