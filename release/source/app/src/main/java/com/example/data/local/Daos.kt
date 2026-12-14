package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
  @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
  fun observeAllConversations(): Flow<List<ConversationEntity>>

  @Query("SELECT * FROM conversations WHERE id = :id LIMIT 1")
  suspend fun getConversationById(id: String): ConversationEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertConversation(conversation: ConversationEntity)

  @Query("DELETE FROM conversations WHERE id = :id")
  suspend fun deleteConversation(id: String)

  @Query("DELETE FROM conversations")
  suspend fun clearAllConversations()

  @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY timestamp ASC LIMIT :limit")
  fun observeMessages(conversationId: String, limit: Int = 60): Flow<List<MessageEntity>>

  @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY timestamp ASC LIMIT :limit")
  suspend fun getRecentMessages(conversationId: String, limit: Int = 20): List<MessageEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertMessage(message: MessageEntity)
}

@Dao
interface TaskDao {
  @Query("SELECT * FROM task_runs ORDER BY startedAt DESC LIMIT 100")
  fun observeTaskRuns(): Flow<List<TaskRunEntity>>

  @Query("SELECT * FROM task_runs WHERE id = :id LIMIT 1")
  suspend fun getTaskRunById(id: String): TaskRunEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertTaskRun(taskRun: TaskRunEntity)

  @Query("DELETE FROM task_runs WHERE id = :id")
  suspend fun deleteTaskRun(id: String)

  @Query("DELETE FROM task_runs")
  suspend fun clearAllTaskRuns()

  @Query("UPDATE task_runs SET status = 'INTERRUPTED', summary = 'Interrupted when process stopped; tap to retry.', finishedAt = :now WHERE status IN ('PLANNING', 'EXECUTING')")
  suspend fun markInterruptedTasks(now: Long = System.currentTimeMillis()): Int

  @Query("SELECT * FROM task_steps WHERE taskRunId = :taskRunId ORDER BY stepIndex ASC")
  fun observeStepsForTask(taskRunId: String): Flow<List<TaskStepEntity>>

  @Query("SELECT * FROM task_steps ORDER BY timestamp DESC LIMIT 200")
  fun observeAllSteps(): Flow<List<TaskStepEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertStep(step: TaskStepEntity)
}

@Dao
interface AiProviderDao {
  @Query("SELECT * FROM ai_providers ORDER BY isDefault DESC, isFallback DESC, name ASC")
  fun observeProviders(): Flow<List<AiProviderEntity>>

  @Query("SELECT * FROM ai_providers ORDER BY isDefault DESC, isFallback DESC, name ASC")
  suspend fun getAllProviders(): List<AiProviderEntity>

  @Query("SELECT * FROM ai_providers WHERE id = :id LIMIT 1")
  suspend fun getProviderById(id: String): AiProviderEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertProvider(provider: AiProviderEntity)

  @Update
  suspend fun updateProvider(provider: AiProviderEntity)

  @Query("DELETE FROM ai_providers WHERE id = :id")
  suspend fun deleteProvider(id: String)

  @Query("UPDATE ai_providers SET isDefault = CASE WHEN id = :id THEN 1 ELSE 0 END")
  suspend fun setDefaultProvider(id: String)

  @Query("UPDATE ai_providers SET isFallback = CASE WHEN id = :id THEN 1 ELSE 0 END")
  suspend fun setFallbackProvider(id: String)

  @Query("SELECT COUNT(*) FROM ai_providers")
  suspend fun countProviders(): Int
}
