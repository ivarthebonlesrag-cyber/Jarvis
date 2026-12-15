package com.example.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import com.example.accessibility.AccessibilityActionPerformer
import com.example.accessibility.AccessibilityActionResult
import com.example.accessibility.AccessibilityBridge
import com.example.accessibility.AccessibilitySnapshot
import com.example.ai.AiChatMessage
import com.example.ai.AiCompletionResult
import com.example.ai.AiProviderGateway
import com.example.data.local.TaskRunEntity
import com.example.data.local.TaskStepEntity
import com.example.data.repository.KaldaRepository
import com.example.security.ActionValidationResult
import com.example.security.AgentAction
import com.example.security.ToolName
import com.example.security.ToolRegistry
import com.example.security.UrlAndHostValidator
import com.example.security.UrlValidationResult
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

sealed interface TaskExecutionState {
  data object Idle : TaskExecutionState

  data class Running(val taskRunId: String, val command: String, val currentStep: String) :
      TaskExecutionState

  data class AwaitingConfirmation(
      val taskRunId: String,
      val action: AgentAction,
      val reason: String,
  ) : TaskExecutionState

  data class Completed(val taskRunId: String, val summary: String) : TaskExecutionState

  data class Error(val message: String) : TaskExecutionState
}

data class TaskOutcome(
    val taskRunId: String,
    val status: String,
    val summary: String,
    val providerUsed: String? = null,
    val modelUsed: String? = null,
    val latencyMs: Long? = null,
)

private data class PlannedTurn(
    val done: Boolean?,
    val reply: String,
    val actions: List<AgentAction>,
)

