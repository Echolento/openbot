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
import android.graphics.Rect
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
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.PathInterpolator
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal const val LOCK_STATE_SUMMARY = 0
internal const val LOCK_STATE_CARD = 2

internal data class LockBounds(
  val left: Int,
  val top: Int,
  val width: Int,
  val height: Int,
)

private fun lockLerpValue(start: Float, stop: Float, fraction: Float): Float = start + (stop - start) * fraction

internal data class CutoutLockGeometry(
  val cardLeft: Int,
  val cardWidth: Int,
  val cardTop: Int,
  val cardHeight: Int,
  val summaryLeft: Int,
  val summaryWidth: Int,
  val summaryHeight: Int,
  val contentTop: Int,
) {
  val summaryBounds: LockBounds
    get() = LockBounds(summaryLeft, cardTop, summaryWidth, summaryHeight)
  val cardBounds: LockBounds
    get() = LockBounds(cardLeft, cardTop, cardWidth, cardHeight)

  fun stateBounds(state: Int): LockBounds = if (state >= LOCK_STATE_CARD) cardBounds else summaryBounds

  fun boundsAt(morph: Float): LockBounds {
    val t = (morph / 2f).coerceIn(0f, 1f)
    val start = summaryBounds
    val stop = cardBounds
    return LockBounds(
      left = lockLerpValue(start.left.toFloat(), stop.left.toFloat(), t).roundToInt(),
      top = lockLerpValue(start.top.toFloat(), stop.top.toFloat(), t).roundToInt(),
      width = lockLerpValue(start.width.toFloat(), stop.width.toFloat(), t).roundToInt(),
      height = lockLerpValue(start.height.toFloat(), stop.height.toFloat(), t).roundToInt(),
    )
  }
}

private fun lockStatusPillWidth(
  context: Context,
  label: String,
  textSizeSp: Float,
  pillHeightDp: Float,
  iconSizeDp: Float,
): Float {
  val metrics = context.resources.displayMetrics
  val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    textSize = textSizeSp * metrics.scaledDensity
    typeface = overlaySemibold()
  }
  val icon = iconSizeDp * metrics.density
  val chrome = (10f + 6f + 11f) * metrics.density + icon
  return max(paint.measureText(label) + chrome, pillHeightDp * metrics.density + 2f * metrics.density)
}

/**
 * Top Dynamic Island lock screen geometry: a compact black pill at the top of the display
 * that morphs into a wider, taller black island when an update arrives or it is tapped.
 */
