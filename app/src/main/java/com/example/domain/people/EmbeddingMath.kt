package com.example.domain.people

import com.example.data.local.PersonClusterEntity
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

data class ClusterCandidate(
    val id: Long,
    val type: String,
    val centroid: FloatArray,
    val photoCount: Int
)

data class ClusterMatch(
    val clusterId: Long,
    val similarity: Float
)

/**
 * Pure vector math and strict-threshold cosine similarity helpers for on-device
 * People & Pets embedding clustering.
 */
object EmbeddingMath {

    /**
     * Strict cosine similarity thresholds for L2-normalized MobileNetV3-Small embeddings.
     * Prioritizes precision so distinct people or pets are not merged into the same cluster.
     */
    const val PERSON_SIMILARITY_THRESHOLD = 0.80f
    const val PET_SIMILARITY_THRESHOLD = 0.78f

    fun thresholdForType(type: String): Float = when (type) {
        PersonClusterEntity.TYPE_PET -> PET_SIMILARITY_THRESHOLD
        else -> PERSON_SIMILARITY_THRESHOLD
    }

    fun floatArrayToBytes(values: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (v in values) {
            buffer.putFloat(v)
        }
        return buffer.array()
    }

    fun bytesToFloatArray(bytes: ByteArray): FloatArray {
        if (bytes.isEmpty() || bytes.size % 4 != 0) return FloatArray(0)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = bytes.size / 4
        return FloatArray(count) { buffer.float }
    }

    fun l2Normalize(vector: FloatArray): FloatArray {
        if (vector.isEmpty()) return FloatArray(0)
        var sumSq = 0.0
        for (v in vector) {
            sumSq += v.toDouble() * v.toDouble()
        }
        val norm = sqrt(sumSq)
        if (norm <= 1e-12) return vector.copyOf()
        val invNorm = (1.0 / norm).toFloat()
        return FloatArray(vector.size) { i -> vector[i] * invNorm }
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            val av = a[i].toDouble()
            val bv = b[i].toDouble()
            dot += av * bv
            normA += av * av
            normB += bv * bv
        }
        if (normA <= 1e-12 || normB <= 1e-12) return 0f
        return (dot / (sqrt(normA) * sqrt(normB))).toFloat().coerceIn(-1f, 1f)
    }

    /**
     * Computes an incremental weighted running mean centroid and L2-normalizes it so cosine
     * similarity comparisons remain unit-scaled as clusters grow.
     */
    fun updateRunningCentroid(
        currentCentroid: FloatArray,
        currentCount: Int,
        newEmbedding: FloatArray
    ): FloatArray {
        if (currentCentroid.isEmpty() || currentCentroid.size != newEmbedding.size || currentCount <= 0) {
            return l2Normalize(newEmbedding)
        }
        val normalizedNew = l2Normalize(newEmbedding)
        val weightOld = currentCount.toFloat()
        val invTotal = 1f / (currentCount + 1).toFloat()
        val merged = FloatArray(currentCentroid.size) { i ->
            (currentCentroid[i] * weightOld + normalizedNew[i]) * invTotal
        }
        return l2Normalize(merged)
    }

    /**
     * Finds the closest matching cluster of the same [type] whose cosine similarity with
     * [embedding] meets or exceeds [threshold], skipping any [excludedClusterIds] (for instance
     * clusters already assigned to a different face/pet in the same photo).
     */
    fun findBestMatchingCluster(
        embedding: FloatArray,
        type: String,
        candidates: List<ClusterCandidate>,
        threshold: Float = thresholdForType(type),
        excludedClusterIds: Set<Long> = emptySet()
    ): ClusterMatch? {
        if (embedding.isEmpty() || candidates.isEmpty()) return null
        var bestId = -1L
        var bestScore = Float.NEGATIVE_INFINITY

        for (candidate in candidates) {
            if (candidate.type != type) continue
            if (candidate.id in excludedClusterIds) continue
            if (candidate.centroid.size != embedding.size) continue
            val sim = cosineSimilarity(embedding, candidate.centroid)
            if (sim > bestScore) {
                bestScore = sim
                bestId = candidate.id
            }
        }

        return if (bestId >= 0L && bestScore >= threshold) {
            ClusterMatch(clusterId = bestId, similarity = bestScore)
        } else {
            null
        }
    }
}
