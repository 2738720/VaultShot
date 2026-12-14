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
    val clarity: Float = 0f,      // -0.3..0.45 (neutral 0.0, midtone micro-contrast)
    val saturation: Float = 1f,   // 0.80..1.25 (neutral 1.0)
    val warmth: Float = 0f,       // -0.3..0.3 (neutral 0.0)
    val shadows: Float = 0f,      // -0.4..0.4 (neutral 0.0)
    val highlights: Float = 0f,   // -0.4..0.4 (neutral 0.0)
    val sharpness: Float = 0f,    // 0.0..0.5 (neutral 0.0)
    val vibrance: Float = 0f,     // 0.0..0.35 (skin-protected vibrance)
    val tint: Float = 0f,         // -0.20..0.20 (gray-world WB)
    val reason: String,
    val usedVisionAi: Boolean,
    val engineLabel: String
) {
    fun scaledBy(intensity: Float): AiEnhancementResult {
        val k = intensity.coerceIn(0.20f, 1.60f)
        return copy(
            exposure = (exposure * k).coerceIn(-0.65f, 0.65f),
            contrast = (1f + (contrast - 1f) * k).coerceIn(0.75f, 1.45f),
            clarity = (clarity * k).coerceIn(-0.45f, 0.65f),
            saturation = (1f + (saturation - 1f) * k).coerceIn(0.70f, 1.45f),
            warmth = (warmth * k).coerceIn(-0.45f, 0.45f),
            shadows = (shadows * k).coerceIn(-0.55f, 0.55f),
            highlights = (highlights * k).coerceIn(-0.55f, 0.55f),
            sharpness = (sharpness * k).coerceIn(0f, 0.70f),
            vibrance = (vibrance * k).coerceIn(0f, 0.45f),
            tint = (tint * k).coerceIn(-0.28f, 0.28f)
        )
    }

    fun toTuneAdjustments(): TuneAdjustments = TuneAdjustments(
        exposure = round2(exposure.coerceIn(-0.75f, 0.75f)),
        contrast = round2(((contrast - 1f) / PhotoStudioProcessor.CONTRAST_SCALE).coerceIn(-1f, 1f)),
        clarity = round2(clarity.coerceIn(-1f, 1f)),
        highlights = round2(highlights.coerceIn(-0.65f, 0.65f)),
        shadows = round2(shadows.coerceIn(-0.65f, 0.65f)),
        saturation = round2((saturation - 1f).coerceIn(-1f, 1f)),
        vibrance = round2(vibrance.coerceIn(0f, 0.50f)),
        warmth = round2(warmth.coerceIn(-0.50f, 0.50f)),
        tint = round2(tint.coerceIn(-0.35f, 0.35f)),
        sharpness = round2(sharpness.coerceIn(0f, 0.75f)),
        vignette = 0f
    )

    companion object {
        const val EXPOSURE_MIN = -0.5f
        const val EXPOSURE_MAX = 0.5f
        const val CONTRAST_MIN = 0.85f
        const val CONTRAST_MAX = 1.25f
        const val CLARITY_MIN = -0.3f
        const val CLARITY_MAX = 0.45f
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

object AiPhotoEditor {

    private const val TAG = "AiPhotoEditor"
    private const val VISION_MAX_LONG_EDGE_PX = 768
    private const val VISION_JPEG_QUALITY = 84
    private const val GRAY_WORLD_MAX_STRENGTH = 0.38f

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val COLORIST_SYSTEM_INSTRUCTION = """
        You are an expert photo colorist and finishing editor (like Lightroom / Google Photos Auto).
        Diagnose dynamic range, flat midtones, hazy black levels, exposure, white-balance casts, shadow/highlight detail, local clarity, and color separation—and return decisive, visually impactful yet natural-looking adjustments that make the photo pop without clipping highlights, crushing blacks, or turning skin orange.
        Do NOT just bump brightness: anchor contrast and clarity alongside tone and color balance.

        Return ONLY a strict JSON object with these exact keys and safe value bounds:
        {
          "exposure": 0.0,
          "contrast": 1.12,
          "clarity": 0.22,
          "saturation": 1.04,
          "vibrance": 0.18,
          "warmth": 0.0,
          "tint": 0.0,
          "shadows": 0.14,
          "highlights": -0.10,
          "sharpness": 0.20,
          "reason": "1-sentence summary of what was improved"
        }

        Strict numeric bounds:
        - "exposure": float in [-0.5, 0.5] (0.0 = neutral)
        - "contrast": float in [0.85, 1.25] (1.0 = neutral multiplier; use 1.08..1.22 for flat/hazy photos)
        - "clarity": float in [-0.3, 0.45] (local midtone micro-contrast; 0.15..0.32 adds crisp depth)
        - "saturation": float in [0.8, 1.25] (1.0 = neutral multiplier)
        - "vibrance": float in [0.0, 0.35] (boosts muted colors while protecting skin tones)
        - "warmth": float in [-0.3, 0.3] (negative = cooler / neutralize yellow cast, positive = warmer)
        - "tint": float in [-0.2, 0.2] (negative = neutralize green cast, positive = magenta)
        - "shadows": float in [-0.4, 0.4] (positive = lift dark shadows)
        - "highlights": float in [-0.4, 0.4] (negative = recover bright highlights)
        - "sharpness": float in [0.0, 0.5]
        - "reason": concise 1-sentence reason (max 110 chars, e.g. "Deepened contrast & clarity, lifted shadows, and balanced warm cast").

        Output ONLY raw valid JSON. No markdown fences or commentary.
    """.trimIndent()

    suspend fun analyze(
        source: Bitmap,
        cloudAiClient: CloudAiClient,
        cloudAiConfig: CloudAiConfig,
        isOnline: Boolean
    ): AiEnhancementResult {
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
                    prompt = "Grade this image as a professional colorist—fix flat contrast, hazy blacks, color casts, and dullness—and return ONLY the strict JSON parameters and 1-sentence reason.",
                    jpegBytes = jpegBytes,
                    maxOutputTokens = 420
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

        return analyzeHistogramFallback(
            source = source,
            offlineFallbackNote = if (cloudAiConfig.isConfigured && !isOnline) {
                "Offline Auto-Grade"
            } else {
                "On-Device Auto-Grade"
            }
        )
    }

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
        val contrast = readFloat("contrast", 1.08f)
            .coerceIn(AiEnhancementResult.CONTRAST_MIN, AiEnhancementResult.CONTRAST_MAX)
        val clarity = readFloat("clarity", 0.18f)
            .coerceIn(AiEnhancementResult.CLARITY_MIN, AiEnhancementResult.CLARITY_MAX)
        val saturation = readFloat("saturation", 1f)
            .coerceIn(AiEnhancementResult.SATURATION_MIN, AiEnhancementResult.SATURATION_MAX)
        val vibrance = readFloat("vibrance", 0.14f)
            .coerceIn(0f, 0.35f)
        val warmth = readFloat("warmth", 0f)
            .coerceIn(AiEnhancementResult.WARMTH_MIN, AiEnhancementResult.WARMTH_MAX)
        val tint = readFloat("tint", 0f)
            .coerceIn(-0.20f, 0.20f)
        val shadows = readFloat("shadows", 0f)
            .coerceIn(AiEnhancementResult.SHADOWS_MIN, AiEnhancementResult.SHADOWS_MAX)
        val highlights = readFloat("highlights", 0f)
            .coerceIn(AiEnhancementResult.HIGHLIGHTS_MIN, AiEnhancementResult.HIGHLIGHTS_MAX)
        val sharpness = readFloat("sharpness", 0.18f)
            .coerceIn(AiEnhancementResult.SHARPNESS_MIN, AiEnhancementResult.SHARPNESS_MAX)

        val reason = (obj["reason"] as? JsonPrimitive)?.contentOrNull
            ?.replace('\n', ' ')
            ?.trim()
            ?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            ?.take(140)
            ?: "Enhanced dynamic range, local clarity, and color balance"

        return AiEnhancementResult(
            exposure = exposure,
            contrast = contrast,
            clarity = clarity,
            saturation = saturation,
            warmth = warmth,
            shadows = shadows,
            highlights = highlights,
            sharpness = sharpness,
            vibrance = vibrance,
            tint = tint,
            reason = reason,
            usedVisionAi = true,
            engineLabel = engineLabel
        )
    }

    internal suspend fun analyzeHistogramFallback(
        source: Bitmap,
        offlineFallbackNote: String = "On-Device Auto-Grade"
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
        engineLabel: String = "On-Device Auto-Grade"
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
        var skinPixels = 0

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
            if (luma < 62) darkPixels++
            if (luma > 212) brightPixels++

            // Detect warm skin-tone pixels so portrait vibrance stays natural
            if (luma in 50..235 && r > g && r > b && (r - g) > 12) {
                val cb = 128f - 0.1687f * r - 0.3313f * g + 0.5f * b
                val cr = 128f + 0.5f * r - 0.4187f * g - 0.0813f * b
                if (cb in 77f..127f && cr in 133f..176f) {
                    skinPixels++
                }
            }
        }

        val p2Target = (count * 0.02).toInt()
        val p50Target = (count * 0.50).toInt()
        val p98Target = (count * 0.98).toInt()
        var acc = 0
        var p2 = 0
        var p50 = 128
        var p98 = 255
        var foundP2 = false
        var foundP50 = false
        for (i in 0..255) {
            acc += hist[i]
            if (!foundP2 && acc >= p2Target) {
                p2 = i
                foundP2 = true
            }
            if (!foundP50 && acc >= p50Target) {
                p50 = i
                foundP50 = true
            }
            if (acc >= p98Target) {
                p98 = i
                break
            }
        }

        val meanLuma = (sumLuma / count).toFloat() / 255f
        val medianLuma = p50 / 255f
        val effectiveLuma = meanLuma * 0.65f + medianLuma * 0.35f
        val dynamicRange = ((p98 - p2).coerceAtLeast(1)) / 255f
        val avgR = (sumR / count).toFloat()
        val avgG = (sumG / count).toFloat()
        val avgB = (sumB / count).toFloat()
        val avgSat = (sumSat / count).toFloat()
        val darkFraction = darkPixels.toFloat() / count
        val brightFraction = brightPixels.toFloat() / count
        val skinFraction = skinPixels.toFloat() / count

        // Balanced exposure anchored against washed-out blacks
        val hazyBlacksPenalty = if (p2 > 22) ((p2 - 22) / 255f) * 0.35f else 0f
        val rawExposure = when {
            effectiveLuma < 0.45f -> ((0.49f - effectiveLuma) * 0.78f - hazyBlacksPenalty).coerceIn(0.05f, 0.36f)
            effectiveLuma > 0.60f -> ((0.52f - effectiveLuma) * 0.72f).coerceIn(-0.32f, -0.05f)
            else -> (-hazyBlacksPenalty).coerceIn(-0.12f, 0f)
        }
        val exposure = rawExposure

        // Decisive S-curve contrast to expand compressed dynamic range and anchor blacks
        val contrast = when {
            dynamicRange < 0.55f -> (1f + (0.85f - dynamicRange) * 0.58f).coerceIn(1.14f, 1.24f)
            dynamicRange < 0.82f -> (1f + (0.92f - dynamicRange) * 0.46f).coerceIn(1.09f, 1.19f)
            p2 > 18 -> 1.11f
            else -> 1.08f
        }

        // Proactive shadow recovery & highlight protection
        val shadows = when {
            darkFraction > 0.14f -> ((darkFraction - 0.10f) * 0.98f).coerceIn(0.08f, 0.36f)
            p2 < 16 && effectiveLuma < 0.52f -> 0.12f
            else -> 0.05f
        }
        val highlights = when {
            brightFraction > 0.10f -> -((brightFraction - 0.06f) * 0.95f).coerceIn(0.08f, 0.34f)
            p98 > 244 -> -0.10f
            else -> -0.04f
        }

        // Gray-world auto white-balance capped at 38% strength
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
            warmth = (-warmCast * GRAY_WORLD_MAX_STRENGTH).coerceIn(-0.26f, 0.26f)
            tint = (-greenCast * GRAY_WORLD_MAX_STRENGTH).coerceIn(-0.16f, 0.16f)
        }

        // Skin-protected vibrance & punchy local clarity
        val portraitDampener = if (skinFraction > 0.18f) 0.72f else 1.0f
        val vibrance = if (isNearMonochrome) {
            0f
        } else {
            (((0.44f - avgSat) * 0.72f) * portraitDampener).coerceIn(0.10f, 0.28f)
        }
        val saturation = when {
            isNearMonochrome -> 1.0f
            avgSat < 0.24f -> 1.09f
            skinFraction > 0.22f -> 1.02f
            else -> 1.05f
        }
        val clarity = when {
            isNearMonochrome -> 0.24f
            skinFraction > 0.22f -> 0.15f
            dynamicRange < 0.72f -> 0.26f
            else -> 0.20f
        }
        val sharpness = 0.22f

        val notes = buildList {
            if (contrast >= 1.12f) add("expanded dynamic range & contrast")
            if (shadows >= 0.10f) add("lifted dark shadows")
            if (abs(exposure) >= 0.06f) {
                add(if (exposure > 0f) "balanced midtones" else "tamed bright exposure")
            }
            if (highlights <= -0.10f) add("recovered bright highlights")
            if (abs(warmth) >= 0.04f) {
                add(if (warmth < 0f) "neutralized warm cast" else "warmed cool tone")
            }
            if (clarity >= 0.18f) add("boosted midtone clarity")
            if (vibrance >= 0.12f) add("enriched color vibrance")
        }
        val reason = if (notes.isEmpty()) {
            "Enhanced contrast, local clarity, and tonal balance"
        } else {
            notes.take(3).joinToString(", ").replaceFirstChar { it.uppercase() }
        }

        return AiEnhancementResult(
            exposure = exposure,
            contrast = contrast,
            clarity = clarity,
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