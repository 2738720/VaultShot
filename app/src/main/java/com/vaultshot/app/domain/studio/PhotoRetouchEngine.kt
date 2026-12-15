package com.vaultshot.app.domain.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceContour
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import com.vaultshot.app.domain.ai.CloudAiClient
import com.vaultshot.app.domain.ai.CloudAiConfig
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

data class RetouchHealResult(
    val bitmap: Bitmap,
    val usedGenerativeAi: Boolean,
    val engineLabel: String
)

data class AutoBlemishHealResult(
    val bitmap: Bitmap,
    val healedCount: Int,
    val usedGenerativeAi: Boolean,
    val engineLabel: String
)

object PhotoRetouchEngine {

    private const val TAG = "PhotoRetouchEngine"
    private const val GENERATIVE_PATCH_MIN_PX = 384
    private const val GENERATIVE_PATCH_MAX_PX = 768
    private const val GENERATIVE_FACE_MAX_PX = 1024
    private const val GENERATIVE_OBJECT_MAX_PX = 1024

    private val SPOT_GEN_PROMPT = """
        Photorealistic dermatological skin retouching.
        Image 1 is the original unedited photo crop.
        Image 2 shows ALL target blemish area(s) highlighted in bright magenta.
        Remove ONLY the skin blemishes, acne, pimples, whiteheads, redness, scabs, or dark spots inside EVERY magenta-marked area of Image 1.
        Reconstruct completely natural, realistic underlying skin with matching skin pores, micro-texture, subtle peach fuzz, natural lighting gradient, and exact surrounding skin tone so it looks like the blemishes were never there.
        STRICT RULES:
        - Do NOT smooth, blur, airbrush, or beautify surrounding healthy skin.
        - Keep EVERY pixel outside the magenta-marked areas 100% identical in framing, alignment, lighting, color, hair, eyes, and sharpness.
        - Output ONLY the clean edited photograph at the exact same framing and aspect ratio as Image 1, with NO magenta overlay remaining.
    """.trimIndent()

    private val OBJECT_REMOVE_GEN_PROMPT = """
        Photorealistic AI object removal and natural background reconstruction.
        Image 1 is the original unedited photograph.
        Image 2 has a bright magenta brush mask roughly marking the unwanted object(s), person(s), or distraction(s) the user wants removed.
        IMPORTANT: The magenta brush may only partially or roughly cover the target — use full semantic understanding to identify the ENTIRE unwanted object(s) touched by the magenta mask, including its full boundaries, attached parts, cast shadows, and reflections, and completely remove it.
        Seamlessly reconstruct the natural background, surfaces, textures, patterns, lighting, and perspective behind where the object was so it looks completely natural as if it was never there in the first place.
        STRICT RULES:
        - Do NOT leave ghost edges, smudges, leftover shadows, or fragments of the removed object.
        - Keep EVERY unaffected subject, person, and background region outside the removed object 100% identical in framing, alignment, lighting, color, and sharpness.
        - Output ONLY the clean edited photograph at the exact same framing and aspect ratio as Image 1, with NO magenta overlay remaining.
    """.trimIndent()

    private val AUTO_FACE_GEN_PROMPT = """
        Perform subtle, ultra-realistic dermatological blemish and acne removal on this portrait crop.
        Remove ONLY temporary skin blemishes: active acne, pimples, whiteheads, blackheads, inflamed red spots, scabs, and localized post-acne marks.
        Where each blemish is removed, generate completely authentic natural skin with matching pores, fine skin grain, natural shadows, and exact local skin tone so it looks like the blemishes were never there.
        STRICT PRESERVATION RULES:
        - Do NOT airbrush, plastic-smooth, or blur healthy skin texture or pores.
        - Preserve the person's exact identity, facial geometry, eyes, eyelashes, eyebrows, lips, teeth, nostrils, glasses, facial hair, hair strands, permanent moles/beauty marks, lighting, camera grain, and background 100% unchanged.
        - Keep the exact same framing, crop, and aspect ratio. Output ONLY the retouched photo.
    """.trimIndent()

    suspend fun generativeHealStroke(
        source: Bitmap,
        points: List<NormPoint>,
        brushRadiusNorm: Float,
        cloudAiClient: CloudAiClient,
        cloudAiConfig: CloudAiConfig,
        isOnline: Boolean,
        allowCloudGenerative: Boolean = true
    ): RetouchHealResult {
        if (points.isEmpty()) {
            return RetouchHealResult(
                bitmap = source.copy(Bitmap.Config.ARGB_8888, true),
                usedGenerativeAi = false,
                engineLabel = "On-Device Poisson Heal"
            )
        }
        return generativeHealBatch(
            source = source,
            strokes = listOf(PendingRetouchStroke(id = 0L, points = points, brushWidthNorm = brushRadiusNorm)),
            cloudAiClient = cloudAiClient,
            cloudAiConfig = cloudAiConfig,
            isOnline = isOnline,
            allowCloudGenerative = allowCloudGenerative
        )
    }

    /**
     * Heals one or many marked blemish strokes in a SINGLE cloud generative AI API call
     * (saving 5x-15x on API credits), falling back cleanly to on-device Discrete Poisson
     * seamless cloning when offline or in Local mode.
     */
    suspend fun generativeHealBatch(
        source: Bitmap,
        strokes: List<PendingRetouchStroke>,
        cloudAiClient: CloudAiClient,
        cloudAiConfig: CloudAiConfig,
        isOnline: Boolean,
        allowCloudGenerative: Boolean = true
    ): RetouchHealResult {
        val validStrokes = strokes.filter { it.points.isNotEmpty() }
        if (validStrokes.isEmpty()) {
            return RetouchHealResult(
                bitmap = source.copy(Bitmap.Config.ARGB_8888, true),
                usedGenerativeAi = false,
                engineLabel = "On-Device Poisson Heal"
            )
        }

        if (allowCloudGenerative && isOnline && cloudAiConfig.supportsGenerativeImageEdit) {
            val aiResult = runCatching {
                healBatchWithGenerativeAi(
                    source = source,
                    strokes = validStrokes,
                    isObjectRemoval = false,
                    cloudAiClient = cloudAiClient,
                    cloudAiConfig = cloudAiConfig
                )
            }.onFailure { err ->
                Log.w(TAG, "Generative blemish batch failed, falling back to Poisson heal: ${err.message}")
            }.getOrNull()

            if (aiResult != null) {
                return RetouchHealResult(
                    bitmap = aiResult,
                    usedGenerativeAi = true,
                    engineLabel = "${cloudAiConfig.providerDisplayLabel} Generative Heal"
                )
            }
        }

        val localHealed = healBatch(source, validStrokes)
        return RetouchHealResult(
            bitmap = localHealed,
            usedGenerativeAi = false,
            engineLabel = "On-Device Poisson Heal"
        )
    }

    /**
     * Semantically removes unwanted object(s) roughly brushed by the user in a SINGLE cloud
     * generative AI API call, inferring full object boundaries, shadows, and natural background.
     * Falls back to on-device Discrete Poisson seamless cloning when offline or in Local mode.
     */
    suspend fun generativeRemoveObjectBatch(
        source: Bitmap,
        strokes: List<PendingRetouchStroke>,
        cloudAiClient: CloudAiClient,
        cloudAiConfig: CloudAiConfig,
        isOnline: Boolean,
        allowCloudGenerative: Boolean = true
    ): RetouchHealResult {
        val validStrokes = strokes.filter { it.points.isNotEmpty() }
        if (validStrokes.isEmpty()) {
            return RetouchHealResult(
                bitmap = source.copy(Bitmap.Config.ARGB_8888, true),
                usedGenerativeAi = false,
                engineLabel = "On-Device Object Erase"
            )
        }

        if (allowCloudGenerative && isOnline && cloudAiConfig.supportsGenerativeImageEdit) {
            val aiResult = runCatching {
                healBatchWithGenerativeAi(
                    source = source,
                    strokes = validStrokes,
                    isObjectRemoval = true,
                    cloudAiClient = cloudAiClient,
                    cloudAiConfig = cloudAiConfig
                )
            }.onFailure { err ->
                Log.w(TAG, "Generative object removal failed, falling back to Poisson erase: ${err.message}")
            }.getOrNull()

            if (aiResult != null) {
                return RetouchHealResult(
                    bitmap = aiResult,
                    usedGenerativeAi = true,
                    engineLabel = "${cloudAiConfig.providerDisplayLabel} Object Erase"
                )
            }
        }

        val localErased = healBatch(source, validStrokes)
        return RetouchHealResult(
            bitmap = localErased,
            usedGenerativeAi = false,
            engineLabel = "On-Device Poisson Erase"
        )
    }

    suspend fun healBatch(
        source: Bitmap,
        strokes: List<PendingRetouchStroke>
    ): Bitmap = withContext(Dispatchers.Default) {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val valid = strokes.filter { it.points.isNotEmpty() }
        if (valid.isEmpty()) return@withContext out

        val w = out.width
        val h = out.height
        val minDim = min(w, h).coerceAtLeast(1)
        val pixels = IntArray(w * h)
        out.getPixels(pixels, 0, w, 0, 0, w, h)

        for (stroke in valid) {
            val radiusPx = (stroke.brushWidthNorm * minDim * 0.5f).roundToInt().coerceIn(4, max(12, minDim / 5))
            val strokeCenters = expandStrokeCenters(stroke.points, w, h, radiusPx)
            healStrokeRegionInPlace(pixels, w, h, strokeCenters, radiusPx)
        }

        out.setPixels(pixels, 0, w, 0, 0, w, h)
        out
    }

