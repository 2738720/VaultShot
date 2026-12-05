package com.vaultshot.app.domain.ai

import com.vaultshot.app.data.model.ScreenshotCategory

data class AiAnalysisResult(
    val summary: String,
    val category: ScreenshotCategory,
    val tags: List<String>,
    val expirationDateMillis: Long?,
    val expirationLabel: String?,
    val analyzedByLlm: Boolean
)
