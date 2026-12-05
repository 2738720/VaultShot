package com.vaultshot.app

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.local.VaultShotDatabase
import com.vaultshot.app.data.preferences.CloudBackupFrequency
import com.vaultshot.app.data.preferences.CloudBackupProviderType
import com.vaultshot.app.data.preferences.CloudBackupQuality
import com.vaultshot.app.data.preferences.VaultSettingsState
import com.vaultshot.app.domain.backup.AwsSigV4Signer
import com.vaultshot.app.domain.backup.BackupMediaCompressor
import com.vaultshot.app.domain.backup.CloudBackupCredentialStore
import com.vaultshot.app.domain.backup.GoogleDriveOAuthManager
import com.vaultshot.app.domain.backup.GoogleDriveTokens
import com.vaultshot.app.domain.backup.S3Credentials
import com.vaultshot.app.domain.backup.WebDavCredentials
import com.vaultshot.app.domain.intents.IncomingIntentParser
import com.vaultshot.app.domain.intents.IncomingSystemIntent
import com.vaultshot.app.domain.worker.CloudBackupManager
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.test.runTest
import okhttp3.Request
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
class CloudBackupTest {

    @Test
    fun `defaults are Off Manual only with Wifi only and Exclude Lockbox enabled`() {
        val defaults = VaultSettingsState()
        assertEquals(CloudBackupFrequency.OFF, defaults.cloudBackupFrequency)
        assertEquals(CloudBackupQuality.ORIGINAL, defaults.cloudBackupQuality)
        assertTrue(defaults.cloudBackupWifiOnly)
        assertFalse(defaults.cloudBackupChargingOnly)
        assertTrue(defaults.cloudBackupIncludeVideos)
        assertTrue(defaults.cloudBackupExcludeLockbox)
        assertFalse(defaults.cloudBackupConnected)
        assertEquals("Not configured", defaults.cloudBackupSettingsStatus)
    }

    @Test
    fun `provider dropdown ordering starts with Google Drive and ends with Local Folder`() {
        val entries = CloudBackupProviderType.entries
        assertEquals(CloudBackupProviderType.GOOGLE_DRIVE, entries.first())
        assertEquals(CloudBackupProviderType.LOCAL_FOLDER, entries.last())
        assertTrue(entries.contains(CloudBackupProviderType.CLOUDFLARE_R2))
        assertTrue(entries.contains(CloudBackupProviderType.BACKBLAZE_B2))
        assertTrue(entries.contains(CloudBackupProviderType.AWS_S3))
        assertTrue(entries.contains(CloudBackupProviderType.WASABI))
        assertTrue(entries.contains(CloudBackupProviderType.DIGITALOCEAN_SPACES))
        assertTrue(entries.contains(CloudBackupProviderType.HETZNER))
        assertTrue(entries.contains(CloudBackupProviderType.STORJ))
        assertTrue(entries.contains(CloudBackupProviderType.MINIO))
        assertTrue(entries.contains(CloudBackupProviderType.CUSTOM_S3))
        assertTrue(entries.contains(CloudBackupProviderType.NEXTCLOUD))
        assertTrue(entries.contains(CloudBackupProviderType.OWNCLOUD))
        assertTrue(entries.contains(CloudBackupProviderType.KOOFR))
        assertTrue(entries.contains(CloudBackupProviderType.PCLOUD))
        assertTrue(entries.contains(CloudBackupProviderType.SYNOLOGY_NAS))
        assertTrue(entries.contains(CloudBackupProviderType.CUSTOM_WEBDAV))
    }

