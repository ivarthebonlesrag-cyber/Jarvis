package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import com.example.ui.ModelLoadUiState
import com.example.ui.theme.LocalKaldaColors

@Composable
fun MarketplaceScreen(
    providers: List<AiProviderEntity>,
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
      verticalArrangement = Arrangement.spacedBy(12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    item {
      Column(
          modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(text = "API & Models", style = MaterialTheme.typography.headlineSmall)
        Text(
            text = "Plug in any API key · Customise endpoint & instructions without testing · Load all models",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Provider Selector Row (Gemini, OpenRouter, Custom, + Add)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
          providers.forEach { p ->
            FilterChip(
                selected = !creatingNewCustom && selectedEntity?.id == p.id,
                onClick = {
                  creatingNewCustom = false
                  selectedProviderId = p.id
                },
                label = {
                  Text(if (p.isDefault) "${p.name} (Active)" else p.name)
                },
                modifier = Modifier.heightIn(min = 48.dp).testTag("provider_chip_${p.id}"),
            )
          }
          OutlinedButton(
              onClick = { creatingNewCustom = true },
              modifier = Modifier.heightIn(min = 48.dp).testTag("add_provider_button"),
          ) {
            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(" Custom API")
          }
        }
      }
    }

    // Step 1 & 2: API Key, Endpoint Routing Clarity, Customise Panel & Load Models
    item {
      KaldaSectionCard(modifier = Modifier.widthIn(max = 760.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (creatingNewCustom) "New Custom API" else selectedEntity?.name ?: "Provider",
                style = MaterialTheme.typography.titleMedium,
            )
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
                  else "API Key (leave blank to use saved)"
              )
            },
            singleLine = true,
            visualTransformation =
                if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
              IconButton(onClick = { showKey = !showKey }) {
                Icon(
                    imageVector =
                        if (showKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    contentDescription = "Toggle key visibility",
                )
              }
            },
            modifier = Modifier.fillMaxWidth().testTag("provider_key_input"),
        )

        // Clear endpoint & header location badge so API routing is always explicit
        Surface(
            shape = RoundedCornerShape(12.dp),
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

        // Plug-in Actions Row: Customise + Save Key (No Test Required)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedButton(
              onClick = { showCustomisePanel = !showCustomisePanel },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("customise_api_button"),
          ) {
            Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(if (showCustomisePanel) "  Hide Customise" else "  Customise")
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
                        true,
                        selectedEntity?.isFallback ?: false,
                    )
                validationError = err
                if (err == null) {
                  onSaveCustomPrompt(customPromptInput)
                  customSaveMessage = "Saved API key & routing for $targetName (without running Test)."
                  if (creatingNewCustom) pendingSelectByName = targetName
                }
              },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("save_key_no_test_button"),
          ) {
            Text("Save Key (No Test)")
          }
        }

        AnimatedVisibility(visible = showCustomisePanel || creatingNewCustom) {
          Column(
              modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("api_customise_panel"),
              verticalArrangement = Arrangement.spacedBy(10.dp),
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
                label = { Text("Custom AI Instructions (optional behavior / preferred apps)") },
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
                          true,
                          selectedEntity?.isFallback ?: false,
                      )
                  validationError = err
                  if (err == null) {
                    onSaveCustomPrompt(customPromptInput)
                    customSaveMessage = "Saved custom endpoint, header & AI instructions (no Test needed)."
                    if (creatingNewCustom) pendingSelectByName = targetName
                  }
                },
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
          Text(
              text = loadState.statusMessage,
              style = MaterialTheme.typography.bodySmall,
              color =
                  if (loadState.isError) LocalKaldaColors.current.error
                  else LocalKaldaColors.current.success,
              modifier = Modifier.testTag("load_models_status"),
          )
        }
      }
    }

    // Step 3 & 4: Pick Any Model (Unrestricted) + Save & Optional Live Test
    item {
      KaldaSectionCard(modifier = Modifier.widthIn(max = 760.dp)) {
        Text(
            text = "Model Choice & Optional Test",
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
                        true,
                        selectedEntity?.isFallback ?: false,
                    )
                validationError = err
                if (err == null && creatingNewCustom) {
                  pendingSelectByName = targetName
                } else if (err == null) {
                  creatingNewCustom = false
                }
              },
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("save_provider_button"),
          ) {
            Text("Save & Set Active")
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
              modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("test_model_button"),
          ) {
            Text("Test Model")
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
          Surface(
              shape = RoundedCornerShape(12.dp),
              color = MaterialTheme.colorScheme.surfaceContainerHigh,
              border =
                  BorderStroke(
                      1.dp,
                      if (testStatus.startsWith("Connected")) LocalKaldaColors.current.success
                      else LocalKaldaColors.current.subtleBorder,
                  ),
              modifier = Modifier.fillMaxWidth().testTag("provider_test_result"),
          ) {
            Text(
                text = testStatus,
                style = MaterialTheme.typography.bodySmall,
                color =
                    if (testStatus.startsWith("Connected")) LocalKaldaColors.current.success
                    else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(12.dp),
            )
          }
        }

        if (selectedEntity != null) {
          Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
          ) {
            TextButton(
                onClick = { onSetFallback(selectedEntity.id) },
                modifier = Modifier.testTag("set_fallback_${selectedEntity.id}"),
            ) {
              Text(if (selectedEntity.isFallback) "Fallback Provider ✓" else "Set as Fallback")
            }
            if (selectedEntity.id.startsWith("custom_")) {
              IconButton(
                  onClick = {
                    onDeleteProvider(selectedEntity.id)
                    selectedProviderId = "gemini_official"
                  },
                  modifier = Modifier.testTag("delete_provider_${selectedEntity.id}"),
              ) {
                Icon(Icons.Outlined.Delete, contentDescription = "Delete custom provider")
              }
            }
          }
        }
      }
    }

    // Searchable Loaded Models Catalog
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
              placeholder = { Text("Filter loaded models (e.g. flash, pro, claude, llama)...") },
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
                    .clip(RoundedCornerShape(12.dp))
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
                            true,
                            selectedEntity.isFallback,
                        )
                      }
                    }
                    .testTag("loaded_model_${item.id}"),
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
              modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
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
