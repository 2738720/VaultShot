package com.example.domain.models

import java.util.Locale

enum class LocalModelKind {
    LLM,
    INPAINTING
}

data class LocalModelSpec(
    val id: String,
    val displayName: String,
    val shortName: String,
    val tierTag: String,
    val repoId: String,
    val sizeLabel: String,
    val expectedBytes: Long,
    val minRamGb: Int,
    val ramRequirementLabel: String,
    val fileName: String,
    val downloadUrl: String,
    val description: String,
    val bestFor4GbRam: Boolean = false,
    val kind: LocalModelKind = LocalModelKind.LLM
)

object ModelCatalog {

    val LFM25_450M = LocalModelSpec(
        id = "lfm25_450m",
        displayName = "LFM2.5 450M — Ultra-Light",
        shortName = "LFM2.5 450M",
        tierTag = "Ultra-Light",
        repoId = "litert-community/LFM2.5-VL-450M",
        sizeLabel = "~410 MB",
        expectedBytes = 410L * 1024L * 1024L,
        minRamGb = 3,
        ramRequirementLabel = "3–4 GB RAM • Fastest, lightest for budget phones",
        fileName = "LFM2.5-VL-450M-int4.litertlm",
        downloadUrl = "https://huggingface.co/litert-community/LFM2.5-VL-450M/resolve/main/LFM2.5-VL-450M_multi-prefill-seq_q4_ekv1280.litertlm",
        description = "Ultra-compact open-access INT4 model built for instant startup and cool CPU speeds on 3–4 GB budget phones.",
        bestFor4GbRam = true
    )

    val QWEN3_0_6B = LocalModelSpec(
        id = "qwen3_0_6b",
        displayName = "Qwen3 0.6B — Ultra-Light",
        shortName = "Qwen3 0.6B",
        tierTag = "Ultra-Light",
        repoId = "litert-community/Qwen3-0.6B",
        sizeLabel = "~328 MB",
        expectedBytes = 328L * 1024L * 1024L,
        minRamGb = 4,
        ramRequirementLabel = "4 GB+ RAM • Smallest download size",
        fileName = "Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm",
        downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm",
        description = "Lightweight on-device LLM tuned for fast screenshot summaries, tags, and deadline detection on 4 GB RAM phones.",
        bestFor4GbRam = true
    )

    val LFM25_1_2B = LocalModelSpec(
        id = "lfm25_1_2b",
        displayName = "LFM2.5 1.2B Instruct — Fast CPU",
        shortName = "LFM2.5 1.2B",
        tierTag = "Fast CPU",
        repoId = "litert-community/LFM2.5-1.2B-Instruct",
        sizeLabel = "~736 MB",
        expectedBytes = 736L * 1024L * 1024L,
        minRamGb = 4,
        ramRequirementLabel = "4–6 GB RAM • Optimized for fast CPU decode",
        fileName = "LFM2.5-1.2B-Instruct-int4.litertlm",
        downloadUrl = "https://huggingface.co/litert-community/LFM2.5-1.2B-Instruct/resolve/main/LFM2.5-1.2B-Instruct_multi-prefill-seq_q4_ekv1280.litertlm",
        description = "Hybrid architecture optimized for rapid on-device CPU decoding and crisp Ask This Image answers."
    )

    val QWEN3_1_7B = LocalModelSpec(
        id = "qwen3_1_7b",
        displayName = "Qwen3 1.7B — Balanced",
        shortName = "Qwen3 1.7B",
        tierTag = "Balanced",
        repoId = "litert-community/Qwen3-1.7B",
        sizeLabel = "~932 MB",
        expectedBytes = 932L * 1024L * 1024L,
        minRamGb = 6,
        ramRequirementLabel = "6 GB+ RAM • Better summaries & detail",
        fileName = "Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
        downloadUrl = "https://huggingface.co/litert-community/Qwen3-1.7B/resolve/main/Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
        description = "Balanced on-device model offering richer plain-English summaries and stronger extraction accuracy."
    )

    val GEMMA4_E2B = LocalModelSpec(
        id = "gemma4_e2b",
        displayName = "Gemma 4 E2B — Smart",
        shortName = "Gemma 4 E2B",
        tierTag = "Smart",
        repoId = "litert-community/gemma-4-E2B-it-litert-lm",
        sizeLabel = "~1.5 GB",
        expectedBytes = (1.5 * 1024.0 * 1024.0 * 1024.0).toLong(),
        minRamGb = 6,
        ramRequirementLabel = "6–8 GB RAM • Strong local reasoning & Q&A",
        fileName = "gemma-4-E2B-it-int4.litertlm",
        downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
        description = "Smart instruction-tuned Gemma 4 model with high-quality comprehension for documents, receipts, and Q&A."
    )

    val QWEN3_4B = LocalModelSpec(
        id = "qwen3_4b",
        displayName = "Qwen3 4B — High Accuracy",
        shortName = "Qwen3 4B",
        tierTag = "High Accuracy",
        repoId = "litert-community/Qwen3-4B",
        sizeLabel = "~2.5 GB",
        expectedBytes = (2.5 * 1024.0 * 1024.0 * 1024.0).toLong(),
        minRamGb = 10,
        ramRequirementLabel = "10 GB+ RAM • Flagship phones only",
        fileName = "qwen3_4b_mixed_int4.litertlm",
        downloadUrl = "https://huggingface.co/litert-community/Qwen3-4B/resolve/main/qwen3_4b_mixed_int4.litertlm",
        description = "Highest-accuracy local model for nuanced extraction and complex receipts or documents on flagship devices."
    )

    val LAMA_DILATED_INPAINTING = LocalModelSpec(
        id = "lama_dilated_inpainting",
        displayName = "LaMa-Dilated Inpainting",
        shortName = "LaMa-Dilated",
        tierTag = "Photo Studio AI",
        repoId = "",
        sizeLabel = "~174 MB",
        expectedBytes = 174L * 1024L * 1024L,
        minRamGb = 4,
        ramRequirementLabel = "4 GB+ RAM • AI Retouch & Magic Eraser",
        fileName = "lama_dilated.tflite",
        downloadUrl = "https://huggingface.co/mlboydaisuke/LaMa-Dilated-LiteRT/resolve/main/lama_dilated.tflite",
        description = "100% offline LiteRT neural inpainting model powering seamless AI Retouch (blemish/acne removal) and Magic Eraser (object removal) in Pro Photo Studio.",
        bestFor4GbRam = true,
        kind = LocalModelKind.INPAINTING
    )

    val allModels: List<LocalModelSpec> = listOf(
        LFM25_450M,
        QWEN3_0_6B,
        LFM25_1_2B,
        QWEN3_1_7B,
        GEMMA4_E2B,
        QWEN3_4B
    )

    val visionModels: List<LocalModelSpec> = listOf(
        LAMA_DILATED_INPAINTING
    )

    val allCatalogModels: List<LocalModelSpec> = allModels + visionModels

    fun findById(id: String): LocalModelSpec? = allCatalogModels.firstOrNull { it.id == id }

    fun findByFileName(fileName: String?): LocalModelSpec? =
        if (fileName == null) null else allCatalogModels.firstOrNull { it.fileName == fileName }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val mb = bytes / (1024.0 * 1024.0)
        return when {
            mb >= 1024.0 -> String.format(Locale.US, "%.2f GB", mb / 1024.0)
            mb >= 100.0 -> String.format(Locale.US, "%.0f MB", mb)
            else -> String.format(Locale.US, "%.1f MB", mb)
        }
    }
}
