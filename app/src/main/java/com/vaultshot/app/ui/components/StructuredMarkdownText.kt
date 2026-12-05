package com.vaultshot.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data class ListItem(val marker: String, val text: String) : MarkdownBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MarkdownBlock
    data object Divider : MarkdownBlock
}

@Composable
fun StructuredMarkdownDocument(
    markdown: String,
    textColor: Color = Color.White,
    secondaryTextColor: Color = Color.White.copy(alpha = 0.72f),
    tableContainerColor: Color = Color.White.copy(alpha = 0.05f),
    tableHeaderColor: Color = Color.White.copy(alpha = 0.09f),
    dividerColor: Color = Color.White.copy(alpha = 0.12f),
    accentColor: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier
) {
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        blocks.forEachIndexed { index, block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    if (index > 0) {
                        Spacer(modifier = Modifier.height(4.dp))
                    }
                    val style = when (block.level) {
                        1 -> MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            lineHeight = 26.sp
                        )
                        2 -> MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 24.sp
                        )
                        else -> MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 22.sp
                        )
                    }
                    Text(
                        text = buildInlineAnnotatedString(block.text, accentColor),
                        style = style,
                        color = if (block.level <= 2) textColor else accentColor
                    )
                }

                is MarkdownBlock.Paragraph -> {
                    Text(
                        text = buildInlineAnnotatedString(block.text, accentColor),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 15.sp,
                            lineHeight = 22.sp
                        ),
                        color = textColor.copy(alpha = 0.94f)
                    )
                }

                is MarkdownBlock.ListItem -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = block.marker,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 22.sp
                            ),
                            color = accentColor
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = buildInlineAnnotatedString(block.text, accentColor),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 15.sp,
                                lineHeight = 22.sp
                            ),
                            color = textColor.copy(alpha = 0.94f),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is MarkdownBlock.Table -> {
                    MarkdownTableCard(
                        headers = block.headers,
                        rows = block.rows,
                        textColor = textColor,
                        secondaryTextColor = secondaryTextColor,
                        containerColor = tableContainerColor,
                        headerColor = tableHeaderColor,
                        dividerColor = dividerColor,
                        accentColor = accentColor
                    )
                }

                MarkdownBlock.Divider -> {
                    HorizontalDivider(
                        color = dividerColor,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun MarkdownTableCard(
    headers: List<String>,
    rows: List<List<String>>,
    textColor: Color,
    secondaryTextColor: Color,
    containerColor: Color,
    headerColor: Color,
    dividerColor: Color,
    accentColor: Color
) {
    val colCount = maxOf(
        headers.size,
        rows.maxOfOrNull { it.size } ?: 0
    ).coerceAtLeast(1)

    // Estimate balanced column weights so narrow time/code columns don't steal space from descriptions
    val colWeights = remember(headers, rows, colCount) {
        val avgLens = FloatArray(colCount) { col ->
            val samples = buildList {
                headers.getOrNull(col)?.let { add(it.length) }
                rows.forEach { row -> row.getOrNull(col)?.let { add(it.length) } }
            }
            if (samples.isEmpty()) 8f else samples.average().toFloat()
        }
        avgLens.map { len -> len.coerceIn(5f, 30f) }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (headers.any { it.isNotBlank() }) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(headerColor)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    for (c in 0 until colCount) {
                        val cellText = headers.getOrNull(c).orEmpty()
                        Text(
                            text = buildInlineAnnotatedString(cellText, accentColor),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 18.sp
                            ),
                            color = textColor,
                            modifier = Modifier.weight(colWeights[c])
                        )
                    }
                }
                if (rows.isNotEmpty()) {
                    HorizontalDivider(color = dividerColor)
                }
            }

            rows.forEachIndexed { rowIndex, row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    for (c in 0 until colCount) {
                        val cellText = row.getOrNull(c).orEmpty()
                        val isLeadingTimeOrKey = c == 0 && colCount >= 2 && cellText.length <= 16
                        Text(
                            text = buildInlineAnnotatedString(cellText, accentColor),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 13.5.sp,
                                lineHeight = 19.sp,
                                fontWeight = if (isLeadingTimeOrKey) FontWeight.Medium else FontWeight.Normal
                            ),
                            color = if (isLeadingTimeOrKey) secondaryTextColor else textColor.copy(alpha = 0.94f),
                            modifier = Modifier.weight(colWeights[c])
                        )
                    }
                }
                if (rowIndex < rows.lastIndex) {
                    HorizontalDivider(
                        color = dividerColor.copy(alpha = 0.65f),
                        modifier = Modifier.padding(horizontal = 10.dp)
                    )
                }
            }
        }
    }
}

