package io.github.deepwaters82.still

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.View
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/** « maintenant », « il y a 5 min », puis l'heure. */
fun agoText(context: Context, t: Long): String {
  val m = (System.currentTimeMillis() - t) / 60_000
  return when {
    m < 1 -> "maintenant"
    m < 60 -> "il y a $m min"
    else -> android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(t))
  }
}

/**
 * Carte d'une notification qui arrive, façon StandBy : large, au milieu de l'écran, gros texte.
 * Elle arrive « en relief » (plus claire, cernée d'un halo) puis se pose ([spotlight]).
 */
class NotificationCard(context: Context) : LinearLayout(context) {
  val icon = ImageView(context)
  private val app = text(16f, Palette.TEXT_2, Fonts.regular)
  private val title = text(26f, Palette.TEXT, Fonts.medium)
  private val body = text(21f, Palette.TEXT_2, Fonts.regular).apply { maxLines = 3; setLineSpacing(dp(2f), 1f) }
  /** Boutons d'un appel manqué (Rappeler, Message), sous le texte. */
  private val buttons = LinearLayout(context).apply {
    orientation = HORIZONTAL
    visibility = GONE
  }
  val texts = LinearLayout(context).apply {
    orientation = VERTICAL
    addView(app)
    addView(title)
    addView(body)
    addView(buttons, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dpi(14) })
  }

  private var notif: Notif? = null
  /** Dépliée : texte complet visible. */
  var expanded = false
    private set
  // Hauteur imposée pendant l'animation de dépliage (-1 : naturelle).
  private var fixedHeight = -1
  private var heightAnim: ValueAnimator? = null
  private val face = GradientDrawable().apply {
    setColor(Palette.CARD)
    cornerRadius = dp(40f)
  }
  // Halo de l'arrivée, par-dessus la carte (s'efface ensuite).
  private val halo = GradientDrawable().apply {
    cornerRadius = dp(40f)
    setStroke(dpi(3), Palette.TEXT)
    alpha = 0
  }
  private var glow: ValueAnimator? = null

  init {
    orientation = HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    clipToOutline = true
    background = face
    foreground = halo
    setPadding(dpi(26), dpi(24), dpi(30), dpi(26))
    addView(icon, LayoutParams(dpi(64), dpi(64)).apply { gravity = Gravity.CENTER_VERTICAL })
    // Le texte reste accroché en haut pendant que la carte s'agrandit.
    addView(texts, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dpi(22); gravity = Gravity.TOP })
    visibility = INVISIBLE
    isClickable = true
  }

  private fun text(size: Float, color: Int, face: android.graphics.Typeface) = TextView(context).apply {
    textSize = size
    setTextColor(color)
    typeface = face
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
  }

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    if (fixedHeight >= 0) setMeasuredDimension(measuredWidth, fixedHeight)
  }

  /** Mise en relief à l'arrivée : la carte, éclairée et cernée d'un halo, se pose peu à peu. */
  fun spotlight() {
    glow?.cancel()
    val lit = Palette.blend(Palette.CARD, 0xFFFFFFFF.toInt(), 0.16f)
    face.setColor(lit)
    halo.alpha = 210
    glow = ValueAnimator.ofFloat(1f, 0f).apply {
      startDelay = 900
      duration = 1700
      interpolator = Motion.fade
      addUpdateListener {
        val k = it.animatedValue as Float
        face.setColor(Palette.blend(Palette.CARD, lit, k))
        halo.alpha = (210 * k).toInt()
      }
      start()
    }
  }

  private fun TextView.cut() = layout?.let { l -> l.lineCount > 0 && l.getEllipsisCount(l.lineCount - 1) > 0 } == true

  /** Reste-t-il quelque chose à lire ? */
  fun canExpand(): Boolean {
    val n = notif ?: return false
    if (n.missed) return false
    return !expanded && (n.full != n.text || body.cut() || title.cut())
  }

  /** Déplie la carte en douceur pour montrer tout le contenu. */
  fun expand() {
    val n = notif ?: return
    if (expanded || width == 0) return
    expanded = true
    heightAnim?.cancel()
    fixedHeight = -1
    val from = height
    val iconTop = icon.top
    title.maxLines = 4
    body.maxLines = 16
    body.text = n.full
    body.visibility = if (n.full.isBlank()) GONE else VISIBLE
    (icon.layoutParams as LayoutParams).apply { gravity = Gravity.TOP; topMargin = dpi(2) }
    // Jamais plus haute que l'écran : on retire des lignes jusqu'à ce qu'elle tienne.
    // La carte reste centrée : elle grandit vers le haut et vers le bas.
    val room = ((parent as? View)?.height ?: Int.MAX_VALUE) - dpi(48)
    fun measureNow() = measure(
      MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
      MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
    )
    measureNow()
    while (measuredHeight > room && body.maxLines > 2) {
      body.maxLines -= 1
      measureNow()
    }
    val to = measuredHeight
    fixedHeight = from
    // L'icône remonte en haut de la carte sans sauter.
    icon.translationY = (iconTop - paddingTop - dpi(2)).toFloat()
    icon.springTo(900, y = 0f)
    body.alpha = 0.35f
    body.animate().alpha(1f).setStartDelay(120).setDuration(750).setInterpolator(Motion.fade).start()
    heightAnim = ValueAnimator.ofInt(from, to).apply {
      duration = 900
      interpolator = Motion.bounceSoft
      addUpdateListener { fixedHeight = it.animatedValue as Int; requestLayout() }
      addListener(object : android.animation.AnimatorListenerAdapter() {
        override fun onAnimationEnd(animation: android.animation.Animator) { fixedHeight = -1; requestLayout() }
      })
      start()
    }
  }

  fun bind(n: Notif) {
    notif = n
    expanded = false
    heightAnim?.cancel()
    glow?.cancel()
    face.setColor(Palette.CARD)
    halo.alpha = 0
    fixedHeight = -1
    icon.translationY = 0f
    (icon.layoutParams as LayoutParams).apply { gravity = Gravity.CENTER_VERTICAL; topMargin = 0 }
    title.maxLines = 2
    body.maxLines = 3
    body.alpha = 1f
    buttons.removeAllViews()
    buttons.visibility = GONE
    app.setTextColor(Palette.TEXT_2)
    icon.roundCorners(0f)
    if (n.missed) { bindMissed(n); return }
    icon.setImageDrawable(n.icon)
    app.text = "${n.app} · ${agoText(context, n.time)}"
    title.text = n.title
    title.visibility = if (n.title.isBlank()) GONE else VISIBLE
    body.text = n.text
    body.visibility = if (n.text.isBlank()) GONE else VISIBLE
  }

  /**
   * Appel manqué : « Appel manqué · il y a 3 min » en rouge, le nom de l'appelant en titre (les
   * applis Téléphone mettent « Appel manqué » en titre et le nom dessous), sa photo, et les
   * boutons de la notification (Rappeler, Message).
   */
  private fun bindMissed(n: Notif) {
    val generic = MISSED.containsMatchIn(n.title)
    app.setTextColor(MISSED_RED)
    app.text = "Appel manqué · ${agoText(context, n.time)}"
    val who = if (generic && n.text.isNotBlank()) n.text else n.title
    title.text = who
    title.visibility = if (who.isBlank()) GONE else VISIBLE
    // « 2 appels manqués » : on garde le nombre.
    // (Téléphone de Google : le nom en titre, « Appel manqué » dessous, déjà écrit en rouge.)
    val more = if (generic && n.title.any { it.isDigit() }) n.title else if (!generic && !MISSED.containsMatchIn(n.text)) n.text else ""
    body.text = more
    body.visibility = if (more.isBlank()) GONE else VISIBLE
    icon.setImageDrawable(n.avatar ?: n.icon)
    if (n.avatar != null) icon.roundCorners(dp(999f))
    for ((i, a) in n.actions.withIndex()) {
      val (label, pi) = a
      val call = i == 0 && CALL_BACK.containsMatchIn(label)
      buttons.addView(TextView(context).apply {
        text = label
        textSize = 16f
        typeface = Fonts.medium
        setTextColor(if (call) 0xFF0B2A12.toInt() else Palette.TEXT)
        gravity = Gravity.CENTER
        background = pill(context, if (call) 0xFF30D158.toInt() else Palette.GLASS)
        setPadding(dpi(22), dpi(10), dpi(22), dpi(10))
        if (call) {
          val h = handset(context, hangUp = false).apply { setTint(0xFF0B2A12.toInt()); setBounds(0, 0, dpi(18), dpi(18)) }
          setCompoundDrawables(h, null, null, null)
          compoundDrawablePadding = dpi(8)
        }
        isClickable = true
        setOnClickListener {
          animate().cancel()
          scaleX = 0.9f; scaleY = 0.9f
          springTo(600, spring = Motion.pop, scale = 1f)
          Call.fire(context, pi)
        }
      }, LayoutParams(LayoutParams.WRAP_CONTENT, dpi(46)).apply { if (i > 0) marginStart = dpi(12) })
    }
    buttons.visibility = if (n.actions.isEmpty()) GONE else VISIBLE
  }

  companion object {
    private val MISSED = Regex("manqu|missed|absence", RegexOption.IGNORE_CASE)
    private val CALL_BACK = Regex("rappel|call back|appeler", RegexOption.IGNORE_CASE)
    private const val MISSED_RED = 0xFFFF6B5E.toInt()
  }
}

