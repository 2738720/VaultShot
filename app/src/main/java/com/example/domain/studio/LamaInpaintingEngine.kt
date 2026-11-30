package com.example.domain.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter

data class InpaintingOutcome(
    val bitmap: Bitmap,
    val usedNeuralModel: Boolean
)

/**
 * On-device AI Retouch & Magic Eraser engine.
 *
 * Uses the optional on-demand LaMa-Dilated LiteRT model (`lama_dilated.tflite`):
 * - Input image tensor: `[1, 512, 512, 3]` Float32 RGB normalized `[0, 1]`
 * - Input mask tensor:  `[1, 512, 512, 1]` Float32 where `1.0f = inpaint`, `0.0f = keep`
 * - Output image tensor: `[1, 512, 512, 3]` Float32 RGB (handles both `[0, 1]` and `[0, 255]` ranges)
 *
 * Strictly executes on `Dispatchers.Default`, closes the `Interpreter` immediately after inference,
 * and recycles all temporary Bitmaps to stay smooth on 4 GB RAM devices.
 */
object LamaInpaintingEngine {

    private const val TAG = "LamaInpaintingEngine"
    private const val MODEL_DIM = 512

    suspend fun runRetouchOrErase(
        source: Bitmap,
        strokes: List<BrushMaskStroke>,
        modelFile: File?,
        isRetouchMode: Boolean
    ): Result<InpaintingOutcome> = withContext(Dispatchers.Default) {
        runCatching {
            require(strokes.isNotEmpty()) { "Paint over the area you want to remove first." }
            val w = source.width
            val h = source.height
            require(w >= 16 && h >= 16) { "Image is too small to inpaint." }

            // Rasterize binary mask in image coordinates
            val fullMask = rasterizeMask(w, h, strokes)
            val bounds = computeMaskBounds(fullMask)
                ?: run {
                    fullMask.recycle()
                    throw IllegalArgumentException("No masked pixels found.")
                }

            try {
                if (modelFile != null && modelFile.exists() && modelFile.length() > 1_000_000L) {
                    val resultBitmap = runLamaModelOnCrop(
                        source = source,
                        fullMask = fullMask,
                        maskBounds = bounds,
                        modelFile = modelFile,
                        tightRetouchPatch = isRetouchMode
                    )
                    InpaintingOutcome(bitmap = resultBitmap, usedNeuralModel = true)
                } else if (isRetouchMode) {
                    // Fast local texture-healing fallback when LaMa-Dilated isn't downloaded yet
                    val healed = runLocalTextureHealing(
                        source = source,
                        fullMask = fullMask,
                        maskBounds = bounds
                    )
                    InpaintingOutcome(bitmap = healed, usedNeuralModel = false)
                } else {
                    throw IllegalStateException("LaMa-Dilated Inpainting model is not downloaded yet.")
                }
            } finally {
                if (!fullMask.isRecycled) fullMask.recycle()
            }
        }
    }

