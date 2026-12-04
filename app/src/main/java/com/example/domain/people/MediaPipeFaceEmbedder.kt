package com.example.domain.people

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imageembedder.ImageEmbedder
import java.io.Closeable

/**
 * On-device MediaPipe ImageEmbedder powered by Google's official `mobilenet_v3_small.tflite`
 * model packaged in `app/src/main/assets/`. Produces L2-normalized feature vectors for cropped
 * human faces and pets.
 */
class MediaPipeFaceEmbedder(private val context: Context) : Closeable {

    private var imageEmbedder: ImageEmbedder? = null

    fun initialize(): Boolean {
        if (imageEmbedder != null) return true
        return runCatching {
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath(MODEL_ASSET_PATH)
                .build()
            val options = ImageEmbedder.ImageEmbedderOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.IMAGE)
                .setL2Normalize(true)
                .setQuantize(false)
                .build()
            imageEmbedder = ImageEmbedder.createFromOptions(context, options)
            true
        }.onFailure { err ->
            Log.e(TAG, "Failed to initialize MediaPipe ImageEmbedder ($MODEL_ASSET_PATH): ${err.message}", err)
        }.getOrDefault(false)
    }

    /**
     * Crops [box] from [sourceBitmap] with slight context padding and returns an L2-normalized
     * embedding vector, or null if the crop is invalid or embedding fails.
     */
    fun embedCrop(
        sourceBitmap: Bitmap,
        box: NormalizedFaceBox,
        paddingFraction: Float
    ): FloatArray? {
        val embedder = imageEmbedder ?: return null
        val rect = box.toExpandedPixelRect(
            imageWidth = sourceBitmap.width,
            imageHeight = sourceBitmap.height,
            paddingFraction = paddingFraction
        )
        val cropW = (rect.right - rect.left).coerceAtMost(sourceBitmap.width - rect.left)
        val cropH = (rect.bottom - rect.top).coerceAtMost(sourceBitmap.height - rect.top)
        if (cropW < MIN_CROP_PX || cropH < MIN_CROP_PX) return null

        var cropBitmap: Bitmap? = null
        var argbBitmap: Bitmap? = null
        return try {
            cropBitmap = Bitmap.createBitmap(sourceBitmap, rect.left, rect.top, cropW, cropH)
            val inputBitmap = if (cropBitmap.config == Bitmap.Config.ARGB_8888) {
                cropBitmap
            } else {
                cropBitmap.copy(Bitmap.Config.ARGB_8888, false).also { argbBitmap = it }
            }
            val mpImage = BitmapImageBuilder(inputBitmap).build()
            val result = embedder.embed(mpImage)
            val rawVector = result.embeddingResult().embeddings().firstOrNull()?.floatEmbedding()
            if (rawVector == null || rawVector.isEmpty()) {
                null
            } else {
                EmbeddingMath.l2Normalize(rawVector)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to compute embedding for crop (${cropW}x${cropH}): ${e.message}")
            null
        } finally {
            argbBitmap?.recycle()
            cropBitmap?.recycle()
        }
    }

    override fun close() {
        runCatching { imageEmbedder?.close() }
        imageEmbedder = null
    }

    companion object {
        private const val TAG = "MediaPipeFaceEmbedder"
        const val MODEL_ASSET_PATH = "mobilenet_v3_small.tflite"
        private const val MIN_CROP_PX = 16
    }
}
