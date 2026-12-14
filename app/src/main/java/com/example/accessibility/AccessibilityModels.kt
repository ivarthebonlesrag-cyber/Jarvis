package com.example.accessibility

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ScreenNodeInfo(
    val index: Int,
    val id: String,
    val className: String,
    val text: String,
    val contentDescription: String,
    val clickable: Boolean,
    val longClickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checkable: Boolean,
    val checked: Boolean,
    val boundsSummary: String,
) {
  val label: String
    get() = text.ifBlank { contentDescription }.ifBlank { id.substringAfterLast('/') }

  val nodeType: String
    get() = when {
      editable -> "EditText"
      clickable -> "Button"
      scrollable -> "Scrollable"
      className.contains("Button", true) -> "Button"
      className.contains("EditText", true) -> "EditText"
      className.contains("TextView", true) -> "TextView"
      className.contains("ImageView", true) -> "Image"
      else -> className.substringAfterLast('.')
    }

  val stateSummary: String
    get() = buildString {
      if (clickable) append("clickable, ")
      if (editable) append("editable, ")
      if (scrollable) append("scrollable, ")
      if (checked) append("checked, ")
      if (length > 2) setLength(length - 2)
    }.ifBlank { "normal" }
}

data class AccessibilitySnapshot(
    val isServiceConnected: Boolean = false,
    val activePackage: String = "",
    val windowTitle: String = "",
    val nodes: List<ScreenNodeInfo> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
  fun summaryText(maxItems: Int = 150): String {
    if (!isServiceConnected) return "Accessibility service is not connected."
    if (nodes.isEmpty()) return "Active app: $activePackage (no readable UI nodes)."
    val filtered = nodes.filter { it.label.isNotBlank() || it.editable || it.clickable || it.scrollable }
    val selected =
        if (filtered.size <= maxItems) {
          filtered
        } else {
          val interactive = filtered.filter { it.editable || it.clickable || it.scrollable }
          val staticText = filtered.filterNot { it.editable || it.clickable || it.scrollable }
          (interactive + staticText).take(maxItems)
        }
    val readable =
        selected.mapIndexed { idx, node ->
          "#${idx + 1} [${node.nodeType}] \"${node.label}\" (${node.stateSummary}) bounds=[${node.boundsSummary}]"
        }.joinToString("\n")
    val header =
        buildString {
          append("Active package: ${activePackage.ifBlank { "unknown" }}")
          if (windowTitle.isNotBlank()) append(" ($windowTitle)")
          append(" (${selected.size} elements)")
        }
    return "$header\n$readable"
  }
}

sealed interface AccessibilityActionResult {
  data class Success(val detail: String) : AccessibilityActionResult

  data class Failed(val reason: String) : AccessibilityActionResult
}

interface AccessibilityActionPerformer {
  suspend fun clickElement(query: String): AccessibilityActionResult

  suspend fun longClickElement(query: String): AccessibilityActionResult

  suspend fun inputText(targetQuery: String, text: String): AccessibilityActionResult

  suspend fun scroll(direction: String): AccessibilityActionResult

  suspend fun swipe(direction: String): AccessibilityActionResult

  suspend fun goBack(): AccessibilityActionResult

  suspend fun goHome(): AccessibilityActionResult

  suspend fun openApp(appNameOrPackage: String): AccessibilityActionResult

  suspend fun openUrl(httpsUrl: String): AccessibilityActionResult

  suspend fun readScreen(): AccessibilitySnapshot
}

/**
 * Shared singleton bridge connecting the OS-bound KaldaAccessibilityService with
 * AutonomousTaskEngine, OverlayService, and the UI layer.
 */
object AccessibilityBridge {
  private val _snapshot = MutableStateFlow(AccessibilitySnapshot())
  val snapshot: StateFlow<AccessibilitySnapshot> = _snapshot.asStateFlow()

  @Volatile private var activePerformer: AccessibilityActionPerformer? = null

  fun attachPerformer(performer: AccessibilityActionPerformer) {
    activePerformer = performer
    _snapshot.value = _snapshot.value.copy(isServiceConnected = true, updatedAt = System.currentTimeMillis())
  }

  fun detachPerformer(performer: AccessibilityActionPerformer) {
    if (activePerformer === performer) {
      activePerformer = null
      _snapshot.value =
          AccessibilitySnapshot(isServiceConnected = false, updatedAt = System.currentTimeMillis())
    }
  }

  fun updateSnapshot(snapshot: AccessibilitySnapshot) {
    _snapshot.value = snapshot
  }

  fun getPerformer(): AccessibilityActionPerformer? = activePerformer
}
