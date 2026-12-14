package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities =
        [
            ConversationEntity::class,
            MessageEntity::class,
            TaskRunEntity::class,
            TaskStepEntity::class,
            AiProviderEntity::class,
        ],
    version = 1,
    exportSchema = false,
)
abstract class KaldaDatabase : RoomDatabase() {
  abstract fun conversationDao(): ConversationDao

  abstract fun taskDao(): TaskDao

  abstract fun aiProviderDao(): AiProviderDao

  companion object {
    @Volatile private var instance: KaldaDatabase? = null

    fun getInstance(context: Context): KaldaDatabase {
      return instance
          ?: synchronized(this) {
            instance
                ?: Room.databaseBuilder(
                        context.applicationContext,
                        KaldaDatabase::class.java,
                        "kalda_ai.db",
                    )
                    .build()
                    .also { instance = it }
          }
    }
  }
}
