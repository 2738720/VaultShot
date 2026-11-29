package com.example.domain.live

import com.example.data.local.ScreenshotEntity
import com.example.domain.ai.LocalAiAnalyzer
import com.example.domain.ai.ModelStatus
import com.example.ui.util.DateFormatters

data class ComparisonColumn(
    val entity: ScreenshotEntity,
    val title: String,
    val price: String?,
    val rating: String?,
    val specs: List<String>,
    val dateInfo: String?,
    val highlights: List<String>
)

data class LlmItemProsCons(
    val itemTitle: String,
    val pros: String,
    val cons: String
)

data class ComparisonAnalysis(
    val columns: List<ComparisonColumn>,
    val llmSummary: String? = null,
    val llmProsCons: List<LlmItemProsCons> = emptyList(),
    val llmVerdict: String? = null,
    val poweredByLlm: Boolean = false,
    val modelName: String? = null
)

object CompareEngine {

    private val priceRegex = Regex("""(?:\$|€|£|CAD\s*\$?|USD\s*\$?)\s?\d{1,3}(?:,\d{3})*(?:\.\d{2})?""")
    private val ratingRegex = Regex("""\b([1-5]\.\d)\s*(?:/\s*5|out of 5|stars?|★)\b""", RegexOption.IGNORE_CASE)
    private val specRegex = Regex(
        """\b\d+(?:\.\d+)?\s*(?:GB|TB|MB|GHz|MHz|Hz|mAh|W|Wh|MP|mm|cm|in|inch|inches|oz|lb|lbs|kg|g|ml|L|hrs?|hours?|mins?|min|fps|px|K|nits)\b""",
        RegexOption.IGNORE_CASE
    )
    private val noiseLineRegex = Regex("""^(?:\d{1,2}:\d{2}|5G|4G|LTE|\d{1,3}%)$""", RegexOption.IGNORE_CASE)

    fun buildTable(items: List<ScreenshotEntity>): ComparisonAnalysis {
        val columns = items.mapIndexed { idx, entity ->
            val ocr = entity.ocrText
            val lines = ocr.lines()
                .map { it.trim() }
                .filter { it.length >= 3 && !noiseLineRegex.matches(it) }

            val title = entity.aiSummary
                .takeIf { it.isNotBlank() }
                ?.take(46)
                ?: lines.firstOrNull()?.take(46)
                ?: "Item ${idx + 1}"

            val price = priceRegex.find(ocr)?.value?.trim()
                ?: priceRegex.find(entity.aiSummary)?.value?.trim()

            val ratingMatch = ratingRegex.find(ocr)
            val rating = ratingMatch?.groupValues?.getOrNull(1)?.let { "$it / 5" }

            val specs = specRegex.findAll(ocr)
                .map { it.value.trim() }
                .distinctBy { it.lowercase() }
                .take(5)
                .toList()

            val dateInfo = entity.expirationDateMillis?.let {
                "${entity.expirationLabel ?: "Date"}: ${DateFormatters.formatShortDate(it)}"
            } ?: DateFormatters.formatShortDate(entity.capturedAtMillis)

            val highlights = lines
                .filter { it.length in 6..72 }
                .distinct()
                .take(4)

            ComparisonColumn(
                entity = entity,
                title = title,
                price = price,
                rating = rating,
                specs = specs,
                dateInfo = dateInfo,
                highlights = highlights
            )
        }
        return ComparisonAnalysis(columns = columns)
    }

    suspend fun enhanceWithLocalLlm(
        base: ComparisonAnalysis,
        aiAnalyzer: LocalAiAnalyzer
    ): ComparisonAnalysis {
        if (aiAnalyzer.modelStatus.value != ModelStatus.READY || base.columns.size < 2) {
            return base
        }

        val prompt = buildString {
            appendLine("Compare these ${base.columns.size} items extracted from user screenshots.")
            appendLine("Focus on concrete differences: prices, specs, pros, and cons.")
            appendLine("Reply strictly using this format:")
            appendLine("SUMMARY: <1-2 concise sentences comparing the items>")
            base.columns.forEachIndexed { idx, col ->
                val n = idx + 1
                appendLine("ITEM_${n}_PROS: <short comma-separated pros for Item $n>")
                appendLine("ITEM_${n}_CONS: <short comma-separated cons for Item $n>")
            }
            appendLine("VERDICT: <1 concise sentence recommendation>")
            appendLine()
            base.columns.forEachIndexed { idx, col ->
                appendLine("--- ITEM ${idx + 1}: ${col.title} ---")
                appendLine(col.entity.ocrText.ifBlank { col.entity.aiSummary }.take(650))
            }
        }

        val raw = try {
            aiAnalyzer.generateText(
                systemInstruction = "You are a concise, factual offline comparison assistant. Only cite details present in the provided OCR text.",
                prompt = prompt
            )
        } finally {
            aiAnalyzer.releaseEngine()
        }

        if (raw.isNullOrBlank()) return base

        fun field(prefix: String): String? {
            return raw.lines()
                .firstOrNull { it.trim().startsWith(prefix, ignoreCase = true) }
                ?.substringAfter(":")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        }

        val summary = field("SUMMARY")
        val verdict = field("VERDICT")
        val prosCons = base.columns.mapIndexed { idx, col ->
            val n = idx + 1
            LlmItemProsCons(
                itemTitle = col.title,
                pros = field("ITEM_${n}_PROS") ?: "—",
                cons = field("ITEM_${n}_CONS") ?: "—"
            )
        }.filter { it.pros != "—" || it.cons != "—" }

        if (summary == null && verdict == null && prosCons.isEmpty()) {
            return base.copy(
                llmSummary = raw.take(420),
                poweredByLlm = true,
                modelName = aiAnalyzer.loadedModelName.value
            )
        }

        return base.copy(
            llmSummary = summary,
            llmProsCons = prosCons,
            llmVerdict = verdict,
            poweredByLlm = true,
            modelName = aiAnalyzer.loadedModelName.value
        )
    }
}
