package io.github.deepwaters82.still

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.TransitionDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Suit les sessions média actives (musique, vidéo) grâce à l'accès aux notifications. */
class MediaWatcher(context: Context, private val onChange: (MediaController?) -> Unit) {
  private val msm = context.getSystemService(MediaSessionManager::class.java)
  private val component = NotificationHub.component(context)
  private val handler = Handler(Looper.getMainLooper())
  private var controllers: List<MediaController> = emptyList()
  private var current: MediaController? = null

  private val callback = object : MediaController.Callback() {
    override fun onPlaybackStateChanged(state: PlaybackState?) = pick()
    override fun onMetadataChanged(metadata: MediaMetadata?) = pick()
    override fun onSessionDestroyed() { refresh() }
  }
  private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { set(it.orEmpty()) }

  fun start() {
    try {
      msm.addOnActiveSessionsChangedListener(sessions, component, handler)
      set(msm.getActiveSessions(component))
    } catch (_: SecurityException) {
      onChange(null)
    }
  }

  fun stop() {
    runCatching { msm.removeOnActiveSessionsChangedListener(sessions) }
    controllers.forEach { runCatching { it.unregisterCallback(callback) } }
    controllers = emptyList()
    current = null
  }

  private fun refresh() = runCatching { set(msm.getActiveSessions(component)) }

  private fun set(list: List<MediaController>) {
    controllers.forEach { runCatching { it.unregisterCallback(callback) } }
    controllers = list
    list.forEach { it.registerCallback(callback, handler) }
    pick()
  }

  private fun pick() {
    fun live(c: MediaController) = c.metadata != null && c.playbackState?.state.let {
      it != null && it != PlaybackState.STATE_NONE && it != PlaybackState.STATE_STOPPED && it != PlaybackState.STATE_ERROR
    }
    val playing = controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
    val keep = current?.let { c -> controllers.firstOrNull { it.sessionToken == c.sessionToken } }?.takeIf(::live)
    current = playing ?: keep ?: controllers.firstOrNull(::live)
    onChange(current)
  }
}

/**
 * Petit lecteur : pochette, titre, artiste, précédent / lecture / suivant, progression.
 * Sa couleur suit la teinte dominante de la pochette ; au changement de morceau,
 * pochette et textes se relaient en fondu, sans passer par un vide.
 */