    private fun runLamaModelOnCrop(
        source: Bitmap,
        fullMask: Bitmap,
        maskBounds: Rect,
        modelFile: File,
        tightRetouchPatch: Boolean
    ): Bitmap {
        val w = source.width
        val h = source.height

        // Choose crop square around the painted region:
        // - AI Retouch: tight 512x512 (or proportional) patch centered on the blemish for crisp skin detail
        // - Magic Eraser: square context window ~2.4x the mask size so LaMa sees surrounding structure
        val maskW = maskBounds.width().coerceAtLeast(8)
        val maskH = maskBounds.height().coerceAtLeast(8)
        val cx = maskBounds.centerX()
        val cy = maskBounds.centerY()

        val desiredSide = if (tightRetouchPatch) {
            max(MODEL_DIM, (max(maskW, maskH) * 3.0f).roundToInt())
                .coerceAtMost(min(w, h).coerceAtLeast(MODEL_DIM))
        } else {
            max(MODEL_DIM, (max(maskW, maskH) * 2.5f).roundToInt())
                .coerceAtMost(max(w, h))
        }

        val cropW = desiredSide.coerceAtMost(w).coerceAtLeast(16)
        val cropH = desiredSide.coerceAtMost(h).coerceAtLeast(16)
        val cropLeft = (cx - cropW / 2).coerceIn(0, (w - cropW).coerceAtLeast(0))
        val cropTop = (cy - cropH / 2).coerceIn(0, (h - cropH).coerceAtLeast(0))
        val cropRect = Rect(cropLeft, cropTop, cropLeft + cropW, cropTop + cropH)

        val patchSource = Bitmap.createBitmap(source, cropRect.left, cropRect.top, cropRect.width(), cropRect.height())
        val patchMask = Bitmap.createBitmap(fullMask, cropRect.left, cropRect.top, cropRect.width(), cropRect.height())
        val scaledImg = Bitmap.createScaledBitmap(patchSource, MODEL_DIM, MODEL_DIM, true)
        val scaledMask = Bitmap.createScaledBitmap(patchMask, MODEL_DIM, MODEL_DIM, false)

        var inpainted512: Bitmap? = null
        var inpaintedPatch: Bitmap? = null

        try {
            inpainted512 = invokeLamaInterpreter(modelFile, scaledImg, scaledMask)
            inpaintedPatch = if (cropRect.width() != MODEL_DIM || cropRect.height() != MODEL_DIM) {
                Bitmap.createScaledBitmap(inpainted512, cropRect.width(), cropRect.height(), true)
            } else {
                inpainted512
            }

            // Feather-blend only the painted region seamlessly back onto a fresh copy of source
            val output = source.copy(Bitmap.Config.ARGB_8888, true)
            featherBlendPatchIntoOutput(
                output = output,
                inpaintedPatch = inpaintedPatch,
                patchMask = patchMask,
                cropRect = cropRect,
                featherRadiusPx = if (tightRetouchPatch) 10 else 14
            )
            return output
        } finally {
            patchSource.recycle()
            patchMask.recycle()
            if (scaledImg !== patchSource && !scaledImg.isRecycled) scaledImg.recycle()
            if (scaledMask !== patchMask && !scaledMask.isRecycled) scaledMask.recycle()
            if (inpaintedPatch != null && inpaintedPatch !== inpainted512 && !inpaintedPatch.isRecycled) {
                inpaintedPatch.recycle()
            }
            if (inpainted512 != null && !inpainted512.isRecycled) {
                inpainted512.recycle()
            }
        }
    }

