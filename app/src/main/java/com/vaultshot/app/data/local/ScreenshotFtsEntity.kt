package com.vaultshot.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4

@Fts4(contentEntity = ScreenshotEntity::class)
@Entity(tableName = "screenshots_fts")
data class ScreenshotFtsEntity(
    @ColumnInfo(name = "display_name")
    val displayName: String,
    @ColumnInfo(name = "ocr_text")
    val ocrText: String,
    @ColumnInfo(name = "ai_summary")
    val aiSummary: String,
    @ColumnInfo(name = "category")
    val category: String,
    @ColumnInfo(name = "tags")
    val tags: String,
    @ColumnInfo(name = "expiration_label")
    val expirationLabel: String?,
    @ColumnInfo(name = "user_note")
    val userNote: String?,
    @ColumnInfo(name = "search_keywords")
    val searchKeywords: String
)
