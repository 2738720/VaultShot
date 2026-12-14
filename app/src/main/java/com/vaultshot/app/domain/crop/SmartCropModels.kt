package com.vaultshot.app.domain.crop

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class CropAspectRatioPreset(
    val label: String,
    val aspectRatio: Float?
) {
    FREE("Free", null),
    SQUARE_1_1("1:1", 1f),
    PORTRAIT_4_5("4:5", 4f / 5f),
    LANDSCAPE_16_9("16:9", 16f / 9f),
    STORY_9_16("9:16", 9f / 16f)
}

data class CropRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val area: Float get() = width * height
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f

    fun padded(padX: Float, padY: Float, bounds: CropRect = FULL): CropRect = CropRect(
        left = (left - padX).coerceIn(bounds.left, bounds.right),
        top = (top - padY).coerceIn(bounds.top, bounds.bottom),
        right = (right + padX).coerceIn(bounds.left, bounds.right),
        bottom = (bottom + padY).coerceIn(bounds.top, bounds.bottom)
    )

    fun unionWith(other: CropRect): CropRect = CropRect(
        left = min(left, other.left),
        top = min(top, other.top),
        right = max(right, other.right),
        bottom = max(bottom, other.bottom)
    ).clamped(FULL)

    fun clamped(bounds: CropRect = FULL): CropRect {
        val l = left.coerceIn(bounds.left, bounds.right)
        val t = top.coerceIn(bounds.top, bounds.bottom)
        val r = right.coerceIn(l, bounds.right)
        val b = bottom.coerceIn(t, bounds.bottom)
        return CropRect(l, t, r, b)
    }

    fun ensureMinSize(minSize: Float = MIN_CROP_FRACTION, bounds: CropRect = FULL): CropRect {
        var l = left
        var r = right
        var t = top
        var b = bottom
        if (r - l < minSize) {
            val mid = (l + r) * 0.5f
            l = (mid - minSize * 0.5f).coerceIn(bounds.left, (bounds.right - minSize).coerceAtLeast(bounds.left))
            r = (l + minSize).coerceAtMost(bounds.right)
        }
        if (b - t < minSize) {
            val mid = (t + b) * 0.5f
            t = (mid - minSize * 0.5f).coerceIn(bounds.top, (bounds.bottom - minSize).coerceAtLeast(bounds.top))
            b = (t + minSize).coerceAtMost(bounds.bottom)
        }
        return CropRect(l, t, r, b).clamped(bounds)
    }

    fun fitAspectAround(
        targetAspect: Float,
        imageAspect: Float,
        anchorX: Float = centerX,
        anchorY: Float = centerY,
        minSize: Float = MIN_CROP_FRACTION
    ): CropRect {
        if (targetAspect <= 0.01f || imageAspect <= 0.01f) return this
        val normRatio = (targetAspect / imageAspect).coerceIn(0.05f, 20f)
        val maxW: Float
        val maxH: Float
        if (normRatio >= 1f) {
            maxW = 1f
            maxH = (1f / normRatio).coerceIn(minSize, 1f)
        } else {
            maxH = 1f
            maxW = normRatio.coerceIn(minSize, 1f)
        }

        val currentArea = area.coerceIn(minSize * minSize, 1f)
        val targetScale = if (currentArea < 0.88f) {
            sqrt(currentArea / (maxW * maxH)).coerceIn(0.35f, 1f)
        } else {
            1f
        }

        val finalW = (maxW * targetScale).coerceIn(minSize.coerceAtMost(maxW), maxW)
        val finalH = (finalW / normRatio).coerceIn(minSize.coerceAtMost(maxH), maxH)

        val clampedAnchorX = anchorX.coerceIn(0f, 1f)
        val clampedAnchorY = anchorY.coerceIn(0f, 1f)
        val newLeft = (clampedAnchorX - finalW * 0.5f).coerceIn(0f, (1f - finalW).coerceAtLeast(0f))
        val newTop = (clampedAnchorY - finalH * 0.5f).coerceIn(0f, (1f - finalH).coerceAtLeast(0f))

        return CropRect(
            left = newLeft,
            top = newTop,
            right = (newLeft + finalW).coerceAtMost(1f),
            bottom = (newTop + finalH).coerceAtMost(1f)
        )
    }

    fun intersectionArea(other: CropRect): Float {
        val ix1 = max(left, other.left)
        val iy1 = max(top, other.top)
        val ix2 = min(right, other.right)
        val iy2 = min(bottom, other.bottom)
        val iw = (ix2 - ix1).coerceAtLeast(0f)
        val ih = (iy2 - iy1).coerceAtLeast(0f)
        return iw * ih
    }

    fun iou(other: CropRect): Float {
        val inter = intersectionArea(other)
        val unionArea = area + other.area - inter
        if (unionArea <= 1e-6f) return 0f
        return inter / unionArea
    }

    fun containsPoint(nx: Float, ny: Float): Boolean =
        nx in left..right && ny in top..bottom

    companion object {
        const val MIN_CROP_FRACTION = 0.10f
        val FULL = CropRect(0f, 0f, 1f, 1f)
    }
}

data class SmartCropOption(
    val id: String,
    val label: String,
    val rect: CropRect,
    val box0To1000: List<Int>
)

data class SmartCropAnalysis(
    val options: List<SmartCropOption>,
    val usedVisionAi: Boolean,
    val engineLabel: String,
    val fallbackNote: String? = null
) {
    val bestCrop: CropRect
        get() = options.firstOrNull()?.rect ?: CropRect.FULL

    val bestLabel: String
        get() = options.firstOrNull()?.label ?: "Full Frame"
}