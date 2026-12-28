package run.openbot.mobile.notifications

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal data class CutoutOverlayStrings(
  val done: String = "Finished",
  val doneDetail: String = "{name} finished.",
  val channel: String = "Cutout island",
  val hint: String = "Showing agent activity over other apps",
) {
  companion object {
    fun from(json: JSONObject?): CutoutOverlayStrings {
      if (json == null) return CutoutOverlayStrings()
      return CutoutOverlayStrings(
        done = json.optString("done").ifBlank { "Finished" },
        doneDetail = json.optString("doneDetail").ifBlank { "{name} finished." },
        channel = json.optString("channel").ifBlank { "Cutout island" },
        hint = json.optString("hint").ifBlank { "Showing agent activity over other apps" },
      )
    }
  }
}

internal const val STATE_TRAY = 0
internal const val STATE_PEEK = 1
internal const val STATE_CARD = 2

internal data class OverlayBounds(
  val left: Int,
  val top: Int,
  val width: Int,
  val height: Int,
)

internal fun lerpBounds(start: OverlayBounds, stop: OverlayBounds, fraction: Float): OverlayBounds {
  val t = fraction.coerceIn(0f, 1f)
  return OverlayBounds(
    left = lerpValue(start.left.toFloat(), stop.left.toFloat(), t).roundToInt(),
    top = lerpValue(start.top.toFloat(), stop.top.toFloat(), t).roundToInt(),
    width = lerpValue(start.width.toFloat(), stop.width.toFloat(), t).roundToInt(),
    height = lerpValue(start.height.toFloat(), stop.height.toFloat(), t).roundToInt(),
  )
}

private fun lerpValue(start: Float, stop: Float, fraction: Float): Float = start + (stop - start) * fraction

internal data class CutoutOverlayGeometry(
  val lockScreen: Boolean,
  val trayWidth: Int,
  val trayHeight: Int,
  val trayTop: Int,
  val peekWidth: Int,
  val peekHeight: Int,
  val peekTop: Int,
  val cardWidth: Int,
  val cardHeight: Int,
  val cardTop: Int,
  val contentTop: Int,
  val lockLeft: Int,
  val lockWidth: Int,
  val lockSummaryHeight: Int,
  val lockSummaryTop: Int,
  val lockCardHeight: Int,
  val lockCardTop: Int,
) {
  val trayBounds: OverlayBounds
    get() = OverlayBounds(0, trayTop, trayWidth, trayHeight)
  val peekBounds: OverlayBounds
    get() = OverlayBounds(0, peekTop, peekWidth, peekHeight)
  val cardBounds: OverlayBounds
    get() = OverlayBounds(0, cardTop, cardWidth, cardHeight)
  val lockSummaryBounds: OverlayBounds
    get() = OverlayBounds(lockLeft, lockSummaryTop, lockWidth, lockSummaryHeight)
  val lockCardBounds: OverlayBounds
    get() = OverlayBounds(lockLeft, lockCardTop, lockWidth, lockCardHeight)

  fun stateBounds(state: Int): OverlayBounds =
    if (lockScreen) {
      if (state >= STATE_CARD) lockCardBounds else lockSummaryBounds
    } else {
      when (state) {
        STATE_PEEK -> peekBounds
        STATE_CARD -> cardBounds
        else -> trayBounds
      }
    }

  fun boundsAt(morph: Float): OverlayBounds {
    if (lockScreen) {
      val t = (morph / 2f).coerceIn(0f, 2f)
      return lerpBounds(lockSummaryBounds, lockCardBounds, t / 2f)
    }
    return if (morph <= 1f) {
      lerpBounds(trayBounds, peekBounds, morph.coerceIn(0f, 1f))
    } else {
      lerpBounds(peekBounds, cardBounds, (morph - 1f).coerceIn(0f, 1f))
    }
  }
}

internal const val TEXT_WHITE = -0x1
internal const val TEXT_MUTED = -0x47000001
private const val WORKING_TEXT = -0xce308a
private const val WORKING_BG = 0x1F31CF76
private const val MESSAGE_TEXT = -0x6e3701
private const val MESSAGE_BG = 0x2974B9FF
private const val QUESTION_TEXT = -0x742118
private const val QUESTION_BG = 0x296BC7D9
private const val APPROVAL_TEXT = -0x6bee
private const val APPROVAL_BG = 0x2EFF9412
private const val TAKEOVER_TEXT = -0xbd5f01
private const val TAKEOVER_BG = 0x29007CF7
private const val DONE_TEXT = -0xce308a
private const val DONE_BG = 0x1F31CF76
private const val FAILED_TEXT = -0x2d0c5
private const val FAILED_BG = 0x29FD2F3B

internal data class OverlayColors(val text: Int, val bg: Int)

internal fun colorsFor(mode: String, done: Boolean): OverlayColors =
  when {
    done -> OverlayColors(DONE_TEXT, DONE_BG)
    mode == "message" -> OverlayColors(MESSAGE_TEXT, MESSAGE_BG)
    mode == "question" -> OverlayColors(QUESTION_TEXT, QUESTION_BG)
    mode == "approval" -> OverlayColors(APPROVAL_TEXT, APPROVAL_BG)
    mode == "takeover" -> OverlayColors(TAKEOVER_TEXT, TAKEOVER_BG)
    mode == "failed" -> OverlayColors(FAILED_TEXT, FAILED_BG)
    else -> OverlayColors(WORKING_TEXT, WORKING_BG)
  }

internal fun overlaySemibold(): Typeface =
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
    Typeface.create(Typeface.create("sans-serif", Typeface.NORMAL), 600, false)
  } else {
    Typeface.create("sans-serif-medium", Typeface.NORMAL)
  }

/** Measurements and strings shared by the compact peek, row headers, and status badges. */
internal object CompactIsland {
  const val EDGE_PADDING_DP = 12f
  const val PILL_HEIGHT_DP = 32f
  const val AVATAR_DP = 26f
  const val AVATAR_STEP_DP = 19f
  const val AVATAR_GAP_DP = 8f
  const val NAME_MAX_WIDTH_DP = 72f
  const val NAME_TEXT_SP = 13f
  const val BADGE_HEIGHT_DP = 22f
  const val BADGE_ICON_DP = 12f
  const val BADGE_ICON_LEFT_DP = 6f
  const val BADGE_GAP_DP = 4f
  const val BADGE_RIGHT_DP = 8f
  const val BADGE_TEXT_SP = 13f
  const val BADGE_CHROME_DP = BADGE_ICON_LEFT_DP + BADGE_ICON_DP + BADGE_GAP_DP + BADGE_RIGHT_DP

