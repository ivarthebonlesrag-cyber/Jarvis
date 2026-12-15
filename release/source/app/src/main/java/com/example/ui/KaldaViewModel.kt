package com.example.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.accessibility.AccessibilityActionPerformer
import com.example.accessibility.AccessibilityActionResult
import com.example.accessibility.AccessibilityBridge
import com.example.accessibility.AccessibilitySnapshot
import com.example.ai.AiModelInfo
import com.example.ai.AiProviderGateway
import com.example.ai.ProviderHealthResult
import com.example.data.local.AiProviderEntity
import com.example.data.local.ConversationEntity
import com.example.data.local.KaldaDatabase
import com.example.data.local.MessageEntity
import com.example.data.local.TaskRunEntity
import com.example.data.local.TaskStepEntity
import com.example.data.prefs.UserPreferences
import com.example.data.prefs.UserPreferencesRepository
import com.example.data.repository.KaldaRepository
import com.example.engine.AutonomousTaskEngine
import com.example.engine.TaskExecutionState
import com.example.overlay.KaldaOverlayService
import com.example.overlay.OverlayRuntimeState
import com.example.permissions.PermissionInspector
import com.example.permissions.PermissionSnapshot
import com.example.security.SecureCredentialVault
import com.example.security.UrlAndHostValidator
import com.example.security.UrlValidationResult
import com.example.voice.VoiceController
import com.example.voice.VoiceUiState
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class PlaygroundState(
    val buttonClicks: Int = 0,
    val textFieldValue: String = "",
    val selectedItem: String = "Item 1",
    val navigationCount: Int = 0,
    val lastAccessibilityLog: String = "Ready for interactive accessibility verification.",
)

data class ModelLoadUiState(
    val isLoading: Boolean = false,
    val models: List<AiModelInfo> = emptyList(),
    val statusMessage: String? = null,
    val isError: Boolean = false,
)

class KaldaViewModel(application: Application) : AndroidViewModel(application) {

  private val appContext: Context = application.applicationContext
  private val db = KaldaDatabase.getInstance(appContext)
  private val vault = SecureCredentialVault(appContext)
  val repository =
      KaldaRepository(db.conversationDao(), db.taskDao(), db.aiProviderDao(), vault)
  private val prefsRepo = UserPreferencesRepository(appContext)
  private val aiGateway = AiProviderGateway(repository)
  private val taskEngine =
      AutonomousTaskEngine(appContext, repository, aiGateway) {
        userPreferences.value.customSystemPrompt
      }
  private val voiceController = VoiceController(appContext)

  val userPreferences: StateFlow<UserPreferences> =
      prefsRepo.preferences.stateIn(
          viewModelScope,
          SharingStarted.WhileSubscribed(5_000),
          UserPreferences(),
      )

  val providers: StateFlow<List<AiProviderEntity>> =
      repository.providers.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

  val conversations: StateFlow<List<ConversationEntity>> =
      repository.conversations.stateIn(
          viewModelScope,
          SharingStarted.WhileSubscribed(5_000),
          emptyList(),
      )

  @OptIn(ExperimentalCoroutinesApi::class)
  val messages: StateFlow<List<MessageEntity>> =
      userPreferences
          .map { it.activeConversationId }
          .flatMapLatest { convId -> repository.observeMessages(convId) }
          .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

  val taskRuns: StateFlow<List<TaskRunEntity>> =
      repository.taskRuns.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

  val taskSteps: StateFlow<List<TaskStepEntity>> =
      repository.allTaskSteps.stateIn(
          viewModelScope,
          SharingStarted.WhileSubscribed(5_000),
          emptyList(),
      )

  val accessibilitySnapshot: StateFlow<AccessibilitySnapshot> = AccessibilityBridge.snapshot
  val taskState: StateFlow<TaskExecutionState> = taskEngine.state
  val voiceState: StateFlow<VoiceUiState> = voiceController.state
  val overlayRunning: StateFlow<Boolean> = OverlayRuntimeState.isRunning
  val overlayStatus: StateFlow<String> = OverlayRuntimeState.lastStatus

  private val _permissions = MutableStateFlow(PermissionInspector.inspect(appContext))
  val permissions: StateFlow<PermissionSnapshot> = _permissions.asStateFlow()

  private val _maskedKeys = MutableStateFlow<Map<String, String>>(emptyMap())
  val maskedKeys: StateFlow<Map<String, String>> = _maskedKeys.asStateFlow()

  private val _providerTestStatus = MutableStateFlow<Map<String, String>>(emptyMap())
  val providerTestStatus: StateFlow<Map<String, String>> = _providerTestStatus.asStateFlow()