class MediaCard(context: Context) : LinearLayout(context) {
  private val art = ImageView(context).apply {
    scaleType = ImageView.ScaleType.CENTER_CROP
    roundCorners(dp(12f))
  }
  private val title = line(15f, Palette.TEXT, Fonts.medium)
  private val artist = line(13f, Palette.TEXT_2, Fonts.regular)
  private val texts = LinearLayout(context).apply { orientation = VERTICAL }
  private val prev = button(R.drawable.ic_prev, 26)
  private val play = button(R.drawable.ic_play, 36)
  private val next = button(R.drawable.ic_next, 26)
  /** Style « Android » : petite icône de l'appli en haut à gauche. */
  private val appIcon = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
  /** Style « Android » : la pochette en fond de carte, sous un voile de sa couleur. */
  private val cover = CoverDrawable().apply { radius = dp(28f) }
  private var coverAnim: ValueAnimator? = null
  /** Style « Android » : fond du bouton lecture (couleur d'accent). */
  private val playFill = GradientDrawable().apply { cornerRadius = dp(18f); setColor(stockAccent(context)) }
  private val bottomRow = LinearLayout(context).apply {
    orientation = HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
  }
  private val progress = MediaProgress(context)
  private val elapsed = timeText(Gravity.START)
  private val total = timeText(Gravity.END)
  /** Style One UI : nom de l'appli en haut à gauche, puis « Titre • Artiste » centré derrière son icône. */
  private val source = line(14f, 0xD9FFFFFF.toInt(), Fonts.medium)
  private val dot = line(17f, Palette.TEXT, Fonts.medium).apply { text = "  •  " }
  private val centerRow = LinearLayout(context).apply {
    orientation = HORIZONTAL
    gravity = Gravity.CENTER
  }
  /** Temps écoulé et durée, sous la barre : visibles quand le lecteur est agrandi. */
  private val times = LinearLayout(context).apply {
    orientation = HORIZONTAL
    addView(elapsed, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
    addView(total, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
  }
  private val bg = GradientDrawable().apply {
    orientation = GradientDrawable.Orientation.TL_BR
    colors = intArrayOf(Palette.GLASS, Palette.GLASS)
    cornerRadius = dp(24f)
  }
  private val handler = Handler(Looper.getMainLooper())
  private val ticker = object : Runnable {
    override fun run() {
      updateProgress()
      // Une fois par seconde : la barre avance de moins de 2 pixels, inutile de la redessiner plus souvent.
      handler.postDelayed(this, 1000)
    }
  }
  private var controller: MediaController? = null
  private var state: PlaybackState? = null
  private var durationMs = 0L
  private var playing: Boolean? = null
  private val maxWidth = dpi(440)

  // Morceau affiché, et s'il a déjà reçu sa pochette.
  private var track: String? = null
  private var trackHasArt = false
  private var artTint: ArtTint? = null
  private val artFallback = Runnable {
    if (!trackHasArt) {
      swapArt(controller?.packageName?.let { pkg ->
        runCatching { context.packageManager.getApplicationIcon(pkg) }.getOrNull()
      })
      setCover(null)
      artTint = null
      tintTo(null)
    }
  }
  // Une session peut disparaître un instant entre deux morceaux : on attend avant de masquer.
  private val hideLater = Runnable { setActive(false) }

  private var tintAnim: ValueAnimator? = null
  private var from = ArtTint(Palette.GLASS, Palette.GLASS, 0xCCFFFFFF.toInt())
  private var current = from

  /** Posé sur une photo : voile sombre plutôt que verre clair. */
  var overPhoto = false
    set(v) {
      if (field == v) return
      field = v
      if (artTint == null) tintTo(null)
    }

  /** Gère l'apparition et la disparition (sinon : simple visibilité). */
  var onToggle: ((Boolean) -> Unit)? = null

  private var shown = false

  /** Une lecture est en cours (session média), que le lecteur soit montré ou masqué. */
  var active = false
    private set
  /** Début ou fin d'une lecture (après le court délai entre deux morceaux). */
  var onActive: ((Boolean) -> Unit)? = null

  /** Masqué d'un toucher à côté : revient d'un autre toucher, ou à la lecture suivante. */
  var dismissed = false
    set(v) {
      if (field == v) return
      field = v
      update()
    }

  private fun setActive(on: Boolean) {
    if (active == on) return
    active = on
    if (!on) dismissed = false
    update()
    onActive?.invoke(on)
  }

  private fun update() {
    val on = active && !dismissed
    if (on == shown) return
    shown = on
    if (on) updateProgress()
    onToggle?.invoke(on) ?: run { visibility = if (on) VISIBLE else GONE }
  }

  private val row = LinearLayout(context).apply {
    orientation = HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
  }
  private val controls = LinearLayout(context).apply {
    orientation = HORIZONTAL
    gravity = Gravity.CENTER
  }

  /**
   * Version haute (colonne de droite, comme un widget StandBy) : pochette plus grande,
   * titre sur deux lignes, commandes centrées sous la progression.
   */
  var tall = false
    set(v) {
      if (field == v) return
      field = v
      arrange()
    }

  /**
   * Version basse (0.7.4) : liste ancrée sur un écran bas (S23 en paysage, 312 dp utiles), où la
   * version haute, sous l'heure, ne laissait plus de place à l'horloge. Deux rangées : pochette,
   * titre et Lecture ; Précédent, barre et Suivant, les temps sous la barre.
   */
  var low = false
    set(v) {
      if (field == v) return
      field = v
      arrange()
    }

  /**
   * Style « Android » (0.6.9, `Prefs.mediaStock`) : comme le lecteur des Réglages rapides
   * d'Android 13+ : pochette en fond sous un voile de sa couleur, icône de l'appli, bouton
   * lecture dans un carré arrondi de la couleur d'accent, barre ondulée entre Précédent et Suivant.
   */
  var stock = false
    set(v) {
      if (field == v) return
      field = v
      arrange()
      tintTo(artTint)
    }

  /**
   * Style « One UI » (0.7.5, `Prefs.mediaStyle`) : comme le lecteur du volet des Galaxy (One UI 9,
   * relevé sur le S23) : pochette assombrie en fond, nom de l'appli en haut, « Titre • Artiste »
   * centré sur une ligne, barre fine à curseur rond bleu, boutons ronds translucides.
   */
  var oneui = false
    set(v) {
      if (field == v) return
      field = v
      arrange()
      tintTo(artTint)
    }

  init {
    orientation = VERTICAL
    // Les boutons s'enfoncent puis rebondissent (échelle > 1) : rien ne doit les rogner.
    for (g in listOf(this, row, controls, bottomRow, centerRow)) { g.clipChildren = false; g.clipToPadding = false }
    arrange()
    // Un toucher sur la carte la masque ; un toucher à droite de l'écran la ramène (StillScene.onTap).
    setOnClickListener { dismissed = true }
    progress.onSeek = { f -> if (durationMs > 0) controller?.transportControls?.seekTo((f * durationMs).toLong()) }
    progress.onScrub = { f -> if (durationMs > 0) elapsed.text = formatTime((f * durationMs).toLong()) }
    prev.setOnClickListener { controller?.transportControls?.skipToPrevious() }
    next.setOnClickListener { controller?.transportControls?.skipToNext() }
    play.setOnClickListener {
      val c = controller ?: return@setOnClickListener
      if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause()
      else c.transportControls.play()
    }
    visibility = GONE
  }

  /**
   * Une seule taille depuis la 0.6.9 (l'ancienne version « agrandie ») : grande pochette,
   * barre épaisse, temps écoulé et durée. Version haute (colonne de droite) ou en ligne.
   */
  private fun arrange() {
    removeAllViews()
    row.removeAllViews()
    controls.removeAllViews()
    bottomRow.removeAllViews()
    centerRow.removeAllViews()
    texts.removeAllViews()
    // One UI : titre et artiste sur une seule ligne, séparés d'un point ; sinon l'un sous l'autre.
    if (oneui) {
      texts.orientation = HORIZONTAL
      texts.addView(title, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
      texts.addView(dot, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
      texts.addView(artist, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    } else {
      texts.orientation = VERTICAL
      texts.addView(title, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
      texts.addView(artist, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }
    artist.setTextColor(if (oneui) Palette.TEXT else Palette.TEXT_2)
    artist.typeface = if (oneui) Fonts.medium else Fonts.regular
    progress.stock = stock && !oneui
    progress.oneui = oneui
    when {
      oneui -> arrangeOneUi()
      stock -> arrangeStock()
      else -> arrangeStill()
    }
  }

  /** Style One UI : une seule disposition, la version basse sans le nom de l'appli. */
  private fun arrangeOneUi() {
    background = cover
    cover.flat = true
    outlineProvider = object : ViewOutlineProvider() {
      override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(28f))
    }
    clipToOutline = false
    setPadding(dpi(20), dpi(if (low) 14 else 16), dpi(20), dpi(10))
    val size = if (tall && !low) 18f else 16f
    title.maxLines = 1
    title.textSize = size
    artist.textSize = size
    dot.textSize = size
    if (!low) addView(source, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    centerRow.addView(appIcon, LayoutParams(dpi(18), dpi(18)).apply { marginEnd = dpi(8) })
    centerRow.addView(texts, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    addView(centerRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dpi(if (low) 2 else 12) })
    addView(progress, LayoutParams(LayoutParams.MATCH_PARENT, dpi(24)).apply { topMargin = dpi(8); marginStart = -dpi(4); marginEnd = -dpi(4) })
    addView(times, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = -dpi(2) })
    // Petites icônes dans de grands disques, comme One UI.
    styleRoundButton(prev, 16, 48)
    styleRoundButton(play, 18, 48)
    styleRoundButton(next, 16, 48)
    controls.addView(prev, LayoutParams(dpi(48), dpi(48)))
    controls.addView(play, LayoutParams(dpi(48), dpi(48)).apply { marginStart = dpi(22); marginEnd = dpi(22) })
    controls.addView(next, LayoutParams(dpi(48), dpi(48)))
    addView(controls, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dpi(6) })
  }

  private fun arrangeStill() {
    background = bg
    clipToOutline = false
    outlineProvider = ViewOutlineProvider.BACKGROUND
    if (low) { arrangeStillLow(); return }
    val artPx = dpi(if (tall) 86 else 64)
    row.addView(art, LayoutParams(artPx, artPx))
    row.addView(texts, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dpi(14); marginEnd = dpi(4) })
    title.maxLines = if (tall) 2 else 1
    title.textSize = if (tall) 17f else 15f
    artist.textSize = if (tall) 14f else 13f
    val k = if (tall) 1.15f else 1f
    fun s(d: Int) = (d * k).toInt()
    // Précédent et Suivant : grande zone de toucher (60 dp) autour d'une icône de 26 dp.
    styleMediaButton(prev, s(26), s(60), null)
    styleMediaButton(next, s(26), s(60), null)
    styleMediaButton(play, s(36), s(58), null)
    controls.addView(prev, LayoutParams(dpi(s(60)), dpi(s(60))))
    controls.addView(play, LayoutParams(dpi(s(58)), dpi(s(58))).apply {
      if (tall) { marginStart = dpi(8); marginEnd = dpi(8) }
    })
    controls.addView(next, LayoutParams(dpi(s(60)), dpi(s(60))))
    addView(row)
    if (tall) {
      setPadding(dpi(18), dpi(18), dpi(18), dpi(12))
      addView(progress, LayoutParams(LayoutParams.MATCH_PARENT, dpi(6)).apply { topMargin = dpi(18) })
      addView(times, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dpi(6) })
      addView(controls, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dpi(2) })
    } else {
      setPadding(dpi(12), dpi(12), dpi(10), dpi(12))
      row.addView(controls, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
      addView(progress, LayoutParams(LayoutParams.MATCH_PARENT, dpi(6)).apply {
        topMargin = dpi(12); marginStart = dpi(4); marginEnd = dpi(6)
      })
      addView(times, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
        topMargin = dpi(6); marginStart = dpi(4); marginEnd = dpi(6)
      })
    }
  }

  /** Version basse du style Still : comme la carte « Android », sans pochette en fond. */
  private fun arrangeStillLow() {
    setPadding(dpi(14), dpi(14), dpi(12), dpi(10))
    title.maxLines = 1
    title.textSize = 16f
    artist.textSize = 13f
    styleMediaButton(prev, 26, 60, null)
    styleMediaButton(next, 26, 60, null)
    styleMediaButton(play, 36, 58, null)
    row.addView(art, LayoutParams(dpi(56), dpi(56)))
    row.addView(texts, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dpi(14); marginEnd = dpi(8) })
    row.addView(play, LayoutParams(dpi(58), dpi(58)))
    addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    bottomRow.addView(prev, LayoutParams(dpi(60), dpi(60)))
    bottomRow.addView(progress, LayoutParams(0, dpi(6), 1f).apply { marginStart = dpi(2); marginEnd = dpi(2) })
    bottomRow.addView(next, LayoutParams(dpi(60), dpi(60)))
    addView(bottomRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
      topMargin = dpi(2); marginStart = -dpi(10); marginEnd = -dpi(6)
    })
    // Temps sous la barre, alignés sur ses extrémités.
    addView(times, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
      topMargin = -dpi(16); marginStart = dpi(52); marginEnd = dpi(56)
    })
  }

  private fun arrangeStock() {
    background = cover
    cover.flat = false
    // Coins arrondis : la pochette est rognée par le contour de la carte.
    outlineProvider = object : ViewOutlineProvider() {
      override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(28f))
    }
    // Coins arrondis dessinés par CoverDrawable : sans rognage par le contour, les boutons
    // peuvent rebondir au-delà de leur place.
    clipToOutline = false
    setPadding(dpi(20), dpi(18), dpi(14), dpi(12))
    val big = tall && !low
    title.maxLines = if (big) 2 else 1
    title.textSize = if (big) 18f else 16f
    artist.textSize = if (big) 14f else 13f
    styleMediaButton(prev, 26, 60, null)
    styleMediaButton(next, 26, 60, null)
    styleMediaButton(play, 30, 60, playFill)
    // Version basse : l'icône de l'appli sur la rangée du titre plutôt qu'au-dessus.
    if (low) row.addView(appIcon, LayoutParams(dpi(24), dpi(24)).apply { marginEnd = dpi(12) })
    else addView(appIcon, LayoutParams(dpi(24), dpi(24)))
    row.addView(texts, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dpi(12) })
    row.addView(play, LayoutParams(dpi(60), dpi(60)).apply { marginEnd = dpi(4) })
    addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
      topMargin = if (low) 0 else dpi(if (big) 14 else 8)
    })
    bottomRow.addView(prev, LayoutParams(dpi(60), dpi(60)))
    bottomRow.addView(progress, LayoutParams(0, dpi(28), 1f).apply { marginStart = dpi(2); marginEnd = dpi(2) })
    bottomRow.addView(next, LayoutParams(dpi(60), dpi(60)))
    addView(bottomRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
      topMargin = dpi(if (big) 12 else 4); marginStart = -dpi(16); marginEnd = -dpi(6)
    })
    // Temps écoulé et durée sous la barre, alignés sur ses extrémités.
    addView(times, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
      topMargin = -dpi(14); marginStart = dpi(50); marginEnd = dpi(58)
    })
  }

  /** Pochette du fond (style « Android »), en fondu enchaîné. */
  private fun setCover(b: Bitmap?) {
    cover.setArt(b)
    coverAnim?.cancel()
    coverAnim = ValueAnimator.ofFloat(0f, 1f).apply {
      duration = 900
      interpolator = Motion.fade
      addUpdateListener { cover.mix = it.animatedValue as Float }
      start()
    }
  }

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val w = MeasureSpec.getSize(widthMeasureSpec)
    val spec = if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED && w > maxWidth)
      MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.EXACTLY) else widthMeasureSpec
    super.onMeasure(spec, heightMeasureSpec)
  }

  private fun line(size: Float, color: Int, face: android.graphics.Typeface) = TextView(context).apply {
    textSize = size
    setTextColor(color)
    typeface = face
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
  }

  private fun button(icon: Int, sizeDp: Int) = mediaButton(context, icon, sizeDp, if (sizeDp >= 30) 56 else 48)

  private fun timeText(g: Int) = TextView(context).apply {
    textSize = 12f
    setTextColor(Palette.TEXT_2)
    typeface = Fonts.medium
    fontFeatureSettings = "tnum"
    gravity = g
    maxLines = 1
  }

  fun bind(c: MediaController?) {
    val meta = c?.metadata
    if (c == null || meta == null) {
      handler.removeCallbacks(ticker)
      handler.removeCallbacks(hideLater)
      handler.postDelayed(hideLater, 1500)
      return
    }
    handler.removeCallbacks(hideLater)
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

    // Chaque lecture des métadonnées renvoie une nouvelle image : on suit le morceau, pas l'objet.
    val key = "${c.packageName}|$t|$who"
    if (key != track) {
      val first = track == null
      track = key
      trackHasArt = false
      handler.removeCallbacks(artFallback)
      setTexts(t, who, animate = !first && shown)
      appIcon.setImageDrawable(runCatching { context.packageManager.getApplicationIcon(c.packageName) }.getOrNull())
      source.text = appLabel(c.packageName)
      // Beaucoup de lecteurs envoient le titre avant la pochette : l'ancienne reste en place un instant.
      if (bmp == null) handler.postDelayed(artFallback, if (art.drawable == null) 0 else 1400)
    }
    if (bmp != null && !trackHasArt) {
      trackHasArt = true
      handler.removeCallbacks(artFallback)
      swapArt(BitmapDrawable(resources, bmp))
      setCover(bmp)
      artTint = artTint(bmp)
      tintTo(artTint)
    }

    val isPlaying = state?.state.let { it == PlaybackState.STATE_PLAYING || it == PlaybackState.STATE_BUFFERING }
    if (playing != isPlaying) {
      val first = playing == null
      playing = isPlaying
      play.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
      progress.setWaving(isPlaying, animate = !first)
      if (!first) {
        play.scaleX = 0.6f; play.scaleY = 0.6f
        play.springTo(650, spring = Motion.pop, scale = 1f)
      }
    }
    setActive(true)
    updateProgress()
    handler.removeCallbacks(ticker)
    if (isPlaying) handler.postDelayed(ticker, 1000)
  }

  private fun setTexts(t: String, who: String, animate: Boolean) {
    if (!animate) {
      title.text = t
      artist.text = who
      return
    }
    texts.animate().cancel()
    texts.animate().alpha(0f).translationX(-dp(8f)).setStartDelay(0).setDuration(240).setInterpolator(Motion.exit).withEndAction {
      title.text = t
      artist.text = who
      texts.translationX = dp(12f)
      texts.springTo(800, x = 0f, alpha = 1f)
    }.start()
  }

  /** Fondu enchaîné de la pochette : l'ancienne reste visible sous la nouvelle. */
  private fun swapArt(next: Drawable?) {
    val target = next ?: ColorDrawable(0)
    val old = art.drawable?.let { if (it is TransitionDrawable) it.getDrawable(1) else it }
    if (old == null) {
      art.setImageDrawable(target)
      art.alpha = 0f
      art.animate().alpha(1f).setDuration(700).setInterpolator(Motion.fade).start()
      return
    }
    val t = TransitionDrawable(arrayOf(old, target)).apply { isCrossFadeEnabled = true }
    art.setImageDrawable(t)
    t.startTransition(900)
  }

  private fun updateProgress() {
    val length = durationMs
    val st = state
    if (st == null) { progress.visibility = INVISIBLE; return }
    val pos = st.positionNow().coerceAtLeast(0)
    elapsed.text = formatTime(pos)
    total.text = if (length > 0) formatTime(length) else ""
    if (length <= 0) { progress.visibility = INVISIBLE; progress.seekable = false; return }
    progress.visibility = VISIBLE
    progress.seekable = st.actions and PlaybackState.ACTION_SEEK_TO != 0L
    progress.fraction = (pos.toFloat() / length).coerceIn(0f, 1f)
  }

  private fun appLabel(pkg: String): String = runCatching {
    val pm = context.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
  }.getOrDefault("")

  private fun tintTo(t: ArtTint?) {
    val base = if (overPhoto) Palette.DARK else Palette.GLASS
    val to = if (stock || oneui) ArtTint(t?.bottom ?: STOCK_BG, t?.bottom ?: STOCK_BG, t?.accent ?: stockAccent(context))
      else t ?: ArtTint(base, base, 0xCCFFFFFF.toInt())
    tintAnim?.cancel()
    from = current
    val ev = ArgbEvaluator()
    tintAnim = ValueAnimator.ofFloat(0f, 1f).apply {
      duration = 1400
      interpolator = Motion.fade
      addUpdateListener {
        val f = it.animatedFraction
        current = ArtTint(
          ev.evaluate(f, from.top, to.top) as Int,
          ev.evaluate(f, from.bottom, to.bottom) as Int,
          ev.evaluate(f, from.accent, to.accent) as Int,
        )
        if (oneui) {
          cover.shade = current.bottom
          progress.fillColor = ONEUI_BLUE
        } else if (stock) {
          cover.shade = current.bottom
          playFill.setColor(current.accent)
          progress.fillColor = 0xF2FFFFFF.toInt()
        } else {
          bg.colors = intArrayOf(current.top, current.bottom)
          progress.fillColor = current.accent
        }
      }
      start()
    }
  }

  override fun onDetachedFromWindow() {
    handler.removeCallbacksAndMessages(null)
    tintAnim?.cancel()
    coverAnim?.cancel()
    super.onDetachedFromWindow()
  }

  companion object {
    /** Style « Android » sans pochette : fond gris sombre. */
    const val STOCK_BG = 0xFF2B2D31.toInt()
    /** Style « One UI » : bleu du curseur de la barre (relevé sur le volet du S23). */
    const val ONEUI_BLUE = 0xFF3D95FF.toInt()
  }
}

