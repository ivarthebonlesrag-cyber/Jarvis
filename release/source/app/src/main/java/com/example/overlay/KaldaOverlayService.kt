package com.example.overlay

import android.animation.ValueAnimator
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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.example.BuildConfig
import com.example.MainActivity
import com.example.R
import com.example.data.local.KaldaDatabase
import com.example.data.local.TaskStepEntity
import com.example.data.prefs.UserPreferencesRepository
import com.example.data.repository.KaldaRepository
import com.example.engine.AutonomousTaskEngine
import com.example.engine.TaskExecutionState
import com.example.security.SecureCredentialVault
import com.example.ui.FriendlyTextFormatter
import com.example.ui.screens.KaldaRoutes
import com.example.voice.VoiceController
import com.example.voice.VoiceUiState
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

object OverlayRuntimeState {
  private val _isRunning = MutableStateFlow(false)
  val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

  private val _lastStatus = MutableStateFlow("Ready")
  val lastStatus: StateFlow<String> = _lastStatus.asStateFlow()

  internal fun setRunning(running: Boolean, status: String) {
    _isRunning.value = running
    _lastStatus.value = status
  }
}

private enum class BubbleStatusState {
  IDLE,
  THINKING,
  ACTING,
  ERROR,
}

class KaldaOverlayService : Service() {

