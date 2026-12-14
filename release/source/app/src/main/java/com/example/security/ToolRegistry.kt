package com.example.security

enum class ToolName(val wireName: String) {
  OPEN_APP("open_app"),
  OPEN_URL("open_url"),
  CLICK_ELEMENT("click_element"),
  LONG_CLICK_ELEMENT("long_click_element"),
  INPUT_TEXT("input_text"),
  SCROLL("scroll"),
  SWIPE("swipe"),
  GO_BACK("go_back"),
  GO_HOME("go_home"),
  READ_SCREEN("read_screen"),
  WAIT("wait"),
  STOP_TASK("stop_task");

  companion object {
    fun fromWire(value: String): ToolName? = entries.firstOrNull { it.wireName == value.trim().lowercase() }
  }
}

data class AgentAction(
    val tool: ToolName,
    val target: String = "",
    val text: String = "",
    val direction: String = "down",
    val durationMs: Long = 500L,
    val requiresConfirmation: Boolean = false,
    val userConfirmed: Boolean = false,
)

sealed interface ActionValidationResult {
  data class Allowed(val action: AgentAction) : ActionValidationResult

  data class NeedsConfirmation(val action: AgentAction, val reason: String) : ActionValidationResult

  data class Rejected(val reason: String) : ActionValidationResult
}

object ToolRegistry {

  private val ALLOWED_DIRECTIONS = setOf("up", "down", "left", "right", "forward", "backward")
  private val SENSITIVE_KEYWORDS =
      listOf(
          "password",
          "passcode",
          "pin code",
          "cvv",
          "credit card",
          "bank transfer",
          "wire transfer",
          "confirm payment",
          "pay now",
          "delete account",
          "factory reset",
          "uninstall",
          "rm -rf",
          "su -c",
      )

  fun validateRawToolCall(
      rawToolName: String,
      target: String = "",
      text: String = "",
      direction: String = "down",
      durationMs: Long = 500L,
      userConfirmed: Boolean = false,
  ): ActionValidationResult {
    val tool = ToolName.fromWire(rawToolName)
        ?: return ActionValidationResult.Rejected("Tool '$rawToolName' is not in the allowlisted registry.")

    return validateAction(
        AgentAction(
            tool = tool,
            target = target.trim(),
            text = text,
            direction = direction.trim().lowercase().ifEmpty { "down" },
            durationMs = durationMs.coerceIn(100L, 10_000L),
            userConfirmed = userConfirmed,
        )
    )
  }

  fun validateAction(action: AgentAction): ActionValidationResult {
    // Block shell/command injection patterns in any parameter
    val combined = "${action.target} ${action.text}".lowercase()
    if (combined.contains(";/") || combined.contains("&&") || combined.contains("`")) {
      return ActionValidationResult.Rejected("Blocked unsafe command delimiter in action payload.")
    }

    when (action.tool) {
      ToolName.OPEN_APP -> {
        if (action.target.isBlank()) {
          return ActionValidationResult.Rejected("open_app requires a target app name or package.")
        }
      }
      ToolName.OPEN_URL -> {
        when (val urlCheck = UrlAndHostValidator.validateNavigationUrl(action.target)) {
          is UrlValidationResult.Invalid -> return ActionValidationResult.Rejected(urlCheck.reason)
          is UrlValidationResult.Valid -> Unit
        }
      }
      ToolName.CLICK_ELEMENT,
      ToolName.LONG_CLICK_ELEMENT -> {
        if (action.target.isBlank()) {
          return ActionValidationResult.Rejected("${action.tool.wireName} requires a target label or node ID.")
        }
      }
      ToolName.INPUT_TEXT -> {
        if (action.text.isEmpty()) {
          return ActionValidationResult.Rejected("input_text requires non-empty text.")
        }
      }
      ToolName.SCROLL,
      ToolName.SWIPE -> {
        if (action.direction !in ALLOWED_DIRECTIONS) {
          return ActionValidationResult.Rejected("Invalid scroll/swipe direction '${action.direction}'.")
        }
      }
      ToolName.GO_BACK,
      ToolName.GO_HOME,
      ToolName.READ_SCREEN,
      ToolName.WAIT,
      ToolName.STOP_TASK -> Unit
    }

    val hitsSensitive =
        SENSITIVE_KEYWORDS.any { keyword ->
          action.target.lowercase().contains(keyword) || action.text.lowercase().contains(keyword)
        }
    if ((hitsSensitive || action.requiresConfirmation) && !action.userConfirmed) {
      return ActionValidationResult.NeedsConfirmation(
          action = action.copy(requiresConfirmation = true),
          reason = "Sensitive action requires explicit user approval before execution.",
      )
    }

    return ActionValidationResult.Allowed(action)
  }
}
