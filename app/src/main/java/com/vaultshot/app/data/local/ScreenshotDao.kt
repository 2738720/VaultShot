package com.vaultshot.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class NonLockedMediaRef(
    val id: Long,
    @ColumnInfo(name = "content_uri")
    val contentUri: String,
    @ColumnInfo(name = "media_type")
    val mediaType: String,
    @ColumnInfo(name = "thumbnail_uri")
    val thumbnailUri: String?
)

@Dao
interface ScreenshotDao {

    @Query("SELECT * FROM screenshots WHERE is_archived = 0 AND is_locked = 0 AND is_trashed = 0 ORDER BY captured_at_millis DESC")
    fun observeActiveScreenshots(): Flow<List<ScreenshotEntity>>

    @Query("SELECT * FROM screenshots WHERE is_archived = 1 AND is_locked = 0 AND is_trashed = 0 ORDER BY captured_at_millis DESC")
    fun observeArchivedScreenshots(): Flow<List<ScreenshotEntity>>

    @Query("SELECT * FROM screenshots WHERE is_trashed = 1 AND is_locked = 0 ORDER BY trashed_at DESC, captured_at_millis DESC")
    fun observeTrashedScreenshots(): Flow<List<ScreenshotEntity>>

    @Query("SELECT COUNT(*) FROM screenshots WHERE is_trashed = 1 AND is_locked = 0")
    fun observeTrashedCount(): Flow<Int>

    @Query("SELECT * FROM screenshots WHERE is_trashed = 1 AND is_locked = 0 ORDER BY trashed_at DESC, captured_at_millis DESC")
    suspend fun getTrashedOnce(): List<ScreenshotEntity>

    @Query("SELECT * FROM screenshots WHERE is_trashed = 1 AND is_locked = 0 AND trashed_at IS NOT NULL AND trashed_at <= :cutoffMillis")
    suspend fun getExpiredTrashOnce(cutoffMillis: Long): List<ScreenshotEntity>

    @Query("SELECT * FROM screenshots WHERE is_locked = 1 ORDER BY captured_at_millis DESC")
    fun observeLockedScreenshots(): Flow<List<ScreenshotEntity>>

    @Query("SELECT COUNT(*) FROM screenshots WHERE is_locked = 1")
    fun observeLockedCount(): Flow<Int>

    @Query(
        """
        SELECT * FROM screenshots
        WHERE is_archived = 0 AND is_locked = 0 AND is_trashed = 0 AND expiration_date_millis IS NOT NULL
        ORDER BY expiration_date_millis ASC
        """
    )
    fun observeExpiringScreenshots(): Flow<List<ScreenshotEntity>>

    @Query(
        """
        SELECT * FROM screenshots
        WHERE is_archived = 0 AND is_locked = 0 AND is_trashed = 0 AND self_destruct_at_millis IS NOT NULL
        ORDER BY self_destruct_at_millis ASC
        """
    )
    fun observeCleanupCandidates(): Flow<List<ScreenshotEntity>>

    @Query("SELECT * FROM screenshots WHERE id = :id LIMIT 1")
    fun observeById(id: Long): Flow<ScreenshotEntity?>