  companion object {
    const val ACTION_START = "com.kalda.ai.action.START_OVERLAY"
    const val ACTION_STOP = "com.kalda.ai.action.STOP_OVERLAY"
    const val ACTION_OPEN_PANEL = "com.kalda.ai.action.OPEN_PANEL"
    private const val CHANNEL_ID = "kalda_overlay_channel"
    private const val NOTIFICATION_ID = 4201

    private const val COLOR_BG = "#09090B"
    private const val COLOR_SURFACE_1 = "#111115"
    private const val COLOR_SURFACE_2 = "#18181E"
    private const val COLOR_SURFACE_3 = "#22222A"
    private const val COLOR_INDIGO = "#6366F1"
    private const val COLOR_INDIGO_GLOW = "#818CF8"
    private const val COLOR_TEXT_1 = "#FAFAFA"
    private const val COLOR_TEXT_2 = "#A1A1AA"
    private const val COLOR_BORDER = "#2C2C35"
    private const val COLOR_SUCCESS = "#34D399"
    private const val COLOR_WARNING = "#FBBF24"
    private const val COLOR_ERROR = "#F87171"
    private const val COLOR_USER_BUBBLE = "#1E1B4B"

    @Volatile private var activeInstance: KaldaOverlayService? = null

    fun setTouchable(touchable: Boolean) {
      activeInstance?.setTouchableInternal(touchable)
    }

    fun setHiddenForCapture(hidden: Boolean) {
      activeInstance?.setHiddenForCaptureInternal(hidden)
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

  private val mainHandler = Handler(Looper.getMainLooper())
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var windowManager: WindowManager? = null

  private var bubbleView: FrameLayout? = null
  private var bubbleCoreView: TextView? = null
  private var bubbleDotView: View? = null
  private var bubbleParams: WindowManager.LayoutParams? = null
  private var glowAnimator: ValueAnimator? = null

  private var closeTargetView: TextView? = null
  private var closeTargetParams: WindowManager.LayoutParams? = null

  private var miniBarView: LinearLayout? = null
  private var miniBarParams: WindowManager.LayoutParams? = null
  private var miniStatusTv: TextView? = null

  private var panelView: LinearLayout? = null
  private var panelParams: WindowManager.LayoutParams? = null
  private var panelSubTv: TextView? = null
  private var panelStepListContainer: LinearLayout? = null

  private var bubbleSizePx = 140
  private var savedBubbleX = -1
  private var savedBubbleY = -1
  private var savedMiniX = -1
  private var savedMiniY = -1
  private var savedPanelX = -1
  private var savedPanelY = -1

  private var repository: KaldaRepository? = null
  private var prefsRepo: UserPreferencesRepository? = null
  private var taskEngine: AutonomousTaskEngine? = null
  private var voiceController: VoiceController? = null
  private var stepsCollectorJob: Job? = null
  private var activeRunSteps: List<TaskStepEntity> = emptyList()
  @Volatile private var latestCustomPrompt: String = ""
  @Volatile private var currentBubbleState: BubbleStatusState = BubbleStatusState.IDLE
  @Volatile private var currentStatusLabel: String = "Ready"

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
      OverlayRuntimeState.setRunning(false, "Overlay permission needed")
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
    voiceController = VoiceController(this)

    windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

    serviceScope.launch {
      taskEngine?.state?.collectLatest { st ->
        when (st) {
          is TaskExecutionState.Idle -> {
            updateStateVisuals(BubbleStatusState.IDLE, "Ready")
          }
          is TaskExecutionState.Running -> {
            val isThinking = st.currentStep.contains("Plan", true) || st.currentStep.contains("Analys", true)
            val nextState = if (isThinking) BubbleStatusState.THINKING else BubbleStatusState.ACTING
            val statusTxt = if (isThinking) "Thinking..." else "Acting..."
            updateStateVisuals(nextState, statusTxt)
            watchStepsForRun(st.taskRunId)
          }
          is TaskExecutionState.AwaitingConfirmation -> {
            updateStateVisuals(BubbleStatusState.ACTING, "Confirm action")
            watchStepsForRun(st.taskRunId)
          }
          is TaskExecutionState.Completed -> {
            updateStateVisuals(BubbleStatusState.IDLE, "Done")
            watchStepsForRun(st.taskRunId)
          }
          is TaskExecutionState.Error -> {
            updateStateVisuals(BubbleStatusState.ERROR, FriendlyTextFormatter.formatError(st.message))
          }
        }
      }
    }

    serviceScope.launch {
      repo.ensureSeededDefaults()
      val prefs = prefsRepo?.preferences?.first()
      latestCustomPrompt = prefs?.customSystemPrompt.orEmpty()
      bubbleSizePx = dpToPx(prefs?.overlayBubbleSizeDp ?: 56)
      showBubble()
      OverlayRuntimeState.setRunning(true, "Ready")
    }
  }

  private fun watchStepsForRun(taskRunId: String) {
    if (taskRunId.isBlank() || taskRunId == "stopped" || taskRunId == "cancelled") return
    stepsCollectorJob?.cancel()
    stepsCollectorJob =
        serviceScope.launch {
          repository?.observeStepsForTask(taskRunId)?.collectLatest { steps ->
            activeRunSteps = steps
            renderStepList(panelStepListContainer, steps)
          }
        }
  }

  private fun updateStateVisuals(state: BubbleStatusState, statusText: String) {
    currentBubbleState = state
    currentStatusLabel = statusText
    runOnMainNow {
      miniStatusTv?.text = statusText
      bubbleDotView?.background = makeDotDrawable(stateColorHex(state))
      val working = state == BubbleStatusState.THINKING || state == BubbleStatusState.ACTING
      updateBubbleGlow(working)
    }
  }

  private fun stateColorHex(state: BubbleStatusState): String =
      when (state) {
        BubbleStatusState.IDLE -> COLOR_SUCCESS
        BubbleStatusState.THINKING -> COLOR_INDIGO
        BubbleStatusState.ACTING -> COLOR_WARNING
        BubbleStatusState.ERROR -> COLOR_ERROR
      }

  private fun updateBubbleGlow(active: Boolean) {
    val core = bubbleCoreView ?: return
    if (!active) {
      glowAnimator?.cancel()
      glowAnimator = null
      core.background = makeBubbleCoreDrawable(COLOR_INDIGO, strokeDp = 2)
      return
    }
    if (glowAnimator?.isRunning == true) return
    glowAnimator =
        ValueAnimator.ofFloat(0f, 1f).apply {
          duration = 800L
          repeatCount = ValueAnimator.INFINITE
          repeatMode = ValueAnimator.REVERSE
          addUpdateListener { anim ->
            val f = anim.animatedValue as Float
            val stroke = dpToPx(if (f > 0.5f) 3 else 2)
            val hex = if (f > 0.5f) COLOR_INDIGO_GLOW else COLOR_INDIGO
            core.background = makeBubbleCoreDrawable(hex, strokePx = stroke)
          }
          start()
        }
  }

  private fun runOnMainNow(block: () -> Unit) {
    if (Looper.myLooper() == Looper.getMainLooper()) {
      block()
    } else {
      mainHandler.post(block)
    }
  }

  fun setTouchableInternal(touchable: Boolean) {
    runOnMainNow {
      val wm = windowManager ?: return@runOnMainNow
      val pairs =
          listOf(
              bubbleView to bubbleParams,
              miniBarView to miniBarParams,
              panelView to panelParams,
          )
      pairs.forEach { (view, params) ->
        if (view != null && params != null) {
          if (!touchable) {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
          } else {
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
          }
          runCatching { wm.updateViewLayout(view, params) }
        }
      }
    }
  }

  fun setHiddenForCaptureInternal(hidden: Boolean) {
    runOnMainNow {
      val vis = if (hidden) View.INVISIBLE else View.VISIBLE
      bubbleView?.visibility = vis
      miniBarView?.visibility = vis
      panelView?.visibility = vis
      setTouchableInternal(!hidden)
    }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      stopSelf()
      return START_NOT_STICKY
    }
    if (!Settings.canDrawOverlays(this)) {
      OverlayRuntimeState.setRunning(false, "Overlay permission needed")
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
      bp.y = bp.y.coerceIn(dpToPx(16), (sh - bubbleSizePx - dpToPx(24)).coerceAtLeast(dpToPx(16)))
      bubbleView?.let { runCatching { wm.updateViewLayout(it, bp) } }
    }

    miniBarParams?.let { mp ->
      val mView = miniBarView ?: return@let
      val curW = mView.width.takeIf { it > 0 } ?: dpToPx(320)
      val curH = mView.height.takeIf { it > 0 } ?: dpToPx(56)
      mp.x = mp.x.coerceIn(0, (sw - curW).coerceAtLeast(0))
      mp.y = mp.y.coerceIn(dpToPx(16), (sh - curH - dpToPx(24)).coerceAtLeast(dpToPx(16)))
      runCatching { wm.updateViewLayout(mView, mp) }
    }

    panelParams?.let { pp ->
      val pView = panelView ?: return@let
      val curW = pView.width.takeIf { it > 0 } ?: dpToPx(320)
      val curH = pView.height.takeIf { it > 0 } ?: dpToPx(280)
      pp.x = pp.x.coerceIn(0, (sw - curW).coerceAtLeast(0))
      pp.y = pp.y.coerceIn(dpToPx(16), (sh - curH - dpToPx(24)).coerceAtLeast(dpToPx(16)))
      runCatching { wm.updateViewLayout(pView, pp) }
    }
  }