fun formatStructuredMarkdownForClipboard(markdown: String): String {
    val blocks = parseMarkdownBlocks(markdown)
    if (blocks.isEmpty()) return markdown.trim()
    return buildString {
        blocks.forEachIndexed { index, block ->
            if (index > 0) {
                val prev = blocks[index - 1]
                val tight = prev is MarkdownBlock.ListItem && block is MarkdownBlock.ListItem
                append(if (tight) "\n" else "\n\n")
            }
            when (block) {
                is MarkdownBlock.Heading -> append(stripInlineMarkdown(block.text))
                is MarkdownBlock.Paragraph -> append(stripInlineMarkdown(block.text))
                is MarkdownBlock.ListItem -> append("${block.marker} ${stripInlineMarkdown(block.text)}")
                is MarkdownBlock.Table -> {
                    val lines = mutableListOf<String>()
                    if (block.headers.any { it.isNotBlank() }) {
                        lines += block.headers.map { stripInlineMarkdown(it) }.filter { it.isNotEmpty() }.joinToString(" | ")
                    }
                    block.rows.forEach { row ->
                        val cleaned = row.map { stripInlineMarkdown(it) }.filter { it.isNotEmpty() }
                        if (cleaned.isNotEmpty()) {
                            lines += cleaned.joinToString(" — ")
                        }
                    }
                    append(lines.joinToString("\n"))
                }
                MarkdownBlock.Divider -> append("———")
            }
        }
    }.trim()
}

private fun parseMarkdownBlocks(markdown: String): List<MarkdownBlock> {
    val lines = markdown.replace("\r\n", "\n").lines()
    val result = mutableListOf<MarkdownBlock>()
    val paragraphBuffer = mutableListOf<String>()

    fun flushParagraph() {
        if (paragraphBuffer.isNotEmpty()) {
            result += MarkdownBlock.Paragraph(paragraphBuffer.joinToString("\n"))
            paragraphBuffer.clear()
        }
    }

    var i = 0
    while (i < lines.size) {
        val trimmed = lines[i].trim()
        if (trimmed.isEmpty()) {
            flushParagraph()
            i++
            continue
        }

        // Horizontal rule
        if (trimmed.matches(Regex("^[-*_]{3,}$"))) {
            flushParagraph()
            result += MarkdownBlock.Divider
            i++
            continue
        }

        // Heading (# .. ####)
        val headingMatch = Regex("^(#{1,4})\\s+(.+)$").find(trimmed)
        if (headingMatch != null) {
            flushParagraph()
            val level = headingMatch.groupValues[1].length
            val text = headingMatch.groupValues[2].trim().trimEnd('#').trim()
            result += MarkdownBlock.Heading(level, text)
            i++
            continue
        }

        // Markdown table block
        if (looksLikeTableRow(trimmed)) {
            flushParagraph()
            val tableLines = mutableListOf<String>()
            while (i < lines.size && looksLikeTableRow(lines[i].trim())) {
                tableLines += lines[i].trim()
                i++
            }
            val table = parseMarkdownTable(tableLines)
            if (table != null) {
                result += table
            } else {
                tableLines.forEach { result += MarkdownBlock.Paragraph(it) }
            }
            continue
        }

        // Bullet or numbered list item
        val bulletMatch = Regex("^([-*•])\\s+(.+)$").find(trimmed)
        if (bulletMatch != null) {
            flushParagraph()
            result += MarkdownBlock.ListItem("•", bulletMatch.groupValues[2].trim())
            i++
            continue
        }
        val numberedMatch = Regex("^(\\d+[.)])\\s+(.+)$").find(trimmed)
        if (numberedMatch != null) {
            flushParagraph()
            result += MarkdownBlock.ListItem(numberedMatch.groupValues[1], numberedMatch.groupValues[2].trim())
            i++
            continue
        }

        paragraphBuffer += trimmed
        i++
    }
    flushParagraph()
    return result
}

