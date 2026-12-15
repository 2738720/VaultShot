package com.vaultshot.app.domain.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.Log
import com.vaultshot.app.data.model.ScreenshotCategory
import com.vaultshot.app.data.preferences.AiDefaults
import com.vaultshot.app.data.preferences.AiIndexingBatchSizeOption
import com.vaultshot.app.data.preferences.AiProviderMode
import com.vaultshot.app.data.preferences.OtherAiProviderPreset
import com.vaultshot.app.data.preferences.VaultSettingsState
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class CloudAiConfig(
    val mode: AiProviderMode,
    val otherPreset: OtherAiProviderPreset,
    val apiKey: String,
    val indexingModel: String,
    val askModel: String,
    val customBaseUrl: String,
    val indexingBatchSizeOverride: Int = AiIndexingBatchSizeOption.AUTO.value
) {
    val cleanApiKey: String
        get() = AiDefaults.sanitizeApiKey(apiKey)

    val isConfigured: Boolean
        get() = mode != AiProviderMode.OFFLINE_ONLY && cleanApiKey.isNotBlank()

    val effectiveIndexingModel: String
        get() = indexingModel.trim().ifBlank {
            when (mode) {
                AiProviderMode.GEMINI -> AiDefaults.GEMINI_INDEXING_MODEL
                AiProviderMode.OTHER_PROVIDER -> otherPreset.defaultIndexingModel
                AiProviderMode.OFFLINE_ONLY -> ""
            }
        }

    val effectiveAskModel: String
        get() = askModel.trim().ifBlank {
            when (mode) {
                AiProviderMode.GEMINI -> AiDefaults.GEMINI_ASK_MODEL
                AiProviderMode.OTHER_PROVIDER -> otherPreset.defaultAskModel
                AiProviderMode.OFFLINE_ONLY -> ""
            }
        }

    val effectiveBaseUrl: String
        get() = customBaseUrl.trim().ifBlank { otherPreset.defaultBaseUrl }

    val autoIndexingBatchSize: Int
        get() = AiDefaults.resolveAutoIndexingBatchSize(
            baseUrl = if (mode == AiProviderMode.GEMINI) "" else effectiveBaseUrl,
            indexingModel = effectiveIndexingModel
        )

    val effectiveIndexingBatchSize: Int
        get() = if (indexingBatchSizeOverride in AiIndexingBatchSizeOption.MANUAL_VALUES) {
            indexingBatchSizeOverride
        } else {
            autoIndexingBatchSize
        }

    val providerDisplayLabel: String
        get() = when (mode) {
            AiProviderMode.GEMINI -> "Google Gemini"
            AiProviderMode.OTHER_PROVIDER -> otherPreset.label
            AiProviderMode.OFFLINE_ONLY -> "Offline Only"
        }

    val supportsGenerativeImageEdit: Boolean
        get() {
            if (!isConfigured) return false
            return when (mode) {
                AiProviderMode.GEMINI -> true
                AiProviderMode.OFFLINE_ONLY -> false
                AiProviderMode.OTHER_PROVIDER -> {
                    val baseLower = effectiveBaseUrl.lowercase()
                    otherPreset == OtherAiProviderPreset.OPENAI ||
                        otherPreset == OtherAiProviderPreset.OPENROUTER ||
                        baseLower.contains("api.openai.com") ||
                        baseLower.contains("openrouter.ai")
                }
            }
        }
}

fun VaultSettingsState.toCloudAiConfig(): CloudAiConfig = CloudAiConfig(
    mode = aiProviderMode,
    otherPreset = otherAiProviderPreset,
    apiKey = AiDefaults.sanitizeApiKey(aiApiKey),
    indexingModel = effectiveIndexingModel,
    askModel = effectiveAskModel,
    customBaseUrl = aiCustomBaseUrl.trim(),
    indexingBatchSizeOverride = aiIndexingBatchSize
)

open class CloudAiHttpException(
    val statusCode: Int,
    message: String
) : IOException(message)

class CloudAiRateLimitException(
    message: String,
    val retryAfterSeconds: Long? = null
) : CloudAiHttpException(429, message)

data class CloudAiBatchItemInput(
    val index: Int,
    val entityId: Long,
    val displayName: String,
    val ocrSnippet: String,
    val jpegBytes: ByteArray?
)

data class CloudAiBatchItemResult(
    val index: Int,
    val summary: String,
    val tags: List<String>,
    val category: String,
    val ocrText: String? = null,
    val searchKeywords: String = "",
    val deadlineDateMillis: Long? = null,
    val deadlineLabel: String? = null
)

data class CloudAiVideoMoment(
    val timestampMs: Long,
    val summary: String,
    val ocrText: String,
    val keywords: String
)

private sealed interface MultimodalPart {
    data class Text(val text: String) : MultimodalPart
    data class JpegImage(val bytes: ByteArray) : MultimodalPart
}

