package com.vaultshot.app.domain.export

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.domain.redaction.RedactionRenderer
import com.vaultshot.app.ui.util.DateFormatters
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object VaultMediaExporter {

    private const val PAGE_WIDTH = 595 // A4 / Letter-friendly portrait width (72 dpi points)
    private const val PAGE_HEIGHT = 842
    private const val MARGIN = 36f
    private const val CONTENT_WIDTH = PAGE_WIDTH - MARGIN * 2

    private fun exportsDir(context: Context): File =
        File(context.cacheDir, "exports").apply { mkdirs() }

    private fun timestampSlug(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    fun suggestedFileName(isPdf: Boolean): String {
        val ext = if (isPdf) "pdf" else "md"
        return "VaultShot_Export_${timestampSlug()}.$ext"
    }

    /**
     * Generates a clean multi-page PDF using Android's built-in [PdfDocument]:
     * one item per page, with title, date, category, neatly scaled image, personal note,
     * and optional extracted OCR text below.
     */
    suspend fun exportToPdf(
        context: Context,
        items: List<ScreenshotEntity>,
        includeOcrText: Boolean = true
    ): File = withContext(Dispatchers.IO) {
        require(items.isNotEmpty()) { "Select at least one item to export" }

        val outFile = File(exportsDir(context), suggestedFileName(isPdf = true))
        val pdfDocument = PdfDocument()

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#475569")
            textSize = 10f
            typeface = Typeface.DEFAULT
        }
        val sectionHeaderPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0284C7")
            textSize = 9.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E293B")
            textSize = 10f
            typeface = Typeface.DEFAULT
        }
        val monoPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#334155")
            textSize = 9f
            typeface = Typeface.MONOSPACE
        }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 8.5f
        }
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E2E8F0")
            strokeWidth = 1f
        }
        val frameFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F8FAFC")
            style = Paint.Style.FILL
        }
        val frameStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD5E1")
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }

        try {
            items.forEachIndexed { index, item ->
                val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, index + 1).create()
                val page = pdfDocument.startPage(pageInfo)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)

                var cursorY = MARGIN

                // 1. Title
                val titleText = item.aiSummary.ifBlank { item.displayName }
                val titleLayout = buildStaticLayout(titleText, titlePaint, CONTENT_WIDTH.toInt(), maxLines = 2)
                canvas.save()
                canvas.translate(MARGIN, cursorY)
                titleLayout.draw(canvas)
                canvas.restore()
                cursorY += titleLayout.height + 4f

                // 2. Date & Category Metadata
                val dateLabel = DateFormatters.formatFullDate(item.capturedAtMillis)
                val metaLine = buildString {
                    append(dateLabel)
                    append("  •  ")
                    append(item.categoryEnum.displayName)
                    if (item.isVideo && (item.durationMillis ?: 0L) > 0L) {
                        append("  •  Video ")
                        append(DateFormatters.formatDuration(item.durationMillis ?: 0L))
                    }
                }
                canvas.drawText(metaLine, MARGIN, cursorY + 10f, metaPaint)
                cursorY += 18f

                canvas.drawLine(MARGIN, cursorY, PAGE_WIDTH - MARGIN, cursorY, dividerPaint)
                cursorY += 12f

                // Determine image box height dynamically based on whether note / OCR text exists
                val hasNote = !item.userNote.isNullOrBlank()
                val hasOcr = includeOcrText && item.ocrText.isNotBlank()
                val footerTopY = PAGE_HEIGHT - 28f
                val reservedTextHeight = when {
                    hasNote && hasOcr -> 210f
                    hasOcr -> 170f
                    hasNote -> 90f
                    else -> 12f
                }
                val maxImageHeight = (footerTopY - cursorY - reservedTextHeight).coerceIn(240f, 640f)

                // 3. Scaled Image (centered neatly inside frame)
                val bitmap = RedactionRenderer.loadNormalizedBitmap(
                    context = context,
                    contentUri = item.previewUri,
                    maxDimension = 1400
                )
                if (bitmap != null) {
                    try {
                        val scale = minOf(
                            CONTENT_WIDTH / bitmap.width.toFloat(),
                            maxImageHeight / bitmap.height.toFloat()
                        )
                        val drawWidth = bitmap.width * scale
                        val drawHeight = bitmap.height * scale
                        val left = MARGIN + (CONTENT_WIDTH - drawWidth) / 2f
                        val destRect = RectF(left, cursorY, left + drawWidth, cursorY + drawHeight)

                        canvas.drawRoundRect(destRect, 6f, 6f, frameFillPaint)
                        canvas.drawBitmap(bitmap, null, destRect, Paint(Paint.FILTER_BITMAP_FLAG))
                        canvas.drawRoundRect(destRect, 6f, 6f, frameStrokePaint)
                        cursorY += drawHeight + 14f
                    } finally {
                        if (!bitmap.isRecycled) bitmap.recycle()
                    }
                } else {
                    val emptyRect = RectF(MARGIN, cursorY, PAGE_WIDTH - MARGIN, cursorY + 120f)
                    canvas.drawRoundRect(emptyRect, 8f, 8f, frameFillPaint)
                    canvas.drawRoundRect(emptyRect, 8f, 8f, frameStrokePaint)
                    canvas.drawText(
                        "Preview unavailable (${item.displayName})",
                        MARGIN + 14f,
                        cursorY + 64f,
                        metaPaint
                    )
                    cursorY += 134f
                }

                // 4. Personal Note (if present)
                val note = item.userNote?.trim().orEmpty()
                if (note.isNotEmpty() && cursorY < footerTopY - 36f) {
                    canvas.drawText("PERSONAL NOTE", MARGIN, cursorY + 9f, sectionHeaderPaint)
                    cursorY += 14f
                    val noteLayout = buildStaticLayout(note, bodyPaint, CONTENT_WIDTH.toInt(), maxLines = 4)
                    if (cursorY + noteLayout.height <= footerTopY - 8f) {
                        canvas.save()
                        canvas.translate(MARGIN, cursorY)
                        noteLayout.draw(canvas)
                        canvas.restore()
                        cursorY += noteLayout.height + 10f
                    }
                }

                // 5. Optional Extracted OCR Text
                if (includeOcrText && item.ocrText.isNotBlank() && cursorY < footerTopY - 40f) {
                    canvas.drawText("EXTRACTED OCR TEXT", MARGIN, cursorY + 9f, sectionHeaderPaint)
                    cursorY += 14f
                    val availableHeight = (footerTopY - 8f - cursorY).coerceAtLeast(20f)
                    val maxOcrLines = (availableHeight / 12.5f).toInt().coerceAtLeast(1)
                    val cleanedOcr = item.ocrText.trim().take(2400)
                    val ocrLayout = buildStaticLayout(cleanedOcr, monoPaint, CONTENT_WIDTH.toInt(), maxLines = maxOcrLines)
                    canvas.save()
                    canvas.clipRect(MARGIN, cursorY, PAGE_WIDTH - MARGIN, footerTopY - 6f)
                    canvas.translate(MARGIN, cursorY)
                    ocrLayout.draw(canvas)
                    canvas.restore()
                }

                // 6. Footer
                canvas.drawLine(MARGIN, footerTopY - 6f, PAGE_WIDTH - MARGIN, footerTopY - 6f, dividerPaint)
                canvas.drawText(
                    "Page ${index + 1} of ${items.size}  •  VaultShot Offline Export",
                    MARGIN,
                    PAGE_HEIGHT - 14f,
                    footerPaint
                )

                pdfDocument.finishPage(page)
            }

            FileOutputStream(outFile).use { stream ->
                pdfDocument.writeTo(stream)
            }
        } finally {
            pdfDocument.close()
        }

        outFile
    }

    /**
     * Combines selected items' titles, dates, categories, personal notes, and extracted OCR text
     * into a single clean Markdown (.md) file.
     */
    suspend fun exportToMarkdown(
        context: Context,
        items: List<ScreenshotEntity>
    ): File = withContext(Dispatchers.IO) {
        require(items.isNotEmpty()) { "Select at least one item to export" }

        val outFile = File(exportsDir(context), suggestedFileName(isPdf = false))
        val exportedDate = SimpleDateFormat("MMMM d, yyyy 'at' h:mm a", Locale.US).format(Date())

        val markdown = buildString {
            appendLine("# VaultShot Export")
            appendLine()
            appendLine("_Exported on $exportedDate • ${items.size} item${if (items.size == 1) "" else "s"}_")
            appendLine()
            appendLine("---")
            appendLine()

            items.forEachIndexed { index, item ->
                val title = item.aiSummary.ifBlank { item.displayName }
                val capturedDate = DateFormatters.formatFullDate(item.capturedAtMillis)
                appendLine("## ${index + 1}. $title")
                appendLine()
                appendLine("- **Date:** $capturedDate")
                appendLine("- **Category:** ${item.categoryEnum.displayName}")
                appendLine("- **File:** `${item.displayName}`")
                if (item.tagList.isNotEmpty()) {
                    appendLine("- **Tags:** ${item.tagList.joinToString(" ") { "`#$it`" }}")
                }
                appendLine()

                val note = item.userNote?.trim().orEmpty()
                if (note.isNotEmpty()) {
                    appendLine("### Personal Note")
                    appendLine()
                    note.lines().forEach { line ->
                        appendLine("> $line")
                    }
                    appendLine()
                }

                val ocr = item.ocrText.trim()
                if (ocr.isNotEmpty()) {
                    appendLine("### Extracted OCR Text")
                    appendLine()
                    appendLine("```text")
                    appendLine(ocr)
                    appendLine("```")
                    appendLine()
                }

                if (index < items.lastIndex) {
                    appendLine("---")
                    appendLine()
                }
            }
        }

        outFile.writeText(markdown, Charsets.UTF_8)
        outFile
    }

    suspend fun copyFileToUri(context: Context, source: File, destinationUri: Uri): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openOutputStream(destinationUri)?.use { out ->
                    source.inputStream().use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                } != null
            }.getOrDefault(false)
        }

    fun launchShareSheet(
        context: Context,
        file: File,
        mimeType: String,
        chooserTitle: String
    ): Boolean {
        return runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, file.nameWithoutExtension)
                clipData = ClipData.newRawUri(file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(shareIntent, chooserTitle).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }

    private fun buildStaticLayout(
        text: String,
        paint: TextPaint,
        widthPx: Int,
        maxLines: Int
    ): StaticLayout {
        return StaticLayout.Builder
            .obtain(text, 0, text.length, paint, widthPx.coerceAtLeast(100))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(2f, 1.15f)
            .setIncludePad(false)
            .setMaxLines(maxLines.coerceAtLeast(1))
            .build()
    }
}
