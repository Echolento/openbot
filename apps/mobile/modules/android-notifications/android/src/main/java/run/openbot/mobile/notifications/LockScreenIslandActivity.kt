package run.openbot.mobile.notifications

import android.app.Activity
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import androidx.core.content.ContextCompat
import org.json.JSONObject

/**
 * Shows the island above the lock screen and briefly turns the display on when an agent update
 * arrives. Ordinary overlay windows are always hidden behind the keyguard, so this uses a
 * show-when-locked activity sized to the island instead.
 */
class LockScreenIslandActivity : Activity() {
  companion object {
    const val ACTION_SHOW = "run.openbot.mobile.notifications.LOCK_SCREEN_SHOW"
    const val ACTION_HIDE = "run.openbot.mobile.notifications.LOCK_SCREEN_HIDE"
    const val EXTRA_PROPS = "props"
    const val EXTRA_DONE = "done"
    const val EXTRA_STRINGS = "strings"
  }

  private val handler = Handler(Looper.getMainLooper())
  private var view: LockScreenCardView? = null
  private var expanded = false
  private var done = false
  private var props: JSONObject? = null
  private var strings = CutoutOverlayStrings()
  private var avatarName: String? = null
  private var avatar: Bitmap? = null
  private var fingerprint: String? = null
  private var collapseRunnable: Runnable? = null
  private var finishRunnable: Runnable? = null
  private var hideReceiver: BroadcastReceiver? = null

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
      setShowWhenLocked(true)
      setTurnScreenOn(true)
    } else {
      @Suppress("DEPRECATION")
      window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
    }
    window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    window.setFormat(PixelFormat.TRANSLUCENT)
    val overlay =
      LockScreenCardView(
        context = this,
        onToggle = { toggle() },
        onOutside = { collapse() },
        onMorph = { left, top, width, height -> updateMorphFrame(left, top, width, height) },
      )
    view = overlay
    setContentView(overlay)
    registerHideReceiver()
    if (!handleIntent(intent)) finish()
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    if (!handleIntent(intent)) finish()
  }

  override fun onResume() {
    super.onResume()
    val keyguard = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
    if (keyguard == null || !keyguard.isKeyguardLocked) finish()
  }

  override fun onStop() {
    super.onStop()
    // Finish when the lock screen goes away or the display turns off, so the next update creates
    // a fresh window that can turn the screen on again.
    if (!isFinishing) finish()
  }

  override fun onDestroy() {
    cancelTimers()
    unregisterHideReceiver()
    view = null
    super.onDestroy()
    // Put the ordinary notification back once the lock screen is gone.
    LiveUpdates.restoreAgentNotification(applicationContext)
  }

  @Deprecated("Deprecated in Java")
  override fun onBackPressed() {
    if (expanded && !done) collapse() else finish()
  }

  private fun registerHideReceiver() {
    val receiver =
      object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
          if (intent?.action == ACTION_HIDE) finish()
        }
      }
    hideReceiver = receiver
    ContextCompat.registerReceiver(this, receiver, IntentFilter(ACTION_HIDE), ContextCompat.RECEIVER_NOT_EXPORTED)
  }

  private fun unregisterHideReceiver() {
    hideReceiver?.let {
      try {
        unregisterReceiver(it)
      } catch (_: Exception) {
        // Already unregistered.
      }
    }
    hideReceiver = null
  }

  private fun handleIntent(intent: Intent?): Boolean {
    if (intent?.action != ACTION_SHOW) return false
    val keyguard = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
    if (keyguard == null || !keyguard.isKeyguardLocked) return false
    if (LiveUpdates.cutoutOverlayLockScreen(this) != LiveUpdates.LOCK_SCREEN_ISLAND) return false
    val raw = intent.getStringExtra(EXTRA_PROPS) ?: return false
    val parsed =
      try {
        JSONObject(raw)
      } catch (_: Exception) {
        return false
      }
    val nextDone = intent.getBooleanExtra(EXTRA_DONE, false)
    val nextStrings =
      intent.getStringExtra(EXTRA_STRINGS)?.let {
        try {
          JSONObject(it)
        } catch (_: Exception) {
          null
        }
      }
    strings = CutoutOverlayStrings.from(nextStrings)
    val nextFingerprint = fingerprint(parsed, nextDone)
    val changed = nextFingerprint != fingerprint
    props = parsed
    done = nextDone
    fingerprint = nextFingerprint
    val nextAvatar = parsed.optString("avatar")
    if (avatar == null || avatarName != nextAvatar) {
      avatarName = nextAvatar
      avatar = readAvatar(this, nextAvatar)
    }
    if (changed || view == null) {
      cancelCollapse()
      // Live updates stay in the compact pill. Only the finished state expands on its own.
      expanded = nextDone
      if (nextDone) {
        scheduleFinish(DONE_HIDE_MS)
        scheduleCollapse(DONE_COLLAPSE_MS)
      } else {
        cancelFinish()
        cancelCollapse()
      }
    }
    render()
    return true
  }

  private fun render() {
    val current = props ?: return
    val overlay = view ?: return
    val wm = getSystemService(WINDOW_SERVICE) as WindowManager
    val geometry = lockScreenGeometry(this, wm, current, strings, done)
    val state = if (expanded) LOCK_STATE_CARD else LOCK_STATE_SUMMARY
    val bounds = geometry.stateBounds(state)
    val width = bounds.width
    val height = bounds.height
    val params = window.attributes
    params.width = width
    params.height = height
    params.gravity = Gravity.TOP or Gravity.START
    params.x = bounds.left
    params.y = bounds.top
    params.format = PixelFormat.TRANSLUCENT
    // Never take touches or focus away from the lock screen, so swiping and fingerprint
    // unlock keep working while the card is visible.
    params.flags =
      (params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL.inv()) or
      WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
      WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
      WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      params.layoutInDisplayCutoutMode =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else {
          WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }
    window.attributes = params
    window.setLayout(width, height)
    overlay.render(geometry, state, done, current, avatar, strings)
  }

  private fun updateMorphFrame(left: Int, top: Int, width: Int, height: Int) {
    val params = window.attributes
    params.x = left
    params.y = top
    params.width = width
    params.height = height
    window.attributes = params
    window.setLayout(width, height)
  }

  private fun toggle() {
    if (done) {
      finish()
      return
    }
    expanded = !expanded
    cancelCollapse()
    render()
  }

  private fun collapse() {
    if (done) {
      finish()
      return
    }
    if (!expanded) return
    expanded = false
    cancelCollapse()
    render()
  }

  private fun scheduleCollapse(delayMs: Long) {
    cancelCollapse()
    val runnable =
      Runnable {
        collapseRunnable = null
        expanded = false
        render()
      }
    collapseRunnable = runnable
    handler.postDelayed(runnable, delayMs)
  }

  private fun cancelCollapse() {
    collapseRunnable?.let { handler.removeCallbacks(it) }
    collapseRunnable = null
  }

  private fun scheduleFinish(delayMs: Long) {
    cancelFinish()
    val runnable =
      Runnable {
        finishRunnable = null
        finish()
      }
    finishRunnable = runnable
    handler.postDelayed(runnable, delayMs)
  }

  private fun cancelFinish() {
    finishRunnable?.let { handler.removeCallbacks(it) }
    finishRunnable = null
  }

  private fun cancelTimers() {
    cancelCollapse()
    cancelFinish()
  }

  private fun fingerprint(props: JSONObject, done: Boolean): String =
    (if (done) "done" else "live") +
      "\u0001" +
      listOf("mode", "label", "title", "agentName", "detail", "compact", "footer", "avatar", "agentCount", "rows", "agents", "moreLabel")
        .joinToString("\u0001") { props.opt(it)?.toString().orEmpty() }

  private fun isWaiting(mode: String): Boolean = mode == "question" || mode == "approval" || mode == "takeover"
}
