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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.CompatibilityList
import org.tensorflow.lite.gpu.GpuDelegate

data class InpaintingOutcome(
    val bitmap: Bitmap,
    val usedNeuralModel: Boolean
)

/**
 * On-device AI Retouch & Magic Eraser engine powered by LaMa-Dilated (`lama_dilated.tflite`).
 *
 * Key optimizations for fast, sharp results on mobile devices:
 * 1. Caches the loaded LiteRT [Interpreter] (and optional [GpuDelegate]) across strokes in memory
 *    for the duration of the Photo Studio session; call [closeCachedInterpreter] on exit.
 * 2. Uses GPU Delegate when supported by the device & model ops, with automatic fallback to
 *    4-thread CPU XNNPACK.
 * 3. Dynamically inspects input/output tensor shapes & layouts so image `[1, 512, 512, 3]` and
 *    mask `[1, 512, 512, 1]` can never be swapped, zeros out masked pixels in the input image
 *    (`masked_img = img * (1 - mask)`), and auto-detects `[0, 1]` vs `[0, 255]` output scaling.
 * 4. Dilates the binary mask (7px Retouch / 6px Eraser) and crops a native-resolution 512x512
 *    patch (or ~2.5x padded square for larger objects) instead of shrinking the whole photo,
 *    then feather-blends ONLY the masked pixels back onto the full-resolution image.
 * 5. Never silently falls back to non-AI blur when the LaMa model is installed and fails.
 */
object LamaInpaintingEngine {

    private const val TAG = "LamaInpaintingEngine"
    private const val DEFAULT_MODEL_DIM = 512

    private val interpreterLock = Any()
    private var cachedInterpreter: Interpreter? = null
    private var cachedGpuDelegate: GpuDelegate? = null
    private var cachedModelKey: String? = null
    private var cachedUsingGpu: Boolean = false

    fun closeCachedInterpreter() {
        synchronized(interpreterLock) {
            runCatching { cachedInterpreter?.close() }
            runCatching { cachedGpuDelegate?.close() }
            cachedInterpreter = null
            cachedGpuDelegate = null
            cachedModelKey = null
            cachedUsingGpu = false
        }
    }

    suspend fun runRetouchOrErase(
        source: Bitmap,
        strokes: List<BrushMaskStroke>,
        modelFile: File?,
        isRetouchMode: Boolean,
        allowNonAiFallback: Boolean
    ): Result<InpaintingOutcome> = withContext(Dispatchers.Default) {
        runCatching {
            require(strokes.isNotEmpty()) { "Paint over the area you want to edit first." }
            val w = source.width
            val h = source.height
            require(w >= 16 && h >= 16) { "Image is too small to inpaint." }

            val rawMask = rasterizeMask(w, h, strokes)
            val dilatedMask = try {
                val dilatePx = if (isRetouchMode) 7 else 6
                dilateBinaryMask(rawMask, dilatePx)
            } finally {
                if (!rawMask.isRecycled) rawMask.recycle()
            }

            val bounds = computeMaskBounds(dilatedMask)
                ?: run {
                    if (!dilatedMask.isRecycled) dilatedMask.recycle()
                    throw IllegalArgumentException("No masked pixels found.")
                }

            val hasInstalledModel = modelFile != null && modelFile.exists() && modelFile.length() > 1_000_000L
            try {
                if (hasInstalledModel) {
                    // Never silently fall back to non-AI blur if LaMa is installed and throws
                    val resultBitmap = runLamaModelOnCrop(
                        source = source,
                        fullMask = dilatedMask,
                        maskBounds = bounds,
                        modelFile = modelFile!!,
                        isRetouchMode = isRetouchMode
                    )
                    InpaintingOutcome(bitmap = resultBitmap, usedNeuralModel = true)
                } else if (allowNonAiFallback) {
                    val healed = runLocalTextureHealing(
                        source = source,
                        fullMask = dilatedMask,
                        maskBounds = bounds
                    )
                    InpaintingOutcome(bitmap = healed, usedNeuralModel = false)
                } else {
                    throw IllegalStateException("LaMa-Dilated AI model is not downloaded yet.")
                }
            } finally {
                if (!dilatedMask.isRecycled) dilatedMask.recycle()
            }
        }
    }

