package com.example.domain.translate

import android.util.Log
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

class TranslationDownloadTimeoutException(message: String) : Exception(message)

/**
 * 100% on-device Language Identification & ML Kit Translation engine with
 * automatic RemoteModelManager download checks and lifecycle-safe cleanup.
 */
object OnDeviceTranslateEngine {

    private const val TAG = "OnDeviceTranslateEngine"
    private const val MODEL_DOWNLOAD_TIMEOUT_MS = 35_000L
    private const val MODEL_QUERY_TIMEOUT_MS = 12_000L
    const val TIMEOUT_USER_MESSAGE =
        "Download took too long. If this persists, verify Google Play Services is enabled and connected to cellular/Wi-Fi."

    suspend fun detectLanguage(combinedText: String): String? = withContext(Dispatchers.Default) {
        val cleaned = combinedText.trim()
        if (cleaned.length < 2) return@withContext null

        val identifier = LanguageIdentification.getClient(
            LanguageIdentificationOptions.Builder()
                .setConfidenceThreshold(0.35f)
                .build()
        )
        try {
            val rawTag = suspendCancellableCoroutine<String?> { continuation ->
                identifier.identifyLanguage(cleaned.take(2500))
                    .addOnSuccessListener { tag ->
                        if (continuation.isActive) {
                            continuation.resume(tag)
                        }
                    }
                    .addOnFailureListener { error ->
                        Log.w(TAG, "Language ID failed: ${error.message}")
                        if (continuation.isActive) {
                            continuation.resume(null)
                        }
                    }
            }
            TranslateLanguageCatalog.mapIdentifiedTagToTranslateCode(rawTag)
        } finally {
            runCatching { identifier.close() }
        }
    }

