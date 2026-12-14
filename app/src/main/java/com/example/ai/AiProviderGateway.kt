package com.example.ai

import com.example.data.local.AiProviderEntity
import com.example.data.repository.KaldaRepository
import okhttp3.OkHttpClient

class AiProviderGateway(
    private val repository: KaldaRepository,
    httpClient: OkHttpClient = AiHttpClientFactory.create(),
    private val allowInsecureLocalTestUrl: Boolean = false,
) {
  private val geminiClient = GeminiProviderClient(httpClient)
  private val openAiClient = OpenAiCompatibleProviderClient(httpClient)

  suspend fun testProviderConnection(providerId: String): ProviderHealthResult {
    val provider = repository.getProviderById(providerId)
        ?: return ProviderHealthResult.Unhealthy("Provider not found.")
    val key = repository.getApiKey(providerId).orEmpty()
    return testConnectionDirect(provider, key)
  }

  suspend fun testConnectionDirect(
      provider: AiProviderEntity,
      apiKey: String,
  ): ProviderHealthResult {
    if (apiKey.isBlank()) {
      return ProviderHealthResult.Unhealthy("No API key provided for ${provider.name}.")
    }

    val expectedToken =
        when (ProviderType.fromString(provider.providerType)) {
          ProviderType.GEMINI -> "KALDA GEMINI CONNECTION SUCCESS."
          ProviderType.OPENROUTER -> "KALDA OPENROUTER CONNECTION SUCCESS."
          ProviderType.CUSTOM -> "KALDA CUSTOM CONNECTION SUCCESS."
        }

    val prompt = "Respond with exactly: $expectedToken"
    val res =
        invokeSingleProvider(
            provider = provider,
            apiKey = apiKey,
            messages = listOf(AiChatMessage("user", prompt)),
            systemPrompt = "Follow the user prompt literally.",
            stream = false,
            onStreamDelta = null,
        )

    return when (res) {
      is AiCompletionResult.Success ->
          ProviderHealthResult.Healthy(
              message = res.text,
              latencyMs = res.latencyMs,
              model = res.model,
          )
      is AiCompletionResult.Failure ->
          ProviderHealthResult.Unhealthy(message = res.message, httpCode = res.httpCode)
    }
  }

  suspend fun fetchRemoteModels(providerId: String): Result<List<AiModelInfo>> {
    val provider = repository.getProviderById(providerId)
        ?: return Result.failure(IllegalArgumentException("Provider not found."))
    val key = repository.getApiKey(providerId).orEmpty()
    return loadModelsForConfig(
        providerType = provider.providerType,
        baseUrl = provider.baseUrl,
        apiKey = key,
        customHeaderName = provider.customHeaderName,
    )
  }

  suspend fun loadModelsForConfig(
      providerType: String,
      baseUrl: String,
      apiKey: String,
      customHeaderName: String = "Authorization",
  ): Result<List<AiModelInfo>> {
    return when (ProviderType.fromString(providerType)) {
      ProviderType.GEMINI ->
          geminiClient.listModels(
              baseUrl = baseUrl,
              apiKey = apiKey,
              allowInsecureLocalTestUrl = allowInsecureLocalTestUrl,
          )
      ProviderType.OPENROUTER,
      ProviderType.CUSTOM ->
          openAiClient.listModels(
              baseUrl = baseUrl,
              apiKey = apiKey,
              customHeaderName = customHeaderName,
              allowInsecureLocalTestUrl = allowInsecureLocalTestUrl,
          )
    }
  }

  suspend fun completeWithFailover(
      messages: List<AiChatMessage>,
      systemPrompt: String?,
      allowFallback: Boolean = true,
      preferredProviderId: String? = null,
      stream: Boolean = true,
      onStreamDelta: ((String) -> Unit)? = null,
  ): AiCompletionResult {
    val all = repository.getAllProviders().filter { it.enabled }
    if (all.isEmpty()) {
      return AiCompletionResult.Failure("No enabled AI providers configured in API Marketplace.")
    }

    val primary =
        (preferredProviderId?.let { id -> all.firstOrNull { it.id == id } }
            ?: all.firstOrNull { it.isDefault }
            ?: all.first())

    val primaryKey = repository.getApiKey(primary.id).orEmpty()
    val candidates = buildList {
      if (primaryKey.isNotBlank()) add(primary to primaryKey)
      if (allowFallback) {
        val orderedSecondaries =
            all.filter { it.id != primary.id }
                .sortedByDescending { it.isFallback }
        for (sec in orderedSecondaries) {
          val secKey = repository.getApiKey(sec.id).orEmpty()
          if (secKey.isNotBlank()) {
            add(sec to secKey)
          }
        }
      }
    }

    if (candidates.isEmpty()) {
      return AiCompletionResult.Failure(
          "No API key configured for ${primary.name}. Open API Marketplace to enter a valid API key."
      )
    }

    var lastFailure: AiCompletionResult.Failure? = null
    candidates.forEachIndexed { index, (provider, apiKey) ->
      val result =
          invokeSingleProvider(
              provider = provider,
              apiKey = apiKey,
              messages = messages,
              systemPrompt = systemPrompt,
              stream = stream,
              onStreamDelta = onStreamDelta,
          )
      when (result) {
        is AiCompletionResult.Success -> {
          return result.copy(usedFallback = index > 0)
        }
        is AiCompletionResult.Failure -> {
          lastFailure = result
          if (!allowFallback) return result
        }
      }
    }

    return lastFailure ?: AiCompletionResult.Failure("All AI providers failed.")
  }

  private suspend fun invokeSingleProvider(
      provider: AiProviderEntity,
      apiKey: String,
      messages: List<AiChatMessage>,
      systemPrompt: String?,
      stream: Boolean,
      onStreamDelta: ((String) -> Unit)?,
  ): AiCompletionResult {
    return when (ProviderType.fromString(provider.providerType)) {
      ProviderType.GEMINI ->
          geminiClient.generateCompletion(
              baseUrl = provider.baseUrl,
              apiKey = apiKey,
              model = provider.defaultModel,
              messages = messages,
              systemPrompt = systemPrompt,
              providerId = provider.id,
              providerName = provider.name,
              stream = stream,
              onStreamDelta = onStreamDelta,
              allowInsecureLocalTestUrl = allowInsecureLocalTestUrl,
          )
      ProviderType.OPENROUTER ->
          openAiClient.generateCompletion(
              baseUrl = provider.baseUrl,
              apiKey = apiKey,
              model = provider.defaultModel,
              messages = messages,
              systemPrompt = systemPrompt,
              providerId = provider.id,
              providerName = provider.name,
              customHeaderName = provider.customHeaderName,
              isOpenRouter = true,
              stream = stream,
              onStreamDelta = onStreamDelta,
              allowInsecureLocalTestUrl = allowInsecureLocalTestUrl,
          )
      ProviderType.CUSTOM ->
          openAiClient.generateCompletion(
              baseUrl = provider.baseUrl,
              apiKey = apiKey,
              model = provider.defaultModel,
              messages = messages,
              systemPrompt = systemPrompt,
              providerId = provider.id,
              providerName = provider.name,
              customHeaderName = provider.customHeaderName,
              isOpenRouter = false,
              stream = stream,
              onStreamDelta = onStreamDelta,
              allowInsecureLocalTestUrl = allowInsecureLocalTestUrl,
          )
    }
  }
}
