package com.vaultshot.app.domain.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object PhotoStudioProcessor {

    const val CONTRAST_SCALE = 0.75f

    suspend fun renderEditedBitmap(
        baseBitmap: Bitmap,
        snapshot: StudioEditSnapshot,
        subjectMask: SubjectMaskData?,
        includeCrop: Boolean = true,
        includeMarkup: Boolean = true,
        includeVectorMarkup: Boolean = true,
        includeTextLayers: Boolean = true
    ): Bitmap = withContext(Dispatchers.Default) {
        var current = baseBitmap.copy(Bitmap.Config.ARGB_8888, true)

        // 1. Background Removal / Replacement
        if (snapshot.bgRemoval.mode != BgReplacementMode.NONE && subjectMask != null) {
            val next = applyBackgroundReplacement(current, subjectMask, snapshot.bgRemoval)
            if (next !== current) {
                current.recycle()
                current = next
            }
        }

        // 2. Geometry (Flip, 90° Rotate, Straighten, Crop)
        if (!snapshot.geometry.isIdentity) {
            val next = applyGeometry(current, snapshot.geometry, applyCrop = includeCrop)
            if (next !== current) {
                current.recycle()
                current = next
            }
        }

        // 3. Filter Preset + Tune ColorMatrix pass
        val combinedMatrix = buildCombinedColorMatrix(snapshot.tune, snapshot.filter)
        if (combinedMatrix != null) {
            val next = applyColorMatrix(current, combinedMatrix)
            if (next !== current) {
                current.recycle()
                current = next
            }
        }

        // 4. Pixel-level Contrast S-curve / Clarity / Highlights / Shadows / Vibrance / Sharpness
        val needsDocPass = snapshot.filter == StudioFilterPreset.DOCUMENT_SCAN
        if (snapshot.tune.needsPixelPass || needsDocPass) {
            applyPixelAdjustmentsInPlace(current, snapshot.tune, docScanBoost = needsDocPass)
        }

        // 5. Vignette overlay
        if (snapshot.tune.vignette > 0.01f) {
            applyVignetteInPlace(current, snapshot.tune.vignette)
        }

        // 6. Markup strokes (including Selective Blur / Pixelate brush) & Text overlays
        if (includeMarkup) {
            val strokesToBake = if (includeVectorMarkup) {
                snapshot.markupStrokes
            } else {
                snapshot.markupStrokes.filter {
                    it.mode == MarkupToolMode.BLUR_BRUSH || it.mode == MarkupToolMode.PIXELATE_BRUSH
                }
            }
            val textsToBake = if (includeTextLayers) snapshot.textLayers else emptyList()
            if (strokesToBake.isNotEmpty() || textsToBake.isNotEmpty()) {
                applyMarkupAndTextInPlace(current, strokesToBake, textsToBake)
            }
        }

        current
    }

    fun renderFilterThumbnail(thumbSource: Bitmap, preset: StudioFilterPreset): Bitmap {
        val copy = thumbSource.copy(Bitmap.Config.ARGB_8888, true)
        val matrix = buildCombinedColorMatrix(TuneAdjustments(), preset) ?: return copy
        val graded = applyColorMatrix(copy, matrix)
        copy.recycle()
        if (preset == StudioFilterPreset.DOCUMENT_SCAN) {
            applyPixelAdjustmentsInPlace(graded, TuneAdjustments(sharpness = 0.35f), docScanBoost = true)
        }
        return graded
    }

    private fun applyBackgroundReplacement(
        source: Bitmap,
        mask: SubjectMaskData,
        bgState: BgRemovalState
    ): Bitmap {
        val w = source.width
        val h = source.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val srcPixels = IntArray(w * h)
        source.getPixels(srcPixels, 0, w, 0, 0, w, h)

        val bgPixels: IntArray? = when (bgState.mode) {
            BgReplacementMode.BLUR_BG -> {
                val blurred = createFastBlurredBitmap(source, bgState.blurStrength)
                val arr = IntArray(w * h)
                blurred.getPixels(arr, 0, w, 0, 0, w, h)
                blurred.recycle()
                arr
            }
            else -> null
        }

        val solidColor = bgState.solidColorArgb
        val solidR = Color.red(solidColor)
        val solidG = Color.green(solidColor)
        val solidB = Color.blue(solidColor)

        val outPixels = IntArray(w * h)
        val mw = mask.width
        val mh = mask.height
        val conf = mask.confidence

        for (y in 0 until h) {
            val my = ((y * mh) / h).coerceIn(0, mh - 1)
            val maskRowOffset = my * mw
            val rowOffset = y * w
            for (x in 0 until w) {
                val mx = ((x * mw) / w).coerceIn(0, mw - 1)
                val rawC = conf[maskRowOffset + mx]
                val alpha = smoothStep(0.32f, 0.72f, rawC)
                val px = srcPixels[rowOffset + x]
                val sr = (px shr 16) and 0xFF
                val sg = (px shr 8) and 0xFF
                val sb = px and 0xFF
                val sa = (px ushr 24) and 0xFF

                outPixels[rowOffset + x] = when (bgState.mode) {
                    BgReplacementMode.TRANSPARENT -> {
                        val finalA = (sa * alpha).roundToInt().coerceIn(0, 255)
                        (finalA shl 24) or (sr shl 16) or (sg shl 8) or sb
                    }
                    BgReplacementMode.SOLID_COLOR -> {
                        val inv = 1f - alpha
                        val rr = (sr * alpha + solidR * inv).roundToInt().coerceIn(0, 255)
                        val rg = (sg * alpha + solidG * inv).roundToInt().coerceIn(0, 255)
                        val rb = (sb * alpha + solidB * inv).roundToInt().coerceIn(0, 255)
                        (0xFF shl 24) or (rr shl 16) or (rg shl 8) or rb
                    }
                    BgReplacementMode.BLUR_BG -> {
                        val bpx = bgPixels?.get(rowOffset + x) ?: px
                        val br = (bpx shr 16) and 0xFF
                        val bg = (bpx shr 8) and 0xFF
                        val bb = bpx and 0xFF
                        val inv = 1f - alpha
                        val rr = (sr * alpha + br * inv).roundToInt().coerceIn(0, 255)
                        val rg = (sg * alpha + bg * inv).roundToInt().coerceIn(0, 255)
                        val rb = (sb * alpha + bb * inv).roundToInt().coerceIn(0, 255)
                        (0xFF shl 24) or (rr shl 16) or (rg shl 8) or rb
                    }
                    BgReplacementMode.NONE -> px
                }
            }
        }
        out.setPixels(outPixels, 0, w, 0, 0, w, h)
        return out
    }

    private fun applyGeometry(
        source: Bitmap,
        rawGeo: GeometryState,
        applyCrop: Boolean
    ): Bitmap {
        val geo = rawGeo.normalizedCrop()
        var working = source

        if (geo.flipHorizontal || geo.flipVertical || geo.rotation90Steps != 0) {
            val matrix = Matrix().apply {
                if (geo.flipHorizontal || geo.flipVertical) {
                    postScale(
                        if (geo.flipHorizontal) -1f else 1f,
                        if (geo.flipVertical) -1f else 1f
                    )
                }
                if (geo.rotation90Steps != 0) {
                    postRotate(geo.rotation90Steps * 90f)
                }
            }
            val transformed = Bitmap.createBitmap(working, 0, 0, working.width, working.height, matrix, true)
            if (working !== source) working.recycle()
            working = transformed
        }

        if (abs(geo.straightenDegrees) >= 0.05f) {
            val w = working.width
            val h = working.height
            val rad = abs(geo.straightenDegrees) * PI / 180.0
            val sinA = sin(rad)
            val cosA = cos(rad)
            val scaleW = (w * cosA + h * sinA) / w.coerceAtLeast(1)
            val scaleH = (h * cosA + w * sinA) / h.coerceAtLeast(1)
            val zoomScale = max(scaleW, scaleH).toFloat().coerceAtLeast(1f)

            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val matrix = Matrix().apply {
                postTranslate(-w / 2f, -h / 2f)
                postScale(zoomScale, zoomScale)
                postRotate(geo.straightenDegrees)
                postTranslate(w / 2f, h / 2f)
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(working, matrix, paint)
            if (working !== source) working.recycle()
            working = out
        }

        if (applyCrop && geo.isCropped) {
            val x = (geo.cropLeft * working.width).roundToInt().coerceIn(0, (working.width - 1).coerceAtLeast(0))
            val y = (geo.cropTop * working.height).roundToInt().coerceIn(0, (working.height - 1).coerceAtLeast(0))
            val cw = ((geo.cropRight - geo.cropLeft) * working.width).roundToInt()
                .coerceIn(1, (working.width - x).coerceAtLeast(1))
            val ch = ((geo.cropBottom - geo.cropTop) * working.height).roundToInt()
                .coerceIn(1, (working.height - y).coerceAtLeast(1))
            val cropped = Bitmap.createBitmap(working, x, y, cw, ch)
            if (working !== source) working.recycle()
            working = cropped
        }

        return working
    }

    private fun buildCombinedColorMatrix(
        tune: TuneAdjustments,
        filter: StudioFilterPreset
    ): ColorMatrix? {
        val hasColorMatrixTune = abs(tune.exposure) > 0.005f ||
            abs(tune.saturation) > 0.005f ||
            abs(tune.warmth) > 0.005f ||
            abs(tune.tint) > 0.005f
        if (!hasColorMatrixTune && filter == StudioFilterPreset.ORIGINAL) return null
        val cm = ColorMatrix()

        when (filter) {
            StudioFilterPreset.ORIGINAL -> Unit
            StudioFilterPreset.VIVID -> {
                val sat = ColorMatrix().apply { setSaturation(1.38f) }
                val contrast = createContrastMatrix(1.12f)
                cm.postConcat(sat)
                cm.postConcat(contrast)
            }
            StudioFilterPreset.WARM -> {
                cm.postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.10f, 0f, 0f, 0f, 8f,
                            0f, 1.03f, 0f, 0f, 3f,
                            0f, 0f, 0.88f, 0f, -6f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }
            StudioFilterPreset.COOL -> {
                cm.postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            0.90f, 0f, 0f, 0f, -6f,
                            0f, 1.02f, 0f, 0f, 2f,
                            0f, 0f, 1.14f, 0f, 10f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }
            StudioFilterPreset.BW -> {
                val bw = ColorMatrix().apply { setSaturation(0f) }
                cm.postConcat(bw)
                cm.postConcat(createContrastMatrix(1.14f))
            }
            StudioFilterPreset.HIGH_CONTRAST -> {
                cm.postConcat(createContrastMatrix(1.38f))
                cm.postConcat(ColorMatrix().apply { setSaturation(1.12f) })
            }
            StudioFilterPreset.CINEMATIC -> {
                cm.postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.08f, 0.04f, -0.04f, 0f, 4f,
                            0.01f, 1.03f, 0.02f, 0f, 2f,
                            -0.03f, 0.06f, 1.08f, 0f, 6f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
                cm.postConcat(ColorMatrix().apply { setSaturation(0.90f) })
                cm.postConcat(createContrastMatrix(1.16f))
            }
            StudioFilterPreset.DOCUMENT_SCAN -> {
                cm.postConcat(ColorMatrix().apply { setSaturation(0.20f) })
                cm.postConcat(createContrastMatrix(1.45f))
                cm.postConcat(createExposureMatrix(0.18f))
            }
        }

        if (abs(tune.exposure) > 0.005f) {
            cm.postConcat(createExposureMatrix(tune.exposure))
        }
        if (abs(tune.saturation) > 0.005f) {
            val satFactor = (1f + tune.saturation).coerceIn(0f, 2.2f)
            cm.postConcat(ColorMatrix().apply { setSaturation(satFactor) })
        }
        if (abs(tune.warmth) > 0.005f || abs(tune.tint) > 0.005f) {
            val rScale = (1f + tune.warmth * 0.18f + tune.tint * 0.08f).coerceIn(0.6f, 1.5f)
            val gScale = (1f - tune.tint * 0.14f).coerceIn(0.6f, 1.5f)
            val bScale = (1f - tune.warmth * 0.18f + tune.tint * 0.08f).coerceIn(0.6f, 1.5f)
            val rShift = tune.warmth * 18f
            val bShift = -tune.warmth * 18f
            cm.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        rScale, 0f, 0f, 0f, rShift,
                        0f, gScale, 0f, 0f, -tune.tint * 10f,
                        0f, 0f, bScale, 0f, bShift,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }
        return cm
    }

    private fun createExposureMatrix(exposure: Float): ColorMatrix {
        val gain = 2.0.pow(exposure.toDouble() * 1.15).toFloat()
        val shift = exposure * 22f
        return ColorMatrix(
            floatArrayOf(
                gain, 0f, 0f, 0f, shift,
                0f, gain, 0f, 0f, shift,
                0f, 0f, gain, 0f, shift,
                0f, 0f, 0f, 1f, 0f
            )
        )
    }

    private fun createContrastMatrix(scale: Float): ColorMatrix {
        val translate = (-0.5f * scale + 0.5f) * 255f
        return ColorMatrix(
            floatArrayOf(
                scale, 0f, 0f, 0f, translate,
                0f, scale, 0f, 0f, translate,
                0f, 0f, scale, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
    }

    private fun applyColorMatrix(source: Bitmap, matrix: ColorMatrix): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(matrix)
        }
        canvas.drawBitmap(source, 0f, 0f, paint)
        return out
    }

    private fun applyPixelAdjustmentsInPlace(
        bitmap: Bitmap,
        tune: TuneAdjustments,
        docScanBoost: Boolean
    ) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val shadows = tune.shadows
        val highlights = tune.highlights
        val vibrance = tune.vibrance
        val clarity = tune.clarity
        val hasContrast = abs(tune.contrast) > 0.005f
        val hasClarity = abs(clarity) > 0.01f && w > 8 && h > 8

        val sCurveLut: FloatArray? = if (hasContrast) {
            val alpha = (tune.contrast * CONTRAST_SCALE * 1.75f).coerceIn(-0.65f, 0.92f)
            FloatArray(256) { idx ->
                val x = idx / 255f
                val smooth = x * x * (3f - 2f * x)
                (x + alpha * (smooth - x)).coerceIn(0f, 1f)
            }
        } else {
            null
        }

        // Low-pass luminance map for medium-radius local Clarity (micro-contrast)
        val lowPassLuma: FloatArray? = if (hasClarity) {
            computeLowPassLuminance(pixels, w, h)
        } else {
            null
        }

        if (hasContrast || hasClarity || abs(shadows) > 0.01f || abs(highlights) > 0.01f || abs(vibrance) > 0.01f || docScanBoost) {
            for (i in pixels.indices) {
                val px = pixels[i]
                val a = (px ushr 24) and 0xFF
                if (a == 0) continue
                var r: Float
                var g: Float
                var b: Float
                if (sCurveLut != null) {
                    r = sCurveLut[(px shr 16) and 0xFF]
                    g = sCurveLut[(px shr 8) and 0xFF]
                    b = sCurveLut[px and 0xFF]
                } else {
                    r = ((px shr 16) and 0xFF) / 255f
                    g = ((px shr 8) and 0xFF) / 255f
                    b = (px and 0xFF) / 255f
                }

                val luma = 0.299f * r + 0.587f * g + 0.114f * b

                if (lowPassLuma != null) {
                    val midWeight = (4f * luma * (1f - luma)).coerceIn(0f, 1f)
                    val localDetail = (luma - lowPassLuma[i]) * clarity * 0.68f * midWeight
                    r += localDetail
                    g += localDetail
                    b += localDetail
                }

                if (abs(shadows) > 0.01f) {
                    val shadowMask = (1f - luma).coerceIn(0f, 1f).let { it * it }
                    val delta = shadows * 0.44f * shadowMask
                    r += delta
                    g += delta
                    b += delta
                }
                if (abs(highlights) > 0.01f) {
                    val hiMask = luma.coerceIn(0f, 1f).let { it * it }
                    val delta = highlights * 0.44f * hiMask
                    r += delta
                    g += delta
                    b += delta
                }
                if (abs(vibrance) > 0.01f) {
                    val maxC = max(r, max(g, b))
                    val avg = (r + g + b) / 3f
                    val currentSat = (maxC - min(r, min(g, b))).coerceIn(0f, 1f)
                    val amt = vibrance * (1f - currentSat) * 0.90f
                    r += (r - avg) * amt
                    g += (g - avg) * amt
                    b += (b - avg) * amt
                }
                if (docScanBoost) {
                    val l = 0.299f * r + 0.587f * g + 0.114f * b
                    if (l > 0.68f) {
                        val push = ((l - 0.68f) / 0.32f) * 0.24f
                        r += push
                        g += push
                        b += push
                    } else if (l < 0.38f) {
                        r *= 0.84f
                        g *= 0.84f
                        b *= 0.84f
                    }
                }

                val ri = (r * 255f).roundToInt().coerceIn(0, 255)
                val gi = (g * 255f).roundToInt().coerceIn(0, 255)
                val bi = (b * 255f).roundToInt().coerceIn(0, 255)
                pixels[i] = (a shl 24) or (ri shl 16) or (gi shl 8) or bi
            }
        }

        val sharpAmount = (tune.sharpness + if (docScanBoost) 0.30f else 0f).coerceIn(0f, 1.2f)
        if (sharpAmount > 0.01f && w > 2 && h > 2) {
            val copy = pixels.copyOf()
            val strength = sharpAmount * 1.15f
            for (y in 1 until h - 1) {
                val row = y * w
                for (x in 1 until w - 1) {
                    val idx = row + x
                    val c = copy[idx]
                    val a = (c ushr 24) and 0xFF
                    if (a == 0) continue

                    val up = copy[idx - w]
                    val dn = copy[idx + w]
                    val lf = copy[idx - 1]
                    val rt = copy[idx + 1]

                    val cr = (c shr 16) and 0xFF
                    val cg = (c shr 8) and 0xFF
                    val cb = c and 0xFF

                    val avgR = (((up shr 16) and 0xFF) + ((dn shr 16) and 0xFF) +
                        ((lf shr 16) and 0xFF) + ((rt shr 16) and 0xFF)) * 0.25f
                    val avgG = (((up shr 8) and 0xFF) + ((dn shr 8) and 0xFF) +
                        ((lf shr 8) and 0xFF) + ((rt shr 8) and 0xFF)) * 0.25f
                    val avgB = ((up and 0xFF) + (dn and 0xFF) + (lf and 0xFF) + (rt and 0xFF)) * 0.25f

                    val nr = (cr + (cr - avgR) * strength).roundToInt().coerceIn(0, 255)
                    val ng = (cg + (cg - avgG) * strength).roundToInt().coerceIn(0, 255)
                    val nb = (cb + (cb - avgB) * strength).roundToInt().coerceIn(0, 255)
                    pixels[idx] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
                }
            }
        }

        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun computeLowPassLuminance(pixels: IntArray, w: Int, h: Int): FloatArray {
        val factor = (min(w, h) / 72).coerceIn(4, 16)
        val sw = (w / factor).coerceAtLeast(4)
        val sh = (h / factor).coerceAtLeast(4)
        val grid = FloatArray(sw * sh)
        val counts = IntArray(sw * sh)

        for (y in 0 until h) {
            val gy = ((y * sh) / h).coerceIn(0, sh - 1)
            val gRow = gy * sw
            val row = y * w
            for (x in 0 until w) {
                val gx = ((x * sw) / w).coerceIn(0, sw - 1)
                val px = pixels[row + x]
                val r = ((px shr 16) and 0xFF) / 255f
                val g = ((px shr 8) and 0xFF) / 255f
                val b = (px and 0xFF) / 255f
                grid[gRow + gx] += 0.299f * r + 0.587f * g + 0.114f * b
                counts[gRow + gx]++
            }
        }
        for (i in grid.indices) {
            if (counts[i] > 0) grid[i] /= counts[i].toFloat()
        }

        // 3x3 smoothing pass on coarse grid
        val smoothGrid = FloatArray(sw * sh)
        for (y in 0 until sh) {
            for (x in 0 until sw) {
                var sum = 0f
                var n = 0
                for (dy in -1..1) {
                    val ny = (y + dy).coerceIn(0, sh - 1)
                    for (dx in -1..1) {
                        val nx = (x + dx).coerceIn(0, sw - 1)
                        sum += grid[ny * sw + nx]
                        n++
                    }
                }
                smoothGrid[y * sw + x] = sum / n.toFloat()
            }
        }

        // Bilinear upsample back to full resolution
        val out = FloatArray(w * h)
        for (y in 0 until h) {
            val fy = (y.toFloat() / h) * (sh - 1)
            val y0 = fy.toInt().coerceIn(0, sh - 1)
            val y1 = (y0 + 1).coerceIn(0, sh - 1)
            val wy = fy - y0
            val row = y * w
            for (x in 0 until w) {
                val fx = (x.toFloat() / w) * (sw - 1)
                val x0 = fx.toInt().coerceIn(0, sw - 1)
                val x1 = (x0 + 1).coerceIn(0, sw - 1)
                val wx = fx - x0

                val v00 = smoothGrid[y0 * sw + x0]
                val v10 = smoothGrid[y0 * sw + x1]
                val v01 = smoothGrid[y1 * sw + x0]
                val v11 = smoothGrid[y1 * sw + x1]
                val top = v00 + (v10 - v00) * wx
                val bot = v01 + (v11 - v01) * wx
                out[row + x] = top + (bot - top) * wy
            }
        }
        return out
    }

    private fun applyVignetteInPlace(bitmap: Bitmap, strength: Float) {
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val radius = sqrt(w * w + h * h) * 0.56f
        val edgeAlpha = (strength.coerceIn(0f, 1f) * 210f).roundToInt().coerceIn(0, 225)
        val gradient = RadialGradient(
            w * 0.5f,
            h * 0.5f,
            radius.coerceAtLeast(1f),
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(edgeAlpha, 0, 0, 0)),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = gradient
        }
        canvas.drawRect(0f, 0f, w, h, paint)
    }

    private fun applyMarkupAndTextInPlace(
        bitmap: Bitmap,
        strokes: List<MarkupStroke>,
        textLayers: List<TextOverlayLayer>
    ) {
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val minDim = min(w, h).coerceAtLeast(1f)
        val canvas = Canvas(bitmap)

        val hasBlur = strokes.any { it.mode == MarkupToolMode.BLUR_BRUSH }
        val hasPixelate = strokes.any { it.mode == MarkupToolMode.PIXELATE_BRUSH }
        val blurBitmap = if (hasBlur) createFastBlurredBitmap(bitmap, 0.85f) else null
        val pixelBitmap = if (hasPixelate) createPixelatedBitmap(bitmap) else null

        try {
            strokes.forEach { stroke ->
                if (stroke.points.isEmpty()) return@forEach
                val pxWidth = (stroke.strokeWidthNorm * minDim).coerceAtLeast(4f)

                when (stroke.mode) {
                    MarkupToolMode.BLUR_BRUSH, MarkupToolMode.PIXELATE_BRUSH -> {
                        val effectBitmap = if (stroke.mode == MarkupToolMode.BLUR_BRUSH) blurBitmap else pixelBitmap
                        if (effectBitmap != null) {
                            drawSelectiveEffectStroke(canvas, effectBitmap, stroke.points, pxWidth, w, h)
                        }
                    }

                    MarkupToolMode.PEN, MarkupToolMode.HIGHLIGHTER -> {
                        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.STROKE
                            strokeCap = Paint.Cap.ROUND
                            strokeJoin = Paint.Join.ROUND
                            strokeWidth = if (stroke.mode == MarkupToolMode.HIGHLIGHTER) pxWidth * 2.1f else pxWidth
                            color = stroke.colorArgb
                            alpha = if (stroke.mode == MarkupToolMode.HIGHLIGHTER) 115 else 255
                        }
                        if (stroke.points.size == 1) {
                            val pt = stroke.points.first()
                            paint.style = Paint.Style.FILL
                            canvas.drawCircle(pt.x * w, pt.y * h, paint.strokeWidth * 0.5f, paint)
                        } else {
                            val path = buildSmoothPath(stroke.points, w, h)
                            canvas.drawPath(path, paint)
                        }
                    }

                    MarkupToolMode.ARROW -> {
                        val start = stroke.points.first()
                        val end = stroke.points.last()
                        val sx = start.x * w
                        val sy = start.y * h
                        val ex = end.x * w
                        val ey = end.y * h
                        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.STROKE
                            strokeCap = Paint.Cap.ROUND
                            strokeJoin = Paint.Join.ROUND
                            strokeWidth = pxWidth
                            color = stroke.colorArgb
                        }
                        canvas.drawLine(sx, sy, ex, ey, paint)
                        val angle = atan2((ey - sy).toDouble(), (ex - sx).toDouble())
                        val headLen = (pxWidth * 3.4f).coerceAtLeast(22f)
                        val wing1X = (ex - headLen * cos(angle - PI / 6.0)).toFloat()
                        val wing1Y = (ey - headLen * sin(angle - PI / 6.0)).toFloat()
                        val wing2X = (ex - headLen * cos(angle + PI / 6.0)).toFloat()
                        val wing2Y = (ey - headLen * sin(angle + PI / 6.0)).toFloat()
                        canvas.drawLine(ex, ey, wing1X, wing1Y, paint)
                        canvas.drawLine(ex, ey, wing2X, wing2Y, paint)
                    }

                    MarkupToolMode.RECTANGLE -> {
                        val start = stroke.points.first()
                        val end = stroke.points.last()
                        val rect = RectF(
                            min(start.x, end.x) * w,
                            min(start.y, end.y) * h,
                            max(start.x, end.x) * w,
                            max(start.y, end.y) * h
                        )
                        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.STROKE
                            strokeWidth = pxWidth
                            color = stroke.colorArgb
                        }
                        canvas.drawRoundRect(rect, pxWidth * 0.8f, pxWidth * 0.8f, paint)
                    }

                    MarkupToolMode.CIRCLE -> {
                        val start = stroke.points.first()
                        val end = stroke.points.last()
                        val rect = RectF(
                            min(start.x, end.x) * w,
                            min(start.y, end.y) * h,
                            max(start.x, end.x) * w,
                            max(start.y, end.y) * h
                        )
                        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            style = Paint.Style.STROKE
                            strokeWidth = pxWidth
                            color = stroke.colorArgb
                        }
                        canvas.drawOval(rect, paint)
                    }

                    MarkupToolMode.TEXT -> Unit
                }
            }

            textLayers.forEach { layer ->
                if (layer.text.isBlank()) return@forEach
                val baseTextSize = (minDim * 0.062f * layer.scale).coerceIn(18f, minDim * 0.35f)
                val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = layer.colorArgb
                    textSize = baseTextSize
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    textAlign = Paint.Align.CENTER
                    if (!layer.hasBackgroundPill) {
                        setShadowLayer(baseTextSize * 0.14f, 0f, baseTextSize * 0.06f, Color.argb(180, 0, 0, 0))
                    }
                }
                val lines = layer.text.split("\n")
                val fm = textPaint.fontMetrics
                val lineHeight = (fm.descent - fm.ascent) * 1.15f
                val maxLineWidth = lines.maxOfOrNull { textPaint.measureText(it) } ?: 0f
                val totalHeight = lineHeight * lines.size
                val padX = baseTextSize * 0.55f
                val padY = baseTextSize * 0.34f

                canvas.save()
                canvas.translate(layer.xNorm * w, layer.yNorm * h)
                canvas.rotate(layer.rotationDeg)

                if (layer.hasBackgroundPill) {
                    val pillRect = RectF(
                        -maxLineWidth / 2f - padX,
                        -totalHeight / 2f - padY,
                        maxLineWidth / 2f + padX,
                        totalHeight / 2f + padY
                    )
                    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = layer.bgColorArgb
                        style = Paint.Style.FILL
                    }
                    canvas.drawRoundRect(pillRect, baseTextSize * 0.42f, baseTextSize * 0.42f, bgPaint)
                }

                val startY = -totalHeight / 2f - fm.ascent + (lineHeight - (fm.descent - fm.ascent)) * 0.5f
                lines.forEachIndexed { idx, line ->
                    canvas.drawText(line, 0f, startY + idx * lineHeight, textPaint)
                }
                canvas.restore()
            }
        } finally {
            blurBitmap?.recycle()
            pixelBitmap?.recycle()
        }
    }

    private fun drawSelectiveEffectStroke(
        canvas: Canvas,
        effectBitmap: Bitmap,
        points: List<NormPoint>,
        strokeWidthPx: Float,
        w: Float,
        h: Float
    ) {
        val layerId = canvas.saveLayer(0f, 0f, w, h, null)
        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = strokeWidthPx * 2.2f
        }
        if (points.size == 1) {
            val pt = points.first()
            maskPaint.style = Paint.Style.FILL
            canvas.drawCircle(pt.x * w, pt.y * h, maskPaint.strokeWidth * 0.5f, maskPaint)
        } else {
            canvas.drawPath(buildSmoothPath(points, w, h), maskPaint)
        }
        val srcInPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        }
        canvas.drawBitmap(effectBitmap, 0f, 0f, srcInPaint)
        canvas.restoreToCount(layerId)
    }

    private fun buildSmoothPath(points: List<NormPoint>, w: Float, h: Float): Path {
        val path = Path()
        val first = points.first()
        path.moveTo(first.x * w, first.y * h)
        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val curr = points[i]
            val midX = ((prev.x + curr.x) * 0.5f) * w
            val midY = ((prev.y + curr.y) * 0.5f) * h
            path.quadTo(prev.x * w, prev.y * h, midX, midY)
        }
        val last = points.last()
        path.lineTo(last.x * w, last.y * h)
        return path
    }

    private fun createFastBlurredBitmap(source: Bitmap, strength: Float): Bitmap {
        val w = source.width
        val h = source.height
        val factor = (6f + strength.coerceIn(0.1f, 1f) * 18f).roundToInt().coerceIn(4, 28)
        val smallW = (w / factor).coerceAtLeast(8)
        val smallH = (h / factor).coerceAtLeast(8)
        val small = Bitmap.createScaledBitmap(source, smallW, smallH, true)
        boxBlurInPlace(small, radius = 2)
        val up = Bitmap.createScaledBitmap(small, w, h, true)
        small.recycle()
        return up
    }

    private fun createPixelatedBitmap(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val block = (min(w, h) / 36).coerceIn(10, 44)
        val smallW = (w / block).coerceAtLeast(6)
        val smallH = (h / block).coerceAtLeast(6)
        val small = Bitmap.createScaledBitmap(source, smallW, smallH, false)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint().apply { isFilterBitmap = false }
        canvas.drawBitmap(small, null, Rect(0, 0, w, h), paint)
        small.recycle()
        return out
    }

    private fun boxBlurInPlace(bitmap: Bitmap, radius: Int) {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 3 || h < 3 || radius < 1) return
        val pixels = IntArray(w * h)
        val temp = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var r = 0
                var g = 0
                var b = 0
                var count = 0
                for (dx in -radius..radius) {
                    val nx = (x + dx).coerceIn(0, w - 1)
                    val px = pixels[row + nx]
                    r += (px shr 16) and 0xFF
                    g += (px shr 8) and 0xFF
                    b += px and 0xFF
                    count++
                }
                temp[row + x] = (0xFF shl 24) or ((r / count) shl 16) or ((g / count) shl 8) or (b / count)
            }
        }
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var r = 0
                var g = 0
                var b = 0
                var count = 0
                for (dy in -radius..radius) {
                    val ny = (y + dy).coerceIn(0, h - 1)
                    val px = temp[ny * w + x]
                    r += (px shr 16) and 0xFF
                    g += (px shr 8) and 0xFF
                    b += px and 0xFF
                    count++
                }
                pixels[row + x] = (0xFF shl 24) or ((r / count) shl 16) or ((g / count) shl 8) or (b / count)
            }
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}