  override fun onDestroy() {
    super.onDestroy()
    glowAnimator?.cancel()
    glowAnimator = null
    stepsCollectorJob?.cancel()
    voiceController?.destroy()
    detachAllViews()
    serviceScope.cancel()
    OverlayRuntimeState.setRunning(false, "Stopped")
  }

  /**
   * State 1: Bubble (56dp K logo + subtle glow while working + status dot + drag & bottom X-to-close)
   */
  private fun showBubble() {
    val wm = windowManager ?: return
    removeMiniBarOnly()
    removePanelOnly()

    if (bubbleView != null) return

    val (sw, sh) = screenSizePx()
    val initialX = if (savedBubbleX >= 0) savedBubbleX else (sw - bubbleSizePx - dpToPx(16))
    val initialY = if (savedBubbleY >= 0) savedBubbleY else (sh * 0.40f).toInt()

    val params =
        WindowManager.LayoutParams(
                bubbleSizePx,
                bubbleSizePx,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT,
            )
            .apply {
              gravity = Gravity.TOP or Gravity.START
              x = initialX.coerceIn(0, (sw - bubbleSizePx).coerceAtLeast(0))
              y = initialY.coerceIn(dpToPx(16), (sh - bubbleSizePx - dpToPx(24)).coerceAtLeast(dpToPx(16)))
            }

    val wrapper =
        FrameLayout(this).apply {
          contentDescription = getString(R.string.overlay_bubble_cd)
        }

    val core =
        TextView(this).apply {
          text = "K"
          textSize = 18f
          typeface = Typeface.DEFAULT_BOLD
          setTextColor(Color.parseColor(COLOR_TEXT_1))
          gravity = Gravity.CENTER
          background = makeBubbleCoreDrawable(COLOR_INDIGO, strokeDp = 2)
          elevation = dpToPx(6).toFloat()
          layoutParams =
              FrameLayout.LayoutParams(
                  FrameLayout.LayoutParams.MATCH_PARENT,
                  FrameLayout.LayoutParams.MATCH_PARENT,
              )
        }

    val dotSize = dpToPx(12)
    val dot =
        View(this).apply {
          background = makeDotDrawable(stateColorHex(currentBubbleState))
          elevation = dpToPx(8).toFloat()
          layoutParams =
              FrameLayout.LayoutParams(dotSize, dotSize).apply {
                gravity = Gravity.TOP or Gravity.END
                topMargin = dpToPx(2)
                marginEnd = dpToPx(2)
              }
        }

    wrapper.addView(core)
    wrapper.addView(dot)

    var startX = 0
    var startY = 0
    var touchX = 0f
    var touchY = 0f
    var moved = false

    wrapper.setOnTouchListener { _, event ->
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
          if (abs(dx) > 8 || abs(dy) > 8) {
            if (!moved) showCloseTarget()
            moved = true
          }
          val (cw, ch) = screenSizePx()
          params.x = (startX + dx).coerceIn(0, (cw - bubbleSizePx).coerceAtLeast(0))
          params.y = (startY + dy).coerceIn(dpToPx(16), (ch - bubbleSizePx - dpToPx(16)).coerceAtLeast(dpToPx(16)))
          runCatching { wm.updateViewLayout(wrapper, params) }
          highlightCloseTargetIfNear(params.x + bubbleSizePx / 2, params.y + bubbleSizePx / 2)
          true
        }
        MotionEvent.ACTION_UP,
        MotionEvent.ACTION_CANCEL -> {
          val overClose =
              moved &&
                  isPointNearCloseTarget(params.x + bubbleSizePx / 2, params.y + bubbleSizePx / 2)
          hideCloseTarget()
          if (!moved && event.actionMasked == MotionEvent.ACTION_UP) {
            showPanel()
          } else if (overClose) {
            stopSelf()
          } else {
            savedBubbleX = params.x
            savedBubbleY = params.y
          }
          true
        }
        else -> false
      }
    }

    bubbleCoreView = core
    bubbleDotView = dot
    bubbleParams = params
    bubbleView = wrapper
    runCatching { wm.addView(wrapper, params) }
    val isWorking =
        currentBubbleState == BubbleStatusState.THINKING || currentBubbleState == BubbleStatusState.ACTING
    updateBubbleGlow(isWorking)
  }

  private fun showCloseTarget() {
    val wm = windowManager ?: return
    if (closeTargetView != null) return
    val size = dpToPx(56)
    val (_, sh) = screenSizePx()
    val params =
        WindowManager.LayoutParams(
                size,
                size,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT,
            )
            .apply {
              gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
              y = dpToPx(32).coerceAtMost((sh * 0.1f).toInt().coerceAtLeast(dpToPx(24)))
            }
    val target =
        TextView(this).apply {
          text = "✕"
          textSize = 20f
          setTextColor(Color.parseColor(COLOR_TEXT_1))
          gravity = Gravity.CENTER
          background = makeCircleCloseDrawable(highlighted = false)
          elevation = dpToPx(8).toFloat()
        }
    closeTargetParams = params
    closeTargetView = target
    runCatching { wm.addView(target, params) }
  }

  private fun isPointNearCloseTarget(centerX: Int, centerY: Int): Boolean {
    val (sw, sh) = screenSizePx()
    val targetX = sw / 2
    val targetY = sh - dpToPx(60)
    return hypot((centerX - targetX).toDouble(), (centerY - targetY).toDouble()) <= dpToPx(72)
  }

  private fun highlightCloseTargetIfNear(centerX: Int, centerY: Int) {
    val target = closeTargetView ?: return
    val near = isPointNearCloseTarget(centerX, centerY)
    target.background = makeCircleCloseDrawable(highlighted = near)
  }

  private fun hideCloseTarget() {
    val wm = windowManager ?: return
    closeTargetView?.let { runCatching { wm.removeView(it) } }
    closeTargetView = null
    closeTargetParams = null
  }

  /**
   * State 2: Draggable One-Line Mini Bar (status, mic, input, Stop, Expand)
   */
  private fun showMiniBar() {
    val wm = windowManager ?: return
    removeBubbleOnly()
    removePanelOnly()
    if (miniBarView != null) return

    val (sw, sh) = screenSizePx()
    val barW = (sw * 0.94f).toInt().coerceIn(dpToPx(300), dpToPx(540)).coerceAtMost(sw)
    val initialX = if (savedMiniX >= 0) savedMiniX else ((sw - barW) / 2).coerceAtLeast(0)
    val initialY = if (savedMiniY >= 0) savedMiniY else dpToPx(48)

    val params =
        WindowManager.LayoutParams(
                barW,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT,
            )
            .apply {
              gravity = Gravity.TOP or Gravity.START
              x = initialX.coerceIn(0, (sw - barW).coerceAtLeast(0))
              y = initialY.coerceIn(dpToPx(16), (sh - dpToPx(120)).coerceAtLeast(dpToPx(16)))
              softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            }

    val bar =
        LinearLayout(this).apply {
          orientation = LinearLayout.HORIZONTAL
          gravity = Gravity.CENTER_VERTICAL
          setPadding(dpToPx(8), dpToPx(6), dpToPx(8), dpToPx(6))
          background =
              GradientDrawable().apply {
                cornerRadius = dpToPx(16).toFloat()
                setColor(Color.parseColor(COLOR_SURFACE_1))
                setStroke(dpToPx(1), Color.parseColor(COLOR_BORDER))
              }
          elevation = dpToPx(10).toFloat()
        }

    bar.setOnTouchListener { _, event ->
      if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
        showBubble()
        true
      } else {
        false
      }
    }

    val statusPill =
        TextView(this).apply {
          text = currentStatusLabel
          textSize = 11f
          maxLines = 1
          ellipsize = TextUtils.TruncateAt.END
          setTextColor(Color.parseColor(COLOR_TEXT_2))
          setPadding(dpToPx(8), dpToPx(12), dpToPx(8), dpToPx(12))
          minimumHeight = dpToPx(48)
          gravity = Gravity.CENTER_VERTICAL
        }

    // Draggable grip + status area
    attachDragBehavior(statusPill, bar, params) { x, y ->
      savedMiniX = x
      savedMiniY = y
    }

    val input =
        EditText(this).apply {
          hint = "Ask KALDA..."
          maxLines = 1
          isSingleLine = true
          imeOptions = EditorInfo.IME_ACTION_SEND
          setTextColor(Color.parseColor(COLOR_TEXT_1))
          setHintTextColor(Color.parseColor(COLOR_TEXT_2))
          textSize = 13f
          setPadding(dpToPx(8), dpToPx(8), dpToPx(8), dpToPx(8))
          minimumHeight = dpToPx(48)
          background =
              GradientDrawable().apply {
                cornerRadius = dpToPx(12).toFloat()
                setColor(Color.parseColor(COLOR_SURFACE_2))
              }
          layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

    input.setOnEditorActionListener { _, actionId, _ ->
      if (actionId == EditorInfo.IME_ACTION_SEND) {
        val q = input.text?.toString().orEmpty().trim()
        if (q.isNotEmpty()) {
          input.setText("")
          submitCommand(q, null, null)
        }
        true
      } else {
        false
      }
    }

    val micBtn =
        makeOverlayIconBtn("Mic", COLOR_SURFACE_2, COLOR_TEXT_1) {
          val vc = voiceController
          if (vc != null && vc.hasMicrophonePermission()) {
            updateStateVisuals(BubbleStatusState.THINKING, "Listening...")
            vc.startListening { spoken ->
              if (spoken.isNotBlank()) submitCommand(spoken, null, null)
            }
          } else {
            openAppRoute(KaldaRoutes.PERMISSIONS)
          }
        }

    val stopBtn =
        makeOverlayIconBtn("Stop", COLOR_SURFACE_3, COLOR_ERROR) {
          taskEngine?.cancelCurrentTask()
          voiceController?.cancelListening()
          updateStateVisuals(BubbleStatusState.IDLE, "Stopped")
        }

    val expandBtn =
        makeOverlayIconBtn("Expand", COLOR_INDIGO, COLOR_TEXT_1) {
          showPanel()
        }

    bar.addView(statusPill)
    bar.addView(input)
    bar.addView(spaceView(dpToPx(4)))
    bar.addView(micBtn)
    bar.addView(spaceView(dpToPx(4)))
    bar.addView(stopBtn)
    bar.addView(spaceView(dpToPx(4)))
    bar.addView(expandBtn)

    miniStatusTv = statusPill
    miniBarParams = params
    miniBarView = bar
    runCatching { wm.addView(bar, params) }
  }

  /**
   * State 3: Panel (header with title/version/mini/minimize/settings, chat bubbles, step list, quick chips)
   */
  private fun showPanel() {
    val wm = windowManager ?: return
    removeBubbleOnly()
    removeMiniBarOnly()
    if (panelView != null) return

    val (sw, sh) = screenSizePx()
    val panelW = (sw * 0.92f).toInt().coerceIn(dpToPx(296), dpToPx(520)).coerceAtMost(sw)
    val maxPanelHeight = (sh * 0.55f).toInt()

    val initialX = if (savedPanelX >= 0) savedPanelX else ((sw - panelW) / 2).coerceAtLeast(0)
    val initialY = if (savedPanelY >= 0) savedPanelY else dpToPx(40)

    val params =
        WindowManager.LayoutParams(
                panelW,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT,
            )
            .apply {
              gravity = Gravity.TOP or Gravity.START
              x = initialX.coerceIn(0, (sw - panelW).coerceAtLeast(0))
              y = initialY.coerceIn(dpToPx(16), (sh - dpToPx(240)).coerceAtLeast(dpToPx(16)))
              softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            }

    val container =
        LinearLayout(this).apply {
          orientation = LinearLayout.VERTICAL
          setPadding(dpToPx(16), dpToPx(8), dpToPx(16), dpToPx(16))
          background =
              GradientDrawable().apply {
                cornerRadius = dpToPx(16).toFloat()
                setColor(Color.parseColor(COLOR_SURFACE_1))
                setStroke(dpToPx(1), Color.parseColor(COLOR_BORDER))
              }
          elevation = dpToPx(12).toFloat()
        }

    container.setOnTouchListener { _, event ->
      if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
        showBubble()
        true
      } else {
        false
      }
    }

    val dragHandle =
        View(this).apply {
          layoutParams =
              LinearLayout.LayoutParams(dpToPx(40), dpToPx(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dpToPx(8)
              }
          background =
              GradientDrawable().apply {
                cornerRadius = dpToPx(4).toFloat()
                setColor(Color.parseColor(COLOR_BORDER))
              }
        }

    // Header Row: Title + Version, Mini Bar, Settings Icon, Minimize
    val headerRow =
        LinearLayout(this).apply {
          orientation = LinearLayout.HORIZONTAL
          gravity = Gravity.CENTER_VERTICAL
          setPadding(0, 0, 0, dpToPx(8))
        }

    val titleCol =
        LinearLayout(this).apply {
          orientation = LinearLayout.VERTICAL
          layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

    val titleTv =
        TextView(this).apply {
          text = "KALDA · ${BuildConfig.VERSION_NAME}"
          setTextColor(Color.parseColor(COLOR_TEXT_1))
          textSize = 15f
          typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
          maxLines = 1
        }

    val subTv =
        TextView(this).apply {
          text = "Leader: Google Gemini · Ready"
          setTextColor(Color.parseColor(COLOR_TEXT_2))
          textSize = 12f
          maxLines = 1
          ellipsize = TextUtils.TruncateAt.END
        }

    titleCol.addView(titleTv)
    titleCol.addView(subTv)

    val miniBtn =
        makeOverlayChip("Mini", COLOR_SURFACE_2, COLOR_TEXT_1) {
          showMiniBar()
        }

    val settingsBtn =
        makeOverlayChip("Settings", COLOR_SURFACE_2, COLOR_TEXT_1) {
          openAppRoute(KaldaRoutes.SETTINGS)
        }

    val minimizeBtn =
        makeOverlayChip("—", COLOR_SURFACE_2, COLOR_TEXT_1) {
          showBubble()
        }

    headerRow.addView(titleCol)
    headerRow.addView(miniBtn)
    headerRow.addView(spaceView(dpToPx(8)))
    headerRow.addView(settingsBtn)
    headerRow.addView(spaceView(dpToPx(8)))
    headerRow.addView(minimizeBtn)

    attachDragBehavior(dragHandle, container, params) { x, y ->
      savedPanelX = x
      savedPanelY = y
    }
    attachDragBehavior(titleCol, container, params) { x, y ->
      savedPanelX = x
      savedPanelY = y
    }

    // Chat + Step list area constrained cleanly within 55% panel height
    val feedScroll =
        ScrollView(this).apply {
          layoutParams =
              LinearLayout.LayoutParams(
                      LinearLayout.LayoutParams.MATCH_PARENT,
                      (maxPanelHeight * 0.48f).toInt().coerceIn(dpToPx(112), dpToPx(220)),
                  )
                  .apply {
                    topMargin = dpToPx(4)
                    bottomMargin = dpToPx(8)
                  }
        }

    val feedRoot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val chatColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val stepListCol =
        LinearLayout(this).apply {
          orientation = LinearLayout.VERTICAL
          setPadding(0, dpToPx(6), 0, 0)
        }

    feedRoot.addView(chatColumn)
    feedRoot.addView(stepListCol)
    feedScroll.addView(feedRoot)

    fun renderFeedMessages(items: List<Pair<String, String>>) {
      chatColumn.removeAllViews()
      if (items.isEmpty()) {
        val empty =
            TextView(this).apply {
              text = "Ready over any app. Ask a question or give a command."
              setTextColor(Color.parseColor(COLOR_TEXT_2))
              textSize = 13f
              setPadding(0, dpToPx(4), 0, dpToPx(4))
            }
        chatColumn.addView(empty)
      } else {
        items.takeLast(5).forEach { (role, rawContent) ->
          val isUser = role == "user"
          val isError = role == "error"
          val cleanText =
              when {
                isUser -> rawContent
                isError -> FriendlyTextFormatter.formatError(rawContent)
                else -> FriendlyTextFormatter.formatAssistantReply(rawContent)
              }

          val rowWrap =
              LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = if (isUser) Gravity.END else Gravity.START
                layoutParams =
                    LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        )
                        .apply { bottomMargin = dpToPx(8) }
              }

          val bubble =
              TextView(this).apply {
                text = cleanText
                setTextColor(
                    Color.parseColor(
                        if (isError) COLOR_ERROR else COLOR_TEXT_1
                    )
                )
                textSize = 13f
                setPadding(dpToPx(12), dpToPx(8), dpToPx(12), dpToPx(8))
                background =
                    GradientDrawable().apply {
                      cornerRadius = dpToPx(16).toFloat()
                      setColor(
                          Color.parseColor(
                              if (isUser) COLOR_USER_BUBBLE else COLOR_SURFACE_2
                          )
                      )
                      if (isError) {
                        setStroke(dpToPx(1), Color.parseColor(COLOR_ERROR))
                      }
                    }
              }
          rowWrap.addView(bubble)
          chatColumn.addView(rowWrap)
        }
      }
      feedScroll.post { feedScroll.fullScroll(View.FOCUS_DOWN) }
    }

    renderStepList(stepListCol, activeRunSteps)

    // Quick chips: Read screen, Scroll, Back, Stop
    val quickRow = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
    val quickInner = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

    val input =
        EditText(this).apply {
          hint = "Ask AI or command..."
          setTextColor(Color.parseColor(COLOR_TEXT_1))
          setHintTextColor(Color.parseColor(COLOR_TEXT_2))
          textSize = 14f
          setPadding(dpToPx(12), dpToPx(10), dpToPx(12), dpToPx(10))
          minimumHeight = dpToPx(48)
          background =
              GradientDrawable().apply {
                cornerRadius = dpToPx(16).toFloat()
                setColor(Color.parseColor(COLOR_SURFACE_2))
                setStroke(dpToPx(1), Color.parseColor(COLOR_BORDER))
              }
          layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

    // Ensure keyboard never covers input if user dragged panel near bottom
    input.setOnFocusChangeListener { _, hasFocus ->
      if (hasFocus) {
        val (_, curH) = screenSizePx()
        val safeTopY = dpToPx(32)
        if (params.y > (curH * 0.35f).toInt()) {
          params.y = safeTopY
          savedPanelY = safeTopY
          runCatching { wm.updateViewLayout(container, params) }
        }
      }
    }

    val onRefreshUi: (List<Pair<String, String>>) -> Unit = { msgs -> renderFeedMessages(msgs) }

    quickInner.addView(makeOverlayChip("Read screen", COLOR_SURFACE_2, COLOR_TEXT_1) {
      submitCommand("Read screen", subTv, onRefreshUi)
    })
    quickInner.addView(spaceView(dpToPx(8)))
    quickInner.addView(makeOverlayChip("Scroll", COLOR_SURFACE_2, COLOR_TEXT_1) {
      submitCommand("Scroll down", subTv, onRefreshUi)
    })
    quickInner.addView(spaceView(dpToPx(8)))
    quickInner.addView(makeOverlayChip("Back", COLOR_SURFACE_2, COLOR_TEXT_1) {
      submitCommand("Go back", subTv, onRefreshUi)
    })
    quickInner.addView(spaceView(dpToPx(8)))
    quickInner.addView(makeOverlayChip("Stop", COLOR_SURFACE_3, COLOR_ERROR) {
      taskEngine?.cancelCurrentTask()
      updateStateVisuals(BubbleStatusState.IDLE, "Stopped")
      subTv.text = "Stopped"
    })
    quickRow.addView(quickInner)

    val sendBtn =
        makeOverlayChip("Send", COLOR_INDIGO, COLOR_TEXT_1) {
          val txt = input.text?.toString().orEmpty()
          input.setText("")
          submitCommand(txt, subTv, onRefreshUi)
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

    serviceScope.launch {
      val repo = repository
      val prefs = prefsRepo?.preferences?.first()
      val leaderId = prefs?.leaderProviderId ?: "gemini_official"
      val allProviders = repo?.getAllProviders().orEmpty()
      val leader =
          allProviders.firstOrNull { it.id == leaderId && it.enabled }
              ?: allProviders.firstOrNull { it.isDefault && it.enabled }
      subTv.text = "Leader: ${leader?.name ?: "Google Gemini"}"
      val convId = prefs?.activeConversationId ?: "default_session"
      val history = repo?.getRecentMessages(convId, 5)?.map { it.role to it.content }.orEmpty()
      renderFeedMessages(history)
    }

    panelSubTv = subTv
    panelStepListContainer = stepListCol
    panelParams = params
    panelView = container
    runCatching { wm.addView(container, params) }
  }

  private fun renderStepList(container: LinearLayout?, steps: List<TaskStepEntity>) {
    val target = container ?: return
    runOnMainNow {
      target.removeAllViews()
      if (steps.isEmpty()) return@runOnMainNow
      steps.takeLast(6).forEach { step ->
        val row =
            LinearLayout(this).apply {
              orientation = LinearLayout.HORIZONTAL
              gravity = Gravity.CENTER_VERTICAL
              setPadding(dpToPx(8), dpToPx(4), dpToPx(8), dpToPx(4))
            }
        val (symbol, colorHex) =
            when (step.status.uppercase()) {
              "SUCCESS", "COMPLETED" -> "✓" to COLOR_SUCCESS
              "FAILED", "CANCELLED" -> "✕" to COLOR_ERROR
              else -> "◦" to COLOR_INDIGO
            }
        val iconTv =
            TextView(this).apply {
              text = symbol
              textSize = 12f
              setTextColor(Color.parseColor(colorHex))
              setPadding(0, 0, dpToPx(8), 0)
            }
        val titleTv =
            TextView(this).apply {
              text = FriendlyTextFormatter.formatStepTitle(step)
              textSize = 12f
              maxLines = 1
              ellipsize = TextUtils.TruncateAt.END
              setTextColor(Color.parseColor(COLOR_TEXT_1))
              layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        val dur = FriendlyTextFormatter.formatDuration(step.latencyMs)
        val timeTv =
            TextView(this).apply {
              text = dur
              textSize = 11f
              setTextColor(Color.parseColor(COLOR_TEXT_2))
            }
        row.addView(iconTv)
        row.addView(titleTv)
        if (dur.isNotEmpty()) row.addView(timeTv)
        target.addView(row)
      }
    }
  }

  private fun submitCommand(
      cmdText: String,
      statusTarget: TextView?,
      onRefreshMessages: ((List<Pair<String, String>>) -> Unit)?,
  ) {
    val cmd = cmdText.trim()
    if (cmd.isEmpty()) return
    serviceScope.launch {
      val prefs = prefsRepo?.preferences?.first()
      latestCustomPrompt = prefs?.customSystemPrompt.orEmpty()
      val convId = prefs?.activeConversationId ?: "default_session"
      val repo = repository ?: return@launch
      repo.appendMessage(convId, role = "user", content = cmd)
      val recent = repo.getRecentMessages(convId, 5).map { it.role to it.content }
      onRefreshMessages?.invoke(recent + ("assistant" to "Thinking..."))

      val outcome =
          taskEngine?.executeUserCommand(
              command = cmd,
              conversationId = convId,
              allowFallback = prefs?.autoFallbackEnabled ?: true,
              leaderProviderId = prefs?.leaderProviderId ?: "gemini_official",
              smartSpeedRouting = prefs?.smartSpeedRouting ?: true,
              onStreamingReply = { stepUpdate ->
                serviceScope.launch {
                  val preview =
                      if (stepUpdate.startsWith("Turn") || stepUpdate.startsWith("Reading")) stepUpdate
                      else FriendlyTextFormatter.formatAssistantReply(stepUpdate)
                  onRefreshMessages?.invoke(recent + ("assistant" to preview))
                }
              },
          )
      if (outcome != null) {
        val usedFallback = outcome.providerUsed?.contains("Fallback", ignoreCase = true) == true
        val role = if (outcome.status == "FAILED") "error" else "assistant"
        val cleanSummary =
            if (outcome.status == "FAILED") {
              FriendlyTextFormatter.formatError(outcome.summary, usedOpenRouterFallback = usedFallback)
            } else {
              FriendlyTextFormatter.formatAssistantReply(outcome.summary)
            }
        val friendlyLabel =
            FriendlyTextFormatter.formatProviderLabel(outcome.providerUsed, fallbackActive = usedFallback)
        statusTarget?.text = friendlyLabel ?: "Ready"
        repo.appendMessage(
            conversationId = convId,
            role = role,
            content = cleanSummary,
            providerUsed = friendlyLabel,
            modelUsed = outcome.modelUsed,
            latencyMs = outcome.latencyMs,
        )
      }
      val updated = repo.getRecentMessages(convId, 5).map { it.role to it.content }
      onRefreshMessages?.invoke(updated)
    }
  }

  private fun openAppRoute(route: String) {
    showBubble()
    val launch =
        Intent(this, MainActivity::class.java).apply {
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
          putExtra(MainActivity.EXTRA_START_ROUTE, route)
        }
    runCatching { startActivity(launch) }
  }

  private fun attachDragBehavior(
      handle: View,
      rootWindowView: View,
      params: WindowManager.LayoutParams,
      onPositionSaved: (Int, Int) -> Unit,
  ) {
    val wm = windowManager ?: return
    var startX = 0
    var startY = 0
    var touchX = 0f
    var touchY = 0f
    handle.setOnTouchListener { _, event ->
      when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
          startX = params.x
          startY = params.y
          touchX = event.rawX
          touchY = event.rawY
          true
        }
        MotionEvent.ACTION_MOVE -> {
          val dx = (event.rawX - touchX).toInt()
          val dy = (event.rawY - touchY).toInt()
          val (cw, ch) = screenSizePx()
          val curW = rootWindowView.width.takeIf { it > 0 } ?: dpToPx(300)
          val curH = rootWindowView.height.takeIf { it > 0 } ?: dpToPx(120)
          params.x = (startX + dx).coerceIn(0, (cw - curW).coerceAtLeast(0))
          params.y = (startY + dy).coerceIn(dpToPx(16), (ch - curH - dpToPx(16)).coerceAtLeast(dpToPx(16)))
          runCatching { wm.updateViewLayout(rootWindowView, params) }
          true
        }
        MotionEvent.ACTION_UP -> {
          onPositionSaved(params.x, params.y)
          true
        }
        else -> false
      }
    }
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
      gravity = Gravity.CENTER
      minimumHeight = dpToPx(48)
      minimumWidth = dpToPx(48)
      setTextColor(Color.parseColor(fgHex))
      setPadding(dpToPx(12), dpToPx(8), dpToPx(12), dpToPx(8))
      background =
          GradientDrawable().apply {
            cornerRadius = dpToPx(16).toFloat()
            setColor(Color.parseColor(bgHex))
          }
      setOnClickListener { onClick() }
    }
  }

  private fun makeOverlayIconBtn(
      label: String,
      bgHex: String,
      fgHex: String,
      onClick: () -> Unit,
  ): TextView {
    return TextView(this).apply {
      text = label
      textSize = 11f
      gravity = Gravity.CENTER
      minimumHeight = dpToPx(48)
      minimumWidth = dpToPx(48)
      setTextColor(Color.parseColor(fgHex))
      setPadding(dpToPx(8), dpToPx(8), dpToPx(8), dpToPx(8))
      background =
          GradientDrawable().apply {
            cornerRadius = dpToPx(16).toFloat()
            setColor(Color.parseColor(bgHex))
          }
      setOnClickListener { onClick() }
    }
  }

  private fun makeBubbleCoreDrawable(strokeHex: String, strokeDp: Int = 2, strokePx: Int? = null): GradientDrawable {
    return GradientDrawable().apply {
      shape = GradientDrawable.OVAL
      setColor(Color.parseColor(COLOR_BG))
      setStroke(strokePx ?: dpToPx(strokeDp), Color.parseColor(strokeHex))
    }
  }

  private fun makeDotDrawable(hex: String): GradientDrawable {
    return GradientDrawable().apply {
      shape = GradientDrawable.OVAL
      setColor(Color.parseColor(hex))
      setStroke(dpToPx(1), Color.parseColor(COLOR_BG))
    }
  }

  private fun makeCircleCloseDrawable(highlighted: Boolean): GradientDrawable {
    return GradientDrawable().apply {
      shape = GradientDrawable.OVAL
      setColor(Color.parseColor(if (highlighted) "#451A1A" else COLOR_SURFACE_2))
      setStroke(dpToPx(2), Color.parseColor(COLOR_ERROR))
    }
  }

  private fun spaceView(widthPx: Int): View =
      View(this).apply { layoutParams = LinearLayout.LayoutParams(widthPx, 1) }

  private fun removeBubbleOnly() {
    val wm = windowManager ?: return
    glowAnimator?.cancel()
    glowAnimator = null
    bubbleView?.let { runCatching { wm.removeView(it) } }
    bubbleView = null
    bubbleCoreView = null
    bubbleDotView = null
  }

  private fun removeMiniBarOnly() {
    val wm = windowManager ?: return
    miniBarView?.let { runCatching { wm.removeView(it) } }
    miniBarView = null
    miniStatusTv = null
  }

  private fun removePanelOnly() {
    val wm = windowManager ?: return
    panelView?.let { runCatching { wm.removeView(it) } }
    panelView = null
    panelSubTv = null
    panelStepListContainer = null
  }

  private fun detachAllViews() {
    removeBubbleOnly()
    removeMiniBarOnly()
    removePanelOnly()
    hideCloseTarget()
  }

  private fun overlayWindowType(): Int =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
      } else {
        @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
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
        .setContentTitle("KALDA AI ${BuildConfig.VERSION_NAME}")
        .setContentText("Tap bubble to open assistant or drag to X to close.")
        .setOngoing(true)
        .setContentIntent(openIntent)
        .addAction(0, "Stop", stopIntent)
        .build()
  }
}
