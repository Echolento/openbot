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

internal data class CutoutOverlayGeometry(
  val compactLeft: Int,
  val pillTop: Int,
  val compactWidth: Int,
  val compactHeight: Int,
  val expandedLeft: Int,
  val expandedWidth: Int,
  val compactAvatarLeft: Int,
  val stackLeft: Int,
  val compactGlyphLeft: Int,
  val compactTouchHeight: Int,
  val expandedContentTop: Int,
  val compactScale: Float = 1f,
)

/** Width and height percentages for the compact over-app island, matching the laptop limits. */
internal data class OverlayAppearance(
  val widthPercent: Int = 100,
  val heightPercent: Int = 100,
) {
  val widthScale: Float
    get() = widthPercent.coerceIn(MIN_WIDTH_PERCENT, MAX_WIDTH_PERCENT) / 100f
  val heightScale: Float
    get() = heightPercent.coerceIn(MIN_HEIGHT_PERCENT, MAX_HEIGHT_PERCENT) / 100f

  companion object {
    const val MIN_WIDTH_PERCENT = 20
    const val MAX_WIDTH_PERCENT = 130
    const val MIN_HEIGHT_PERCENT = 75
    const val MAX_HEIGHT_PERCENT = 125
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

/** Measurements and strings shared by the closed overlay pill and its window layout. */
internal object CompactIsland {
  const val EDGE_PADDING_DP = 10f
  const val PILL_HEIGHT_DP = 28f
  const val AVATAR_DP = 22f
  const val AVATAR_STEP_DP = 16f
  const val AVATAR_GAP_DP = 6f
  const val NAME_TEXT_SP = 12.5f
  const val BADGE_HEIGHT_DP = 19f
  const val BADGE_ICON_DP = 11f
  const val BADGE_ICON_LEFT_DP = 6f
  const val BADGE_GAP_DP = 4f
  const val BADGE_RIGHT_DP = 7f
  const val BADGE_TEXT_SP = 12f
  const val STATUS_ICON_DP = 18f
  const val BADGE_CHROME_DP = BADGE_ICON_LEFT_DP + BADGE_ICON_DP + BADGE_GAP_DP + BADGE_RIGHT_DP

  /** Working and finished states show only a green spinner or tick instead of a text pill. */
  fun iconOnly(mode: String, done: Boolean): Boolean = done || mode.isBlank() || mode == "working"

  fun statusWidth(context: Context, props: JSONObject, strings: CutoutOverlayStrings, done: Boolean): Float =
    if (iconOnly(props.optString("mode"), done)) dp(context, STATUS_ICON_DP)
    else badgeWidth(context, badgeText(props, strings, done))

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

  fun pillHeight(context: Context, cutoutHeightPx: Float): Int =
    max(dp(context, PILL_HEIGHT_DP).roundToInt(), dp(context, 22f).roundToInt())

  fun leadingWidth(context: Context, props: JSONObject): Float {
    val mode = props.optString("mode")
    val rows = props.optJSONArray("rows")
    val count = if (mode == "working" && rows != null) min(rows.length(), 3) else 0
    if (count > 1) {
      return dp(context, AVATAR_DP + (count - 1) * AVATAR_STEP_DP)
    }
    val name = props.optString("agentName").ifBlank { props.optString("title") }
    if (name.isBlank()) return dp(context, AVATAR_DP)
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
      textSize = sp(context, NAME_TEXT_SP)
      typeface = overlaySemibold()
    }
    // There is no competing badge text in the compact pill, so the full agent name fits.
    return dp(context, AVATAR_DP + AVATAR_GAP_DP) + paint.measureText(name)
  }

  fun pillWidth(
    context: Context,
    props: JSONObject,
    strings: CutoutOverlayStrings,
    done: Boolean,
  ): Int {
    val leading = dp(context, EDGE_PADDING_DP) + leadingWidth(context, props)
    val trailing = dp(context, EDGE_PADDING_DP) + statusWidth(context, props, strings, done)
    val minimum = dp(context, 104f)
    return max(minimum, leading + trailing + dp(context, 2f)).roundToInt()
  }
}

internal class CutoutOverlayView(
  context: Context,
  private val onToggle: () -> Unit,
  private val onOutside: () -> Unit,
  private val onAgentTap: (String) -> Unit = {},
  private val onMorph: (left: Int, width: Int, height: Int) -> Unit = { _, _, _ -> },
) : View(context) {
  private data class TapTarget(val left: Float, val top: Float, val right: Float, val bottom: Float, val url: String)

  private val tapTargets = mutableListOf<TapTarget>()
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
  private var expanded = false
  private var done = false
  private var props: JSONObject? = null
  private var avatar: Bitmap? = null
  private var strings = CutoutOverlayStrings()
  private var spinner = false
  private var contentWidth = 0f
  private var contentHeight = 0f
  private var morph = 1f
  private var morphTarget = 1f
  private var animating = false
  private var animator: ValueAnimator? = null
  private var shownExpanded: Boolean? = null
  private val rowAvatars = mutableMapOf<String, Bitmap?>()

  init {
    isFocusable = true
    isFocusableInTouchMode = true
    setWillNotDraw(false)
  }

  fun render(
    geometry: CutoutOverlayGeometry,
    expanded: Boolean,
    done: Boolean,
    props: JSONObject,
    avatar: Bitmap?,
    strings: CutoutOverlayStrings,
  ) {
    this.geometry = geometry
    this.expanded = expanded
    this.done = done
    this.props = props
    this.avatar = avatar
    this.strings = strings
    this.spinner = !done && props.optString("mode") == "working"
    val target = if (expanded) 1f else 0f
    val first = shownExpanded == null
    val changed = shownExpanded != expanded
    shownExpanded = expanded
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

  private fun expandedHeightFor(geometry: CutoutOverlayGeometry, props: JSONObject): Int =
    overlayExpandedHeight(context, geometry, props, done)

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
    animation.duration = 280L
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
    val p = props ?: return
    val expH = expandedHeightFor(g, p)
    val left = lerp(g.compactLeft.toFloat(), g.expandedLeft.toFloat(), morph).roundToInt()
    val width = lerp(g.compactWidth.toFloat(), g.expandedWidth.toFloat(), morph).roundToInt()
    val height = lerp(g.compactTouchHeight.toFloat(), expH.toFloat(), morph).roundToInt()
    onMorph(left, width, height)
  }

  override fun onDetachedFromWindow() {
    cancelMorph()
    super.onDetachedFromWindow()
  }

  private fun lerp(start: Float, stop: Float, fraction: Float): Float = start + (stop - start) * fraction

  private fun smoothstep(edge0: Float, edge1: Float, value: Float): Float {
    val t = ((value - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
  }

  override fun onDraw(canvas: Canvas) {
    super.onDraw(canvas)
    val geometry = geometry ?: return
    val props = props ?: return
    val expH = expandedHeightFor(geometry, props).toFloat()
    val t = morph.coerceIn(0f, 1f)
    if (t <= 0.001f) {
      contentWidth = geometry.compactWidth.toFloat()
      contentHeight = geometry.compactHeight.toFloat()
      drawCompactFrame(canvas, geometry, props)
    } else if (t >= 0.999f) {
      if (expanded || done) {
        contentWidth = geometry.expandedWidth.toFloat()
        contentHeight = expH
        drawExpanded(canvas, geometry, props)
      } else {
        contentWidth = geometry.compactWidth.toFloat()
        contentHeight = geometry.compactHeight.toFloat()
        drawCompactFrame(canvas, geometry, props)
      }
    } else {
      val w = lerp(geometry.compactWidth.toFloat(), geometry.expandedWidth.toFloat(), t)
      val cardH = lerp(geometry.compactHeight.toFloat(), expH, t)
      val radius = lerp(geometry.compactHeight / 2f, dp(32f), t)
      drawRoundBackground(canvas, w.roundToInt(), cardH.roundToInt(), radius)
      val clip = Path().apply { addRoundRect(0f, 0f, w, cardH, radius, radius, Path.Direction.CW) }
      val compactAlpha = 1f - smoothstep(0.15f, 0.6f, t)
      if (compactAlpha > 0.01f) {
        val layer = canvas.saveLayerAlpha(0f, 0f, w, cardH, (compactAlpha * 255f).roundToInt())
        canvas.clipPath(clip)
        canvas.scale(
          w / geometry.compactWidth * geometry.compactScale,
          cardH / geometry.compactHeight * geometry.compactScale,
        )
        contentWidth = geometry.compactWidth.toFloat()
        contentHeight = geometry.compactHeight.toFloat()
        drawCompactContent(
          canvas,
          geometry.compactWidth / geometry.compactScale,
          geometry.compactHeight / geometry.compactScale,
          props,
        )
        canvas.restoreToCount(layer)
      }
      val expandedAlpha = smoothstep(0.35f, 0.85f, t)
      if (expandedAlpha > 0.01f) {
        val layer = canvas.saveLayerAlpha(0f, 0f, w, cardH, (expandedAlpha * 255f).roundToInt())
        canvas.clipPath(clip)
        canvas.scale(w / geometry.expandedWidth, cardH / expH)
        contentWidth = geometry.expandedWidth.toFloat()
        contentHeight = expH
        drawExpanded(canvas, geometry, props)
        canvas.restoreToCount(layer)
      }
    }
    if (spinner) postInvalidateDelayed(40)
  }

  private fun drawRoundBackground(canvas: Canvas, width: Int, height: Int, radius: Float) {
    fillPaint.color = Color.BLACK
    canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, fillPaint)
  }

  private fun drawCompactFrame(canvas: Canvas, geometry: CutoutOverlayGeometry, props: JSONObject) {
    tapTargets.clear()
    drawRoundBackground(canvas, geometry.compactWidth, geometry.compactHeight, geometry.compactHeight / 2f)
    val scale = geometry.compactScale
    canvas.save()
    canvas.scale(scale, scale)
    drawCompactContent(
      canvas,
      geometry.compactWidth / scale,
      geometry.compactHeight / scale,
      props,
    )
    canvas.restore()
  }

  private fun drawCompactContent(canvas: Canvas, pillWidth: Float, pillHeight: Float, props: JSONObject) {
    val centerY = pillHeight / 2f
    val mode = props.optString("mode")
    val rows = props.optJSONArray("rows")
    val workingCount = if (!done && mode == "working" && rows != null) min(rows.length(), 3) else 0
    val left = dp(CompactIsland.EDGE_PADDING_DP)
    var nameLeft: Float? = null
    if (workingCount > 1) {
      val avatarSize = dp(CompactIsland.AVATAR_DP)
      val step = dp(CompactIsland.AVATAR_STEP_DP)
      for (index in 0 until workingCount) {
        val item = rows?.optJSONObject(index) ?: continue
        val bitmap = avatarBitmap(item.optString("avatar")) ?: if (index == 0) avatar else null
        val initial = cleanText(item.optString("name")).trim().take(1).uppercase()
        val cx = left + avatarSize / 2f + step * index
        drawAvatarCircle(canvas, bitmap, cx, centerY, avatarSize, initial)
      }
    } else {
      val avatarSize = dp(CompactIsland.AVATAR_DP)
      val cx = left + avatarSize / 2f
      drawAvatarCircle(canvas, avatar, cx, centerY, avatarSize)
      nameLeft = left + avatarSize + dp(CompactIsland.AVATAR_GAP_DP)
    }

    val colors = colorsFor(mode, done)
    val iconOnly = CompactIsland.iconOnly(mode, done)
    val badgeText = CompactIsland.badgeText(props, strings, done)
    val badgeWidth = CompactIsland.statusWidth(context, props, strings, done)
    val badgeLeft = pillWidth - dp(CompactIsland.EDGE_PADDING_DP) - badgeWidth
    val iconSize = dp(CompactIsland.BADGE_ICON_DP)
    if (iconOnly) {
      val iconCx = badgeLeft + badgeWidth / 2f
      if (done) {
        drawCheckIcon(canvas, iconCx, centerY, dp(15f), colors.text)
      } else {
        drawCompactSpinner(canvas, iconCx, centerY, colors)
      }
    } else {
      val badgeHeight = dp(CompactIsland.BADGE_HEIGHT_DP)
      val badgeTop = (pillHeight - badgeHeight) / 2f
      fillPaint.color = colors.bg
      canvas.drawRoundRect(
        badgeLeft,
        badgeTop,
        badgeLeft + badgeWidth,
        badgeTop + badgeHeight,
        badgeHeight / 2f,
        badgeHeight / 2f,
        fillPaint,
      )
      val iconCx = badgeLeft + dp(CompactIsland.BADGE_ICON_LEFT_DP) + iconSize / 2f
      when (mode) {
        "working" -> drawCompactSpinner(canvas, iconCx, centerY, colors)
        "message" -> drawMessageIcon(canvas, iconCx, centerY, iconSize, colors.text, question = false)
        "question" -> drawMessageIcon(canvas, iconCx, centerY, iconSize, colors.text, question = true)
        "approval" -> drawCheckIcon(canvas, iconCx, centerY, iconSize, colors.text)
        "takeover" -> drawMonitorIcon(canvas, iconCx, centerY, iconSize, colors.text)
        "failed" -> drawOctagonXIcon(canvas, iconCx, centerY, iconSize, colors.text)
        else -> drawCompactSpinner(canvas, iconCx, centerY, colors)
      }
      badgePaint.color = colors.text
      badgePaint.textSize = sp(CompactIsland.BADGE_TEXT_SP)
      badgePaint.typeface = overlaySemibold()
      badgePaint.textAlign = Paint.Align.LEFT
      val textX = badgeLeft + dp(CompactIsland.BADGE_ICON_LEFT_DP + CompactIsland.BADGE_ICON_DP + CompactIsland.BADGE_GAP_DP)
      val textBaseline = centerY - (badgePaint.fontMetrics.ascent + badgePaint.fontMetrics.descent) / 2f
      canvas.drawText(badgeText, textX, textBaseline, badgePaint)
    }

    val name = props.optString("agentName").ifBlank { props.optString("title") }
    if (nameLeft != null && name.isNotBlank()) {
      namePaint.color = TEXT_WHITE
      namePaint.textSize = sp(CompactIsland.NAME_TEXT_SP)
      namePaint.typeface = overlaySemibold()
      namePaint.textAlign = Paint.Align.LEFT
      // Only clip if the name would run into the status icon; otherwise show every letter.
      val maxWidth = max(0f, badgeLeft - nameLeft - dp(4f))
      val nameText = ellipsize(name, namePaint, maxWidth)
      val nameBaseline = centerY - (namePaint.fontMetrics.ascent + namePaint.fontMetrics.descent) / 2f
      canvas.drawText(nameText, 0, nameText.length, nameLeft, nameBaseline, namePaint)
    }
  }

  private fun drawAvatarCircle(canvas: Canvas, bitmap: Bitmap?, cx: Float, cy: Float, size: Float, initial: String = "") {
    val radius = size / 2f
    fillPaint.color = Color.BLACK
    canvas.drawCircle(cx, cy, radius, fillPaint)
    if (bitmap == null) {
      fillPaint.color = 0xFF2A2A2E.toInt()
      canvas.drawCircle(cx, cy, max(0f, radius - dp(1f)), fillPaint)
      if (initial.isNotBlank()) {
        rowPaint.color = TEXT_WHITE
        rowPaint.textSize = sp(10f)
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

  private fun drawCompactSpinner(canvas: Canvas, cx: Float, cy: Float, colors: OverlayColors) {
    val radius = dp(6f)
    val rect = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
    strokePaint.strokeWidth = dp(1.8f)
    strokePaint.color = Color.argb(70, Color.red(colors.text), Color.green(colors.text), Color.blue(colors.text))
    canvas.drawCircle(cx, cy, radius, strokePaint)
    strokePaint.color = colors.text
    val start = (SystemClock.uptimeMillis() % 900L) / 900f * 360f
    canvas.drawArc(rect, start, 250f, false, strokePaint)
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

  private fun drawExpanded(canvas: Canvas, geometry: CutoutOverlayGeometry, props: JSONObject) {
    tapTargets.clear()
    drawRoundBackground(canvas, contentWidth.roundToInt(), contentHeight.roundToInt(), dp(32f))
    val mode = props.optString("mode")
    val rows = props.optJSONArray("rows") ?: JSONArray()
    val agents = props.optJSONArray("agents") ?: JSONArray()
    when {
      done -> drawSingleTarget(props)
      mode == "working" && rows.length() > 1 -> drawRows(canvas, geometry, props, rows, agents = false)
      mode == "message" && agents.length() > 1 -> drawRows(canvas, geometry, props, agents, agents = true)
      else -> drawSingleTarget(props)
    }
    when {
      done -> drawSingle(canvas, geometry, props)
      mode == "working" && rows.length() > 1 -> Unit
      mode == "message" && agents.length() > 1 -> Unit
      else -> drawSingle(canvas, geometry, props)
    }
  }

  private fun drawSingleTarget(props: JSONObject) {
    val url = props.optString("tapUrl")
    if (url.isNotBlank()) tapTargets += TapTarget(0f, 0f, contentWidth, contentHeight, url)
  }

  private fun badgeText(value: String): String = cleanText(value)

  private fun badgeWidth(text: String): Float {
    if (text.isBlank()) return 0f
    badgePaint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    badgePaint.textSize = sp(11f)
    return badgePaint.measureText(text) + dp(14f)
  }

  private fun drawBadge(
    canvas: Canvas,
    text: String,
    colors: OverlayColors,
    x: Float,
    top: Float,
    textSizeSp: Float = 11f,
  ): Float {
    if (text.isBlank()) return 0f
    val height = dp(18f)
    badgePaint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    badgePaint.textSize = sp(textSizeSp)
    val width = badgePaint.measureText(text) + dp(14f)
    fillPaint.color = colors.bg
    canvas.drawRoundRect(x, top, x + width, top + height, height / 2f, height / 2f, fillPaint)
    badgePaint.color = colors.text
    val baseline = top + height / 2f - (badgePaint.fontMetrics.ascent + badgePaint.fontMetrics.descent) / 2f
    canvas.drawText(text, x + dp(7f), baseline, badgePaint)
    return width
  }

  private fun ellipsize(text: String, paint: TextPaint, maxWidth: Float): CharSequence {
    if (maxWidth <= 0f) return ""
    return TextUtils.ellipsize(text, paint, maxWidth, TextUtils.TruncateAt.END)
  }

  private fun drawSingle(canvas: Canvas, geometry: CutoutOverlayGeometry, props: JSONObject) {
    val mode = props.optString("mode")
    val colors = colorsFor(mode, done)
    val title = props.optString("title").ifBlank { props.optString("agentName") }.ifBlank { props.optString("appName") }
    val contentTop = geometry.expandedContentTop.toFloat()
    val avatarSize = dp(36f)
    val available = contentHeight - contentTop - dp(10f)
    val avatarLeft = dp(16f)
    val avatarTop = contentTop + max(0f, (available - avatarSize) / 2f)
    avatar?.let { bitmap ->
      canvas.drawBitmap(bitmap, null, RectF(avatarLeft, avatarTop, avatarLeft + avatarSize, avatarTop + avatarSize), avatarPaint)
    }
    val centerY = avatarTop + avatarSize / 2f
    val copyX = avatarLeft + avatarSize + dp(12f)
    val copyWidth = max(0f, contentWidth - copyX - dp(16f))
    val iconOnly = CompactIsland.iconOnly(mode, done)
    val label = badgeText(if (done) strings.done else props.optString("label"))
    val trailingWidth = if (iconOnly) dp(20f) else badgeWidth(label)
    val nameMax = max(0f, copyWidth - trailingWidth - dp(8f))

    namePaint.color = TEXT_WHITE
    namePaint.textSize = sp(14f)
    namePaint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    namePaint.textAlign = Paint.Align.LEFT
    val name = ellipsize(title, namePaint, nameMax)
    val baseline = centerY - (namePaint.fontMetrics.ascent + namePaint.fontMetrics.descent) / 2f
    canvas.drawText(name, 0, name.length, copyX, baseline, namePaint)

    val iconCx = copyX + copyWidth - trailingWidth / 2f
    if (iconOnly) {
      if (done) drawCheckIcon(canvas, iconCx, centerY, dp(15f), colors.text)
      else drawCompactSpinner(canvas, iconCx, centerY, colors)
    } else {
      drawBadge(canvas, label, colors, copyX + copyWidth - trailingWidth, centerY - dp(9f))
    }
  }

  private fun avatarBitmap(name: String): Bitmap? {
    if (name.isEmpty() || name.contains('/') || name == "..") return null
    if (rowAvatars.containsKey(name)) return rowAvatars[name]
    val file = File(File(context.filesDir, LiveUpdates.AVATAR_FOLDER), name)
    val bitmap = if (file.isFile) trimAvatarToSquare(NotificationAvatars.decode(file.path)) else null
    if (bitmap != null) rowAvatars[name] = bitmap
    return bitmap
  }

  /** Laptop-style working list: stacked faces, then each agent's name above its task. */
  private fun drawWorkingRows(
    canvas: Canvas,
    geometry: CutoutOverlayGeometry,
    props: JSONObject,
    rows: JSONArray,
  ) {
    val contentTop = geometry.expandedContentTop.toFloat()
    val count = min(rows.length(), 3)
    val rowHeight = dp(32f)
    val avatarSize = dp(26f)
    val avatarLeft = dp(14f)
    val nameX = avatarLeft + avatarSize + dp(10f)
    val copyMax = max(0f, contentWidth - nameX - dp(16f))
    var rowTop = contentTop + dp(4f)
    for (index in 0 until count) {
      val item = rows.optJSONObject(index) ?: continue
      val name = cleanText(item.optString("name"))
      val task = cleanText(item.optString("text"))
      val bitmap = avatarBitmap(item.optString("avatar")) ?: if (index == 0) avatar else null
      val initial = name.trim().take(1).uppercase()
      val centerY = rowTop + rowHeight / 2f
      drawAvatarCircle(canvas, bitmap, avatarLeft + avatarSize / 2f, centerY, avatarSize, initial)

      rowPaint.color = TEXT_WHITE
      rowPaint.textSize = sp(12.5f)
      rowPaint.typeface = overlaySemibold()
      rowPaint.textAlign = Paint.Align.LEFT
      val nameText = ellipsize(name, rowPaint, copyMax)
      canvas.drawText(nameText, 0, nameText.length, nameX, rowTop + dp(13.5f), rowPaint)

      rowDetailPaint.color = TEXT_MUTED
      rowDetailPaint.textSize = sp(11f)
      rowDetailPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
      rowDetailPaint.textAlign = Paint.Align.LEFT
      val taskText = ellipsize(task, rowDetailPaint, copyMax)
      canvas.drawText(taskText, 0, taskText.length, nameX, rowTop + dp(26f), rowDetailPaint)

      val rowUrl = item.optString("url").ifBlank { props.optString("tapUrl") }
      if (rowUrl.isNotBlank()) {
        tapTargets += TapTarget(0f, rowTop - dp(1f), contentWidth, rowTop + rowHeight - dp(1f), rowUrl)
      }
      rowTop += rowHeight
    }
  }

  private fun drawRows(
    canvas: Canvas,
    geometry: CutoutOverlayGeometry,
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
    val contentTop = geometry.expandedContentTop.toFloat()
    val badgeWidthValue = drawBadge(canvas, badgeText(props.optString("label")), colors, dp(16f), contentTop)
    val listUrl = props.optString("listUrl")
    if (listUrl.isNotBlank()) tapTargets += TapTarget(0f, 0f, contentWidth, contentTop + dp(24f), listUrl)
    val more = cleanText(props.optString("moreLabel"))
    if (more.isNotBlank()) {
      rowDetailPaint.color = TEXT_MUTED
      rowDetailPaint.textSize = sp(11f)
      rowDetailPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
      rowDetailPaint.textAlign = Paint.Align.RIGHT
      canvas.drawText(ellipsize(more, rowDetailPaint, max(0f, contentWidth - dp(16f) - dp(16f) - badgeWidthValue - dp(8f))).toString(), contentWidth - dp(16f), contentTop + dp(13f), rowDetailPaint)
      rowDetailPaint.textAlign = Paint.Align.LEFT
    }
    val count = min(rows.length(), 3)
    var rowTop = contentTop + dp(24f)
    for (index in 0 until count) {
      val item = rows.optJSONObject(index) ?: continue
      val centerY = rowTop + dp(10f)
      val rowAvatar = avatarBitmap(item.optString("avatar"))
      val nameX: Float
      if (rowAvatar != null) {
        val size = dp(18f)
        val left = dp(13f)
        canvas.drawBitmap(rowAvatar, null, RectF(left, centerY - size / 2f, left + size, centerY + size / 2f), avatarPaint)
        nameX = dp(36f)
      } else {
        fillPaint.color = colors.text
        canvas.drawCircle(dp(22f), centerY, dp(3.5f), fillPaint)
        nameX = dp(32f)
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
      rowPaint.textSize = sp(12f)
      rowPaint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
      val nameMax = dp(96f)
      val name = ellipsize(rawName, rowPaint, nameMax)
      val nameBaseline = centerY - (rowPaint.fontMetrics.ascent + rowPaint.fontMetrics.descent) / 2f
      canvas.drawText(name, 0, name.length, nameX, nameBaseline, rowPaint)
      val nameWidth = min(rowPaint.measureText(name, 0, name.length), nameMax)

      rowDetailPaint.color = TEXT_MUTED
      rowDetailPaint.textSize = sp(11f)
      rowDetailPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
      val textX = nameX + nameWidth + dp(6f)
      val textMax = max(0f, contentWidth - textX - dp(16f))
      val text = ellipsize(rawText, rowDetailPaint, textMax)
      val detailBaseline = centerY - (rowDetailPaint.fontMetrics.ascent + rowDetailPaint.fontMetrics.descent) / 2f
      canvas.drawText(text, 0, text.length, textX, detailBaseline, rowDetailPaint)
      val rowUrl = item.optString("url").ifBlank { props.optString("tapUrl") }
      if (rowUrl.isNotBlank()) {
        tapTargets += TapTarget(0f, rowTop - dp(1f), contentWidth, rowTop + dp(21f), rowUrl)
      }
      rowTop += dp(22f)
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
        if (expanded) onOutside()
        return true
      }
      MotionEvent.ACTION_DOWN -> return true
      MotionEvent.ACTION_UP -> {
        if (expanded) {
          val hit =
            tapTargets.firstOrNull {
              it.url.isNotBlank() &&
                event.x >= it.left && event.x <= it.right && event.y >= it.top && event.y <= it.bottom
            }
          if (hit != null) {
            performClick()
            onAgentTap(hit.url)
            return true
          }
        }
        onToggle()
        return true
      }
    }
    return super.onTouchEvent(event)
  }

  override fun dispatchKeyEvent(event: KeyEvent): Boolean {
    if (expanded && event.keyCode == KeyEvent.KEYCODE_BACK) {
      if (event.action == KeyEvent.ACTION_UP) onToggle()
      return true
    }
    return super.dispatchKeyEvent(event)
  }
}

/**
 * Crops the transparent padding around a mascot picture so the visible character fills
 * the avatar circle or card slot instead of sitting tiny in the middle of it.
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
