package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.ai.AiModelInfo
import com.example.data.local.AiProviderEntity
import com.example.ui.theme.LocalKaldaColors

@Composable
fun MarketplaceScreen(
    providers: List<AiProviderEntity>,
    maskedKeys: Map<String, String>,
    testStatuses: Map<String, String>,
    remoteModels: Map<String, List<AiModelInfo>>,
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
    onSetDefault: (String) -> Unit,
    onSetFallback: (String) -> Unit,
    onDeleteProvider: (String) -> Unit,
    onTestConnection: (String) -> Unit,
    onFetchModels: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
  var editingProvider by remember { mutableStateOf<AiProviderEntity?>(null) }
  var showCreateDialog by remember { mutableStateOf(false) }

  LazyColumn(
      modifier = modifier.fillMaxSize(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    item {
      Column(
          modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "API Marketplace",
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = "Keys are encrypted in Android Keystore and never logged.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Button(
              onClick = { showCreateDialog = true },
              modifier = Modifier.heightIn(min = 48.dp).testTag("add_provider_button"),
          ) {
            Icon(Icons.Outlined.Add, contentDescription = null)
            Text(" Add API")
          }
        }
      }
    }

    if (providers.isEmpty()) {
      item {
        KaldaEmptyState(
            icon = Icons.Outlined.Hub,
            title = "No AI providers",
            subtitle = "Add Gemini, OpenRouter, or a custom HTTPS endpoint.",
        )
      }
    } else {
      items(providers, key = { it.id }) { provider ->
        val masked = maskedKeys[provider.id] ?: "Not configured"
        val testStatus = testStatuses[provider.id]
        KaldaSectionCard(modifier = Modifier.widthIn(max = 760.dp)) {
          Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(text = provider.name, style = MaterialTheme.typography.titleMedium)
              Text(
                  text = "${provider.providerType} · ${provider.defaultModel}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Switch(
                checked = provider.enabled,
                onCheckedChange = { onToggleEnabled(provider.id, it) },
                modifier = Modifier.testTag("provider_toggle_${provider.id}"),
            )
          }

          StatusDotText(
              label = "Credential",
              active = masked != "Not configured",
              activeText = masked,
              inactiveText = "Not configured",
          )
          Text(
              text = provider.baseUrl,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          val roleLine =
              buildList {
                    if (provider.isDefault) add("Primary Default")
                    if (provider.isFallback) add("Fallback")
                  }
                  .joinToString(" · ")
          if (roleLine.isNotEmpty()) {
            Text(
                text = roleLine,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
          }

          if (!testStatus.isNullOrBlank()) {
            Text(
                text = testStatus,
                style = MaterialTheme.typography.bodySmall,
                color =
                    if (testStatus.startsWith("Connected")) LocalKaldaColors.current.success
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("provider_test_result_${provider.id}"),
            )
          }

          Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedButton(
                onClick = { editingProvider = provider },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("edit_provider_${provider.id}"),
            ) {
              Icon(Icons.Outlined.Edit, contentDescription = null)
              Text(" Configure")
            }
            OutlinedButton(
                onClick = { onTestConnection(provider.id) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("test_provider_${provider.id}"),
            ) {
              Text("Test")
            }
            if (provider.id.startsWith("custom_")) {
              IconButton(
                  onClick = { onDeleteProvider(provider.id) },
                  modifier = Modifier.testTag("delete_provider_${provider.id}"),
              ) {
                Icon(Icons.Outlined.Delete, contentDescription = "Delete provider")
              }
            }
          }

          Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            if (!provider.isDefault) {
              TextButton(
                  onClick = { onSetDefault(provider.id) },
                  modifier = Modifier.testTag("set_default_${provider.id}"),
              ) {
                Text("Set Primary")
              }
            }
            if (!provider.isFallback) {
              TextButton(
                  onClick = { onSetFallback(provider.id) },
                  modifier = Modifier.testTag("set_fallback_${provider.id}"),
              ) {
                Text("Set Fallback")
              }
            }
            if (provider.providerType == "OPENROUTER" || provider.providerType == "CUSTOM") {
              TextButton(
                  onClick = { onFetchModels(provider.id) },
                  modifier = Modifier.testTag("fetch_models_${provider.id}"),
              ) {
                Text("List Models")
              }
            }
          }
        }
      }
    }
  }

  val activeTarget = editingProvider
  if (activeTarget != null || showCreateDialog) {
    ProviderConfigOverlay(
        existing = activeTarget,
        remoteModels = activeTarget?.let { remoteModels[it.id] }.orEmpty(),
        onDismiss = {
          editingProvider = null
          showCreateDialog = false
        },
        onSave = { name, type, url, model, key, header, enabled, isDef, isFall ->
          val err =
              onSaveProvider(
                  activeTarget?.id,
                  name,
                  type,
                  url,
                  model,
                  key,
                  header,
                  enabled,
                  isDef,
                  isFall,
              )
          if (err == null) {
            editingProvider = null
            showCreateDialog = false
          }
          err
        },
    )
  }
}

