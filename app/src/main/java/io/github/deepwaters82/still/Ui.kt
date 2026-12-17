package io.github.deepwaters82.still

import android.content.Context
import android.graphics.Outline
import android.graphics.Typeface
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator

fun Context.dp(v: Float): Float = v * resources.displayMetrics.density
fun Context.dpi(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun View.dp(v: Float): Float = context.dp(v)
fun View.dpi(v: Int): Int = context.dpi(v)

/**
 * Largeur des grandes cartes (notification qui arrive, appel entrant), façon StandBy :
 * presque toute la largeur en paysage, toute la largeur moins les marges en portrait.
 */
fun Context.bigCardWidth(w: Int, h: Int): Int =
  if (w > h) minOf((w * 0.8f).toInt(), dpi(760)) else w - dpi(32)

/** Courbes de mouvement partagées : douces à l'arrivée, discrètes au départ. */
object Motion {
  /** Accélère vite, se pose longuement (entrées). */
  val enter = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
  /** Part doucement, s'efface vite (sorties). */
  val exit = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)
  /** Courbe standard pour ce qui change sur place. */
  val standard = PathInterpolator(0.2f, 0f, 0f, 1f)
  /** Fondus longs, presque linéaires (photos). */
  val fade = PathInterpolator(0.4f, 0f, 0.2f, 1f)

  /** Rebond doux (~9 % de dépassement) : ce qui arrive ou se déplace (cartes, pages, lecteur). */
  val bounce = Spring(0.6f)
  /** Rebond à peine visible (~3 %) : grands mouvements (mise en page, photo en avant, niveau). */
  val bounceSoft = Spring(0.75f)
  /** Rebond franc (~20 %) : ce qui « saute » sur place (bouton lecture, icône, pile). */
  val pop = Spring(0.45f)
}

/**
 * Ressort amorti (réponse d'un ressort à un échelon) : démarre en douceur, dépasse un peu la
 * cible, revient, se pose. [damping] : 1 = sans rebond ; plus bas, plus de rebond.
 * Le mouvement principal tient dans le premier tiers de la durée ; le reste est le rebond qui
 * s'amortit, puis la valeur se pose exactement sur 1.
 */
class Spring(private val damping: Float) : android.view.animation.Interpolator {
  private val w = 5.5f / damping
  private val wd = w * kotlin.math.sqrt(1f - damping * damping)
  private fun raw(t: Float): Float {
    val e = kotlin.math.exp(-damping * w * t)
    return 1f - e * (kotlin.math.cos(wd * t) + damping * w / wd * kotlin.math.sin(wd * t))
  }

  /**
   * À t = 1 le ressort n'est pas tout à fait posé (0,4 à 0,5 % d'écart) : sans correction, la
   * dernière image sautait d'autant (4 à 5 px pour la liste ancrée, « micro-lag » final). L'écart
   * est résorbé peu à peu sur la fin (t⁴) : la valeur arrive sur 1 sans saut.
   */
  private val rest = raw(1f) - 1f

  override fun getInterpolation(t: Float): Float {
    if (t >= 1f) return 1f
    if (t <= 0f) return 0f
    val t2 = t * t
    return raw(t) - rest * t2 * t2
  }
}

/** Change le texte en douceur : l'ancien s'efface en montant, le nouveau se pose (petit rebond). */
fun android.widget.TextView.setTextSoft(t: CharSequence) {
  if (text.toString() == t.toString()) return
  if (!isAttachedToWindow || !isShown || text.isNullOrEmpty()) { text = t; return }
  animate().cancel()
  animate().alpha(0f).translationY(-dp(4f)).setStartDelay(0).setDuration(260).setInterpolator(Motion.exit).withEndAction {
    text = t
    translationY = dp(6f)
    springTo(900, y = 0f, alpha = 1f)
  }.start()
}

/**
 * Déplacement / échelle en ressort ([spring]) et, en même temps, fondu sur une courbe douce :
 * chacun sa courbe, pour que l'opacité ne « rebondisse » pas. [end] : à la fin du mouvement.
 */
