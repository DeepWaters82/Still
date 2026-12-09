package io.github.deepwaters82.still

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.text.format.DateFormat
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min

/**
 * Page « Grande horloge » : l'heure sur tout l'écran, numérique ou analogique.
 * Numérique : heures au-dessus des minutes en portrait (comme l'écran de verrouillage),
 * sur une ligne en paysage. Style fin (One UI) ou épais (Android, couleurs en aplats).
 */
class BigClockView(context: Context, bold: Boolean) : ViewGroup(context) {
  private val digits = BigDigits(context, bold)
  private val analog = AnalogClockView(context)
  /** Ce qui se déplace de quelques pixels chaque minute (anti-marquage). */
  val face = FrameLayout(context).apply {
    addView(digits, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    addView(analog, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
  }
  private var swap: ValueAnimator? = null
  private var pad = 0

  init {
    addView(face)
  }

  fun tick() = digits.tick()

  /** Sous le voile noir de nuit : plus rien ne se redessine. */
  fun asleep(on: Boolean) {
    face.visibility = if (on) INVISIBLE else VISIBLE
  }

  /** Une carte de notification passe par-dessus : l'heure s'efface à moitié. */
  fun dim(on: Boolean) {
    face.animate().alpha(if (on) 0.18f else 1f).setDuration(if (on) 700L else 1300L).setInterpolator(Motion.fade).start()
  }

  /** Numérique ↔ analogique, en fondu enchaîné (flou sur Android 12+), comme la petite horloge. */
  fun show(analogOn: Boolean, animate: Boolean) {
    val inView: View = if (analogOn) analog else digits
    val outView: View = if (analogOn) digits else analog
    swap?.let { swap = null; it.cancel() }
    if (!animate) {
      inView.visibility = VISIBLE; inView.alpha = 1f; inView.scaleX = 1f; inView.scaleY = 1f
      outView.visibility = GONE
      blur(inView, 0f); blur(outView, 0f)
      return
    }
    inView.visibility = VISIBLE
    if (inView === digits) digits.tick()
    val outFrom = outView.alpha
    val inFrom = if (inView.alpha < 1f) inView.alpha else 0f
    swap = ValueAnimator.ofFloat(0f, 1f).apply {
      duration = 1600
      interpolator = Motion.fade
      addUpdateListener {
        val t = it.animatedValue as Float
        val o = (t / 0.7f).coerceAtMost(1f)
        val i = ((t - 0.2f) / 0.8f).coerceIn(0f, 1f)
        outView.alpha = outFrom * (1f - o)
        outView.scaleX = 1f + 0.035f * o; outView.scaleY = outView.scaleX
        inView.alpha = inFrom + (1f - inFrom) * i
        inView.scaleX = 0.955f + 0.045f * Motion.bounce.getInterpolation(i); inView.scaleY = inView.scaleX
        blur(outView, 18f * o)
        blur(inView, 18f * (1f - i))
      }
      addListener(object : android.animation.AnimatorListenerAdapter() {
        override fun onAnimationEnd(a: android.animation.Animator) {
          if (swap !== a) return
          outView.visibility = GONE
          outView.scaleX = 1f; outView.scaleY = 1f
          blur(outView, 0f); blur(inView, 0f)
        }
      })
      start()
    }
  }

  private fun blur(v: View, r: Float) {
    if (android.os.Build.VERSION.SDK_INT < 31) return
    v.setRenderEffect(if (r < 0.5f) null else android.graphics.RenderEffect.createBlurEffect(r, r, android.graphics.Shader.TileMode.DECAL))
  }

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val w = MeasureSpec.getSize(widthMeasureSpec)
    val h = MeasureSpec.getSize(heightMeasureSpec)
    setMeasuredDimension(w, h)
    pad = max(dpi(24), (min(w, h) * 0.06f).toInt())
    val cut = rootWindowInsets?.displayCutout
    val fw = w - 2 * pad - (cut?.safeInsetLeft ?: 0) - (cut?.safeInsetRight ?: 0)
    val fh = h - 2 * pad - (cut?.safeInsetTop ?: 0) - (cut?.safeInsetBottom ?: 0)
    face.measure(
      MeasureSpec.makeMeasureSpec(max(fw, 0), MeasureSpec.EXACTLY),
      MeasureSpec.makeMeasureSpec(max(fh, 0), MeasureSpec.EXACTLY),
    )
  }

  override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
    val cut = rootWindowInsets?.displayCutout
    val x = pad + (cut?.safeInsetLeft ?: 0)
    val y = pad + (cut?.safeInsetTop ?: 0)
    face.layout(x, y, x + face.measuredWidth, y + face.measuredHeight)
  }
}

