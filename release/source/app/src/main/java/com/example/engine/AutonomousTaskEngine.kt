package com.example.engine

import android.content.Context
import android.content.Intent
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

class AutonomousTaskEngine(
    private val context: Context,
    private val repository: KaldaRepository,
    private val aiGateway: AiProviderGateway = AiProviderGateway(repository),
) {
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

    if (lower == "open chrome") {
      return listOf(AgentAction(ToolName.OPEN_APP, target = "chrome"))
    }
    if (lower == "open youtube") {
      return listOf(AgentAction(ToolName.OPEN_APP, target = "youtube"))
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
  ): TaskOutcome {
    val performer = performerOverride ?: AccessibilityBridge.getPerformer()
    val logs = mutableListOf<String>()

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
      val validation = ToolRegistry.validateAction(rawAction)
      when (validation) {
        is ActionValidationResult.Rejected -> {
          val step =
              TaskStepEntity(
                  id = UUID.randomUUID().toString(),
                  taskRunId = taskRunId,
                  stepIndex = index,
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
                  stepIndex = index,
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

          val stepOutcome = executeSingleAllowedAction(action, performer)
          val stepStatus = if (stepOutcome.first) "SUCCESS" else "FAILED"
          repository.saveTaskStep(
              TaskStepEntity(
                  id = UUID.randomUUID().toString(),
                  taskRunId = taskRunId,
                  stepIndex = index,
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

    val allSucceeded = logs.isNotEmpty() && !logs.last().startsWith("Blocked") && !logs.last().startsWith("Stopped")
    val summary = logs.joinToString("\n").ifBlank { "No steps executed." }
    val finalStatus = if (allSucceeded) "COMPLETED" else "FAILED"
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
    _state.value = TaskExecutionState.Completed(taskRunId, summary)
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
          true to snap.summaryText()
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
    val pkg =
        when (norm) {
          "chrome",
          "google chrome" -> "com.android.chrome"
          "youtube" -> "com.google.android.youtube"
          else -> appNameOrPackage.trim()
        }
    val intent = context.packageManager.getLaunchIntentForPackage(pkg)
        ?: return false to "App '$appNameOrPackage' ($pkg) is not installed on this device."
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
      context.startActivity(intent)
      true to "Launched $appNameOrPackage ($pkg)."
    } catch (e: Exception) {
      false to "Could not launch $pkg: ${e.message}"
    }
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
    val recent = repository.getRecentMessages(conversationId, limit = 12)
    val screenSnapshot = AccessibilityBridge.snapshot.value
    val systemPrompt =
        buildString {
          appendLine("You are KALDA AI, a concise, truthful autonomous Android assistant.")
          appendLine(
              "If the user asks a conversational question, answer directly and accurately without inventing facts."
          )
          appendLine(
              "If the user requests UI automation, respond with JSON ONLY in the format: " +
                  "{\"reply\":\"short explanation\",\"actions\":[{\"tool\":\"open_app|open_url|click_element|input_text|scroll|swipe|go_back|go_home|read_screen\",\"target\":\"...\",\"text\":\"...\",\"direction\":\"down\"}]}"
          )
          appendLine("Current screen context: ${screenSnapshot.summaryText(8)}")
        }

    val chatHistory =
        recent.map { AiChatMessage(it.role, it.content) } + AiChatMessage("user", command)

    val aiResult =
        aiGateway.completeWithFailover(
            messages = chatHistory,
            systemPrompt = systemPrompt,
            allowFallback = allowFallback,
            preferredProviderId = preferredProviderId,
            stream = onStreamingReply != null,
            onStreamDelta = onStreamingReply,
        )

    return when (aiResult) {
      is AiCompletionResult.Failure -> {
        repository.saveTaskRun(
            TaskRunEntity(
                id = taskRunId,
                command = command,
                status = "FAILED",
                summary = aiResult.message,
                providerId = aiResult.providerId,
                startedAt = startedAt,
                finishedAt = System.currentTimeMillis(),
            )
        )
        _state.value = TaskExecutionState.Error(aiResult.message)
        TaskOutcome(taskRunId, "FAILED", aiResult.message)
      }
      is AiCompletionResult.Success -> {
        val parsedActions = tryParsePlannedActions(aiResult.text)
        if (parsedActions != null && parsedActions.second.isNotEmpty()) {
          val execOutcome =
              executeActionSequence(
                  taskRunId = taskRunId,
                  command = command,
                  actions = parsedActions.second,
                  performerOverride = performerOverride,
                  startedAt = startedAt,
              )
          val combinedSummary = "${parsedActions.first}\n${execOutcome.summary}".trim()
          TaskOutcome(
              taskRunId = taskRunId,
              status = execOutcome.status,
              summary = combinedSummary,
              providerUsed = aiResult.providerName + if (aiResult.usedFallback) " (Fallback)" else "",
              modelUsed = aiResult.model,
              latencyMs = aiResult.latencyMs,
          )
        } else {
          val finalText = parsedActions?.first?.ifBlank { aiResult.text } ?: aiResult.text
          repository.saveTaskRun(
              TaskRunEntity(
                  id = taskRunId,
                  command = command,
                  status = "COMPLETED",
                  summary = finalText.take(280),
                  providerId = aiResult.providerId,
                  startedAt = startedAt,
                  finishedAt = System.currentTimeMillis(),
              )
          )
          _state.value = TaskExecutionState.Completed(taskRunId, finalText)
          TaskOutcome(
              taskRunId = taskRunId,
              status = "COMPLETED",
              summary = finalText,
              providerUsed = aiResult.providerName + if (aiResult.usedFallback) " (Fallback)" else "",
              modelUsed = aiResult.model,
              latencyMs = aiResult.latencyMs,
          )
        }
      }
    }
  }

  private fun tryParsePlannedActions(rawText: String): Pair<String, List<AgentAction>>? {
    val trimmed = rawText.trim()
    if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
    return try {
      val obj = JSONObject(trimmed)
      val reply = obj.optString("reply", "")
      val arr = obj.optJSONArray("actions") ?: return reply to emptyList()
      val actions = buildList {
        for (i in 0 until minOf(arr.length(), 8)) {
          val item = arr.getJSONObject(i)
          val tool = ToolName.fromWire(item.optString("tool", "")) ?: continue
          add(
              AgentAction(
                  tool = tool,
                  target = item.optString("target", ""),
                  text = item.optString("text", ""),
                  direction = item.optString("direction", "down"),
              )
          )
        }
      }
      reply to actions
    } catch (_: Exception) {
      null
    }
  }

  private suspend fun coroutineContextJob(): Job? = kotlinx.coroutines.currentCoroutineContext()[Job]
}