fun View.springTo(
  duration: Long,
  delay: Long = 0,
  spring: android.view.animation.Interpolator = Motion.bounce,
  x: Float? = null,
  y: Float? = null,
  scale: Float? = null,
  alpha: Float? = null,
  end: (() -> Unit)? = null,
) {
  if (alpha != null) {
    animate().alpha(alpha).setStartDelay(delay).setDuration((duration * 0.7f).toLong())
      .setInterpolator(Motion.fade).start()
  }
  val a = animate()
  x?.let { a.translationX(it) }
  y?.let { a.translationY(it) }
  scale?.let { a.scaleX(it).scaleY(it) }
  a.setStartDelay(delay).setDuration(duration).setInterpolator(spring)
  end?.let { a.withEndAction(it) }
  a.start()
}

object Fonts {
  val thin: Typeface = Typeface.create(Typeface.DEFAULT, 200, false)
  val light: Typeface = Typeface.create(Typeface.DEFAULT, 300, false)
  val regular: Typeface = Typeface.create(Typeface.DEFAULT, 400, false)
  val medium: Typeface = Typeface.create(Typeface.DEFAULT, 500, false)

  /**
   * Chiffres « épais », façon horloge d'Android : Roboto Flex du système (police variable,
   * présente depuis Android 13), très grasse et un peu large ; à défaut, la police du système en gras.
   * Ne dépend pas de la police choisie par le constructeur (One UI, Nothing…).
   */
  val clockBold: Typeface by lazy {
    runCatching {
      val f = java.io.File("/system/fonts/RobotoFlex-Regular.ttf")
      if (!f.canRead()) null
      else Typeface.Builder(f).setFontVariationSettings("'wght' 780, 'wdth' 112, 'opsz' 144").build()
    }.getOrNull() ?: Typeface.create(Typeface.DEFAULT, 700, false)
  }

  /**
   * Roboto Medium, celle des chiffres de la batterie de Nothing OS : lue dans le fichier du
   * système (Roboto variable) pour ne pas tomber sur la police du constructeur (Inter chez Nothing).
   */
  val robotoMedium: Typeface by lazy {
    runCatching {
      val f = java.io.File("/system/fonts/Roboto-Regular.ttf")
      if (!f.canRead()) null
      else Typeface.Builder(f).setFontVariationSettings("'wght' 500").build()
    }.getOrNull() ?: Typeface.create(Typeface.create("sans-serif", Typeface.NORMAL), 500, false)
  }
}

/**
 * Couleurs de l'écran de veille. Noir et blanc par défaut ; avec « Material You »,
 * tirées de la palette du système (fond d'écran), Android 12 et plus.
 * Fixées par [use] avant la construction des vues.
 */
object Palette {
  var BG = 0xFF000000.toInt(); private set
  var CLOCK = 0xF2FFFFFF.toInt(); private set
  var TEXT = 0xF2FFFFFF.toInt(); private set
  var TEXT_2 = 0x99FFFFFF.toInt(); private set
  var TEXT_3 = 0x5CFFFFFF.toInt(); private set
  var GLASS = 0x2EFFFFFF; private set
  var CARD = 0xFF1C1C1E.toInt(); private set
  /** Voile sombre posé sur une photo. */
  var DARK = 0x99141414.toInt(); private set
  /** Charge en cours. */
  var GREEN = 0xFF30D158.toInt(); private set
  /** Trotteuse. */
  var AMBER = 0xFFFF9F0A.toInt(); private set
  var RED = 0xFFFF453A.toInt(); private set
  /** Grande horloge épaisse : heures, minutes (deux tons). */
  var BIG_H = 0xF2FFFFFF.toInt(); private set
  var BIG_M = 0x8CFFFFFF.toInt(); private set

