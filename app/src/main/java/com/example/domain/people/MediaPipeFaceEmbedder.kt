package com.example.domain.people

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imageembedder.ImageEmbedder
import java.io.Closeable
import java.nio.ByteBuffer

/**
 * On-device MediaPipe ImageEmbedder powered by Google's official `mobilenet_v3_small.tflite`
 * model packaged in `app/src/main/assets/`. Produces L2-normalized feature vectors for cropped
 * human faces and pets.
 */
class MediaPipeFaceEmbedder(private val context: Context) : Closeable {

    private var imageEmbedder: ImageEmbedder? = null
    var lastInitError: String? = null
        private set

    /**
     * Initializes the on-device MediaPipe [ImageEmbedder].
     *
     * Verifies that `mobilenet_v3_small.tflite` exists in `assets/`, attempts direct asset path
     * loading first, and automatically falls back to loading the asset into a direct [ByteBuffer]
     * if MediaPipe's asset-path loader fails. Never swallows exceptions silently — returns a
     * descriptive [Result.failure] so the UI can display a clear error instead of spinning forever.
     */
    fun initialize(): Result<Unit> {
        if (imageEmbedder != null) {
            lastInitError = null
            return Result.success(Unit)
        }

        // Step 1: Verify the model asset is actually packaged and non-empty in assets/
        val assetBytes: ByteArray = try {
            context.assets.open(MODEL_ASSET_PATH).use { it.readBytes() }
        } catch (t: Throwable) {
            val msg = "Face & pet model ($MODEL_ASSET_PATH) is missing from app assets."
            Log.e(TAG, "$msg Cause: ${t.message}", t)
            lastInitError = msg
            return Result.failure(IllegalStateException(msg, t))
        }

        if (assetBytes.isEmpty()) {
            val msg = "Face & pet model ($MODEL_ASSET_PATH) in assets is empty."
            Log.e(TAG, msg)
            lastInitError = msg
            return Result.failure(IllegalStateException(msg))
        }

        // Step 2: Try loading via MediaPipe's modelAssetPath
        val assetPathError: Throwable? = try {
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
            lastInitError = null
            return Result.success(Unit)
        } catch (t: Throwable) {
            Log.w(TAG, "setModelAssetPath failed (${t.javaClass.simpleName}: ${t.message}); retrying with direct ByteBuffer.")
            t
        }

        // Step 3: Fallback — load via direct ByteBuffer (handles OEM/APK compression quirks)
        return try {
            val directBuffer = ByteBuffer.allocateDirect(assetBytes.size).apply {
                put(assetBytes)
                rewind()
            }
            val baseOptions = BaseOptions.builder()
                .setModelAssetBuffer(directBuffer)
                .build()
            val options = ImageEmbedder.ImageEmbedderOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.IMAGE)
                .setL2Normalize(true)
                .setQuantize(false)
                .build()
            imageEmbedder = ImageEmbedder.createFromOptions(context, options)
            lastInitError = null
            Result.success(Unit)
        } catch (t: Throwable) {
            val reason = t.localizedMessage?.takeIf { it.isNotBlank() }
                ?: assetPathError?.localizedMessage?.takeIf { it.isNotBlank() }
                ?: t.javaClass.simpleName
            val msg = "Could not load on-device face & pet model ($MODEL_ASSET_PATH): $reason"
            Log.e(TAG, msg, t)
            lastInitError = msg
            Result.failure(IllegalStateException(msg, t))
        }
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
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to compute embedding for crop (${cropW}x${cropH}): ${t.message}")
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
