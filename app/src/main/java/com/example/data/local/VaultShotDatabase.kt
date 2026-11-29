package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ScreenshotEntity::class, ScreenshotFtsEntity::class],
    version = 8,
    exportSchema = false
)
abstract class VaultShotDatabase : RoomDatabase() {
    abstract fun screenshotDao(): ScreenshotDao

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
                        MIGRATION_7_8
                    )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
