package com.example.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Display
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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class KaldaAccessibilityService : AccessibilityService(), AccessibilityActionPerformer {

  companion object {
    private const val MAX_TREE_DEPTH = 2000
    private const val MAX_NODE_COUNT = 120
    private const val EVENT_DEBOUNCE_MS = 100L
    private const val SETTLE_QUIET_MS = 300L
    private const val SETTLE_MAX_CAP_MS = 2000L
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
            "clock" to "com.android.deskclock",
            "calendar" to "com.google.android.calendar",
        )
  }

  private val lastRefreshMs = AtomicLong(0L)
  private val lastEventTimeMs = AtomicLong(System.currentTimeMillis())
  private val eventSeq = AtomicLong(0L)
  @Volatile private var lastTreeWasWeak = false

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
    val pkg = event.packageName?.toString().orEmpty()
    if (pkg == packageName && event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
      // Ignore overlay pill/panel redraw noise when observing another app
      return
    }
    val type = event.eventType
    if (
        type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            type == AccessibilityEvent.TYPE_VIEW_FOCUSED ||
            type == AccessibilityEvent.TYPE_VIEW_CLICKED ||
            type == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
            type == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
    ) {
      lastEventTimeMs.set(System.currentTimeMillis())
      eventSeq.incrementAndGet()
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

  private fun findTargetWindowInfo(): Pair<AccessibilityWindowInfo?, AccessibilityNodeInfo?> {
    val allWindows = runCatching { windows }.getOrNull().orEmpty()
    val appWindow =
        allWindows
            .filter {
              it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                  it.root?.packageName?.toString() != packageName
            }
            .maxByOrNull { it.layer }
    val active = rootInActiveWindow
    if (active != null && active.packageName?.toString() != packageName) {
      return appWindow to active
    }
    return appWindow to (appWindow?.root ?: active)
  }

  private fun findTargetWindowRoot(): AccessibilityNodeInfo? = findTargetWindowInfo().second

  private fun refreshSnapshot(force: Boolean): AccessibilitySnapshot {
    val now = System.currentTimeMillis()
    val prev = lastRefreshMs.get()
    if (!force && now - prev < EVENT_DEBOUNCE_MS) return AccessibilityBridge.snapshot.value
    lastRefreshMs.set(now)

    val (winInfo, root) = findTargetWindowInfo()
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
          val collected = ArrayList<ScreenNodeInfo>(96)
          val seenKeys = HashSet<String>(96)
          val flags = CaptureStateFlags()
          collectNodes(root, depth = 0, out = collected, seenKeys = seenKeys, flags = flags)

          val pkg = root.packageName?.toString().orEmpty()
          val rawWinTitle =
              if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                winInfo?.title?.toString().orEmpty().trim()
              } else {
                ""
              }
          val detectedTitle =
              rawWinTitle.ifBlank {
                collected.firstOrNull { !it.editable && it.text.isNotBlank() && !it.id.contains("url_bar") }?.text?.take(60)
                    ?: collected.firstOrNull { it.label.isNotBlank() }?.label?.take(60).orEmpty()
              }

          val detectedUrl =
              collected.firstOrNull {
                val idLower = it.id.lowercase()
                idLower.contains("url_bar") ||
                    idLower.contains("omnibox") ||
                    idLower.contains("address") ||
                    idLower.contains("location_bar") ||
                    (it.editable && (it.text.contains(".") || it.text.startsWith("http")))
              }?.text.orEmpty()

          AccessibilitySnapshot(
              isServiceConnected = true,
              activePackage = pkg,
              windowTitle = detectedTitle,
              currentUrl = detectedUrl,
              nodes = collected,
              containsWebOrCanvas = flags.hasWebOrCanvas,
              updatedAt = now,
          )
        }
    lastTreeWasWeak = snapshot.isTreeEmptyOrWeak()
    AccessibilityBridge.updateSnapshot(snapshot)
    return snapshot
  }

  private class CaptureStateFlags(var hasWebOrCanvas: Boolean = false)

  private fun collectNodes(
      node: AccessibilityNodeInfo?,
      depth: Int,
      out: MutableList<ScreenNodeInfo>,
      seenKeys: MutableSet<String>,
      flags: CaptureStateFlags,
  ) {
    if (node == null || depth > MAX_TREE_DEPTH || out.size >= MAX_NODE_COUNT) return
    val cls = node.className?.toString().orEmpty()
    if (cls.contains("WebView", true) || cls.contains("SurfaceView", true) || cls.contains("GLSurfaceView", true)) {
      flags.hasWebOrCanvas = true
    }

    val rect = Rect()
    node.getBoundsInScreen(rect)
    val text = node.text?.toString().orEmpty().trim()
    val desc = node.contentDescription?.toString().orEmpty().trim()
    val viewId = node.viewIdResourceName.orEmpty()
    val visible = node.isVisibleToUser && rect.width() > 2 && rect.height() > 2
    val hasContent = text.isNotEmpty() || desc.isNotEmpty() || node.isEditable || node.isCheckable

    if (visible && (hasContent || node.isClickable || node.isScrollable)) {
      val boundsStr = "${rect.left},${rect.top},${rect.right},${rect.bottom}"
      val shortLabel = text.ifBlank { desc }.ifBlank { viewId.substringAfterLast('/') }.take(40).lowercase()
      val dedupKey = "${cls.substringAfterLast('.')}|$shortLabel|$boundsStr"
      if ((shortLabel.isNotEmpty() || node.isEditable || node.isCheckable) && seenKeys.add(dedupKey)) {
        val idx = out.size + 1
        out.add(
            ScreenNodeInfo(
                index = idx,
                id = viewId,
                className = cls,
                text = text,
                contentDescription = desc,
                clickable = node.isClickable,
                longClickable = node.isLongClickable,
                editable = node.isEditable,
                scrollable = node.isScrollable,
                checkable = node.isCheckable,
                checked = node.isChecked,
                boundsSummary = boundsStr,
            )
        )
      }
    }

    for (i in 0 until node.childCount) {
      if (out.size >= MAX_NODE_COUNT) break
      collectNodes(node.getChild(i), depth + 1, out, seenKeys, flags)
    }
  }

  /**
   * Event-driven UI settle: returns immediately once accessibility events have stopped
   * changing for [quietMs] (~300ms), capped at [maxTimeoutMs] (2000ms).
   */
  override suspend fun awaitUiSettle(quietMs: Long, maxTimeoutMs: Long): Long {
    val startMs = System.currentTimeMillis()
    val baselineSeq = eventSeq.get()
    while (true) {
      val now = System.currentTimeMillis()
      val elapsed = now - startMs
      if (elapsed >= maxTimeoutMs) break
      val sinceLastEvent = now - lastEventTimeMs.get()
      val changedSinceStart = eventSeq.get() != baselineSeq
      if ((changedSinceStart && sinceLastEvent >= quietMs) || (!changedSinceStart && elapsed >= quietMs + 120L)) {
        break
      }
      delay(40L)
    }
    return System.currentTimeMillis() - startMs
  }

  override suspend fun readScreen(): AccessibilitySnapshot {
    return withContext(Dispatchers.Main) { refreshSnapshot(force = true) }
  }

  /**
   * Hybrid Seeing: reads accessibility tree + captures screenshot in parallel when tree may be weak
   * or screenshot is explicitly requested. Only runs OCR + bounding-box annotation when the tree
   * is empty or weak, hiding the floating overlay during capture so it never blocks the frame.
   */
  override suspend fun readScreenHybrid(forceScreenshot: Boolean): AccessibilitySnapshot {
    val startMs = System.currentTimeMillis()
    val currentPkg = AccessibilityBridge.snapshot.value.activePackage.lowercase()
    val shouldCaptureParallel =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            (forceScreenshot || lastTreeWasWeak || currentPkg.contains("chrome") || currentPkg.contains("game"))

    var capturedBitmap: Bitmap? = null
    val treeSnapshot =
        if (shouldCaptureParallel) {
          coroutineScope {
            val treeJob = async(Dispatchers.Main) { refreshSnapshot(force = true) }
            val shotJob = async(Dispatchers.Main) { captureScreenshotBitmapHidden() }
            capturedBitmap = shotJob.await()
            treeJob.await()
          }
        } else {
          withContext(Dispatchers.Main) { refreshSnapshot(force = true) }
        }

    // Check if tree actually turned out weak/empty even though we hadn't pre-captured
    val needVision = forceScreenshot || treeSnapshot.isTreeEmptyOrWeak()
    if (!needVision) {
      capturedBitmap?.recycle()
      return treeSnapshot.copy(captureLatencyMs = System.currentTimeMillis() - startMs)
    }

    if (capturedBitmap == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      capturedBitmap = withContext(Dispatchers.Main) { captureScreenshotBitmapHidden() }
    }

    val bmp = capturedBitmap
    if (bmp == null) {
      return treeSnapshot.copy(captureLatencyMs = System.currentTimeMillis() - startMs)
    }

    return try {
      val ocrBlocks = ScreenVisionHelper.extractOcrBlocks(bmp)
      val existingLabels = treeSnapshot.nodes.map { it.label.lowercase() }.toSet()
      val nextNodes = treeSnapshot.nodes.toMutableList()
      var nextIdx = nextNodes.size + 1

      for (block in ocrBlocks) {
        if (nextNodes.size >= MAX_NODE_COUNT) break
        val lower = block.text.lowercase()
        val alreadyInTree = existingLabels.any { it.contains(lower) || lower.contains(it) }
        if (!alreadyInTree) {
          nextNodes.add(
              ScreenNodeInfo(
                  index = nextIdx++,
                  id = "ocr_$nextIdx",
                  className = "OcrText",
                  text = block.text,
                  contentDescription = "",
                  clickable = true,
                  longClickable = false,
                  editable = false,
                  scrollable = false,
                  checkable = false,
                  checked = false,
                  boundsSummary = "${block.bounds.left},${block.bounds.top},${block.bounds.right},${block.bounds.bottom}",
              )
          )
        }
      }

      val annotatedBase64 = ScreenVisionHelper.encodeAnnotatedScreenshot(bmp, nextNodes)
      val enriched =
          treeSnapshot.copy(
              nodes = nextNodes,
              usedOcrFallback = ocrBlocks.isNotEmpty(),
              annotatedScreenshotBase64 = annotatedBase64,
              captureLatencyMs = System.currentTimeMillis() - startMs,
          )
      AccessibilityBridge.updateSnapshot(enriched)
      enriched
    } finally {
      bmp.recycle()
    }
  }

  private suspend fun captureScreenshotBitmapHidden(): Bitmap? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
    KaldaOverlayService.setHiddenForCapture(true)
    delay(60L)
    return try {
      withTimeoutOrNull(1_500L) {
        suspendCancellableCoroutine { cont ->
          takeScreenshot(
              Display.DEFAULT_DISPLAY,
              mainExecutor,
              object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                  val hwBuffer = screenshot.hardwareBuffer
                  val colorSpace = screenshot.colorSpace
                  val softBmp =
                      runCatching {
                        Bitmap.wrapHardwareBuffer(hwBuffer, colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                      }.getOrNull()
                  runCatching { hwBuffer.close() }
                  if (cont.isActive) cont.resume(softBmp)
                }

                override fun onFailure(errorCode: Int) {
                  if (cont.isActive) cont.resume(null)
                }
              },
          )
        }
      }
    } finally {
      KaldaOverlayService.setHiddenForCapture(false)
    }
  }

  private fun parseRawCoordinates(query: String): Pair<Float, Float>? {
    val clean = query.trim().removePrefix("(").removeSuffix(")")
    val parts = clean.split(",")
    if (parts.size != 2) return null
    val x = parts[0].trim().toFloatOrNull() ?: return null
    val y = parts[1].trim().toFloatOrNull() ?: return null
    return x to y
  }

  private fun resolveTargetNodeAndBounds(root: AccessibilityNodeInfo?, query: String): Pair<AccessibilityNodeInfo?, Rect?> {
    val q = query.trim()
    parseRawCoordinates(q)?.let { (x, y) ->
      return null to Rect(x.toInt() - 4, y.toInt() - 4, x.toInt() + 4, y.toInt() + 4)
    }

    if (q.startsWith("#")) {
      val num = q.removePrefix("#").toIntOrNull()
      val cached = AccessibilityBridge.snapshot.value.nodes.firstOrNull { it.index == num }
      if (cached != null) {
        val rect = ScreenVisionHelper.parseBounds(cached.boundsSummary)
        val liveNode =
            if (root != null && cached.className != "OcrText") {
              findMatchingNodeByLabelAndBounds(root, cached.label, rect)
            } else {
              null
            }
        return liveNode to rect
      }
    }

    if (root != null) {
      val live =
          findMatchingNode(root, q) {
            it.isVisibleToUser && (it.isClickable || it.isFocusable || it.isCheckable || !it.text.isNullOrBlank() || !it.contentDescription.isNullOrBlank())
          }
      if (live != null) {
        val r = Rect()
        live.getBoundsInScreen(r)
        return live to r
      }
    }

    // Fallback to cached OCR/screen nodes by label match
    val cachedByLabel =
        AccessibilityBridge.snapshot.value.nodes.firstOrNull {
          it.label.contains(q, ignoreCase = true)
        }
    if (cachedByLabel != null) {
      return null to ScreenVisionHelper.parseBounds(cachedByLabel.boundsSummary)
    }
    return null to null
  }

  override suspend fun clickElement(query: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        KaldaOverlayService.setTouchable(false)
        try {
          val root = findTargetWindowRoot()
          val (node, resolvedRect) = resolveTargetNodeAndBounds(root, query)
          if (node == null && resolvedRect == null) {
            return@withContext AccessibilityActionResult.Failed("Element '$query' not found on screen.")
          }

          val preSummary = AccessibilityBridge.snapshot.value.summaryText()
          val clickableNode = node?.let { findClickableAncestor(it) ?: it }
          var actionOk = false

          if (clickableNode != null) {
            actionOk = clickableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            awaitUiSettle(SETTLE_QUIET_MS, SETTLE_MAX_CAP_MS)
            val postSnap = refreshSnapshot(force = true)
            if (actionOk && postSnap.summaryText() != preSummary) {
              return@withContext AccessibilityActionResult.Success("Tapped '$query' cleanly.")
            }
          }

          // Coordinate fallback when ACTION_CLICK didn't mutate UI or target is OCR/coordinate-only
          val bounds =
              resolvedRect?.takeIf { it.width() > 0 && it.height() > 0 }
                  ?: Rect().also { clickableNode?.getBoundsInScreen(it) }
          if (bounds.width() > 0 && bounds.height() > 0) {
            val tapped = tapAtCoordinates(bounds.exactCenterX(), bounds.exactCenterY())
            awaitUiSettle(SETTLE_QUIET_MS, SETTLE_MAX_CAP_MS)
            refreshSnapshot(force = true)
            if (tapped) {
              return@withContext AccessibilityActionResult.Success(
                  "Tapped '$query' at (${bounds.centerX()},${bounds.centerY()})."
              )
            }
          }
          if (actionOk) AccessibilityActionResult.Success("Clicked '$query'.")
          else AccessibilityActionResult.Failed("Could not tap '$query'.")
        } finally {
          KaldaOverlayService.setTouchable(true)
        }
      }

  override suspend fun longClickElement(query: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        KaldaOverlayService.setTouchable(false)
        try {
          val root = findTargetWindowRoot()
          val (node, resolvedRect) = resolveTargetNodeAndBounds(root, query)
          if (node == null && resolvedRect == null) {
            return@withContext AccessibilityActionResult.Failed("Element '$query' not found.")
          }
          val longClickable = node?.let { findAncestor(it) { n -> n.isLongClickable } ?: it }
          val ok = longClickable?.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) ?: false
          awaitUiSettle(SETTLE_QUIET_MS, SETTLE_MAX_CAP_MS)
          refreshSnapshot(force = true)
          if (ok) return@withContext AccessibilityActionResult.Success("Long-pressed '$query'.")

          val bounds = resolvedRect?.takeIf { it.width() > 0 && it.height() > 0 } ?: return@withContext AccessibilityActionResult.Failed("Long press rejected on '$query'.")
          val path = Path().apply { moveTo(bounds.exactCenterX(), bounds.exactCenterY()) }
          val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 650L)).build()
          val gestured = dispatchGestureAwait(gesture)
          awaitUiSettle(SETTLE_QUIET_MS, SETTLE_MAX_CAP_MS)
          refreshSnapshot(force = true)
          if (gestured) AccessibilityActionResult.Success("Long-pressed '$query' via gesture.")
          else AccessibilityActionResult.Failed("Long press failed on '$query'.")
        } finally {
          KaldaOverlayService.setTouchable(true)
        }
      }

  override suspend fun doubleTap(query: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        KaldaOverlayService.setTouchable(false)
        try {
          val root = findTargetWindowRoot()
          val (node, resolvedRect) = resolveTargetNodeAndBounds(root, query)
          val bounds =
              resolvedRect?.takeIf { it.width() > 0 && it.height() > 0 }
                  ?: Rect().also { node?.getBoundsInScreen(it) }
          if (bounds.width() <= 0 || bounds.height() <= 0) {
            return@withContext AccessibilityActionResult.Failed("Target '$query' not found for double-tap.")
          }
          val cx = bounds.exactCenterX()
          val cy = bounds.exactCenterY()
          val first = tapAtCoordinates(cx, cy)
          delay(65L)
          val second = tapAtCoordinates(cx, cy)
          awaitUiSettle(SETTLE_QUIET_MS, SETTLE_MAX_CAP_MS)
          refreshSnapshot(force = true)
          if (first && second) AccessibilityActionResult.Success("Double-tapped '$query'.")
          else AccessibilityActionResult.Failed("Double-tap failed on '$query'.")
        } finally {
          KaldaOverlayService.setTouchable(true)
        }
      }

  override suspend fun drag(fromQuery: String, toQuery: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        KaldaOverlayService.setTouchable(false)
        try {
          val root = findTargetWindowRoot()
          val (_, fromRect) = resolveTargetNodeAndBounds(root, fromQuery)
          val (_, toRect) = resolveTargetNodeAndBounds(root, toQuery)
          if (fromRect == null || toRect == null) {
            return@withContext AccessibilityActionResult.Failed("Could not resolve drag start '$fromQuery' or end '$toQuery'.")
          }
          val path = Path().apply {
            moveTo(fromRect.exactCenterX(), fromRect.exactCenterY())
            lineTo(toRect.exactCenterX(), toRect.exactCenterY())
          }
          val gesture = GestureDescription.Builder()
              .addStroke(GestureDescription.StrokeDescription(path, 0L, 400L))
              .build()
          val ok = dispatchGestureAwait(gesture)
          awaitUiSettle(SETTLE_QUIET_MS, SETTLE_MAX_CAP_MS)
          refreshSnapshot(force = true)
          if (ok) AccessibilityActionResult.Success("Dragged from '$fromQuery' to '$toQuery'.")
          else AccessibilityActionResult.Failed("Drag gesture cancelled.")
        } finally {
          KaldaOverlayService.setTouchable(true)
        }
      }

  override suspend fun clearText(targetQuery: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        KaldaOverlayService.setTouchable(false)
        try {
          val root = findTargetWindowRoot()
              ?: return@withContext AccessibilityActionResult.Failed("No active window root available.")
          val field =
              (if (targetQuery.isNotBlank()) resolveTargetNodeAndBounds(root, targetQuery).first else null)
                  ?.takeIf { it.isEditable }
                  ?: findFirstNode(root) { it.isEditable && it.isFocused && it.isVisibleToUser }
                  ?: findFirstNode(root) { it.isEditable && it.isVisibleToUser }
                  ?: return@withContext AccessibilityActionResult.Failed("No editable text field found to clear.")

          field.performAction(AccessibilityNodeInfo.ACTION_CLICK)
          field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
          val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
          }
          val ok = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
          awaitUiSettle(200L, 900L)
          refreshSnapshot(force = true)
          if (ok) AccessibilityActionResult.Success("Cleared text field.")
          else AccessibilityActionResult.Failed("Could not clear target field.")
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
              (if (targetQuery.isNotBlank()) {
                val resolved = resolveTargetNodeAndBounds(root, targetQuery)
                resolved.first?.takeIf { it.isEditable }
                    ?: findMatchingNode(root, targetQuery) { it.isEditable && it.isVisibleToUser }
              } else null)
                  ?: findFirstNode(root) { it.isEditable && it.isFocused && it.isVisibleToUser }
                  ?: findFirstNode(root) { it.isEditable && it.isVisibleToUser }

          if (editableNode == null && targetQuery.isNotBlank()) {
            val (clickableField, rect) = resolveTargetNodeAndBounds(root, targetQuery)
            if (clickableField != null) {
              (findClickableAncestor(clickableField) ?: clickableField)
                  .performAction(AccessibilityNodeInfo.ACTION_CLICK)
            } else if (rect != null && rect.width() > 0) {
              tapAtCoordinates(rect.exactCenterX(), rect.exactCenterY())
            }
            awaitUiSettle(SETTLE_QUIET_MS, 1_200L)
            root = findTargetWindowRoot() ?: root
            editableNode =
                findFirstNode(root) { it.isEditable && it.isFocused && it.isVisibleToUser }
                    ?: findFirstNode(root) { it.isEditable && it.isVisibleToUser }
          }

          val field =
              editableNode
                  ?: return@withContext AccessibilityActionResult.Failed("No editable field found on screen.")

          field.performAction(AccessibilityNodeInfo.ACTION_CLICK)
          field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
          val args =
              Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
              }
          val ok = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
          if (!ok) {
            refreshSnapshot(force = true)
            return@withContext AccessibilityActionResult.Failed("Could not type into target field.")
          }

          awaitUiSettle(SETTLE_QUIET_MS, SETTLE_MAX_CAP_MS)
          refreshSnapshot(force = true)
          AccessibilityActionResult.Success("Typed '${text.take(40)}'.")
        } finally {
          KaldaOverlayService.setTouchable(true)
        }
      }

  override suspend fun pressEnter(targetQuery: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        KaldaOverlayService.setTouchable(false)
        try {
          val root = findTargetWindowRoot()
              ?: return@withContext AccessibilityActionResult.Failed("No active window root available.")
          val field =
              (if (targetQuery.isNotBlank()) resolveTargetNodeAndBounds(root, targetQuery).first else null)
                  ?.takeIf { it.isEditable }
                  ?: findFirstNode(root) { it.isEditable && it.isFocused && it.isVisibleToUser }
                  ?: findFirstNode(root) { it.isEditable && it.isVisibleToUser }

          var pressed = false
          if (field != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            pressed = field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
          }
          if (!pressed) {
            // Try clicking on-screen IME / browser Go/Search action button if present
            val goNode =
                findMatchingNode(root, "Search") { it.isVisibleToUser && it.isClickable && !it.isEditable }
                    ?: findMatchingNode(root, "Go") { it.isVisibleToUser && it.isClickable }
            if (goNode != null) {
              pressed = goNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
          }
          awaitUiSettle(SETTLE_QUIET_MS, SETTLE_MAX_CAP_MS)
          refreshSnapshot(force = true)
          if (pressed) AccessibilityActionResult.Success("Pressed Enter.")
          else AccessibilityActionResult.Failed("Could not trigger Enter/Go action.")
        } finally {
          KaldaOverlayService.setTouchable(true)
        }
      }

  override suspend fun scroll(direction: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        KaldaOverlayService.setTouchable(false)
        try {
          val root = findTargetWindowRoot()
          val scrollable = root?.let { findFirstNode(it) { n -> n.isScrollable && n.isVisibleToUser } }
          if (scrollable != null) {
            val action =
                if (direction == "up" || direction == "backward" || direction == "left") {
                  AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                } else {
                  AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                }
            val ok = scrollable.performAction(action)
            if (ok) {
              awaitUiSettle(SETTLE_QUIET_MS, SETTLE_MAX_CAP_MS)
              refreshSnapshot(force = true)
              return@withContext AccessibilityActionResult.Success("Scrolled $direction.")
            }
          }
          swipe(direction)
        } finally {
          KaldaOverlayService.setTouchable(true)
        }
      }

  override suspend fun scrollUntilFound(direction: String, targetQuery: String): AccessibilityActionResult {
    if (targetQuery.isBlank()) return scroll(direction)
    repeat(5) { step ->
      val snap = readScreen()
      if (snap.nodes.any { it.label.contains(targetQuery, ignoreCase = true) }) {
        return AccessibilityActionResult.Success("Found '$targetQuery' after $step scroll(s).")
      }
      val scrollRes = scroll(direction)
      if (scrollRes is AccessibilityActionResult.Failed) return scrollRes
    }
    val finalSnap = readScreen()
    return if (finalSnap.nodes.any { it.label.contains(targetQuery, ignoreCase = true) }) {
      AccessibilityActionResult.Success("Found '$targetQuery' after scrolling.")
    } else {
      AccessibilityActionResult.Failed("Scrolled $direction 5 times but '$targetQuery' did not appear.")
    }
  }

  override suspend fun swipe(direction: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        KaldaOverlayService.setTouchable(false)
        try {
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
          val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
          val gesture = GestureDescription.Builder().addStroke(stroke).build()
          val dispatched = dispatchGestureAwait(gesture)
          awaitUiSettle(SETTLE_QUIET_MS, SETTLE_MAX_CAP_MS)
          refreshSnapshot(force = true)
          if (dispatched) AccessibilityActionResult.Success("Swiped $direction.")
          else AccessibilityActionResult.Failed("Swipe gesture was cancelled or unsupported.")
        } finally {
          KaldaOverlayService.setTouchable(true)
        }
      }

  private suspend fun tapAtCoordinates(x: Float, y: Float): Boolean {
    val path = Path().apply { moveTo(x, y) }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 50L)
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
        awaitUiSettle(SETTLE_QUIET_MS, SETTLE_MAX_CAP_MS)
        refreshSnapshot(force = true)
        if (ok) AccessibilityActionResult.Success("Navigated back.")
        else AccessibilityActionResult.Failed("GLOBAL_ACTION_BACK failed.")
      }

  override suspend fun goHome(): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        val ok = performGlobalAction(GLOBAL_ACTION_HOME)
        awaitUiSettle(SETTLE_QUIET_MS, SETTLE_MAX_CAP_MS)
        refreshSnapshot(force = true)
        if (ok) AccessibilityActionResult.Success("Navigated to Home.")
        else AccessibilityActionResult.Failed("GLOBAL_ACTION_HOME failed.")
      }

  override suspend fun openRecents(): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        val ok = performGlobalAction(GLOBAL_ACTION_RECENTS)
        awaitUiSettle(SETTLE_QUIET_MS, SETTLE_MAX_CAP_MS)
        refreshSnapshot(force = true)
        if (ok) AccessibilityActionResult.Success("Opened Recents.")
        else AccessibilityActionResult.Failed("GLOBAL_ACTION_RECENTS failed.")
      }

  override suspend fun openNotifications(): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        val ok = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
        awaitUiSettle(SETTLE_QUIET_MS, SETTLE_MAX_CAP_MS)
        refreshSnapshot(force = true)
        if (ok) AccessibilityActionResult.Success("Opened Notifications shade.")
        else AccessibilityActionResult.Failed("GLOBAL_ACTION_NOTIFICATIONS failed.")
      }

  override suspend fun openApp(appNameOrPackage: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        val normalized = appNameOrPackage.trim().lowercase()
        val settingsAction =
            when (normalized) {
              "settings", "android settings", "com.android.settings" -> Settings.ACTION_SETTINGS
              "wifi", "wifi settings", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
              "bluetooth", "bluetooth settings" -> Settings.ACTION_BLUETOOTH_SETTINGS
              "display", "display settings" -> Settings.ACTION_DISPLAY_SETTINGS
              "accessibility", "accessibility settings" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
              else -> null
            }
        if (settingsAction != null) {
          startActivity(Intent(settingsAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
          awaitUiSettle(SETTLE_QUIET_MS, SETTLE_MAX_CAP_MS)
          refreshSnapshot(force = true)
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
        awaitUiSettle(SETTLE_QUIET_MS, SETTLE_MAX_CAP_MS)
        refreshSnapshot(force = true)
        AccessibilityActionResult.Success("Launched $appNameOrPackage ($resolvedPackage).")
      }

  override suspend fun openUrl(httpsUrl: String): AccessibilityActionResult =
      withContext(Dispatchers.Main) {
        val normalizedUrl =
            if (!httpsUrl.startsWith("http://", true) && !httpsUrl.startsWith("https://", true)) {
              "https://${httpsUrl.trim()}"
            } else httpsUrl.trim()
        when (val check = UrlAndHostValidator.validateNavigationUrl(normalizedUrl)) {
          is UrlValidationResult.Invalid -> AccessibilityActionResult.Failed(check.reason)
          is UrlValidationResult.Valid -> {
            val viewIntent =
                Intent(Intent.ACTION_VIEW, Uri.parse(check.uri.toString())).apply {
                  addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            try {
              startActivity(viewIntent)
              awaitUiSettle(SETTLE_QUIET_MS, SETTLE_MAX_CAP_MS)
              refreshSnapshot(force = true)
              AccessibilityActionResult.Success("Opened ${check.uri}.")
            } catch (e: Exception) {
              AccessibilityActionResult.Failed("No browser available for ${check.uri}: ${e.message}")
            }
          }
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

  private fun findMatchingNodeByLabelAndBounds(
      node: AccessibilityNodeInfo,
      label: String,
      targetRect: Rect?,
      depth: Int = 0,
  ): AccessibilityNodeInfo? {
    if (depth > MAX_TREE_DEPTH) return null
    val r = Rect()
    node.getBoundsInScreen(r)
    val nodeLabel = node.text?.toString().orEmpty().ifBlank { node.contentDescription?.toString().orEmpty() }
    val boundsMatch =
        targetRect != null &&
            kotlin.math.abs(r.left - targetRect.left) <= 12 &&
            kotlin.math.abs(r.top - targetRect.top) <= 12
    val labelMatch = label.isNotBlank() && nodeLabel.equals(label, ignoreCase = true)
    if (node.isVisibleToUser && (boundsMatch || labelMatch)) {
      return node
    }
    for (i in 0 until node.childCount) {
      val child = node.getChild(i) ?: continue
      val found = findMatchingNodeByLabelAndBounds(child, label, targetRect, depth + 1)
      if (found != null) return found
    }
    return null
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
