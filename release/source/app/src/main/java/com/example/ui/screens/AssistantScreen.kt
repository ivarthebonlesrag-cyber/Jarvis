package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.AiProviderEntity
import com.example.data.local.MessageEntity
import com.example.data.local.TaskRunEntity
import com.example.data.local.TaskStepEntity
import com.example.engine.TaskExecutionState
import com.example.permissions.PermissionSnapshot
import com.example.ui.FriendlyTextFormatter
import com.example.ui.theme.KALDA_TRANSITION_MS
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
    leaderProviderId: String,
    taskRuns: List<TaskRunEntity>,
    taskSteps: List<TaskStepEntity>,
    permissions: PermissionSnapshot,
    overlayRunning: Boolean,
    onSendCommand: (String, String?) -> Unit,
    onStopTask: () -> Unit,
    onStartVoice: () -> Unit,
    onStopVoice: () -> Unit,
    onNewConversation: () -> Unit,
    onSelectModel: (providerId: String, modelId: String) -> Unit,
    onOpenApiSetup: () -> Unit,
    onToggleFloatingOverlay: () -> Unit,
    onOpenPermissions: () -> Unit,
    modifier: Modifier = Modifier,
) {
  var showModelPicker by remember { mutableStateOf(false) }
  var draftInput by rememberSaveable { mutableStateOf("") }

  val micPermissionLauncher =
      rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) onStartVoice()
      }

  val activeProvider =
      providers.firstOrNull { it.id == leaderProviderId && it.enabled }
          ?: providers.firstOrNull { it.isDefault && it.enabled }
          ?: providers.firstOrNull { it.enabled }
          ?: providers.firstOrNull()

  val runningTaskId = (taskState as? TaskExecutionState.Running)?.taskRunId
  val latestRun =
      remember(taskRuns, runningTaskId) {
        if (runningTaskId != null) {
          taskRuns.firstOrNull { it.id == runningTaskId } ?: taskRuns.firstOrNull()
        } else {
          taskRuns.firstOrNull()
        }
      }
  val latestRunSteps =
      remember(taskSteps, latestRun?.id) {
        val runId = latestRun?.id ?: return@remember emptyList()
        taskSteps.filter { it.taskRunId == runId }.sortedBy { it.stepIndex }
      }

  val animFadeIn = remember { fadeIn(animationSpec = tween(KALDA_TRANSITION_MS)) }
  val animFadeOut = remember { fadeOut(animationSpec = tween(KALDA_TRANSITION_MS)) }

  Box(modifier = modifier.fillMaxSize()) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      // Top Bar: Model/Leader selector, Floating Overlay toggle, New Chat
      Row(
          modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Surface(
            onClick = { showModelPicker = true },
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, LocalKaldaColors.current.subtleBorder),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("assistant_model_selector"),
        ) {
          Row(
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              val roleLabel =
                  when {
                    activeProvider == null -> "Setup required"
                    activeProvider.id == leaderProviderId -> "${activeProvider.name} · Leader"
                    else -> "${activeProvider.name} · Helper"
                  }
              Text(
                  text = roleLabel,
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.primary,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
              )
              Text(
                  text = activeProvider?.defaultModel ?: "Tap to choose model",
                  style = MaterialTheme.typography.titleSmall,
                  color = MaterialTheme.colorScheme.onSurface,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
              )
            }
            Icon(
                imageVector = Icons.Outlined.KeyboardArrowDown,
                contentDescription = "Choose model",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
          }
        }

        Surface(
            onClick = {
              if (permissions.overlayGranted) {
                onToggleFloatingOverlay()
              } else {
                onOpenPermissions()
              }
            },
            shape = RoundedCornerShape(16.dp),
            color =
                if (overlayRunning) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceContainer,
            border =
                BorderStroke(
                    1.dp,
                    if (overlayRunning) MaterialTheme.colorScheme.primary
                    else LocalKaldaColors.current.subtleBorder,
                ),
            modifier = Modifier.heightIn(min = 48.dp).testTag("assistant_overlay_toggle"),
        ) {
          Row(
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
                imageVector = Icons.Outlined.Layers,
                contentDescription = "Floating assistant",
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

        Surface(
            onClick = onNewConversation,
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, LocalKaldaColors.current.subtleBorder),
            modifier = Modifier.size(48.dp).testTag("assistant_new_session"),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Outlined.AddComment,
                contentDescription = "New conversation",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
          }
        }
      }

      // One-tap permission alert strip if Accessibility or Overlay is off
      AnimatedVisibility(
          visible = !permissions.accessibilityReady || !permissions.overlayGranted,
          enter = animFadeIn + expandVertically(tween(KALDA_TRANSITION_MS)),
          exit = animFadeOut + shrinkVertically(tween(KALDA_TRANSITION_MS)),
      ) {
        Surface(
            onClick = onOpenPermissions,
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, LocalKaldaColors.current.warning),
            modifier =
                Modifier.fillMaxWidth()
                    .widthIn(max = 760.dp)
                    .heightIn(min = 48.dp)
                    .testTag("assistant_permissions_banner"),
        ) {
          Row(
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
                imageVector = Icons.Outlined.Security,
                contentDescription = null,
                tint = LocalKaldaColors.current.warning,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text =
                    when {
                      !permissions.accessibilityReady && !permissions.overlayGranted ->
                          "Enable Accessibility & Floating permissions for full control"
                      !permissions.accessibilityReady ->
                          "Enable Accessibility so KALDA can see and tap apps"
                      else -> "Enable Floating permission to open KALDA over any app"
                    },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "Fix",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
          }
        }
      }

      // Live Running Progress Card (light 200ms transition)
      AnimatedVisibility(
          visible = taskState is TaskExecutionState.Running,
          enter = animFadeIn + expandVertically(tween(KALDA_TRANSITION_MS)),
          exit = animFadeOut + shrinkVertically(tween(KALDA_TRANSITION_MS)),
      ) {
        val running = taskState as? TaskExecutionState.Running
        if (running != null) {
          KaldaSectionCard(modifier = Modifier.widthIn(max = 760.dp)) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = running.currentStep,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = running.command,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
              }
              TextButton(
                  onClick = onStopTask,
                  modifier = Modifier.heightIn(min = 48.dp).testTag("stop_task_button"),
              ) {
                Icon(
                    imageVector = Icons.Outlined.Stop,
                    contentDescription = "Stop",
                    tint = LocalKaldaColors.current.error,
                    modifier = Modifier.size(18.dp),
                )
                Text(" Stop", color = LocalKaldaColors.current.error)
              }
            }
          }
        }
      }

      // Voice feedback row
      AnimatedVisibility(
          visible = voiceState is VoiceUiState.Listening || voiceState is VoiceUiState.Error,
          enter = animFadeIn,
          exit = animFadeOut,
      ) {
        when (voiceState) {
          is VoiceUiState.Listening -> {
            Row(
                modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                  imageVector = Icons.Outlined.Mic,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(18.dp),
              )
              Text(
                  text = "Listening for your voice command...",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.primary,
              )
            }
          }
          is VoiceUiState.Error -> {
            Text(
                text = FriendlyTextFormatter.formatError(voiceState.message),
                style = MaterialTheme.typography.bodySmall,
                color = LocalKaldaColors.current.error,
                modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp).padding(horizontal = 8.dp),
            )
          }
          else -> Unit
        }
      }

      // Chat Messages Feed + Latest Action Step List
      LazyColumn(
          modifier = Modifier.weight(1f).fillMaxWidth().widthIn(max = 760.dp),
          contentPadding = PaddingValues(vertical = 8.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        if (messages.isEmpty() && streamingDraft == null) {
          item {
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
              Surface(
                  shape = RoundedCornerShape(16.dp),
                  color = MaterialTheme.colorScheme.surfaceContainer,
                  border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                  modifier = Modifier.size(56.dp),
              ) {
                Box(contentAlignment = Alignment.Center) {
                  Icon(
                      imageVector = Icons.Outlined.AutoAwesome,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.primary,
                      modifier = Modifier.size(28.dp),
                  )
                }
              }

              Column(
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Text(
                    text = "KALDA AI",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text =
                        "Ask anything, control apps step by step, or start the floating bubble to work over any screen.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
              }

              // Primary Voice CTA Button (48dp+ touch target)
              Button(
                  onClick = {
                    if (voiceState is VoiceUiState.Listening) onStopVoice()
                    else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                  },
                  shape = RoundedCornerShape(16.dp),
                  modifier = Modifier.heightIn(min = 52.dp).testTag("empty_mic_cta"),
              ) {
                Icon(
                    imageVector =
                        if (voiceState is VoiceUiState.Listening) Icons.Outlined.MicOff
                        else Icons.Outlined.Mic,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text =
                        if (voiceState is VoiceUiState.Listening) "  Stop Listening"
                        else "  Speak Command",
                    style = MaterialTheme.typography.labelLarge,
                )
              }

              val suggestions =
                  listOf(
                      "Open Chrome and search for Android news",
                      "Open YouTube and search for The Weeknd",
                      "Read the visible screen",
                      "Open Settings",
                  )
              Column(
                  modifier = Modifier.fillMaxWidth(),
                  verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                suggestions.forEachIndexed { idx, prompt ->
                  Surface(
                      onClick = { onSendCommand(prompt, activeProvider?.id) },
                      shape = RoundedCornerShape(16.dp),
                      color = MaterialTheme.colorScheme.surfaceContainer,
                      border = BorderStroke(1.dp, LocalKaldaColors.current.subtleBorder),
                      modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("quick_prompt_$idx"),
                  ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                      Icon(
                          imageVector = Icons.Outlined.AutoAwesome,
                          contentDescription = null,
                          tint = MaterialTheme.colorScheme.primary,
                          modifier = Modifier.size(18.dp),
                      )
                      Text(
                          text = prompt,
                          style = MaterialTheme.typography.bodyMedium,
                          color = MaterialTheme.colorScheme.onSurface,
                      )
                    }
                  }
                }
              }
            }
          }
        } else {
          items(messages, key = { it.id }) { msg -> CleanMessageBubble(msg) }
          if (!streamingDraft.isNullOrBlank()) {
            item(key = "streaming_draft") {
              CleanMessageBubble(
                  MessageEntity(
                      id = "streaming",
                      conversationId = "",
                      role = "assistant",
                      content = streamingDraft,
                      providerUsed = activeProvider?.name,
                  )
              )
            }
          }
          if (latestRun != null && latestRunSteps.isNotEmpty()) {
            item(key = "latest_steps_${latestRun.id}") {
              LatestTaskStepsCard(run = latestRun, steps = latestRunSteps)
            }
          }
        }
      }

      // Bottom Chat Input Pill (16dp corners, 48dp touch targets, font-scale safe)
      Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.surfaceContainer,
          border = BorderStroke(1.dp, LocalKaldaColors.current.subtleBorder),
          modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
      ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          OutlinedTextField(
              value = draftInput,
              onValueChange = { draftInput = it },
              modifier = Modifier.weight(1f).testTag("assistant_input"),
              placeholder = { Text("Ask KALDA or give a command...") },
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
              modifier = Modifier.size(48.dp).testTag("assistant_voice_button"),
          ) {
            Icon(
                imageVector =
                    if (voiceState is VoiceUiState.Listening) Icons.Outlined.MicOff
                    else Icons.Outlined.Mic,
                contentDescription = "Voice command",
                tint =
                    if (voiceState is VoiceUiState.Listening) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Box(
              modifier =
                  Modifier.size(48.dp)
                      .clip(RoundedCornerShape(16.dp))
                      .background(
                          if (isBusy) LocalKaldaColors.current.error
                          else if (draftInput.isNotBlank()) MaterialTheme.colorScheme.primary
                          else MaterialTheme.colorScheme.surfaceContainerHigh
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
                imageVector = if (isBusy) Icons.Outlined.Stop else Icons.AutoMirrored.Outlined.Send,
                contentDescription = if (isBusy) "Stop task" else "Send",
                tint =
                    if (isBusy || draftInput.isNotBlank()) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
          }
        }
      }
    }

    AnimatedVisibility(
        visible = showModelPicker,
        enter = animFadeIn,
        exit = animFadeOut,
    ) {
      QuickModelPickerSheet(
          providers = providers,
          activeProviderId = activeProvider?.id,
          leaderProviderId = leaderProviderId,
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
private fun CleanMessageBubble(msg: MessageEntity) {
  val semantic = LocalKaldaColors.current
  val isUser = msg.role == "user"
  val isError = msg.role == "error"

  if (isUser) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
      Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
          modifier = Modifier.widthIn(max = 560.dp),
      ) {
        Text(
            text = msg.content,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
      }
    }
  } else {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
      Surface(
          shape = RoundedCornerShape(16.dp),
          color = MaterialTheme.colorScheme.surfaceContainer,
          border =
              BorderStroke(
                  1.dp,
                  if (isError) semantic.error else semantic.subtleBorder,
              ),
          modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp),
      ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          val headerText =
              if (isError) {
                "Notice"
              } else {
                val roleLabel = FriendlyTextFormatter.formatProviderLabel(msg.providerUsed) ?: "KALDA AI"
                val dur = msg.latencyMs?.let { FriendlyTextFormatter.formatDuration(it) }.orEmpty()
                if (dur.isNotEmpty()) "$roleLabel · $dur" else roleLabel
              }
          Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
                imageVector = if (isError) Icons.Outlined.ErrorOutline else Icons.Outlined.AutoAwesome,
                contentDescription = null,
                tint = if (isError) semantic.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = headerText,
                style = MaterialTheme.typography.labelMedium,
                color = if (isError) semantic.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          val displayBody =
              if (isError) FriendlyTextFormatter.formatError(msg.content)
              else FriendlyTextFormatter.formatAssistantReply(msg.content)
          Text(
              text = displayBody,
              style = MaterialTheme.typography.bodyLarge,
              color = MaterialTheme.colorScheme.onSurface,
          )
        }
      }
    }
  }
}

