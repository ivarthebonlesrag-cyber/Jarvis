package com.example.data.repository

import com.example.data.local.AiProviderDao
import com.example.data.local.AiProviderEntity
import com.example.data.local.ConversationDao
import com.example.data.local.ConversationEntity
import com.example.data.local.MessageEntity
import com.example.data.local.TaskDao
import com.example.data.local.TaskRunEntity
import com.example.data.local.TaskStepEntity
import com.example.security.SecureCredentialVault
import java.util.UUID
import kotlinx.coroutines.flow.Flow

class KaldaRepository(
    private val conversationDao: ConversationDao,
    private val taskDao: TaskDao,
    private val providerDao: AiProviderDao,
    private val credentialVault: SecureCredentialVault,
) {
  val conversations: Flow<List<ConversationEntity>> = conversationDao.observeAllConversations()
  val taskRuns: Flow<List<TaskRunEntity>> = taskDao.observeTaskRuns()
  val allTaskSteps: Flow<List<TaskStepEntity>> = taskDao.observeAllSteps()
  val providers: Flow<List<AiProviderEntity>> = providerDao.observeProviders()

  fun observeMessages(conversationId: String): Flow<List<MessageEntity>> =
      conversationDao.observeMessages(conversationId)

  suspend fun getRecentMessages(conversationId: String, limit: Int = 20): List<MessageEntity> =
      conversationDao.getRecentMessages(conversationId, limit)

  suspend fun ensureSeededDefaults() {
    if (providerDao.countProviders() == 0) {
      val now = System.currentTimeMillis()
      providerDao.upsertProvider(
          AiProviderEntity(
              id = "gemini_official",
              name = "Google Gemini",
              providerType = "GEMINI",
              baseUrl = "https://generativelanguage.googleapis.com/v1beta",
              defaultModel = "gemini-2.5-flash",
              availableModelsCsv =
                  "gemini-2.5-flash,gemini-2.5-pro,gemini-2.5-flash-lite,gemini-2.0-flash,gemini-2.0-flash-lite,gemini-1.5-pro,gemini-1.5-flash,gemini-3-flash-preview,gemini-3.1-pro-preview",
              enabled = true,
              isDefault = true,
              isFallback = false,
              customHeaderName = "x-goog-api-key",
              updatedAt = now,
          )
      )
      providerDao.upsertProvider(
          AiProviderEntity(
              id = "openrouter_official",
              name = "OpenRouter",
              providerType = "OPENROUTER",
              baseUrl = "https://openrouter.ai/api/v1",
              defaultModel = "google/gemini-2.5-flash",
              availableModelsCsv =
                  "google/gemini-2.5-flash,google/gemini-2.5-pro,anthropic/claude-3.7-sonnet,openai/gpt-4o-mini,meta-llama/llama-3.3-70b-instruct,deepseek/deepseek-r1",
              enabled = true,
              isDefault = false,
              isFallback = true,
              customHeaderName = "Authorization",
              updatedAt = now,
          )
      )
    } else {
      val existingGemini = providerDao.getProviderById("gemini_official")
      if (existingGemini != null &&
          existingGemini.availableModelsCsv == "gemini-2.5-flash,gemini-2.5-pro,gemini-2.5-flash-lite") {
        providerDao.updateProvider(
            existingGemini.copy(
                availableModelsCsv =
                    "gemini-2.5-flash,gemini-2.5-pro,gemini-2.5-flash-lite,gemini-2.0-flash,gemini-2.0-flash-lite,gemini-1.5-pro,gemini-1.5-flash,gemini-3-flash-preview,gemini-3.1-pro-preview"
            )
        )
      }
    }
    if (conversationDao.getConversationById("default_session") == null) {
      conversationDao.upsertConversation(
          ConversationEntity(
              id = "default_session",
              title = "Primary Session",
              providerId = "gemini_official",
              modelName = "gemini-2.5-flash",
          )
      )
    }
  }

  suspend fun recoverInterruptedTasks(): Int = taskDao.markInterruptedTasks()

  suspend fun ensureConversation(
      id: String,
      title: String = "Assistant Session",
      providerId: String = "gemini_official",
      modelName: String = "gemini-2.5-flash",
  ) {
    if (conversationDao.getConversationById(id) == null) {
      conversationDao.upsertConversation(
          ConversationEntity(
              id = id,
              title = title,
              providerId = providerId,
              modelName = modelName,
          )
      )
    }
  }

  suspend fun appendMessage(
      conversationId: String,
      role: String,
      content: String,
      providerUsed: String? = null,
      modelUsed: String? = null,
      latencyMs: Long? = null,
  ) {
    ensureConversation(conversationId)
    val existing = conversationDao.getConversationById(conversationId)
    if (existing != null) {
      conversationDao.upsertConversation(existing.copy(updatedAt = System.currentTimeMillis()))
    }
    conversationDao.insertMessage(
        MessageEntity(
            id = UUID.randomUUID().toString(),
            conversationId = conversationId,
            role = role,
            content = content,
            providerUsed = providerUsed,
            modelUsed = modelUsed,
            latencyMs = latencyMs,
        )
    )
  }

  suspend fun createNewConversation(title: String, providerId: String, modelName: String): String {
    val id = UUID.randomUUID().toString()
    conversationDao.upsertConversation(
        ConversationEntity(
            id = id,
            title = title,
            providerId = providerId,
            modelName = modelName,
        )
    )
    return id
  }

  suspend fun deleteConversation(id: String) = conversationDao.deleteConversation(id)

  suspend fun clearConversations() {
    conversationDao.clearAllConversations()
    ensureSeededDefaults()
  }

  suspend fun saveTaskRun(taskRun: TaskRunEntity) = taskDao.upsertTaskRun(taskRun)

  suspend fun saveTaskStep(step: TaskStepEntity) = taskDao.upsertStep(step)

  suspend fun deleteTaskRun(id: String) = taskDao.deleteTaskRun(id)

  suspend fun clearAllTasks() = taskDao.clearAllTaskRuns()

  suspend fun getAllProviders(): List<AiProviderEntity> = providerDao.getAllProviders()

  suspend fun getProviderById(id: String): AiProviderEntity? = providerDao.getProviderById(id)

  suspend fun saveProvider(provider: AiProviderEntity, newApiKey: String?) {
    providerDao.upsertProvider(provider.copy(updatedAt = System.currentTimeMillis()))
    if (provider.isDefault) {
      providerDao.setDefaultProvider(provider.id)
    }
    if (provider.isFallback) {
      providerDao.setFallbackProvider(provider.id)
    }
    if (newApiKey != null) {
      credentialVault.saveApiKey(provider.id, newApiKey)
    }
  }

  suspend fun deleteProvider(id: String) {
    providerDao.deleteProvider(id)
    credentialVault.deleteApiKey(id)
  }

  suspend fun setProviderEnabled(id: String, enabled: Boolean) {
    val existing = providerDao.getProviderById(id) ?: return
    providerDao.updateProvider(existing.copy(enabled = enabled, updatedAt = System.currentTimeMillis()))
  }

  suspend fun updateProviderModel(id: String, model: String) {
    val existing = providerDao.getProviderById(id) ?: return
    val clean = model.trim()
    if (clean.isEmpty()) return
    val models =
        (listOf(clean) + existing.availableModelsCsv.split(",").map { it.trim() })
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(",")
    providerDao.updateProvider(
        existing.copy(
            defaultModel = clean,
            availableModelsCsv = models,
            updatedAt = System.currentTimeMillis(),
        )
    )
  }

  suspend fun updateProviderAvailableModels(id: String, modelIds: List<String>) {
    val existing = providerDao.getProviderById(id) ?: return
    val merged =
        (modelIds + existing.defaultModel)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    val nextDefault =
        if (existing.defaultModel in merged) existing.defaultModel
        else merged.firstOrNull() ?: existing.defaultModel
    providerDao.updateProvider(
        existing.copy(
            defaultModel = nextDefault,
            availableModelsCsv = merged.joinToString(","),
            updatedAt = System.currentTimeMillis(),
        )
    )
  }

  suspend fun setDefaultProvider(id: String) = providerDao.setDefaultProvider(id)

  suspend fun setFallbackProvider(id: String) = providerDao.setFallbackProvider(id)

  suspend fun getApiKey(providerId: String): String? = credentialVault.getApiKey(providerId)

  suspend fun hasApiKey(providerId: String): Boolean = credentialVault.hasApiKey(providerId)

  suspend fun getMaskedApiKey(providerId: String): String = credentialVault.getMaskedApiKey(providerId)
}
