package com.vaultshot.app.domain.people

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imageembedder.ImageEmbedder
import java.io.Closeable
import java.io.FileNotFoundException
import java.nio.ByteBuffer

/**
 * On-device MediaPipe ImageEmbedder powered by Google's official `mobilenet_v3_small.tflite`
 * model packaged uncompressed in `app/src/main/assets/`. Produces L2-normalized feature vectors
 * for cropped human faces and pets.
 */
class MediaPipeFaceEmbedder(private val context: Context) : Closeable {

    private var imageEmbedder: ImageEmbedder? = null
    var lastInitError: String? = null
        private set

    /**
     * Initializes the on-device MediaPipe [ImageEmbedder].
     *
     * Verifies `mobilenet_v3_small.tflite` exists in `assets/`, attempts direct asset path
     * loading first, and automatically falls back to loading the asset into a direct [ByteBuffer].
     * Catches all [Throwable]s (including [UnsatisfiedLinkError], [NoClassDefFoundError],
     * [FileNotFoundException], and MediaPipe exceptions) and preserves the exact underlying
     * exception class and message in [Result.failure] and [lastInitError].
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
            val formatted = formatError(t)
            Log.e(TAG, "Asset check failed for $MODEL_ASSET_PATH: $formatted", t)
            lastInitError = formatted
            return Result.failure(t)
        }

        if (assetBytes.isEmpty()) {
            val err = FileNotFoundException("$MODEL_ASSET_PATH is empty (0 bytes) in APK assets")
            lastInitError = formatError(err)
            Log.e(TAG, lastInitError!!)
            return Result.failure(err)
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
            Log.w(TAG, "setModelAssetPath failed (${formatError(t)}); retrying with direct ByteBuffer.")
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
            val primary = t
            val formatted = formatError(primary)
            Log.e(
                TAG,
                "ImageEmbedder init failed. AssetPath error=${assetPathError?.let { formatError(it) }}, Buffer error=$formatted",
                primary
            )
            lastInitError = formatted
            Result.failure(primary)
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
            Log.w(TAG, "Failed to compute embedding for crop (${cropW}x${cropH}): ${formatError(t)}")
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

        fun formatError(t: Throwable): String {
            val className = t.javaClass.simpleName.ifBlank { t.javaClass.name }
            val msg = t.localizedMessage?.takeIf { it.isNotBlank() }
                ?: t.message?.takeIf { it.isNotBlank() }
                ?: t.cause?.let { "${it.javaClass.simpleName}: ${it.message.orEmpty()}" }
                ?: "Unknown error"
            return if (msg.startsWith("$className:")) msg else "$className: $msg"
        }
    }
}
