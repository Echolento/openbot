package run.openbot.mobile.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val OVERLAY_CHANNEL_ID = "openbot.cutout-overlay"
private const val OVERLAY_NOTIFICATION_ID = 7_110
private const val EVENT_HOLD_MS = 2_400L
private const val WAIT_HOLD_MS = 4_500L
private const val DONE_COLLAPSE_MS = 2_800L
private const val DONE_HIDE_MS = 5_600L

class CutoutOverlayService : Service() {
  private val handler = Handler(Looper.getMainLooper())
  private lateinit var windowManager: WindowManager
  private var view: CutoutOverlayView? = null
  private var expanded = false
  private var pinned: String? = null
  private var done = false
  private var activeProps: JSONObject? = null
  private var doneProps: JSONObject? = null
  private var lastFingerprint: String? = null
  private var avatarName: String? = null
  private var avatar: Bitmap? = null
  private var strings = CutoutOverlayStrings()
  private var autoCollapseRunnable: Runnable? = null
  private var hideRunnable: Runnable? = null

  override fun onCreate() {
    super.onCreate()
    windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    strings = CutoutOverlayStrings.from(LiveUpdates.cutoutOverlayStrings(this))
    ensureChannel()
    val notification = buildNotification()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      startForeground(OVERLAY_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    } else {
      startForeground(OVERLAY_NOTIFICATION_ID, notification)
    }
    LiveUpdates.overlayListener = {
      handler.post { applyLiveState() }
    }
    handler.post { applyLiveState() }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (!LiveUpdates.cutoutOverlayEnabled(this) || !Settings.canDrawOverlays(this)) {
      stopSelf()
      return START_NOT_STICKY
    }
    strings = CutoutOverlayStrings.from(LiveUpdates.cutoutOverlayStrings(this))
    ensureChannel()
    applyLiveState()
    return START_STICKY
  }

  override fun onConfigurationChanged(newConfig: Configuration) {
    super.onConfigurationChanged(newConfig)
    handler.post { showOrUpdate() }
  }

