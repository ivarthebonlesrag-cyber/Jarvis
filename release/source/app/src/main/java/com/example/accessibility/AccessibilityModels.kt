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
      className == "OcrText" -> "OcrText"
      editable -> "Input"
      checkable -> "Switch"
      clickable -> "Button"
      scrollable -> "Scroll"
      className.contains("Button", true) -> "Button"
      className.contains("EditText", true) -> "Input"
      className.contains("TextView", true) -> "Text"
      className.contains("ImageView", true) -> "Image"
      else -> className.substringAfterLast('.')
    }

  val stateSummary: String
    get() = buildString {
      if (clickable) append("click,")
      if (editable) append("edit,")
      if (scrollable) append("scroll,")
      if (checkable) append(if (checked) "checked," else "unchecked,")
      if (isNotEmpty() && last() == ',') setLength(length - 1)
    }.ifBlank { "view" }
}

data class AccessibilitySnapshot(
    val isServiceConnected: Boolean = false,
    val activePackage: String = "",
    val windowTitle: String = "",
    val currentUrl: String = "",
    val nodes: List<ScreenNodeInfo> = emptyList(),
    val containsWebOrCanvas: Boolean = false,
    val usedOcrFallback: Boolean = false,
    val annotatedScreenshotBase64: String? = null,
    val captureLatencyMs: Long = 0L,
    val updatedAt: Long = System.currentTimeMillis(),
) {
  fun isTreeEmptyOrWeak(): Boolean {
    if (!isServiceConnected) return true
    if (nodes.isEmpty()) return true
    val informativeCount = nodes.count { it.label.isNotBlank() && (it.clickable || it.editable || it.text.isNotBlank()) }
    if (informativeCount < 3) return true
    if (containsWebOrCanvas && informativeCount < 6) return true
    return false
  }

  fun summaryText(maxItems: Int = 90): String {
    if (!isServiceConnected) return "Accessibility service is not connected."
    val appDisplay = friendlyAppLabel(activePackage)
    val screenDisplay = windowTitle.ifBlank {
      nodes.firstOrNull { it.label.isNotBlank() && !it.editable }?.label?.take(48) ?: "Main Screen"
    }
    val header = buildString {
      append("App: $appDisplay | Screen: $screenDisplay")
      if (currentUrl.isNotBlank()) append(" | URL: $currentUrl")
      if (usedOcrFallback) append(" | OCR: active")
    }
    if (nodes.isEmpty()) return "$header\n(No UI nodes found; screenshot/OCR recommended)"

    // Compact deduplicated element list: skip empty elements, shorten long text
    val seen = HashSet<String>()
    val compactNodes =
        nodes.filter { it.label.isNotBlank() || it.editable || it.clickable || it.scrollable }
            .filter { node ->
              val shortLabel = node.label.take(40).lowercase()
              val dedupKey = "${node.nodeType}|$shortLabel|${node.boundsSummary}"
              seen.add(dedupKey)
            }

    val selected =
        if (compactNodes.size <= maxItems) {
          compactNodes
        } else {
          val interactive = compactNodes.filter { it.editable || it.clickable || it.scrollable || it.checkable }
          val passive = compactNodes.filterNot { it.editable || it.clickable || it.scrollable || it.checkable }
          (interactive + passive).take(maxItems)
        }

    val readable =
        selected.joinToString("\n") { node ->
          val cleanText = node.label.replace("\n", " ").take(64)
          "#${node.index} ${node.nodeType} \"$cleanText\" [${node.stateSummary}] (${node.boundsSummary})"
        }
    return "$header (${selected.size} elements)\n$readable"
  }

  companion object {
    fun friendlyAppLabel(pkg: String): String =
        when (pkg.lowercase()) {
          "com.android.chrome" -> "Chrome"
          "com.google.android.youtube" -> "YouTube"
          "com.google.android.apps.youtube.music" -> "YouTube Music"
          "com.google.android.googlequicksearchbox" -> "Google"
          "com.android.settings" -> "Settings"
          "com.spotify.music" -> "Spotify"
          "com.google.android.gm" -> "Gmail"
          "com.google.android.apps.maps" -> "Maps"
          "com.android.vending" -> "Play Store"
          "com.kalda.ai" -> "KALDA AI"
          "" -> "System"
          else -> pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
  }
}

sealed interface AccessibilityActionResult {
  data class Success(val detail: String) : AccessibilityActionResult

  data class Failed(val reason: String) : AccessibilityActionResult
}

interface AccessibilityActionPerformer {
  suspend fun clickElement(query: String): AccessibilityActionResult

  suspend fun longClickElement(query: String): AccessibilityActionResult

  suspend fun doubleTap(query: String): AccessibilityActionResult =
      AccessibilityActionResult.Failed("Double tap unsupported on this performer.")

  suspend fun drag(fromQuery: String, toQuery: String): AccessibilityActionResult =
      AccessibilityActionResult.Failed("Drag unsupported on this performer.")

  suspend fun inputText(targetQuery: String, text: String): AccessibilityActionResult

  suspend fun clearText(targetQuery: String): AccessibilityActionResult =
      AccessibilityActionResult.Failed("Clear text unsupported on this performer.")

  suspend fun pressEnter(targetQuery: String = ""): AccessibilityActionResult =
      AccessibilityActionResult.Failed("Press Enter unsupported on this performer.")

  suspend fun scroll(direction: String): AccessibilityActionResult

  suspend fun scrollUntilFound(direction: String, targetQuery: String): AccessibilityActionResult =
      scroll(direction)

  suspend fun swipe(direction: String): AccessibilityActionResult

  suspend fun goBack(): AccessibilityActionResult

  suspend fun goHome(): AccessibilityActionResult

  suspend fun openRecents(): AccessibilityActionResult =
      AccessibilityActionResult.Failed("Recents unsupported on this performer.")

  suspend fun openNotifications(): AccessibilityActionResult =
      AccessibilityActionResult.Failed("Notifications unsupported on this performer.")

  suspend fun openApp(appNameOrPackage: String): AccessibilityActionResult

  suspend fun openUrl(httpsUrl: String): AccessibilityActionResult

  suspend fun readScreen(): AccessibilitySnapshot

  suspend fun readScreenHybrid(forceScreenshot: Boolean = false): AccessibilitySnapshot = readScreen()

  suspend fun awaitUiSettle(quietMs: Long = 300L, maxTimeoutMs: Long = 2000L): Long = 0L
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
