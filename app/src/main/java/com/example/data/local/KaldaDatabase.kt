package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities =
        [
            ConversationEntity::class,
            MessageEntity::class,
            TaskRunEntity::class,
            TaskStepEntity::class,
            AiProviderEntity::class,
        ],
    version = 2,
    exportSchema = false,
)
abstract class KaldaDatabase : RoomDatabase() {
  abstract fun conversationDao(): ConversationDao

  abstract fun taskDao(): TaskDao

  abstract fun aiProviderDao(): AiProviderDao

  companion object {
    @Volatile private var instance: KaldaDatabase? = null

    val MIGRATION_1_2 =
        object : Migration(1, 2) {
          override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE task_steps ADD COLUMN latencyMs INTEGER NOT NULL DEFAULT 0")
          }
        }

    fun getInstance(context: Context): KaldaDatabase {
      return instance
          ?: synchronized(this) {
            instance
                ?: Room.databaseBuilder(
                        context.applicationContext,
                        KaldaDatabase::class.java,
                        "kalda_ai.db",
                    )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { instance = it }
          }
    }
  }
}