/** Accent du style « Android » : celui de Material You (Android 12+), sinon un bleu clair. */
fun stockAccent(ctx: Context): Int =
  if (android.os.Build.VERSION.SDK_INT >= 31) ctx.getColor(android.R.color.system_accent1_200) else 0xFFAECBFA.toInt()

/**
 * Fond du lecteur style « Android » : la pochette en plein (recadrée), sous un voile de sa
 * couleur, plus dense à gauche (derrière les textes). Sans pochette : la couleur seule.
 */
class CoverDrawable : Drawable() {
  private var art: Bitmap? = null
  private var old: Bitmap? = null
  /** 0 : ancienne pochette ; 1 : nouvelle. */
  var mix = 1f
    set(v) { field = v.coerceIn(0f, 1f); if (field >= 1f) old = null; invalidateSelf() }
  var shade = MediaCard.STOCK_BG
    set(v) { if (field != v) { field = v; shader = null; invalidateSelf() } }
  /** Style One UI : voile noir uniforme (un peu plus dense en bas) au lieu du dégradé de couleur. */
  var flat = false
    set(v) { if (field != v) { field = v; shader = null; invalidateSelf() } }
  private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
  private val veil = Paint()
  private var shader: android.graphics.LinearGradient? = null
  private val m = android.graphics.Matrix()