    suspend fun generativeAutoHealBlemishes(
        source: Bitmap,
        cloudAiClient: CloudAiClient,
        cloudAiConfig: CloudAiConfig,
        isOnline: Boolean,
        allowCloudGenerative: Boolean = true
    ): Result<AutoBlemishHealResult> = withContext(Dispatchers.Default) {
        runCatching {
            val faces = detectFacesOnDevice(source)
            if (faces.isEmpty()) {
                throw IllegalStateException("No face detected — use the Blemish Heal brush directly on any spot.")
            }

            if (allowCloudGenerative && isOnline && cloudAiConfig.supportsGenerativeImageEdit) {
                val aiAttempt = runCatching {
                    autoHealFacesWithGenerativeAi(
                        source = source,
                        faces = faces,
                        cloudAiClient = cloudAiClient,
                        cloudAiConfig = cloudAiConfig
                    )
                }.onFailure { err ->
                    Log.w(TAG, "Generative auto-heal failed, falling back to on-device Poisson: ${err.message}")
                }.getOrNull()

                if (aiAttempt != null) {
                    val (aiBitmap, changedRegions) = aiAttempt
                    return@runCatching AutoBlemishHealResult(
                        bitmap = aiBitmap,
                        healedCount = changedRegions,
                        usedGenerativeAi = true,
                        engineLabel = "${cloudAiConfig.providerDisplayLabel} Generative Heal"
                    )
                }
            }

            val (localBitmap, count) = autoDetectAndHealBlemishesInternal(source, faces)
            AutoBlemishHealResult(
                bitmap = localBitmap,
                healedCount = count,
                usedGenerativeAi = false,
                engineLabel = "On-Device Poisson Heal"
            )
        }
    }

    suspend fun healStroke(
        source: Bitmap,
        points: List<NormPoint>,
        brushRadiusNorm: Float
    ): Bitmap = withContext(Dispatchers.Default) {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        if (points.isEmpty()) return@withContext out

        val w = out.width
        val h = out.height
        val minDim = min(w, h).coerceAtLeast(1)
        val radiusPx = (brushRadiusNorm * minDim * 0.5f).roundToInt().coerceIn(5, max(12, minDim / 6))
        val strokeCenters = expandStrokeCenters(points, w, h, radiusPx)

        val pixels = IntArray(w * h)
        out.getPixels(pixels, 0, w, 0, 0, w, h)
        healStrokeRegionInPlace(pixels, w, h, strokeCenters, radiusPx)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        out
    }

    suspend fun autoDetectAndHealBlemishes(
        source: Bitmap
    ): Result<Pair<Bitmap, Int>> = withContext(Dispatchers.Default) {
        runCatching {
            val faces = detectFacesOnDevice(source)
            if (faces.isEmpty()) {
                throw IllegalStateException("No face detected — use the Blemish Heal brush directly on any spot.")
            }
            autoDetectAndHealBlemishesInternal(source, faces)
        }
    }

    private fun autoDetectAndHealBlemishesInternal(
        source: Bitmap,
        faces: List<Face>
    ): Pair<Bitmap, Int> {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val w = out.width
        val h = out.height
        val pixels = IntArray(w * h)
        out.getPixels(pixels, 0, w, 0, 0, w, h)

        var totalHealed = 0
        for (face in faces) {
            val spots = findBlemishesOnFace(pixels, w, h, face)
            for ((sx, sy, sRadius) in spots) {
                healSpotInPlace(pixels, w, h, sx, sy, sRadius)
                totalHealed++
            }
        }

        if (totalHealed > 0) {
            out.setPixels(pixels, 0, w, 0, 0, w, h)
        }
        return out to totalHealed
    }

    private data class ExpandedStroke(
        val centers: List<Pair<Float, Float>>,
        val radiusPx: Int
    )

    private suspend fun healBatchWithGenerativeAi(
        source: Bitmap,
        strokes: List<PendingRetouchStroke>,
        isObjectRemoval: Boolean,
        cloudAiClient: CloudAiClient,
        cloudAiConfig: CloudAiConfig
    ): Bitmap = withContext(Dispatchers.Default) {
        val w = source.width
        val h = source.height
        val minDim = min(w, h).coerceAtLeast(1)

        val expanded = strokes.mapNotNull { stroke ->
            if (stroke.points.isEmpty()) return@mapNotNull null
            val radiusPx = (stroke.brushWidthNorm * minDim * 0.5f)
                .roundToInt()
                .coerceIn(4, max(12, minDim / 5))
            val centers = expandStrokeCenters(stroke.points, w, h, radiusPx)
            ExpandedStroke(centers = centers, radiusPx = radiusPx)
        }
        if (expanded.isEmpty()) return@withContext source.copy(Bitmap.Config.ARGB_8888, true)

        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var maxRadiusPx = 4
        for (s in expanded) {
            if (s.radiusPx > maxRadiusPx) maxRadiusPx = s.radiusPx
            val r = s.radiusPx.toFloat()
            for ((cx, cy) in s.centers) {
                if (cx - r < minX) minX = cx - r
                if (cx + r > maxX) maxX = cx + r
                if (cy - r < minY) minY = cy - r
                if (cy + r > maxY) maxY = cy + r
            }
        }
        minX = minX.coerceIn(0f, w.toFloat())
        maxX = maxX.coerceIn(0f, w.toFloat())
        minY = minY.coerceIn(0f, h.toFloat())
        maxY = maxY.coerceIn(0f, h.toFloat())

        val unionW = (maxX - minX).coerceAtLeast(maxRadiusPx * 2f)
        val unionH = (maxY - minY).coerceAtLeast(maxRadiusPx * 2f)

        // Choose context window:
        // - For object removal or wide multi-spot batches, use a wide scene crop or full image
        //   so the AI sees complete object context, shadows, and background perspective.
        val useFullImage = if (isObjectRemoval) {
            unionW >= w * 0.36f || unionH >= h * 0.36f || max(w, h) <= GENERATIVE_OBJECT_MAX_PX
        } else {
            unionW >= w * 0.52f || unionH >= h * 0.52f
        }

        val cropX: Int
        val cropY: Int
        val cropW: Int
        val cropH: Int
        val encodeMaxDim: Int

        if (useFullImage) {
            cropX = 0
            cropY = 0
            cropW = w
            cropH = h
            encodeMaxDim = if (isObjectRemoval) GENERATIVE_OBJECT_MAX_PX else GENERATIVE_FACE_MAX_PX
        } else {
            val contextMult = if (isObjectRemoval) 3.0f else 3.8f
            val targetMax = if (isObjectRemoval) GENERATIVE_OBJECT_MAX_PX else GENERATIVE_FACE_MAX_PX
            val desiredW = max(unionW * contextMult, max(maxRadiusPx * 10f, GENERATIVE_PATCH_MIN_PX.toFloat()))
                .roundToInt()
                .coerceIn(GENERATIVE_PATCH_MIN_PX, min(w, targetMax))
            val desiredH = max(unionH * contextMult, max(maxRadiusPx * 10f, GENERATIVE_PATCH_MIN_PX.toFloat()))
                .roundToInt()
                .coerceIn(GENERATIVE_PATCH_MIN_PX, min(h, targetMax))
            // Keep aspect near-square when cropping to preserve natural composition
            val sideW = min(w, max(desiredW, (desiredH * 0.75f).roundToInt()))
            val sideH = min(h, max(desiredH, (desiredW * 0.75f).roundToInt()))
            val centerX = ((minX + maxX) * 0.5f).roundToInt()
            val centerY = ((minY + maxY) * 0.5f).roundToInt()
            cropW = sideW
            cropH = sideH
            cropX = (centerX - cropW / 2).coerceIn(0, (w - cropW).coerceAtLeast(0))
            cropY = (centerY - cropH / 2).coerceIn(0, (h - cropH).coerceAtLeast(0))
            encodeMaxDim = if (isObjectRemoval) GENERATIVE_OBJECT_MAX_PX else GENERATIVE_PATCH_MAX_PX
        }

        val localStrokes = expanded.map { s ->
            ExpandedStroke(
                centers = s.centers.map { (cx, cy) -> (cx - cropX) to (cy - cropY) },
                radiusPx = s.radiusPx
            )
        }

        val sourceCrop = Bitmap.createBitmap(source, cropX, cropY, cropW, cropH)
        val guideOverlay = sourceCrop.copy(Bitmap.Config.ARGB_8888, true)
        val alphaMask = Bitmap.createBitmap(cropW, cropH, Bitmap.Config.ARGB_8888)

        var decodedAi: Bitmap? = null
        var alignedAi: Bitmap? = null
        try {
            // Draw vivid magenta guide overlay for Gemini / OpenRouter
            run {
                val canvas = Canvas(guideOverlay)
                val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(178, 255, 0, 255)
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                for (s in localStrokes) {
                    val widthMult = if (isObjectRemoval) 2.25f else 2.15f
                    if (s.centers.size == 1) {
                        fillPaint.style = Paint.Style.FILL
                        canvas.drawCircle(s.centers[0].first, s.centers[0].second, s.radiusPx * (widthMult * 0.5f), fillPaint)
                    } else {
                        fillPaint.style = Paint.Style.STROKE
                        fillPaint.strokeWidth = s.radiusPx * widthMult
                        canvas.drawPath(buildStrokePath(s.centers), fillPaint)
                    }
                }
            }

            // Draw OpenAI alpha mask (opaque outside, transparent inside strokes;
            // expanded slightly wider for object removal so overhanging edges & shadows erase cleanly)
            run {
                val canvas = Canvas(alphaMask)
                canvas.drawColor(Color.WHITE)
                val erasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                for (s in localStrokes) {
                    val widthMult = if (isObjectRemoval) 2.7f else 2.2f
                    if (s.centers.size == 1) {
                        erasePaint.style = Paint.Style.FILL
                        canvas.drawCircle(s.centers[0].first, s.centers[0].second, s.radiusPx * (widthMult * 0.5f), erasePaint)
                    } else {
                        erasePaint.style = Paint.Style.STROKE
                        erasePaint.strokeWidth = s.radiusPx * widthMult
                        canvas.drawPath(buildStrokePath(s.centers), erasePaint)
                    }
                }
            }

            val sourcePng = CloudAiClient.encodeBitmapToPng(sourceCrop, maxDimensionPx = encodeMaxDim)
                ?: throw IllegalStateException("Could not encode crop PNG.")
            val guidePng = CloudAiClient.encodeBitmapToPng(guideOverlay, maxDimensionPx = encodeMaxDim)
            val maskPng = CloudAiClient.encodeBitmapToPng(alphaMask, maxDimensionPx = encodeMaxDim)

            val editedBytes = cloudAiClient.editImage(
                config = cloudAiConfig,
                prompt = if (isObjectRemoval) OBJECT_REMOVE_GEN_PROMPT else SPOT_GEN_PROMPT,
                sourcePngBytes = sourcePng,
                guideImagePngBytes = guidePng,
                openAiAlphaMaskPngBytes = maskPng
            ).getOrThrow()

            decodedAi = BitmapFactory.decodeByteArray(
                editedBytes,
                0,
                editedBytes.size,
                BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            ) ?: throw IllegalStateException("Could not decode AI edited image.")

            alignedAi = if (decodedAi.width != cropW || decodedAi.height != cropH) {
                Bitmap.createScaledBitmap(decodedAi, cropW, cropH, true)
            } else {
                decodedAi
            }

            val out = source.copy(Bitmap.Config.ARGB_8888, true)
            val origPixels = IntArray(cropW * cropH)
            val aiPixels = IntArray(cropW * cropH)
            sourceCrop.getPixels(origPixels, 0, cropW, 0, 0, cropW, cropH)
            alignedAi.getPixels(aiPixels, 0, cropW, 0, 0, cropW, cropH)

            if (isObjectRemoval) {
                compositeGenerativeObjectPatch(
                    origPixels = origPixels,
                    aiPixels = aiPixels,
                    w = cropW,
                    h = cropH,
                    localStrokes = localStrokes
                )
            } else {
                compositeGenerativeBatchPatch(
                    origPixels = origPixels,
                    aiPixels = aiPixels,
                    w = cropW,
                    h = cropH,
                    localStrokes = localStrokes
                )
            }

            out.setPixels(origPixels, 0, cropW, cropX, cropY, cropW, cropH)
            out
        } finally {
            if (!sourceCrop.isRecycled) sourceCrop.recycle()
            if (!guideOverlay.isRecycled) guideOverlay.recycle()
            if (!alphaMask.isRecycled) alphaMask.recycle()
            if (alignedAi != null && alignedAi !== decodedAi && !alignedAi.isRecycled) alignedAi.recycle()
            if (decodedAi != null && !decodedAi.isRecycled) decodedAi.recycle()
        }
    }

