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

  fun observeStepsForTask(taskRunId: String): Flow<List<TaskStepEntity>> =
      taskDao.observeStepsForTask(taskRunId)

  fun observeMessages(conversationId: String): Flow<List<MessageEntity>> =
      conversationDao.observeMessages(conversationId)

  suspend fun getRecentMessages(conversationId: String, limit: Int = 20): List<MessageEntity> =
      conversationDao.getRecentMessages(conversationId, limit)

  companion object {
    val GEMINI_API_CATALOG =
        listOf(
            "gemini-2.5-flash",
            "gemini-2.5-pro",
            "gemini-2.5-flash-lite",
            "gemini-2.5-flash-image",
            "gemini-2.5-flash-preview-native-audio-dialog",
            "gemini-3-flash-preview",
            "gemini-3-pro-preview",
            "gemini-3.1-pro-preview",
            "gemini-3.1-flash-lite-preview",
            "gemini-2.0-flash",
            "gemini-2.0-flash-001",
            "gemini-2.0-flash-lite",
            "gemini-2.0-flash-lite-001",
            "gemini-2.0-flash-exp",
            "gemini-2.0-flash-thinking-exp",
            "gemini-1.5-pro",
            "gemini-1.5-pro-002",
            "gemini-1.5-flash",
            "gemini-1.5-flash-002",
            "gemini-1.5-flash-8b",
            "gemma-3-27b-it",
            "gemma-3-12b-it",
            "gemma-3-4b-it",
            "gemma-3-1b-it",
            "gemma-3n-e4b-it",
            "imagen-3.0-generate-002",
            "imagen-4.0-generate-001",
            "veo-2.0-generate-001",
            "veo-3.0-generate-preview",
            "gemini-embedding-001",
            "text-embedding-004",
        )

    val OPENROUTER_CATALOG =
        listOf(
            "google/gemini-2.5-flash",
            "google/gemini-2.5-pro",
            "google/gemini-2.5-flash-lite",
            "google/gemini-2.0-flash-001",
            "google/gemini-3-flash-preview",
            "google/gemini-3.1-pro-preview",
            "anthropic/claude-sonnet-4",
            "anthropic/claude-opus-4",
            "anthropic/claude-3.7-sonnet",
            "anthropic/claude-3.5-haiku",
            "openai/gpt-4.1",
            "openai/gpt-4.1-mini",
            "openai/gpt-4o",
            "openai/gpt-4o-mini",
            "openai/o3",
            "openai/o4-mini",
            "meta-llama/llama-4-maverick",
            "meta-llama/llama-4-scout",
            "meta-llama/llama-3.3-70b-instruct",
            "deepseek/deepseek-r1",
            "deepseek/deepseek-chat-v3-0324",
            "qwen/qwen3-235b-a22b",
            "x-ai/grok-3-beta",
            "mistralai/mistral-large-2411",
        )
  }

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
              availableModelsCsv = GEMINI_API_CATALOG.joinToString(","),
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
              availableModelsCsv = OPENROUTER_CATALOG.joinToString(","),
              enabled = true,
              isDefault = false,
              isFallback = true,
              customHeaderName = "Authorization",
              updatedAt = now,
          )
      )
    } else {
      val existingGemini = providerDao.getProviderById("gemini_official")
      if (existingGemini != null) {
        val current = existingGemini.availableModelsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val merged = (current + GEMINI_API_CATALOG).distinct()
        if (merged.size > current.size) {
          providerDao.updateProvider(existingGemini.copy(availableModelsCsv = merged.joinToString(",")))
        }
      }
      val existingOr = providerDao.getProviderById("openrouter_official")
      if (existingOr != null) {
        val current = existingOr.availableModelsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val merged = (current + OPENROUTER_CATALOG).distinct()
        if (merged.size > current.size) {
          providerDao.updateProvider(existingOr.copy(availableModelsCsv = merged.joinToString(",")))
        }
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
