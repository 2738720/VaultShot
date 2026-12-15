package com.vaultshot.app

import com.vaultshot.app.domain.crop.CropRect
import com.vaultshot.app.domain.crop.SmartCropEngine
import com.vaultshot.app.domain.crop.SmartCropOption
import com.vaultshot.app.domain.studio.AiPhotoEditor
import com.vaultshot.app.domain.studio.PhotoStudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartCropAndAiEditorTest {

    @Test
    fun `validateAndClampBox clamps bounds swaps inverted axes and enforces 10 percent minimum`() {
        // Inverted and out-of-range coordinates
        val clamped = SmartCropEngine.validateAndClampBox(
            rawYMin = 820,
            rawXMin = -50,
            rawYMax = 120,
            rawXMax = 1120
        )
        assertEquals(listOf(120, 0, 820, 1000), clamped)

        // Tiny 20x30 region gets expanded to at least 100x100 (10%)
        val minExpanded = SmartCropEngine.validateAndClampBox(
            rawYMin = 490,
            rawXMin = 485,
            rawYMax = 510,
            rawXMax = 515
        )
        assertNotNull(minExpanded)
        val box = minExpanded!!
        assertTrue(box[2] - box[0] >= 100)
        assertTrue(box[3] - box[1] >= 100)
        assertTrue(box.all { it in 0..1000 })

        // Completely degenerate single point returns null
        assertNull(SmartCropEngine.validateAndClampBox(500, 500, 500, 500))
    }

    @Test
    fun `validateAndClampPercentRect converts 0_to_100 bounds, rejects inverted axes, and enforces 15 percent minimum`() {
        val valid = SmartCropEngine.validateAndClampPercentRect(
            rawLeft = -5.0,
            rawTop = 12.0,
            rawRight = 105.0,
            rawBottom = 88.0
        )
        assertNotNull(valid)
        assertEquals(0.0f, valid!!.left, 0.001f)
        assertEquals(0.12f, valid.top, 0.001f)
        assertEquals(1.0f, valid.right, 0.001f)
        assertEquals(0.88f, valid.bottom, 0.001f)

        // Tiny 2%x3% region gets expanded to at least 15%x15%
        val minExpanded = SmartCropEngine.validateAndClampPercentRect(
            rawLeft = 48.5,
            rawTop = 49.0,
            rawRight = 51.5,
            rawBottom = 51.0
        )
        assertNotNull(minExpanded)
        val rect = minExpanded!!
        assertTrue(rect.width >= 0.149f)
        assertTrue(rect.height >= 0.149f)
        assertTrue(rect.left in 0f..1f && rect.right in 0f..1f)
        assertTrue(rect.top in 0f..1f && rect.bottom in 0f..1f)

        // Invalid left >= right or top >= bottom returns null
        assertNull(SmartCropEngine.validateAndClampPercentRect(80.0, 10.0, 20.0, 90.0))
        assertNull(SmartCropEngine.validateAndClampPercentRect(10.0, 80.0, 90.0, 20.0))
        assertNull(SmartCropEngine.validateAndClampPercentRect(50.0, 50.0, 50.0, 80.0))
    }

    @Test
    fun `parseVisionCropsJson parses named left top right bottom percentages strips fences and caps at 2`() {
        val raw = """
            ```json
            {
              "crops": [
                {"label": "Best Crop", "left": 5, "top": 8, "right": 95, "bottom": 91},
                {"label": "Duplicate", "left": 5.2, "top": 8.2, "right": 94.8, "bottom": 90.8},
                {"label": "Tight Subject", "left": 22, "top": 18, "right": 78, "bottom": 79},
                {"label": "Extra Third", "left": 10, "top": 10, "right": 50, "bottom": 50}
              ]
            }
            ```
        """.trimIndent()

        val options = SmartCropEngine.parseVisionCropsJson(raw)
        assertEquals(2, options.size)
        assertEquals("Best Crop", options[0].label)
        assertEquals(listOf(50, 20, 940, 980), options[0].box0To1000)
        assertEquals(0.02f, options[0].rect.left, 0.001f)
        assertEquals(0.05f, options[0].rect.top, 0.001f)
        assertEquals(0.98f, options[0].rect.right, 0.001f)
        assertEquals(0.94f, options[0].rect.bottom, 0.001f)
        assertEquals("Tight Subject", options[1].label)
        assertEquals(0.19f, options[1].rect.left, 0.001f)
        assertEquals(0.15f, options[1].rect.top, 0.001f)
        assertEquals(0.81f, options[1].rect.right, 0.001f)
        assertEquals(0.82f, options[1].rect.bottom, 0.001f)
    }

    @Test
    fun `parseVisionCropsJson handles accidental normalized 0_to_1 floats defensively`() {
        val raw = """
            {"crops": [{"label": "Best Crop", "left": 0.2, "top": 0.1, "right": 0.9, "bottom": 0.85}]}
        """.trimIndent()

        val options = SmartCropEngine.parseVisionCropsJson(raw)
        assertEquals(1, options.size)
        assertEquals(0.17f, options[0].rect.left, 0.001f)
        assertEquals(0.07f, options[0].rect.top, 0.001f)
        assertEquals(0.93f, options[0].rect.right, 0.001f)
        assertEquals(0.88f, options[0].rect.bottom, 0.001f)
        assertEquals(listOf(70, 170, 880, 930), options[0].box0To1000)
    }

    @Test
    fun `parseVisionCropsJson skips safety buffer on full-width crops and clamps non-edge buffer to 0_to_100`() {
        val fullWidthScreenshot = """
            {"crops": [{"label": "Best Crop", "left": 1, "top": 7, "right": 99, "bottom": 92}]}
        """.trimIndent()
        val screenshotOptions = SmartCropEngine.parseVisionCropsJson(fullWidthScreenshot)
        assertEquals(1, screenshotOptions.size)
        assertEquals(0.01f, screenshotOptions[0].rect.left, 0.001f)
        assertEquals(0.07f, screenshotOptions[0].rect.top, 0.001f)
        assertEquals(0.99f, screenshotOptions[0].rect.right, 0.001f)
        assertEquals(0.92f, screenshotOptions[0].rect.bottom, 0.001f)

        val nearEdgeSubject = """
            {"crops": [{"label": "Best Crop", "left": 0, "top": 2.5, "right": 97.5, "bottom": 99}]}
        """.trimIndent()
        val subjectOptions = SmartCropEngine.parseVisionCropsJson(nearEdgeSubject)
        assertEquals(1, subjectOptions.size)
        // left (0) and bottom (99) are edge sides -> unchanged; top (2.5) and right (97.5) clamp to 0 and 100
        assertEquals(0.0f, subjectOptions[0].rect.left, 0.001f)
        assertEquals(0.0f, subjectOptions[0].rect.top, 0.001f)
        assertEquals(1.0f, subjectOptions[0].rect.right, 0.001f)
        assertEquals(0.99f, subjectOptions[0].rect.bottom, 0.001f)
    }

    @Test
    fun `extractSubjectBoundsFromMask isolates centered foreground and rejects full frame`() {
        val w = 100
        val h = 100
        val mask = FloatArray(w * h)
        for (y in 20 until 70) {
            for (x in 30 until 80) {
                mask[y * w + x] = 0.92f
            }
        }

        val bounds = SmartCropEngine.extractSubjectBoundsFromMask(mask, w, h, threshold = 0.5f)
        assertNotNull(bounds)
        assertEquals(0.30f, bounds!!.left, 0.01f)
        assertEquals(0.20f, bounds.top, 0.01f)
        assertEquals(0.80f, bounds.right, 0.01f)
        assertEquals(0.70f, bounds.bottom, 0.01f)

        // Full-frame foreground >94% area should return null
        val fullMask = FloatArray(w * h) { 0.9f }
        assertNull(SmartCropEngine.extractSubjectBoundsFromMask(fullMask, w, h, threshold = 0.5f))
    }

    @Test
    fun `detectLetterboxAndSystemBarsFromPixels trims black cinema bars while keeping inner content`() {
        val w = 100
        val h = 100
        val black = 0xFF050505.toInt()
        val pixels = IntArray(w * h) { black }
        for (y in 18 until 82) {
            for (x in 0 until w) {
                val r = (x * 2 + y) and 0xFF
                val g = (x + y * 3) and 0xFF
                val b = (x * 3) and 0xFF
                pixels[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        val trimmed = SmartCropEngine.detectLetterboxAndSystemBarsFromPixels(pixels, w, h)
        assertNotNull(trimmed)
        assertEquals(0.0f, trimmed!!.left, 0.02f)
        assertEquals(1.0f, trimmed.right, 0.02f)
        assertEquals(0.18f, trimmed.top, 0.03f)
        assertEquals(0.82f, trimmed.bottom, 0.03f)
    }

    @Test
    fun `computeSaliencyCropFromPixels locates high-contrast focal region inside plain background`() {
        val w = 96
        val h = 96
        val bg = (0xFF shl 24) or (220 shl 16) or (225 shl 8) or 230
        val pixels = IntArray(w * h) { bg }
        for (y in 28 until 68) {
            for (x in 30 until 66) {
                val checker = if (((x + y) and 1) == 0) 20 else 235
                pixels[y * w + x] = (0xFF shl 24) or (checker shl 16) or (40 shl 8) or 180
            }
        }

        val saliency = SmartCropEngine.computeSaliencyCropFromPixels(pixels, w, h)
        assertNotNull(saliency)
        assertTrue(saliency!!.centerX in 0.35f..0.65f)
        assertTrue(saliency.centerY in 0.35f..0.65f)
        assertTrue(saliency.area < 0.85f)
    }

    @Test
    fun `applyFaceAndTextGuardrails expands slightly clipped Vision AI edge to protect detected face`() {
        val visionCrop = CropRect(0.20f, 0.25f, 0.80f, 0.90f)
        val detectedFace = CropRect(0.35f, 0.22f, 0.65f, 0.52f)
        val guarded = SmartCropEngine.applyFaceAndTextGuardrails(
            cropRect = visionCrop,
            faceUnion = detectedFace,
            textUnion = null
        )
        assertTrue("Expected top edge to expand upward to protect face headroom", guarded.top < visionCrop.top)
    }

    @Test
    fun `fitAspectAround centers aspect ratio preset around subject anchor`() {
        val base = CropRect(0.10f, 0.10f, 0.50f, 0.50f)
        val square = base.fitAspectAround(targetAspect = 1f, imageAspect = 1f)
        assertEquals(square.width, square.height, 0.001f)
        assertEquals(0.30f, square.centerX, 0.02f)
        assertEquals(0.30f, square.centerY, 0.02f)
    }

    @Test
    fun `mergeVisionAndSubjectOptions appends distinct Subject after Best Crop and skips near-duplicates`() {
        val visionBest = SmartCropOption(
            id = "ai_0",
            label = "Best Crop",
            rect = CropRect(0.05f, 0.08f, 0.95f, 0.92f),
            box0To1000 = listOf(80, 50, 920, 950)
        )
        val distinctSubject = SmartCropOption(
            id = "mlkit_subject",
            label = "Best Crop",
            rect = CropRect(0.25f, 0.20f, 0.72f, 0.78f),
            box0To1000 = listOf(200, 250, 780, 720)
        )

        val merged = SmartCropEngine.mergeVisionAndSubjectOptions(
            parsedOptions = listOf(visionBest),
            subjectOption = distinctSubject
        )
        assertEquals(2, merged.size)
        assertEquals("Best Crop", merged[0].label)
        assertEquals("ai_0", merged[0].id)
        assertEquals("Subject", merged[1].label)
        assertEquals("mlkit_subject", merged[1].id)
        assertEquals(distinctSubject.rect, merged[1].rect)

        // Near-duplicate subject (IoU > 0.88f) should not be appended
        val nearDuplicateSubject = SmartCropOption(
            id = "mlkit_subject",
            label = "Best Crop",
            rect = CropRect(0.06f, 0.09f, 0.94f, 0.91f),
            box0To1000 = listOf(90, 60, 910, 940)
        )
        assertTrue(visionBest.rect.iou(nearDuplicateSubject.rect) > 0.88f)
        val deduped = SmartCropEngine.mergeVisionAndSubjectOptions(
            parsedOptions = listOf(visionBest),
            subjectOption = nearDuplicateSubject
        )
        assertEquals(1, deduped.size)
        assertEquals("Best Crop", deduped[0].label)

        // Null subject returns Vision AI options unchanged
        val noSubject = SmartCropEngine.mergeVisionAndSubjectOptions(
            parsedOptions = listOf(visionBest),
            subjectOption = null
        )
        assertEquals(1, noSubject.size)
    }

    @Test
    fun `parseVisionEditJson clamps all parameters to safe colorist bounds and maps TuneAdjustments`() {
        val raw = """
            ```json
            {
              "exposure": 1.4,
              "contrast": 1.18,
              "saturation": 1.9,
              "warmth": -0.75,
              "shadows": 0.28,
              "highlights": -0.9,
              "sharpness": 0.9,
              "reason": "Lifted dark shadows and balanced indoor yellow tint."
            }
            ```
        """.trimIndent()

        val result = AiPhotoEditor.parseVisionEditJson(raw, engineLabel = "Gemini Colorist")
        assertTrue(result.usedVisionAi)
        assertEquals("Gemini Colorist", result.engineLabel)
        assertEquals(0.5f, result.exposure, 0.001f)
        assertEquals(1.18f, result.contrast, 0.001f)
        assertEquals(1.25f, result.saturation, 0.001f)
        assertEquals(-0.3f, result.warmth, 0.001f)
        assertEquals(0.28f, result.shadows, 0.001f)
        assertEquals(-0.4f, result.highlights, 0.001f)
        assertEquals(0.5f, result.sharpness, 0.001f)
        assertEquals("Lifted dark shadows and balanced indoor yellow tint.", result.reason)

        val tune = result.toTuneAdjustments()
        assertEquals(0.5f, tune.exposure, 0.01f)
        assertEquals(0.18f / PhotoStudioProcessor.CONTRAST_SCALE, tune.contrast, 0.02f)
        assertEquals(0.25f, tune.saturation, 0.01f)
        assertEquals(-0.3f, tune.warmth, 0.01f)
        assertEquals(0.28f, tune.shadows, 0.01f)
        assertEquals(-0.4f, tune.highlights, 0.01f)
        assertEquals(0.5f, tune.sharpness, 0.01f)
    }

    @Test
    fun `analyzePixelsForHistogramFallback recovers dark warm scenes and stays neutral on monochrome`() {
        // Dark yellow-tinted indoor scene: R=54, G=42, B=18 -> mean luma ~42 (< 56 shadow threshold)
        val darkWarmPx = (0xFF shl 24) or (54 shl 16) or (42 shl 8) or 18
        val warmPixels = IntArray(400) { darkWarmPx }
        val warmResult = AiPhotoEditor.analyzePixelsForHistogramFallback(warmPixels)

        assertFalse(warmResult.usedVisionAi)
        assertTrue("Expected positive exposure lift", warmResult.exposure > 0f)
        assertTrue("Expected shadow recovery", warmResult.shadows > 0f)
        assertTrue("Expected cooling warmth to counter yellow cast", warmResult.warmth < 0f)
        assertTrue("Gray-world warmth must stay subtle", warmResult.warmth >= -0.24f)
        assertTrue("Expected gentle S-curve contrast >= 1.0", warmResult.contrast >= 1.0f)

        // Neutral gray monochrome image -> zero white-balance shift and zero saturation boost
        val grayPx = (0xFF shl 24) or (128 shl 16) or (128 shl 8) or 128
        val monoPixels = IntArray(400) { grayPx }
        val monoResult = AiPhotoEditor.analyzePixelsForHistogramFallback(monoPixels)

        assertEquals(0f, monoResult.warmth, 0.001f)
        assertEquals(0f, monoResult.tint, 0.001f)
        assertEquals(1.0f, monoResult.saturation, 0.001f)
    }

    @Test
    fun `healSpotInPlace removes focal red blemish while leaving outer skin untouched`() {
        val w = 64
        val h = 64
        val skinPx = (0xFF shl 24) or (215 shl 16) or (165 shl 8) or 140
        val blemishPx = (0xFF shl 24) or (210 shl 16) or (75 shl 8) or 70
        val pixels = IntArray(w * h) { skinPx }

        for (dy in -3..3) {
            for (dx in -3..3) {
                if (dx * dx + dy * dy <= 9) {
                    pixels[(32 + dy) * w + (32 + dx)] = blemishPx
                }
            }
        }

        com.vaultshot.app.domain.studio.PhotoRetouchEngine.healSpotInPlace(
            pixels = pixels,
            w = w,
            h = h,
            cx = 32,
            cy = 32,
            radiusPx = 6
        )

        val healedCenter = pixels[32 * w + 32]
        val healedGreen = (healedCenter shr 8) and 0xFF
        assertTrue("Expected blemish green channel to recover toward skin tone (was $healedGreen)", healedGreen > 140)
        assertEquals("Outer untouched pixel must remain identical", skinPx, pixels[4 * w + 4])
    }

    @Test
    fun `poisson healSpotInPlace preserves curved lighting gradient and skin texture without smudging`() {
        val w = 96
        val h = 96
        val pixels = IntArray(w * h)
        // Curved cheek illumination + realistic micro-pore texture
        for (y in 0 until h) {
            for (x in 0 until w) {
                val grad = ((x - 48) * 0.45f + (y - 48) * 0.25f).toInt()
                val pore = if (((x * 7 + y * 13) % 5) == 0) -6 else 3
                val r = (210 + grad + pore).coerceIn(0, 255)
                val g = (162 + grad + pore).coerceIn(0, 255)
                val b = (138 + grad + pore).coerceIn(0, 255)
                pixels[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        // Inject inflamed red acne spot at center (48, 48)
        for (dy in -4..4) {
            for (dx in -4..4) {
                if (dx * dx + dy * dy <= 16) {
                    pixels[(48 + dy) * w + (48 + dx)] = (0xFF shl 24) or (205 shl 16) or (65 shl 8) or 60
                }
            }
        }

        com.vaultshot.app.domain.studio.PhotoRetouchEngine.healSpotInPlace(
            pixels = pixels,
            w = w,
            h = h,
            cx = 48,
            cy = 48,
            radiusPx = 8
        )

        val center = pixels[48 * w + 48]
        val centerG = (center shr 8) and 0xFF
        val centerB = center and 0xFF
        assertTrue("Expected green channel to recover seamlessly (was $centerG)", centerG in 148..178)
        assertTrue("Expected blue channel to recover seamlessly (was $centerB)", centerB in 124..154)

        // Verify local micro-texture is preserved (not a flat plastic smudge)
        var minLuma = 255
        var maxLuma = 0
        for (dy in -3..3) {
            for (dx in -3..3) {
                val px = pixels[(48 + dy) * w + (48 + dx)]
                val luma = ((0.299 * ((px shr 16) and 0xFF)) + (0.587 * ((px shr 8) and 0xFF)) + (0.114 * (px and 0xFF))).toInt()
                if (luma < minLuma) minLuma = luma
                if (luma > maxLuma) maxLuma = luma
            }
        }
        assertTrue("Expected healed skin to retain pore texture variance (range=${maxLuma - minLuma})", (maxLuma - minLuma) >= 4)
    }

    @Test
    fun `CloudAiConfig supportsGenerativeImageEdit enables Gemini OpenAI OpenRouter and disables Offline Claude`() {
        val gemini = com.vaultshot.app.domain.ai.CloudAiConfig(
            mode = com.vaultshot.app.data.preferences.AiProviderMode.GEMINI,
            otherPreset = com.vaultshot.app.data.preferences.OtherAiProviderPreset.OPENAI,
            apiKey = "test-key",
            indexingModel = "",
            askModel = "",
            customBaseUrl = ""
        )
        assertTrue(gemini.supportsGenerativeImageEdit)

        val openai = gemini.copy(
            mode = com.vaultshot.app.data.preferences.AiProviderMode.OTHER_PROVIDER,
            otherPreset = com.vaultshot.app.data.preferences.OtherAiProviderPreset.OPENAI
        )
        assertTrue(openai.supportsGenerativeImageEdit)

        val openrouter = openai.copy(
            otherPreset = com.vaultshot.app.data.preferences.OtherAiProviderPreset.OPENROUTER
        )
        assertTrue(openrouter.supportsGenerativeImageEdit)

        val claude = openai.copy(
            otherPreset = com.vaultshot.app.data.preferences.OtherAiProviderPreset.CLAUDE
        )
        assertFalse(claude.supportsGenerativeImageEdit)

        val offline = gemini.copy(mode = com.vaultshot.app.data.preferences.AiProviderMode.OFFLINE_ONLY)
        assertFalse(offline.supportsGenerativeImageEdit)
    }

    @Test
    fun `RetouchToolMode includes Object Erase and PendingRetouchStroke stores independent brush sizes`() {
        val modes = com.vaultshot.app.domain.studio.RetouchToolMode.entries
        assertEquals(3, modes.size)
        assertTrue(modes.contains(com.vaultshot.app.domain.studio.RetouchToolMode.SPOT_HEAL))
        assertTrue(modes.contains(com.vaultshot.app.domain.studio.RetouchToolMode.OBJECT_REMOVE))
        assertTrue(modes.contains(com.vaultshot.app.domain.studio.RetouchToolMode.SKIN_SMOOTH))

        val s1 = com.vaultshot.app.domain.studio.PendingRetouchStroke(
            id = 1L,
            points = listOf(com.vaultshot.app.domain.studio.NormPoint(0.25f, 0.30f)),
            brushWidthNorm = 0.008f
        )
        val s2 = com.vaultshot.app.domain.studio.PendingRetouchStroke(
            id = 2L,
            points = listOf(
                com.vaultshot.app.domain.studio.NormPoint(0.60f, 0.50f),
                com.vaultshot.app.domain.studio.NormPoint(0.70f, 0.55f)
            ),
            brushWidthNorm = 0.035f
        )
        assertEquals(0.008f, s1.brushWidthNorm, 0.0001f)
        assertEquals(2, s2.points.size)
    }
}
