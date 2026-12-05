package com.vaultshot.app.domain.ai

import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.ui.util.DateFormatters
import java.util.UUID

data class AskImageMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val timestampMillis: Long = System.currentTimeMillis()
)

object AskImagePromptBuilder {

    const val SYSTEM_INSTRUCTION =
        "You are a helpful visual assistant inside VaultShot. Answer the user's question concisely and directly using the attached image (if provided) along with the OCR text, labels, category, and dates. If a requested detail is not visible or present, state that briefly. Never output thinking tags or filler."

    val SUGGESTION_CHIPS: List<String> = listOf(
        "Summarize",
        "Key details",
        "Translate to English",
        "Explain this"
    )

    fun buildPrompt(
        entity: ScreenshotEntity,
        visualLabels: List<String>,
        question: String,
        recentTurns: List<Pair<String, String>> = emptyList()
    ): String = buildString {
        val mediaLabel = if (entity.isVideo) "Video keyframe" else "Screenshot / photo"
        appendLine("ITEM CONTEXT:")
        appendLine("- Type: $mediaLabel (${entity.displayName})")
        appendLine("- Category: ${entity.categoryEnum.displayName}")
        appendLine("- Captured: ${DateFormatters.formatFullDate(entity.capturedAtMillis)}")

        if (entity.expirationDateMillis != null) {
            val label = entity.expirationLabel ?: "Detected deadline"
            appendLine("- Detected date: ${DateFormatters.formatFullDate(entity.expirationDateMillis)} ($label)")
        }

        val labelsText = visualLabels.ifEmpty { entity.visualLabelList }
            .take(8)
            .joinToString(", ")
            .ifBlank { "none detected" }
        appendLine("- Visual labels: $labelsText")

        val ocrSnippet = entity.ocrText.trim().take(MAX_OCR_CHARS)
        if (ocrSnippet.isNotEmpty()) {
            appendLine("- OCR text:")
            appendLine(ocrSnippet)
        } else {
            appendLine("- OCR text: (no readable text extracted)")
        }

        if (recentTurns.isNotEmpty()) {
            appendLine()
            appendLine("RECENT CHAT:")
            recentTurns.takeLast(2).forEach { (q, a) ->
                appendLine("User: ${q.take(120)}")
                appendLine("Assistant: ${a.take(220)}")
            }
        }

        appendLine()
        appendLine("USER QUESTION: ${question.trim()}")
        append("Answer concisely in plain text:")
    }

    private const val MAX_OCR_CHARS = 760
}