/**
 * Place de la pile dans la colonne de l'horloge (0.6.4). Quand la liste s'ancre, cette place
 * se referme au même rythme que la page se resserre ([fraction], mis à jour à chaque image par
 * `StillLayout.onDock`) : horloge, date et batterie suivent un seul mouvement continu. Avant,
 * la pile apparaissait ou disparaissait d'un coup et la transition de la colonne s'en mêlait
 * (saut, puis rattrapage en retard). La pile garde sa taille et s'efface en rétrécissant un peu,
 * accrochée en haut de sa place ; place fermée (hauteur nulle), elle ne reçoit plus les touchers. Pas de changement de
 * visibilité : la transition de la colonne s'en mêlerait.
 */
class PileSlot(context: Context, val pile: NotificationPile) : FrameLayout(context) {
  /** 1 : la pile à sa place ; 0 : place refermée (liste ancrée). */
  var fraction = 1f
    set(v) {
      val f = v.coerceIn(0f, 1f)
      if (f == field) return
      field = f
      // La pile s'efface d'abord (à l'ouverture), revient en dernier (à la fermeture).
      // Sur la pile et non sur sa place : l'entrée de Still et le passage Photos ↔ Horloge
      // animent l'opacité des widgets de la colonne (cette place comprise) jusqu'à 1.
      pile.alpha = ((f - 0.35f) / 0.65f).coerceIn(0f, 1f)
      val s = 0.8f + 0.2f * f
      pile.scaleX = s
      pile.scaleY = s
      requestLayout()
    }

