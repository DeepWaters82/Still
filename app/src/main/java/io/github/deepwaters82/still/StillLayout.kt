package io.github.deepwaters82.still

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Disposition de l'écran de veille :
 * - paysage côte à côte : horloge et widgets à gauche, photo arrondie à droite ;
 * - portrait : photo en haut, horloge dessous ;
 * - plein écran : photo en fond, voile dégradé sous l'horloge ;
 * - sans photo : horloge seule, centrée (lecteur à droite en paysage).
 * Un toucher sur l'horloge met la photo en avant ([focus]) : elle occupe tout l'écran,
 * l'heure se réduit à une petite mention en bas.
 *
 * Tout cela forme la page principale ([main]). Les autres pages (grande horloge, agenda)
 * s'ajoutent par [addPage], en plein écran ; un glissement de côté qui suit le doigt
 * ([onPageDrag], [onPageRelease]) passe de l'une à l'autre.
 */
class StillLayout(context: Context) : ViewGroup(context) {
  val photo = PhotoFrame(context)
  val scrim = View(context)
  val info = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
  /** Petite heure affichée quand la photo est mise en avant. */
  val miniTime = TextView(context).apply {
    textSize = 22f
    typeface = Fonts.light
    setTextColor(0xF2FFFFFF.toInt())
    fontFeatureSettings = "tnum"
    setShadowLayer(dp(12f), 0f, dp(1f), 0x99000000.toInt())
  }
  /** En bas à gauche, à même la photo : l'heure (+ une petite pile discrète, ajoutée par la scène). */
  val mini = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = android.view.Gravity.CENTER_VERTICAL
    addView(miniTime)
    visibility = GONE
  }
  val card = NotificationCard(context)
  /** Assombrit tout ce qui est sous une grande carte (notification qui arrive). */
  val hush = View(context).apply {
    setBackgroundColor(0xFF000000.toInt())
    alpha = 0f
  }
  /** Bord de la photo fondu au noir, côté liste ancrée (la photo ne la touche plus net). */
  private val edge = View(context)
  private var edgeSide: Boolean? = null
  /** Liste des notifications, à droite (double toucher sur une notification). */
  val panel = NotificationPanel(context)
  /** Lecteur : sous l'horloge en portrait, à droite ou sur la photo en paysage. */
  val media = MediaCard(context)
  /** Petits points des pages, montrés pendant un glissement. */
  val dots = PageDots(context)
  /** Voile noir du mode nuit « écran éteint ». */
  /** Appel entrant (au centre) ou en cours (pastille en haut) : au-dessus de tout. */
  val call = CallView(context)
  val veil = View(context).apply {
    setBackgroundColor(0xFF000000.toInt())
    visibility = GONE
  }

  var showPhoto = false
  /** Photo gardée à cette place le temps de s'effacer, alors que la page n'en a déjà plus. */
  var holdPhoto: Rect? = null
  var fullBleed = false
  /** Flip à demi plié : la moitié du haut pour l'heure et la photo, celle du bas pour le lecteur. */
  var flex = false
  var landscape = true
    private set
  /** Rayon des coins de la photo au repos. */
  var photoRadius = 0f

  var onShape: (() -> Unit)? = null
  var onDoubleTap: (() -> Unit)? = null
  var onSingleTap: ((x: Float, y: Float) -> Unit)? = null
  /** Pages actives (sinon un glissement de côté sur la photo passe à la suivante). */
  var pagesOn = false
  var onPageDrag: ((dx: Float) -> Unit)? = null
  var onPageRelease: ((dx: Float, vx: Float) -> Unit)? = null

  private val photoRect = Rect()
  private val infoRect = Rect()
  private val mediaRect = Rect()
  /** Zone du lecteur (colonne, bande du bas…) : un toucher dans le vide l'y masque ou l'y ramène. */
  private val mediaZone = Rect()
  private var pad = 0

  /** 0 : disposition normale ; 1 : photo seule, plein écran. */
  private var focus = 0f
  private var focusAnim: ValueAnimator? = null
  val focused get() = focus > 0.5f

  private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
    override fun onDown(e: MotionEvent) = true
    override fun onDoubleTap(e: MotionEvent): Boolean {
      onDoubleTap?.invoke()
      return true
    }

    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
      onSingleTap?.invoke(e.x, e.y)
      return true
    }

    override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
      val start = e1 ?: return false
      if (showPhoto && abs(velocityX) > abs(velocityY) &&
        (focused || (!pagesOn && photoRect.contains(start.x.toInt(), start.y.toInt())))) {
        photo.next()
        return true
      }
      return false
    }
  })

  /**
   * La page principale : photo, voile dégradé, colonne de l'horloge, petite heure, lecteur.
   * Elle occupe tout l'écran ; ses éléments sont placés par [compute].
   */
  inner class MainArea : ViewGroup(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
      val w = MeasureSpec.getSize(widthMeasureSpec)
      val h = MeasureSpec.getSize(heightMeasureSpec)
      setMeasuredDimension(w, h)
      measureMain(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = layoutMain(r - l, b - t)
  }

  val main = MainArea()

  init {
    setBackgroundColor(Palette.BG)
    main.addView(photo)
    main.addView(edge)
    main.addView(scrim)
    main.addView(info)
    main.addView(mini)
    main.addView(media)
    addView(main)
    addView(dots)
    addView(hush)
    addView(card)
    addView(panel)
    addView(veil)
    addView(call)
    scrim.visibility = GONE
  }

  /** Ajoute une page plein écran (sous les points, la carte de notification et le voile). */
  fun addPage(v: View) {
    v.visibility = GONE
    addView(v, indexOfChild(dots))
  }

  override fun onTouchEvent(event: MotionEvent): Boolean = gestures.onTouchEvent(event)

  /** Le toucher tombe-t-il sur la colonne de l'horloge ? */
  fun inInfo(x: Float, y: Float) = infoRect.contains(x.toInt(), y.toInt())

  /** … ou sur la photo ? */
  fun inPhoto(x: Float, y: Float) = showPhoto && photoRect.contains(x.toInt(), y.toInt())

  /** … ou dans la zone du lecteur (gardée quand il est masqué, pour le ramener) ? */
  fun inMediaZone(x: Float, y: Float) = mediaZone.contains(x.toInt(), y.toInt())

  /** Met la photo en avant (ou revient à la disposition normale), en douceur. */
  fun focusPhoto(on: Boolean, animate: Boolean = true) {
    val target = if (on && showPhoto) 1f else 0f
    focusAnim?.cancel()
    if (!animate) { setFocus(target); return }
    focusAnim = ValueAnimator.ofFloat(focus, target).apply {
      duration = if (target > focus) 1200 else 1000
      interpolator = Motion.bounceSoft
      addUpdateListener { setFocus(it.animatedValue as Float) }
      start()
    }
  }

  private fun setFocus(f: Float) {
    focus = f
    // Les widgets s'effacent plus vite que la photo ne grandit.
    val fade = (1f - f * 1.6f).coerceIn(0f, 1f)
    info.transitionAlpha = fade
    media.transitionAlpha = fade
    scrim.transitionAlpha = (1f - f).coerceIn(0f, 1f)
    mini.visibility = if (f > 0f) VISIBLE else GONE
    mini.alpha = ((f - 0.45f) / 0.55f).coerceIn(0f, 1f)
    mini.translationY = (1f - mini.alpha) * dp(10f)
    // Les widgets effacés ne captent plus les touchers.
    val hidden = f > 0.5f
    media.isEnabled = !hidden
    info.isEnabled = !hidden
    requestLayout()
  }

  private var routeToSelf = false

  // --- Liste des notifications ancrée --------------------------------------------------

  private var fullW = 0
  private var fullH = 0
  /** La liste est-elle ancrée (à droite ou en bas) ? */
  var docked = false
    private set
  /** 0 : pas de liste ; 1 : liste en place (la page principale lui laisse la place). */
  private var dock = 0f
  private var dockAnim: ValueAnimator? = null
  private var heldTransition: android.animation.LayoutTransition? = null

  /** Avancée de la liste (0 : absente, 1 : en place), à chaque image : la pile y règle sa place. */
  var onDock: ((Float) -> Unit)? = null

  /** Ancre ou retire la liste ; la page principale se resserre ou s'élargit en douceur. */
  fun setDocked(on: Boolean, animate: Boolean) {
    val to = if (on) 1f else 0f
    if (on == docked && dockAnim?.isRunning != true && dock == to) return
    docked = on
    dockAnim?.cancel()
    if (on) { panel.visibility = VISIBLE; panel.opened(animate) } else panel.closed()
    if (!animate || !isLaidOut) {
      heldTransition?.let { info.layoutTransition = it }
      heldTransition = null
      setDock(to)
      if (!on) panel.visibility = GONE
      return
    }
    // La transition de la colonne rejouerait chaque image du resserrement.
    if (info.layoutTransition != null) { heldTransition = info.layoutTransition; info.layoutTransition = null }
    // Le lecteur change de place (à droite ↔ sous l'horloge) : il s'efface et revient.
    if (media.visibility == VISIBLE && (!showPhoto || fullBleed) && landscape && !flex) {
      media.animate().cancel()
      media.alpha = 0f
      media.animate().alpha(1f).setStartDelay(450).setDuration(800).setInterpolator(Motion.fade).start()
    }
    dockAnim = ValueAnimator.ofFloat(dock, to).apply {
      duration = if (on) 1100L else 900L
      interpolator = Motion.bounceSoft
      addUpdateListener { setDock(it.animatedValue as Float) }
      addListener(object : android.animation.AnimatorListenerAdapter() {
        private var cancelled = false
        override fun onAnimationCancel(a: android.animation.Animator) { cancelled = true }
        override fun onAnimationEnd(a: android.animation.Animator) {
          if (cancelled) return
          heldTransition?.let { info.layoutTransition = it }
          heldTransition = null
          if (!docked) panel.visibility = GONE
        }
      })
      start()
    }
  }

  private fun setDock(f: Float) {
    dock = f
    val k = 1f - f
    if (fullW >= fullH) {
      panel.translationY = 0f
      panel.translationX = k * (panel.measuredWidth + dpi(36))
    } else {
      panel.translationX = 0f
      panel.translationY = k * (panel.measuredHeight + dpi(36))
    }
    panel.alpha = f.coerceIn(0f, 1f)
    onDock?.invoke(f)
    requestLayout()
  }

  // Glissement entre les pages : repéré ici, avant les boutons, pour suivre le doigt.
  private val slop = ViewConfiguration.get(context).scaledTouchSlop
  private var downX = 0f
  private var downY = 0f
  private var pageable = false
  private var paging = false
  private var velocity: VelocityTracker? = null

  /** Le toucher a commencé dans la liste des notifications. */
  private var panelTouch = false
  /** … ou sur l'appel. */
  private var callTouch = false

  override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
    if (ev.actionMasked == MotionEvent.ACTION_DOWN) callTouch = call.isShown && call.wantsTouch(ev)
    if (callTouch) return super.dispatchTouchEvent(ev)
    // Écran éteint ou photo mise en avant : les touchers reviennent à l'écran, pas aux
    // boutons effacés (sauf sur une carte de notification visible).
    val veiled = veil.visibility == VISIBLE && veil.alpha > 0.5f
    if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
      panelTouch = !veiled && panel.isShown && panel.alpha > 0.5f &&
        ev.x >= panel.left + panel.translationX && ev.x < panel.right + panel.translationX &&
        ev.y >= panel.top + panel.translationY && ev.y < panel.bottom + panel.translationY
    }
    // Dans la liste : elle défile et reçoit ses touchers ; pas de changement de page.
    if (panelTouch) return super.dispatchTouchEvent(ev)
    // Barre de progression du lecteur : elle suit le doigt, pas de changement de page.
    if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
      seekBar = if (veiled || focused) null else findSeek(this, ev.rawX, ev.rawY)
    }
    seekBar?.let { bar ->
      bar.seekTouch(ev)
      if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) seekBar = null
      return true
    }
    if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
      val onCard = card.isShown && card.alpha > 0.5f &&
        ev.x >= card.left && ev.x < card.right && ev.y >= card.top && ev.y < card.bottom
      routeToSelf = veiled || (focused && !onCard)
      downX = ev.x
      downY = ev.y
      paging = false
      pageable = pagesOn && !veiled && !focused && !onCard
      velocity?.recycle()
      velocity = if (pageable) VelocityTracker.obtain() else null
    }
    if (pageable && pagePointer(ev)) return true
    return if (routeToSelf) onTouchEvent(ev) else super.dispatchTouchEvent(ev)
  }

  private var seekBar: MediaProgress? = null

  /** Une barre de progression touchable sous le doigt (lecteur ou page Lecteur) ? */
  private fun findSeek(g: android.view.ViewGroup, x: Float, y: Float): MediaProgress? {
    for (i in g.childCount - 1 downTo 0) {
      val v = g.getChildAt(i)
      if (v.visibility != VISIBLE || v.alpha <= 0f) continue
      if (v is MediaProgress) { if (v.seekHit(x, y)) return v }
      else if (v is android.view.ViewGroup) findSeek(v, x, y)?.let { return it }
    }
    return null
  }

  /** Suit un glissement de côté ; `true` quand il est pris en charge (les vues reçoivent CANCEL). */
  private fun pagePointer(ev: MotionEvent): Boolean {
    velocity?.addMovement(ev)
    val dx = ev.x - downX
    when (ev.actionMasked) {
      MotionEvent.ACTION_MOVE -> {
        if (!paging && abs(dx) > slop * 1.5f && abs(dx) > abs(ev.y - downY) * 1.3f) {
          paging = true
          // Les boutons et le détecteur de gestes oublient ce toucher.
          val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
          if (routeToSelf) onTouchEvent(cancel) else super.dispatchTouchEvent(cancel)
          cancel.recycle()
          parent?.requestDisallowInterceptTouchEvent(true)
        }
        if (paging) onPageDrag?.invoke(dx)
        return paging
      }
      MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
        if (!paging) return false
        paging = false
        val vt = velocity
        vt?.computeCurrentVelocity(1000)
        val vx = if (ev.actionMasked == MotionEvent.ACTION_UP) vt?.xVelocity ?: 0f else 0f
        vt?.recycle()
        velocity = null
        onPageRelease?.invoke(dx, vx)
        return true
      }
    }
    return paging
  }

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val w = MeasureSpec.getSize(widthMeasureSpec)
    val h = MeasureSpec.getSize(heightMeasureSpec)
    setMeasuredDimension(w, h)
    fullW = w
    fullH = h
    // Liste des notifications : à droite en paysage, en bas en portrait ; la page principale
    // lui laisse la place (rien n'est caché ni flouté dessous).
    val m = dpi(12)
    val cut = rootWindowInsets?.displayCutout
    val side = w >= h
    val pw = if (side) min(dpi(500), (w * 0.45f).toInt()) else w - 2 * m - (cut?.safeInsetLeft ?: 0) - (cut?.safeInsetRight ?: 0)
    val ph = if (side) h - 2 * m - (cut?.safeInsetTop ?: 0) - (cut?.safeInsetBottom ?: 0) else (h * 0.44f).toInt()
    exact(panel, pw, ph)
    val d = dock.coerceIn(0f, 1.1f)
    val mw = if (side) w - ((pw + m + (cut?.safeInsetRight ?: 0)) * d).toInt() else w
    val mh = if (side) h else h - ((ph + m + (cut?.safeInsetBottom ?: 0)) * d).toInt()
    // La page principale se recalcule à chaque mesure (photo mise en avant, lecteur…).
    main.forceLayout()
    exact(main, mw, mh)
    for (i in 0 until childCount) {
      val v = getChildAt(i)
      if (v !== main && v !== dots && v !== card && v !== panel && v.visibility != GONE) exact(v, w, h)
    }
    dots.measure(
      MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
      MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
    )
    val cw = context.bigCardWidth(fullW, fullH).coerceAtMost(w - dpi(24))
    card.measure(
      MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY),
      MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
    )
  }

  private fun measureMain(w: Int, h: Int) {
    compute(w, h)
    exact(photo, photoRect.width(), photoRect.height())
    // Fondu au noir du bord de la photo tourné vers la liste ancrée : à droite en paysage, en bas en portrait.
    val side = fullW >= fullH
    if (edgeSide != side) {
      edgeSide = side
      edge.background = GradientDrawable(
        if (side) GradientDrawable.Orientation.LEFT_RIGHT else GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(Palette.BG and 0x00FFFFFF, (Palette.BG and 0x00FFFFFF) or (0x99 shl 24), Palette.BG),
      )
    }
    val ew = if (side) min((photoRect.width() * 0.42f).toInt(), dpi(280)) else photoRect.width()
    val eh = if (side) photoRect.height() else min((photoRect.height() * 0.42f).toInt(), dpi(280))
    exact(edge, ew, eh)
    edge.alpha = if (showPhoto && !photoRect.isEmpty) dock.coerceIn(0f, 1f) else 0f
    exact(scrim, w, if (flex) h / 2 else h)
    exact(info, infoRect.width(), infoRect.height())
    if (media.visibility != GONE) exact(media, mediaRect.width(), mediaRect.height())
    if (mini.visibility != GONE) mini.measure(
      MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
      MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
    )
  }

  private fun exact(v: View, w: Int, h: Int) = v.measure(
    MeasureSpec.makeMeasureSpec(max(w, 0), MeasureSpec.EXACTLY),
    MeasureSpec.makeMeasureSpec(max(h, 0), MeasureSpec.EXACTLY),
  )

  private fun compute(w: Int, h: Int) {
    val wasLandscape = landscape
    // Orientation de l'écran entier (la page principale rétrécit quand la liste est ancrée).
    landscape = fullW >= fullH
    // Flip à demi plié : tout se range dans la moitié du haut (debout) ; le lecteur, en bas.
    val fh = if (flex) h / 2 else h
    val land = w >= fh
    pad = max(dpi(24), (min(w, fh) * 0.06f).toInt())
    val cut = rootWindowInsets?.displayCutout
    val l = pad + (cut?.safeInsetLeft ?: 0)
    val t = pad + (cut?.safeInsetTop ?: 0)
    val r = w - pad - (cut?.safeInsetRight ?: 0)
    val b = if (flex) fh - pad / 2 else h - pad - (cut?.safeInsetBottom ?: 0)
    val gap = pad
    areaBottom = if (flex) fh else h - (cut?.safeInsetBottom ?: 0)

    // Hauteur du lecteur (elle ne dépend presque pas de sa largeur).
    val mediaOn = media.visibility != GONE
    val mediaTop = mediaOn && !flex
    // Lecteur masqué d'un toucher : sa zone reste à sa place, pour le ramener d'un autre toucher.
    val ghost = !mediaOn && media.active
    val zoneOnly = ghost && !flex
    val wantPlace = mediaTop || zoneOnly
    mediaZone.setEmpty()
    val maxW = dpi(440)
    var mh = 0
    if (mediaOn || ghost) {
      // Colonne de droite sans photo : version haute du lecteur.
      // Liste ancrée sur la photo plein écran (0.7.0) : version haute aussi, comme sur la page
      // horloge ; en ligne, les grands boutons ne laissaient presque plus de place au titre.
      val under = docked && land && (fullBleed || !showPhoto)
      val tall = (!showPhoto || under) && land && !flex
      media.tall = tall
      // Sous l'heure, sur un écran bas (S23 en paysage : 312 dp utiles), la version haute prenait
      // presque toute la hauteur et l'horloge disparaissait (0.7.4) : version basse.
      media.low = under && (b - t) < dpi(340)
      val tw = if (tall && !under) min(r - (w * 0.56f).toInt() - gap / 2, maxW) else min(r - l, maxW)
      media.measure(
        MeasureSpec.makeMeasureSpec(tw, MeasureSpec.EXACTLY),
        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
      )
      mh = media.measuredHeight
    }
    // Lecteur centré dans une zone, collé en bas ou centré verticalement.
    // [over] : posé sur la photo ; sa zone est alors toute la bande du bas de la photo.
    fun place(al: Int, at: Int, ar: Int, ab: Int, bottom: Boolean, over: Boolean = false) {
      val mw = min(ar - al, maxW)
      val x = al + (ar - al - mw) / 2
      val y = if (bottom) ab - mh else at + (ab - at - mh) / 2
      mediaRect.set(x, y, x + mw, y + mh)
      // Autour du lecteur, jusqu'au bord de l'écran du côté où il est collé.
      val zt = if (bottom) y - (if (over) max(gap, dpi(56)) else gap / 2) else if (flex) fh else 0
      val zl = if (over) min(photoRect.left, al) else if (al <= l) 0 else al - gap / 2
      val zr = if (over || ar >= r) w else ar + dpi(14)
      mediaZone.set(zl, zt, zr, h)
    }
    val below = if (mediaTop) mh + gap / 2 else 0
    val inset = dpi(14)

    when {
      !showPhoto -> {
        photoRect.set(0, 0, 0, 0)
        if (land && mediaTop && !docked) {
          // Comme StandBy : l'heure à gauche, le lecteur à droite.
          val split = (w * 0.56f).toInt()
          infoRect.set(l, t, split - gap / 2, b)
          place(split + gap / 2, t, r, b, bottom = false)
        } else {
          infoRect.set(l, t, r, b - below)
          if (land && zoneOnly) {
            val split = (w * 0.56f).toInt()
            place(split + gap / 2, t, r, b, bottom = false)
          } else if (wantPlace) place(l, t, r, b, bottom = true)
        }
      }
      fullBleed -> {
        photoRect.set(0, 0, w, fh)
        if (land && docked) {
          // Liste ancrée (0.6.7) : comme la page horloge, le lecteur passe sous l'heure, de toute
          // la largeur restante (à droite, entre l'heure et la liste, il était trop étroit pour
          // son titre). Aligné à gauche, comme la colonne de l'heure sur la photo.
          infoRect.set(l, t, r, b - below)
          if (wantPlace) place(l, t, l + min(r - l, maxW), b, bottom = true, over = true)
        } else if (land) {
          infoRect.set(l, t, (w * 0.5f).toInt(), b)
          if (wantPlace) place((w * 0.5f).toInt() + gap / 2, t, r, b, bottom = true, over = true)
        } else {
          infoRect.set(l, (fh * 0.42f).toInt(), r, b - below)
          if (wantPlace) place(l, t, r, b, bottom = true)
        }
      }
      land -> {
        val split = (w * 0.46f).toInt()
        infoRect.set(l, t, split - gap / 2, b)
        photoRect.set(split + gap / 2, t, r, b)
        // Posé sur le bas de la photo.
        if (wantPlace) place(photoRect.left + inset, t, photoRect.right - inset, b - inset, bottom = true, over = true)
      }
      else -> {
        val split = (fh * 0.5f).toInt()
        photoRect.set(l, t, r, split - gap / 2)
        infoRect.set(l, split + gap / 2, r, b - below)
        if (wantPlace) place(l, t, r, b, bottom = true)
      }
    }
    holdPhoto?.let { photoRect.set(it) }
    // Moitié du bas d'un Flip plié : le lecteur, centré, à portée du pouce.
    if (flex && (mediaOn || ghost)) place(l, fh + pad, r, h - pad - (cut?.safeInsetBottom ?: 0), bottom = false)
    // Lecteur masqué (0.6.9) : en paysage, un toucher sur la moitié droite de l'écran le ramène.
    if (ghost && land && !flex) mediaZone.set(w / 2, 0, w, h)
    // Photo mise en avant : de sa place jusqu'à toute la zone.
    if (showPhoto && focus > 0f) {
      fun lerp(a: Int, b: Int) = (a + (b - a) * focus).toInt()
      photoRect.set(lerp(photoRect.left, 0), lerp(photoRect.top, 0), lerp(photoRect.right, w), lerp(photoRect.bottom, fh))
    }
    photo.radius = if (fullBleed) 0f else photoRadius * (1f - focus).coerceIn(0f, 1f)
    media.overPhoto = showPhoto && (land || fullBleed) && !flex
    scrimHeight = fh
    if (wasLandscape != landscape || scrimLand != land || scrim.background == null) {
      scrimLand = land
      scrim.background = GradientDrawable(
        if (land) GradientDrawable.Orientation.LEFT_RIGHT else GradientDrawable.Orientation.BOTTOM_TOP,
        intArrayOf(0xD9000000.toInt(), 0x8C000000.toInt(), 0x00000000),
      )
    }
    if (wasLandscape != landscape || !shaped) { shaped = true; post { onShape?.invoke() } }
  }

  /** Bas de la zone utile (moitié du haut d'un Flip plié), pour la petite heure. */
  private var areaBottom = 0
  private var scrimHeight = 0
  private var scrimLand = true
  private var shaped = false

  override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
    val w = r - l
    val h = b - t
    for (i in 0 until childCount) {
      val v = getChildAt(i)
      if (v !== main && v !== dots && v !== card && v !== panel && v.visibility != GONE) v.layout(0, 0, w, h)
    }
    main.layout(0, 0, main.measuredWidth, main.measuredHeight)
    // Les points, au milieu en bas.
    val cut = rootWindowInsets?.displayCutout
    val dy = h - (cut?.safeInsetBottom ?: 0) - pad / 2 - dots.measuredHeight
    val dx = (w - dots.measuredWidth) / 2
    dots.layout(dx, dy, dx + dots.measuredWidth, dy + dots.measuredHeight)
    // Au milieu de l'écran, comme StandBy ; dépliée, elle grandit des deux côtés.
    val cx = (w - card.measuredWidth) / 2
    val top = max((cut?.safeInsetTop ?: 0) + dpi(16), (h - card.measuredHeight) / 2)
    card.layout(cx, top, cx + card.measuredWidth, top + card.measuredHeight)
    val m = dpi(12)
    if (w >= h) {
      val pr = w - m - (cut?.safeInsetRight ?: 0)
      val pt = m + (cut?.safeInsetTop ?: 0)
      panel.layout(pr - panel.measuredWidth, pt, pr, pt + panel.measuredHeight)
    } else {
      val pl = m + (cut?.safeInsetLeft ?: 0)
      val pb = h - m - (cut?.safeInsetBottom ?: 0)
      panel.layout(pl, pb - panel.measuredHeight, pl + panel.measuredWidth, pb)
    }
  }

  private fun layoutMain(w: Int, h: Int) {
    photo.layout(photoRect.left, photoRect.top, photoRect.right, photoRect.bottom)
    if (edgeSide == true) edge.layout(photoRect.right - edge.measuredWidth, photoRect.top, photoRect.right, photoRect.bottom)
    else edge.layout(photoRect.left, photoRect.bottom - edge.measuredHeight, photoRect.right, photoRect.bottom)
    scrim.layout(0, 0, w, scrimHeight.takeIf { it > 0 } ?: h)
    info.layout(infoRect.left, infoRect.top, infoRect.right, infoRect.bottom)
    if (media.visibility != GONE) media.layout(mediaRect.left, mediaRect.top, mediaRect.right, mediaRect.bottom)
    if (mini.visibility != GONE) {
      val cut = rootWindowInsets?.displayCutout
      val x = pad + (cut?.safeInsetLeft ?: 0)
      val y = areaBottom - pad - mini.measuredHeight
      mini.layout(x, y, x + mini.measuredWidth, y + mini.measuredHeight)
    }
  }
}

