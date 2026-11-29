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

    /** Validates and registers a .litertlm model file, then releases RAM immediately. */
    suspend fun loadModel(modelFile: File): Result<Unit>

    /** Registers a previously verified .litertlm model on startup without allocating RAM until indexing runs. */
    suspend fun registerInstalledModel(modelFile: File)

    /** Closes the native LiteRT-LM Engine immediately to free RAM while keeping the model ready for next indexing run. */
    suspend fun releaseEngine()

    /** Fully unloads and unregisters the model. */
    suspend fun unloadModel()

    suspend fun analyze(
        ocrText: String,
        displayName: String,
        capturedAtMillis: Long
    ): AiAnalysisResult
}
