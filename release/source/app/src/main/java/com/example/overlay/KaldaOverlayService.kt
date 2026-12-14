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
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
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
    private const val CHANNEL_ID = "kalda_overlay_channel"
    private const val NOTIFICATION_ID = 4201

    fun start(context: Context) {
      val intent = Intent(context, KaldaOverlayService::class.java).setAction(ACTION_START)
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
  private var snapToEdge = true
  private var bubbleSizePx = 140
  private var statusLabel: TextView? = null
  private var taskEngine: AutonomousTaskEngine? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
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
    taskEngine = AutonomousTaskEngine(this, repo)

    windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    serviceScope.launch {
      val prefs = UserPreferencesRepository(this@KaldaOverlayService).preferences.first()
      snapToEdge = prefs.overlaySnapToEdge
      bubbleSizePx = dpToPx(prefs.overlayBubbleSizeDp)
      attachOverlayBubble(prefs.overlayOpacity)
      OverlayRuntimeState.setRunning(true, "Floating assistant active")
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
          setTextColor(Color.WHITE)
          gravity = Gravity.CENTER
          alpha = alphaValue
          contentDescription = getString(R.string.overlay_bubble_cd)
          background =
              GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#0F172A"))
                setStroke(dpToPx(2), Color.parseColor("#38BDF8"))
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
              y = (sh * 0.14f).toInt().coerceAtLeast(dpToPx(48))
            }

    val container =
        LinearLayout(this).apply {
          orientation = LinearLayout.VERTICAL
          setPadding(dpToPx(16), dpToPx(14), dpToPx(16), dpToPx(14))
          background =
              GradientDrawable().apply {
                cornerRadius = dpToPx(16).toFloat()
                setColor(Color.parseColor("#11161F"))
                setStroke(dpToPx(1), Color.parseColor("#2A3444"))
              }
        }

    val headerRow =
        LinearLayout(this).apply {
          orientation = LinearLayout.HORIZONTAL
          gravity = Gravity.CENTER_VERTICAL
        }
    val title =
        TextView(this).apply {
          text = "KALDA Quick Assistant"
          setTextColor(Color.parseColor("#F1F5F9"))
          textSize = 16f
          layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
    val closeBtn =
        Button(this).apply {
          text = "Close"
          setOnClickListener { toggleExpandedPanel() }
        }
    headerRow.addView(title)
    headerRow.addView(closeBtn)

    val snapshot = AccessibilityBridge.snapshot.value
    val statusTv =
        TextView(this).apply {
          text =
              if (snapshot.isServiceConnected) {
                "Active window: ${snapshot.activePackage.ifBlank { "System" }}"
              } else {
                "Accessibility service inactive (UI observation limited)"
              }
          setTextColor(Color.parseColor("#94A3B8"))
          textSize = 13f
          setPadding(0, dpToPx(6), 0, dpToPx(10))
        }
    statusLabel = statusTv

    val input =
        EditText(this).apply {
          hint = "Command (e.g., Open Chrome, Scroll down)"
          setTextColor(Color.WHITE)
          setHintTextColor(Color.parseColor("#64748B"))
          setPadding(dpToPx(12), dpToPx(10), dpToPx(12), dpToPx(10))
          background =
              GradientDrawable().apply {
                cornerRadius = dpToPx(10).toFloat()
                setColor(Color.parseColor("#1B2230"))
                setStroke(dpToPx(1), Color.parseColor("#334155"))
              }
        }

    val actionsRow =
        LinearLayout(this).apply {
          orientation = LinearLayout.HORIZONTAL
          setPadding(0, dpToPx(10), 0, 0)
        }

    val runBtn =
        Button(this).apply {
          text = "Run"
          layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
          setOnClickListener {
            val cmd = input.text?.toString()?.trim().orEmpty()
            if (cmd.isNotEmpty()) {
              input.setText("")
              statusTv.text = "Running: $cmd"
              serviceScope.launch {
                val prefs = UserPreferencesRepository(this@KaldaOverlayService).preferences.first()
                val outcome =
                    taskEngine?.executeUserCommand(
                        command = cmd,
                        conversationId = prefs.activeConversationId,
                        allowFallback = prefs.autoFallbackEnabled,
                    )
                statusTv.text = outcome?.summary ?: "Completed"
              }
            }
          }
        }

    val stopBtn =
        Button(this).apply {
          text = "Stop Task"
          setOnClickListener {
            taskEngine?.cancelCurrentTask()
            statusTv.text = "Task cancelled."
          }
        }

    actionsRow.addView(runBtn)
    actionsRow.addView(stopBtn)

    container.addView(headerRow)
    container.addView(statusTv)
    container.addView(input)
    container.addView(actionsRow)

    panelParams = params
    panelView = container
    isPanelExpanded = true
    runCatching { wm.addView(container, params) }
  }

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
        .setContentText("Tap to open KALDA or stop floating assistant.")
        .setOngoing(true)
        .setContentIntent(openIntent)
        .addAction(0, "Stop Overlay", stopIntent)
        .build()
  }
}
