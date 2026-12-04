package com.example.data.local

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
        WHERE ref.cluster_id = :clusterId AND s.is_locked = 0 AND s.is_archived = 0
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

    @Query(
        """
        SELECT COUNT(DISTINCT ref.media_id) FROM media_person_cross_ref ref
        INNER JOIN screenshots s ON s.id = ref.media_id
        WHERE ref.cluster_id = :clusterId AND s.is_locked = 0
        """
    )
    suspend fun countNonLockedPhotosInCluster(clusterId: Long): Int

    @Query(
        """
        SELECT ref.* FROM media_person_cross_ref ref
        INNER JOIN screenshots s ON s.id = ref.media_id
        WHERE ref.cluster_id = :clusterId AND s.is_locked = 0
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

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCrossRef(crossRef: MediaPersonCrossRef): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCrossRefs(crossRefs: List<MediaPersonCrossRef>)

    @Query("DELETE FROM media_person_cross_ref WHERE media_id = :mediaId")
    suspend fun deleteCrossRefsForMedia(mediaId: Long)

    @Query("DELETE FROM media_person_cross_ref WHERE media_id = :mediaId AND cluster_id = :clusterId")
    suspend fun deleteCrossRef(mediaId: Long, clusterId: Long)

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