  fun setArt(b: Bitmap?) {
    old = art
    art = b
    mix = 0f
  }

  private fun drawArt(c: Canvas, b: Bitmap, alpha: Float) {
    val r = bounds
    val k = maxOf(r.width().toFloat() / b.width, r.height().toFloat() / b.height)
    m.setScale(k, k)
    m.postTranslate(r.left + (r.width() - b.width * k) / 2f, r.top + (r.height() - b.height * k) / 2f)
    paint.alpha = (255 * alpha).toInt().coerceIn(0, 255)
    c.drawBitmap(b, m, paint)
  }

  private val round = android.graphics.Path()
  private val rf = android.graphics.RectF()
  /** Rayon des coins (la carte ne rogne pas ses enfants, c'est le fond qui s'arrondit). */
  var radius = 0f

  override fun draw(c: Canvas) {
    val r = bounds
    rf.set(r)
    round.reset()
    round.addRoundRect(rf, radius, radius, android.graphics.Path.Direction.CW)
    val save = c.save()
    c.clipPath(round)
    drawInside(c, r)
    c.restoreToCount(save)
  }

  private fun drawInside(c: Canvas, r: android.graphics.Rect) {
    c.drawColor(shade or (0xFF shl 24))
    old?.let { drawArt(c, it, 1f - mix) }
    art?.let { drawArt(c, it, mix) }
    if (art == null && old == null) return
    if (shader == null) {
      val s = shade and 0x00FFFFFF
      shader = if (flat) android.graphics.LinearGradient(
        0f, r.top.toFloat(), 0f, r.bottom.toFloat(),
        intArrayOf(0x8C000000.toInt(), 0x80000000.toInt(), 0xB3000000.toInt()), null,
        android.graphics.Shader.TileMode.CLAMP,
      ) else android.graphics.LinearGradient(
        r.left.toFloat(), 0f, r.right.toFloat(), 0f,
        intArrayOf(s or (0xEB shl 24), s or (0xB3 shl 24), s or (0x8C shl 24)), null,
        android.graphics.Shader.TileMode.CLAMP,
      )
      veil.shader = shader
    }
    c.drawRect(r, veil)
  }

