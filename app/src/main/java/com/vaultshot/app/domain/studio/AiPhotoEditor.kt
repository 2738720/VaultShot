package com.vaultshot.app.domain.studio

import android.graphics.Bitmap
import android.util.Log
import com.vaultshot.app.domain.ai.CloudAiClient
import com.vaultshot.app.domain.ai.CloudAiConfig
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull

data class AiEnhancementResult(
    val exposure: Float = 0f,     // -0.5..0.5 (neutral 0.0)
    val contrast: Float = 1f,     // 0.85..1.25 (neutral 1.0)
    val saturation: Float = 1f,   // 0.80..1.25 (neutral 1.0)
    val warmth: Float = 0f,       // -0.3..0.3 (neutral 0.0)
    val shadows: Float = 0f,      // -0.4..0.4 (neutral 0.0)
    val highlights: Float = 0f,   // -0.4..0.4 (neutral 0.0)
    val sharpness: Float = 0f,    // 0.0..0.5 (neutral 0.0)
    val vibrance: Float = 0f,     // 0.0..0.25 (Tier 2 mild vibrance)
    val tint: Float = 0f,         // -0.15..0.15 (Tier 2 gray-world WB)
    val reason: String,
    val usedVisionAi: Boolean,
    val engineLabel: String
) {
    fun toTuneAdjustments(): TuneAdjustments = TuneAdjustments(
        exposure = round2(exposure.coerceIn(EXPOSURE_MIN, EXPOSURE_MAX)),
        contrast = round2(((contrast.coerceIn(CONTRAST_MIN, CONTRAST_MAX) - 1f) / PhotoStudioProcessor.CONTRAST_SCALE).coerceIn(-1f, 1f)),
        highlights = round2(highlights.coerceIn(HIGHLIGHTS_MIN, HIGHLIGHTS_MAX)),
        shadows = round2(shadows.coerceIn(SHADOWS_MIN, SHADOWS_MAX)),
        saturation = round2((saturation.coerceIn(SATURATION_MIN, SATURATION_MAX) - 1f).coerceIn(-1f, 1f)),
        vibrance = round2(vibrance.coerceIn(0f, 0.3f)),
        warmth = round2(warmth.coerceIn(WARMTH_MIN, WARMTH_MAX)),
        tint = round2(tint.coerceIn(-0.2f, 0.2f)),
        sharpness = round2(sharpness.coerceIn(SHARPNESS_MIN, SHARPNESS_MAX)),
        vignette = 0f
    )

    companion object {
        const val EXPOSURE_MIN = -0.5f
        const val EXPOSURE_MAX = 0.5f
        const val CONTRAST_MIN = 0.85f
        const val CONTRAST_MAX = 1.25f
        const val SATURATION_MIN = 0.80f
        const val SATURATION_MAX = 1.25f
        const val WARMTH_MIN = -0.3f
        const val WARMTH_MAX = 0.3f
        const val SHADOWS_MIN = -0.4f
        const val SHADOWS_MAX = 0.4f
        const val HIGHLIGHTS_MIN = -0.4f
        const val HIGHLIGHTS_MAX = 0.4f
        const val SHARPNESS_MIN = 0.0f
        const val SHARPNESS_MAX = 0.5f

        private fun round2(v: Float): Float = (v * 100f).roundToInt() / 100f
    }
}

/**
 * Two-tier Real AI Auto-Editor:
 * - Tier 1 (Vision AI): Sends a resized (max 768px) copy to the user's configured Vision AI
 *   with a strict JSON colorist prompt returning bounded exposure, contrast, saturation, warmth,
 *   shadows, highlights, sharpness, and a 1-sentence reason.
 * - Tier 2 (On-Device Histogram Fallback): Analyzes the bitmap's actual 256-bin luminance
 *   histogram and RGB channel means for gray-world auto white-balance (capped at 35% strength),
 *   gentle S-curve contrast, shadow recovery, and mild vibrance.
 */
object AiPhotoEditor {

