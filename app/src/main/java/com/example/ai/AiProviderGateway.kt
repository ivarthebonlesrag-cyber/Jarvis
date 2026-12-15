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
            modelOverride = null,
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

  fun pickTierModel(
      provider: AiProviderEntity,
      needStrong: Boolean,
      smartRoutingEnabled: Boolean,
  ): String {
    if (!smartRoutingEnabled) return provider.defaultModel
    val current = provider.defaultModel.trim()
    val available =
        provider.availableModelsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    return when (ProviderType.fromString(provider.providerType)) {
      ProviderType.GEMINI -> {
        if (!needStrong) {
          if (current.contains("pro", ignoreCase = true)) {
            available.firstOrNull { it == "gemini-2.5-flash" }
                ?: available.firstOrNull { it.contains("flash", ignoreCase = true) && !it.contains("image") }
                ?: "gemini-2.5-flash"
          } else {
            current
          }
        } else {
          if (current.contains("flash", ignoreCase = true)) {
            available.firstOrNull { it == "gemini-2.5-pro" }
                ?: available.firstOrNull { it.contains("pro", ignoreCase = true) }
                ?: current
          } else {
            current
          }
        }
      }
      ProviderType.OPENROUTER -> {
        if (!needStrong && (current.contains("opus", true) || current.contains("pro", true))) {
          available.firstOrNull { it == "google/gemini-2.5-flash" } ?: current
        } else {
          current
        }
      }
      ProviderType.CUSTOM -> current
    }
  }

  suspend fun completeWithFailover(
      messages: List<AiChatMessage>,
      systemPrompt: String?,
      allowFallback: Boolean = true,
      preferredProviderId: String? = null,
      leaderProviderId: String = "gemini_official",
      needStrongModel: Boolean = false,
      smartSpeedRouting: Boolean = true,
      preferVisionLeader: Boolean = false,
      stream: Boolean = true,
      onStreamDelta: ((String) -> Unit)? = null,
  ): AiCompletionResult {
    val all = repository.getAllProviders().filter { it.enabled }
    if (all.isEmpty()) {
      return AiCompletionResult.Failure("No enabled AI providers configured in APIs.")
    }

    val geminiProvider = all.firstOrNull { it.id == "gemini_official" || it.providerType == "GEMINI" }
    val geminiKey = geminiProvider?.let { repository.getApiKey(it.id).orEmpty() }.orEmpty()

    val leader =
        all.firstOrNull { it.id == leaderProviderId }
            ?: all.firstOrNull { it.isDefault }
            ?: all.first()

    val primary =
        when {
          preferVisionLeader && geminiProvider != null && geminiKey.isNotBlank() -> geminiProvider
          preferredProviderId != null -> all.firstOrNull { it.id == preferredProviderId } ?: leader
          else -> leader
        }

    val primaryKey = repository.getApiKey(primary.id).orEmpty()
    val candidates = buildList {
      if (primaryKey.isNotBlank()) add(primary to primaryKey)
      if (allowFallback || primaryKey.isBlank()) {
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
          "No API key configured for ${primary.name}. Open APIs to enter a valid API key."
      )
    }

    var lastFailure: AiCompletionResult.Failure? = null
    candidates.forEachIndexed { index, (provider, apiKey) ->
      val chosenModel = pickTierModel(provider, needStrong = needStrongModel, smartRoutingEnabled = smartSpeedRouting)
      val result =
          invokeSingleProvider(
              provider = provider,
              apiKey = apiKey,
              modelOverride = chosenModel,
              messages = messages,
              systemPrompt = systemPrompt,
              stream = stream,
              onStreamDelta = onStreamDelta,
          )
      when (result) {
        is AiCompletionResult.Success -> {
          return result.copy(usedFallback = index > 0 || (primary.id != leader.id && primaryKey.isBlank()))
        }
        is AiCompletionResult.Failure -> {
          lastFailure = result
          if (!allowFallback && primaryKey.isNotBlank()) return result
        }
      }
    }

    return lastFailure ?: AiCompletionResult.Failure("All AI providers failed.")
  }

  private suspend fun invokeSingleProvider(
      provider: AiProviderEntity,
      apiKey: String,
      modelOverride: String?,
      messages: List<AiChatMessage>,
      systemPrompt: String?,
      stream: Boolean,
      onStreamDelta: ((String) -> Unit)?,
  ): AiCompletionResult {
    val activeModel = modelOverride?.takeIf { it.isNotBlank() } ?: provider.defaultModel
    return when (ProviderType.fromString(provider.providerType)) {
      ProviderType.GEMINI ->
          geminiClient.generateCompletion(
              baseUrl = provider.baseUrl,
              apiKey = apiKey,
              model = activeModel,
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
              model = activeModel,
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
              model = activeModel,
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
