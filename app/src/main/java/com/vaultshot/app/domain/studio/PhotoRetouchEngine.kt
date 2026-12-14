package com.vaultshot.app.domain.studio

import android.graphics.Bitmap
import android.graphics.RectF
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceContour
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

object PhotoRetouchEngine {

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
        val stepPx = max(2f, radiusPx * 0.45f)

        val stampedCenters = buildList {
            var prevX = points.first().x * w
            var prevY = points.first().y * h
            add(prevX.roundToInt() to prevY.roundToInt())

            for (i in 1 until points.size) {
                val currX = points[i].x * w
                val currY = points[i].y * h
                val dist = hypot(currX - prevX, currY - prevY)
                if (dist >= stepPx) {
                    val steps = (dist / stepPx).toInt().coerceAtLeast(1)
                    for (s in 1..steps) {
                        val t = s.toFloat() / steps.toFloat()
                        val ix = (prevX + (currX - prevX) * t).roundToInt()
                        val iy = (prevY + (currY - prevY) * t).roundToInt()
                        add(ix to iy)
                    }
                    prevX = currX
                    prevY = currY
                }
            }
        }

        val pixels = IntArray(w * h)
        out.getPixels(pixels, 0, w, 0, 0, w, h)
        for ((cx, cy) in stampedCenters) {
            healSpotInPlace(pixels, w, h, cx, cy, radiusPx)
        }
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
            out to totalHealed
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

                    // Gate to face interior when faces are detected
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

                    // Protect eyes, eyebrows, nostrils, and lips
                    var excluded = false
                    for (rect in exclusionZones) {
                        if (rect.contains(x.toFloat(), y.toFloat())) {
                            excluded = true
                            break
                        }
                    }
                    if (excluded) continue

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
        if (w < 8 || h < 8 || radiusPx < 2) return
        val r = radiusPx.coerceIn(2, min(w, h) / 4)
        val clampedCx = cx.coerceIn(r, w - 1 - r)
        val clampedCy = cy.coerceIn(r, h - 1 - r)

        // Compute target perimeter ring mean RGB (r + 1 .. r + 3)
        var targetRingR = 0.0
        var targetRingG = 0.0
        var targetRingB = 0.0
        var targetRingCount = 0
        val outerR = r + max(2, r / 3)
        val innerR2 = r * r
        val outerR2 = outerR * outerR

        for (dy in -outerR..outerR) {
            val py = clampedCy + dy
            if (py !in 0 until h) continue
            val row = py * w
            for (dx in -outerR..outerR) {
                val d2 = dx * dx + dy * dy
                if (d2 in innerR2..outerR2) {
                    val px = clampedCx + dx
                    if (px !in 0 until w) continue
                    val c = pixels[row + px]
                    targetRingR += (c shr 16) and 0xFF
                    targetRingG += (c shr 8) and 0xFF
                    targetRingB += c and 0xFF
                    targetRingCount++
                }
            }
        }
        if (targetRingCount == 0) return
        val tMeanR = (targetRingR / targetRingCount).toFloat()
        val tMeanG = (targetRingG / targetRingCount).toFloat()
        val tMeanB = (targetRingB / targetRingCount).toFloat()

        // Search 32 candidate donor centers around two concentric annuli
        var bestDonorX = clampedCx
        var bestDonorY = clampedCy
        var bestScore = Float.MAX_VALUE
        var foundCandidate = false