@Composable
private fun LatestTaskStepsCard(run: TaskRunEntity, steps: List<TaskStepEntity>) {
  val semantic = LocalKaldaColors.current
  val totalMs = run.finishedAt?.let { (it - run.startedAt).coerceAtLeast(0L) } ?: 0L
  val totalLabel = FriendlyTextFormatter.formatDuration(totalMs)
  val statusIcon =
      when (run.status) {
        "COMPLETED" -> Icons.Outlined.CheckCircle to semantic.success
        "FAILED", "STOPPED", "CANCELLED" -> Icons.Outlined.ErrorOutline to semantic.error
        else -> Icons.Outlined.AutoAwesome to MaterialTheme.colorScheme.primary
      }
  KaldaSectionCard(modifier = Modifier.testTag("assistant_step_list_card")) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
          imageVector = statusIcon.first,
          contentDescription = null,
          tint = statusIcon.second,
          modifier = Modifier.size(18.dp),
      )
      Text(
          text = "Action Steps (${steps.size})",
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.weight(1f),
      )
      if (totalLabel.isNotEmpty()) {
        Text(
            text = totalLabel,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    ActionStepList(steps = steps)
  }
}

@Composable
private fun QuickModelPickerSheet(
    providers: List<AiProviderEntity>,
    activeProviderId: String?,
    leaderProviderId: String,
    onDismiss: () -> Unit,
    onPickModel: (providerId: String, modelId: String) -> Unit,
    onOpenApiSetup: () -> Unit,
) {
  BackHandler(onBack = onDismiss)
  var filter by remember { mutableStateOf("") }

  Box(
      modifier =
          Modifier.fillMaxSize()
              .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f))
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
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
      Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text("Choose Model", style = MaterialTheme.typography.titleLarge)
          TextButton(
              onClick = onOpenApiSetup,
              modifier = Modifier.heightIn(min = 48.dp),
          ) {
            Text("API Keys")
          }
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
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              enabledProviders.forEach { p ->
                FilterChip(
                    selected = p.id == targetProvider.id,
                    onClick = { selectedTargetProviderId = p.id },
                    label = { Text(p.name) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
              }
            }
          }
          Surface(
              onClick = { onPickModel(targetProvider.id, trimmedCustom) },
              shape = RoundedCornerShape(16.dp),
              color = MaterialTheme.colorScheme.surfaceContainer,
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("quick_model_use_custom"),
          ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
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
                val tag = if (provider.id == leaderProviderId) "Leader" else "Helper"
                Text(
                    text = "${provider.name} · $tag (${models.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                )
              }
              items(models, key = { "${provider.id}::$it" }) { modelId ->
                val selected = provider.id == activeProviderId && provider.defaultModel == modelId
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onPickModel(provider.id, modelId) }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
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
