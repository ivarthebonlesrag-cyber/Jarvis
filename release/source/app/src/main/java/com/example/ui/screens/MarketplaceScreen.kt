package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.ai.AiModelInfo
import com.example.data.local.AiProviderEntity
import com.example.ui.FriendlyTextFormatter
import com.example.ui.ModelLoadUiState
import com.example.ui.theme.KALDA_TRANSITION_MS
import com.example.ui.theme.LocalKaldaColors

@Composable
fun MarketplaceScreen(
    providers: List<AiProviderEntity>,
    leaderProviderId: String,
    maskedKeys: Map<String, String>,
    testStatuses: Map<String, String>,
    modelLoadStates: Map<String, ModelLoadUiState>,
    customSystemPrompt: String,
    onSaveCustomPrompt: (String) -> Unit,
    onLoadModels: (providerId: String, type: String, baseUrl: String, enteredKey: String, customHeader: String) -> Unit,
    onTestConfig: (providerId: String, name: String, type: String, baseUrl: String, model: String, enteredKey: String, customHeader: String) -> Unit,
    onSaveProvider:
        (
            existingId: String?,
            name: String,
            type: String,
            baseUrl: String,
            model: String,
            apiKey: String?,
            customHeader: String,
            enabled: Boolean,
            isDefault: Boolean,
            isFallback: Boolean,
        ) -> String?,
    onToggleEnabled: (String, Boolean) -> Unit,
    onSetLeader: (String) -> Unit,
    onSetFallback: (String) -> Unit,
    onDeleteProvider: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
  var selectedProviderId by rememberSaveable { mutableStateOf("gemini_official") }
  var creatingNewCustom by rememberSaveable { mutableStateOf(false) }

  val selectedEntity =
      if (creatingNewCustom) null
      else providers.firstOrNull { it.id == selectedProviderId } ?: providers.firstOrNull()

  val activeKeyId = selectedEntity?.id ?: "new_custom"
  var nameInput by remember(activeKeyId) { mutableStateOf(selectedEntity?.name ?: "") }
  var editableType by remember(activeKeyId) {
    mutableStateOf(if (creatingNewCustom) "CUSTOM" else (selectedEntity?.providerType ?: "CUSTOM"))
  }
  var baseUrlInput by remember(activeKeyId) {
    mutableStateOf(selectedEntity?.baseUrl ?: "https://api.openai.com/v1")
  }
  var modelInput by remember(activeKeyId) {
    mutableStateOf(selectedEntity?.defaultModel ?: "gpt-4o-mini")
  }
  var apiKeyInput by remember(activeKeyId) { mutableStateOf("") }
  var showKey by remember { mutableStateOf(false) }
  var showCustomisePanel by remember(activeKeyId) { mutableStateOf(creatingNewCustom) }
  var customHeaderInput by remember(activeKeyId) {
    mutableStateOf(selectedEntity?.customHeaderName ?: "Authorization")
  }
  var customPromptInput by remember(customSystemPrompt) { mutableStateOf(customSystemPrompt) }
  var modelSearch by remember(activeKeyId) { mutableStateOf("") }
  var validationError by remember(activeKeyId) { mutableStateOf<String?>(null) }
  var customSaveMessage by remember(activeKeyId) { mutableStateOf<String?>(null) }
  var pendingSelectByName by remember { mutableStateOf<String?>(null) }

  LaunchedEffect(providers, pendingSelectByName) {
    val target = pendingSelectByName
    if (!target.isNullOrBlank()) {
      val matched = providers.lastOrNull { it.name == target }
      if (matched != null) {
        selectedProviderId = matched.id
        creatingNewCustom = false
        pendingSelectByName = null
      }
    }
  }

  LaunchedEffect(selectedEntity?.id, selectedEntity?.defaultModel) {
    if (selectedEntity != null && !creatingNewCustom) {
      modelInput = selectedEntity.defaultModel
    }
  }

  val providerType = editableType
  val loadState = modelLoadStates[activeKeyId] ?: ModelLoadUiState()
  val testStatus = testStatuses[activeKeyId]
  val masked = if (selectedEntity != null) maskedKeys[selectedEntity.id] ?: "Not configured" else "Not configured"

  val resolvedChatEndpoint =
      remember(providerType, baseUrlInput, modelInput) {
        val cleanBase = baseUrlInput.trim().trimEnd('/')
        val cleanModel = modelInput.trim().ifBlank { "{model}" }
        when (providerType) {
          "GEMINI" -> {
            val v1Base = if (cleanBase.contains("/v1beta") || cleanBase.contains("/v1")) cleanBase else "$cleanBase/v1beta"
            "$v1Base/models/$cleanModel:generateContent"
          }
          else -> "$cleanBase/chat/completions"
        }
      }

  val resolvedAuthPreview =
      when (providerType) {
        "GEMINI" -> "${customHeaderInput.ifBlank { "x-goog-api-key" }}: <your-key>"
        else -> {
          val hdr = customHeaderInput.ifBlank { "Authorization" }
          if (hdr.equals("Authorization", ignoreCase = true)) "Authorization: Bearer <your-key>"
          else "$hdr: <your-key>"
        }
      }

  val loadedList: List<AiModelInfo> =
      if (loadState.models.isNotEmpty()) {
        loadState.models
      } else {
        selectedEntity?.availableModelsCsv
            .orEmpty()
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { AiModelInfo(it, it) }
      }

  val filteredModels =
      loadedList.filter { info ->
        modelSearch.isBlank() ||
            info.id.contains(modelSearch, ignoreCase = true) ||
            info.displayName.contains(modelSearch, ignoreCase = true)
      }

  LazyColumn(
      modifier = modifier.fillMaxSize().testTag("marketplace_list"),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    item {
      Column(
          modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        val leaderName = providers.firstOrNull { it.id == leaderProviderId }?.name ?: "Google Gemini"
        Text(text = "API Keys", style = MaterialTheme.typography.headlineSmall)
        Text(
            text = "Leader: $leaderName · Key entry order never overrides Leader",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("leader_status_text"),
        )

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
          providers.forEach { p ->
            val isLeader = p.id == leaderProviderId
            val isHelper = !isLeader && (p.isFallback || p.id == "openrouter_official")
            val roleLabel =
                when {
                  isLeader -> "${p.name} · Leader"
                  isHelper -> "${p.name} · Helper"
                  else -> p.name
                }
            FilterChip(
                selected = !creatingNewCustom && selectedEntity?.id == p.id,
                onClick = {
                  creatingNewCustom = false
                  selectedProviderId = p.id
                },
                shape = RoundedCornerShape(16.dp),
                label = { Text(roleLabel) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("provider_chip_${p.id}"),
            )
          }
          OutlinedButton(
              onClick = { creatingNewCustom = true },
              shape = RoundedCornerShape(16.dp),
              modifier = Modifier.heightIn(min = 48.dp).testTag("add_provider_button"),
          ) {
            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(" Custom API")
          }
        }
      }
    }

    // Provider Key & Routing Card
    item {
      val isLeader = selectedEntity?.id == leaderProviderId
      val isHelper =
          selectedEntity != null &&
              !isLeader &&
              (selectedEntity.isFallback || selectedEntity.id == "openrouter_official")
      KaldaSectionCard(modifier = Modifier.widthIn(max = 760.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Column(
              modifier = Modifier.weight(1f),
              verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(
                  text = if (creatingNewCustom) "New Custom API" else selectedEntity?.name ?: "Provider",
                  style = MaterialTheme.typography.titleMedium,
              )
              if (isLeader || isHelper) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border =
                        BorderStroke(
                            1.dp,
                            if (isLeader) MaterialTheme.colorScheme.primary
                            else LocalKaldaColors.current.subtleBorder,
                        ),
                ) {
                  Text(
                      text = if (isLeader) "Leader" else "Helper",
                      style = MaterialTheme.typography.labelSmall,
                      color =
                          if (isLeader) MaterialTheme.colorScheme.primary
                          else MaterialTheme.colorScheme.onSurfaceVariant,
                      modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                  )
                }
              }
            }
            StatusDotText(
                label = "Keystore",
                active = masked != "Not configured",
                activeText = masked,
                inactiveText = "No key saved",
            )
          }
          if (selectedEntity != null) {
            Switch(
                checked = selectedEntity.enabled,
                onCheckedChange = { onToggleEnabled(selectedEntity.id, it) },
                modifier = Modifier.testTag("provider_toggle_${selectedEntity.id}"),
            )
          }
        }

        if (creatingNewCustom) {
          OutlinedTextField(
              value = nameInput,
              onValueChange = { nameInput = it },
              label = { Text("Provider Name") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("dialog_provider_name"),
          )
        }

        OutlinedTextField(
            value = apiKeyInput,
            onValueChange = { apiKeyInput = it },
            label = {
              Text(
                  if (masked == "Not configured") "Enter API Key"
                  else "API Key (leave blank to keep saved)"
              )
            },
            singleLine = true,
            visualTransformation =
                if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
              IconButton(
                  onClick = { showKey = !showKey },
                  modifier = Modifier.size(48.dp),
              ) {
                Icon(
                    imageVector =
                        if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    contentDescription = "Toggle key visibility",
                )
              }
            },
            modifier = Modifier.fillMaxWidth().testTag("provider_key_input"),
        )

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, LocalKaldaColors.current.subtleBorder),
            modifier = Modifier.fillMaxWidth().testTag("api_endpoint_info"),
        ) {
          Column(
              modifier = Modifier.padding(12.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Text(
                text = "API Request Location ($providerType)",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = "Endpoint: $resolvedChatEndpoint",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Auth Header: $resolvedAuthPreview",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedButton(
              onClick = { showCustomisePanel = !showCustomisePanel },
              shape = RoundedCornerShape(16.dp),
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("customise_api_button"),
          ) {
            Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(if (showCustomisePanel) "  Hide" else "  Customise")
          }
          OutlinedButton(
              onClick = {
                val targetName = nameInput.ifBlank { selectedEntity?.name ?: "Custom Provider" }
                val err =
                    onSaveProvider(
                        selectedEntity?.id,
                        targetName,
                        providerType,
                        baseUrlInput,
                        modelInput,
                        apiKeyInput.takeIf { it.isNotBlank() },
                        customHeaderInput,
                        selectedEntity?.enabled ?: true,
                        selectedEntity?.isDefault ?: false,
                        selectedEntity?.isFallback ?: false,
                    )
                validationError = err?.let { FriendlyTextFormatter.formatError(it) }
                if (err == null) {
                  onSaveCustomPrompt(customPromptInput)
                  customSaveMessage = "Saved API key & routing for $targetName."
                  if (creatingNewCustom) pendingSelectByName = targetName
                }
              },
              shape = RoundedCornerShape(16.dp),
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("save_key_no_test_button"),
          ) {
            Text("Save Key (No Test)")
          }
        }

        AnimatedVisibility(
            visible = showCustomisePanel || creatingNewCustom,
            enter = fadeIn(tween(KALDA_TRANSITION_MS)) + expandVertically(tween(KALDA_TRANSITION_MS)),
            exit = fadeOut(tween(KALDA_TRANSITION_MS)) + shrinkVertically(tween(KALDA_TRANSITION_MS)),
        ) {
          Column(
              modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("api_customise_panel"),
              verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
                text = "Customise API Routing & Instructions",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "Protocol Format",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              listOf(
                      "GEMINI" to "Gemini Format",
                      "OPENROUTER" to "OpenRouter Format",
                      "CUSTOM" to "OpenAI Format",
                  )
                  .forEach { (typeKey, label) ->
                    FilterChip(
                        selected = editableType == typeKey,
                        onClick = {
                          editableType = typeKey
                          when (typeKey) {
                            "GEMINI" -> {
                              if (creatingNewCustom || baseUrlInput.isBlank()) {
                                baseUrlInput = "https://generativelanguage.googleapis.com/v1beta"
                              }
                              customHeaderInput = "x-goog-api-key"
                              if (modelInput == "gpt-4o-mini") modelInput = "gemini-2.5-flash"
                            }
                            "OPENROUTER" -> {
                              if (creatingNewCustom || baseUrlInput.isBlank()) {
                                baseUrlInput = "https://openrouter.ai/api/v1"
                              }
                              customHeaderInput = "Authorization"
                              if (modelInput == "gemini-2.5-flash") modelInput = "google/gemini-2.5-flash"
                            }
                            else -> {
                              if (creatingNewCustom || baseUrlInput.isBlank()) {
                                baseUrlInput = "https://api.openai.com/v1"
                              }
                              customHeaderInput = "Authorization"
                            }
                          }
                        },
                        shape = RoundedCornerShape(16.dp),
                        label = { Text(label) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("custom_type_$typeKey"),
                    )
                  }
            }

            OutlinedTextField(
                value = baseUrlInput,
                onValueChange = { baseUrlInput = it },
                label = { Text("HTTPS Base URL (Where API Connects)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("provider_url_input"),
            )

            OutlinedTextField(
                value = customHeaderInput,
                onValueChange = { customHeaderInput = it },
                label = { Text("Auth Header Name (x-goog-api-key or Authorization)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("provider_header_input"),
            )

            OutlinedTextField(
                value = customPromptInput,
                onValueChange = { customPromptInput = it },
                label = { Text("Custom AI Instructions (optional behavior)") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth().testTag("custom_system_prompt_input"),
            )

            Button(
                onClick = {
                  val targetName = nameInput.ifBlank { selectedEntity?.name ?: "Custom Provider" }
                  val err =
                      onSaveProvider(
                          selectedEntity?.id,
                          targetName,
                          providerType,
                          baseUrlInput,
                          modelInput,
                          apiKeyInput.takeIf { it.isNotBlank() },
                          customHeaderInput,
                          selectedEntity?.enabled ?: true,
                          selectedEntity?.isDefault ?: false,
                          selectedEntity?.isFallback ?: false,
                      )
                  validationError = err?.let { FriendlyTextFormatter.formatError(it) }
                  if (err == null) {
                    onSaveCustomPrompt(customPromptInput)
                    customSaveMessage = "Saved custom routing & instructions."
                    if (creatingNewCustom) pendingSelectByName = targetName
                  }
                },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("save_customise_button"),
            ) {
              Text("Save Customisation (No Test)")
            }
          }
        }

        if (!customSaveMessage.isNullOrBlank()) {
          Text(
              text = customSaveMessage.orEmpty(),
              style = MaterialTheme.typography.bodySmall,
              color = LocalKaldaColors.current.success,
              modifier = Modifier.testTag("custom_save_status"),
          )
        }

        Button(
            onClick = {
              onLoadModels(
                  activeKeyId,
                  providerType,
                  baseUrlInput,
                  apiKeyInput,
                  customHeaderInput,
              )
            },
            enabled = !loadState.isLoading,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("load_models_button"),
        ) {
          if (loadState.isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary,
            )
            Text("  Loading Models...")
          } else {
            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Text("  Load Models from API")
          }
        }

        if (!loadState.statusMessage.isNullOrBlank()) {
          val cleanMsg =
              if (loadState.isError) FriendlyTextFormatter.formatError(loadState.statusMessage)
              else loadState.statusMessage
          Text(
              text = cleanMsg,
              style = MaterialTheme.typography.bodySmall,
              color =
                  if (loadState.isError) LocalKaldaColors.current.error
                  else LocalKaldaColors.current.success,
              modifier = Modifier.testTag("load_models_status"),
          )
        }
      }
    }

    // Model Selection & Test Key Card
    item {
      KaldaSectionCard(modifier = Modifier.widthIn(max = 760.dp)) {
        Text(
            text = "Model & Key Verification",
            style = MaterialTheme.typography.titleMedium,
        )
        OutlinedTextField(
            value = modelInput,
            onValueChange = { modelInput = it },
            label = { Text("Active Model ID (pick below or type any model)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("provider_model_input"),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Button(
              onClick = {
                val targetName = nameInput.ifBlank { selectedEntity?.name ?: "Custom Provider" }
                val err =
                    onSaveProvider(
                        selectedEntity?.id,
                        targetName,
                        providerType,
                        baseUrlInput,
                        modelInput,
                        apiKeyInput.takeIf { it.isNotBlank() },
                        customHeaderInput,
                        selectedEntity?.enabled ?: true,
                        selectedEntity?.isDefault ?: false,
                        selectedEntity?.isFallback ?: false,
                    )
                validationError = err?.let { FriendlyTextFormatter.formatError(it) }
                if (err == null && creatingNewCustom) {
                  pendingSelectByName = targetName
                } else if (err == null) {
                  creatingNewCustom = false
                }
              },
              shape = RoundedCornerShape(16.dp),
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("save_provider_button"),
          ) {
            Text("Save Key & Model")
          }
          OutlinedButton(
              onClick = {
                onTestConfig(
                    activeKeyId,
                    nameInput.ifBlank { selectedEntity?.name ?: providerType },
                    providerType,
                    baseUrlInput,
                    modelInput,
                    apiKeyInput,
                    customHeaderInput,
                )
              },
              shape = RoundedCornerShape(16.dp),
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("test_model_button"),
          ) {
            Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
            Text("  Test Key")
          }
        }

        if (!validationError.isNullOrBlank()) {
          Text(
              text = validationError.orEmpty(),
              style = MaterialTheme.typography.bodySmall,
              color = LocalKaldaColors.current.error,
          )
        }

        if (!testStatus.isNullOrBlank()) {
          val isConnected = testStatus.startsWith("Connected")
          val displayStatus =
              if (isConnected) testStatus else FriendlyTextFormatter.formatError(testStatus)
          Surface(
              shape = RoundedCornerShape(16.dp),
              color = MaterialTheme.colorScheme.surfaceContainerHigh,
              border =
                  BorderStroke(
                      1.dp,
                      if (isConnected) LocalKaldaColors.current.success
                      else LocalKaldaColors.current.error,
                  ),
              modifier = Modifier.fillMaxWidth().testTag("provider_test_result"),
          ) {
            Text(
                text = displayStatus,
                style = MaterialTheme.typography.bodySmall,
                color =
                    if (isConnected) LocalKaldaColors.current.success
                    else LocalKaldaColors.current.error,
                modifier = Modifier.padding(12.dp),
            )
          }
        }

        if (selectedEntity != null) {
          val isCurrentLeader = selectedEntity.id == leaderProviderId
          Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
          ) {
            TextButton(
                onClick = { onSetLeader(selectedEntity.id) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("set_leader_${selectedEntity.id}"),
            ) {
              Text(if (isCurrentLeader) "Leader (Active)" else "Set as Leader")
            }
            TextButton(
                onClick = { onSetFallback(selectedEntity.id) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("set_fallback_${selectedEntity.id}"),
            ) {
              Text(if (selectedEntity.isFallback) "Helper (Active)" else "Set as Helper")
            }
            if (selectedEntity.id.startsWith("custom_")) {
              IconButton(
                  onClick = {
                    onDeleteProvider(selectedEntity.id)
                    selectedProviderId = "gemini_official"
                  },
                  modifier = Modifier.size(48.dp).testTag("delete_provider_${selectedEntity.id}"),
              ) {
                Icon(Icons.Outlined.Delete, contentDescription = "Delete custom provider")
              }
            }
          }
        }
      }
    }

    // Loaded Models Catalog
    if (loadedList.isNotEmpty()) {
      item {
        Column(
            modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
              text = "Available Models (${filteredModels.size})",
              style = MaterialTheme.typography.titleSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          OutlinedTextField(
              value = modelSearch,
              onValueChange = { modelSearch = it },
              placeholder = { Text("Filter loaded models (e.g. flash, pro, claude)...") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("model_search_input"),
          )
        }
      }

      items(filteredModels.distinctBy { it.id }, key = { it.id }) { item ->
        val isPicked = modelInput.equals(item.id, ignoreCase = true)
        Surface(
            modifier =
                Modifier.fillMaxWidth()
                    .widthIn(max = 760.dp)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable {
                      modelInput = item.id
                      if (selectedEntity != null && !creatingNewCustom) {
                        onSaveProvider(
                            selectedEntity.id,
                            selectedEntity.name,
                            selectedEntity.providerType,
                            baseUrlInput,
                            item.id,
                            apiKeyInput.takeIf { it.isNotBlank() },
                            customHeaderInput,
                            selectedEntity.enabled,
                            selectedEntity.isDefault,
                            selectedEntity.isFallback,
                        )
                      }
                    }
                    .testTag("loaded_model_${item.id}"),
            shape = RoundedCornerShape(16.dp),
            color =
                if (isPicked) MaterialTheme.colorScheme.surfaceContainerHigh
                else MaterialTheme.colorScheme.surfaceContainer,
            border =
                BorderStroke(
                    1.dp,
                    if (isPicked) MaterialTheme.colorScheme.primary
                    else LocalKaldaColors.current.subtleBorder,
                ),
        ) {
          Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(text = item.id, style = MaterialTheme.typography.bodyMedium)
              if (item.displayName != item.id) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
            if (isPicked) {
              Icon(
                  imageVector = Icons.Outlined.Check,
                  contentDescription = "Selected model",
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(18.dp),
              )
            }
          }
        }
      }
      item { HorizontalDivider(color = LocalKaldaColors.current.subtleBorder) }
    }
  }
}
