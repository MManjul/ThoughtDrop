package com.thoughtdrop.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.thoughtdrop.app.data.model.HealthEntryEntity
import com.thoughtdrop.app.data.model.NoteEntity

@Database(entities = [NoteEntity::class, HealthEntryEntity::class], version = 9, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun noteDao(): NoteDao
    abstract fun healthEntryDao(): HealthEntryDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN imagePath TEXT")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN audioListJson TEXT NOT NULL DEFAULT '[]'")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN imageListJson TEXT NOT NULL DEFAULT '[]'")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN eventDate TEXT")
                db.execSQL("ALTER TABLE notes ADD COLUMN eventTime TEXT")
                db.execSQL("ALTER TABLE notes ADD COLUMN eventType TEXT")
                db.execSQL("ALTER TABLE notes ADD COLUMN calendarEventId TEXT")
                db.execSQL("ALTER TABLE notes ADD COLUMN calendarSynced INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN recurrenceRule TEXT")
                db.execSQL("ALTER TABLE notes ADD COLUMN recurrenceLabel TEXT")
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS health_entries (
                        id TEXT NOT NULL PRIMARY KEY,
                        entryType TEXT NOT NULL,
                        title TEXT NOT NULL,
                        dateStr TEXT NOT NULL,
                        timeStr TEXT NOT NULL,
                        recordedAt INTEGER NOT NULL,
                        sugarMgDl INTEGER,
                        sugarContext TEXT,
                        systolic INTEGER,
                        diastolic INTEGER,
                        pulse INTEGER,
                        weightKg REAL,
                        hba1c REAL,
                        providerName TEXT NOT NULL,
                        summary TEXT NOT NULL,
                        status TEXT NOT NULL,
                        biomarkersJson TEXT NOT NULL,
                        medicinesJson TEXT NOT NULL,
                        attachmentPreview TEXT,
                        attachmentName TEXT,
                        updatedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE health_entries ADD COLUMN fastingMgDl INTEGER")
                db.execSQL("ALTER TABLE health_entries ADD COLUMN ppMgDl INTEGER")
                db.execSQL("ALTER TABLE health_entries ADD COLUMN conditionGroup TEXT NOT NULL DEFAULT 'General'")
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "thoughtdrop_database"
                )
                .addMigrations(MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9)
                .fallbackToDestructiveMigration()
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