    private suspend fun autoHealFacesWithGenerativeAi(
        source: Bitmap,
        faces: List<Face>,
        cloudAiClient: CloudAiClient,
        cloudAiConfig: CloudAiConfig
    ): Pair<Bitmap, Int> = withContext(Dispatchers.Default) {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val w = out.width
        val h = out.height
        var totalAffectedSpots = 0

        for (face in faces) {
            val box = face.boundingBox
            val padX = (box.width() * 0.24f).roundToInt()
            val padY = (box.height() * 0.26f).roundToInt()
            val cropX = (box.left - padX).coerceIn(0, w - 1)
            val cropY = (box.top - padY).coerceIn(0, h - 1)
            val cropRight = (box.right + padX).coerceIn(cropX + 1, w)
            val cropBottom = (box.bottom + padY).coerceIn(cropY + 1, h)
            val cropW = cropRight - cropX
            val cropH = cropBottom - cropY
            if (cropW < 32 || cropH < 32) continue

            val faceCrop = Bitmap.createBitmap(out, cropX, cropY, cropW, cropH)
            var decodedAi: Bitmap? = null
            var alignedAi: Bitmap? = null
            try {
                val sourcePng = CloudAiClient.encodeBitmapToPng(faceCrop, maxDimensionPx = GENERATIVE_FACE_MAX_PX)
                    ?: continue

                val editedBytes = cloudAiClient.editImage(
                    config = cloudAiConfig,
                    prompt = AUTO_FACE_GEN_PROMPT,
                    sourcePngBytes = sourcePng
                ).getOrThrow()

                decodedAi = BitmapFactory.decodeByteArray(
                    editedBytes,
                    0,
                    editedBytes.size,
                    BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
                ) ?: continue

                alignedAi = if (decodedAi.width != cropW || decodedAi.height != cropH) {
                    Bitmap.createScaledBitmap(decodedAi, cropW, cropH, true)
                } else {
                    decodedAi
                }

                val origPixels = IntArray(cropW * cropH)
                val aiPixels = IntArray(cropW * cropH)
                faceCrop.getPixels(origPixels, 0, cropW, 0, 0, cropW, cropH)
                alignedAi.getPixels(aiPixels, 0, cropW, 0, 0, cropW, cropH)

                val changedPixels = compositeGenerativeFacePatch(
                    origPixels = origPixels,
                    aiPixels = aiPixels,
                    cropX = cropX,
                    cropY = cropY,
                    cropW = cropW,
                    cropH = cropH,
                    face = face
                )

                if (changedPixels > 0) {
                    out.setPixels(origPixels, 0, cropW, cropX, cropY, cropW, cropH)
                    totalAffectedSpots += max(1, changedPixels / max(18, (box.width() / 22)))
                }
            } finally {
                if (!faceCrop.isRecycled) faceCrop.recycle()
                if (alignedAi != null && alignedAi !== decodedAi && !alignedAi.isRecycled) alignedAi.recycle()
                if (decodedAi != null && !decodedAi.isRecycled) decodedAi.recycle()
            }
        }

        out to totalAffectedSpots
    }

    /**
     * Color-matches the generative AI blemish patch to the original surrounding skin ring and
     * composites ONLY the brushed mask pixels across all marked strokes back onto [origPixels].
     */
    private fun compositeGenerativeBatchPatch(
        origPixels: IntArray,
        aiPixels: IntArray,
        w: Int,
        h: Int,
        localStrokes: List<ExpandedStroke>
    ) {
        val normDistGrid = FloatArray(w * h) { Float.MAX_VALUE }

        var sumOrigR = 0.0
        var sumOrigG = 0.0
        var sumOrigB = 0.0
        var sumAiR = 0.0
        var sumAiG = 0.0
        var sumAiB = 0.0
        var ringCount = 0

        for (y in 0 until h) {
            val row = y * w
            val py = y.toFloat()
            for (x in 0 until w) {
                val px = x.toFloat()
                var minNorm = Float.MAX_VALUE
                for (s in localStrokes) {
                    val invR = 1f / s.radiusPx.coerceAtLeast(1).toFloat()
                    for (c in s.centers) {
                        val dx = px - c.first
                        val dy = py - c.second
                        val nd = sqrt(dx * dx + dy * dy) * invR
                        if (nd < minNorm) minNorm = nd
                    }
                }
                normDistGrid[row + x] = minNorm

                if (minNorm > 1.0f && minNorm <= 1.75f) {
                    val o = origPixels[row + x]
                    val a = aiPixels[row + x]
                    sumOrigR += (o shr 16) and 0xFF
                    sumOrigG += (o shr 8) and 0xFF
                    sumOrigB += o and 0xFF
                    sumAiR += (a shr 16) and 0xFF
                    sumAiG += (a shr 8) and 0xFF
                    sumAiB += a and 0xFF
                    ringCount++
                }
            }
        }

        val shiftR = if (ringCount >= 8) ((sumOrigR - sumAiR) / ringCount).toFloat().coerceIn(-28f, 28f) else 0f
        val shiftG = if (ringCount >= 8) ((sumOrigG - sumAiG) / ringCount).toFloat().coerceIn(-28f, 28f) else 0f
        val shiftB = if (ringCount >= 8) ((sumOrigB - sumAiB) / ringCount).toFloat().coerceIn(-28f, 28f) else 0f

        for (i in origPixels.indices) {
            val norm = normDistGrid[i]
            if (norm > 1.08f) continue
            val origPx = origPixels[i]
            val alpha = (origPx ushr 24) and 0xFF
            if (alpha == 0) continue

            val aiPx = aiPixels[i]
            val aiR = (((aiPx shr 16) and 0xFF) + shiftR).coerceIn(0f, 255f)
            val aiG = (((aiPx shr 8) and 0xFF) + shiftG).coerceIn(0f, 255f)
            val aiB = ((aiPx and 0xFF) + shiftB).coerceIn(0f, 255f)

            val weight = if (norm <= 0.74f) {
                1f
            } else {
                val t = ((norm - 0.74f) / 0.34f).coerceIn(0f, 1f)
                1f - (t * t * (3f - 2f * t))
            }
            val inv = 1f - weight

            val origR = (origPx shr 16) and 0xFF
            val origG = (origPx shr 8) and 0xFF
            val origB = origPx and 0xFF

            val outR = (origR * inv + aiR * weight).roundToInt().coerceIn(0, 255)
            val outG = (origG * inv + aiG * weight).roundToInt().coerceIn(0, 255)
            val outB = (origB * inv + aiB * weight).roundToInt().coerceIn(0, 255)
            origPixels[i] = (alpha shl 24) or (outR shl 16) or (outG shl 8) or outB
        }
    }

