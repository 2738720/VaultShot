package com.vaultshot.app.ui.util

import android.graphics.Bitmap
import coil.size.Dimension
import coil.size.Size
import coil.transform.Transformation
import com.vaultshot.app.domain.people.NormalizedFaceBox
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Coil [Transformation] that extracts a crisp, square face- or pet-centered crop from a photo
 * using its stored [NormalizedFaceBox] coordinates with generous head/ear context padding.
 */
class FaceBoxCropTransformation(
    private val faceBoxRaw: String,
    private val paddingFraction: Float = 0.28f
) : Transformation {

    override val cacheKey: String = "face_box_crop_${faceBoxRaw}_$paddingFraction"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val imgW = input.width
        val imgH = input.height
        if (imgW <= 0 || imgH <= 0) return input

        val box = NormalizedFaceBox.fromStorageString(faceBoxRaw)
        val cropRect = if (box != null) {
            val boxLeft = box.left * imgW
            val boxTop = box.top * imgH
            val boxRight = box.right * imgW
            val boxBottom = box.bottom * imgH

            val centerX = (boxLeft + boxRight) * 0.5f
            val centerY = (boxTop + boxBottom) * 0.5f
            val boxW = (boxRight - boxLeft).coerceAtLeast(1f)
            val boxH = (boxBottom - boxTop).coerceAtLeast(1f)

            val maxSquare = min(imgW, imgH).toFloat()
            val desiredSide = (maxOf(boxW, boxH) * (1f + paddingFraction * 2f))
                .coerceIn(16f.coerceAtMost(maxSquare), maxSquare)

            val side = desiredSide.roundToInt().coerceIn(1, min(imgW, imgH))
            val left = (centerX - side * 0.5f).roundToInt().coerceIn(0, (imgW - side).coerceAtLeast(0))
            val top = (centerY - side * 0.5f).roundToInt().coerceIn(0, (imgH - side).coerceAtLeast(0))
            intArrayOf(left, top, side)
        } else {
            val side = min(imgW, imgH)
            val left = (imgW - side) / 2
            val top = (imgH - side) / 2
            intArrayOf(left, top, side)
        }

        val left = cropRect[0]
        val top = cropRect[1]
        val side = cropRect[2].coerceAtMost(min(imgW - left, imgH - top)).coerceAtLeast(1)

        val cropped = Bitmap.createBitmap(input, left, top, side, side)
        val targetW = (size.width as? Dimension.Pixels)?.px
        val targetH = (size.height as? Dimension.Pixels)?.px
        val targetSide = listOfNotNull(targetW, targetH).maxOrNull() ?: side

        return if (targetSide in 1 until side) {
            val scaled = Bitmap.createScaledBitmap(cropped, targetSide, targetSide, true)
            if (scaled !== cropped) {
                cropped.recycle()
            }
            scaled
        } else {
            cropped
        }
    }
}
