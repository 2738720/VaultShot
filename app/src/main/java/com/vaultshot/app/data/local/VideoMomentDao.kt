package com.vaultshot.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface VideoMomentDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMoments(moments: List<VideoMomentEntity>)

    @Query("DELETE FROM video_moments WHERE media_id = :mediaId")
    suspend fun deleteMomentsForMedia(mediaId: Long)

    @Transaction
    suspend fun replaceMomentsForMedia(mediaId: Long, moments: List<VideoMomentEntity>) {
        deleteMomentsForMedia(mediaId)
        if (moments.isNotEmpty()) {
            insertMoments(moments)
        }
    }

    @Query("DELETE FROM video_moments WHERE media_id IN (SELECT id FROM screenshots WHERE is_locked = 0)")
    suspend fun deleteAllNonLockedMoments()

    @Query("DELETE FROM video_moments")
    suspend fun deleteAllMoments()

    @Query("SELECT * FROM video_moments WHERE media_id = :mediaId ORDER BY timestamp_ms ASC")
    fun observeMomentsForMedia(mediaId: Long): Flow<List<VideoMomentEntity>>

    @Query("SELECT * FROM video_moments WHERE media_id = :mediaId ORDER BY timestamp_ms ASC")
    suspend fun getMomentsForMediaOnce(mediaId: Long): List<VideoMomentEntity>

    @Query(
        """
        SELECT vm.* FROM video_moments vm
        INNER JOIN screenshots s ON s.id = vm.media_id
        WHERE s.is_archived = 0 AND s.is_locked = 0 AND s.is_trashed = 0
        ORDER BY vm.media_id ASC, vm.timestamp_ms ASC
        """
    )
    fun observeAllActiveMoments(): Flow<List<VideoMomentEntity>>

    @Query(
        """
        SELECT vm.* FROM video_moments vm
        INNER JOIN screenshots s ON s.id = vm.media_id
        WHERE s.is_archived = 0 AND s.is_locked = 0 AND s.is_trashed = 0
        ORDER BY vm.media_id ASC, vm.timestamp_ms ASC
        """
    )
    suspend fun getAllActiveMomentsOnce(): List<VideoMomentEntity>
}
