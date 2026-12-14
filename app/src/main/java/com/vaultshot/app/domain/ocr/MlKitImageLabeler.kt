package com.vaultshot.app.domain.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * On-device ML Kit Image Labeler that extracts visual tags (e.g., "dog", "receipt",
 * "car", "food", "document") for screenshots, camera photos, and video keyframes.
 */
class MlKitImageLabeler(private val context: Context) {

    private val labeler by lazy {
        val options = ImageLabelerOptions.Builder()
            .setConfidenceThreshold(MIN_CONFIDENCE)
            .build()
        ImageLabeling.getClient(options)
    }

    suspend fun extractLabels(contentUri: String): List<String> = withContext(Dispatchers.IO) {
        val uri = Uri.parse(contentUri)
        var tempBitmap: Bitmap? = null
        val inputImage = try {
            if (uri.scheme == "file" && uri.path != null) {
                val file = File(requireNotNull(uri.path))
                tempBitmap = decodeScaledBitmap(file)
                if (tempBitmap != null) {
                    InputImage.fromBitmap(tempBitmap, 0)
                } else {
                    InputImage.fromFilePath(context, uri)
                }
            } else {
                InputImage.fromFilePath(context, uri)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to build InputImage for labeling $contentUri: ${e.message}")
            return@withContext emptyList()
        }

        try {
            labelInputImage(inputImage)
        } finally {
            tempBitmap?.recycle()
        }
    }

    suspend fun extractLabels(bitmap: Bitmap): List<String> = withContext(Dispatchers.Default) {
        val inputImage = InputImage.fromBitmap(bitmap, 0)
        labelInputImage(inputImage)
    }

    private suspend fun labelInputImage(inputImage: InputImage): List<String> {
        return suspendCancellableCoroutine { continuation ->
            labeler.process(inputImage)
                .addOnSuccessListener { labels ->
                    if (continuation.isActive) {
                        val cleaned = labels
                            .sortedByDescending { it.confidence }
                            .map { it.text.trim().lowercase(Locale.US) }
                            .filter { it.isNotEmpty() }
                            .distinct()
                            .take(MAX_LABELS)
                        continuation.resume(cleaned)
                    }
                }
                .addOnFailureListener { error ->
                    Log.w(TAG, "ML Kit Image Labeling failed: ${error.message}")
                    if (continuation.isActive) {
                        continuation.resume(emptyList())
                    }
                }
        }
    }

    private fun decodeScaledBitmap(file: File): Bitmap? {
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        var sampleSize = 1
        while (maxDim / sampleSize > 1024) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    companion object {
        private const val TAG = "MlKitImageLabeler"
        private const val MIN_CONFIDENCE = 0.62f
        private const val MAX_LABELS = 8
    }
}
