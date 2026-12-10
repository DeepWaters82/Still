package io.github.deepwaters82.still

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.TransitionDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min

/**
 * Page « Lecteur » : le morceau en cours sur tout l'écran. Grande pochette, titre, artiste,
 * progression avec les temps, commandes. Fond noir, éclairé d'un halo très doux de la
 * couleur de la pochette. N'existe que pendant une lecture ([MediaCard.active]).
 * Paysage : pochette à gauche, le reste à droite ; portrait : tout empilé, centré.
 */
class MediaPage(context: Context) : ViewGroup(context) {
  private val art = ImageView(context).apply {
    scaleType = ImageView.ScaleType.CENTER_CROP
    roundCorners(dp(28f))
  }
  private val title = text(28f, Palette.TEXT, Fonts.medium).apply { maxLines = 2 }
  private val artist = text(19f, Palette.TEXT_2, Fonts.regular)
  private val progress = MediaProgress(context)
  private val elapsed = text(14f, Palette.TEXT_2, Fonts.medium).apply { fontFeatureSettings = "tnum" }
  private val total = text(14f, Palette.TEXT_2, Fonts.medium).apply {
    fontFeatureSettings = "tnum"
    gravity = Gravity.END
  }
  private val times = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    addView(elapsed, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    addView(total, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
  }
  // Plus gros en 0.6.9 (demandé) ; 0.7.0 : Précédent et Suivant dans une zone de 100 dp.
  private val prev = mediaButton(context, R.drawable.ic_prev, 42, 100)
  private val play = mediaButton(context, R.drawable.ic_play, 58, 100)
  private val next = mediaButton(context, R.drawable.ic_next, 42, 100)
  private val controls = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER
    clipChildren = false
    clipToPadding = false
    addView(prev, LinearLayout.LayoutParams(dpi(100), dpi(100)))
    addView(play, LinearLayout.LayoutParams(dpi(100), dpi(100)).apply { marginStart = dpi(16); marginEnd = dpi(16) })
    addView(next, LinearLayout.LayoutParams(dpi(100), dpi(100)))
  }
  /** Style « Android » : fond du bouton lecture (couleur d'accent de la pochette). */
  private val playFill = GradientDrawable().apply { cornerRadius = dp(30f); setColor(stockAccent(context)) }
  private var accent = stockAccent(context)

  /** Style « Android » (0.6.9, `Prefs.mediaStock`) : barre ondulée, bouton lecture en carré arrondi coloré. */
  var stock = false
    set(v) {
      if (field == v) return
      field = v
      restyle()
    }

  /** Style « One UI » (0.7.5) : barre fine à curseur rond bleu, boutons dans des disques translucides. */
  var oneui = false
    set(v) {
      if (field == v) return
      field = v
      restyle()
    }

