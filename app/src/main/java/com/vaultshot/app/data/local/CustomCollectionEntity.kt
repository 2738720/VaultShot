package com.vaultshot.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.Locale

@Entity(tableName = "custom_collections")
data class CustomCollectionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "icon_key")
    val iconKey: String = "FOLDER",
    @ColumnInfo(name = "color_hex")
    val colorHex: Long = 0xFF38BDF8L,
    @ColumnInfo(name = "auto_sort_keywords")
    val autoSortKeywords: String = "",
    @ColumnInfo(name = "created_at_millis")
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    val keywordList: List<String>
        get() = autoSortKeywords
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    fun matchesMedia(
        ocrText: String,
        tags: String,
        summary: String = "",
        userNote: String? = null
    ): Boolean {
        val keywords = keywordList
        if (keywords.isEmpty()) return false
        val searchable = buildString {
            append(ocrText.lowercase(Locale.US))
            append('\n')
            append(tags.lowercase(Locale.US))
            if (summary.isNotBlank()) {
                append('\n')
                append(summary.lowercase(Locale.US))
            }
            if (!userNote.isNullOrBlank()) {
                append('\n')
                append(userNote.lowercase(Locale.US))
            }
        }
        return keywords.any { kw ->
            searchable.contains(kw.lowercase(Locale.US))
        }
    }
}

@Entity(
    tableName = "collection_media_cross_ref",
    primaryKeys = ["collection_id", "screenshot_id"],
    foreignKeys = [
        ForeignKey(
            entity = CustomCollectionEntity::class,
            parentColumns = ["id"],
            childColumns = ["collection_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = ScreenshotEntity::class,
            parentColumns = ["id"],
            childColumns = ["screenshot_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["collection_id"]),
        Index(value = ["screenshot_id"])
    ]
)
data class CollectionMediaCrossRef(
    @ColumnInfo(name = "collection_id")
    val collectionId: Long,
    @ColumnInfo(name = "screenshot_id")
    val screenshotId: Long,
    @ColumnInfo(name = "added_at_millis")
    val addedAtMillis: Long = System.currentTimeMillis()
)

/**
 * Records an item that the user explicitly removed from a custom collection so keyword
 * auto-sort rules do not automatically re-add it unless the user manually adds it back or undoes.
 */
@Entity(
    tableName = "excluded_collection_media",
    primaryKeys = ["collection_id", "screenshot_id"],
    foreignKeys = [
        ForeignKey(
            entity = CustomCollectionEntity::class,
            parentColumns = ["id"],
            childColumns = ["collection_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = ScreenshotEntity::class,
            parentColumns = ["id"],
            childColumns = ["screenshot_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["collection_id"]),
        Index(value = ["screenshot_id"])
    ]
)
data class ExcludedCollectionMediaEntity(
    @ColumnInfo(name = "collection_id")
    val collectionId: Long,
    @ColumnInfo(name = "screenshot_id")
    val screenshotId: Long,
    @ColumnInfo(name = "excluded_at_millis")
    val excludedAtMillis: Long = System.currentTimeMillis()
)
