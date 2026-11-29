package com.example.domain.cleanup

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import com.example.data.local.ScreenshotEntity
import java.io.File
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Lightweight 64-bit perceptual difference hash (dHash):
 * Scales an image down to a tiny 9x8 grayscale bitmap and compares adjacent
 * horizontal pixel brightness to generate a 64-bit fingerprint.
 */
object PerceptualHasher {

    private const val HASH_WIDTH = 9
    private const val HASH_HEIGHT = 8
    const val DEFAULT_MAX_HAMMING_DISTANCE = 6

    fun computeDHash(bitmap: Bitmap): Long {
        val tiny = Bitmap.createScaledBitmap(bitmap, HASH_WIDTH, HASH_HEIGHT, true)
        return try {
            val pixels = IntArray(HASH_WIDTH * HASH_HEIGHT)
            tiny.getPixels(pixels, 0, HASH_WIDTH, 0, 0, HASH_WIDTH, HASH_HEIGHT)

            val gray = IntArray(HASH_WIDTH * HASH_HEIGHT)
            for (i in pixels.indices) {
                val p = pixels[i]
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                // Integer approximation of Rec.601 luma
                gray[i] = (r * 299 + g * 587 + b * 114) / 1000
            }

            var hash = 0L
            var bitIndex = 0
            for (y in 0 until HASH_HEIGHT) {
                val rowOffset = y * HASH_WIDTH
                for (x in 0 until (HASH_WIDTH - 1)) {
                    if (gray[rowOffset + x] < gray[rowOffset + x + 1]) {
                        hash = hash or (1L shl bitIndex)
                    }
                    bitIndex++
                }
            }
            hash
        } finally {
            if (tiny !== bitmap) {
                tiny.recycle()
            }
        }
    }

    suspend fun computeDHash(context: Context, uriString: String): Long? = withContext(Dispatchers.IO) {
        val bitmap = decodeTinySourceBitmap(context, uriString) ?: return@withContext null
        try {
            computeDHash(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    fun hammingDistance(hashA: Long, hashB: Long): Int =
        java.lang.Long.bitCount(hashA xor hashB)

    private fun decodeTinySourceBitmap(context: Context, uriString: String): Bitmap? {
        val uri = Uri.parse(uriString)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = if (uri.scheme == "file" && uri.path != null) {
                    ImageDecoder.createSource(File(uri.path!!))
                } else {
                    ImageDecoder.createSource(context.contentResolver, uri)
                }
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val maxSide = max(info.size.width, info.size.height).coerceAtLeast(1)
                    if (maxSide > 128) {
                        val scale = 128f / maxSide.toFloat()
                        decoder.setTargetSize(
                            (info.size.width * scale).toInt().coerceAtLeast(HASH_WIDTH),
                            (info.size.height * scale).toInt().coerceAtLeast(HASH_HEIGHT)
                        )
                    }
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                openStream(context, uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                val maxSide = max(bounds.outWidth, bounds.outHeight)
                var sample = 1
                while (maxSide / sample > 128) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                openStream(context, uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            }
        }.getOrNull()
    }

    private fun openStream(context: Context, uri: Uri) =
        if (uri.scheme == "file" && uri.path != null) {
            File(uri.path!!).inputStream()
        } else {
            context.contentResolver.openInputStream(uri)
        }
}

data class DuplicateGroup(
    val id: String,
    val items: List<ScreenshotEntity>,
    val bestItemId: Long,
    val isExactMatch: Boolean
) {
    val duplicateItems: List<ScreenshotEntity>
        get() = items.filter { it.id != bestItemId }

    val reclaimableBytes: Long
        get() = duplicateItems.sumOf { it.fileSizeBytes.coerceAtLeast(0L) }
}

/**
 * Groups exact and near-identical photos/screenshots whose 64-bit dHash Hamming
 * distance is <= [maxHammingDistance] (default 6) using Union-Find.
 */
object DuplicateGroupFinder {

    fun findGroups(
        items: List<ScreenshotEntity>,
        maxHammingDistance: Int = PerceptualHasher.DEFAULT_MAX_HAMMING_DISTANCE
    ): List<DuplicateGroup> {
        val hashed = items.filter { it.perceptualHash != null && !it.isLocked && !it.isArchived }
        if (hashed.size < 2) return emptyList()

        // Group images separately from videos so keyframes don't collide across media types
        val result = mutableListOf<DuplicateGroup>()
        hashed.groupBy { it.mediaType }.values.forEach { bucket ->
            result += clusterBucket(bucket, maxHammingDistance)
        }

        return result.sortedWith(
            compareByDescending<DuplicateGroup> { it.reclaimableBytes }
                .thenByDescending { it.items.size }
        )
    }

    private fun clusterBucket(
        bucket: List<ScreenshotEntity>,
        maxDistance: Int
    ): List<DuplicateGroup> {
        val n = bucket.size
        if (n < 2) return emptyList()

        val parent = IntArray(n) { it }
        fun find(x: Int): Int {
            var root = x
            while (parent[root] != root) {
                parent[root] = parent[parent[root]]
                root = parent[root]
            }
            return root
        }

        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[ra] = rb
        }

        val hashes = LongArray(n) { bucket[it].perceptualHash ?: 0L }
        for (i in 0 until n) {
            val hi = hashes[i]
            for (j in (i + 1) until n) {
                if (PerceptualHasher.hammingDistance(hi, hashes[j]) <= maxDistance) {
                    union(i, j)
                }
            }
        }

        val clusters = HashMap<Int, MutableList<ScreenshotEntity>>()
        for (i in 0 until n) {
            val root = find(i)
            clusters.getOrPut(root) { mutableListOf() }.add(bucket[i])
        }

        return clusters.values
            .filter { it.size >= 2 }
            .map { groupItems ->
                // Best (Keep): highest resolution first, then newest capture date, then largest file
                val best = groupItems.maxWith(
                    compareBy<ScreenshotEntity> { it.width.toLong() * it.height.toLong() }
                        .thenBy { it.capturedAtMillis }
                        .thenBy { it.fileSizeBytes }
                )

                val ordered = listOf(best) + groupItems
                    .filter { it.id != best.id }
                    .sortedWith(
                        compareByDescending<ScreenshotEntity> { it.width.toLong() * it.height.toLong() }
                            .thenByDescending { it.capturedAtMillis }
                    )

                val firstHash = ordered.first().perceptualHash
                val exact = firstHash != null && ordered.all { it.perceptualHash == firstHash }

                DuplicateGroup(
                    id = "dup_${best.id}",
                    items = ordered,
                    bestItemId = best.id,
                    isExactMatch = exact
                )
            }
    }
}