  fun dp(context: Context, value: Float): Float = value * context.resources.displayMetrics.density

  fun sp(context: Context, value: Float): Float = value * context.resources.displayMetrics.scaledDensity

  fun badgeText(props: JSONObject, strings: CutoutOverlayStrings, done: Boolean): String =
    if (done) strings.done else props.optString("label").ifBlank { "Working" }

  fun badgeWidth(context: Context, text: String): Float {
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
      textSize = sp(context, BADGE_TEXT_SP)
      typeface = overlaySemibold()
    }
    return paint.measureText(text) + dp(context, BADGE_CHROME_DP)
  }
}

internal class CutoutOverlayView(
  context: Context,
  private val onToggle: () -> Unit,
  private val onOutside: () -> Unit,
  private val onMorph: (left: Int, top: Int, width: Int, height: Int) -> Unit = { _, _, _, _ -> },
) : View(context) {
  private val density = resources.displayMetrics.density
  private val scaledDensity = resources.displayMetrics.scaledDensity
  private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
  }
  private val avatarPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
  private val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
  private val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
  private val badgePaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
  private val rowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
  private val rowDetailPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
  private val glyphPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)

  private var geometry: CutoutOverlayGeometry? = null
  private var state = STATE_TRAY
  private var done = false
  private var props: JSONObject? = null
  private var avatar: Bitmap? = null
  private var strings = CutoutOverlayStrings()
  private var spinner = false
  private var contentWidth = 0f
  private var contentHeight = 0f
  private var morph = 0f
  private var morphTarget = 0f
  private var animating = false
  private var animator: ValueAnimator? = null
  private var shownTarget: Float? = null
  private var avatarTint = 0xFF9B7BFF.toInt()
  private var tintSource: Bitmap? = null
  private val rowAvatars = mutableMapOf<String, Bitmap?>()

  init {
    isFocusable = true
    isFocusableInTouchMode = true
    setWillNotDraw(false)
  }

  fun render(
    geometry: CutoutOverlayGeometry,
    state: Int,
    done: Boolean,
    props: JSONObject,
    avatar: Bitmap?,
    strings: CutoutOverlayStrings,
  ) {
    this.geometry = geometry
    this.state = state
    this.done = done
    this.props = props
    this.avatar = avatar
    this.strings = strings
    this.spinner = !done && props.optString("mode") == "working"
    if (avatar !== tintSource) {
      tintSource = avatar
      avatarTint = dominantTint(avatar)
    }
    val target =
      if (geometry.lockScreen) {
        if (state >= STATE_CARD) 2f else 0f
      } else {
        when (state) {
          STATE_CARD -> 2f
          STATE_PEEK -> 1f
          else -> 0f
        }
      }
    val first = shownTarget == null
    val changed = shownTarget != target
    shownTarget = target
    morphTarget = target
    if (first) {
      cancelMorph()
      morph = target
    } else if (changed) {
      animateMorph(target)
    } else if (!animating) {
      morph = target
    }
    invalidate()
  }

  private fun dp(value: Float): Float = value * density

  private fun sp(value: Float): Float = value * scaledDensity

  private fun animateMorph(target: Float) {
    val previous = animator
    animator = null
    animating = false
    previous?.cancel()
    if (abs(morph - target) < 0.001f) {
      morph = target
      updateMorphFrame()
      return
    }
    morphTarget = target
    updateMorphFrame()
    val animation = ValueAnimator.ofFloat(morph, target)
    animation.duration = if (abs(morph - target) >= 1.5f) 320L else 280L
    animation.interpolator = PathInterpolator(0.4f, 0f, 0.2f, 1f)
    animation.addUpdateListener {
      morph = it.animatedValue as Float
      updateMorphFrame()
      invalidate()
    }
    animation.addListener(
      object : AnimatorListenerAdapter() {
        override fun onAnimationEnd(anim: Animator) {
          if (animator === anim) {
            animator = null
            animating = false
            morph = morphTarget
            updateMorphFrame()
            invalidate()
          }
        }
      },
    )
    animator = animation
    animating = true
    animation.start()
  }

  private fun cancelMorph() {
    val previous = animator
    animator = null
    animating = false
    previous?.cancel()
  }

  private fun updateMorphFrame() {
    val g = geometry ?: return
    val bounds = g.boundsAt(morph)
    onMorph(bounds.left, bounds.top, bounds.width, bounds.height)
  }

  override fun onDetachedFromWindow() {
    cancelMorph()
    super.onDetachedFromWindow()
  }

  private fun smoothstep(edge0: Float, edge1: Float, value: Float): Float {
    val t = ((value - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
  }

  private fun blend(from: Int, to: Int, fraction: Float): Int {
    val t = fraction.coerceIn(0f, 1f)
    return Color.rgb(
      (Color.red(from) + (Color.red(to) - Color.red(from)) * t).roundToInt(),
      (Color.green(from) + (Color.green(to) - Color.green(from)) * t).roundToInt(),
      (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t).roundToInt(),
    )
  }

  private fun dominantTint(bitmap: Bitmap?): Int {
    if (bitmap == null) return 0xFF9B7BFF.toInt()
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0) return 0xFF9B7BFF.toInt()
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    var red = 0L
    var green = 0L
    var blue = 0L
    var weight = 0L
    for (pixel in pixels) {
      val alpha = pixel ushr 24
      if (alpha < 96) continue
      val r = Color.red(pixel)
      val g = Color.green(pixel)
      val b = Color.blue(pixel)
      if (r + g + b < 140) continue
      red += r.toLong() * alpha
      green += g.toLong() * alpha
      blue += b.toLong() * alpha
      weight += alpha.toLong()
    }
    if (weight == 0L) return 0xFF9B7BFF.toInt()
    return Color.rgb((red / weight).toInt(), (green / weight).toInt(), (blue / weight).toInt())
  }

  private fun trayBase(): Int = blend(avatarTint, Color.BLACK, 0.28f)

  private fun peekBase(): Int = blend(avatarTint, 0xFF0B0B0E.toInt(), 0.08f)

  private fun cardBase(): Int = blend(avatarTint, 0xFF08080A.toInt(), 0.035f)

  private fun lockBase(): Int = blend(avatarTint, 0xFF101014.toInt(), 0.055f)

  override fun onDraw(canvas: Canvas) {
    super.onDraw(canvas)
    val g = geometry ?: return
    val p = props ?: return
    val value = morph.coerceIn(0f, 2f)
    if (g.lockScreen) {
      drawLockFrame(canvas, g, p, value)
    } else {
      drawSideFrame(canvas, g, p, value)
    }
    if (spinner) postInvalidateDelayed(40)
  }

  // ---------------------------------------------------------------------------
  // System overlay: left-edge tray, brief peek pill, connected pull-out card.
  // ---------------------------------------------------------------------------

  private fun drawSideFrame(canvas: Canvas, g: CutoutOverlayGeometry, props: JSONObject, value: Float) {
    val bounds = g.boundsAt(value)
    val width = bounds.width.toFloat()
    val height = bounds.height.toFloat()
    contentWidth = width
    contentHeight = height
    when {
      value <= 0.001f -> {
        contentWidth = g.trayWidth.toFloat()
        contentHeight = g.trayHeight.toFloat()
        drawTray(canvas, g, props)
      }
      value >= 1.999f -> {
        contentWidth = g.cardWidth.toFloat()
        contentHeight = g.cardHeight.toFloat()
        drawSideCard(canvas, g, props, g.cardWidth.toFloat(), g.cardHeight.toFloat())
      }
      value < 0.999f -> drawTrayToPeek(canvas, g, props, value, width, height)
      value <= 1.001f -> {
        contentWidth = g.peekWidth.toFloat()
        contentHeight = g.peekHeight.toFloat()
        drawPeek(canvas, g, props, g.peekWidth.toFloat(), g.peekHeight.toFloat())
      }
      else -> drawPeekToCard(canvas, g, props, value - 1f, width, height)
    }
  }

  private fun sidePanelPath(width: Float, height: Float, radius: Float): Path {
    val r = min(radius, min(width, height / 2f)).coerceAtLeast(0f)
    return Path().apply {
      moveTo(0f, 0f)
      lineTo(width - r, 0f)
      arcTo(RectF(width - 2f * r, 0f, width, 2f * r), -90f, 90f, false)
      lineTo(width, height - r)
      arcTo(RectF(width - 2f * r, height - 2f * r, width, height), 0f, 90f, false)
      lineTo(0f, height)
      close()
    }
  }

  private fun drawSidePanel(canvas: Canvas, width: Float, height: Float, radius: Float, color: Int) {
    fillPaint.color = color
    canvas.drawPath(sidePanelPath(width, height, radius), fillPaint)
  }

  private fun drawMascot(canvas: Canvas, bitmap: Bitmap?, cx: Float, cy: Float, size: Float, alpha: Int = 255) {
    if (bitmap != null) {
      avatarPaint.alpha = alpha
      canvas.drawBitmap(
        bitmap,
        null,
        RectF(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f),
        avatarPaint,
      )
      avatarPaint.alpha = 255
    } else {
      fillPaint.color = Color.argb((alpha * 0.9f).roundToInt(), 0x2A, 0x2A, 0x2E)
      canvas.drawCircle(cx, cy, size / 2f, fillPaint)
      fillPaint.color = Color.argb(alpha, 0x9B, 0x7B, 0xFF)
      canvas.drawCircle(cx, cy, size * 0.18f, fillPaint)
    }
  }

  private fun drawTrayIndicator(
    canvas: Canvas,
    cx: Float,
    cy: Float,
    mode: String,
    done: Boolean,
    colors: OverlayColors,
    alpha: Int = 255,
  ) {
    val ringRadius = dp(6.5f)
    fillPaint.color = Color.argb(alpha, 8, 8, 10)
    canvas.drawCircle(cx, cy, ringRadius, fillPaint)
    if (!done && mode == "working") {
      strokePaint.color = Color.argb((alpha * 0.25f).roundToInt(), 255, 255, 255)
      strokePaint.strokeWidth = dp(1.8f)
      canvas.drawCircle(cx, cy, dp(4f), strokePaint)
      strokePaint.color = Color.argb(alpha, Color.red(colors.text), Color.green(colors.text), Color.blue(colors.text))
      val start = (SystemClock.uptimeMillis() % 1100L) / 1100f * 360f
      canvas.drawArc(
        RectF(cx - dp(4f), cy - dp(4f), cx + dp(4f), cy + dp(4f)),
        start,
        270f,
        false,
        strokePaint,
      )
    } else {
      fillPaint.color = Color.argb(alpha, Color.red(colors.text), Color.green(colors.text), Color.blue(colors.text))
      canvas.drawCircle(cx, cy, dp(4.5f), fillPaint)
    }
  }

  private fun drawTray(canvas: Canvas, g: CutoutOverlayGeometry, props: JSONObject) {
    val width = g.trayWidth.toFloat()
    val height = g.trayHeight.toFloat()
    val radius = height / 2f
    drawSidePanel(canvas, width, height, radius, trayBase())
    val mode = props.optString("mode")
    val colors = colorsFor(mode, done)
    val accent = blend(avatarTint, Color.WHITE, 0.05f)
    fillPaint.color = Color.argb(150, Color.red(accent), Color.green(accent), Color.blue(accent))
    val inset = dp(4.5f)
    canvas.drawRoundRect(
      width - inset - dp(2f),
      radius * 0.52f,
      width - inset,
      height - radius * 0.52f,
      dp(1.5f),
      dp(1.5f),
      fillPaint,
    )
    val mascotSize = min(dp(38f), width - dp(10f))
    drawMascot(canvas, avatar, width / 2f - dp(1f), height / 2f - dp(4f), mascotSize)
    drawTrayIndicator(canvas, width / 2f, height - dp(14f), mode, done, colors)
  }

  private fun drawTrayToPeek(
    canvas: Canvas,
    g: CutoutOverlayGeometry,
    props: JSONObject,
    fraction: Float,
    width: Float,
    height: Float,
  ) {
    val t = fraction.coerceIn(0f, 1f)
    val radius = lerpValue(g.trayHeight / 2f, g.peekHeight / 2f, t).coerceAtMost(height / 2f)
    drawSidePanel(canvas, width, height, radius, blend(trayBase(), peekBase(), t))
    val mode = props.optString("mode")
    val colors = colorsFor(mode, done)
    val accent = blend(avatarTint, Color.WHITE, 0.05f)
    fillPaint.color = Color.argb(((1f - t) * 150f).roundToInt(), Color.red(accent), Color.green(accent), Color.blue(accent))
    if (t < 0.995f) {
      val inset = dp(4.5f)
      val top = height * 0.26f
      val bottom = height * 0.74f
      canvas.drawRoundRect(width - inset - dp(2f), top, width - inset, bottom, dp(1.5f), dp(1.5f), fillPaint)
    }
    val trayAvatarCx = g.trayWidth / 2f - dp(1f)
    val peekAvatarCx = dp(14f) + dp(19f)
    val avatarCx = lerpValue(trayAvatarCx, peekAvatarCx, t)
    val trayMascot = min(dp(38f), g.trayWidth - dp(10f))
    val mascotSize = lerpValue(trayMascot, dp(38f), t)
    drawMascot(canvas, avatar, avatarCx, height / 2f - (1f - t) * dp(4f), mascotSize)
    val indicatorAlpha = ((1f - smoothstep(0f, 0.5f, t)) * 255f).roundToInt()
    if (indicatorAlpha > 4) {
      val trayIndicatorY = g.trayHeight - dp(14f)
      val indicatorY = lerpValue(trayIndicatorY, height / 2f + mascotSize * 0.36f, t)
      drawTrayIndicator(canvas, avatarCx, indicatorY, mode, done, colors, indicatorAlpha)
    }
    val textAlpha = smoothstep(0.3f, 0.9f, t)
    if (textAlpha > 0.01f) {
      val layer = canvas.saveLayerAlpha(0f, 0f, width, height, (textAlpha * 255f).roundToInt())
      drawPeekText(canvas, props, width, height)
      canvas.restoreToCount(layer)
    }
  }

  private fun drawPeek(canvas: Canvas, g: CutoutOverlayGeometry, props: JSONObject, width: Float, height: Float) {
    drawSidePanel(canvas, width, height, height / 2f, peekBase())
    drawMascot(canvas, avatar, dp(14f) + dp(19f), height / 2f, dp(38f))
    drawPeekText(canvas, props, width, height)
  }

  /** Draws the peek's right-side content: agent name and an icon+label status pill. */
  private fun drawPeekText(canvas: Canvas, props: JSONObject, width: Float, height: Float) {
    val mode = props.optString("mode")
    val colors = colorsFor(mode, done)
    val label = CompactIsland.badgeText(props, strings, done)
    val pillHeight = dp(30f)
    val iconSize = dp(15f)
    val textSize = sp(13.5f)
    val pillRight = width - dp(14f)
    val pillLeft = drawStatusPill(
      canvas = canvas,
      rightX = pillRight,
      centerY = height / 2f,
      label = cleanText(label),
      mode = mode,
      colors = colors,
      pillHeight = pillHeight,
      textSize = textSize,
      iconSize = iconSize,
    )
    val nameX = dp(14f) + dp(38f) + dp(10f)
    val nameMax = max(0f, pillLeft - dp(8f) - nameX)
    val name = props.optString("agentName").ifBlank { props.optString("title") }
    if (name.isNotBlank() && nameMax > 0f) {
      namePaint.color = TEXT_WHITE
      namePaint.textSize = sp(14.5f)
      namePaint.typeface = overlaySemibold()
      namePaint.textAlign = Paint.Align.LEFT
      val text = ellipsize(cleanText(name), namePaint, nameMax)
      val baseline = height / 2f - (namePaint.fontMetrics.ascent + namePaint.fontMetrics.descent) / 2f
      canvas.drawText(text, 0, text.length, nameX, baseline, namePaint)
    }
  }

  private fun drawPeekToCard(
    canvas: Canvas,
    g: CutoutOverlayGeometry,
    props: JSONObject,
    fraction: Float,
    width: Float,
    height: Float,
  ) {
    val t = fraction.coerceIn(0f, 1f)
    val radius = lerpValue(g.peekHeight / 2f, dp(30f), t).coerceAtMost(height / 2f)
    drawSidePanel(canvas, width, height, radius, blend(peekBase(), cardBase(), t))
    val clip = sidePanelPath(width, height, radius)
    val peekAlpha = 1f - smoothstep(0f, 0.42f, t)
    if (peekAlpha > 0.01f) {
      val layer = canvas.saveLayerAlpha(0f, 0f, width, height, (peekAlpha * 255f).roundToInt())
      canvas.save()
      canvas.clipPath(clip)
      canvas.scale(width / g.peekWidth, height / g.peekHeight)
      contentWidth = g.peekWidth.toFloat()
      contentHeight = g.peekHeight.toFloat()
      drawMascot(canvas, avatar, dp(14f) + dp(19f), g.peekHeight / 2f, dp(38f))
      drawPeekText(canvas, props, g.peekWidth.toFloat(), g.peekHeight.toFloat())
      canvas.restore()
      canvas.restoreToCount(layer)
    }
    val cardAlpha = smoothstep(0.34f, 0.84f, t)
    if (cardAlpha > 0.01f) {
      val layer = canvas.saveLayerAlpha(0f, 0f, width, height, (cardAlpha * 255f).roundToInt())
      canvas.save()
      canvas.clipPath(clip)
      canvas.scale(width / g.cardWidth, height / g.cardHeight)
      contentWidth = g.cardWidth.toFloat()
      contentHeight = g.cardHeight.toFloat()
      drawExpandedContent(canvas, g, props)
      canvas.restore()
      canvas.restoreToCount(layer)
    }
  }

  private fun drawSideCard(canvas: Canvas, g: CutoutOverlayGeometry, props: JSONObject, width: Float, height: Float) {
    drawSidePanel(canvas, width, height, dp(30f), cardBase())
    contentWidth = width
    contentHeight = height
    drawExpandedContent(canvas, g, props)
  }

  // ---------------------------------------------------------------------------
  // Lock screen: Apple-style bottom activity card with a compact summary and
  // an expanded multi-row card.
  // ---------------------------------------------------------------------------

  private fun drawLockFrame(canvas: Canvas, g: CutoutOverlayGeometry, props: JSONObject, value: Float) {
    val bounds = g.boundsAt(value)
    val width = bounds.width.toFloat()
    val height = bounds.height.toFloat()
    val t = (value / 2f).coerceIn(0f, 1f)
    when {
      value <= 0.001f -> {
        contentWidth = g.lockWidth.toFloat()
        contentHeight = g.lockSummaryHeight.toFloat()
        drawLockSummary(canvas, g, props, g.lockWidth.toFloat(), g.lockSummaryHeight.toFloat())
      }
      value >= 1.999f -> {
        contentWidth = g.lockWidth.toFloat()
        contentHeight = g.lockCardHeight.toFloat()
        drawLockCard(canvas, g, props, g.lockWidth.toFloat(), g.lockCardHeight.toFloat())
      }
      else -> {
        val radius = dp(24f)
        drawRoundBackground(canvas, width.roundToInt(), height.roundToInt(), radius)
        val clip = Path().apply { addRoundRect(0f, 0f, width, height, radius, radius, Path.Direction.CW) }
        val summaryAlpha = 1f - smoothstep(0f, 0.42f, t)
        if (summaryAlpha > 0.01f) {
          val layer = canvas.saveLayerAlpha(0f, 0f, width, height, (summaryAlpha * 255f).roundToInt())
          canvas.save()
          canvas.clipPath(clip)
          canvas.scale(width / g.lockWidth, height / g.lockSummaryHeight)
          contentWidth = g.lockWidth.toFloat()
          contentHeight = g.lockSummaryHeight.toFloat()
          drawLockSummaryContent(canvas, g, props, g.lockWidth.toFloat(), g.lockSummaryHeight.toFloat())
          canvas.restore()
          canvas.restoreToCount(layer)
        }
        val cardAlpha = smoothstep(0.34f, 0.84f, t)
        if (cardAlpha > 0.01f) {
          val layer = canvas.saveLayerAlpha(0f, 0f, width, height, (cardAlpha * 255f).roundToInt())
          canvas.save()
          canvas.clipPath(clip)
          canvas.scale(width / g.lockWidth, height / g.lockCardHeight)
          contentWidth = g.lockWidth.toFloat()
          contentHeight = g.lockCardHeight.toFloat()
          drawExpandedContent(canvas, g, props)
          canvas.restore()
          canvas.restoreToCount(layer)
        }
      }
    }
  }

  private fun drawRoundBackground(canvas: Canvas, width: Int, height: Int, radius: Float) {
    fillPaint.color = lockBase()
    canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, fillPaint)
  }

  private fun drawLockCard(canvas: Canvas, g: CutoutOverlayGeometry, props: JSONObject, width: Float, height: Float) {
    fillPaint.color = lockBase()
    canvas.drawRoundRect(0f, 0f, width, height, dp(24f), dp(24f), fillPaint)
    contentWidth = width
    contentHeight = height
    drawExpandedContent(canvas, g, props)
  }

  private fun drawLockSummary(canvas: Canvas, g: CutoutOverlayGeometry, props: JSONObject, width: Float, height: Float) {
    fillPaint.color = lockBase()
    canvas.drawRoundRect(0f, 0f, width, height, dp(24f), dp(24f), fillPaint)
    drawLockSummaryContent(canvas, g, props, width, height)
  }

  private fun drawLockSummaryContent(
    canvas: Canvas,
    g: CutoutOverlayGeometry,
    props: JSONObject,
    width: Float,
    height: Float,
  ) {
    val mode = props.optString("mode")
    val colors = colorsFor(mode, done)
    val rows = props.optJSONArray("rows")
    val agents = props.optJSONArray("agents")
    val rowCount = if (done) 1 else overlayRowCount(props)
    val multi = rowCount > 1
    var textX: Float
    if (multi) {
      val avatarSize = dp(34f)
      val step = dp(39f)
      val left = dp(18f)
      val list =
        if (mode == "working" && rows != null && rows.length() > 1) rows
        else agents ?: rows ?: JSONArray()
      val shown = min(max(list.length(), 1), 3)
      var drewAny = false
      for (index in 0 until shown) {
        val item = list.optJSONObject(index)
        val bitmap = item?.let { avatarBitmap(it.optString("avatar")) }
        if (bitmap != null) {
          drawMascot(canvas, bitmap, left + avatarSize / 2f + step * index, height / 2f, avatarSize)
          drewAny = true
        }
      }
      if (!drewAny) drawMascot(canvas, avatar, left + avatarSize / 2f, height / 2f, avatarSize)
      textX = left + dp(34f) + step * (shown - 1) + dp(12f)
    } else {
      val avatarSize = dp(46f)
      drawMascot(canvas, avatar, dp(18f) + avatarSize / 2f, height / 2f, avatarSize)
      textX = dp(18f) + avatarSize + dp(14f)
    }

    val label = CompactIsland.badgeText(props, strings, done)
    val pillWidth = statusPillWidth(cleanText(label), sp(12.5f), dp(27f), dp(14f))
    val pillRight = width - dp(18f)
    val pillLeft = pillRight - pillWidth
    val title = props.optString("title").ifBlank { props.optString("agentName") }.ifBlank { props.optString("appName") }
    val detail =
      if (done) {
        strings.doneDetail.replace("{name}", title)
      } else {
        cleanText(props.optString("detail")).ifBlank { cleanText(props.optString("footer")) }
      }
    val titleY: Float
    val detailY: Float
    if (detail.isBlank()) {
      titleY = height / 2f
      detailY = height / 2f
    } else {
      titleY = height / 2f - dp(9f)
      detailY = height / 2f + dp(15f)
    }
    drawStatusPill(
      canvas = canvas,
      rightX = pillRight,
      centerY = titleY,
      label = cleanText(label),
      mode = mode,
      colors = colors,
      pillHeight = dp(27f),
      textSize = sp(12.5f),
      iconSize = dp(14f),
    )
    val nameMax = max(0f, pillLeft - dp(8f) - textX)
    if (title.isNotBlank() && nameMax > 0f) {
      namePaint.color = TEXT_WHITE
      namePaint.textSize = sp(15.5f)
      namePaint.typeface = overlaySemibold()
      namePaint.textAlign = Paint.Align.LEFT
      val text = ellipsize(cleanText(title), namePaint, nameMax)
      val baseline = titleY - (namePaint.fontMetrics.ascent + namePaint.fontMetrics.descent) / 2f
      canvas.drawText(text, 0, text.length, textX, baseline, namePaint)
    }
    if (detail.isNotBlank()) {
      val detailMax = max(0f, width - dp(18f) - textX)
      if (detailMax > 0f) {
        bodyPaint.color = TEXT_MUTED
        bodyPaint.textSize = sp(12.5f)
        bodyPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        bodyPaint.textAlign = Paint.Align.LEFT
        val text = ellipsize(detail, bodyPaint, detailMax)
        val baseline = detailY - (bodyPaint.fontMetrics.ascent + bodyPaint.fontMetrics.descent) / 2f
        canvas.drawText(text, 0, text.length, textX, baseline, bodyPaint)
      }
    }
  }

  // ---------------------------------------------------------------------------
  // Shared status pill and icon drawing.
  // ---------------------------------------------------------------------------

  private fun statusPillWidth(label: String, textSize: Float, pillHeight: Float, iconSize: Float): Float {
    badgePaint.typeface = overlaySemibold()
    badgePaint.textSize = textSize
    val chrome = dp(10f) + iconSize + dp(6f) + dp(11f)
    val measured = badgePaint.measureText(label) + chrome
    return max(measured, pillHeight + dp(2f))
  }

  /** Draws an icon+label status pill whose right edge is at rightX, centered on centerY. */
  private fun drawStatusPill(
    canvas: Canvas,
    rightX: Float,
    centerY: Float,
    label: String,
    mode: String,
    colors: OverlayColors,
    pillHeight: Float,
    textSize: Float,
    iconSize: Float,
  ): Float {
    val width = statusPillWidth(label, textSize, pillHeight, iconSize)
    val left = rightX - width
    val top = centerY - pillHeight / 2f
    fillPaint.color = colors.bg
    canvas.drawRoundRect(left, top, rightX, centerY + pillHeight / 2f, pillHeight / 2f, pillHeight / 2f, fillPaint)
    val iconCx = left + dp(10f) + iconSize / 2f
    if (done) {
      drawCheckIcon(canvas, iconCx, centerY, iconSize, colors.text)
    } else {
      when (mode) {
        "working" -> drawRoundedSpinner(canvas, iconCx, centerY, iconSize / 2f, colors)
        "message" -> drawMessageIcon(canvas, iconCx, centerY, iconSize, colors.text, question = false)
        "question" -> drawMessageIcon(canvas, iconCx, centerY, iconSize, colors.text, question = true)
        "approval" -> drawCheckIcon(canvas, iconCx, centerY, iconSize, colors.text)
        "takeover" -> drawMonitorIcon(canvas, iconCx, centerY, iconSize, colors.text)
        "failed" -> drawOctagonXIcon(canvas, iconCx, centerY, iconSize, colors.text)
        else -> drawRoundedSpinner(canvas, iconCx, centerY, iconSize / 2f, colors)
      }
    }
    badgePaint.color = colors.text
    badgePaint.textSize = textSize
    badgePaint.typeface = overlaySemibold()
    badgePaint.textAlign = Paint.Align.LEFT
    val textX = left + dp(10f) + iconSize + dp(6f)
    val baseline = centerY - (badgePaint.fontMetrics.ascent + badgePaint.fontMetrics.descent) / 2f
    canvas.drawText(label, textX, baseline, badgePaint)
    return left
  }

  private fun drawRoundedSpinner(canvas: Canvas, cx: Float, cy: Float, radius: Float, colors: OverlayColors) {
    val r = max(dp(3.2f), radius)
    strokePaint.strokeWidth = dp(1.6f)
    strokePaint.color = Color.argb(60, Color.red(colors.text), Color.green(colors.text), Color.blue(colors.text))
    canvas.drawCircle(cx, cy, r * 0.78f, strokePaint)
    strokePaint.color = colors.text
    val start = (SystemClock.uptimeMillis() % 1100L) / 1100f * 360f
    canvas.drawArc(RectF(cx - r * 0.78f, cy - r * 0.78f, cx + r * 0.78f, cy + r * 0.78f), start, 270f, false, strokePaint)
  }

  private fun drawCheckIcon(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
    val unit = size / 12f
    strokePaint.color = color
    strokePaint.strokeWidth = dp(1.6f)
    val path = Path().apply {
      moveTo(cx - 4.2f * unit, cy + 0.2f * unit)
      lineTo(cx - 1.2f * unit, cy + 3.2f * unit)
      lineTo(cx + 4.4f * unit, cy - 3.1f * unit)
    }
    canvas.drawPath(path, strokePaint)
  }

  private fun drawMessageIcon(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int, question: Boolean) {
    val unit = size / 12f
    strokePaint.color = color
    strokePaint.strokeWidth = dp(1.35f)
    val r = 4.4f * unit
    val bubbleCy = cy - 0.4f * unit
    val path = Path().apply {
      addCircle(cx, bubbleCy, r, Path.Direction.CW)
    }
    canvas.drawPath(path, strokePaint)
    val tail = Path().apply {
      moveTo(cx - 3.4f * unit, bubbleCy + 3.0f * unit)
      lineTo(cx - 4.0f * unit, bubbleCy + 5.2f * unit)
      lineTo(cx - 1.4f * unit, bubbleCy + 4.1f * unit)
    }
    canvas.drawPath(tail, strokePaint)
    if (question) {
      glyphPaint.color = color
      glyphPaint.textAlign = Paint.Align.CENTER
      glyphPaint.typeface = overlaySemibold()
      glyphPaint.textSize = sp(7.5f)
      val baseline = bubbleCy - (glyphPaint.fontMetrics.ascent + glyphPaint.fontMetrics.descent) / 2f
      canvas.drawText("?", cx, baseline, glyphPaint)
    }
  }

  private fun drawMonitorIcon(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
    val unit = size / 12f
    strokePaint.color = color
    strokePaint.strokeWidth = dp(1.35f)
    val rect = RectF(cx - 5f * unit, cy - 4.2f * unit, cx + 5f * unit, cy + 2.4f * unit)
    canvas.drawRoundRect(rect, 1.2f * unit, 1.2f * unit, strokePaint)
    canvas.drawLine(cx, cy + 2.4f * unit, cx, cy + 4.4f * unit, strokePaint)
    canvas.drawLine(cx - 3f * unit, cy + 4.6f * unit, cx + 3f * unit, cy + 4.6f * unit, strokePaint)
  }

  private fun drawOctagonXIcon(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
    val radius = size * 5.2f / 12f
    strokePaint.color = color
    strokePaint.strokeWidth = dp(1.35f)
    val path = Path()
    for (index in 0 until 8) {
      val angle = Math.toRadians((22.5 + 45.0 * index))
      val x = cx + (radius * kotlin.math.cos(angle)).toFloat()
      val y = cy + (radius * kotlin.math.sin(angle)).toFloat()
      if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    canvas.drawPath(path, strokePaint)
    val arm = size * 2.1f / 12f
    canvas.drawLine(cx - arm, cy - arm, cx + arm, cy + arm, strokePaint)
    canvas.drawLine(cx + arm, cy - arm, cx - arm, cy + arm, strokePaint)
  }

  // ---------------------------------------------------------------------------
  // Expanded card content (reused by both the side card and lock screen card).
  // ---------------------------------------------------------------------------

  private fun drawExpandedContent(canvas: Canvas, geometry: CutoutOverlayGeometry, props: JSONObject) {
    val mode = props.optString("mode")
    val rows = props.optJSONArray("rows") ?: JSONArray()
    val agents = props.optJSONArray("agents") ?: JSONArray()
    when {
      done -> drawSingle(canvas, geometry, props)
      mode == "working" && rows.length() > 1 -> drawRows(canvas, geometry, props, rows, agents = false)
      mode == "message" && agents.length() > 1 -> drawRows(canvas, geometry, props, agents, agents = true)
      else -> drawSingle(canvas, geometry, props)
    }
  }

  private fun badgeText(value: String): String = cleanText(value)

  private fun badgeWidth(text: String): Float {
    if (text.isBlank()) return 0f
    badgePaint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    badgePaint.textSize = sp(12f)
    return badgePaint.measureText(text) + dp(16f)
  }

  private fun drawBadge(
    canvas: Canvas,
    text: String,
    colors: OverlayColors,
    x: Float,
    top: Float,
    textSizeSp: Float = 12f,
  ): Float {
    if (text.isBlank()) return 0f
    val height = dp(20f)
    badgePaint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    badgePaint.textSize = sp(textSizeSp)
    val width = badgePaint.measureText(text) + dp(16f)
    fillPaint.color = colors.bg
    canvas.drawRoundRect(x, top, x + width, top + height, height / 2f, height / 2f, fillPaint)
    badgePaint.color = colors.text
    val baseline = top + height / 2f - (badgePaint.fontMetrics.ascent + badgePaint.fontMetrics.descent) / 2f
    canvas.drawText(text, x + dp(8f), baseline, badgePaint)
    return width
  }

  private fun ellipsize(text: String, paint: TextPaint, maxWidth: Float): CharSequence {
    if (maxWidth <= 0f) return ""
    return TextUtils.ellipsize(text, paint, maxWidth, TextUtils.TruncateAt.END)
  }

  private fun drawSingle(canvas: Canvas, geometry: CutoutOverlayGeometry, props: JSONObject) {
    val mode = props.optString("mode")
    val colors = colorsFor(mode, done)
    val label = if (done) strings.done else props.optString("label")
    val title = props.optString("title").ifBlank { props.optString("agentName") }.ifBlank { props.optString("appName") }
    val detail =
      if (done) strings.doneDetail.replace("{name}", title)
      else cleanText(props.optString("detail"))
    val footer = if (done) "" else cleanText(props.optString("footer"))
    val combinedDetail =
      when {
        footer.isBlank() -> detail
        detail.isBlank() -> footer
        else -> "$detail\n$footer"
      }
    val contentTop = geometry.contentTop.toFloat()
    val avatarSize = dp(40f)
    val available = contentHeight - contentTop - dp(10f)
    val avatarLeft = dp(18f)
    val avatarTop = contentTop + max(0f, (available - avatarSize) / 2f)
    drawMascot(canvas, avatar, avatarLeft + avatarSize / 2f, avatarTop + avatarSize / 2f, avatarSize)
    val copyX = avatarLeft + avatarSize + dp(12f)
    val copyWidth = max(0f, contentWidth - copyX - dp(18f))
    val top = contentTop + dp(2f)

    namePaint.color = TEXT_WHITE
    namePaint.textSize = sp(14.5f)
    namePaint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    namePaint.textAlign = Paint.Align.LEFT
    val badgeLabel = badgeText(label)
    val badgeSpace = badgeWidth(badgeLabel)
    val nameMax = max(0f, copyWidth - badgeSpace - dp(8f))
    val name = ellipsize(title, namePaint, nameMax)
    val baseline = top - namePaint.fontMetrics.ascent
    canvas.drawText(name, 0, name.length, copyX, baseline, namePaint)
    val nameWidth = min(namePaint.measureText(name, 0, name.length), nameMax)
    drawBadge(canvas, badgeLabel, colors, copyX + nameWidth + dp(8f), top)

    if (combinedDetail.isNotBlank() && copyWidth > 0f) {
      bodyPaint.color = TEXT_MUTED
      bodyPaint.textSize = sp(12.5f)
      bodyPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
      val layoutWidth = copyWidth.roundToInt().coerceAtLeast(1)
      val layout =
        StaticLayout.Builder.obtain(combinedDetail, 0, combinedDetail.length, bodyPaint, layoutWidth)
          .setAlignment(android.text.Layout.Alignment.ALIGN_NORMAL)
          .setIncludePad(false)
          .setLineSpacing(dp(2f), 1f)
          .setMaxLines(2)
          .setEllipsize(TextUtils.TruncateAt.END)
          .build()
      canvas.save()
      canvas.translate(copyX, top + dp(24f))
      layout.draw(canvas)
      canvas.restore()
    }
  }

  private fun avatarBitmap(name: String): Bitmap? {
    if (name.isEmpty() || name.contains('/') || name == "..") return null
    if (rowAvatars.containsKey(name)) return rowAvatars[name]
    val file = File(File(context.filesDir, LiveUpdates.AVATAR_FOLDER), name)
    val bitmap = if (file.isFile) trimAvatarToSquare(NotificationAvatars.decode(file.path)) else null
    rowAvatars[name] = bitmap
    return bitmap
  }

  private fun drawRows(
    canvas: Canvas,
    geometry: CutoutOverlayGeometry,
    props: JSONObject,
    rows: JSONArray,
    agents: Boolean,
  ) {
    val mode = props.optString("mode")
    val colors = colorsFor(mode, false)
    val contentTop = geometry.contentTop.toFloat()
    val badgeWidthValue = drawBadge(canvas, badgeText(props.optString("label")), colors, dp(18f), contentTop)
    val more = cleanText(props.optString("moreLabel"))
    if (more.isNotBlank()) {
      rowDetailPaint.color = TEXT_MUTED
      rowDetailPaint.textSize = sp(11.5f)
      rowDetailPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
      rowDetailPaint.textAlign = Paint.Align.RIGHT
      canvas.drawText(
        ellipsize(more, rowDetailPaint, max(0f, contentWidth - dp(18f) - dp(18f) - badgeWidthValue - dp(8f))).toString(),
        contentWidth - dp(18f),
        contentTop + dp(14f),
        rowDetailPaint,
      )
      rowDetailPaint.textAlign = Paint.Align.LEFT
    }
    val count = min(rows.length(), 3)
    var rowTop = contentTop + dp(28f)
    for (index in 0 until count) {
      val item = rows.optJSONObject(index) ?: continue
      val centerY = rowTop + dp(14f)
      val rowAvatar = avatarBitmap(item.optString("avatar"))
      val nameX: Float
      if (rowAvatar != null) {
        val size = dp(26f)
        val left = dp(18f)
        drawMascot(canvas, rowAvatar, left + size / 2f, centerY, size)
        nameX = left + size + dp(10f)
      } else {
        fillPaint.color = colors.text
        canvas.drawCircle(dp(26f), centerY, dp(4f), fillPaint)
        nameX = dp(40f)
      }

      val rawName = cleanText(item.optString("name"))
      val rawText =
        if (agents) {
          val number = item.optInt("count", 1)
          "×$number"
        } else {
          cleanText(item.optString("text"))
        }
      rowPaint.color = TEXT_WHITE
      rowPaint.textSize = sp(13f)
      rowPaint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
      val nameMax = dp(98f)
      val name = ellipsize(rawName, rowPaint, nameMax)
      val nameBaseline = centerY - (rowPaint.fontMetrics.ascent + rowPaint.fontMetrics.descent) / 2f
      canvas.drawText(name, 0, name.length, nameX, nameBaseline, rowPaint)
      val nameWidth = min(rowPaint.measureText(name, 0, name.length), nameMax)

      rowDetailPaint.color = TEXT_MUTED
      rowDetailPaint.textSize = sp(12f)
      rowDetailPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
      val textX = nameX + nameWidth + dp(7f)
      val textMax = max(0f, contentWidth - textX - dp(18f))
      val text = ellipsize(rawText, rowDetailPaint, textMax)
      val detailBaseline = centerY - (rowDetailPaint.fontMetrics.ascent + rowDetailPaint.fontMetrics.descent) / 2f
      canvas.drawText(text, 0, text.length, textX, detailBaseline, rowDetailPaint)
      rowTop += dp(30f)
    }
  }

  private val markdownLink = Regex("""\[([^\]]+)]\([^)]*\)""")
  private val boldStar = Regex("""\*\*(.+?)\*\*""")
  private val boldUnderscore = Regex("""__(.+?)__""")
  private val inlineCode = Regex("""`([^`]+)`""")
  private val strike = Regex("""~~(.+?)~~""")

  private fun cleanText(value: String): String =
    value
      .replace(markdownLink, "$1")
      .replace(boldStar, "$1")
      .replace(boldUnderscore, "$1")
      .replace(inlineCode, "$1")
      .replace(strike, "$1")
      .replace("\n", " ")
      .trim()

  override fun onTouchEvent(event: MotionEvent): Boolean {
    when (event.actionMasked) {
      MotionEvent.ACTION_OUTSIDE -> {
        onOutside()
        return true
      }
      MotionEvent.ACTION_DOWN -> return true
      MotionEvent.ACTION_UP -> {
        onToggle()
        return true
      }
    }
    return super.onTouchEvent(event)
  }

  override fun dispatchKeyEvent(event: KeyEvent): Boolean {
    if (state == STATE_CARD && event.keyCode == KeyEvent.KEYCODE_BACK) {
      if (event.action == KeyEvent.ACTION_UP) onToggle()
      return true
    }
    return super.dispatchKeyEvent(event)
  }
}