  init {
    clipChildren = false
    clipToPadding = false
    addView(pile, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
      gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
      topMargin = dpi(14)
    })
  }

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
    setMeasuredDimension(measuredWidth, (measuredHeight * fraction).toInt())
  }

  override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
    // La pile garde sa hauteur entière, même quand sa place se referme.
    val lp = pile.layoutParams as LayoutParams
    val x = (r - l - pile.measuredWidth) / 2
    pile.layout(x, lp.topMargin, x + pile.measuredWidth, lp.topMargin + pile.measuredHeight)
    // Rétrécit vers le haut de sa place.
    pile.pivotX = pile.measuredWidth / 2f
    pile.pivotY = 0f
  }
}

/** Pile discrète : icônes des applis en attente + nombre. */
class NotificationPile(context: Context) : LinearLayout(context) {
  private val stack = FrameLayout(context)
  private val label = TextView(context).apply {
    textSize = 14f
    setTextColor(Palette.TEXT_2)
    typeface = Fonts.regular
  }
  private val size = dpi(22)
  private val step = dpi(14)

  init {
    orientation = HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    background = pill(context, Palette.GLASS)
    setPadding(dpi(8), dpi(6), dpi(14), dpi(6))
    addView(stack, LayoutParams(LayoutParams.WRAP_CONTENT, size))
    addView(label, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dpi(8) })
    visibility = GONE
    isClickable = true
  }

  /** [items] : les plus récentes d'abord. */
  fun set(items: List<Notif>, bump: Boolean) {
    if (items.isEmpty()) { visibility = GONE; return }
    val apps = items.distinctBy { it.pkg }.take(3)
    stack.removeAllViews()
    // La plus récente au premier plan, à gauche.
    for (i in apps.indices.reversed()) {
      val v = ImageView(context).apply { setImageDrawable(apps[i].icon) }
      stack.addView(v, FrameLayout.LayoutParams(size, size).apply { marginStart = i * step })
      if (bump && i == 0) {
        v.scaleX = 0.3f; v.scaleY = 0.3f; v.alpha = 0f
        v.springTo(800, spring = Motion.pop, scale = 1f, alpha = 1f)
      }
    }
    label.setTextSoft(if (items.size == 1) "1 notification" else "${items.size} notifications")
    visibility = VISIBLE
  }
}

/**
 * Orchestration : une notification arrive en carte, reste quelques secondes,
 * puis rejoint la pile. Les mises à jour silencieuses ne font que rafraîchir la pile.
 */
