package com.example.domain.models

import android.net.Uri
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

data class ResolvedModelArtifact(
    val downloadUrl: String,
    val remoteFileName: String,
    val sizeBytes: Long?
)

/**
 * Resolves the best CPU / INT4 .litertlm download URL dynamically via the Hugging Face repo API
 * (`https://huggingface.co/api/models/<repo>?blobs=true`) so catalog downloads never 404 when
 * community filenames change.
 */
object HuggingFaceModelResolver {

    private const val TAG = "HfModelResolver"

    private data class CandidateFile(
        val rfilename: String,
        val sizeBytes: Long?
    )

    fun resolveDownload(client: OkHttpClient, model: LocalModelSpec): ResolvedModelArtifact {
        if (model.repoId.isBlank()) {
            return ResolvedModelArtifact(
                downloadUrl = model.downloadUrl,
                remoteFileName = model.fileName,
                sizeBytes = model.expectedBytes
            )
        }

        val apiUrl = "https://huggingface.co/api/models/${model.repoId}?blobs=true"
        val resolved = runCatching {
            val request = Request.Builder()
                .url(apiUrl)
                .header("Accept", "application/json")
                .header("User-Agent", "VaultShot-Android/1.1")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "HF API HTTP ${response.code} for ${model.repoId}, using fallback URL")
                    return@use null
                }
                val bodyText = response.body?.string().orEmpty()
                if (bodyText.isBlank()) return@use null

                val root = JSONObject(bodyText)
                val siblings = root.optJSONArray("siblings") ?: return@use null
                val candidates = buildList {
                    for (i in 0 until siblings.length()) {
                        val obj = siblings.optJSONObject(i) ?: continue
                        val rfilename = obj.optString("rfilename", "").trim()
                        if (!rfilename.endsWith(".litertlm", ignoreCase = true)) continue
                        val directSize = obj.optLong("size", -1L).takeIf { it > 0L }
                        val lfsSize = obj.optJSONObject("lfs")?.optLong("size", -1L)?.takeIf { it > 0L }
                        add(CandidateFile(rfilename = rfilename, sizeBytes = directSize ?: lfsSize))
                    }
                }

                val best = pickBestCpuInt4Candidate(candidates) ?: return@use null
                val encodedPath = best.rfilename
                    .split("/")
                    .joinToString("/") { segment -> Uri.encode(segment) }
                ResolvedModelArtifact(
                    downloadUrl = "https://huggingface.co/${model.repoId}/resolve/main/$encodedPath",
                    remoteFileName = best.rfilename,
                    sizeBytes = best.sizeBytes
                )
            }
        }.onFailure { err ->
            Log.w(TAG, "HF API lookup failed for ${model.repoId}: ${err.message}")
        }.getOrNull()

        return resolved ?: ResolvedModelArtifact(
            downloadUrl = model.downloadUrl,
            remoteFileName = model.fileName,
            sizeBytes = model.expectedBytes
        )
    }

    private fun pickBestCpuInt4Candidate(candidates: List<CandidateFile>): CandidateFile? {
        if (candidates.isEmpty()) return null
        if (candidates.size == 1) return candidates.first()

        // Prefer non-NPU/non-Web/non-iOS-only files if generic/CPU files exist
        val compatible = candidates.filterNot { isHardwareLockedVariant(it.rfilename) }
            .ifEmpty { candidates }

        return compatible.minWith(
            compareBy<CandidateFile>(
                { scoreQuantizationAndBackend(it.rfilename) },
                { it.sizeBytes ?: Long.MAX_VALUE },
                { it.rfilename.lowercase() }
            )
        )
    }

    private fun isHardwareLockedVariant(name: String): Boolean {
        val lower = name.lowercase()
        return lower.contains("npu") ||
            lower.contains("qnn") ||
            lower.contains("qualcomm") ||
            lower.contains("mtk") ||
            lower.contains("mediatek") ||
            lower.contains("webgpu") ||
            lower.contains("web_") ||
            lower.contains("_web.") ||
            lower.contains("ios")
    }

    /**
     * Lower score = more preferred for budget-friendly on-device CPU inference.
     */
    private fun scoreQuantizationAndBackend(name: String): Int {
        val lower = name.lowercase()
        val isInt4 = lower.contains("int4") ||
            lower.contains("wi4") ||
            lower.contains("q4") ||
            lower.contains("4bit") ||
            lower.contains("4_bit")
        val isCpu = lower.contains("cpu")
        val isGpuOnly = lower.contains("gpu") && !isCpu
        val isInt8OrFp = lower.contains("int8") || lower.contains("q8") || lower.contains("fp16") || lower.contains("f16")

        return when {
            isCpu && isInt4 -> 0
            isInt4 && !isGpuOnly -> 1
            isCpu && !isInt8OrFp -> 2
            !isGpuOnly && !isInt8OrFp -> 3
            isInt4 -> 4
            !isGpuOnly -> 5
            else -> 6
        }
    }
}
