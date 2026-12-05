package com.vaultshot.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "person_clusters",
    indices = [
        Index(value = ["type", "is_hidden"])
    ]
)
data class PersonClusterEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    @ColumnInfo(name = "name")
    val name: String? = null,
    @ColumnInfo(name = "type")
    val type: String = TYPE_PERSON,
    @ColumnInfo(name = "cover_media_id")
    val coverMediaId: Long,
    @ColumnInfo(name = "cover_face_box")
    val coverFaceBox: String,
    @ColumnInfo(name = "centroid_embedding", typeAffinity = ColumnInfo.BLOB)
    val centroidEmbedding: ByteArray,
    @ColumnInfo(name = "photo_count")
    val photoCount: Int = 1,
    @ColumnInfo(name = "is_hidden")
    val isHidden: Boolean = false
) {
    val isPet: Boolean
        get() = type == TYPE_PET

    val isPerson: Boolean
        get() = type == TYPE_PERSON

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as PersonClusterEntity
        return id == other.id &&
            name == other.name &&
            type == other.type &&
            coverMediaId == other.coverMediaId &&
            coverFaceBox == other.coverFaceBox &&
            centroidEmbedding.contentEquals(other.centroidEmbedding) &&
            photoCount == other.photoCount &&
            isHidden == other.isHidden
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + (name?.hashCode() ?: 0)
        result = 31 * result + type.hashCode()
        result = 31 * result + coverMediaId.hashCode()
        result = 31 * result + coverFaceBox.hashCode()
        result = 31 * result + centroidEmbedding.contentHashCode()
        result = 31 * result + photoCount
        result = 31 * result + isHidden.hashCode()
        return result
    }

    companion object {
        const val TYPE_PERSON = "PERSON"
        const val TYPE_PET = "PET"
    }
}

@Entity(
    tableName = "media_person_cross_ref",
    primaryKeys = ["media_id", "cluster_id"],
    foreignKeys = [
        ForeignKey(
            entity = ScreenshotEntity::class,
            parentColumns = ["id"],
            childColumns = ["media_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = PersonClusterEntity::class,
            parentColumns = ["id"],
            childColumns = ["cluster_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["media_id"]),
        Index(value = ["cluster_id"])
    ]
)
data class MediaPersonCrossRef(
    @ColumnInfo(name = "media_id")
    val mediaId: Long,
    @ColumnInfo(name = "cluster_id")
    val clusterId: Long,
    @ColumnInfo(name = "face_box")
    val faceBox: String
)

/**
 * Records a photo that the user explicitly removed from a Person/Pet cluster so future
 * on-device scans never automatically re-assign that photo back into the same cluster.
 */
@Entity(
    tableName = "excluded_cluster_media",
    primaryKeys = ["media_id", "cluster_id"],
    foreignKeys = [
        ForeignKey(
            entity = ScreenshotEntity::class,
            parentColumns = ["id"],
            childColumns = ["media_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = PersonClusterEntity::class,
            parentColumns = ["id"],
            childColumns = ["cluster_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["media_id"]),
        Index(value = ["cluster_id"])
    ]
)
data class ExcludedClusterMediaEntity(
    @ColumnInfo(name = "media_id")
    val mediaId: Long,
    @ColumnInfo(name = "cluster_id")
    val clusterId: Long,
    @ColumnInfo(name = "excluded_at_millis")
    val excludedAtMillis: Long = System.currentTimeMillis()
)

data class PersonClusterWithCover(
    @Embedded
    val cluster: PersonClusterEntity,
    @ColumnInfo(name = "cover_uri")
    val coverUri: String?,
    @ColumnInfo(name = "cover_thumbnail_uri")
    val coverThumbnailUri: String?
) {
    val effectiveCoverUri: String?
        get() = coverThumbnailUri?.takeIf { it.isNotBlank() }
            ?: coverUri?.takeIf { it.isNotBlank() }

    val displayName: String?
        get() = cluster.name?.trim()?.takeIf { it.isNotEmpty() }

    val hasAssignedName: Boolean
        get() = displayName != null

    /** True if this group has at least 2 photos OR has been explicitly named by the user. */
    val isSubstantialGroup: Boolean
        get() = hasAssignedName || cluster.photoCount >= 2
}

