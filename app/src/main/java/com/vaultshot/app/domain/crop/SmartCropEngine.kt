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
import kotlinx.coroutines.Dispatchers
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
 *   Vision AI for 1..3 spatial crop regions on a [0..1000] [ymin, xmin, ymax, xmax] grid.
 * - Offline / No-Key Fallback: Uses ML Kit Subject Segmentation to isolate the foreground
 *   subject with 10% padding (with a safe full-frame fallback if no subject is isolated).
 */
object SmartCropEngine {

    private const val TAG = "SmartCropEngine"
    private const val VISION_MAX_LONG_EDGE_PX = 1024
    private const val VISION_JPEG_QUALITY = 85
    private const val GRID_MAX = 1000
    private const val MIN_GRID_SPAN = 100 // 10% minimum width/height on 0..1000 grid
    private const val SUBJECT_PAD_FRACTION = 0.10f

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val VISION_SYSTEM_INSTRUCTION = """
        You are an expert human photo editor and visual composer.
        Analyze the image—whether it is a camera photo, mobile screenshot, document, receipt, meme, social post, artwork, or product shot—and determine the exact crop region(s) the user most likely wants to keep.

        Your job:
        - Remove distracting background clutter, phone status/navigation bars, browser/app UI chrome, empty dead space, letterbox bars, or accidental wide-angle edges.
        - Keep the complete primary subject, key focal point, important captions, prices, QR/barcodes, or document content intact with clean, natural breathing room.
        - Use a 0 to 1000 integer coordinate grid in [ymin, xmin, ymax, xmax] order, where (0, 0) is top-left and (1000, 1000) is bottom-right.

        Return ONLY a strict JSON object with a "crops" array containing 1 to 3 options ordered best-first:
        {"crops": [{"label": "Best Crop", "box": [ymin, xmin, ymax, xmax]}]}

        Rules:
        - The first entry MUST be the primary recommended crop labeled "Best Crop".
        - Optional 2nd and 3rd entries (only if genuinely distinct and useful) should use concise 1-3 word labels such as "Tight Subject", "Card Only", "Portrait 4:5", or "16:9 Wide".
        - Every "box" MUST have 4 integers [ymin, xmin, ymax, xmax] in 0..1000 with (xmax - xmin) >= 100 and (ymax - ymin) >= 100.
        - Output ONLY raw valid JSON. No markdown fences, no commentary.
    """.trimIndent()

    suspend fun analyze(
        bitmap: Bitmap,
        cloudAiClient: CloudAiClient,
        cloudAiConfig: CloudAiConfig,
        isOnline: Boolean
    ): SmartCropAnalysis {
        var fallbackNote: String? = null

        // Primary Engine: Vision AI Spatial Detection when API key is configured and online
        if (cloudAiConfig.isConfigured && isOnline) {
            val jpegBytes = withContext(Dispatchers.Default) {
                CloudAiClient.encodeBitmapToJpeg(
                    bitmap = bitmap,
                    maxDimensionPx = VISION_MAX_LONG_EDGE_PX,
                    quality = VISION_JPEG_QUALITY
                )
            }
            if (jpegBytes != null) {
                val aiResult = cloudAiClient.completeMultimodalJson(
                    config = cloudAiConfig,
                    systemInstruction = VISION_SYSTEM_INSTRUCTION,
                    prompt = "Analyze this ${bitmap.width}x${bitmap.height} image and return the strict JSON {\"crops\": [...]} crop options on the 0..1000 [ymin, xmin, ymax, xmax] grid.",
                    jpegBytes = jpegBytes,
                    maxOutputTokens = 512
                )
                val parsedOptions = aiResult.getOrNull()?.let { raw ->
                    runCatching { parseVisionCropsJson(raw) }
                        .onFailure { Log.w(TAG, "Vision AI crop JSON parse failed: ${it.message}") }
                        .getOrNull()
                }
                if (!parsedOptions.isNullOrEmpty()) {
                    return SmartCropAnalysis(
                        options = parsedOptions,
                        usedVisionAi = true,
                        engineLabel = "${cloudAiConfig.providerDisplayLabel} Vision"
                    )
                }
                fallbackNote = aiResult.exceptionOrNull()?.message
                    ?.let { "Vision AI unavailable — using on-device subject crop" }
                    ?: "Vision AI returned no crop — using on-device subject crop"
            }
        } else if (cloudAiConfig.isConfigured && !isOnline) {
            fallbackNote = "Offline — using on-device ML Kit Subject Segmentation"
        }

        // Offline / No-Key Fallback: ML Kit Subject Segmentation with 10% padding
        val subjectOption = detectSubjectCropWithMlKit(bitmap)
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

    /**
     * Parses Vision AI response JSON with a `crops` array (or bare array),
     * clamping every `[ymin, xmin, ymax, xmax]` box to `0..1000` with >= 10% width and height.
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
            if (results.size >= 3) break
            val obj = el as? JsonObject ?: continue
            val boxArr = (obj["box"] as? JsonArray)
                ?: (obj["box_2d"] as? JsonArray)
                ?: (obj["bbox"] as? JsonArray)
                ?: (obj["rect"] as? JsonArray)
                ?: continue
            if (boxArr.size < 4) continue

            val rawCoords = (0 until 4).mapNotNull { i ->
                (boxArr[i] as? JsonPrimitive)?.doubleOrNull
            }
            if (rawCoords.size < 4) continue

            // Defensive handling if a model accidentally emitted normalized 0..1 floats instead of 0..1000 ints
            val looksNormalized01 = rawCoords.all { it in 0.0..1.0 } &&
                rawCoords.any { it > 0.0 && it < 1.0 }
            val scale = if (looksNormalized01) 1000.0 else 1.0

            val validatedBox = validateAndClampBox(
                rawYMin = (rawCoords[0] * scale).roundToInt(),
                rawXMin = (rawCoords[1] * scale).roundToInt(),
                rawYMax = (rawCoords[2] * scale).roundToInt(),
                rawXMax = (rawCoords[3] * scale).roundToInt()
            ) ?: continue

            val rect = CropRect(
                left = validatedBox[1] / 1000f,
                top = validatedBox[0] / 1000f,
                right = validatedBox[3] / 1000f,
                bottom = validatedBox[2] / 1000f
            )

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

            results += SmartCropOption(
                id = "ai_${results.size}",
                label = label,
                rect = rect,
                box0To1000 = validatedBox
            )
        }

        if (results.isEmpty()) {
            throw SerializationException("Vision AI response contained no valid crop boxes.")
        }
        return results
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
            } catch (e: Exception) {
                Log.w(TAG, "ML Kit Subject Segmentation fallback failed: ${e.message}")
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
