package com.vaultshot.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Rect
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.vaultshot.app.data.local.MediaPersonCrossRef
import com.vaultshot.app.data.local.PersonClusterEntity
import com.vaultshot.app.data.local.PersonClusterWithCover
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.local.VaultShotDatabase
import com.vaultshot.app.data.preferences.VaultPreferences
import com.vaultshot.app.domain.people.ClusterCandidate
import com.vaultshot.app.domain.people.EmbeddingMath
import com.vaultshot.app.domain.people.MediaPipeFaceEmbedder
import com.vaultshot.app.domain.people.NormalizedFaceBox
import com.vaultshot.app.domain.people.PeoplePetDetector
import com.vaultshot.app.domain.people.PeopleScanEngine
import com.vaultshot.app.domain.search.PeopleSearchQueryParser
import com.vaultshot.app.domain.search.SemanticSearchRanker
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class PeopleClusteringTest {

    @Test
    fun `migration 12 to 13 preserves existing user data and creates people cluster tables`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "vaultshot_migration_12_13_test.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()
        File("${dbFile.path}-wal").delete()
        File("${dbFile.path}-shm").delete()

        // Create a real v12 database populated with existing user screenshots & collections
        val rawDb = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            rawDb.execSQL(
                """
                CREATE TABLE `screenshots` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `content_uri` TEXT NOT NULL,
                    `display_name` TEXT NOT NULL,
                    `captured_at_millis` INTEGER NOT NULL,
                    `indexed_at_millis` INTEGER NOT NULL,
                    `ocr_text` TEXT NOT NULL,
                    `ai_summary` TEXT NOT NULL,
                    `category` TEXT NOT NULL,
                    `tags` TEXT NOT NULL,
                    `expiration_date_millis` INTEGER,
                    `expiration_label` TEXT,
                    `reminder_enabled` INTEGER NOT NULL,
                    `reminder_lead_hours` INTEGER NOT NULL,
                    `is_archived` INTEGER NOT NULL,
                    `analyzed_by_llm` INTEGER NOT NULL,
                    `width` INTEGER NOT NULL,
                    `height` INTEGER NOT NULL,
                    `media_type` TEXT NOT NULL,
                    `duration_millis` INTEGER,
                    `thumbnail_uri` TEXT,
                    `is_sensitive` INTEGER NOT NULL,
                    `is_locked` INTEGER NOT NULL,
                    `lockbox_path` TEXT,
                    `lifespan_type` TEXT NOT NULL,
                    `self_destruct_at_millis` INTEGER,
                    `file_size_bytes` INTEGER NOT NULL,
                    `checked_line_indices` TEXT NOT NULL,
                    `visual_labels` TEXT NOT NULL,
                    `perceptual_hash` INTEGER,
                    `user_note` TEXT,
                    `bucket_id` TEXT,
                    `ai_indexed` INTEGER NOT NULL,
                    `search_keywords` TEXT NOT NULL
                )
                """.trimIndent()
            )
            rawDb.execSQL("CREATE UNIQUE INDEX `index_screenshots_content_uri` ON `screenshots` (`content_uri`)")
            rawDb.execSQL(
                "CREATE VIRTUAL TABLE `screenshots_fts` USING FTS4(" +
                    "`display_name` TEXT NOT NULL, " +
                    "`ocr_text` TEXT NOT NULL, " +
                    "`ai_summary` TEXT NOT NULL, " +
                    "`category` TEXT NOT NULL, " +
                    "`tags` TEXT NOT NULL, " +
                    "`expiration_label` TEXT, " +
                    "`user_note` TEXT, " +
                    "`search_keywords` TEXT NOT NULL, " +
                    "content=`screenshots`)"
            )
            rawDb.execSQL(
                """
                CREATE TABLE `custom_collections` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL,
                    `icon_key` TEXT NOT NULL,
                    `color_hex` INTEGER NOT NULL,
                    `auto_sort_keywords` TEXT NOT NULL,
                    `created_at_millis` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                """
                CREATE TABLE `collection_media_cross_ref` (
                    `collection_id` INTEGER NOT NULL,
                    `screenshot_id` INTEGER NOT NULL,
                    `added_at_millis` INTEGER NOT NULL,
                    PRIMARY KEY(`collection_id`, `screenshot_id`),
                    FOREIGN KEY(`collection_id`) REFERENCES `custom_collections`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
                    FOREIGN KEY(`screenshot_id`) REFERENCES `screenshots`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            rawDb.execSQL("CREATE INDEX `index_collection_media_cross_ref_collection_id` ON `collection_media_cross_ref` (`collection_id`)")
            rawDb.execSQL("CREATE INDEX `index_collection_media_cross_ref_screenshot_id` ON `collection_media_cross_ref` (`screenshot_id`)")

            rawDb.execSQL(
                """
                INSERT INTO screenshots (
                    id, content_uri, display_name, captured_at_millis, indexed_at_millis,
                    ocr_text, ai_summary, category, tags, reminder_enabled, reminder_lead_hours,
                    is_archived, analyzed_by_llm, width, height, media_type, is_sensitive,
                    is_locked, lifespan_type, file_size_bytes, checked_line_indices,
                    visual_labels, ai_indexed, search_keywords
                ) VALUES (
                    42, 'content://media/external/images/42', 'family_portrait.jpg', 1700000000000, 1700000001000,
                    '', 'Family photo', 'Photos', 'family', 0, 24,
                    0, 0, 1080, 1440, 'IMAGE', 0,
                    0, 'PERMANENT', 204800, '', 'person', 1, 'family portrait'
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                """
                INSERT INTO custom_collections (id, name, icon_key, color_hex, auto_sort_keywords, created_at_millis)
                VALUES (7, 'Favorites', 'STAR', 4281911288, 'family', 1700000000000)
                """.trimIndent()
            )
            rawDb.version = 12
        } finally {
            rawDb.close()
        }

        // Open with Room at v14 using MIGRATION_12_13 + MIGRATION_13_14 (without fallbackToDestructiveMigration!)
        val migratedDb = Room.databaseBuilder(context, VaultShotDatabase::class.java, dbName)
            .addMigrations(
                VaultShotDatabase.MIGRATION_12_13,
                VaultShotDatabase.MIGRATION_13_14,
                VaultShotDatabase.MIGRATION_14_15,
                VaultShotDatabase.MIGRATION_15_16,
                VaultShotDatabase.MIGRATION_16_17,
                VaultShotDatabase.MIGRATION_17_18,
                VaultShotDatabase.MIGRATION_18_19,
                VaultShotDatabase.MIGRATION_19_20
            )
            .allowMainThreadQueries()
            .build()

        try {
            val screenshotDao = migratedDb.screenshotDao()
            val clusterDao = migratedDb.personClusterDao()
            val collectionDao = migratedDb.customCollectionDao()

            // Verify existing data survived intact
            val preserved = screenshotDao.getById(42L)
            assertNotNull(preserved)
            assertEquals("family_portrait.jpg", preserved!!.displayName)
            assertEquals(false, preserved.peopleScanned)
            assertEquals(1, collectionDao.getAllCollectionsOnce().size)

            // Verify new tables & foreign key cascade work cleanly
            val embedding = EmbeddingMath.l2Normalize(floatArrayOf(0.8f, 0.4f, 0.2f, 0.1f))
            val clusterId = clusterDao.insertCluster(
                PersonClusterEntity(
                    name = "Alex",
                    type = PersonClusterEntity.TYPE_PERSON,
                    coverMediaId = 42L,
                    coverFaceBox = "0.2000,0.1000,0.5000,0.4000",
                    centroidEmbedding = EmbeddingMath.floatArrayToBytes(embedding),
                    photoCount = 1,
                    isHidden = false
                )
            )
            clusterDao.insertCrossRef(
                MediaPersonCrossRef(
                    mediaId = 42L,
                    clusterId = clusterId,
                    faceBox = "0.2000,0.1000,0.5000,0.4000"
                )
            )

            val clusterPhotos = clusterDao.observeMediaForCluster(clusterId).first()
            assertEquals(listOf(42L), clusterPhotos.map { it.id })

            // Deleting screenshot must cascade delete MediaPersonCrossRef
            screenshotDao.deleteById(42L)
            assertTrue(clusterDao.getCrossRefsForClusterOnce(clusterId).isEmpty())
        } finally {
            migratedDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `unscanned people query excludes locked photos, videos, and already scanned photos`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, VaultShotDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.screenshotDao()
            val now = System.currentTimeMillis()
            val eligibleId = dao.upsert(
                ScreenshotEntity(
                    contentUri = "file:///photo_unscanned.jpg",
                    displayName = "photo_unscanned.jpg",
                    capturedAtMillis = now,
                    ocrText = "",
                    aiSummary = "Photo",
                    category = "",
                    tags = "",
                    isLocked = false,
                    peopleScanned = false
                )
            )
            dao.upsert(
                ScreenshotEntity(
                    contentUri = "file:///photo_locked.jpg",
                    displayName = "photo_locked.jpg",
                    capturedAtMillis = now + 10,
                    ocrText = "",
                    aiSummary = "Locked",
                    category = "",
                    tags = "",
                    isLocked = true,
                    peopleScanned = false
                )
            )
            dao.upsert(
                ScreenshotEntity(
                    contentUri = "file:///video.mp4",
                    displayName = "video.mp4",
                    capturedAtMillis = now + 20,
                    ocrText = "",
                    aiSummary = "Video",
                    category = "Videos",
                    tags = "video",
                    mediaType = ScreenshotEntity.MEDIA_TYPE_VIDEO,
                    isLocked = false,
                    peopleScanned = false
                )
            )
            dao.upsert(
                ScreenshotEntity(
                    contentUri = "file:///photo_scanned.jpg",
                    displayName = "photo_scanned.jpg",
                    capturedAtMillis = now + 30,
                    ocrText = "",
                    aiSummary = "Scanned",
                    category = "",
                    tags = "",
                    isLocked = false,
                    peopleScanned = true
                )
            )

            assertEquals(1, dao.getUnscannedPeopleCountOnce())
            val batch = dao.getUnscannedPeopleBatch(10)
            assertEquals(listOf(eligibleId), batch.map { it.id })

            dao.markPeopleScanned(eligibleId)
            assertEquals(0, dao.getUnscannedPeopleCountOnce())
        } finally {
            db.close()
        }
    }

    @Test
    fun `embedding math serializes accurately and clusters with strict cosine threshold`() {
        val original = EmbeddingMath.l2Normalize(floatArrayOf(0.9f, 0.2f, -0.1f, 0.35f))
        val bytes = EmbeddingMath.floatArrayToBytes(original)
        val restored = EmbeddingMath.bytesToFloatArray(bytes)
        assertArrayEquals(original, restored, 1e-6f)

        val personA = EmbeddingMath.l2Normalize(floatArrayOf(1.0f, 0.0f, 0.0f, 0.0f))
        val personANear = EmbeddingMath.l2Normalize(floatArrayOf(0.96f, 0.28f, 0.0f, 0.0f))
        val personDifferent = EmbeddingMath.l2Normalize(floatArrayOf(0.5f, 0.866f, 0.0f, 0.0f))

        val candidates = listOf(
            ClusterCandidate(id = 1L, type = PersonClusterEntity.TYPE_PERSON, centroid = personA, photoCount = 2),
            ClusterCandidate(id = 2L, type = PersonClusterEntity.TYPE_PET, centroid = personA, photoCount = 1)
        )

        // Matching person exceeds strict threshold
        val match = EmbeddingMath.findBestMatchingCluster(
            embedding = personANear,
            type = PersonClusterEntity.TYPE_PERSON,
            candidates = candidates
        )
        assertNotNull(match)
        assertEquals(1L, match!!.clusterId)
        assertTrue(match.similarity >= EmbeddingMath.PERSON_SIMILARITY_THRESHOLD)

        // Different person below strict threshold returns null -> triggers new cluster creation
        val noMatch = EmbeddingMath.findBestMatchingCluster(
            embedding = personDifferent,
            type = PersonClusterEntity.TYPE_PERSON,
            candidates = candidates
        )
        assertNull(noMatch)

        // Same-photo exclusion prevents collapsing two distinct faces in one photo into same cluster
        val excluded = EmbeddingMath.findBestMatchingCluster(
            embedding = personANear,
            type = PersonClusterEntity.TYPE_PERSON,
            candidates = candidates,
            excludedClusterIds = setOf(1L)
        )
        assertNull(excluded)

        // Running centroid shifts toward new sample while staying L2 normalized
        val updated = EmbeddingMath.updateRunningCentroid(personA, 2, personANear)
        assertTrue(updated[1] > 0f)
        assertEquals(1f, EmbeddingMath.cosineSimilarity(updated, updated), 1e-5f)
    }

    @Test
    fun `normalized face box serializes and expands within image bounds`() {
        val box = NormalizedFaceBox.fromPixelRect(Rect(100, 200, 300, 600), 1000, 1000)
        assertNotNull(box)
        val parsed = NormalizedFaceBox.fromStorageString(box!!.toStorageString())
        assertNotNull(parsed)
        assertEquals(0.1f, parsed!!.left, 1e-3f)
        assertEquals(0.2f, parsed.top, 1e-3f)
        assertEquals(0.3f, parsed.right, 1e-3f)
        assertEquals(0.6f, parsed.bottom, 1e-3f)

        val expanded = parsed.toExpandedPixelRect(1000, 1000, paddingFraction = 0.2f)
        assertTrue(expanded.left in 0..100)
        assertTrue(expanded.right in 300..1000)
        assertTrue(expanded.top in 0..200)
        assertTrue(expanded.bottom in 600..1000)
    }

    @Test
    fun `visible clusters sort named first then by photo count and merge combines cross refs atomically`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, VaultShotDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val screenshotDao = db.screenshotDao()
            val clusterDao = db.personClusterDao()
            val now = System.currentTimeMillis()

            val p1 = screenshotDao.upsert(
                ScreenshotEntity(
                    contentUri = "file:///p1.jpg",
                    displayName = "p1.jpg",
                    capturedAtMillis = now,
                    ocrText = "",
                    aiSummary = "",
                    category = "",
                    tags = ""
                )
            )
            val p2 = screenshotDao.upsert(
                ScreenshotEntity(
                    contentUri = "file:///p2.jpg",
                    displayName = "p2.jpg",
                    capturedAtMillis = now + 1000,
                    ocrText = "",
                    aiSummary = "",
                    category = "",
                    tags = ""
                )
            )
            val p3 = screenshotDao.upsert(
                ScreenshotEntity(
                    contentUri = "file:///p3.jpg",
                    displayName = "p3.jpg",
                    capturedAtMillis = now + 2000,
                    ocrText = "",
                    aiSummary = "",
                    category = "",
                    tags = ""
                )
            )

            val vecA = EmbeddingMath.floatArrayToBytes(EmbeddingMath.l2Normalize(floatArrayOf(1f, 0f, 0f)))
            val vecB = EmbeddingMath.floatArrayToBytes(EmbeddingMath.l2Normalize(floatArrayOf(0f, 1f, 0f)))

            val unnamedManyId = clusterDao.insertCluster(
                PersonClusterEntity(
                    name = null,
                    type = PersonClusterEntity.TYPE_PERSON,
                    coverMediaId = p1,
                    coverFaceBox = "0.1,0.1,0.5,0.5",
                    centroidEmbedding = vecA,
                    photoCount = 10,
                    isHidden = false
                )
            )
            val namedFewId = clusterDao.insertCluster(
                PersonClusterEntity(
                    name = "Maya",
                    type = PersonClusterEntity.TYPE_PERSON,
                    coverMediaId = p2,
                    coverFaceBox = "0.2,0.2,0.6,0.6",
                    centroidEmbedding = vecA,
                    photoCount = 2,
                    isHidden = false
                )
            )
            val namedMoreId = clusterDao.insertCluster(
                PersonClusterEntity(
                    name = "Luna",
                    type = PersonClusterEntity.TYPE_PET,
                    coverMediaId = p3,
                    coverFaceBox = "0.2,0.2,0.7,0.7",
                    centroidEmbedding = vecB,
                    photoCount = 5,
                    isHidden = false
                )
            )
            val hiddenId = clusterDao.insertCluster(
                PersonClusterEntity(
                    name = "Stranger",
                    type = PersonClusterEntity.TYPE_PERSON,
                    coverMediaId = p1,
                    coverFaceBox = "0.1,0.1,0.4,0.4",
                    centroidEmbedding = vecB,
                    photoCount = 4,
                    isHidden = true
                )
            )

            // Visible clusters: named first (sorted by photo_count DESC), then unnamed, excluding hidden
            val visible = clusterDao.observeVisibleClustersWithCover().first()
            assertEquals(listOf(namedMoreId, namedFewId, unnamedManyId), visible.map { it.cluster.id })
            assertEquals("file:///p3.jpg", visible.first().effectiveCoverUri)

            // All clusters include hidden at the end
            val all = clusterDao.observeAllClustersWithCover().first()
            assertEquals(listOf(namedMoreId, namedFewId, unnamedManyId, hiddenId), all.map { it.cluster.id })

            // Attach cross refs and merge unnamedManyId into namedFewId (with overlapping photo p1)
            clusterDao.insertCrossRef(MediaPersonCrossRef(p1, namedFewId, "0.1,0.1,0.4,0.4"))
            clusterDao.insertCrossRef(MediaPersonCrossRef(p1, unnamedManyId, "0.1,0.1,0.4,0.4"))
            clusterDao.insertCrossRef(MediaPersonCrossRef(p2, unnamedManyId, "0.2,0.2,0.5,0.5"))

            val merged = clusterDao.mergeClustersAtomic(
                targetClusterId = namedFewId,
                sourceClusterId = unnamedManyId,
                mergedCentroid = vecA,
                resolvedName = null
            )
            assertTrue(merged)
            assertNull(clusterDao.getClusterById(unnamedManyId))

            val updatedTarget = clusterDao.getClusterById(namedFewId)
            assertNotNull(updatedTarget)
            assertEquals(2, updatedTarget!!.photoCount)
            assertEquals("Maya", updatedTarget.name)
            val mergedPhotos = clusterDao.observeMediaForCluster(namedFewId).first()
            assertEquals(setOf(p1, p2), mergedPhotos.map { it.id }.toSet())
        } finally {
            db.close()
        }
    }

    @Test
    fun `people search query parser matches whole words, multi-word names, ignores hidden, and removes chips cleanly`() {
        val emb = ByteArray(16)
        val clusters = listOf(
            PersonClusterEntity(id = 1L, name = "Alex", type = PersonClusterEntity.TYPE_PERSON, coverMediaId = 1L, coverFaceBox = "", centroidEmbedding = emb, photoCount = 12, isHidden = false),
            PersonClusterEntity(id = 2L, name = "Sarah", type = PersonClusterEntity.TYPE_PERSON, coverMediaId = 2L, coverFaceBox = "", centroidEmbedding = emb, photoCount = 8, isHidden = false),
            PersonClusterEntity(id = 3L, name = "Max", type = PersonClusterEntity.TYPE_PET, coverMediaId = 3L, coverFaceBox = "", centroidEmbedding = emb, photoCount = 15, isHidden = false),
            PersonClusterEntity(id = 4L, name = "Mary", type = PersonClusterEntity.TYPE_PERSON, coverMediaId = 4L, coverFaceBox = "", centroidEmbedding = emb, photoCount = 9, isHidden = false),
            PersonClusterEntity(id = 5L, name = "Mary Jane", type = PersonClusterEntity.TYPE_PERSON, coverMediaId = 5L, coverFaceBox = "", centroidEmbedding = emb, photoCount = 4, isHidden = false),
            PersonClusterEntity(id = 6L, name = "Ghost", type = PersonClusterEntity.TYPE_PERSON, coverMediaId = 6L, coverFaceBox = "", centroidEmbedding = emb, photoCount = 20, isHidden = true)
        )

        // Two names -> 2 clusters, 0 keywords
        val twoPeople = PeopleSearchQueryParser.parse("alex SARAH", clusters)
        assertEquals(listOf(1L, 2L), twoPeople.matchedClusterIds)
        assertEquals("", twoPeople.remainingQuery)

        // Connector word between two matched names is stripped cleanly
        val twoWithConnector = PeopleSearchQueryParser.parse("Alex and Sarah", clusters)
        assertEquals(listOf(1L, 2L), twoWithConnector.matchedClusterIds)
        assertEquals("", twoWithConnector.remainingQuery)

        // Person/pet + keyword -> 1 cluster + remaining keyword
        val petAndKeyword = PeopleSearchQueryParser.parse("Max beach sunset", clusters)
        assertEquals(listOf(3L), petAndKeyword.matchedClusterIds)
        assertEquals("beach sunset", petAndKeyword.remainingQuery)

        // Multi-word name takes precedence over shorter single-word name
        val multiWord = PeopleSearchQueryParser.parse("mary jane birthday", clusters)
        assertEquals(listOf(5L), multiWord.matchedClusterIds)
        assertEquals("birthday", multiWord.remainingQuery)

        // Whole-word enforcement: partial prefixes/substrings must NOT match
        val partial = PeopleSearchQueryParser.parse("Alexandra maximum album", clusters)
        assertTrue(partial.matchedClusterIds.isEmpty())
        assertEquals("Alexandra maximum album", partial.remainingQuery)

        // Hidden cluster must NEVER match
        val hidden = PeopleSearchQueryParser.parse("Ghost beach", clusters)
        assertTrue(hidden.matchedClusterIds.isEmpty())
        assertEquals("Ghost beach", hidden.remainingQuery)

        // Removing a chip strips only that cluster and adjacent connector while preserving the rest
        val afterRemovingAlex = PeopleSearchQueryParser.removeClusterFromQuery(
            rawQuery = "Alex and Sarah beach",
            clusterIdToRemove = 1L,
            namedClusters = clusters
        )
        assertEquals("Sarah beach", afterRemovingAlex)

        val afterRemovingMultiWord = PeopleSearchQueryParser.removeClusterFromQuery(
            rawQuery = "Mary Jane Max",
            clusterIdToRemove = 5L,
            namedClusters = clusters
        )
        assertEquals("Max", afterRemovingMultiWord)
    }

    @Test
    fun `multi-person intersection and combined FTS keyword search return strict matches`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, VaultShotDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val screenshotDao = db.screenshotDao()
            val clusterDao = db.personClusterDao()
            val now = System.currentTimeMillis()
            val emb = EmbeddingMath.floatArrayToBytes(EmbeddingMath.l2Normalize(floatArrayOf(1f, 0f, 0f)))

            val photoAlexOnly = screenshotDao.upsert(
                ScreenshotEntity(
                    contentUri = "file:///alex_park.jpg",
                    displayName = "alex_park.jpg",
                    capturedAtMillis = now,
                    ocrText = "",
                    aiSummary = "Alex hiking in the park",
                    category = "Photos",
                    tags = "park,hiking",
                    searchKeywords = "park hiking"
                )
            )
            val photoSarahOnly = screenshotDao.upsert(
                ScreenshotEntity(
                    contentUri = "file:///sarah_cafe.jpg",
                    displayName = "sarah_cafe.jpg",
                    capturedAtMillis = now + 1000,
                    ocrText = "",
                    aiSummary = "Sarah at a coffee shop",
                    category = "Photos",
                    tags = "coffee,cafe",
                    searchKeywords = "coffee cafe"
                )
            )
            val photoAlexSarahBeach = screenshotDao.upsert(
                ScreenshotEntity(
                    contentUri = "file:///alex_sarah_beach.jpg",
                    displayName = "alex_sarah_beach.jpg",
                    capturedAtMillis = now + 2000,
                    ocrText = "",
                    aiSummary = "Sunny day at the beach with ocean waves",
                    category = "Photos",
                    tags = "beach,ocean,summer",
                    searchKeywords = "beach ocean summer"
                )
            )
            val photoAlexSarahDinner = screenshotDao.upsert(
                ScreenshotEntity(
                    contentUri = "file:///alex_sarah_dinner.jpg",
                    displayName = "alex_sarah_dinner.jpg",
                    capturedAtMillis = now + 3000,
                    ocrText = "",
                    aiSummary = "Birthday dinner at Italian restaurant",
                    category = "Photos",
                    tags = "dinner,restaurant",
                    searchKeywords = "dinner restaurant"
                )
            )

            val alexId = clusterDao.insertCluster(
                PersonClusterEntity(
                    name = "Alex",
                    type = PersonClusterEntity.TYPE_PERSON,
                    coverMediaId = photoAlexOnly,
                    coverFaceBox = "0.1,0.1,0.4,0.4",
                    centroidEmbedding = emb,
                    photoCount = 3,
                    isHidden = false
                )
            )
            val sarahId = clusterDao.insertCluster(
                PersonClusterEntity(
                    name = "Sarah",
                    type = PersonClusterEntity.TYPE_PERSON,
                    coverMediaId = photoSarahOnly,
                    coverFaceBox = "0.2,0.2,0.5,0.5",
                    centroidEmbedding = emb,
                    photoCount = 3,
                    isHidden = false
                )
            )
            val hiddenClusterId = clusterDao.insertCluster(
                PersonClusterEntity(
                    name = "HiddenPerson",
                    type = PersonClusterEntity.TYPE_PERSON,
                    coverMediaId = photoAlexOnly,
                    coverFaceBox = "0.3,0.3,0.6,0.6",
                    centroidEmbedding = emb,
                    photoCount = 1,
                    isHidden = true
                )
            )

            clusterDao.insertCrossRef(MediaPersonCrossRef(photoAlexOnly, alexId, "0.1,0.1,0.4,0.4"))
            clusterDao.insertCrossRef(MediaPersonCrossRef(photoSarahOnly, sarahId, "0.2,0.2,0.5,0.5"))
            clusterDao.insertCrossRef(MediaPersonCrossRef(photoAlexSarahBeach, alexId, "0.1,0.1,0.3,0.3"))
            clusterDao.insertCrossRef(MediaPersonCrossRef(photoAlexSarahBeach, sarahId, "0.5,0.1,0.8,0.4"))
            clusterDao.insertCrossRef(MediaPersonCrossRef(photoAlexSarahDinner, alexId, "0.1,0.1,0.3,0.3"))
            clusterDao.insertCrossRef(MediaPersonCrossRef(photoAlexSarahDinner, sarahId, "0.5,0.1,0.8,0.4"))
            clusterDao.insertCrossRef(MediaPersonCrossRef(photoAlexOnly, hiddenClusterId, "0.3,0.3,0.6,0.6"))

            // Named visible clusters exclude hidden
            val namedVisible = clusterDao.getNamedVisibleClustersOnce()
            assertEquals(setOf(alexId, sarahId), namedVisible.map { it.id }.toSet())

            // Single person query returns all 3 photos of Alex
            val alexMedia = clusterDao.getMediaIdsForAllClusters(listOf(alexId), 1).toSet()
            assertEquals(setOf(photoAlexOnly, photoAlexSarahBeach, photoAlexSarahDinner), alexMedia)

            // Multi-person intersection ("Alex Sarah") returns ONLY the 2 photos containing BOTH
            val parsedPair = PeopleSearchQueryParser.parse("Alex Sarah", namedVisible)
            assertEquals(listOf(alexId, sarahId), parsedPair.matchedClusterIds)
            assertEquals("", parsedPair.remainingQuery)
            val togetherMedia = clusterDao.getMediaIdsForAllClusters(
                parsedPair.matchedClusterIds,
                parsedPair.matchedClusterIds.size
            ).toSet()
            assertEquals(setOf(photoAlexSarahBeach, photoAlexSarahDinner), togetherMedia)

            // Combined multi-person + FTS keyword ("Alex Sarah beach") returns ONLY the beach photo together
            val parsedHybrid = PeopleSearchQueryParser.parse("Alex Sarah beach", namedVisible)
            assertEquals(listOf(alexId, sarahId), parsedHybrid.matchedClusterIds)
            assertEquals("beach", parsedHybrid.remainingQuery)
            val clusterMediaIds = clusterDao.getMediaIdsForAllClusters(
                parsedHybrid.matchedClusterIds,
                parsedHybrid.matchedClusterIds.size
            ).toHashSet()
            val allActive = screenshotDao.getAllActiveOnce()
            val ftsQuery = SemanticSearchRanker.buildFtsQuery(parsedHybrid.remainingQuery)
            val ftsCandidates = screenshotDao.searchFtsOnce(ftsQuery, parsedHybrid.remainingQuery)
            val hybridMatches = SemanticSearchRanker.rank(
                parsedHybrid.remainingQuery,
                ftsCandidates,
                allActive
            ).filter { it.id in clusterMediaIds }
            assertEquals(listOf(photoAlexSarahBeach), hybridMatches.map { it.id })
        } finally {
            db.close()
        }
    }

    @Test
    fun `peopleGroupingEnabled preference defaults to true and toggles cleanly`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = VaultPreferences(context)

        assertTrue(prefs.settingsFlow.first().peopleGroupingEnabled)
        prefs.setPeopleGroupingEnabled(false)
        assertEquals(false, prefs.settingsFlow.first().peopleGroupingEnabled)
        prefs.setPeopleGroupingEnabled(true)
        assertEquals(true, prefs.settingsFlow.first().peopleGroupingEnabled)
    }

    @Test
    fun `resetAllPeopleScanned resets only non-locked images and preserves Lockbox isolation`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, VaultShotDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.screenshotDao()
            val now = System.currentTimeMillis()
            val normalId = dao.upsert(
                ScreenshotEntity(
                    contentUri = "file:///normal_scanned.jpg",
                    displayName = "normal_scanned.jpg",
                    capturedAtMillis = now,
                    ocrText = "",
                    aiSummary = "",
                    category = "",
                    tags = "",
                    isLocked = false,
                    peopleScanned = true
                )
            )
            val lockedId = dao.upsert(
                ScreenshotEntity(
                    contentUri = "file:///locked_scanned.jpg",
                    displayName = "locked_scanned.jpg",
                    capturedAtMillis = now + 1000,
                    ocrText = "",
                    aiSummary = "",
                    category = "",
                    tags = "",
                    isLocked = true,
                    peopleScanned = true
                )
            )

            assertEquals(0, dao.getUnscannedPeopleCountOnce())
            dao.resetAllPeopleScanned()

            assertEquals(1, dao.getUnscannedPeopleCountOnce())
            assertEquals(false, dao.getById(normalId)?.peopleScanned)
            assertEquals(true, dao.getById(lockedId)?.peopleScanned)
        } finally {
            db.close()
        }
    }

    @Test
    fun `mobilenet_v3_small tflite asset exists and embedder surfaces explicit error when native runtime unavailable`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bytes = context.assets.open(MediaPipeFaceEmbedder.MODEL_ASSET_PATH).use { it.readBytes() }
        assertTrue("Expected mobilenet_v3_small.tflite to be bundled in assets", bytes.size > 100_000)

        val embedder = MediaPipeFaceEmbedder(context)
        val result = embedder.initialize()
        // On Robolectric JVM without native Android .so, initialize() must never hang or swallow
        // errors — it must either succeed or fail with a clear, non-blank diagnostic message.
        if (result.isFailure) {
            val msg = result.exceptionOrNull()?.let { MediaPipeFaceEmbedder.formatError(it) }
                ?: embedder.lastInitError
            assertNotNull(msg)
            assertTrue("Expected error class and message, got: $msg", msg!!.contains(": "))
        }
        embedder.close()
    }

    @Test
    fun `people scan engine emits Loading model status and stops immediately with exact Throwable error on init failure`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, VaultShotDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefs = VaultPreferences(context)
        prefs.setPeopleGroupingEnabled(true)

        try {
            val dao = db.screenshotDao()
            dao.upsert(
                ScreenshotEntity(
                    contentUri = "file:///test_face_photo.jpg",
                    displayName = "test_face_photo.jpg",
                    capturedAtMillis = System.currentTimeMillis(),
                    ocrText = "",
                    aiSummary = "",
                    category = "",
                    tags = "",
                    isLocked = false,
                    peopleScanned = false
                )
            )

            val observedStatuses = mutableListOf<String>()
            val result = PeopleScanEngine.runScanLocked(
                context = context,
                database = db,
                preferences = prefs,
                forceRescanIfEmpty = false,
                onStepProgress = { p ->
                    if (p.statusMessage.isNotBlank()) observedStatuses.add(p.statusMessage)
                }
            )

            assertTrue("Expected initial 'Loading model...' step", observedStatuses.firstOrNull() == "Loading model...")
            val finalProgress = PeopleScanEngine.progress.value
            assertEquals("Progress bar must stop when scan finishes or errors", false, finalProgress.isRunning)
            if (!result.isSuccess) {
                assertNotNull(finalProgress.errorMessage)
                assertTrue(
                    "Expected exact Throwable class name + message, got: ${finalProgress.errorMessage}",
                    finalProgress.errorMessage!!.contains(": ")
                )
            }
        } finally {
            PeopleScanEngine.stopForegroundScan(clearError = true)
            db.close()
        }
    }

    @Test
    fun `formatError preserves exact Throwable class name and message`() {
        val ule = UnsatisfiedLinkError("dlopen failed: library \"libmediapipe_tasks_vision_jni.so\" not found")
        val formatted = MediaPipeFaceEmbedder.formatError(ule)
        assertTrue(formatted.startsWith("UnsatisfiedLinkError: "))
        assertTrue(formatted.contains("libmediapipe_tasks_vision_jni.so"))
    }

    @Test
    fun `removeMediaFromClusterAtomic unlinks photo without deleting it, updates cover, and records exclusion`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, VaultShotDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val screenshotDao = db.screenshotDao()
            val clusterDao = db.personClusterDao()
            val now = System.currentTimeMillis()
            val embVec = EmbeddingMath.l2Normalize(floatArrayOf(1f, 0f, 0f, 0f))
            val embBytes = EmbeddingMath.floatArrayToBytes(embVec)

            val p1 = screenshotDao.upsert(
                ScreenshotEntity(
                    contentUri = "file:///remove_p1.jpg",
                    displayName = "remove_p1.jpg",
                    capturedAtMillis = now,
                    ocrText = "",
                    aiSummary = "",
                    category = "",
                    tags = "",
                    peopleScanned = true
                )
            )
            val p2 = screenshotDao.upsert(
                ScreenshotEntity(
                    contentUri = "file:///remove_p2.jpg",
                    displayName = "remove_p2.jpg",
                    capturedAtMillis = now + 1000,
                    ocrText = "",
                    aiSummary = "",
                    category = "",
                    tags = "",
                    peopleScanned = true
                )
            )

            val clusterId = clusterDao.insertCluster(
                PersonClusterEntity(
                    name = "Alex",
                    type = PersonClusterEntity.TYPE_PERSON,
                    coverMediaId = p1,
                    coverFaceBox = "0.1,0.1,0.4,0.4",
                    centroidEmbedding = embBytes,
                    photoCount = 2,
                    isHidden = false
                )
            )
            clusterDao.insertCrossRef(MediaPersonCrossRef(p1, clusterId, "0.1,0.1,0.4,0.4"))
            clusterDao.insertCrossRef(MediaPersonCrossRef(p2, clusterId, "0.2,0.2,0.5,0.5"))

            val removed = clusterDao.removeMediaFromClusterAtomic(clusterId, listOf(p1))
            assertEquals(1, removed)

            // Photo p1 MUST remain safely in Vault screenshots table
            assertNotNull(screenshotDao.getById(p1))

            // CrossRef deleted, count updated, and cover switched to p2
            val updatedCluster = clusterDao.getClusterById(clusterId)
            assertNotNull(updatedCluster)
            assertEquals(1, updatedCluster!!.photoCount)
            assertEquals(p2, updatedCluster.coverMediaId)
            assertEquals(listOf(p2), clusterDao.observeMediaForCluster(clusterId).first().map { it.id })

            // Exclusion recorded so future scans skip clusterId for p1
            val excludedClusters = clusterDao.getExcludedClusterIdsForMediaOnce(p1).toSet()
            assertEquals(setOf(clusterId), excludedClusters)
            val matchIfRescanned = EmbeddingMath.findBestMatchingCluster(
                embedding = embVec,
                type = PersonClusterEntity.TYPE_PERSON,
                candidates = listOf(
                    ClusterCandidate(clusterId, PersonClusterEntity.TYPE_PERSON, embVec, 1)
                ),
                excludedClusterIds = excludedClusters
            )
            assertNull("Excluded cluster must not be re-assigned during future scans", matchIfRescanned)
        } finally {
            db.close()
        }
    }

    @Test
    fun `addMediaToClusterAtomic clears prior exclusion and immediately matches single and multi-person search`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, VaultShotDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val screenshotDao = db.screenshotDao()
            val clusterDao = db.personClusterDao()
            val now = System.currentTimeMillis()
            val embBytes = EmbeddingMath.floatArrayToBytes(EmbeddingMath.l2Normalize(floatArrayOf(1f, 0f, 0f)))

            val sideProfileId = screenshotDao.upsert(
                ScreenshotEntity(
                    contentUri = "file:///side_profile.jpg",
                    displayName = "side_profile.jpg",
                    capturedAtMillis = now,
                    ocrText = "",
                    aiSummary = "Side profile at the park",
                    category = "Photos",
                    tags = "park",
                    peopleScanned = true
                )
            )

            val alexId = clusterDao.insertCluster(
                PersonClusterEntity(
                    name = "Alex",
                    type = PersonClusterEntity.TYPE_PERSON,
                    coverMediaId = sideProfileId,
                    coverFaceBox = "",
                    centroidEmbedding = embBytes,
                    photoCount = 0,
                    isHidden = false
                )
            )
            val sarahId = clusterDao.insertCluster(
                PersonClusterEntity(
                    name = "Sarah",
                    type = PersonClusterEntity.TYPE_PERSON,
                    coverMediaId = sideProfileId,
                    coverFaceBox = "",
                    centroidEmbedding = embBytes,
                    photoCount = 0,
                    isHidden = false
                )
            )

            // Simulate prior manual removal from Alex, then user manually adds back
            clusterDao.removeMediaFromClusterAtomic(alexId, listOf(sideProfileId))
            assertTrue(alexId in clusterDao.getExcludedClusterIdsForMediaOnce(sideProfileId))

            val addedAlex = clusterDao.addMediaToClusterAtomic(alexId, listOf(sideProfileId))
            val addedSarah = clusterDao.addMediaToClusterAtomic(sarahId, listOf(sideProfileId))
            assertEquals(1, addedAlex)
            assertEquals(1, addedSarah)
            assertTrue(clusterDao.getExcludedClusterIdsForMediaOnce(sideProfileId).isEmpty())

            // Photo Details linked clusters observe both Alex & Sarah
            val linkedClusters = clusterDao.observeClustersForMedia(sideProfileId).first()
            assertEquals(setOf(alexId, sarahId), linkedClusters.map { it.cluster.id }.toSet())

            // Single-name search and multi-name search immediately find the manually added photo
            assertEquals(listOf(sideProfileId), clusterDao.getMediaIdsForAllClusters(listOf(alexId), 1))
            assertEquals(listOf(sideProfileId), clusterDao.getMediaIdsForAllClusters(listOf(alexId, sarahId), 2))
        } finally {
            db.close()
        }
    }

    @Test
    fun `deleteClusterAtomic removes group and links without deleting photos or resetting peopleScanned`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, VaultShotDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val screenshotDao = db.screenshotDao()
            val clusterDao = db.personClusterDao()
            val now = System.currentTimeMillis()
            val embBytes = EmbeddingMath.floatArrayToBytes(EmbeddingMath.l2Normalize(floatArrayOf(0f, 1f, 0f)))

            val p1 = screenshotDao.upsert(
                ScreenshotEntity(
                    contentUri = "file:///del_group_p1.jpg",
                    displayName = "del_group_p1.jpg",
                    capturedAtMillis = now,
                    ocrText = "",
                    aiSummary = "",
                    category = "",
                    tags = "",
                    peopleScanned = true
                )
            )
            val p2 = screenshotDao.upsert(
                ScreenshotEntity(
                    contentUri = "file:///del_group_p2.jpg",
                    displayName = "del_group_p2.jpg",
                    capturedAtMillis = now + 1000,
                    ocrText = "",
                    aiSummary = "",
                    category = "",
                    tags = "",
                    peopleScanned = true
                )
            )

            val clusterId = clusterDao.insertCluster(
                PersonClusterEntity(
                    name = "Background Stranger",
                    type = PersonClusterEntity.TYPE_PERSON,
                    coverMediaId = p1,
                    coverFaceBox = "0.1,0.1,0.3,0.3",
                    centroidEmbedding = embBytes,
                    photoCount = 2,
                    isHidden = false
                )
            )
            clusterDao.insertCrossRef(MediaPersonCrossRef(p1, clusterId, "0.1,0.1,0.3,0.3"))
            clusterDao.insertCrossRef(MediaPersonCrossRef(p2, clusterId, "0.2,0.2,0.4,0.4"))

            val deleted = clusterDao.deleteClusterAtomic(clusterId)
            assertTrue(deleted)
            assertNull(clusterDao.getClusterById(clusterId))
            assertTrue(clusterDao.getCrossRefsForClusterOnce(clusterId).isEmpty())

            // Underlying photos MUST remain intact AND peopleScanned MUST remain true so group won't regenerate
            val afterP1 = screenshotDao.getById(p1)
            val afterP2 = screenshotDao.getById(p2)
            assertNotNull(afterP1)
            assertNotNull(afterP2)
            assertEquals(true, afterP1!!.peopleScanned)
            assertEquals(true, afterP2!!.peopleScanned)
            assertEquals(0, screenshotDao.getUnscannedPeopleCountOnce())
        } finally {
            db.close()
        }
    }

    @Test
    fun `shouldSkipForPeopleScan skips screenshots, memes, and heavy text overlays but keeps camera photos`() {
        val now = System.currentTimeMillis()
        val screenshotByCategory = ScreenshotEntity(
            contentUri = "content://media/external/images/101",
            displayName = "IMG_001.png",
            capturedAtMillis = now,
            ocrText = "",
            aiSummary = "",
            category = "Screenshots",
            tags = ""
        )
        assertTrue(PeoplePetDetector.shouldSkipForPeopleScan(screenshotByCategory))

        val screenshotByBucket = ScreenshotEntity(
            contentUri = "content://media/external/images/102",
            displayName = "IMG_002.png",
            capturedAtMillis = now,
            ocrText = "",
            aiSummary = "",
            category = "",
            tags = "",
            bucketId = "bucket_screenshots_99"
        )
        assertTrue(
            PeoplePetDetector.shouldSkipForPeopleScan(
                screenshotByBucket,
                screenshotBucketIds = setOf("bucket_screenshots_99")
            )
        )

        val screenshotByFilename = ScreenshotEntity(
            contentUri = "content://media/external/images/103",
            displayName = "Screenshot_20260401_102200.png",
            capturedAtMillis = now,
            ocrText = "",
            aiSummary = "",
            category = "Photos",
            tags = ""
        )
        assertTrue(PeoplePetDetector.shouldSkipForPeopleScan(screenshotByFilename))

        val sportsGraphic = ScreenshotEntity(
            contentUri = "content://media/external/images/104",
            displayName = "IMG_5522.jpg",
            capturedAtMillis = now,
            ocrText = "FINAL SCORE Lakers 114 Celtics 108 4th Quarter Highlights",
            aiSummary = "Basketball graphic",
            category = "Photos",
            tags = ""
        )
        assertTrue(PeoplePetDetector.shouldSkipForPeopleScan(sportsGraphic))

        val heavyMemeText = ScreenshotEntity(
            contentUri = "content://media/external/images/105",
            displayName = "IMG_5523.jpg",
            capturedAtMillis = now,
            ocrText = "WHEN YOU FINALLY FIX THAT BUG IN PRODUCTION AND THEN THREE MORE POP UP RIGHT BEFORE FRIDAY DEPLOYMENT",
            aiSummary = "Funny image",
            category = "",
            tags = ""
        )
        assertTrue(PeoplePetDetector.shouldSkipForPeopleScan(heavyMemeText))

        val cleanCameraPhoto = ScreenshotEntity(
            contentUri = "content://media/external/images/106",
            displayName = "PXL_20260401_143012.jpg",
            capturedAtMillis = now,
            ocrText = "CAFE",
            aiSummary = "Orange cat napping on a couch",
            category = "Photos",
            tags = "cat,indoor",
            visualLabels = "Cat,Couch",
            bucketId = "bucket_camera_1"
        )
        assertFalse(
            PeoplePetDetector.shouldSkipForPeopleScan(
                cleanCameraPhoto,
                screenshotBucketIds = setOf("bucket_screenshots_99")
            )
        )
    }

    @Test
    fun `face size and real pet label filters reject tiny faces and generic non-pet labels`() {
        // Tiny background face (< 0.12 fraction) rejected
        assertFalse(PeoplePetDetector.isAcceptableFaceRect(Rect(100, 100, 170, 170), 1000, 1000))
        // Too small in pixels (< 56px) rejected even on small image
        assertFalse(PeoplePetDetector.isAcceptableFaceRect(Rect(10, 10, 50, 50), 200, 200))
        // Clear portrait face (>= 0.12 fraction, >= 56px) accepted
        assertTrue(PeoplePetDetector.isAcceptableFaceRect(Rect(200, 150, 420, 400), 1000, 1000))

        // Generic labels ("Animal", "Food", "Object", "Mammal") must NEVER trigger pet detection
        assertEquals(
            0f,
            PeoplePetDetector.highestRealPetConfidence(
                listOf("Animal" to 0.99f, "Food" to 0.96f, "Object" to 0.95f, "Mammal" to 0.92f)
            ),
            1e-6f
        )
        // Low-confidence real pet (< 0.75) rejected
        assertEquals(
            0f,
            PeoplePetDetector.highestRealPetConfidence(listOf("Cat" to 0.74f, "Dog" to 0.60f)),
            1e-6f
        )
        // High-confidence real pets (>= 0.75) accepted
        assertEquals(
            0.84f,
            PeoplePetDetector.highestRealPetConfidence(listOf("Animal" to 0.98f, "Cat" to 0.84f)),
            1e-6f
        )
        assertEquals(
            0.78f,
            PeoplePetDetector.highestRealPetConfidence(listOf("Dog" to 0.78f, "Horse" to 0.76f)),
            1e-6f
        )
    }

    @Test
    fun `relaxed clustering thresholds and post-scan auto-merge consolidate similar unnamed clusters`() = runTest {
        assertEquals(0.68f, EmbeddingMath.PERSON_SIMILARITY_THRESHOLD, 1e-6f)
        assertEquals(0.62f, EmbeddingMath.PET_SIMILARITY_THRESHOLD, 1e-6f)

        // Orange cat across different lighting (~0.66 cosine similarity) now matches existing pet cluster
        val catLightA = EmbeddingMath.l2Normalize(floatArrayOf(1f, 0f, 0f, 0f))
        val catLightB = EmbeddingMath.l2Normalize(floatArrayOf(0.66f, 0.7512656f, 0f, 0f))
        val petMatch = EmbeddingMath.findBestMatchingCluster(
            embedding = catLightB,
            type = PersonClusterEntity.TYPE_PET,
            candidates = listOf(ClusterCandidate(10L, PersonClusterEntity.TYPE_PET, catLightA, 2))
        )
        assertNotNull(petMatch)
        assertEquals(10L, petMatch!!.clusterId)

        // Auto-merge consolidates similar unnamed pet clusters while preserving named & dissimilar ones
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, VaultShotDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val screenshotDao = db.screenshotDao()
            val clusterDao = db.personClusterDao()
            val now = System.currentTimeMillis()

            val p1 = screenshotDao.upsert(
                ScreenshotEntity(contentUri = "file:///cat1.jpg", displayName = "cat1.jpg", capturedAtMillis = now, ocrText = "", aiSummary = "", category = "", tags = "")
            )
            val p2 = screenshotDao.upsert(
                ScreenshotEntity(contentUri = "file:///cat2.jpg", displayName = "cat2.jpg", capturedAtMillis = now + 1000, ocrText = "", aiSummary = "", category = "", tags = "")
            )
            val p3 = screenshotDao.upsert(
                ScreenshotEntity(contentUri = "file:///cat3.jpg", displayName = "cat3.jpg", capturedAtMillis = now + 2000, ocrText = "", aiSummary = "", category = "", tags = "")
            )
            val p4 = screenshotDao.upsert(
                ScreenshotEntity(contentUri = "file:///dog1.jpg", displayName = "dog1.jpg", capturedAtMillis = now + 3000, ocrText = "", aiSummary = "", category = "", tags = "")
            )

            val unnamedCatMain = clusterDao.insertCluster(
                PersonClusterEntity(
                    name = null,
                    type = PersonClusterEntity.TYPE_PET,
                    coverMediaId = p1,
                    coverFaceBox = "0.1,0.1,0.8,0.8",
                    centroidEmbedding = EmbeddingMath.floatArrayToBytes(catLightA),
                    photoCount = 2,
                    isHidden = false
                )
            )
            val unnamedCatDup = clusterDao.insertCluster(
                PersonClusterEntity(
                    name = null,
                    type = PersonClusterEntity.TYPE_PET,
                    coverMediaId = p3,
                    coverFaceBox = "0.1,0.1,0.8,0.8",
                    centroidEmbedding = EmbeddingMath.floatArrayToBytes(catLightB),
                    photoCount = 1,
                    isHidden = false
                )
            )
            val namedCat = clusterDao.insertCluster(
                PersonClusterEntity(
                    name = "Milo",
                    type = PersonClusterEntity.TYPE_PET,
                    coverMediaId = p1,
                    coverFaceBox = "0.1,0.1,0.8,0.8",
                    centroidEmbedding = EmbeddingMath.floatArrayToBytes(catLightA),
                    photoCount = 1,
                    isHidden = false
                )
            )
            val distinctDog = clusterDao.insertCluster(
                PersonClusterEntity(
                    name = null,
                    type = PersonClusterEntity.TYPE_PET,
                    coverMediaId = p4,
                    coverFaceBox = "0.1,0.1,0.8,0.8",
                    centroidEmbedding = EmbeddingMath.floatArrayToBytes(EmbeddingMath.l2Normalize(floatArrayOf(0f, 0f, 1f, 0f))),
                    photoCount = 1,
                    isHidden = false
                )
            )

            clusterDao.insertCrossRef(MediaPersonCrossRef(p1, unnamedCatMain, "0.1,0.1,0.8,0.8"))
            clusterDao.insertCrossRef(MediaPersonCrossRef(p2, unnamedCatMain, "0.1,0.1,0.8,0.8"))
            clusterDao.insertCrossRef(MediaPersonCrossRef(p3, unnamedCatDup, "0.1,0.1,0.8,0.8"))
            clusterDao.insertCrossRef(MediaPersonCrossRef(p1, namedCat, "0.1,0.1,0.8,0.8"))
            clusterDao.insertCrossRef(MediaPersonCrossRef(p4, distinctDog, "0.1,0.1,0.8,0.8"))

            val mergedCount = PeopleScanEngine.autoMergeUnnamedSimilarClusters(clusterDao)
            assertEquals(1, mergedCount)
            assertNull("Duplicate unnamed pet cluster should be merged away", clusterDao.getClusterById(unnamedCatDup))
            assertEquals(3, clusterDao.getClusterById(unnamedCatMain)?.photoCount)
            assertNotNull("Named cluster must never be auto-merged", clusterDao.getClusterById(namedCat))
            assertNotNull("Dissimilar cluster must stay separate", clusterDao.getClusterById(distinctDog))
        } finally {
            db.close()
        }
    }

    @Test
    fun `isSubstantialGroup hides 1-photo unnamed clutter and Reset keeps named groups intact`() = runTest {
        val emb = ByteArray(16)
        val unnamedSingle = PersonClusterWithCover(
            cluster = PersonClusterEntity(id = 1L, name = null, type = PersonClusterEntity.TYPE_PERSON, coverMediaId = 1L, coverFaceBox = "", centroidEmbedding = emb, photoCount = 1, isHidden = false),
            coverUri = "file:///a.jpg",
            coverThumbnailUri = null
        )
        val namedSingle = PersonClusterWithCover(
            cluster = PersonClusterEntity(id = 2L, name = "Mom", type = PersonClusterEntity.TYPE_PERSON, coverMediaId = 2L, coverFaceBox = "", centroidEmbedding = emb, photoCount = 1, isHidden = false),
            coverUri = "file:///b.jpg",
            coverThumbnailUri = null
        )
        val unnamedMulti = PersonClusterWithCover(
            cluster = PersonClusterEntity(id = 3L, name = null, type = PersonClusterEntity.TYPE_PET, coverMediaId = 3L, coverFaceBox = "", centroidEmbedding = emb, photoCount = 2, isHidden = false),
            coverUri = "file:///c.jpg",
            coverThumbnailUri = null
        )

        assertFalse(unnamedSingle.isSubstantialGroup)
        assertTrue(namedSingle.isSubstantialGroup)
        assertTrue(unnamedMulti.isSubstantialGroup)

        // Reset & Re-scan DAO step deletes unnamed clusters & resets peopleScanned, preserving named groups
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, VaultShotDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val screenshotDao = db.screenshotDao()
            val clusterDao = db.personClusterDao()
            val now = System.currentTimeMillis()
            val p1 = screenshotDao.upsert(
                ScreenshotEntity(contentUri = "file:///r1.jpg", displayName = "r1.jpg", capturedAtMillis = now, ocrText = "", aiSummary = "", category = "", tags = "", peopleScanned = true)
            )
            val p2 = screenshotDao.upsert(
                ScreenshotEntity(contentUri = "file:///r2.jpg", displayName = "r2.jpg", capturedAtMillis = now + 1000, ocrText = "", aiSummary = "", category = "", tags = "", peopleScanned = true)
            )

            val namedId = clusterDao.insertCluster(
                PersonClusterEntity(name = "Alex", type = PersonClusterEntity.TYPE_PERSON, coverMediaId = p1, coverFaceBox = "", centroidEmbedding = emb, photoCount = 1, isHidden = false)
            )
            val unnamedId = clusterDao.insertCluster(
                PersonClusterEntity(name = null, type = PersonClusterEntity.TYPE_PERSON, coverMediaId = p2, coverFaceBox = "", centroidEmbedding = emb, photoCount = 1, isHidden = false)
            )
            val blankNameId = clusterDao.insertCluster(
                PersonClusterEntity(name = "   ", type = PersonClusterEntity.TYPE_PET, coverMediaId = p2, coverFaceBox = "", centroidEmbedding = emb, photoCount = 1, isHidden = false)
            )
            clusterDao.insertCrossRef(MediaPersonCrossRef(p1, namedId, ""))
            clusterDao.insertCrossRef(MediaPersonCrossRef(p2, unnamedId, ""))
            clusterDao.insertCrossRef(MediaPersonCrossRef(p2, blankNameId, ""))

            val deleted = clusterDao.deleteAllUnnamedClusters()
            screenshotDao.resetAllPeopleScanned()

            assertEquals(2, deleted)
            assertNotNull(clusterDao.getClusterById(namedId))
            assertNull(clusterDao.getClusterById(unnamedId))
            assertNull(clusterDao.getClusterById(blankNameId))
            assertEquals(listOf(p1), clusterDao.observeMediaForCluster(namedId).first().map { it.id })
            assertEquals(2, screenshotDao.getUnscannedPeopleCountOnce())
        } finally {
            db.close()
        }
    }
}
