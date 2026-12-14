package com.example.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import com.example.accessibility.AccessibilityActionPerformer
import com.example.accessibility.AccessibilityActionResult
import com.example.accessibility.AccessibilityBridge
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
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
    private const val MAX_AI_TURNS = 6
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
    if (lower.startsWith("scroll down")) {
      return listOf(AgentAction(ToolName.SCROLL, direction = "down"))
    }
    if (lower.startsWith("scroll up")) {
      return listOf(AgentAction(ToolName.SCROLL, direction = "up"))
    }
    if (lower.startsWith("swipe ")) {
      val dir = lower.removePrefix("swipe ").trim().split(" ").firstOrNull() ?: "down"
      return listOf(AgentAction(ToolName.SWIPE, direction = dir))
    }
    if (lower == "read the visible page" || lower == "read screen" || lower == "observe screen") {
      return listOf(AgentAction(ToolName.READ_SCREEN))
    }
    if (lower == "open settings" || lower == "open android settings") {
      return listOf(AgentAction(ToolName.OPEN_APP, target = "settings"))
    }

    // "Open Chrome and visit https://openrouter.ai"
    val visitRegex = Regex("""open\s+chrome\s+and\s+visit\s+(\S+)""", RegexOption.IGNORE_CASE)
    visitRegex.find(trimmed)?.let { match ->
      val url = match.groupValues[1].trim().trimEnd('.', ',')
      return listOf(
          AgentAction(ToolName.OPEN_APP, target = "chrome"),
          AgentAction(ToolName.WAIT, durationMs = 600L),
          AgentAction(ToolName.OPEN_URL, target = url),
          AgentAction(ToolName.READ_SCREEN),
      )
    }

    // "Open Chrome/Google and search for <query>"
    val webSearchRegex =
        Regex(
            """open\s+(?:chrome|google)\s+and\s+search(?:\s+for)?\s+(.+)""",
            RegexOption.IGNORE_CASE,
        )
    webSearchRegex.find(trimmed)?.let { match ->
      val query = match.groupValues[1].trim()
      val encoded = URLEncoder.encode(query, "UTF-8")
      return listOf(
          AgentAction(ToolName.OPEN_URL, target = "https://www.google.com/search?q=$encoded"),
          AgentAction(ToolName.WAIT, durationMs = 900L),
          AgentAction(ToolName.READ_SCREEN),
      )
    }

    // "Open YouTube and search for The Weeknd"
    val ytSearchRegex =
        Regex("""open\s+youtube\s+and\s+search(?:\s+for)?\s+(.+)""", RegexOption.IGNORE_CASE)
    ytSearchRegex.find(trimmed)?.let { match ->
      val query = match.groupValues[1].trim()
      return listOf(
          AgentAction(ToolName.OPEN_APP, target = "youtube"),
          AgentAction(ToolName.WAIT, durationMs = 1100L),
          AgentAction(ToolName.CLICK_ELEMENT, target = "Search"),
          AgentAction(ToolName.WAIT, durationMs = 450L),
          AgentAction(ToolName.INPUT_TEXT, target = "Search", text = query),
          AgentAction(ToolName.CLICK_ELEMENT, target = "Search"),
          AgentAction(ToolName.READ_SCREEN),
      )
    }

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

    // Generic "visit https://..." or "open https://..."
    val urlOnlyRegex = Regex("""(?:visit|open)\s+(https?://\S+)""", RegexOption.IGNORE_CASE)
    urlOnlyRegex.find(trimmed)?.let { match ->
      return listOf(
          AgentAction(ToolName.OPEN_URL, target = match.groupValues[1].trim().trimEnd('.', ',')),
          AgentAction(ToolName.READ_SCREEN),
      )
    }

    // Generic "click <target>"
    if (lower.startsWith("click ") || lower.startsWith("tap ")) {
      val target = trimmed.substringAfter(" ").trim()
      if (target.isNotEmpty()) {
        return listOf(AgentAction(ToolName.CLICK_ELEMENT, target = target))
      }
    }

    // Generic "type <text>"
    if (lower.startsWith("type ") || lower.startsWith("enter ")) {
      val value = trimmed.substringAfter(" ").trim()
      if (value.isNotEmpty()) {
        return listOf(AgentAction(ToolName.INPUT_TEXT, target = "", text = value))
      }
    }

    return null
  }

  suspend fun executeUserCommand(
      command: String,
      conversationId: String,
      allowFallback: Boolean,
      preferredProviderId: String? = null,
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
        executeActionSequence(
            taskRunId = taskRunId,
            command = cleanCmd,
            actions = directPlan,
            performerOverride = performerOverride,
            startedAt = startedAt,
        )
      } else {
        executeAiAssistedCommand(
            taskRunId = taskRunId,
            command = cleanCmd,
            conversationId = conversationId,
            allowFallback = allowFallback,
            preferredProviderId = preferredProviderId,
            performerOverride = performerOverride,
            startedAt = startedAt,
            onStreamingReply = onStreamingReply,
        )
      }
    } catch (e: CancellationException) {
      repository.saveTaskRun(
          TaskRunEntity(
              id = taskRunId,
              command = cleanCmd,
              status = "CANCELLED",
              summary = "Task cancelled.",
              startedAt = startedAt,
              finishedAt = System.currentTimeMillis(),
          )
      )
      _state.value = TaskExecutionState.Completed(taskRunId, "Task cancelled.")
      throw e
    } catch (e: Exception) {
      val msg = e.localizedMessage ?: "Task execution error."
      repository.saveTaskRun(
          TaskRunEntity(
              id = taskRunId,
              command = cleanCmd,
              status = "FAILED",
              summary = msg,
              startedAt = startedAt,
              finishedAt = System.currentTimeMillis(),
          )
      )
      _state.value = TaskExecutionState.Error(msg)
      TaskOutcome(taskRunId, "FAILED", msg)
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
      val stepIdx = stepOffset + index
      val validation = ToolRegistry.validateAction(rawAction)
      when (validation) {
        is ActionValidationResult.Rejected -> {
          val step =
              TaskStepEntity(
                  id = UUID.randomUUID().toString(),
                  taskRunId = taskRunId,
                  stepIndex = stepIdx,
                  toolName = rawAction.tool.wireName,
                  target = rawAction.target,
                  detail = "Blocked by security policy: ${validation.reason}",
                  status = "FAILED",
              )
          repository.saveTaskStep(step)
          logs.add("Blocked ${rawAction.tool.wireName}: ${validation.reason}")
          break
        }
        is ActionValidationResult.NeedsConfirmation -> {
          repository.saveTaskStep(
              TaskStepEntity(
                  id = UUID.randomUUID().toString(),
                  taskRunId = taskRunId,
                  stepIndex = stepIdx,
                  toolName = rawAction.tool.wireName,
                  target = rawAction.target,
                  detail = validation.reason,
                  status = "NEEDS_CONFIRMATION",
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

          // If READ_SCREEN follows an already-successful launch step while Accessibility is off, keep the launch successful
          val stepOutcome =
              if (action.tool == ToolName.READ_SCREEN && performer == null && logs.isNotEmpty()) {
                true to
                    "App/page opened. Enable KALDA AI Accessibility Service in Settings if you want live node reading & auto-tap."
              } else {
                executeSingleAllowedAction(action, performer)
              }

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
              )
          )
          logs.add(stepOutcome.second)
          if (!stepOutcome.first) break
        }
      }
    }

    val allSucceeded =
        logs.isNotEmpty() &&
            !stoppedForConfirmation &&
            !logs.last().startsWith("Blocked") &&
            !logs.last().startsWith("Stopped") &&
            !logs.last().startsWith("Accessibility service is not active") &&
            !logs.last().startsWith("Accessibility service inactive") &&
            !logs.last().startsWith("Element '") &&
            !logs.last().startsWith("No editable") &&
            !logs.last().startsWith("Could not") &&
            !logs.last().startsWith("App '")
    val summary = logs.joinToString("\n").ifBlank { "No steps executed." }
    val finalStatus =
        when {
          stoppedForConfirmation -> "AWAITING_CONFIRMATION"
          allSucceeded -> "COMPLETED"
          else -> "FAILED"
        }
    if (finalizeRun) {
      repository.saveTaskRun(
          TaskRunEntity(
              id = taskRunId,
              command = command,
              status = finalStatus,
              summary = summary,
              startedAt = startedAt,
              finishedAt = System.currentTimeMillis(),
          )
      )
      if (!stoppedForConfirmation) {
        _state.value = TaskExecutionState.Completed(taskRunId, summary)
      }
    }
    return TaskOutcome(taskRunId, finalStatus, summary)
  }

  private suspend fun executeSingleAllowedAction(
      action: AgentAction,
      performer: AccessibilityActionPerformer?,
  ): Pair<Boolean, String> {
    return when (action.tool) {
      ToolName.WAIT -> {
        delay(action.durationMs)
        true to "Waited ${action.durationMs}ms for UI update."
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
            is AccessibilityActionResult.Success -> true to res.detail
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
          val snap = performer.readScreen()
          true to snap.summaryText(30)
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
      ToolName.SCROLL -> {
        if (performer == null) {
          false to "Accessibility service inactive; cannot scroll ${action.direction}."
        } else {
          when (val res = performer.scroll(action.direction)) {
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
    return when (val check = UrlAndHostValidator.validateNavigationUrl(rawUrl)) {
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
      performerOverride: AccessibilityActionPerformer?,
      startedAt: Long,
      onStreamingReply: ((String) -> Unit)?,
  ): TaskOutcome {
    val recent = repository.getRecentMessages(conversationId, limit = 10)
    val baseHistory = recent.map { AiChatMessage(it.role, it.content) } + AiChatMessage("user", command)
    val loopMessages = baseHistory.toMutableList()
    val allStepLogs = mutableListOf<String>()
    var lastReply = ""
    var totalStepsExecuted = 0
    var lastProviderUsed: String? = null
    var lastModelUsed: String? = null
    var lastLatencyMs: Long? = null
    var anyFailure = false
    val performer = performerOverride ?: AccessibilityBridge.getPerformer()

    for (turnIndex in 0 until MAX_AI_TURNS) {
      val liveSnapshot =
          runCatching { performer?.readScreen() }.getOrNull() ?: AccessibilityBridge.snapshot.value
      val systemPrompt =
          buildAgentSystemPrompt(
              accessibilityActive = performer != null || liveSnapshot.isServiceConnected,
              screenSummary = liveSnapshot.summaryText(45),
              stepIndex = turnIndex,
              maxSteps = MAX_AI_TURNS,
              customNotes = customInstructionsProvider().trim(),
          )

      onStreamingReply?.invoke(
          if (turnIndex == 0) "Analyzing request..." else "Step ${turnIndex + 1}: Inspecting updated screen..."
      )

      val aiResult =
          aiGateway.completeWithFailover(
              messages = loopMessages,
              systemPrompt = systemPrompt,
              allowFallback = allowFallback,
              preferredProviderId = preferredProviderId,
              stream = false,
              onStreamDelta = null,
          )

      when (aiResult) {
        is AiCompletionResult.Failure -> {
          val summary =
              if (allStepLogs.isNotEmpty()) {
                (allStepLogs + "Stopped on step ${turnIndex + 1}: ${aiResult.message}").joinToString("\n")
              } else {
                aiResult.message
              }
          repository.saveTaskRun(
              TaskRunEntity(
                  id = taskRunId,
                  command = command,
                  status = "FAILED",
                  summary = summary.take(360),
                  providerId = aiResult.providerId,
                  startedAt = startedAt,
                  finishedAt = System.currentTimeMillis(),
              )
          )
          _state.value = TaskExecutionState.Error(summary)
          return TaskOutcome(taskRunId, "FAILED", summary)
        }
        is AiCompletionResult.Success -> {
          lastProviderUsed = aiResult.providerName + if (aiResult.usedFallback) " (Fallback)" else ""
          lastModelUsed = aiResult.model
          lastLatencyMs = aiResult.latencyMs

          val parsedTurn = tryParsePlannedActions(aiResult.text)
          if (parsedTurn == null || parsedTurn.actions.isEmpty()) {
            val replyText = parsedTurn?.reply?.ifBlank { aiResult.text } ?: aiResult.text
            val combinedSummary =
                if (allStepLogs.isEmpty()) replyText
                else (listOf(replyText) + allStepLogs).joinToString("\n")
            val finalStatus = if (anyFailure && allStepLogs.isNotEmpty()) "FAILED" else "COMPLETED"
            repository.saveTaskRun(
                TaskRunEntity(
                    id = taskRunId,
                    command = command,
                    status = finalStatus,
                    summary = combinedSummary.take(360),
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
                latencyMs = lastLatencyMs,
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
          allStepLogs.add(execOutcome.summary)

          if (execOutcome.status == "AWAITING_CONFIRMATION") {
            val confirmMsg = (listOf(lastReply.ifBlank { "Confirmation required." }) + allStepLogs).joinToString("\n")
            return TaskOutcome(
                taskRunId = taskRunId,
                status = "AWAITING_CONFIRMATION",
                summary = confirmMsg,
                providerUsed = lastProviderUsed,
                modelUsed = lastModelUsed,
                latencyMs = lastLatencyMs,
            )
          }

          val stepFailed = execOutcome.status == "FAILED"
          if (stepFailed) anyFailure = true

          val isDone = parsedTurn.done == true || turnIndex == MAX_AI_TURNS - 1
          if (isDone) {
            val finalSummary =
                buildList {
                  if (lastReply.isNotBlank()) add(lastReply)
                  addAll(allStepLogs)
                }.joinToString("\n").ifBlank { "Completed requested actions." }
            val finalStatus = if (stepFailed && allStepLogs.size == 1) "FAILED" else "COMPLETED"
            repository.saveTaskRun(
                TaskRunEntity(
                    id = taskRunId,
                    command = command,
                    status = finalStatus,
                    summary = finalSummary.take(360),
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
                latencyMs = lastLatencyMs,
            )
          }

          // Give Android UI time to settle after opening an app / URL / clicking / typing before re-observing
          val needsLaunchSettle =
              parsedTurn.actions.any { it.tool == ToolName.OPEN_APP || it.tool == ToolName.OPEN_URL }
          delay(if (needsLaunchSettle) 950L else 450L)

          val nextSnapshot =
              runCatching { performer?.readScreen() }.getOrNull() ?: AccessibilityBridge.snapshot.value
          loopMessages.add(AiChatMessage("assistant", aiResult.text))
          loopMessages.add(
              AiChatMessage(
                  role = "user",
                  content =
                      buildString {
                        appendLine("Turn ${turnIndex + 1} execution result (${execOutcome.status}):")
                        appendLine(execOutcome.summary)
                        appendLine()
                        appendLine("Updated live screen:")
                        appendLine(nextSnapshot.summaryText(45))
                        appendLine()
                        appendLine(
                            "Decide the next JSON step to finish the user's goal, or return {\"done\":true,\"reply\":\"final concise summary\",\"actions\":[]} if the goal is reached or blocked."
                        )
                      },
              )
          )
        }
      }
    }

    val fallbackSummary =
        (listOfNotNull(lastReply.takeIf { it.isNotBlank() }) + allStepLogs)
            .joinToString("\n")
            .ifBlank { "Finished task steps." }
    repository.saveTaskRun(
        TaskRunEntity(
            id = taskRunId,
            command = command,
            status = "COMPLETED",
            summary = fallbackSummary.take(360),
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
        latencyMs = lastLatencyMs,
    )
  }

  private fun buildAgentSystemPrompt(
      accessibilityActive: Boolean,
      screenSummary: String,
      stepIndex: Int,
      maxSteps: Int,
      customNotes: String,
  ): String {
    return buildString {
      appendLine("You are KALDA AI, an autonomous Android assistant capable of seeing the screen and acting step-by-step.")
      appendLine("Observe -> Act loop turn ${stepIndex + 1} of $maxSteps.")
      appendLine("Accessibility screen reading/control active: $accessibilityActive")
      if (customNotes.isNotBlank()) {
        appendLine("User customization instructions: $customNotes")
      }
      appendLine(
          "For normal Q&A that needs no phone action, reply cleanly in plain text."
      )
      appendLine(
          "For ANY app/browser/screen task (e.g. open Chrome/Google/YouTube, search, play latest song, click, scroll, type), respond with RAW JSON ONLY in this schema:"
      )
      appendLine(
          """{"done":false,"reply":"short step progress","actions":[{"tool":"open_app|open_url|click_element|long_click_element|input_text|scroll|swipe|wait|go_back|go_home|read_screen","target":"...","text":"...","direction":"down"}]}"""
      )
      appendLine("Automation rules:")
      appendLine("- Set \"done\":false whenever another turn is needed AFTER opening an app/URL or searching (for example: open Chrome or open_url https://www.youtube.com/results?search_query=..., then on the next turn inspect the new screen and click_element the top/latest result).")
      appendLine("- Use exact visible element labels from the live screen below for click_element / input_text targets.")
      appendLine("- Set \"done\":true and \"actions\":[] once the requested item is opened/played or if Accessibility is disabled and screen-node clicking is blocked.")
      appendLine("Live screen context:")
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
        for (i in 0 until minOf(arr.length(), 8)) {
          val item = arr.optJSONObject(i) ?: continue
          val tool = ToolName.fromWire(item.optString("tool", "")) ?: continue
          add(
              AgentAction(
                  tool = tool,
                  target = item.optString("target", ""),
                  text = item.optString("text", ""),
                  direction = item.optString("direction", "down"),
                  durationMs = item.optLong("durationMs", 700L).coerceIn(100L, 4_000L),
              )
          )
        }
      }
      PlannedTurn(done, reply, actions)
    } catch (_: Exception) {
      null
    }
  }

  private suspend fun coroutineContextJob(): Job? = kotlinx.coroutines.currentCoroutineContext()[Job]
}
