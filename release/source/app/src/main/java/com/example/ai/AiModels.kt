package com.example.ai

enum class ProviderType {
  GEMINI,
  OPENROUTER,
  CUSTOM;

  companion object {
    fun fromString(raw: String): ProviderType =
        entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: CUSTOM
  }
}

data class AiChatMessage(
    val role: String,
    val content: String,
    val imageBase64: String? = null,
)

data class AiModelInfo(val id: String, val displayName: String)

sealed interface AiCompletionResult {
  data class Success(
      val text: String,
      val providerId: String,
      val providerName: String,
      val model: String,
      val latencyMs: Long,
      val usedFallback: Boolean = false,
  ) : AiCompletionResult

  data class Failure(
      val message: String,
      val httpCode: Int? = null,
      val isRetryable: Boolean = false,
      val providerId: String = "",
  ) : AiCompletionResult
}

sealed interface ProviderHealthResult {
  data class Healthy(val message: String, val latencyMs: Long, val model: String) :
      ProviderHealthResult

  data class Unhealthy(val message: String, val httpCode: Int? = null) : ProviderHealthResult
}