        val ringMultipliers = floatArrayOf(1.85f, 2.55f)
        val anglesCount = 16
        for (mult in ringMultipliers) {
            val dist = max(r + 3f, r * mult)
            for (aIdx in 0 until anglesCount) {
                val theta = (2.0 * PI * aIdx) / anglesCount
                val candX = (clampedCx + cos(theta) * dist).roundToInt()
                val candY = (clampedCy + sin(theta) * dist).roundToInt()
                if (candX - r < 1 || candX + r >= w - 1 || candY - r < 1 || candY + r >= h - 1) {
                    continue
                }

                // Evaluate candidate color similarity to target perimeter + low internal edge energy
                var sumR = 0.0
                var sumG = 0.0
                var sumB = 0.0
                var edgeEnergy = 0.0
                var sampleCount = 0

                val step = max(1, r / 4)
                for (dy in -r..r step step) {
                    val sy = candY + dy
                    val sRow = sy * w
                    for (dx in -r..r step step) {
                        if (dx * dx + dy * dy > innerR2) continue
                        val sx = candX + dx
                        val c = pixels[sRow + sx]
                        val cr = (c shr 16) and 0xFF
                        val cg = (c shr 8) and 0xFF
                        val cb = c and 0xFF
                        sumR += cr
                        sumG += cg
                        sumB += cb

                        val cRight = pixels[sRow + sx + 1]
                        val cDown = pixels[sRow + w + sx]
                        val grad = abs(cr - ((cRight shr 16) and 0xFF)) +
                            abs(cg - ((cRight shr 8) and 0xFF)) +
                            abs(cr - ((cDown shr 16) and 0xFF)) +
                            abs(cg - ((cDown shr 8) and 0xFF))
                        edgeEnergy += grad
                        sampleCount++
                    }
                }
                if (sampleCount == 0) continue
                val dMeanR = (sumR / sampleCount).toFloat()
                val dMeanG = (sumG / sampleCount).toFloat()
                val dMeanB = (sumB / sampleCount).toFloat()
                val colorDiff = abs(dMeanR - tMeanR) + abs(dMeanG - tMeanG) + abs(dMeanB - tMeanB)
                val avgEdge = (edgeEnergy / sampleCount).toFloat()

                // Heavily penalize high-edge structures (brows, lashes, lips, hair)
                val score = colorDiff * 1.15f + avgEdge * 2.4f
                if (score < bestScore) {
                    bestScore = score
                    bestDonorX = candX
                    bestDonorY = candY
                    foundCandidate = true
                }
            }
        }

        if (!foundCandidate) return

        // Compute donor patch mean RGB for frequency separation
        var donorSumR = 0.0
        var donorSumG = 0.0
        var donorSumB = 0.0
        var donorCount = 0
        for (dy in -r..r) {
            val sy = bestDonorY + dy
            val sRow = sy * w
            for (dx in -r..r) {
                if (dx * dx + dy * dy > innerR2) continue
                val c = pixels[sRow + bestDonorX + dx]
                donorSumR += (c shr 16) and 0xFF
                donorSumG += (c shr 8) and 0xFF
                donorSumB += c and 0xFF
                donorCount++
            }
        }
        if (donorCount == 0) return
        val dMeanR = (donorSumR / donorCount).toFloat()
        val dMeanG = (donorSumG / donorCount).toFloat()
        val dMeanB = (donorSumB / donorCount).toFloat()

        // Snapshot target region before writing so overlapping coordinates never read mutated pixels
        val patchSpan = 2 * r + 1
        val origPatch = IntArray(patchSpan * patchSpan)
        for (dy in -r..r) {
            val py = clampedCy + dy
            val pRow = (dy + r) * patchSpan
            for (dx in -r..r) {
                val px = clampedCx + dx
                origPatch[pRow + (dx + r)] = pixels[py * w + px]
            }
        }

        val rFloat = r.toFloat()
        for (dy in -r..r) {
            val py = clampedCy + dy
            val sy = bestDonorY + dy
            val dstRow = py * w
            val srcRow = sy * w
            val patchRow = (dy + r) * patchSpan

            for (dx in -r..r) {
                val dist = hypot(dx.toFloat(), dy.toFloat())
                if (dist > rFloat) continue

                val px = clampedCx + dx
                val sx = bestDonorX + dx

                val origPx = origPatch[patchRow + (dx + r)]
                val a = (origPx ushr 24) and 0xFF
                if (a == 0) continue

                val origR = (origPx shr 16) and 0xFF
                val origG = (origPx shr 8) and 0xFF
                val origB = origPx and 0xFF

                val donorPx = pixels[srcRow + sx]
                val donorR = (donorPx shr 16) and 0xFF
                val donorG = (donorPx shr 8) and 0xFF
                val donorB = donorPx and 0xFF

                // Transfer donor high-frequency pore/grain texture onto target local skin tone
                val detailR = (donorR - dMeanR) * 0.85f
                val detailG = (donorG - dMeanG) * 0.85f
                val detailB = (donorB - dMeanB) * 0.85f

                val healedR = (tMeanR + detailR).coerceIn(0f, 255f)
                val healedG = (tMeanG + detailG).coerceIn(0f, 255f)
                val healedB = (tMeanB + detailB).coerceIn(0f, 255f)

                // Smooth C1 cosine radial blend
                val weight = (0.5f * (1f + cos(PI * dist / rFloat).toFloat())).coerceIn(0f, 1f)
                val inv = 1f - weight

                val outR = (origR * inv + healedR * weight).roundToInt().coerceIn(0, 255)
                val outG = (origG * inv + healedG * weight).roundToInt().coerceIn(0, 255)
                val outB = (origB * inv + healedB * weight).roundToInt().coerceIn(0, 255)
                pixels[dstRow + px] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }
    }