  private val _providerModelLoads = MutableStateFlow<Map<String, ModelLoadUiState>>(emptyMap())
  val providerModelLoads: StateFlow<Map<String, ModelLoadUiState>> = _providerModelLoads.asStateFlow()

  private val _streamingDraft = MutableStateFlow<String?>(null)
  val streamingDraft: StateFlow<String?> = _streamingDraft.asStateFlow()

  private val _isBusy = MutableStateFlow(false)
  val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

  private val _statusBanner = MutableStateFlow<String?>(null)
  val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

  private val _playgroundState = MutableStateFlow(PlaygroundState())
  val playgroundState: StateFlow<PlaygroundState> = _playgroundState.asStateFlow()

  init {
    viewModelScope.launch {
      repository.ensureSeededDefaults()
      val recovered = repository.recoverInterruptedTasks()
      if (recovered > 0) {
        _statusBanner.value = "Recovered $recovered interrupted task(s) from previous session."
      }
      refreshMaskedKeys()
    }
    voiceController.initTts()
  }

  fun refreshPermissions() {
    _permissions.value = PermissionInspector.inspect(appContext)
  }

  fun refreshMaskedKeys() {
    viewModelScope.launch {
      val list = repository.getAllProviders()
      val map = mutableMapOf<String, String>()
      list.forEach { provider -> map[provider.id] = repository.getMaskedApiKey(provider.id) }
      _maskedKeys.value = map
    }
  }

  fun clearStatusBanner() {
    _statusBanner.value = null
  }

  fun sendAssistantCommand(rawInput: String, preferredProviderId: String? = null) {
    val clean = rawInput.trim()
    if (clean.isEmpty()) return
    val prefsSnapshot = userPreferences.value
    val convId = prefsSnapshot.activeConversationId
    val allowFallback = prefsSnapshot.autoFallbackEnabled
    val ttsEnabled = prefsSnapshot.voiceTtsEnabled
    val leaderId = prefsSnapshot.leaderProviderId
    val smartRouting = prefsSnapshot.smartSpeedRouting

    viewModelScope.launch {
      _isBusy.value = true
      _streamingDraft.value = null
      repository.appendMessage(convId, role = "user", content = clean)

      try {
        val outcome =
            taskEngine.executeUserCommand(
                command = clean,
                conversationId = convId,
                allowFallback = allowFallback,
                preferredProviderId = preferredProviderId,
                leaderProviderId = leaderId,
                smartSpeedRouting = smartRouting,
                onStreamingReply = { partial -> _streamingDraft.value = partial },
            )
        _streamingDraft.value = null
        val usedFallback = outcome.providerUsed?.contains("Fallback", ignoreCase = true) == true
        val role = if (outcome.status == "FAILED") "error" else "assistant"
        val cleanContent =
            if (outcome.status == "FAILED") {
              FriendlyTextFormatter.formatError(outcome.summary, usedOpenRouterFallback = usedFallback)
            } else {
              FriendlyTextFormatter.formatAssistantReply(outcome.summary)
            }
        val friendlyProvider =
            FriendlyTextFormatter.formatProviderLabel(outcome.providerUsed, fallbackActive = usedFallback)
        repository.appendMessage(
            conversationId = convId,
            role = role,
            content = cleanContent,
            providerUsed = friendlyProvider,
            modelUsed = outcome.modelUsed,
            latencyMs = outcome.latencyMs,
        )
        if (ttsEnabled && outcome.status == "COMPLETED") {
          voiceController.speakIfReady(cleanContent)
        }
      } catch (e: CancellationException) {
        _streamingDraft.value = null
        repository.appendMessage(convId, role = "system", content = "Stopped.")
      } finally {
        _isBusy.value = false
      }
    }
  }

  fun stopActiveTask() {
    taskEngine.cancelCurrentTask()
    _streamingDraft.value = null
    _isBusy.value = false
  }

  fun startVoiceCommand() {
    voiceController.startListening { transcript -> sendAssistantCommand(transcript) }
  }

  fun stopVoiceListening() {
    voiceController.stopListening()
  }

  fun startNewConversation() {
    viewModelScope.launch {
      val activeProvider = providers.value.firstOrNull { it.isDefault } ?: providers.value.firstOrNull()
      val newId =
          repository.createNewConversation(
              title = "Session ${conversations.value.size + 1}",
              providerId = activeProvider?.id ?: "gemini_official",
              modelName = activeProvider?.defaultModel ?: "gemini-2.5-flash",
          )
      prefsRepo.setActiveConversationId(newId)
    }
  }

