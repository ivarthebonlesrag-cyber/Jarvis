package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val providerId: String,
    val modelName: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "messages",
    foreignKeys =
        [
            ForeignKey(
                entity = ConversationEntity::class,
                parentColumns = ["id"],
                childColumns = ["conversationId"],
                onDelete = ForeignKey.CASCADE,
            )
        ],
    indices = [Index(value = ["conversationId"])],
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val role: String, // "user", "assistant", "system", "error"
    val content: String,
    val providerUsed: String? = null,
    val modelUsed: String? = null,
    val latencyMs: Long? = null,
    val timestamp: Long = System.currentTimeMillis(),
)

@Entity(tableName = "task_runs")
data class TaskRunEntity(
    @PrimaryKey val id: String,
    val command: String,
    val status: String, // PLANNING, EXECUTING, COMPLETED, CANCELLED, FAILED, INTERRUPTED
    val summary: String = "",
    val providerId: String = "",
    val startedAt: Long = System.currentTimeMillis(),
    val finishedAt: Long? = null,
)

@Entity(
    tableName = "task_steps",
    foreignKeys =
        [
            ForeignKey(
                entity = TaskRunEntity::class,
                parentColumns = ["id"],
                childColumns = ["taskRunId"],
                onDelete = ForeignKey.CASCADE,
            )
        ],
    indices = [Index(value = ["taskRunId"])],
)
data class TaskStepEntity(
    @PrimaryKey val id: String,
    val taskRunId: String,
    val stepIndex: Int,
    val toolName: String,
    val target: String,
    val detail: String,
    val status: String, // PENDING, RUNNING, SUCCESS, FAILED, SKIPPED, NEEDS_CONFIRMATION
    val latencyMs: Long = 0L,
    val timestamp: Long = System.currentTimeMillis(),
)

@Entity(tableName = "ai_providers")
data class AiProviderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val providerType: String, // GEMINI, OPENROUTER, CUSTOM
    val baseUrl: String,
    val defaultModel: String,
    val availableModelsCsv: String,
    val enabled: Boolean = true,
    val isDefault: Boolean = false,
    val isFallback: Boolean = false,
    val customHeaderName: String = "Authorization",
    val updatedAt: Long = System.currentTimeMillis(),
)
