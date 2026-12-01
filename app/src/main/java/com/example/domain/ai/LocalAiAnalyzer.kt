package com.example.domain.ai

import com.example.data.model.ScreenshotCategory

data class AiAnalysisResult(
    val summary: String,
    val category: ScreenshotCategory,
    val tags: List<String>,
    val expirationDateMillis: Long?,
    val expirationLabel: String?,
    val analyzedByLlm: Boolean
)
