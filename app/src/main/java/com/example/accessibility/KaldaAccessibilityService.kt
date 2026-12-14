package com.example.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.security.UrlAndHostValidator
import com.example.security.UrlValidationResult
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

class KaldaAccessibilityService : AccessibilityService(), AccessibilityActionPerformer {

  companion object {
    private const val MAX_TREE_DEPTH = 14
    private const val MAX_NODE_COUNT = 160
    private const val EVENT_DEBOUNCE_MS = 180L

    private val KNOWN_APP_PACKAGES =
        mapOf(
            "chrome" to "com.android.chrome",
            "google chrome" to "com.android.chrome",
            "youtube" to "com.google.android.youtube",
            "settings" to "com.android.settings",
            "android settings" to "com.android.settings",
            "play store" to "com.android.vending",
            "gmail" to "com.google.android.gm",
            "maps" to "com.google.android.apps.maps",
        )
  }

  private val lastRefreshMs = AtomicLong(0L)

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

  override fun onInterrupt() {
    // System requested interruption; keep bridge clean without crashing
  }

  override fun onUnbind(intent: Intent?): Boolean {
    AccessibilityBridge.detachPerformer(this)
    return super.onUnbind(intent)
  }

  private fun refreshSnapshot(force: Boolean) {
    val now = System.currentTimeMillis()
    val prev = lastRefreshMs.get()
    if (!force && now - prev < EVENT_DEBOUNCE_MS) return
    lastRefreshMs.set(now)

    val root = rootInActiveWindow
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
          val collected = ArrayList<ScreenNodeInfo>(32)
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

    if (
        text.isNotEmpty() ||
            desc.isNotEmpty() ||
            node.isClickable ||
            node.isEditable ||
            node.isScrollable
    ) {
      out.add(
          ScreenNodeInfo(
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
        val root = rootInActiveWindow
            ?: return@withContext AccessibilityActionResult.Failed("No active window root available.")
        val target = findMatchingNode(root, query) { it.isClickable || it.isFocusable || !it.text.isNullOrBlank() }
            ?: return@withContext AccessibilityActionResult.Failed("Element '$query' not found on screen.")
        val clickableNode = findClickableAncestor(target) ?: target
        val ok = clickableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        refreshSnapshot(force = true)
        if (ok) {
          AccessibilityActionResult.Success("Clicked '$query'.")
        } else {
          AccessibilityActionResult.Failed("System rejected click on '$query'.")
        }
      }

  override suspend fun longClickElement(query: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        val root = rootInActiveWindow
            ?: return@withContext AccessibilityActionResult.Failed("No active window root available.")
        val target = findMatchingNode(root, query) { true }
            ?: return@withContext AccessibilityActionResult.Failed("Element '$query' not found.")
        val longClickable = findAncestor(target) { it.isLongClickable } ?: target
        val ok = longClickable.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
        refreshSnapshot(force = true)
        if (ok) AccessibilityActionResult.Success("Long-clicked '$query'.")
        else AccessibilityActionResult.Failed("System rejected long click on '$query'.")
      }

  override suspend fun inputText(targetQuery: String, text: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        val root = rootInActiveWindow
            ?: return@withContext AccessibilityActionResult.Failed("No active window root available.")
        val editableNode =
            (if (targetQuery.isNotBlank()) findMatchingNode(root, targetQuery) { it.isEditable }
            else null)
                ?: findFirstNode(root) { it.isEditable && it.isFocused }
                ?: findFirstNode(root) { it.isEditable }
                ?: return@withContext AccessibilityActionResult.Failed("No editable text field found on screen.")

        editableNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args =
            Bundle().apply {
              putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
        val ok = editableNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        refreshSnapshot(force = true)
        if (ok) {
          AccessibilityActionResult.Success("Entered text into ${targetQuery.ifBlank { "focused field" }}.")
        } else {
          AccessibilityActionResult.Failed("Could not set text on target field.")
        }
      }

  override suspend fun scroll(direction: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        val root = rootInActiveWindow
            ?: return@withContext AccessibilityActionResult.Failed("No active window root available.")
        val scrollable = findFirstNode(root) { it.isScrollable }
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
        // Fallback to real gesture swipe when container doesn't expose ACTION_SCROLL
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
        val dispatched =
            suspendCancellableCoroutine<Boolean> { cont ->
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
        refreshSnapshot(force = true)
        if (dispatched) AccessibilityActionResult.Success("Swiped $direction.")
        else AccessibilityActionResult.Failed("Swipe gesture was cancelled or unsupported.")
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
              Intent(android.provider.Settings.ACTION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
              }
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