  fun switchConversation(conversationId: String) {
    viewModelScope.launch { prefsRepo.setActiveConversationId(conversationId) }
  }

  fun deleteTaskRun(id: String) {
    viewModelScope.launch { repository.deleteTaskRun(id) }
  }

  fun clearAllHistory() {
    viewModelScope.launch {
      repository.clearAllTasks()
      repository.clearConversations()
      prefsRepo.setActiveConversationId("default_session")
    }
  }

  fun selectProviderAndModel(providerId: String, modelId: String) {
    viewModelScope.launch {
      repository.updateProviderModel(providerId, modelId)
      repository.setDefaultProvider(providerId)
      prefsRepo.setLeaderProviderId(providerId)
      _statusBanner.value = "Active model: $modelId"
    }
  }

  fun setLeaderProvider(providerId: String) {
    viewModelScope.launch {
      repository.setDefaultProvider(providerId)
      prefsRepo.setLeaderProviderId(providerId)
      val p = repository.getProviderById(providerId)
      _statusBanner.value = "Leader set to ${p?.name ?: providerId}"
    }
  }

  /**
   * Load-System: User enters API key (or uses saved encrypted key), clicks "Load Models",
   * fetches real models from Gemini / OpenRouter / Custom endpoint, and populates unrestricted choices.
   */
  fun loadModelsLive(
      providerId: String,
      providerType: String,
      baseUrl: String,
      enteredApiKey: String,
      customHeader: String,
  ) {
    when (val check = UrlAndHostValidator.validateHttpsEndpoint(baseUrl.trim())) {
      is UrlValidationResult.Invalid -> {
        _providerModelLoads.value =
            _providerModelLoads.value +
                (providerId to ModelLoadUiState(isLoading = false, statusMessage = check.reason, isError = true))
        return
      }
      is UrlValidationResult.Valid -> Unit
    }

    viewModelScope.launch {
      _providerModelLoads.value =
          _providerModelLoads.value +
              (providerId to ModelLoadUiState(isLoading = true, statusMessage = "Loading models from API..."))

      val effectiveKey =
          enteredApiKey.trim().ifEmpty { repository.getApiKey(providerId).orEmpty() }

      if (effectiveKey.isBlank() && providerType == "GEMINI") {
        _providerModelLoads.value =
            _providerModelLoads.value +
                (providerId to
                    ModelLoadUiState(
                        isLoading = false,
                        statusMessage = "Enter your Gemini API key first to load available models.",
                        isError = true,
                    ))
        return@launch
      }

      // Persist key & endpoint right away if user entered them so reload/test works seamlessly
      val existing = repository.getProviderById(providerId)
      if (existing != null) {
        val updatedEntity =
            existing.copy(
                baseUrl = baseUrl.trim(),
                customHeaderName = customHeader.trim().ifBlank { existing.customHeaderName },
            )
        if (enteredApiKey.isNotBlank() || updatedEntity != existing) {
          repository.saveProvider(updatedEntity, enteredApiKey.trim().takeIf { it.isNotEmpty() })
          refreshMaskedKeys()
        }
      }

      val result =
          aiGateway.loadModelsForConfig(
              providerType = providerType,
              baseUrl = baseUrl.trim(),
              apiKey = effectiveKey,
              customHeaderName = customHeader,
          )

      result.onSuccess { list ->
        if (repository.getProviderById(providerId) != null && list.isNotEmpty()) {
          repository.updateProviderAvailableModels(providerId, list.map { it.id })
        }
        val msg =
            if (list.isEmpty()) "Connected, but provider returned 0 models. Enter any model ID manually."
            else "Loaded ${list.size} live models from API. Tap any model below or enter any custom ID."
        _providerModelLoads.value =
            _providerModelLoads.value +
                (providerId to ModelLoadUiState(isLoading = false, models = list, statusMessage = msg, isError = false))
      }
      result.onFailure { err ->
        _providerModelLoads.value =
            _providerModelLoads.value +
                (providerId to
                    ModelLoadUiState(
                        isLoading = false,
                        statusMessage = err.localizedMessage ?: "Failed to load models from endpoint.",
                        isError = true,
                    ))
      }
    }
  }