    /**
     * Semantic-delta compositor for AI Object Removal:
     * - Inside the brushed area: uses full AI reconstruction.
     * - In a generous semantic halo around the rough brush: blends strongly wherever the AI
     *   intentionally erased overhanging object parts or cast shadows (high RGB delta),
     *   while keeping untouched background pixels at 100% original full resolution.
     */
    private fun compositeGenerativeObjectPatch(
        origPixels: IntArray,
        aiPixels: IntArray,
        w: Int,
        h: Int,
        localStrokes: List<ExpandedStroke>
    ) {
        val normDistGrid = FloatArray(w * h) { Float.MAX_VALUE }
        val pxDistGrid = FloatArray(w * h) { Float.MAX_VALUE }
        var maxRadiusPx = 12f
        for (s in localStrokes) {
            if (s.radiusPx > maxRadiusPx) maxRadiusPx = s.radiusPx.toFloat()
        }
        val haloPx = max(68f, maxRadiusPx * 2.8f)

        var sumOrigR = 0.0
        var sumOrigG = 0.0
        var sumOrigB = 0.0
        var sumAiR = 0.0
        var sumAiG = 0.0
        var sumAiB = 0.0
        var bgCount = 0

        for (y in 0 until h) {
            val row = y * w
            val py = y.toFloat()
            for (x in 0 until w) {
                val px = x.toFloat()
                var minNorm = Float.MAX_VALUE
                var minEdgePx = Float.MAX_VALUE
                for (s in localStrokes) {
                    val r = s.radiusPx.coerceAtLeast(1).toFloat()
                    val invR = 1f / r
                    for (c in s.centers) {
                        val dx = px - c.first
                        val dy = py - c.second
                        val d = sqrt(dx * dx + dy * dy)
                        val nd = d * invR
                        if (nd < minNorm) minNorm = nd
                        val edgeD = (d - r).coerceAtLeast(0f)
                        if (edgeD < minEdgePx) minEdgePx = edgeD
                    }
                }
                normDistGrid[row + x] = minNorm
                pxDistGrid[row + x] = minEdgePx

                // Sample stable background outside the halo for global tone matching
                if (minEdgePx > haloPx * 0.65f && (x and 1) == 0 && (y and 1) == 0) {
                    val o = origPixels[row + x]
                    val a = aiPixels[row + x]
                    val or = (o shr 16) and 0xFF
                    val og = (o shr 8) and 0xFF
                    val ob = o and 0xFF
                    val ar = (a shr 16) and 0xFF
                    val ag = (a shr 8) and 0xFF
                    val ab = a and 0xFF
                    if (abs(or - ar) + abs(og - ag) + abs(ob - ab) < 24) {
                        sumOrigR += or
                        sumOrigG += og
                        sumOrigB += ob
                        sumAiR += ar
                        sumAiG += ag
                        sumAiB += ab
                        bgCount++
                    }
                }
            }
        }

        val shiftR = if (bgCount >= 16) ((sumOrigR - sumAiR) / bgCount).toFloat().coerceIn(-22f, 22f) else 0f
        val shiftG = if (bgCount >= 16) ((sumOrigG - sumAiG) / bgCount).toFloat().coerceIn(-22f, 22f) else 0f
        val shiftB = if (bgCount >= 16) ((sumOrigB - sumAiB) / bgCount).toFloat().coerceIn(-22f, 22f) else 0f

        for (i in origPixels.indices) {
            val edgePx = pxDistGrid[i]
            if (edgePx > haloPx) continue
            val origPx = origPixels[i]
            val alpha = (origPx ushr 24) and 0xFF
            if (alpha == 0) continue

            val origR = (origPx shr 16) and 0xFF
            val origG = (origPx shr 8) and 0xFF
            val origB = origPx and 0xFF

            val aiPx = aiPixels[i]
            val aiR = (((aiPx shr 16) and 0xFF) + shiftR).coerceIn(0f, 255f)
            val aiG = (((aiPx shr 8) and 0xFF) + shiftG).coerceIn(0f, 255f)
            val aiB = ((aiPx and 0xFF) + shiftB).coerceIn(0f, 255f)

            val norm = normDistGrid[i]
            val weight = if (norm <= 1.15f) {
                1f
            } else {
                // Outside direct brush: blend smoothly wherever AI removed overhanging object/shadow
                val delta = abs(origR - aiR) + abs(origG - aiG) + abs(origB - aiB)
                val spatialFalloff = (1f - (edgePx / haloPx).coerceIn(0f, 1f)).let { s ->
                    s * s * (3f - 2f * s)
                }
                val directFeather = if (norm <= 1.45f) {
                    val t = ((norm - 1.15f) / 0.30f).coerceIn(0f, 1f)
                    1f - (t * t * (3f - 2f * t))
                } else {
                    0f
                }
                val semanticDeltaWeight = ((delta - 14f) / 28f).coerceIn(0f, 1f) * spatialFalloff
                max(directFeather, semanticDeltaWeight).coerceIn(0f, 1f)
            }

            if (weight <= 0.01f) continue
            val inv = 1f - weight
            val outR = (origR * inv + aiR * weight).roundToInt().coerceIn(0, 255)
            val outG = (origG * inv + aiG * weight).roundToInt().coerceIn(0, 255)
            val outB = (origB * inv + aiB * weight).roundToInt().coerceIn(0, 255)
            origPixels[i] = (alpha shl 24) or (outR shl 16) or (outG shl 8) or outB
        }
    }