class NotificationLayer(
  private val card: NotificationCard,
  private val pile: NotificationPile,
  /** Liste ancrée, choisie d'un double toucher (null : l'ancien mode, carte et pile seulement). */
  private val panel: NotificationPanel? = null,
) : NotificationHub.Listener {
  private val items = LinkedHashMap<String, Notif>()
  private val queue = ArrayDeque<Notif>()
  private var current: Notif? = null
  private var leaving: ValueAnimator? = null
  private val handler = Handler(Looper.getMainLooper())
  private val autoDismiss = Runnable { dismiss(toPile = true) }
  private var running = false

  /** Une carte est à l'écran (pour estomper l'horloge dessous). */
  var onCard: ((Boolean) -> Unit)? = null
  /**
   * Liste choisie (à la place de la carte et de la pile) : d'un double toucher sur une carte
   * ou sur la pile ; un double toucher sur la liste revient à la carte et à la pile.
   */
  var listMode = false
    private set
  /** Passage à la liste, ou retour : la scène l'ancre (ou la retire) et s'en souvient. */
  var onListMode: ((Boolean) -> Unit)? = null

  /** Mode retenu de l'affichage précédent (avant [start]). */
  fun restoreList(on: Boolean) { listMode = on && panel != null }


  /**
   * Toucher simple et double toucher. Sans panneau, le toucher simple agit tout de suite ;
   * avec, il attend d'être sûr qu'aucun second toucher ne suit.
   */
  private fun taps(single: () -> Unit) = GestureDetector(card.context, object : GestureDetector.SimpleOnGestureListener() {
    override fun onDown(e: MotionEvent) = true
    override fun onSingleTapUp(e: MotionEvent): Boolean { if (panel == null) single(); return true }
    override fun onSingleTapConfirmed(e: MotionEvent): Boolean { if (panel != null) single(); return true }
    override fun onDoubleTap(e: MotionEvent): Boolean { if (panel != null) setList(true); return true }
  })

  private val cardTaps = taps(::cardTap)
  private val pileTaps = taps(::replayLatest)

  init {
    card.setOnTouchListener { _, e -> if (!swipe(e)) cardTaps.onTouchEvent(e); true }
    pile.setOnTouchListener { _, e -> pileTaps.onTouchEvent(e); true }
    panel?.onDoubleTap = { setList(false) }
  }

  /** Premier toucher : la carte se déplie (s'il reste à lire) ; second : elle rejoint la pile. */
  private fun cardTap() {
    if (current != null && leaving?.isRunning != true && card.canExpand()) {
      card.expand()
      handler.removeCallbacks(autoDismiss)
      handler.postDelayed(autoDismiss, 15_000)
    } else dismiss(toPile = true)
  }

  /** Toutes les notifications reçues, les plus récentes d'abord. */
  private fun all(): List<Notif> =
    (listOfNotNull(current) + queue + items.values).distinctBy { it.key }.sortedByDescending { it.time }

  /** La liste à la place de la carte et de la pile (ou l'inverse). */
  private fun setList(on: Boolean) {
    if (panel == null || !running || on == listMode) return
    listMode = on
    if (on) {
      // La carte affichée et celles qui attendent passent dans la liste.
      queue.forEach { items[it.key] = it }
      queue.clear()
      current?.let { n -> items.remove(n.key); items[n.key] = n; dismiss(toPile = false) }
    }
    refreshPile(bump = false)
    onListMode?.invoke(on)
    if (!on) handler.postDelayed({ showNext() }, 600)
  }

  // --- Balayage latéral : passer d'une notification à l'autre -------------------

  private var downX = 0f
  private var downY = 0f
  private var dragging = false
  private var switching = false
  private var tracker: VelocityTracker? = null
  private val slop = ViewConfiguration.get(card.context).scaledTouchSlop

  /** Gauche : plus ancienne (null : il n'y en a pas). La droite supprime la notification ([delete]). */
  private fun neighbor(dir: Int): Notif? {
    val cur = current ?: return null
    val all = (items.values.filter { it.key != cur.key } + cur).sortedByDescending { it.time }
    val i = all.indexOfFirst { it.key == cur.key }
    return all.getOrNull(if (dir < 0) i + 1 else i - 1)
  }

  private fun swipe(e: MotionEvent): Boolean {
    if (current == null || leaving?.isRunning == true || switching) return dragging
    when (e.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        downX = e.rawX
        downY = e.rawY
        dragging = false
        tracker?.recycle()
        tracker = VelocityTracker.obtain().also { it.addMovement(e) }
      }
      MotionEvent.ACTION_MOVE -> {
        tracker?.addMovement(e)
        val dx = e.rawX - downX
        if (!dragging && abs(dx) > slop && abs(dx) > abs(e.rawY - downY)) {
          dragging = true
          handler.removeCallbacks(autoDismiss)
          card.animate().cancel()
          card.alpha = 1f; card.scaleX = 1f; card.scaleY = 1f; card.translationY = 0f
          // Le toucher n'est plus un clic.
          val cancel = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }
          cardTaps.onTouchEvent(cancel)
          cancel.recycle()
        }
        if (dragging) {
          val dir = if (dx < 0) -1 else 1
          // Rien de ce côté : la carte résiste un peu. À droite, on supprime : toujours libre.
          val free = dir > 0 || neighbor(dir) != null || items.isNotEmpty() || pile.isShown
          card.translationX = if (free) dx else dx * 0.35f
          card.alpha = 1f - (abs(card.translationX) / card.width.coerceAtLeast(1)).coerceAtMost(1f) * 0.6f
        }
      }
      MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
        if (!dragging) { tracker?.recycle(); tracker = null; return false }
        dragging = false
        val t = tracker
        t?.addMovement(e)
        t?.computeCurrentVelocity(1000)
        val vx = t?.xVelocity ?: 0f
        t?.recycle(); tracker = null
        val dx = card.translationX
        val dir = if (dx < 0) -1 else 1
        val far = abs(dx) > card.width * 0.28f || (abs(vx) > 900f && vx * dx > 0)
        val next = neighbor(dir)
        when {
          e.actionMasked == MotionEvent.ACTION_CANCEL || !far -> springBack()
          dir > 0 -> delete()
          next != null -> switchTo(dir, next)
          else -> dismiss(toPile = true)
        }
        return true
      }
    }
    return dragging
  }

  private fun springBack() {
    card.springTo(800, x = 0f, alpha = 1f)
    handler.removeCallbacks(autoDismiss)
    handler.postDelayed(autoDismiss, 6_000)
  }

  /** La carte part du côté du geste, la voisine arrive de l'autre. */
  private fun switchTo(dir: Int, target: Notif) {
    val old = current ?: return
    switching = true
    handler.removeCallbacks(autoDismiss)
    val w = card.width.toFloat()
    card.animate().translationX(dir * w * 1.05f).alpha(0f).setStartDelay(0).setDuration(320)
      .setInterpolator(Motion.exit).withEndAction {
        // L'ancienne rejoint la pile (sans animation), la voisine en sort.
        val merged = (items.values.filter { it.key != target.key && it.key != old.key } + old).sortedBy { it.time }
        items.clear()
        merged.forEach { items[it.key] = it }
        refreshPile(bump = false)
        current = target
        card.bind(target)
        card.translationX = -dir * w * 0.35f
        card.springTo(900, x = 0f, alpha = 1f, end = { switching = false })
        handler.postDelayed(autoDismiss, 8_000)
      }.start()
  }

  private val prefs = Prefs(card.context)

  fun start() {
    running = true
    items.clear()
    NotificationHub.active().asReversed().forEach { items[it.key] = it }
    // Appels manqués depuis le dernier passage de Still (l'écran d'appel d'Android, plein écran,
    // l'a fermé) : en grand au retour, le plus récent d'abord, au lieu de la pile. 12 h au plus.
    val now = System.currentTimeMillis()
    val since = maxOf(prefs.lastStop, now - 12 * 3_600_000L)
    val missed = items.values.filter { it.missed && it.time > since }.sortedByDescending { it.time }
    missed.forEach { items.remove(it.key) }
    refreshPile(bump = false)
    NotificationHub.listeners += this
    if (missed.isNotEmpty() && !(listMode && panel != null)) {
      queue.addAll(missed)
      // Après l'entrée de Still.
      handler.postDelayed({ showNext() }, 1_600)
    } else missed.forEach { items[it.key] = it }
    if (missed.isNotEmpty()) refreshPile(bump = false)
  }

  fun stop() {
    if (running) prefs.lastStop = System.currentTimeMillis()
    running = false
    NotificationHub.listeners -= this
    handler.removeCallbacksAndMessages(null)
    leaving?.cancel()
    card.animate().cancel()
    card.visibility = View.INVISIBLE
    queue.clear()
    current = null
    onCard?.invoke(false)
  }

  override fun onPosted(n: Notif) {
    if (!running) return
    val old = items[n.key] ?: queue.firstOrNull { it.key == n.key } ?: current?.takeIf { it.key == n.key }
    val silent = old != null && (n.onlyAlertOnce || (old.title == n.title && old.text == n.text))
    if (silent) {
      if (items.containsKey(n.key)) { items[n.key] = n; refreshPile(bump = false) }
      return
    }
    items.remove(n.key)
    queue.removeAll { it.key == n.key }
    // Liste affichée : la nouvelle arrive en tête de la liste, pas en carte.
    if (listMode && panel?.isOpen == true) {
      items[n.key] = n
      refreshPile(bump = false)
      return
    }
    refreshPile(bump = false)
    queue.addLast(n)
    if (current == null) showNext()
  }

  override fun onRemoved(key: String) {
    if (!running) return
    queue.removeAll { it.key == key }
    items.remove(key)
    if (current?.key == key) dismiss(toPile = false)
    refreshPile(bump = false)
  }

  /**
   * La pile et la liste. La pile garde son contenu quand la liste est ancrée : c'est sa place
   * dans la colonne ([PileSlot]) qui se referme, au rythme de la liste qui arrive.
   */
  private fun refreshPile(bump: Boolean) {
    pile.set(items.values.reversed(), bump)
    if (listMode) panel?.set(all(), animate = panel.isOpen)
  }

  private fun replayLatest() {
    val latest = items.values.lastOrNull() ?: return
    if (current != null) return
    items.remove(latest.key)
    refreshPile(bump = false)
    queue.addFirst(latest)
    showNext()
  }

  private fun showNext() {
    if (!running || current != null || panel?.isOpen == true) return
    val n = queue.removeFirstOrNull() ?: return
    current = n
    card.bind(n)
    onCard?.invoke(true)
    card.animate().cancel()
    card.visibility = View.VISIBLE
    card.alpha = 0f
    card.translationX = 0f
    card.translationY = card.dp(44f)
    card.scaleX = 0.82f
    card.scaleY = 0.82f
    card.springTo(1300, y = 0f, scale = 1f, alpha = 1f)
    card.spotlight()

    card.icon.scaleX = 0.4f
    card.icon.scaleY = 0.4f
    card.icon.springTo(1000, delay = 220, spring = Motion.pop, scale = 1f)
    card.texts.alpha = 0f
    card.texts.translationX = card.dp(22f)
    card.texts.springTo(1000, delay = 320, x = 0f, alpha = 1f)

    val dwell = if (n.missed) 14_000L else 4_500L + minOf(3_500L, 35L * (n.title.length + n.text.length))
    handler.postDelayed(autoDismiss, dwell)
  }

  /**
   * Balayage à droite : la carte file à droite et la notification est supprimée, sur le téléphone
   * aussi (comme un balayage sur l'écran de verrouillage). Le retrait qu'Android annonce ensuite
   * ([onRemoved]) ne fait plus rien : la carte est déjà en train de partir.
   */
  private fun delete() {
    if (leaving?.isRunning == true) return
    handler.removeCallbacks(autoDismiss)
    val n = current ?: return
    card.animate().cancel()
    queue.removeAll { it.key == n.key }
    if (queue.isEmpty()) onCard?.invoke(false)
    val sx = card.translationX
    val sa = card.alpha
    val end = card.width * 1.1f
    leaving = ValueAnimator.ofFloat(0f, 1f).apply {
      duration = 380
      interpolator = Motion.exit
      addUpdateListener {
        val t = it.animatedValue as Float
        card.translationX = sx + (end - sx) * t
        card.alpha = sa * (1f - t)
      }
      addListener(object : android.animation.AnimatorListenerAdapter() {
        private var cancelled = false
        override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
        override fun onAnimationEnd(animation: android.animation.Animator) {
          if (cancelled) return
          card.visibility = View.INVISIBLE
          card.translationX = 0f
          current = null
          items.remove(n.key)
          refreshPile(bump = false)
          handler.postDelayed({ showNext() }, 250)
        }
      })
      start()
    }
    NotificationHub.cancel(n.key)
  }

  private fun dismiss(toPile: Boolean) {
    if (leaving?.isRunning == true) return
    handler.removeCallbacks(autoDismiss)
    val n = current ?: return
    card.animate().cancel()

    val loc = IntArray(2)
    val target = IntArray(2)
    val towardPile = toPile && pile.isShown && pile.isLaidOut &&
      // Colonne effacée (photo en avant) ou place de la pile refermée (liste ancrée) : pas vers elle.
      ((pile.parent?.parent as? View)?.transitionAlpha ?: 1f) > 0.5f && ((pile.parent as? View)?.alpha ?: 1f) > 0.5f
    var dx = 0f
    var dy = -card.dp(24f)
    if (towardPile) {
      card.getLocationInWindow(loc)
      pile.getLocationInWindow(target)
      dx = (target[0] + pile.height / 2f) - (loc[0] + card.width / 2f)
      dy = (target[1] + pile.height / 2f) - (loc[1] + card.height / 2f)
    }
    if (queue.isEmpty()) onCard?.invoke(false)
    val sx = card.translationX
    val sy = card.translationY
    leaving = ValueAnimator.ofFloat(0f, 1f).apply {
      duration = if (towardPile) 950 else 600
      interpolator = if (towardPile) Motion.bounceSoft else Motion.exit
      addUpdateListener {
        val t = it.animatedValue as Float
        card.translationX = sx + dx * t
        card.translationY = sy + dy * t
        val s = if (towardPile) 1f - 0.86f * t else 1f - 0.05f * t
        card.scaleX = s
        card.scaleY = s
        card.alpha = if (towardPile) (1f - ((t - 0.3f) / 0.5f).coerceIn(0f, 1f)) else 1f - t
        card.scaleX = card.scaleX.coerceAtLeast(0.05f)
        card.scaleY = card.scaleX
      }
      addListener(object : android.animation.AnimatorListenerAdapter() {
        private var cancelled = false
        override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
        override fun onAnimationEnd(animation: android.animation.Animator) {
          if (cancelled) return
          card.visibility = View.INVISIBLE
          current = null
          if (toPile) {
            items.remove(n.key)
            items[n.key] = n
            refreshPile(bump = true)
            pile.animate().scaleX(1.08f).scaleY(1.08f).setStartDelay(0).setDuration(200)
              .setInterpolator(Motion.standard).withEndAction {
                pile.springTo(700, spring = Motion.pop, scale = 1f)
              }.start()
          }
          handler.postDelayed({ showNext() }, 450)
        }
      })
      start()
    }
  }
}