    private suspend fun detectFacesOnDevice(source: Bitmap): List<Face> {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_ALL)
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
        val spotRadius = (fw / 34).coerceIn(5, 22)
        val ringDist = (spotRadius * 1.9f).roundToInt().coerceAtLeast(7)
        val step = max(3, spotRadius / 2)

        val candidates = mutableListOf<BlemishCandidate>()

        val startY = max(ringDist + 2, box.top + (fh * 0.14f).toInt())
        val endY = min(h - ringDist - 3, box.bottom - (fh * 0.08f).toInt())
        val startX = max(ringDist + 2, box.left + (fw * 0.10f).toInt())
        val endX = min(w - ringDist - 3, box.right - (fw * 0.10f).toInt())

        for (y in startY..endY step step) {
            val ny = (y - cy) / ry
            val ny2 = ny * ny
            if (ny2 > 0.92f) continue
            val row = y * w

            for (x in startX..endX step step) {
                val nx = (x - cx) / rx
                if (nx * nx + ny2 > 0.92f) continue

                var isExcluded = false
                for (rect in exclusions) {
                    if (rect.contains(x.toFloat(), y.toFloat())) {
                        isExcluded = true
                        break
                    }
                }
                if (isExcluded) continue

                val c = pixels[row + x]
                val cr = (c shr 16) and 0xFF
                val cg = (c shr 8) and 0xFF
                val cb = c and 0xFF
                if (computeSkinProbability(cr, cg, cb) < 0.45f) continue

                val cLuma = 0.299f * cr + 0.587f * cg + 0.114f * cb
                val cRedness = cr - (cg + cb) * 0.5f

                // Sample 8 surrounding skin ring points at ringDist
                var ringLumaSum = 0f
                var ringRedSum = 0f
                var ringSkinCount = 0
                val offsets = arrayOf(
                    intArrayOf(ringDist, 0), intArrayOf(-ringDist, 0),
                    intArrayOf(0, ringDist), intArrayOf(0, -ringDist),
                    intArrayOf((ringDist * 0.7f).toInt(), (ringDist * 0.7f).toInt()),
                    intArrayOf(-(ringDist * 0.7f).toInt(), (ringDist * 0.7f).toInt()),
                    intArrayOf((ringDist * 0.7f).toInt(), -(ringDist * 0.7f).toInt()),
                    intArrayOf(-(ringDist * 0.7f).toInt(), -(ringDist * 0.7f).toInt())
                )
                for (off in offsets) {
                    val sx = x + off[0]
                    val sy = y + off[1]
                    val spx = pixels[sy * w + sx]
                    val sr = (spx shr 16) and 0xFF
                    val sg = (spx shr 8) and 0xFF
                    val sb = spx and 0xFF
                    if (computeSkinProbability(sr, sg, sb) >= 0.45f) {
                        ringLumaSum += 0.299f * sr + 0.587f * sg + 0.114f * sb
                        ringRedSum += sr - (sg + sb) * 0.5f
                        ringSkinCount++
                    }
                }
                if (ringSkinCount < 6) continue

                val meanRingLuma = ringLumaSum / ringSkinCount
                val meanRingRed = ringRedSum / ringSkinCount

                val lumaDip = meanRingLuma - cLuma
                val rednessSpike = cRedness - meanRingRed

                // Focal acne/blemish shows localized redness spike and/or focal luminance dip
                val anomalyScore = rednessSpike * 1.35f + lumaDip * 0.85f
                if (anomalyScore > 14.5f && (rednessSpike > 6.5f || lumaDip > 11f)) {
                    candidates.add(BlemishCandidate(x, y, spotRadius, anomalyScore))
                }
            }
        }

        // Non-maximum suppression so overlapping detections merge cleanly
        val sorted = candidates.sortedByDescending { it.score }
        val selected = mutableListOf<BlemishCandidate>()
        val minSeparation = spotRadius * 2.4f
        for (cand in sorted) {
            if (selected.size >= 16) break
            val tooClose = selected.any {
                hypot((cand.x - it.x).toFloat(), (cand.y - it.y).toFloat()) < minSeparation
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