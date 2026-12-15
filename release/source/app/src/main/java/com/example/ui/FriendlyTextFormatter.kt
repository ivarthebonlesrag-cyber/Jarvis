package com.example.ui

import com.example.data.local.TaskStepEntity

/**
 * Pure presentation helper for KALDA AI 2.3.0:
 * converts internal error messages and raw action records into calm, human-friendly text
 * without exposing stack traces, package IDs, or raw debug logs.
 */
object FriendlyTextFormatter {

  fun formatError(raw: String?, usedOpenRouterFallback: Boolean = false): String {
    val clean = raw.orEmpty().trim()
    val lower = clean.lowercase()

    return when {
      lower.contains("429") || lower.contains("rate limit") || lower.contains("quota") -> {
        if (usedOpenRouterFallback || lower.contains("openrouter")) {
          "Gemini is rate limited, using OpenRouter for now."
        } else {
          "Gemini is rate limited right now. Please wait a moment or enable OpenRouter helper."
        }
      }
      lower.contains("401") || lower.contains("403") || lower.contains("auth failed") -> {
        "Your API key was rejected. Open API Keys to check or test your key."
      }
      lower.contains("missing") && lower.contains("key") -> {
        "Add an API key in API Keys to get started."
      }
      lower.contains("accessibility") -> {
        "Turn on KALDA Accessibility in Permissions so I can read and tap the screen."
      }
      lower.contains("overlay") -> {
        "Turn on Display Over Other Apps in Permissions to use the floating assistant."
      }
      lower.contains("timeout") ||
          lower.contains("unknownhost") ||
          lower.contains("connect") ||
          lower.contains("network error") ||
          lower.contains("socket") -> {
        "Connection issue. Check your internet connection and try again."
      }
      lower.contains("503") || lower.contains("504") || lower.contains("unavailable") -> {
        if (usedOpenRouterFallback) {
          "Gemini is temporarily busy, using OpenRouter for now."
        } else {
          "The AI service is temporarily busy. Please try again in a few seconds."
        }
      }
      lower.contains("exception") || lower.contains("\n\tat ") || lower.contains("java.") -> {
        "Something went wrong while completing that step. Please try again."
      }
      clean.isBlank() -> "Something didn't work as expected. Please try again."
      else -> {
        // Strip trailing bracketed model/log lines if any slipped through
        clean
            .lineSequence()
            .firstOrNull { line ->
              val t = line.trim()
              t.isNotEmpty() && !t.startsWith("[") && !t.startsWith("Total:")
            }
            ?.take(160)
            ?: "Couldn't complete the request. Please try again."
      }
    }
  }

  fun formatAssistantReply(raw: String): String {
    val lines =
        raw.lineSequence()
            .map { it.trim() }
            .filter { line ->
              line.isNotEmpty() &&
                  !line.startsWith("[") &&
                  !line.startsWith("Total:") &&
                  !line.startsWith("App:") &&
                  !line.startsWith("#") &&
                  !line.startsWith("Blocked ") &&
                  !line.endsWith("ms)")
            }
            .toList()
    return if (lines.isNotEmpty()) {
      lines.joinToString("\n")
    } else {
      val fallbackLine = raw.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
      if (fallbackLine.startsWith("Stopped:")) formatError(fallbackLine)
      else fallbackLine.ifBlank { "Done." }
    }
  }

  fun formatProviderLabel(providerUsed: String?, fallbackActive: Boolean = false): String? {
    val p = providerUsed.orEmpty().trim()
    if (p.isBlank()) return null
    return when {
      fallbackActive || p.contains("Fallback", ignoreCase = true) ->
          "Gemini is rate limited, using OpenRouter for now"
      p.contains("Gemini", ignoreCase = true) -> "Gemini · Leader"
      p.contains("OpenRouter", ignoreCase = true) -> "OpenRouter · Helper"
      else -> p
    }
  }

  fun formatStepTitle(step: TaskStepEntity): String {
    val target = step.target.trim().take(36)
    return when (step.toolName.lowercase()) {
      "open_app" -> if (target.isNotEmpty()) "Open ${friendlyName(target)}" else "Open app"
      "open_url" -> {
        val host =
            target
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore("/")
                .ifBlank { "website" }
        "Open $host"
      }
      "click_element" -> if (target.isNotEmpty()) "Tap $target" else "Tap item"
      "long_click_element" -> if (target.isNotEmpty()) "Hold $target" else "Long press"
      "double_tap" -> if (target.isNotEmpty()) "Double-tap $target" else "Double-tap"
      "drag" -> "Drag item"
      "input_text" -> if (target.isNotEmpty()) "Type in $target" else "Type text"
      "clear_text" -> "Clear text"
      "press_enter" -> "Press Enter"
      "scroll" -> if (target.isNotEmpty()) "Scroll to $target" else "Scroll screen"
      "swipe" -> "Swipe screen"
      "go_back" -> "Go back"
      "go_home" -> "Go Home"
      "open_recents" -> "Open recent apps"
      "open_notifications" -> "Open notifications"
      "read_screen" -> "Read screen"
      "wait" -> "Wait for screen"
      "stop_task" -> "Stop task"
      else -> step.toolName.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }
  }

  fun formatDuration(ms: Long): String {
    if (ms <= 0L) return ""
    return if (ms < 1000L) "${ms}ms" else String.format("%.1fs", ms / 1000.0)
  }

  private fun friendlyName(raw: String): String {
    return when (raw.lowercase()) {
      "com.android.chrome", "chrome" -> "Chrome"
      "com.google.android.youtube", "youtube" -> "YouTube"
      "com.android.settings", "settings" -> "Settings"
      "com.google.android.googlequicksearchbox", "google" -> "Google"
      else -> raw.substringAfterLast('.').replaceFirstChar { it.uppercase() }
    }
  }
}
