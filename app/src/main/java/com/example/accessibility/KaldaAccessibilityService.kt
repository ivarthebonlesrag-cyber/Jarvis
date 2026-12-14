package com.example.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.example.MainActivity
import com.example.overlay.KaldaOverlayService
import com.example.security.UrlAndHostValidator
import com.example.security.UrlValidationResult
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

class KaldaAccessibilityService : AccessibilityService(), AccessibilityActionPerformer {

  companion object {
    private const val MAX_TREE_DEPTH = 2000
    private const val MAX_NODE_COUNT = 150
    private const val EVENT_DEBOUNCE_MS = 160L
    private const val VOLUME_CHORD_WINDOW_MS = 380L
    private const val VOLUME_CHORD_COOLDOWN_MS = 750L

    private val KNOWN_APP_PACKAGES =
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

  private val lastRefreshMs = AtomicLong(0L)
  @Volatile private var volUpPressed = false
  @Volatile private var volDownPressed = false
  @Volatile private var lastVolUpDownMs = 0L
  @Volatile private var lastVolDownDownMs = 0L
  @Volatile private var lastChordTriggerMs = 0L

  override fun onServiceConnected() {
    super.onServiceConnected()
    AccessibilityBridge.attachPerformer(this)
    refreshSnapshot(force = true)
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    if (event == null) return
    val type = event.eventType
    if (
        type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            type == AccessibilityEvent.TYPE_VIEW_FOCUSED
    ) {
      refreshSnapshot(force = (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED))
    }
  }

  override fun onKeyEvent(event: KeyEvent?): Boolean {
    if (event == null) return super.onKeyEvent(event)
    val code = event.keyCode
    if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) {
      return super.onKeyEvent(event)
    }

    val now = System.currentTimeMillis()
    when (event.action) {
      KeyEvent.ACTION_DOWN -> {
        if (code == KeyEvent.KEYCODE_VOLUME_UP) {
          volUpPressed = true
          lastVolUpDownMs = now
        } else {
          volDownPressed = true
          lastVolDownDownMs = now
        }
        val bothDown = volUpPressed && volDownPressed
        val tightChord =
            kotlin.math.abs(lastVolUpDownMs - lastVolDownDownMs) <= VOLUME_CHORD_WINDOW_MS &&
                lastVolUpDownMs > 0L &&
                lastVolDownDownMs > 0L
        if ((bothDown || tightChord) && now - lastChordTriggerMs > VOLUME_CHORD_COOLDOWN_MS) {
          lastChordTriggerMs = now
          summonAssistantBoard()
          return true
        }
      }
      KeyEvent.ACTION_UP -> {
        if (code == KeyEvent.KEYCODE_VOLUME_UP) volUpPressed = false
        else volDownPressed = false
      }
    }
    return false
  }