  override fun onBoundsChange(b: android.graphics.Rect) { shader = null }
  override fun getOutline(o: android.graphics.Outline) = o.setRoundRect(bounds, radius)
  @Deprecated("Deprecated in Java")
  override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
  override fun setAlpha(alpha: Int) {}
  override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
}

/**
 * Taille et fond d'un bouton du lecteur : icône de [iconDp] dans [boxDp] ; avec [fill], bouton
 * « Android » (carré arrondi coloré, icône sombre), sinon halo rond transparent.
 */
fun styleMediaButton(v: ImageView, iconDp: Int, boxDp: Int, fill: GradientDrawable?) {
  val pad = v.context.dpi((boxDp - iconDp) / 2)
  v.setPadding(pad, pad, pad, pad)
  if (fill == null) {
    v.imageTintList = null
    v.background = android.graphics.drawable.RippleDrawable(
      android.content.res.ColorStateList.valueOf(0x24FFFFFF), null,
      android.graphics.drawable.ShapeDrawable(android.graphics.drawable.shapes.OvalShape()),
    )
  } else {
    v.imageTintList = android.content.res.ColorStateList.valueOf(0xFF1B1B1F.toInt())
    v.background = android.graphics.drawable.RippleDrawable(
      android.content.res.ColorStateList.valueOf(0x33000000), fill, null,
    )
  }
}