    @Query("SELECT * FROM screenshots WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ScreenshotEntity?

    @Query("SELECT * FROM screenshots WHERE content_uri = :contentUri LIMIT 1")
    suspend fun getByContentUri(contentUri: String): ScreenshotEntity?

    @Query("SELECT * FROM screenshots WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<ScreenshotEntity>

    @Query(
        """
        SELECT s.* FROM screenshots s
        JOIN screenshots_fts fts ON s.id = fts.rowid
        WHERE s.is_archived = 0 AND s.is_locked = 0 AND s.is_trashed = 0 AND screenshots_fts MATCH :ftsQuery
        ORDER BY
            CASE
                WHEN :exactPhrase != '' AND INSTR(LOWER(s.ocr_text), :exactPhrase) > 0 THEN 0
                WHEN :exactPhrase != '' AND (
                    INSTR(LOWER(COALESCE(s.user_note, '')), :exactPhrase) > 0
                    OR INSTR(LOWER(s.ai_summary), :exactPhrase) > 0
                    OR INSTR(LOWER(s.tags), :exactPhrase) > 0
                    OR INSTR(LOWER(s.category), :exactPhrase) > 0
                    OR INSTR(LOWER(s.search_keywords), :exactPhrase) > 0
                ) THEN 1
                ELSE 2
            END ASC,
            s.captured_at_millis DESC
        """
    )
    suspend fun searchFtsOnce(ftsQuery: String, exactPhrase: String = ""): List<ScreenshotEntity>

    @Query("SELECT * FROM screenshots WHERE is_archived = 0 AND is_locked = 0 AND is_trashed = 0")
    suspend fun getAllActiveOnce(): List<ScreenshotEntity>

    @Query("SELECT * FROM screenshots WHERE is_locked = 0 AND is_trashed = 0 ORDER BY file_size_bytes DESC, captured_at_millis DESC")
    fun observeNonLockedMedia(): Flow<List<ScreenshotEntity>>

    @Query("SELECT * FROM screenshots WHERE is_locked = 0 AND is_trashed = 0 ORDER BY file_size_bytes DESC, captured_at_millis DESC")
    suspend fun getNonLockedMediaOnce(): List<ScreenshotEntity>

    @Query("SELECT COUNT(*) FROM screenshots WHERE is_archived = 0 AND is_locked = 0 AND is_trashed = 0")
    fun observeActiveCount(): Flow<Int>

    @Query(
        """
        SELECT COUNT(*) FROM screenshots
        WHERE is_archived = 0 AND is_locked = 0 AND is_trashed = 0
        """
    )
    fun observeAiIndexableTotalCount(): Flow<Int>

    @Query(
        """
        SELECT COUNT(*) FROM screenshots
        WHERE is_archived = 0 AND is_locked = 0 AND is_trashed = 0
          AND ai_indexed = 1
        """
    )
    fun observeAiIndexedCount(): Flow<Int>

    @Query(
        """
        SELECT COUNT(*) FROM screenshots
        WHERE is_archived = 0 AND is_locked = 0 AND is_trashed = 0
          AND ai_indexed = 0
        """
    )
    fun observeUnindexedAiCount(): Flow<Int>

    @Query(
        """
        SELECT * FROM screenshots
        WHERE is_archived = 0 AND is_locked = 0 AND is_trashed = 0
          AND ai_indexed = 0
        ORDER BY captured_at_millis DESC
        LIMIT :limit
        """
    )
    suspend fun getUnindexedActiveBatch(limit: Int): List<ScreenshotEntity>

    @Query(
        """
        SELECT COUNT(*) FROM screenshots
        WHERE is_archived = 0 AND is_locked = 0 AND is_trashed = 0
          AND ai_indexed = 0
        """
    )
    suspend fun getUnindexedActiveCountOnce(): Int

    @Query(
        """
        SELECT * FROM screenshots
        WHERE is_archived = 0 AND is_locked = 0 AND is_trashed = 0
          AND expiration_date_millis IS NOT NULL
          AND expiration_date_millis >= :nowMillis
        ORDER BY expiration_date_millis ASC
        LIMIT :limit
        """
    )
    suspend fun getUpcomingExpiringOnce(nowMillis: Long, limit: Int = 3): List<ScreenshotEntity>

    @Query(
        """
        SELECT * FROM screenshots
        WHERE is_archived = 0 AND is_locked = 0 AND is_trashed = 0 AND media_type = 'IMAGE'
        ORDER BY captured_at_millis DESC
        LIMIT 1
        """
    )
    suspend fun getLatestActiveImageOnce(): ScreenshotEntity?

    @Query(
        """
        SELECT * FROM screenshots
        WHERE is_archived = 0 AND is_locked = 0 AND is_trashed = 0
        ORDER BY captured_at_millis DESC
        LIMIT 1
        """
    )
    suspend fun getLatestActiveMediaOnce(): ScreenshotEntity?

    @Query("SELECT content_uri FROM screenshots")
    suspend fun getAllContentUris(): List<String>

    @Query("SELECT id, content_uri, media_type, thumbnail_uri FROM screenshots WHERE is_locked = 0 AND is_trashed = 0")
    suspend fun getAllNonLockedRefsOnce(): List<NonLockedMediaRef>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ScreenshotEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(entities: List<ScreenshotEntity>): List<Long>

    @Update
    suspend fun update(entity: ScreenshotEntity)

    @Query("UPDATE screenshots SET expiration_date_millis = :expirationDateMillis, expiration_label = :expirationLabel WHERE id = :id")
    suspend fun updateExpiration(id: Long, expirationDateMillis: Long?, expirationLabel: String?)

    @Query("UPDATE screenshots SET file_size_bytes = :sizeBytes WHERE id = :id")
    suspend fun updateFileSize(id: Long, sizeBytes: Long)

    @Query("UPDATE screenshots SET visual_labels = :visualLabels WHERE id = :id")
    suspend fun updateVisualLabels(id: Long, visualLabels: String)

    @Query("UPDATE screenshots SET perceptual_hash = :perceptualHash WHERE id = :id")
    suspend fun updatePerceptualHash(id: Long, perceptualHash: Long)

    @Query("UPDATE screenshots SET user_note = :note WHERE id = :id")
    suspend fun updateUserNote(id: Long, note: String?)

    @Query("UPDATE screenshots SET bucket_id = :bucketId WHERE id = :id")
    suspend fun updateBucketId(id: Long, bucketId: String?)

    @Query("DELETE FROM screenshots WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM screenshots WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("UPDATE screenshots SET is_favorite = :isFavorite WHERE id = :id")
    suspend fun updateFavorite(id: Long, isFavorite: Boolean)

    @Query("UPDATE screenshots SET is_favorite = :isFavorite WHERE id IN (:ids)")
    suspend fun updateFavorites(ids: List<Long>, isFavorite: Boolean)

    @Query(
        """
        UPDATE screenshots
        SET is_trashed = 1,
            trashed_at = :trashedAt,
            is_archived = 0,
            reminder_enabled = 0
        WHERE id IN (:ids) AND is_locked = 0
        """
    )
    suspend fun markTrashed(ids: List<Long>, trashedAt: Long)

    @Query(
        """
        UPDATE screenshots
        SET is_trashed = 0,
            trashed_at = NULL
        WHERE id IN (:ids)
        """
    )
    suspend fun restoreFromTrash(ids: List<Long>)

    @Query("UPDATE screenshots SET ocr_text = :ocrText WHERE id = :id")
    suspend fun updateOcrText(id: Long, ocrText: String)

    @Query("UPDATE screenshots SET ai_indexed = 1 WHERE id = :id")
    suspend fun markAiIndexed(id: Long)

    @Query("UPDATE screenshots SET cleanup_dismissed = :dismissed WHERE id = :id")
    suspend fun updateCleanupDismissed(id: Long, dismissed: Boolean = true)

    @Query(
        """
        SELECT * FROM screenshots
        WHERE is_locked = 0 AND is_trashed = 0 AND media_type = 'IMAGE' AND people_scanned = 0
        ORDER BY captured_at_millis DESC
        LIMIT :limit
        """
    )
    suspend fun getUnscannedPeopleBatch(limit: Int): List<ScreenshotEntity>

    @Query(
        """
        SELECT COUNT(*) FROM screenshots
        WHERE is_locked = 0 AND is_trashed = 0 AND media_type = 'IMAGE' AND people_scanned = 0
        """
    )
    suspend fun getUnscannedPeopleCountOnce(): Int

    @Query(
        """
        SELECT COUNT(*) FROM screenshots
        WHERE is_locked = 0 AND is_trashed = 0 AND media_type = 'IMAGE' AND people_scanned = 0
        """
    )
    fun observeUnscannedPeopleCount(): Flow<Int>

    @Query("UPDATE screenshots SET people_scanned = 1 WHERE id = :id")
    suspend fun markPeopleScanned(id: Long)

    @Query("UPDATE screenshots SET people_scanned = 0 WHERE id = :id")
    suspend fun resetPeopleScanned(id: Long)

    @Query("UPDATE screenshots SET people_scanned = 0 WHERE is_locked = 0 AND is_trashed = 0 AND media_type = 'IMAGE'")
    suspend fun resetAllPeopleScanned()

    @Query(
        """
        UPDATE screenshots
        SET expiration_date_millis = NULL,
            expiration_label = NULL,
            reminder_enabled = 0
        WHERE ai_indexed = 0 AND analyzed_by_llm = 0
        """
    )
    suspend fun purgeLegacyOnDeviceDeadlines()

    @Query(
        """
        UPDATE screenshots
        SET ai_indexed = 0,
            analyzed_by_llm = 0,
            ai_summary = '',
            tags = '',
            search_keywords = '',
            category = 'OTHER',
            expiration_date_millis = NULL,
            expiration_label = NULL,
            reminder_enabled = 0
        WHERE is_locked = 0 AND is_trashed = 0
        """
    )
    suspend fun resetAllAiIndexing()

    @Query("INSERT INTO screenshots_fts(screenshots_fts) VALUES('rebuild')")
    suspend fun rebuildFts()

    @Query(
        """
        UPDATE screenshots SET is_archived = 1, reminder_enabled = 0
        WHERE is_archived = 0 AND is_locked = 0 AND is_trashed = 0 AND expiration_date_millis IS NOT NULL AND expiration_date_millis < :nowMillis
        """
    )
    suspend fun archiveExpired(nowMillis: Long)

    @Query(
        """
        DELETE FROM screenshots
        WHERE is_locked = 0 AND is_trashed = 0 AND expiration_date_millis IS NOT NULL AND expiration_date_millis < :nowMillis
        """
    )
    suspend fun deleteExpired(nowMillis: Long)

    @Query(
        """
        SELECT * FROM screenshots
        WHERE is_trashed = 0
          AND backed_up_at IS NULL
          AND (:includeVideos = 1 OR media_type != 'VIDEO')
          AND (:excludeLockbox = 0 OR is_locked = 0)
        ORDER BY captured_at_millis ASC, id ASC
        """
    )
    suspend fun getPendingBackupItemsOnce(
        includeVideos: Boolean,
        excludeLockbox: Boolean
    ): List<ScreenshotEntity>

    @Query(
        """
        SELECT COUNT(*) FROM screenshots
        WHERE is_trashed = 0
          AND (:includeVideos = 1 OR media_type != 'VIDEO')
          AND (:excludeLockbox = 0 OR is_locked = 0)
        """
    )
    fun observeBackupEligibleCount(
        includeVideos: Boolean,
        excludeLockbox: Boolean
    ): Flow<Int>

    @Query(
        """
        SELECT COUNT(*) FROM screenshots
        WHERE is_trashed = 0
          AND backed_up_at IS NOT NULL
          AND (:includeVideos = 1 OR media_type != 'VIDEO')
          AND (:excludeLockbox = 0 OR is_locked = 0)
        """
    )
    fun observeBackedUpCount(
        includeVideos: Boolean,
        excludeLockbox: Boolean
    ): Flow<Int>

    @Query("UPDATE screenshots SET backed_up_at = :backedUpAtMillis WHERE id = :id")
    suspend fun markBackedUp(id: Long, backedUpAtMillis: Long)

    @Query("UPDATE screenshots SET backed_up_at = NULL")
    suspend fun clearAllBackedUpTimestamps()
}