internal fun lockScreenGeometry(
  context: Context,
  windowManager: WindowManager,
  props: JSONObject,
  strings: CutoutOverlayStrings,
  done: Boolean,
): CutoutLockGeometry {
  val density = context.resources.displayMetrics.density
  fun dp(value: Float): Int = (value * density + 0.5f).toInt()
  var screenWidth = context.resources.displayMetrics.widthPixels
  var screenHeight = context.resources.displayMetrics.heightPixels
  var statusInset = 0
  var cutout: Rect? = null
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
    val metrics = windowManager.maximumWindowMetrics
    screenWidth = metrics.bounds.width()
    screenHeight = metrics.bounds.height()
    val insets = metrics.windowInsets
    statusInset = insets.getInsets(WindowInsets.Type.statusBars()).top
    cutout = insets.displayCutout?.boundingRects?.maxByOrNull { it.width().toLong() * it.height().toLong() }
  }
  val statusId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
  val statusHeight =
    if (statusId > 0) context.resources.getDimensionPixelSize(statusId) else dp(24f)
  val statusBottom = max(statusHeight, statusInset)
  val cutoutCenterX = cutout?.takeIf { !it.isEmpty }?.let { it.left + it.width() / 2f } ?: (screenWidth / 2f)

  val rowCount = if (done) 1 else overlayRowCount(props)
  val contentTop = dp(14f)
  val cardWidth = min(dp(348f), max(dp(240f), screenWidth - dp(24f)))
  val cardLeft =
    (cutoutCenterX - cardWidth / 2f)
      .roundToInt()
      .coerceIn(dp(12f), max(dp(12f), screenWidth - cardWidth - dp(12f)))
  val cardHeight = max(dp(96f), lockCardHeight(context, rowCount))
  // Start at the very top so the black card merges with the camera hole.
  val cardTop = 0

  val mode = props.optString("mode")
  val multi = rowCount > 1
  val name = props.optString("title").ifBlank { props.optString("agentName") }.ifBlank { props.optString("appName") }
  val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    textSize = 13.5f * context.resources.displayMetrics.scaledDensity
    typeface = overlaySemibold()
  }
  // No competing status text in the compact pill, so the full agent name can show.
  val nameWidth = if (name.isBlank()) 0f else namePaint.measureText(name)
  val leading: Float =
    if (multi) {
      dp(28f).toFloat() + dp(18f).toFloat() * (min(rowCount, 3) - 1)
    } else {
      dp(28f).toFloat() + if (name.isNotBlank()) dp(7f).toFloat() + nameWidth else 0f
    }
  val label = if (done) strings.done else props.optString("label").ifBlank { "Working" }
  val iconOnly = CompactIsland.iconOnly(mode, done)
  val badgeWidth = if (iconOnly) dp(22f).toFloat() else lockStatusPillWidth(context, label, 12f, 25f, 13f)
  val summaryHeight = dp(46f)
  val summaryWidth =
    (dp(15f).toFloat() + leading + dp(8f).toFloat() + badgeWidth + dp(12f).toFloat())
      .roundToInt()
      .coerceIn(dp(128f), max(dp(128f), screenWidth - dp(24f)))
  val summaryLeft =
    (cutoutCenterX - summaryWidth / 2f)
      .roundToInt()
      .coerceIn(dp(10f), max(dp(10f), screenWidth - summaryWidth - dp(10f)))

  // Keep the expanded island clear of the clock on unusually short displays.
  val maxBottom = screenHeight - dp(24f)
  val top = if (cardTop + cardHeight > maxBottom) max(0, maxBottom - cardHeight) else cardTop
  return CutoutLockGeometry(
    cardLeft = cardLeft,
    cardWidth = cardWidth,
    cardTop = top,
    cardHeight = cardHeight,
    summaryLeft = summaryLeft,
    summaryWidth = summaryWidth,
    summaryHeight = summaryHeight,
    contentTop = contentTop,
  )
}

private fun lockCardHeight(context: Context, rowCount: Int): Int {
  fun dp(value: Float): Int = (value * context.resources.displayMetrics.density + 0.5f).toInt()
  val contentTop = dp(14f)
  return if (rowCount > 1) {
    max(dp(100f), contentTop + dp(28f) + dp(30f) * min(rowCount, 3) + dp(12f))
  } else {
    max(dp(96f), contentTop + dp(72f))
  }
}

/**
 * Black Dynamic Island shown at the top of the lock screen. A compact pill summary
 * (morph 0) morphs into an expanded multi-row card (morph 2) in one window.
 */
