package com.example.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.accessibility.AccessibilityBridge
import com.example.data.local.KaldaDatabase
import com.example.data.prefs.UserPreferencesRepository
import com.example.data.repository.KaldaRepository
import com.example.engine.AutonomousTaskEngine
import com.example.security.SecureCredentialVault
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

object OverlayRuntimeState {
  private val _isRunning = MutableStateFlow(false)
  val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

  private val _lastStatus = MutableStateFlow("Overlay idle")
  val lastStatus: StateFlow<String> = _lastStatus.asStateFlow()

  internal fun setRunning(running: Boolean, status: String) {
    _isRunning.value = running
    _lastStatus.value = status
  }
}

class KaldaOverlayService : Service() {

  companion object {
    const val ACTION_START = "com.kalda.ai.action.START_OVERLAY"
    const val ACTION_STOP = "com.kalda.ai.action.STOP_OVERLAY"
    const val ACTION_OPEN_PANEL = "com.kalda.ai.action.OPEN_PANEL"
    private const val CHANNEL_ID = "kalda_overlay_channel"
    private const val NOTIFICATION_ID = 4201

    @Volatile private var activeInstance: KaldaOverlayService? = null

    fun setTouchable(touchable: Boolean) {
      activeInstance?.setTouchableInternal(touchable)
    }

    fun start(context: Context) {
      val intent = Intent(context, KaldaOverlayService::class.java).setAction(ACTION_START)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
      } else {
        context.startService(intent)
      }
    }

