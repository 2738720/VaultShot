package com.vaultshot.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PersonClusterDao {

    @Query(
        """
        SELECT * FROM person_clusters
        WHERE is_hidden = 0 AND photo_count > 0
        ORDER BY
            CASE WHEN name IS NOT NULL AND TRIM(name) != '' THEN 0 ELSE 1 END ASC,
            photo_count DESC,
            LOWER(COALESCE(name, '')) ASC,
            id ASC
        """
    )
    fun observeVisibleClusters(): Flow<List<PersonClusterEntity>>

    @Query(
        """
        SELECT c.*, s.content_uri AS cover_uri, s.thumbnail_uri AS cover_thumbnail_uri
        FROM person_clusters c
        LEFT JOIN screenshots s ON s.id = c.cover_media_id
        WHERE c.is_hidden = 0 AND c.photo_count > 0
        ORDER BY
            CASE WHEN c.name IS NOT NULL AND TRIM(c.name) != '' THEN 0 ELSE 1 END ASC,
            c.photo_count DESC,
            LOWER(COALESCE(c.name, '')) ASC,
            c.id ASC
        """
    )
    fun observeVisibleClustersWithCover(): Flow<List<PersonClusterWithCover>>

    @Query(
        """
        SELECT c.*, s.content_uri AS cover_uri, s.thumbnail_uri AS cover_thumbnail_uri
        FROM person_clusters c
        LEFT JOIN screenshots s ON s.id = c.cover_media_id
        WHERE c.photo_count > 0
        ORDER BY
            c.is_hidden ASC,
            CASE WHEN c.name IS NOT NULL AND TRIM(c.name) != '' THEN 0 ELSE 1 END ASC,
            c.photo_count DESC,
            LOWER(COALESCE(c.name, '')) ASC,
            c.id ASC
        """
    )
    fun observeAllClustersWithCover(): Flow<List<PersonClusterWithCover>>

    @Query(
        """
        SELECT c.*, s.content_uri AS cover_uri, s.thumbnail_uri AS cover_thumbnail_uri
        FROM person_clusters c
        LEFT JOIN screenshots s ON s.id = c.cover_media_id
        WHERE c.id = :clusterId
        LIMIT 1
        """
    )
    fun observeClusterWithCoverById(clusterId: Long): Flow<PersonClusterWithCover?>

    @Query(
        """
        SELECT * FROM person_clusters
        WHERE is_hidden = 0 AND type = :type AND photo_count > 0
        ORDER BY
            CASE WHEN name IS NOT NULL AND TRIM(name) != '' THEN 0 ELSE 1 END ASC,
            photo_count DESC,
            LOWER(COALESCE(name, '')) ASC,
            id ASC
        """
    )
    fun observeVisibleClustersByType(type: String): Flow<List<PersonClusterEntity>>

    @Query(
        """
        SELECT * FROM person_clusters
        ORDER BY
            CASE WHEN name IS NOT NULL AND TRIM(name) != '' THEN 0 ELSE 1 END ASC,
            photo_count DESC,
            LOWER(COALESCE(name, '')) ASC,
            id ASC
        """
    )
    fun observeAllClusters(): Flow<List<PersonClusterEntity>>

    @Query("SELECT * FROM person_clusters ORDER BY id ASC")
    suspend fun getAllClustersOnce(): List<PersonClusterEntity>

    @Query(
        """
        SELECT * FROM person_clusters
        WHERE is_hidden = 0 AND name IS NOT NULL AND TRIM(name) != ''
        ORDER BY photo_count DESC, id ASC
        """
    )
    suspend fun getNamedVisibleClustersOnce(): List<PersonClusterEntity>

    @Query(
        """
        SELECT media_id FROM media_person_cross_ref
        WHERE cluster_id IN (:clusterIds)
        GROUP BY media_id
        HAVING COUNT(DISTINCT cluster_id) = :clusterCount
        """
    )
    suspend fun getMediaIdsForAllClusters(
        clusterIds: List<Long>,
        clusterCount: Int
    ): List<Long>

    @Query("SELECT * FROM person_clusters WHERE id = :clusterId LIMIT 1")
    suspend fun getClusterById(clusterId: Long): PersonClusterEntity?

    @Query(
        """
        SELECT s.* FROM screenshots s
        INNER JOIN media_person_cross_ref ref ON s.id = ref.media_id
        WHERE ref.cluster_id = :clusterId AND s.is_locked = 0 AND s.is_archived = 0 AND s.is_trashed = 0
        ORDER BY s.captured_at_millis DESC
        """
    )
    fun observeMediaForCluster(clusterId: Long): Flow<List<ScreenshotEntity>>

    @Query("SELECT * FROM media_person_cross_ref WHERE media_id = :mediaId")
    fun observeCrossRefsForMedia(mediaId: Long): Flow<List<MediaPersonCrossRef>>

    @Query("SELECT * FROM media_person_cross_ref WHERE cluster_id = :clusterId")
    suspend fun getCrossRefsForClusterOnce(clusterId: Long): List<MediaPersonCrossRef>

    @Query("SELECT cluster_id FROM media_person_cross_ref WHERE media_id = :mediaId")
    suspend fun getClusterIdsForMediaOnce(mediaId: Long): List<Long>

    @Query("SELECT DISTINCT media_id FROM media_person_cross_ref")
    fun observeMediaIdsWithPeopleOrPets(): Flow<List<Long>>

    @Query("SELECT DISTINCT media_id FROM media_person_cross_ref")
    suspend fun getMediaIdsWithPeopleOrPetsOnce(): List<Long>

    @Query(
        """
        SELECT COUNT(DISTINCT ref.media_id) FROM media_person_cross_ref ref
        INNER JOIN screenshots s ON s.id = ref.media_id
        WHERE ref.cluster_id = :clusterId AND s.is_locked = 0 AND s.is_trashed = 0
        """
    )
    suspend fun countNonLockedPhotosInCluster(clusterId: Long): Int

    @Query(
        """
        SELECT ref.* FROM media_person_cross_ref ref
        INNER JOIN screenshots s ON s.id = ref.media_id
        WHERE ref.cluster_id = :clusterId AND s.is_locked = 0 AND s.is_trashed = 0
        ORDER BY s.captured_at_millis DESC
        LIMIT 1
        """
    )
    suspend fun getLatestNonLockedCrossRefForCluster(clusterId: Long): MediaPersonCrossRef?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCluster(cluster: PersonClusterEntity): Long

    @Update
    suspend fun updateCluster(cluster: PersonClusterEntity)

    @Query(
        """
        UPDATE person_clusters
        SET centroid_embedding = :centroidEmbedding, photo_count = :photoCount
        WHERE id = :clusterId
        """
    )
    suspend fun updateCentroidAndCount(
        clusterId: Long,
        centroidEmbedding: ByteArray,
        photoCount: Int
    )

    @Query("UPDATE person_clusters SET photo_count = :photoCount WHERE id = :clusterId")
    suspend fun updatePhotoCount(clusterId: Long, photoCount: Int)

    @Query(
        """
        UPDATE person_clusters
        SET cover_media_id = :coverMediaId, cover_face_box = :coverFaceBox
        WHERE id = :clusterId
        """
    )
    suspend fun updateCover(clusterId: Long, coverMediaId: Long, coverFaceBox: String)

    @Query("UPDATE person_clusters SET name = :name WHERE id = :clusterId")
    suspend fun updateClusterName(clusterId: Long, name: String?)

    @Query("UPDATE person_clusters SET is_hidden = :isHidden WHERE id = :clusterId")
    suspend fun updateClusterHidden(clusterId: Long, isHidden: Boolean)

    @Query("DELETE FROM person_clusters WHERE id = :clusterId")
    suspend fun deleteClusterById(clusterId: Long)

    @Query("DELETE FROM person_clusters WHERE name IS NULL OR TRIM(name) = ''")
    suspend fun deleteAllUnnamedClusters(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCrossRef(crossRef: MediaPersonCrossRef): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCrossRefs(crossRefs: List<MediaPersonCrossRef>)

    @Query("DELETE FROM media_person_cross_ref WHERE media_id = :mediaId")
    suspend fun deleteCrossRefsForMedia(mediaId: Long)

    @Query("DELETE FROM media_person_cross_ref WHERE media_id = :mediaId AND cluster_id = :clusterId")
    suspend fun deleteCrossRef(mediaId: Long, clusterId: Long)

    @Query("DELETE FROM media_person_cross_ref WHERE cluster_id = :clusterId AND media_id IN (:mediaIds)")
    suspend fun deleteCrossRefsForClusterAndMedia(clusterId: Long, mediaIds: List<Long>): Int

    @Query("DELETE FROM media_person_cross_ref WHERE cluster_id = :clusterId")
    suspend fun deleteAllCrossRefsForCluster(clusterId: Long)

    @Query(
        """
        SELECT c.*, s.content_uri AS cover_uri, s.thumbnail_uri AS cover_thumbnail_uri
        FROM person_clusters c
        INNER JOIN media_person_cross_ref ref ON c.id = ref.cluster_id
        LEFT JOIN screenshots s ON s.id = c.cover_media_id
        WHERE ref.media_id = :mediaId
        ORDER BY
            CASE WHEN c.name IS NOT NULL AND TRIM(c.name) != '' THEN 0 ELSE 1 END ASC,
            c.photo_count DESC,
            LOWER(COALESCE(c.name, '')) ASC,
            c.id ASC
        """
    )
    fun observeClustersForMedia(mediaId: Long): Flow<List<PersonClusterWithCover>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExclusions(exclusions: List<ExcludedClusterMediaEntity>)

    @Query("DELETE FROM excluded_cluster_media WHERE cluster_id = :clusterId AND media_id IN (:mediaIds)")
    suspend fun deleteExclusions(clusterId: Long, mediaIds: List<Long>)

    @Query("DELETE FROM excluded_cluster_media WHERE cluster_id = :clusterId")
    suspend fun deleteAllExclusionsForCluster(clusterId: Long)

    @Query("SELECT cluster_id FROM excluded_cluster_media WHERE media_id = :mediaId")
    suspend fun getExcludedClusterIdsForMediaOnce(mediaId: Long): List<Long>

    /**
     * Atomically removes one or more photos from [clusterId] (deleting ONLY their
     * [MediaPersonCrossRef] links, never the underlying photos), records [ExcludedClusterMediaEntity]
     * entries so future scans never re-add them to this group, updates `photo_count`, and picks
     * a replacement cover photo if the previous cover was removed.
     */
    @Transaction
    suspend fun removeMediaFromClusterAtomic(
        clusterId: Long,
        mediaIds: List<Long>
    ): Int {
        val uniqueIds = mediaIds.distinct()
        if (uniqueIds.isEmpty()) return 0
        val cluster = getClusterById(clusterId) ?: return 0

        val removedCount = deleteCrossRefsForClusterAndMedia(clusterId, uniqueIds)
        val now = System.currentTimeMillis()
        insertExclusions(
            uniqueIds.map { mediaId ->
                ExcludedClusterMediaEntity(
                    mediaId = mediaId,
                    clusterId = clusterId,
                    excludedAtMillis = now
                )
            }
        )

        val remainingCount = countNonLockedPhotosInCluster(clusterId)
        updatePhotoCount(clusterId, remainingCount)

        if (cluster.coverMediaId in uniqueIds) {
            val replacement = getLatestNonLockedCrossRefForCluster(clusterId)
            if (replacement != null) {
                updateCover(
                    clusterId = clusterId,
                    coverMediaId = replacement.mediaId,
                    coverFaceBox = replacement.faceBox
                )
            }
        }
        return removedCount
    }

    /**
     * Atomically adds one or more non-Lockbox Vault photos to [clusterId], clears any prior
     * manual-exclusion records for those photos in this group, updates `photo_count`, and ensures
     * the cluster has a valid cover if it was previously empty.
     */
    @Transaction
    suspend fun addMediaToClusterAtomic(
        clusterId: Long,
        mediaIds: List<Long>
    ): Int {
        val uniqueIds = mediaIds.distinct()
        if (uniqueIds.isEmpty()) return 0
        val cluster = getClusterById(clusterId) ?: return 0

        deleteExclusions(clusterId, uniqueIds)
        var addedCount = 0
        for (mediaId in uniqueIds) {
            val rowId = insertCrossRef(
                MediaPersonCrossRef(
                    mediaId = mediaId,
                    clusterId = clusterId,
                    faceBox = ""
                )
            )
            if (rowId != -1L) {
                addedCount++
            }
        }

        val updatedCount = countNonLockedPhotosInCluster(clusterId)
        updatePhotoCount(clusterId, updatedCount)

        if (cluster.photoCount <= 0 && updatedCount > 0) {
            val replacement = getLatestNonLockedCrossRefForCluster(clusterId)
            if (replacement != null) {
                updateCover(
                    clusterId = clusterId,
                    coverMediaId = replacement.mediaId,
                    coverFaceBox = replacement.faceBox
                )
            }
        }
        return addedCount
    }

    /**
     * Atomically deletes a Person/Pet group and unlinks all its [MediaPersonCrossRef] and
     * [ExcludedClusterMediaEntity] rows without touching the underlying photos or resetting
     * their `people_scanned` flag (so the deleted group does not immediately regenerate).
     */
    @Transaction
    suspend fun deleteClusterAtomic(clusterId: Long): Boolean {
        getClusterById(clusterId) ?: return false
        deleteAllCrossRefsForCluster(clusterId)
        deleteAllExclusionsForCluster(clusterId)
        deleteClusterById(clusterId)
        return true
    }

    /**
     * Atomically combines all [MediaPersonCrossRef] entries from [sourceClusterId] into
     * [targetClusterId], updates the target's centroid/count (and inherits the source name if
     * the target is unnamed), and deletes the duplicate [sourceClusterId] cluster.
     */
    @Transaction
    suspend fun mergeClustersAtomic(
        targetClusterId: Long,
        sourceClusterId: Long,
        mergedCentroid: ByteArray,
        resolvedName: String?
    ): Boolean {
        if (targetClusterId == sourceClusterId) return false
        getClusterById(targetClusterId) ?: return false
        getClusterById(sourceClusterId) ?: return false

        val sourceRefs = getCrossRefsForClusterOnce(sourceClusterId)
        if (sourceRefs.isNotEmpty()) {
            deleteExclusions(targetClusterId, sourceRefs.map { it.mediaId })
            insertCrossRefs(
                sourceRefs.map { ref ->
                    MediaPersonCrossRef(
                        mediaId = ref.mediaId,
                        clusterId = targetClusterId,
                        faceBox = ref.faceBox
                    )
                }
            )
        }

        deleteClusterById(sourceClusterId)

        val updatedCount = countNonLockedPhotosInCluster(targetClusterId).coerceAtLeast(1)
        updateCentroidAndCount(
            clusterId = targetClusterId,
            centroidEmbedding = mergedCentroid,
            photoCount = updatedCount
        )
        if (resolvedName != null) {
            updateClusterName(targetClusterId, resolvedName)
        }
        return true
    }
}