class AutonomousTaskEngine(
    private val context: Context,
    private val repository: KaldaRepository,
    private val aiGateway: AiProviderGateway = AiProviderGateway(repository),
    private val customInstructionsProvider: () -> String = { "" },
) {
  companion object {
    private const val MAX_AI_TURNS = 15
    private const val MAX_ACTIONS_PER_TURN = 5
    private val DIRECT_APP_PACKAGES =
        mapOf(
            "chrome" to "com.android.chrome",
            "google chrome" to "com.android.chrome",
            "browser" to "com.android.chrome",
            "google" to "com.google.android.googlequicksearchbox",
            "google app" to "com.google.android.googlequicksearchbox",
            "google search" to "com.google.android.googlequicksearchbox",
            "youtube" to "com.google.android.youtube",
            "youtube music" to "com.google.android.apps.youtube.music",
            "spotify" to "com.spotify.music",
            "settings" to "com.android.settings",
            "android settings" to "com.android.settings",
            "play store" to "com.android.vending",
            "gmail" to "com.google.android.gm",
            "maps" to "com.google.android.apps.maps",
            "google maps" to "com.google.android.apps.maps",
            "messages" to "com.google.android.apps.messaging",
            "camera" to "com.android.camera2",
            "clock" to "com.google.android.deskclock",
            "calendar" to "com.google.android.calendar",
        )
  }

  private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val activeJob = AtomicReference<Job?>(null)
  private val activeTaskId = AtomicReference<String?>(null)

  private val _state = MutableStateFlow<TaskExecutionState>(TaskExecutionState.Idle)
  val state: StateFlow<TaskExecutionState> = _state.asStateFlow()

  private var pendingActionContinuation: ((Boolean) -> Unit)? = null

  fun cancelCurrentTask() {
    val job = activeJob.getAndSet(null)
    val taskId = activeTaskId.getAndSet(null)
    pendingActionContinuation?.invoke(false)
    pendingActionContinuation = null
    job?.cancel(CancellationException("Task cancelled by user."))
    if (taskId != null) {
      engineScope.launch {
        repository.saveTaskRun(
            TaskRunEntity(
                id = taskId,
                command = "Cancelled task",
                status = "CANCELLED",
                summary = "Task stopped by user.",
                finishedAt = System.currentTimeMillis(),
            )
        )
      }
    }
    _state.value = TaskExecutionState.Completed(taskId ?: "cancelled", "Task stopped.")
  }

  fun parseDirectCommand(rawCommand: String): List<AgentAction>? {
    val trimmed = rawCommand.trim()
    val lower = trimmed.lowercase()

    if (lower == "stop" || lower == "stop the current task" || lower == "cancel task") {
      return listOf(AgentAction(ToolName.STOP_TASK))
    }
    if (lower == "go back" || lower == "back" || lower == "navigate back") {
      return listOf(AgentAction(ToolName.GO_BACK))
    }
    if (lower == "go home" || lower == "home screen") {
      return listOf(AgentAction(ToolName.GO_HOME))
    }
    if (lower == "open recents" || lower == "recents" || lower == "recent apps") {
      return listOf(AgentAction(ToolName.OPEN_RECENTS))
    }
    if (lower == "open notifications" || lower == "notifications" || lower == "show notifications") {
      return listOf(AgentAction(ToolName.OPEN_NOTIFICATIONS))
    }
    if (lower == "scroll down" || lower == "scroll up" || lower == "scroll left" || lower == "scroll right") {
      return listOf(AgentAction(ToolName.SCROLL, direction = lower.removePrefix("scroll ").trim()))
    }
    val swipeMatch = Regex("""^swipe\s+(up|down|left|right)$""", RegexOption.IGNORE_CASE).matchEntire(trimmed)
    if (swipeMatch != null) {
      return listOf(AgentAction(ToolName.SWIPE, direction = swipeMatch.groupValues[1].lowercase()))
    }
    if (lower == "read the visible page" || lower == "read screen" || lower == "observe screen") {
      return listOf(AgentAction(ToolName.READ_SCREEN))
    }
    if (lower == "open settings" || lower == "open android settings") {
      return listOf(AgentAction(ToolName.OPEN_APP, target = "settings", expectedResult = "Settings screen visible"))
    }

    // Direct pattern: "Open Chrome and visit https://openrouter.ai" (uses event-driven settle, no fixed wait)
    val visitRegex = Regex("""^open\s+chrome\s+and\s+visit\s+(\S+)$""", RegexOption.IGNORE_CASE)
    visitRegex.matchEntire(trimmed)?.let { match ->
      val url = match.groupValues[1].trim().trimEnd('.', ',')
      return listOf(
          AgentAction(ToolName.OPEN_URL, target = url, expectedResult = url),
          AgentAction(ToolName.READ_SCREEN),
      )
    }

    // Direct pattern: "Open Chrome/Google and search for <query>"
    val webSearchRegex =
        Regex(
            """^open\s+(?:chrome|google)\s+and\s+search(?:\s+for)?\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        )
    webSearchRegex.matchEntire(trimmed)?.let { match ->
      val query = match.groupValues[1].trim()
      val encoded = URLEncoder.encode(query, "UTF-8")
      return listOf(
          AgentAction(
              ToolName.OPEN_URL,
              target = "https://www.google.com/search?q=$encoded",
              expectedResult = query,
          ),
          AgentAction(ToolName.READ_SCREEN),
      )
    }

    // Direct pattern: "Open YouTube and search for <query>"
    val ytSearchRegex =
        Regex("""^open\s+youtube\s+and\s+search(?:\s+for)?\s+(.+)$""", RegexOption.IGNORE_CASE)
    ytSearchRegex.matchEntire(trimmed)?.let { match ->
      val query = match.groupValues[1].trim()
      return listOf(
          AgentAction(ToolName.OPEN_APP, target = "youtube"),
          AgentAction(ToolName.CLICK_ELEMENT, target = "Search"),
          AgentAction(ToolName.INPUT_TEXT, target = "Search", text = query),
          AgentAction(ToolName.PRESS_ENTER, target = "Search"),
          AgentAction(ToolName.READ_SCREEN),
      )
    }

    // Single-app direct launches
    if (!lower.contains(" and ") && !lower.contains(" then ")) {
      if (lower == "open chrome" || lower == "open google chrome") {
        return listOf(AgentAction(ToolName.OPEN_APP, target = "chrome"))
      }
      if (lower == "open google" || lower == "open google app") {
        return listOf(AgentAction(ToolName.OPEN_APP, target = "google"))
      }
      if (lower == "open youtube") {
        return listOf(AgentAction(ToolName.OPEN_APP, target = "youtube"))
      }
      if (lower == "open spotify") {
        return listOf(AgentAction(ToolName.OPEN_APP, target = "spotify"))
      }

      // Direct URL or bare domain (e.g. "open https://qwen.ai" or "open qwen.ai")
      val urlOnlyRegex =
          Regex("""^(?:visit|open)\s+((?:https?://)?[a-z0-9-]+(?:\.[a-z0-9-]+)+(?:/\S*)?)$""", RegexOption.IGNORE_CASE)
      urlOnlyRegex.matchEntire(trimmed)?.let { match ->
        val raw = match.groupValues[1].trim().trimEnd('.', ',')
        val fullUrl = if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) raw else "https://$raw"
        return listOf(
            AgentAction(ToolName.OPEN_URL, target = fullUrl, expectedResult = raw.removePrefix("https://").removePrefix("http://")),
            AgentAction(ToolName.READ_SCREEN),
        )
      }

      // Generic single "click <target>" / "tap <target>" / "double tap <target>" / "clear <target>"
      if (lower.startsWith("double tap ")) {
        val target = trimmed.substringAfter("tap ").trim()
        if (target.isNotEmpty()) return listOf(AgentAction(ToolName.DOUBLE_TAP, target = target))
      }
      if (lower.startsWith("click ") || lower.startsWith("tap ")) {
        val target = trimmed.substringAfter(" ").trim()
        if (target.isNotEmpty()) return listOf(AgentAction(ToolName.CLICK_ELEMENT, target = target))
      }
      if (lower.startsWith("clear ")) {
        val target = trimmed.substringAfter(" ").trim()
        return listOf(AgentAction(ToolName.CLEAR_TEXT, target = target))
      }
      if (lower == "press enter" || lower == "hit enter") {
        return listOf(AgentAction(ToolName.PRESS_ENTER))
      }
    }

    return null
  }

  suspend fun executeUserCommand(
      command: String,
      conversationId: String,
      allowFallback: Boolean,
      preferredProviderId: String? = null,
      leaderProviderId: String = "gemini_official",
      smartSpeedRouting: Boolean = true,
      performerOverride: AccessibilityActionPerformer? = null,
      onStreamingReply: ((String) -> Unit)? = null,
  ): TaskOutcome {
    val cleanCmd = command.trim()
    if (cleanCmd.isEmpty()) {
      return TaskOutcome("", "FAILED", "Command cannot be empty.")
    }

    val directPlan = parseDirectCommand(cleanCmd)
    if (directPlan != null && directPlan.size == 1 && directPlan[0].tool == ToolName.STOP_TASK) {
      cancelCurrentTask()
      return TaskOutcome("stopped", "CANCELLED", "Stopped the active task.")
    }

    val taskRunId = UUID.randomUUID().toString()
    activeTaskId.set(taskRunId)
    val startedAt = System.currentTimeMillis()
    repository.saveTaskRun(
        TaskRunEntity(
            id = taskRunId,
            command = cleanCmd,
            status = "PLANNING",
            summary = "Planning actions...",
            startedAt = startedAt,
        )
    )
    _state.value = TaskExecutionState.Running(taskRunId, cleanCmd, "Planning...")

    return try {
      val currentJob = coroutineContextJob()
      activeJob.set(currentJob)

      if (directPlan != null) {
        val outcome =
            executeActionSequence(
                taskRunId = taskRunId,
                command = cleanCmd,
                actions = directPlan,
                performerOverride = performerOverride,
                startedAt = startedAt,
                finalizeRun = false,
            )
        val totalMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
        val summaryWithTime = "${outcome.summary}\nTotal: ${formatDuration(totalMs)}"
        repository.saveTaskRun(
            TaskRunEntity(
                id = taskRunId,
                command = cleanCmd,
                status = outcome.status,
                summary = summaryWithTime.take(400),
                startedAt = startedAt,
                finishedAt = System.currentTimeMillis(),
            )
        )
        if (outcome.status != "AWAITING_CONFIRMATION") {
          _state.value = TaskExecutionState.Completed(taskRunId, summaryWithTime)
        }
        outcome.copy(summary = summaryWithTime, latencyMs = totalMs)
      } else {
        executeAiAssistedCommand(
            taskRunId = taskRunId,
            command = cleanCmd,
            conversationId = conversationId,
            allowFallback = allowFallback,
            preferredProviderId = preferredProviderId,
            leaderProviderId = leaderProviderId,
            smartSpeedRouting = smartSpeedRouting,
            performerOverride = performerOverride,
            startedAt = startedAt,
            onStreamingReply = onStreamingReply,
        )
      }
    } catch (e: CancellationException) {
      val totalMs = System.currentTimeMillis() - startedAt
      repository.saveTaskRun(
          TaskRunEntity(
              id = taskRunId,
              command = cleanCmd,
              status = "CANCELLED",
              summary = "Task cancelled after ${formatDuration(totalMs)}.",
              startedAt = startedAt,
              finishedAt = System.currentTimeMillis(),
          )
      )
      _state.value = TaskExecutionState.Completed(taskRunId, "Task cancelled.")
      throw e
    } catch (e: Exception) {
      val msg = e.localizedMessage ?: "Task execution error."
      val totalMs = System.currentTimeMillis() - startedAt
      val fullMsg = "$msg (${formatDuration(totalMs)})"
      repository.saveTaskRun(
          TaskRunEntity(
              id = taskRunId,
              command = cleanCmd,
              status = "FAILED",
              summary = fullMsg.take(400),
              startedAt = startedAt,
              finishedAt = System.currentTimeMillis(),
          )
      )
      _state.value = TaskExecutionState.Error(fullMsg)
      TaskOutcome(taskRunId, "FAILED", fullMsg, latencyMs = totalMs)
    } finally {
      activeJob.set(null)
      activeTaskId.set(null)
    }
  }

  private suspend fun executeActionSequence(
      taskRunId: String,
      command: String,
      actions: List<AgentAction>,
      performerOverride: AccessibilityActionPerformer?,
      startedAt: Long,
      stepOffset: Int = 0,
      finalizeRun: Boolean = true,
  ): TaskOutcome {
    val performer = performerOverride ?: AccessibilityBridge.getPerformer()
    val logs = mutableListOf<String>()
    var stoppedForConfirmation = false
    var hadFailure = false

    repository.saveTaskRun(
        TaskRunEntity(
            id = taskRunId,
            command = command,
            status = "EXECUTING",
            summary = "Executing ${actions.size} step(s)...",
            startedAt = startedAt,
        )
    )

    for ((index, rawAction) in actions.withIndex()) {
      currentCoroutineContext().ensureActive()
      val stepIdx = stepOffset + index
      val stepStart = System.currentTimeMillis()
      val validation = ToolRegistry.validateAction(rawAction)
      when (validation) {
        is ActionValidationResult.Rejected -> {
          val stepDuration = (System.currentTimeMillis() - stepStart).coerceAtLeast(1L)
          repository.saveTaskStep(
              TaskStepEntity(
                  id = UUID.randomUUID().toString(),
                  taskRunId = taskRunId,
                  stepIndex = stepIdx,
                  toolName = rawAction.tool.wireName,
                  target = rawAction.target,
                  detail = "Blocked: ${validation.reason}",
                  status = "FAILED",
                  latencyMs = stepDuration,
              )
          )
          logs.add("Blocked ${rawAction.tool.wireName}: ${validation.reason}")
          hadFailure = true
          break
        }
        is ActionValidationResult.NeedsConfirmation -> {
          val stepDuration = (System.currentTimeMillis() - stepStart).coerceAtLeast(1L)
          repository.saveTaskStep(
              TaskStepEntity(
                  id = UUID.randomUUID().toString(),
                  taskRunId = taskRunId,
                  stepIndex = stepIdx,
                  toolName = rawAction.tool.wireName,
                  target = rawAction.target,
                  detail = validation.reason,
                  status = "NEEDS_CONFIRMATION",
                  latencyMs = stepDuration,
              )
          )
          _state.value =
              TaskExecutionState.AwaitingConfirmation(
                  taskRunId = taskRunId,
                  action = validation.action,
                  reason = validation.reason,
              )
          logs.add("Stopped before sensitive action (${rawAction.tool.wireName}): ${validation.reason}")
          stoppedForConfirmation = true
          break
        }
        is ActionValidationResult.Allowed -> {
          val action = validation.action
          _state.value =
              TaskExecutionState.Running(
                  taskRunId = taskRunId,
                  command = command,
                  currentStep = "${action.tool.wireName} ${action.target}".trim(),
              )

          val stepOutcome =
              if (action.tool == ToolName.READ_SCREEN && performer == null && logs.isNotEmpty()) {
                true to
                    "App/page opened. Enable KALDA AI Accessibility Service in Settings for live node reading."
              } else {
                executeSingleAllowedAction(action, performer)
              }

          // Event-driven UI settle between batched actions (never after READ_SCREEN or STOP_TASK)
          val shouldSettleAfter =
              stepOutcome.first &&
                  performer != null &&
                  index < actions.lastIndex &&
                  action.tool !in setOf(ToolName.READ_SCREEN, ToolName.WAIT, ToolName.STOP_TASK)
          if (shouldSettleAfter) {
            performer?.awaitUiSettle(quietMs = 300L, maxTimeoutMs = 2_000L)
          }

          val stepDuration = (System.currentTimeMillis() - stepStart).coerceAtLeast(1L)
          val stepStatus = if (stepOutcome.first) "SUCCESS" else "FAILED"
          repository.saveTaskStep(
              TaskStepEntity(
                  id = UUID.randomUUID().toString(),
                  taskRunId = taskRunId,
                  stepIndex = stepIdx,
                  toolName = action.tool.wireName,
                  target = action.target,
                  detail = stepOutcome.second,
                  status = stepStatus,
                  latencyMs = stepDuration,
              )
          )
          logs.add("${stepOutcome.second} (${stepDuration}ms)")
          if (!stepOutcome.first) {
            hadFailure = true
            break
          }
        }
      }
    }

    val summary = logs.joinToString("\n").ifBlank { "No steps executed." }
    val finalStatus =
        when {
          stoppedForConfirmation -> "AWAITING_CONFIRMATION"
          !hadFailure && logs.isNotEmpty() -> "COMPLETED"
          else -> "FAILED"
        }
    if (finalizeRun) {
      val totalMs = System.currentTimeMillis() - startedAt
      repository.saveTaskRun(
          TaskRunEntity(
              id = taskRunId,
              command = command,
              status = finalStatus,
              summary = summary.take(400),
              startedAt = startedAt,
              finishedAt = System.currentTimeMillis(),
          )
      )
      if (!stoppedForConfirmation) {
        _state.value = TaskExecutionState.Completed(taskRunId, summary)
      }
      return TaskOutcome(taskRunId, finalStatus, summary, latencyMs = totalMs)
    }
    return TaskOutcome(taskRunId, finalStatus, summary)
  }

  private suspend fun executeSingleAllowedAction(
      action: AgentAction,
      performer: AccessibilityActionPerformer?,
  ): Pair<Boolean, String> {
    return when (action.tool) {
      ToolName.WAIT -> {
        val waitMs = action.durationMs.coerceIn(100L, 2_000L)
        if (performer != null) {
          val waited = performer.awaitUiSettle(quietMs = 300L, maxTimeoutMs = waitMs)
          true to "UI settled in ${waited}ms."
        } else {
          delay(waitMs)
          true to "Waited ${waitMs}ms."
        }
      }
      ToolName.STOP_TASK -> true to "Task stopped."
      ToolName.OPEN_APP -> {
        if (performer != null) {
          when (val res = performer.openApp(action.target)) {
            is AccessibilityActionResult.Success -> true to res.detail
            is AccessibilityActionResult.Failed -> false to res.reason
          }
        } else {
          launchAppViaContext(action.target)
        }
      }
      ToolName.OPEN_URL -> {
        if (performer != null) {
          when (val res = performer.openUrl(action.target)) {
            is AccessibilityActionResult.Success -> verifyUrlNavigationResult(action.target, res.detail, performer)
            is AccessibilityActionResult.Failed -> false to res.reason
          }
        } else {
          launchHttpsUrlViaContext(action.target)
        }
      }
      ToolName.READ_SCREEN -> {
        if (performer == null) {
          false to
              "Accessibility service is not active. Enable KALDA AI in Android Accessibility Settings to read screen nodes."
        } else {
          val snap = performer.readScreenHybrid(forceScreenshot = false)
          true to snap.summaryText(90)
        }
      }
      ToolName.CLICK_ELEMENT -> {
        if (performer == null) {
          false to "Accessibility service inactive; cannot click '${action.target}'."
        } else {
          when (val res = performer.clickElement(action.target)) {
            is AccessibilityActionResult.Success -> true to res.detail
            is AccessibilityActionResult.Failed -> false to res.reason
          }
        }
      }
      ToolName.LONG_CLICK_ELEMENT -> {
        if (performer == null) {
          false to "Accessibility service inactive; cannot long-click '${action.target}'."
        } else {
          when (val res = performer.longClickElement(action.target)) {
            is AccessibilityActionResult.Success -> true to res.detail
            is AccessibilityActionResult.Failed -> false to res.reason
          }
        }
      }
      ToolName.DOUBLE_TAP -> {
        if (performer == null) {
          false to "Accessibility service inactive; cannot double-tap '${action.target}'."
        } else {
          when (val res = performer.doubleTap(action.target)) {
            is AccessibilityActionResult.Success -> true to res.detail
            is AccessibilityActionResult.Failed -> false to res.reason
          }
        }
      }
      ToolName.DRAG -> {
        if (performer == null) {
          false to "Accessibility service inactive; cannot drag '${action.target}'."
        } else {
          when (val res = performer.drag(action.target, action.text)) {
            is AccessibilityActionResult.Success -> true to res.detail
            is AccessibilityActionResult.Failed -> false to res.reason
          }
        }
      }
      ToolName.INPUT_TEXT -> {
        if (performer == null) {
          false to "Accessibility service inactive; cannot type into '${action.target}'."
        } else {
          when (val res = performer.inputText(action.target, action.text)) {
            is AccessibilityActionResult.Success -> true to res.detail
            is AccessibilityActionResult.Failed -> false to res.reason
          }
        }
      }
      ToolName.CLEAR_TEXT -> {
        if (performer == null) {
          false to "Accessibility service inactive; cannot clear '${action.target}'."
        } else {
          when (val res = performer.clearText(action.target)) {
            is AccessibilityActionResult.Success -> true to res.detail
            is AccessibilityActionResult.Failed -> false to res.reason
          }
        }
      }
      ToolName.PRESS_ENTER -> {
        if (performer == null) {
          false to "Accessibility service inactive; cannot press Enter."
        } else {
          when (val res = performer.pressEnter(action.target)) {
            is AccessibilityActionResult.Success -> true to res.detail
            is AccessibilityActionResult.Failed -> false to res.reason
          }
        }
      }
      ToolName.SCROLL -> {
        if (performer == null) {
          false to "Accessibility service inactive; cannot scroll ${action.direction}."
        } else {
          val res =
              if (action.target.isNotBlank()) {
                performer.scrollUntilFound(action.direction, action.target)
              } else {
                performer.scroll(action.direction)
              }
          when (res) {
            is AccessibilityActionResult.Success -> true to res.detail
            is AccessibilityActionResult.Failed -> false to res.reason
          }
        }
      }
      ToolName.SWIPE -> {
        if (performer == null) {
          false to "Accessibility service inactive; cannot swipe ${action.direction}."
        } else {
          when (val res = performer.swipe(action.direction)) {
            is AccessibilityActionResult.Success -> true to res.detail
            is AccessibilityActionResult.Failed -> false to res.reason
          }
        }
      }
      ToolName.GO_BACK -> {
        if (performer == null) {
          false to "Accessibility service inactive; cannot trigger system Back."
        } else {
          when (val res = performer.goBack()) {
            is AccessibilityActionResult.Success -> true to res.detail
            is AccessibilityActionResult.Failed -> false to res.reason
          }
        }
      }
      ToolName.GO_HOME -> {
        if (performer == null) {
          false to "Accessibility service inactive; cannot navigate Home."
        } else {
          when (val res = performer.goHome()) {
            is AccessibilityActionResult.Success -> true to res.detail
            is AccessibilityActionResult.Failed -> false to res.reason
          }
        }
      }
      ToolName.OPEN_RECENTS -> {
        if (performer == null) {
          false to "Accessibility service inactive; cannot open Recents."
        } else {
          when (val res = performer.openRecents()) {
            is AccessibilityActionResult.Success -> true to res.detail
            is AccessibilityActionResult.Failed -> false to res.reason
          }
        }
      }
      ToolName.OPEN_NOTIFICATIONS -> {
        if (performer == null) {
          false to "Accessibility service inactive; cannot open Notifications."
        } else {
          when (val res = performer.openNotifications()) {
            is AccessibilityActionResult.Success -> true to res.detail
            is AccessibilityActionResult.Failed -> false to res.reason
          }
        }
      }
    }
  }

  private suspend fun verifyUrlNavigationResult(
      targetUrl: String,
      baseDetail: String,
      performer: AccessibilityActionPerformer,
  ): Pair<Boolean, String> {
    performer.awaitUiSettle(quietMs = 300L, maxTimeoutMs = 2_000L)
    val snap = runCatching { performer.readScreen() }.getOrNull() ?: return true to baseDetail
    val host =
        runCatching { Uri.parse(targetUrl).host.orEmpty().removePrefix("www.") }.getOrDefault("")
    if (host.isBlank() || !snap.isServiceConnected) return true to baseDetail

    val barOrTitleMatches =
        snap.currentUrl.contains(host, ignoreCase = true) ||
            snap.windowTitle.contains(host, ignoreCase = true) ||
            snap.nodes.any { it.label.contains(host, ignoreCase = true) }

    return when {
      barOrTitleMatches -> true to "$baseDetail (Verified '$host' visible on screen)"
      snap.currentUrl.isNotBlank() && !snap.currentUrl.contains(host, ignoreCase = true) ->
          false to "Expected address bar '$host', but browser shows '${snap.currentUrl}'."
      else -> true to baseDetail
    }
  }

  private fun launchAppViaContext(appNameOrPackage: String): Pair<Boolean, String> {
    val norm = appNameOrPackage.trim().lowercase()
    if (norm == "settings" || norm == "android settings" || norm == "com.android.settings") {
      return try {
        context.startActivity(
            Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true to "Opened Android Settings."
      } catch (e: Exception) {
        false to "Failed to open Settings: ${e.message}"
      }
    }
    val pkg = DIRECT_APP_PACKAGES[norm] ?: appNameOrPackage.trim()
    val pm = context.packageManager
    val intent =
        pm.getLaunchIntentForPackage(pkg)
            ?: findLaunchIntentByLabel(pm, norm)
            ?: return false to "App '$appNameOrPackage' ($pkg) is not installed on this device."
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
      context.startActivity(intent)
      true to "Launched $appNameOrPackage ($pkg)."
    } catch (e: Exception) {
      false to "Could not launch $pkg: ${e.message}"
    }
  }

  private fun findLaunchIntentByLabel(pm: PackageManager, labelQuery: String): Intent? {
    val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val resolveInfos = pm.queryIntentActivities(mainIntent, 0)
    val match =
        resolveInfos.firstOrNull { info ->
          info.loadLabel(pm).toString().trim().lowercase().contains(labelQuery)
        } ?: return null
    return pm.getLaunchIntentForPackage(match.activityInfo.packageName)
  }

  private fun launchHttpsUrlViaContext(rawUrl: String): Pair<Boolean, String> {
    val normalized =
        if (!rawUrl.startsWith("http://", true) && !rawUrl.startsWith("https://", true)) {
          "https://${rawUrl.trim()}"
        } else rawUrl.trim()
    return when (val check = UrlAndHostValidator.validateNavigationUrl(normalized)) {
      is UrlValidationResult.Invalid -> false to check.reason
      is UrlValidationResult.Valid -> {
        try {
          context.startActivity(
              Intent(Intent.ACTION_VIEW, Uri.parse(check.uri.toString()))
                  .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          )
          true to "Opened ${check.uri}."
        } catch (e: Exception) {
          false to "No browser app available to open ${check.uri}: ${e.message}"
        }
      }
    }
  }

  private suspend fun executeAiAssistedCommand(
      taskRunId: String,
      command: String,
      conversationId: String,
      allowFallback: Boolean,
      preferredProviderId: String?,
      leaderProviderId: String,
      smartSpeedRouting: Boolean,
      performerOverride: AccessibilityActionPerformer?,
      startedAt: Long,
      onStreamingReply: ((String) -> Unit)?,
  ): TaskOutcome {
    val recent = repository.getRecentMessages(conversationId, limit = 8)
    val baseHistory = recent.map { AiChatMessage(it.role, it.content) } + AiChatMessage("user", command)
    val loopMessages = baseHistory.toMutableList()
    val allStepLogs = mutableListOf<String>()
    val failureCounts = mutableMapOf<String, Int>()
    var lastReply = ""
    var totalStepsExecuted = 0
    var lastProviderUsed: String? = null
    var lastModelUsed: String? = null
    var lastStepFailed = false
    var consecutiveSameScreen = 0
    var previousScreenSummary = ""
    val performer = performerOverride ?: AccessibilityBridge.getPerformer()

    var currentSnapshot: AccessibilitySnapshot =
        runCatching { performer?.readScreenHybrid(forceScreenshot = false) }.getOrNull()
            ?: AccessibilityBridge.snapshot.value

    for (turnIndex in 0 until MAX_AI_TURNS) {
      currentCoroutineContext().ensureActive()

      val currentSummary = currentSnapshot.summaryText(90)
      if (turnIndex > 0 && currentSummary == previousScreenSummary) {
        consecutiveSameScreen++
      } else if (turnIndex > 0) {
        consecutiveSameScreen = 0
      }
      previousScreenSummary = currentSummary

      val isStuck = turnIndex > 0 && (lastStepFailed || consecutiveSameScreen >= 1)
      val attachedScreenshot = currentSnapshot.annotatedScreenshotBase64

      // Attach screenshot to the latest user turn ONLY when tree was empty/weak or vision is present
      if (attachedScreenshot != null && loopMessages.isNotEmpty()) {
        val lastIdx = loopMessages.lastIndex
        loopMessages[lastIdx] = loopMessages[lastIdx].copy(imageBase64 = attachedScreenshot)
      }

      val systemPrompt =
          buildAgentSystemPrompt(
              accessibilityActive = performer != null || currentSnapshot.isServiceConnected,
              screenSummary = currentSummary,
              hasVisionScreenshot = attachedScreenshot != null,
              stepIndex = turnIndex,
              maxSteps = MAX_AI_TURNS,
              customNotes = customInstructionsProvider().trim(),
          )

      onStreamingReply?.invoke(
          if (turnIndex == 0) "Reading screen & planning..."
          else "Turn ${turnIndex + 1}: Planning next step..."
      )

      val streamedBuffer = StringBuilder()
      val aiResult =
          aiGateway.completeWithFailover(
              messages = loopMessages,
              systemPrompt = systemPrompt,
              allowFallback = allowFallback,
              preferredProviderId = preferredProviderId,
              leaderProviderId = leaderProviderId,
              needStrongModel = isStuck,
              smartSpeedRouting = smartSpeedRouting,
              preferVisionLeader = attachedScreenshot != null,
              stream = true,
              onStreamDelta = { delta ->
                streamedBuffer.append(delta)
                val preview = streamedBuffer.toString().trim()
                // Avoid dumping partial raw JSON syntax directly if possible, show clean status
                if (!preview.startsWith("{") && !preview.startsWith("```")) {
                  onStreamingReply?.invoke(preview)
                }
              },
          )

      when (aiResult) {
        is AiCompletionResult.Failure -> {
          val totalMs = System.currentTimeMillis() - startedAt
          val summary =
              buildString {
                if (allStepLogs.isNotEmpty()) appendLine(allStepLogs.joinToString("\n"))
                append("Stopped on turn ${turnIndex + 1}: ${aiResult.message}\nTotal: ${formatDuration(totalMs)}")
              }
          repository.saveTaskRun(
              TaskRunEntity(
                  id = taskRunId,
                  command = command,
                  status = "FAILED",
                  summary = summary.take(400),
                  providerId = aiResult.providerId,
                  startedAt = startedAt,
                  finishedAt = System.currentTimeMillis(),
              )
          )
          _state.value = TaskExecutionState.Error(summary)
          return TaskOutcome(taskRunId, "FAILED", summary, latencyMs = totalMs)
        }
        is AiCompletionResult.Success -> {
          lastProviderUsed =
              aiResult.providerName +
                  if (aiResult.usedFallback) " (Fallback)" else ""
          lastModelUsed = aiResult.model

          val parsedTurn = tryParsePlannedActions(aiResult.text)
          if (parsedTurn == null || parsedTurn.actions.isEmpty()) {
            val replyText = parsedTurn?.reply?.ifBlank { aiResult.text } ?: aiResult.text
            val totalMs = System.currentTimeMillis() - startedAt
            val combinedSummary =
                buildString {
                  if (allStepLogs.isEmpty()) {
                    append(replyText)
                  } else {
                    appendLine(replyText)
                    append(allStepLogs.joinToString("\n"))
                  }
                  if (allStepLogs.isNotEmpty()) {
                    append("\nTotal: ${formatDuration(totalMs)}")
                  }
                }
            val finalStatus = if (lastStepFailed && totalStepsExecuted == 0) "FAILED" else "COMPLETED"
            repository.saveTaskRun(
                TaskRunEntity(
                    id = taskRunId,
                    command = command,
                    status = finalStatus,
                    summary = combinedSummary.take(400),
                    providerId = aiResult.providerId,
                    startedAt = startedAt,
                    finishedAt = System.currentTimeMillis(),
                )
            )
            _state.value = TaskExecutionState.Completed(taskRunId, combinedSummary)
            return TaskOutcome(
                taskRunId = taskRunId,
                status = finalStatus,
                summary = combinedSummary,
                providerUsed = lastProviderUsed,
                modelUsed = lastModelUsed,
                latencyMs = totalMs,
            )
          }

          if (parsedTurn.reply.isNotBlank()) {
            lastReply = parsedTurn.reply
            onStreamingReply?.invoke(parsedTurn.reply)
          }

          val execOutcome =
              executeActionSequence(
                  taskRunId = taskRunId,
                  command = command,
                  actions = parsedTurn.actions,
                  performerOverride = performerOverride,
                  startedAt = startedAt,
                  stepOffset = totalStepsExecuted,
                  finalizeRun = false,
              )
          totalStepsExecuted += parsedTurn.actions.size
          allStepLogs.add("[${aiResult.model} · ${aiResult.latencyMs}ms]\n${execOutcome.summary}")

          if (execOutcome.status == "AWAITING_CONFIRMATION") {
            val confirmMsg =
                (listOf(lastReply.ifBlank { "Confirmation required." }) + allStepLogs).joinToString("\n")
            return TaskOutcome(
                taskRunId = taskRunId,
                status = "AWAITING_CONFIRMATION",
                summary = confirmMsg,
                providerUsed = lastProviderUsed,
                modelUsed = lastModelUsed,
                latencyMs = System.currentTimeMillis() - startedAt,
            )
          }

          lastStepFailed = execOutcome.status == "FAILED"

          // Track repeated identical failures (stop after 2 failed attempts on same action)
          if (lastStepFailed) {
            val firstFailKey = parsedTurn.actions.firstOrNull()?.let { "${it.tool.wireName}:${it.target}" } ?: "unknown"
            val fails = (failureCounts[firstFailKey] ?: 0) + 1
            failureCounts[firstFailKey] = fails
            if (fails >= 2) {
              val totalMs = System.currentTimeMillis() - startedAt
              val abortMsg =
                  buildString {
                    appendLine("Stopped: $firstFailKey failed $fails times in a row.")
                    appendLine(execOutcome.summary)
                    append("Total: ${formatDuration(totalMs)}")
                  }
              repository.saveTaskRun(
                  TaskRunEntity(
                      id = taskRunId,
                      command = command,
                      status = "FAILED",
                      summary = abortMsg.take(400),
                      providerId = aiResult.providerId,
                      startedAt = startedAt,
                      finishedAt = System.currentTimeMillis(),
                  )
              )
              _state.value = TaskExecutionState.Completed(taskRunId, abortMsg)
              return TaskOutcome(
                  taskRunId = taskRunId,
                  status = "FAILED",
                  summary = abortMsg,
                  providerUsed = lastProviderUsed,
                  modelUsed = lastModelUsed,
                  latencyMs = totalMs,
              )
            }
          }

          // Re-read the screen ONCE after the batch completes using event-driven settle
          val didReadInsideBatch = parsedTurn.actions.lastOrNull()?.tool == ToolName.READ_SCREEN
          if (!didReadInsideBatch && performer != null) {
            performer.awaitUiSettle(quietMs = 300L, maxTimeoutMs = 2_000L)
            currentSnapshot =
                runCatching { performer.readScreenHybrid(forceScreenshot = lastStepFailed) }
                    .getOrNull() ?: AccessibilityBridge.snapshot.value
          } else if (performer != null) {
            currentSnapshot = AccessibilityBridge.snapshot.value
          }

          val isDone = parsedTurn.done == true || turnIndex == MAX_AI_TURNS - 1
          if (isDone) {
            val totalMs = System.currentTimeMillis() - startedAt
            val finalSummary =
                buildString {
                  if (lastReply.isNotBlank()) appendLine(lastReply)
                  appendLine(allStepLogs.joinToString("\n"))
                  append("Total: ${formatDuration(totalMs)}")
                }
            val finalStatus = if (lastStepFailed && parsedTurn.actions.size == 1 && allStepLogs.size == 1) "FAILED" else "COMPLETED"
            repository.saveTaskRun(
                TaskRunEntity(
                    id = taskRunId,
                    command = command,
                    status = finalStatus,
                    summary = finalSummary.take(400),
                    providerId = aiResult.providerId,
                    startedAt = startedAt,
                    finishedAt = System.currentTimeMillis(),
                )
            )
            _state.value = TaskExecutionState.Completed(taskRunId, finalSummary)
            return TaskOutcome(
                taskRunId = taskRunId,
                status = finalStatus,
                summary = finalSummary,
                providerUsed = lastProviderUsed,
                modelUsed = lastModelUsed,
                latencyMs = totalMs,
            )
          }

          // Strip old screenshot payloads from prior turns to keep prompt light & fast
          for (i in loopMessages.indices) {
            if (loopMessages[i].imageBase64 != null) {
              loopMessages[i] = loopMessages[i].copy(imageBase64 = null)
            }
          }
          loopMessages.add(AiChatMessage("assistant", aiResult.text))
          loopMessages.add(
              AiChatMessage(
                  role = "user",
                  content =
                      buildString {
                        appendLine("Turn ${turnIndex + 1} result (${execOutcome.status}):")
                        appendLine(execOutcome.summary)
                        appendLine()
                        appendLine("Updated live screen:")
                        appendLine(currentSnapshot.summaryText(90))
                        appendLine()
                        appendLine(
                            "Verify if the expected result happened. Return next 1-5 safe JSON actions, or {\"done\":true,\"reply\":\"honest final summary\",\"actions\":[]} if achieved or blocked."
                        )
                      },
              )
          )
        }
      }
    }

    val totalMs = System.currentTimeMillis() - startedAt
    val fallbackSummary =
        (listOfNotNull(lastReply.takeIf { it.isNotBlank() }) + allStepLogs + "Total: ${formatDuration(totalMs)}")
            .joinToString("\n")
    repository.saveTaskRun(
        TaskRunEntity(
            id = taskRunId,
            command = command,
            status = "COMPLETED",
            summary = fallbackSummary.take(400),
            startedAt = startedAt,
            finishedAt = System.currentTimeMillis(),
        )
    )
    _state.value = TaskExecutionState.Completed(taskRunId, fallbackSummary)
    return TaskOutcome(
        taskRunId = taskRunId,
        status = "COMPLETED",
        summary = fallbackSummary,
        providerUsed = lastProviderUsed,
        modelUsed = lastModelUsed,
        latencyMs = totalMs,
    )
  }

  private fun buildAgentSystemPrompt(
      accessibilityActive: Boolean,
      screenSummary: String,
      hasVisionScreenshot: Boolean,
      stepIndex: Int,
      maxSteps: Int,
      customNotes: String,
  ): String {
    return buildString {
      appendLine("You are KALDA AI 2.2.0, a fast, precise Android assistant.")
      appendLine("Turn ${stepIndex + 1}/$maxSteps | Accessibility control: $accessibilityActive | Numbered-box screenshot attached: $hasVisionScreenshot")
      if (customNotes.isNotBlank()) {
        appendLine("User rules: $customNotes")
      }
      appendLine("For plain Q&A needing no phone action, answer concisely in plain text.")
      appendLine("For ANY phone/app/browser action, output RAW JSON ONLY:")
      appendLine(
          """{"done":false,"reply":"brief progress","actions":[{"tool":"open_app|open_url|click_element|long_click_element|double_tap|drag|input_text|clear_text|press_enter|scroll|swipe|go_back|go_home|open_recents|open_notifications|read_screen","target":"#number or label or x,y","text":"text or drag-end","direction":"down|up|left|right","expectedResult":"what should appear"}]}"""
      )
      appendLine("Speed & accuracy rules:")
      appendLine("- Open apps/URLs directly with open_app or open_url — never tap through launchers/menus.")
      appendLine("- You may batch 1 to 5 predictable safe actions (e.g., click Search -> input_text -> press_enter) in one turn; the screen will be re-read after the batch.")
      appendLine("- Target elements by #number (e.g. \"#4\"), exact visible text, or coordinates \"x,y\" (from screenshot boxes when attached).")
      appendLine("- For scroll, set target=\"Text to find\" to auto-scroll until found (up to 5 swipes).")
      appendLine("- After typing a URL or search query, include press_enter.")
      appendLine("- Never report \"done\":true unless the live screen actually proves the expected state.")
      appendLine("Live screen:")
      appendLine(screenSummary)
    }
  }

  private fun tryParsePlannedActions(rawText: String): PlannedTurn? {
    val trimmed = rawText.trim()
    val unfenced =
        trimmed
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

    val startIdx = unfenced.indexOf('{')
    val endIdx = unfenced.lastIndexOf('}')
    if (startIdx < 0 || endIdx <= startIdx) return null
    val jsonCandidate = unfenced.substring(startIdx, endIdx + 1)

    return try {
      val obj = JSONObject(jsonCandidate)
      if (!obj.has("actions") && !obj.has("reply")) return null
      val reply = obj.optString("reply", "")
      val done: Boolean? = if (obj.has("done")) obj.optBoolean("done", false) else null
      val arr = obj.optJSONArray("actions") ?: return PlannedTurn(done, reply, emptyList())
      val actions = buildList {
        for (i in 0 until minOf(arr.length(), MAX_ACTIONS_PER_TURN)) {
          val item = arr.optJSONObject(i) ?: continue
          val tool = ToolName.fromWire(item.optString("tool", "")) ?: continue
          add(
              AgentAction(
                  tool = tool,
                  target = item.optString("target", ""),
                  text = item.optString("text", ""),
                  direction = item.optString("direction", "down"),
                  durationMs = item.optLong("durationMs", 400L).coerceIn(100L, 2_000L),
                  expectedResult = item.optString("expectedResult", ""),
              )
          )
        }
      }
      PlannedTurn(done, reply, actions)
    } catch (_: Exception) {
      null
    }
  }

  private fun formatDuration(ms: Long): String {
    return if (ms < 1000L) "${ms}ms"
    else String.format(Locale.US, "%.2fs", ms / 1000.0)
  }

  private suspend fun coroutineContextJob(): Job? = currentCoroutineContext()[Job]
}