    private fun runLamaModelOnCrop(
        source: Bitmap,
        fullMask: Bitmap,
        maskBounds: Rect,
        modelFile: File,
        isRetouchMode: Boolean
    ): Bitmap {
        val w = source.width
        val h = source.height
        val maskW = maskBounds.width().coerceAtLeast(8)
        val maskH = maskBounds.height().coerceAtLeast(8)
        val maxMaskSpan = max(maskW, maskH)
        val cx = maskBounds.centerX()
        val cy = maskBounds.centerY()

        // Native-resolution cropping:
        // - AI Retouch: native 512x512 patch centered on the brushed blemish (zero downscaling!)
        //   unless the brushed region itself exceeds ~360px.
        // - Magic Eraser: padded square ~2.5x the mask bounding box (minimum 512x512).
        val desiredSide = if (isRetouchMode) {
            if (maxMaskSpan <= 360) {
                DEFAULT_MODEL_DIM
            } else {
                max(DEFAULT_MODEL_DIM, (maxMaskSpan * 1.45f).roundToInt())
            }
        } else {
            max(DEFAULT_MODEL_DIM, (maxMaskSpan * 2.5f).roundToInt())
        }.coerceAtMost(max(w, h))

        val cropW = desiredSide.coerceAtMost(w).coerceAtLeast(16)
        val cropH = desiredSide.coerceAtMost(h).coerceAtLeast(16)
        val cropLeft = (cx - cropW / 2).coerceIn(0, (w - cropW).coerceAtLeast(0))
        val cropTop = (cy - cropH / 2).coerceIn(0, (h - cropH).coerceAtLeast(0))
        val cropRect = Rect(cropLeft, cropTop, cropLeft + cropW, cropTop + cropH)

        val patchSource = Bitmap.createBitmap(
            source,
            cropRect.left,
            cropRect.top,
            cropRect.width(),
            cropRect.height()
        )
        val patchMask = Bitmap.createBitmap(
            fullMask,
            cropRect.left,
            cropRect.top,
            cropRect.width(),
            cropRect.height()
        )

        var inpaintedPatch: Bitmap? = null
        try {
            inpaintedPatch = runCachedInterpreterOnPatch(
                modelFile = modelFile,
                patchSource = patchSource,
                patchMask = patchMask
            )

            val output = source.copy(Bitmap.Config.ARGB_8888, true)
            featherBlendPatchIntoOutput(
                output = output,
                inpaintedPatch = inpaintedPatch,
                patchMask = patchMask,
                cropRect = cropRect,
                featherRadiusPx = if (isRetouchMode) 6 else 10
            )
            return output
        } finally {
            if (!patchSource.isRecycled) patchSource.recycle()
            if (!patchMask.isRecycled) patchMask.recycle()
            if (inpaintedPatch != null && !inpaintedPatch.isRecycled) {
                inpaintedPatch.recycle()
            }
        }
    }

    private fun runCachedInterpreterOnPatch(
        modelFile: File,
        patchSource: Bitmap,
        patchMask: Bitmap
    ): Bitmap {
        synchronized(interpreterLock) {
            val interpreter = getOrCreateInterpreterLocked(modelFile, preferGpu = true)
            return try {
                executeInferenceLocked(interpreter, patchSource, patchMask)
            } catch (gpuOrRuntimeErr: Throwable) {
                if (cachedUsingGpu) {
                    Log.w(
                        TAG,
                        "GPU delegate inference failed (${gpuOrRuntimeErr.message}); retrying with CPU XNNPACK",
                        gpuOrRuntimeErr
                    )
                    closeCachedInterpreterLocked()
                    val cpuInterpreter = getOrCreateInterpreterLocked(modelFile, preferGpu = false)
                    executeInferenceLocked(cpuInterpreter, patchSource, patchMask)
                } else {
                    Log.e(TAG, "LaMa-Dilated CPU inference failed: ${gpuOrRuntimeErr.message}", gpuOrRuntimeErr)
                    throw gpuOrRuntimeErr
                }
            }
        }
    }