    suspend fun getDownloadedLanguageCodes(): Set<String> = withContext(Dispatchers.IO) {
        val manager = RemoteModelManager.getInstance()
        withTimeoutOrNull(MODEL_QUERY_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                manager.getDownloadedModels(TranslateRemoteModel::class.java)
                    .addOnCompleteListener { task ->
                        if (!continuation.isActive) return@addOnCompleteListener
                        if (task.isSuccessful) {
                            val codes = task.result?.map { it.language }?.toSet().orEmpty()
                            continuation.resume(codes)
                        } else {
                            Log.w(TAG, "Failed querying downloaded language packs: ${task.exception?.message}")
                            continuation.resume(emptySet())
                        }
                    }
            }
        } ?: emptySet()
    }

    suspend fun isLanguageModelDownloaded(languageCode: String): Boolean = withContext(Dispatchers.IO) {
        val manager = RemoteModelManager.getInstance()
        val model = TranslateRemoteModel.Builder(languageCode).build()
        withTimeoutOrNull(MODEL_QUERY_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                manager.isModelDownloaded(model)
                    .addOnCompleteListener { task ->
                        if (!continuation.isActive) return@addOnCompleteListener
                        continuation.resume(task.isSuccessful && task.result == true)
                    }
            }
        } ?: false
    }

    suspend fun downloadLanguageModel(
        languageCode: String,
        requireWifi: Boolean = false
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val manager = RemoteModelManager.getInstance()
        val model = TranslateRemoteModel.Builder(languageCode).build()

        // Check whether the pack is already downloaded before triggering a network download.
        if (isLanguageModelDownloaded(languageCode)) {
            return@withContext Result.success(Unit)
        }

        val conditions = DownloadConditions.Builder().apply {
            if (requireWifi) {
                requireWifi()
            }
        }.build()

        val timedResult = withTimeoutOrNull(MODEL_DOWNLOAD_TIMEOUT_MS) {
            suspendCancellableCoroutine<Result<Unit>> { continuation ->
                manager.download(model, conditions)
                    .addOnSuccessListener {
                        if (continuation.isActive) {
                            continuation.resume(Result.success(Unit))
                        }
                    }
                    .addOnFailureListener { exception ->
                        Log.w(TAG, "Download error for '$languageCode': ${exception.localizedMessage}", exception)
                        if (continuation.isActive) {
                            continuation.resume(Result.failure(exception))
                        }
                    }
                    .addOnCanceledListener {
                        Log.w(TAG, "Download canceled for language pack '$languageCode'")
                        if (continuation.isActive) {
                            continuation.resume(
                                Result.failure(IllegalStateException("Download was canceled by the system"))
                            )
                        }
                    }
            }
        }

        timedResult ?: Result.failure(
            TranslationDownloadTimeoutException(TIMEOUT_USER_MESSAGE)
        )
    }

    suspend fun deleteLanguageModel(languageCode: String): Result<Unit> = withContext(Dispatchers.IO) {
        val manager = RemoteModelManager.getInstance()
        val model = TranslateRemoteModel.Builder(languageCode).build()
        suspendCancellableCoroutine { continuation ->
            manager.deleteDownloadedModel(model)
                .addOnSuccessListener {
                    if (continuation.isActive) {
                        continuation.resume(Result.success(Unit))
                    }
                }
                .addOnFailureListener { error ->
                    Log.w(TAG, "Failed deleting language pack '$languageCode': ${error.message}", error)
                    if (continuation.isActive) {
                        continuation.resume(Result.failure(error))
                    }
                }
                .addOnCanceledListener {
                    if (continuation.isActive) {
                        continuation.resume(
                            Result.failure(IllegalStateException("Delete request was canceled"))
                        )
                    }
                }
        }
    }

    suspend fun translateBlocks(
        blocks: List<DetectedOcrBlock>,
        sourceLang: String,
        targetLang: String,
        requireWifi: Boolean = false,
        onDownloadStateChange: (isDownloading: Boolean, statusLabel: String) -> Unit
    ): Result<List<TranslatedBlock>> = withContext(Dispatchers.IO) {
        if (blocks.isEmpty()) {
            return@withContext Result.success(emptyList())
        }

        if (sourceLang == targetLang) {
            val passthrough = blocks.map { block ->
                TranslatedBlock(
                    id = block.id,
                    originalText = block.originalText,
                    translatedText = block.originalText,
                    boundingBox = block.boundingBox,
                    sampledBgColor = block.sampledBgColor,
                    textColor = block.textColor,
                    estimatedLineHeightPx = block.estimatedLineHeightPx
                )
            }
            return@withContext Result.success(passthrough)
        }

        val options = TranslatorOptions.Builder()
            .setSourceLanguage(sourceLang)
            .setTargetLanguage(targetLang)
            .build()
        val translator: Translator = Translation.getClient(options)

        try {
            val sourceReady = sourceLang == TranslateLanguage.ENGLISH || isLanguageModelDownloaded(sourceLang)
            val targetReady = targetLang == TranslateLanguage.ENGLISH || isLanguageModelDownloaded(targetLang)

            if (!sourceReady || !targetReady) {
                val missingNames = buildList {
                    if (!sourceReady) add(TranslateLanguageCatalog.displayNameFor(sourceLang))
                    if (!targetReady) add(TranslateLanguageCatalog.displayNameFor(targetLang))
                }.joinToString(" & ")

                onDownloadStateChange(
                    true,
                    "Downloading $missingNames offline pack (~30 MB)…"
                )

                val downloadResult = downloadModelIfNeeded(translator, requireWifi)
                if (downloadResult.isFailure) {
                    return@withContext Result.failure(
                        downloadResult.exceptionOrNull()
                            ?: IllegalStateException("Failed to download offline translation model")
                    )
                }
            }

            onDownloadStateChange(
                false,
                "Translating ${blocks.size} text block${if (blocks.size == 1) "" else "s"}…"
            )

            val translatedList = ArrayList<TranslatedBlock>(blocks.size)
            for (block in blocks) {
                val normalizedInput = normalizeBlockForTranslation(block.originalText)
                val translatedText = translateSingleText(translator, normalizedInput)
                    .ifBlank { block.originalText }
                translatedList.add(
                    TranslatedBlock(
                        id = block.id,
                        originalText = block.originalText,
                        translatedText = translatedText,
                        boundingBox = block.boundingBox,
                        sampledBgColor = block.sampledBgColor,
                        textColor = block.textColor,
                        estimatedLineHeightPx = block.estimatedLineHeightPx
                    )
                )
            }
            Result.success(translatedList)
        } catch (e: Exception) {
            Log.e(TAG, "Translation failed: ${e.message}", e)
            Result.failure(e)
        } finally {
            runCatching { translator.close() }
        }
    }

    private suspend fun downloadModelIfNeeded(
        translator: Translator,
        requireWifi: Boolean
    ): Result<Unit> {
        val conditions = DownloadConditions.Builder().apply {
            if (requireWifi) {
                requireWifi()
            }
        }.build()
        val timedResult = withTimeoutOrNull(MODEL_DOWNLOAD_TIMEOUT_MS) {
            suspendCancellableCoroutine<Result<Unit>> { continuation ->
                translator.downloadModelIfNeeded(conditions)
                    .addOnSuccessListener {
                        if (continuation.isActive) {
                            continuation.resume(Result.success(Unit))
                        }
                    }
                    .addOnFailureListener { exception ->
                        if (continuation.isActive) {
                            continuation.resume(Result.failure(exception))
                        }
                    }
                    .addOnCanceledListener {
                        if (continuation.isActive) {
                            continuation.resume(
                                Result.failure(IllegalStateException("Download was canceled by the system"))
                            )
                        }
                    }
            }
        }
        return timedResult ?: Result.failure(
            TranslationDownloadTimeoutException(TIMEOUT_USER_MESSAGE)
        )
    }

    private suspend fun translateSingleText(translator: Translator, text: String): String {
        return suspendCancellableCoroutine { continuation ->
            translator.translate(text)
                .addOnSuccessListener { translated ->
                    if (continuation.isActive) {
                        continuation.resume(translated.trim())
                    }
                }
                .addOnFailureListener {
                    if (continuation.isActive) {
                        continuation.resume(text)
                    }
                }
        }
    }

    /**
     * Joins soft-wrapped lines inside a single OCR paragraph so ML Kit produces natural
     * grammar while preserving intentional bullet/list breaks.
     */
    private fun normalizeBlockForTranslation(raw: String): String {
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size <= 1) return lines.firstOrNull().orEmpty()
        val looksLikeList = lines.any {
            it.startsWith("•") || it.startsWith("-") || it.startsWith("*") || Regex("^\\d+[.)]\\s").containsMatchIn(it)
        }
        return if (looksLikeList) {
            lines.joinToString("\n")
        } else {
            lines.joinToString(" ")
        }
    }
}
