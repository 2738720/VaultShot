package com.vaultshot.app.domain.translate

import android.graphics.Rect
import com.google.mlkit.nl.translate.TranslateLanguage
import java.util.Locale

data class SupportedLanguage(
    val mlKitCode: String,
    val displayName: String,
    val nativeName: String
)

data class DetectedOcrBlock(
    val id: Int,
    val originalText: String,
    val boundingBox: Rect,
    val sampledBgColor: Int,
    val textColor: Int,
    val estimatedLineHeightPx: Float
)

data class TranslatedBlock(
    val id: Int,
    val originalText: String,
    val translatedText: String,
    val boundingBox: Rect,
    val sampledBgColor: Int,
    val textColor: Int,
    val estimatedLineHeightPx: Float
)

object TranslateLanguageCatalog {

    val allLanguages: List<SupportedLanguage> by lazy {
        TranslateLanguage.getAllLanguages()
            .map { code ->
                val locale = Locale.forLanguageTag(code)
                val englishName = locale.getDisplayLanguage(Locale.ENGLISH)
                    .replaceFirstChar { it.titlecase(Locale.ENGLISH) }
                    .ifBlank { code.uppercase(Locale.ENGLISH) }
                val nativeName = locale.getDisplayLanguage(locale)
                    .replaceFirstChar { it.titlecase(locale) }
                    .ifBlank { englishName }
                SupportedLanguage(
                    mlKitCode = code,
                    displayName = englishName,
                    nativeName = nativeName
                )
            }
            .sortedBy { it.displayName }
    }

    fun displayNameFor(mlKitCode: String): String {
        return allLanguages.firstOrNull { it.mlKitCode == mlKitCode }?.displayName
            ?: Locale.forLanguageTag(mlKitCode).getDisplayLanguage(Locale.ENGLISH)
                .replaceFirstChar { it.titlecase(Locale.ENGLISH) }
                .ifBlank { mlKitCode.uppercase(Locale.ENGLISH) }
    }

    fun resolveSystemTargetLanguage(): String {
        val defaultLocale = Locale.getDefault()
        val byTag = TranslateLanguage.fromLanguageTag(defaultLocale.toLanguageTag())
        if (byTag != null) return byTag
        val byLang = TranslateLanguage.fromLanguageTag(defaultLocale.language)
        if (byLang != null) return byLang
        return TranslateLanguage.ENGLISH
    }

    fun mapIdentifiedTagToTranslateCode(tag: String?): String? {
        if (tag.isNullOrBlank() || tag.equals("und", ignoreCase = true)) return null
        TranslateLanguage.fromLanguageTag(tag)?.let { return it }
        val baseLang = tag.substringBefore('-').lowercase(Locale.ENGLISH)
        return TranslateLanguage.fromLanguageTag(baseLang)
    }
}