    private fun getOrCreateInterpreterLocked(modelFile: File, preferGpu: Boolean): Interpreter {
        val key = "${modelFile.absolutePath}:${modelFile.length()}:${modelFile.lastModified()}"
        val existing = cachedInterpreter
        if (existing != null && cachedModelKey == key && (preferGpu || !cachedUsingGpu)) {
            return existing
        }

        closeCachedInterpreterLocked()

        val cpuThreads = min(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(2))

        if (preferGpu) {
            try {
                val compatList = CompatibilityList()
                if (compatList.isDelegateSupportedOnThisDevice) {
                    val gpuDelegate = GpuDelegate(compatList.bestOptionsForThisDevice)
                    try {
                        val gpuOptions = Interpreter.Options().apply {
                            addDelegate(gpuDelegate)
                            setNumThreads(cpuThreads)
                        }
                        val gpuInterpreter = Interpreter(modelFile, gpuOptions)
                        cachedGpuDelegate = gpuDelegate
                        cachedInterpreter = gpuInterpreter
                        cachedModelKey = key
                        cachedUsingGpu = true
                        Log.i(TAG, "Loaded LaMa-Dilated interpreter with GPU delegate")
                        return gpuInterpreter
                    } catch (e: Throwable) {
                        runCatching { gpuDelegate.close() }
                        Log.w(TAG, "GPU delegate init failed; falling back to CPU XNNPACK: ${e.message}")
                    }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "GPU CompatibilityList check unavailable; using CPU XNNPACK: ${e.message}")
            }
        }

        val cpuOptions = Interpreter.Options().apply {
            setNumThreads(cpuThreads)
            setUseXNNPACK(true)
        }
        val cpuInterpreter = Interpreter(modelFile, cpuOptions)
        cachedInterpreter = cpuInterpreter
        cachedGpuDelegate = null
        cachedModelKey = key
        cachedUsingGpu = false
        Log.i(TAG, "Loaded LaMa-Dilated interpreter with CPU XNNPACK ($cpuThreads threads)")
        return cpuInterpreter
    }

    private fun closeCachedInterpreterLocked() {
        runCatching { cachedInterpreter?.close() }
        runCatching { cachedGpuDelegate?.close() }
        cachedInterpreter = null
        cachedGpuDelegate = null
        cachedModelKey = null
        cachedUsingGpu = false
    }

    private data class TensorLayout(
        val index: Int,
        val height: Int,
        val width: Int,
        val channels: Int,
        val isNchw: Boolean
    )

    private fun parseTensorLayout(index: Int, shape: IntArray): TensorLayout {
        if (shape.size == 4) {
            // NHWC: [1, H, W, C] where C is 1 or 3
            if (shape[3] == 3 || shape[3] == 1) {
                return TensorLayout(
                    index = index,
                    height = shape[1].takeIf { it > 0 } ?: DEFAULT_MODEL_DIM,
                    width = shape[2].takeIf { it > 0 } ?: DEFAULT_MODEL_DIM,
                    channels = shape[3],
                    isNchw = false
                )
            }
            // NCHW: [1, C, H, W] where C is 1 or 3
            if (shape[1] == 3 || shape[1] == 1) {
                return TensorLayout(
                    index = index,
                    height = shape[2].takeIf { it > 0 } ?: DEFAULT_MODEL_DIM,
                    width = shape[3].takeIf { it > 0 } ?: DEFAULT_MODEL_DIM,
                    channels = shape[1],
                    isNchw = true
                )
            }
        }
        return TensorLayout(
            index = index,
            height = DEFAULT_MODEL_DIM,
            width = DEFAULT_MODEL_DIM,
            channels = if (shape.lastOrNull() == 1) 1 else 3,
            isNchw = false
        )
    }

