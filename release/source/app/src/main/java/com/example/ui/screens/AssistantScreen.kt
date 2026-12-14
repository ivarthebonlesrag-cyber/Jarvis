package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.accessibility.AccessibilitySnapshot
import com.example.data.local.AiProviderEntity
import com.example.data.local.MessageEntity
import com.example.engine.TaskExecutionState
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
    accessibilitySnapshot: AccessibilitySnapshot,
    playgroundState: PlaygroundState,
    onSendCommand: (String, String?) -> Unit,
    onStopTask: () -> Unit,
    onStartVoice: () -> Unit,
    onStopVoice: () -> Unit,
    onNewConversation: () -> Unit,
    onPlaygroundButtonTap: () -> Unit,
    onPlaygroundTextChange: (String) -> Unit,
    onPlaygroundSelectItem: (String) -> Unit,
    onPlaygroundNavTrigger: () -> Unit,
    onRunPlaygroundSelfTest: () -> Unit,
    modifier: Modifier = Modifier,
) {
  var selectedTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Chat & Agent, 1 = Accessibility Lab
  var draftInput by rememberSaveable { mutableStateOf("") }
  var selectedProviderId by rememberSaveable { mutableStateOf<String?>(null) }
  var showProviderMenu by remember { mutableStateOf(false) }

  val micPermissionLauncher =
      rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
          onStartVoice()
        }
      }

  val activeProvider =
      providers.firstOrNull { it.id == selectedProviderId }
          ?: providers.firstOrNull { it.isDefault }
          ?: providers.firstOrNull()

  Column(
      modifier = modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Column(modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp)) {
      Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f)) {
          SegmentedButton(
              selected = selectedTab == 0,
              onClick = { selectedTab = 0 },
              shape = SegmentedButtonDefaults.itemShape(0, 2),
              modifier = Modifier.testTag("assistant_tab_chat"),
          ) {
            Text("Assistant")
          }
          SegmentedButton(
              selected = selectedTab == 1,
              onClick = { selectedTab = 1 },
              shape = SegmentedButtonDefaults.itemShape(1, 2),
              modifier = Modifier.testTag("assistant_tab_lab"),
          ) {
            Text("Accessibility Lab")
          }
        }
        IconButton(
            onClick = onNewConversation,
            modifier = Modifier.testTag("assistant_new_session"),
        ) {
          Icon(Icons.Outlined.AddComment, contentDescription = "Start new conversation")
        }
      }

      Spacer(modifier = Modifier.height(8.dp))

      Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        OutlinedButton(
            onClick = { showProviderMenu = true },
            modifier = Modifier.heightIn(min = 48.dp).testTag("assistant_model_selector"),
        ) {
          Text(
              text =
                  if (activeProvider != null) {
                    "${activeProvider.name} · ${activeProvider.defaultModel}"
                  } else {
                    "Select AI Provider"
                  }
          )
        }
        DropdownMenu(expanded = showProviderMenu, onDismissRequest = { showProviderMenu = false }) {
          providers.forEach { provider ->
            DropdownMenuItem(
                text = { Text("${provider.name} (${provider.defaultModel})") },
                onClick = {
                  selectedProviderId = provider.id
                  showProviderMenu = false
                },
            )
          }
        }

        if (isBusy || taskState is TaskExecutionState.Running) {
          OutlinedButton(
              onClick = onStopTask,
              modifier = Modifier.heightIn(min = 48.dp).testTag("stop_task_button"),
          ) {
            Icon(Icons.Outlined.Stop, contentDescription = null)
            Text(" Stop Task")
          }
        }
      }

      if (taskState is TaskExecutionState.Running) {
        Spacer(modifier = Modifier.height(6.dp))
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Text(
            text = "Executing: ${taskState.currentStep}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
      }

      if (voiceState is VoiceUiState.Listening) {
        Text(
            text = "Listening for voice command...",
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
    }

    Spacer(modifier = Modifier.height(8.dp))

    if (selectedTab == 0) {
      LazyColumn(
          modifier = Modifier.weight(1f).fillMaxWidth().widthIn(max = 760.dp),
          contentPadding = PaddingValues(vertical = 8.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        if (messages.isEmpty() && streamingDraft == null) {
          item {
            KaldaEmptyState(
                icon = Icons.Outlined.AutoAwesome,
                title = "Ready for commands or AI chat",
                subtitle =
                    "Try \"Open Chrome and visit https://openrouter.ai\", \"Read the visible page\", or ask any question once an API key is set in Marketplace.",
            )
          }
        } else {
          items(messages, key = { it.id }) { msg ->
            MessageBubble(msg)
          }
          if (!streamingDraft.isNullOrBlank()) {
            item {
              MessageBubble(
                  MessageEntity(
                      id = "streaming",
                      conversationId = "",
                      role = "assistant",
                      content = streamingDraft,
                      providerUsed = "Streaming...",
                  )
              )
            }
          }
        }
      }

      Row(
          modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp).padding(top = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedTextField(
            value = draftInput,
            onValueChange = { draftInput = it },
            modifier = Modifier.weight(1f).testTag("assistant_input"),
            placeholder = { Text("Enter command or AI prompt") },
            maxLines = 4,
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
              contentDescription =
                  if (voiceState is VoiceUiState.Listening) "Stop voice input"
                  else "Start voice input",
          )
        }
        Button(
            onClick = {
              val text = draftInput.trim()
              if (text.isNotEmpty()) {
                draftInput = ""
                onSendCommand(text, selectedProviderId)
              }
            },
            enabled = draftInput.isNotBlank() && !isBusy,
            modifier = Modifier.heightIn(min = 48.dp).testTag("assistant_send_button"),
        ) {
          Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send command")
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
}

@Composable
private fun MessageBubble(msg: MessageEntity) {
  val semantic = LocalKaldaColors.current
  val isUser = msg.role == "user"
  val isError = msg.role == "error"
  val borderColor =
      when {
        isError -> semantic.error
        isUser -> MaterialTheme.colorScheme.primary
        else -> semantic.subtleBorder
      }
  Card(
      modifier = Modifier.fillMaxWidth(),
      colors =
          CardDefaults.cardColors(
              containerColor =
                  if (isUser) MaterialTheme.colorScheme.surfaceContainerHigh
                  else MaterialTheme.colorScheme.surfaceContainer
          ),
      border = BorderStroke(1.dp, borderColor),
      elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
  ) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      val header =
          when {
            isUser -> "You"
            isError -> "Error"
            !msg.providerUsed.isNullOrBlank() ->
                listOfNotNull(
                        msg.providerUsed,
                        msg.modelUsed,
                        msg.latencyMs?.let { "${it}ms" },
                    )
                    .joinToString(" · ")
            else -> "KALDA"
          }
      Text(
          text = header,
          style = MaterialTheme.typography.bodySmall,
          color = if (isError) semantic.error else MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
          text = msg.content,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface,
      )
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
            text = "Controlled Accessibility Test Screen (In-App)",
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            text =
                "Verify button clicks, editable input, scrollable list, item selection, and navigation events locally, alongside live OS Accessibility snapshots.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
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

    item {
      KaldaSectionCard {
        Text(
            text = "Selectable & Scrollable Test Items (Selected: ${playgroundState.selectedItem})",
            style = MaterialTheme.typography.titleSmall,
        )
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
        Text(
            text = "Live OS Accessibility Service Snapshot",
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            text = snapshot.summaryText(15),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}
