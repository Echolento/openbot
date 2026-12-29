package run.openbot.mobile.notifications

import android.app.KeyguardManager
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
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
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
internal const val EVENT_HOLD_MS = 2_400L
internal const val WAIT_HOLD_MS = 4_500L
internal const val DONE_COLLAPSE_MS = 2_800L
internal const val DONE_HIDE_MS = 5_600L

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
  private var doneRingtone: Ringtone? = null
  private var appearance = OverlayAppearance()

  override fun onCreate() {
    super.onCreate()
    windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    strings = CutoutOverlayStrings.from(LiveUpdates.cutoutOverlayStrings(this))
    appearance = LiveUpdates.cutoutOverlayAppearance(this)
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
    appearance = LiveUpdates.cutoutOverlayAppearance(this)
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
    doneRingtone?.stop()
    doneRingtone = null
    hideOverlay()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun applyLiveState() {
    if (!Settings.canDrawOverlays(this)) {
      hideOverlay()
      return
    }
    if (LiveUpdates.isAppForeground(this)) hideOverlayWindow()
    strings = CutoutOverlayStrings.from(LiveUpdates.cutoutOverlayStrings(this))
    val nextAppearance = LiveUpdates.cutoutOverlayAppearance(this)
    val appearanceChanged = nextAppearance != appearance
    appearance = nextAppearance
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
      expanded = false
      cancelAutoCollapse()
      loadAvatar(props)
      showOrUpdate()
      return
    }
    if (fingerprint != lastFingerprint) {
      activeProps = props
      lastFingerprint = fingerprint
      loadAvatar(props)
      // Live updates stay in the compact pill. Only the finished state expands on its own.
      when (pinned) {
        "expanded" -> expanded = true
        else -> {
          expanded = false
          cancelAutoCollapse()
        }
      }
      showOrUpdate()
    } else if (avatar == null || view == null) {
      if (avatar == null) loadAvatar(props)
      if (view == null) {
        expanded = false
        pinned = null
        cancelAutoCollapse()
      }
      showOrUpdate()
    } else if (appearanceChanged) {
      showOrUpdate()
    }
  }

  private fun showDone() {
    val previous = activeProps ?: return
    LiveUpdates.clearCutoutOverlayLastProps(this)
    playDoneSound()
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

  private fun playDoneSound() {
    try {
      doneRingtone?.stop()
      doneRingtone = null
      val uri =
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
          ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
          ?: return
      val ringtone = RingtoneManager.getRingtone(applicationContext, uri) ?: return
      ringtone.audioAttributes =
        AudioAttributes.Builder()
          .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
          .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
          .build()
      doneRingtone = ringtone
      ringtone.play()
    } catch (_: Exception) {
      // The device may have no notification sound or may block playback.
    }
  }

  private fun updateMorphFrame(left: Int, width: Int, height: Int) {
    val overlay = view ?: return
    val params = overlay.layoutParams as? WindowManager.LayoutParams ?: return
    params.x = left
    params.width = width
    params.height = height
    try {
      windowManager.updateViewLayout(overlay, params)
    } catch (_: Exception) {
      // The overlay was removed while animating.
    }
  }

  private fun updateLockScreen(props: JSONObject, done: Boolean) {
    val keyguard = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager ?: return
    if (!keyguard.isKeyguardLocked) return
    if (!LiveUpdates.cutoutOverlayEnabled(this) || !Settings.canDrawOverlays(this)) return
    // Samsung Now Bar style relies on the promoted notification instead of an activity.
    if (LiveUpdates.cutoutOverlayLockScreen(this) != LiveUpdates.LOCK_SCREEN_ISLAND) {
      hideLockScreen()
      return
    }
    val intent =
      Intent(this, LockScreenIslandActivity::class.java).apply {
        action = LockScreenIslandActivity.ACTION_SHOW
        putExtra(LockScreenIslandActivity.EXTRA_PROPS, props.toString())
        putExtra(LockScreenIslandActivity.EXTRA_DONE, done)
        putExtra(
          LockScreenIslandActivity.EXTRA_STRINGS,
          LiveUpdates.cutoutOverlayStrings(this@CutoutOverlayService)?.toString().orEmpty(),
        )
        addFlags(
          Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_SINGLE_TOP or
            Intent.FLAG_ACTIVITY_NO_ANIMATION or
            Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS,
        )
      }
    try {
      startActivity(intent)
    } catch (_: Exception) {
      // The system may refuse to show an activity over the lock screen.
    }
  }

  private fun hideLockScreen() {
    try {
      sendBroadcast(Intent(LockScreenIslandActivity.ACTION_HIDE).setPackage(packageName))
    } catch (_: Exception) {
      // The lock screen island is not showing.
    }
  }

  /** Opens the app on the tapped agent or chat thread, then folds the island back down. */
  private fun openAgentLink(url: String) {
    if (url.isBlank()) return
    try {
      val intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
          setPackage(packageName)
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
      startActivity(intent)
    } catch (_: Exception) {
      // The link could not be handled; leave the island open.
      return
    }
    expanded = false
    pinned = null
    showOrUpdate()
  }

  private fun hideOverlayWindow() {
    cancelAutoCollapse()
    view?.let { overlay ->
      try {
        windowManager.removeView(overlay)
      } catch (_: Exception) {
        // The window may already have been removed by the system.
      }
    }
    view = null
    expanded = false
    pinned = null
  }

  private fun hideOverlay() {
    cancelAutoCollapse()
    cancelHide()
    hideLockScreen()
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
    if (LiveUpdates.isAppForeground(this)) {
      hideOverlayWindow()
      return
    }
    val geometry = overlayGeometry(this, windowManager, props, strings, done, appearance)
    val expandedHeight = overlayExpandedHeight(this, geometry, props, done)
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
          onAgentTap = { url -> openAgentLink(url) },
          onMorph = { left, width, height -> updateMorphFrame(left, width, height) },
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
    updateLockScreen(props, done)
  }

  private fun loadAvatar(props: JSONObject) {
    val name = props.optString("avatar")
    if (name == avatarName && avatar != null) return
    avatarName = name
    avatar = readAvatar(this, name)
  }

  private fun fingerprint(props: JSONObject): String =
    listOf("mode", "label", "title", "agentName", "detail", "compact", "footer", "avatar", "agentCount", "rows", "agents", "moreLabel")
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

internal fun overlayGeometry(
  context: Context,
  windowManager: WindowManager,
  props: JSONObject,
  strings: CutoutOverlayStrings,
  done: Boolean,
  appearance: OverlayAppearance = OverlayAppearance(),
): CutoutOverlayGeometry {
  val density = context.resources.displayMetrics.density
  fun dp(value: Float): Int = (value * density + 0.5f).toInt()
  var screenWidth = context.resources.displayMetrics.widthPixels
  var screenHeight = context.resources.displayMetrics.heightPixels
  var cutout: Rect? = null
  var statusInset = 0
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
    // Use the maximum window metrics so a small lock screen activity measures the same display
    // bounds, status bar and cutout as the overlay service.
    val metrics = windowManager.maximumWindowMetrics
    screenWidth = metrics.bounds.width()
    screenHeight = metrics.bounds.height()
    val insets = metrics.windowInsets
    statusInset = insets.getInsets(WindowInsets.Type.statusBars()).top
    cutout = insets.displayCutout?.boundingRects?.maxByOrNull { it.width().toLong() * it.height().toLong() }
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
  val widthScale = appearance.widthScale
  val heightScale = appearance.heightScale
  val compactScale = min(widthScale, heightScale)
  val basePillHeight = CompactIsland.pillHeight(context, rect.height().toFloat())
  val basePillWidth = CompactIsland.pillWidth(context, props, strings, done)
  val compactHeight = max(dp(20f), (basePillHeight.toFloat() * heightScale).roundToInt())
  val compactWidth = max(dp(64f), (basePillWidth.toFloat() * widthScale).roundToInt())
  val statusBottom = max(statusHeight, statusInset)
  // Sit the pill half over the camera hole: its top half intersects the lower part of the cutout
  // and its bottom half extends below the status bar line, keeping the pill dimensions unchanged.
  // The compact window extends an invisible touch area below the pill so touches still reach it.
  val pillTop = max(0, rect.bottom - compactHeight / 2)
  val compactEdge = dp(4f)
  val compactLeft =
    (cutoutCenterX - compactWidth / 2f)
      .roundToInt()
      .coerceIn(compactEdge, max(compactEdge, screenWidth - compactWidth - compactEdge))
  val compactTouchHeight = max(compactHeight, statusBottom - pillTop + dp(32f))
  val expandedWidth = max(compactWidth, min(dp(372f), max(0, screenWidth - dp(24f))))
  val expandedEdge = max(0, min(dp(12f), (screenWidth - expandedWidth) / 2))
  val expandedLeft =
    (cutoutCenterX - expandedWidth / 2f)
      .roundToInt()
      .coerceIn(expandedEdge, max(expandedEdge, screenWidth - expandedWidth - expandedEdge))
  val expandedContentTop = max(dp(18f), compactHeight + dp(8f))
  return CutoutOverlayGeometry(
    compactLeft = compactLeft,
    pillTop = pillTop,
    compactWidth = compactWidth,
    compactHeight = compactHeight,
    expandedLeft = expandedLeft,
    expandedWidth = expandedWidth,
    compactAvatarLeft = 0,
    stackLeft = 0,
    compactGlyphLeft = 0,
    compactTouchHeight = compactTouchHeight,
    expandedContentTop = expandedContentTop,
    compactScale = compactScale,
  )
}

internal fun readAvatar(context: Context, name: String): Bitmap? {
  if (name.isEmpty() || name.contains('/') || name == "..") return null
  val file = File(File(context.filesDir, LiveUpdates.AVATAR_FOLDER), name)
  if (!file.isFile) return null
  return trimAvatarToSquare(NotificationAvatars.decode(file.path))
}

internal fun overlayRowCount(props: JSONObject): Int {
  val mode = props.optString("mode")
  val rows = props.optJSONArray("rows") ?: JSONArray()
  val agents = props.optJSONArray("agents") ?: JSONArray()
  return when {
    mode == "working" && rows.length() > 1 -> rows.length()
    mode == "message" && agents.length() > 1 -> agents.length()
    else -> 1
  }
}

internal fun overlayExpandedHeight(
  context: Context,
  geometry: CutoutOverlayGeometry,
  props: JSONObject,
  done: Boolean,
): Int {
  fun dp(value: Float): Int = (value * context.resources.displayMetrics.density + 0.5f).toInt()
  val mode = props.optString("mode")
  val rows = props.optJSONArray("rows") ?: JSONArray()
  val agents = props.optJSONArray("agents") ?: JSONArray()
  return when {
    !done && mode == "working" && rows.length() > 1 ->
      max(dp(104f), geometry.expandedContentTop + dp(4f + 32f * min(rows.length(), 3) + 8f))
    !done && mode == "message" && agents.length() > 1 ->
      max(dp(104f), geometry.expandedContentTop + dp(24f + 22f * min(agents.length(), 3) + 12f))
    else -> max(dp(104f), geometry.expandedContentTop + dp(66f))
  }
}
