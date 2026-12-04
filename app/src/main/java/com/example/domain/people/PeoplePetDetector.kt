package com.example.domain.people

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri
import android.util.Log
import com.example.data.local.PersonClusterEntity
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabel
import com.google.mlkit.vision.label.ImageLabeler
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.objects.DetectedObject
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.ObjectDetector
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

data class DetectedSubject(
    val type: String,
    val box: NormalizedFaceBox,
    val confidence: Float
)

data class DetectionOutcome(
    val subjects: List<DetectedSubject> = emptyList(),
    val mlKitError: String? = null
)

/**
 * On-device ML Kit detector for human faces (ML Kit Face Detection) and pets
 * (ML Kit Object Detection combined with ML Kit Image Labeling).
 */
class PeoplePetDetector(private val context: Context) : Closeable {

    private val faceDetector: FaceDetector by lazy {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .setMinFaceSize(MIN_FACE_FRACTION)
            .build()
        FaceDetection.getClient(options)
    }

    private val objectDetector: ObjectDetector by lazy {
        val options = ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build()
        ObjectDetection.getClient(options)
    }

    private val imageLabeler: ImageLabeler by lazy {
        val options = ImageLabelerOptions.Builder()
            .setConfidenceThreshold(MIN_LABEL_CONFIDENCE)
            .build()
        ImageLabeling.getClient(options)
    }

    /**
     * Eagerly instantiates ML Kit detectors during the "Loading model..." phase so any native
     * library or ML Kit initialization Throwable is surfaced immediately with its exact class and message.
     */
    fun verifyInitialized(): Result<Unit> {
        return try {
            faceDetector
            objectDetector
            imageLabeler
            Result.success(Unit)
        } catch (t: Throwable) {
            Log.e(TAG, "ML Kit detector initialization failed: ${MediaPipeFaceEmbedder.formatError(t)}", t)
            Result.failure(t)
        }
    }