    fun openPanel(context: Context) {
      val intent = Intent(context, KaldaOverlayService::class.java).setAction(ACTION_OPEN_PANEL)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
      } else {
        context.startService(intent)
      }
    }

    fun stop(context: Context) {
      context.stopService(Intent(context, KaldaOverlayService::class.java))
    }
  }

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var windowManager: WindowManager? = null

  private var bubbleView: View? = null
  private var bubbleParams: WindowManager.LayoutParams? = null

  private var panelView: View? = null
  private var panelParams: WindowManager.LayoutParams? = null

  private var isPanelExpanded = false
  private var bubbleSizePx = 140
  private var savedBubbleX = -1
  private var savedBubbleY = -1
  private var savedPanelX = -1
  private var savedPanelY = -1

  private var repository: KaldaRepository? = null
  private var prefsRepo: UserPreferencesRepository? = null
  private var taskEngine: AutonomousTaskEngine? = null
  @Volatile private var latestCustomPrompt: String = ""

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    activeInstance = this
    createNotificationChannel()
    val notification = buildForegroundNotification()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    } else {
      startForeground(NOTIFICATION_ID, notification)
    }

    if (!Settings.canDrawOverlays(this)) {
      OverlayRuntimeState.setRunning(false, "Overlay permission revoked; service stopped.")
      stopSelf()
      return
    }

    val db = KaldaDatabase.getInstance(this)
    val repo =
        KaldaRepository(
            db.conversationDao(),
            db.taskDao(),
            db.aiProviderDao(),
            SecureCredentialVault(this),
        )
    repository = repo
    prefsRepo = UserPreferencesRepository(this)
    taskEngine = AutonomousTaskEngine(this, repo) { latestCustomPrompt }

    windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    serviceScope.launch {
      repo.ensureSeededDefaults()
      val prefs = prefsRepo?.preferences?.first()
      latestCustomPrompt = prefs?.customSystemPrompt.orEmpty()
      bubbleSizePx = dpToPx(prefs?.overlayBubbleSizeDp ?: 56)
      showBubble()
      OverlayRuntimeState.setRunning(true, "Floating assistant active")
    }
  }

  fun setTouchableInternal(touchable: Boolean) {
    serviceScope.launch {
      val wm = windowManager ?: return@launch
      bubbleParams?.let { bp ->
        if (!touchable) {
          bp.flags = bp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
          bp.flags = bp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        bubbleView?.let { runCatching { wm.updateViewLayout(it, bp) } }
      }
      panelParams?.let { pp ->
        if (!touchable) {
          pp.flags = pp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
          pp.flags = pp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        panelView?.let { runCatching { wm.updateViewLayout(it, pp) } }
      }
    }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      stopSelf()
      return START_NOT_STICKY
    }
    if (!Settings.canDrawOverlays(this)) {
      OverlayRuntimeState.setRunning(false, "Overlay permission denied.")
      stopSelf()
      return START_NOT_STICKY
    }
    if (intent?.action == ACTION_OPEN_PANEL) {
      showPanel()
    }
    return START_STICKY
  }

  override fun onConfigurationChanged(newConfig: Configuration) {
    super.onConfigurationChanged(newConfig)
    val wm = windowManager ?: return
    val (sw, sh) = screenSizePx()

    bubbleParams?.let { bp ->
      bp.x = bp.x.coerceIn(0, (sw - bubbleSizePx).coerceAtLeast(0))
      bp.y = bp.y.coerceIn(dpToPx(16), (sh - bubbleSizePx - dpToPx(16)).coerceAtLeast(dpToPx(16)))
      bubbleView?.let { runCatching { wm.updateViewLayout(it, bp) } }
    }

    panelParams?.let { pp ->
      val pView = panelView ?: return@let
      val curW = pView.width.takeIf { it > 0 } ?: dpToPx(320)
      val curH = pView.height.takeIf { it > 0 } ?: dpToPx(260)
      pp.x = pp.x.coerceIn(0, (sw - curW).coerceAtLeast(0))
      pp.y = pp.y.coerceIn(dpToPx(16), (sh - curH - dpToPx(16)).coerceAtLeast(dpToPx(16)))
      runCatching { wm.updateViewLayout(pView, pp) }
    }
  }

  override fun onDestroy() {
    super.onDestroy()
    detachAllViews()
    serviceScope.cancel()
    OverlayRuntimeState.setRunning(false, "Overlay stopped")
  }

  /**
   * State 1: Bubble Mode
   * Displays the 56dp floating bubble which can be dragged ANYWHERE on the screen.
   * Tapping the bubble turns it into the expanded panel.
   */
  private fun showBubble() {
    val wm = windowManager ?: return
    // Remove panel if currently attached
    panelView?.let { runCatching { wm.removeView(it) } }
    panelView = null
    isPanelExpanded = false

    if (bubbleView != null) {
      return
    }

    val (sw, sh) = screenSizePx()
    val initialX = if (savedBubbleX >= 0) savedBubbleX else (sw - bubbleSizePx - dpToPx(16))
    val initialY = if (savedBubbleY >= 0) savedBubbleY else (sh * 0.40f).toInt()

    val overlayType =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
          @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        }

    val params =
        WindowManager.LayoutParams(
                bubbleSizePx,
                bubbleSizePx,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT,
            )
            .apply {
              gravity = Gravity.TOP or Gravity.START
              x = initialX.coerceIn(0, (sw - bubbleSizePx).coerceAtLeast(0))
              y = initialY.coerceIn(dpToPx(16), (sh - bubbleSizePx - dpToPx(16)).coerceAtLeast(dpToPx(16)))
            }

    val bubble =
        TextView(this).apply {
          text = "K"
          textSize = 18f
          typeface = Typeface.DEFAULT_BOLD
          setTextColor(Color.parseColor("#FAFAFA"))
          gravity = Gravity.CENTER
          contentDescription = getString(R.string.overlay_bubble_cd)
          background =
              GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#111116"))
                setStroke(dpToPx(2), Color.parseColor("#6366F1"))
              }
          elevation = dpToPx(8).toFloat()
        }

    var startX = 0
    var startY = 0
    var touchX = 0f
    var touchY = 0f
    var moved = false

    bubble.setOnTouchListener { _, event ->
      when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
          startX = params.x
          startY = params.y
          touchX = event.rawX
          touchY = event.rawY
          moved = false
          true
        }
        MotionEvent.ACTION_MOVE -> {
          val dx = (event.rawX - touchX).toInt()
          val dy = (event.rawY - touchY).toInt()
          if (abs(dx) > 8 || abs(dy) > 8) moved = true
          val (cw, ch) = screenSizePx()
          // Bubble drags ANYWHERE on screen smoothly
          params.x = (startX + dx).coerceIn(0, (cw - bubbleSizePx).coerceAtLeast(0))
          params.y = (startY + dy).coerceIn(dpToPx(16), (ch - bubbleSizePx - dpToPx(16)).coerceAtLeast(dpToPx(16)))
          runCatching { wm.updateViewLayout(bubble, params) }
          true
        }
        MotionEvent.ACTION_UP -> {
          if (!moved) {
            // Tapping bubble turns it into the panel!
            showPanel()
          } else {
            // Remember position: it stays exactly where dragged!
            savedBubbleX = params.x
            savedBubbleY = params.y
          }
          true
        }
        else -> false
      }
    }

    bubbleParams = params
    bubbleView = bubble
    runCatching { wm.addView(bubble, params) }
  }

  /**
   * State 2: Panel Mode
   * Displays the floating assistant panel (max 55% screen height).
   * Panel can be dragged by its header anywhere on screen.
   * Features a prominent "Minimize" button which turns the panel back into the bubble.
   */
  private fun showPanel() {
    val wm = windowManager ?: return
    // Remove bubble when panel is open
    bubbleView?.let { runCatching { wm.removeView(it) } }
    bubbleView = null

    if (panelView != null) {
      return
    }

    val (sw, sh) = screenSizePx()
    val panelW = (sw * 0.90f).toInt().coerceIn(dpToPx(290), dpToPx(520)).coerceAtMost(sw)
    val maxPanelHeight = (sh * 0.55f).toInt()

    val initialX = if (savedPanelX >= 0) savedPanelX else ((sw - panelW) / 2).coerceAtLeast(0)
    val initialY = if (savedPanelY >= 0) savedPanelY else (sh * 0.12f).toInt().coerceAtLeast(dpToPx(32))

    val overlayType =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
          @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        }

    val params =
        WindowManager.LayoutParams(
                panelW,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT,
            )
            .apply {
              gravity = Gravity.TOP or Gravity.START
              x = initialX.coerceIn(0, (sw - panelW).coerceAtLeast(0))
              y = initialY.coerceIn(dpToPx(16), (sh - dpToPx(180)).coerceAtLeast(dpToPx(16)))
              softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            }

    val container =
        LinearLayout(this).apply {
          orientation = LinearLayout.VERTICAL
          setPadding(dpToPx(16), dpToPx(10), dpToPx(16), dpToPx(14))
          background =
              GradientDrawable().apply {
                cornerRadius = dpToPx(16).toFloat()
                setColor(Color.parseColor("#0E0E14"))
                setStroke(dpToPx(1), Color.parseColor("#272733"))
              }
          elevation = dpToPx(12).toFloat()
        }

    // Outside tap dismisses panel back to bubble
    container.setOnTouchListener { _, event ->
      if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
        showBubble()
        true
      } else {
        false
      }
    }

    // 1. Visual Drag Bar / Handle at top of panel
    val dragHandle =
        View(this).apply {
          layoutParams =
              LinearLayout.LayoutParams(dpToPx(40), dpToPx(5)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dpToPx(8)
              }
          background =
              GradientDrawable().apply {
                cornerRadius = dpToPx(4).toFloat()
                setColor(Color.parseColor("#3F3F4E"))
              }
        }

    // 2. Draggable Header Row
    val headerRow =
        LinearLayout(this).apply {
          orientation = LinearLayout.HORIZONTAL
          gravity = Gravity.CENTER_VERTICAL
          setPadding(0, 0, 0, dpToPx(6))
        }

    val titleCol =
        LinearLayout(this).apply {
          orientation = LinearLayout.VERTICAL
          layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

    val titleTv =
        TextView(this).apply {
          text = "KALDA Assistant 2.1.1"
          setTextColor(Color.parseColor("#FAFAFA"))
          textSize = 14f
          typeface = Typeface.DEFAULT_BOLD
        }

    val modelSubTv =
        TextView(this).apply {
          text = "Loading active provider..."
          setTextColor(Color.parseColor("#9CA3AF"))
          textSize = 11f
        }

    titleCol.addView(titleTv)
    titleCol.addView(modelSubTv)

    val openAppBtn =
        makeOverlayChip("Open App", "#1C1C24", "#E4E4E7") {
          showBubble()
          val launch = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          startActivity(launch)
        }

    // Requirement 3: Minimize button turns the panel into the bubble
    val minimizeBtn =
        makeOverlayChip("— Minimize", "#1C1C24", "#FAFAFA") {
          showBubble()
        }

    headerRow.addView(titleCol)
    headerRow.addView(openAppBtn)
    headerRow.addView(spaceView(dpToPx(6)))
    headerRow.addView(minimizeBtn)

    // Requirement 2: Panel drags by its header
    var headerStartX = 0
    var headerStartY = 0
    var headerTouchX = 0f
    var headerTouchY = 0f

    val headerTouchListener = View.OnTouchListener { _, event ->
      when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
          headerStartX = params.x
          headerStartY = params.y
          headerTouchX = event.rawX
          headerTouchY = event.rawY
          true
        }
        MotionEvent.ACTION_MOVE -> {
          val dx = (event.rawX - headerTouchX).toInt()
          val dy = (event.rawY - headerTouchY).toInt()
          val (cw, ch) = screenSizePx()
          val curW = container.width.takeIf { it > 0 } ?: panelW
          val curH = container.height.takeIf { it > 0 } ?: dpToPx(240)
          params.x = (headerStartX + dx).coerceIn(0, (cw - curW).coerceAtLeast(0))
          params.y = (headerStartY + dy).coerceIn(dpToPx(16), (ch - curH - dpToPx(16)).coerceAtLeast(dpToPx(16)))
          runCatching { wm.updateViewLayout(container, params) }
          true
        }
        MotionEvent.ACTION_UP -> {
          savedPanelX = params.x
          savedPanelY = params.y
          true
        }
        else -> false
      }
    }

    dragHandle.setOnTouchListener(headerTouchListener)
    titleCol.setOnTouchListener(headerTouchListener)
    headerRow.setOnTouchListener(headerTouchListener)

    // 3. Compact Scrollable Feed Area (constrained to avoid keyboard coverage)
    val feedScroll =
        ScrollView(this).apply {
          layoutParams =
              LinearLayout.LayoutParams(
                      LinearLayout.LayoutParams.MATCH_PARENT,
                      (maxPanelHeight * 0.45f).toInt().coerceIn(dpToPx(100), dpToPx(200)),
                  )
                  .apply {
                    topMargin = dpToPx(6)
                    bottomMargin = dpToPx(8)
                  }
        }

    val feedColumn =
        LinearLayout(this).apply {
          orientation = LinearLayout.VERTICAL
        }
    feedScroll.addView(feedColumn)

    fun renderFeedMessages(items: List<Pair<String, String>>) {
      feedColumn.removeAllViews()
      if (items.isEmpty()) {
        val empty =
            TextView(this).apply {
              text = "Ready over any app. Ask a question or run a device command."
              setTextColor(Color.parseColor("#9CA3AF"))
              textSize = 12f
              setPadding(0, dpToPx(4), 0, dpToPx(4))
            }
        feedColumn.addView(empty)
      } else {
        items.takeLast(6).forEach { (role, content) ->
          val isUser = role == "user"
          val msgTv =
              TextView(this).apply {
                text = if (isUser) "You: $content" else content
                setTextColor(
                    if (isUser) Color.parseColor("#E0E7FF")
                    else if (role == "error") Color.parseColor("#FCA5A5")
                    else Color.parseColor("#F4F4F5")
                )
                textSize = 12f
                setPadding(dpToPx(10), dpToPx(6), dpToPx(10), dpToPx(6))
                background =
                    GradientDrawable().apply {
                      cornerRadius = dpToPx(10).toFloat()
                      setColor(
                          if (isUser) Color.parseColor("#1E1B4B")
                          else Color.parseColor("#181822")
                      )
                    }
                layoutParams =
                    LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        )
                        .apply { bottomMargin = dpToPx(4) }
              }
          feedColumn.addView(msgTv)
        }
      }
      feedScroll.post { feedScroll.fullScroll(View.FOCUS_DOWN) }
    }

    // 4. Quick Action Chips
    val quickRow = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
    val quickInner = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

    val input =
        EditText(this).apply {
          hint = "Ask AI or command (e.g. Read screen)"
          setTextColor(Color.parseColor("#FAFAFA"))
          setHintTextColor(Color.parseColor("#71717A"))
          textSize = 13f
          setPadding(dpToPx(12), dpToPx(8), dpToPx(12), dpToPx(8))
          background =
              GradientDrawable().apply {
                cornerRadius = dpToPx(12).toFloat()
                setColor(Color.parseColor("#161622"))
                setStroke(dpToPx(1), Color.parseColor("#272736"))
              }
          layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

    fun submitCommand(cmdText: String) {
      val cmd = cmdText.trim()
      if (cmd.isEmpty()) return
      serviceScope.launch {
        val prefs = prefsRepo?.preferences?.first()
        latestCustomPrompt = prefs?.customSystemPrompt.orEmpty()
        val convId = prefs?.activeConversationId ?: "default_session"
        val repo = repository ?: return@launch
        repo.appendMessage(convId, role = "user", content = cmd)
        val recent = repo.getRecentMessages(convId, 6).map { it.role to it.content }
        renderFeedMessages(recent + ("assistant" to "Thinking..."))

        val outcome =
            taskEngine?.executeUserCommand(
                command = cmd,
                conversationId = convId,
                allowFallback = prefs?.autoFallbackEnabled ?: true,
                onStreamingReply = { stepUpdate ->
                  serviceScope.launch {
                    renderFeedMessages(recent + ("assistant" to stepUpdate))
                  }
                },
            )
        if (outcome != null) {
          val role = if (outcome.status == "FAILED") "error" else "assistant"
          repo.appendMessage(
              conversationId = convId,
              role = role,
              content = outcome.summary,
              providerUsed = outcome.providerUsed,
              modelUsed = outcome.modelUsed,
              latencyMs = outcome.latencyMs,
          )
        }
        val updated = repo.getRecentMessages(convId, 6).map { it.role to it.content }
        renderFeedMessages(updated)
      }
    }

    listOf("Read screen", "Scroll down", "Go back").forEach { label ->
      quickInner.addView(makeOverlayChip(label, "#181824", "#D4D4D8") { submitCommand(label) })
      quickInner.addView(spaceView(dpToPx(6)))
    }
    quickInner.addView(
        makeOverlayChip("Stop", "#2B161B", "#FCA5A5") {
          taskEngine?.cancelCurrentTask()
          modelSubTv.text = "Task stopped"
        }
    )
    quickRow.addView(quickInner)

    // 5. Input Bar Row
    val sendBtn =
        makeOverlayChip("Send", "#6366F1", "#FFFFFF") {
          val txt = input.text?.toString().orEmpty()
          input.setText("")
          submitCommand(txt)
        }

    val inputRow =
        LinearLayout(this).apply {
          orientation = LinearLayout.HORIZONTAL
          gravity = Gravity.CENTER_VERTICAL
          setPadding(0, dpToPx(8), 0, 0)
        }
    inputRow.addView(input)
    inputRow.addView(spaceView(dpToPx(8)))
    inputRow.addView(sendBtn)

    container.addView(dragHandle)
    container.addView(headerRow)
    container.addView(feedScroll)
    container.addView(quickRow)
    container.addView(inputRow)

    // Hydrate active provider and history
    serviceScope.launch {
      val snap = AccessibilityBridge.snapshot.value
      val repo = repository
      val prefs = prefsRepo?.preferences?.first()
      val activeProvider = repo?.getAllProviders()?.firstOrNull { it.isDefault && it.enabled }
      val winLabel = if (snap.isServiceConnected) snap.activePackage.ifBlank { "System" } else "Accessibility off"
      modelSubTv.text =
          "${activeProvider?.name ?: "No provider"} · ${activeProvider?.defaultModel ?: "unset"} · $winLabel"
      val convId = prefs?.activeConversationId ?: "default_session"
      val history = repo?.getRecentMessages(convId, 6)?.map { it.role to it.content }.orEmpty()
      renderFeedMessages(history)
    }

    panelParams = params
    panelView = container
    isPanelExpanded = true
    runCatching { wm.addView(container, params) }
  }

  private fun makeOverlayChip(
      label: String,
      bgHex: String,
      fgHex: String,
      onClick: () -> Unit,
  ): TextView {
    return TextView(this).apply {
      text = label
      textSize = 12f
      setTextColor(Color.parseColor(fgHex))
      setPadding(dpToPx(12), dpToPx(6), dpToPx(12), dpToPx(6))
      background =
          GradientDrawable().apply {
            cornerRadius = dpToPx(12).toFloat()
            setColor(Color.parseColor(bgHex))
          }
      setOnClickListener { onClick() }
    }
  }

  private fun spaceView(widthPx: Int): View =
      View(this).apply { layoutParams = LinearLayout.LayoutParams(widthPx, 1) }

  private fun detachAllViews() {
    val wm = windowManager ?: return
    bubbleView?.let { runCatching { wm.removeView(it) } }
    panelView?.let { runCatching { wm.removeView(it) } }
    bubbleView = null
    panelView = null
    isPanelExpanded = false
  }

  private fun screenSizePx(): Pair<Int, Int> {
    val wm = windowManager
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
      val bounds = wm.currentWindowMetrics.bounds
      bounds.width() to bounds.height()
    } else {
      val dm = resources.displayMetrics
      dm.widthPixels to dm.heightPixels
    }
  }

  private fun dpToPx(dp: Int): Int {
    return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics,
        )
        .toInt()
  }

  private fun createNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val mgr = getSystemService(NotificationManager::class.java)
      val channel =
          NotificationChannel(
                  CHANNEL_ID,
                  "KALDA Floating Assistant",
                  NotificationManager.IMPORTANCE_LOW,
              )
              .apply { description = "Keeps the KALDA floating assistant overlay active." }
      mgr.createNotificationChannel(channel)
    }
  }

  private fun buildForegroundNotification(): Notification {
    val openIntent =
        PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
    val stopIntent =
        PendingIntent.getService(
            this,
            1,
            Intent(this, KaldaOverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
    return NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle("KALDA AI Floating Assistant 2.1.1")
        .setContentText("Tap bubble to open assistant. Drag anywhere on screen.")
        .setOngoing(true)
        .setContentIntent(openIntent)
        .addAction(0, "Stop Overlay", stopIntent)
        .build()
  }
}
