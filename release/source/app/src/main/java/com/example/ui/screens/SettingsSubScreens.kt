package com.example.ui.screens

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.accessibility.AccessibilitySnapshot
import com.example.data.prefs.UserPreferences
import com.example.permissions.PermissionInspector
import com.example.permissions.PermissionSnapshot
import com.example.ui.PlaygroundState
import com.example.ui.theme.KALDA_TRANSITION_MS
import com.example.ui.theme.LocalKaldaColors

@Composable
fun SettingsScreen(
    prefs: UserPreferences,
    permissions: PermissionSnapshot,
    overlayRunning: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    onAutoFallbackChange: (Boolean) -> Unit,
    onSmartSpeedChange: (Boolean) -> Unit,
    onVoiceTtsChange: (Boolean) -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenCodebase: () -> Unit,
    accessibilitySnapshot: AccessibilitySnapshot,
    playgroundState: PlaygroundState,
    onPlaygroundButtonTap: () -> Unit,
    onPlaygroundTextChange: (String) -> Unit,
    onPlaygroundSelectItem: (String) -> Unit,
    onPlaygroundNavTrigger: () -> Unit,
    onRunPlaygroundSelfTest: () -> Unit,
    modifier: Modifier = Modifier,
) {
  var showDiagnosticsLab by rememberSaveable { mutableStateOf(false) }

  val grantedCount =
      listOf(
              permissions.accessibilityReady,
              permissions.overlayGranted,
              permissions.microphoneGranted,
              permissions.notificationsGranted,
              permissions.batteryOptimizationIgnored,
          )
          .count { it }

  LazyColumn(
      modifier = modifier.fillMaxSize(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    item {
      Column(
          modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
          verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(text = "Settings", style = MaterialTheme.typography.headlineSmall)
          Surface(
              shape = RoundedCornerShape(16.dp),
              color = MaterialTheme.colorScheme.surfaceContainer,
              border = BorderStroke(1.dp, LocalKaldaColors.current.subtleBorder),
          ) {
            Text(
                text = "v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
          }
        }

        KaldaSectionCard {
          Text(text = "System & Permissions", style = MaterialTheme.typography.titleMedium)
          OutlinedButton(
              onClick = onOpenPermissions,
              shape = RoundedCornerShape(16.dp),
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("settings_permissions_btn"),
          ) {
            Icon(Icons.Outlined.Security, contentDescription = null, modifier = Modifier.size(18.dp))
            Text("  Permissions Checklist ($grantedCount/5)")
            Spacer(modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
          }
          StatusDotText(
              label = "Accessibility",
              active = permissions.accessibilityReady,
              activeText = "Ready",
              inactiveText = "Needs setup",
          )
          OutlinedButton(
              onClick = onOpenOverlaySettings,
              shape = RoundedCornerShape(16.dp),
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("settings_overlay_btn"),
          ) {
            Icon(Icons.Outlined.Layers, contentDescription = null, modifier = Modifier.size(18.dp))
            Text("  Floating Assistant")
            Spacer(modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
          }
          StatusDotText(
              label = "Floating Bubble",
              active = overlayRunning,
              activeText = "Active",
              inactiveText = "Stopped",
          )
          OutlinedButton(
              onClick = onOpenCodebase,
              shape = RoundedCornerShape(16.dp),
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("settings_codebase_btn"),
          ) {
            Icon(Icons.Outlined.Code, contentDescription = null, modifier = Modifier.size(18.dp))
            Text("  Runtime & App Info")
            Spacer(modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
          }
        }

        KaldaSectionCard {
          Text(text = "Assistant Preferences", style = MaterialTheme.typography.titleMedium)
          SettingToggleRow(
              title = "Obsidian Dark Theme",
              subtitle = "Dark obsidian surface with indigo accent",
              checked = prefs.darkTheme,
              onCheckedChange = onDarkThemeChange,
              tag = "settings_dark_theme_switch",
          )
          SettingToggleRow(
              title = "Smart Speed Routing",
              subtitle = "Use fast models for simple steps and escalate when needed",
              checked = prefs.smartSpeedRouting,
              onCheckedChange = onSmartSpeedChange,
              tag = "settings_smart_speed_switch",
          )
          SettingToggleRow(
              title = "OpenRouter Helper Failover",
              subtitle = "Use OpenRouter automatically if Gemini is rate limited",
              checked = prefs.autoFallbackEnabled,
              onCheckedChange = onAutoFallbackChange,
              tag = "settings_fallback_switch",
          )
          SettingToggleRow(
              title = "Spoken Voice Replies",
              subtitle = "Read completed replies aloud via Android Text-to-Speech",
              checked = prefs.voiceTtsEnabled,
              onCheckedChange = onVoiceTtsChange,
              tag = "settings_tts_switch",
          )
        }

        KaldaSectionCard {
          Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
              Icon(
                  imageVector = Icons.Outlined.Science,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(20.dp),
              )
              Text(text = "Screen Self-Test Lab", style = MaterialTheme.typography.titleMedium)
            }
            OutlinedButton(
                onClick = { showDiagnosticsLab = !showDiagnosticsLab },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.heightIn(min = 48.dp).testTag("settings_lab_toggle"),
            ) {
              Text(if (showDiagnosticsLab) "Hide" else "Open")
            }
          }

          AnimatedVisibility(
              visible = showDiagnosticsLab,
              enter = fadeIn(tween(KALDA_TRANSITION_MS)) + expandVertically(tween(KALDA_TRANSITION_MS)),
              exit = fadeOut(tween(KALDA_TRANSITION_MS)) + shrinkVertically(tween(KALDA_TRANSITION_MS)),
          ) {
            val labItems = remember { listOf("Item 1", "Item 2", "Item 3") }
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(
                  text = "Status: ${playgroundState.lastAccessibilityLog}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.testTag("playground_log_text"),
              )
              Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Button(
                    onClick = onPlaygroundButtonTap,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("test_playground_button"),
                ) {
                  Text("Trigger Action (${playgroundState.buttonClicks})")
                }
                OutlinedButton(
                    onClick = onPlaygroundNavTrigger,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("test_playground_nav_button"),
                ) {
                  Text("Nav Event (${playgroundState.navigationCount})")
                }
              }
              OutlinedTextField(
                  value = playgroundState.textFieldValue,
                  onValueChange = onPlaygroundTextChange,
                  label = { Text("Test Input") },
                  modifier = Modifier.fillMaxWidth().testTag("test_playground_input"),
              )
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                labItems.forEach { item ->
                  FilterChip(
                      selected = playgroundState.selectedItem == item,
                      onClick = { onPlaygroundSelectItem(item) },
                      shape = RoundedCornerShape(16.dp),
                      label = { Text(item) },
                      modifier = Modifier.heightIn(min = 48.dp).testTag("playground_item_$item"),
                  )
                }
              }
              OutlinedButton(
                  onClick = onRunPlaygroundSelfTest,
                  shape = RoundedCornerShape(16.dp),
                  modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("test_playground_selftest"),
              ) {
                Text("Run Task Engine Action Test")
              }
              Text(
                  text = accessibilitySnapshot.summaryText(8),
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String,
) {
  Row(
      modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(text = title, style = MaterialTheme.typography.bodyLarge)
      Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = Modifier.testTag(tag),
    )
  }
}

@Composable
fun PermissionsScreen(
    permissions: PermissionSnapshot,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val micLauncher =
      rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onRefresh() }
  val notifLauncher =
      rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onRefresh() }

  val grantedCount =
      listOf(
              permissions.accessibilityReady,
              permissions.overlayGranted,
              permissions.microphoneGranted,
              permissions.notificationsGranted,
              permissions.batteryOptimizationIgnored,
          )
          .count { it }

  LazyColumn(
      modifier = modifier.fillMaxSize(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    item {
      Column(
          modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        SubScreenTopBar(
            title = "Permissions Checklist",
            onBack = onBack,
            backTag = "permissions_back_btn",
        )

        Text(
            text = "$grantedCount of 5 permissions granted. Green items are ready; tap any missing item to fix in one step.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        PermissionChecklistRow(
            title = "Accessibility Service",
            explanation =
                "Lets KALDA read screens, tap buttons, scroll, and launch with Volume Up + Down.",
            granted = permissions.accessibilityReady,
            required = true,
            fixLabel = "Enable Accessibility",
            buttonTag = "perm_accessibility_btn",
            onAction = {
              runCatching { context.startActivity(PermissionInspector.accessibilitySettingsIntent()) }
            },
        )
        PermissionChecklistRow(
            title = "Display Over Other Apps",
            explanation = "Required for the floating K bubble, mini bar, and panel over any app.",
            granted = permissions.overlayGranted,
            required = true,
            fixLabel = "Enable Overlay",
            buttonTag = "perm_overlay_btn",
            onAction = {
              runCatching { context.startActivity(PermissionInspector.overlaySettingsIntent(context)) }
            },
        )
        PermissionChecklistRow(
            title = "Microphone",
            explanation = "Enables hands-free voice commands via Android SpeechRecognizer.",
            granted = permissions.microphoneGranted,
            required = false,
            fixLabel = "Allow Microphone",
            buttonTag = "perm_mic_btn",
            onAction = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
        )
        PermissionChecklistRow(
            title = "Notifications",
            explanation = "Shows active status while the floating assistant bubble is running.",
            granted = permissions.notificationsGranted,
            required = false,
            fixLabel = "Allow Notifications",
            buttonTag = "perm_notif_btn",
            onAction = {
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
              } else {
                runCatching {
                  context.startActivity(PermissionInspector.notificationSettingsIntent(context))
                }
              }
            },
        )
        PermissionChecklistRow(
            title = "Battery Unrestricted",
            explanation = "Keeps the floating assistant responsive while switching apps.",
            granted = permissions.batteryOptimizationIgnored,
            required = false,
            fixLabel = "Allow Unrestricted",
            buttonTag = "perm_battery_btn",
            onAction = {
              runCatching {
                context.startActivity(PermissionInspector.batteryOptimizationIntent(context))
              }
            },
        )

        OutlinedButton(
            onClick = onRefresh,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("perm_refresh_btn"),
        ) {
          Text("Re-check Permissions")
        }
      }
    }
  }
}

@Composable
private fun PermissionChecklistRow(
    title: String,
    explanation: String,
    granted: Boolean,
    required: Boolean,
    fixLabel: String,
    buttonTag: String,
    onAction: () -> Unit,
) {
  val semantic = LocalKaldaColors.current
  val borderColor = if (granted) semantic.success else semantic.subtleBorder
  Surface(
      shape = RoundedCornerShape(16.dp),
      color = MaterialTheme.colorScheme.surfaceContainer,
      border = BorderStroke(1.dp, borderColor),
      modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
            imageVector =
                if (granted) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
            contentDescription = if (granted) "Granted" else "Not granted",
            tint =
                if (granted) semantic.success
                else if (required) semantic.warning
                else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
          Text(text = title, style = MaterialTheme.typography.titleMedium)
          Text(
              text =
                  if (granted) "Granted"
                  else if (required) "Required · Tap below to enable"
                  else "Optional · Not enabled",
              style = MaterialTheme.typography.labelMedium,
              color =
                  if (granted) semantic.success
                  else if (required) semantic.warning
                  else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      Text(
          text = explanation,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (granted) {
        OutlinedButton(
            onClick = onAction,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(buttonTag),
        ) {
          Text("Granted · Open Settings")
        }
      } else {
        Button(
            onClick = onAction,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(buttonTag),
        ) {
          Text(fixLabel)
        }
      }
    }
  }
}

@Composable
fun OverlaySettingsScreen(
    prefs: UserPreferences,
    overlayRunning: Boolean,
    overlayStatus: String,
    overlayPermissionGranted: Boolean,
    onToggleService: () -> Unit,
    onOpacityChange: (Float) -> Unit,
    onBubbleSizeChange: (Int) -> Unit,
    onSnapToEdgeChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
  LazyColumn(
      modifier = modifier.fillMaxSize(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    item {
      Column(
          modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
          verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        SubScreenTopBar(
            title = "Floating Assistant",
            onBack = onBack,
            backTag = "overlay_back_btn",
        )

        KaldaSectionCard {
          Text(text = "Overlay Control", style = MaterialTheme.typography.titleMedium)
          StatusDotText(
              label = "Overlay Service",
              active = overlayRunning,
              activeText = overlayStatus,
              inactiveText =
                  if (overlayPermissionGranted) "Ready" else "Overlay permission required",
          )
          Button(
              onClick = onToggleService,
              shape = RoundedCornerShape(16.dp),
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("overlay_toggle_service_btn"),
          ) {
            Text(if (overlayRunning) "Stop Floating Overlay" else "Start Floating Overlay")
          }
          Text(
              text =
                  "Shortcut: Press Volume Up + Volume Down together anywhere on your phone to bring KALDA on screen.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        KaldaSectionCard {
          Text(text = "Bubble Geometry & Behavior", style = MaterialTheme.typography.titleMedium)
          Text(
              text = "Bubble Opacity: ${(prefs.overlayOpacity * 100).toInt()}%",
              style = MaterialTheme.typography.bodyMedium,
          )
          Slider(
              value = prefs.overlayOpacity,
              onValueChange = onOpacityChange,
              valueRange = 0.45f..1.0f,
              modifier = Modifier.testTag("overlay_opacity_slider"),
          )

          Text(text = "Bubble Size", style = MaterialTheme.typography.bodyMedium)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(48, 56, 64).forEach { sizeDp ->
              FilterChip(
                  selected = prefs.overlayBubbleSizeDp == sizeDp,
                  onClick = { onBubbleSizeChange(sizeDp) },
                  shape = RoundedCornerShape(16.dp),
                  label = { Text("${sizeDp}dp") },
                  modifier = Modifier.heightIn(min = 48.dp).testTag("overlay_size_$sizeDp"),
              )
            }
          }

          SettingToggleRow(
              title = "Snap to Nearest Screen Edge",
              subtitle = "Aligns the K bubble to the left or right edge after dragging",
              checked = prefs.overlaySnapToEdge,
              onCheckedChange = onSnapToEdgeChange,
              tag = "overlay_snap_switch",
          )
        }
      }
    }
  }
}

data class CodeModuleDescriptor(val packageName: String, val role: String, val files: String)

@Composable
fun CodebaseExplorerScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val memInfo = ActivityManager.MemoryInfo()
  val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
  am?.getMemoryInfo(memInfo)
  val totalRamMb = (memInfo.totalMem / (1024 * 1024)).coerceAtLeast(1)
  val availRamMb = (memInfo.availMem / (1024 * 1024)).coerceAtLeast(0)

  val modules =
      listOf(
          CodeModuleDescriptor(
              "Accessibility Engine",
              "Screen reading, numbered node overlays, gestures, clicks, and text input",
              "AccessibilityModels.kt, KaldaAccessibilityService.kt",
          ),
          CodeModuleDescriptor(
              "Floating Overlay",
              "56dp K bubble, draggable mini bar, expandable panel with step list",
              "OverlayBoundsCalculator.kt, KaldaOverlayService.kt",
          ),
          CodeModuleDescriptor(
              "AI Providers",
              "Gemini leader client, OpenRouter helper client, and failover gateway",
              "AiModels.kt, GeminiProviderClient.kt, OpenAiCompatibleProviderClient.kt, AiProviderGateway.kt",
          ),
          CodeModuleDescriptor(
              "Task Planner",
              "Multi-step action loop, verification, and cancellation handling",
              "AutonomousTaskEngine.kt",
          ),
          CodeModuleDescriptor(
              "Security & Storage",
              "Keystore encrypted credentials, Room history, and DataStore preferences",
              "SecureCredentialVault.kt, KaldaDatabase.kt, KaldaRepository.kt",
          ),
      )

  LazyColumn(
      modifier = modifier.fillMaxSize(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    item {
      Column(
          modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        SubScreenTopBar(
            title = "Runtime & App Info",
            onBack = onBack,
            backTag = "codebase_back_btn",
        )
        KaldaSectionCard {
          Text(text = "Build & Runtime Diagnostics", style = MaterialTheme.typography.titleMedium)
          Text(
              text =
                  "Application ID: ${BuildConfig.APPLICATION_ID}\nVersion: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\nAndroid API: ${Build.VERSION.SDK_INT}\nMemory: $availRamMb MB free / $totalRamMb MB total",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    items(modules, key = { it.packageName }) { mod ->
      KaldaSectionCard(modifier = Modifier.widthIn(max = 760.dp)) {
        Text(text = mod.packageName, style = MaterialTheme.typography.titleSmall)
        Text(
            text = mod.role,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun SubScreenTopBar(title: String, onBack: () -> Unit, backTag: String) {
  Row(
      modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    IconButton(
        onClick = onBack,
        modifier = Modifier.size(48.dp).testTag(backTag),
    ) {
      Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
    }
    Text(text = title, style = MaterialTheme.typography.headlineSmall)
  }
}