    private fun invokeLamaInterpreter(
        modelFile: File,
        img512: Bitmap,
        mask512: Bitmap
    ): Bitmap {
        val options = Interpreter.Options().apply {
            setNumThreads(min(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(2)))
        }
        val interpreter = Interpreter(modelFile, options)
        try {
            val pixelCount = MODEL_DIM * MODEL_DIM
            val imgPixels = IntArray(pixelCount)
            val maskPixels = IntArray(pixelCount)
            img512.getPixels(imgPixels, 0, MODEL_DIM, 0, 0, MODEL_DIM, MODEL_DIM)
            mask512.getPixels(maskPixels, 0, MODEL_DIM, 0, 0, MODEL_DIM, MODEL_DIM)

            val imageBuffer = ByteBuffer.allocateDirect(pixelCount * 3 * 4)
                .order(ByteOrder.nativeOrder())
            val maskBuffer = ByteBuffer.allocateDirect(pixelCount * 1 * 4)
                .order(ByteOrder.nativeOrder())

            for (i in 0 until pixelCount) {
                val px = imgPixels[i]
                imageBuffer.putFloat(((px shr 16) and 0xFF) / 255f)
                imageBuffer.putFloat(((px shr 8) and 0xFF) / 255f)
                imageBuffer.putFloat((px and 0xFF) / 255f)

                val mVal = if (((maskPixels[i] shr 16) and 0xFF) > 127) 1.0f else 0.0f
                maskBuffer.putFloat(mVal)
            }
            imageBuffer.rewind()
            maskBuffer.rewind()

            // Dynamically determine which input index is [1,512,512,3] vs [1,512,512,1]
            val input0Shape = interpreter.getInputTensor(0).shape()
            val inputs: Array<Any> = if (input0Shape.lastOrNull() == 1) {
                arrayOf(maskBuffer, imageBuffer)
            } else {
                arrayOf(imageBuffer, maskBuffer)
            }

            val outputBuffer = ByteBuffer.allocateDirect(pixelCount * 3 * 4)
                .order(ByteOrder.nativeOrder())
            val outputs = mutableMapOf<Int, Any>(0 to outputBuffer)

            interpreter.runForMultipleInputsOutputs(inputs, outputs)
            outputBuffer.rewind()

            val outFloats = FloatArray(pixelCount * 3)
            outputBuffer.asFloatBuffer().get(outFloats)

            // Auto-detect [0..1] vs [0..255] output scale
            var maxVal = 0f
            for (i in 0 until min(outFloats.size, 6000) step 17) {
                if (outFloats[i] > maxVal) maxVal = outFloats[i]
            }
            val multiplier = if (maxVal <= 1.5f) 255f else 1f

            val outPixels = IntArray(pixelCount)
            var idx = 0
            for (i in 0 until pixelCount) {
                val r = (outFloats[idx++] * multiplier).roundToInt().coerceIn(0, 255)
                val g = (outFloats[idx++] * multiplier).roundToInt().coerceIn(0, 255)
                val b = (outFloats[idx++] * multiplier).roundToInt().coerceIn(0, 255)
                outPixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }

            return Bitmap.createBitmap(MODEL_DIM, MODEL_DIM, Bitmap.Config.ARGB_8888).apply {
                setPixels(outPixels, 0, MODEL_DIM, 0, 0, MODEL_DIM, MODEL_DIM)
            }
        } catch (e: Exception) {
            Log.e(TAG, "LaMa-Dilated inference failed: ${e.message}", e)
            throw e
        } finally {
            runCatching { interpreter.close() }
        }
    }

    /**
     * Smoothly feathers the mask edge so the inpainted region blends seamlessly into untouched
     * original pixels without hard seams.
     */
    private fun featherBlendPatchIntoOutput(
        output: Bitmap,
        inpaintedPatch: Bitmap,
        patchMask: Bitmap,
        cropRect: Rect,
        featherRadiusPx: Int
    ) {
        val pw = cropRect.width()
        val ph = cropRect.height()
        val origPixels = IntArray(pw * ph)
        val genPixels = IntArray(pw * ph)
        val maskPixels = IntArray(pw * ph)

        output.getPixels(origPixels, 0, pw, cropRect.left, cropRect.top, pw, ph)
        inpaintedPatch.getPixels(genPixels, 0, pw, 0, 0, pw, ph)
        patchMask.getPixels(maskPixels, 0, pw, 0, 0, pw, ph)

        // Build soft alpha field by dilating + box-blurring the binary mask slightly
        val alphaField = FloatArray(pw * ph) { idx ->
            if (((maskPixels[idx] shr 16) and 0xFF) > 127) 1f else 0f
        }
        val blurRadius = featherRadiusPx.coerceIn(3, 18)
        val softAlpha = separableBoxBlur(alphaField, pw, ph, blurRadius)

        for (i in origPixels.indices) {
            // Keep full strength inside mask, smoothly fall off around edges
            val blend = max(alphaField[i], softAlpha[i]).coerceIn(0f, 1f)
            if (blend <= 0.005f) continue
            val opx = origPixels[i]
            val gpx = genPixels[i]
            val oa = (opx ushr 24) and 0xFF
            val or = (opx shr 16) and 0xFF
            val og = (opx shr 8) and 0xFF
            val ob = opx and 0xFF

            val gr = (gpx shr 16) and 0xFF
            val gg = (gpx shr 8) and 0xFF
            val gb = gpx and 0xFF

            val inv = 1f - blend
            val rr = (or * inv + gr * blend).roundToInt().coerceIn(0, 255)
            val rg = (og * inv + gg * blend).roundToInt().coerceIn(0, 255)
            val rb = (ob * inv + gb * blend).roundToInt().coerceIn(0, 255)
            origPixels[i] = (oa shl 24) or (rr shl 16) or (rg shl 8) or rb
        }

        output.setPixels(origPixels, 0, pw, cropRect.left, cropRect.top, pw, ph)
    }