/**
 * Crops the transparent padding around a mascot picture so the visible character fills
 * the avatar slot instead of sitting tiny in the middle of it.
 */
internal fun trimAvatarToSquare(source: Bitmap?): Bitmap? {
  val bitmap = source ?: return null
  val width = bitmap.width
  val height = bitmap.height
  if (width <= 0 || height <= 0) return bitmap
  val pixels = IntArray(width * height)
  bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
  var minX = width
  var minY = height
  var maxX = -1
  var maxY = -1
  for (y in 0 until height) {
    val row = y * width
    for (x in 0 until width) {
      val alpha = pixels[row + x] ushr 24
      if (alpha > 12) {
        if (x < minX) minX = x
        if (x > maxX) maxX = x
        if (y < minY) minY = y
        if (y > maxY) maxY = y
      }
    }
  }
  if (maxX < minX || maxY < minY) return bitmap
  val contentWidth = maxX - minX + 1
  val contentHeight = maxY - minY + 1
  val contentSide = max(contentWidth, contentHeight)
  val side = min(min(width, height), contentSide + max(2, contentSide / 16))
  val centerX = (minX + maxX + 1) / 2f
  val centerY = (minY + maxY + 1) / 2f
  val left = (centerX - side / 2f).roundToInt().coerceIn(0, max(0, width - side))
  val top = (centerY - side / 2f).roundToInt().coerceIn(0, max(0, height - side))
  val actual = min(side, min(width - left, height - top))
  if (actual <= 0) return bitmap
  return Bitmap.createBitmap(bitmap, left, top, actual, actual)
}
