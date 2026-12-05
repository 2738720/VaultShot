package com.vaultshot.app.domain.people

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri
import android.util.Log
import com.vaultshot.app.data.local.PersonClusterEntity
import com.vaultshot.app.data.local.ScreenshotEntity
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
import kotlin.math.abs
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
 * On-device ML Kit detector for human faces (ML Kit Face Detection) and real pets
 * (ML Kit Object Detection strictly verified with ML Kit Image Labeling >= 0.75 confidence).
 */
class PeoplePetDetector(private val context: Context) : Closeable {

    private val faceDetector: FaceDetector by lazy {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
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
            .setConfidenceThreshold(MIN_PET_CONFIDENCE)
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
     * Detects clear human faces via ML Kit Face Detection (`minFaceSize = 0.12f`) and real pets
     * via ML Kit Object Detection strictly verified against [REAL_PET_LABELS] with confidence
     * `>= 0.75f` (never generic `"Animal"`, `"Food"`, or `"Object"` labels).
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

        // 1. Human face detection (strict minimum size & geometry to reject tiny background faces)
        val faceResult = detectFaces(inputImage)
        val faceError = faceResult.exceptionOrNull()?.let { err ->
            MediaPipeFaceEmbedder.formatError(err)
        }
        val faces = faceResult.getOrDefault(emptyList())
        val faceBoxes = mutableListOf<NormalizedFaceBox>()
        for (face in faces) {
            val rect = face.boundingBox
            if (!isAcceptableFaceRect(rect, width, height)) continue
            if (abs(face.headEulerAngleY) > MAX_FACE_YAW_DEGREES) continue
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

        // 2. Real pet detection (strict >= 0.75 confidence on explicit pet labels only)
        val imageLabels = labelBitmap(inputImage)
        val strongPetConfidence = highestRealPetConfidence(
            imageLabels.map { it.text to it.confidence }
        )

        if (strongPetConfidence >= MIN_PET_CONFIDENCE) {
            val detectedObjects = detectObjects(inputImage)
            val verifiedPetBoxes = mutableListOf<DetectedSubject>()

            for (obj in detectedObjects) {
                if (isDisallowedObjectCategory(obj)) continue
                val rect = obj.boundingBox
                if (rect.width() < MIN_PET_PIXEL_SIZE || rect.height() < MIN_PET_PIXEL_SIZE) continue
                val normalized = NormalizedFaceBox.fromPixelRect(rect, width, height) ?: continue
                if (normalized.area < MIN_PET_NORMALIZED_AREA) continue
                if (overlapsAnyFace(normalized, faceBoxes)) continue

                // Strictly verify the cropped object itself matches a real pet label with >= 0.75 confidence
                val cropRect = normalized.toExpandedPixelRect(width, height, paddingFraction = 0.06f)
                val cropLabels = labelCrop(bitmap, cropRect)
                val cropPetConfidence = highestRealPetConfidence(
                    cropLabels.map { it.text to it.confidence }
                )

                if (cropPetConfidence >= MIN_PET_CONFIDENCE) {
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
                    .filterNot { isDisallowedObjectCategory(it) }
                    .mapNotNull { obj ->
                        val rect = obj.boundingBox
                        if (rect.width() < MIN_PET_PIXEL_SIZE || rect.height() < MIN_PET_PIXEL_SIZE) {
                            null
                        } else {
                            NormalizedFaceBox.fromPixelRect(rect, width, height)
                                ?.takeIf { it.area >= MIN_PET_NORMALIZED_AREA }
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

    private fun isDisallowedObjectCategory(obj: DetectedObject): Boolean {
        val topCategory = obj.labels.maxByOrNull { it.confidence } ?: return false
        if (topCategory.confidence < 0.70f) return false
        val normalized = topCategory.text.trim().lowercase(Locale.US)
        return normalized in DISALLOWED_OBJECT_CATEGORIES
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

        /** Minimum face width fraction passed to ML Kit FaceDetectorOptions.setMinFaceSize(). */
        internal const val MIN_FACE_FRACTION = 0.12f
        internal const val MIN_FACE_PIXEL_SIZE = 56
        private const val MIN_FACE_NORMALIZED_AREA = 0.012f
        private const val MAX_FACE_YAW_DEGREES = 68f

        internal const val MIN_PET_CONFIDENCE = 0.75f
        private const val STRONG_PET_FALLBACK_CONFIDENCE = 0.80f
        private const val MIN_PET_PIXEL_SIZE = 64
        private const val MIN_PET_NORMALIZED_AREA = 0.025f

        private const val MAX_OVERLAY_TEXT_CHARS = 80
        private const val MAX_OVERLAY_TEXT_WORDS = 14
        private const val MAX_OVERLAY_TEXT_LINES = 4

        /**
         * Strict real-pet label allowlist (Cat, Dog, Bird, Rabbit, Hamster, Horse and direct
         * juvenile/taxonomic synonyms). Generic "Animal", "Food", "Object", "Mammal", etc. are
         * explicitly excluded to eliminate false-positive pet clusters.
         */
        internal val REAL_PET_LABELS = setOf(
            "cat", "kitten", "feline",
            "dog", "puppy", "canine",
            "bird", "parrot", "parakeet",
            "rabbit", "bunny",
            "hamster",
            "horse", "pony"
        )

        private val DISALLOWED_OBJECT_CATEGORIES = setOf(
            "food", "fashion good", "home good", "plant", "place"
        )

        private val SKIP_CATEGORY_KEYWORDS = listOf(
            "screenshot", "meme", "receipt", "document", "ticket", "coupon",
            "note", "code", "chat", "message", "graphic", "poster", "flyer",
            "scoreboard", "infographic", "diagram", "slide", "chart", "comic",
            "finance", "banking", "invoice", "order", "delivery", "shipping"
        )

        private val SKIP_LABEL_KEYWORDS = setOf(
            "screenshot", "meme", "poster", "banner", "scoreboard", "infographic",
            "comic", "cartoon", "anime", "illustration", "webpage", "website",
            "mobile app", "user interface", "software", "menu", "document", "receipt",
            "ticket", "newspaper", "flyer", "brochure", "text"
        )

        private val SKIP_FILENAME_MARKERS = listOf(
            "screenshot", "screen_shot", "screen-shot", "screencap", "screen_cap",
            "screen capture", "snip_", "meme_", "_meme"
        )

        private val GRAPHIC_OR_UI_TEXT_CUES = listOf(
            "following", "followers", "retweet", "repost", "subscribe", "sponsored",
            "final score", "halftime", "1st quarter", "2nd quarter", "3rd quarter", "4th quarter",
            "order total", "subtotal", "invoice", "tracking number", "confirmation code",
            "wi-fi", "wifi", "bluetooth", "airplane mode", "battery", "screenshot"
        )

        /**
         * Returns true if [entity] should be skipped during People & Pets scanning because it is
         * in the Screenshots folder/category, or represents a UI screenshot, sports graphic,
         * document, or text-heavy meme.
         */
        internal fun shouldSkipForPeopleScan(
            entity: ScreenshotEntity,
            screenshotBucketIds: Set<String> = emptySet()
        ): Boolean {
            // 1. Device Screenshots folder bucket match
            if (!entity.bucketId.isNullOrBlank() && entity.bucketId in screenshotBucketIds) {
                return true
            }

            // 2. Category check (Screenshots, Memes, Receipts, Documents, Code, etc.)
            val normalizedCategory = entity.category.trim().lowercase(Locale.US)
            if (normalizedCategory.isNotEmpty() &&
                SKIP_CATEGORY_KEYWORDS.any { kw -> normalizedCategory.contains(kw) }
            ) {
                return true
            }

            // 3. Filename or URI path check (Screenshots folder / screenshot filename)
            val normalizedName = entity.displayName.trim().lowercase(Locale.US)
            val normalizedUri = entity.contentUri.trim().lowercase(Locale.US)
            if (SKIP_FILENAME_MARKERS.any { marker ->
                    normalizedName.contains(marker) || normalizedUri.contains(marker)
                } || normalizedUri.contains("/screenshots/")
            ) {
                return true
            }

            // 4. Tags & visual labels check (memes, graphics, UI screenshots, cartoons)
            val labelsAndTags = buildSet {
                entity.tagList.forEach { add(it.trim().lowercase(Locale.US)) }
                entity.visualLabelList.forEach { add(it.trim().lowercase(Locale.US)) }
            }
            if (labelsAndTags.any { it in SKIP_LABEL_KEYWORDS }) {
                return true
            }

            // 5. Heavy overlay text / meme / sports graphic / UI capture check via OCR text
            val trimmedOcr = entity.ocrText.trim()
            if (trimmedOcr.isNotEmpty()) {
                val compactChars = trimmedOcr.count { !it.isWhitespace() }
                val words = trimmedOcr.split(Regex("\\s+")).filter { it.isNotEmpty() }
                val nonEmptyLines = trimmedOcr.lineSequence().count { it.trim().length >= 3 }

                if (compactChars >= MAX_OVERLAY_TEXT_CHARS ||
                    words.size >= MAX_OVERLAY_TEXT_WORDS ||
                    nonEmptyLines >= MAX_OVERLAY_TEXT_LINES
                ) {
                    return true
                }

                val lowerOcr = trimmedOcr.lowercase(Locale.US)
                if (words.size >= 5 && GRAPHIC_OR_UI_TEXT_CUES.any { cue -> lowerOcr.contains(cue) }) {
                    return true
                }
            }

            return false
        }

        /**
         * Validates that a detected face bounding box meets our minimum size (`minFaceSize = 0.12f`)
         * and plausible face aspect ratio, filtering out tiny background faces and noisy false detections.
         */
        internal fun isAcceptableFaceRect(rect: Rect, imageWidth: Int, imageHeight: Int): Boolean {
            if (imageWidth <= 0 || imageHeight <= 0) return false
            val w = rect.width()
            val h = rect.height()
            if (w < MIN_FACE_PIXEL_SIZE || h < MIN_FACE_PIXEL_SIZE) return false

            val minSideFraction = minOf(w.toFloat() / imageWidth.toFloat(), h.toFloat() / imageHeight.toFloat())
            val maxSideFraction = maxOf(w.toFloat() / imageWidth.toFloat(), h.toFloat() / imageHeight.toFloat())
            if (maxSideFraction < MIN_FACE_FRACTION || minSideFraction < MIN_FACE_FRACTION * 0.75f) {
                return false
            }

            val areaFraction = (w.toFloat() * h.toFloat()) / (imageWidth.toFloat() * imageHeight.toFloat())
            if (areaFraction < MIN_FACE_NORMALIZED_AREA) return false

            val aspect = w.toFloat() / h.toFloat()
            return aspect in 0.55f..1.85f
        }

        /**
         * Returns the highest confidence among labels that strictly match [REAL_PET_LABELS]
         * (with confidence >= [MIN_PET_CONFIDENCE]), or `0f` if none qualify.
         * Generic labels like `"Animal"`, `"Food"`, `"Object"`, or `"Mammal"` always return `0f`.
         */
        internal fun highestRealPetConfidence(labelsWithConfidence: List<Pair<String, Float>>): Float {
            return labelsWithConfidence
                .asSequence()
                .filter { (label, confidence) ->
                    confidence >= MIN_PET_CONFIDENCE &&
                        label.trim().lowercase(Locale.US) in REAL_PET_LABELS
                }
                .maxOfOrNull { it.second }
                ?: 0f
        }

        internal fun hasPetLabel(labels: Set<String>): Boolean {
            return labels.any { label ->
                label.trim().lowercase(Locale.US) in REAL_PET_LABELS
            }
        }
    }
}
