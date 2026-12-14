package com.vaultshot.app.domain.crop

import android.graphics.Bitmap
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.vaultshot.app.domain.ai.CloudAiClient
import com.vaultshot.app.domain.ai.CloudAiConfig
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

internal data class OnDeviceCropSignals(
    val letterboxTrimRect: CropRect?,
    val facePortraitRect: CropRect?,
    val faceTightRect: CropRect?,
    val faceUnionRaw: CropRect?,
    val textContentRect: CropRect?,
    val textTightRect: CropRect?,
    val subjectOption: SmartCropOption?,
    val saliencyRect: CropRect?
)

object SmartCropEngine {

    private const val TAG = "SmartCropEngine"
    private const val VISION_MAX_LONG_EDGE_PX = 1024
    private const val VISION_JPEG_QUALITY = 85
    private const val VISION_MAX_OUTPUT_TOKENS = 1024
    private const val GRID_MAX = 1000
    private const val MIN_GRID_SPAN = 100
    private const val MIN_AI_CROP_FRACTION = 0.15f
    private const val MAX_AI_CROP_OPTIONS = 2
    private const val SUBJECT_PAD_FRACTION = 0.10f
    private const val SUBJECT_DISTINCT_IOU_THRESHOLD = 0.86f
    private const val EDGE_THRESHOLD_PCT = 2.0
    private const val SAFETY_BUFFER_PCT = 3.0

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val VISION_SYSTEM_INSTRUCTION = """
        You are a precision photo & screenshot cropper.
        Inspect the image (camera photo, portrait, pet, product, mobile screenshot, tweet/post, receipt, meme, or document) and return 1 or 2 ideal crop rectangles using 0..100 integer percentages ("left", "top", "right", "bottom"), where (0,0) is top-left and (100,100) is bottom-right.

        Rules by image type:
        1. Mobile / Desktop Screenshots, Chats, Social Posts, Receipts, Documents:
           - Trim the top status bar (usually top 3-5%) and bottom navigation/gesture bar (usually bottom 95-98%), plus any empty background margins.
           - Keep full content width (left: 0, right: 100) unless there are solid side borders or a distinct central card/post.
           - NEVER slice a line of text, avatar, button, or UI card in half.
           - If there is a clear main post/card/receipt inside a feed, make "Best Crop" the clean full-width content trim and add a 2nd option "Card Focus" tightly framing just that card/receipt with 2-3% margin.
        2. People, Portraits, Pets, Objects, Food, Products:
           - Keep the entire subject intact with 5-8% breathing room (never clip head, hair, hands, paws, rims, or edges).
           - Make "Best Crop" a balanced, well-composed framing and optionally add a 2nd option "Tight Subject" or "Portrait 4:5" if clearly useful.
        3. Landscapes, Games, Wallpapers, Artwork:
           - Trim any black/white letterbox bars or HUD clutter and frame the strongest focal region.

        Output ONLY raw valid JSON (no markdown fences, no explanation):
        {"crops": [{"label": "Best Crop", "left": 0, "top": 4, "right": 100, "bottom": 96}]}

        Constraints:
        - First item MUST be labeled "Best Crop".
        - Optional 2nd item must be genuinely distinct and use a 1-3 word label ("Tight Subject", "Card Focus", "Portrait 4:5", "16:9 Wide").
        - All coordinates must satisfy 0 <= left < right <= 100, 0 <= top < bottom <= 100, (right - left) >= 15, (bottom - top) >= 15.
    """.trimIndent()

    suspend fun analyze(
        bitmap: Bitmap,
        cloudAiClient: CloudAiClient,
        cloudAiConfig: CloudAiConfig,
        isOnline: Boolean
    ): SmartCropAnalysis {
        var fallbackNote: String? = null

        if (cloudAiConfig.isConfigured && isOnline) {
            val (visionOutcome, signals) = coroutineScope {
                val visionDeferred = async {
                    val jpegBytes = withContext(Dispatchers.Default) {
                        CloudAiClient.encodeBitmapToJpeg(
                            bitmap = bitmap,
                            maxDimensionPx = VISION_MAX_LONG_EDGE_PX,
                            quality = VISION_JPEG_QUALITY
                        )
                    }
                    if (jpegBytes == null) {
                        null to null
                    } else {
                        val aiResult = cloudAiClient.completeMultimodalJson(
                            config = cloudAiConfig,
                            systemInstruction = VISION_SYSTEM_INSTRUCTION,
                            prompt = "Image dimensions: ${bitmap.width}x${bitmap.height}px. Return strict JSON {\"crops\": [{\"label\": \"Best Crop\", \"left\": ..., \"top\": ..., \"right\": ..., \"bottom\": ...}]} with 0..100 percentages.",
                            jpegBytes = jpegBytes,
                            maxOutputTokens = VISION_MAX_OUTPUT_TOKENS,
                            disableThinking = true
                        )
                        val parsedOptions = aiResult.getOrNull()?.let { raw ->
                            runCatching { parseVisionCropsJson(raw) }
                                .onFailure { Log.w(TAG, "Vision AI crop JSON parse failed: ${it.message}") }
                                .getOrNull()
                        }
                        parsedOptions to aiResult
                    }
                }
                val signalsDeferred = async {
                    detectOnDeviceSignals(bitmap)
                }
                visionDeferred.await() to signalsDeferred.await()
            }

            val (parsedOptions, aiResult) = visionOutcome

            if (!parsedOptions.isNullOrEmpty()) {
                val guardedOptions = parsedOptions.mapIndexed { idx, opt ->
                    if (idx == 0) {
                        val guarded = applyFaceAndTextGuardrails(
                            cropRect = opt.rect,
                            faceUnion = signals.faceUnionRaw,
                            textUnion = signals.textContentRect
                        )
                        opt.copy(
                            rect = guarded,
                            box0To1000 = rectToBox1000(guarded)
                        )
                    } else {
                        opt
                    }
                }
                val merged = mergeVisionWithOnDeviceOptions(guardedOptions, signals)
                return SmartCropAnalysis(
                    options = merged,
                    usedVisionAi = true,
                    engineLabel = "${cloudAiConfig.providerDisplayLabel} Vision"
                )
            }

            if (aiResult != null) {
                val errDetail = aiResult.exceptionOrNull()?.message
                    ?.substringAfter(':')
                    ?.trim()
                    ?.take(44)
                fallbackNote = if (!errDetail.isNullOrBlank()) {
                    "Vision AI fallback ($errDetail) — smart on-device crop"
                } else {
                    "Vision AI unavailable — smart on-device crop"
                }
            }

            return buildOnDeviceAnalysis(
                bitmap = bitmap,
                signals = signals,
                fallbackNote = fallbackNote
            )
        }

        if (cloudAiConfig.isConfigured && !isOnline) {
            fallbackNote = "Offline — using smart on-device crop"
        }

        val signals = detectOnDeviceSignals(bitmap)
        return buildOnDeviceAnalysis(
            bitmap = bitmap,
            signals = signals,
            fallbackNote = fallbackNote
        )
    }

