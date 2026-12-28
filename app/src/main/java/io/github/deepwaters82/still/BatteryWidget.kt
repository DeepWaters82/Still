package io.github.deepwaters82.still

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.BatteryManager
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.ceil

/**
 * Batterie dessinée comme une vraie pile ([Prefs.BATTERY_PILL], [Prefs.BATTERY_HORIZONTAL],
 * [Prefs.BATTERY_VERTICAL], [Prefs.BATTERY_NOTHING]) + pourcentage + temps restant avant la charge complète.
 */
/** [compact] : petite pile discrète (et le pourcentage, sauf pour la pilule), à côté de l'heure quand la photo occupe tout l'écran. */
class BatteryWidget(
  context: Context,
  private val style: Int,
  private val compact: Boolean = false,
) : LinearLayout(context) {
  private val icon = BatteryIcon(context, style, compact)
  /** Pilule et Nothing : le pourcentage est écrit dans la pile. */
  private val digitsInside get() = style == Prefs.BATTERY_PILL || style == Prefs.BATTERY_NOTHING
  private val level = TextView(context).apply {
    setTextColor(Palette.TEXT)
    textSize = if (compact) 15f else 17f
    typeface = if (compact) Fonts.light else Fonts.regular
    fontFeatureSettings = "tnum"
    if (compact) setShadowLayer(dp(10f), 0f, dp(1f), 0x99000000.toInt())
  }
  private val detail = TextView(context).apply {
    setTextColor(Palette.TEXT_2)
    textSize = if (digitsInside) 15f else 14f
    typeface = Fonts.regular
    fontFeatureSettings = "tnum"
  }
  private val bm = context.getSystemService(BatteryManager::class.java)
  private val receiver = object : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) = update(i)
  }

  init {
    orientation = HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    val k = if (compact) 0.62f else 1f
    fun px(v: Int) = (dpi(v) * k).toInt()
    val size = when (style) {
      Prefs.BATTERY_HORIZONTAL -> LayoutParams(px(44), px(22))
      Prefs.BATTERY_VERTICAL -> LayoutParams(px(22), px(40))
      // Proportions de Nothing OS : 22 × 11,6 (corps, espace et borne).
      Prefs.BATTERY_NOTHING -> LayoutParams(px(51), px(27))
      else -> LayoutParams(px(56), px(27))
    }
    addView(icon, size)
    val texts = LinearLayout(context).apply {
      orientation = VERTICAL
      // Pilule : le chiffre est dans la pile, seul le détail reste à côté.
      if (!digitsInside) addView(level)
      if (!compact) addView(detail)
    }
    if (texts.childCount > 0) addView(texts, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
      marginStart = dpi(if (compact) 6 else 12)
    })
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let(::update)
  }

  override fun onDetachedFromWindow() {
    runCatching { context.unregisterReceiver(receiver) }
    super.onDetachedFromWindow()
  }

  /** Le temps restant évolue sans diffusion système : relu à chaque minute. */
  fun refresh() {
    context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let(::update)
  }

  private fun update(i: Intent) {
    val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
    val pct = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / scale
    val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
    val full = status == BatteryManager.BATTERY_STATUS_FULL || (plugged && pct >= 100)
    // Branché mais à l'arrêt : limite de protection (85 %, 80 %…) ou charge différée.
    // 0.7.8 : seulement si ça dure. Un Pixel annonce parfois « ne charge pas » quelques instants
    // (port USB d'ordinateur trop faible, chargeur qui renégocie) : « Charge en pause » s'affichait
    // sans raison visible. Relu à chaque minute (refresh) : l'état apparaît en 1,5 à 2,5 min.
    val rawPaused = plugged && !full && status == BatteryManager.BATTERY_STATUS_NOT_CHARGING
    val now = android.os.SystemClock.elapsedRealtime()
    if (!rawPaused) pausedSince = 0L else if (pausedSince == 0L) pausedSince = now
    // Raison donnée par Android (extra « android.os.extra.CHARGING_STATUS », Android 15+) :
    // 1 normale, 2 trop froid, 3 trop chaud, 4 longue durée (Pixel : « Limiter à 80 % »),
    // 5 adaptative (Pixel : 80 % jusqu'avant le réveil). Relevé sur le Pixel 10a : le réglage
    // `charge_optimization_mode` n'est pas lisible par une appli, seul cet état l'est.
    val held = if (plugged && !full) i.getIntExtra("android.os.extra.CHARGING_STATUS", 0) else 0
    // Pause expliquée par Android : montrée tout de suite ; sinon, seulement si elle dure.
    val paused = rawPaused && (held in 2..5 || now - pausedSince >= PAUSE_AFTER_MS)
    val charging = !paused && (plugged || status == BatteryManager.BATTERY_STATUS_CHARGING)
    val remaining = if (charging && !full) bm?.computeChargeTimeRemaining() ?: -1L else -1L
    // Limite de charge choisie (protection de la batterie) : on vise elle, pas 100 %.
    // Samsung : son seuil (85 % ou choisi) ; Pixel : toujours 80 %, connu seulement par l'état 4.
    val limit = if (plugged && !full) ChargeLimit.percent(context) ?: (if (held == 4) 80 else null) else null

    level.setTextSoft("$pct %")
    detail.setTextSoft(when {
      full -> "Chargée"
      // Ces états sont annoncés aussi pendant que la batterie charge encore (relevé : état 4 dès
      // 78 %) : la raison n'est montrée qu'à l'arrêt, sinon elle cachait le temps restant (0.8.1).
      paused && held == 5 -> "Charge adaptative"
      paused && (held == 2 || held == 3) -> "En pause (température)"
      paused && held == 4 -> "Limitée à $limit %"
      paused && limit != null && pct >= limit - 1 -> "Limitée à $limit %"
      paused -> "Charge en pause"
      limit != null && pct >= limit -> "Limitée à $limit %"
      // Samsung compte déjà le temps jusqu'à la limite (relevé : 5 points en 615 s à 80 %).
      remaining > 0 && limit != null -> "$limit % dans ${duration(remaining)}"
      remaining > 0 -> "Pleine dans ${duration(remaining)}"
      charging && held == 5 -> "Charge adaptative"
      charging -> "En charge"
      else -> "Sur batterie"
    })
    icon.set(pct, charging && !full, paused, full)
  }

  /** Début de l'arrêt de charge annoncé par Android (0 : en charge ou débranché). */
  private var pausedSince = 0L

  private fun duration(ms: Long): String {
    val mins = ceil(ms / 60_000.0).toInt()
    val h = mins / 60
    val m = mins % 60
    return if (h > 0) "$h h ${"%02d".format(m)}" else "$m min"
  }

  /** La pile elle-même : niveau animé, éclair qui respire pendant la charge. */
  private class BatteryIcon(context: Context, private val style: Int, private val compact: Boolean) : View(context) {
    private val d = context.resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f * d }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      typeface = Typeface.create(Typeface.DEFAULT, 600, false)
      fontFeatureSettings = "tnum"
      letterSpacing = -0.03f
      textAlign = Paint.Align.LEFT
    }
    private val glyph = Path()
    private val body = RectF()
    private val inner = RectF()
    private val nub = RectF()
    private val filled = RectF()
    private var pct = 0
    private var shown = 0f
    private var charging = false
    private var paused = false
    private var full = false
    private var glow = 1f
    private var levelAnim: ValueAnimator? = null
    init {
      // Sur la photo : une ombre douce pour rester lisible sans fond.
      if (compact && style != Prefs.BATTERY_NOTHING) for (p in listOf(track, outline, fill, ink, text)) p.setShadowLayer(3f * d, 0f, 0.5f * d, 0x66000000)
    }
    // Respiration lente (5,2 s par cycle) à 12 images par seconde : douce à l'œil, presque rien à dessiner.
    private val breathe = SlowTicker(this, 12) {
      val t = (android.os.SystemClock.uptimeMillis() % 5200L) / 5200f
      glow = 0.75f + 0.25f * kotlin.math.cos(t * 2f * Math.PI.toFloat())
      invalidate()
    }
    fun set(level: Int, isCharging: Boolean, isPaused: Boolean, isFull: Boolean) {
      pct = level
      charging = isCharging
      paused = isPaused
      full = isFull
      val color = when {
        isCharging -> Palette.GREEN
        level <= 20 -> Palette.RED
        else -> Palette.TEXT
      }
      fill.color = color
      track.color = (Palette.TEXT and 0x00FFFFFF) or (if (style == Prefs.BATTERY_PILL) 0x4D000000 else 0x33000000)
      outline.color = (Palette.TEXT and 0x00FFFFFF) or 0x8C000000.toInt()
      levelAnim?.cancel()
      levelAnim = ValueAnimator.ofFloat(shown, level / 100f).apply {
        duration = 1600
        interpolator = Motion.bounceSoft
        addUpdateListener { shown = it.animatedValue as Float; invalidate() }
        start()
      }
      if (isCharging && breathes && isAttachedToWindow && !breathe.isRunning) breathe.start()
      if (!isCharging) { breathe.stop(); glow = 1f }
      invalidate()
    }

    override fun onAttachedToWindow() {
      super.onAttachedToWindow()
      if (charging && breathes) breathe.start()
    }

    override fun onDetachedFromWindow() {
      breathe.stop()
      levelAnim?.cancel()
      super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
      when (style) {
        Prefs.BATTERY_HORIZONTAL -> drawOutlined(canvas, vertical = false)
        Prefs.BATTERY_VERTICAL -> drawOutlined(canvas, vertical = true)
        Prefs.BATTERY_NOTHING -> drawNothing(canvas)
        else -> drawPill(canvas)
      }
    }

    /** Pilule et Nothing restent fixes, comme les icônes du système ; les autres piles respirent. */
    private val breathes get() = style == Prefs.BATTERY_HORIZONTAL || style == Prefs.BATTERY_VERTICAL

    private fun fillAlpha() = if (charging) (255 * (0.72f + 0.28f * glow)).toInt() else 255

    /**
     * « Pilule », copiée sur la batterie de la barre d'état de One UI (relevée sur un Galaxy S23) :
     * pilule entièrement arrondie, sans borne ; partie pleine claire, partie vide plus sombre ;
     * chiffre sombre partout, éclair (ou bouclier) devant le chiffre. Icône fixe, sans pulsation.
     */
    private fun drawPill(c: Canvas) {
      val w = width.toFloat()
      val h = height.toFloat()
      body.set(0f, 0f, w, h)
      val r = h / 2f
      val light = if (pct <= 15 && !charging) Palette.RED else Palette.TEXT
      track.color = Palette.blend(light, 0xFF000000.toInt(), 0.42f)
      fill.color = light
      c.drawRoundRect(body, r, r, track)
      filled.set(0f, 0f, w * shown, h)
      c.save()
      c.clipRect(filled)
      c.drawRoundRect(body, r, r, fill)
      c.restore()

      text.textSize = h * 0.62f
      val label = pct.toString()
      val tw = text.measureText(label)
      val gs = h * 0.6f
      val hasGlyph = charging || paused
      val gGap = 0.8f * d
      val gw = gs * 0.62f
      val total = tw + if (hasGlyph) gw + gGap else 0f
      val x0 = body.centerX() - total / 2f
      val fm = text.fontMetrics
      val base = body.centerY() - (fm.ascent + fm.descent) / 2f
      val ink2 = 0xD9000000.toInt()
      text.color = ink2
      if (hasGlyph) {
        glyph(x0 + gw / 2f, body.centerY(), gs)
        ink.color = ink2
        c.drawPath(glyph, ink)
      }
      c.drawText(label, x0 + if (hasGlyph) gw + gGap else 0f, base, text)
    }

    /** Pile classique : contour, borne, remplissage intérieur, éclair au centre. */
    private fun drawOutlined(c: Canvas, vertical: Boolean) {
      val w = width.toFloat()
      val h = height.toFloat()
      val sw = outline.strokeWidth
      val nubT = 2.5f * d
      if (vertical) {
        body.set(sw / 2, nubT + 1f * d + sw / 2, w - sw / 2, h - sw / 2)
        nub.set(w * 0.32f, 0f, w * 0.68f, nubT + 1f * d)
      } else {
        body.set(sw / 2, sw / 2, w - nubT - 1f * d - sw / 2, h - sw / 2)
        nub.set(w - nubT, h * 0.32f, w, h * 0.68f)
      }
      val r = (if (vertical) body.width() else body.height()) * 0.26f
      c.drawRoundRect(body, r, r, outline)
      c.drawRoundRect(nub, nubT / 2, nubT / 2, if (shown >= 0.995f) fill else track)
      val gap = sw / 2 + 1.6f * d
      inner.set(body.left + gap, body.top + gap, body.right - gap, body.bottom - gap)
      filled.set(inner)
      if (vertical) filled.top = inner.bottom - inner.height() * shown
      else filled.right = inner.left + inner.width() * shown
      fill.alpha = fillAlpha()
      val ir = (r - gap).coerceAtLeast(1.5f * d)
      c.save()
      c.clipRect(filled)
      c.drawRoundRect(inner, ir, ir, fill)
      c.restore()
      fill.alpha = 255

      if (charging || paused) {
        glyph(inner.centerX(), inner.centerY(), minOf(inner.width(), inner.height()) * if (vertical) 0.62f else 0.78f)
        for (onFill in booleanArrayOf(false, true)) {
          c.save()
          if (onFill) c.clipRect(filled) else c.clipOutRect(filled)
          ink.color = if (onFill) 0xE6000000.toInt() else Palette.TEXT
          if (charging) ink.alpha = (ink.alpha * (0.55f + 0.45f * glow)).toInt()
          c.drawPath(glyph, ink)
          c.restore()
        }
      }
    }

    // --- Style « Nothing » ---------------------------------------------------------------------
    private val nShape = Path()
    private val nMark = Path()
    private val nRect = RectF()
    private val nPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val nInk = Paint(Paint.ANTI_ALIAS_FLAG)
    private val nText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      typeface = Fonts.robotoMedium
      textAlign = Paint.Align.LEFT
      // Chiffres proportionnels : le « 1 » est étroit, comme dans la barre d'état.
      fontFeatureSettings = "pnum"
    }
    private val nBounds = android.graphics.Rect()
    private val clear = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)

    /**
     * « Nothing » : la batterie de la barre d'état de Nothing OS 4 (Android 16), relevée sur un
     * Nothing Phone. Unité v : 1/11,6 de la hauteur du corps.
     * - corps arrondi 20 × 11,6 (rayon 3), borne séparée 1 × 4,4 à 1 de distance ;
     * - fond blanc à 50 % ; niveau mesuré sur toute la largeur (corps, espace et borne : 22),
     *   si bien que la borne ne blanchit qu'à la toute fin ;
     * - blanc sur batterie, rouge Nothing (#D71921) à 20 % et moins, vert (#1DB159) en charge ;
     * - chiffres en Roboto Medium, hauts de 61 % du corps : évidés dans le blanc (on voit ce qu'il
     *   y a derrière), noirs ailleurs ; en charge, ils se décalent à gauche et un éclair arrondi
     *   prend la droite ; pleine et branchée : une prise évidée, sans chiffres.
     */
    private fun drawNothing(c: Canvas) {
      val v = minOf(width / 22f, height / 11.6f)
      val ox = (width - 22f * v) / 2f
      val oy = (height - 11.6f * v) / 2f
      val color = when {
        charging || paused -> 0xFF1DB159.toInt()
        pct <= 20 && !full -> 0xFFD71921.toInt()
        else -> 0xFFFFFFFF.toInt()
      }
      // Dans le blanc, les signes sont évidés ; sur les couleurs (et sur le fond), ils sont noirs.
      val cutOut = color == 0xFFFFFFFF.toInt()
      c.save()
      c.translate(ox, oy)
      val layer = c.saveLayer(0f, 0f, 22f * v, 11.6f * v, null)
      nShape.reset()
      nRect.set(0f, 0f, 20f * v, 11.6f * v)
      nShape.addRoundRect(nRect, 3f * v, 3f * v, Path.Direction.CW)
      nRect.set(21f * v, 3.6f * v, 22f * v, 8f * v)
      val nr = 0.6f * v
      nShape.addRoundRect(nRect, floatArrayOf(0f, 0f, nr, nr, nr, nr, 0f, 0f), Path.Direction.CW)
      val edge = if (full) 22f * v else shown * 22f * v
      if (!full) {
        nPaint.color = 0x80FFFFFF.toInt()
        c.drawPath(nShape, nPaint)
      }
      nPaint.color = color
      c.save()
      c.clipRect(0f, 0f, edge, 11.6f * v)
      c.drawPath(nShape, nPaint)
      c.restore()

      // Signes : chiffres (texte) et éclair, prise ou pause (tracés).
      nMark.reset()
      var label: String? = null
      var lx = 0f
      var base = 0f
      if (full) {
        plug(nMark, 10f * v, 5.8f * v, 0.94f * v)
      } else {
        label = pct.toString()
        nText.textSize = 10.1f * v
        nText.getTextBounds("8", 0, 1, nBounds)
        val cx = if (charging || paused) 7.7f * v else 10f * v
        lx = cx - nText.measureText(label) / 2f
        base = 5.55f * v + nBounds.height() / 2f
        if (charging) bolt(nMark, 18.8f * v, 5.8f * v, v)
        else if (paused) pause(nMark, 18.8f * v, 5.8f * v, v)
      }
      for (onFill in booleanArrayOf(false, true)) {
        c.save()
        if (onFill) c.clipRect(0f, 0f, edge, 11.6f * v) else c.clipOutRect(0f, 0f, edge, 11.6f * v)
        val mode = if (onFill && cutOut) clear else null
        nText.xfermode = mode
        nText.color = 0xFF000000.toInt()
        nInk.xfermode = mode
        nInk.color = 0xFF000000.toInt()
        if (label != null) c.drawText(label, lx, base, nText)
        c.drawPath(nMark, nInk)
        c.restore()
      }
      nText.xfermode = null
      nInk.xfermode = null
      c.restoreToCount(layer)
      c.restore()
    }

    /** Éclair aux angles arrondis, bord droit en [right], 5 × 6,2. */
    private fun bolt(p: Path, right: Float, cy: Float, v: Float) {
      val w = 5f * v
      val h = 6.2f * v
      val x0 = right - w
      val y0 = cy - h / 2f
      // Gabarit 6 × 7 : pointe haute, aile gauche, marche, pointe basse, aile droite, marche.
      val pts = floatArrayOf(4.3f, 0f, 0f, 4.15f, 2.77f, 4.23f, 1.75f, 7f, 6f, 2.8f, 3.08f, 2.68f)
      val xs = FloatArray(6) { x0 + pts[it * 2] / 6f * w }
      val ys = FloatArray(6) { y0 + pts[it * 2 + 1] / 7f * h }
      roundPolygon(p, xs, ys, 0.25f * v)
    }

    /** Charge en pause : deux barres, à la place de l'éclair. */
    private fun pause(p: Path, right: Float, cy: Float, v: Float) {
      val bw = 1.5f * v
      val bh = 5.07f * v
      val r = 0.4f * v
      nRect.set(right - bw, cy - bh / 2f, right, cy + bh / 2f)
      p.addRoundRect(nRect, r, r, Path.Direction.CW)
      nRect.offset(-2f * bw, 0f)
      p.addRoundRect(nRect, r, r, Path.Direction.CW)
    }

    /** Prise (pleine et branchée), 6 × 9,2, centrée en ([cx], [cy]) : deux broches, corps, câble coudé. */
    private fun plug(p: Path, cx: Float, cy: Float, v: Float) {
      val x0 = cx - 3.02f * v
      val y0 = cy - 4.58f * v
      fun rr(l: Float, t: Float, r: Float, b: Float, radii: FloatArray) {
        nRect.set(x0 + l * v, y0 + t * v, x0 + r * v, y0 + b * v)
        p.addRoundRect(nRect, FloatArray(8) { radii[it / 2] * v }, Path.Direction.CW)
      }
      // Broches (elles plongent dans le corps), puis corps aux coins bas très ronds.
      rr(0.8f, 0f, 2.05f, 2.4f, floatArrayOf(0.25f, 0.25f, 0f, 0f))
      rr(3.92f, 0f, 5.17f, 2.4f, floatArrayOf(0.25f, 0.25f, 0f, 0f))
      rr(0f, 1.94f, 6.04f, 6.29f, floatArrayOf(0.3f, 0.3f, 1.9f, 1.9f))
      // Câble : descend du milieu, puis part à droite (coin extérieur arrondi).
      val l = x0 + 2.34f * v
      val r = x0 + 3.68f * v
      val bottom = y0 + 9.15f * v
      val footTop = y0 + 7.95f * v
      val footRight = x0 + 5.1f * v
      val k = 1.2f * v
      p.moveTo(l, y0 + 5.5f * v)
      p.lineTo(r, y0 + 5.5f * v)
      p.lineTo(r, footTop)
      p.lineTo(footRight, footTop)
      p.lineTo(footRight, bottom)
      p.lineTo(l + k, bottom)
      p.quadTo(l, bottom, l, bottom - k)
      p.close()
    }

    /** Polygone aux angles arrondis (rayon [k]) : chaque coin devient une courbe entre ses deux côtés. */
    private fun roundPolygon(p: Path, xs: FloatArray, ys: FloatArray, k: Float) {
      val n = xs.size
      for (i in 0 until n) {
        val px = xs[(i + n - 1) % n]
        val py = ys[(i + n - 1) % n]
        val x = xs[i]
        val y = ys[i]
        val nx = xs[(i + 1) % n]
        val ny = ys[(i + 1) % n]
        val d1 = kotlin.math.hypot(x - px, y - py)
        val d2 = kotlin.math.hypot(nx - x, ny - y)
        val a = minOf(k, d1 / 2f) / d1
        val b = minOf(k, d2 / 2f) / d2
        val sx = x + (px - x) * a
        val sy = y + (py - y) * a
        if (i == 0) p.moveTo(sx, sy) else p.lineTo(sx, sy)
        p.quadTo(x, y, x + (nx - x) * b, y + (ny - y) * b)
      }
      p.close()
    }

    /** Éclair (charge) ou bouclier (charge arrêtée pour protéger la batterie, comme One UI). */
    private fun glyph(cx: Float, cy: Float, s: Float) {
      glyph.reset()
      if (paused) {
        val hw = s * 0.36f
        val top = cy - s * 0.46f
        val bottom = cy + s * 0.46f
        val h = bottom - top
        glyph.moveTo(cx, top)
        glyph.lineTo(cx + hw, top + h * 0.17f)
        glyph.lineTo(cx + hw, top + h * 0.48f)
        glyph.quadTo(cx + hw, top + h * 0.84f, cx, bottom)
        glyph.quadTo(cx - hw, top + h * 0.84f, cx - hw, top + h * 0.48f)
        glyph.lineTo(cx - hw, top + h * 0.17f)
        glyph.close()
        return
      }
      val u = s / 16f
      glyph.moveTo(cx + 1.5f * u, cy - 8f * u)
      glyph.lineTo(cx - 5f * u, cy + 1.5f * u)
      glyph.lineTo(cx - 0.5f * u, cy + 1.5f * u)
      glyph.lineTo(cx - 1.5f * u, cy + 8f * u)
      glyph.lineTo(cx + 5f * u, cy - 1.5f * u)
      glyph.lineTo(cx + 0.5f * u, cy - 1.5f * u)
      glyph.close()
    }
  }
}

/**
 * Limite de charge choisie par l'utilisateur. Samsung (One UI) : Paramètres › Batterie ›
 * Protection de la batterie › Maximale, lue dans `Settings.Global` (`protect_battery` = 1,
 * seuil `battery_protection_threshold` : 80, 85, 90 ou 95 %). Relevé sur un S23 (One UI 8).
 * Ailleurs, ou si la clé est illisible : aucune limite connue (null).
 */
/** Arrêt de charge montré seulement après ce délai (0.7.8). */
private const val PAUSE_AFTER_MS = 90_000L

object ChargeLimit {
  fun percent(context: Context): Int? = samsung(context)

  /** Samsung : « Protéger la batterie » (85 % par défaut, ou le seuil choisi). */
  private fun samsung(context: Context): Int? = runCatching {
    val cr = context.contentResolver
    if (android.provider.Settings.Global.getInt(cr, "protect_battery", 0) != 1) null
    else android.provider.Settings.Global.getInt(cr, "battery_protection_threshold", 85).takeIf { it in 50..99 }
  }.getOrNull()
}