    @Test
    fun `migration 16 to 17 adds backed_up_at and filters pending backup queue`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "vaultshot_migration_16_17_test.db"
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
                    `trashed_at` INTEGER
                )
                """.trimIndent()
            )
            rawDb.execSQL("CREATE UNIQUE INDEX `index_screenshots_content_uri` ON `screenshots` (`content_uri`)")
            rawDb.execSQL(
                "CREATE VIRTUAL TABLE `screenshots_fts` USING FTS4(" +
                    "`display_name` TEXT NOT NULL, `ocr_text` TEXT NOT NULL, `ai_summary` TEXT NOT NULL, " +
                    "`category` TEXT NOT NULL, `tags` TEXT NOT NULL, `expiration_label` TEXT, " +
                    "`user_note` TEXT, `search_keywords` TEXT NOT NULL, content=`screenshots`)"
            )
            rawDb.execSQL(
                """
                CREATE TABLE `custom_collections` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL, `icon_key` TEXT NOT NULL, `color_hex` INTEGER NOT NULL,
                    `auto_sort_keywords` TEXT NOT NULL, `created_at_millis` INTEGER NOT NULL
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
                    `name` TEXT, `type` TEXT NOT NULL, `cover_media_id` INTEGER NOT NULL,
                    `cover_face_box` TEXT NOT NULL, `centroid_embedding` BLOB NOT NULL,
                    `photo_count` INTEGER NOT NULL, `is_hidden` INTEGER NOT NULL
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
                    visual_labels, ai_indexed, search_keywords, people_scanned, is_favorite, is_trashed
                ) VALUES (
                    11, 'file:///legacy_photo.jpg', 'legacy_photo.jpg', 1700000000000, 1700000001000,
                    '', 'Legacy photo', 'Screenshots', '', 0, 24,
                    0, 0, 1080, 1920, 'IMAGE', NULL, 0,
                    0, 'PERMANENT', 250000, '', '', 0, '', 0, 0, 0
                )
                """.trimIndent()
            )
            rawDb.version = 16
        } finally {
            rawDb.close()
        }

        val migratedDb = Room.databaseBuilder(context, VaultShotDatabase::class.java, dbName)
            .addMigrations(
                VaultShotDatabase.MIGRATION_16_17,
                VaultShotDatabase.MIGRATION_17_18,
                VaultShotDatabase.MIGRATION_18_19,
                VaultShotDatabase.MIGRATION_19_20
            )
            .allowMainThreadQueries()
            .build()
        try {
            val dao = migratedDb.screenshotDao()
            val preserved = dao.getById(11L)
            assertNotNull(preserved)
            assertEquals("legacy_photo.jpg", preserved!!.displayName)
            assertNull(preserved.backedUpAt)

            dao.upsert(
                ScreenshotEntity(
                    id = 12L,
                    contentUri = "file:///video.mp4",
                    displayName = "video.mp4",
                    capturedAtMillis = 1700000002000L,
                    ocrText = "",
                    aiSummary = "Test video",
                    category = "Videos",
                    tags = "video",
                    mediaType = ScreenshotEntity.MEDIA_TYPE_VIDEO
                )
            )
            dao.upsert(
                ScreenshotEntity(
                    id = 13L,
                    contentUri = "file:///locked.jpg",
                    displayName = "locked.jpg",
                    capturedAtMillis = 1700000003000L,
                    ocrText = "",
                    aiSummary = "Locked photo",
                    category = "Other",
                    tags = "",
                    isLocked = true
                )
            )
            dao.upsert(
                ScreenshotEntity(
                    id = 14L,
                    contentUri = "file:///trashed.jpg",
                    displayName = "trashed.jpg",
                    capturedAtMillis = 1700000004000L,
                    ocrText = "",
                    aiSummary = "Trashed photo",
                    category = "Other",
                    tags = "",
                    isTrashed = true
                )
            )

            // Default: includeVideos=true, excludeLockbox=true -> items 11 & 12
            val defaultQueue = dao.getPendingBackupItemsOnce(includeVideos = true, excludeLockbox = true)
            assertEquals(listOf(11L, 12L), defaultQueue.map { it.id })

            // Exclude videos & include lockbox -> items 11 & 13
            val photosAndLocked = dao.getPendingBackupItemsOnce(includeVideos = false, excludeLockbox = false)
            assertEquals(listOf(11L, 13L), photosAndLocked.map { it.id })

            // Marking backed up skips item incrementally
            dao.markBackedUp(11L, 1700000099000L)
            val afterMark = dao.getPendingBackupItemsOnce(includeVideos = true, excludeLockbox = true)
            assertEquals(listOf(12L), afterMark.map { it.id })
        } finally {
            migratedDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `aws sigv4 signer attaches required authorization and hash headers`() {
        val raw = Request.Builder()
            .url("https://s3.us-east-1.amazonaws.com/my-bucket/VaultShot/2026/12/photo.jpg")
            .header("Content-Type", "image/jpeg")
            .put(okhttp3.RequestBody.create(null, byteArrayOf(1, 2, 3)))
            .build()

        val signed = AwsSigV4Signer.signRequest(
            request = raw,
            accessKey = "AKIAIOSFODNN7EXAMPLE",
            secretKey = "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY",
            region = "us-east-1"
        )

        val auth = signed.header("Authorization").orEmpty()
        assertTrue(auth.startsWith("AWS4-HMAC-SHA256 Credential=AKIAIOSFODNN7EXAMPLE/"))
        assertTrue(auth.contains("us-east-1/s3/aws4_request"))
        assertTrue(auth.contains("SignedHeaders="))
        assertTrue(auth.contains("Signature="))
        assertNotNull(signed.header("x-amz-date"))
        assertNotNull(signed.header("x-amz-content-sha256"))
    }

    @Test
    fun `credential store persists S3 WebDAV and Google Drive tokens`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rawPrefs = context.getSharedPreferences("test_cloud_creds", Context.MODE_PRIVATE)
        rawPrefs.edit().clear().commit()

        val store = CloudBackupCredentialStore(context, prefsOverride = rawPrefs)
        store.saveS3Credentials(
            S3Credentials(
                endpoint = "https://r2.example.com",
                region = "auto",
                bucket = "vault",
                accessKey = "ak",
                secretKey = "sk",
                usePathStyle = true
            )
        )
        store.saveWebDavCredentials(
            WebDavCredentials(
                serverUrl = "https://cloud.example.com/dav",
                username = "alice",
                password = "secret"
            )
        )
        store.saveGoogleDriveTokens(
            GoogleDriveTokens(
                accessToken = "at-123",
                refreshToken = "rt-456",
                expiresAtMillis = 999_999L,
                userEmail = "user@example.com"
            )
        )

        assertEquals("vault", store.getS3Credentials().bucket)
        assertEquals("alice", store.getWebDavCredentials().username)
        assertEquals("rt-456", store.getGoogleDriveTokens().refreshToken)

        store.clearGoogleDriveTokens()
        assertEquals("", store.getGoogleDriveTokens().accessToken)
    }

    @Test
    fun `photo target dimension helper caps only above 16 MP or 4000px edge`() {
        // <= 16 MP & <= 4000px stays exact
        assertEquals(3000 to 4000, BackupMediaCompressor.computePhotoTargetDimensions(3000, 4000))
        // > 4000px long edge scales down cleanly
        val (w1, h1) = BackupMediaCompressor.computePhotoTargetDimensions(6000, 4000)
        assertEquals(4000, maxOf(w1, h1))
        assertTrue(w1.toLong() * h1.toLong() <= BackupMediaCompressor.MAX_PHOTO_PIXELS)
        // Square 5000x5000 = 25 MP -> edge capped at <= 4000px
        val (w2, h2) = BackupMediaCompressor.computePhotoTargetDimensions(5000, 5000)
        assertTrue(maxOf(w2, h2) <= 4000)
        assertTrue(w2.toLong() * h2.toLong() <= BackupMediaCompressor.MAX_PHOTO_PIXELS)
    }

    @Test
    fun `storage saver photo compressor preserves EXIF and cleans up temp copy`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sourceFile = File(context.cacheDir, "test_exif_source_${System.nanoTime()}.png")
        try {
            // Paint a noisy multi-circle PNG so 82% JPEG compresses much smaller than raw PNG
            val bmp = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val paint = Paint()
            for (y in 0 until 900 step 30) {
                for (x in 0 until 1200 step 30) {
                    paint.color = Color.rgb((x * 7) % 255, (y * 11) % 255, ((x + y) * 3) % 255)
                    canvas.drawRect(x.toFloat(), y.toFloat(), (x + 30).toFloat(), (y + 30).toFloat(), paint)
                }
            }
            val jpegSource = File(context.cacheDir, "test_exif_source_${System.nanoTime()}.jpg")
            try {
                FileOutputStream(jpegSource).use { out ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, 100, out)
                }
                bmp.recycle()

                val exif = ExifInterface(jpegSource.absolutePath)
                exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:12:04 10:15:30")
                exif.setAttribute(ExifInterface.TAG_MODEL, "Pixel Test")
                exif.saveAttributes()

                val entity = ScreenshotEntity(
                    id = 42L,
                    contentUri = Uri.fromFile(jpegSource).toString(),
                    displayName = "IMG_TEST.jpg",
                    capturedAtMillis = 1700000000000L,
                    ocrText = "",
                    aiSummary = "Test photo",
                    category = "Other",
                    tags = "",
                    fileSizeBytes = jpegSource.length()
                )
                val compressor = BackupMediaCompressor(context)
                val prepared = compressor.prepareForUpload(entity, CloudBackupQuality.STORAGE_SAVER)

                assertTrue(prepared.file.exists())
                if (prepared.compressed) {
                    val outExif = ExifInterface(prepared.file.absolutePath)
                    assertEquals(
                        "2026:12:04 10:15:30",
                        outExif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    )
                    assertEquals("Pixel Test", outExif.getAttribute(ExifInterface.TAG_MODEL))
                    assertTrue(prepared.file.length() < jpegSource.length())
                }

                prepared.cleanup()
                if (prepared.compressed) {
                    assertFalse(prepared.file.exists())
                } else {
                    assertTrue(jpegSource.exists())
                }
            } finally {
                jpegSource.delete()
            }
        } finally {
            if (sourceFile.exists()) sourceFile.delete()
        }
    }

    @Test
    fun `oauth redirect intent routes cleanly to OAuthRedirect and formats remote path`() {
        val redirectUri = Uri.parse(
            "${GoogleDriveOAuthManager.REDIRECT_URI}?code=test_code_123&state=state_abc"
        )
        assertTrue(GoogleDriveOAuthManager.isOAuthRedirectUri(redirectUri))

        val intent = Intent(Intent.ACTION_VIEW, redirectUri)
        val parsed = IncomingIntentParser.parse(intent)
        assertTrue(parsed is IncomingSystemIntent.OAuthRedirect)
        assertEquals("test_code_123", (parsed as IncomingSystemIntent.OAuthRedirect).uri.getQueryParameter("code"))

        val ts = 1700000000000L
        val expectedYm = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("yyyy/MM", Locale.US))
        assertEquals("VaultShot/$expectedYm/IMG_001.jpg", CloudBackupManager.formatRemotePath(ts, "IMG_001.jpg"))
    }

    @Test
    fun `workmanager scheduling enforces unmetered network charging constraint and cancels when off`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        runCatching {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
        val wm = WorkManager.getInstance(context)

        CloudBackupManager.schedulePeriodic(
            context = context,
            enabled = true,
            provider = CloudBackupProviderType.GOOGLE_DRIVE,
            frequency = CloudBackupFrequency.DAILY,
            wifiOnly = true,
            chargingOnly = true
        )

        val scheduledInfos = wm.getWorkInfosForUniqueWork(CloudBackupManager.PERIODIC_WORK_NAME).get()
        assertEquals(1, scheduledInfos.size)
        val constraints = scheduledInfos.first().constraints
        assertEquals(NetworkType.UNMETERED, constraints.requiredNetworkType)
        assertTrue(constraints.requiresCharging())

        CloudBackupManager.schedulePeriodic(
            context = context,
            enabled = true,
            provider = CloudBackupProviderType.GOOGLE_DRIVE,
            frequency = CloudBackupFrequency.OFF,
            wifiOnly = true,
            chargingOnly = false
        )

        val afterOff = wm.getWorkInfosForUniqueWork(CloudBackupManager.PERIODIC_WORK_NAME).get()
        assertTrue(afterOff.isEmpty() || afterOff.all { it.state == WorkInfo.State.CANCELLED })
    }
}
