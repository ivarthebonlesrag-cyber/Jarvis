package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.History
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
  var tab by rememberSaveable { mutableIntStateOf(0) } // 0 = Tasks, 1 = Conversations

  LazyColumn(
      modifier = modifier.fillMaxSize(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    item {
      Column(
          modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(text = "Task & Chat History", style = MaterialTheme.typography.headlineSmall)
          TextButton(
              onClick = onClearAll,
              modifier = Modifier.testTag("history_clear_all"),
          ) {
            Text("Clear All")
          }
        }
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
          SegmentedButton(
              selected = tab == 0,
              onClick = { tab = 0 },
              shape = SegmentedButtonDefaults.itemShape(0, 2),
              modifier = Modifier.testTag("history_tab_tasks"),
          ) {
            Text("Tasks (${taskRuns.size})")
          }
          SegmentedButton(
              selected = tab == 1,
              onClick = { tab = 1 },
              shape = SegmentedButtonDefaults.itemShape(1, 2),
              modifier = Modifier.testTag("history_tab_chats"),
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
              title = "No task runs recorded",
              subtitle = "Executed assistant tasks and action steps appear here.",
          )
        }
      } else {
        items(taskRuns, key = { it.id }) { run ->
          val steps = taskSteps.filter { it.taskRunId == run.id }.sortedBy { it.stepIndex }
          KaldaSectionCard(modifier = Modifier.widthIn(max = 760.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(text = run.command, style = MaterialTheme.typography.titleSmall)
                StatusDotText(
                    label = run.status,
                    active = run.status == "COMPLETED",
                    activeText = "${steps.size} step(s)",
                    inactiveText = "${steps.size} step(s)",
                )
              }
              IconButton(
                  onClick = { onDeleteTask(run.id) },
                  modifier = Modifier.testTag("delete_task_${run.id}"),
              ) {
                Icon(Icons.Outlined.Delete, contentDescription = "Delete task run")
              }
            }
            if (run.summary.isNotBlank()) {
              Text(
                  text = run.summary,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            steps.forEach { step ->
              Text(
                  text = "${step.stepIndex + 1}. [${step.status}] ${step.toolName} ${step.target} — ${step.detail}",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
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
              horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(modifier = Modifier.weight(1f)) {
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