/**
 * Défilement de la liste. Les bords s'estompent seulement du côté où il reste à lire, et d'autant
 * plus qu'il en reste (le fondu couvre toute la hauteur visible, marge du bas comprise : plus de
 * bande coupée net). Une fine barre apparaît pendant le défilement puis s'efface ; aux extrémités,
 * l'étirement d'Android 12+. [want] : position reprise après chaque mise en page (dépliage animé).
 */
private class FadeScroll(context: Context) : android.widget.ScrollView(context) {
  private val fade = dp(48f)
  private val erase = android.graphics.Paint().apply {
    xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT)
  }
  private val topShade = android.graphics.LinearGradient(
    0f, 0f, 0f, fade, 0xFF000000.toInt(), 0, android.graphics.Shader.TileMode.CLAMP,
  )
  private val bottomShade = android.graphics.LinearGradient(
    0f, 0f, 0f, fade, 0, 0xFF000000.toInt(), android.graphics.Shader.TileMode.CLAMP,
  )
  private val m = android.graphics.Matrix()
  private val bar = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
  private val barRect = android.graphics.RectF()
  private var barShown = 0f
  private var barTarget = 0f
  private var barAnim: ValueAnimator? = null
  private val hideBar = Runnable { showBar(false) }

  /** Gouttière à droite, où passe la barre. */
  val gutter = dpi(12)
  /** Dernier mouvement : un toucher qui arrête un défilement n'est pas un clic. */
  var lastMove = 0L
    private set
  /** Position voulue, reprise après chaque mise en page (-1 : aucune). */
  var want = -1

  fun range() = ((getChildAt(0)?.height ?: 0) + paddingTop + paddingBottom - height).coerceAtLeast(0)

  override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
    super.onLayout(changed, l, t, r, b)
    if (want >= 0) scrollTo(0, want.coerceIn(0, range()))
  }

  override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
    super.onScrollChanged(l, t, oldl, oldt)
    lastMove = android.os.SystemClock.uptimeMillis()
    if (t != oldt) flashBar()
  }

  /** La barre se montre, puis s'efface après un moment calme. */
  fun flashBar(stay: Long = 1100) {
    if (range() == 0) return
    showBar(true)
    removeCallbacks(hideBar)
    postDelayed(hideBar, stay)
  }

  private fun showBar(on: Boolean) {
    val to = if (on) 1f else 0f
    if (barTarget == to) return
    barTarget = to
    barAnim?.cancel()
    barAnim = ValueAnimator.ofFloat(barShown, to).apply {
      duration = if (on) 220 else 700
      interpolator = Motion.fade
      addUpdateListener { barShown = it.animatedValue as Float; invalidate() }
      start()
    }
  }

  override fun onDetachedFromWindow() {
    super.onDetachedFromWindow()
    removeCallbacks(hideBar)
    barAnim?.cancel()
    barShown = 0f
    barTarget = 0f
  }

  override fun dispatchDraw(canvas: android.graphics.Canvas) {
    val r = range()
    val top = scrollY.toFloat()
    val w = width.toFloat()
    val h = height.toFloat()
    val a = (scrollY / fade).coerceIn(0f, 1f)
    val b = ((r - scrollY) / fade).coerceIn(0f, 1f)
    if (a <= 0f && b <= 0f) super.dispatchDraw(canvas) else {
      val sc = canvas.saveLayer(0f, top, w, top + h, null)
      super.dispatchDraw(canvas)
      if (a > 0f) {
        m.setTranslate(0f, top)
        topShade.setLocalMatrix(m)
        erase.shader = topShade
        erase.alpha = (a * 255).toInt()
        canvas.drawRect(0f, top, w, top + fade, erase)
      }
      if (b > 0f) {
        m.setTranslate(0f, top + h - fade)
        bottomShade.setLocalMatrix(m)
        erase.shader = bottomShade
        erase.alpha = (b * 255).toInt()
        canvas.drawRect(0f, top + h - fade, w, top + h, erase)
      }
      canvas.restoreToCount(sc)
    }
    if (barShown > 0f && r > 0) {
      // Piste un peu rentrée : la barre ne touche ni le haut ni l'arrondi du bas.
      val t0 = top + dp(8f)
      val track = h - dp(8f) - dp(22f)
      val th = (track * h / (r + h)).coerceAtLeast(dp(40f))
      val y = t0 + (track - th) * (scrollY.toFloat() / r).coerceIn(0f, 1f)
      val bw = dp(4f)
      val x = w - gutter / 2f - bw / 2f
      barRect.set(x, y + dp(6f), x + bw, y + th - dp(6f))
      bar.color = Palette.TEXT
      bar.alpha = (barShown * 0.42f * 255).toInt()
      canvas.drawRoundRect(barRect, bw / 2f, bw / 2f, bar)
    }
  }
}

