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
  private var panelView: View? = null
  private var bubbleParams: WindowManager.LayoutParams? = null
  private var panelParams: WindowManager.LayoutParams? = null
  private var isPanelExpanded = false
  private var pendingAutoExpand = false
  private var snapToEdge = true
  private var bubbleSizePx = 140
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
      snapToEdge = prefs?.overlaySnapToEdge ?: true
      bubbleSizePx = dpToPx(prefs?.overlayBubbleSizeDp ?: 56)
      attachOverlayBubble(prefs?.overlayOpacity ?: 0.94f)
      OverlayRuntimeState.setRunning(true, "Floating assistant active")
      if (pendingAutoExpand && !isPanelExpanded) {
        pendingAutoExpand = false
        showExpandedPanel()
      }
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
      if (bubbleView == null) {
        pendingAutoExpand = true
      } else if (!isPanelExpanded) {
        showExpandedPanel()
      }
    }
    return START_STICKY
  }

  override fun onConfigurationChanged(newConfig: Configuration) {
    super.onConfigurationChanged(newConfig)
    val wm = windowManager ?: return
    val bp = bubbleParams ?: return
    val (sw, sh) = screenSizePx()
    val clamped =
        OverlayBoundsCalculator.clampPosition(
            x = bp.x,
            y = bp.y,
            screenWidthPx = sw,
            screenHeightPx = sh,
            bubbleWidthPx = bubbleSizePx,
            bubbleHeightPx = bubbleSizePx,
        )
    bp.x = clamped.x
    bp.y = clamped.y
    bubbleView?.let { runCatching { wm.updateViewLayout(it, bp) } }
  }

  override fun onDestroy() {
    super.onDestroy()
    detachViews()
    serviceScope.cancel()
    OverlayRuntimeState.setRunning(false, "Overlay stopped")
  }

  private fun attachOverlayBubble(alphaValue: Float) {
    val wm = windowManager ?: return
    val (sw, sh) = screenSizePx()
    val initial =
        OverlayBoundsCalculator.clampPosition(
            x = sw - bubbleSizePx - 16,
            y = (sh * 0.35f).toInt(),
            screenWidthPx = sw,
            screenHeightPx = sh,
            bubbleWidthPx = bubbleSizePx,
            bubbleHeightPx = bubbleSizePx,
        )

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
              x = initial.x
              y = initial.y
            }

    val bubble =
        TextView(this).apply {
          text = "K"
          textSize = 18f
          typeface = Typeface.DEFAULT_BOLD
          setTextColor(Color.parseColor("#FAFAFA"))
          gravity = Gravity.CENTER
          alpha = alphaValue
          contentDescription = getString(R.string.overlay_bubble_cd)
          background =
              GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#111116"))
                setStroke(dpToPx(2), Color.parseColor("#6366F1"))
              }
          elevation = dpToPx(6).toFloat()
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
          val clamped =
              OverlayBoundsCalculator.clampPosition(
                  x = startX + dx,
                  y = startY + dy,
                  screenWidthPx = cw,
                  screenHeightPx = ch,
                  bubbleWidthPx = bubbleSizePx,
                  bubbleHeightPx = bubbleSizePx,
              )
          params.x = clamped.x
          params.y = clamped.y
          runCatching { wm.updateViewLayout(bubble, params) }
          true
        }
        MotionEvent.ACTION_UP -> {
          if (!moved) {
            toggleExpandedPanel()
          } else if (snapToEdge) {
            val (cw, ch) = screenSizePx()
            val snapped =
                OverlayBoundsCalculator.snapToEdge(
                    currentX = params.x,
                    currentY = params.y,
                    screenWidthPx = cw,
                    screenHeightPx = ch,
                    bubbleWidthPx = bubbleSizePx,
                    bubbleHeightPx = bubbleSizePx,
                )
            params.x = snapped.x
            params.y = snapped.y
            runCatching { wm.updateViewLayout(bubble, params) }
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

  private fun toggleExpandedPanel() {
    if (isPanelExpanded) {
      panelView?.let { view -> runCatching { windowManager?.removeView(view) } }
      panelView = null
      isPanelExpanded = false
    } else {
      showExpandedPanel()
    }
  }

  private fun showExpandedPanel() {
    val wm = windowManager ?: return
    val (sw, sh) = screenSizePx()
    val panelW = OverlayBoundsCalculator.computePanelWidthPx(sw)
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
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT,
            )
            .apply {
              gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
              y = (sh * 0.12f).toInt().coerceAtLeast(dpToPx(44))
              softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            }

    val container =
        LinearLayout(this).apply {
          orientation = LinearLayout.VERTICAL
          setPadding(dpToPx(16), dpToPx(14), dpToPx(16), dpToPx(14))
          background =
              GradientDrawable().apply {
                cornerRadius = dpToPx(20).toFloat()
                setColor(Color.parseColor("#0D0D12"))
                setStroke(dpToPx(1), Color.parseColor("#27272F"))
              }
        }

    val headerRow =
        LinearLayout(this).apply {
          orientation = LinearLayout.HORIZONTAL
          gravity = Gravity.CENTER_VERTICAL
        }
    val titleCol =
        LinearLayout(this).apply {
          orientation = LinearLayout.VERTICAL
          layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
    val titleTv =
        TextView(this).apply {
          text = "KALDA Assistant"
          setTextColor(Color.parseColor("#FAFAFA"))
          textSize = 15f
          typeface = Typeface.DEFAULT_BOLD
        }
    val modelSubTv =
        TextView(this).apply {
          text = "Loading active provider..."
          setTextColor(Color.parseColor("#A1A1AA"))
          textSize = 12f
        }
    titleCol.addView(titleTv)
    titleCol.addView(modelSubTv)

    val openAppBtn =
        makeOverlayChip("Open App", "#18181F", "#E4E4E7") {
          toggleExpandedPanel()
          val launch = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          startActivity(launch)
        }
    val closeBtn =
        makeOverlayChip("×", "#18181F", "#FAFAFA") { toggleExpandedPanel() }

    headerRow.addView(titleCol)
    headerRow.addView(openAppBtn)
    headerRow.addView(spaceView(dpToPx(6)))
    headerRow.addView(closeBtn)

    val feedScroll =
        ScrollView(this).apply {
          layoutParams =
              LinearLayout.LayoutParams(
                      LinearLayout.LayoutParams.MATCH_PARENT,
                      (sh * 0.24f).toInt().coerceIn(dpToPx(130), dpToPx(240)),
                  )
                  .apply { topMargin = dpToPx(10); bottomMargin = dpToPx(8) }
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
              text = "Ready over any app. Ask a question or run a device action."
              setTextColor(Color.parseColor("#A1A1AA"))
              textSize = 13f
              setPadding(0, dpToPx(8), 0, dpToPx(8))
            }
        feedColumn.addView(empty)
      } else {
        items.takeLast(8).forEach { (role, content) ->
          val isUser = role == "user"
          val msgTv =
              TextView(this).apply {
                text = if (isUser) "You: $content" else content
                setTextColor(
                    if (isUser) Color.parseColor("#E0E7FF")
                    else if (role == "error") Color.parseColor("#FCA5A5")
                    else Color.parseColor("#F4F4F5")
                )
                textSize = 13f
                setPadding(dpToPx(10), dpToPx(8), dpToPx(10), dpToPx(8))
                background =
                    GradientDrawable().apply {
                      cornerRadius = dpToPx(12).toFloat()
                      setColor(
                          if (isUser) Color.parseColor("#1E1B4B")
                          else Color.parseColor("#16161D")
                      )
                    }
                layoutParams =
                    LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        )
                        .apply { bottomMargin = dpToPx(6) }
              }
          feedColumn.addView(msgTv)
        }
      }
      feedScroll.post { feedScroll.fullScroll(View.FOCUS_DOWN) }
    }

    val input =
        EditText(this).apply {
          hint = "Ask AI or command (e.g. Read screen)"
          setTextColor(Color.parseColor("#FAFAFA"))
          setHintTextColor(Color.parseColor("#71717A"))
          textSize = 14f
          setPadding(dpToPx(14), dpToPx(10), dpToPx(14), dpToPx(10))
          background =
              GradientDrawable().apply {
                cornerRadius = dpToPx(14).toFloat()
                setColor(Color.parseColor("#16161D"))
                setStroke(dpToPx(1), Color.parseColor("#27272F"))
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
        val recent = repo.getRecentMessages(convId, 8).map { it.role to it.content }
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
        val updated = repo.getRecentMessages(convId, 8).map { it.role to it.content }
        renderFeedMessages(updated)
      }
    }

    val quickRow = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
    val quickInner = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    listOf("Read screen", "Scroll down", "Go back").forEach { label ->
      quickInner.addView(makeOverlayChip(label, "#18181F", "#D4D4D8") { submitCommand(label) })
      quickInner.addView(spaceView(dpToPx(6)))
    }
    quickInner.addView(
        makeOverlayChip("Stop", "#2A1519", "#FCA5A5") {
          taskEngine?.cancelCurrentTask()
          modelSubTv.text = "Task stopped"
        }
    )
    quickRow.addView(quickInner)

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

    container.addView(headerRow)
    container.addView(feedScroll)
    container.addView(quickRow)
    container.addView(inputRow)

    // Hydrate header & existing messages from Room
    serviceScope.launch {
      val snap = AccessibilityBridge.snapshot.value
      val repo = repository
      val prefs = prefsRepo?.preferences?.first()
      val activeProvider = repo?.getAllProviders()?.firstOrNull { it.isDefault && it.enabled }
      val winLabel = if (snap.isServiceConnected) snap.activePackage.ifBlank { "System" } else "Accessibility off"
      modelSubTv.text =
          "${activeProvider?.name ?: "No provider"} · ${activeProvider?.defaultModel ?: "unset"} · $winLabel"
      val convId = prefs?.activeConversationId ?: "default_session"
      val history = repo?.getRecentMessages(convId, 8)?.map { it.role to it.content }.orEmpty()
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
      setPadding(dpToPx(12), dpToPx(8), dpToPx(12), dpToPx(8))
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

  private fun detachViews() {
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
        .setContentTitle("KALDA AI Overlay Active")
        .setContentText("Tap bubble anywhere on screen to use KALDA.")
        .setOngoing(true)
        .setContentIntent(openIntent)
        .addAction(0, "Stop Overlay", stopIntent)
        .build()
  }
}