    private fun executeInferenceLocked(
        interpreter: Interpreter,
        patchSource: Bitmap,
        patchMask: Bitmap
    ): Bitmap {
        val inputCount = interpreter.inputTensorCount
        require(inputCount >= 2) { "LaMa model expects 2 input tensors, found $inputCount" }

        val inputLayouts = (0 until inputCount).map { idx ->
            parseTensorLayout(idx, interpreter.getInputTensor(idx).shape())
        }
        val imageLayout = inputLayouts.firstOrNull { it.channels == 3 }
            ?: throw IllegalStateException("Could not locate 3-channel image input tensor in LaMa model")
        val maskLayout = inputLayouts.firstOrNull { it.channels == 1 && it.index != imageLayout.index }
            ?: throw IllegalStateException("Could not locate 1-channel mask input tensor in LaMa model")

        val outputLayout = parseTensorLayout(0, interpreter.getOutputTensor(0).shape())
        val modelW = imageLayout.width
        val modelH = imageLayout.height
        val pixelCount = modelW * modelH

        val scaledImg = if (patchSource.width == modelW && patchSource.height == modelH) {
            patchSource
        } else {
            Bitmap.createScaledBitmap(patchSource, modelW, modelH, true)
        }
        val scaledMask = if (patchMask.width == modelW && patchMask.height == modelH) {
            patchMask
        } else {
            Bitmap.createScaledBitmap(patchMask, modelW, modelH, false)
        }

        try {
            val imgPixels = IntArray(pixelCount)
            val maskPixels = IntArray(pixelCount)
            scaledImg.getPixels(imgPixels, 0, modelW, 0, 0, modelW, modelH)
            scaledMask.getPixels(maskPixels, 0, modelW, 0, 0, modelW, modelH)

            val imageBuffer = ByteBuffer.allocateDirect(pixelCount * 3 * 4)
                .order(ByteOrder.nativeOrder())
            val maskBuffer = ByteBuffer.allocateDirect(pixelCount * 4)
                .order(ByteOrder.nativeOrder())

            if (!imageLayout.isNchw) {
                // NHWC [1, H, W, 3]
                for (i in 0 until pixelCount) {
                    val isMasked = ((maskPixels[i] shr 16) and 0xFF) > 127
                    if (isMasked) {
                        // Zero out masked pixels so LaMa receives masked_image = image * (1 - mask)
                        imageBuffer.putFloat(0f)
                        imageBuffer.putFloat(0f)
                        imageBuffer.putFloat(0f)
                        maskBuffer.putFloat(1.0f)
                    } else {
                        val px = imgPixels[i]
                        imageBuffer.putFloat(((px shr 16) and 0xFF) / 255f)
                        imageBuffer.putFloat(((px shr 8) and 0xFF) / 255f)
                        imageBuffer.putFloat((px and 0xFF) / 255f)
                        maskBuffer.putFloat(0.0f)
                    }
                }
            } else {
                // NCHW [1, 3, H, W]
                val rPlane = FloatArray(pixelCount)
                val gPlane = FloatArray(pixelCount)
                val bPlane = FloatArray(pixelCount)
                for (i in 0 until pixelCount) {
                    val isMasked = ((maskPixels[i] shr 16) and 0xFF) > 127
                    if (isMasked) {
                        rPlane[i] = 0f
                        gPlane[i] = 0f
                        bPlane[i] = 0f
                        maskBuffer.putFloat(1.0f)
                    } else {
                        val px = imgPixels[i]
                        rPlane[i] = ((px shr 16) and 0xFF) / 255f
                        gPlane[i] = ((px shr 8) and 0xFF) / 255f
                        bPlane[i] = (px and 0xFF) / 255f
                        maskBuffer.putFloat(0.0f)
                    }
                }
                val imgFloatBuf = imageBuffer.asFloatBuffer()
                imgFloatBuf.put(rPlane)
                imgFloatBuf.put(gPlane)
                imgFloatBuf.put(bPlane)
            }

            imageBuffer.rewind()
            maskBuffer.rewind()

            val inputs = Array<Any>(inputCount) { idx ->
                when (idx) {
                    imageLayout.index -> imageBuffer
                    maskLayout.index -> maskBuffer
                    else -> maskBuffer
                }
            }

            val outPixelCount = outputLayout.width * outputLayout.height
            val outputBuffer = ByteBuffer.allocateDirect(outPixelCount * 3 * 4)
                .order(ByteOrder.nativeOrder())
            val outputs = mutableMapOf<Int, Any>(0 to outputBuffer)

            interpreter.runForMultipleInputsOutputs(inputs, outputs)
            outputBuffer.rewind()

            val outFloats = FloatArray(outPixelCount * 3)
            outputBuffer.asFloatBuffer().get(outFloats)

            // Detect output range: multiply by 255 only if values are in [0, 1]
            var maxVal = 0f
            val step = max(1, outFloats.size / 1024)
            var s = 0
            while (s < outFloats.size) {
                val v = outFloats[s]
                if (v.isFinite() && v > maxVal) maxVal = v
                s += step
            }
            val multiplier = if (maxVal <= 1.5f) 255f else 1f

            val outPixels = IntArray(outPixelCount)
            if (!outputLayout.isNchw) {
                var idx = 0
                for (i in 0 until outPixelCount) {
                    val r = (outFloats[idx++] * multiplier).roundToInt().coerceIn(0, 255)
                    val g = (outFloats[idx++] * multiplier).roundToInt().coerceIn(0, 255)
                    val b = (outFloats[idx++] * multiplier).roundToInt().coerceIn(0, 255)
                    outPixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            } else {
                val gOff = outPixelCount
                val bOff = outPixelCount * 2
                for (i in 0 until outPixelCount) {
                    val r = (outFloats[i] * multiplier).roundToInt().coerceIn(0, 255)
                    val g = (outFloats[gOff + i] * multiplier).roundToInt().coerceIn(0, 255)
                    val b = (outFloats[bOff + i] * multiplier).roundToInt().coerceIn(0, 255)
                    outPixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }

            val modelOutBitmap = Bitmap.createBitmap(
                outputLayout.width,
                outputLayout.height,
                Bitmap.Config.ARGB_8888
            ).apply {
                setPixels(outPixels, 0, outputLayout.width, 0, 0, outputLayout.width, outputLayout.height)
            }

            return if (modelOutBitmap.width != patchSource.width || modelOutBitmap.height != patchSource.height) {
                val resized = Bitmap.createScaledBitmap(
                    modelOutBitmap,
                    patchSource.width,
                    patchSource.height,
                    true
                )
                modelOutBitmap.recycle()
                resized
            } else {
                modelOutBitmap
            }
        } finally {
            if (scaledImg !== patchSource && !scaledImg.isRecycled) scaledImg.recycle()
            if (scaledMask !== patchMask && !scaledMask.isRecycled) scaledMask.recycle()
        }
    }

    /**
     * Separable morphological binary dilation (Chebyshev/square-approximated with smooth disk
     * check) by [radiusPx] so blemish/object edges are cleanly covered before LaMa inference.
     */
    private fun dilateBinaryMask(mask: Bitmap, radiusPx: Int): Bitmap {
        val r = radiusPx.coerceIn(0, 20)
        if (r == 0) return mask.copy(Bitmap.Config.ARGB_8888, true)

        val w = mask.width
        val h = mask.height
        val pixels = IntArray(w * h)
        mask.getPixels(pixels, 0, w, 0, 0, w, h)

        val binary = BooleanArray(w * h) { ((pixels[it] shr 16) and 0xFF) > 127 }
        val horiz = BooleanArray(w * h)
        val dilated = BooleanArray(w * h)

        // Fast O(W*H) running-window horizontal dilation
        for (y in 0 until h) {
            val row = y * w
            var count = 0
            for (dx in 0..min(r, w - 1)) {
                if (binary[row + dx]) count++
            }
            for (x in 0 until w) {
                horiz[row + x] = count > 0
                val removeX = x - r
                if (removeX >= 0 && binary[row + removeX]) count--
                val addX = x + r + 1
                if (addX < w && binary[row + addX]) count++
            }
        }

        // Fast O(W*H) running-window vertical dilation
        for (x in 0 until w) {
            var count = 0
            for (dy in 0..min(r, h - 1)) {
                if (horiz[dy * w + x]) count++
            }
            for (y in 0 until h) {
                dilated[y * w + x] = count > 0
                val removeY = y - r
                if (removeY >= 0 && horiz[removeY * w + x]) count--
                val addY = y + r + 1
                if (addY < h && horiz[addY * w + x]) count++
            }
        }

        for (i in pixels.indices) {
            pixels[i] = if (dilated[i]) Color.WHITE else Color.BLACK
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }

    /**
     * Feather-blends ONLY the masked pixels back onto the full-resolution image so unmasked areas
     * stay 100% untouched and razor-sharp.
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

        val alphaField = FloatArray(pw * ph) { idx ->
            if (((maskPixels[idx] shr 16) and 0xFF) > 127) 1f else 0f
        }
        val blurRadius = featherRadiusPx.coerceIn(3, 14)
        val softAlpha = separableBoxBlur(alphaField, pw, ph, blurRadius)

        for (i in origPixels.indices) {
            // Strictly inside the mask (with smooth edge feathering) — untouched background stays 0
            val blend = if (alphaField[i] > 0.5f) {
                (0.55f + 0.45f * softAlpha[i]).coerceIn(0f, 1f)
            } else {
                (softAlpha[i] * 0.85f).coerceIn(0f, 1f)
            }
            if (blend <= 0.01f) continue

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
     * Quick Non-AI Mode healer (only invoked when the user explicitly opts into Quick Non-AI Mode).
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