@Composable
private fun ProviderConfigOverlay(
    existing: AiProviderEntity?,
    remoteModels: List<AiModelInfo>,
    onDismiss: () -> Unit,
    onSave:
        (
            name: String,
            type: String,
            url: String,
            model: String,
            apiKey: String?,
            header: String,
            enabled: Boolean,
            isDefault: Boolean,
            isFallback: Boolean,
        ) -> String?,
) {
  androidx.activity.compose.BackHandler(onBack = onDismiss)

  var name by remember { mutableStateOf(existing?.name ?: "") }
  var providerType by remember { mutableStateOf(existing?.providerType ?: "CUSTOM") }
  var baseUrl by remember {
    mutableStateOf(existing?.baseUrl ?: "https://api.openai.com/v1")
  }
  var model by remember { mutableStateOf(existing?.defaultModel ?: "gpt-4o-mini") }
  var apiKey by remember { mutableStateOf("") }
  var customHeader by remember { mutableStateOf(existing?.customHeaderName ?: "Authorization") }
  var isDefault by remember { mutableStateOf(existing?.isDefault ?: false) }
  var isFallback by remember { mutableStateOf(existing?.isFallback ?: false) }
  var errorMsg by remember { mutableStateOf<String?>(null) }
  var showModelDropdown by remember { mutableStateOf(false) }

  val suggestedModels =
      (existing?.availableModelsCsv.orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() } +
              remoteModels.map { it.id })
          .distinct()

  androidx.compose.foundation.layout.Box(
      modifier =
          Modifier.fillMaxSize()
              .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f))
              .padding(16.dp),
      contentAlignment = Alignment.Center,
  ) {
    androidx.compose.material3.Surface(
        modifier = Modifier.fillMaxWidth().widthIn(max = 560.dp).testTag("provider_editor_panel"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
      Column(
          modifier =
              Modifier.fillMaxWidth()
                  .verticalScroll(androidx.compose.foundation.rememberScrollState())
                  .padding(20.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(
            text = if (existing == null) "Add Custom Provider" else "Configure ${existing.name}",
            style = MaterialTheme.typography.titleLarge,
        )
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Provider Name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("dialog_provider_name"),
        )
        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            label = { Text("HTTPS Base URL") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("dialog_provider_url"),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          OutlinedTextField(
              value = model,
              onValueChange = { model = it },
              label = { Text("Model ID") },
              singleLine = true,
              modifier = Modifier.weight(1f).testTag("dialog_provider_model"),
          )
          if (suggestedModels.isNotEmpty()) {
            TextButton(onClick = { showModelDropdown = true }) { Text("Pick") }
            DropdownMenu(
                expanded = showModelDropdown,
                onDismissRequest = { showModelDropdown = false },
            ) {
              suggestedModels.forEach { m ->
                DropdownMenuItem(
                    text = { Text(m) },
                    onClick = {
                      model = m
                      showModelDropdown = false
                    },
                )
              }
            }
          }
        }
        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it },
            label = {
              Text(if (existing == null) "API Key" else "New API Key (leave blank to keep)")
            },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("dialog_provider_key"),
        )
        if (providerType == "CUSTOM") {
          OutlinedTextField(
              value = customHeader,
              onValueChange = { customHeader = it },
              label = { Text("Auth Header Name") },
              singleLine = true,
              modifier = Modifier.fillMaxWidth().testTag("dialog_provider_header"),
          )
        }
        if (!errorMsg.isNullOrBlank()) {
          Text(
              text = errorMsg.orEmpty(),
              style = MaterialTheme.typography.bodySmall,
              color = LocalKaldaColors.current.error,
          )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
          TextButton(onClick = onDismiss) { Text("Cancel") }
          Spacer(modifier = Modifier.width(8.dp))
          Button(
              onClick = {
                val err =
                    onSave(
                        name,
                        providerType,
                        baseUrl,
                        model,
                        apiKey.takeIf { it.isNotBlank() },
                        customHeader,
                        existing?.enabled ?: true,
                        isDefault,
                        isFallback,
                    )
                errorMsg = err
              },
              modifier = Modifier.heightIn(min = 48.dp).testTag("dialog_save_provider"),
          ) {
            Text("Save")
          }
        }
      }
    }
  }
}