    private const val TAG = "AiPhotoEditor"
    private const val VISION_MAX_LONG_EDGE_PX = 768
    private const val VISION_JPEG_QUALITY = 84
    private const val GRAY_WORLD_MAX_STRENGTH = 0.35f

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val COLORIST_SYSTEM_INSTRUCTION = """
        You are a professional photo colorist and finishing editor.
        Diagnose lighting, exposure, contrast, white-balance, shadow detail, highlight roll-off, saturation, and clarity issues in this image—whether it is a portrait, indoor/night photo, landscape, food shot, or screenshot—and return subtle, realistic, natural-looking adjustments.
        Never over-process, clip highlights, crush shadows, or shift skin tones unnaturally.

        Return ONLY a strict JSON object with these exact keys and safe value bounds:
        {
          "exposure": 0.0,
          "contrast": 1.0,
          "saturation": 1.0,
          "warmth": 0.0,
          "shadows": 0.0,
          "highlights": 0.0,
          "sharpness": 0.15,
          "reason": "1-sentence summary of what was improved"
        }

        Strict numeric bounds:
        - "exposure": float in [-0.5, 0.5] (0.0 = neutral)
        - "contrast": float in [0.85, 1.25] (1.0 = neutral multiplier)
        - "saturation": float in [0.8, 1.25] (1.0 = neutral multiplier)
        - "warmth": float in [-0.3, 0.3] (negative = cooler / neutralize yellow cast, positive = warmer)
        - "shadows": float in [-0.4, 0.4] (positive = lift dark shadows)
        - "highlights": float in [-0.4, 0.4] (negative = recover bright highlights)
        - "sharpness": float in [0.0, 0.5]
        - "reason": concise 1-sentence reason (max 110 chars, e.g. "Lifted dark shadows and balanced indoor yellow tint").

        Output ONLY raw valid JSON. No markdown fences or commentary.
    """.trimIndent()

    suspend fun analyze(
        source: Bitmap,
        cloudAiClient: CloudAiClient,
        cloudAiConfig: CloudAiConfig,
        isOnline: Boolean
    ): AiEnhancementResult {
        // Tier 1: Vision AI when API key is configured and device is online
        if (cloudAiConfig.isConfigured && isOnline) {
            val jpegBytes = withContext(Dispatchers.Default) {
                CloudAiClient.encodeBitmapToJpeg(
                    bitmap = source,
                    maxDimensionPx = VISION_MAX_LONG_EDGE_PX,
                    quality = VISION_JPEG_QUALITY
                )
            }
            if (jpegBytes != null) {
                val aiResult = cloudAiClient.completeMultimodalJson(
                    config = cloudAiConfig,
                    systemInstruction = COLORIST_SYSTEM_INSTRUCTION,
                    prompt = "Diagnose this image's lighting and color balance as a professional colorist and return ONLY the strict JSON grading parameters and 1-sentence reason.",
                    jpegBytes = jpegBytes,
                    maxOutputTokens = 384
                )
                val parsed = aiResult.getOrNull()?.let { raw ->
                    runCatching {
                        parseVisionEditJson(
                            rawJson = raw,
                            engineLabel = "${cloudAiConfig.providerDisplayLabel} Colorist"
                        )
                    }.onFailure {
                        Log.w(TAG, "Vision AI colorist JSON parse failed: ${it.message}")
                    }.getOrNull()
                }
                if (parsed != null) {
                    return parsed
                }
            }
        }

        // Tier 2: On-Device Histogram & RGB Gray-World Fallback
        return analyzeHistogramFallback(
            source = source,
            offlineFallbackNote = if (cloudAiConfig.isConfigured && !isOnline) "Offline Histogram" else "On-Device Histogram"
        )
    }

    /**
     * Applies [result] cleanly to a full-resolution bitmap without mutating [fullResSource].
     */
    suspend fun applyAdjustments(
        fullResSource: Bitmap,
        result: AiEnhancementResult
    ): Bitmap = PhotoStudioProcessor.renderEditedBitmap(
        baseBitmap = fullResSource,
        snapshot = StudioEditSnapshot(tune = result.toTuneAdjustments()),
        subjectMask = null,
        includeCrop = false,
        includeMarkup = false
    )