  private fun restyle() {
    progress.stock = stock && !oneui
    progress.oneui = oneui
    if (oneui) {
      styleRoundButton(prev, 26, 100, 84)
      styleRoundButton(play, 28, 100, 84)
      styleRoundButton(next, 26, 100, 84)
    } else {
      styleMediaButton(prev, 42, 100, null)
      styleMediaButton(next, 42, 100, null)
      styleMediaButton(play, if (stock) 46 else 58, 100, if (stock) playFill else null)
    }
    progress.fillColor = when {
      oneui -> MediaCard.ONEUI_BLUE
      stock -> 0xF2FFFFFF.toInt()
      else -> fillTarget
    }
    side.tag = null
    requestLayout()
  }
  private var fillTarget = 0xE6FFFFFF.toInt()
  /** Textes, progression et commandes. */
  private val side = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    clipChildren = false
    clipToPadding = false
    addView(title)
    addView(artist)
    addView(progress)
    addView(times)
    addView(controls)
  }
  /** Ce qui se déplace de quelques pixels chaque minute (anti-marquage). */
  val content = object : ViewGroup(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
      setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = placeContent(r - l, b - t)
  }.apply {
    clipChildren = false
    clipToPadding = false
    addView(art)
    addView(side)
  }
  /** Halo de la couleur de la pochette, centré sur elle. */
  private val glow = GradientDrawable().apply {
    gradientType = GradientDrawable.RADIAL_GRADIENT
    colors = intArrayOf(0, 0)
  }
  private val handler = Handler(Looper.getMainLooper())
  private val ticker = SlowTicker(this, 1) { updateProgress() }
  private var controller: MediaController? = null
  private var state: PlaybackState? = null
  private var durationMs = 0L
  private var playing: Boolean? = null
  private var track: String? = null
  private var trackHasArt = false
  private val artFallback = Runnable { if (!trackHasArt) { swapArt(appTile()); tintTo(null) } }
  private var tintAnim: ValueAnimator? = null
  private var glowColor = 0
  private var land = true
  private var pad = 0

  init {
    background = glow
    addView(content)
    prev.setOnClickListener { controller?.transportControls?.skipToPrevious() }
    next.setOnClickListener { controller?.transportControls?.skipToNext() }
    play.setOnClickListener {
      val c = controller ?: return@setOnClickListener
      if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause()
      else c.transportControls.play()
    }
    progress.fillColor = 0xE6FFFFFF.toInt()
    progress.onSeek = { f -> if (durationMs > 0) controller?.transportControls?.seekTo((f * durationMs).toLong()) }
    progress.onScrub = { f -> if (durationMs > 0) elapsed.text = formatTime((f * durationMs).toLong()) }
  }

  private fun text(size: Float, color: Int, face: android.graphics.Typeface) = TextView(context).apply {
    textSize = size
    setTextColor(color)
    typeface = face
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
  }

  /** Même source que la carte du lecteur ; garde le dernier morceau quand la session s'interrompt. */
  fun bind(c: MediaController?) {
    val meta = c?.metadata ?: run { ticker.stop(); return }
    controller = c
    val d = meta.description
    val t = meta.getString(MediaMetadata.METADATA_KEY_TITLE) ?: d.title?.toString() ?: ""
    val who = meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
      ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
      ?: d.subtitle?.toString()
      ?: appLabel(c.packageName)
    state = c.playbackState
    durationMs = meta.getLong(MediaMetadata.METADATA_KEY_DURATION)
    val bmp = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
      ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
      ?: meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
      ?: d.iconBitmap

    val key = "${c.packageName}|$t|$who"
    if (key != track) {
      val first = track == null
      track = key
      trackHasArt = false
      handler.removeCallbacks(artFallback)
      setTexts(t, who, animate = !first && isShown)
      if (bmp == null) handler.postDelayed(artFallback, if (art.drawable == null) 0 else 1400)
    }
    if (bmp != null && !trackHasArt) {
      trackHasArt = true
      handler.removeCallbacks(artFallback)
      swapArt(BitmapDrawable(resources, bmp))
      tintTo(artTint(bmp))
    }

    val isPlaying = state?.state.let { it == PlaybackState.STATE_PLAYING || it == PlaybackState.STATE_BUFFERING }
    if (playing != isPlaying) {
      val first = playing == null
      playing = isPlaying
      play.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
      progress.setWaving(isPlaying, animate = !first && isShown)
      if (!first && isShown) {
        play.scaleX = 0.6f; play.scaleY = 0.6f
        play.springTo(650, spring = Motion.pop, scale = 1f)
      }
    }
    updateProgress()
    // Une fois par seconde, et seulement quand la page est à l'écran (SlowTicker).
    if (isPlaying) ticker.start() else ticker.stop()
  }

  private fun setTexts(t: String, who: String, animate: Boolean) {
    if (!animate) { title.text = t; artist.text = who; return }
    for (v in listOf(title, artist)) v.animate().cancel()
    title.animate().alpha(0f).setStartDelay(0).setDuration(260).setInterpolator(Motion.exit).withEndAction {
      title.text = t
      artist.text = who
      title.translationY = dp(12f)
      title.springTo(900, y = 0f, alpha = 1f)
      artist.alpha = 0f
      artist.translationY = dp(12f)
      artist.springTo(900, delay = 130, y = 0f, alpha = 1f)
    }.start()
    artist.animate().alpha(0f).setStartDelay(0).setDuration(260).setInterpolator(Motion.exit).start()
  }

  private fun swapArt(next: Drawable?) {
    val target = next ?: ColorDrawable(0)
    val old = art.drawable?.let { if (it is TransitionDrawable) it.getDrawable(1) else it }
    if (old == null) {
      art.setImageDrawable(target)
      return
    }
    val t = TransitionDrawable(arrayOf(old, target)).apply { isCrossFadeEnabled = true }
    art.setImageDrawable(t)
    t.startTransition(1000)
  }

  /** Pas de pochette : l'icône de l'appli sur une tuile sombre. */
  private fun appTile(): Drawable? {
    val icon = controller?.packageName?.let { pkg ->
      runCatching { context.packageManager.getApplicationIcon(pkg) }.getOrNull()
    } ?: return null
    val size = dpi(240)
    val inset = size / 4
    val bg = GradientDrawable().apply { setColor(Palette.CARD); setSize(size, size) }
    return LayerDrawable(arrayOf(bg, InsetDrawable(icon, inset)))
  }

  private fun updateProgress() {
    val st = state ?: return
    val pos = st.positionNow().coerceAtLeast(0)
    elapsed.text = formatTime(pos)
    val length = durationMs
    if (length <= 0) {
      progress.visibility = INVISIBLE
      progress.seekable = false
      total.text = ""
      return
    }
    progress.visibility = VISIBLE
    progress.seekable = st.actions and PlaybackState.ACTION_SEEK_TO != 0L
    total.text = formatTime(length)
    progress.fraction = (pos.toFloat() / length).coerceIn(0f, 1f)
  }

  private fun appLabel(pkg: String): String = runCatching {
    val pm = context.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
  }.getOrDefault("")

  /** Halo et remplissage de la barre glissent vers les couleurs de la nouvelle pochette. */
  private fun tintTo(t: ArtTint?) {
    val toGlow = t?.let { (it.top and 0x00FFFFFF) or (0x40 shl 24) } ?: 0x14FFFFFF
    fillTarget = t?.accent ?: 0xE6FFFFFF.toInt()
    val toFill = when {
      oneui -> MediaCard.ONEUI_BLUE
      stock -> 0xF2FFFFFF.toInt()
      else -> fillTarget
    }
    val fromAccent = accent
    val toAccent = t?.accent ?: stockAccent(context)
    val fromGlow = glowColor
    val fromFill = progress.fillColor
    val ev = ArgbEvaluator()
    tintAnim?.cancel()
    tintAnim = ValueAnimator.ofFloat(0f, 1f).apply {
      duration = 1400
      interpolator = Motion.fade
      addUpdateListener {
        val f = it.animatedFraction
        glowColor = ev.evaluate(f, fromGlow, toGlow) as Int
        glow.colors = intArrayOf(glowColor, 0)
        progress.fillColor = ev.evaluate(f, fromFill, toFill) as Int
        accent = ev.evaluate(f, fromAccent, toAccent) as Int
        playFill.setColor(accent)
      }
      start()
    }
  }

  /** Une carte de notification passe par-dessus : la page s'efface à moitié. */
  fun dim(on: Boolean) {
    content.animate().alpha(if (on) 0.18f else 1f).setDuration(if (on) 700L else 1300L).setInterpolator(Motion.fade).start()
  }

  /** Sous le voile noir de nuit : rien ne se redessine. */
  fun asleep(on: Boolean) {
    content.visibility = if (on) INVISIBLE else VISIBLE
  }

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val w = MeasureSpec.getSize(widthMeasureSpec)
    val h = MeasureSpec.getSize(heightMeasureSpec)
    setMeasuredDimension(w, h)
    val wasLand = land
    land = w >= h
    if (land != wasLand || side.tag == null) arrange()
    pad = max(dpi(28), (min(w, h) * 0.07f).toInt())
    val cut = rootWindowInsets?.displayCutout
    val cw = w - 2 * pad - (cut?.safeInsetLeft ?: 0) - (cut?.safeInsetRight ?: 0)
    val ch = h - 2 * pad - (cut?.safeInsetTop ?: 0) - (cut?.safeInsetBottom ?: 0)
    content.measure(
      MeasureSpec.makeMeasureSpec(max(cw, 0), MeasureSpec.EXACTLY),
      MeasureSpec.makeMeasureSpec(max(ch, 0), MeasureSpec.EXACTLY),
    )
    // Pochette et colonne de droite (paysage) ou empilées (portrait).
    val artPx = if (land) min((ch * 0.86f).toInt(), (cw * 0.42f).toInt())
    else min((cw * 0.86f).toInt(), (ch * 0.46f).toInt())
    art.measure(MeasureSpec.makeMeasureSpec(artPx, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(artPx, MeasureSpec.EXACTLY))
    val sideW = if (land) cw - artPx - dpi(48) else artPx
    side.measure(
      MeasureSpec.makeMeasureSpec(max(sideW, 0), MeasureSpec.EXACTLY),
      MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
    )
  }

  /** Tailles et alignements selon l'orientation. */
  private fun arrange() {
    side.tag = land
    val center = !land
    title.gravity = if (center) Gravity.CENTER_HORIZONTAL else Gravity.START
    artist.gravity = title.gravity
    title.textSize = if (land) 30f else 24f
    artist.textSize = if (land) 20f else 17f
    fun lp(top: Int, h: Int = LinearLayout.LayoutParams.WRAP_CONTENT) =
      LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h).apply { topMargin = top }
    title.layoutParams = lp(0)
    artist.layoutParams = lp(dpi(4))
    progress.layoutParams = if (stock || oneui) lp(dpi(if (land) 22 else 16), dpi(32)) else lp(dpi(if (land) 30 else 24), dpi(6))
    times.layoutParams = lp(dpi(8))
    controls.layoutParams = lp(dpi(if (land) 14 else 10))
  }

  override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
    val cut = rootWindowInsets?.displayCutout
    val x = pad + (cut?.safeInsetLeft ?: 0)
    val y = pad + (cut?.safeInsetTop ?: 0)
    content.layout(x, y, x + content.measuredWidth, y + content.measuredHeight)
  }

  private fun placeContent(w: Int, h: Int) {
    val a = art.measuredWidth
    val sw = side.measuredWidth
    val sh = side.measuredHeight
    if (land) {
      val gap = dpi(48)
      val left = (w - a - gap - sw) / 2
      val at = (h - a) / 2
      art.layout(left, at, left + a, at + a)
      val sx = left + a + gap
      val st = (h - sh) / 2
      side.layout(sx, st, sx + sw, st + sh)
    } else {
      val gap = dpi(28)
      val top = ((h - a - gap - sh) / 2).coerceAtLeast(0)
      val ax = (w - a) / 2
      art.layout(ax, top, ax + a, top + a)
      val sx = (w - sw) / 2
      side.layout(sx, top + a + gap, sx + sw, top + a + gap + sh)
    }
    // Halo centré sur la pochette, assez large pour fondre dans le noir.
    if (width > 0 && height > 0) {
      val cx = (content.left + art.left + a / 2f) / width
      val cy = (content.top + art.top + a / 2f) / height
      glow.setGradientCenter(cx, cy)
      glow.gradientRadius = a * 1.1f
    }
  }

  override fun onDetachedFromWindow() {
    handler.removeCallbacksAndMessages(null)
    ticker.stop()
    tintAnim?.cancel()
    super.onDetachedFromWindow()
  }
}
