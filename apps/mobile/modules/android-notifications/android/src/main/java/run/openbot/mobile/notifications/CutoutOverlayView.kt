package run.openbot.mobile.notifications

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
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
)

private const val TEXT_WHITE = -0x1
private const val TEXT_MUTED = -0x47000001
private const val WORKING_TEXT = -0x3c3301
private const val WORKING_BG = 0x526960F1
private const val MESSAGE_TEXT = -0x382401
private const val MESSAGE_BG = 0x47007CF7
private const val WAITING_TEXT = -0x3b9d
private const val WAITING_BG = 0x3DFF9412
private const val DONE_TEXT = -0x911860
private const val DONE_BG = 0x3831CF76
private const val FAILED_TEXT = -0x4b55
private const val FAILED_BG = 0x3DFF453A

private data class OverlayColors(val text: Int, val bg: Int)

private fun colorsFor(mode: String, done: Boolean): OverlayColors =
  when {
    done -> OverlayColors(DONE_TEXT, DONE_BG)
    mode == "message" -> OverlayColors(MESSAGE_TEXT, MESSAGE_BG)
    mode == "question" || mode == "approval" || mode == "takeover" -> OverlayColors(WAITING_TEXT, WAITING_BG)
    mode == "failed" -> OverlayColors(FAILED_TEXT, FAILED_BG)
    else -> OverlayColors(WORKING_TEXT, WORKING_BG)
  }