    internal fun parseVisionEditJson(
        rawJson: String,
        engineLabel: String
    ): AiEnhancementResult {
        val cleaned = stripCodeFences(rawJson)
        val root = parseJsonElementLeniently(cleaned)
        val obj = when (root) {
            is JsonObject -> (root["adjustments"] as? JsonObject) ?: root
            is JsonArray -> root.firstOrNull() as? JsonObject
                ?: throw SerializationException("Expected JSON object for AI photo edit.")
            else -> throw SerializationException("Expected JSON object for AI photo edit.")
        }

        fun readFloat(key: String, default: Float): Float {
            val prim = obj[key] as? JsonPrimitive ?: return default
            return prim.floatOrNull ?: prim.contentOrNull?.toFloatOrNull() ?: default
        }

        val exposure = readFloat("exposure", 0f)
            .coerceIn(AiEnhancementResult.EXPOSURE_MIN, AiEnhancementResult.EXPOSURE_MAX)
        val contrast = readFloat("contrast", 1f)
            .coerceIn(AiEnhancementResult.CONTRAST_MIN, AiEnhancementResult.CONTRAST_MAX)
        val saturation = readFloat("saturation", 1f)
            .coerceIn(AiEnhancementResult.SATURATION_MIN, AiEnhancementResult.SATURATION_MAX)
        val warmth = readFloat("warmth", 0f)
            .coerceIn(AiEnhancementResult.WARMTH_MIN, AiEnhancementResult.WARMTH_MAX)
        val shadows = readFloat("shadows", 0f)
            .coerceIn(AiEnhancementResult.SHADOWS_MIN, AiEnhancementResult.SHADOWS_MAX)
        val highlights = readFloat("highlights", 0f)
            .coerceIn(AiEnhancementResult.HIGHLIGHTS_MIN, AiEnhancementResult.HIGHLIGHTS_MAX)
        val sharpness = readFloat("sharpness", 0.12f)
            .coerceIn(AiEnhancementResult.SHARPNESS_MIN, AiEnhancementResult.SHARPNESS_MAX)

        val reason = (obj["reason"] as? JsonPrimitive)?.contentOrNull
            ?.replace('\n', ' ')
            ?.trim()
            ?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            ?.take(140)
            ?: "Balanced exposure, contrast, and color tone"

        return AiEnhancementResult(
            exposure = exposure,
            contrast = contrast,
            saturation = saturation,
            warmth = warmth,
            shadows = shadows,
            highlights = highlights,
            sharpness = sharpness,
            vibrance = 0f,
            tint = 0f,
            reason = reason,
            usedVisionAi = true,
            engineLabel = engineLabel
        )
    }

    /**
     * Tier 2 On-Device Histogram Fallback:
     * Analyzes the 256-bin luminance histogram and RGB channel means for:
     * - Gray-world auto white-balance (capped at 35% strength so it never looks unnatural)
     * - Gentle S-curve contrast from 2nd–98th percentile dynamic range
     * - Shadow recovery & highlight protection
     * - Mild vibrance boost for flat/muted scenes
     */
    internal suspend fun analyzeHistogramFallback(
        source: Bitmap,
        offlineFallbackNote: String = "On-Device Histogram"
    ): AiEnhancementResult = withContext(Dispatchers.Default) {
        val sampleMax = 320
        val scale = min(1f, sampleMax.toFloat() / max(source.width, source.height).coerceAtLeast(1))
        val sw = (source.width * scale).roundToInt().coerceAtLeast(1)
        val sh = (source.height * scale).roundToInt().coerceAtLeast(1)
        val sample = if (scale < 0.99f) {
            Bitmap.createScaledBitmap(source, sw, sh, true)
        } else {
            source
        }

        try {
            val count = sw * sh
            val pixels = IntArray(count)
            sample.getPixels(pixels, 0, sw, 0, 0, sw, sh)
            analyzePixelsForHistogramFallback(pixels, offlineFallbackNote)
        } finally {
            if (sample !== source && !sample.isRecycled) {
                sample.recycle()
            }
        }
    }

