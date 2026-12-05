package com.vaultshot.app

import com.vaultshot.app.domain.crop.SmartCropEngine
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
    fun `parseVisionCropsJson parses 1 to 3 options strips fences and deduplicates`() {
        val raw = """
            ```json
            {
              "crops": [
                {"label": "Best Crop", "box": [80, 50, 910, 950]},
                {"label": "Duplicate", "box": [82, 52, 908, 948]},
                {"label": "Tight Subject", "box": [180, 220, 790, 780]},
                {"label": "16:9 Wide", "box": [200, 0, 762, 1000]},
                {"label": "Extra Fourth", "box": [100, 100, 500, 500]}
              ]
            }
            ```
        """.trimIndent()

        val options = SmartCropEngine.parseVisionCropsJson(raw)
        assertEquals(3, options.size)
        assertEquals("Best Crop", options[0].label)
        assertEquals(listOf(80, 50, 910, 950), options[0].box0To1000)
        assertEquals(0.05f, options[0].rect.left, 0.001f)
        assertEquals(0.08f, options[0].rect.top, 0.001f)
        assertEquals(0.95f, options[0].rect.right, 0.001f)
        assertEquals(0.91f, options[0].rect.bottom, 0.001f)
        assertEquals("Tight Subject", options[1].label)
        assertEquals("16:9 Wide", options[2].label)
    }

    @Test
    fun `parseVisionCropsJson handles accidental normalized 0_to_1 floats defensively`() {
        val raw = """
            {"crops": [{"label": "Best Crop", "box": [0.1, 0.2, 0.85, 0.9]}]}
        """.trimIndent()

        val options = SmartCropEngine.parseVisionCropsJson(raw)
        assertEquals(1, options.size)
        assertEquals(listOf(100, 200, 850, 900), options[0].box0To1000)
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
}