internal class LockScreenCardView(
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

  private var geometry: CutoutLockGeometry? = null
  private var state = LOCK_STATE_SUMMARY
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
  private val rowAvatars = mutableMapOf<String, Bitmap?>()

  init {
    isFocusable = true
    isFocusableInTouchMode = true
    setWillNotDraw(false)
  }

  fun render(
    geometry: CutoutLockGeometry,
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
    val target = if (state >= LOCK_STATE_CARD) 2f else 0f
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

  override fun onDraw(canvas: Canvas) {
    super.onDraw(canvas)
    val g = geometry ?: return
    val p = props ?: return
    val value = morph.coerceIn(0f, 2f)
    drawLockFrame(canvas, g, p, value)
    if (spinner) postInvalidateDelayed(40)
  }

  private fun drawLockFrame(canvas: Canvas, g: CutoutLockGeometry, props: JSONObject, value: Float) {
    val bounds = g.boundsAt(value)
    val width = bounds.width.toFloat()
    val height = bounds.height.toFloat()
    val t = (value / 2f).coerceIn(0f, 1f)
    when {
      value <= 0.001f -> {
        contentWidth = g.summaryWidth.toFloat()
        contentHeight = g.summaryHeight.toFloat()
        drawLockSummary(canvas, props, g.summaryWidth.toFloat(), g.summaryHeight.toFloat())
      }
      value >= 1.999f -> {
        contentWidth = g.cardWidth.toFloat()
        contentHeight = g.cardHeight.toFloat()
        drawLockCard(canvas, g, props, g.cardWidth.toFloat(), g.cardHeight.toFloat())
      }
      else -> {
        val radius = lockLerpValue(g.summaryHeight / 2f, dp(28f), t)
        fillPaint.color = Color.BLACK
        canvas.drawRoundRect(0f, 0f, width, height, radius, radius, fillPaint)
        val clip = Path().apply { addRoundRect(0f, 0f, width, height, radius, radius, Path.Direction.CW) }
        val summaryAlpha = 1f - smoothstep(0f, 0.42f, t)
        if (summaryAlpha > 0.01f) {
          val layer = canvas.saveLayerAlpha(0f, 0f, width, height, (summaryAlpha * 255f).roundToInt())
          canvas.save()
          canvas.clipPath(clip)
          canvas.scale(width / g.summaryWidth, height / g.summaryHeight)
          contentWidth = g.summaryWidth.toFloat()
          contentHeight = g.summaryHeight.toFloat()
          drawLockSummaryContent(canvas, props, g.summaryWidth.toFloat(), g.summaryHeight.toFloat())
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
    }
  }

  private fun drawRoundBackground(canvas: Canvas, width: Int, height: Int, radius: Float) {
    fillPaint.color = Color.BLACK
    canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, fillPaint)
  }

  private fun drawLockCard(canvas: Canvas, g: CutoutLockGeometry, props: JSONObject, width: Float, height: Float) {
    fillPaint.color = Color.BLACK
    canvas.drawRoundRect(0f, 0f, width, height, dp(28f), dp(28f), fillPaint)
    contentWidth = width
    contentHeight = height
    drawExpandedContent(canvas, g, props)
  }

  private fun drawLockSummary(canvas: Canvas, props: JSONObject, width: Float, height: Float) {
    fillPaint.color = Color.BLACK
    canvas.drawRoundRect(0f, 0f, width, height, height / 2f, height / 2f, fillPaint)
    drawLockSummaryContent(canvas, props, width, height)
  }

  private fun drawLockSummaryContent(canvas: Canvas, props: JSONObject, width: Float, height: Float) {
    val mode = props.optString("mode")
    val colors = colorsFor(mode, done)
    val centerY = height / 2f
    val rowCount = if (done) 1 else overlayRowCount(props)
    val multi = rowCount > 1
    val rows = props.optJSONArray("rows")
    val agents = props.optJSONArray("agents")
    if (multi) {
      val list =
        if (mode == "working" && rows != null && rows.length() > 1) rows
        else agents ?: rows ?: JSONArray()
      val shown = min(max(list.length(), 1), 3)
      val size = dp(26f)
      val step = dp(18f)
      for (index in 0 until shown) {
        val item = list.optJSONObject(index)
        val bitmap = item?.let { avatarBitmap(it.optString("avatar")) } ?: if (index == 0) avatar else null
        val initial = cleanText(item?.optString("name").orEmpty()).trim().take(1).uppercase()
        drawLockAvatarCircle(canvas, bitmap, dp(15f) + size / 2f + step * index, centerY, size, initial)
      }
    } else {
      val size = dp(28f)
      drawMascot(canvas, avatar, dp(15f) + size / 2f, centerY, size)
    }

    val label = cleanText(CompactIsland.badgeText(props, strings, done))
    val pillHeight = dp(25f)
    val textSize = sp(12f)
    val iconSize = dp(13f)
    val iconOnly = CompactIsland.iconOnly(mode, done)
    val pillWidth = if (iconOnly) dp(22f).toFloat() else statusPillWidth(label, textSize, pillHeight, iconSize)
    val pillRight = width - dp(12f)
    if (iconOnly) {
      val iconCx = pillRight - pillWidth / 2f
      if (done) drawCheckIcon(canvas, iconCx, centerY, dp(15f), colors.text)
      else drawRoundedSpinner(canvas, iconCx, centerY, dp(8f), colors)
    } else {
      drawStatusPill(
        canvas = canvas,
        rightX = pillRight,
        centerY = centerY,
        label = label,
        mode = mode,
        colors = colors,
        pillHeight = pillHeight,
        textSize = textSize,
        iconSize = iconSize,
      )
    }
    if (!multi) {
      val title = props.optString("title").ifBlank { props.optString("agentName") }.ifBlank { props.optString("appName") }
      val nameX = dp(15f) + dp(28f) + dp(7f)
      val nameMax = max(0f, pillRight - pillWidth - dp(8f) - nameX)
      if (title.isNotBlank() && nameMax > dp(8f)) {
        namePaint.color = TEXT_WHITE
        namePaint.textSize = sp(13.5f)
        namePaint.typeface = overlaySemibold()
        namePaint.textAlign = Paint.Align.LEFT
        val text = ellipsize(cleanText(title), namePaint, nameMax)
        val baseline = centerY - (namePaint.fontMetrics.ascent + namePaint.fontMetrics.descent) / 2f
        canvas.drawText(text, 0, text.length, nameX, baseline, namePaint)
      }
    }
  }

  private fun drawLockAvatarCircle(canvas: Canvas, bitmap: Bitmap?, cx: Float, cy: Float, size: Float, initial: String = "") {
    val radius = size / 2f
    fillPaint.color = Color.BLACK
    canvas.drawCircle(cx, cy, radius, fillPaint)
    if (bitmap == null) {
      fillPaint.color = 0xFF2A2A2E.toInt()
      canvas.drawCircle(cx, cy, max(0f, radius - dp(1f)), fillPaint)
      if (initial.isNotBlank()) {
        rowPaint.color = TEXT_WHITE
        rowPaint.textSize = sp(11f)
        rowPaint.typeface = overlaySemibold()
        rowPaint.textAlign = Paint.Align.CENTER
        val baseline = cy - (rowPaint.fontMetrics.ascent + rowPaint.fontMetrics.descent) / 2f
        canvas.drawText(initial, cx, baseline, rowPaint)
        rowPaint.textAlign = Paint.Align.LEFT
      }
      return
    }
    val inner = max(0f, radius - dp(1f))
    val clip = Path().apply { addCircle(cx, cy, inner, Path.Direction.CW) }
    canvas.save()
    canvas.clipPath(clip)
    canvas.drawBitmap(bitmap, null, RectF(cx - radius, cy - radius, cx + radius, cy + radius), avatarPaint)
    canvas.restore()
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

  private fun drawExpandedContent(canvas: Canvas, geometry: CutoutLockGeometry, props: JSONObject) {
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

  private fun drawSingle(canvas: Canvas, geometry: CutoutLockGeometry, props: JSONObject) {
    val mode = props.optString("mode")
    val colors = colorsFor(mode, done)
    val title = props.optString("title").ifBlank { props.optString("agentName") }.ifBlank { props.optString("appName") }
    val contentTop = geometry.contentTop.toFloat()
    val avatarSize = dp(40f)
    val available = contentHeight - contentTop - dp(10f)
    val avatarLeft = dp(18f)
    val avatarTop = contentTop + max(0f, (available - avatarSize) / 2f)
    drawMascot(canvas, avatar, avatarLeft + avatarSize / 2f, avatarTop + avatarSize / 2f, avatarSize)
    val centerY = avatarTop + avatarSize / 2f
    val copyX = avatarLeft + avatarSize + dp(12f)
    val copyWidth = max(0f, contentWidth - copyX - dp(18f))
    val iconOnly = CompactIsland.iconOnly(mode, done)
    val label = badgeText(if (done) strings.done else props.optString("label"))
    val trailingWidth = if (iconOnly) dp(22f) else badgeWidth(label)
    val nameMax = max(0f, copyWidth - trailingWidth - dp(8f))

    namePaint.color = TEXT_WHITE
    namePaint.textSize = sp(14.5f)
    namePaint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    namePaint.textAlign = Paint.Align.LEFT
    val name = ellipsize(title, namePaint, nameMax)
    val baseline = centerY - (namePaint.fontMetrics.ascent + namePaint.fontMetrics.descent) / 2f
    canvas.drawText(name, 0, name.length, copyX, baseline, namePaint)

    val iconCx = copyX + copyWidth - trailingWidth / 2f
    if (iconOnly) {
      if (done) drawCheckIcon(canvas, iconCx, centerY, dp(16f), colors.text)
      else drawRoundedSpinner(canvas, iconCx, centerY, dp(8f), colors)
    } else {
      drawBadge(canvas, label, colors, copyX + copyWidth - trailingWidth, centerY - dp(10f))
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

  /** Laptop-style working list: faces in front, then each agent's name with its task underneath. */
  private fun drawWorkingRows(
    canvas: Canvas,
    geometry: CutoutLockGeometry,
    props: JSONObject,
    rows: JSONArray,
  ) {
    val contentTop = geometry.contentTop.toFloat()
    val count = min(rows.length(), 3)
    val rowHeight = dp(36f)
    val avatarSize = dp(28f)
    val avatarLeft = dp(18f)
    val nameX = avatarLeft + avatarSize + dp(11f)
    val copyMax = max(0f, contentWidth - nameX - dp(18f))
    var rowTop = contentTop + dp(4f)
    for (index in 0 until count) {
      val item = rows.optJSONObject(index) ?: continue
      val name = cleanText(item.optString("name"))
      val task = cleanText(item.optString("text"))
      val bitmap = avatarBitmap(item.optString("avatar")) ?: if (index == 0) avatar else null
      val initial = name.trim().take(1).uppercase()
      drawLockAvatarCircle(canvas, bitmap, avatarLeft + avatarSize / 2f, rowTop + rowHeight / 2f, avatarSize, initial)

      rowPaint.color = TEXT_WHITE
      rowPaint.textSize = sp(13f)
      rowPaint.typeface = overlaySemibold()
      rowPaint.textAlign = Paint.Align.LEFT
      val nameText = ellipsize(name, rowPaint, copyMax)
      canvas.drawText(nameText, 0, nameText.length, nameX, rowTop + dp(15f), rowPaint)

      rowDetailPaint.color = TEXT_MUTED
      rowDetailPaint.textSize = sp(11.5f)
      rowDetailPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
      rowDetailPaint.textAlign = Paint.Align.LEFT
      val taskText = ellipsize(task, rowDetailPaint, copyMax)
      canvas.drawText(taskText, 0, taskText.length, nameX, rowTop + dp(29f), rowDetailPaint)
      rowTop += rowHeight
    }
  }

  private fun drawRows(
    canvas: Canvas,
    geometry: CutoutLockGeometry,
    props: JSONObject,
    rows: JSONArray,
    agents: Boolean,
  ) {
    if (!agents) {
      drawWorkingRows(canvas, geometry, props, rows)
      return
    }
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
    if (state == LOCK_STATE_CARD && event.keyCode == KeyEvent.KEYCODE_BACK) {
      if (event.action == KeyEvent.ACTION_UP) onToggle()
      return true
    }
    return super.dispatchKeyEvent(event)
  }
}
