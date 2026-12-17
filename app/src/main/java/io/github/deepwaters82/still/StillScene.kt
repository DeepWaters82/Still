package io.github.deepwaters82.still

import android.animation.LayoutTransition
import android.content.Context
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.random.Random

/**
 * L'écran de veille lui-même, partagé par le DreamService et l'aperçu.
 * [onExit] : l'utilisateur demande à sortir (double toucher).
 * [onNight] : passage en mode nuit (pour baisser la luminosité).
 */
class StillScene(
  base: Context,
  private val onExit: () -> Unit,
  private val onNight: (Boolean) -> Unit = {},
) {
  private val ctx = ContextThemeWrapper(base, android.R.style.Theme_DeviceDefault)
  // Couleurs fixées avant la construction des vues.
  private val prefs = Prefs(base).also { Palette.use(base, it.materialYou) }
  val root = StillLayout(ctx)

  private val clockBox = FrameLayout(ctx)
  private val digital = DigitalClockView(ctx, prefs.bigBold)
  private val analog = AnalogClockView(ctx)
  private val date = TextView(ctx).apply {
    textSize = 19f
    setTextColor(Palette.TEXT_2)
    typeface = Fonts.regular
  }
  private val battery = BatteryWidget(ctx, prefs.batteryStyle)
  /** Petite pile de la pastille, quand la photo occupe tout l'écran. */
  private val miniBattery = BatteryWidget(ctx, prefs.batteryStyle, compact = true)
  private val pile = NotificationPile(ctx)
  private val media get() = root.media
  private val calls = CallLayer(root.call)
  private val notifications = NotificationLayer(root.card, pile, root.panel.takeIf { prefs.notifPanel })
  private val mediaWatcher = MediaWatcher(ctx) { media.bind(it); mediaPage.bind(it) }
  /** Pages plein écran : grande horloge, agenda, lecteur. */
  private val big = BigClockView(ctx, prefs.bigBold)
  private val calendar = CalendarPage(ctx)
  private val mediaPage = MediaPage(ctx)
  private var page = Prefs.PAGE_WIDGETS
  /** Page choisie d'un glissement pendant cet affichage. */
  private var userPage: Int? = null
  /** Aucune photo lisible : la page Photos disparaît. */
  private var photosEmpty = false
  /** Un changement de page est en cours (jusqu'à cet instant). */
  private var busyUntil = 0L

  private val handler = Handler(Looper.getMainLooper())
  /** Après la mise en relief, le voile sous la carte s'éclaircit un peu. */
  private val relaxHush = Runnable {
    if (root.hush.alpha > 0.3f) root.hush.animate().alpha(0.5f).setStartDelay(0).setDuration(1400)
      .setInterpolator(Motion.fade).start()
  }
  /** Position du téléphone : posé de côté, Flip à demi plié. */
  val posture = Posture(ctx) { updateFlex(animate = true) }
  /** Remis en portrait après avoir été en paysage (le rêve quitte, comme StandBy). */
  var onPortrait: (() -> Unit)? = null
  private var seenLandscape = false
  private var started = false
  private var exiting = false
  private var night: Boolean? = null
  private var photosLoaded = false
  private var startedAt = 0L

  private val minute = object : Runnable {
    override fun run() {
      tick()
      handler.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000 + 30)
    }
  }

  private val redPaint = Paint().apply {
    colorFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
      0.27f, 0.53f, 0.10f, 0f, 0f,
      0.02f, 0.04f, 0.01f, 0f, 0f,
      0f, 0f, 0f, 0f, 0f,
      0f, 0f, 0f, 1f, 0f,
    )))
  }

  init {
    clockBox.addView(digital, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    clockBox.addView(analog, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    showClock(prefs.analogClock, animate = false)

    val info = root.info
    info.addView(clockBox, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
    info.addView(date, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = ctx.dpi(2) })
    info.addView(battery, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = ctx.dpi(22) })
    val slot = PileSlot(ctx, pile)
    // Largeur de la pile : la colonne la place comme les autres widgets (centrée, ou à gauche sur la photo).
    info.addView(slot, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    root.onDock = { f -> slot.fraction = 1f - f }
    // Les widgets qui glissent d'une disposition à l'autre peuvent sortir un instant de leur colonne.
    info.clipChildren = false
    info.clipToPadding = false
    root.main.clipChildren = false
    // Les widgets qui apparaissent ou disparaissent font glisser les autres en douceur.
    info.layoutTransition = LayoutTransition().apply {
      enableTransitionType(LayoutTransition.CHANGING)
      setDuration(900)
      setInterpolator(LayoutTransition.CHANGING, Motion.bounceSoft)
      setInterpolator(LayoutTransition.CHANGE_APPEARING, Motion.bounceSoft)
      setInterpolator(LayoutTransition.CHANGE_DISAPPEARING, Motion.bounceSoft)
      setStartDelay(LayoutTransition.APPEARING, 180)
    }

    // Chiffres épais partout (petite heure sur la photo comprise) quand ce style est choisi.
    if (prefs.bigBold) root.miniTime.typeface = Fonts.clockBold
    battery.visibility = if (prefs.showBattery) View.VISIBLE else View.GONE
    if (prefs.showBattery) root.mini.addView(miniBattery, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = ctx.dpi(12) })
    root.fullBleed = prefs.fullBleed
    root.photoRadius = if (prefs.fullBleed) 0f else ctx.dp(28f)
    root.photo.intervalMs = prefs.photoSeconds * 1000L
    root.photo.onEmpty = {
      photosEmpty = true
      if (prefs.pages && page == Prefs.PAGE_PHOTO) showPage(pageList().first()) else setPhotos(false)
    }
    big.show(prefs.bigAnalog, animate = false)
    root.addPage(big)
    root.addPage(calendar)
    root.addPage(mediaPage)
    root.pagesOn = prefs.pages
    root.onPageDrag = ::onPageDrag
    root.onPageRelease = ::onPageRelease
    // Sous une carte de notification, tout s'assombrit (davantage à l'arrivée), puis revient.
    notifications.onCard = { on ->
      handler.removeCallbacks(relaxHush)
      root.hush.animate().cancel()
      root.hush.animate().alpha(if (on) 0.72f else 0f).setStartDelay(0)
        .setDuration(if (on) 650L else 1200L).setInterpolator(Motion.fade).start()
      if (on) handler.postDelayed(relaxHush, 2_200)
      big.dim(on)
      calendar.dim(on)
      mediaPage.dim(on)
    }
    root.onShape = {
      align()
      updateFlex(animate = started)
      if (root.landscape) seenLandscape = true
      else if (seenLandscape && started) onPortrait?.invoke()
    }
    media.onToggle = ::toggleMedia
    media.onActive = ::onMediaActive
    root.onDoubleTap = { onExit() }
    root.onSingleTap = ::onTap
    // Un appel la nuit, écran éteint : le voile se lève le temps de l'appel.
    calls.onShown = { on ->
      if (on && root.veil.visibility == View.VISIBLE) {
        handler.removeCallbacks(hideVeil)
        asleep(false)
        root.veil.animate().alpha(0f).setStartDelay(0).setDuration(900).setInterpolator(Motion.fade).start()
      } else if (!on && root.veil.visibility == View.VISIBLE) {
        handler.removeCallbacks(hideVeil)
        handler.postDelayed(hideVeil, 6_000)
      }
    }
    notifications.restoreList(prefs.notifDocked && prefs.showNotifications)
    notifications.onListMode = { on ->
      prefs.notifDocked = on
      root.setDocked(on && isMain(page), animate = true)
    }
    setPhotos(false)
  }

  fun start() {
    if (started) return
    started = true
    exiting = false
    startedAt = System.currentTimeMillis()
    running++
    seenLandscape = root.width > 0 && root.landscape
    if (prefs.flipMode == Prefs.FLIP_AUTO) posture.watchHinge()
    updateFlex(animate = false)
    // Option décochée (par défaut depuis la 0.7.7) : la règle « Still » d'une version précédente
    // disparaît des modes du système.
    if (prefs.hideBanners) Quiet.on(ctx.applicationContext) else Quiet.remove(ctx.applicationContext)
    night = null
    photosLoaded = false
    photosEmpty = false
    userPage = null
    if (prefs.pages && calendarWanted()) calendar.start()
    // Lecteur branché avant le choix de la page, pour que la page Lecteur puisse être reprise.
    media.oneui = prefs.mediaOneUi
    media.stock = prefs.mediaStock
    mediaPage.oneui = prefs.mediaOneUi
    mediaPage.stock = prefs.mediaStock
    if (prefs.showMedia) mediaWatcher.start()
    tick()
    if (prefs.showNotifications) notifications.start()
    // 0.7.8 (demandé) : plus de carte ni de pastille d'appel de Still ; l'écran d'appel et les
    // notifications du système s'en chargent. Les appels manqués restent dans les notifications.
    handler.postDelayed(minute, 60_000 - System.currentTimeMillis() % 60_000 + 30)
    enter()
  }

  fun stop() {
    if (!started) return
    started = false
    running = (running - 1).coerceAtLeast(0)
    if (running == 0) Quiet.off(ctx.applicationContext)
    posture.stopHinge()
    posture.stopUpright()
    handler.removeCallbacksAndMessages(null)
    root.photo.stop()
    stopShift()
    calendar.stop()
    notifications.stop()
    calls.stop()
    stopTestCalls()
    mediaWatcher.stop()
  }

  /** Sortie douce, puis [done]. */
  fun exit(done: () -> Unit) {
    if (exiting) return
    exiting = true
    root.animate().cancel()
    root.animate().alpha(0f).scaleX(0.975f).scaleY(0.975f)
      .setDuration(700).setInterpolator(Motion.exit)
      .withEndAction {
        stop()
        // Reste noir jusqu'à la fin (le rêve peut encore pivoter avant de se fermer).
        root.visibility = View.INVISIBLE
        done()
      }
      .start()
  }

  // --- Entrée ---------------------------------------------------------------

  private fun enter() {
    root.alpha = 0f
    root.scaleX = 1f
    root.scaleY = 1f
    root.animate().alpha(1f).setDuration(1600).setInterpolator(Motion.fade).start()
    val info = root.info
    for (i in 0 until info.childCount) {
      val v = info.getChildAt(i)
      v.alpha = 0f
      v.translationY = ctx.dp(26f)
      v.springTo(1500, delay = 300L + i * 130L, y = 0f, alpha = 1f)
    }
    root.photo.alpha = 0f
    root.photo.scaleX = 1.05f
    root.photo.scaleY = 1.05f
    root.photo.springTo(2200, delay = 500, spring = Motion.bounceSoft, scale = 1f, alpha = 1f)
    if (root.docked) {
      root.panel.alpha = 0f
      root.panel.translationX = ctx.dp(40f)
      root.panel.springTo(1600, delay = 450, x = 0f, alpha = 1f)
    }
  }

  // --- Horloge, date, nuit ----------------------------------------------------

  private fun tick() {
    digital.tick()
    big.tick()
    calendar.tick()
    root.miniTime.text = SimpleDateFormat(if (DateFormat.is24HourFormat(ctx)) "HH:mm" else "h:mm", Locale.getDefault()).format(Date())
    val pattern = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM")
    date.setTextSoft(SimpleDateFormat(pattern, Locale.getDefault()).format(Date())
      .replaceFirstChar { it.titlecase(Locale.getDefault()) })
    if (prefs.showBattery) { battery.refresh(); miniBattery.refresh() }
    checkNight()
    // Léger déplacement à chaque minute contre le marquage des écrans OLED.
    val r = ctx.dp(5f)
    val v = when (page) {
      Prefs.PAGE_BIG -> big.face
      Prefs.PAGE_CALENDAR -> calendar.content
      Prefs.PAGE_MEDIA -> mediaPage.content
      else -> root.info
    }
    shiftTarget = v
    shiftFrom[0] = v.translationX; shiftFrom[1] = v.translationY
    shiftTo[0] = Random.nextFloat() * 2 * r - r; shiftTo[1] = Random.nextFloat() * 2 * r - r
    shiftStart = android.os.SystemClock.uptimeMillis()
    shift.start()
  }

  /**
   * Le déplacement anti-marquage (quelques pixels en 4 s) à 12 images/s : à cette lenteur,
   * l'œil ne voit aucune différence avec les 120 images/s d'une animation ordinaire.
   */
  private val shiftFrom = FloatArray(2)
  private val shiftTo = FloatArray(2)
  private var shiftStart = 0L
  private var shiftTarget: View = root.info
  private val shift: SlowTicker = SlowTicker(root, 12) {
    val t = ((android.os.SystemClock.uptimeMillis() - shiftStart) / 4000f).coerceIn(0f, 1f)
    val k = Motion.fade.getInterpolation(t)
    shiftTarget.translationX = shiftFrom[0] + (shiftTo[0] - shiftFrom[0]) * k
    shiftTarget.translationY = shiftFrom[1] + (shiftTo[1] - shiftFrom[1]) * k
    if (shiftTarget === root.info) root.panel.nudge(shiftTarget.translationX, shiftTarget.translationY)
    if (t >= 1f) stopShift()
  }
  private fun stopShift() = shift.stop()

  private fun checkNight() {
    val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val n = prefs.nightMode != Prefs.NIGHT_NONE && (h >= 22 || h < 7)
    if (n == night) return
    val first = night == null
    night = n
    if (first) applyNight(n)
    else root.animate().alpha(0f).setDuration(1300).setInterpolator(Motion.fade).withEndAction {
      applyNight(n)
      root.animate().alpha(1f).setDuration(2000).setInterpolator(Motion.fade).start()
    }.start()
  }

  private fun applyNight(on: Boolean) {
    root.setLayerType(if (on) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE, if (on) redPaint else null)
    // « Écran éteint » : tout noir (pixels OLED éteints) ; un toucher montre l'heure un instant.
    handler.removeCallbacks(hideVeil)
    root.veil.animate().cancel()
    root.veil.alpha = 1f
    root.veil.visibility = if (on && prefs.nightMode == Prefs.NIGHT_OFF) View.VISIBLE else View.GONE
    asleep(root.veil.visibility == View.VISIBLE)
    if (on) root.focusPhoto(false, animate = false)
    onNight(on)
    settlePage()
  }

  // --- Pages ----------------------------------------------------------------

  private fun photosWanted() = night == false && prefs.showPhotos && PhotoSource.hasAccess(ctx) && !photosEmpty
  private fun calendarWanted() = prefs.showCalendar && CalendarPage.hasAccess(ctx)

  /** Pages disponibles, dans l'ordre (écran unique : la seule page principale). */
  private fun pageList(): List<Int> = if (!prefs.pages) listOf(Prefs.PAGE_PHOTO) else buildList {
    if (prefs.pagePhoto && photosWanted()) add(Prefs.PAGE_PHOTO)
    if (prefs.pageWidgets) add(Prefs.PAGE_WIDGETS)
    // Le lecteur plein écran n'existe que pendant une lecture.
    if (prefs.pageMedia && media.active) add(Prefs.PAGE_MEDIA)
    // « La nuit, grande horloge » la garde la nuit même si elle est décochée.
    if (prefs.pageBig || (night == true && prefs.nightBigClock)) add(Prefs.PAGE_BIG)
    if (calendarWanted()) add(Prefs.PAGE_CALENDAR)
    // Seule la page photo est gardée mais elle n'a rien à montrer (nuit, pas de photo) : l'horloge.
    if (none { it != Prefs.PAGE_MEDIA }) add(0, Prefs.PAGE_WIDGETS)
  }

  /**
   * Choisit la page à l'ouverture ou au passage jour/nuit : grande horloge la nuit si demandé,
   * sinon la page choisie pendant cet affichage, sinon la dernière vue, sinon la première.
   */
  private fun settlePage() {
    val list = pageList()
    val chosen = userPage
    val p = when {
      !prefs.pages -> Prefs.PAGE_PHOTO
      night == true && prefs.nightBigClock -> Prefs.PAGE_BIG
      chosen != null && chosen in list -> chosen
      prefs.resumePage && prefs.lastPage in list -> prefs.lastPage
      else -> list.first()
    }
    showPage(p)
  }

  private fun pageView(p: Int): View = when (p) {
    Prefs.PAGE_BIG -> big
    Prefs.PAGE_CALENDAR -> calendar
    Prefs.PAGE_MEDIA -> mediaPage
    else -> root.main
  }

  /** Affiche la page [p] d'un coup. Photos et horloge partagent la page principale. */
  private fun showPage(p: Int, keep: View? = null) {
    page = p
    for (v in listOf(root.main, big, calendar, mediaPage)) {
      if (v === keep) continue
      v.animate().cancel()
      v.translationX = 0f
      v.alpha = 1f
    }
    val onMain = p == Prefs.PAGE_PHOTO || p == Prefs.PAGE_WIDGETS
    root.main.visibility = if (onMain) View.VISIBLE else View.INVISIBLE
    big.visibility = if (p == Prefs.PAGE_BIG) View.VISIBLE else View.GONE
    calendar.visibility = if (p == Prefs.PAGE_CALENDAR) View.VISIBLE else View.GONE
    mediaPage.visibility = if (p == Prefs.PAGE_MEDIA) View.VISIBLE else View.GONE
    // [keep] reste à l'écran : la page qui s'en va ou celle qui arrive déjà.
    keep?.visibility = View.VISIBLE
    root.setDocked(notifications.listMode && onMain, animate = false)
    // Les photos ne tournent que sur leur page.
    val photos = p == Prefs.PAGE_PHOTO && photosWanted()
    setPhotos(photos)
    if (photos) loadPhotos() else root.photo.stop()
    photoAwayAnim?.cancel()
    setPhotoAway(0f)
  }

  // --- Photo floutée : passage de la page photo aux autres --------------------------------

  /** 0 = photo nette ; 1 = photo floutée et effacée (elle s'éloigne). */
  private var photoAway = 0f
  private var photoAwayAnim: android.animation.ValueAnimator? = null

  private fun setPhotoAway(f: Float) {
    photoAway = f
    root.photo.transitionAlpha = (1f - f).coerceIn(0f, 1f)
    // Le dégradé de lisibilité sur la photo part avec elle.
    root.scrim.transitionAlpha = root.photo.transitionAlpha
    blur(root.photo, 40f * f)
  }

  private fun animatePhotoAway(to: Float, duration: Long, delay: Long = 0, end: (() -> Unit)? = null) {
    photoAwayAnim?.cancel()
    photoAwayAnim = android.animation.ValueAnimator.ofFloat(photoAway, to).apply {
      this.duration = duration
      startDelay = delay
      interpolator = Motion.fade
      addUpdateListener { setPhotoAway(it.animatedValue as Float) }
      if (end != null) addListener(object : android.animation.AnimatorListenerAdapter() {
        private var cancelled = false
        override fun onAnimationCancel(a: android.animation.Animator) { cancelled = true }
        override fun onAnimationEnd(a: android.animation.Animator) { if (!cancelled) end() }
      })
      start()
    }
  }

  private fun isMain(p: Int) = p == Prefs.PAGE_PHOTO || p == Prefs.PAGE_WIDGETS

  /** Les widgets de la page principale (horloge, date, pile, notifications, lecteur). */
  private fun widgets(): List<View> = buildList {
    val info = root.info
    for (i in 0 until info.childCount) info.getChildAt(i).takeIf { it.visibility == View.VISIBLE }?.let(::add)
    if (root.media.visibility == View.VISIBLE) add(root.media)
  }

  private fun rectOf(v: View): android.graphics.RectF {
    val l = IntArray(2)
    v.getLocationInWindow(l)
    val x = l[0] - v.translationX
    val y = l[1] - v.translationY
    return android.graphics.RectF(x, y, x + v.width, y + v.height)
  }

  /** Après la prochaine mise en page, avant d'afficher l'image suivante. */
  private fun afterLayout(block: () -> Unit) {
    val vto = root.main.viewTreeObserver
    vto.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
      override fun onPreDraw(): Boolean {
        root.main.viewTreeObserver.removeOnPreDrawListener(this)
        block()
        return true
      }
    })
  }

  /**
   * Photos ↔ Horloge et widgets (la même page principale) : pas de glissement de page.
   * En quittant la photo, elle se floute et s'efface, puis chaque widget glisse en ressort de
   * son ancienne place à la nouvelle (et l'horloge change de taille en douceur) ; en y
   * revenant, les widgets glissent de côté pendant que la photo se précise.
   */
  private fun morphMain(p: Int) {
    busyUntil = android.os.SystemClock.uptimeMillis() + 1500
    val toPhoto = p == Prefs.PAGE_PHOTO
    val kids = widgets()
    for (v in kids) { v.animate().cancel(); v.translationX = 0f; v.translationY = 0f; v.scaleX = 1f; v.scaleY = 1f }
    val before = kids.map(::rectOf)
    val a0 = root.main.alpha
    val x0 = root.main.translationX
    val ph = root.photo
    val held = if (!toPhoto && ph.isShown && ph.width > 0) android.graphics.Rect(ph.left, ph.top, ph.right, ph.bottom) else null
    val away = photoAway
    // La transition de la colonne ferait glisser les widgets une seconde fois.
    val lt = root.info.layoutTransition
    root.info.layoutTransition = null
    showPage(p)
    // La page suit encore le doigt : elle revient en place pendant le passage.
    root.main.alpha = a0
    root.main.translationX = x0
    root.main.springTo(900, x = 0f, alpha = 1f)
    if (toPhoto) {
      setPhotoAway(1f)
      animatePhotoAway(0f, 1400, delay = 150)
    } else if (held != null) {
      // La photo reste à sa place le temps de se flouter et de s'effacer, pendant que les
      // widgets glissent déjà vers leur nouvelle place : un seul mouvement, pas deux à la suite.
      root.holdPhoto = held
      ph.visibility = View.VISIBLE
      if (root.fullBleed) root.scrim.visibility = View.VISIBLE
      setPhotoAway(away)
      animatePhotoAway(1f, 850) {
        root.holdPhoto = null
        ph.visibility = View.GONE
        root.scrim.visibility = View.GONE
        setPhotoAway(0f)
        root.requestLayout()
      }
    }
    afterLayout {
      root.info.layoutTransition = lt
      glide(kids, before)
    }
  }

  /** Chaque widget part de son ancienne place (et taille) et rejoint la nouvelle en ressort. */
  private fun glide(kids: List<View>, before: List<android.graphics.RectF>) {
    kids.forEachIndexed { i, v ->
      if (!v.isShown || v.width == 0) return@forEachIndexed
      val a = before[i]
      if (a.width() <= 0f || a.height() <= 0f) return@forEachIndexed
      val b = rectOf(v)
      val dx = a.centerX() - b.centerX()
      val dy = a.centerY() - b.centerY()
      val s = if (v === clockBox) minOf(a.width() / b.width(), a.height() / b.height()).coerceIn(0.7f, 1.4f) else 1f
      if (kotlin.math.abs(dx) < 1f && kotlin.math.abs(dy) < 1f && kotlin.math.abs(s - 1f) < 0.01f) return@forEachIndexed
      v.translationX = dx
      v.translationY = dy
      v.scaleX = s
      v.scaleY = s
      v.springTo(1200, delay = i * 60L, x = 0f, y = 0f, scale = 1f)
    }
  }

  /** Arrivée sur l'horloge depuis une autre page : les widgets suivent, un peu en retard (parallaxe). */
  private fun cascade(dir: Int) {
    val w = root.width.toFloat()
    widgets().forEachIndexed { i, v ->
      v.animate().cancel()
      if (v === root.media) {
        // Le lecteur, voisin de l'horloge, monte au lieu de glisser : ils ne se croisent pas.
        v.translationY = v.dp(22f)
        v.springTo(1300, delay = 160, y = 0f)
      } else {
        v.translationX = dir * w * 0.03f * (1f + i * 0.6f)
        v.springTo(1300, delay = 40L + i * 70L, x = 0f)
      }
    }
  }

  /** Le doigt glisse : la page le suit (freinée au bout de la liste). */
  private fun onPageDrag(dx: Float) {
    if (android.os.SystemClock.uptimeMillis() < busyUntil) return
    val list = pageList()
    val i = list.indexOf(page).coerceAtLeast(0)
    val edge = (if (dx < 0) i + 1 else i - 1) !in list.indices
    val w = root.width.toFloat().coerceAtLeast(1f)
    val v = pageView(page)
    v.animate().cancel()
    v.translationX = if (edge) dx * 0.12f else dx * 0.45f
    v.alpha = if (edge) 1f else 1f - (kotlin.math.abs(dx) / w * 1.4f).coerceAtMost(0.85f)
    if (page == Prefs.PAGE_PHOTO && !edge) {
      photoAwayAnim?.cancel()
      setPhotoAway((kotlin.math.abs(dx) / w * 1.2f).coerceAtMost(0.5f))
    }
    root.dots.show(list.size, i, linger = false)
  }

  /** Doigt levé : page suivante si le geste est assez long (ou vif), sinon retour en place. */
  private fun onPageRelease(dx: Float, vx: Float) {
    val list = pageList()
    val i = list.indexOf(page).coerceAtLeast(0)
    val dir = if (dx < 0) 1 else -1
    val target = i + dir
    val w = root.width.toFloat()
    val far = kotlin.math.abs(dx) > w * 0.16f || (kotlin.math.abs(vx) > 700 && (vx < 0) == (dx < 0))
    if (target !in list.indices || !far || android.os.SystemClock.uptimeMillis() < busyUntil) {
      pageView(page).springTo(800, x = 0f, alpha = 1f)
      if (photoAway > 0f) animatePhotoAway(0f, 700)
      root.dots.show(list.size, i, linger = true)
      return
    }
    goTo(list[target], dir, list)
  }

  /** Change de page : l'actuelle file du côté du geste, la nouvelle arrive de l'autre. */
  private fun goTo(p: Int, dir: Int, list: List<Int>, remember: Boolean = true) {
    busyUntil = android.os.SystemClock.uptimeMillis() + 1100
    if (remember) {
      userPage = p
      prefs.lastPage = p
    }
    root.dots.show(list.size, list.indexOf(p), linger = true)
    if (isMain(page) && isMain(p) && page != p) { morphMain(p); return }
    val w = root.width.toFloat()
    // La photo ne file pas d'un bloc : elle se floute en s'effaçant (et se précise en revenant).
    val fromPhoto = page == Prefs.PAGE_PHOTO
    val page0 = page
    if (fromPhoto) {
      busyUntil += 200
      animatePhotoAway(1f, 500)
    }
    if (root.docked && !isMain(p)) root.panel.animate().alpha(0f).setStartDelay(0).setDuration(300).setInterpolator(Motion.exit).start()
    val old = pageView(page)
    val new = pageView(p)
    val exitX = -dir * w * if (fromPhoto) 0.1f else 0.22f
    val exitMs = if (fromPhoto) 550L else 450L
    // La nouvelle page arrive pendant que l'ancienne s'en va : elles se croisent, sans vide.
    fun enter() {
      new.animate().cancel()
      new.translationX = dir * w * 0.16f
      new.alpha = 0f
      new.springTo(1150, delay = 140, x = 0f, alpha = 1f)
    }
    // L'ancienne page s'efface vite (moitié du temps) et continue de glisser : les deux ne se
    // superposent qu'un instant, sans image fantôme (deux titres l'un sur l'autre).
    fun leave(v: View, end: () -> Unit) {
      v.animate().cancel()
      v.animate().alpha(0f).setStartDelay(0).setDuration(exitMs / 2).setInterpolator(Motion.exit).start()
      v.animate().translationX(exitX).setStartDelay(0).setDuration(exitMs)
        .setInterpolator(Motion.exit).withEndAction(end).start()
    }
    if (old === root.main) {
      // La page principale garde sa photo et sa liste jusqu'à ce qu'elle soit partie.
      new.visibility = View.VISIBLE
      enter()
      leave(old) { showPage(p, keep = new) }
      return
    }
    showPage(p, keep = old)
    enter()
    leave(old) {
      if (old !== pageView(page)) old.visibility = View.GONE
      old.translationX = 0f
      old.alpha = 1f
    }
    if (p == Prefs.PAGE_PHOTO) {
      setPhotoAway(1f)
      animatePhotoAway(0f, 1400, delay = 150)
    }
    if (p == Prefs.PAGE_WIDGETS) cascade(dir)
    if (root.docked && !isMain(page0)) {
      root.panel.alpha = 0f
      root.panel.animate().alpha(1f).setStartDelay(250).setDuration(900).setInterpolator(Motion.fade).start()
    }
  }

  private fun loadPhotos() {
    if (photosLoaded) return
    photosLoaded = true
    val albums = prefs.albums
    Thread {
      val list = PhotoSource.photos(ctx, albums)
      handler.post { if (started && night == false) root.photo.start(list) }
    }.start()
  }

  private fun setPhotos(on: Boolean) {
    root.holdPhoto = null
    if (!on) { photosLoaded = false; root.focusPhoto(false, animate = false) }
    root.showPhoto = on
    root.photo.visibility = if (on) View.VISIBLE else View.GONE
    root.scrim.visibility = if (on && root.fullBleed) View.VISIBLE else View.GONE
    root.requestLayout()
    align()
  }

  /**
   * Le lecteur apparaît ou disparaît. Quand cela déplace l'horloge (pas de photo à droite),
   * la colonne s'efface d'abord puis revient à sa nouvelle place : aucun saut visible.
   */
  private fun toggleMedia(on: Boolean) {
    val info = root.info
    val moves = !(root.showPhoto && root.landscape) && System.currentTimeMillis() - startedAt > 1500
    if (on) {
      val reveal = Runnable {
        media.visibility = View.VISIBLE
        media.alpha = 0f
        media.translationY = ctx.dp(20f)
        root.requestLayout()
        media.springTo(1200, delay = 200, y = 0f, alpha = 1f)
        if (moves) info.animate().setStartDelay(90).alpha(1f).setDuration(1000).setInterpolator(Motion.fade).start()
      }
      if (moves) info.animate().setStartDelay(0).alpha(0f).setDuration(400).setInterpolator(Motion.exit)
        .withEndAction(reveal).start()
      else reveal.run()
    } else {
      media.animate().setStartDelay(0).alpha(0f).translationY(ctx.dp(12f)).setDuration(550)
        .setInterpolator(Motion.exit).withEndAction {
          if (moves) info.alpha = 0f
          media.visibility = View.GONE
          media.translationY = 0f
          root.requestLayout()
          if (moves) info.animate().setStartDelay(120).alpha(1f).setDuration(1000).setInterpolator(Motion.fade).start()
        }.start()
    }
  }

  /** Fin de la lecture pendant que sa page est affichée : retour à l'horloge (sans l'enregistrer). */
  private fun onMediaActive(on: Boolean) {
    if (on || !started || page != Prefs.PAGE_MEDIA) return
    val list = pageList()
    val target = if (Prefs.PAGE_WIDGETS in list) Prefs.PAGE_WIDGETS else list.first()
    goTo(target, -1, list, remember = false)
  }

  // --- Touchers -------------------------------------------------------------

  private val hideVeil = Runnable {
    root.veil.animate().alpha(1f).setStartDelay(0).setDuration(2000).setInterpolator(Motion.fade)
      .withEndAction { if (root.veil.visibility == View.VISIBLE) asleep(true) }.start()
  }

  /**
   * Sous le voile noir opaque, l'horloge et la pile sont masquées : la trotteuse, l'éclair
   * et les chiffres cessent de se redessiner (rien ne se voit, autant ne rien calculer).
   */
  private fun asleep(on: Boolean) {
    root.info.visibility = if (on) View.INVISIBLE else View.VISIBLE
    big.asleep(on)
    mediaPage.asleep(on)
  }

  /**
   * Un toucher : la nuit, écran éteint, montre l'heure quelques secondes ; sur l'horloge,
   * met la photo en avant (seulement s'il y en a une) ; photo en avant, revient à l'horloge ;
   * autour du lecteur, le masque ou le ramène.
   */
  private fun onTap(x: Float, y: Float) {
    if (root.veil.visibility == View.VISIBLE) {
      asleep(false)
      root.veil.animate().alpha(0f).setStartDelay(0).setDuration(1300).setInterpolator(Motion.fade).start()
      handler.removeCallbacks(hideVeil)
      handler.postDelayed(hideVeil, 6_000)
      return
    }
    if (page == Prefs.PAGE_BIG || page == Prefs.PAGE_CALENDAR || page == Prefs.PAGE_MEDIA) return
    if (root.focused) root.focusPhoto(false)
    // Lecteur masqué d'un toucher sur sa carte : il revient d'un toucher dans sa zone
    // (en paysage, la moitié droite de l'écran ; en portrait, la bande du bas).
    else if (media.active && media.dismissed && root.inMediaZone(x, y)) media.dismissed = false
    else if (root.showPhoto && root.inInfo(x, y)) root.focusPhoto(true)
    // Avec les pages, le glissement change de page : un toucher sur la photo passe à la suivante.
    else if (prefs.pages && root.inPhoto(x, y)) root.photo.next()
  }

  /** Le Flip est-il à demi plié (ou le mode Flip forcé) ? */
  fun flexAllowed() = when (prefs.flipMode) {
    Prefs.FLIP_ALWAYS -> true
    Prefs.FLIP_NEVER -> false
    else -> posture.halfFolded
  }

  /** Disposition Flip seulement en portrait (charnière horizontale), en fondu. */
  private fun updateFlex(animate: Boolean) {
    val want = flexAllowed() && root.width > 0 && !root.landscape
    if (want == root.flex) return
    if (!animate) { root.flex = want; root.requestLayout(); return }
    root.animate().cancel()
    root.animate().alpha(0f).setStartDelay(0).setDuration(400).setInterpolator(Motion.exit).withEndAction {
      root.flex = want
      root.requestLayout()
      root.animate().alpha(1f).setDuration(900).setInterpolator(Motion.fade).start()
    }.start()
  }

  /** Aligné à gauche à côté d'une photo, centré sinon. */
  private fun align() {
    val centered = !root.showPhoto || !root.landscape
    // Portrait sans photo : l'horloge garde une hauteur à sa mesure et l'ensemble
    // (heure, date, batterie) se regroupe au centre au lieu de s'étirer sur tout l'écran.
    val grouped = !root.showPhoto && !root.landscape
    root.info.gravity = when {
      grouped -> Gravity.CENTER
      centered -> Gravity.CENTER_HORIZONTAL
      else -> Gravity.START
    }
    val lp = clockBox.layoutParams as LinearLayout.LayoutParams
    if (grouped) {
      val w = root.width.takeIf { it > 0 } ?: ctx.resources.displayMetrics.widthPixels
      lp.weight = 0f
      lp.height = (w * if (prefs.analogClock) 0.78f else 0.4f).toInt()
    } else {
      lp.weight = 1f
      lp.height = 0
    }
    clockBox.layoutParams = lp
    digital.centered = centered
    analog.centered = centered
  }

  private fun showClock(analogOn: Boolean, animate: Boolean) {
    val inView = if (analogOn) analog else digital
    val outView = if (analogOn) digital else analog
    if (!animate) {
      inView.visibility = View.VISIBLE
      inView.alpha = 1f
      outView.visibility = View.GONE
      return
    }
    // Fondu enchaîné lent : les deux horloges se croisent, l'une se brouille en s'effaçant,
    // l'autre se précise en arrivant (flou sur Android 12+), à peine d'échelle.
    clockSwap?.let { clockSwap = null; it.cancel() }
    outView.animate().cancel()
    inView.animate().cancel()
    inView.visibility = View.VISIBLE
    if (inView === digital) digital.tick()
    val outFrom = outView.alpha
    val inFrom = if (inView.alpha < 1f) inView.alpha else 0f
    clockSwap = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
      duration = 1600
      interpolator = Motion.fade
      addUpdateListener {
        val t = it.animatedValue as Float
        val o = (t / 0.7f).coerceAtMost(1f)
        val i = ((t - 0.2f) / 0.8f).coerceIn(0f, 1f)
        outView.alpha = outFrom * (1f - o)
        outView.scaleX = 1f + 0.03f * o; outView.scaleY = outView.scaleX
        inView.alpha = inFrom + (1f - inFrom) * i
        inView.scaleX = 0.96f + 0.04f * Motion.bounce.getInterpolation(i); inView.scaleY = inView.scaleX
        blur(outView, 14f * o)
        blur(inView, 14f * (1f - i))
      }
      addListener(object : android.animation.AnimatorListenerAdapter() {
        override fun onAnimationEnd(a: android.animation.Animator) {
          if (clockSwap !== a) return
          outView.visibility = View.GONE
          outView.scaleX = 1f; outView.scaleY = 1f
          blur(outView, 0f); blur(inView, 0f)
        }
      })
      start()
    }
  }

  private var clockSwap: android.animation.ValueAnimator? = null

  // --- Faux appels, pour les essais (version de débogage seulement) ------------------------
  // adb shell am broadcast -a io.github.deepwaters82.still.TEST_CALL -p io.github.deepwaters82.still --es state ring|talk|end

  private var testCalls: android.content.BroadcastReceiver? = null

  private fun startTestCalls() {
    if (ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) return
    val action = ctx.packageName + ".TEST_CALL"
    fun pi(state: String, code: Int) = android.app.PendingIntent.getBroadcast(
      ctx, code, android.content.Intent(action).setPackage(ctx.packageName).putExtra("state", state),
      android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
    )
    var since = 0L
    val r = object : android.content.BroadcastReceiver() {
      override fun onReceive(c: Context, i: android.content.Intent) {
        val state = i.getStringExtra("state") ?: "ring"
        val name = i.getStringExtra("name") ?: "Camille Martin"
        if (state == "end") { calls.fake(null); return }
        val ring = state == "ring"
        if (!ring && since == 0L) since = System.currentTimeMillis()
        if (ring) since = 0L
        calls.fake(Call("test", "Téléphone", name, if (ring) "06 12 34 56 78" else "", null, ring, since,
          pi("talk", 1), pi("end", 2), pi("end", 3)))
      }
    }
    val f = android.content.IntentFilter(action)
    if (android.os.Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(r, f, Context.RECEIVER_EXPORTED)
    else ctx.registerReceiver(r, f)
    testCalls = r
  }

  private fun stopTestCalls() {
    testCalls?.let { runCatching { ctx.unregisterReceiver(it) } }
    testCalls = null
  }

  private fun blur(v: View, r: Float) {
    if (android.os.Build.VERSION.SDK_INT < 31) return
    v.setRenderEffect(if (r < 0.5f) null else android.graphics.RenderEffect.createBlurEffect(r, r, android.graphics.Shader.TileMode.DECAL))
  }

  companion object {
    /** Écrans Still affichés en ce moment (rêve ou aperçu). */
    @Volatile var running = 0
  }
}
