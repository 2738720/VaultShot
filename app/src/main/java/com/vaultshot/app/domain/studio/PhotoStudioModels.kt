package com.vaultshot.app.domain.studio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

enum class StudioToolTab(val label: String) {
    TUNE("Tune"),
    RETOUCH("Retouch"),
    GEOMETRY("Geometry"),
    FILTERS("Filters"),
    MARKUP("Markup"),
    BG_REMOVE("Cutout")
}

enum class RetouchToolMode(val label: String) {
    SPOT_HEAL("Blemish Heal"),
    OBJECT_REMOVE("Object Erase"),
    SKIN_SMOOTH("Skin Smooth")
}

enum class TuneParam(val label: String, val min: Float = -1f, val max: Float = 1f) {
    EXPOSURE("Exposure", -1f, 1f),
    CONTRAST("Contrast", -1f, 1f),
    CLARITY("Clarity", -1f, 1f),
    HIGHLIGHTS("Highlights", -1f, 1f),
    SHADOWS("Shadows", -1f, 1f),
    SATURATION("Saturation", -1f, 1f),
    VIBRANCE("Vibrance", -1f, 1f),
    WARMTH("Warmth", -1f, 1f),
    TINT("Tint", -1f, 1f),
    SHARPNESS("Sharpness", 0f, 1f),
    VIGNETTE("Vignette", 0f, 1f)
}

data class TuneAdjustments(
    val exposure: Float = 0f,
    val contrast: Float = 0f,
    val clarity: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val saturation: Float = 0f,
    val vibrance: Float = 0f,
    val warmth: Float = 0f,
    val tint: Float = 0f,
    val sharpness: Float = 0f,
    val vignette: Float = 0f
) {
    val isIdentity: Boolean
        get() = abs(exposure) < 0.005f &&
            abs(contrast) < 0.005f &&
            abs(clarity) < 0.005f &&
            abs(highlights) < 0.005f &&
            abs(shadows) < 0.005f &&
            abs(saturation) < 0.005f &&
            abs(vibrance) < 0.005f &&
            abs(warmth) < 0.005f &&
            abs(tint) < 0.005f &&
            abs(sharpness) < 0.005f &&
            abs(vignette) < 0.005f

    val needsPixelPass: Boolean
        get() = abs(contrast) > 0.01f ||
            abs(clarity) > 0.01f ||
            abs(highlights) > 0.01f ||
            abs(shadows) > 0.01f ||
            abs(vibrance) > 0.01f ||
            sharpness > 0.01f

    fun getValue(param: TuneParam): Float = when (param) {
        TuneParam.EXPOSURE -> exposure
        TuneParam.CONTRAST -> contrast
        TuneParam.CLARITY -> clarity
        TuneParam.HIGHLIGHTS -> highlights
        TuneParam.SHADOWS -> shadows
        TuneParam.SATURATION -> saturation
        TuneParam.VIBRANCE -> vibrance
        TuneParam.WARMTH -> warmth
        TuneParam.TINT -> tint
        TuneParam.SHARPNESS -> sharpness
        TuneParam.VIGNETTE -> vignette
    }

    fun withValue(param: TuneParam, value: Float): TuneAdjustments {
        val clamped = value.coerceIn(param.min, param.max)
        return when (param) {
            TuneParam.EXPOSURE -> copy(exposure = clamped)
            TuneParam.CONTRAST -> copy(contrast = clamped)
            TuneParam.CLARITY -> copy(clarity = clamped)
            TuneParam.HIGHLIGHTS -> copy(highlights = clamped)
            TuneParam.SHADOWS -> copy(shadows = clamped)
            TuneParam.SATURATION -> copy(saturation = clamped)
            TuneParam.VIBRANCE -> copy(vibrance = clamped)
            TuneParam.WARMTH -> copy(warmth = clamped)
            TuneParam.TINT -> copy(tint = clamped)
            TuneParam.SHARPNESS -> copy(sharpness = clamped)
            TuneParam.VIGNETTE -> copy(vignette = clamped)
        }
    }
}

enum class StudioFilterPreset(val label: String) {
    ORIGINAL("Original"),
    VIVID("Vivid"),
    WARM("Warm"),
    COOL("Cool"),
    BW("B&W"),
    HIGH_CONTRAST("High Contrast"),
    CINEMATIC("Cinematic"),
    DOCUMENT_SCAN("Doc Scan")
}

enum class CropAspectPreset(val label: String, val ratio: Float?) {
    FREEFORM("Free", null),
    ORIGINAL("Original", -1f),
    SQUARE_1_1("1:1", 1f),
    RATIO_4_3("4:3", 4f / 3f),
    RATIO_16_9("16:9", 16f / 9f)
}

