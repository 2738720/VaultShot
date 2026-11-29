package com.example.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.data.model.ScreenshotCategory

@Entity(
    tableName = "screenshots",
    indices = [Index(value = ["content_uri"], unique = true)]
)
data class ScreenshotEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    @ColumnInfo(name = "content_uri")
    val contentUri: String,
    @ColumnInfo(name = "display_name")
    val displayName: String,
    @ColumnInfo(name = "captured_at_millis")
    val capturedAtMillis: Long,
    @ColumnInfo(name = "indexed_at_millis")
    val indexedAtMillis: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "ocr_text")
    val ocrText: String,
    @ColumnInfo(name = "ai_summary")
    val aiSummary: String,
    @ColumnInfo(name = "category")
    val category: String,
    @ColumnInfo(name = "tags")
    val tags: String,
    @ColumnInfo(name = "expiration_date_millis")
    val expirationDateMillis: Long? = null,
    @ColumnInfo(name = "expiration_label")
    val expirationLabel: String? = null,
    @ColumnInfo(name = "reminder_enabled")
    val reminderEnabled: Boolean = false,
    @ColumnInfo(name = "reminder_lead_hours")
    val reminderLeadHours: Int = 24,
    @ColumnInfo(name = "is_archived")
    val isArchived: Boolean = false,
    @ColumnInfo(name = "is_demo")
    val isDemo: Boolean = false,
    @ColumnInfo(name = "analyzed_by_llm")
    val analyzedByLlm: Boolean = false,
    @ColumnInfo(name = "width")
    val width: Int = 900,
    @ColumnInfo(name = "height")
    val height: Int = 1200
) {
    val categoryEnum: ScreenshotCategory
        get() = ScreenshotCategory.fromStored(category)

    val tagList: List<String>
        get() = tags.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    val aspectRatio: Float
        get() = if (width > 0 && height > 0) {
            (width.toFloat() / height.toFloat()).coerceIn(0.55f, 1.35f)
        } else {
            0.75f
        }
}
