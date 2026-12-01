package com.example.domain.models

import java.util.Locale

enum class LocalModelKind {
    INPAINTING
}

data class LocalModelSpec(
    val id: String,
    val displayName: String,
    val shortName: String,
    val tierTag: String,
    val sizeLabel: String,
    val expectedBytes: Long,
    val ramRequirementLabel: String,
    val fileName: String,
    val downloadUrl: String,
    val description: String,
    val kind: LocalModelKind = LocalModelKind.INPAINTING
)

object ModelCatalog {

    val LAMA_DILATED_INPAINTING = LocalModelSpec(
        id = "lama_dilated_inpainting",
        displayName = "LaMa-Dilated Inpainting",
        shortName = "LaMa-Dilated",
        tierTag = "Photo Studio AI",
        sizeLabel = "~174 MB",
        expectedBytes = 174L * 1024L * 1024L,
        ramRequirementLabel = "4 GB+ RAM • AI Retouch & Magic Eraser",
        fileName = "lama_dilated.tflite",
        downloadUrl = "https://huggingface.co/mlboydaisuke/LaMa-Dilated-LiteRT/resolve/main/lama_dilated.tflite",
        description = "100% offline LiteRT neural inpainting model powering seamless AI Retouch (blemish/acne removal) and Magic Eraser (object removal) in Pro Photo Studio.",
        kind = LocalModelKind.INPAINTING
    )

    val visionModels: List<LocalModelSpec> = listOf(
        LAMA_DILATED_INPAINTING
    )

    val allCatalogModels: List<LocalModelSpec> = visionModels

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
