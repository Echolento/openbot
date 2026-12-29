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
  val lockLeft: Int,
  val lockWidth: Int,
  val lockSummaryHeight: Int,
  val lockSummaryTop: Int,
  val lockCardHeight: Int,
  val lockCardTop: Int,
  val contentTop: Int,
) {
  val summaryBounds: LockBounds
    get() = LockBounds(lockLeft, lockSummaryTop, lockWidth, lockSummaryHeight)
  val cardBounds: LockBounds
    get() = LockBounds(lockLeft, lockCardTop, lockWidth, lockCardHeight)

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

internal fun lockScreenGeometry(
  context: Context,
  windowManager: WindowManager,
  props: JSONObject,
  done: Boolean,
): CutoutLockGeometry {
  val density = context.resources.displayMetrics.density
  fun dp(value: Float): Int = (value * density + 0.5f).toInt()
  var screenWidth = context.resources.displayMetrics.widthPixels
  var screenHeight = context.resources.displayMetrics.heightPixels
  var statusInset = 0
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
    // Use the maximum window metrics so the small lock screen activity measures the same display
    // bounds and status bar as the overlay service.
    val metrics = windowManager.maximumWindowMetrics
    screenWidth = metrics.bounds.width()
    screenHeight = metrics.bounds.height()
    statusInset = metrics.windowInsets.getInsets(WindowInsets.Type.statusBars()).top
  }
  val statusId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
  val statusHeight =
    if (statusId > 0) context.resources.getDimensionPixelSize(statusId) else dp(24f)
  val safeTop = max(statusInset, statusHeight) + dp(10f)
  val rowCount = if (done) 1 else overlayRowCount(props)
  val contentTop = dp(14f)
  val lockWidth = min(dp(348f), max(dp(240f), screenWidth - dp(28f)))
  val lockLeft = (screenWidth - lockWidth) / 2
  val lockSummaryHeight = dp(86f)
  val lockCardHeight = max(dp(100f), lockCardHeight(context, rowCount))
  val bottomMargin = dp(126f)
  var lockBottom = screenHeight - bottomMargin
  if (lockBottom - lockCardHeight < safeTop) lockBottom = safeTop + lockCardHeight
  if (lockBottom > screenHeight - dp(12f)) lockBottom = screenHeight - dp(12f)
  val lockSummaryTop = max(safeTop, lockBottom - lockSummaryHeight)
  val lockCardTop = max(safeTop, lockBottom - lockCardHeight)
  return CutoutLockGeometry(
    lockLeft = lockLeft,
    lockWidth = lockWidth,
    lockSummaryHeight = lockSummaryHeight,
    lockSummaryTop = lockSummaryTop,
    lockCardHeight = lockCardHeight,
    lockCardTop = lockCardTop,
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

private fun lockBlend(from: Int, to: Int, fraction: Float): Int {
  val t = fraction.coerceIn(0f, 1f)
  return Color.rgb(
    (Color.red(from) + (Color.red(to) - Color.red(from)) * t).roundToInt(),
    (Color.green(from) + (Color.green(to) - Color.green(from)) * t).roundToInt(),
    (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t).roundToInt(),
  )
}

private fun lockDominantTint(bitmap: Bitmap?): Int {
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

/**
 * Apple-style bottom activity card shown on the lock screen. It has a compact summary
 * (morph 0) and an expanded multi-row card (morph 2) that share one window and morph
 * between the two.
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
  private var avatarTint = 0xFF9B7BFF.toInt()
  private var tintSource: Bitmap? = null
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
    if (avatar !== tintSource) {
      tintSource = avatar
      avatarTint = lockDominantTint(avatar)
    }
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

  private fun lockBase(): Int = lockBlend(avatarTint, 0xFF101014.toInt(), 0.055f)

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

  private fun drawLockCard(canvas: Canvas, g: CutoutLockGeometry, props: JSONObject, width: Float, height: Float) {
    fillPaint.color = lockBase()
    canvas.drawRoundRect(0f, 0f, width, height, dp(24f), dp(24f), fillPaint)
    contentWidth = width
    contentHeight = height
    drawExpandedContent(canvas, g, props)
  }

  private fun drawLockSummary(canvas: Canvas, g: CutoutLockGeometry, props: JSONObject, width: Float, height: Float) {
    fillPaint.color = lockBase()
    canvas.drawRoundRect(0f, 0f, width, height, dp(24f), dp(24f), fillPaint)
    drawLockSummaryContent(canvas, g, props, width, height)
  }

  private fun drawLockSummaryContent(
    canvas: Canvas,
    g: CutoutLockGeometry,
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
    geometry: CutoutLockGeometry,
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
    if (state == LOCK_STATE_CARD && event.keyCode == KeyEvent.KEYCODE_BACK) {
      if (event.action == KeyEvent.ACTION_UP) onToggle()
      return true
    }
    return super.dispatchKeyEvent(event)
  }
}