  fun use(ctx: Context, materialYou: Boolean) {
    if (materialYou && android.os.Build.VERSION.SDK_INT >= 31) {
      fun c(id: Int) = ctx.getColor(id)
      fun a(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)
      // Fond toujours noir (demandé). 0.7.8 (demandé) : seule la couleur principale (accent1) :
      // heure, charge, heures de la grande horloge ; le blanc remplace les couleurs secondaire
      // et tertiaire (date, textes, minutes, fonds de cartes).
      BG = 0xFF000000.toInt()
      CLOCK = c(android.R.color.system_accent1_100)
      TEXT = 0xF2FFFFFF.toInt()
      TEXT_2 = 0x99FFFFFF.toInt()
      TEXT_3 = 0x5CFFFFFF.toInt()
      GLASS = 0x2EFFFFFF
      CARD = c(android.R.color.system_neutral2_800)
      DARK = a(c(android.R.color.system_neutral1_900), 0xB3)
      GREEN = c(android.R.color.system_accent1_300)
      // Trotteuse : couleur principale (en blanc, on ne la distinguait plus des aiguilles).
      AMBER = c(android.R.color.system_accent1_200)
      RED = 0xFFFF6B5E.toInt()
      BIG_H = c(android.R.color.system_accent1_200)
      BIG_M = 0xF2FFFFFF.toInt()
    } else {
      BG = 0xFF000000.toInt()
      CLOCK = 0xF2FFFFFF.toInt()
      TEXT = 0xF2FFFFFF.toInt()
      TEXT_2 = 0x99FFFFFF.toInt()
      TEXT_3 = 0x5CFFFFFF.toInt()
      GLASS = 0x2EFFFFFF
      CARD = 0xFF1C1C1E.toInt()
      DARK = 0x99141414.toInt()
      GREEN = 0xFF30D158.toInt()
      AMBER = 0xFFFF9F0A.toInt()
      RED = 0xFFFF453A.toInt()
      BIG_H = 0xF2FFFFFF.toInt()
      BIG_M = 0x8CFFFFFF.toInt()
    }
  }

  fun blend(a: Int, b: Int, t: Float): Int {
    fun ch(x: Int, s: Int) = (x shr s) and 0xFF
    fun mix(s: Int) = (ch(a, s) + (ch(b, s) - ch(a, s)) * t).toInt().coerceIn(0, 255)
    return (mix(24) shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
  }
}

/** Fond en forme de pilule (ou de carte) de couleur unie. */
fun pill(context: Context, color: Int, radius: Float = context.dp(999f)) =
  android.graphics.drawable.GradientDrawable().apply {
    setColor(color)
    cornerRadius = radius
  }

/** Coins arrondis par découpe matérielle (aucun calque hors écran). */
fun View.roundCorners(radius: Float) {
  outlineProvider = object : ViewOutlineProvider() {
    override fun getOutline(view: View, outline: Outline) {
      outline.setRoundRect(0, 0, view.width, view.height, radius)
    }
  }
  clipToOutline = radius > 0f
  invalidateOutline()
}

/**
 * Petite horloge d'animation à cadence réduite, pour les mouvements très lents (zoom des
 * photos, pile qui respire) : quelques images par seconde au lieu de 60 ou 120, l'œil ne
 * voit pas la différence. Ne dessine rien tant que la vue est cachée (vérifie chaque seconde).
 */
class SlowTicker(private val view: View, var fps: Int, private val frame: () -> Unit) {
  private val handler = android.os.Handler(android.os.Looper.getMainLooper())
  private var running = false
  private val step = object : Runnable {
    override fun run() {
      if (!running) return
      if (view.isShown) {
        frame()
        handler.postDelayed(this, 1000L / fps)
      } else handler.postDelayed(this, 1000L)
    }
  }

  val isRunning get() = running

  fun start() {
    if (running) return
    running = true
    handler.post(step)
  }

  fun stop() {
    running = false
    handler.removeCallbacks(step)
  }
}

/**
 * Demande à Android une cadence « normale » (60 Hz) pour Still plutôt que 120 Hz, et pas
 * d'accélération au toucher : les fondus restent fluides, le processeur graphique travaille
 * moitié moins. Ce n'est qu'une préférence : au repos, l'écran descend toujours plus bas
 * (jusqu'à 10 Hz sur un S23). Android 15 et plus ; avant, rien ne change.
 */
fun android.view.Window.limitRefreshRate() {
  if (android.os.Build.VERSION.SDK_INT < 35) return
  setFrameRateBoostOnTouchEnabled(false)
  decorView.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_NORMAL
}
