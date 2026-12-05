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
 * Groups strict 100% byte-for-byte identical duplicates using identical fileSizeBytes + full SHA-256 content digest.
 * Perceptual / near-exact matching is intentionally disabled to guarantee zero false positives.
 * Auto-keeps the oldest original in each duplicate set.
 */
object DuplicateGroupFinder {

    fun findGroups(
        items: List<ScreenshotEntity>,
        @Suppress("UNUSED_PARAMETER")
        maxHammingDistance: Int = PerceptualHasher.DEFAULT_MAX_HAMMING_DISTANCE,
        exactContentHashes: Map<Long, String> = emptyMap()
    ): List<DuplicateGroup> {
        val eligible = items.filter { item ->
            !item.isLocked &&
                !item.isArchived &&
                !item.isTrashed &&
                item.fileSizeBytes > 0L &&
                !exactContentHashes[item.id].isNullOrBlank()
        }
        if (eligible.size < 2) return emptyList()

        val groupedBySizeAndSha = eligible.groupBy { item ->
            val sha = exactContentHashes.getValue(item.id).trim().lowercase()
            Triple(item.mediaType, item.fileSizeBytes, sha)
        }

        val result = groupedBySizeAndSha.values
            .filter { it.size >= 2 }
            .map { groupItems ->
                val orderedOldestFirst = groupItems.sortedWith(
                    compareBy<ScreenshotEntity> { it.capturedAtMillis }
                        .thenBy { it.id }
                )
                val oldestOriginal = orderedOldestFirst.first()
                DuplicateGroup(
                    id = "dup_${oldestOriginal.id}",
                    items = orderedOldestFirst,
                    bestItemId = oldestOriginal.id,
                    isExactMatch = true
                )
            }

        return result.sortedWith(
            compareByDescending<DuplicateGroup> { it.reclaimableBytes }
                .thenByDescending { it.items.size }
        )
    }
}
