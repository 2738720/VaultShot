package com.vaultshot.app.domain.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

class MlKitOcrEngine(private val context: Context) {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun extractText(contentUri: String): String = withContext(Dispatchers.IO) {
        val uri = Uri.parse(contentUri)
        val inputImage = try {
            if (uri.scheme == "file" && uri.path != null) {
                val file = File(uri.path!!)
                val bitmap = decodeScaledBitmap(file)
                if (bitmap != null) {
                    InputImage.fromBitmap(bitmap, 0)
                } else {
                    InputImage.fromFilePath(context, uri)
                }
            } else {
                InputImage.fromFilePath(context, uri)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to build InputImage for $contentUri: ${e.message}")
            return@withContext ""
        }

        recognizeInputImage(inputImage)
    }

    suspend fun extractText(bitmap: Bitmap): String = withContext(Dispatchers.Default) {
        val inputImage = InputImage.fromBitmap(bitmap, 0)
        recognizeInputImage(inputImage)
    }

    suspend fun extractStructuredText(bitmap: Bitmap): com.google.mlkit.vision.text.Text? =
        withContext(Dispatchers.Default) {
            val inputImage = InputImage.fromBitmap(bitmap, 0)
            suspendCancellableCoroutine { continuation ->
                recognizer.process(inputImage)
                    .addOnSuccessListener { visionText ->
                        if (continuation.isActive) {
                            continuation.resume(visionText)
                        }
                    }
                    .addOnFailureListener { error ->
                        Log.w(TAG, "ML Kit structured OCR failed: ${error.message}")
                        if (continuation.isActive) {
                            continuation.resume(null)
                        }
                    }
            }
        }

    private suspend fun recognizeInputImage(inputImage: InputImage): String {
        return suspendCancellableCoroutine { continuation ->
            recognizer.process(inputImage)
                .addOnSuccessListener { visionText ->
                    if (continuation.isActive) {
                        val cleaned = visionText.text
                            .lines()
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .joinToString("\n")
                        continuation.resume(cleaned)
                    }
                }
                .addOnFailureListener { error ->
                    Log.w(TAG, "ML Kit OCR failed: ${error.message}")
                    if (continuation.isActive) {
                        continuation.resume("")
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
        while (maxDim / sampleSize > 1800) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    companion object {
        private const val TAG = "MlKitOcrEngine"
    }
}
