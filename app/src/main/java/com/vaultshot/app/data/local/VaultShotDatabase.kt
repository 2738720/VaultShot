package com.vaultshot.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ScreenshotEntity::class,
        ScreenshotFtsEntity::class,
        CustomCollectionEntity::class,
        CollectionMediaCrossRef::class,
        ExcludedCollectionMediaEntity::class,
        PersonClusterEntity::class,
        MediaPersonCrossRef::class,
        ExcludedClusterMediaEntity::class,
        VideoMomentEntity::class
    ],
    version = 20,
    exportSchema = false
)
abstract class VaultShotDatabase : RoomDatabase() {
    abstract fun screenshotDao(): ScreenshotDao
    abstract fun customCollectionDao(): CustomCollectionDao
    abstract fun personClusterDao(): PersonClusterDao
    abstract fun videoMomentDao(): VideoMomentDao

    companion object {
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE screenshots ADD COLUMN media_type TEXT NOT NULL DEFAULT 'IMAGE'")
                db.execSQL("ALTER TABLE screenshots ADD COLUMN duration_millis INTEGER")
                db.execSQL("ALTER TABLE screenshots ADD COLUMN thumbnail_uri TEXT")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE screenshots ADD COLUMN is_sensitive INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE screenshots ADD COLUMN is_locked INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE screenshots ADD COLUMN lockbox_path TEXT")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE screenshots ADD COLUMN lifespan_type TEXT NOT NULL DEFAULT 'PERMANENT'")
                db.execSQL("ALTER TABLE screenshots ADD COLUMN self_destruct_at_millis INTEGER")
                db.execSQL("ALTER TABLE screenshots ADD COLUMN file_size_bytes INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    UPDATE screenshots
                    SET lifespan_type = 'EVENT_BASED',
                        self_destruct_at_millis = expiration_date_millis + 86400000
                    WHERE expiration_date_millis IS NOT NULL
                    """
                )
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE screenshots ADD COLUMN checked_line_indices TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE screenshots ADD COLUMN visual_labels TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE screenshots ADD COLUMN perceptual_hash INTEGER")
            }
        }

        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE screenshots ADD COLUMN user_note TEXT")
                db.execSQL("ALTER TABLE screenshots ADD COLUMN bucket_id TEXT")

                // Recreate FTS4 virtual table and Room content-sync triggers to include user_note
                db.execSQL("DROP TRIGGER IF EXISTS `room_fts_content_sync_screenshots_fts_BEFORE_UPDATE`")
                db.execSQL("DROP TRIGGER IF EXISTS `room_fts_content_sync_screenshots_fts_BEFORE_DELETE`")
                db.execSQL("DROP TRIGGER IF EXISTS `room_fts_content_sync_screenshots_fts_AFTER_UPDATE`")
                db.execSQL("DROP TRIGGER IF EXISTS `room_fts_content_sync_screenshots_fts_AFTER_INSERT`")
                db.execSQL("DROP TABLE IF EXISTS `screenshots_fts`")

                db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS `screenshots_fts` USING FTS4(" +
                        "`display_name` TEXT NOT NULL, " +
                        "`ocr_text` TEXT NOT NULL, " +
                        "`ai_summary` TEXT NOT NULL, " +
                        "`category` TEXT NOT NULL, " +
                        "`tags` TEXT NOT NULL, " +
                        "`expiration_label` TEXT, " +
                        "`user_note` TEXT, " +
                        "content=`screenshots`)"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_screenshots_fts_BEFORE_UPDATE` " +
                        "BEFORE UPDATE ON `screenshots` BEGIN " +
                        "DELETE FROM `screenshots_fts` WHERE `docid`=OLD.`rowid`; END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_screenshots_fts_BEFORE_DELETE` " +
                        "BEFORE DELETE ON `screenshots` BEGIN " +
                        "DELETE FROM `screenshots_fts` WHERE `docid`=OLD.`rowid`; END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_screenshots_fts_AFTER_UPDATE` " +
                        "AFTER UPDATE ON `screenshots` BEGIN " +
                        "INSERT INTO `screenshots_fts`(`docid`, `display_name`, `ocr_text`, `ai_summary`, `category`, `tags`, `expiration_label`, `user_note`) " +
                        "VALUES (NEW.`rowid`, NEW.`display_name`, NEW.`ocr_text`, NEW.`ai_summary`, NEW.`category`, NEW.`tags`, NEW.`expiration_label`, NEW.`user_note`); END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_screenshots_fts_AFTER_INSERT` " +
                        "AFTER INSERT ON `screenshots` BEGIN " +
                        "INSERT INTO `screenshots_fts`(`docid`, `display_name`, `ocr_text`, `ai_summary`, `category`, `tags`, `expiration_label`, `user_note`) " +
                        "VALUES (NEW.`rowid`, NEW.`display_name`, NEW.`ocr_text`, NEW.`ai_summary`, NEW.`category`, NEW.`tags`, NEW.`expiration_label`, NEW.`user_note`); END"
                )
                db.execSQL("INSERT INTO `screenshots_fts`(`screenshots_fts`) VALUES('rebuild')")
            }
        }

        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `custom_collections` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`icon_key` TEXT NOT NULL, " +
                        "`color_hex` INTEGER NOT NULL, " +
                        "`auto_sort_keywords` TEXT NOT NULL, " +
                        "`created_at_millis` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `collection_media_cross_ref` (" +
                        "`collection_id` INTEGER NOT NULL, " +
                        "`screenshot_id` INTEGER NOT NULL, " +
                        "`added_at_millis` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`collection_id`, `screenshot_id`), " +
                        "FOREIGN KEY(`collection_id`) REFERENCES `custom_collections`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                        "FOREIGN KEY(`screenshot_id`) REFERENCES `screenshots`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_collection_media_cross_ref_collection_id` " +
                        "ON `collection_media_cross_ref` (`collection_id`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_collection_media_cross_ref_screenshot_id` " +
                        "ON `collection_media_cross_ref` (`screenshot_id`)"
                )
            }
        }

        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE screenshots ADD COLUMN ai_indexed INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE screenshots ADD COLUMN search_keywords TEXT NOT NULL DEFAULT ''")

                // Recreate FTS4 virtual table and Room content-sync triggers to include search_keywords
                db.execSQL("DROP TRIGGER IF EXISTS `room_fts_content_sync_screenshots_fts_BEFORE_UPDATE`")
                db.execSQL("DROP TRIGGER IF EXISTS `room_fts_content_sync_screenshots_fts_BEFORE_DELETE`")
                db.execSQL("DROP TRIGGER IF EXISTS `room_fts_content_sync_screenshots_fts_AFTER_UPDATE`")
                db.execSQL("DROP TRIGGER IF EXISTS `room_fts_content_sync_screenshots_fts_AFTER_INSERT`")
                db.execSQL("DROP TABLE IF EXISTS `screenshots_fts`")

                db.execSQL(
                    "CREATE VIRTUAL TABLE IF NOT EXISTS `screenshots_fts` USING FTS4(" +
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
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_screenshots_fts_BEFORE_UPDATE` " +
                        "BEFORE UPDATE ON `screenshots` BEGIN " +
                        "DELETE FROM `screenshots_fts` WHERE `docid`=OLD.`rowid`; END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_screenshots_fts_BEFORE_DELETE` " +
                        "BEFORE DELETE ON `screenshots` BEGIN " +
                        "DELETE FROM `screenshots_fts` WHERE `docid`=OLD.`rowid`; END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_screenshots_fts_AFTER_UPDATE` " +
                        "AFTER UPDATE ON `screenshots` BEGIN " +
                        "INSERT INTO `screenshots_fts`(`docid`, `display_name`, `ocr_text`, `ai_summary`, `category`, `tags`, `expiration_label`, `user_note`, `search_keywords`) " +
                        "VALUES (NEW.`rowid`, NEW.`display_name`, NEW.`ocr_text`, NEW.`ai_summary`, NEW.`category`, NEW.`tags`, NEW.`expiration_label`, NEW.`user_note`, NEW.`search_keywords`); END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_screenshots_fts_AFTER_INSERT` " +
                        "AFTER INSERT ON `screenshots` BEGIN " +
                        "INSERT INTO `screenshots_fts`(`docid`, `display_name`, `ocr_text`, `ai_summary`, `category`, `tags`, `expiration_label`, `user_note`, `search_keywords`) " +
                        "VALUES (NEW.`rowid`, NEW.`display_name`, NEW.`ocr_text`, NEW.`ai_summary`, NEW.`category`, NEW.`tags`, NEW.`expiration_label`, NEW.`user_note`, NEW.`search_keywords`); END"
                )
                db.execSQL("INSERT INTO `screenshots_fts`(`screenshots_fts`) VALUES('rebuild')")
            }
        }

        internal val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE screenshots ADD COLUMN people_scanned INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `person_clusters` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT, " +
                        "`type` TEXT NOT NULL, " +
                        "`cover_media_id` INTEGER NOT NULL, " +
                        "`cover_face_box` TEXT NOT NULL, " +
                        "`centroid_embedding` BLOB NOT NULL, " +
                        "`photo_count` INTEGER NOT NULL, " +
                        "`is_hidden` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_person_clusters_type_is_hidden` " +
                        "ON `person_clusters` (`type`, `is_hidden`)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `media_person_cross_ref` (" +
                        "`media_id` INTEGER NOT NULL, " +
                        "`cluster_id` INTEGER NOT NULL, " +
                        "`face_box` TEXT NOT NULL, " +
                        "PRIMARY KEY(`media_id`, `cluster_id`), " +
                        "FOREIGN KEY(`media_id`) REFERENCES `screenshots`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                        "FOREIGN KEY(`cluster_id`) REFERENCES `person_clusters`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_media_person_cross_ref_media_id` " +
                        "ON `media_person_cross_ref` (`media_id`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_media_person_cross_ref_cluster_id` " +
                        "ON `media_person_cross_ref` (`cluster_id`)"
                )
            }
        }

        internal val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `excluded_cluster_media` (" +
                        "`media_id` INTEGER NOT NULL, " +
                        "`cluster_id` INTEGER NOT NULL, " +
                        "`excluded_at_millis` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`media_id`, `cluster_id`), " +
                        "FOREIGN KEY(`media_id`) REFERENCES `screenshots`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                        "FOREIGN KEY(`cluster_id`) REFERENCES `person_clusters`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_excluded_cluster_media_media_id` " +
                        "ON `excluded_cluster_media` (`media_id`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_excluded_cluster_media_cluster_id` " +
                        "ON `excluded_cluster_media` (`cluster_id`)"
                )
            }
        }

        internal val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `video_moments` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`media_id` INTEGER NOT NULL, " +
                        "`timestamp_ms` INTEGER NOT NULL, " +
                        "`summary` TEXT NOT NULL, " +
                        "`ocr_text` TEXT NOT NULL, " +
                        "`keywords` TEXT NOT NULL, " +
                        "FOREIGN KEY(`media_id`) REFERENCES `screenshots`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_video_moments_media_id` " +
                        "ON `video_moments` (`media_id`)"
                )
            }
        }

        internal val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE screenshots ADD COLUMN is_favorite INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE screenshots ADD COLUMN is_trashed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE screenshots ADD COLUMN trashed_at INTEGER")
            }
        }

        internal val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE screenshots ADD COLUMN backed_up_at INTEGER")
            }
        }

        internal val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE screenshots ADD COLUMN cleanup_dismissed INTEGER NOT NULL DEFAULT 0")
            }
        }

        internal val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE screenshots ADD COLUMN lockbox_prompt_dismissed INTEGER NOT NULL DEFAULT 0")
            }
        }

        internal val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `excluded_collection_media` (" +
                        "`collection_id` INTEGER NOT NULL, " +
                        "`screenshot_id` INTEGER NOT NULL, " +
                        "`excluded_at_millis` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`collection_id`, `screenshot_id`), " +
                        "FOREIGN KEY(`collection_id`) REFERENCES `custom_collections`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                        "FOREIGN KEY(`screenshot_id`) REFERENCES `screenshots`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_excluded_collection_media_collection_id` " +
                        "ON `excluded_collection_media` (`collection_id`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_excluded_collection_media_screenshot_id` " +
                        "ON `excluded_collection_media` (`screenshot_id`)"
                )
            }
        }

        @Volatile
        private var INSTANCE: VaultShotDatabase? = null

        fun getInstance(context: Context): VaultShotDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    VaultShotDatabase::class.java,
                    "vaultshot_offline.db"
                )
                    .addMigrations(
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7,
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                        MIGRATION_9_10,
                        MIGRATION_10_11,
                        MIGRATION_11_12,
                        MIGRATION_12_13,
                        MIGRATION_13_14,
                        MIGRATION_14_15,
                        MIGRATION_15_16,
                        MIGRATION_16_17,
                        MIGRATION_17_18,
                        MIGRATION_18_19,
                        MIGRATION_19_20
                    )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