    private suspend fun detectOnDeviceSignals(source: Bitmap): OnDeviceCropSignals =
        withContext(Dispatchers.Default) {
            val longest = max(source.width, source.height).coerceAtLeast(1)
            val scaled: Bitmap? = if (longest > VISION_MAX_LONG_EDGE_PX) {
                val scale = VISION_MAX_LONG_EDGE_PX.toFloat() / longest.toFloat()
                Bitmap.createScaledBitmap(
                    source,
                    (source.width * scale).roundToInt().coerceAtLeast(1),
                    (source.height * scale).roundToInt().coerceAtLeast(1),
                    true
                )
            } else {
                null
            }
            val target = scaled ?: source
            try {
                coroutineScope {
                    val letterboxDeferred = async { detectLetterboxAndSystemBars(target) }
                    val facesDeferred = async { detectFacesWithMlKit(target) }
                    val textDeferred = async { detectTextContentWithMlKit(target) }
                    val subjectDeferred = async { detectSubjectCropWithMlKit(target) }
                    val saliencyDeferred = async { computeSaliencyCrop(target) }

                    val (facePortrait, faceTight, faceRaw) = facesDeferred.await()
                    val (textContent, textTight) = textDeferred.await()

                    OnDeviceCropSignals(
                        letterboxTrimRect = letterboxDeferred.await(),
                        facePortraitRect = facePortrait,
                        faceTightRect = faceTight,
                        faceUnionRaw = faceRaw,
                        textContentRect = textContent,
                        textTightRect = textTight,
                        subjectOption = subjectDeferred.await(),
                        saliencyRect = saliencyDeferred.await()
                    )
                }
            } finally {
                if (scaled != null && scaled !== source && !scaled.isRecycled) {
                    scaled.recycle()
                }
            }
        }

    private fun buildOnDeviceAnalysis(
        bitmap: Bitmap,
        signals: OnDeviceCropSignals,
        fallbackNote: String?
    ): SmartCropAnalysis {
        val options = mutableListOf<SmartCropOption>()
        var engineLabel = "Smart On-Device"

        fun addOptionIfDistinct(id: String, label: String, rect: CropRect?) {
            if (rect == null) return
            val clean = rect.clamped(CropRect.FULL).ensureMinSize(0.12f, CropRect.FULL)
            if (clean.area > 0.96f) return
            if (options.any { it.rect.iou(clean) > 0.85f }) return
            val finalLabel = if (options.isEmpty()) "Best Crop" else label
            options += SmartCropOption(
                id = id,
                label = finalLabel,
                rect = clean,
                box0To1000 = rectToBox1000(clean)
            )
        }

        val hasFaces = signals.facePortraitRect != null
        val hasText = signals.textContentRect != null
        val hasSubject = signals.subjectOption != null
        val hasLetterbox = signals.letterboxTrimRect != null

        when {
            hasFaces -> {
                engineLabel = "Smart Portrait"
                val primary = if (hasText && signals.textContentRect!!.area < 0.78f) {
                    signals.facePortraitRect!!.unionWith(signals.textContentRect)
                } else {
                    signals.facePortraitRect!!
                }
                addOptionIfDistinct("ondevice_portrait", "Best Crop", primary)
                addOptionIfDistinct("ondevice_face_tight", "Tight Portrait", signals.faceTightRect)
                if (hasText) {
                    addOptionIfDistinct("ondevice_text_ui", "Content", signals.textContentRect)
                }
            }

            hasText -> {
                engineLabel = "Smart Content"
                val trimmed = signals.letterboxTrimRect?.let { lb ->
                    CropRect(
                        left = max(lb.left, signals.textContentRect!!.left),
                        top = max(lb.top, signals.textContentRect.top),
                        right = min(lb.right, signals.textContentRect.right),
                        bottom = min(lb.bottom, signals.textContentRect.bottom)
                    ).takeIf { it.width >= 0.25f && it.height >= 0.20f } ?: signals.textContentRect
                } ?: signals.textContentRect!!
                addOptionIfDistinct("ondevice_content", "Best Crop", trimmed)
                addOptionIfDistinct("ondevice_text_tight", "Tight Text", signals.textTightRect)
                if (hasSubject) {
                    addOptionIfDistinct("mlkit_subject", "Subject", signals.subjectOption!!.rect)
                }
            }

            hasSubject -> {
                engineLabel = "ML Kit Subject"
                val subjRect = signals.subjectOption!!.rect
                addOptionIfDistinct("mlkit_subject", "Best Crop", subjRect)
                val tight = subjRect.padded(-subjRect.width * 0.07f, -subjRect.height * 0.07f)
                addOptionIfDistinct("mlkit_subject_tight", "Tight Subject", tight)
                addOptionIfDistinct("ondevice_letterbox", "Trim Borders", signals.letterboxTrimRect)
            }

            hasLetterbox -> {
                engineLabel = "Smart Border Trim"
                addOptionIfDistinct("ondevice_letterbox", "Best Crop", signals.letterboxTrimRect)
                addOptionIfDistinct("ondevice_saliency", "Focal Crop", signals.saliencyRect)
            }

            else -> {
                engineLabel = "Smart Composition"
                val focal = signals.saliencyRect ?: CropRect(0.08f, 0.08f, 0.92f, 0.92f)
                addOptionIfDistinct("ondevice_saliency", "Best Crop", focal)
                val imgAspect = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1).toFloat()
                val altRatio = if (imgAspect >= 1f) 4f / 5f else 16f / 9f
                val altLabel = if (imgAspect >= 1f) "Portrait 4:5" else "16:9 Wide"
                val ratioRect = focal.fitAspectAround(
                    targetAspect = altRatio,
                    imageAspect = imgAspect,
                    anchorX = focal.centerX,
                    anchorY = focal.centerY
                )
                addOptionIfDistinct("ondevice_ratio_alt", altLabel, ratioRect)
            }
        }