    /**
     * Selectively composites generative AI face retouching ONLY onto skin areas inside the face
     * ellipse while keeping eyes, eyebrows, lips, nostrils, hair, and background 100% original.
     */
    private fun compositeGenerativeFacePatch(
        origPixels: IntArray,
        aiPixels: IntArray,
        cropX: Int,
        cropY: Int,
        cropW: Int,
        cropH: Int,
        face: Face
    ): Int {
        val box = face.boundingBox
        val cx = box.centerX() - cropX.toFloat()
        val cy = box.centerY() - cropY.toFloat()
        val rx = (box.width() * 0.48f).coerceAtLeast(16f)
        val ry = (box.height() * 0.54f).coerceAtLeast(16f)

        val localExclusions = buildFeatureExclusionRects(face).map { rect ->
            RectF(rect.left - cropX, rect.top - cropY, rect.right - cropX, rect.bottom - cropY)
        }
        val featherPx = max(4f, box.width() * 0.025f)

        // Pass 1: Measure healthy skin color shift between original & AI so tone stays 100% faithful
        var sumOrigR = 0.0
        var sumOrigG = 0.0
        var sumOrigB = 0.0
        var sumAiR = 0.0
        var sumAiG = 0.0
        var sumAiB = 0.0
        var skinSampleCount = 0

        for (y in 0 until cropH step 2) {
            val ny = (y - cy) / ry
            if (ny * ny > 1.0f) continue
            val row = y * cropW
            for (x in 0 until cropW step 2) {
                val nx = (x - cx) / rx
                if (nx * nx + ny * ny > 1.0f) continue
                if (isInsideAnyRect(x.toFloat(), y.toFloat(), localExclusions)) continue
                val o = origPixels[row + x]
                val or = (o shr 16) and 0xFF
                val og = (o shr 8) and 0xFF
                val ob = o and 0xFF
                if (computeSkinProbability(or, og, ob) < 0.50f) continue

                val a = aiPixels[row + x]
                val ar = (a shr 16) and 0xFF
                val ag = (a shr 8) and 0xFF
                val ab = a and 0xFF
                val delta = abs(or - ar) + abs(og - ag) + abs(ob - ab)
                if (delta < 28) {
                    sumOrigR += or
                    sumOrigG += og
                    sumOrigB += ob
                    sumAiR += ar
                    sumAiG += ag
                    sumAiB += ab
                    skinSampleCount++
                }
            }
        }

        val shiftR = if (skinSampleCount >= 24) ((sumOrigR - sumAiR) / skinSampleCount).toFloat().coerceIn(-20f, 20f) else 0f
        val shiftG = if (skinSampleCount >= 24) ((sumOrigG - sumAiG) / skinSampleCount).toFloat().coerceIn(-20f, 20f) else 0f
        val shiftB = if (skinSampleCount >= 24) ((sumOrigB - sumAiB) / skinSampleCount).toFloat().coerceIn(-20f, 20f) else 0f

        // Pass 2: Selective skin-only, feature-protected, blemish-delta-gated composite
        var changedCount = 0
        for (y in 0 until cropH) {
            val ny = (y - cy) / ry
            val ny2 = ny * ny
            if (ny2 > 1.15f) continue
            val row = y * cropW
            val py = y.toFloat()

            for (x in 0 until cropW) {
                val nx = (x - cx) / rx
                val d2 = nx * nx + ny2
                if (d2 > 1.15f) continue

                val faceW = ((1.15f - d2) / 0.35f).coerceIn(0f, 1f)
                if (faceW <= 0.01f) continue

                val featureW = computeFeatureProtectionWeight(x.toFloat(), py, localExclusions, featherPx)
                if (featureW <= 0.01f) continue

                val idx = row + x
                val o = origPixels[idx]
                val alpha = (o ushr 24) and 0xFF
                if (alpha == 0) continue

                val or = (o shr 16) and 0xFF
                val og = (o shr 8) and 0xFF
                val ob = o and 0xFF

                val a = aiPixels[idx]
                val ar = (((a shr 16) and 0xFF) + shiftR).coerceIn(0f, 255f)
                val ag = (((a shr 8) and 0xFF) + shiftG).coerceIn(0f, 255f)
                val ab = ((a and 0xFF) + shiftB).coerceIn(0f, 255f)

                val origSkin = computeSkinProbability(or, og, ob)
                val aiSkin = computeSkinProbability(ar.roundToInt(), ag.roundToInt(), ab.roundToInt())
                val skinW = max(origSkin, aiSkin * 0.95f)
                if (skinW < 0.25f) continue

                // Attenuate tiny noise drift on already-clear skin; apply 100% where AI removed a blemish
                val colorDelta = (abs(or - ar) + abs(og - ag) + abs(ob - ab)) / 3f
                val deltaGate = ((colorDelta - 4.5f) / 10.5f).coerceIn(0f, 1f)
                val blend = (faceW * featureW * ((skinW - 0.20f) / 0.35f).coerceIn(0f, 1f) * deltaGate)
                    .coerceIn(0f, 1f)
                if (blend <= 0.02f) continue

                val inv = 1f - blend
                val outR = (or * inv + ar * blend).roundToInt().coerceIn(0, 255)
                val outG = (og * inv + ag * blend).roundToInt().coerceIn(0, 255)
                val outB = (ob * inv + ab * blend).roundToInt().coerceIn(0, 255)
                origPixels[idx] = (alpha shl 24) or (outR shl 16) or (outG shl 8) or outB
                if (blend > 0.35f) changedCount++
            }
        }
        return changedCount
    }

    private fun buildStrokePath(centers: List<Pair<Float, Float>>): Path {
        val path = Path()
        if (centers.isEmpty()) return path
        path.moveTo(centers[0].first, centers[0].second)
        for (i in 1 until centers.size) {
            path.lineTo(centers[i].first, centers[i].second)
        }
        return path
    }

    private fun expandStrokeCenters(
        points: List<NormPoint>,
        w: Int,
        h: Int,
        radiusPx: Int
    ): List<Pair<Float, Float>> {
        val stepPx = max(1.5f, radiusPx * 0.30f)
        return buildList {
            var prevX = points.first().x * w
            var prevY = points.first().y * h
            add(prevX to prevY)

            for (i in 1 until points.size) {
                val currX = points[i].x * w
                val currY = points[i].y * h
                val dist = hypot(currX - prevX, currY - prevY)
                if (dist >= stepPx) {
                    val steps = (dist / stepPx).toInt().coerceAtLeast(1)
                    for (s in 1..steps) {
                        val t = s.toFloat() / steps.toFloat()
                        add((prevX + (currX - prevX) * t) to (prevY + (currY - prevY) * t))
                    }
                    prevX = currX
                    prevY = currY
                }
            }
        }
    }

    suspend fun applySkinSmoothing(
        source: Bitmap,
        strength: Float
    ): Result<Bitmap> = withContext(Dispatchers.Default) {
        runCatching {
            val clampedStrength = strength.coerceIn(0f, 1f)
            val out = source.copy(Bitmap.Config.ARGB_8888, true)
            if (clampedStrength < 0.02f) return@runCatching out

            val faces = runCatching { detectFacesOnDevice(source) }.getOrDefault(emptyList())
            val w = out.width
            val h = out.height
            val pixels = IntArray(w * h)
            out.getPixels(pixels, 0, w, 0, 0, w, h)

            val exclusionZones = faces.flatMap { buildFeatureExclusionRects(it) }
            val faceEllipses = faces.map { face ->
                val b = face.boundingBox
                floatArrayOf(
                    b.centerX().toFloat(),
                    b.centerY().toFloat(),
                    (b.width() * 0.48f).coerceAtLeast(12f),
                    (b.height() * 0.52f).coerceAtLeast(12f)
                )
            }

            val radius = (min(w, h) / 220).coerceIn(3, 6)
            val sigmaColorSq = 28f * 28f * 2f
            val resultPixels = pixels.copyOf()

            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    val idx = row + x
                    val px = pixels[idx]
                    val a = (px ushr 24) and 0xFF
                    if (a == 0) continue

                    var faceWeight = 1f
                    if (faceEllipses.isNotEmpty()) {
                        var maxFaceW = 0f
                        for (fe in faceEllipses) {
                            val nx = (x - fe[0]) / fe[2]
                            val ny = (y - fe[1]) / fe[3]
                            val d2 = nx * nx + ny * ny
                            if (d2 < 1.15f) {
                                val fw = ((1.15f - d2) / 0.45f).coerceIn(0f, 1f)
                                if (fw > maxFaceW) maxFaceW = fw
                            }
                        }
                        if (maxFaceW <= 0.01f) continue
                        faceWeight = maxFaceW
                    }

                    if (isInsideAnyRect(x.toFloat(), y.toFloat(), exclusionZones)) continue

                    val r0 = (px shr 16) and 0xFF
                    val g0 = (px shr 8) and 0xFF
                    val b0 = px and 0xFF
                    val skinProb = computeSkinProbability(r0, g0, b0)
                    val blend = clampedStrength * faceWeight * skinProb
                    if (blend < 0.04f) continue

                    var sumR = 0f
                    var sumG = 0f
                    var sumB = 0f
                    var sumW = 0f

                    val yMin = max(0, y - radius)
                    val yMax = min(h - 1, y + radius)
                    val xMin = max(0, x - radius)
                    val xMax = min(w - 1, x + radius)

                    for (ny in yMin..yMax) {
                        val nRow = ny * w
                        for (nx in xMin..xMax) {
                            val npx = pixels[nRow + nx]
                            val nr = (npx shr 16) and 0xFF
                            val ng = (npx shr 8) and 0xFF
                            val nb = npx and 0xFF
                            val dr = (nr - r0).toFloat()
                            val dg = (ng - g0).toFloat()
                            val db = (nb - b0).toFloat()
                            val colorDistSq = dr * dr + dg * dg + db * db
                            val weight = exp(-colorDistSq / sigmaColorSq)
                            sumR += nr * weight
                            sumG += ng * weight
                            sumB += nb * weight
                            sumW += weight
                        }
                    }

                    if (sumW > 0f) {
                        val smoothR = sumR / sumW
                        val smoothG = sumG / sumW
                        val smoothB = sumB / sumW
                        val inv = 1f - blend
                        val outR = (r0 * inv + smoothR * blend).roundToInt().coerceIn(0, 255)
                        val outG = (g0 * inv + smoothG * blend).roundToInt().coerceIn(0, 255)
                        val outB = (b0 * inv + smoothB * blend).roundToInt().coerceIn(0, 255)
                        resultPixels[idx] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
                    }
                }
            }

