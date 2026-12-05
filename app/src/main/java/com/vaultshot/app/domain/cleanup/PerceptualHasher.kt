package com.vaultshot.app.domain.cleanup

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import com.vaultshot.app.data.local.ScreenshotEntity
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Lightweight 64-bit perceptual difference hash (dHash) and exact SHA-256 helper:
 * Scales an image down to a tiny 9x8 grayscale bitmap and compares adjacent
 * horizontal pixel brightness to generate a 64-bit fingerprint.
 */
object PerceptualHasher {

    private const val HASH_WIDTH = 9
    private const val HASH_HEIGHT = 8
    const val DEFAULT_MAX_HAMMING_DISTANCE = 4
    private const val MAX_ASPECT_RATIO_DIFF = 0.12f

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

    /**
     * Computes a SHA-256 content digest for exact byte-identical duplicate verification.
     */
    suspend fun computeSha256(context: Context, uriString: String): String? = withContext(Dispatchers.IO) {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return@withContext null
        runCatching {
            openStream(context, uri)?.use { input ->
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }
        }.getOrNull()
    }

    /**
     * Rejects degenerate flat/solid-color hashes (e.g., all-black/all-white screens)
     * that would falsely collide across unrelated screenshots.
     */
    fun isValidPerceptualHash(hash: Long?): Boolean {
        if (hash == null || hash == 0L || hash == -1L) return false
        val ones = java.lang.Long.bitCount(hash)
        return ones in 4..60
    }

    fun hasCompatibleAspectRatio(a: ScreenshotEntity, b: ScreenshotEntity): Boolean {
        if (a.width <= 0 || a.height <= 0 || b.width <= 0 || b.height <= 0) return true
        val ratioA = a.width.toFloat() / a.height.toFloat()
        val ratioB = b.width.toFloat() / b.height.toFloat()
        val maxRatio = max(ratioA, ratioB).coerceAtLeast(0.01f)
        return (abs(ratioA - ratioB) / maxRatio) <= MAX_ASPECT_RATIO_DIFF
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
 * Groups strict duplicates using:
 * 1. Exact file-size + SHA-256 content match (when provided), OR
 * 2. Valid 64-bit perceptual dHash with strict Hamming distance <= 4 bits and compatible aspect ratio.
 */
object DuplicateGroupFinder {

    fun findGroups(
        items: List<ScreenshotEntity>,
        maxHammingDistance: Int = PerceptualHasher.DEFAULT_MAX_HAMMING_DISTANCE,
        exactContentHashes: Map<Long, String> = emptyMap()
    ): List<DuplicateGroup> {
        val eligible = items.filter { item ->
            !item.isLocked && !item.isArchived && (
                PerceptualHasher.isValidPerceptualHash(item.perceptualHash) ||
                    !exactContentHashes[item.id].isNullOrBlank()
                )
        }
        if (eligible.size < 2) return emptyList()

        // Group images separately from videos so keyframes don't collide across media types
        val result = mutableListOf<DuplicateGroup>()
        eligible.groupBy { it.mediaType }.values.forEach { bucket ->
            result += clusterBucket(bucket, maxHammingDistance, exactContentHashes)
        }

        return result.sortedWith(
            compareByDescending<DuplicateGroup> { it.reclaimableBytes }
                .thenByDescending { it.items.size }
        )
    }

    private fun clusterBucket(
        bucket: List<ScreenshotEntity>,
        maxDistance: Int,
        exactContentHashes: Map<Long, String>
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

        val shaByIdx = Array<String?>(n) { exactContentHashes[bucket[it].id] }
        val hashByIdx = Array<Long?>(n) {
            val h = bucket[it].perceptualHash
            if (PerceptualHasher.isValidPerceptualHash(h)) h else null
        }

        for (i in 0 until n) {
            val itemI = bucket[i]
            val shaI = shaByIdx[i]
            val hashI = hashByIdx[i]
            for (j in (i + 1) until n) {
                val itemJ = bucket[j]
                val shaJ = shaByIdx[j]
                val exactMatch = !shaI.isNullOrBlank() &&
                    shaI == shaJ &&
                    itemI.fileSizeBytes > 0L &&
                    itemI.fileSizeBytes == itemJ.fileSizeBytes

                if (exactMatch) {
                    union(i, j)
                    continue
                }

                val hashJ = hashByIdx[j]
                if (hashI != null && hashJ != null &&
                    PerceptualHasher.hasCompatibleAspectRatio(itemI, itemJ) &&
                    PerceptualHasher.hammingDistance(hashI, hashJ) <= maxDistance
                ) {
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
            .mapNotNull { groupItems ->
                // Best (Keep): highest resolution first, then newest capture date, then largest file
                val best = groupItems.maxWith(
                    compareBy<ScreenshotEntity> { it.width.toLong() * it.height.toLong() }
                        .thenBy { it.capturedAtMillis }
                        .thenBy { it.fileSizeBytes }
                )

                // Guard against transitive drift: every kept member must strictly match the anchor
                val bestSha = exactContentHashes[best.id]
                val bestHash = best.perceptualHash?.takeIf { PerceptualHasher.isValidPerceptualHash(it) }
                val verifiedMembers = groupItems.filter { candidate ->
                    if (candidate.id == best.id) return@filter true
                    val candSha = exactContentHashes[candidate.id]
                    val isExact = !bestSha.isNullOrBlank() &&
                        bestSha == candSha &&
                        best.fileSizeBytes > 0L &&
                        best.fileSizeBytes == candidate.fileSizeBytes
                    if (isExact) return@filter true
                    val candHash = candidate.perceptualHash?.takeIf { PerceptualHasher.isValidPerceptualHash(it) }
                    bestHash != null &&
                        candHash != null &&
                        PerceptualHasher.hasCompatibleAspectRatio(best, candidate) &&
                        PerceptualHasher.hammingDistance(bestHash, candHash) <= maxDistance
                }

                if (verifiedMembers.size < 2) return@mapNotNull null

                val ordered = listOf(best) + verifiedMembers
                    .filter { it.id != best.id }
                    .sortedWith(
                        compareByDescending<ScreenshotEntity> { it.width.toLong() * it.height.toLong() }
                            .thenByDescending { it.capturedAtMillis }
                    )

                val allExactSha = !bestSha.isNullOrBlank() &&
                    ordered.all { exactContentHashes[it.id] == bestSha && it.fileSizeBytes == best.fileSizeBytes }
                val allExactHash = bestHash != null && ordered.all { it.perceptualHash == bestHash }

                DuplicateGroup(
                    id = "dup_${best.id}",
                    items = ordered,
                    bestItemId = best.id,
                    isExactMatch = allExactSha || allExactHash
                )
            }
    }
}
