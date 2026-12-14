package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.accessibility.AccessibilitySnapshot
import com.example.data.local.AiProviderEntity
import com.example.data.local.TaskRunEntity
import com.example.permissions.PermissionSnapshot

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    permissions: PermissionSnapshot,
    accessibilitySnapshot: AccessibilitySnapshot,
    overlayRunning: Boolean,
    providers: List<AiProviderEntity>,
    maskedKeys: Map<String, String>,
    recentTasks: List<TaskRunEntity>,
    onQuickCommand: (String) -> Unit,
    onOpenAssistant: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenMarketplace: () -> Unit,
    onOpenCodebase: () -> Unit,
    modifier: Modifier = Modifier,
) {
  val defaultProvider = providers.firstOrNull { it.isDefault } ?: providers.firstOrNull()
  val hasDefaultKey =
      defaultProvider != null &&
          maskedKeys[defaultProvider.id].orEmpty().let { it.isNotEmpty() && it != "Not configured" }

  LazyColumn(
      modifier = modifier.fillMaxSize(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    item {
      Column(
          modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp),
          verticalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        Text(
            text = "KALDA AI",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = "Autonomous Android control, accessibility engine, and multi-provider AI orchestration.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        KaldaSectionCard {
          Text(
              text = "System Readiness",
              style = MaterialTheme.typography.titleMedium,
          )
          StatusDotText(
              label = "Accessibility Engine",
              active = permissions.accessibilityReady,
              activeText = if (permissions.accessibilityServiceBound) "Bound" else "Enabled",
              inactiveText = "Needs Settings approval",
          )
          StatusDotText(
              label = "Floating Overlay",
              active = overlayRunning,
              activeText = "Running",
              inactiveText =
                  if (permissions.overlayGranted) "Ready (Stopped)" else "Overlay permission needed",
          )
          StatusDotText(
              label = "Default AI Provider",
              active = hasDefaultKey,
              activeText =
                  "${defaultProvider?.name ?: "None"} · ${defaultProvider?.defaultModel ?: ""}",
              inactiveText = "${defaultProvider?.name ?: "None"} · Key not configured",
          )
          StatusDotText(
              label = "Microphone & Notifications",
              active = permissions.microphoneGranted && permissions.notificationsGranted,
              activeText = "Granted",
              inactiveText = "Optional permissions pending",
          )

          Spacer(modifier = Modifier.height(4.dp))
          Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Button(
                onClick = onOpenAssistant,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("home_open_assistant"),
            ) {
              Icon(Icons.Outlined.AutoAwesome, contentDescription = null)
              Text("  Open Assistant")
            }
            OutlinedButton(
                onClick = onOpenPermissions,
                modifier =
                    Modifier.weight(1f).heightIn(min = 48.dp).testTag("home_open_permissions"),
            ) {
              Icon(Icons.Outlined.Security, contentDescription = null)
              Text("  Permissions")
            }
          }
        }

        KaldaSectionCard {
          Text(
              text = "Quick Autonomous Commands",
              style = MaterialTheme.typography.titleMedium,
          )
          Text(
              text = "Executes through the allowlisted tool registry and native Android intents/accessibility.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          val commands =
              listOf(
                  "Open Chrome",
                  "Open YouTube",
                  "Open settings",
                  "Read the visible page",
                  "Open Chrome and visit https://openrouter.ai",
                  "Open YouTube and search for The Weeknd",
              )
          FlowRow(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            commands.forEachIndexed { idx, cmd ->
              FilledTonalButton(
                  onClick = { onQuickCommand(cmd) },
                  modifier = Modifier.heightIn(min = 48.dp).testTag("quick_cmd_$idx"),
              ) {
                Text(cmd)
              }
            }
          }
        }

        KaldaSectionCard {
          Text(
              text = "Live Accessibility Window",
              style = MaterialTheme.typography.titleMedium,
          )
          Text(
              text = accessibilitySnapshot.summaryText(6),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        KaldaSectionCard {
          Text(
              text = "Workspace Modules",
              style = MaterialTheme.typography.titleMedium,
          )
          Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedButton(
                onClick = onOpenOverlaySettings,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("home_overlay_btn"),
            ) {
              Icon(Icons.Outlined.Layers, contentDescription = null)
              Text("  Overlay")
            }
            OutlinedButton(
                onClick = onOpenMarketplace,
                modifier =
                    Modifier.weight(1f).heightIn(min = 48.dp).testTag("home_marketplace_btn"),
            ) {
              Icon(Icons.Outlined.AccessibilityNew, contentDescription = null)
              Text("  Providers")
            }
          }
          OutlinedButton(
              onClick = onOpenCodebase,
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("home_codebase_btn"),
          ) {
            Icon(Icons.Outlined.Code, contentDescription = null)
            Text("  Native Kotlin Codebase Explorer")
            Spacer(modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null)
          }
        }

        if (recentTasks.isNotEmpty()) {
          KaldaSectionCard {
            Text(
                text = "Latest Task Run",
                style = MaterialTheme.typography.titleMedium,
            )
            val latest = recentTasks.first()
            Text(
                text = "${latest.command} (${latest.status})",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = latest.summary.take(180),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }
  }
}