    /**
     * Fast local texture-healing fallback for AI Retouch (spots/blemishes) when the
     * 174 MB LaMa-Dilated model hasn't been downloaded yet.
     * Uses iterative multi-directional boundary diffusion + subtle natural grain preservation.
     */
    private fun runLocalTextureHealing(
        source: Bitmap,
        fullMask: Bitmap,
        maskBounds: Rect
    ): Bitmap {
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        val w = output.width
        val h = output.height

        val pad = max(24, (max(maskBounds.width(), maskBounds.height()) * 0.65f).roundToInt())
        val left = (maskBounds.left - pad).coerceAtLeast(0)
        val top = (maskBounds.top - pad).coerceAtLeast(0)
        val right = (maskBounds.right + pad).coerceAtMost(w)
        val bottom = (maskBounds.bottom + pad).coerceAtMost(h)
        val pw = (right - left).coerceAtLeast(1)
        val ph = (bottom - top).coerceAtLeast(1)

        val pixels = IntArray(pw * ph)
        val maskPx = IntArray(pw * ph)
        output.getPixels(pixels, 0, pw, left, top, pw, ph)
        fullMask.getPixels(maskPx, 0, pw, left, top, pw, ph)

        val isMasked = BooleanArray(pw * ph) { ((maskPx[it] shr 16) and 0xFF) > 127 }
        val rBuf = FloatArray(pw * ph) { ((pixels[it] shr 16) and 0xFF).toFloat() }
        val gBuf = FloatArray(pw * ph) { ((pixels[it] shr 8) and 0xFF).toFloat() }
        val bBuf = FloatArray(pw * ph) { (pixels[it] and 0xFF).toFloat() }

        // Initialize masked pixels with mean boundary ring color so diffusion converges fast
        var ringR = 0f
        var ringG = 0f
        var ringB = 0f
        var ringCount = 0
        for (y in 1 until ph - 1) {
            val row = y * pw
            for (x in 1 until pw - 1) {
                val i = row + x
                if (!isMasked[i] && (isMasked[i - 1] || isMasked[i + 1] || isMasked[i - pw] || isMasked[i + pw])) {
                    ringR += rBuf[i]
                    ringG += gBuf[i]
                    ringB += bBuf[i]
                    ringCount++
                }
            }
        }
        if (ringCount > 0) {
            val avgR = ringR / ringCount
            val avgG = ringG / ringCount
            val avgB = ringB / ringCount
            for (i in isMasked.indices) {
                if (isMasked[i]) {
                    rBuf[i] = avgR
                    gBuf[i] = avgG
                    bBuf[i] = avgB
                }
            }
        }

        // Fast Gauss-Seidel harmonic inpainting iterations for smooth blemish removal
        val iterations = (max(maskBounds.width(), maskBounds.height()) * 1.4f).roundToInt().coerceIn(28, 95)
        for (iter in 0 until iterations) {
            for (y in 1 until ph - 1) {
                val row = y * pw
                for (x in 1 until pw - 1) {
                    val i = row + x
                    if (!isMasked[i]) continue
                    rBuf[i] = 0.25f * (rBuf[i - 1] + rBuf[i + 1] + rBuf[i - pw] + rBuf[i + pw])
                    gBuf[i] = 0.25f * (gBuf[i - 1] + gBuf[i + 1] + gBuf[i - pw] + gBuf[i + pw])
                    bBuf[i] = 0.25f * (bBuf[i - 1] + bBuf[i + 1] + bBuf[i - pw] + bBuf[i + pw])
                }
            }
        }

        val origPixels = pixels.copyOf()
        val alphaField = FloatArray(pw * ph) { if (isMasked[it]) 1f else 0f }
        val softAlpha = separableBoxBlur(alphaField, pw, ph, radius = 5)

        for (i in pixels.indices) {
            val blend = max(alphaField[i], softAlpha[i]).coerceIn(0f, 1f)
            if (blend <= 0.005f) continue
            val orig = origPixels[i]
            val a = (orig ushr 24) and 0xFF
            val or = (orig shr 16) and 0xFF
            val og = (orig shr 8) and 0xFF
            val ob = orig and 0xFF

            val inv = 1f - blend
            val rr = (or * inv + rBuf[i] * blend).roundToInt().coerceIn(0, 255)
            val rg = (og * inv + gBuf[i] * blend).roundToInt().coerceIn(0, 255)
            val rb = (ob * inv + bBuf[i] * blend).roundToInt().coerceIn(0, 255)
            pixels[i] = (a shl 24) or (rr shl 16) or (rg shl 8) or rb
        }

        output.setPixels(pixels, 0, pw, left, top, pw, ph)
        return output
    }

