package com.vaultshot.app.domain.studio

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * 100% on-device foreground subject isolation powered by ML Kit Subject Segmentation.
 * Closes the segmenter cleanly after extraction to keep memory usage tight on 4 GB RAM phones.
 */
object SubjectSegmentationEngine {

    suspend fun extractForegroundMask(source: Bitmap): Result<SubjectMaskData> =
        withContext(Dispatchers.Default) {
            runCatching {
                val options = SubjectSegmenterOptions.Builder()
                    .enableForegroundConfidenceMask()
                    .build()
                val segmenter = SubjectSegmentation.getClient(options)
                try {
                    val inputImage = InputImage.fromBitmap(source, 0)
                    val result = suspendCancellableCoroutine { cont ->
                        segmenter.process(inputImage)
                            .addOnSuccessListener { segResult ->
                                if (cont.isActive) cont.resume(segResult)
                            }
                            .addOnFailureListener { err ->
                                if (cont.isActive) cont.resumeWithException(err)
                            }
                    }

                    val maskBuffer = result.foregroundConfidenceMask
                        ?: throw IllegalStateException("No foreground subject detected in this image")
                    maskBuffer.rewind()
                    val count = source.width * source.height
                    val confidence = FloatArray(count)
                    maskBuffer.get(confidence, 0, minOf(count, maskBuffer.remaining()))

                    // Verify at least a meaningful subject region exists
                    val subjectPixels = confidence.count { it >= 0.45f }
                    if (subjectPixels < 32) {
                        throw IllegalStateException("Could not isolate a clear foreground subject")
                    }

                    SubjectMaskData(
                        width = source.width,
                        height = source.height,
                        confidence = confidence
                    )
                } finally {
                    runCatching { segmenter.close() }
                }
            }
        }
}
