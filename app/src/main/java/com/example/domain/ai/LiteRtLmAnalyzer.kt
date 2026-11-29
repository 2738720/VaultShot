package com.example.domain.ai

import android.content.Context
import android.util.Log
import com.example.data.model.ScreenshotCategory
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class LiteRtLmAnalyzer(
    private val context: Context,
    private val fallback: HeuristicScreenshotAnalyzer = HeuristicScreenshotAnalyzer()
) : LocalAiAnalyzer {

    private val mutex = Mutex()
    private var engine: Engine? = null
    private var configuredModelFile: File? = null

    private val _modelStatus = MutableStateFlow(ModelStatus.NOT_INSTALLED)
    override val modelStatus: StateFlow<ModelStatus> = _modelStatus.asStateFlow()

    private val _loadedModelName = MutableStateFlow<String?>(null)
    override val loadedModelName: StateFlow<String?> = _loadedModelName.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(
        "Using fast on-device heuristic NLP. Import a .litertlm model to enable local LLM analysis."
    )
    override val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _isEngineActiveInMemory = MutableStateFlow(false)
    override val isEngineActiveInMemory: StateFlow<Boolean> = _isEngineActiveInMemory.asStateFlow()

    override suspend fun loadModel(modelFile: File): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!modelFile.exists() || !modelFile.isFile || modelFile.length() == 0L) {
                closeEngineLocked()
                configuredModelFile = null
                _modelStatus.value = ModelStatus.NOT_INSTALLED
                _loadedModelName.value = null
                _statusMessage.value = "Model file not found in internal storage."
                return@withLock Result.failure(IllegalArgumentException("Model file missing"))
            }

            _modelStatus.value = ModelStatus.INITIALIZING
            _statusMessage.value = "Verifying LiteRT-LM model on CPU backend…"

            return@withLock try {
                closeEngineLocked()
                // Probe on CPU and close immediately to avoid pinning weights in RAM while idle.
                val probeEngine = createAndInitializeCpuEngine(modelFile)
                probeEngine.close()

                configuredModelFile = modelFile
                _modelStatus.value = ModelStatus.READY
                _loadedModelName.value = modelFile.name
                _isEngineActiveInMemory.value = false
                _statusMessage.value = standbyMessage(modelFile)
                Result.success(Unit)
            } catch (e: Throwable) {
                Log.w(TAG, "LiteRT-LM initialization failed: ${e.message}", e)
                closeEngineLocked()
                configuredModelFile = null
                _modelStatus.value = ModelStatus.ERROR
                _loadedModelName.value = modelFile.name
                _statusMessage.value =
                    "Could not initialize ${modelFile.name}: ${e.message ?: "incompatible model"}. Falling back to local heuristics."
                Result.failure(e)
            }
        }
    }

    override suspend fun registerInstalledModel(modelFile: File) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!modelFile.exists() || !modelFile.isFile || modelFile.length() == 0L) {
                closeEngineLocked()
                configuredModelFile = null
                _modelStatus.value = ModelStatus.NOT_INSTALLED
                _loadedModelName.value = null
                return@withLock
            }
            configuredModelFile = modelFile
            _modelStatus.value = ModelStatus.READY
            _loadedModelName.value = modelFile.name
            _isEngineActiveInMemory.value = engine != null
            _statusMessage.value = standbyMessage(modelFile)
        }
    }

    override suspend fun releaseEngine() = withContext(Dispatchers.IO) {
        mutex.withLock {
            closeEngineLocked()
            val file = configuredModelFile
            if (file != null && file.exists() && _modelStatus.value == ModelStatus.READY) {
                _statusMessage.value = standbyMessage(file)
            }
        }
    }

    override suspend fun unloadModel() = withContext(Dispatchers.IO) {
        mutex.withLock {
            closeEngineLocked()
            configuredModelFile = null
            _modelStatus.value = ModelStatus.NOT_INSTALLED
            _loadedModelName.value = null
            _statusMessage.value =
                "No .litertlm model loaded. Fast on-device heuristic NLP is active."
        }
    }

    override suspend fun analyze(
        ocrText: String,
        displayName: String,
        capturedAtMillis: Long
    ): AiAnalysisResult = withContext(Dispatchers.IO) {
        val heuristicResult = fallback.analyze(ocrText, displayName, capturedAtMillis)
        if (ocrText.isBlank()) {
            return@withContext heuristicResult
        }

        return@withContext mutex.withLock {
            val modelFile = configuredModelFile
            if (modelFile == null || !modelFile.exists() || _modelStatus.value != ModelStatus.READY) {
                return@withLock heuristicResult
            }

            try {
                val activeEngine = ensureEngineLoadedLocked(modelFile)
                val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(capturedAtMillis))
                val prompt = buildString {
                    appendLine("Analyze this OCR text from a smartphone screenshot captured on $today.")
                    appendLine("Reply strictly using these 5 lines:")
                    appendLine("SUMMARY: <one concise plain-English sentence>")
                    appendLine("CATEGORY: <one of RECEIPTS_RETURNS, PASSWORDS_CODES, TICKETS_EVENTS, RECIPES, PARKING_NOTES, OTHER>")
                    appendLine("TAGS: <comma separated lowercase keywords>")
                    appendLine("EXPIRATION_DATE: <YYYY-MM-DD or NONE>")
                    appendLine("EXPIRATION_LABEL: <short label or NONE>")
                    appendLine()
                    appendLine("OCR TEXT:")
                    appendLine(ocrText.take(MAX_OCR_INPUT_CHARS))
                }

                val conversationConfig = ConversationConfig(
                    systemInstruction = Contents.of(
                        "You are an offline screenshot organizer. Be concise, factual, and follow the requested 5-line format directly without reasoning steps."
                    ),
                    samplerConfig = SamplerConfig(
                        topK = 20,
                        topP = 0.9,
                        temperature = 0.2
                    )
                )

                val rawOutput = activeEngine.createConversation(conversationConfig).use { conv ->
                    conv.sendMessage(
                        contents = Contents.of(prompt),
                        extraContext = QWEN3_NO_THINKING_CONTEXT
                    ).toString()
                }

                parseLlmResponse(rawOutput, heuristicResult)
            } catch (e: Throwable) {
                Log.w(TAG, "LiteRT-LM inference fallback to heuristic: ${e.message}")
                heuristicResult
            }
        }
    }

    override suspend fun generateText(
        systemInstruction: String,
        prompt: String
    ): String? = withContext(Dispatchers.IO) {
        return@withContext mutex.withLock {
            val modelFile = configuredModelFile
            if (modelFile == null || !modelFile.exists() || _modelStatus.value != ModelStatus.READY) {
                return@withLock null
            }
            try {
                val activeEngine = ensureEngineLoadedLocked(modelFile)
                val conversationConfig = ConversationConfig(
                    systemInstruction = Contents.of(systemInstruction),
                    samplerConfig = SamplerConfig(
                        topK = 24,
                        topP = 0.9,
                        temperature = 0.25
                    )
                )
                val rawOutput = activeEngine.createConversation(conversationConfig).use { conv ->
                    conv.sendMessage(
                        contents = Contents.of(prompt),
                        extraContext = QWEN3_NO_THINKING_CONTEXT
                    ).toString()
                }
                THINK_BLOCK_REGEX.replace(rawOutput, "").trim().takeIf { it.isNotEmpty() }
            } catch (e: Throwable) {
                Log.w(TAG, "LiteRT-LM text generation failed: ${e.message}")
                null
            }
        }
    }

    private fun ensureEngineLoadedLocked(modelFile: File): Engine {
        engine?.let { return it }
        _statusMessage.value = "Running on CPU backend (Qwen3 no-think)…"
        val initialized = createAndInitializeCpuEngine(modelFile)
        engine = initialized
        _isEngineActiveInMemory.value = true
        return initialized
    }

    private fun createAndInitializeCpuEngine(modelFile: File): Engine {
        val config = EngineConfig(
            modelPath = modelFile.absolutePath,
            backend = Backend.CPU(),
            maxNumTokens = LOW_RAM_MAX_TOKENS,
            cacheDir = context.cacheDir.absolutePath
        )
        return Engine(config).apply { initialize() }
    }

    private fun closeEngineLocked() {
        runCatching { engine?.close() }
        engine = null
        _isEngineActiveInMemory.value = false
    }

    private fun parseLlmResponse(
        raw: String,
        fallbackResult: AiAnalysisResult
    ): AiAnalysisResult {
        val cleaned = THINK_BLOCK_REGEX.replace(raw, "").trim()

        fun extractField(prefix: String): String? {
            return cleaned.lines()
                .firstOrNull { it.trim().startsWith(prefix, ignoreCase = true) }
                ?.substringAfter(":")
                ?.trim()
                ?.takeIf { it.isNotEmpty() && !it.equals("NONE", ignoreCase = true) }
        }

        val summary = extractField("SUMMARY") ?: fallbackResult.summary
        val categoryRaw = extractField("CATEGORY")
        val category = if (categoryRaw != null) {
            ScreenshotCategory.fromStored(categoryRaw)
        } else {
            fallbackResult.category
        }

        val tags = extractField("TAGS")
            ?.split(",")
            ?.map { it.trim().lowercase(Locale.US) }
            ?.filter { it.isNotEmpty() }
            ?.take(8)
            ?.ifEmpty { fallbackResult.tags }
            ?: fallbackResult.tags

        val parsedDate = extractField("EXPIRATION_DATE")?.let { iso ->
            runCatching {
                SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso)?.time
            }.getOrNull()
        } ?: fallbackResult.expirationDateMillis

        val parsedLabel = extractField("EXPIRATION_LABEL") ?: fallbackResult.expirationLabel

        return AiAnalysisResult(
            summary = summary,
            category = category,
            tags = (tags + fallbackResult.tags).distinct().take(10),
            expirationDateMillis = parsedDate,
            expirationLabel = if (parsedDate != null) parsedLabel ?: "Deadline" else null,
            analyzedByLlm = true
        )
    }

    private fun standbyMessage(file: File): String {
        return "Ready (${formatBytes(file.length())}) • CPU-only, Qwen3 thinking off, auto-closes to free RAM"
    }

    private fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            String.format(Locale.US, "%.2f GB", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.1f MB", mb)
        }
    }

    companion object {
        private const val TAG = "LiteRtLmAnalyzer"
        private const val LOW_RAM_MAX_TOKENS = 1024
        private const val MAX_OCR_INPUT_CHARS = 1200
        private val QWEN3_NO_THINKING_CONTEXT: Map<String, Any> = mapOf(
            "enable_thinking" to false
        )
        private val THINK_BLOCK_REGEX = Regex(
            "<think>[\\s\\S]*?</think>",
            RegexOption.IGNORE_CASE
        )
    }
}
