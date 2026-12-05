package com.vaultshot.app.domain.crop

import kotlin.math.max
import kotlin.math.min

enum class SmartCropMode {
    AUTO,
    CIRCLE
}

enum class RegionSource {
    OBJECT,
    TEXT,
    BARCODE,
    FRAME
}

/**
 * Normalized crop rectangle with coordinates in [0f..1f] relative to the image size.
 */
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

    fun union(other: CropRect): CropRect = CropRect(
        left = min(left, other.left),
        top = min(top, other.top),
        right = max(right, other.right),
        bottom = max(bottom, other.bottom)
    )

    fun padded(padX: Float, padY: Float, bounds: CropRect = FULL): CropRect = CropRect(
        left = (left - padX).coerceIn(bounds.left, bounds.right),
        top = (top - padY).coerceIn(bounds.top, bounds.bottom),
        right = (right + padX).coerceIn(bounds.left, bounds.right),
        bottom = (bottom + padY).coerceIn(bounds.top, bounds.bottom)
    )

    fun clamped(bounds: CropRect = FULL): CropRect {
        val l = left.coerceIn(bounds.left, bounds.right)
        val t = top.coerceIn(bounds.top, bounds.bottom)
        val r = right.coerceIn(l, bounds.right)
        val b = bottom.coerceIn(t, bounds.bottom)
        return CropRect(l, t, r, b)
    }

    fun ensureMinSize(minSize: Float = 0.08f, bounds: CropRect = FULL): CropRect {
        var l = left
        var r = right
        var t = top
        var b = bottom
        if (r - l < minSize) {
            val mid = (l + r) * 0.5f
            l = (mid - minSize * 0.5f).coerceIn(bounds.left, bounds.right - minSize)
            r = (l + minSize).coerceAtMost(bounds.right)
        }
        if (b - t < minSize) {
            val mid = (t + b) * 0.5f
            t = (mid - minSize * 0.5f).coerceIn(bounds.top, bounds.bottom - minSize)
            b = (t + minSize).coerceAtMost(bounds.bottom)
        }
        return CropRect(l, t, r, b).clamped(bounds)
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

    fun overlapFractionOfSelf(other: CropRect): Float {
        val selfArea = area
        if (selfArea <= 1e-6f) return 0f
        return intersectionArea(other) / selfArea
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
        val FULL = CropRect(0f, 0f, 1f, 1f)

        fun unionAll(rects: List<CropRect>): CropRect? {
            if (rects.isEmpty()) return null
            var acc = rects.first()
            for (i in 1 until rects.size) {
                acc = acc.union(rects[i])
            }
            return acc
        }
    }
}

data class DetectedRegion(
    val rect: CropRect,
    val source: RegionSource,
    val label: String = "",
    val text: String = ""
)

data class SmartCropAnalysis(
    val contentSafeBounds: CropRect,
    val objects: List<DetectedRegion>,
    val textBlocks: List<DetectedRegion>,
    val barcodes: List<DetectedRegion>,
    val frames: List<DetectedRegion>,
    val autoCropRect: CropRect,
    val autoBadgeLabel: String
) {
    val allRegions: List<DetectedRegion>
        get() = barcodes + objects + frames + textBlocks
}

data class LassoSnapResult(
    val rect: CropRect,
    val badgeLabel: String,
    val matchedCount: Int
)
