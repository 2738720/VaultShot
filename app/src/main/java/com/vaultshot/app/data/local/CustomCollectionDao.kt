package com.vaultshot.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface CustomCollectionDao {

    @Query("SELECT * FROM custom_collections ORDER BY created_at_millis ASC")
    fun observeAllCollections(): Flow<List<CustomCollectionEntity>>

    @Query("SELECT * FROM custom_collections ORDER BY created_at_millis ASC")
    suspend fun getAllCollectionsOnce(): List<CustomCollectionEntity>

    @Query("SELECT * FROM custom_collections WHERE id = :id LIMIT 1")
    suspend fun getCollectionById(id: Long): CustomCollectionEntity?

    @Query("SELECT * FROM collection_media_cross_ref")
    fun observeAllCrossRefs(): Flow<List<CollectionMediaCrossRef>>

    @Query("SELECT collection_id FROM collection_media_cross_ref WHERE screenshot_id = :screenshotId")
    fun observeCollectionIdsForMedia(screenshotId: Long): Flow<List<Long>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCollection(collection: CustomCollectionEntity): Long

    @Update
    suspend fun updateCollection(collection: CustomCollectionEntity)

    @Query("DELETE FROM custom_collections WHERE id = :collectionId")
    suspend fun deleteCollectionById(collectionId: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addMediaToCollection(crossRef: CollectionMediaCrossRef)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addMediaToCollections(crossRefs: List<CollectionMediaCrossRef>)

    @Query(
        "DELETE FROM collection_media_cross_ref WHERE collection_id = :collectionId AND screenshot_id = :screenshotId"
    )
    suspend fun removeMediaFromCollection(collectionId: Long, screenshotId: Long)

    @Query(
        "DELETE FROM collection_media_cross_ref WHERE collection_id = :collectionId AND screenshot_id IN (:screenshotIds)"
    )
    suspend fun removeMediaBatchFromCollection(collectionId: Long, screenshotIds: List<Long>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExclusions(exclusions: List<ExcludedCollectionMediaEntity>)

    @Query(
        "DELETE FROM excluded_collection_media WHERE collection_id = :collectionId AND screenshot_id IN (:screenshotIds)"
    )
    suspend fun deleteExclusions(collectionId: Long, screenshotIds: List<Long>)

    @Query("SELECT screenshot_id FROM excluded_collection_media WHERE collection_id = :collectionId")
    suspend fun getExcludedScreenshotIdsForCollectionOnce(collectionId: Long): List<Long>

    @Query("SELECT collection_id FROM excluded_collection_media WHERE screenshot_id = :screenshotId")
    suspend fun getExcludedCollectionIdsForMediaOnce(screenshotId: Long): List<Long>
}
