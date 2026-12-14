package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.accessibility.AccessibilitySnapshot
import com.example.data.local.AiProviderEntity
import com.example.data.local.MessageEntity
import com.example.engine.TaskExecutionState
import com.example.permissions.PermissionSnapshot
import com.example.ui.PlaygroundState
import com.example.ui.theme.LocalKaldaColors
import com.example.voice.VoiceUiState

@Composable
fun AssistantScreen(
    messages: List<MessageEntity>,
    streamingDraft: String?,
    isBusy: Boolean,
    taskState: TaskExecutionState,
    voiceState: VoiceUiState,
    providers: List<AiProviderEntity>,
    permissions: PermissionSnapshot,
    overlayRunning: Boolean,
    accessibilitySnapshot: AccessibilitySnapshot,
    playgroundState: PlaygroundState,
    onSendCommand: (String, String?) -> Unit,
    onStopTask: () -> Unit,
    onStartVoice: () -> Unit,
    onStopVoice: () -> Unit,
    onNewConversation: () -> Unit,
    onSelectModel: (providerId: String, modelId: String) -> Unit,
    onOpenApiSetup: () -> Unit,
    onToggleFloatingOverlay: () -> Unit,
    onOpenPermissions: () -> Unit,
    onPlaygroundButtonTap: () -> Unit,
    onPlaygroundTextChange: (String) -> Unit,
    onPlaygroundSelectItem: (String) -> Unit,
    onPlaygroundNavTrigger: () -> Unit,
    onRunPlaygroundSelfTest: () -> Unit,
    modifier: Modifier = Modifier,
) {
  var showLab by rememberSaveable { mutableStateOf(false) }
  var showModelPicker by remember { mutableStateOf(false) }
  var draftInput by rememberSaveable { mutableStateOf("") }

  val micPermissionLauncher =
      rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) onStartVoice()
      }

  val activeProvider =
      providers.firstOrNull { it.isDefault && it.enabled }
          ?: providers.firstOrNull { it.enabled }
          ?: providers.firstOrNull()

  Box(modifier = modifier.fillMaxSize()) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      // Minimalist Top Bar: Model Pill + Floating Overlay Launcher + Lab + New Chat
      Row(
          modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Surface(
            onClick = { showModelPicker = true },
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, LocalKaldaColors.current.subtleBorder),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("assistant_model_selector"),
        ) {
          Row(
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                  text = activeProvider?.name ?: "Configure API",
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
              )
              Text(
                  text = activeProvider?.defaultModel ?: "Tap to select model",
                  style = MaterialTheme.typography.titleSmall,
                  color = MaterialTheme.colorScheme.onSurface,
                  maxLines = 1,
              )
            }
            Icon(
                imageVector = Icons.Outlined.KeyboardArrowDown,
                contentDescription = "Choose model",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }

        // 1-tap Floating Assistant Overlay button (system outside the APK)
        Surface(
            onClick = {
              if (permissions.overlayGranted) {
                onToggleFloatingOverlay()
              } else {
                onOpenPermissions()
              }
            },
            shape = RoundedCornerShape(20.dp),
            color =
                if (overlayRunning) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceContainerHigh,
            border =
                BorderStroke(
                    1.dp,
                    if (overlayRunning) MaterialTheme.colorScheme.primary
                    else LocalKaldaColors.current.subtleBorder,
                ),
            modifier = Modifier.heightIn(min = 48.dp).testTag("assistant_overlay_toggle"),
        ) {
          Row(
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
                imageVector = Icons.Outlined.Layers,
                contentDescription = "Floating assistant outside app",
                tint =
                    if (overlayRunning) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = if (overlayRunning) "Float On" else "Float",
                style = MaterialTheme.typography.labelLarge,
                color =
                    if (overlayRunning) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurface,
            )
          }
        }

        IconButton(
            onClick = { showLab = !showLab },
            modifier = Modifier.testTag("assistant_tab_lab"),
        ) {
          Icon(
              imageVector = Icons.Outlined.Science,
              contentDescription = if (showLab) "Back to chat" else "Accessibility Lab",
              tint =
                  if (showLab) MaterialTheme.colorScheme.primary
                  else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        IconButton(
            onClick = {
              showLab = false
              onNewConversation()
            },
            modifier = Modifier.testTag("assistant_new_session"),
        ) {
          Icon(
              imageVector = Icons.Outlined.AddComment,
              contentDescription = "New conversation",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      if (taskState is TaskExecutionState.Running) {
        Spacer(modifier = Modifier.height(6.dp))
        Column(modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp)) {
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
          Row(
              modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
                text = taskState.currentStep,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onStopTask, modifier = Modifier.testTag("stop_task_button")) {
              Text("Stop")
            }
          }
        }
      }

      if (voiceState is VoiceUiState.Listening) {
        Text(
            text = "Listening...",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 4.dp),
        )
      } else if (voiceState is VoiceUiState.Error) {
        Text(
            text = voiceState.message,
            style = MaterialTheme.typography.bodySmall,
            color = LocalKaldaColors.current.error,
            modifier = Modifier.padding(top = 4.dp),
        )
      }

      Spacer(modifier = Modifier.height(8.dp))

      if (!showLab) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().widthIn(max = 760.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          if (messages.isEmpty() && streamingDraft == null) {
            item {
              Column(
                  modifier = Modifier.fillMaxWidth().padding(top = 44.dp, bottom = 16.dp),
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Text(
                    text = "KALDA AI",
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text =
                        "Ask anything, control Android apps, or tap Float to use KALDA over Chrome & YouTube.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(8.dp))
                val suggestions =
                    listOf(
                        "Open Chrome and visit https://openrouter.ai",
                        "Open YouTube and search for The Weeknd",
                        "Read the visible page",
                        "Open settings",
                    )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  suggestions.forEachIndexed { idx, prompt ->
                    Surface(
                        onClick = { onSendCommand(prompt, activeProvider?.id) },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, LocalKaldaColors.current.subtleBorder),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("quick_prompt_$idx"),
                    ) {
                      Box(
                          modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                          contentAlignment = Alignment.Center,
                      ) {
                        Text(
                            text = prompt,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                      }
                    }
                  }
                }
              }
            }
          } else {
            items(messages, key = { it.id }) { msg -> CleanMessageRow(msg) }
            if (!streamingDraft.isNullOrBlank()) {
              item {
                CleanMessageRow(
                    MessageEntity(
                        id = "streaming",
                        conversationId = "",
                        role = "assistant",
                        content = streamingDraft,
                        providerUsed = "Streaming",
                    )
                )
              }
            }
          }
        }

        // Sleek Pill Composer
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, LocalKaldaColors.current.subtleBorder),
            modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
        ) {
          Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            OutlinedTextField(
                value = draftInput,
                onValueChange = { draftInput = it },
                modifier = Modifier.weight(1f).testTag("assistant_input"),
                placeholder = { Text("Message KALDA or give a command...") },
                maxLines = 4,
                colors =
                    OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                    ),
            )
            IconButton(
                onClick = {
                  if (voiceState is VoiceUiState.Listening) {
                    onStopVoice()
                  } else {
                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                  }
                },
                modifier = Modifier.testTag("assistant_voice_button"),
            ) {
              Icon(
                  imageVector =
                      if (voiceState is VoiceUiState.Listening) Icons.Outlined.MicOff
                      else Icons.Outlined.Mic,
                  contentDescription = "Voice command",
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Box(
                modifier =
                    Modifier.size(44.dp)
                        .clip(CircleShape)
                        .background(
                            if (isBusy) LocalKaldaColors.current.error
                            else if (draftInput.isNotBlank()) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceContainerHighest
                        )
                        .clickable {
                          if (isBusy) {
                            onStopTask()
                          } else {
                            val txt = draftInput.trim()
                            if (txt.isNotEmpty()) {
                              draftInput = ""
                              onSendCommand(txt, activeProvider?.id)
                            }
                          }
                        }
                        .testTag("assistant_send_button"),
                contentAlignment = Alignment.Center,
            ) {
              Icon(
                  imageVector =
                      if (isBusy) Icons.Outlined.Stop else Icons.AutoMirrored.Outlined.Send,
                  contentDescription = if (isBusy) "Stop task" else "Send",
                  tint =
                      if (isBusy || draftInput.isNotBlank()) MaterialTheme.colorScheme.onPrimary
                      else MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(20.dp),
              )
            }
          }
        }
      } else {
        AccessibilityLabPanel(
            snapshot = accessibilitySnapshot,
            playgroundState = playgroundState,
            onButtonTap = onPlaygroundButtonTap,
            onTextChange = onPlaygroundTextChange,
            onSelectItem = onPlaygroundSelectItem,
            onNavTrigger = onPlaygroundNavTrigger,
            onRunSelfTest = onRunPlaygroundSelfTest,
            modifier = Modifier.weight(1f).fillMaxWidth().widthIn(max = 760.dp),
        )
      }
    }

    if (showModelPicker) {
      QuickModelPickerSheet(
          providers = providers,
          activeProviderId = activeProvider?.id,
          onDismiss = { showModelPicker = false },
          onPickModel = { pId, mId ->
            onSelectModel(pId, mId)
            showModelPicker = false
          },
          onOpenApiSetup = {
            showModelPicker = false
            onOpenApiSetup()
          },
      )
    }
  }
}