    /**
     * Decodes a memory-safe, EXIF-upright ARGB_8888 bitmap for detection and cropping.
     * Returns null if the URI is missing, empty, or unreadable.
     */
    fun decodeUprightBitmap(uriString: String, maxDimensionPx: Int = MAX_DECODE_DIMENSION_PX): Bitmap? {
        if (uriString.isBlank()) return null
        return runCatching {
            val uri = Uri.parse(uriString)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            openStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            val rawW = bounds.outWidth
            val rawH = bounds.outHeight
            if (rawW <= 0 || rawH <= 0) return null

            var sampleSize = 1
            val maxSide = maxOf(rawW, rawH)
            while (maxSide / (sampleSize * 2) >= maxDimensionPx) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = openStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            val orientation = readExifOrientation(uri)
            val oriented = applyExifOrientation(decoded, orientation)
            if (oriented !== decoded) {
                decoded.recycle()
            }

            val longest = maxOf(oriented.width, oriented.height)
            val scaled = if (longest > maxDimensionPx) {
                val scale = maxDimensionPx.toFloat() / longest.toFloat()
                val w = (oriented.width * scale).toInt().coerceAtLeast(1)
                val h = (oriented.height * scale).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(oriented, w, h, true).also {
                    if (it !== oriented) oriented.recycle()
                }
            } else {
                oriented
            }

            if (scaled.config != Bitmap.Config.ARGB_8888) {
                val converted = scaled.copy(Bitmap.Config.ARGB_8888, false)
                scaled.recycle()
                converted
            } else {
                scaled
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed to decode upright bitmap for $uriString: ${err.message}")
        }.getOrNull()
    }

    /**
     * Detects human faces via ML Kit Face Detection and pets via ML Kit Object Detection
     * verified with ML Kit Image Labeling.
     *
     * Surfaces any ML Kit face detection error in [DetectionOutcome.mlKitError] so the caller
     * can report real failures instead of silently marking photos scanned with 0 detections.
     */
    suspend fun detect(
        bitmap: Bitmap,
        existingVisualLabels: List<String> = emptyList()
    ): DetectionOutcome = withContext(Dispatchers.Default) {
        val width = bitmap.width
        val height = bitmap.height
        if (width < MIN_IMAGE_SIDE_PX || height < MIN_IMAGE_SIDE_PX) {
            return@withContext DetectionOutcome()
        }

        val inputImage = InputImage.fromBitmap(bitmap, 0)
        val subjects = mutableListOf<DetectedSubject>()

        // 1. Human face detection (ML Kit Face Detection)
        val faceResult = detectFaces(inputImage)
        val faceError = faceResult.exceptionOrNull()?.let { err ->
            MediaPipeFaceEmbedder.formatError(err)
        }
        val faces = faceResult.getOrDefault(emptyList())
        val faceBoxes = mutableListOf<NormalizedFaceBox>()
        for (face in faces) {
            val rect = face.boundingBox
            if (rect.width() < MIN_FACE_PIXEL_SIZE || rect.height() < MIN_FACE_PIXEL_SIZE) continue
            val normalized = NormalizedFaceBox.fromPixelRect(rect, width, height) ?: continue
            faceBoxes.add(normalized)
            subjects.add(
                DetectedSubject(
                    type = PersonClusterEntity.TYPE_PERSON,
                    box = normalized,
                    confidence = 1.0f
                )
            )
        }

        // 2. Pet detection (ML Kit Object Detection + ML Kit Image Labeling)
        val imageLabels = labelBitmap(inputImage)
        val normalizedLabelSet = buildSet {
            existingVisualLabels.forEach { add(it.trim().lowercase(Locale.US)) }
            imageLabels.forEach { add(it.text.trim().lowercase(Locale.US)) }
        }
        val imageHasPetSignal = hasPetLabel(normalizedLabelSet)
        val strongPetConfidence = imageLabels
            .filter { it.text.trim().lowercase(Locale.US) in STRONG_PET_LABELS }
            .maxOfOrNull { it.confidence }
            ?: 0f

        if (imageHasPetSignal) {
            val detectedObjects = detectObjects(inputImage)
            val verifiedPetBoxes = mutableListOf<DetectedSubject>()

            for (obj in detectedObjects) {
                val rect = obj.boundingBox
                if (rect.width() < MIN_PET_PIXEL_SIZE || rect.height() < MIN_PET_PIXEL_SIZE) continue
                val normalized = NormalizedFaceBox.fromPixelRect(rect, width, height) ?: continue
                if (overlapsAnyFace(normalized, faceBoxes)) continue

                // Verify the cropped object region actually depicts a pet/animal
                val cropRect = normalized.toExpandedPixelRect(width, height, paddingFraction = 0.06f)
                val cropLabels = labelCrop(bitmap, cropRect)
                val cropLabelSet = cropLabels.map { it.text.trim().lowercase(Locale.US) }.toSet()
                val cropPetConfidence = cropLabels
                    .filter { it.text.trim().lowercase(Locale.US) in PET_CROP_VERIFICATION_LABELS }
                    .maxOfOrNull { it.confidence }

                if (cropPetConfidence != null && (hasPetLabel(cropLabelSet) || cropPetConfidence >= 0.68f)) {
                    verifiedPetBoxes.add(
                        DetectedSubject(
                            type = PersonClusterEntity.TYPE_PET,
                            box = normalized,
                            confidence = cropPetConfidence
                        )
                    )
                }
            }

            if (verifiedPetBoxes.isNotEmpty()) {
                subjects.addAll(deduplicateBoxes(verifiedPetBoxes))
            } else if (strongPetConfidence >= STRONG_PET_FALLBACK_CONFIDENCE && faceBoxes.isEmpty()) {
                // Close-up pet portrait where object detector sees no separated foreground box
                val fallbackObjectBox = detectedObjects
                    .mapNotNull { obj ->
                        val rect = obj.boundingBox
                        if (rect.width() < MIN_PET_PIXEL_SIZE || rect.height() < MIN_PET_PIXEL_SIZE) {
                            null
                        } else {
                            NormalizedFaceBox.fromPixelRect(rect, width, height)
                        }
                    }
                    .maxByOrNull { it.area }
                    ?: NormalizedFaceBox(left = 0.12f, top = 0.12f, right = 0.88f, bottom = 0.88f)

                subjects.add(
                    DetectedSubject(
                        type = PersonClusterEntity.TYPE_PET,
                        box = fallbackObjectBox,
                        confidence = strongPetConfidence
                    )
                )
            }
        }

        // Largest/clearest subjects first so primary faces claim clusters cleanly
        DetectionOutcome(
            subjects = subjects.sortedByDescending { it.box.area },
            mlKitError = faceError
        )
    }

    private suspend fun detectFaces(inputImage: InputImage): Result<List<Face>> {
        return suspendCancellableCoroutine { continuation ->
            try {
                faceDetector.process(inputImage)
                    .addOnSuccessListener { faces ->
                        if (continuation.isActive) continuation.resume(Result.success(faces))
                    }
                    .addOnFailureListener { err ->
                        Log.w(TAG, "ML Kit Face Detection failed: ${err.message}", err)
                        if (continuation.isActive) continuation.resume(Result.failure(err))
                    }
            } catch (t: Throwable) {
                Log.e(TAG, "ML Kit Face Detection threw synchronously: ${t.message}", t)
                if (continuation.isActive) continuation.resume(Result.failure(t))
            }
        }
    }

    private suspend fun detectObjects(inputImage: InputImage): List<DetectedObject> {
        return suspendCancellableCoroutine { continuation ->
            try {
                objectDetector.process(inputImage)
                    .addOnSuccessListener { objects ->
                        if (continuation.isActive) continuation.resume(objects)
                    }
                    .addOnFailureListener { err ->
                        Log.w(TAG, "ML Kit Object Detection failed: ${MediaPipeFaceEmbedder.formatError(err)}")
                        if (continuation.isActive) continuation.resume(emptyList())
                    }
            } catch (t: Throwable) {
                Log.w(TAG, "ML Kit Object Detection threw synchronously: ${MediaPipeFaceEmbedder.formatError(t)}")
                if (continuation.isActive) continuation.resume(emptyList())
            }
        }
    }

    private suspend fun labelBitmap(inputImage: InputImage): List<ImageLabel> {
        return suspendCancellableCoroutine { continuation ->
            try {
                imageLabeler.process(inputImage)
                    .addOnSuccessListener { labels ->
                        if (continuation.isActive) continuation.resume(labels)
                    }
                    .addOnFailureListener { err ->
                        Log.w(TAG, "ML Kit Image Labeling failed: ${MediaPipeFaceEmbedder.formatError(err)}")
                        if (continuation.isActive) continuation.resume(emptyList())
                    }
            } catch (t: Throwable) {
                Log.w(TAG, "ML Kit Image Labeling threw synchronously: ${MediaPipeFaceEmbedder.formatError(t)}")
                if (continuation.isActive) continuation.resume(emptyList())
            }
        }
    }

    private suspend fun labelCrop(source: Bitmap, rect: Rect): List<ImageLabel> {
        val w = (rect.right - rect.left).coerceAtMost(source.width - rect.left)
        val h = (rect.bottom - rect.top).coerceAtMost(source.height - rect.top)
        if (w < MIN_PET_PIXEL_SIZE || h < MIN_PET_PIXEL_SIZE) return emptyList()
        val crop = runCatching {
            Bitmap.createBitmap(source, rect.left, rect.top, w, h)
        }.getOrNull() ?: return emptyList()
        return try {
            labelBitmap(InputImage.fromBitmap(crop, 0))
        } finally {
            crop.recycle()
        }
    }

    private fun overlapsAnyFace(
        candidate: NormalizedFaceBox,
        faces: List<NormalizedFaceBox>
    ): Boolean {
        return faces.any { face ->
            candidate.iou(face) >= 0.30f ||
                (candidate.containmentRatioOf(face) >= 0.65f && candidate.area <= face.area * 4.0f)
        }
    }

    private fun deduplicateBoxes(items: List<DetectedSubject>): List<DetectedSubject> {
        val kept = mutableListOf<DetectedSubject>()
        for (item in items.sortedByDescending { it.confidence * it.box.area }) {
            if (kept.none { it.box.iou(item.box) >= 0.55f }) {
                kept.add(item)
            }
        }
        return kept
    }

    private fun openStream(uri: Uri): InputStream? {
        return if (uri.scheme == "file" && uri.path != null) {
            val file = File(uri.path!!)
            if (file.exists() && file.length() > 0L) file.inputStream() else null
        } else {
            context.contentResolver.openInputStream(uri)
        }
    }

    private fun readExifOrientation(uri: Uri): Int {
        return runCatching {
            openStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    override fun close() {
        runCatching { faceDetector.close() }
        runCatching { objectDetector.close() }
        runCatching { imageLabeler.close() }
    }

    companion object {
        private const val TAG = "PeoplePetDetector"
        private const val MAX_DECODE_DIMENSION_PX = 1024
        private const val MIN_IMAGE_SIDE_PX = 64
        private const val MIN_FACE_FRACTION = 0.08f
        private const val MIN_FACE_PIXEL_SIZE = 36
        private const val MIN_PET_PIXEL_SIZE = 48
        private const val MIN_LABEL_CONFIDENCE = 0.60f
        private const val STRONG_PET_FALLBACK_CONFIDENCE = 0.72f

        internal val STRONG_PET_LABELS = setOf(
            "dog", "cat", "pet", "puppy", "kitten", "canine", "feline",
            "bird", "parrot", "parakeet", "rabbit", "bunny", "hamster",
            "guinea pig", "ferret", "hedgehog", "turtle", "tortoise", "horse", "pony"
        )

        internal val PET_CROP_VERIFICATION_LABELS = STRONG_PET_LABELS + setOf(
            "animal", "mammal", "carnivore", "fur", "snout", "whiskers",
            "paw", "collar", "hound", "retriever", "terrier", "poodle",
            "bulldog", "beagle", "husky", "corgi", "chihuahua", "dachshund",
            "spaniel", "labrador", "shepherd", "tabby", "persian", "siamese"
        )

        internal fun hasPetLabel(labels: Set<String>): Boolean {
            return labels.any { label ->
                label in STRONG_PET_LABELS ||
                    STRONG_PET_LABELS.any { keyword ->
                        keyword.length >= 4 && label.contains(keyword)
                    }
            }
        }
    }
}
