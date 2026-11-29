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

    private val _modelStatus = MutableStateFlow(ModelStatus.NOT_INSTALLED)
    override val modelStatus: StateFlow<ModelStatus> = _modelStatus.asStateFlow()

    private val _loadedModelName = MutableStateFlow<String?>(null)
    override val loadedModelName: StateFlow<String?> = _loadedModelName.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(
        "Using fast on-device heuristic NLP. Import a .litertlm model to enable local LLM analysis."
    )
    override val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    override suspend fun loadModel(modelFile: File): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!modelFile.exists() || !modelFile.isFile || modelFile.length() == 0L) {
                _modelStatus.value = ModelStatus.NOT_INSTALLED
                _loadedModelName.value = null
                _statusMessage.value = "Model file not found in internal storage."
                return@withLock Result.failure(IllegalArgumentException("Model file missing"))
            }

            _modelStatus.value = ModelStatus.INITIALIZING
            _statusMessage.value = "Initializing LiteRT-LM engine on-device…"

            return@withLock try {
                engine?.close()
                engine = null

                val config = EngineConfig(
                    modelPath = modelFile.absolutePath,
                    backend = Backend.CPU(),
                    cacheDir = context.cacheDir.absolutePath
                )
                val newEngine = Engine(config)
                newEngine.initialize()
                engine = newEngine

                _modelStatus.value = ModelStatus.READY
                _loadedModelName.value = modelFile.name
                _statusMessage.value = "LiteRT-LM Ready (${formatBytes(modelFile.length())})"
                Result.success(Unit)
            } catch (e: Throwable) {
                Log.w(TAG, "LiteRT-LM initialization failed: ${e.message}", e)
                engine = null
                _modelStatus.value = ModelStatus.ERROR
                _loadedModelName.value = modelFile.name
                _statusMessage.value =
                    "Could not initialize ${modelFile.name}: ${e.message ?: "incompatible model"}. Falling back to local heuristics."
                Result.failure(e)
            }
        }
    }

    override suspend fun unloadModel() = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching { engine?.close() }
            engine = null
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
        val activeEngine = engine
        if (activeEngine == null || _modelStatus.value != ModelStatus.READY || ocrText.isBlank()) {
            return@withContext heuristicResult
        }

        return@withContext mutex.withLock {
            val currentEngine = engine ?: return@withLock heuristicResult
            try {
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
                    appendLine(ocrText.take(1400))
                }

                val conversationConfig = ConversationConfig(
                    systemInstruction = Contents.of(
                        "You are an offline screenshot organizer. Be concise, factual, and follow the requested 5-line format."
                    ),
                    samplerConfig = SamplerConfig(
                        topK = 20,
                        topP = 0.9,
                        temperature = 0.2
                    )
                )

                val rawOutput = currentEngine.createConversation(conversationConfig).use { conv ->
                    conv.sendMessage(prompt).toString()
                }

                parseLlmResponse(rawOutput, heuristicResult)
            } catch (e: Throwable) {
                Log.w(TAG, "LiteRT-LM inference fallback to heuristic: ${e.message}")
                heuristicResult
            }
        }
    }

    private fun parseLlmResponse(
        raw: String,
        fallbackResult: AiAnalysisResult
    ): AiAnalysisResult {
        fun extractField(prefix: String): String? {
            return raw.lines()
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
    }
}
