package io.github.deepwaters82.still

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.text.format.DateFormat
import android.view.View
import java.util.Calendar

/**
 * Heure numérique en très grand, ajustée à la place disponible.
 * Au changement de minute, seuls les chiffres qui changent glissent vers le haut en fondu.
 */
class DigitalClockView(context: Context, private val bold: Boolean = false) : View(context) {
  private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = Palette.CLOCK
    typeface = if (bold) Fonts.clockBold else Fonts.thin
    fontFeatureSettings = "tnum"
  }
  // Épaisse : heures et minutes en deux tons, comme la grande horloge.
  private val colorH = if (bold) Palette.BIG_H else Palette.CLOCK
  private val colorM = if (bold) Palette.BIG_M else Palette.CLOCK
  private var text = ""
  private var prev = ""
  private var progress = 1f
  private var digitHeight = 0f
  private val bounds = Rect()

  /** Aligné à gauche (côte à côte) ou centré (horloge seule). */
  var centered = false
    set(v) { field = v; invalidate() }

  private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
    duration = 900
    interpolator = Motion.standard
    addUpdateListener { progress = it.animatedValue as Float; invalidate() }
  }

  fun tick() {
    val c = Calendar.getInstance()
    val h = c.get(Calendar.HOUR_OF_DAY)
    val m = c.get(Calendar.MINUTE)
    val now = if (DateFormat.is24HourFormat(context)) "%02d:%02d".format(h, m)
    else "%d:%02d".format(if (h % 12 == 0) 12 else h % 12, m)
    if (now == text) return
    prev = text
    text = now
    if (prev.length != text.length || !isLaidOut) {
      if (prev.length != text.length) fit()
      progress = 1f
      invalidate()
    } else anim.start()
  }

  override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = fit()

  private fun fit() {
    if (width == 0 || height == 0) return
    paint.textSize = 100f
    val sample = text.ifEmpty { "00:00" }.replace(Regex("\\d"), "0")
    val w = paint.measureText(sample)
    paint.getTextBounds("0", 0, 1, bounds)
    val h = bounds.height().toFloat()
    val size = 100f * minOf(width * 0.98f / w, height * 0.9f / h)
    paint.textSize = size
    paint.getTextBounds("0", 0, 1, bounds)
    digitHeight = bounds.height().toFloat()
  }

  override fun onDraw(canvas: Canvas) {
    if (text.isEmpty()) return
    val total = paint.measureText(text)
    var x = if (centered) (width - total) / 2f else 0f
    val baseline = height / 2f + digitHeight / 2f
    val travel = digitHeight * 0.45f
    val colon = text.indexOf(':')
    for (i in text.indices) {
      paint.color = if (colon < 0 || i < colon) colorH else colorM
      val baseAlpha = paint.alpha
      val ch = text[i].toString()
      val adv = paint.measureText(ch)
      val old = prev.getOrNull(i)
      if (progress < 1f && old != null && old != text[i]) {
        paint.alpha = (baseAlpha * (1f - progress)).toInt()
        canvas.drawText(old.toString(), x, baseline - travel * progress, paint)
        paint.alpha = (baseAlpha * progress).toInt()
        canvas.drawText(ch, x, baseline + travel * (1f - progress), paint)
        paint.alpha = baseAlpha
      } else canvas.drawText(ch, x, baseline, paint)
      x += adv
    }
  }

  override fun onDetachedFromWindow() {
    anim.cancel()
    super.onDetachedFromWindow()
  }
}