/**
 * Bouton rond translucide du style One UI : disque blanc à 16 % (de [circleDp], centré dans
 * [boxDp]), icône blanche.
 */
fun styleRoundButton(v: ImageView, iconDp: Int, boxDp: Int, circleDp: Int = boxDp) {
  val ctx = v.context
  val pad = ctx.dpi((boxDp - iconDp) / 2)
  v.setPadding(pad, pad, pad, pad)
  v.imageTintList = null
  val oval = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x29FFFFFF) }
  v.background = android.graphics.drawable.RippleDrawable(
    android.content.res.ColorStateList.valueOf(0x33FFFFFF),
    android.graphics.drawable.InsetDrawable(oval, ctx.dpi((boxDp - circleDp) / 2)), null,
  )
}

/** Couleurs tirées d'une pochette : dégradé de fond et remplissage de la progression. */
data class ArtTint(val top: Int, val bottom: Int, val accent: Int)

/**
 * Teinte dominante de la pochette : histogramme des teintes pondéré par saturation et
 * luminosité (les gris ne votent pas). Pochette en noir et blanc : aucune teinte.
 */
fun artTint(b: Bitmap): ArtTint? = runCatching {
  val soft = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
  val n = 24
  val small = Bitmap.createScaledBitmap(soft, n, n, true)
  val px = IntArray(n * n)
  small.getPixels(px, 0, n, 0, 0, n, n)
  val weight = FloatArray(36)
  val sat = FloatArray(36)
  val hsv = FloatArray(3)
  for (c in px) {
    Color.colorToHSV(c, hsv)
    if (hsv[1] < 0.2f || hsv[2] < 0.18f) continue
    val i = (hsv[0] / 10f).toInt().coerceIn(0, 35)
    val w = hsv[1] * hsv[2]
    weight[i] += w
    sat[i] += hsv[1] * w
  }
  var best = -1
  var bestW = 0f
  for (i in 0 until 36) {
    val w = weight[i] + 0.5f * (weight[(i + 35) % 36] + weight[(i + 1) % 36])
    if (w > bestW) { bestW = w; best = i }
  }
  if (best < 0 || bestW < n * n * 0.03f) return@runCatching null
  val hue = best * 10f + 5f
  val s = (sat[best] / weight[best]).coerceIn(0.5f, 0.9f)
  ArtTint(
    top = Color.HSVToColor(0xF2, floatArrayOf(hue, s, 0.52f)),
    bottom = Color.HSVToColor(0xF2, floatArrayOf((hue + 12f) % 360f, s, 0.24f)),
    accent = Color.HSVToColor(floatArrayOf(hue, 0.28f, 1f)),
  )
}.getOrNull()

