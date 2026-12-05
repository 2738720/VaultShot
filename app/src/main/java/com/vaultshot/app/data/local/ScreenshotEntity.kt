package com.vaultshot.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.vaultshot.app.data.model.ScreenshotCategory
import com.vaultshot.app.domain.cleanup.ItemLifespan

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
    @ColumnInfo(name = "analyzed_by_llm")
    val analyzedByLlm: Boolean = false,
    @ColumnInfo(name = "width")
    val width: Int = 900,
    @ColumnInfo(name = "height")
    val height: Int = 1200,
    @ColumnInfo(name = "media_type")
    val mediaType: String = MEDIA_TYPE_IMAGE,
    @ColumnInfo(name = "duration_millis")
    val durationMillis: Long? = null,
    @ColumnInfo(name = "thumbnail_uri")
    val thumbnailUri: String? = null,
    @ColumnInfo(name = "is_sensitive")
    val isSensitive: Boolean = false,
    @ColumnInfo(name = "is_locked")
    val isLocked: Boolean = false,
    @ColumnInfo(name = "lockbox_path")
    val lockboxPath: String? = null,
    @ColumnInfo(name = "lifespan_type")
    val lifespanType: String = ItemLifespan.PERMANENT.name,
    @ColumnInfo(name = "self_destruct_at_millis")
    val selfDestructAtMillis: Long? = null,
    @ColumnInfo(name = "file_size_bytes")
    val fileSizeBytes: Long = 0L,
    @ColumnInfo(name = "checked_line_indices")
    val checkedLineIndices: String = "",
    @ColumnInfo(name = "visual_labels")
    val visualLabels: String = "",
    @ColumnInfo(name = "perceptual_hash")
    val perceptualHash: Long? = null,
    @ColumnInfo(name = "user_note")
    val userNote: String? = null,
    @ColumnInfo(name = "bucket_id")
    val bucketId: String? = null,
    @ColumnInfo(name = "ai_indexed")
    val aiIndexed: Boolean = false,
    @ColumnInfo(name = "search_keywords")
    val searchKeywords: String = "",
    @ColumnInfo(name = "people_scanned")
    val peopleScanned: Boolean = false,
    @ColumnInfo(name = "is_favorite")
    val isFavorite: Boolean = false,
    @ColumnInfo(name = "is_trashed")
    val isTrashed: Boolean = false,
    @ColumnInfo(name = "trashed_at")
    val trashedAt: Long? = null,
    @ColumnInfo(name = "backed_up_at")
    val backedUpAt: Long? = null,
    @ColumnInfo(name = "cleanup_dismissed")
    val cleanupDismissed: Boolean = false,
    @ColumnInfo(name = "lockbox_prompt_dismissed")
    val lockboxPromptDismissed: Boolean = false
) {
    val categoryEnum: ScreenshotCategory
        get() = ScreenshotCategory.fromStored(category)

    val dynamicCategoryLabel: String?
        get() = com.vaultshot.app.data.model.DynamicCategoryHelper.normalizeDisplayCategory(category)

    val displayCategoryLabel: String
        get() = com.vaultshot.app.data.model.DynamicCategoryHelper.displayLabel(category)

    val lifespanEnum: ItemLifespan
        get() = ItemLifespan.fromStored(lifespanType)

    val effectiveCleanupAtMillis: Long?
        get() = if (lifespanEnum == ItemLifespan.PERMANENT) null else selfDestructAtMillis

    fun isReadyForCleanup(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val target = effectiveCleanupAtMillis ?: return false
        return target <= nowMillis
    }

    val tagList: List<String>
        get() = tags.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    val visualLabelList: List<String>
        get() = visualLabels.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    val isVideo: Boolean
        get() = mediaType == MEDIA_TYPE_VIDEO

    val effectiveMediaUri: String
        get() = if (isLocked && !lockboxPath.isNullOrBlank()) {
            android.net.Uri.fromFile(java.io.File(lockboxPath)).toString()
        } else {
            contentUri
        }

    val previewUri: String
        get() = when {
            !thumbnailUri.isNullOrBlank() -> thumbnailUri
            isLocked && !lockboxPath.isNullOrBlank() ->
                android.net.Uri.fromFile(java.io.File(lockboxPath)).toString()
            else -> contentUri
        }

    val aspectRatio: Float
        get() = if (width > 0 && height > 0) {
            (width.toFloat() / height.toFloat()).coerceIn(0.55f, 1.35f)
        } else {
            0.75f
        }

    fun trashDaysRemaining(nowMillis: Long = System.currentTimeMillis()): Int {
        val trashedTimestamp = trashedAt ?: return TRASH_RETENTION_DAYS
        val elapsedMillis = (nowMillis - trashedTimestamp).coerceAtLeast(0L)
        val totalRetentionMillis = TRASH_RETENTION_DAYS * MILLIS_PER_DAY
        val remainingMillis = (totalRetentionMillis - elapsedMillis).coerceAtLeast(0L)
        return kotlin.math.ceil(remainingMillis.toDouble() / MILLIS_PER_DAY)
            .toInt()
            .coerceIn(0, TRASH_RETENTION_DAYS)
    }

    fun isTrashExpired(nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (!isTrashed) return false
        val trashedTimestamp = trashedAt ?: return false
        return (nowMillis - trashedTimestamp) >= TRASH_RETENTION_DAYS * MILLIS_PER_DAY
    }

    companion object {
        const val MEDIA_TYPE_IMAGE = "IMAGE"
        const val MEDIA_TYPE_VIDEO = "VIDEO"
        const val TRASH_RETENTION_DAYS = 30
        const val MILLIS_PER_DAY = 86_400_000L
    }
}