  private fun summonAssistantBoard() {
    if (Settings.canDrawOverlays(this)) {
      KaldaOverlayService.openPanel(this)
    } else {
      val launch =
          Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
          }
      runCatching { startActivity(launch) }
    }
  }

  override fun onInterrupt() {}

  override fun onUnbind(intent: Intent?): Boolean {
    AccessibilityBridge.detachPerformer(this)
    return super.onUnbind(intent)
  }

  private fun findTargetWindowRoot(): AccessibilityNodeInfo? {
    val active = rootInActiveWindow
    if (active != null && active.packageName?.toString() != packageName) {
      return active
    }
    val allWindows = runCatching { windows }.getOrNull().orEmpty()
    val appWindow =
        allWindows
            .filter {
              it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                  it.root?.packageName?.toString() != packageName
            }
            .maxByOrNull { it.layer }
    return appWindow?.root ?: active
  }

  private fun refreshSnapshot(force: Boolean) {
    val now = System.currentTimeMillis()
    val prev = lastRefreshMs.get()
    if (!force && now - prev < EVENT_DEBOUNCE_MS) return
    lastRefreshMs.set(now)

    val root = findTargetWindowRoot()
    val snapshot =
        if (root == null) {
          AccessibilitySnapshot(
              isServiceConnected = true,
              activePackage = "",
              windowTitle = "",
              nodes = emptyList(),
              updatedAt = now,
          )
        } else {
          val collected = ArrayList<ScreenNodeInfo>(128)
          collectNodes(root, depth = 0, out = collected)
          AccessibilitySnapshot(
              isServiceConnected = true,
              activePackage = root.packageName?.toString().orEmpty(),
              windowTitle =
                  collected.firstOrNull { it.text.isNotBlank() }?.text?.take(60).orEmpty(),
              nodes = collected,
              updatedAt = now,
          )
        }
    AccessibilityBridge.updateSnapshot(snapshot)
  }

  private fun collectNodes(
      node: AccessibilityNodeInfo?,
      depth: Int,
      out: MutableList<ScreenNodeInfo>,
  ) {
    if (node == null || depth > MAX_TREE_DEPTH || out.size >= MAX_NODE_COUNT) return
    val rect = Rect()
    node.getBoundsInScreen(rect)
    val text = node.text?.toString().orEmpty().trim()
    val desc = node.contentDescription?.toString().orEmpty().trim()
    val viewId = node.viewIdResourceName.orEmpty()
    val visible = node.isVisibleToUser && rect.width() > 0 && rect.height() > 0

    if (
        visible &&
            (text.isNotEmpty() ||
                desc.isNotEmpty() ||
                node.isClickable ||
                node.isEditable ||
                node.isScrollable)
    ) {
      val idx = out.size + 1
      out.add(
          ScreenNodeInfo(
              index = idx,
              id = viewId,
              className = node.className?.toString().orEmpty(),
              text = text,
              contentDescription = desc,
              clickable = node.isClickable,
              longClickable = node.isLongClickable,
              editable = node.isEditable,
              scrollable = node.isScrollable,
              checkable = node.isCheckable,
              checked = node.isChecked,
              boundsSummary = "${rect.left},${rect.top},${rect.right},${rect.bottom}",
          )
      )
    }

    for (i in 0 until node.childCount) {
      if (out.size >= MAX_NODE_COUNT) break
      collectNodes(node.getChild(i), depth + 1, out)
    }
  }

  override suspend fun clickElement(query: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        KaldaOverlayService.setTouchable(false)
        try {
          val root = findTargetWindowRoot()
              ?: return@withContext AccessibilityActionResult.Failed("No active window root available.")
          
          val q = query.trim()
          val target = if (q.startsWith("#")) {
            val num = q.removePrefix("#").toIntOrNull()
            val currentNodes = AccessibilityBridge.snapshot.value.nodes
            val nodeInfo = currentNodes.firstOrNull { it.index == num }
            if (nodeInfo != null) {
              findMatchingNode(root, nodeInfo.label) { it.isVisibleToUser }
            } else null
          } else {
            findMatchingNode(root, q) {
              it.isVisibleToUser && (it.isClickable || it.isFocusable || !it.text.isNullOrBlank() || !it.contentDescription.isNullOrBlank())
            }
          } ?: return@withContext AccessibilityActionResult.Failed("Element '$query' not found on screen.")

          val clickableNode = findClickableAncestor(target) ?: target
          val preSnapshotSummary = AccessibilityBridge.snapshot.value.summaryText()

          val ok = clickableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
          
          // Reliable wait / settle up to 8 seconds checking if screen changed
          val startTime = System.currentTimeMillis()
          var screenChanged = false
          while (System.currentTimeMillis() - startTime < 8000L) {
            delay(200L)
            refreshSnapshot(force = true)
            val postSummary = AccessibilityBridge.snapshot.value.summaryText()
            if (postSummary != preSnapshotSummary) {
              screenChanged = true
              break
            }
          }

          if (ok && screenChanged) {
            return@withContext AccessibilityActionResult.Success("Clicked '$query' (screen updated).")
          }

          // Fallback: tap center of bounds with dispatchGesture if ACTION_CLICK didn't change screen or failed
          val rect = Rect()
          clickableNode.getBoundsInScreen(rect)
          if (rect.width() > 0 && rect.height() > 0) {
            val tapped = tapAtCoordinates(rect.exactCenterX(), rect.exactCenterY())
            delay(400L)
            refreshSnapshot(force = true)
            if (tapped) {
              return@withContext AccessibilityActionResult.Success("Tapped '$query' by gesture coordinates.")
            }
          }
          if (ok) AccessibilityActionResult.Success("Clicked '$query'.")
          else AccessibilityActionResult.Failed("Could not click '$query'.")
        } finally {
          KaldaOverlayService.setTouchable(true)
        }
      }

  override suspend fun longClickElement(query: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        KaldaOverlayService.setTouchable(false)
        try {
          val root = findTargetWindowRoot()
              ?: return@withContext AccessibilityActionResult.Failed("No active window root available.")
          val target = findMatchingNode(root, query) { it.isVisibleToUser }
              ?: return@withContext AccessibilityActionResult.Failed("Element '$query' not found.")
          val longClickable = findAncestor(target) { it.isLongClickable } ?: target
          val ok = longClickable.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
          
          val startTime = System.currentTimeMillis()
          while (System.currentTimeMillis() - startTime < 4000L) {
            delay(200L)
            refreshSnapshot(force = true)
          }
          if (ok) AccessibilityActionResult.Success("Long-clicked '$query'.")
          else AccessibilityActionResult.Failed("System rejected long click on '$query'.")
        } finally {
          KaldaOverlayService.setTouchable(true)
        }
      }

  override suspend fun inputText(targetQuery: String, text: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        KaldaOverlayService.setTouchable(false)
        try {
          var root = findTargetWindowRoot()
              ?: return@withContext AccessibilityActionResult.Failed("No active window root available.")

          var editableNode =
              (if (targetQuery.isNotBlank()) findMatchingNode(root, targetQuery) { it.isEditable && it.isVisibleToUser }
              else null)
                  ?: findFirstNode(root) { it.isEditable && it.isFocused && it.isVisibleToUser }
                  ?: findFirstNode(root) { it.isEditable && it.isVisibleToUser }

          if (editableNode == null && targetQuery.isNotBlank()) {
            val clickableField =
                findMatchingNode(root, targetQuery) { it.isVisibleToUser && (it.isClickable || it.isFocusable) }
                    ?: findMatchingNode(root, "search") { it.isVisibleToUser && it.isClickable }
            if (clickableField != null) {
              (findClickableAncestor(clickableField) ?: clickableField)
                  .performAction(AccessibilityNodeInfo.ACTION_CLICK)
              delay(400L)
              root = findTargetWindowRoot() ?: root
              editableNode =
                  findFirstNode(root) { it.isEditable && it.isFocused && it.isVisibleToUser }
                      ?: findFirstNode(root) { it.isEditable && it.isVisibleToUser }
            }
          }

          val field =
              editableNode
                  ?: return@withContext AccessibilityActionResult.Failed("No editable text field found on screen.")

          field.performAction(AccessibilityNodeInfo.ACTION_CLICK)
          field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
          val args =
              Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
              }
          val ok = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
          if (!ok) {
            refreshSnapshot(force = true)
            return@withContext AccessibilityActionResult.Failed("Could not set text on target field.")
          }

          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            delay(200L)
            field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
          }
          
          val startTime = System.currentTimeMillis()
          while (System.currentTimeMillis() - startTime < 5000L) {
            delay(200L)
            refreshSnapshot(force = true)
          }
          AccessibilityActionResult.Success("Entered '${text.take(40)}' into ${targetQuery.ifBlank { "input field" }}.")
        } finally {
          KaldaOverlayService.setTouchable(true)
        }
      }

  override suspend fun scroll(direction: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        val root = findTargetWindowRoot()
            ?: return@withContext AccessibilityActionResult.Failed("No active window root available.")
        val scrollable = findFirstNode(root) { it.isScrollable && it.isVisibleToUser }
        if (scrollable != null) {
          val action =
              if (direction == "up" || direction == "backward" || direction == "left") {
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
              } else {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
              }
          val ok = scrollable.performAction(action)
          refreshSnapshot(force = true)
          if (ok) return@withContext AccessibilityActionResult.Success("Scrolled $direction.")
        }
        swipe(direction)
      }

  override suspend fun swipe(direction: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        val metrics = resources.displayMetrics
        val w = metrics.widthPixels.toFloat().coerceAtLeast(300f)
        val h = metrics.heightPixels.toFloat().coerceAtLeast(400f)
        val path =
            Path().apply {
              when (direction) {
                "up",
                "backward" -> {
                  moveTo(w * 0.5f, h * 0.30f)
                  lineTo(w * 0.5f, h * 0.75f)
                }
                "left" -> {
                  moveTo(w * 0.80f, h * 0.5f)
                  lineTo(w * 0.20f, h * 0.5f)
                }
                "right" -> {
                  moveTo(w * 0.20f, h * 0.5f)
                  lineTo(w * 0.80f, h * 0.5f)
                }
                else -> {
                  moveTo(w * 0.5f, h * 0.75f)
                  lineTo(w * 0.5f, h * 0.30f)
                }
              }
            }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 320L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val dispatched = dispatchGestureAwait(gesture)
        refreshSnapshot(force = true)
        if (dispatched) AccessibilityActionResult.Success("Swiped $direction.")
        else AccessibilityActionResult.Failed("Swipe gesture was cancelled or unsupported.")
      }

  private suspend fun tapAtCoordinates(x: Float, y: Float): Boolean {
    val path = Path().apply { moveTo(x, y) }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
    val gesture = GestureDescription.Builder().addStroke(stroke).build()
    return dispatchGestureAwait(gesture)
  }

  private suspend fun dispatchGestureAwait(gesture: GestureDescription): Boolean {
    return suspendCancellableCoroutine { cont ->
      val started =
          dispatchGesture(
              gesture,
              object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                  if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                  if (cont.isActive) cont.resume(false)
                }
              },
              null,
          )
      if (!started && cont.isActive) cont.resume(false)
    }
  }

  override suspend fun goBack(): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        val ok = performGlobalAction(GLOBAL_ACTION_BACK)
        refreshSnapshot(force = true)
        if (ok) AccessibilityActionResult.Success("Navigated back.")
        else AccessibilityActionResult.Failed("GLOBAL_ACTION_BACK failed.")
      }

  override suspend fun goHome(): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        val ok = performGlobalAction(GLOBAL_ACTION_HOME)
        refreshSnapshot(force = true)
        if (ok) AccessibilityActionResult.Success("Navigated to Home.")
        else AccessibilityActionResult.Failed("GLOBAL_ACTION_HOME failed.")
      }

  override suspend fun openApp(appNameOrPackage: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        val normalized = appNameOrPackage.trim().lowercase()
        if (normalized == "settings" || normalized == "android settings" || normalized == "com.android.settings") {
          val settingsIntent =
              Intent(Settings.ACTION_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
          startActivity(settingsIntent)
          return@withContext AccessibilityActionResult.Success("Opened Android Settings.")
        }

        val resolvedPackage = KNOWN_APP_PACKAGES[normalized] ?: appNameOrPackage.trim()
        val pm = packageManager
        val launchIntent =
            pm.getLaunchIntentForPackage(resolvedPackage)
                ?: findLaunchIntentByLabel(pm, normalized)
                ?: return@withContext AccessibilityActionResult.Failed(
                    "App '$appNameOrPackage' is not installed or has no launchable activity."
                )
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launchIntent)
        AccessibilityActionResult.Success("Launched $appNameOrPackage ($resolvedPackage).")
      }

  override suspend fun openUrl(httpsUrl: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        when (val check = UrlAndHostValidator.validateNavigationUrl(httpsUrl)) {
          is UrlValidationResult.Invalid -> AccessibilityActionResult.Failed(check.reason)
          is UrlValidationResult.Valid -> {
            val viewIntent =
                Intent(Intent.ACTION_VIEW, Uri.parse(check.uri.toString())).apply {
                  addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            try {
              startActivity(viewIntent)
              AccessibilityActionResult.Success("Opened ${check.uri}.")
            } catch (e: Exception) {
              AccessibilityActionResult.Failed("No browser available for ${check.uri}: ${e.message}")
            }
          }
        }
      }

  override suspend fun readScreen(): AccessibilitySnapshot {
    withContext(Dispatchers.Main) { refreshSnapshot(force = true) }
    return AccessibilityBridge.snapshot.value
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

  private fun findMatchingNode(
      node: AccessibilityNodeInfo,
      query: String,
      depth: Int = 0,
      predicate: (AccessibilityNodeInfo) -> Boolean,
  ): AccessibilityNodeInfo? {
    if (depth > MAX_TREE_DEPTH) return null
    val q = query.trim().lowercase()
    val text = node.text?.toString().orEmpty().lowercase()
    val desc = node.contentDescription?.toString().orEmpty().lowercase()
    val viewId = node.viewIdResourceName.orEmpty().lowercase()

    if (predicate(node) && (text.contains(q) || desc.contains(q) || viewId.endsWith(q))) {
      return node
    }
    for (i in 0 until node.childCount) {
      val child = node.getChild(i) ?: continue
      val found = findMatchingNode(child, query, depth + 1, predicate)
      if (found != null) return found
    }
    return null
  }

  private fun findFirstNode(
      node: AccessibilityNodeInfo,
      depth: Int = 0,
      predicate: (AccessibilityNodeInfo) -> Boolean,
  ): AccessibilityNodeInfo? {
    if (depth > MAX_TREE_DEPTH) return null
    if (predicate(node)) return node
    for (i in 0 until node.childCount) {
      val child = node.getChild(i) ?: continue
      val found = findFirstNode(child, depth + 1, predicate)
      if (found != null) return found
    }
    return null
  }

  private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? =
      findAncestor(node) { it.isClickable }

  private fun findAncestor(
      node: AccessibilityNodeInfo,
      predicate: (AccessibilityNodeInfo) -> Boolean,
  ): AccessibilityNodeInfo? {
    var current: AccessibilityNodeInfo? = node
    var hops = 0
    while (current != null && hops < 6) {
      if (predicate(current)) return current
      current = current.parent
      hops++
    }
    return null
  }
}
