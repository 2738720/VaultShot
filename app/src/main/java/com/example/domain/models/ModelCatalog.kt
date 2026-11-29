package com.example.domain.models

import java.util.Locale

data class LocalModelSpec(
    val id: String,
    val displayName: String,
    val shortName: String,
    val tierTag: String,
    val sizeLabel: String,
    val expectedBytes: Long,
    val minRamGb: Int,
    val ramRequirementLabel: String,
    val fileName: String,
    val downloadUrl: String,
    val description: String
)

object ModelCatalog {

    val QWEN3_0_6B = LocalModelSpec(
        id = "qwen3_0_6b",
        displayName = "Qwen3 0.6B — Fast & Light",
        shortName = "Qwen3 0.6B",
        tierTag = "Fast & Light",
        sizeLabel = "328 MB",
        expectedBytes = 328L * 1024L * 1024L,
        minRamGb = 4,
        ramRequirementLabel = "4 GB+ RAM • Best for budget phones",
        fileName = "Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm",
        downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm",
        description = "Lightweight on-device LLM tuned for fast screenshot summaries, tags, and deadline detection on 4 GB RAM phones."
    )

    val QWEN3_1_7B = LocalModelSpec(
        id = "qwen3_1_7b",
        displayName = "Qwen3 1.7B — Balanced",
        shortName = "Qwen3 1.7B",
        tierTag = "Balanced",
        sizeLabel = "932 MB",
        expectedBytes = 932L * 1024L * 1024L,
        minRamGb = 6,
        ramRequirementLabel = "6 GB+ RAM • Better summaries & detail",
        fileName = "Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
        downloadUrl = "https://huggingface.co/litert-community/Qwen3-1.7B/resolve/main/Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
        description = "Balanced on-device model offering richer plain-English summaries and stronger extraction accuracy."
    )

    val QWEN3_4B = LocalModelSpec(
        id = "qwen3_4b",
        displayName = "Qwen3 4B — Advanced",
        shortName = "Qwen3 4B",
        tierTag = "Advanced",
        sizeLabel = "2.5 GB",
        expectedBytes = (2.5 * 1024.0 * 1024.0 * 1024.0).toLong(),
        minRamGb = 10,
        ramRequirementLabel = "10 GB+ RAM • Flagship phones only",
        fileName = "qwen3_4b_mixed_int4.litertlm",
        downloadUrl = "https://huggingface.co/litert-community/Qwen3-4B/resolve/main/qwen3_4b_mixed_int4.litertlm",
        description = "Highest-capability local model for nuanced extraction and complex receipts or documents on flagship devices."
    )

    val allModels: List<LocalModelSpec> = listOf(
        QWEN3_0_6B,
        QWEN3_1_7B,
        QWEN3_4B
    )

    fun findById(id: String): LocalModelSpec? = allModels.firstOrNull { it.id == id }

    fun findByFileName(fileName: String?): LocalModelSpec? =
        if (fileName == null) null else allModels.firstOrNull { it.fileName == fileName }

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