  override fun onDestroy() {
    LiveUpdates.overlayListener = null
    cancelAutoCollapse()
    cancelHide()
    hideOverlay()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun applyLiveState() {
    if (!Settings.canDrawOverlays(this)) {
      hideOverlay()
      return
    }
    strings = CutoutOverlayStrings.from(LiveUpdates.cutoutOverlayStrings(this))
    val liveProps = LiveUpdates.currentAgentProps(this)
    val restore =
      liveProps == null &&
        !done &&
        !LiveUpdates.stateEndedByHost(this) &&
        !LiveUpdates.isAppForeground(this)
    val props = liveProps ?: if (restore) LiveUpdates.cutoutOverlayLastProps(this) else null
    if (props == null) {
      if (activeProps != null && !done) {
        showDone()
      } else if (LiveUpdates.isAppForeground(this) || LiveUpdates.stateEndedByHost(this)) {
        LiveUpdates.clearCutoutOverlayLastProps(this)
      }
      return
    }
    if (liveProps != null) LiveUpdates.saveCutoutOverlayLastProps(this, liveProps.toString())
    cancelHide()
    val fingerprint = fingerprint(props)
    val hadActive = activeProps != null && !done
    if (!hadActive || done) {
      done = false
      pinned = null
      doneProps = null
      activeProps = props
      lastFingerprint = fingerprint
      expanded = isWaiting(props.optString("mode"))
      cancelAutoCollapse()
      if (expanded) scheduleAutoCollapse(WAIT_HOLD_MS)
      loadAvatar(props)
      showOrUpdate()
      return
    }
    if (fingerprint != lastFingerprint) {
      activeProps = props
      lastFingerprint = fingerprint
      loadAvatar(props)
      val waiting = isWaiting(props.optString("mode"))
      when (pinned) {
        "expanded" -> expanded = true
        "collapsed" -> expanded = false
        else -> {
          expanded = true
          scheduleAutoCollapse(if (waiting) WAIT_HOLD_MS else EVENT_HOLD_MS)
        }
      }
      showOrUpdate()
    } else if (avatar == null) {
      loadAvatar(props)
      showOrUpdate()
    }
  }

  private fun showDone() {
    val previous = activeProps ?: return
    LiveUpdates.clearCutoutOverlayLastProps(this)
    doneProps = previous
    activeProps = null
    done = true
    pinned = null
    expanded = true
    lastFingerprint = null
    cancelAutoCollapse()
    cancelHide()
    scheduleAutoCollapse(DONE_COLLAPSE_MS)
    val hide = Runnable {
      hideRunnable = null
      hideOverlay()
    }
    hideRunnable = hide
    handler.postDelayed(hide, DONE_HIDE_MS)
    showOrUpdate()
  }

  private fun onToggle() {
    if (done) {
      hideOverlay()
      return
    }
    if (expanded) {
      expanded = false
      pinned = "collapsed"
    } else {
      expanded = true
      pinned = "expanded"
    }
    cancelAutoCollapse()
    showOrUpdate()
  }

  private fun onOutside() {
    if (done) {
      hideOverlay()
      return
    }
    if (expanded) {
      expanded = false
      pinned = "collapsed"
      cancelAutoCollapse()
      showOrUpdate()
    }
  }

  private fun scheduleAutoCollapse(delayMs: Long) {
    cancelAutoCollapse()
    val runnable = Runnable {
      autoCollapseRunnable = null
      expanded = false
      showOrUpdate()
    }
    autoCollapseRunnable = runnable
    handler.postDelayed(runnable, delayMs)
  }

  private fun cancelAutoCollapse() {
    autoCollapseRunnable?.let { handler.removeCallbacks(it) }
    autoCollapseRunnable = null
  }

  private fun cancelHide() {
    hideRunnable?.let { handler.removeCallbacks(it) }
    hideRunnable = null
  }

  private fun hideOverlay() {
    cancelAutoCollapse()
    cancelHide()
    view?.let { overlay ->
      try {
        windowManager.removeView(overlay)
      } catch (_: Exception) {
        // The window may already have been removed by the system.
      }
    }
    view = null
    done = false
    doneProps = null
    activeProps = null
    lastFingerprint = null
    pinned = null
    expanded = false
    avatarName = null
    avatar = null
  }

  private fun showOrUpdate() {
    val props = (if (done) doneProps else activeProps) ?: return
    if (!Settings.canDrawOverlays(this)) {
      hideOverlay()
      return
    }
    val rowCount = if (done) 1 else rowCount(props)
    val multi = rowCount > 1
    val rows = props.optJSONArray("rows")
    val stacked = !done && props.optString("mode") == "working" && rows != null && rows.length() > 1
    val geometry = overlayGeometry(this, windowManager, stacked)
    val expandedHeight =
      if (multi) {
        max(dp(104f), geometry.expandedContentTop + dp(24f + 22f * min(rowCount, 3) + 12f))
      } else {
        max(dp(104f), geometry.expandedContentTop + dp(66f))
      }
    val width = if (expanded) geometry.expandedWidth else geometry.compactWidth
    val height = if (expanded) expandedHeight else geometry.compactTouchHeight
    val left = if (expanded) geometry.expandedLeft else geometry.compactLeft
    val top = geometry.pillTop
    val params =
      WindowManager.LayoutParams().apply {
        type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        format = PixelFormat.TRANSLUCENT
        gravity = Gravity.TOP or Gravity.START
        x = left
        y = top
        this.width = width
        this.height = height
        flags =
          if (expanded) {
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
              WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
              WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
              WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
          } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
              WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
              WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
          }
        title = "OpenBot cutout island"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
          layoutInDisplayCutoutMode =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
              WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
              WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
      }
    var overlay = view
    if (overlay == null) {
      overlay =
        CutoutOverlayView(
          context = this,
          onToggle = { onToggle() },
          onOutside = { onOutside() },
        )
      view = overlay
      try {
        windowManager.addView(overlay, params)
      } catch (_: Exception) {
        view = null
        return
      }
    } else {
      try {
        windowManager.updateViewLayout(overlay, params)
      } catch (_: Exception) {
        hideOverlay()
        return
      }
    }
    overlay.render(geometry, expanded, done, props, avatar, strings)
    if (expanded) overlay.requestFocus()
  }

