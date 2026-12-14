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
import kotlin.math.sqrt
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
        val stepPx = max(1.5f, radiusPx * 0.30f)

        val strokeCenters = buildList {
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
        healStrokeRegionInPlace(pixels, w, h, listOf(cx.toFloat() to cy.toFloat()), radiusPx)
    }

    /**
     * Heals an entire tap or stroke as one unified region using:
     * 1. Least-squares 2D planar lighting interpolation from the surrounding healthy skin ring
     *    (prevents flat blotches across curved cheek/forehead lighting gradients).
     * 2. Texture-matched exemplar patch cloning that matches surrounding pore/grain variance
     *    while avoiding hard structural edges (eyebrows, nostrils, lips, hair).
     * 3. Full-opacity core (0..60% radius) with smoothstep feathering (60%..100% radius) so
     *    blemishes disappear in one pass without muddy translucency.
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
        val ringThickness = max(3, (r * 0.45f).roundToInt())
        val outerR = r + ringThickness
        val outerRFloat = outerR.toFloat()

        // Compute stroke bounding box expanded by outerR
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

        val x0 = max(1, (minCenterX - outerRFloat).toInt())
        val y0 = max(1, (minCenterY - outerRFloat).toInt())
        val x1 = min(w - 2, (maxCenterX + outerRFloat).roundToInt())
        val y1 = min(h - 2, (maxCenterY + outerRFloat).roundToInt())
        val boxW = x1 - x0 + 1
        val boxH = y1 - y0 + 1
        if (boxW <= 2 || boxH <= 2) return

        // Snapshot original pixels in the bounding box so reads never see mutated pixels
        val origBox = IntArray(boxW * boxH)
        for (by in 0 until boxH) {
            val srcOffset = (y0 + by) * w + x0
            val dstOffset = by * boxW
            System.arraycopy(pixels, srcOffset, origBox, dstOffset, boxW)
        }

        // Compute distance to nearest stroke center for every pixel in the bounding box
        val distGrid = FloatArray(boxW * boxH)
        val nearestIdxGrid = IntArray(boxW * boxH)
        for (by in 0 until boxH) {
            val py = (y0 + by).toFloat()
            val rowOffset = by * boxW
            for (bx in 0 until boxW) {
                val px = (x0 + bx).toFloat()
                var minDistSq = Float.MAX_VALUE
                var bestIdx = 0
                for (i in centers.indices) {
                    val c = centers[i]
                    val dx = px - c.first
                    val dy = py - c.second
                    val d2 = dx * dx + dy * dy
                    if (d2 < minDistSq) {
                        minDistSq = d2
                        bestIdx = i
                    }
                }
                distGrid[rowOffset + bx] = sqrt(minDistSq)
                nearestIdxGrid[rowOffset + bx] = bestIdx
            }
        }

        // Gather healthy perimeter ring samples (r < dist <= outerR) for planar lighting fit & texture stats
        val refX = (minCenterX + maxCenterX) * 0.5f
        val refY = (minCenterY + maxCenterY) * 0.5f

        var sN = 0.0
        var sX = 0.0
        var sY = 0.0
        var sXX = 0.0
        var sYY = 0.0
        var sXY = 0.0

        var sR = 0.0
        var sXR = 0.0
        var sYR = 0.0

        var sG = 0.0
        var sXG = 0.0
        var sYG = 0.0

        var sB = 0.0
        var sXB = 0.0
        var sYB = 0.0

        var sLuma = 0.0
        var sLumaSq = 0.0

        for (by in 0 until boxH) {
            val py = y0 + by
            val dy = (py - refY).toDouble()
            val rowOffset = by * boxW
            for (bx in 0 until boxW) {
                val d = distGrid[rowOffset + bx]
                if (d <= rFloat || d > outerRFloat) continue

                val c = origBox[rowOffset + bx]
                if (((c ushr 24) and 0xFF) == 0) continue

                val cr = ((c shr 16) and 0xFF).toDouble()
                val cg = ((c shr 8) and 0xFF).toDouble()
                val cb = (c and 0xFF).toDouble()
                val px = x0 + bx
                val dx = (px - refX).toDouble()

                sN += 1.0
                sX += dx
                sY += dy
                sXX += dx * dx
                sYY += dy * dy
                sXY += dx * dy

                sR += cr
                sXR += dx * cr
                sYR += dy * cr

                sG += cg
                sXG += dx * cg
                sYG += dy * cg

                sB += cb
                sXB += dx * cb
                sYB += dy * cb

                val luma = 0.299 * cr + 0.587 * cg + 0.114 * cb
                sLuma += luma
                sLumaSq += luma * luma
            }
        }

        if (sN < 6.0) return

        val meanRingR = (sR / sN).toFloat()
        val meanRingG = (sG / sN).toFloat()
        val meanRingB = (sB / sN).toFloat()
        val meanRingLuma = sLuma / sN
        val targetTextureStd = sqrt(max(0.0, (sLumaSq / sN) - (meanRingLuma * meanRingLuma))).toFloat()

        // Solve 3x3 normal equations for planar color field: C(dx, dy) = a*dx + b*dy + c
        val planeR = solveColorPlane(sN, sX, sY, sXX, sYY, sXY, sR, sXR, sYR, meanRingR)
        val planeG = solveColorPlane(sN, sX, sY, sXX, sYY, sXY, sG, sXG, sYG, meanRingG)
        val planeB = solveColorPlane(sN, sX, sY, sXX, sYY, sXY, sB, sXB, sYB, meanRingB)

        // Find the best texture-matched donor offset around the stroke center
        val centerXInt = refX.roundToInt().coerceIn(r + 1, w - 2 - r)
        val centerYInt = refY.roundToInt().coerceIn(r + 1, h - 2 - r)
        val (donorOffsetX, donorOffsetY) = findBestTextureDonorOffset(
            pixels = pixels,
            w = w,
            h = h,
            anchorX = centerXInt,
            anchorY = centerYInt,
            sampleRadius = r,
            targetR = meanRingR,
            targetG = meanRingG,
            targetB = meanRingB,
            targetTextureStd = targetTextureStd
        )

        // Sample donor patch local low-frequency baseline so only pure high-frequency texture transfers
        val donorBlurRadius = max(2, r / 3)

        // Blend healed texture + planar lighting into the stroke mask
        for (by in 0 until boxH) {
            val py = y0 + by
            val dy = py - refY
            val rowOffset = by * boxW
            val dstRow = py * w

            for (bx in 0 until boxW) {
                val dist = distGrid[rowOffset + bx]
                if (dist > rFloat) continue

                val origPx = origBox[rowOffset + bx]
                val a = (origPx ushr 24) and 0xFF
                if (a == 0) continue

                val px = x0 + bx
                val dx = px - refX

                // Planar target skin color at (px, py)
                val baseR = (planeR[0] * dx + planeR[1] * dy + planeR[2]).coerceIn(0f, 255f)
                val baseG = (planeG[0] * dx + planeG[1] * dy + planeG[2]).coerceIn(0f, 255f)
                val baseB = (planeB[0] * dx + planeB[1] * dy + planeB[2]).coerceIn(0f, 255f)

                // Map pixel to donor coordinates (wrapping safely within image bounds)
                val sx = (px + donorOffsetX).coerceIn(1, w - 2)
                val sy = (py + donorOffsetY).coerceIn(1, h - 2)
                val donorPx = pixels[sy * w + sx]
                val donorR = (donorPx shr 16) and 0xFF
                val donorG = (donorPx shr 8) and 0xFF
                val donorB = donorPx and 0xFF

                // Extract pure high-frequency pore/grain residual from donor neighborhood
                val localMean = sampleLocalMeanRgb(pixels, w, h, sx, sy, donorBlurRadius)
                val detailR = donorR - localMean[0]
                val detailG = donorG - localMean[1]
                val detailB = donorB - localMean[2]

                val healedR = (baseR + detailR).coerceIn(0f, 255f)
                val healedG = (baseG + detailG).coerceIn(0f, 255f)
                val healedB = (baseB + detailB).coerceIn(0f, 255f)

                // 100% coverage inside inner 60% radius; smoothstep feather across outer 40%
                val normDist = (dist / rFloat).coerceIn(0f, 1f)
                val weight = if (normDist <= 0.60f) {
                    1f
                } else {
                    val t = ((normDist - 0.60f) / 0.40f).coerceIn(0f, 1f)
                    1f - (t * t * (3f - 2f * t))
                }
                val inv = 1f - weight

                val origR = (origPx shr 16) and 0xFF
                val origG = (origPx shr 8) and 0xFF
                val origB = origPx and 0xFF

                val outR = (origR * inv + healedR * weight).roundToInt().coerceIn(0, 255)
                val outG = (origG * inv + healedG * weight).roundToInt().coerceIn(0, 255)
                val outB = (origB * inv + healedB * weight).roundToInt().coerceIn(0, 255)
                pixels[dstRow + px] = (a shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }
    }

    /**
     * Solves [sXX sXY sX; sXY sYY sY; sX sY sN] * [a; b; c] = [sXR; sYR; sR] with ridge regularization
     * so collinear strokes fall back smoothly to the mean ring color.
     */
    private fun solveColorPlane(
        sN: Double,
        sX: Double,
        sY: Double,
        sXX: Double,
        sYY: Double,
        sXY: Double,
        sC: Double,
        sXC: Double,
        sYC: Double,
        fallbackMean: Float
    ): FloatArray {
        val reg = 25.0
        val a00 = sXX + reg
        val a01 = sXY
        val a02 = sX
        val a11 = sYY + reg
        val a12 = sY
        val a22 = sN

        val det = a00 * (a11 * a22 - a12 * a12) -
            a01 * (a01 * a22 - a12 * a02) +
            a02 * (a01 * a12 - a11 * a02)

        if (abs(det) < 1e-4) {
            return floatArrayOf(0f, 0f, fallbackMean)
        }

        val invDet = 1.0 / det
        val a = invDet * (
            sXC * (a11 * a22 - a12 * a12) -
                a01 * (sYC * a22 - a12 * sC) +
                a02 * (sYC * a12 - a11 * sC)
            )
        val b = invDet * (
            a00 * (sYC * a22 - a12 * sC) -
                sXC * (a01 * a22 - a12 * a02) +
                a02 * (a01 * sC - sYC * a02)
            )
        val c = invDet * (
            a00 * (a11 * sC - sYC * a12) -
                a01 * (a01 * sC - sYC * a02) +
                sXC * (a01 * a12 - a11 * a02)
            )

        // Clamp slope so extreme lighting outliers cannot overshoot
        val maxSlope = 1.25f
        return floatArrayOf(
            a.toFloat().coerceIn(-maxSlope, maxSlope),
            b.toFloat().coerceIn(-maxSlope, maxSlope),
            c.toFloat().coerceIn(0f, 255f)
        )
    }

    /**
     * Searches 48 candidate donor locations around the anchor and selects the patch whose
     * skin tone and pore/grain standard deviation best match the target perimeter ring,
     * while rejecting sharp structural edges (brows, lashes, nostrils, lips, hair).
     */
    private fun findBestTextureDonorOffset(
        pixels: IntArray,
        w: Int,
        h: Int,
        anchorX: Int,
        anchorY: Int,
        sampleRadius: Int,
        targetR: Float,
        targetG: Float,
        targetB: Float,
        targetTextureStd: Float
    ): Pair<Int, Int> {
        val r = sampleRadius.coerceIn(3, min(w, h) / 5)
        val r2 = r * r
        val ringMultipliers = floatArrayOf(1.65f, 2.25f, 2.95f)
        val anglesCount = 16

        var bestOffsetX = 0
        var bestOffsetY = 0
        var bestScore = Float.MAX_VALUE

        for (mult in ringMultipliers) {
            val dist = max(r + 3f, r * mult)
            for (aIdx in 0 until anglesCount) {
                val theta = (2.0 * PI * aIdx) / anglesCount
                val candX = (anchorX + cos(theta) * dist).roundToInt()
                val candY = (anchorY + sin(theta) * dist).roundToInt()
                if (candX - r < 1 || candX + r >= w - 1 || candY - r < 1 || candY + r >= h - 1) {
                    continue
                }

                var sumR = 0.0
                var sumG = 0.0
                var sumB = 0.0
                var sumLuma = 0.0
                var sumLumaSq = 0.0
                var maxGrad = 0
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
                        count++
                    }
                }
                if (count < 4) continue

                // Reject patches crossing hard facial features (hair, eyebrows, lip borders)
                if (maxGrad > 72) continue

                val dMeanR = (sumR / count).toFloat()
                val dMeanG = (sumG / count).toFloat()
                val dMeanB = (sumB / count).toFloat()
                val dMeanLuma = sumLuma / count
                val dStd = sqrt(max(0.0, (sumLumaSq / count) - (dMeanLuma * dMeanLuma))).toFloat()

                val colorDiff = abs(dMeanR - targetR) + abs(dMeanG - targetG) + abs(dMeanB - targetB)
                val textureDiff = abs(dStd - targetTextureStd)
                val score = colorDiff * 1.1f + textureDiff * 2.2f + (maxGrad * 0.25f)

                if (score < bestScore) {
                    bestScore = score
                    bestOffsetX = candX - anchorX
                    bestOffsetY = candY - anchorY
                }
            }
        }

        return bestOffsetX to bestOffsetY
    }

    private fun sampleLocalMeanRgb(
        pixels: IntArray,
        w: Int,
        h: Int,
        cx: Int,
        cy: Int,
        radius: Int
    ): FloatArray {
        val yMin = max(0, cy - radius)
        val yMax = min(h - 1, cy + radius)
        val xMin = max(0, cx - radius)
        val xMax = min(w - 1, cx + radius)

        var sumR = 0
        var sumG = 0
        var sumB = 0
        var count = 0
        for (y in yMin..yMax) {
            val row = y * w
            for (x in xMin..xMax) {
                val c = pixels[row + x]
                sumR += (c shr 16) and 0xFF
                sumG += (c shr 8) and 0xFF
                sumB += c and 0xFF
                count++
            }
        }
        if (count == 0) return floatArrayOf(0f, 0f, 0f)
        val inv = 1f / count
        return floatArrayOf(sumR * inv, sumG * inv, sumB * inv)
    }

    private suspend fun detectFacesOnDevice(source: Bitmap): List<Face> {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceLandmark.LANDMARK_MODE_ALL)
            .setContourMode(FaceContour.CONTOUR_MODE_ALL)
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

                val anomalyScore = rednessSpike * 1.35f + lumaDip * 0.85f
                if (anomalyScore > 14.5f && (rednessSpike > 6.5f || lumaDip > 11f)) {
                    candidates.add(BlemishCandidate(x, y, spotRadius, anomalyScore))
                }
            }
        }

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
