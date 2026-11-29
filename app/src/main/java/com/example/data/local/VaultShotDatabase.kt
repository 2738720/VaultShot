package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ScreenshotEntity::class, ScreenshotFtsEntity::class],
    version = 3,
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

        @Volatile
        private var INSTANCE: VaultShotDatabase? = null

        fun getInstance(context: Context): VaultShotDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    VaultShotDatabase::class.java,
                    "vaultshot_offline.db"
                )
                    .addMigrations(MIGRATION_2_3)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
