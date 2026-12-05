package com.vaultshot.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.local.VaultShotDatabase
import com.vaultshot.app.data.local.VideoMomentEntity
import com.vaultshot.app.domain.search.SemanticSearchRanker
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("VaultShot", appName)
  }

  @Test
  fun `room fts indexes hidden searchKeywords and prioritizes exact ocr phrase`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = Room.inMemoryDatabaseBuilder(context, VaultShotDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    try {
      val dao = db.screenshotDao()
      val now = System.currentTimeMillis()
      val keywordOnlyId = dao.upsert(
        ScreenshotEntity(
          contentUri = "file:///fts_keywords.png",
          displayName = "IMG_1.png",
          capturedAtMillis = now + 1000,
          ocrText = "",
          aiSummary = "Night city street scene.",
          category = "Travel",
          tags = "city, street",
          searchKeywords = "neon lighting, dark mode, outdoor, night, cyberpunk, rain, wet pavement, photo"
        )
      )
      val exactOcrId = dao.upsert(
        ScreenshotEntity(
          contentUri = "file:///fts_ocr.png",
          displayName = "IMG_2.png",
          capturedAtMillis = now,
          ocrText = "Theme Settings: Dark Mode Enabled",
          aiSummary = "Settings page.",
          category = "Screenshots",
          tags = "settings",
          searchKeywords = "ui, mobile, screenshot"
        )
      )

      val ftsQuery = SemanticSearchRanker.buildFtsQuery("dark mode")
      val ftsResults = dao.searchFtsOnce(ftsQuery, "dark mode")
      assertEquals(listOf(exactOcrId, keywordOnlyId), ftsResults.map { it.id })

      val neonQuery = SemanticSearchRanker.buildFtsQuery("neon lighting")
      val neonResults = dao.searchFtsOnce(neonQuery, "neon lighting")
      assertEquals(listOf(keywordOnlyId), neonResults.map { it.id })

      // Verify explicit FTS rebuild executes cleanly and keeps search_keywords searchable
      val updatedEntity = dao.getById(keywordOnlyId)!!.copy(
        searchKeywords = "flexing, biceps, muscles, gym, mirror selfie, workout, physique"
      )
      dao.update(updatedEntity)
      dao.rebuildFts()

      val gymResults = dao.searchFtsOnce(SemanticSearchRanker.buildFtsQuery("biceps"), "biceps")
      assertEquals(listOf(keywordOnlyId), gymResults.map { it.id })
    } finally {
      db.close()
    }
  }

  @Test
  fun `videoMomentDao filters locked or archived videos and cascades on parent delete`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = Room.inMemoryDatabaseBuilder(context, VaultShotDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    try {
      val screenshotDao = db.screenshotDao()
      val momentDao = db.videoMomentDao()
      val now = System.currentTimeMillis()

      val activeVideoId = screenshotDao.upsert(
        ScreenshotEntity(
          contentUri = "file:///active_vid.mp4",
          displayName = "active_vid.mp4",
          capturedAtMillis = now,
          ocrText = "",
          aiSummary = "Active video",
          category = "Videos",
          tags = "video",
          mediaType = ScreenshotEntity.MEDIA_TYPE_VIDEO,
          durationMillis = 60_000L,
          isLocked = false,
          isArchived = false
        )
      )
      val lockedVideoId = screenshotDao.upsert(
        ScreenshotEntity(
          contentUri = "file:///locked_vid.mp4",
          displayName = "locked_vid.mp4",
          capturedAtMillis = now + 1000L,
          ocrText = "",
          aiSummary = "Locked video",
          category = "Videos",
          tags = "video",
          mediaType = ScreenshotEntity.MEDIA_TYPE_VIDEO,
          durationMillis = 30_000L,
          isLocked = true,
          isArchived = false
        )
      )

      momentDao.replaceMomentsForMedia(
        mediaId = activeVideoId,
        moments = listOf(
          VideoMomentEntity(
            mediaId = activeVideoId,
            timestampMs = 15_000L,
            summary = "Whiteboard sketch of system architecture.",
            ocrText = "API Gateway",
            keywords = "whiteboard, architecture, diagram"
          ),
          VideoMomentEntity(
            mediaId = activeVideoId,
            timestampMs = 42_000L,
            summary = "Coffee mug next to laptop.",
            ocrText = "",
            keywords = "coffee, laptop, desk"
          )
        )
      )
      momentDao.replaceMomentsForMedia(
        mediaId = lockedVideoId,
        moments = listOf(
          VideoMomentEntity(
            mediaId = lockedVideoId,
            timestampMs = 5_000L,
            summary = "Private tax statement.",
            ocrText = "CONFIDENTIAL",
            keywords = "tax, private"
          )
        )
      )

      // Active query exposes ONLY non-locked, non-archived moments sorted by timestamp
      val activeObserved = momentDao.observeAllActiveMoments().first()
      assertEquals(listOf(15_000L, 42_000L), activeObserved.map { it.timestampMs })
      assertEquals(2, momentDao.getAllActiveMomentsOnce().size)

      // Deleting parent ScreenshotEntity cascades and removes child VideoMomentEntity rows
      screenshotDao.deleteById(activeVideoId)
      assertTrue(momentDao.getMomentsForMediaOnce(activeVideoId).isEmpty())
      assertTrue(momentDao.getAllActiveMomentsOnce().isEmpty())
      // Locked video moment remains intact in DB
      assertEquals(1, momentDao.getMomentsForMediaOnce(lockedVideoId).size)
    } finally {
      db.close()
    }
  }

  @Test
  fun `migration 14 to 15 creates video_moments table with cascade FK and preserves existing rows`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val dbName = "vaultshot_migration_14_15_test.db"
    val dbFile = context.getDatabasePath(dbName)
    dbFile.parentFile?.mkdirs()
    if (dbFile.exists()) dbFile.delete()
    File("${dbFile.path}-wal").delete()
    File("${dbFile.path}-shm").delete()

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
            `search_keywords` TEXT NOT NULL,
            `people_scanned` INTEGER NOT NULL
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
        CREATE TABLE `person_clusters` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `name` TEXT,
            `type` TEXT NOT NULL,
            `cover_media_id` INTEGER NOT NULL,
            `cover_face_box` TEXT NOT NULL,
            `centroid_embedding` BLOB NOT NULL,
            `photo_count` INTEGER NOT NULL,
            `is_hidden` INTEGER NOT NULL
        )
        """.trimIndent()
      )
      rawDb.execSQL("CREATE INDEX `index_person_clusters_type_is_hidden` ON `person_clusters` (`type`, `is_hidden`)")
      rawDb.execSQL(
        """
        CREATE TABLE `media_person_cross_ref` (
            `media_id` INTEGER NOT NULL,
            `cluster_id` INTEGER NOT NULL,
            `face_box` TEXT NOT NULL,
            PRIMARY KEY(`media_id`, `cluster_id`),
            FOREIGN KEY(`media_id`) REFERENCES `screenshots`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
            FOREIGN KEY(`cluster_id`) REFERENCES `person_clusters`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        )
        """.trimIndent()
      )
      rawDb.execSQL("CREATE INDEX `index_media_person_cross_ref_media_id` ON `media_person_cross_ref` (`media_id`)")
      rawDb.execSQL("CREATE INDEX `index_media_person_cross_ref_cluster_id` ON `media_person_cross_ref` (`cluster_id`)")
      rawDb.execSQL(
        """
        CREATE TABLE `excluded_cluster_media` (
            `media_id` INTEGER NOT NULL,
            `cluster_id` INTEGER NOT NULL,
            `excluded_at_millis` INTEGER NOT NULL,
            PRIMARY KEY(`media_id`, `cluster_id`),
            FOREIGN KEY(`media_id`) REFERENCES `screenshots`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
            FOREIGN KEY(`cluster_id`) REFERENCES `person_clusters`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        )
        """.trimIndent()
      )
      rawDb.execSQL("CREATE INDEX `index_excluded_cluster_media_media_id` ON `excluded_cluster_media` (`media_id`)")
      rawDb.execSQL("CREATE INDEX `index_excluded_cluster_media_cluster_id` ON `excluded_cluster_media` (`cluster_id`)")

      rawDb.execSQL(
        """
        INSERT INTO screenshots (
            id, content_uri, display_name, captured_at_millis, indexed_at_millis,
            ocr_text, ai_summary, category, tags, reminder_enabled, reminder_lead_hours,
            is_archived, analyzed_by_llm, width, height, media_type, duration_millis, is_sensitive,
            is_locked, lifespan_type, file_size_bytes, checked_line_indices,
            visual_labels, ai_indexed, search_keywords, people_scanned
        ) VALUES (
            77, 'content://media/external/video/77', 'demo_clip.mp4', 1700000000000, 1700000001000,
            '', 'Demo video', 'Videos', 'video', 0, 24,
            0, 0, 1920, 1080, 'VIDEO', 45000, 0,
            0, 'PERMANENT', 409600, '', 'video', 0, 'demo clip', 0
        )
        """.trimIndent()
      )
      rawDb.version = 14
    } finally {
      rawDb.close()
    }

    val migratedDb = Room.databaseBuilder(context, VaultShotDatabase::class.java, dbName)
      .addMigrations(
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
      val momentDao = migratedDb.videoMomentDao()

      val preserved = screenshotDao.getById(77L)
      assertNotNull(preserved)
      assertEquals("demo_clip.mp4", preserved!!.displayName)
      assertEquals(false, preserved.cleanupDismissed)

      momentDao.replaceMomentsForMedia(
        77L,
        listOf(
          VideoMomentEntity(
            mediaId = 77L,
            timestampMs = 22_000L,
            summary = "Dashboard overview screen.",
            ocrText = "Total Users 1,240",
            keywords = "dashboard, metrics, chart"
          )
        )
      )
      assertEquals(1, momentDao.getMomentsForMediaOnce(77L).size)

      screenshotDao.deleteById(77L)
      assertTrue(momentDao.getMomentsForMediaOnce(77L).isEmpty())
    } finally {
      migratedDb.close()
      dbFile.delete()
    }
  }

  @Test
  fun `migration 17 to 18 adds cleanup_dismissed default 0 and preserves existing rows`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val dbName = "vaultshot_migration_17_18_test.db"
    val dbFile = context.getDatabasePath(dbName)
    dbFile.parentFile?.mkdirs()
    if (dbFile.exists()) dbFile.delete()
    File("${dbFile.path}-wal").delete()
    File("${dbFile.path}-shm").delete()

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
            `search_keywords` TEXT NOT NULL,
            `people_scanned` INTEGER NOT NULL,
            `is_favorite` INTEGER NOT NULL,
            `is_trashed` INTEGER NOT NULL,
            `trashed_at` INTEGER,
            `backed_up_at` INTEGER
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
        CREATE TABLE `person_clusters` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `name` TEXT,
            `type` TEXT NOT NULL,
            `cover_media_id` INTEGER NOT NULL,
            `cover_face_box` TEXT NOT NULL,
            `centroid_embedding` BLOB NOT NULL,
            `photo_count` INTEGER NOT NULL,
            `is_hidden` INTEGER NOT NULL
        )
        """.trimIndent()
      )
      rawDb.execSQL("CREATE INDEX `index_person_clusters_type_is_hidden` ON `person_clusters` (`type`, `is_hidden`)")
      rawDb.execSQL(
        """
        CREATE TABLE `media_person_cross_ref` (
            `media_id` INTEGER NOT NULL,
            `cluster_id` INTEGER NOT NULL,
            `face_box` TEXT NOT NULL,
            PRIMARY KEY(`media_id`, `cluster_id`),
            FOREIGN KEY(`media_id`) REFERENCES `screenshots`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
            FOREIGN KEY(`cluster_id`) REFERENCES `person_clusters`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        )
        """.trimIndent()
      )
      rawDb.execSQL("CREATE INDEX `index_media_person_cross_ref_media_id` ON `media_person_cross_ref` (`media_id`)")
      rawDb.execSQL("CREATE INDEX `index_media_person_cross_ref_cluster_id` ON `media_person_cross_ref` (`cluster_id`)")
      rawDb.execSQL(
        """
        CREATE TABLE `excluded_cluster_media` (
            `media_id` INTEGER NOT NULL,
            `cluster_id` INTEGER NOT NULL,
            `excluded_at_millis` INTEGER NOT NULL,
            PRIMARY KEY(`media_id`, `cluster_id`),
            FOREIGN KEY(`media_id`) REFERENCES `screenshots`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
            FOREIGN KEY(`cluster_id`) REFERENCES `person_clusters`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        )
        """.trimIndent()
      )
      rawDb.execSQL("CREATE INDEX `index_excluded_cluster_media_media_id` ON `excluded_cluster_media` (`media_id`)")
      rawDb.execSQL("CREATE INDEX `index_excluded_cluster_media_cluster_id` ON `excluded_cluster_media` (`cluster_id`)")
      rawDb.execSQL(
        """
        CREATE TABLE `video_moments` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `media_id` INTEGER NOT NULL,
            `timestamp_ms` INTEGER NOT NULL,
            `summary` TEXT NOT NULL,
            `ocr_text` TEXT NOT NULL,
            `keywords` TEXT NOT NULL,
            FOREIGN KEY(`media_id`) REFERENCES `screenshots`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        )
        """.trimIndent()
      )
      rawDb.execSQL("CREATE INDEX `index_video_moments_media_id` ON `video_moments` (`media_id`)")

      rawDb.execSQL(
        """
        INSERT INTO screenshots (
            id, content_uri, display_name, captured_at_millis, indexed_at_millis,
            ocr_text, ai_summary, category, tags, reminder_enabled, reminder_lead_hours,
            is_archived, analyzed_by_llm, width, height, media_type, duration_millis, is_sensitive,
            is_locked, lifespan_type, file_size_bytes, checked_line_indices,
            visual_labels, ai_indexed, search_keywords, people_scanned,
            is_favorite, is_trashed, trashed_at, backed_up_at
        ) VALUES (
            91, 'content://media/external/images/media/91', 'Screenshot_OTP.png', 1700000000000, 1700000001000,
            'Your verification code is 123456', 'OTP screenshot', 'Screenshots', 'otp', 0, 24,
            0, 1, 1080, 2400, 'IMAGE', NULL, 0,
            0, 'EPHEMERAL', 245760, '', 'screenshot', 1, 'otp code', 1,
            0, 0, NULL, NULL
        )
        """.trimIndent()
      )
      rawDb.version = 17
    } finally {
      rawDb.close()
    }

    val migratedDb = Room.databaseBuilder(context, VaultShotDatabase::class.java, dbName)
      .addMigrations(
        VaultShotDatabase.MIGRATION_17_18,
        VaultShotDatabase.MIGRATION_18_19,
        VaultShotDatabase.MIGRATION_19_20
      )
      .allowMainThreadQueries()
      .build()
    try {
      val screenshotDao = migratedDb.screenshotDao()
      val collectionDao = migratedDb.customCollectionDao()
      val preserved = screenshotDao.getById(91L)
      assertNotNull(preserved)
      assertEquals("Screenshot_OTP.png", preserved!!.displayName)
      assertEquals(false, preserved.cleanupDismissed)
      assertEquals(false, preserved.lockboxPromptDismissed)

      screenshotDao.updateCleanupDismissed(91L, true)
      assertEquals(true, screenshotDao.getById(91L)?.cleanupDismissed)

      screenshotDao.updateLockboxPromptDismissed(91L, true)
      assertEquals(true, screenshotDao.getById(91L)?.lockboxPromptDismissed)

      val colId = collectionDao.insertCollection(
        com.vaultshot.app.data.local.CustomCollectionEntity(
          name = "hevy",
          iconKey = "WORK",
          colorHex = 0xFF38BDF8L,
          autoSortKeywords = "otp"
        )
      )
      collectionDao.insertExclusions(
        listOf(
          com.vaultshot.app.data.local.ExcludedCollectionMediaEntity(
            collectionId = colId,
            screenshotId = 91L
          )
        )
      )
      assertEquals(listOf(91L), collectionDao.getExcludedScreenshotIdsForCollectionOnce(colId))
      assertEquals(listOf(colId), collectionDao.getExcludedCollectionIdsForMediaOnce(91L))
      collectionDao.deleteExclusions(colId, listOf(91L))
      assertTrue(collectionDao.getExcludedScreenshotIdsForCollectionOnce(colId).isEmpty())
    } finally {
      migratedDb.close()
      dbFile.delete()
    }
  }

  @Test
  fun `folder selection enforces Show in Gallery and AI Analyze dependency rules`() {
    val allFolders = listOf(
      com.vaultshot.app.domain.media.DeviceMediaFolder(
        bucketId = "bucket_camera",
        displayName = "Camera",
        itemCount = 10,
        imageCount = 10,
        videoCount = 0,
        coverUri = null,
        isScreenshotsFolder = false
      ),
      com.vaultshot.app.domain.media.DeviceMediaFolder(
        bucketId = "bucket_screenshots",
        displayName = "Screenshots",
        itemCount = 5,
        imageCount = 5,
        videoCount = 0,
        coverUri = null,
        isScreenshotsFolder = true
      ),
      com.vaultshot.app.domain.media.DeviceMediaFolder(
        bucketId = "bucket_whatsapp",
        displayName = "WhatsApp Images",
        itemCount = 8,
        imageCount = 8,
        videoCount = 0,
        coverUri = null,
        isScreenshotsFolder = false
      )
    )
    val defaultSettings = com.vaultshot.app.data.preferences.VaultSettingsState(
      indexAllPhotos = true,
      useMonitoredFolders = false,
      monitoredBucketIds = emptySet(),
      useAiAnalyzedFolders = false,
      aiAnalyzedBucketIds = emptySet()
    )

    // 1. Turning Show in Gallery OFF for bucket_whatsapp must also turn AI Analyze OFF for bucket_whatsapp
    val afterGalleryOff = defaultSettings.computeUpdatedFolderSelection(
      folders = allFolders,
      targetBucketId = "bucket_whatsapp",
      showInGallery = false
    )
    assertTrue("bucket_whatsapp" !in afterGalleryOff.galleryBucketIds)
    assertTrue("bucket_whatsapp" !in afterGalleryOff.aiAnalyzedBucketIds)
    assertTrue("bucket_camera" in afterGalleryOff.galleryBucketIds)
    assertTrue("bucket_camera" in afterGalleryOff.aiAnalyzedBucketIds)

    val settingsAfterGalleryOff = defaultSettings.copy(
      useMonitoredFolders = true,
      monitoredBucketIds = afterGalleryOff.galleryBucketIds,
      monitoredFolderNames = afterGalleryOff.galleryFolderNames,
      useAiAnalyzedFolders = true,
      aiAnalyzedBucketIds = afterGalleryOff.aiAnalyzedBucketIds
    )

    // 2. Turning AI Analyze ON for bucket_whatsapp must automatically turn Show in Gallery ON
    val afterAiOn = settingsAfterGalleryOff.computeUpdatedFolderSelection(
      folders = allFolders,
      targetBucketId = "bucket_whatsapp",
      aiAnalyze = true
    )
    assertTrue("bucket_whatsapp" in afterAiOn.galleryBucketIds)
    assertTrue("bucket_whatsapp" in afterAiOn.aiAnalyzedBucketIds)
  }

  @Test
  fun `People and Pets isSubstantialGroup filters out unnamed single-image clusters`() {
    val unnamedSingle = com.vaultshot.app.data.local.PersonClusterWithCover(
      cluster = com.vaultshot.app.data.local.PersonClusterEntity(
        id = 1L,
        name = null,
        type = com.vaultshot.app.data.local.PersonClusterEntity.TYPE_PERSON,
        coverMediaId = 10L,
        coverFaceBox = "0.1,0.1,0.5,0.5",
        centroidEmbedding = ByteArray(16),
        photoCount = 1
      ),
      coverUri = "content://media/1",
      coverThumbnailUri = null
    )
    val unnamedMulti = unnamedSingle.copy(
      cluster = unnamedSingle.cluster.copy(id = 2L, photoCount = 2)
    )
    val namedSingle = unnamedSingle.copy(
      cluster = unnamedSingle.cluster.copy(id = 3L, name = "Maya", photoCount = 1)
    )

    val filtered = listOf(unnamedSingle, unnamedMulti, namedSingle).filter { it.isSubstantialGroup }
    assertEquals(listOf(2L, 3L), filtered.map { it.cluster.id })
  }

  @Test
  fun `DuplicateGroupFinder groups strictly by identical fileSize and SHA256 and auto-keeps oldest original`() {
    val identicalPerceptualHash = 0x55AA55AA55AA55AAL
    val newestCopy = ScreenshotEntity(
      id = 30L,
      contentUri = "file:///copy_newest.png",
      displayName = "copy_newest.png",
      capturedAtMillis = 1_700_000_030_000L,
      ocrText = "",
      aiSummary = "",
      category = "Screenshots",
      tags = "",
      fileSizeBytes = 512_000L,
      perceptualHash = identicalPerceptualHash
    )
    val oldestOriginal = newestCopy.copy(
      id = 10L,
      contentUri = "file:///original_oldest.png",
      displayName = "original_oldest.png",
      capturedAtMillis = 1_700_000_010_000L
    )
    val nearPerceptualMatchDifferentSha = newestCopy.copy(
      id = 40L,
      contentUri = "file:///near_match.png",
      displayName = "near_match.png",
      capturedAtMillis = 1_700_000_040_000L,
      perceptualHash = identicalPerceptualHash // identical dHash, but different SHA-256
    )

    val groups = com.vaultshot.app.domain.cleanup.DuplicateGroupFinder.findGroups(
      items = listOf(newestCopy, oldestOriginal, nearPerceptualMatchDifferentSha),
      exactContentHashes = mapOf(
        10L to "sha256_exact_bytes_abc",
        30L to "sha256_exact_bytes_abc",
        40L to "sha256_different_bytes_xyz"
      )
    )

    assertEquals(1, groups.size)
    val group = groups.first()
    assertEquals(10L, group.bestItemId)
    assertEquals(listOf(10L, 30L), group.items.map { it.id })
    assertEquals(listOf(30L), group.duplicateItems.map { it.id })
    assertTrue(group.isExactMatch)
  }
}
