package io.github.deepwaters82.still

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.animation.OvershootInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Cadran analogique épuré : 60 graduations, trois aiguilles.
 * La trotteuse avance d'un cran par seconde et se pose avec un léger rebond ;
 * entre deux crans la vue ne se redessine pas (économe).
 */
class AnalogClockView(context: Context) : View(context) {
  private val minor = stroke((Palette.CLOCK and 0x00FFFFFF) or 0x2E000000)
  private val major = stroke((Palette.CLOCK and 0x00FFFFFF) or 0xB3000000.toInt())
  private val hourHand = stroke(Palette.CLOCK)
  private val minuteHand = stroke(Palette.CLOCK)
  private val secondHand = stroke(Palette.AMBER)
  private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.AMBER }
  private val hole = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.BG }
  private val settle = OvershootInterpolator(2.2f)
  private var running = false

  /** Aligné à gauche (côte à côte) ou centré. */
  var centered = true
    set(v) { field = v; invalidate() }

  private fun stroke(c: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = c
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
  }

  private val ticker = object : Runnable {
    override fun run() {
      if (!running) return
      invalidate()
      val ms = System.currentTimeMillis() % 1000
      if (ms < 360) postOnAnimation(this) else postDelayed(this, 1000 - ms)
    }
  }

  /** Ne tourne que visible et attachée : rien ne se réveille quand l'horloge numérique est affichée. */
  private fun setRunning(on: Boolean) {
    if (on == running) return
    running = on
    removeCallbacks(ticker)
    if (on) post(ticker)
  }

  override fun onVisibilityAggregated(isVisible: Boolean) {
    super.onVisibilityAggregated(isVisible)
    setRunning(isVisible && isAttachedToWindow)
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    setRunning(isShown)
  }

  override fun onDetachedFromWindow() {
    setRunning(false)
    super.onDetachedFromWindow()
  }

  override fun onDraw(canvas: Canvas) {
    val r = min(width, height) / 2f * 0.94f
    if (r <= 0f) return
    val cx = if (centered) width / 2f else r / 0.94f
    val cy = height / 2f

    minor.strokeWidth = r * 0.012f
    major.strokeWidth = r * 0.026f
    for (i in 0 until 60) {
      val a = Math.toRadians(i * 6.0)
      val isMajor = i % 5 == 0
      val inner = if (isMajor) r * 0.86f else r * 0.92f
      line(canvas, cx, cy, a, inner, r * 0.97f, if (isMajor) major else minor)
    }

    val now = System.currentTimeMillis()
    val c = java.util.Calendar.getInstance()
    val h = c.get(java.util.Calendar.HOUR)
    val m = c.get(java.util.Calendar.MINUTE)
    val s = c.get(java.util.Calendar.SECOND)
    val ms = (now % 1000).toFloat()
    val step = settle.getInterpolation(min(ms / 360f, 1f))
    val sec = s - 1 + step

    hourHand.strokeWidth = r * 0.05f
    minuteHand.strokeWidth = r * 0.034f
    secondHand.strokeWidth = r * 0.012f
    line(canvas, cx, cy, Math.toRadians((h + m / 60.0 + s / 3600.0) * 30), -r * 0.06f, r * 0.5f, hourHand)
    line(canvas, cx, cy, Math.toRadians((m + s / 60.0) * 6), -r * 0.06f, r * 0.8f, minuteHand)
    line(canvas, cx, cy, Math.toRadians(sec * 6.0), -r * 0.16f, r * 0.9f, secondHand)
    canvas.drawCircle(cx, cy, r * 0.032f, dot)
    canvas.drawCircle(cx, cy, r * 0.012f, hole)
  }

  private fun line(cv: Canvas, cx: Float, cy: Float, a: Double, from: Float, to: Float, p: Paint) {
    val sx = sin(a).toFloat()
    val cy2 = -cos(a).toFloat()
    cv.drawLine(cx + sx * from, cy + cy2 * from, cx + sx * to, cy + cy2 * to, p)
  }
}
