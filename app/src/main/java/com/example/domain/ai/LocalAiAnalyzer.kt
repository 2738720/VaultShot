package com.example.domain.ai

import com.example.data.model.ScreenshotCategory
import java.io.File
import kotlinx.coroutines.flow.StateFlow

enum class ModelStatus {
    NOT_INSTALLED,
    INITIALIZING,
    READY,
    ERROR
}

data class AiAnalysisResult(
    val summary: String,
    val category: ScreenshotCategory,
    val tags: List<String>,
    val expirationDateMillis: Long?,
    val expirationLabel: String?,
    val analyzedByLlm: Boolean
)

interface LocalAiAnalyzer {
    val modelStatus: StateFlow<ModelStatus>
    val loadedModelName: StateFlow<String?>
    val statusMessage: StateFlow<String?>
    val isEngineActiveInMemory: StateFlow<Boolean>
    val isLowRamModeEnabled: StateFlow<Boolean>

    suspend fun setLowRamMode(enabled: Boolean)
    suspend fun loadModel(modelFile: File): Result<Unit>
    suspend fun registerInstalledModel(modelFile: File)
    suspend fun releaseEngine()
    suspend fun unloadModel()

    suspend fun analyze(
        ocrText: String,
        displayName: String,
        capturedAtMillis: Long
    ): AiAnalysisResult

    suspend fun generateText(
        systemInstruction: String,
        prompt: String
    ): String?
}