  /**
   * Direct Save + Test in one flow: tests live completion using the entered or stored key and picked model.
   */
  fun testProviderConfigLive(
      providerId: String,
      name: String,
      providerType: String,
      baseUrl: String,
      model: String,
      enteredApiKey: String,
      customHeader: String,
  ) {
    when (val check = UrlAndHostValidator.validateHttpsEndpoint(baseUrl.trim())) {
      is UrlValidationResult.Invalid -> {
        _providerTestStatus.value = _providerTestStatus.value + (providerId to "Invalid URL: ${check.reason}")
        return
      }
      is UrlValidationResult.Valid -> Unit
    }
    if (model.isBlank()) {
      _providerTestStatus.value = _providerTestStatus.value + (providerId to "Pick or enter a model ID first.")
      return
    }

    viewModelScope.launch {
      _providerTestStatus.value =
          _providerTestStatus.value + (providerId to "Testing $model...")

      val effectiveKey =
          enteredApiKey.trim().ifEmpty { repository.getApiKey(providerId).orEmpty() }

      val tempEntity =
          AiProviderEntity(
              id = providerId,
              name = name.ifBlank { providerType },
              providerType = providerType,
              baseUrl = baseUrl.trim(),
              defaultModel = model.trim(),
              availableModelsCsv = model.trim(),
              enabled = true,
              isDefault = false,
              isFallback = false,
              customHeaderName = customHeader.trim().ifBlank { "Authorization" },
          )

      val result = aiGateway.testConnectionDirect(tempEntity, effectiveKey)
      if (result is ProviderHealthResult.Healthy) {
        val existing = repository.getProviderById(providerId)
        if (existing != null) {
          repository.saveProvider(
              existing.copy(
                  baseUrl = baseUrl.trim(),
                  defaultModel = model.trim(),
                  customHeaderName = customHeader.trim().ifBlank { existing.customHeaderName },
                  isDefault = existing.isDefault,
              ),
              enteredApiKey.trim().takeIf { it.isNotEmpty() },
          )
          repository.updateProviderModel(providerId, model.trim())
          refreshMaskedKeys()
        }
      }
      val msg =
          when (result) {
            is ProviderHealthResult.Healthy ->
                "Connected (${result.latencyMs}ms · ${result.model}): ${result.message}"
            is ProviderHealthResult.Unhealthy -> "Test failed: ${result.message}"
          }
      _providerTestStatus.value = _providerTestStatus.value + (providerId to msg)
    }
  }

  fun saveProviderConfig(
      existingId: String?,
      name: String,
      providerType: String,
      baseUrl: String,
      model: String,
      apiKeyInput: String?,
      customHeader: String,
      enabled: Boolean,
      isDefault: Boolean,
      isFallback: Boolean,
  ): String? {
    val cleanName = name.trim()
    val cleanUrl = baseUrl.trim()
    val cleanModel = model.trim()
    if (cleanName.isEmpty()) return "Provider name is required."
    if (cleanModel.isEmpty()) return "Model ID is required."
    when (val check = UrlAndHostValidator.validateHttpsEndpoint(cleanUrl)) {
      is UrlValidationResult.Invalid -> return check.reason
      is UrlValidationResult.Valid -> Unit
    }

    val id = existingId ?: "custom_${UUID.randomUUID().toString().take(8)}"
    val loadLookupKey = existingId ?: "new_custom"
    viewModelScope.launch {
      val existing = repository.getProviderById(id)
      val loadedModels = _providerModelLoads.value[loadLookupKey]?.models?.map { it.id }.orEmpty()
      val modelsList =
          (listOf(cleanModel) +
                  loadedModels +
                  existing?.availableModelsCsv.orEmpty().split(",").map { it.trim() })
              .filter { it.isNotEmpty() }
              .distinct()
              .joinToString(",")
      repository.saveProvider(
          provider =
              AiProviderEntity(
                  id = id,
                  name = cleanName,
                  providerType = providerType,
                  baseUrl = cleanUrl,
                  defaultModel = cleanModel,
                  availableModelsCsv = modelsList,
                  enabled = enabled,
                  isDefault = isDefault,
                  isFallback = isFallback,
                  customHeaderName = customHeader.trim().ifBlank { "Authorization" },
              ),
          newApiKey = apiKeyInput?.takeIf { it.isNotBlank() },
      )
      refreshMaskedKeys()
      _statusBanner.value = "Saved $cleanName ($cleanModel)."
    }
    return null
  }

  fun setProviderEnabled(id: String, enabled: Boolean) {
    viewModelScope.launch { repository.setProviderEnabled(id, enabled) }
  }

  fun setDefaultProvider(id: String) {
    viewModelScope.launch { repository.setDefaultProvider(id) }
  }

  fun setFallbackProvider(id: String) {
    viewModelScope.launch { repository.setFallbackProvider(id) }
  }

  fun deleteProvider(id: String) {
    viewModelScope.launch {
      repository.deleteProvider(id)
      refreshMaskedKeys()
    }
  }