/** Position de lecture à cet instant, calculée sans appeler le lecteur. */
fun PlaybackState.positionNow(): Long {
  var pos = position
  if (state == PlaybackState.STATE_PLAYING) {
    pos += ((SystemClock.elapsedRealtime() - lastPositionUpdateTime) * playbackSpeed).toLong()
  }
  return pos
}

/** 3:07, ou 1:02:45 au-delà d'une heure. */
fun formatTime(ms: Long): String {
  val t = ms / 1000
  val h = t / 3600
  val m = (t % 3600) / 60
  val s = t % 60
  return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/**
 * Bouton du lecteur : icône de [iconDp] dans un carré de [boxDp]. Halo rond limité au bouton
 * (l'effet « sans bordure » du système débordait sur la carte), et le bouton s'enfonce
 * légèrement sous le doigt.
 */
fun mediaButton(context: Context, icon: Int, iconDp: Int, boxDp: Int) = ImageView(context).apply {
  setImageResource(icon)
  scaleType = ImageView.ScaleType.FIT_CENTER
  val pad = context.dpi((boxDp - iconDp) / 2)
  setPadding(pad, pad, pad, pad)
  isClickable = true
  background = android.graphics.drawable.RippleDrawable(
    android.content.res.ColorStateList.valueOf(0x24FFFFFF),
    null,
    android.graphics.drawable.ShapeDrawable(android.graphics.drawable.shapes.OvalShape()),
  )
  setOnTouchListener { v, e ->
    when (e.actionMasked) {
      android.view.MotionEvent.ACTION_DOWN ->
        v.animate().scaleX(0.86f).scaleY(0.86f).setStartDelay(0).setDuration(160).setInterpolator(Motion.standard).start()
      android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
        v.springTo(600, spring = Motion.pop, scale = 1f)
    }
    false
  }
}

/** Barre de progression arrondie : piste claire, remplissage à la couleur de la pochette. */
/**
 * Barre de progression du lecteur. Touchable (0.6.8) quand le lecteur sait se déplacer dans le
 * morceau ([seekable]) : un toucher ou un glissement dans une bande large autour de la barre
 * (elle ne fait que 3 à 6 dp) y place la lecture. `StillLayout` repère ce toucher avant le
 * changement de page et le lui confie ([seekHit], [seekTouch]).
 */
class MediaProgress(context: Context) : View(context) {
  private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF; strokeCap = Paint.Cap.ROUND }
  private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCFFFFFF.toInt(); strokeCap = Paint.Cap.ROUND }
  /** Position venue du lecteur ; ignorée pendant un glissement et juste après (le lecteur suit). */
  var fraction = 0f
    set(v) {
      if (drag != null || SystemClock.uptimeMillis() < holdUntil) return
      if (v != field) { field = v; invalidate() }
    }
  /** Le lecteur accepte qu'on se déplace dans le morceau (et sa durée est connue). */
  var seekable = false
  /** Position choisie (0..1), au lâcher du doigt. */
  var onSeek: ((Float) -> Unit)? = null
  /** Position suivie pendant le glissement (pour afficher le temps). */
  var onScrub: ((Float) -> Unit)? = null
  private var drag: Float? = null
  private var holdUntil = 0L
  private val loc = IntArray(2)
  /** Style « Android » : trait ondulé jusqu'à la position, plat après, curseur en bâtonnet. */
  var stock = false
    set(v) { if (field != v) { field = v; invalidate() } }
  /** Style « One UI » : trait fin, curseur rond (plus gros pendant le glissement). */
  var oneui = false
    set(v) { if (field != v) { field = v; invalidate() } }
  /** Amplitude de l'onde (0 = plat, en pause). Immobile : pas de redessin continu. */
  private var wave = 1f
  private var waveAnim: ValueAnimator? = null
  private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
  }
  private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val path = android.graphics.Path()

  /** En lecture : onde ; en pause : trait plat. */
  fun setWaving(on: Boolean, animate: Boolean) {
    val to = if (on) 1f else 0f
    waveAnim?.cancel()
    if (!animate || !stock) { wave = to; invalidate(); return }
    waveAnim = ValueAnimator.ofFloat(wave, to).apply {
      duration = 500
      interpolator = Motion.standard
      addUpdateListener { wave = it.animatedValue as Float; invalidate() }
      start()
    }
  }

  /** Le toucher (coordonnées de l'écran) tombe-t-il dans la bande de la barre ? */
  fun seekHit(rawX: Float, rawY: Float): Boolean {
    if (!seekable || !isShown || width == 0 || alpha < 0.5f) return false
    getLocationOnScreen(loc)
    // 12 dp de part et d'autre : assez pour le doigt, sans mordre sur les boutons du dessous.
    val band = dp(12f)
    val cy = loc[1] + height / 2f
    return rawX >= loc[0] - dp(8f) && rawX <= loc[0] + width + dp(8f) && kotlin.math.abs(rawY - cy) <= band
  }

  /** Toucher confié par `StillLayout` : la barre suit le doigt, la lecture saute au lâcher. */
  fun seekTouch(ev: android.view.MotionEvent) {
    getLocationOnScreen(loc)
    val r = height / 2f
    val f = ((ev.rawX - loc[0] - r) / (width - 2 * r).coerceAtLeast(1f)).coerceIn(0f, 1f)
    when (ev.actionMasked) {
      android.view.MotionEvent.ACTION_DOWN -> {
        drag = f
        animate().cancel()
        if (!stock && !oneui) animate().scaleY(2.2f).setStartDelay(0).setDuration(180).setInterpolator(Motion.standard).start()
        onScrub?.invoke(f)
        invalidate()
      }
      android.view.MotionEvent.ACTION_MOVE -> { drag = f; onScrub?.invoke(f); invalidate() }
      android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
        val up = ev.actionMasked == android.view.MotionEvent.ACTION_UP
        drag = null
        if (up) {
          field(f)
          holdUntil = SystemClock.uptimeMillis() + 1500
          onSeek?.invoke(f)
        }
        springTo(700, spring = Motion.pop, scale = 1f)
        scaleX = 1f
        invalidate()
      }
    }
  }

  private fun field(v: Float) { holdUntil = 0L; drag = null; fraction = v }
  var fillColor: Int
    get() = fill.color
    set(v) { fill.color = v; invalidate() }

  override fun onDraw(canvas: Canvas) {
    track.color = if (oneui) 0x59FFFFFF else 0x33FFFFFF
    if (oneui) { drawOneUi(canvas); return }
    if (stock) { drawStock(canvas); return }
    val y = height / 2f
    val r = height / 2f
    track.strokeWidth = height.toFloat()
    fill.strokeWidth = height.toFloat()
    canvas.drawLine(r, y, width - r, y, track)
    val f = drag ?: fraction
    if (f > 0f) canvas.drawLine(r, y, r + (width - 2 * r) * f, y, fill)
  }

  private fun drawOneUi(canvas: Canvas) {
    val cy = height / 2f
    // Bouts du trait = ceux du toucher (seekTouch), à une demi-hauteur des bords.
    val left = height / 2f
    val right = width - height / 2f
    val x = left + (right - left) * (drag ?: fraction)
    track.strokeWidth = dp(4f)
    fill.strokeWidth = dp(4f)
    canvas.drawLine(left, cy, right, cy, track)
    if (x > left) canvas.drawLine(left, cy, x, cy, fill)
    val r = if (drag != null) dp(10f) else dp(8f)
    thumbPaint.color = (fill.color and 0x00FFFFFF) or (0x40 shl 24)
    canvas.drawCircle(x, cy, r + dp(3f), thumbPaint)
    thumbPaint.color = fill.color
    canvas.drawCircle(x, cy, r, thumbPaint)
  }

  private fun drawStock(canvas: Canvas) {
    val cy = height / 2f
    val sw = dp(3f)
    val left = dp(4f)
    val right = width - dp(4f)
    val f = drag ?: fraction
    val x = left + (right - left) * f
    track.strokeWidth = sw
    canvas.drawLine(x, cy, right, cy, track)
    wavePaint.color = fill.color
    wavePaint.strokeWidth = sw
    val amp = dp(2.2f) * wave
    val lambda = dp(20f)
    if (x > left) {
      path.reset()
      path.moveTo(left, cy)
      var px = left
      val step = dp(1.5f)
      while (px < x) {
        px = minOf(px + step, x)
        // L'onde s'aplatit juste avant le curseur, comme celle d'Android.
        val near = ((x - px) / dp(8f)).coerceIn(0f, 1f)
        path.lineTo(px, cy + amp * near * kotlin.math.sin(2.0 * Math.PI * (px - left) / lambda).toFloat())
      }
      canvas.drawPath(path, wavePaint)
    }
    thumbPaint.color = fill.color
    val tw = if (drag != null) dp(6f) else dp(4f)
    val th = if (drag != null) dp(22f) else dp(16f)
    canvas.drawRoundRect(x - tw / 2, cy - th / 2, x + tw / 2, cy + th / 2, tw / 2, tw / 2, thumbPaint)
  }
}