data class GeometryState(
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 1f,
    val cropBottom: Float = 1f,
    val straightenDegrees: Float = 0f,
    val rotation90Steps: Int = 0, // 0, 1, 2, 3
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val aspectPreset: CropAspectPreset = CropAspectPreset.FREEFORM
) {
    val isCropped: Boolean
        get() = cropLeft > 0.002f || cropTop > 0.002f || cropRight < 0.998f || cropBottom < 0.998f

    val isIdentity: Boolean
        get() = !isCropped &&
            abs(straightenDegrees) < 0.05f &&
            (rotation90Steps % 4 == 0) &&
            !flipHorizontal &&
            !flipVertical

    fun normalizedCrop(): GeometryState {
        val l = cropLeft.coerceIn(0f, 0.92f)
        val t = cropTop.coerceIn(0f, 0.92f)
        val r = cropRight.coerceIn(l + 0.08f, 1f)
        val b = cropBottom.coerceIn(t + 0.08f, 1f)
        return copy(
            cropLeft = l,
            cropTop = t,
            cropRight = r,
            cropBottom = b,
            straightenDegrees = straightenDegrees.coerceIn(-45f, 45f),
            rotation90Steps = ((rotation90Steps % 4) + 4) % 4
        )
    }

    fun mapPreviewNormToBaseNorm(u: Float, v: Float, baseWidth: Int, baseHeight: Int): NormPoint {
        if (isIdentity) {
            return NormPoint(u.coerceIn(0f, 1f), v.coerceIn(0f, 1f))
        }
        val geo = normalizedCrop()
        var x = if (geo.isCropped) {
            geo.cropLeft + u * (geo.cropRight - geo.cropLeft)
        } else {
            u
        }
        var y = if (geo.isCropped) {
            geo.cropTop + v * (geo.cropBottom - geo.cropTop)
        } else {
            v
        }

        val w = (if (geo.rotation90Steps % 2 == 1) baseHeight else baseWidth).coerceAtLeast(1).toFloat()
        val h = (if (geo.rotation90Steps % 2 == 1) baseWidth else baseHeight).coerceAtLeast(1).toFloat()

        if (abs(geo.straightenDegrees) >= 0.05f) {
            val radAbs = abs(geo.straightenDegrees) * PI / 180.0
            val sinA = sin(radAbs)
            val cosA = cos(radAbs)
            val scaleW = (w * cosA + h * sinA) / w
            val scaleH = (h * cosA + w * sinA) / h
            val zoomScale = max(scaleW, scaleH).toFloat().coerceAtLeast(1f)

            val dx = ((x - 0.5f) * w) / zoomScale
            val dy = ((y - 0.5f) * h) / zoomScale
            val invRad = -geo.straightenDegrees * PI / 180.0
            val c = cos(invRad).toFloat()
            val s = sin(invRad).toFloat()
            val rx = dx * c - dy * s
            val ry = dx * s + dy * c
            x = 0.5f + rx / w
            y = 0.5f + ry / h
        }

        val rotPair = when (geo.rotation90Steps) {
            1 -> y to (1f - x)
            2 -> (1f - x) to (1f - y)
            3 -> (1f - y) to x
            else -> x to y
        }
        x = if (geo.flipHorizontal) 1f - rotPair.first else rotPair.first
        y = if (geo.flipVertical) 1f - rotPair.second else rotPair.second

        return NormPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
    }
}

data class NormPoint(val x: Float, val y: Float)

data class PendingRetouchStroke(
    val id: Long,
    val points: List<NormPoint>,
    val brushWidthNorm: Float
)

enum class MarkupToolMode(val label: String) {
    TEXT("Text"),
    PEN("Pen"),
    HIGHLIGHTER("Highlighter"),
    ARROW("Arrow"),
    RECTANGLE("Rect"),
    CIRCLE("Circle"),
    BLUR_BRUSH("Blur"),
    PIXELATE_BRUSH("Pixelate")
}

data class MarkupStroke(
    val id: Long,
    val mode: MarkupToolMode,
    val points: List<NormPoint>,
    val colorArgb: Int,
    val strokeWidthNorm: Float
)

data class TextOverlayLayer(
    val id: Long,
    val text: String,
    val xNorm: Float = 0.5f,
    val yNorm: Float = 0.5f,
    val scale: Float = 1f,
    val rotationDeg: Float = 0f,
    val colorArgb: Int = 0xFFFFFFFF.toInt(),
    val hasBackgroundPill: Boolean = true,
    val bgColorArgb: Int = 0xB8090E17.toInt()
)

enum class BgReplacementMode(val label: String) {
    NONE("Original"),
    TRANSPARENT("Transparent"),
    SOLID_COLOR("Solid Color"),
    BLUR_BG("Blur BG")
}

data class BgRemovalState(
    val mode: BgReplacementMode = BgReplacementMode.NONE,
    val solidColorArgb: Int = 0xFFFFFFFF.toInt(),
    val blurStrength: Float = 0.65f
) {
    val isTransparentOutput: Boolean
        get() = mode == BgReplacementMode.TRANSPARENT
}

data class StudioEditSnapshot(
    val baseRevisionId: Int = 0,
    val tune: TuneAdjustments = TuneAdjustments(),
    val geometry: GeometryState = GeometryState(),
    val filter: StudioFilterPreset = StudioFilterPreset.ORIGINAL,
    val markupStrokes: List<MarkupStroke> = emptyList(),
    val textLayers: List<TextOverlayLayer> = emptyList(),
    val bgRemoval: BgRemovalState = BgRemovalState()
) {
    val hasAnyEdits: Boolean
        get() = baseRevisionId != 0 ||
            !tune.isIdentity ||
            !geometry.isIdentity ||
            filter != StudioFilterPreset.ORIGINAL ||
            markupStrokes.isNotEmpty() ||
            textLayers.isNotEmpty() ||
            bgRemoval.mode != BgReplacementMode.NONE
}

data class SubjectMaskData(
    val width: Int,
    val height: Int,
    val confidence: FloatArray
)