        if (options.isEmpty()) {
            options += SmartCropOption(
                id = "full_frame",
                label = "Full Frame",
                rect = CropRect.FULL,
                box0To1000 = listOf(0, 0, GRID_MAX, GRID_MAX)
            )
            engineLabel = if (fallbackNote != null) "Offline Fallback" else "On-Device Ready"
        }

        return SmartCropAnalysis(
            options = options.take(3),
            usedVisionAi = false,
            engineLabel = engineLabel,
            fallbackNote = fallbackNote
        )
    }

    private fun mergeVisionWithOnDeviceOptions(
        visionOptions: List<SmartCropOption>,
        signals: OnDeviceCropSignals
    ): List<SmartCropOption> {
        val merged = visionOptions.toMutableList()

        fun appendIfDistinct(id: String, label: String, rect: CropRect?) {
            if (rect == null || merged.size >= 3) return
            if (rect.area > 0.95f || rect.width < 0.14f || rect.height < 0.14f) return
            val isDistinct = merged.none { it.rect.iou(rect) > SUBJECT_DISTINCT_IOU_THRESHOLD }
            if (isDistinct) {
                merged += SmartCropOption(
                    id = id,
                    label = label,
                    rect = rect,
                    box0To1000 = rectToBox1000(rect)
                )
            }
        }

        appendIfDistinct("mlkit_subject", "Subject", signals.subjectOption?.rect)
        appendIfDistinct("mlkit_portrait", "Portrait", signals.facePortraitRect)
        appendIfDistinct("mlkit_text_ui", "Text & UI", signals.textContentRect)
        return merged
    }

    internal fun applyFaceAndTextGuardrails(
        cropRect: CropRect,
        faceUnion: CropRect?,
        textUnion: CropRect?
    ): CropRect {
        var result = cropRect

        if (faceUnion != null && faceUnion.area > 0.004f) {
            val paddedFace = faceUnion.padded(
                padX = faceUnion.width * 0.22f,
                padY = faceUnion.height * 0.35f
            )
            if (result.intersectionArea(paddedFace) > paddedFace.area * 0.35f) {
                val expandLeft = if (result.left > paddedFace.left && result.left - paddedFace.left < 0.16f) paddedFace.left else result.left
                val expandTop = if (result.top > paddedFace.top && result.top - paddedFace.top < 0.18f) paddedFace.top else result.top
                val expandRight = if (result.right < paddedFace.right && paddedFace.right - result.right < 0.16f) paddedFace.right else result.right
                val expandBottom = if (result.bottom < paddedFace.bottom && paddedFace.bottom - result.bottom < 0.18f) paddedFace.bottom else result.bottom
                result = CropRect(expandLeft, expandTop, expandRight, expandBottom).clamped(CropRect.FULL)
            }
        }

        if (textUnion != null && textUnion.area in 0.04f..0.92f) {
            if (result.intersectionArea(textUnion) > textUnion.area * 0.55f) {
                val expandLeft = if (result.left > textUnion.left && result.left - textUnion.left < 0.08f) textUnion.left else result.left
                val expandTop = if (result.top > textUnion.top && result.top - textUnion.top < 0.08f) textUnion.top else result.top
                val expandRight = if (result.right < textUnion.right && textUnion.right - result.right < 0.08f) textUnion.right else result.right
                val expandBottom = if (result.bottom < textUnion.bottom && textUnion.bottom - result.bottom < 0.08f) textUnion.bottom else result.bottom
                result = CropRect(expandLeft, expandTop, expandRight, expandBottom).clamped(CropRect.FULL)
            }
        }

        return result
    }

    internal fun detectLetterboxAndSystemBars(bitmap: Bitmap): CropRect? {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 32 || h < 32) return null

        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        return detectLetterboxAndSystemBarsFromPixels(pixels, w, h)
    }

    internal fun detectLetterboxAndSystemBarsFromPixels(
        pixels: IntArray,
        w: Int,
        h: Int
    ): CropRect? {
        if (w < 32 || h < 32 || pixels.size < w * h) return null

        fun rowStats(y: Int): DoubleArray {
            val step = max(1, w / 64)
            var sumR = 0.0
            var sumG = 0.0
            var sumB = 0.0
            var sumSqR = 0.0
            var sumSqG = 0.0
            var sumSqB = 0.0
            var count = 0
            val rowOff = y * w
            var x = 0
            while (x < w) {
                val px = pixels[rowOff + x]
                val r = ((px shr 16) and 0xFF).toDouble()
                val g = ((px shr 8) and 0xFF).toDouble()
                val b = (px and 0xFF).toDouble()
                sumR += r; sumG += g; sumB += b
                sumSqR += r * r; sumSqG += g * g; sumSqB += b * b
                count++
                x += step
            }
            val n = count.coerceAtLeast(1).toDouble()
            val meanR = sumR / n
            val meanG = sumG / n
            val meanB = sumB / n
            val stdR = sqrt(max(0.0, sumSqR / n - meanR * meanR))
            val stdG = sqrt(max(0.0, sumSqG / n - meanG * meanG))
            val stdB = sqrt(max(0.0, sumSqB / n - meanB * meanB))
            return doubleArrayOf(meanR, meanG, meanB, max(stdR, max(stdG, stdB)))
        }

        fun colStats(x: Int): DoubleArray {
            val step = max(1, h / 64)
            var sumR = 0.0
            var sumG = 0.0
            var sumB = 0.0
            var sumSqR = 0.0
            var sumSqG = 0.0
            var sumSqB = 0.0
            var count = 0
            var y = 0
            while (y < h) {
                val px = pixels[y * w + x]
                val r = ((px shr 16) and 0xFF).toDouble()
                val g = ((px shr 8) and 0xFF).toDouble()
                val b = (px and 0xFF).toDouble()
                sumR += r; sumG += g; sumB += b
                sumSqR += r * r; sumSqG += g * g; sumSqB += b * b
                count++
                y += step
            }
            val n = count.coerceAtLeast(1).toDouble()
            val meanR = sumR / n
            val meanG = sumG / n
            val meanB = sumB / n
            val stdR = sqrt(max(0.0, sumSqR / n - meanR * meanR))
            val stdG = sqrt(max(0.0, sumSqG / n - meanG * meanG))
            val stdB = sqrt(max(0.0, sumSqB / n - meanB * meanB))
            return doubleArrayOf(meanR, meanG, meanB, max(stdR, max(stdG, stdB)))
        }

        fun colorDist(a: DoubleArray, b: DoubleArray): Double {
            val dr = a[0] - b[0]
            val dg = a[1] - b[1]
            val db = a[2] - b[2]
            return sqrt(dr * dr + dg * dg + db * db)
        }

        val maxTopScan = (h * 0.28f).toInt()
        val minBottomScan = (h * 0.72f).toInt()
        val maxLeftScan = (w * 0.24f).toInt()
        val minRightScan = (w * 0.76f).toInt()

        var topCut = 0
        val topRef = rowStats(0)
        if (topRef[3] < 8.5) {
            for (y in 0 until maxTopScan) {
                val st = rowStats(y)
                if (st[3] < 8.5 && colorDist(st, topRef) < 15.0) {
                    topCut = y + 1
                } else {
                    break
                }
            }
        }

        var bottomCut = h
        val bottomRef = rowStats(h - 1)
        if (bottomRef[3] < 8.5) {
            for (y in (h - 1) downTo minBottomScan) {
                val st = rowStats(y)
                if (st[3] < 8.5 && colorDist(st, bottomRef) < 15.0) {
                    bottomCut = y
                } else {
                    break
                }
            }
        }

        var leftCut = 0
        val leftRef = colStats(0)
        if (leftRef[3] < 8.5) {
            for (x in 0 until maxLeftScan) {
                val st = colStats(x)
                if (st[3] < 8.5 && colorDist(st, leftRef) < 15.0) {
                    leftCut = x + 1
                } else {
                    break
                }
            }
        }

        var rightCut = w
        val rightRef = colStats(w - 1)
        if (rightRef[3] < 8.5) {
            for (x in (w - 1) downTo minRightScan) {
                val st = colStats(x)
                if (st[3] < 8.5 && colorDist(st, rightRef) < 15.0) {
                    rightCut = x
                } else {
                    break
                }
            }
        }

        val aspect = h.toFloat() / w.toFloat()
        if (aspect >= 1.78f) {
            if (topCut < (h * 0.025f).toInt()) {
                val statusRow = rowStats((h * 0.018f).toInt().coerceIn(0, h - 1))
                if (statusRow[3] < 26.0) {
                    topCut = max(topCut, (h * 0.036f).toInt())
                }
            }
            if (bottomCut > (h * 0.975f).toInt()) {
                val navRow = rowStats((h * 0.985f).toInt().coerceIn(0, h - 1))
                if (navRow[3] < 18.0) {
                    bottomCut = min(bottomCut, (h * 0.972f).toInt())
                }
            }
        }

        val leftNorm = (leftCut.toFloat() / w.toFloat()).coerceIn(0f, 0.30f)
        val topNorm = (topCut.toFloat() / h.toFloat()).coerceIn(0f, 0.32f)
        val rightNorm = (rightCut.toFloat() / w.toFloat()).coerceIn(0.70f, 1f)
        val bottomNorm = (bottomCut.toFloat() / h.toFloat()).coerceIn(0.68f, 1f)

        val rect = CropRect(leftNorm, topNorm, rightNorm, bottomNorm).clamped(CropRect.FULL)
        if (rect.area > 0.975f || rect.width < 0.30f || rect.height < 0.30f) {
            return null
        }
        return rect
    }

    internal fun computeSaliencyCrop(bitmap: Bitmap): CropRect? {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 32 || h < 32) return null

        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        return computeSaliencyCropFromPixels(pixels, w, h)
    }

    internal fun computeSaliencyCropFromPixels(
        pixels: IntArray,
        w: Int,
        h: Int
    ): CropRect? {
        if (w < 32 || h < 32 || pixels.size < w * h) return null

        val gw = 48
        val gh = 48
        val luma = FloatArray(gw * gh)
        val borderR = ArrayList<Float>(gw * 4)
        val borderG = ArrayList<Float>(gw * 4)
        val borderB = ArrayList<Float>(gw * 4)

        val rGrid = FloatArray(gw * gh)
        val gGrid = FloatArray(gw * gh)
        val bGrid = FloatArray(gw * gh)

        for (gy in 0 until gh) {
            val sy = ((gy + 0.5f) * h / gh).toInt().coerceIn(0, h - 1)
            val rowOff = sy * w
            for (gx in 0 until gw) {
                val sx = ((gx + 0.5f) * w / gw).toInt().coerceIn(0, w - 1)
                val px = pixels[rowOff + sx]
                val r = ((px shr 16) and 0xFF).toFloat()
                val g = ((px shr 8) and 0xFF).toFloat()
                val b = (px and 0xFF).toFloat()
                val idx = gy * gw + gx
                rGrid[idx] = r
                gGrid[idx] = g
                bGrid[idx] = b
                luma[idx] = 0.299f * r + 0.587f * g + 0.114f * b
                if (gy == 0 || gy == gh - 1 || gx == 0 || gx == gw - 1) {
                    borderR.add(r)
                    borderG.add(g)
                    borderB.add(b)
                }
            }
        }

        val meanBorderR = borderR.average().toFloat()
        val meanBorderG = borderG.average().toFloat()
        val meanBorderB = borderB.average().toFloat()

        val energy = FloatArray(gw * gh)
        var totalEnergy = 0f

        for (gy in 1 until gh - 1) {
            for (gx in 1 until gw - 1) {
                val idx = gy * gw + gx
                val dx = abs(luma[idx + 1] - luma[idx - 1])
                val dy = abs(luma[idx + gw] - luma[idx - gw])
                val grad = dx + dy
                val colorContrast = (
                    abs(rGrid[idx] - meanBorderR) +
                        abs(gGrid[idx] - meanBorderG) +
                        abs(bGrid[idx] - meanBorderB)
                    ) * 0.35f
                val e = grad + colorContrast
                energy[idx] = e
                totalEnergy += e
            }
        }

        if (totalEnergy <= 1e-3f) return null

        val rowEnergy = FloatArray(gh)
        val colEnergy = FloatArray(gw)
        for (gy in 0 until gh) {
            var s = 0f
            for (gx in 0 until gw) {
                val v = energy[gy * gw + gx]
                s += v
                colEnergy[gx] += v
            }
            rowEnergy[gy] = s
        }

        val trimTarget = totalEnergy * 0.08f
        var accTop = 0f
        var topIdx = 0
        while (topIdx < gh - 1 && accTop + rowEnergy[topIdx] < trimTarget) {
            accTop += rowEnergy[topIdx]
            topIdx++
        }

        var accBottom = 0f
        var bottomIdx = gh - 1
        while (bottomIdx > topIdx && accBottom + rowEnergy[bottomIdx] < trimTarget) {
            accBottom += rowEnergy[bottomIdx]
            bottomIdx--
        }

        var accLeft = 0f
        var leftIdx = 0
        while (leftIdx < gw - 1 && accLeft + colEnergy[leftIdx] < trimTarget) {
            accLeft += colEnergy[leftIdx]
            leftIdx++
        }

        var accRight = 0f
        var rightIdx = gw - 1
        while (rightIdx > leftIdx && accRight + colEnergy[rightIdx] < trimTarget) {
            accRight += colEnergy[rightIdx]
            rightIdx--
        }

        val rawRect = CropRect(
            left = (leftIdx.toFloat() / gw.toFloat()).coerceIn(0f, 0.45f),
            top = (topIdx.toFloat() / gh.toFloat()).coerceIn(0f, 0.45f),
            right = ((rightIdx + 1).toFloat() / gw.toFloat()).coerceIn(0.55f, 1f),
            bottom = ((bottomIdx + 1).toFloat() / gh.toFloat()).coerceIn(0.55f, 1f)
        ).padded(0.06f, 0.06f, CropRect.FULL)

        if (rawRect.width < 0.25f || rawRect.height < 0.25f || rawRect.area > 0.94f) {
            return null
        }
        return rawRect
    }

    private suspend fun detectFacesWithMlKit(target: Bitmap): Triple<CropRect?, CropRect?, CropRect?> {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setMinFaceSize(0.08f)
            .build()
        val detector = FaceDetection.getClient(options)
        return try {
            val inputImage = InputImage.fromBitmap(target, 0)
            val faces = suspendCancellableCoroutine { cont ->
                detector.process(inputImage)
                    .addOnSuccessListener { res -> if (cont.isActive) cont.resume(res) }
                    .addOnFailureListener { err -> if (cont.isActive) cont.resumeWithException(err) }
            }
            if (faces.isEmpty()) return Triple(null, null, null)

            val w = target.width.toFloat().coerceAtLeast(1f)
            val h = target.height.toFloat().coerceAtLeast(1f)
            var minL = 1f
            var minT = 1f
            var maxR = 0f
            var maxB = 0f

            for (face in faces) {
                val b = face.boundingBox
                minL = min(minL, (b.left / w).coerceIn(0f, 1f))
                minT = min(minT, (b.top / h).coerceIn(0f, 1f))
                maxR = max(maxR, (b.right / w).coerceIn(0f, 1f))
                maxB = max(maxB, (b.bottom / h).coerceIn(0f, 1f))
            }

            if (maxR <= minL || maxB <= minT) return Triple(null, null, null)
            val rawUnion = CropRect(minL, minT, maxR, maxB)
            val fw = rawUnion.width
            val fh = rawUnion.height

            val portrait = CropRect(
                left = (rawUnion.left - fw * 0.45f).coerceIn(0f, 1f),
                top = (rawUnion.top - fh * 0.55f).coerceIn(0f, 1f),
                right = (rawUnion.right + fw * 0.45f).coerceIn(0f, 1f),
                bottom = (rawUnion.bottom + fh * 0.75f).coerceIn(0f, 1f)
            ).ensureMinSize(0.22f, CropRect.FULL)

            val tight = CropRect(
                left = (rawUnion.left - fw * 0.25f).coerceIn(0f, 1f),
                top = (rawUnion.top - fh * 0.35f).coerceIn(0f, 1f),
                right = (rawUnion.right + fw * 0.25f).coerceIn(0f, 1f),
                bottom = (rawUnion.bottom + fh * 0.35f).coerceIn(0f, 1f)
            ).ensureMinSize(0.18f, CropRect.FULL)

            Triple(portrait, tight, rawUnion)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "ML Kit Face Detection failed: ${e.message}")
            Triple(null, null, null)
        } finally {
            runCatching { detector.close() }
        }
    }

    private suspend fun detectTextContentWithMlKit(target: Bitmap): Pair<CropRect?, CropRect?> {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            val inputImage = InputImage.fromBitmap(target, 0)
            val visionText = suspendCancellableCoroutine { cont ->
                recognizer.process(inputImage)
                    .addOnSuccessListener { res -> if (cont.isActive) cont.resume(res) }
                    .addOnFailureListener { err -> if (cont.isActive) cont.resumeWithException(err) }
            }
            val blocks = visionText.textBlocks
            if (blocks.isEmpty()) return null to null

            val w = target.width.toFloat().coerceAtLeast(1f)
            val h = target.height.toFloat().coerceAtLeast(1f)
            val contentBoxes = ArrayList<CropRect>(blocks.size)

            for (block in blocks) {
                val box = block.boundingBox ?: continue
                val l = (box.left / w).coerceIn(0f, 1f)
                val t = (box.top / h).coerceIn(0f, 1f)
                val r = (box.right / w).coerceIn(0f, 1f)
                val b = (box.bottom / h).coerceIn(0f, 1f)
                if (r <= l || b <= t) continue
                val boxH = b - t
                val isTopStatusBarChrome = b < 0.044f && boxH < 0.032f
                val isBottomNavChrome = t > 0.956f && boxH < 0.032f
                if (!isTopStatusBarChrome && !isBottomNavChrome) {
                    contentBoxes.add(CropRect(l, t, r, b))
                }
            }

            if (contentBoxes.isEmpty()) return null to null

            var union = contentBoxes[0]
            for (i in 1 until contentBoxes.size) {
                union = union.unionWith(contentBoxes[i])
            }

            val keepFullWidth = union.width > 0.84f
            val paddedContent = CropRect(
                left = if (keepFullWidth) 0f else (union.left - 0.04f).coerceIn(0f, 1f),
                top = (union.top - 0.03f).coerceIn(0f, 1f),
                right = if (keepFullWidth) 1f else (union.right + 0.04f).coerceIn(0f, 1f),
                bottom = (union.bottom + 0.03f).coerceIn(0f, 1f)
            ).ensureMinSize(0.18f, CropRect.FULL)

            val tightText = union.padded(0.02f, 0.018f, CropRect.FULL)
                .ensureMinSize(0.15f, CropRect.FULL)

            val validContent = paddedContent.takeIf { it.area <= 0.96f }
            val validTight = tightText.takeIf { it.area <= 0.92f }
            validContent to validTight
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "ML Kit Text Recognition failed: ${e.message}")
            null to null
        } finally {
            runCatching { recognizer.close() }
        }
    }

    private suspend fun detectSubjectCropWithMlKit(target: Bitmap): SmartCropOption? {
        val options = SubjectSegmenterOptions.Builder()
            .enableForegroundConfidenceMask()
            .build()
        val segmenter = SubjectSegmentation.getClient(options)

        return try {
            val inputImage = InputImage.fromBitmap(target, 0)
            val segResult = suspendCancellableCoroutine { cont ->
                segmenter.process(inputImage)
                    .addOnSuccessListener { res ->
                        if (cont.isActive) cont.resume(res)
                    }
                    .addOnFailureListener { err ->
                        if (cont.isActive) cont.resumeWithException(err)
                    }
            }
            val mask = segResult.foregroundConfidenceMask ?: return null
            mask.rewind()
            val w = target.width
            val h = target.height
            val total = w * h
            if (total <= 0) return null

            val conf = FloatArray(total)
            mask.get(conf, 0, minOf(total, mask.remaining()))

            val bounds = extractSubjectBoundsFromMask(conf, w, h, threshold = 0.50f)
                ?: extractSubjectBoundsFromMask(conf, w, h, threshold = 0.35f)
                ?: return null

            val padX = bounds.width * SUBJECT_PAD_FRACTION
            val padY = bounds.height * SUBJECT_PAD_FRACTION
            val padded = bounds.padded(padX, padY, CropRect.FULL)
            val gridBox = validateAndClampBox(
                rawYMin = (padded.top * GRID_MAX).roundToInt(),
                rawXMin = (padded.left * GRID_MAX).roundToInt(),
                rawYMax = (padded.bottom * GRID_MAX).roundToInt(),
                rawXMax = (padded.right * GRID_MAX).roundToInt()
            ) ?: return null

            val finalRect = CropRect(
                left = gridBox[1] / 1000f,
                top = gridBox[0] / 1000f,
                right = gridBox[3] / 1000f,
                bottom = gridBox[2] / 1000f
            )

            SmartCropOption(
                id = "mlkit_subject",
                label = "Best Crop",
                rect = finalRect,
                box0To1000 = gridBox
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "ML Kit Subject Segmentation failed: ${e.message}")
            null
        } finally {
            runCatching { segmenter.close() }
        }
    }

    internal fun extractSubjectBoundsFromMask(
        confidence: FloatArray,
        width: Int,
        height: Int,
        threshold: Float
    ): CropRect? {
        if (width <= 0 || height <= 0 || confidence.size < width * height) return null
        val rowCounts = IntArray(height)
        val colCounts = IntArray(width)
        var fgCount = 0

        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                if (confidence[rowOffset + x] >= threshold) {
                    fgCount++
                    rowCounts[y]++
                    colCounts[x]++
                }
            }
        }

        val total = width * height
        val fgRatio = fgCount.toFloat() / total.toFloat()
        if (fgCount < 48 || fgRatio < 0.008f) {
            return null
        }

        val minRowPixels = max(2, (width * 0.012f).toInt())
        val minColPixels = max(2, (height * 0.012f).toInt())

        var minY = 0
        while (minY < height && rowCounts[minY] < minRowPixels) minY++
        var maxY = height - 1
        while (maxY > minY && rowCounts[maxY] < minRowPixels) maxY--

        var minX = 0
        while (minX < width && colCounts[minX] < minColPixels) minX++
        var maxX = width - 1
        while (maxX > minX && colCounts[maxX] < minColPixels) maxX--

        if (maxX <= minX || maxY <= minY) return null

        val rect = CropRect(
            left = minX.toFloat() / width.toFloat(),
            top = minY.toFloat() / height.toFloat(),
            right = (maxX + 1).toFloat() / width.toFloat(),
            bottom = (maxY + 1).toFloat() / height.toFloat()
        ).clamped(CropRect.FULL)

        if (rect.area > 0.94f) return null
        return rect
    }

    internal fun mergeVisionAndSubjectOptions(
        parsedOptions: List<SmartCropOption>,
        subjectOption: SmartCropOption?
    ): List<SmartCropOption> {
        if (subjectOption == null) return parsedOptions
        val isDistinct = parsedOptions.none { it.rect.iou(subjectOption.rect) > 0.88f }
        return if (isDistinct) {
            parsedOptions + subjectOption.copy(id = "mlkit_subject", label = "Subject")
        } else {
            parsedOptions
        }
    }

    internal fun parseVisionCropsJson(rawJson: String): List<SmartCropOption> {
        val cleaned = stripCodeFences(rawJson)
        val root = parseJsonElementLeniently(cleaned)
        val arr: JsonArray = when (root) {
            is JsonArray -> root
            is JsonObject -> {
                (root["crops"] as? JsonArray)
                    ?: (root["options"] as? JsonArray)
                    ?: (root["regions"] as? JsonArray)
                    ?: (root["items"] as? JsonArray)
                    ?: root.values.firstOrNull { it is JsonArray } as? JsonArray
                    ?: throw SerializationException("Expected JSON object with 'crops' array.")
            }
            else -> throw SerializationException("Expected JSON object or array for Smart Crop.")
        }

        val results = mutableListOf<SmartCropOption>()
        for (el in arr) {
            if (results.size >= MAX_AI_CROP_OPTIONS) break
            val obj = el as? JsonObject ?: continue

            val rawLeft = (obj["left"] as? JsonPrimitive)?.doubleOrNull
            val rawTop = (obj["top"] as? JsonPrimitive)?.doubleOrNull
            val rawRight = (obj["right"] as? JsonPrimitive)?.doubleOrNull
            val rawBottom = (obj["bottom"] as? JsonPrimitive)?.doubleOrNull
            if (rawLeft == null || rawTop == null || rawRight == null || rawBottom == null) {
                continue
            }

            val rawCoords = listOf(rawLeft, rawTop, rawRight, rawBottom)
            val looksNormalized01 = rawCoords.all { it in 0.0..1.0 } &&
                rawCoords.any { it > 0.0 && it < 1.0 }
            val scale = if (looksNormalized01) 100.0 else 1.0

            val scaledLeft = rawLeft * scale
            val scaledTop = rawTop * scale
            val scaledRight = rawRight * scale
            val scaledBottom = rawBottom * scale
            if (!scaledLeft.isFinite() || !scaledTop.isFinite() || !scaledRight.isFinite() || !scaledBottom.isFinite()) {
                continue
            }
            val clampedLeft = scaledLeft.coerceIn(0.0, 100.0)
            val clampedTop = scaledTop.coerceIn(0.0, 100.0)
            val clampedRight = scaledRight.coerceIn(0.0, 100.0)
            val clampedBottom = scaledBottom.coerceIn(0.0, 100.0)
            if (clampedLeft >= clampedRight || clampedTop >= clampedBottom) {
                continue
            }

            val buffered = applySafetyBuffer(
                leftPct = clampedLeft,
                topPct = clampedTop,
                rightPct = clampedRight,
                bottomPct = clampedBottom
            )

            val rect = validateAndClampPercentRect(
                rawLeft = buffered[0],
                rawTop = buffered[1],
                rawRight = buffered[2],
                rawBottom = buffered[3]
            ) ?: continue

            if (results.any { it.rect.iou(rect) > 0.96f }) continue

            val rawLabel = (obj["label"] as? JsonPrimitive)?.contentOrNull
                ?.trim()
                ?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            val label = when {
                results.isEmpty() -> rawLabel?.take(24) ?: "Best Crop"
                rawLabel != null -> rawLabel.take(24)
                else -> "Option ${results.size + 1}"
            }

            results += SmartCropOption(
                id = "ai_${results.size}",
                label = label,
                rect = rect,
                box0To1000 = rectToBox1000(rect)
            )
        }

        if (results.isEmpty()) {
            throw SerializationException("Vision AI response contained no valid crop boxes.")
        }
        return results
    }

    internal fun applySafetyBuffer(
        leftPct: Double,
        topPct: Double,
        rightPct: Double,
        bottomPct: Double
    ): DoubleArray {
        val clampedLeft = leftPct.coerceIn(0.0, 100.0)
        val clampedTop = topPct.coerceIn(0.0, 100.0)
        val clampedRight = rightPct.coerceIn(0.0, 100.0)
        val clampedBottom = bottomPct.coerceIn(0.0, 100.0)

        val isNonFullWidth = clampedLeft > EDGE_THRESHOLD_PCT || clampedRight < (100.0 - EDGE_THRESHOLD_PCT)
        if (!isNonFullWidth) {
            return doubleArrayOf(clampedLeft, clampedTop, clampedRight, clampedBottom)
        }

        val bufferedLeft = if (clampedLeft > EDGE_THRESHOLD_PCT) {
            (clampedLeft - SAFETY_BUFFER_PCT).coerceIn(0.0, 100.0)
        } else {
            clampedLeft
        }
        val bufferedTop = if (clampedTop > EDGE_THRESHOLD_PCT) {
            (clampedTop - SAFETY_BUFFER_PCT).coerceIn(0.0, 100.0)
        } else {
            clampedTop
        }
        val bufferedRight = if (clampedRight < 100.0 - EDGE_THRESHOLD_PCT) {
            (clampedRight + SAFETY_BUFFER_PCT).coerceIn(0.0, 100.0)
        } else {
            clampedRight
        }
        val bufferedBottom = if (clampedBottom < 100.0 - EDGE_THRESHOLD_PCT) {
            (clampedBottom + SAFETY_BUFFER_PCT).coerceIn(0.0, 100.0)
        } else {
            clampedBottom
        }
        return doubleArrayOf(bufferedLeft, bufferedTop, bufferedRight, bufferedBottom)
    }

    internal fun validateAndClampPercentRect(
        rawLeft: Double,
        rawTop: Double,
        rawRight: Double,
        rawBottom: Double
    ): CropRect? {
        if (!rawLeft.isFinite() || !rawTop.isFinite() || !rawRight.isFinite() || !rawBottom.isFinite()) {
            return null
        }
        val leftPct = rawLeft.coerceIn(0.0, 100.0)
        val rightPct = rawRight.coerceIn(0.0, 100.0)
        val topPct = rawTop.coerceIn(0.0, 100.0)
        val bottomPct = rawBottom.coerceIn(0.0, 100.0)

        if (leftPct >= rightPct || topPct >= bottomPct) return null

        var left = (leftPct / 100.0).toFloat()
        var top = (topPct / 100.0).toFloat()
        var right = (rightPct / 100.0).toFloat()
        var bottom = (bottomPct / 100.0).toFloat()

        if (right - left < MIN_AI_CROP_FRACTION) {
            val mid = (left + right) * 0.5f
            left = (mid - MIN_AI_CROP_FRACTION * 0.5f).coerceIn(0f, 1f - MIN_AI_CROP_FRACTION)
            right = (left + MIN_AI_CROP_FRACTION).coerceAtMost(1f)
        }
        if (bottom - top < MIN_AI_CROP_FRACTION) {
            val mid = (top + bottom) * 0.5f
            top = (mid - MIN_AI_CROP_FRACTION * 0.5f).coerceIn(0f, 1f - MIN_AI_CROP_FRACTION)
            bottom = (top + MIN_AI_CROP_FRACTION).coerceAtMost(1f)
        }
        if (left >= right || top >= bottom) return null

        return CropRect(left = left, top = top, right = right, bottom = bottom)
    }

    internal fun validateAndClampBox(
        rawYMin: Int,
        rawXMin: Int,
        rawYMax: Int,
        rawXMax: Int
    ): List<Int>? {
        var yMin = min(rawYMin, rawYMax).coerceIn(0, GRID_MAX)
        var yMax = max(rawYMin, rawYMax).coerceIn(0, GRID_MAX)
        var xMin = min(rawXMin, rawXMax).coerceIn(0, GRID_MAX)
        var xMax = max(rawXMin, rawXMax).coerceIn(0, GRID_MAX)

        if (yMax == yMin && xMax == xMin) return null

        if (yMax - yMin < MIN_GRID_SPAN) {
            val mid = (yMin + yMax) / 2
            yMin = (mid - MIN_GRID_SPAN / 2).coerceIn(0, GRID_MAX - MIN_GRID_SPAN)
            yMax = (yMin + MIN_GRID_SPAN).coerceAtMost(GRID_MAX)
        }
        if (xMax - xMin < MIN_GRID_SPAN) {
            val mid = (xMin + xMax) / 2
            xMin = (mid - MIN_GRID_SPAN / 2).coerceIn(0, GRID_MAX - MIN_GRID_SPAN)
            xMax = (xMin + MIN_GRID_SPAN).coerceAtMost(GRID_MAX)
        }

        return listOf(yMin, xMin, yMax, xMax)
    }

    private fun rectToBox1000(rect: CropRect): List<Int> = listOf(
        (rect.top * GRID_MAX).roundToInt(),
        (rect.left * GRID_MAX).roundToInt(),
        (rect.bottom * GRID_MAX).roundToInt(),
        (rect.right * GRID_MAX).roundToInt()
    )

    private fun stripCodeFences(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val firstNewline = trimmed.indexOf('\n')
        val body = if (firstNewline > 0) trimmed.substring(firstNewline + 1) else trimmed.removePrefix("```")
        return body.removeSuffix("```").trim()
    }

    private fun parseJsonElementLeniently(cleaned: String): JsonElement {
        val trimmed = cleaned.trim()
        try {
            return json.parseToJsonElement(trimmed)
        } catch (firstErr: SerializationException) {
            val objStart = trimmed.indexOf('{')
            val objEnd = trimmed.lastIndexOf('}')
            val arrStart = trimmed.indexOf('[')
            val arrEnd = trimmed.lastIndexOf(']')

            val candidate = when {
                objStart >= 0 && objEnd > objStart && (arrStart < 0 || objStart <= arrStart) ->
                    trimmed.substring(objStart, objEnd + 1)
                arrStart >= 0 && arrEnd > arrStart ->
                    trimmed.substring(arrStart, arrEnd + 1)
                objStart >= 0 && objEnd > objStart ->
                    trimmed.substring(objStart, objEnd + 1)
                else -> throw firstErr
            }
            if (candidate == trimmed) throw firstErr
            return json.parseToJsonElement(candidate)
        }
    }
}