package com.vaultshot.app.domain.crop

import android.graphics.Bitmap
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import com.vaultshot.app.domain.ai.CloudAiClient
import com.vaultshot.app.domain.ai.CloudAiConfig
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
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

/**
 * Universal AI Smart Crop Engine:
 * - Primary Engine: Resizes image to max 1024px on long edge and queries the user's configured
 *   Vision AI for 1..2 spatial crop regions using explicit `left`, `top`, `right`, `bottom` (0..100) percentages,
 *   while running ML Kit Subject Segmentation concurrently and appending a `"Subject"` chip if distinct.
 * - Offline / No-Key Fallback: Uses ML Kit Subject Segmentation to isolate the foreground
 *   subject with 10% padding (with a safe full-frame fallback if no subject is isolated).
 */
object SmartCropEngine {

    private const val TAG = "SmartCropEngine"
    private const val VISION_MAX_LONG_EDGE_PX = 1024
    private const val VISION_JPEG_QUALITY = 85
    private const val GRID_MAX = 1000
    private const val MIN_GRID_SPAN = 100 // 10% minimum width/height on 0..1000 grid for ML Kit fallback
    private const val MIN_AI_CROP_FRACTION = 0.15f // 15% minimum width/height for AI crop percentages
    private const val MAX_AI_CROP_OPTIONS = 2
    private const val SUBJECT_PAD_FRACTION = 0.10f
    private const val SUBJECT_DISTINCT_IOU_THRESHOLD = 0.88f
    private const val EDGE_THRESHOLD_PCT = 2.0
    private const val SAFETY_BUFFER_PCT = 3.0

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val VISION_SYSTEM_INSTRUCTION = """
        You are an expert human photo editor and visual composer.
        Analyze the image—whether it is a camera photo, mobile screenshot, document, receipt, meme, social post, artwork, or product shot—and determine the exact crop region(s) the user most likely wants to keep.

        Your job:
        - Keep the entire main subject intact with comfortable breathing room (never slice off edges of an object, glass, text, or person).
        - For screenshots, trim only status bars, bottom nav bars, and empty margins while keeping the full width of the content intact.
        - Remove distracting background clutter, empty dead space, letterbox bars, or accidental wide-angle edges.
        - Use explicit named percentage keys "left", "top", "right", "bottom" from 0 to 100, where (left: 0, top: 0) is top-left and (right: 100, bottom: 100) is bottom-right.

        Return ONLY a strict JSON object with a "crops" array containing 1 primary "Best Crop" plus optionally 1 alternative if clearly useful:
        {"crops": [{"label": "Best Crop", "left": 10, "top": 12, "right": 90, "bottom": 88}]}

        Rules:
        - Err on the side of slightly looser framing (5–8% breathing room around the entire main subject) rather than clipping any part of an object, rim, lid, or text.
        - For app screenshots, NEVER slice a UI card, text line, or header in half—align the top and bottom edges cleanly on empty gaps between sections/cards.
        - The first entry MUST be the primary recommended crop labeled "Best Crop".
        - Optional 2nd entry (only if genuinely distinct and clearly useful) should use a concise 1-3 word label such as "Tight Subject", "Card Only", "Portrait 4:5", or "16:9 Wide".
        - Every crop MUST include numeric percentage keys "left", "top", "right", "bottom" in 0..100 with left < right, top < bottom, (right - left) >= 15, and (bottom - top) >= 15.
        - Output ONLY raw valid JSON. No markdown fences, no commentary.
    """.trimIndent()