@Composable
private fun CleanMessageRow(msg: MessageEntity) {
  val semantic = LocalKaldaColors.current
  val isUser = msg.role == "user"
  val isError = msg.role == "error"

  if (isUser) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
      Surface(
          shape = RoundedCornerShape(18.dp),
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
          modifier = Modifier.widthIn(max = 560.dp),
      ) {
        Text(
            text = msg.content,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        )
      }
    }
  } else {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      val meta =
          if (isError) "Error"
          else
            listOfNotNull(
                    msg.providerUsed,
                    msg.modelUsed,
                    msg.latencyMs?.let { "${it}ms" },
                )
                .joinToString(" · ")
                .ifBlank { "KALDA" }

      Text(
          text = meta,
          style = MaterialTheme.typography.labelSmall,
          color = if (isError) semantic.error else MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
          text = msg.content,
          style = MaterialTheme.typography.bodyLarge,
          color = if (isError) semantic.error else MaterialTheme.colorScheme.onSurface,
      )
    }
  }
}

@Composable
private fun QuickModelPickerSheet(
    providers: List<AiProviderEntity>,
    activeProviderId: String?,
    onDismiss: () -> Unit,
    onPickModel: (providerId: String, modelId: String) -> Unit,
    onOpenApiSetup: () -> Unit,
) {
  BackHandler(onBack = onDismiss)
  var filter by remember { mutableStateOf("") }

  Box(
      modifier =
          Modifier.fillMaxSize()
              .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f))
              .clickable { onDismiss() }
              .padding(16.dp),
      contentAlignment = Alignment.Center,
  ) {
    Surface(
        modifier =
            Modifier.fillMaxWidth()
                .widthIn(max = 540.dp)
                .heightIn(max = 560.dp)
                .clickable(enabled = false) {}
                .testTag("quick_model_picker_sheet"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
      Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text("Choose Model", style = MaterialTheme.typography.titleLarge)
          TextButton(onClick = onOpenApiSetup) { Text("Load / APIs") }
        }
        OutlinedTextField(
            value = filter,
            onValueChange = { filter = it },
            placeholder = { Text("Search or type any model ID...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("quick_model_search"),
        )
        val enabledProviders = providers.filter { it.enabled }
        var selectedTargetProviderId by
            remember(activeProviderId, enabledProviders) {
              mutableStateOf(activeProviderId ?: enabledProviders.firstOrNull()?.id)
            }
        val trimmedCustom = filter.trim()
        val targetProvider =
            enabledProviders.firstOrNull { it.id == selectedTargetProviderId }
                ?: enabledProviders.firstOrNull()
        if (trimmedCustom.isNotEmpty() && targetProvider != null) {
          if (enabledProviders.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              enabledProviders.forEach { p ->
                FilterChip(
                    selected = p.id == targetProvider.id,
                    onClick = { selectedTargetProviderId = p.id },
                    label = { Text(p.name) },
                )
              }
            }
          }
          Surface(
              onClick = { onPickModel(targetProvider.id, trimmedCustom) },
              shape = RoundedCornerShape(10.dp),
              color = MaterialTheme.colorScheme.surfaceContainer,
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
              modifier = Modifier.fillMaxWidth().testTag("quick_model_use_custom"),
          ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Text(
                  text = "Use on ${targetProvider.name}: $trimmedCustom",
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.weight(1f),
              )
              Icon(
                  imageVector = Icons.Outlined.Check,
                  contentDescription = "Use typed model",
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(18.dp),
              )
            }
          }
        }
        LazyColumn(
            modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          providers.filter { it.enabled }.forEach { provider ->
            val models =
                provider.availableModelsCsv
                    .split(",")
                    .map { it.trim() }
                    .distinct()
                    .filter { it.isNotEmpty() && (filter.isBlank() || it.contains(filter, true)) }
            if (models.isNotEmpty()) {
              item(key = "hdr_${provider.id}") {
                Text(
                    text = "${provider.name} (${models.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                )
              }
              items(models, key = { "${provider.id}::$it" }) { modelId ->
                val selected = provider.id == activeProviderId && provider.defaultModel == modelId
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onPickModel(provider.id, modelId) }
                            .padding(horizontal = 10.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text(
                      text = modelId,
                      style = MaterialTheme.typography.bodyMedium,
                      modifier = Modifier.weight(1f),
                  )
                  if (selected) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = "Active model",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                  }
                }
                HorizontalDivider(color = LocalKaldaColors.current.subtleBorder)
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun AccessibilityLabPanel(
    snapshot: AccessibilitySnapshot,
    playgroundState: PlaygroundState,
    onButtonTap: () -> Unit,
    onTextChange: (String) -> Unit,
    onSelectItem: (String) -> Unit,
    onNavTrigger: () -> Unit,
    onRunSelfTest: () -> Unit,
    modifier: Modifier = Modifier,
) {
  val listItems = remember { (1..12).map { "Item $it" } }
  LazyColumn(
      modifier = modifier,
      contentPadding = PaddingValues(vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      KaldaSectionCard {
        Text(
            text = "Accessibility Test Lab",
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            text = "Log: ${playgroundState.lastAccessibilityLog}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.testTag("playground_log_text"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(
              onClick = onButtonTap,
              modifier = Modifier.heightIn(min = 48.dp).testTag("test_playground_button"),
          ) {
            Text("Trigger Action (${playgroundState.buttonClicks})")
          }
          OutlinedButton(
              onClick = onNavTrigger,
              modifier = Modifier.heightIn(min = 48.dp).testTag("test_playground_nav_button"),
          ) {
            Text("Nav Event (${playgroundState.navigationCount})")
          }
        }
        OutlinedTextField(
            value = playgroundState.textFieldValue,
            onValueChange = onTextChange,
            label = { Text("Accessibility Test Input") },
            modifier = Modifier.fillMaxWidth().testTag("test_playground_input"),
        )
        OutlinedButton(
            onClick = onRunSelfTest,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("test_playground_selftest"),
        ) {
          Text("Run Task Engine Action Test")
        }
      }
    }

    items(listItems, key = { it }) { item ->
      FilterChip(
          selected = playgroundState.selectedItem == item,
          onClick = { onSelectItem(item) },
          label = { Text(item) },
          modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("playground_item_$item"),
      )
    }

    item {
      KaldaSectionCard {
        Text(text = "Live OS Accessibility Snapshot", style = MaterialTheme.typography.titleMedium)
        Text(
            text = snapshot.summaryText(15),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}