    private fun rasterizeMask(w: Int, h: Int, strokes: List<BrushMaskStroke>): Bitmap {
        val mask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(mask)
        canvas.drawColor(Color.BLACK)
        val minDim = min(w, h).toFloat().coerceAtLeast(1f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        strokes.forEach { stroke ->
            if (stroke.points.isEmpty()) return@forEach
            val diameter = (stroke.radiusNorm * 2f * minDim).coerceAtLeast(8f)
            if (stroke.points.size == 1) {
                paint.style = Paint.Style.FILL
                val pt = stroke.points.first()
                canvas.drawCircle(pt.x * w, pt.y * h, diameter * 0.5f, paint)
            } else {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = diameter
                val path = Path()
                val first = stroke.points.first()
                path.moveTo(first.x * w, first.y * h)
                for (i in 1 until stroke.points.size) {
                    val p = stroke.points[i]
                    path.lineTo(p.x * w, p.y * h)
                }
                canvas.drawPath(path, paint)
            }
        }
        return mask
    }

    private fun computeMaskBounds(mask: Bitmap): Rect? {
        val w = mask.width
        val h = mask.height
        val pixels = IntArray(w * h)
        mask.getPixels(pixels, 0, w, 0, 0, w, h)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if (((pixels[row + x] shr 16) and 0xFF) > 127) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return null
        return Rect(minX, minY, (maxX + 1).coerceAtMost(w), (maxY + 1).coerceAtMost(h))
    }

    private fun separableBoxBlur(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
        val temp = FloatArray(w * h)
        val dst = FloatArray(w * h)
        val diameter = (radius * 2 + 1).toFloat()

        // Horizontal
        for (y in 0 until h) {
            val row = y * w
            var sum = 0f
            for (dx in -radius..radius) {
                sum += src[row + dx.coerceIn(0, w - 1)]
            }
            for (x in 0 until w) {
                temp[row + x] = sum / diameter
                val removeX = (x - radius).coerceIn(0, w - 1)
                val addX = (x + radius + 1).coerceIn(0, w - 1)
                sum += src[row + addX] - src[row + removeX]
            }
        }

        // Vertical
        for (x in 0 until w) {
            var sum = 0f
            for (dy in -radius..radius) {
                sum += temp[dy.coerceIn(0, h - 1) * w + x]
            }
            for (y in 0 until h) {
                dst[y * w + x] = sum / diameter
                val removeY = (y - radius).coerceIn(0, h - 1)
                val addY = (y + radius + 1).coerceIn(0, h - 1)
                sum += temp[addY * w + x] - temp[removeY * w + x]
            }
        }
        return dst
    }
}