    suspend fun analyze(
        bitmap: Bitmap,
        cloudAiClient: CloudAiClient,
        cloudAiConfig: CloudAiConfig,
        isOnline: Boolean
    ): SmartCropAnalysis {
        var fallbackNote: String? = null
        var precomputedSubjectOption: SmartCropOption? = null
        var hasPrecomputedSubject = false

        // Primary Engine: Vision AI Spatial Detection when API key is configured and online,
        // running ML Kit Subject Segmentation concurrently for zero added wait time.
        if (cloudAiConfig.isConfigured && isOnline) {
            val (visionOutcome, subjectOption) = coroutineScope {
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
                            prompt = "Analyze this ${bitmap.width}x${bitmap.height} image and return the strict JSON {\"crops\": [{\"label\": \"Best Crop\", \"left\": ..., \"top\": ..., \"right\": ..., \"bottom\": ...}]} crop options using 0..100 percentage coordinates.",
                            jpegBytes = jpegBytes,
                            maxOutputTokens = 512
                        )
                        val parsedOptions = aiResult.getOrNull()?.let { raw ->
                            runCatching { parseVisionCropsJson(raw) }
                                .onFailure { Log.w(TAG, "Vision AI crop JSON parse failed: ${it.message}") }
                                .getOrNull()
                        }
                        parsedOptions to aiResult
                    }
                }
                val mlKitDeferred = async {
                    detectSubjectCropWithMlKit(bitmap)
                }
                visionDeferred.await() to mlKitDeferred.await()
            }

            val (parsedOptions, aiResult) = visionOutcome
            precomputedSubjectOption = subjectOption
            hasPrecomputedSubject = true

            if (!parsedOptions.isNullOrEmpty()) {
                return SmartCropAnalysis(
                    options = mergeVisionAndSubjectOptions(parsedOptions, subjectOption),
                    usedVisionAi = true,
                    engineLabel = "${cloudAiConfig.providerDisplayLabel} Vision"
                )
            }
            if (aiResult != null) {
                fallbackNote = aiResult.exceptionOrNull()?.message
                    ?.let { "Vision AI unavailable — using on-device subject crop" }
                    ?: "Vision AI returned no crop — using on-device subject crop"
            }
        } else if (cloudAiConfig.isConfigured && !isOnline) {
            fallbackNote = "Offline — using on-device ML Kit Subject Segmentation"
        }

        // Offline / No-Key / Vision-Failure Fallback: ML Kit Subject Segmentation with 10% padding
        val subjectOption = if (hasPrecomputedSubject) {
            precomputedSubjectOption
        } else {
            detectSubjectCropWithMlKit(bitmap)
        }
        if (subjectOption != null) {
            return SmartCropAnalysis(
                options = listOf(subjectOption),
                usedVisionAi = false,
                engineLabel = "ML Kit Subject",
                fallbackNote = fallbackNote
            )
        }

        // Safe fallback if no isolated foreground subject exists (e.g. full-screen text/document offline)
        return SmartCropAnalysis(
            options = listOf(
                SmartCropOption(
                    id = "full_frame",
                    label = "Full Frame",
                    rect = CropRect.FULL,
                    box0To1000 = listOf(0, 0, GRID_MAX, GRID_MAX)
                )
            ),
            usedVisionAi = false,
            engineLabel = if (cloudAiConfig.isConfigured && !isOnline) "Offline Fallback" else "On-Device Ready",
            fallbackNote = fallbackNote
        )
    }

    internal fun mergeVisionAndSubjectOptions(
        parsedOptions: List<SmartCropOption>,
        subjectOption: SmartCropOption?
    ): List<SmartCropOption> {
        if (subjectOption == null) return parsedOptions
        val isDistinct = parsedOptions.none { it.rect.iou(subjectOption.rect) > SUBJECT_DISTINCT_IOU_THRESHOLD }
        return if (isDistinct) {
            parsedOptions + subjectOption.copy(id = "mlkit_subject", label = "Subject")
        } else {
            parsedOptions
        }
    }

    /**
     * Parses Vision AI response JSON with a `crops` array (or bare array),
     * validating explicit `left`, `top`, `right`, `bottom` (0..100) percentages and converting
     * them to normalized `0f..1f` [CropRect] coordinates with `left < right`, `top < bottom`,
     * and >= 15% minimum width/height.
     */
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

            // Defensive handling if a model emitted normalized 0..1 floats instead of 0..100 percentages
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

            // Skip near-duplicate boxes
            if (results.any { it.rect.iou(rect) > 0.96f }) continue

            val rawLabel = (obj["label"] as? JsonPrimitive)?.contentOrNull
                ?.trim()
                ?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            val label = when {
                results.isEmpty() -> rawLabel?.take(24) ?: "Best Crop"
                rawLabel != null -> rawLabel.take(24)
                else -> "Option ${results.size + 1}"
            }

            val box0To1000 = listOf(
                (rect.top * GRID_MAX).roundToInt(),
                (rect.left * GRID_MAX).roundToInt(),
                (rect.bottom * GRID_MAX).roundToInt(),
                (rect.right * GRID_MAX).roundToInt()
            )

            results += SmartCropOption(
                id = "ai_${results.size}",
                label = label,
                rect = rect,
                box0To1000 = box0To1000
            )
        }

        if (results.isEmpty()) {
            throw SerializationException("Vision AI response contained no valid crop boxes.")
        }
        return results
    }

    /**
     * Expands each non-edge side by +3% (clamped to 0..100) for non-full-width crops
     * (`left > 2` or `right < 98`) so minor Vision AI coordinate drift never clips object edges.
     */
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

    /**
     * Validates `left < right` and `top < bottom` on `0..100` percentage inputs, converts to
     * `0f..1f` normalized [CropRect] coordinates, and enforces >= 15% width & height.
     */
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

    /**
     * Clamps `[ymin, xmin, ymax, xmax]` to `0..1000` and enforces minimum 10% (100 units) width & height.
     */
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

    /**
     * Offline / No-Key Fallback using ML Kit Subject Segmentation to isolate the foreground
     * subject bounding box and expand it with 10% padding.
     */
    private suspend fun detectSubjectCropWithMlKit(source: Bitmap): SmartCropOption? =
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
            val options = SubjectSegmenterOptions.Builder()
                .enableForegroundConfidenceMask()
                .build()
            val segmenter = SubjectSegmentation.getClient(options)

            try {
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
                val mask = segResult.foregroundConfidenceMask ?: return@withContext null
                mask.rewind()
                val w = target.width
                val h = target.height
                val total = w * h
                if (total <= 0) return@withContext null

                val conf = FloatArray(total)
                mask.get(conf, 0, minOf(total, mask.remaining()))

                val bounds = extractSubjectBoundsFromMask(conf, w, h, threshold = 0.50f)
                    ?: extractSubjectBoundsFromMask(conf, w, h, threshold = 0.35f)
                    ?: return@withContext null

                val padX = bounds.width * SUBJECT_PAD_FRACTION
                val padY = bounds.height * SUBJECT_PAD_FRACTION
                val padded = bounds.padded(padX, padY, CropRect.FULL)
                val gridBox = validateAndClampBox(
                    rawYMin = (padded.top * GRID_MAX).roundToInt(),
                    rawXMin = (padded.left * GRID_MAX).roundToInt(),
                    rawYMax = (padded.bottom * GRID_MAX).roundToInt(),
                    rawXMax = (padded.right * GRID_MAX).roundToInt()
                ) ?: return@withContext null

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
                if (scaled != null && scaled !== source && !scaled.isRecycled) {
                    scaled.recycle()
                }
            }
        }

    internal fun extractSubjectBoundsFromMask(
        confidence: FloatArray,
        width: Int,
        height: Int,
        threshold: Float
    ): CropRect? {
        if (width <= 0 || height <= 0 || confidence.size < width * height) return null
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        var fgCount = 0

        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                if (confidence[rowOffset + x] >= threshold) {
                    fgCount++
                    if (x < minX) minX = x
                    if (y < minY) minY = y
                    if (x > maxX) maxX = x
                    if (y > maxY) maxY = y
                }
            }
        }

        val total = width * height
        val fgRatio = fgCount.toFloat() / total.toFloat()
        if (fgCount < 48 || fgRatio < 0.008f || maxX <= minX || maxY <= minY) {
            return null
        }

        val rect = CropRect(
            left = minX.toFloat() / width.toFloat(),
            top = minY.toFloat() / height.toFloat(),
            right = (maxX + 1).toFloat() / width.toFloat(),
            bottom = (maxY + 1).toFloat() / height.toFloat()
        ).clamped(CropRect.FULL)

        // If segmentation marked almost the entire frame (>94% area), treat as non-isolated
        if (rect.area > 0.94f) return null
        return rect
    }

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