/**
 * Points des pages, comme sur un écran d'accueil : la page actuelle allongée et claire.
 * Apparaissent pendant un glissement et s'effacent peu après.
 */
class PageDots(context: Context) : View(context) {
  private var count = 0
  private var index = 0
  private val on = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.TEXT }
  private val off = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.TEXT_3 }
  private val hide = Runnable { animate().alpha(0f).setDuration(1000).setInterpolator(Motion.fade).start() }

  init { alpha = 0f }

  /** Montre la page [i] sur [n] ; [linger] : s'efface seul un peu plus tard. */
  fun show(n: Int, i: Int, linger: Boolean) {
    if (n != count) { count = n; requestLayout() }
    index = i
    invalidate()
    removeCallbacks(hide)
    if (alpha < 1f) animate().alpha(1f).setDuration(350).setInterpolator(Motion.fade).start()
    if (linger) postDelayed(hide, 1400)
  }

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val d = dp(7f)
    val w = if (count == 0) 0f else (count - 1) * d * 2f + d * 2.6f
    setMeasuredDimension(w.toInt() + 2, (d + dp(8f)).toInt())
  }

  override fun onDraw(canvas: Canvas) {
    val d = dp(7f)
    var x = 0f
    val cy = height / 2f
    for (i in 0 until count) {
      val w = if (i == index) d * 2.6f else d
      canvas.drawRoundRect(x, cy - d / 2f, x + w, cy + d / 2f, d / 2f, d / 2f, if (i == index) on else off)
      x += w + d
    }
  }

  override fun onDetachedFromWindow() {
    removeCallbacks(hide)
    super.onDetachedFromWindow()
  }
}