/** Une notification de la liste ; hauteur imposée pendant qu'elle se déplie ou se replie. */
private class Row(context: Context) : LinearLayout(context) {
  var fixed = -1
  var anim: ValueAnimator? = null
  lateinit var body: TextView
  /** Remplit la ligne, dépliée ou non. */
  lateinit var fill: (Boolean) -> Unit

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    if (fixed >= 0) setMeasuredDimension(measuredWidth, fixed)
  }

  /** Hauteur naturelle à la largeur actuelle. */
  fun natural(): Int {
    val f = fixed
    fixed = -1
    forceLayout()
    measure(
      MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
      MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
    )
    fixed = f
    return measuredHeight
  }
}

/**
 * Liste des notifications reçues, ancrée à droite (en bas en portrait) à la place de la carte
 * et de la pile : la page principale lui laisse la place. Elle défile ; un toucher déplie une
 * notification (elle s'ouvre en ressort, la liste défile pour la montrer) ; un double toucher
 * revient à la carte et à la pile.
 */
class NotificationPanel(context: Context) : LinearLayout(context) {
  private val count = TextView(context).apply {
    textSize = 17f
    setTextColor(Palette.TEXT_2)
    typeface = Fonts.regular
  }
  private val list = LinearLayout(context).apply { orientation = VERTICAL }
  private val header = LinearLayout(context)
  private val scroll = FadeScroll(context).apply {
    isVerticalScrollBarEnabled = false
    isVerticalFadingEdgeEnabled = false
    overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
    clipToPadding = false
    setPadding(0, 0, gutter, dpi(14))
    addView(list)
  }

