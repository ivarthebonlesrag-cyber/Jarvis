package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.ConversationEntity
import com.example.data.local.TaskRunEntity
import com.example.data.local.TaskStepEntity
import com.example.ui.FriendlyTextFormatter
import com.example.ui.theme.LocalKaldaColors

@Composable
fun HistoryScreen(
    taskRuns: List<TaskRunEntity>,
    taskSteps: List<TaskStepEntity>,
    conversations: List<ConversationEntity>,
    activeConversationId: String,
    onDeleteTask: (String) -> Unit,
    onClearAll: () -> Unit,
    onOpenConversation: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
  var tab by rememberSaveable { mutableIntStateOf(0) } // 0 = Tasks, 1 = Sessions

  LazyColumn(
      modifier = modifier.fillMaxSize(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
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
          Text(text = "Task History", style = MaterialTheme.typography.headlineSmall)
          TextButton(
              onClick = onClearAll,
              modifier = Modifier.heightIn(min = 48.dp).testTag("history_clear_all"),
          ) {
            Text("Clear All")
          }
        }
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
          SegmentedButton(
              selected = tab == 0,
              onClick = { tab = 0 },
              shape = SegmentedButtonDefaults.itemShape(0, 2),
              modifier = Modifier.heightIn(min = 48.dp).testTag("history_tab_tasks"),
          ) {
            Text("Tasks (${taskRuns.size})")
          }
          SegmentedButton(
              selected = tab == 1,
              onClick = { tab = 1 },
              shape = SegmentedButtonDefaults.itemShape(1, 2),
              modifier = Modifier.heightIn(min = 48.dp).testTag("history_tab_chats"),
          ) {
            Text("Sessions (${conversations.size})")
          }
        }
      }
    }

    if (tab == 0) {
      if (taskRuns.isEmpty()) {
        item {
          KaldaEmptyState(
              icon = Icons.Outlined.History,
              title = "No tasks recorded yet",
              subtitle = "Completed assistant actions and timing appear here.",
          )
        }
      } else {
        items(taskRuns, key = { it.id }) { run ->
          val steps = taskSteps.filter { it.taskRunId == run.id }.sortedBy { it.stepIndex }
          val totalMs = run.finishedAt?.let { (it - run.startedAt).coerceAtLeast(0L) } ?: 0L
          val durationStr = FriendlyTextFormatter.formatDuration(totalMs)
          val stepLabel = if (steps.size == 1) "1 step" else "${steps.size} steps"
          val meta =
              if (durationStr.isNotEmpty()) "$stepLabel · $durationStr"
              else stepLabel
          val statusTitle =
              when (run.status.uppercase()) {
                "COMPLETED" -> "Completed"
                "STOPPED", "CANCELLED" -> "Stopped"
                "FAILED" -> "Needs attention"
                else -> "In progress"
              }

          KaldaSectionCard(modifier = Modifier.widthIn(max = 760.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(
                  modifier = Modifier.weight(1f),
                  verticalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                Text(text = run.command, style = MaterialTheme.typography.titleSmall)
                StatusDotText(
                    label = statusTitle,
                    active = run.status == "COMPLETED",
                    activeText = meta,
                    inactiveText = meta,
                )
              }
              IconButton(
                  onClick = { onDeleteTask(run.id) },
                  modifier = Modifier.size(48.dp).testTag("delete_task_${run.id}"),
              ) {
                Icon(Icons.Outlined.Delete, contentDescription = "Delete task run")
              }
            }
            if (run.summary.isNotBlank()) {
              val friendlySummary =
                  if (run.status == "FAILED") FriendlyTextFormatter.formatError(run.summary)
                  else FriendlyTextFormatter.formatAssistantReply(run.summary)
              Text(
                  text = friendlySummary,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            if (steps.isNotEmpty()) {
              HorizontalDivider(color = LocalKaldaColors.current.subtleBorder)
              ActionStepList(steps = steps)
            }
          }
        }
      }
    } else {
      items(conversations, key = { it.id }) { conv ->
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
              Text(text = conv.title, style = MaterialTheme.typography.titleMedium)
              Text(
                  text =
                      if (conv.id == activeConversationId) "Active session · ${conv.modelName}"
                      else "Saved session · ${conv.modelName}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            OutlinedButton(
                onClick = { onOpenConversation(conv.id) },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.heightIn(min = 48.dp).testTag("open_session_${conv.id}"),
            ) {
              Text("Open")
            }
          }
        }
      }
    }
  }
}