    internal fun analyzePixelsForHistogramFallback(
        pixels: IntArray,
        engineLabel: String = "On-Device Histogram"
    ): AiEnhancementResult {
        val count = pixels.size.coerceAtLeast(1)
        val hist = IntArray(256)
        var sumLuma = 0.0
        var sumR = 0.0
        var sumG = 0.0
        var sumB = 0.0
        var sumSat = 0.0
        var darkPixels = 0
        var brightPixels = 0

        for (px in pixels) {
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            val luma = ((0.299 * r) + (0.587 * g) + (0.114 * b)).toInt().coerceIn(0, 255)
            hist[luma]++
            sumLuma += luma
            sumR += r
            sumG += g
            sumB += b

            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            if (maxC > 0) {
                sumSat += (maxC - minC).toDouble() / maxC.toDouble()
            }
            if (luma < 56) darkPixels++
            if (luma > 218) brightPixels++
        }

        val p2Target = (count * 0.02).toInt()
        val p98Target = (count * 0.98).toInt()
        var acc = 0
        var p2 = 0
        var p98 = 255
        for (i in 0..255) {
            acc += hist[i]
            if (acc >= p2Target) {
                p2 = i
                break
            }
        }
        acc = 0
        for (i in 0..255) {
            acc += hist[i]
            if (acc >= p98Target) {
                p98 = i
                break
            }
        }

        val meanLuma = (sumLuma / count).toFloat() / 255f
        val dynamicRange = ((p98 - p2).coerceAtLeast(1)) / 255f
        val avgR = (sumR / count).toFloat()
        val avgG = (sumG / count).toFloat()
        val avgB = (sumB / count).toFloat()
        val avgSat = (sumSat / count).toFloat()
        val darkFraction = darkPixels.toFloat() / count
        val brightFraction = brightPixels.toFloat() / count

        // Exposure: gently guide under/over-exposed shots toward balanced midtones
        val exposure = when {
            meanLuma < 0.43f -> ((0.48f - meanLuma) * 0.72f).coerceIn(0.05f, 0.34f)
            meanLuma > 0.62f -> ((0.54f - meanLuma) * 0.65f).coerceIn(-0.28f, -0.04f)
            else -> 0f
        }

        // Gentle S-curve contrast multiplier in [0.85..1.25]
        val contrast = when {
            dynamicRange < 0.56f -> (1f + (0.78f - dynamicRange) * 0.48f).coerceIn(1.06f, 1.20f)
            dynamicRange < 0.80f -> (1f + (0.86f - dynamicRange) * 0.32f).coerceIn(1.03f, 1.12f)
            else -> 1.03f
        }

        // Shadow recovery & highlight protection
        val shadows = if (darkFraction > 0.20f) {
            ((darkFraction - 0.14f) * 0.92f).coerceIn(0.06f, 0.34f)
        } else if (p2 < 14 && meanLuma < 0.48f) {
            0.08f
        } else {
            0f
        }
        val highlights = if (brightFraction > 0.16f) {
            -((brightFraction - 0.10f) * 0.90f).coerceIn(0.06f, 0.30f)
        } else {
            0f
        }

        // Gray-world auto white-balance capped at 35% strength
        val grayAvg = ((avgR + avgG + avgB) / 3f).coerceAtLeast(1f)
        val isNearMonochrome = avgSat < 0.05f
        val warmth: Float
        val tint: Float
        if (isNearMonochrome || grayAvg < 12f) {
            warmth = 0f
            tint = 0f
        } else {
            val warmCast = (avgR - avgB) / (grayAvg * 2f)
            val greenCast = (avgG - (avgR + avgB) * 0.5f) / (grayAvg * 2f)
            warmth = (-warmCast * GRAY_WORLD_MAX_STRENGTH).coerceIn(-0.24f, 0.24f)
            tint = (-greenCast * GRAY_WORLD_MAX_STRENGTH).coerceIn(-0.15f, 0.15f)
        }

        // Mild vibrance & subtle saturation
        val vibrance = if (isNearMonochrome) {
            0f
        } else {
            ((0.36f - avgSat) * 0.60f).coerceIn(0.04f, 0.20f)
        }
        val saturation = when {
            isNearMonochrome -> 1.0f
            avgSat < 0.22f -> 1.08f
            else -> 1.03f
        }
        val sharpness = 0.16f

        val notes = buildList {
            if (shadows >= 0.08f) add("lifted dark shadows")
            if (abs(exposure) >= 0.06f) {
                add(if (exposure > 0f) "brightened midtones" else "tamed bright exposure")
            }
            if (highlights <= -0.08f) add("recovered bright highlights")
            if (abs(warmth) >= 0.04f) {
                add(if (warmth < 0f) "cooled warm color cast" else "warmed cool tint")
            }
            if (contrast >= 1.06f) add("applied gentle S-curve contrast")
            if (vibrance >= 0.08f) add("added mild vibrance")
        }
        val reason = if (notes.isEmpty()) {
            "Applied subtle S-curve contrast, mild vibrance, and clarity"
        } else {
            notes.take(3).joinToString(", ").replaceFirstChar { it.uppercase() }
        }

        return AiEnhancementResult(
            exposure = exposure,
            contrast = contrast,
            saturation = saturation,
            warmth = warmth,
            shadows = shadows,
            highlights = highlights,
            sharpness = sharpness,
            vibrance = vibrance,
            tint = tint,
            reason = reason,
            usedVisionAi = false,
            engineLabel = engineLabel
        )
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