            out.setPixels(resultPixels, 0, w, 0, 0, w, h)
            out
        }
    }

    internal fun healSpotInPlace(
        pixels: IntArray,
        w: Int,
        h: Int,
        cx: Int,
        cy: Int,
        radiusPx: Int
    ) {
        healStrokeRegionInPlace(pixels, w, h, listOf(cx.toFloat() to cy.toFloat()), radiusPx)
    }

    /**
     * Photoshop-grade on-device Spot Healing via Discrete Poisson Image Editing (Seamless Cloning):
     * 1. Snapshots an unmodified region so donor reads never suffer read-after-write smearing.
     * 2. Computes outlier-rejected healthy skin ring statistics (median + MAD rejection so
     *    adjacent blemishes or stray hair never contaminate the target skin tone).
     * 3. Searches 96 surrounding candidate donor patches (4 rings x 24 angles), strictly avoiding
     *    the stroke mask itself and hard structural edges (eyebrows, nostrils, lips, hair), with
     *    an automatic relaxed fallback so it NEVER self-copies.
     * 4. Solves the 2D discrete Poisson equation Δf = Δg_donor inside the mask subject to exact
     *    Dirichlet boundary conditions f|∂Ω = f_orig|∂Ω using Gauss-Seidel SOR (ω = 1.72).
     *    This preserves 100% of real pore/skin texture from the donor patch while seamlessly
     *    matching curved cheek/forehead lighting gradients with zero smudge or flat blotch.
     */
    private fun healStrokeRegionInPlace(
        pixels: IntArray,
        w: Int,
        h: Int,
        centers: List<Pair<Float, Float>>,
        radiusPx: Int
    ) {
        if (w < 8 || h < 8 || radiusPx < 2 || centers.isEmpty()) return
        val r = radiusPx.coerceIn(2, min(w, h) / 4)
        val rFloat = r.toFloat()
        val ringThickness = max(3, (r * 0.48f).roundToInt())
        val outerR = r + ringThickness
        val outerRFloat = outerR.toFloat()

        var minCenterX = Float.MAX_VALUE
        var maxCenterX = -Float.MAX_VALUE
        var minCenterY = Float.MAX_VALUE
        var maxCenterY = -Float.MAX_VALUE
        for ((cx, cy) in centers) {
            if (cx < minCenterX) minCenterX = cx
            if (cx > maxCenterX) maxCenterX = cx
            if (cy < minCenterY) minCenterY = cy
            if (cy > maxCenterY) maxCenterY = cy
        }

        // Solver bounding box (1-pixel border outside mask for Dirichlet boundary conditions)
        val x0 = max(1, (minCenterX - outerRFloat).toInt())
        val y0 = max(1, (minCenterY - outerRFloat).toInt())
        val x1 = min(w - 2, (maxCenterX + outerRFloat).roundToInt())
        val y1 = min(h - 2, (maxCenterY + outerRFloat).roundToInt())
        val boxW = x1 - x0 + 1
        val boxH = y1 - y0 + 1
        if (boxW <= 2 || boxH <= 2) return

        // Snapshot unmodified pixels so donor reads never see partially mutated output
        val snapshot = pixels.copyOf()

        // Distance grid inside bounding box
        val distGrid = FloatArray(boxW * boxH)
        val inMask = BooleanArray(boxW * boxH)
        var maskPixelCount = 0
        for (by in 0 until boxH) {
            val py = (y0 + by).toFloat()
            val rowOffset = by * boxW
            for (bx in 0 until boxW) {
                val px = (x0 + bx).toFloat()
                var minDistSq = Float.MAX_VALUE
                for (i in centers.indices) {
                    val c = centers[i]
                    val dx = px - c.first
                    val dy = py - c.second
                    val d2 = dx * dx + dy * dy
                    if (d2 < minDistSq) minDistSq = d2
                }
                val d = sqrt(minDistSq)
                distGrid[rowOffset + bx] = d
                if (d <= rFloat && bx in 1 until (boxW - 1) && by in 1 until (boxH - 1)) {
                    inMask[rowOffset + bx] = true
                    maskPixelCount++
                }
            }
        }
        if (maskPixelCount == 0) return

        // Robust outlier-rejected perimeter ring statistics (r < dist <= outerR)
        val ringRs = ArrayList<Int>(boxW * 2)
        val ringGs = ArrayList<Int>(boxW * 2)
        val ringBs = ArrayList<Int>(boxW * 2)
        for (by in 0 until boxH) {
            val py = y0 + by
            val rowOffset = by * boxW
            val imgRow = py * w
            for (bx in 0 until boxW) {
                val d = distGrid[rowOffset + bx]
                if (d <= rFloat || d > outerRFloat) continue
                val c = snapshot[imgRow + x0 + bx]
                if (((c ushr 24) and 0xFF) == 0) continue
                ringRs.add((c shr 16) and 0xFF)
                ringGs.add((c shr 8) and 0xFF)
                ringBs.add(c and 0xFF)
            }
        }
        if (ringRs.size < 6) return

        val medR = medianOf(ringRs)
        val medG = medianOf(ringGs)
        val medB = medianOf(ringBs)

        // Filter out outlier pixels (e.g. adjacent redness/pimples or stray hair)
        var sumR = 0.0
        var sumG = 0.0
        var sumB = 0.0
        var sumLuma = 0.0
        var sumLumaSq = 0.0
        var robustCount = 0
        for (i in ringRs.indices) {
            val cr = ringRs[i]
            val cg = ringGs[i]
            val cb = ringBs[i]
            val dev = abs(cr - medR) + abs(cg - medG) + abs(cb - medB)
            if (dev <= 68) {
                sumR += cr
                sumG += cg
                sumB += cb
                val luma = 0.299 * cr + 0.587 * cg + 0.114 * cb
                sumLuma += luma
                sumLumaSq += luma * luma
                robustCount++
            }
        }
        val targetR = if (robustCount >= 6) (sumR / robustCount).toFloat() else medR.toFloat()
        val targetG = if (robustCount >= 6) (sumG / robustCount).toFloat() else medG.toFloat()
        val targetB = if (robustCount >= 6) (sumB / robustCount).toFloat() else medB.toFloat()
        val meanRingLuma = if (robustCount >= 6) sumLuma / robustCount else (0.299 * medR + 0.587 * medG + 0.114 * medB)
        val targetTextureStd = if (robustCount >= 6) {
            sqrt(max(0.0, (sumLumaSq / robustCount) - (meanRingLuma * meanRingLuma))).toFloat()
        } else {
            6f
        }

        // Find the best non-overlapping, texture-matched healthy skin donor patch
        val refX = (minCenterX + maxCenterX) * 0.5f
        val refY = (minCenterY + maxCenterY) * 0.5f
        val donorHalfSpan = max(r, (max(maxCenterX - minCenterX, maxCenterY - minCenterY) * 0.5f).roundToInt())
        val (donorOffsetX, donorOffsetY) = findBestTextureDonorOffset(
            pixels = snapshot,
            w = w,
            h = h,
            anchorX = refX.roundToInt().coerceIn(2, w - 3),
            anchorY = refY.roundToInt().coerceIn(2, h - 3),
            sampleRadius = r,
            clearanceRadius = donorHalfSpan + r + 2,
            centers = centers,
            strokeRadius = rFloat,
            targetR = targetR,
            targetG = targetG,
            targetB = targetB,
            targetTextureStd = targetTextureStd
        )

        // Prepare donor grid + donor mean for optimal Poisson initialization
        val fR = FloatArray(boxW * boxH)
        val fG = FloatArray(boxW * boxH)
        val fB = FloatArray(boxW * boxH)
        val gR = FloatArray(boxW * boxH)
        val gG = FloatArray(boxW * boxH)
        val gB = FloatArray(boxW * boxH)

        var donorSumR = 0.0
        var donorSumG = 0.0
        var donorSumB = 0.0
        var donorCount = 0

        for (by in 0 until boxH) {
            val py = y0 + by
            val rowOffset = by * boxW
            val imgRow = py * w
            for (bx in 0 until boxW) {
                val idx = rowOffset + bx
                val px = x0 + bx

                val origPx = snapshot[imgRow + px]
                fR[idx] = ((origPx shr 16) and 0xFF).toFloat()
                fG[idx] = ((origPx shr 8) and 0xFF).toFloat()
                fB[idx] = (origPx and 0xFF).toFloat()

                val sx = (px + donorOffsetX).coerceIn(1, w - 2)
                val sy = (py + donorOffsetY).coerceIn(1, h - 2)
                val donorPx = snapshot[sy * w + sx]
                val dr = ((donorPx shr 16) and 0xFF).toFloat()
                val dg = ((donorPx shr 8) and 0xFF).toFloat()
                val db = (donorPx and 0xFF).toFloat()
                gR[idx] = dr
                gG[idx] = dg
                gB[idx] = db

                if (inMask[idx]) {
                    donorSumR += dr
                    donorSumG += dg
                    donorSumB += db
                    donorCount++
                }
            }
        }

        // Precompute discrete Laplacian of donor patch (guidance divergence div(v)) inside mask
        // and initialize interior f with color-shifted donor so SOR converges ultra-fast
        val initShiftR = if (donorCount > 0) targetR - (donorSumR / donorCount).toFloat() else 0f
        val initShiftG = if (donorCount > 0) targetG - (donorSumG / donorCount).toFloat() else 0f
        val initShiftB = if (donorCount > 0) targetB - (donorSumB / donorCount).toFloat() else 0f

        val divR = FloatArray(boxW * boxH)
        val divG = FloatArray(boxW * boxH)
        val divB = FloatArray(boxW * boxH)

        for (by in 1 until boxH - 1) {
            val rowOffset = by * boxW
            for (bx in 1 until boxW - 1) {
                val idx = rowOffset + bx
                if (!inMask[idx]) continue

                divR[idx] = 4f * gR[idx] - gR[idx - 1] - gR[idx + 1] - gR[idx - boxW] - gR[idx + boxW]
                divG[idx] = 4f * gG[idx] - gG[idx - 1] - gG[idx + 1] - gG[idx - boxW] - gG[idx + boxW]
                divB[idx] = 4f * gB[idx] - gB[idx - 1] - gB[idx + 1] - gB[idx - boxW] - gB[idx + boxW]

                fR[idx] = (gR[idx] + initShiftR).coerceIn(0f, 255f)
                fG[idx] = (gG[idx] + initShiftG).coerceIn(0f, 255f)
                fB[idx] = (gB[idx] + initShiftB).coerceIn(0f, 255f)
            }
        }

        // Solve 2D Discrete Poisson Equation via Gauss-Seidel Successive Over-Relaxation (SOR)
        val iterations = when {
            maskPixelCount <= 400 -> 40
            maskPixelCount <= 2500 -> 55
            else -> 65
        }
        val omega = 1.72f
        val oneMinusOmega = 1f - omega

        for (iter in 0 until iterations) {
            for (by in 1 until boxH - 1) {
                val rowOffset = by * boxW
                for (bx in 1 until boxW - 1) {
                    val idx = rowOffset + bx
                    if (!inMask[idx]) continue

                    val gsR = 0.25f * (fR[idx - 1] + fR[idx + 1] + fR[idx - boxW] + fR[idx + boxW] + divR[idx])
                    val gsG = 0.25f * (fG[idx - 1] + fG[idx + 1] + fG[idx - boxW] + fG[idx + boxW] + divG[idx])
                    val gsB = 0.25f * (fB[idx - 1] + fB[idx + 1] + fB[idx - boxW] + fB[idx + boxW] + divB[idx])

                    fR[idx] = oneMinusOmega * fR[idx] + omega * gsR
                    fG[idx] = oneMinusOmega * fG[idx] + omega * gsG
                    fB[idx] = oneMinusOmega * fB[idx] + omega * gsB
                }
            }
        }

        // Write Poisson-blended result back with crisp anti-aliased edge transition
        for (by in 1 until boxH - 1) {
            val py = y0 + by
            val rowOffset = by * boxW
            val dstRow = py * w
            for (bx in 1 until boxW - 1) {
                val idx = rowOffset + bx
                if (!inMask[idx]) continue

                val px = x0 + bx
                val origPx = snapshot[dstRow + px]
                val a = (origPx ushr 24) and 0xFF
                if (a == 0) continue

                val normDist = (distGrid[idx] / rFloat).coerceIn(0f, 1f)
                val weight = if (normDist <= 0.82f) {
                    1f
                } else {
                    val t = ((normDist - 0.82f) / 0.18f).coerceIn(0f, 1f)
                    1f - (t * t * (3f - 2f * t))
                }
                val inv = 1f - weight

                val origR = (origPx shr 16) and 0xFF
                val origG = (origPx shr 8) and 0xFF
                val origB = origPx and 0xFF

                val solvedR = fR[idx].coerceIn(0f, 255f)
                val solvedG = fG[idx].coerceIn(0f, 255f)
                val solvedB = fB[idx].coerceIn(0f, 255f)

                val outR = (origR * inv + solvedR * weight).roundToInt().coerceIn(0, 255)
                val outG = (origG * inv + solvedG * weight).roundToInt().coerceIn(0, 255)
                val outB = (origB * inv + solvedB * weight).roundToInt().coerceIn(0, 255)
                pixels[dstRow + px] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }
    }

    private fun medianOf(values: List<Int>): Int {
        if (values.isEmpty()) return 128
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }

    /**
     * Searches 96 candidate donor locations (4 concentric rings x 24 angles) around the stroke
     * and selects the cleanest non-overlapping skin patch matching target color & pore variance.
     * Automatically relaxes edge threshold if needed so it never falls back to self-copying (0, 0).
     */
    private fun findBestTextureDonorOffset(
        pixels: IntArray,
        w: Int,
        h: Int,
        anchorX: Int,
        anchorY: Int,
        sampleRadius: Int,
        clearanceRadius: Int,
        centers: List<Pair<Float, Float>>,
        strokeRadius: Float,
        targetR: Float,
        targetG: Float,
        targetB: Float,
        targetTextureStd: Float
    ): Pair<Int, Int> {
        val r = sampleRadius.coerceIn(3, min(w, h) / 5)
        val r2 = r * r
        val baseDist = max(clearanceRadius.toFloat(), r * 1.65f)
        val ringMultipliers = floatArrayOf(1.0f, 1.35f, 1.75f, 2.25f)
        val anglesCount = 24
        val minCenterClearanceSq = (strokeRadius * 1.45f) * (strokeRadius * 1.45f)

        var bestOffsetX = 0
        var bestOffsetY = 0
        var bestScore = Float.MAX_VALUE

        var fallbackOffsetX = 0
        var fallbackOffsetY = 0
        var fallbackScore = Float.MAX_VALUE

        for (mult in ringMultipliers) {
            val dist = baseDist * mult
            for (aIdx in 0 until anglesCount) {
                val theta = (2.0 * PI * aIdx) / anglesCount
                val candX = (anchorX + cos(theta) * dist).roundToInt()
                val candY = (anchorY + sin(theta) * dist).roundToInt()
                if (candX - r < 1 || candX + r >= w - 1 || candY - r < 1 || candY + r >= h - 1) {
                    continue
                }

                // Reject candidates overlapping the stroke itself
                var overlapsStroke = false
                for (c in centers) {
                    val dx = candX - c.first
                    val dy = candY - c.second
                    if (dx * dx + dy * dy < minCenterClearanceSq) {
                        overlapsStroke = true
                        break
                    }
                }
                if (overlapsStroke) continue

                var sumR = 0.0
                var sumG = 0.0
                var sumB = 0.0
                var sumLuma = 0.0
                var sumLumaSq = 0.0
                var maxGrad = 0
                var sumGrad = 0.0
                var count = 0

                val step = max(1, r / 5)
                for (dy in -r..r step step) {
                    val sy = candY + dy
                    val sRow = sy * w
                    for (dx in -r..r step step) {
                        if (dx * dx + dy * dy > r2) continue
                        val sx = candX + dx
                        val c = pixels[sRow + sx]
                        val cr = (c shr 16) and 0xFF
                        val cg = (c shr 8) and 0xFF
                        val cb = c and 0xFF

                        sumR += cr
                        sumG += cg
                        sumB += cb

                        val luma = 0.299 * cr + 0.587 * cg + 0.114 * cb
                        sumLuma += luma
                        sumLumaSq += luma * luma

                        val cRight = pixels[sRow + sx + 1]
                        val cDown = pixels[sRow + w + sx]
                        val grad = max(
                            abs(cr - ((cRight shr 16) and 0xFF)) + abs(cg - ((cRight shr 8) and 0xFF)),
                            abs(cr - ((cDown shr 16) and 0xFF)) + abs(cg - ((cDown shr 8) and 0xFF))
                        )
                        if (grad > maxGrad) maxGrad = grad
                        sumGrad += grad
                        count++
                    }
                }
                if (count < 4) continue

                val dMeanR = (sumR / count).toFloat()
                val dMeanG = (sumG / count).toFloat()
                val dMeanB = (sumB / count).toFloat()
                val dMeanLuma = sumLuma / count
                val dStd = sqrt(max(0.0, (sumLumaSq / count) - (dMeanLuma * dMeanLuma))).toFloat()
                val meanGrad = (sumGrad / count).toFloat()

                val colorDiff = abs(dMeanR - targetR) + abs(dMeanG - targetG) + abs(dMeanB - targetB)
                val textureDiff = abs(dStd - targetTextureStd)
                val distPenalty = (mult - 1.0f) * 6.0f
                val score = colorDiff * 1.15f + textureDiff * 2.1f + meanGrad * 0.65f + (maxGrad * 0.20f) + distPenalty

                if (score < fallbackScore) {
                    fallbackScore = score
                    fallbackOffsetX = candX - anchorX
                    fallbackOffsetY = candY - anchorY
                }

                // Prefer patches that don't cross hard facial features (hair, eyebrows, lip borders)
                if (maxGrad <= 76 && score < bestScore) {
                    bestScore = score
                    bestOffsetX = candX - anchorX
                    bestOffsetY = candY - anchorY
                }
            }
        }

        return if (bestScore < Float.MAX_VALUE) {
            bestOffsetX to bestOffsetY
        } else if (fallbackScore < Float.MAX_VALUE) {
            fallbackOffsetX to fallbackOffsetY
        } else {
            // Last-resort guaranteed non-zero offset within bounds
            val safeDx = if (anchorX + r * 2 < w - 2) r * 2 else -r * 2
            safeDx to 0
        }
    }

    private suspend fun detectFacesOnDevice(source: Bitmap): List<Face> {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(2)
            .setContourMode(2)
            .setMinFaceSize(0.10f)
            .build()
        val detector = FaceDetection.getClient(options)
        return try {
            val inputImage = InputImage.fromBitmap(source, 0)
            suspendCancellableCoroutine { cont ->
                detector.process(inputImage)
                    .addOnSuccessListener { faces ->
                        if (cont.isActive) cont.resume(faces)
                    }
                    .addOnFailureListener { err ->
                        if (cont.isActive) cont.resumeWithException(err)
                    }
            }
        } finally {
            runCatching { detector.close() }
        }
    }

    private fun isInsideAnyRect(x: Float, y: Float, rects: List<RectF>): Boolean {
        for (rect in rects) {
            if (rect.contains(x, y)) return true
        }
        return false
    }

    private fun computeFeatureProtectionWeight(
        x: Float,
        y: Float,
        exclusions: List<RectF>,
        featherPx: Float
    ): Float {
        var minWeight = 1f
        for (rect in exclusions) {
            if (rect.contains(x, y)) return 0f
            val dx = when {
                x < rect.left -> rect.left - x
                x > rect.right -> x - rect.right
                else -> 0f
            }
            val dy = when {
                y < rect.top -> rect.top - y
                y > rect.bottom -> y - rect.bottom
                else -> 0f
            }
            if (dx < featherPx && dy < featherPx) {
                val dist = hypot(dx, dy)
                if (dist < featherPx) {
                    val t = (dist / featherPx).coerceIn(0f, 1f)
                    val w = t * t * (3f - 2f * t)
                    if (w < minWeight) minWeight = w
                }
            }
        }
        return minWeight
    }

    private fun buildFeatureExclusionRects(face: Face): List<RectF> {
        val rects = mutableListOf<RectF>()
        val fw = face.boundingBox.width().toFloat().coerceAtLeast(24f)

        val protectedLandmarks = listOf(
            FaceLandmark.LEFT_EYE to 0.14f,
            FaceLandmark.RIGHT_EYE to 0.14f,
            FaceLandmark.NOSE_BASE to 0.13f,
            FaceLandmark.MOUTH_LEFT to 0.10f,
            FaceLandmark.MOUTH_RIGHT to 0.10f,
            FaceLandmark.MOUTH_BOTTOM to 0.12f
        )
        for ((type, frac) in protectedLandmarks) {
            val pos = face.getLandmark(type)?.position ?: continue
            val pad = fw * frac
            rects.add(RectF(pos.x - pad, pos.y - pad * 0.85f, pos.x + pad, pos.y + pad * 0.85f))
        }

        val protectedContours = listOf(
            FaceContour.LEFT_EYE,
            FaceContour.RIGHT_EYE,
            FaceContour.LEFT_EYEBROW_TOP,
            FaceContour.LEFT_EYEBROW_BOTTOM,
            FaceContour.RIGHT_EYEBROW_TOP,
            FaceContour.RIGHT_EYEBROW_BOTTOM,
            FaceContour.NOSE_BOTTOM,
            FaceContour.UPPER_LIP_TOP,
            FaceContour.LOWER_LIP_BOTTOM
        )
        for (cType in protectedContours) {
            val pts = face.getContour(cType)?.points ?: continue
            if (pts.isEmpty()) continue
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            for (p in pts) {
                if (p.x < minX) minX = p.x
                if (p.y < minY) minY = p.y
                if (p.x > maxX) maxX = p.x
                if (p.y > maxY) maxY = p.y
            }
            val pad = fw * 0.045f
            rects.add(RectF(minX - pad, minY - pad, maxX + pad, maxY + pad))
        }
        return rects
    }

    private data class BlemishCandidate(val x: Int, val y: Int, val radius: Int, val score: Float)

    /**
     * Multi-scale on-device blemish detector scanning 3 adaptive spot radii (small whiteheads,
     * medium pimples, larger inflamed acne) with 16-point averaged ring contrast.
     */
    private fun findBlemishesOnFace(
        pixels: IntArray,
        w: Int,
        h: Int,
        face: Face
    ): List<Triple<Int, Int, Int>> {
        val box = face.boundingBox
        val fw = box.width().coerceAtLeast(32)
        val fh = box.height().coerceAtLeast(32)
        val cx = box.centerX().toFloat()
        val cy = box.centerY().toFloat()
        val rx = fw * 0.43f
        val ry = fh * 0.47f

        val exclusions = buildFeatureExclusionRects(face)
        val scales = listOf(
            (fw / 48).coerceIn(4, 14),
            (fw / 30).coerceIn(6, 20),
            (fw / 20).coerceIn(9, 28)
        ).distinct()

        val candidates = mutableListOf<BlemishCandidate>()

        for (spotRadius in scales) {
            val ringDist = (spotRadius * 1.85f).roundToInt().coerceAtLeast(6)
            val step = max(3, spotRadius / 2)

            val startY = max(ringDist + 2, box.top + (fh * 0.13f).toInt())
            val endY = min(h - ringDist - 3, box.bottom - (fh * 0.07f).toInt())
            val startX = max(ringDist + 2, box.left + (fw * 0.09f).toInt())
            val endX = min(w - ringDist - 3, box.right - (fw * 0.09f).toInt())

            val ringAngles = 16
            val ringOffsets = Array(ringAngles) { i ->
                val theta = (2.0 * PI * i) / ringAngles
                intArrayOf((cos(theta) * ringDist).roundToInt(), (sin(theta) * ringDist).roundToInt())
            }

            for (y in startY..endY step step) {
                val ny = (y - cy) / ry
                val ny2 = ny * ny
                if (ny2 > 0.92f) continue
                val row = y * w

                for (x in startX..endX step step) {
                    val nx = (x - cx) / rx
                    if (nx * nx + ny2 > 0.92f) continue
                    if (isInsideAnyRect(x.toFloat(), y.toFloat(), exclusions)) continue

                    // Average 3x3 center kernel to suppress single-pixel sensor noise
                    var cR = 0f
                    var cG = 0f
                    var cB = 0f
                    for (ky in -1..1) {
                        val kRow = (y + ky) * w
                        for (kx in -1..1) {
                            val kp = pixels[kRow + x + kx]
                            cR += (kp shr 16) and 0xFF
                            cG += (kp shr 8) and 0xFF
                            cB += kp and 0xFF
                        }
                    }
                    cR /= 9f
                    cG /= 9f
                    cB /= 9f
                    if (computeSkinProbability(cR.roundToInt(), cG.roundToInt(), cB.roundToInt()) < 0.35f) continue

                    val cLuma = 0.299f * cR + 0.587f * cG + 0.114f * cB
                    val cRedness = cR - (cG + cB) * 0.5f

                    var ringLumaSum = 0f
                    var ringRedSum = 0f
                    var ringSkinCount = 0
                    for (off in ringOffsets) {
                        val spx = pixels[(y + off[1]) * w + (x + off[0])]
                        val sr = (spx shr 16) and 0xFF
                        val sg = (spx shr 8) and 0xFF
                        val sb = spx and 0xFF
                        if (computeSkinProbability(sr, sg, sb) >= 0.45f) {
                            ringLumaSum += 0.299f * sr + 0.587f * sg + 0.114f * sb
                            ringRedSum += sr - (sg + sb) * 0.5f
                            ringSkinCount++
                        }
                    }
                    if (ringSkinCount < 11) continue

                    val meanRingLuma = ringLumaSum / ringSkinCount
                    val meanRingRed = ringRedSum / ringSkinCount

                    val lumaDip = meanRingLuma - cLuma
                    val rednessSpike = cRedness - meanRingRed

                    val anomalyScore = rednessSpike * 1.40f + lumaDip * 0.90f
                    if (anomalyScore > 13.5f && (rednessSpike > 6.0f || lumaDip > 10.5f)) {
                        val healRadius = (spotRadius * 1.25f).roundToInt().coerceAtLeast(5)
                        candidates.add(BlemishCandidate(x, y, healRadius, anomalyScore))
                    }
                }
            }
        }

        val sorted = candidates.sortedByDescending { it.score }
        val selected = mutableListOf<BlemishCandidate>()
        for (cand in sorted) {
            if (selected.size >= 22) break
            val tooClose = selected.any { existing ->
                val minSep = max(cand.radius, existing.radius) * 1.75f
                hypot((cand.x - existing.x).toFloat(), (cand.y - existing.y).toFloat()) < minSep
            }
            if (!tooClose) {
                selected.add(cand)
            }
        }

        return selected.map { Triple(it.x, it.y, it.radius) }
    }

    private fun computeSkinProbability(r: Int, g: Int, b: Int): Float {
        val y = 0.299f * r + 0.587f * g + 0.114f * b
        if (y < 42f || y > 245f) return 0f
        val cb = 128f - 0.168736f * r - 0.331264f * g + 0.5f * b
        val cr = 128f + 0.5f * r - 0.418688f * g - 0.081312f * b
        if (cb !in 76f..128f || cr !in 132f..178f) return 0f
        if (r <= g || r <= b) return 0f
        val cbDist = abs(cb - 102f) / 26f
        val crDist = abs(cr - 152f) / 24f
        return (1f - max(cbDist, crDist) * 0.65f).coerceIn(0f, 1f)
    }
}