private fun looksLikeTableRow(line: String): Boolean {
    if (!line.contains('|')) return false
    val pipeCount = line.count { it == '|' }
    return pipeCount >= 2 || (line.startsWith('|') && pipeCount >= 1)
}

private fun isTableSeparatorRow(cells: List<String>): Boolean {
    return cells.isNotEmpty() && cells.all { cell ->
        val cleaned = cell.trim()
        cleaned.isEmpty() || cleaned.matches(Regex("^:?-{2,}:?$"))
    }
}

private fun splitTableRow(line: String): List<String> {
    val stripped = line.trim().removePrefix("|").removeSuffix("|")
    return stripped.split('|').map { it.trim() }
}

private fun parseMarkdownTable(lines: List<String>): MarkdownBlock.Table? {
    if (lines.isEmpty()) return null
    val parsedRows = lines.map { splitTableRow(it) }
    val sepIdx = parsedRows.indexOfFirst { isTableSeparatorRow(it) }
    return if (sepIdx > 0) {
        val headers = parsedRows[sepIdx - 1]
        val body = parsedRows.filterIndexed { idx, row ->
            idx != sepIdx && idx != sepIdx - 1 && !isTableSeparatorRow(row)
        }
        MarkdownBlock.Table(headers = headers, rows = body)
    } else {
        val nonSep = parsedRows.filterNot { isTableSeparatorRow(it) }
        if (nonSep.size < 2) return null
        MarkdownBlock.Table(headers = emptyList(), rows = nonSep)
    }
}

private fun buildInlineAnnotatedString(text: String, codeColor: Color): AnnotatedString {
    return buildAnnotatedString {
        var idx = 0
        val n = text.length
        while (idx < n) {
            when {
                text.startsWith("**", idx) -> {
                    val end = text.indexOf("**", idx + 2)
                    if (end > idx + 2) {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            append(text.substring(idx + 2, end))
                        }
                        idx = end + 2
                    } else {
                        append("**")
                        idx += 2
                    }
                }
                text[idx] == '`' -> {
                    val end = text.indexOf('`', idx + 1)
                    if (end > idx + 1) {
                        withStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                color = codeColor,
                                background = Color.White.copy(alpha = 0.08f)
                            )
                        ) {
                            append(" ${text.substring(idx + 1, end)} ")
                        }
                        idx = end + 1
                    } else {
                        append('`')
                        idx++
                    }
                }
                text[idx] == '*' && (idx + 1 < n && text[idx + 1] != ' ') -> {
                    val end = text.indexOf('*', idx + 1)
                    if (end > idx + 1) {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                            append(text.substring(idx + 1, end))
                        }
                        idx = end + 1
                    } else {
                        append('*')
                        idx++
                    }
                }
                else -> {
                    append(text[idx])
                    idx++
                }
            }
        }
    }
}

private fun stripInlineMarkdown(text: String): String {
    return text
        .replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
        .replace(Regex("`(.+?)`"), "$1")
        .replace(Regex("(?<!\\*)\\*(?!\\s)(.+?)(?<!\\s)\\*(?!\\*)"), "$1")
        .trim()
}
