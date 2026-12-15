package com.example.ui.screens

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.prefs.UserPreferences
import com.example.permissions.PermissionInspector
import com.example.permissions.PermissionSnapshot

@Composable
fun SettingsScreen(
    prefs: UserPreferences,
    permissions: PermissionSnapshot,
    overlayRunning: Boolean,
    onDarkThemeChange: (Boolean) -> Unit,
    onAutoFallbackChange: (Boolean) -> Unit,
    onVoiceTtsChange: (Boolean) -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenCodebase: () -> Unit,
    modifier: Modifier = Modifier,
) {
  LazyColumn(
      modifier = modifier.fillMaxSize(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    item {
      Column(
          modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(text = "Settings", style = MaterialTheme.typography.headlineSmall)
          Text(
              text = "v${BuildConfig.VERSION_NAME}",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.primary,
          )
        }

        KaldaSectionCard {
          Text(text = "System & Permissions", style = MaterialTheme.typography.titleMedium)
          OutlinedButton(
              onClick = onOpenPermissions,
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("settings_permissions_btn"),
          ) {
            Icon(Icons.Outlined.Security, contentDescription = null)
            Text("  Permissions Center")
            Spacer(modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null)
          }
          StatusDotText(
              label = "Accessibility",
              active = permissions.accessibilityReady,
              activeText = "Enabled",
              inactiveText = "Disabled",
          )
          OutlinedButton(
              onClick = onOpenOverlaySettings,
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("settings_overlay_btn"),
          ) {
            Icon(Icons.Outlined.Layers, contentDescription = null)
            Text("  Floating Assistant Settings")
            Spacer(modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null)
          }
          StatusDotText(
              label = "Overlay Service",
              active = overlayRunning,
              activeText = "Active",
              inactiveText = "Stopped",
          )
          OutlinedButton(
              onClick = onOpenCodebase,
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("settings_codebase_btn"),
          ) {
            Icon(Icons.Outlined.Code, contentDescription = null)
            Text("  Native Kotlin Codebase Explorer")
            Spacer(modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null)
          }
        }

        KaldaSectionCard {
          Text(text = "Behavior & Appearance", style = MaterialTheme.typography.titleMedium)
          SettingToggleRow(
              title = "Dark Theme",
              subtitle = "OLED-friendly Material 3 neutral dark palette",
              checked = prefs.darkTheme,
              onCheckedChange = onDarkThemeChange,
              tag = "settings_dark_theme_switch",
          )
          SettingToggleRow(
              title = "Automatic Provider Fallback",
              subtitle = "Fail over to secondary enabled AI provider on network/rate-limit errors",
              checked = prefs.autoFallbackEnabled,
              onCheckedChange = onAutoFallbackChange,
              tag = "settings_fallback_switch",
          )
          SettingToggleRow(
              title = "Voice Spoken Replies (TTS)",
              subtitle = "Speak completed assistant responses via Android Text-to-Speech",
              checked = prefs.voiceTtsEnabled,
              onCheckedChange = onVoiceTtsChange,
              tag = "settings_tts_switch",
          )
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
      modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(modifier = Modifier.weight(1f)) {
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

  LazyColumn(
      modifier = modifier.fillMaxSize(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    item {
      Column(
          modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        SubScreenTopBar(title = "Android Permissions", onBack = onBack, backTag = "permissions_back_btn")

        PermissionActionCard(
            title = "Accessibility Service",
            explanation =
                "Required to see active app screens (Chrome, Google, YouTube), click/type/scroll, and summon KALDA anywhere when pressing Volume Up + Volume Down together.",
            granted = permissions.accessibilityReady,
            buttonLabel = "Open Accessibility Settings",
            buttonTag = "perm_accessibility_btn",
            onAction = {
              runCatching { context.startActivity(PermissionInspector.accessibilitySettingsIntent()) }
            },
        )
        PermissionActionCard(
            title = "Display Over Other Apps",
            explanation =
                "Required for the draggable floating assistant bubble and quick command panel over Chrome or YouTube.",
            granted = permissions.overlayGranted,
            buttonLabel = "Open Overlay Settings",
            buttonTag = "perm_overlay_btn",
            onAction = {
              runCatching { context.startActivity(PermissionInspector.overlaySettingsIntent(context)) }
            },
        )
        PermissionActionCard(
            title = "Microphone (Optional)",
            explanation =
                "Enables live voice commands through Android SpeechRecognizer. App remains fully usable via keyboard if denied.",
            granted = permissions.microphoneGranted,
            buttonLabel = "Request Microphone",
            buttonTag = "perm_mic_btn",
            onAction = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
        )
        PermissionActionCard(
            title = "Notifications (Optional)",
            explanation =
                "Displays persistent foreground controls while the floating assistant overlay is running.",
            granted = permissions.notificationsGranted,
            buttonLabel = "Configure Notifications",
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
        PermissionActionCard(
            title = "Battery Optimization Exemption (Optional)",
            explanation =
                "Helps prevent background termination during active overlay sessions on 4 GB RAM devices.",
            granted = permissions.batteryOptimizationIgnored,
            buttonLabel = "Battery Settings",
            buttonTag = "perm_battery_btn",
            onAction = {
              runCatching {
                context.startActivity(PermissionInspector.batteryOptimizationIntent(context))
              }
            },
        )
        OutlinedButton(
            onClick = onRefresh,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("perm_refresh_btn"),
        ) {
          Text("Re-check Permissions")
        }
      }
    }
  }
}

@Composable
private fun PermissionActionCard(
    title: String,
    explanation: String,
    granted: Boolean,
    buttonLabel: String,
    buttonTag: String,
    onAction: () -> Unit,
) {
  KaldaSectionCard {
    Text(text = title, style = MaterialTheme.typography.titleMedium)
    StatusDotText(
        label = "Status",
        active = granted,
        activeText = "Granted",
        inactiveText = "Denied / Not enabled",
    )
    Text(
        text = explanation,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedButton(
        onClick = onAction,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(buttonTag),
    ) {
      Text(buttonLabel)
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
      verticalArrangement = Arrangement.spacedBy(12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    item {
      Column(
          modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        SubScreenTopBar(
            title = "Floating Assistant Settings",
            onBack = onBack,
            backTag = "overlay_back_btn",
        )

        KaldaSectionCard {
          Text(text = "Overlay Service Control", style = MaterialTheme.typography.titleMedium)
          StatusDotText(
              label = "Overlay Service",
              active = overlayRunning,
              activeText = overlayStatus,
              inactiveText =
                  if (overlayPermissionGranted) "Ready" else "Overlay permission required",
          )
          Button(
              onClick = onToggleService,
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("overlay_toggle_service_btn"),
          ) {
            Text(if (overlayRunning) "Stop Floating Overlay" else "Start Floating Overlay")
          }
          Text(
              text = "Shortcut: With Accessibility Service enabled, press Volume Up + Volume Down at the same time anywhere on your phone to bring KALDA onto your screen.",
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
                  label = { Text("${sizeDp}dp") },
                  modifier = Modifier.heightIn(min = 48.dp).testTag("overlay_size_$sizeDp"),
              )
            }
          }

          SettingToggleRow(
              title = "Snap to Nearest Screen Edge",
              subtitle = "Automatically aligns bubble to left or right edge after dragging",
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
              "com.example.accessibility",
              "Native AccessibilityService, node tree capture, gestures, clicks, text input",
              "AccessibilityModels.kt, KaldaAccessibilityService.kt",
          ),
          CodeModuleDescriptor(
              "com.example.overlay",
              "WindowManager foreground overlay bubble, 720x1600 bounds clamping, quick panel",
              "OverlayBoundsCalculator.kt, KaldaOverlayService.kt",
          ),
          CodeModuleDescriptor(
              "com.example.ai",
              "Gemini REST/SSE, OpenRouter/Custom OpenAI-compatible client, failover gateway",
              "AiModels.kt, AiHttpClientFactory.kt, GeminiProviderClient.kt, OpenAiCompatibleProviderClient.kt, AiProviderGateway.kt",
          ),
          CodeModuleDescriptor(
              "com.example.engine",
              "Autonomous task planner, allowlisted validation, execution & cancellation loop",
              "AutonomousTaskEngine.kt",
          ),
          CodeModuleDescriptor(
              "com.example.security",
              "Android Keystore AES-GCM vault, SSRF/HTTPS URL validator, ToolRegistry",
              "SecureCredentialVault.kt, UrlAndHostValidator.kt, ToolRegistry.kt",
          ),
          CodeModuleDescriptor(
              "com.example.data",
              "Room entities/DAOs, DataStore preferences, unified KaldaRepository",
              "Entities.kt, Daos.kt, KaldaDatabase.kt, UserPreferencesRepository.kt, KaldaRepository.kt",
          ),
          CodeModuleDescriptor(
              "com.example.voice",
              "SpeechRecognizer voice input and TextToSpeech spoken output",
              "VoiceController.kt",
          ),
      )

  LazyColumn(
      modifier = modifier.fillMaxSize(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    item {
      Column(
          modifier = Modifier.fillMaxWidth().widthIn(max = 760.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        SubScreenTopBar(
            title = "Native Kotlin Codebase",
            onBack = onBack,
            backTag = "codebase_back_btn",
        )
        KaldaSectionCard {
          Text(text = "Build & Runtime Diagnostics", style = MaterialTheme.typography.titleMedium)
          Text(
              text = "Application ID: ${BuildConfig.APPLICATION_ID}\nVersion: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\nAndroid API: ${Build.VERSION.SDK_INT}\nDevice RAM: $availRamMb MB free / $totalRamMb MB total",
              style = MaterialTheme.typography.labelSmall,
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
        Text(
            text = mod.files,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
        )
      }
    }
  }
}

@Composable
private fun SubScreenTopBar(title: String, onBack: () -> Unit, backTag: String) {
  Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    IconButton(
        onClick = onBack,
        modifier = Modifier.testTag(backTag),
    ) {
      Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
    }
    Text(text = title, style = MaterialTheme.typography.headlineSmall)
  }
}