internal class CutoutOverlayView(
  context: Context,
  private val onToggle: () -> Unit,
  private val onOutside: () -> Unit,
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
  private var expanded = false
  private var done = false
  private var props: JSONObject? = null
  private var avatar: Bitmap? = null
  private var strings = CutoutOverlayStrings()
  private var spinner = false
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
    this.spinner = !done && !expanded && props.optString("mode") == "working"
    invalidate()
  }

  private fun dp(value: Float): Float = value * density

  private fun sp(value: Float): Float = value * scaledDensity

  override fun onDraw(canvas: Canvas) {
    super.onDraw(canvas)
    val geometry = geometry ?: return
    val props = props ?: return
    if (expanded) drawExpanded(canvas, geometry, props) else drawCompact(canvas, geometry, props)
    if (spinner) postInvalidateDelayed(40)
  }

  private fun drawRoundBackground(canvas: Canvas, width: Int, height: Int, radius: Float) {
    fillPaint.color = Color.BLACK
    canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, fillPaint)
  }

  private fun drawCompact(canvas: Canvas, geometry: CutoutOverlayGeometry, props: JSONObject) {
    val pillHeight = geometry.compactHeight.toFloat()
    drawRoundBackground(canvas, geometry.compactWidth, geometry.compactHeight, pillHeight / 2f)
    val slot = dp(24f)
    val slotTop = (pillHeight - slot) / 2f
    val mode = props.optString("mode")
    val rows = props.optJSONArray("rows")
    val workingCount = if (!done && mode == "working" && rows != null) min(rows.length(), 3) else 0
    var drewStack = false
    if (workingCount > 1) {
      val size = dp(18f)
      val step = dp(13f)
      val top = (pillHeight - size) / 2f
      var drawn = 0
      for (index in 0 until workingCount) {
        val item = rows?.optJSONObject(index) ?: continue
        val bitmap = avatarBitmap(item.optString("avatar")) ?: continue
        val left = geometry.stackLeft.toFloat() + step * drawn
        canvas.drawBitmap(bitmap, null, RectF(left, top, left + size, top + size), avatarPaint)
        drawn += 1
      }
      drewStack = drawn > 0
    }
    if (!drewStack) {
      avatar?.let { bitmap ->
        val left = geometry.compactAvatarLeft.toFloat()
        canvas.drawBitmap(bitmap, null, RectF(left, slotTop, left + slot, slotTop + slot), avatarPaint)
      }
    }
    val glyphCenterX = geometry.compactGlyphLeft + slot / 2f
    val glyphCenterY = slotTop + slot / 2f
    if (done) {
      drawBadgeCircle(canvas, glyphCenterX, glyphCenterY, "", colorsFor("", true), true)
      return
    }
    val compact = props.optString("compact")
    val count = compact.toIntOrNull()
    val colors = colorsFor(mode, false)
    when {
      mode == "working" -> drawSpinner(canvas, glyphCenterX, glyphCenterY, colors.text)
      mode == "message" -> drawBadgeCircle(canvas, glyphCenterX, glyphCenterY, (count ?: 1).toString(), colors, false)
      mode == "question" -> drawBadgeCircle(canvas, glyphCenterX, glyphCenterY, "?", colors, false)
      mode == "approval" || mode == "takeover" -> drawBadgeCircle(canvas, glyphCenterX, glyphCenterY, "!", colors, false)
      mode == "failed" -> drawBadgeCircle(canvas, glyphCenterX, glyphCenterY, "!", colors, false)
      else -> drawSpinner(canvas, glyphCenterX, glyphCenterY, colors.text)
    }
  }

  private fun drawBadgeCircle(canvas: Canvas, cx: Float, cy: Float, text: String, colors: OverlayColors, check: Boolean) {
    val radius = dp(10f)
    fillPaint.color = colors.bg
    canvas.drawCircle(cx, cy, radius, fillPaint)
    if (check) {
      strokePaint.color = colors.text
      strokePaint.strokeWidth = dp(2.2f)
      val path = Path().apply {
        moveTo(cx - dp(5f), cy + dp(0.5f))
        lineTo(cx - dp(1.5f), cy + dp(4f))
        lineTo(cx + dp(5.5f), cy - dp(4f))
      }
      canvas.drawPath(path, strokePaint)
      return
    }
    glyphPaint.color = colors.text
    glyphPaint.textAlign = Paint.Align.CENTER
    glyphPaint.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    glyphPaint.textSize = if (text.length > 1) sp(10f) else sp(13f)
    val baseline = cy - (glyphPaint.fontMetrics.ascent + glyphPaint.fontMetrics.descent) / 2f
    canvas.drawText(text, cx, baseline, glyphPaint)
  }

  private fun drawSpinner(canvas: Canvas, cx: Float, cy: Float, color: Int) {
    strokePaint.color = color
    strokePaint.strokeWidth = dp(2f)
    val radius = dp(7.5f)
    val rect = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
    val start = (SystemClock.uptimeMillis() % 1100L) / 1100f * 360f
    canvas.drawArc(rect, start, 270f, false, strokePaint)
  }

  private fun drawExpanded(canvas: Canvas, geometry: CutoutOverlayGeometry, props: JSONObject) {
    drawRoundBackground(canvas, width, height, dp(32f))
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
    val label = if (done) strings.done else props.optString("label")
    val title = props.optString("title").ifBlank { props.optString("appName") }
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
    val contentTop = geometry.expandedContentTop.toFloat()
    val avatarSize = dp(36f)
    val available = height.toFloat() - contentTop - dp(10f)
    val avatarLeft = dp(16f)
    val avatarTop = contentTop + max(0f, (available - avatarSize) / 2f)
    avatar?.let { bitmap ->
      canvas.drawBitmap(bitmap, null, RectF(avatarLeft, avatarTop, avatarLeft + avatarSize, avatarTop + avatarSize), avatarPaint)
    }
    val copyX = avatarLeft + avatarSize + dp(12f)
    val copyWidth = max(0f, width.toFloat() - copyX - dp(16f))
    val top = contentTop + dp(1f)

    namePaint.color = TEXT_WHITE
    namePaint.textSize = sp(14f)
    namePaint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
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
      bodyPaint.textSize = sp(12f)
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
      canvas.translate(copyX, top + dp(21f))
      layout.draw(canvas)
      canvas.restore()
    }
  }

  private fun avatarBitmap(name: String): Bitmap? {
    if (name.isEmpty() || name.contains('/') || name == "..") return null
    if (rowAvatars.containsKey(name)) return rowAvatars[name]
    val file = File(File(context.filesDir, LiveUpdates.AVATAR_FOLDER), name)
    val bitmap = if (file.isFile) NotificationAvatars.decode(file.path) else null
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
    val contentTop = geometry.expandedContentTop.toFloat()
    val badgeWidthValue = drawBadge(canvas, badgeText(props.optString("label")), colors, dp(16f), contentTop)
    val more = cleanText(props.optString("moreLabel"))
    if (more.isNotBlank()) {
      rowDetailPaint.color = TEXT_MUTED
      rowDetailPaint.textSize = sp(11f)
      rowDetailPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
      rowDetailPaint.textAlign = Paint.Align.RIGHT
      canvas.drawText(ellipsize(more, rowDetailPaint, max(0f, width - dp(16f) - dp(16f) - badgeWidthValue - dp(8f))).toString(), width.toFloat() - dp(16f), contentTop + dp(13f), rowDetailPaint)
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
      val textMax = max(0f, width.toFloat() - textX - dp(16f))
      val text = ellipsize(rawText, rowDetailPaint, textMax)
      val detailBaseline = centerY - (rowDetailPaint.fontMetrics.ascent + rowDetailPaint.fontMetrics.descent) / 2f
      canvas.drawText(text, 0, text.length, textX, detailBaseline, rowDetailPaint)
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