  /** Affichée à l'écran (ancrée), pas seulement choisie. */
  var isOpen = false
    private set
  /** Double toucher : retour à la carte et à la pile. */
  var onDoubleTap: (() -> Unit)? = null

  private val unfolded = HashSet<String>()
  private val shown = HashSet<String>()
  /** Lignes affichées, par clé. */
  private val rows = LinkedHashMap<String, Row>()

  private val taps = android.view.GestureDetector(context, object : android.view.GestureDetector.SimpleOnGestureListener() {
    // Toucher qui arrête la liste en plein élan : pas un clic.
    private var stopped = false
    override fun onDown(e: MotionEvent): Boolean {
      stopped = android.os.SystemClock.uptimeMillis() - scroll.lastMove < 140
      return true
    }
    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
      if (!stopped) rowAt(e.rawX, e.rawY)?.let { unfold(it) }
      return true
    }
    override fun onDoubleTap(e: MotionEvent): Boolean {
      onDoubleTap?.invoke()
      return true
    }
  })

  init {
    orientation = VERTICAL
    visibility = GONE
    clipToOutline = true
    background = GradientDrawable().apply {
      setColor((Palette.CARD and 0x00FFFFFF) or (0xF2 shl 24))
      cornerRadius = dp(30f)
    }
    // La barre de défilement passe dans la marge de droite.
    setPadding(dpi(20), dpi(22), dpi(20) - scroll.gutter, 0)
    header.apply {
      orientation = HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      setPadding(dpi(6), 0, dpi(6) + scroll.gutter, dpi(16))
      addView(TextView(context).apply {
        text = "Notifications"
        textSize = 24f
        setTextColor(Palette.TEXT)
        typeface = Fonts.medium
      }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
      addView(count)
    }
    addView(header)
    addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    isClickable = true
  }

  override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
    taps.onTouchEvent(ev)
    super.dispatchTouchEvent(ev)
    return true
  }

  /** Léger déplacement contre le marquage (le même que celui de l'horloge). */
  fun nudge(x: Float, y: Float) {
    header.translationX = x; header.translationY = y
    scroll.translationX = x; scroll.translationY = y
  }

  /** Vient d'être ancrée : les notifications arrivent l'une après l'autre. */
  fun opened(animate: Boolean) {
    if (isOpen) return
    isOpen = true
    scroll.scrollTo(0, 0)
    if (!animate) return
    for (i in 0 until minOf(list.childCount, 8)) {
      val v = list.getChildAt(i)
      v.animate().cancel()
      v.translationX = dp(56f) * (1f + i * 0.35f)
      v.alpha = 0f
      v.springTo(1200, delay = 160L + i * 80L, x = 0f, alpha = 1f)
    }
    // S'il y a plus bas à lire, la barre le signale un instant.
    scroll.postDelayed({ if (isOpen) scroll.flashBar(1500) }, 1000)
  }

  fun closed() {
    isOpen = false
    unfolded.clear()
  }

  private fun rowAt(x: Float, y: Float): String? {
    val loc = IntArray(2)
    for ((key, v) in rows) {
      v.getLocationOnScreen(loc)
      if (x >= loc[0] && x < loc[0] + v.width && y >= loc[1] && y < loc[1] + v.height) return key
    }
    return null
  }

  /**
   * Déplie (ou replie) une notification : la carte grandit en ressort, le texte reste accroché en
   * haut et se découvre ; la liste défile en même temps pour la montrer (en entier si elle tient,
   * sinon depuis son début). Au repli, le texte complet reste jusqu'à la fin, puis les « … ».
   */
  private fun unfold(key: String) {
    val v = rows[key] ?: return
    if (!v.isLaidOut) return
    val open = unfolded.add(key)
    if (!open) unfolded.remove(key)
    v.anim?.cancel()
    val from = v.height
    v.fill(open)
    val to = v.natural()
    if (!open) v.fill(true)

    v.animate().cancel()
    v.scaleX = 0.985f
    v.scaleY = 0.985f
    v.springTo(700, spring = Motion.pop, scale = 1f)
    if (from == to) {
      if (!open) v.fill(false)
      return
    }

    val h = scroll.height
    val y0 = scroll.scrollY
    val top = v.top
    val topPad = dpi(26)
    val bottomPad = dpi(30)
    val maxAfter = (list.height + (to - from) + scroll.paddingBottom - h).coerceAtLeast(0)
    val target = (when {
      top - topPad < y0 -> top - topPad
      open && top + to + bottomPad > y0 + h -> minOf(top - topPad, top + to + bottomPad - h)
      else -> y0
    }).coerceIn(0, maxAfter)

    if (open) {
      v.body.alpha = 0.35f
      v.body.animate().alpha(1f).setStartDelay(120).setDuration(800).setInterpolator(Motion.fade).start()
    }
    v.fixed = from
    v.anim = ValueAnimator.ofFloat(0f, 1f).apply {
      duration = if (open) 1000 else 850
      interpolator = Motion.bounceSoft
      addUpdateListener {
        val t = it.animatedValue as Float
        v.fixed = (from + (to - from) * t).toInt().coerceAtLeast(0)
        scroll.want = (y0 + (target - y0) * t).toInt().coerceAtLeast(0)
        v.requestLayout()
      }
      addListener(object : android.animation.AnimatorListenerAdapter() {
        private var cancelled = false
        override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
        override fun onAnimationEnd(animation: android.animation.Animator) {
          scroll.want = -1
          if (cancelled) return
          if (!open) v.fill(false)
          v.fixed = -1
          v.requestLayout()
        }
      })
      start()
    }
  }

  /**
   * Remplit la liste ; [animate] : celles qui viennent d'arriver se posent en tête et les autres
   * glissent à leur nouvelle place au lieu de sauter.
   */
  fun set(items: List<Notif>, animate: Boolean) {
    val y = scroll.scrollY
    val before = HashMap<String, Int>()
    if (animate) for ((k, r) in rows) if (r.isLaidOut) before[k] = r.top
    rows.values.forEach { it.anim?.cancel() }
    scroll.want = -1
    list.removeAllViews()
    rows.clear()
    unfolded.retainAll(items.map { it.key }.toSet())
    if (items.isEmpty()) {
      list.addView(TextView(context).apply {
        text = "Aucune notification"
        textSize = 17f
        setTextColor(Palette.TEXT_3)
        typeface = Fonts.regular
        gravity = Gravity.CENTER
        setPadding(0, dpi(48), 0, dpi(48))
      })
    }
    for ((i, n) in items.withIndex()) {
      val v = row(n)
      list.addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
        if (i > 0) topMargin = dpi(10)
      })
      if (animate && n.key !in shown) {
        v.alpha = 0f
        v.translationY = -dp(18f)
        v.scaleX = 0.94f
        v.scaleY = 0.94f
        v.springTo(1000, delay = 80, scale = 1f, y = 0f, alpha = 1f)
      }
    }
    shown.clear()
    items.mapTo(shown) { it.key }
    count.setTextSoft(if (items.size < 2) "" else "${items.size}")
    scroll.scrollTo(0, y)
    if (before.isNotEmpty()) {
      list.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
        override fun onPreDraw(): Boolean {
          list.viewTreeObserver.removeOnPreDrawListener(this)
          for ((k, r) in rows) {
            val d = (before[k] ?: continue) - r.top
            if (d == 0) continue
            r.translationY = d.toFloat()
            r.springTo(950, spring = Motion.bounceSoft, y = 0f)
          }
          return true
        }
      })
    }
  }

  private fun text(size: Float, color: Int, face: android.graphics.Typeface) = TextView(context).apply {
    textSize = size
    setTextColor(color)
    typeface = face
    ellipsize = TextUtils.TruncateAt.END
  }

  private fun row(n: Notif): Row {
    val title = text(18f, Palette.TEXT, Fonts.medium)
    val body = text(16f, Palette.TEXT_2, Fonts.regular).apply { setLineSpacing(dp(2f), 1f) }
    val v = Row(context).apply {
      orientation = HORIZONTAL
      // Le texte qui dépasse pendant le dépliage reste dans la carte.
      clipToOutline = true
      setPadding(dpi(16), dpi(15), dpi(18), dpi(16))
      background = GradientDrawable().apply {
        setColor(0x14FFFFFF)
        cornerRadius = dp(24f)
      }
      addView(ImageView(context).apply { setImageDrawable(n.icon) }, LayoutParams(dpi(42), dpi(42)).apply { topMargin = dpi(2) })
      addView(LinearLayout(context).apply {
        orientation = VERTICAL
        addView(text(14f, Palette.TEXT_3, Fonts.regular).apply { maxLines = 1; text = "${n.app} · ${agoText(context, n.time)}" })
        addView(title, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dpi(1) })
        addView(body, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dpi(2) })
      }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dpi(14) })
    }
    v.body = body
    v.fill = { open ->
      title.text = n.title
      title.visibility = if (n.title.isBlank()) View.GONE else View.VISIBLE
      title.maxLines = if (open) 6 else 1
      val t = if (open) n.full else n.text
      body.text = t
      body.visibility = if (t.isBlank()) View.GONE else View.VISIBLE
      // Dépliée, rien n'est coupé : la liste défile.
      body.maxLines = if (open) 400 else 2
    }
    v.fill(n.key in unfolded)
    rows[n.key] = v
    return v
  }
}