  fun setDarkTheme(enabled: Boolean) {
    viewModelScope.launch { prefsRepo.setDarkTheme(enabled) }
  }

  fun setOverlayOpacity(opacity: Float) {
    viewModelScope.launch { prefsRepo.setOverlayOpacity(opacity) }
  }

  fun setOverlayBubbleSizeDp(sizeDp: Int) {
    viewModelScope.launch { prefsRepo.setOverlayBubbleSizeDp(sizeDp) }
  }

  fun setOverlaySnapToEdge(enabled: Boolean) {
    viewModelScope.launch { prefsRepo.setOverlaySnapToEdge(enabled) }
  }

  fun setVoiceTtsEnabled(enabled: Boolean) {
    viewModelScope.launch { prefsRepo.setVoiceTtsEnabled(enabled) }
  }

  fun setAutoFallbackEnabled(enabled: Boolean) {
    viewModelScope.launch { prefsRepo.setAutoFallbackEnabled(enabled) }
  }

  fun setSmartSpeedRouting(enabled: Boolean) {
    viewModelScope.launch { prefsRepo.setSmartSpeedRouting(enabled) }
  }

  fun setCustomSystemPrompt(prompt: String) {
    viewModelScope.launch {
      prefsRepo.setCustomSystemPrompt(prompt)
      _statusBanner.value = "Saved API & assistant customisation."
    }
  }

  fun toggleOverlayService(): Boolean {
    refreshPermissions()
    if (!permissions.value.overlayGranted) {
      _statusBanner.value = "Grant 'Display over other apps' permission to launch the floating assistant."
      return false
    }
    if (overlayRunning.value) {
      KaldaOverlayService.stop(appContext)
    } else {
      KaldaOverlayService.start(appContext)
    }
    return true
  }

  fun onPlaygroundButtonTap() {
    val prev = _playgroundState.value
    _playgroundState.value =
        prev.copy(
            buttonClicks = prev.buttonClicks + 1,
            lastAccessibilityLog = "Button clicked (total taps: ${prev.buttonClicks + 1})",
        )
  }

  fun onPlaygroundTextChange(value: String) {
    _playgroundState.value =
        _playgroundState.value.copy(
            textFieldValue = value,
            lastAccessibilityLog = "Text updated (${value.length} chars)",
        )
  }

  fun onPlaygroundSelectItem(item: String) {
    _playgroundState.value =
        _playgroundState.value.copy(
            selectedItem = item,
            lastAccessibilityLog = "Selected $item",
        )
  }

  fun onPlaygroundNavTrigger() {
    val prev = _playgroundState.value
    _playgroundState.value =
        prev.copy(
            navigationCount = prev.navigationCount + 1,
            lastAccessibilityLog = "Navigation event triggered (#${prev.navigationCount + 1})",
        )
  }

  fun runPlaygroundAutomationSelfTest() {
    val localPerformer =
        object : AccessibilityActionPerformer {
          override suspend fun clickElement(query: String): AccessibilityActionResult {
            onPlaygroundButtonTap()
            return AccessibilityActionResult.Success("Playground clicked '$query'")
          }

          override suspend fun longClickElement(query: String) =
              AccessibilityActionResult.Success("Playground long-clicked '$query'")

          override suspend fun inputText(targetQuery: String, text: String): AccessibilityActionResult {
            onPlaygroundTextChange(text)
            return AccessibilityActionResult.Success("Playground entered '$text'")
          }

          override suspend fun scroll(direction: String) =
              AccessibilityActionResult.Success("Playground scrolled $direction")

          override suspend fun swipe(direction: String) =
              AccessibilityActionResult.Success("Playground swiped $direction")

          override suspend fun goBack(): AccessibilityActionResult {
            onPlaygroundNavTrigger()
            return AccessibilityActionResult.Success("Playground navigation back")
          }

          override suspend fun goHome() = AccessibilityActionResult.Success("Playground home")

          override suspend fun openApp(appNameOrPackage: String) =
              AccessibilityActionResult.Success("Playground openApp $appNameOrPackage")

          override suspend fun openUrl(httpsUrl: String) =
              AccessibilityActionResult.Success("Playground openUrl $httpsUrl")

          override suspend fun readScreen(): AccessibilitySnapshot = AccessibilityBridge.snapshot.value
        }

    viewModelScope.launch {
      taskEngine.executeUserCommand(
          command = "click Trigger Action",
          conversationId = userPreferences.value.activeConversationId,
          allowFallback = false,
          performerOverride = localPerformer,
      )
    }
  }

  override fun onCleared() {
    super.onCleared()
    voiceController.destroy()
  }
}
