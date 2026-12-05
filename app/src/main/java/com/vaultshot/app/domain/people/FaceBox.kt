package com.vaultshot.app.domain.people

import android.graphics.Rect
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Resolution-independent bounding box normalized to [0f, 1f] coordinates relative to the
 * upright photo dimensions. Stored in Room as "left,top,right,bottom".
 */
data class NormalizedFaceBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float
        get() = (right - left).coerceAtLeast(0f)

    val height: Float
        get() = (bottom - top).coerceAtLeast(0f)

    val area: Float
        get() = width * height

    fun toStorageString(): String = String.format(
        Locale.US,
        "%.4f,%.4f,%.4f,%.4f",
        left.coerceIn(0f, 1f),
        top.coerceIn(0f, 1f),
        right.coerceIn(0f, 1f),
        bottom.coerceIn(0f, 1f)
    )

    fun toExpandedPixelRect(
        imageWidth: Int,
        imageHeight: Int,
        paddingFraction: Float = 0.15f
    ): Rect {
        val rawLeft = (left * imageWidth).toInt()
        val rawTop = (top * imageHeight).toInt()
        val rawRight = (right * imageWidth).toInt()
        val rawBottom = (bottom * imageHeight).toInt()

        val boxW = (rawRight - rawLeft).coerceAtLeast(1)
        val boxH = (rawBottom - rawTop).coerceAtLeast(1)
        val padX = (boxW * paddingFraction).toInt()
        val padY = (boxH * paddingFraction).toInt()

        val l = (rawLeft - padX).coerceIn(0, (imageWidth - 1).coerceAtLeast(0))
        val t = (rawTop - padY).coerceIn(0, (imageHeight - 1).coerceAtLeast(0))
        val r = (rawRight + padX).coerceIn(l + 1, imageWidth.coerceAtLeast(1))
        val b = (rawBottom + padY).coerceIn(t + 1, imageHeight.coerceAtLeast(1))
        return Rect(l, t, r, b)
    }

    fun iou(other: NormalizedFaceBox): Float {
        val interLeft = max(left, other.left)
        val interTop = max(top, other.top)
        val interRight = min(right, other.right)
        val interBottom = min(bottom, other.bottom)
        val interW = (interRight - interLeft).coerceAtLeast(0f)
        val interH = (interBottom - interTop).coerceAtLeast(0f)
        val interArea = interW * interH
        if (interArea <= 0f) return 0f
        val unionArea = area + other.area - interArea
        return if (unionArea > 0f) interArea / unionArea else 0f
    }

    fun containmentRatioOf(inner: NormalizedFaceBox): Float {
        if (inner.area <= 0f) return 0f
        val interLeft = max(left, inner.left)
        val interTop = max(top, inner.top)
        val interRight = min(right, inner.right)
        val interBottom = min(bottom, inner.bottom)
        val interW = (interRight - interLeft).coerceAtLeast(0f)
        val interH = (interBottom - interTop).coerceAtLeast(0f)
        return (interW * interH) / inner.area
    }

    companion object {
        fun fromPixelRect(rect: Rect, imageWidth: Int, imageHeight: Int): NormalizedFaceBox? {
            if (imageWidth <= 0 || imageHeight <= 0) return null
            val l = (rect.left.toFloat() / imageWidth).coerceIn(0f, 1f)
            val t = (rect.top.toFloat() / imageHeight).coerceIn(0f, 1f)
            val r = (rect.right.toFloat() / imageWidth).coerceIn(0f, 1f)
            val b = (rect.bottom.toFloat() / imageHeight).coerceIn(0f, 1f)
            if (r <= l || b <= t) return null
            return NormalizedFaceBox(left = l, top = t, right = r, bottom = b)
        }

        fun fromStorageString(raw: String): NormalizedFaceBox? {
            val parts = raw.split(",").mapNotNull { it.trim().toFloatOrNull() }
            if (parts.size != 4) return null
            val (l, t, r, b) = parts
            if (r <= l || b <= t) return null
            return NormalizedFaceBox(
                left = l.coerceIn(0f, 1f),
                top = t.coerceIn(0f, 1f),
                right = r.coerceIn(0f, 1f),
                bottom = b.coerceIn(0f, 1f)
            )
        }
    }
}