class CloudAiClient {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    suspend fun testConnection(config: CloudAiConfig): Result<String> = withContext(Dispatchers.IO) {
        val cleanKey = config.cleanApiKey
        if (config.mode == AiProviderMode.OFFLINE_ONLY || cleanKey.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Enter an API key first before testing.")
            )
        }
        val testModel = config.effectiveAskModel
        if (config.mode == AiProviderMode.GEMINI) {
            return@withContext runCatching {
                val request = Request.Builder()
                    .url(GEMINI_MODELS_URL)
                    .header("x-goog-api-key", cleanKey)
                    .get()
                    .build()
                executeRequest(request, "Google Gemini", testModel)
                "Connected to Google Gemini ($testModel)"
            }
        }
        runCatching {
            val response = sendRequest(
                config = config.copy(apiKey = cleanKey),
                model = testModel,
                systemInstruction = "Reply with OK.",
                parts = listOf(MultimodalPart.Text("Reply with OK.")),
                maxOutputTokens = 16,
                jsonMode = false
            )
            if (response.isBlank()) {
                throw IOException("Received an empty response from ${config.providerDisplayLabel}.")
            }
            "Connected to ${config.providerDisplayLabel} ($testModel)"
        }
    }

    suspend fun indexImageBatch(
        config: CloudAiConfig,
        items: List<CloudAiBatchItemInput>
    ): Result<List<CloudAiBatchItemResult>> = withContext(Dispatchers.IO) {
        if (!config.isConfigured || items.isEmpty()) {
            return@withContext Result.success(emptyList())
        }

        val systemInstruction = """
            You are VaultShot's visual media indexer and OCR engine. For each numbered item below, inspect its image (if provided) and draft OCR hint, then return ONLY a valid JSON object with an "items" array containing one object per item:
            {"items": [{"index": 0, "summary": "Short 1-2 sentence plain-English description of what is in the image", "tags": ["tag1", "tag2", "tag3"], "category": "Screenshots", "ocrText": "Clean accurate transcription of all readable text visible in the image (or empty string if none)", "searchKeywords": "12 to 18 lowercase comma-separated high-signal searchable terms"}]}
            Rules:
            - Root MUST be a valid JSON object with a single key "items" whose value is an array.
            - "index" MUST match the item number (0..${items.lastIndex}).
            - "summary" MUST be concise, natural, and factual (max 180 chars).
            - "tags" MUST have 3 to 6 short lowercase searchable keywords (objects, brands, topics, colors, places).
            - "category" MUST be a concise 1-2 word Title Case category. Prefer one of these when it fits: "Screenshots", "Pets", "Code & Tech", "Documents", "People", "Gaming", "Food", "Travel", "Receipts", "Tickets", "Notes", "Memes", "Nature", "Shopping", "Art", "Vehicles", "Music", "Fitness". Only invent a new category if none fit; avoid "Other" or "General".
            - "ocrText": Accurately transcribe all visible text (fixing garbled draft OCR and preserving line breaks as \n for receipts, messages, code, or documents). Properly escape all quotes and backslashes for valid JSON. Return "" if there is no meaningful text.
            - "searchKeywords": A single comma-separated string of 12 to 18 concrete, lowercase terms for hidden full-text search. Focus on details not already obvious from the summary: visible actions/poses, clothing/attire, specific objects, synonyms, dominant colors, lighting ("natural light", "low light", "neon"), indoor/outdoor setting, UI theme ("dark mode", "light mode"), and media type ("screenshot", "photo", "portrait", "closeup", "document"). Avoid duplicates and vague filler.
            - Output ONLY the raw JSON object. No markdown fences, no commentary.
        """.trimIndent()

        val parts = mutableListOf<MultimodalPart>()
        parts += MultimodalPart.Text("Analyze these ${items.size} items and return the JSON object {\"items\": [...]}:")
        items.forEach { item ->
            val snippet = item.ocrSnippet.take(600).ifBlank { "(none)" }
            parts += MultimodalPart.Text(
                "\n--- Item #${item.index} ---\nFilename: ${item.displayName}\nDraft OCR hint: $snippet"
            )
            item.jpegBytes?.let { bytes ->
                parts += MultimodalPart.JpegImage(bytes)
            }
        }

        val batchMaxTokens = (items.size * 650 + 400).coerceIn(2600, 4096)
        runCatching {
            val raw = sendRequest(
                config = config,
                model = config.effectiveIndexingModel,
                systemInstruction = systemInstruction,
                parts = parts,
                maxOutputTokens = batchMaxTokens,
                jsonMode = true
            )
            parseBatchJson(raw, items.size)
        }
    }

    suspend fun summarizeSingleItem(
        config: CloudAiConfig,
        displayName: String,
        ocrText: String,
        jpegBytes: ByteArray?
    ): Result<CloudAiBatchItemResult> = withContext(Dispatchers.IO) {
        if (!config.isConfigured) {
            return@withContext Result.failure(IllegalStateException("Cloud AI is not configured."))
        }
        val systemInstruction = """
            You are VaultShot's visual assistant and OCR engine. Inspect the image and draft OCR text, then return ONLY a valid JSON object:
            {"summary": "Clear 1-2 sentence summary highlighting key facts, amounts, dates, or visual content", "tags": ["tag1", "tag2", "tag3", "tag4"], "category": "Documents", "ocrText": "Clean accurate transcription of all readable text visible in the image (or empty string if none)", "searchKeywords": "12 to 18 lowercase comma-separated high-signal searchable terms"}
            Rules:
            - "category": concise 1-2 word Title Case category. Prefer one of these when it fits: "Screenshots", "Pets", "Code & Tech", "Documents", "People", "Gaming", "Food", "Travel", "Receipts", "Tickets", "Notes", "Memes", "Nature", "Shopping", "Art", "Vehicles", "Music", "Fitness". Only invent a new category if none fit; avoid "Other" or "General".
            - "ocrText": Accurately transcribe all visible text (preserving line breaks as \n and properly escaping quotes/backslashes for valid JSON); return "" if there is no readable text.
            - "searchKeywords": A single comma-separated string of 12 to 18 concrete, lowercase terms for hidden full-text search. Focus on details not already obvious from the summary: visible actions/poses, clothing/attire, specific objects, synonyms, dominant colors, lighting ("natural light", "low light", "neon"), indoor/outdoor setting, UI theme ("dark mode", "light mode"), and media type ("screenshot", "photo", "portrait", "closeup", "document"). Avoid duplicates and vague filler.
            Output ONLY the raw JSON object. No markdown fences, no commentary.
        """.trimIndent()

        val parts = mutableListOf<MultimodalPart>()
        parts += MultimodalPart.Text(
            "Filename: $displayName\nDraft OCR hint:\n${ocrText.take(2500).ifBlank { "(none)" }}"
        )
        jpegBytes?.let { parts += MultimodalPart.JpegImage(it) }

        runCatching {
            val raw = sendRequest(
                config = config,
                model = config.effectiveAskModel,
                systemInstruction = systemInstruction,
                parts = parts,
                maxOutputTokens = 1800,
                jsonMode = true
            )
            parseSingleJson(raw)
        }
    }

    suspend fun analyzeVideoContactSheet(
        config: CloudAiConfig,
        displayName: String,
        contactSheetJpegBytes: ByteArray,
        frameTimestampsMs: List<Long>,
        durationMillis: Long
    ): Result<List<CloudAiVideoMoment>> = withContext(Dispatchers.IO) {
        if (!config.isConfigured) {
            return@withContext Result.failure(IllegalStateException("Cloud AI is not configured."))
        }
        val frameHint = frameTimestampsMs.joinToString(", ") { ts ->
            val label = com.vaultshot.app.domain.media.VideoKeyframeExtractor.formatContactSheetTimestamp(ts)
            "$label (${ts}ms)"
        }
        val systemInstruction = """
            You are VaultShot's visual video indexer and OCR engine.
            You are given a single contact sheet image containing labeled keyframes from a video. Each keyframe has its MM:SS timestamp drawn in the top-left corner.
            Analyze every distinct keyframe/moment shown in the contact sheet and return ONLY a strict JSON array of objects with exact fields:
            [{"timestampMs": 0, "summary": "Concise 1-sentence description of what happens or appears in this moment", "ocrText": "Exact readable text shown on screen in this frame (or empty string)", "keywords": "8 to 15 lowercase comma-separated visual keywords, objects, subjects, actions, topics, and setting"}]
            Rules:
            - Root MUST be a valid JSON array `[...]` with one object per keyframe moment.
            - "timestampMs" MUST be an integer in milliseconds matching the frame's corner timestamp (using the provided timestamp map).
            - "summary" MUST clearly describe what is happening or displayed at that timestamp (max 180 chars).
            - "ocrText" MUST transcribe readable on-screen text (captions, slides, receipts, signs, UI), or "" if none.
            - "keywords" MUST be a single lowercase comma-separated string of concrete searchable visual nouns, actions, text topics, colors, and context.
            - Output ONLY the raw JSON array. No markdown fences, no commentary, no wrapper object.
        """.trimIndent()

        val userPrompt = buildString {
            append("Video filename: $displayName\n")
            if (durationMillis > 0L) {
                append("Total duration: ${durationMillis}ms\n")
            }
            if (frameHint.isNotBlank()) {
                append("Keyframe corner timestamp map: $frameHint\n")
            }
            append("Inspect every labeled tile in this contact sheet and return ONLY the JSON array of moments:")
        }

        val maxTokens = (frameTimestampsMs.size.coerceAtLeast(3) * 320 + 300).coerceIn(1400, 3000)
        runCatching {
            val raw = sendRequest(
                config = config,
                model = config.effectiveIndexingModel,
                systemInstruction = systemInstruction,
                parts = listOf(
                    MultimodalPart.Text(userPrompt),
                    MultimodalPart.JpegImage(contactSheetJpegBytes)
                ),
                maxOutputTokens = maxTokens,
                jsonMode = config.mode == AiProviderMode.GEMINI
            )
            parseVideoMomentsJson(
                raw = raw,
                maxDurationMillis = durationMillis,
                fallbackFrameTimestampsMs = frameTimestampsMs
            )
        }
    }

    suspend fun extractTextFromImage(
        config: CloudAiConfig,
        jpegBytes: ByteArray
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!config.isConfigured) {
            return@withContext Result.failure(IllegalStateException("Cloud AI is not configured."))
        }
        val systemInstruction = """
            You are an ultra-accurate OCR engine. Extract ALL visible text from the provided image verbatim.
            Rules:
            - Preserve reading order, paragraphs, tables/lists, numbers, prices, URLs, codes, and line breaks cleanly.
            - Fix typical OCR artifacts (broken words, stray punctuation) only when clearly misread, without paraphrasing.
            - Return ONLY the extracted text — no preamble, no explanations, no markdown code fences.
            - If there is no readable text in the image, return an empty string.
        """.trimIndent()

        runCatching {
            val raw = sendRequest(
                config = config,
                model = config.effectiveAskModel,
                systemInstruction = systemInstruction,
                parts = listOf(
                    MultimodalPart.Text("Extract all visible text from this image:"),
                    MultimodalPart.JpegImage(jpegBytes)
                ),
                maxOutputTokens = 2048,
                jsonMode = false
            )
            stripCodeFences(raw).trim()
        }
    }

    suspend fun askImage(
        config: CloudAiConfig,
        systemInstruction: String,
        prompt: String,
        jpegBytes: ByteArray?
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!config.isConfigured) {
            return@withContext Result.failure(IllegalStateException("Cloud AI is not configured."))
        }
        val parts = mutableListOf<MultimodalPart>()
        parts += MultimodalPart.Text(prompt)
        jpegBytes?.let { parts += MultimodalPart.JpegImage(it) }

        runCatching {
            sendRequest(
                config = config,
                model = config.effectiveAskModel,
                systemInstruction = systemInstruction,
                parts = parts,
                maxOutputTokens = 768,
                jsonMode = false
            ).trim()
        }
    }

    suspend fun completeMultimodalJson(
        config: CloudAiConfig,
        systemInstruction: String,
        prompt: String,
        jpegBytes: ByteArray,
        maxOutputTokens: Int = 512,
        disableThinking: Boolean = false
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!config.isConfigured) {
            return@withContext Result.failure(IllegalStateException("Cloud AI is not configured."))
        }
        val parts = listOf(
            MultimodalPart.Text(prompt),
            MultimodalPart.JpegImage(jpegBytes)
        )
        runCatching {
            val raw = sendRequest(
                config = config,
                model = config.effectiveAskModel,
                systemInstruction = systemInstruction,
                parts = parts,
                maxOutputTokens = maxOutputTokens,
                jsonMode = true,
                disableThinking = disableThinking
            )
            stripCodeFences(raw).trim()
        }
    }

    suspend fun editImage(
        config: CloudAiConfig,
        prompt: String,
        sourcePngBytes: ByteArray,
        guideImagePngBytes: ByteArray? = null,
        openAiAlphaMaskPngBytes: ByteArray? = null
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        if (!config.supportsGenerativeImageEdit) {
            return@withContext Result.failure(
                IllegalStateException("Configured AI provider does not support generative image editing.")
            )
        }
        runCatching {
            when {
                config.mode == AiProviderMode.GEMINI -> callGeminiImageEdit(
                    apiKey = config.cleanApiKey,
                    prompt = prompt,
                    sourcePngBytes = sourcePngBytes,
                    guideImagePngBytes = guideImagePngBytes
                )

                config.otherPreset == OtherAiProviderPreset.OPENAI ||
                    config.effectiveBaseUrl.contains("api.openai.com", ignoreCase = true) -> callOpenAiImageEdit(
                    config = config,
                    prompt = prompt,
                    sourcePngBytes = sourcePngBytes,
                    alphaMaskPngBytes = openAiAlphaMaskPngBytes
                )

                config.otherPreset == OtherAiProviderPreset.OPENROUTER ||
                    config.effectiveBaseUrl.contains("openrouter.ai", ignoreCase = true) -> callOpenRouterImageEdit(
                    config = config,
                    prompt = prompt,
                    sourcePngBytes = sourcePngBytes,
                    guideImagePngBytes = guideImagePngBytes
                )

                else -> throw IllegalStateException(
                    "${config.providerDisplayLabel} does not support generative image editing."
                )
            }
        }
    }

    private fun callGeminiImageEdit(
        apiKey: String,
        prompt: String,
        sourcePngBytes: ByteArray,
        guideImagePngBytes: ByteArray?
    ): ByteArray {
        val cleanKey = AiDefaults.sanitizeApiKey(apiKey)
        val payload = buildJsonObject {
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put(
                                "parts",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put(
                                                "inline_data",
                                                buildJsonObject {
                                                    put("mime_type", "image/png")
                                                    put(
                                                        "data",
                                                        Base64.encodeToString(sourcePngBytes, Base64.NO_WRAP)
                                                    )
                                                }
                                            )
                                        }
                                    )
                                    if (guideImagePngBytes != null) {
                                        add(
                                            buildJsonObject {
                                                put(
                                                    "inline_data",
                                                    buildJsonObject {
                                                        put("mime_type", "image/png")
                                                        put(
                                                            "data",
                                                            Base64.encodeToString(guideImagePngBytes, Base64.NO_WRAP)
                                                        )
                                                    }
                                                )
                                            }
                                        )
                                    }
                                    add(buildJsonObject { put("text", prompt) })
                                }
                            )
                        }
                    )
                }
            )
            put(
                "generationConfig",
                buildJsonObject {
                    put("temperature", 0.15)
                    put(
                        "responseModalities",
                        buildJsonArray {
                            add(JsonPrimitive("IMAGE"))
                            add(JsonPrimitive("TEXT"))
                        }
                    )
                }
            )
        }.toString()

        var lastError: Exception? = null
        for (model in GEMINI_IMAGE_EDIT_MODELS) {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
            val request = Request.Builder()
                .url(url)
                .header("x-goog-api-key", cleanKey)
                .header("Content-Type", "application/json")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            try {
                val bodyString = executeRequest(request, "Google Gemini Image", model)
                val decoded = extractGeminiImageBytes(bodyString)
                if (decoded != null && decoded.isNotEmpty()) {
                    return decoded
                }
                lastError = IOException("Gemini ($model) did not return an edited image.")
            } catch (http: CloudAiHttpException) {
                lastError = http
                val retryableModelMiss = http.statusCode == 404 ||
                    (http.statusCode == 400 && (
                        http.message.orEmpty().contains("not found", ignoreCase = true) ||
                            http.message.orEmpty().contains("not supported", ignoreCase = true) ||
                            http.message.orEmpty().contains("modalities", ignoreCase = true)
                        ))
                if (!retryableModelMiss) {
                    throw http
                }
                Log.i(TAG, "Gemini image model $model unavailable (${http.statusCode}); trying fallback.")
            }
        }
        throw lastError ?: IOException("Gemini image editing failed.")
    }

    private fun extractGeminiImageBytes(bodyString: String): ByteArray? {
        val root = json.parseToJsonElement(bodyString).jsonObject
        val candidates = root["candidates"]?.jsonArray ?: return null
        for (cand in candidates) {
            val parts = cand.jsonObject["content"]?.jsonObject?.get("parts")?.jsonArray ?: continue
            for (part in parts) {
                val partObj = part.jsonObject
                val inlineData = (partObj["inlineData"] ?: partObj["inline_data"]) as? JsonObject ?: continue
                val b64 = inlineData["data"]?.jsonPrimitive?.contentOrNull?.trim()
                if (!b64.isNullOrBlank()) {
                    return Base64.decode(b64, Base64.DEFAULT)
                }
            }
        }
        return null
    }

    private fun callOpenAiImageEdit(
        config: CloudAiConfig,
        prompt: String,
        sourcePngBytes: ByteArray,
        alphaMaskPngBytes: ByteArray?
    ): ByteArray {
        val rawBase = config.effectiveBaseUrl.trim().trimEnd('/')
            .removeSuffix("/chat/completions")
            .ifBlank { OtherAiProviderPreset.OPENAI.defaultBaseUrl }
        val url = "$rawBase/images/edits"
        val sourceDataUrl = "data:image/png;base64," + Base64.encodeToString(sourcePngBytes, Base64.NO_WRAP)
        val maskDataUrl = alphaMaskPngBytes?.let {
            "data:image/png;base64," + Base64.encodeToString(it, Base64.NO_WRAP)
        }

        var lastError: Exception? = null
        for (model in OPENAI_IMAGE_EDIT_MODELS) {
            val payload = buildJsonObject {
                put("model", model)
                put(
                    "images",
                    buildJsonArray {
                        add(buildJsonObject { put("image_url", sourceDataUrl) })
                    }
                )
                if (maskDataUrl != null) {
                    put("mask", buildJsonObject { put("image_url", maskDataUrl) })
                }
                put("prompt", prompt)
                put("quality", "high")
            }.toString()

            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${config.cleanApiKey}")
                .header("Content-Type", "application/json")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            try {
                val bodyString = executeRequest(request, "OpenAI Image", model)
                val root = json.parseToJsonElement(bodyString).jsonObject
                val firstItem = root["data"]?.jsonArray?.firstOrNull()?.jsonObject
                val b64 = firstItem?.get("b64_json")?.jsonPrimitive?.contentOrNull?.trim()
                if (!b64.isNullOrBlank()) {
                    return Base64.decode(b64, Base64.DEFAULT)
                }
                val imgUrl = firstItem?.get("url")?.jsonPrimitive?.contentOrNull?.trim()
                if (!imgUrl.isNullOrBlank()) {
                    return downloadImageBytes(imgUrl)
                }
                lastError = IOException("OpenAI ($model) returned no edited image data.")
            } catch (http: CloudAiHttpException) {
                lastError = http
                if (http.statusCode != 404 && http.statusCode != 400) {
                    throw http
                }
                Log.i(TAG, "OpenAI image model $model rejected (${http.statusCode}); trying fallback.")
            }
        }
        throw lastError ?: IOException("OpenAI image editing failed.")
    }

    private fun callOpenRouterImageEdit(
        config: CloudAiConfig,
        prompt: String,
        sourcePngBytes: ByteArray,
        guideImagePngBytes: ByteArray?
    ): ByteArray {
        val rawBase = config.effectiveBaseUrl.trim().trimEnd('/')
            .ifBlank { OtherAiProviderPreset.OPENROUTER.defaultBaseUrl }
        val url = if (rawBase.endsWith("/chat/completions")) rawBase else "$rawBase/chat/completions"
        val sourceDataUrl = "data:image/png;base64," + Base64.encodeToString(sourcePngBytes, Base64.NO_WRAP)
        val guideDataUrl = guideImagePngBytes?.let {
            "data:image/png;base64," + Base64.encodeToString(it, Base64.NO_WRAP)
        }

        var lastError: Exception? = null
        for (model in OPENROUTER_IMAGE_EDIT_MODELS) {
            val payload = buildJsonObject {
                put("model", model)
                put(
                    "modalities",
                    buildJsonArray {
                        add(JsonPrimitive("image"))
                        add(JsonPrimitive("text"))
                    }
                )
                put(
                    "messages",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("role", "user")
                                put(
                                    "content",
                                    buildJsonArray {
                                        add(
                                            buildJsonObject {
                                                put("type", "image_url")
                                                put("image_url", buildJsonObject { put("url", sourceDataUrl) })
                                            }
                                        )
                                        if (guideDataUrl != null) {
                                            add(
                                                buildJsonObject {
                                                    put("type", "image_url")
                                                    put("image_url", buildJsonObject { put("url", guideDataUrl) })
                                                }
                                            )
                                        }
                                        add(
                                            buildJsonObject {
                                                put("type", "text")
                                                put("text", prompt)
                                            }
                                        )
                                    }
                                )
                            }
                        )
                    }
                )
            }.toString()

            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${config.cleanApiKey}")
                .header("Content-Type", "application/json")
                .header("HTTP-Referer", "https://github.com/2738720/VaultShot")
                .header("X-Title", "VaultShot")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            try {
                val bodyString = executeRequest(request, "OpenRouter Image", model)
                val decoded = extractOpenRouterImageBytes(bodyString)
                if (decoded != null && decoded.isNotEmpty()) {
                    return decoded
                }
                lastError = IOException("OpenRouter ($model) did not return an edited image.")
            } catch (http: CloudAiHttpException) {
                lastError = http
                if (http.statusCode != 404 && http.statusCode != 400) {
                    throw http
                }
                Log.i(TAG, "OpenRouter image model $model rejected (${http.statusCode}); trying fallback.")
            }
        }
        throw lastError ?: IOException("OpenRouter image editing failed.")
    }

    private fun extractOpenRouterImageBytes(bodyString: String): ByteArray? {
        val root = json.parseToJsonElement(bodyString).jsonObject
        val msg = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject
            ?: return null

        val imagesArr = msg["images"]?.jsonArray
        if (imagesArr != null) {
            for (imgEl in imagesArr) {
                val imgObj = imgEl as? JsonObject ?: continue
                val url = imgObj["image_url"]?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
                    ?: imgObj["url"]?.jsonPrimitive?.contentOrNull
                    ?: continue
                decodeDataUrlOrDownload(url)?.let { return it }
            }
        }

        val contentArr = msg["content"] as? JsonArray
        if (contentArr != null) {
            for (part in contentArr) {
                val partObj = part as? JsonObject ?: continue
                val url = partObj["image_url"]?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
                    ?: partObj["url"]?.jsonPrimitive?.contentOrNull
                    ?: continue
                decodeDataUrlOrDownload(url)?.let { return it }
            }
        }
        return null
    }

    private fun decodeDataUrlOrDownload(url: String): ByteArray? {
        val trimmed = url.trim()
        if (trimmed.startsWith("data:image", ignoreCase = true)) {
            val comma = trimmed.indexOf(',')
            if (comma > 0 && comma < trimmed.lastIndex) {
                return Base64.decode(trimmed.substring(comma + 1), Base64.DEFAULT)
            }
        }
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return downloadImageBytes(trimmed)
        }
        return null
    }

    private fun downloadImageBytes(url: String): ByteArray {
        val req = Request.Builder().url(url).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("Failed to download edited image (HTTP ${resp.code}).")
            }
            return resp.body?.bytes() ?: throw IOException("Downloaded edited image was empty.")
        }
    }

    suspend fun expandSearchQuery(
        config: CloudAiConfig,
        query: String
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (!config.isConfigured || trimmed.isBlank()) {
            return@withContext Result.success(emptyList())
        }

        val systemInstruction = """
            You expand personal photo and screenshot search queries for local full-text search.
            Given a user's search query, return ONLY a valid JSON array of 4 to 6 tight, high-signal lowercase visual synonyms directly related to what visibly appears in a matching photo.
            Example: for "flex" -> ["flexing", "biceps", "muscles", "gym", "physique", "bodybuilding"]
            Rules:
            - Return ONLY 4 to 6 high-precision, concrete visual synonyms, direct inflections, or closely tied objects/places visible in the photo.
            - Keep each term concise (1 to 2 words) and lowercase.
            - STRICTLY FORBID generic filler words such as "photo", "image", "picture", "meme", "cool", "action", "pose", "show", "style", "video", "screenshot", "aesthetic", "vibe", "moment", "scene", "content", or "media".
            - Do NOT repeat the exact input query verbatim and avoid duplicates.
            - Output ONLY the raw JSON array. No markdown fences, no commentary.
        """.trimIndent()

        runCatching {
            val raw = sendRequest(
                config = config,
                model = config.effectiveIndexingModel,
                systemInstruction = systemInstruction,
                parts = listOf(MultimodalPart.Text("Return 4 to 6 tight visual synonyms for this photo search query: $trimmed")),
                maxOutputTokens = 160,
                jsonMode = config.mode == AiProviderMode.GEMINI
            )
            parseExpandedTermsJson(raw, trimmed)
        }
    }

    internal fun parseExpandedTermsJson(raw: String, originalQuery: String): List<String> {
        val cleaned = stripCodeFences(raw)
        val root = parseJsonElementLeniently(cleaned)
        val arr: JsonArray = when (root) {
            is JsonArray -> root
            is JsonObject -> {
                (root["terms"] as? JsonArray)
                    ?: (root["keywords"] as? JsonArray)
                    ?: (root["synonyms"] as? JsonArray)
                    ?: (root["queries"] as? JsonArray)
                    ?: (root["items"] as? JsonArray)
                    ?: root.values.firstOrNull { it is JsonArray } as? JsonArray
                    ?: throw SerializationException("Expected JSON array of expanded search terms.")
            }
            else -> throw SerializationException("Expected JSON array of expanded search terms.")
        }
        val normalizedOriginal = originalQuery.trim().lowercase(java.util.Locale.US)
        val originalTokens = normalizedOriginal
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotBlank() }
            .toSet()
        return arr
            .mapNotNull { element ->
                when (element) {
                    is JsonPrimitive -> element.contentOrNull
                    is JsonObject -> (element["term"] ?: element["keyword"] ?: element["text"])
                        ?.let { it as? JsonPrimitive }
                        ?.contentOrNull
                    else -> null
                }?.trim()?.lowercase(java.util.Locale.US)
            }
            .filter { term ->
                if (term.isBlank() || term.equals("null", ignoreCase = true) || term == normalizedOriginal) {
                    return@filter false
                }
                // Allow a filler word ONLY if the user explicitly searched for it (already excluded verbatim above)
                if (term in FORBIDDEN_EXPANSION_FILLER_WORDS && term !in originalTokens) {
                    return@filter false
                }
                val termTokens = term.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }
                if (termTokens.isEmpty()) return@filter false
                // Reject terms composed exclusively of generic filler words
                termTokens.any { tok -> tok !in FORBIDDEN_EXPANSION_FILLER_WORDS }
            }
            .distinct()
            .take(MAX_EXPANDED_QUERY_TERMS)
    }

    suspend fun translateTextBlocks(
        config: CloudAiConfig,
        texts: List<String>,
        sourceLanguageName: String?,
        targetLanguageName: String
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        if (!config.isConfigured) {
            return@withContext Result.failure(IllegalStateException("Cloud AI is not configured."))
        }
        if (texts.isEmpty()) {
            return@withContext Result.success(emptyList())
        }

        val sourceHint = sourceLanguageName?.takeIf { it.isNotBlank() } ?: "auto-detected language"
        val systemInstruction = """
            You are a fast, accurate translator. Translate each numbered text block from $sourceHint into $targetLanguageName.
            Return ONLY a valid JSON object with an "items" array containing one object per block:
            {"items": [{"i": 0, "t": "translated text"}]}
            Rules:
            - "i" MUST match the input block index (0..${texts.lastIndex}).
            - "t" MUST contain ONLY the natural $targetLanguageName translation (preserve numbers, prices, units, and line breaks where helpful).
            - Do not add explanations, notes, or markdown fences. Output raw JSON object only.
        """.trimIndent()

        val payloadText = buildJsonArray {
            texts.forEachIndexed { idx, blockText ->
                add(
                    buildJsonObject {
                        put("i", idx)
                        put("t", blockText.take(1500))
                    }
                )
            }
        }.toString()

        runCatching {
            val raw = sendRequest(
                config = config,
                model = config.effectiveIndexingModel,
                systemInstruction = systemInstruction,
                parts = listOf(
                    MultimodalPart.Text(
                        "Translate these ${texts.size} text blocks into $targetLanguageName and return JSON {\"items\": [...]}:\n$payloadText"
                    )
                ),
                maxOutputTokens = 2048,
                jsonMode = true
            )
            parseTranslationArray(raw, texts)
        }
    }

    suspend fun translateImageToStructuredMarkdown(
        config: CloudAiConfig,
        jpegBytes: ByteArray,
        sourceLanguageName: String?,
        targetLanguageName: String
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!config.isConfigured) {
            return@withContext Result.failure(IllegalStateException("Cloud AI is not configured."))
        }
        val sourceHint = sourceLanguageName?.takeIf { it.isNotBlank() } ?: "the detected language"
        val systemInstruction = """
            You are a precise document and screenshot translator.
            Look directly at the image and translate ALL visible text from $sourceHint into clean, natural $targetLanguageName.
            Format the output in clean, readable Markdown that preserves the visual structure of the image:
            - Use headings (## or ###) for titles, dates, or section headers.
            - Use Markdown tables (| Column | Column |) for schedules, timetables, menus, receipts, or multi-column grids so times, labels, and details stay cleanly aligned instead of fragmented.
            - Use concise bullet lists (- item) for lists or grouped details.
            - Keep paragraphs tight and readable with logical grouping.
            - Preserve numbers, times, dates, currencies, and proper names accurately.
            - Do NOT add introductory remarks, explanations, or wrap the response in ```markdown fences. Output ONLY the clean translated Markdown.
        """.trimIndent()

        runCatching {
            val raw = sendRequest(
                config = config,
                model = config.effectiveIndexingModel,
                systemInstruction = systemInstruction,
                parts = listOf(
                    MultimodalPart.Text(
                        "Translate all visible text in this image into well-structured $targetLanguageName Markdown."
                    ),
                    MultimodalPart.JpegImage(jpegBytes)
                ),
                maxOutputTokens = 2400,
                jsonMode = false
            )
            stripCodeFences(raw).trim().also { cleaned ->
                if (cleaned.isBlank()) {
                    throw IOException("AI structured translation returned empty text.")
                }
            }
        }
    }

    private fun parseTranslationArray(raw: String, originalTexts: List<String>): List<String> {
        val cleaned = stripCodeFences(raw)
        val root = parseJsonElementLeniently(cleaned)
        val arr: JsonArray = when (root) {
            is JsonArray -> root
            is JsonObject -> {
                (root["items"] as? JsonArray)
                    ?: (root["translations"] as? JsonArray)
                    ?: (root["results"] as? JsonArray)
                    ?: root.values.firstOrNull { it is JsonArray } as? JsonArray
                    ?: throw SerializationException("Expected JSON object with 'items' array for translation.")
            }
            else -> throw SerializationException("Expected JSON object or array for translation.")
        }
        val byIndex = mutableMapOf<Int, String>()
        arr.forEachIndexed { pos, element ->
            when (element) {
                is JsonObject -> {
                    val idx = (element["i"] as? JsonPrimitive)?.intOrNull
                        ?: (element["index"] as? JsonPrimitive)?.intOrNull
                        ?: pos
                    val translated = (element["t"] as? JsonPrimitive)?.contentOrNull
                        ?: (element["text"] as? JsonPrimitive)?.contentOrNull
                        ?: (element["translation"] as? JsonPrimitive)?.contentOrNull
                    if (idx in originalTexts.indices && !translated.isNullOrBlank()) {
                        byIndex[idx] = translated.trim()
                    }
                }
                is JsonPrimitive -> {
                    val translated = element.contentOrNull?.trim()
                    if (pos in originalTexts.indices && !translated.isNullOrBlank()) {
                        byIndex[pos] = translated
                    }
                }
                else -> Unit
            }
        }
        if (byIndex.isEmpty()) {
            throw IOException("AI translation returned no translated text blocks.")
        }
        return originalTexts.mapIndexed { idx, original ->
            byIndex[idx]?.takeIf { it.isNotBlank() } ?: original
        }
    }

    private fun sendRequest(
        config: CloudAiConfig,
        model: String,
        systemInstruction: String,
        parts: List<MultimodalPart>,
        maxOutputTokens: Int,
        jsonMode: Boolean,
        disableThinking: Boolean = false
    ): String {
        return when {
            config.mode == AiProviderMode.GEMINI ->
                callGemini(
                    apiKey = config.cleanApiKey,
                    model = model,
                    systemInstruction = systemInstruction,
                    parts = parts,
                    maxOutputTokens = maxOutputTokens,
                    jsonMode = jsonMode,
                    disableThinking = disableThinking
                )

            config.mode == AiProviderMode.OTHER_PROVIDER &&
                config.otherPreset == OtherAiProviderPreset.CLAUDE ->
                callAnthropic(config, model, systemInstruction, parts, maxOutputTokens)

            else ->
                callOpenAiCompatible(config, model, systemInstruction, parts, maxOutputTokens, jsonMode)
        }
    }

    private fun callGemini(
        apiKey: String,
        model: String,
        systemInstruction: String,
        parts: List<MultimodalPart>,
        maxOutputTokens: Int,
        jsonMode: Boolean,
        disableThinking: Boolean = false
    ): String {
        val cleanKey = AiDefaults.sanitizeApiKey(apiKey)
        val cleanModel = model.removePrefix("models/").trim()
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent"

        fun buildGeminiPayload(includeZeroThinkingBudget: Boolean): String = buildJsonObject {
            if (systemInstruction.isNotBlank()) {
                put(
                    "system_instruction",
                    buildJsonObject {
                        put(
                            "parts",
                            buildJsonArray {
                                add(buildJsonObject { put("text", systemInstruction) })
                            }
                        )
                    }
                )
            }
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put(
                                "parts",
                                buildJsonArray {
                                    parts.forEach { part ->
                                        when (part) {
                                            is MultimodalPart.Text -> add(
                                                buildJsonObject { put("text", part.text) }
                                            )
                                            is MultimodalPart.JpegImage -> add(
                                                buildJsonObject {
                                                    put(
                                                        "inline_data",
                                                        buildJsonObject {
                                                            put("mime_type", "image/jpeg")
                                                            put(
                                                                "data",
                                                                Base64.encodeToString(
                                                                    part.bytes,
                                                                    Base64.NO_WRAP
                                                                )
                                                            )
                                                        }
                                                    )
                                                }
                                            )
                                        }
                                    }
                                }
                            )
                        }
                    )
                }
            )
            put(
                "generationConfig",
                buildJsonObject {
                    put("temperature", 0.2)
                    put("maxOutputTokens", maxOutputTokens)
                    if (jsonMode) {
                        put("responseMimeType", "application/json")
                    }
                    if (includeZeroThinkingBudget) {
                        put(
                            "thinkingConfig",
                            buildJsonObject {
                                put("thinkingBudget", 0)
                            }
                        )
                    }
                }
            )
        }.toString()

        fun buildRequest(includeZeroThinkingBudget: Boolean): Request = Request.Builder()
            .url(url)
            .header("x-goog-api-key", cleanKey)
            .header("Content-Type", "application/json")
            .post(buildGeminiPayload(includeZeroThinkingBudget).toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val bodyString = try {
            executeRequest(buildRequest(includeZeroThinkingBudget = disableThinking), "Google Gemini", cleanModel)
        } catch (http: CloudAiHttpException) {
            val msgLower = http.message.orEmpty().lowercase()
            if (disableThinking && http.statusCode == 400 && msgLower.contains("thinking")) {
                Log.i(TAG, "Model $cleanModel rejected thinkingBudget=0; retrying with default thinking.")
                executeRequest(buildRequest(includeZeroThinkingBudget = false), "Google Gemini", cleanModel)
            } else {
                throw http
            }
        }
        val root = json.parseToJsonElement(bodyString).jsonObject
        val candidates = root["candidates"]?.jsonArray
        val firstContent = candidates?.firstOrNull()?.jsonObject?.get("content")?.jsonObject
        val outParts = firstContent?.get("parts")?.jsonArray
        val text = outParts
            ?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }
            ?.joinToString("\n")
            ?.trim()
            .orEmpty()

        if (text.isBlank()) {
            throw IOException("Gemini returned an empty response.")
        }
        return text
    }

    private fun callAnthropic(
        config: CloudAiConfig,
        model: String,
        systemInstruction: String,
        parts: List<MultimodalPart>,
        maxOutputTokens: Int
    ): String {
        val url = config.effectiveBaseUrl.ifBlank { OtherAiProviderPreset.CLAUDE.defaultBaseUrl }
        val payload = buildJsonObject {
            put("model", model)
            put("max_tokens", maxOutputTokens)
            if (systemInstruction.isNotBlank()) {
                put("system", systemInstruction)
            }
            put(
                "messages",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put(
                                "content",
                                buildJsonArray {
                                    parts.forEach { part ->
                                        when (part) {
                                            is MultimodalPart.Text -> add(
                                                buildJsonObject {
                                                    put("type", "text")
                                                    put("text", part.text)
                                                }
                                            )
                                            is MultimodalPart.JpegImage -> add(
                                                buildJsonObject {
                                                    put("type", "image")
                                                    put(
                                                        "source",
                                                        buildJsonObject {
                                                            put("type", "base64")
                                                            put("media_type", "image/jpeg")
                                                            put(
                                                                "data",
                                                                Base64.encodeToString(
                                                                    part.bytes,
                                                                    Base64.NO_WRAP
                                                                )
                                                            )
                                                        }
                                                    )
                                                }
                                            )
                                        }
                                    }
                                }
                            )
                        }
                    )
                }
            )
        }

        val request = Request.Builder()
            .url(url)
            .header("x-api-key", config.cleanApiKey)
            .header("anthropic-version", "2023-06-01")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val bodyString = executeRequest(request, "Claude", model)
        val root = json.parseToJsonElement(bodyString).jsonObject
        val contentArr = root["content"]?.jsonArray
        val text = contentArr
            ?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }
            ?.joinToString("\n")
            ?.trim()
            .orEmpty()
        if (text.isBlank()) {
            throw IOException("Claude returned an empty response.")
        }
        return text
    }

    private fun callOpenAiCompatible(
        config: CloudAiConfig,
        model: String,
        systemInstruction: String,
        parts: List<MultimodalPart>,
        maxOutputTokens: Int,
        jsonMode: Boolean
    ): String {
        val rawBase = config.effectiveBaseUrl.trim().trimEnd('/')
        if (rawBase.isBlank()) {
            throw IllegalArgumentException(
                "Enter a Custom Base URL in Advanced Settings (for example https://api.openai.com/v1)."
            )
        }
        val url = if (rawBase.endsWith("/chat/completions")) {
            rawBase
        } else {
            "$rawBase/chat/completions"
        }

        val shouldRequestJsonObject = jsonMode && (
            config.otherPreset == OtherAiProviderPreset.OPENAI ||
                config.otherPreset == OtherAiProviderPreset.OPENROUTER ||
                rawBase.contains("api.openai.com", ignoreCase = true) ||
                rawBase.contains("openrouter.ai", ignoreCase = true)
            )

        fun buildOpenAiPayload(includeJsonResponseFormat: Boolean): String = buildJsonObject {
            put("model", model)
            put("temperature", 0.2)
            put("max_tokens", maxOutputTokens)
            if (includeJsonResponseFormat) {
                put(
                    "response_format",
                    buildJsonObject {
                        put("type", "json_object")
                    }
                )
            }
            put(
                "messages",
                buildJsonArray {
                    if (systemInstruction.isNotBlank()) {
                        add(
                            buildJsonObject {
                                put("role", "system")
                                put("content", systemInstruction)
                            }
                        )
                    }
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put(
                                "content",
                                buildJsonArray {
                                    parts.forEach { part ->
                                        when (part) {
                                            is MultimodalPart.Text -> add(
                                                buildJsonObject {
                                                    put("type", "text")
                                                    put("text", part.text)
                                                }
                                            )
                                            is MultimodalPart.JpegImage -> add(
                                                buildJsonObject {
                                                    put("type", "image_url")
                                                    put(
                                                        "image_url",
                                                        buildJsonObject {
                                                            put(
                                                                "url",
                                                                "data:image/jpeg;base64," +
                                                                    Base64.encodeToString(
                                                                        part.bytes,
                                                                        Base64.NO_WRAP
                                                                    )
                                                            )
                                                        }
                                                    )
                                                }
                                            )
                                        }
                                    }
                                }
                            )
                        }
                    )
                }
            )
        }.toString()

        fun buildRequest(includeJsonResponseFormat: Boolean): Request {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${config.cleanApiKey}")
                .header("Content-Type", "application/json")
                .post(buildOpenAiPayload(includeJsonResponseFormat).toRequestBody(JSON_MEDIA_TYPE))

            if (config.otherPreset == OtherAiProviderPreset.OPENROUTER ||
                rawBase.contains("openrouter.ai", ignoreCase = true)
            ) {
                reqBuilder.header("HTTP-Referer", "https://github.com/2738720/VaultShot")
                reqBuilder.header("X-Title", "VaultShot")
            }
            return reqBuilder.build()
        }

        val bodyString = try {
            executeRequest(
                request = buildRequest(includeJsonResponseFormat = shouldRequestJsonObject),
                providerName = config.providerDisplayLabel,
                model = model
            )
        } catch (http: CloudAiHttpException) {
            val msgLower = http.message.orEmpty().lowercase()
            val rejectedResponseFormat = shouldRequestJsonObject &&
                http.statusCode == 400 &&
                (msgLower.contains("response_format") || msgLower.contains("json_object"))
            if (rejectedResponseFormat) {
                Log.i(
                    TAG,
                    "Model $model rejected response_format=json_object; retrying without response_format."
                )
                executeRequest(
                    request = buildRequest(includeJsonResponseFormat = false),
                    providerName = config.providerDisplayLabel,
                    model = model
                )
            } else {
                throw http
            }
        }

        val root = json.parseToJsonElement(bodyString).jsonObject
        val messageObj = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject
        val contentEl = messageObj?.get("content")
        val text = when (contentEl) {
            is JsonPrimitive -> contentEl.contentOrNull.orEmpty()
            is JsonArray -> contentEl.mapNotNull {
                (it as? JsonObject)?.get("text")?.let { t -> (t as? JsonPrimitive)?.contentOrNull }
            }.joinToString("\n")
            else -> ""
        }.trim()

        if (text.isBlank()) {
            throw IOException("${config.providerDisplayLabel} returned an empty response.")
        }
        return text
    }

    private fun executeRequest(request: Request, providerName: String, model: String): String {
        try {
            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.isSuccessful) return body

                val apiErrorMsg = extractApiErrorMessage(body)
                val exactDetail = apiErrorMsg.ifBlank {
                    response.message.ifBlank {
                        body.trim().take(240).ifBlank { "Request failed" }
                    }
                }
                val formattedError = "HTTP ${response.code}:$exactDetail"
                Log.w(TAG, "$providerName ($model)$formattedError")
                if (response.code == 429) {
                    val retryAfterSec = parseRetryAfterSeconds(
                        retryAfterHeader = response.header("Retry-After"),
                        errorText = exactDetail
                    )
                    throw CloudAiRateLimitException(formattedError, retryAfterSec)
                }
                throw CloudAiHttpException(response.code, formattedError)
            }
        } catch (http: CloudAiHttpException) {
            throw http
        } catch (e: UnknownHostException) {
            throw IOException("No internet connection — couldn't reach $providerName.")
        } catch (e: SocketTimeoutException) {
            throw IOException("Connection to $providerName timed out. Check your signal and try again.")
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException(e.message ?: "Unexpected error calling $providerName.")
        }
    }

    private fun parseRetryAfterSeconds(retryAfterHeader: String?, errorText: String): Long? {
        val trimmedHeader = retryAfterHeader?.trim().orEmpty()
        if (trimmedHeader.isNotBlank()) {
            trimmedHeader.toDoubleOrNull()?.let { numericSeconds ->
                if (numericSeconds > 0.0) {
                    return kotlin.math.ceil(numericSeconds).toLong().coerceIn(1L, 120L)
                }
            }
            // RFC 7231 HTTP-date fallback (e.g. "Tue, 01 Dec 2026 23:25:00 GMT")
            runCatching {
                val fmt = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US)
                val targetMillis = fmt.parse(trimmedHeader)?.time ?: return@runCatching null
                val deltaSec = kotlin.math.ceil((targetMillis - System.currentTimeMillis()) / 1000.0).toLong()
                if (deltaSec > 0L) deltaSec.coerceIn(1L, 120L) else null
            }.getOrNull()?.let { return it }
        }

        // Fallback: parse provider messages like "Please try again in 8.42s"
        val match = Regex("""try again in\s+(\d+(?:\.\d+)?)\s*s""", RegexOption.IGNORE_CASE)
            .find(errorText)
        val parsedSec = match?.groupValues?.getOrNull(1)?.toDoubleOrNull()
        if (parsedSec != null && parsedSec > 0.0) {
            return kotlin.math.ceil(parsedSec).toLong().coerceIn(1L, 120L)
        }
        return null
    }

    private fun extractApiErrorMessage(rawBody: String): String {
        if (rawBody.isBlank()) return ""
        return runCatching {
            val element = json.parseToJsonElement(rawBody)
            val obj = when (element) {
                is JsonObject -> element
                is JsonArray -> element.firstOrNull() as? JsonObject
                else -> null
            } ?: return@runCatching ""
            val errObj = obj["error"]?.jsonObject
            val message = errObj?.get("message")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val status = errObj?.get("status")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val reason = errObj?.get("details")?.jsonArray
                ?.firstNotNullOfOrNull { detail ->
                    (detail as? JsonObject)?.get("reason")?.jsonPrimitive?.contentOrNull?.trim()
                }
                .orEmpty()
            when {
                message.isNotBlank() && reason.isNotBlank() && !message.contains(reason, ignoreCase = true) ->
                    "$reason —$message"
                message.isNotBlank() -> message
                reason.isNotBlank() -> reason
                status.isNotBlank() -> status
                else -> obj["message"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            }
        }.getOrDefault("")
    }

    private fun parseJsonElementLeniently(cleaned: String): JsonElement {
        val trimmed = cleaned.trim()
        try {
            return json.parseToJsonElement(trimmed)
        } catch (firstErr: SerializationException) {
            val objStart = trimmed.indexOf('{')
            val objEnd = trimmed.lastIndexOf('}')
            val arrStart = trimmed.indexOf('[')
            val arrEnd = trimmed.lastIndexOf(']')

            val candidate = when {
                objStart >= 0 && objEnd > objStart && (arrStart < 0 || objStart <= arrStart) ->
                    trimmed.substring(objStart, objEnd + 1)
                arrStart >= 0 && arrEnd > arrStart ->
                    trimmed.substring(arrStart, arrEnd + 1)
                objStart >= 0 && objEnd > objStart ->
                    trimmed.substring(objStart, objEnd + 1)
                else -> throw firstErr
            }
            if (candidate == trimmed) throw firstErr
            return json.parseToJsonElement(candidate)
        }
    }

    internal fun parseBatchJson(raw: String, expectedCount: Int): List<CloudAiBatchItemResult> {
        val cleaned = stripCodeFences(raw)
        val root = parseJsonElementLeniently(cleaned)
        val arr: JsonArray = when (root) {
            is JsonArray -> root
            is JsonObject -> {
                (root["items"] as? JsonArray)
                    ?: (root["results"] as? JsonArray)
                    ?: (root["photos"] as? JsonArray)
                    ?: (root["images"] as? JsonArray)
                    ?: (root["data"] as? JsonArray)
                    ?: root.values.firstOrNull { it is JsonArray } as? JsonArray
                    ?: if (root.containsKey("summary") || root.containsKey("tags") || root.containsKey("category")) {
                        JsonArray(listOf(root))
                    } else {
                        throw SerializationException("Expected JSON object with an 'items' array.")
                    }
            }
            else -> throw SerializationException("Expected JSON object or array for batch indexing.")
        }
        return arr.mapIndexedNotNull { pos, element ->
            val obj = element as? JsonObject ?: return@mapIndexedNotNull null
            val idx = (obj["index"] as? JsonPrimitive)?.intOrNull ?: pos
            if (idx !in 0 until expectedCount) return@mapIndexedNotNull null
            parseResultObject(idx, obj)
        }
    }

    internal fun parseSingleJson(raw: String): CloudAiBatchItemResult {
        val cleaned = stripCodeFences(raw)
        val root = parseJsonElementLeniently(cleaned)
        val obj = when (root) {
            is JsonObject -> (root["items"] as? JsonArray)?.firstOrNull() as? JsonObject ?: root
            is JsonArray -> root.firstOrNull() as? JsonObject
                ?: throw SerializationException("Expected JSON object for item analysis.")
            else -> throw SerializationException("Expected JSON object for item analysis.")
        }
        return parseResultObject(0, obj)
    }

    internal fun parseVideoMomentsJson(
        raw: String,
        maxDurationMillis: Long,
        fallbackFrameTimestampsMs: List<Long> = emptyList()
    ): List<CloudAiVideoMoment> {
        val cleaned = stripCodeFences(raw)
        val root = parseJsonElementLeniently(cleaned)
        val arr: JsonArray = when (root) {
            is JsonArray -> root
            is JsonObject -> {
                (root["moments"] as? JsonArray)
                    ?: (root["items"] as? JsonArray)
                    ?: (root["frames"] as? JsonArray)
                    ?: (root["results"] as? JsonArray)
                    ?: (root["data"] as? JsonArray)
                    ?: root.values.firstOrNull { it is JsonArray } as? JsonArray
                    ?: if (root.containsKey("summary") || root.containsKey("timestampMs")) {
                        JsonArray(listOf(root))
                    } else {
                        throw SerializationException("Expected JSON array of video moments.")
                    }
            }
            else -> throw SerializationException("Expected JSON array of video moments.")
        }

        val parsed = arr.mapIndexedNotNull { pos, element ->
            val obj = element as? JsonObject ?: return@mapIndexedNotNull null
            val rawTimestamp = parseFlexibleTimestampMs(
                obj = obj,
                fallbackMs = fallbackFrameTimestampsMs.getOrNull(pos)
            ) ?: return@mapIndexedNotNull null

            val clampedTs = if (maxDurationMillis > 0L) {
                rawTimestamp.coerceIn(0L, maxDurationMillis)
            } else {
                rawTimestamp.coerceAtLeast(0L)
            }

            val summary = (obj["summary"] as? JsonPrimitive)?.contentOrNull
                ?.trim()
                ?.takeIf { !it.equals("null", ignoreCase = true) }
                .orEmpty()
            val ocrText = (obj["ocrText"] ?: obj["ocr_text"])
                ?.let { it as? JsonPrimitive }
                ?.contentOrNull
                ?.trim()
                ?.takeIf { !it.equals("null", ignoreCase = true) }
                .orEmpty()

            val keywordsEl = obj["keywords"] ?: obj["searchKeywords"] ?: obj["search_keywords"] ?: obj["tags"]
            val keywords = when (keywordsEl) {
                is JsonArray -> keywordsEl
                    .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() }
                    .filter { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                    .distinct()
                    .take(25)
                    .joinToString(", ")
                is JsonPrimitive -> keywordsEl.contentOrNull.orEmpty()
                    .takeIf { !it.equals("null", ignoreCase = true) }
                    .orEmpty()
                    .split(',', ';', '\n')
                    .map { it.trim().lowercase() }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .take(25)
                    .joinToString(", ")
                else -> ""
            }

            if (summary.isBlank() && ocrText.isBlank() && keywords.isBlank()) {
                return@mapIndexedNotNull null
            }

            CloudAiVideoMoment(
                timestampMs = clampedTs,
                summary = summary,
                ocrText = ocrText,
                keywords = keywords
            )
        }.sortedBy { it.timestampMs }

        return parsed
    }

    private fun parseFlexibleTimestampMs(obj: JsonObject, fallbackMs: Long?): Long? {
        val candidates = listOf(
            obj["timestampMs"],
            obj["timestamp_ms"],
            obj["timeMs"],
            obj["time_ms"],
            obj["timestamp"],
            obj["time"],
            obj["timecode"]
        )
        for (el in candidates) {
            val prim = el as? JsonPrimitive ?: continue
            prim.longOrNull?.let { num ->
                if (num >= 0L) return num
            }
            val text = prim.contentOrNull?.trim()?.takeIf {
                it.isNotBlank() && !it.equals("null", ignoreCase = true)
            } ?: continue
            parseClockTimestampToMs(text)?.let { return it }
        }
        return fallbackMs?.coerceAtLeast(0L)
    }

    private fun parseClockTimestampToMs(raw: String): Long? {
        val trimmed = raw.trim()
        trimmed.toLongOrNull()?.let { return it.coerceAtLeast(0L) }
        if (trimmed.endsWith("ms", ignoreCase = true)) {
            trimmed.dropLast(2).trim().toLongOrNull()?.let { return it.coerceAtLeast(0L) }
        }
        if (trimmed.endsWith("s", ignoreCase = true) && !trimmed.contains(':')) {
            trimmed.dropLast(1).trim().toDoubleOrNull()?.let { sec ->
                if (sec >= 0.0) return (sec * 1_000.0).toLong()
            }
        }
        val parts = trimmed.split(':').map { it.trim().toLongOrNull() }
        if (parts.any { it == null }) return null
        return when (parts.size) {
            2 -> {
                val mins = parts[0] ?: return null
                val secs = parts[1] ?: return null
                if (mins >= 0L && secs in 0L..59L) (mins * 60L + secs) * 1_000L else null
            }
            3 -> {
                val hrs = parts[0] ?: return null
                val mins = parts[1]!!
                val secs = parts[2]!!
                if (hrs >= 0L && mins in 0L..59L && secs in 0L..59L) {
                    (hrs * 3_600L + mins * 60L + secs) * 1_000L
                } else null
            }
            else -> null
        }
    }

    private fun parseResultObject(index: Int, obj: JsonObject): CloudAiBatchItemResult {
        val summary = (obj["summary"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val tags = when (val tagsEl = obj["tags"]) {
            is JsonArray -> tagsEl
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() }
                .filter { it.isNotBlank() }
                .distinct()
                .take(8)
            is JsonPrimitive -> tagsEl.contentOrNull.orEmpty()
                .split(',', ';')
                .map { it.trim().lowercase() }
                .filter { it.isNotBlank() }
                .distinct()
                .take(8)
            else -> emptyList()
        }
        val rawCat = (obj["category"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val normalizedCat = com.vaultshot.app.data.model.DynamicCategoryHelper.normalizeDisplayCategory(rawCat)
            ?: ScreenshotCategory.OTHER.name

        val rawOcr = (obj["ocrText"] as? JsonPrimitive)?.contentOrNull
            ?.trim()
            ?.takeIf { !it.equals("null", ignoreCase = true) }

        val searchKeywordsEl = obj["searchKeywords"]
            ?: obj["search_keywords"]
            ?: obj["keywords"]
        val parsedSearchKeywords = when (searchKeywordsEl) {
            is JsonArray -> searchKeywordsEl
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() }
                .filter { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                .distinct()
                .take(40)
                .joinToString(", ")
            is JsonPrimitive -> searchKeywordsEl.contentOrNull.orEmpty()
                .takeIf { !it.equals("null", ignoreCase = true) }
                .orEmpty()
                .split(',', ';', '\n')
                .map { it.trim().lowercase() }
                .filter { it.isNotBlank() }
                .distinct()
                .take(40)
                .joinToString(", ")
            else -> ""
        }

        val rawDeadline = listOf(
            obj["deadlineDate"],
            obj["deadline_date"],
            obj["expiryDate"],
            obj["expirationDate"],
            obj["eventDate"]
        ).firstNotNullOfOrNull { el ->
            (el as? JsonPrimitive)?.contentOrNull
                ?.trim()
                ?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) && !it.equals("none", ignoreCase = true) }
        }
        val deadlineMillis = rawDeadline?.let { parseFlexibleDeadlineDate(it) }
        val rawDeadlineLabel = (obj["deadlineLabel"] ?: obj["deadline_label"])
            ?.let { it as? JsonPrimitive }
            ?.contentOrNull
            ?.trim()
            ?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }

        return CloudAiBatchItemResult(
            index = index,
            summary = summary,
            tags = tags,
            category = normalizedCat,
            ocrText = rawOcr,
            searchKeywords = parsedSearchKeywords,
            deadlineDateMillis = deadlineMillis,
            deadlineLabel = if (deadlineMillis != null) (rawDeadlineLabel ?: "Deadline") else null
        )
    }

    private fun parseFlexibleDeadlineDate(rawDate: String): Long? {
        val trimmed = rawDate.trim()
        // 1. Preferred ISO YYYY-MM-DD (or YYYY/MM/DD, including ISO timestamps)
        Regex("""^(\d{4})[-/](\d{1,2})[-/](\d{1,2})""").find(trimmed)?.let { match ->
            val year = match.groupValues[1].toIntOrNull()
            val month = match.groupValues[2].toIntOrNull()
            val day = match.groupValues[3].toIntOrNull()
            if (year != null && month != null && day != null) {
                return buildDeadlineMillis(year, month, day)
            }
        }
        // 2. Named month formats: "DECEMBER 18, 2026" / "Dec 18, 2026"
        Regex(
            """\b(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\.?\s+(\d{1,2})(?:st|nd|rd|th)?(?:\s*,?\s*|\s+)(\d{4})\b""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)?.let { match ->
            val month = parseMonthNumber(match.groupValues[1])
            val day = match.groupValues[2].toIntOrNull()
            val year = match.groupValues[3].toIntOrNull()
            if (month != null && day != null && year != null) {
                return buildDeadlineMillis(year, month, day)
            }
        }
        // 3. Day-first named month: "18 December 2026" / "18 Dec 2026"
        Regex(
            """\b(\d{1,2})(?:st|nd|rd|th)?\s+(?:of\s+)?(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\.?(?:\s*,?\s*|\s+)(\d{4})\b""",
            RegexOption.IGNORE_CASE
        ).find(trimmed)?.let { match ->
            val day = match.groupValues[1].toIntOrNull()
            val month = parseMonthNumber(match.groupValues[2])
            val year = match.groupValues[3].toIntOrNull()
            if (month != null && day != null && year != null) {
                return buildDeadlineMillis(year, month, day)
            }
        }
        // 4. Numeric DD/MM/YYYY or MM/DD/YYYY
        Regex("""^(\d{1,2})[/.-](\d{1,2})[/.-](\d{4})$""").find(trimmed)?.let { match ->
            val a = match.groupValues[1].toIntOrNull() ?: return@let
            val b = match.groupValues[2].toIntOrNull() ?: return@let
            val year = match.groupValues[3].toIntOrNull() ?: return@let
            val (month, day) = when {
                a > 12 && b in 1..12 -> b to a
                b > 12 && a in 1..12 -> a to b
                else -> a to b
            }
            return buildDeadlineMillis(year, month, day)
        }
        return null
    }

    private fun parseMonthNumber(token: String): Int? = when (token.lowercase(java.util.Locale.US).take(3)) {
        "jan" -> 1
        "feb" -> 2
        "mar" -> 3
        "apr" -> 4
        "may" -> 5
        "jun" -> 6
        "jul" -> 7
        "aug" -> 8
        "sep" -> 9
        "oct" -> 10
        "nov" -> 11
        "dec" -> 12
        else -> null
    }

    private fun buildDeadlineMillis(year: Int, month: Int, day: Int): Long? {
        if (year !in 2020..2040 || month !in 1..12 || day !in 1..31) return null
        val cal = java.util.Calendar.getInstance().apply {
            isLenient = false
            set(java.util.Calendar.YEAR, year)
            set(java.util.Calendar.MONTH, month - 1)
            set(java.util.Calendar.DAY_OF_MONTH, day)
            set(java.util.Calendar.HOUR_OF_DAY, 18)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        return runCatching { cal.timeInMillis }.getOrNull()
    }

    private fun stripCodeFences(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val firstNewline = trimmed.indexOf('\n')
        val body = if (firstNewline > 0) trimmed.substring(firstNewline + 1) else trimmed.removePrefix("```")
        return body.removeSuffix("```").trim()
    }

    companion object {
        private const val TAG = "CloudAiClient"
        private const val GEMINI_MODELS_URL = "https://generativelanguage.googleapis.com/v1beta/models"
        private val GEMINI_IMAGE_EDIT_MODELS = listOf(
            "gemini-3.1-flash-image-preview",
            "gemini-2.5-flash-image"
        )
        private val OPENAI_IMAGE_EDIT_MODELS = listOf(
            "gpt-image-2.5-flare",
            "gpt-image-1.5"
        )
        private val OPENROUTER_IMAGE_EDIT_MODELS = listOf(
            "google/gemini-3.1-flash-image-preview",
            "google/gemini-2.5-flash-image"
        )
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val MAX_EXPANDED_QUERY_TERMS = 6
        private val FORBIDDEN_EXPANSION_FILLER_WORDS = setOf(
            "photo", "photos", "image", "images", "picture", "pictures", "pic", "pics",
            "meme", "memes", "cool", "action", "actions", "pose", "poses", "posing",
            "show", "shows", "showing", "style", "styles", "video", "videos",
            "screenshot", "screenshots", "shot", "shots", "visual", "visuals",
            "media", "scene", "scenes", "view", "views", "moment", "moments",
            "content", "aesthetic", "vibe", "vibes", "nice", "good", "best", "look", "looks"
        )

        fun encodeCompressedJpeg(
            context: Context,
            uriString: String,
            maxDimensionPx: Int,
            quality: Int = 78
        ): ByteArray? {
            if (uriString.isBlank()) return null
            return runCatching {
                val uri = Uri.parse(uriString)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                openUriStream(context, uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, bounds)
                }
                val rawW = bounds.outWidth
                val rawH = bounds.outHeight
                if (rawW <= 0 || rawH <= 0) return null

                var sampleSize = 1
                val maxSide = maxOf(rawW, rawH)
                while (maxSide / (sampleSize * 2) >= maxDimensionPx) {
                    sampleSize *= 2
                }

                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                val decoded = openUriStream(context, uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, decodeOpts)
                } ?: return null

                val longest = maxOf(decoded.width, decoded.height)
                val finalBitmap = if (longest > maxDimensionPx) {
                    val scale = maxDimensionPx.toFloat() / longest.toFloat()
                    val targetW = (decoded.width * scale).toInt().coerceAtLeast(1)
                    val targetH = (decoded.height * scale).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                        if (it !== decoded) decoded.recycle()
                    }
                } else {
                    decoded
                }

                ByteArrayOutputStream().use { out ->
                    finalBitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    finalBitmap.recycle()
                    out.toByteArray()
                }
            }.getOrNull()
        }

        fun encodeBitmapToJpeg(
            bitmap: Bitmap,
            maxDimensionPx: Int = 1440,
            quality: Int = 84
        ): ByteArray? {
            if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
            return runCatching {
                val longest = maxOf(bitmap.width, bitmap.height)
                val scaled: Bitmap? = if (longest > maxDimensionPx) {
                    val scale = maxDimensionPx.toFloat() / longest.toFloat()
                    val targetW = (bitmap.width * scale).toInt().coerceAtLeast(1)
                    val targetH = (bitmap.height * scale).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
                } else {
                    null
                }
                val toEncode = scaled ?: bitmap
                try {
                    ByteArrayOutputStream().use { out ->
                        toEncode.compress(Bitmap.CompressFormat.JPEG, quality, out)
                        out.toByteArray()
                    }
                } finally {
                    if (scaled != null && scaled !== bitmap && !scaled.isRecycled) {
                        scaled.recycle()
                    }
                }
            }.getOrNull()
        }

        fun encodeBitmapToPng(
            bitmap: Bitmap,
            maxDimensionPx: Int = 1024
        ): ByteArray? {
            if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
            return runCatching {
                val longest = maxOf(bitmap.width, bitmap.height)
                val scaled: Bitmap? = if (longest > maxDimensionPx) {
                    val scale = maxDimensionPx.toFloat() / longest.toFloat()
                    val targetW = (bitmap.width * scale).toInt().coerceAtLeast(1)
                    val targetH = (bitmap.height * scale).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
                } else {
                    null
                }
                val toEncode = scaled ?: bitmap
                try {
                    ByteArrayOutputStream().use { out ->
                        toEncode.compress(Bitmap.CompressFormat.PNG, 100, out)
                        out.toByteArray()
                    }
                } finally {
                    if (scaled != null && scaled !== bitmap && !scaled.isRecycled) {
                        scaled.recycle()
                    }
                }
            }.getOrNull()
        }

        private fun openUriStream(context: Context, uri: Uri) = when (uri.scheme) {
            "file" -> uri.path?.let { File(it) }?.takeIf { it.exists() }?.inputStream()
            else -> context.contentResolver.openInputStream(uri)
        }
    }
}