/**
 * Les chiffres de la grande horloge. Au changement de minute, seuls les chiffres qui
 * changent glissent vers le haut en fondu (comme [DigitalClockView]).
 */
private class BigDigits(context: Context, private val bold: Boolean) : View(context) {
  private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    typeface = if (bold) Fonts.clockBold else Fonts.thin
    fontFeatureSettings = "tnum"
  }
  // Style fin : une seule couleur. Épais : heures et minutes de deux tons (Material You si choisi).
  private val colorH = if (bold) Palette.BIG_H else Palette.CLOCK
  private val colorM = if (bold) Palette.BIG_M else Palette.CLOCK
  private var hours = ""
  private var minutes = ""
  private var prevH = ""
  private var prevM = ""
  private var progress = 1f
  private var digitHeight = 0f
  private val bounds = Rect()
  private val stacked get() = height > width * 1.1f

  private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
    duration = 900
    interpolator = Motion.standard
    addUpdateListener { progress = it.animatedValue as Float; invalidate() }
  }

  fun tick() {
    val c = Calendar.getInstance()
    val h24 = c.get(Calendar.HOUR_OF_DAY)
    val h = if (DateFormat.is24HourFormat(context)) "%02d".format(h24)
    else (if (h24 % 12 == 0) 12 else h24 % 12).toString()
    val m = "%02d".format(c.get(Calendar.MINUTE))
    if (h == hours && m == minutes) return
    val lengthChanged = h.length != hours.length
    prevH = hours; prevM = minutes
    hours = h; minutes = m
    if (lengthChanged || prevH.isEmpty() || !isLaidOut) {
      fit()
      progress = 1f
      invalidate()
    } else anim.start()
  }

  override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = fit()

  private fun lines(h: String, m: String) = if (stacked) listOf(h, m) else listOf("$h:$m")

  private fun fit() {
    if (width == 0 || height == 0) return
    paint.textSize = 100f
    val sample = lines(hours.ifEmpty { "00" }, "00").map { it.replace(Regex("\\d"), "0") }
    val w = sample.maxOf { paint.measureText(it) }
    paint.getTextBounds("0", 0, 1, bounds)
    val dh = bounds.height().toFloat()
    val n = sample.size
    val total = n * dh + (n - 1) * dh * GAP
    val size = 100f * min(width * 0.94f / w, height * 0.92f / total)
    paint.textSize = size
    paint.getTextBounds("0", 0, 1, bounds)
    digitHeight = bounds.height().toFloat()
  }

  override fun onDraw(canvas: Canvas) {
    if (hours.isEmpty()) return
    val now = lines(hours, minutes)
    val before = if (prevH.isEmpty()) now else lines(prevH, prevM)
    val n = now.size
    val gap = digitHeight * GAP
    val total = n * digitHeight + (n - 1) * gap
    var baseline = (height - total) / 2f + digitHeight
    val travel = digitHeight * 0.4f
    for (li in now.indices) {
      val text = now[li]
      val old = before.getOrNull(li)?.takeIf { it.length == text.length }
      var x = (width - paint.measureText(text)) / 2f
      val colon = text.indexOf(':')
      for (i in text.indices) {
        val ch = text[i]
        paint.color = when {
          stacked -> if (li == 0) colorH else colorM
          colon < 0 || i < colon -> colorH
          i == colon -> colorM
          else -> colorM
        }
        val base = paint.alpha
        val adv = paint.measureText(ch.toString())
        val o = old?.get(i)
        if (progress < 1f && o != null && o != ch) {
          paint.alpha = (base * (1f - progress)).toInt()
          canvas.drawText(o.toString(), x, baseline - travel * progress, paint)
          paint.alpha = (base * progress).toInt()
          canvas.drawText(ch.toString(), x, baseline + travel * (1f - progress), paint)
          paint.alpha = base
        } else canvas.drawText(ch.toString(), x, baseline, paint)
        x += adv
      }
      baseline += digitHeight + gap
    }
  }

  override fun onDetachedFromWindow() {
    anim.cancel()
    super.onDetachedFromWindow()
  }

  private companion object {
    /** Écart entre les heures et les minutes empilées, en hauteur de chiffre. */
    const val GAP = 0.16f
  }
}