  private fun rowCount(props: JSONObject): Int {
    val mode = props.optString("mode")
    val rows = props.optJSONArray("rows") ?: JSONArray()
    val agents = props.optJSONArray("agents") ?: JSONArray()
    return when {
      mode == "working" && rows.length() > 1 -> rows.length()
      mode == "message" && agents.length() > 1 -> agents.length()
      else -> 1
    }
  }

  private fun loadAvatar(props: JSONObject) {
    val name = props.optString("avatar")
    if (name == avatarName && avatar != null) return
    avatarName = name
    avatar = readAvatar(this, name)
  }

  private fun fingerprint(props: JSONObject): String =
    listOf("mode", "label", "title", "detail", "compact", "footer", "avatar", "agentCount", "rows", "agents", "moreLabel")
      .joinToString("\u0001") { props.opt(it)?.toString().orEmpty() }

  private fun isWaiting(mode: String): Boolean = mode == "question" || mode == "approval" || mode == "takeover"

  private fun dp(value: Float): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

  private fun ensureChannel() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val manager = getSystemService(NotificationManager::class.java) ?: return
    if (manager.getNotificationChannel(OVERLAY_CHANNEL_ID) != null) return
    val channel = NotificationChannel(OVERLAY_CHANNEL_ID, strings.channel, NotificationManager.IMPORTANCE_LOW).apply {
      description = strings.hint
      setSound(null, null)
      enableVibration(false)
      setShowBadge(false)
    }
    manager.createNotificationChannel(channel)
  }

  private fun buildNotification(): Notification {
    val launch =
      Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .setPackage(packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    val pending =
      PendingIntent.getActivity(
        this,
        7_110,
        launch,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    return NotificationCompat.Builder(this, OVERLAY_CHANNEL_ID)
      .setSmallIcon(smallIcon())
      .setContentTitle(strings.channel)
      .setContentText(strings.hint)
      .setContentIntent(pending)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setSilent(true)
      .setShowWhen(false)
      .setCategory(NotificationCompat.CATEGORY_SERVICE)
      .setPriority(NotificationCompat.PRIORITY_LOW)
      .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
      .build()
  }

  private fun smallIcon(): Int {
    val icon = resources.getIdentifier("notification_icon", "drawable", packageName)
    return if (icon != 0) icon else applicationInfo.icon
  }
}

private fun overlayGeometry(context: Context, windowManager: WindowManager, stacked: Boolean): CutoutOverlayGeometry {
  val density = context.resources.displayMetrics.density
  fun dp(value: Float): Int = (value * density + 0.5f).toInt()
  var screenWidth = context.resources.displayMetrics.widthPixels
  var screenHeight = context.resources.displayMetrics.heightPixels
  var cutout: Rect? = null
  var statusInset = 0
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
    val metrics = windowManager.currentWindowMetrics
    screenWidth = metrics.bounds.width()
    screenHeight = metrics.bounds.height()
    val insets = metrics.windowInsets
    statusInset = insets.getInsets(WindowInsets.Type.statusBars()).top
    val fromCurrent = insets.displayCutout?.boundingRects?.maxByOrNull { it.width().toLong() * it.height().toLong() }
    cutout = fromCurrent ?: run {
      val maximum = windowManager.maximumWindowMetrics
      maximum.windowInsets.displayCutout?.boundingRects?.maxByOrNull { it.width().toLong() * it.height().toLong() }
    }
  }
  val fallbackSize = dp(24f)
  val statusId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
  val statusHeight =
    if (statusId > 0) context.resources.getDimensionPixelSize(statusId) else dp(24f)
  val rect =
    cutout?.takeIf { !it.isEmpty } ?: run {
      val centerY = max(dp(14f), statusHeight / 2f.roundToInt())
      val left = (screenWidth - fallbackSize) / 2
      Rect(left, max(0, centerY - fallbackSize / 2), left + fallbackSize, max(fallbackSize, centerY + fallbackSize / 2))
    }
  val cutoutCenterX = rect.left + rect.width() / 2f
  val cutoutCenterY = rect.top + rect.height() / 2f
  val stackSize = dp(18f)
  val stackStep = dp(13f)
  val stackWidth = stackSize + 2 * stackStep
  val stackEdge = dp(5f)
  val stackGap = dp(5f)
  val earWidthNeeded = if (stacked) max(dp(42f), max(stackEdge + stackWidth + stackGap, dp(40f))) else dp(42f)
  val compactWidth = max(dp(108f), rect.width() + 2 * earWidthNeeded)
  val compactHeight = max(dp(40f), rect.height() + dp(20f))
  val statusBottom = max(statusHeight, statusInset)
  // Center the pill on the camera cutout. The compact window extends an invisible touch area below
  // the status bar, where touches are not taken by the status bar window.
  val pillTop = max(0, (cutoutCenterY - compactHeight / 2f).roundToInt())
  val compactEdge = dp(4f)
  val compactLeft =
    (cutoutCenterX - compactWidth / 2f)
      .roundToInt()
      .coerceIn(compactEdge, max(compactEdge, screenWidth - compactWidth - compactEdge))
  val cutoutCenterInCompact = cutoutCenterX - compactLeft
  val slot = dp(24f)
  val slotInset = dp(8f)
  val slotMaximum = compactWidth - slotInset - slot
  val compactAvatarLeft =
    (cutoutCenterInCompact - rect.width() / 2f - dp(6f) - slot)
      .roundToInt()
      .coerceIn(slotInset, max(slotInset, slotMaximum))
  val compactGlyphLeft =
    (cutoutCenterInCompact + rect.width() / 2f + dp(6f))
      .roundToInt()
      .coerceIn(slotInset, max(slotInset, slotMaximum))
  val earWidth = (compactWidth - rect.width()) / 2f
  val stackLeft = max(dp(4f), ((earWidth - stackWidth) / 2f).roundToInt())
  val compactTouchHeight = max(compactHeight, statusBottom - pillTop + dp(32f))
  val expandedWidth = max(compactWidth, min(dp(372f), max(0, screenWidth - dp(24f))))
  val expandedEdge = max(0, min(dp(12f), (screenWidth - expandedWidth) / 2))
  val expandedLeft =
    (cutoutCenterX - expandedWidth / 2f)
      .roundToInt()
      .coerceIn(expandedEdge, max(expandedEdge, screenWidth - expandedWidth - expandedEdge))
  val expandedContentTop = max(dp(18f), rect.bottom - pillTop + dp(8f))
  return CutoutOverlayGeometry(
    compactLeft = compactLeft,
    pillTop = pillTop,
    compactWidth = compactWidth,
    compactHeight = compactHeight,
    expandedLeft = expandedLeft,
    expandedWidth = expandedWidth,
    compactAvatarLeft = compactAvatarLeft,
    stackLeft = stackLeft,
    compactGlyphLeft = compactGlyphLeft,
    compactTouchHeight = compactTouchHeight,
    expandedContentTop = expandedContentTop,
  )
}

private fun readAvatar(context: Context, name: String): Bitmap? {
  if (name.isEmpty() || name.contains('/') || name == "..") return null
  val file = File(File(context.filesDir, LiveUpdates.AVATAR_FOLDER), name)
  if (!file.isFile) return null
  return NotificationAvatars.decode(file.path)
}
