package com.example.domain.live

import com.example.data.local.ScreenshotEntity
import com.example.data.model.ScreenshotCategory

data class ChecklistItem(
    val index: Int,
    val text: String,
    val isChecked: Boolean
)

object ChecklistExtractor {

    private val leadingMarkerRegex = Regex("""^[\s•·▪▸►◦‣⁃\-*+☐☑✓✔\[\]()xX0-9.]+\s+""")
    private val bulletOrNumberedLineRegex = Regex("""^\s*(?:[•·▪▸►◦‣⁃\-*+☐☑✓✔]|\[[ xX]?]|\d{1,2}[.)])\s+.+""")
    private val statusBarNoiseRegex = Regex(
        """^(?:\d{1,2}:\d{2}(?:\s?[AP]M)?|5G|4G|LTE|Wi-Fi|\d{1,3}%|[|•·]+)$""",
        RegexOption.IGNORE_CASE
    )
    private val listHintKeywords = listOf(
        "ingredients",
        "recipe",
        "directions",
        "instructions",
        "shopping",
        "grocery",
        "groceries",
        "to-do",
        "todo",
        "checklist",
        "packing list",
        "list",
        "notes",
        "tbsp",
        "tsp",
        "cup",
        "cups",
        "oz",
        "grams"
    )

    fun extract(entity: ScreenshotEntity): List<ChecklistItem> {
        val rawLines = entity.ocrText
            .lines()
            .map { it.trim() }
            .filter { it.length >= 2 && !statusBarNoiseRegex.matches(it) }

        if (rawLines.size < 2) return emptyList()

        val lowerAll = "${entity.displayName}\n${entity.aiSummary}\n${entity.ocrText}".lowercase()
        val hasCategoryFit = entity.categoryEnum == ScreenshotCategory.RECIPES ||
            entity.categoryEnum == ScreenshotCategory.PARKING_NOTES
        val hasKeywordFit = listHintKeywords.any { lowerAll.contains(it) }
        val bulletLineCount = rawLines.count { bulletOrNumberedLineRegex.matches(it) }
        val looksLineByLine = rawLines.size >= 3 &&
            rawLines.count { it.length in 3..90 } >= 3 &&
            (bulletLineCount >= 2 || hasCategoryFit || hasKeywordFit)

        if (!hasCategoryFit && !hasKeywordFit && bulletLineCount < 2 && !looksLineByLine) {
            return emptyList()
        }

        val cleanedLines = rawLines
            .map { line ->
                val stripped = leadingMarkerRegex.replace(line, "").trim()
                if (stripped.length >= 2) stripped else line
            }
            .filter { it.length in 2..140 }
            .distinct()
            .take(40)

        if (cleanedLines.size < 2) return emptyList()

        val checkedSet = entity.checkedIndexSet
        return cleanedLines.mapIndexed { idx, text ->
            ChecklistItem(
                index = idx,
                text = text,
                isChecked = idx in checkedSet
            )
        }
    }
}
