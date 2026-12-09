package io.github.deepwaters82.still

import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.notification.StatusBarNotification
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.min

/** Un appel (téléphone, WhatsApp, Teams…), lu dans sa notification. */
class Call(
  val key: String,
  val app: String,
  val name: String,
  val detail: String,
  val avatar: Drawable?,
  /** Sonne encore (sinon : en cours). */
  val incoming: Boolean,
  /** Début de l'appel en cours (pour la durée), 0 si inconnu. */
  val since: Long,
  val answer: PendingIntent?,
  val decline: PendingIntent?,
  val hangUp: PendingIntent?,
) {
  companion object {
    /**
     * Notification d'appel → [Call] : catégorie « appel » et notification permanente. Les boutons
     * viennent du style d'appel (Android 12+) ou, à défaut, des actions nommées.
     */
    fun of(ctx: Context, sbn: StatusBarNotification, app: String): Call? {
      val n = sbn.notification ?: return null
      if (n.category != Notification.CATEGORY_CALL) return null
      if (!sbn.isOngoing && n.flags and Notification.FLAG_FOREGROUND_SERVICE == 0) return null
      val x = n.extras
      var answer: PendingIntent? = null
      var decline: PendingIntent? = null
      var hangUp: PendingIntent? = null
      var type = 0
      if (Build.VERSION.SDK_INT >= 31) {
        type = x.getInt(Notification.EXTRA_CALL_TYPE, 0)
        @Suppress("DEPRECATION")
        answer = x.getParcelable(Notification.EXTRA_ANSWER_INTENT) as? PendingIntent
        @Suppress("DEPRECATION")
        decline = x.getParcelable(Notification.EXTRA_DECLINE_INTENT) as? PendingIntent
        @Suppress("DEPRECATION")
        hangUp = x.getParcelable(Notification.EXTRA_HANG_UP_INTENT) as? PendingIntent
      }
      // Sans style d'appel : d'après le nom des boutons.
      for (a in n.actions.orEmpty()) {
        val t = a.title?.toString()?.lowercase() ?: continue
        when {
          answer == null && Regex("répond|repond|answer|accept|décroch|decroch").containsMatchIn(t) -> answer = a.actionIntent
          decline == null && Regex("refus|decline|reject|ignor").containsMatchIn(t) -> decline = a.actionIntent
          hangUp == null && Regex("raccroch|hang|termin|end call|fin").containsMatchIn(t) -> hangUp = a.actionIntent
        }
      }
      val text = x.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
      val ringing = RINGING.containsMatchIn(text)
      val incoming = when (type) {
        1, 3 -> true // entrant, filtrage
        // L'appli Téléphone de Samsung (com.samsung.android.incallui) annonce l'appel qui sonne
        // comme « en cours » (type 2, seul bouton Raccrocher), avec le texte « Appel entrant ».
        2 -> ringing && !x.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
        else -> answer != null || n.fullScreenIntent != null || ringing
      }
      var person: android.app.Person? = null
      if (Build.VERSION.SDK_INT >= 31) {
        @Suppress("DEPRECATION")
        person = x.getParcelable(Notification.EXTRA_CALL_PERSON) as? android.app.Person
      }
      val name = person?.name?.toString()?.takeIf { it.isNotBlank() }
        ?: x.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() }
        ?: app
      val detail = text
      val avatar = runCatching { person?.icon?.loadDrawable(ctx) }.getOrNull()
        ?: runCatching { n.getLargeIcon()?.loadDrawable(ctx) }.getOrNull()
      return Call(
        key = sbn.key,
        app = app,
        name = name.trim(),
        detail = detail.trim(),
        avatar = avatar,
        incoming = incoming,
        since = if (!incoming && n.`when` > 0) n.`when` else 0L,
        answer = answer,
        decline = decline ?: hangUp,
        hangUp = hangUp ?: decline,
      )
    }

    val RINGING = Regex("entrant|incoming|sonne|ringing", RegexOption.IGNORE_CASE)

    /** Déclenche un bouton de la notification (au premier plan : l'appli peut ouvrir son écran). */
    fun fire(ctx: Context, pi: PendingIntent?): Boolean {
      pi ?: return false
      return runCatching {
        if (Build.VERSION.SDK_INT >= 34) {
          @Suppress("DEPRECATION")
          val o = ActivityOptions.makeBasic()
            .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
          pi.send(ctx, 0, null, null, null, null, o.toBundle())
        } else pi.send()
      }.isSuccess
    }
  }
}

/** Icône du combiné (décroché ou raccroché), en blanc. */
fun handset(context: Context, hangUp: Boolean): Drawable =
  context.getDrawable(if (hangUp) R.drawable.ic_call_end else R.drawable.ic_call)!!.mutate()

/** Pas de photo de l'appelant : ses initiales (ou une silhouette pour un numéro) sur un disque. */
class Initials(private val name: String, private val tint: Int) : Drawable() {
  private val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tint }
  private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    this.color = 0xFFFFFFFF.toInt()
    typeface = Fonts.medium
    textAlign = Paint.Align.CENTER
  }
  private val letters = name.split(Regex("\\s+")).mapNotNull { w -> w.firstOrNull { it.isLetter() } }
    .take(2).joinToString("").uppercase()

  override fun draw(canvas: Canvas) {
    val b = bounds
    val r = min(b.width(), b.height()) / 2f
    val cx = b.exactCenterX()
    val cy = b.exactCenterY()
    canvas.drawCircle(cx, cy, r, disc)
    if (letters.isNotEmpty()) {
      text.textSize = r * (if (letters.length > 1) 0.78f else 0.9f)
      canvas.drawText(letters, cx, cy - (text.descent() + text.ascent()) / 2f, text)
    } else {
      // Silhouette : tête et épaules.
      text.style = Paint.Style.FILL
      canvas.drawCircle(cx, cy - r * 0.2f, r * 0.27f, text)
      canvas.drawRoundRect(cx - r * 0.5f, cy + r * 0.18f, cx + r * 0.5f, cy + r * 0.62f, r * 0.3f, r * 0.3f, text)
    }
  }

  override fun setAlpha(alpha: Int) { disc.alpha = alpha; text.alpha = alpha }
  override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { disc.colorFilter = colorFilter; text.colorFilter = colorFilter }
  @Deprecated("Deprecated in Java")
  override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}

/** Ondes qui s'élargissent autour de la photo de l'appelant, tant que ça sonne. */
class Ripples(context: Context) : View(context) {
  private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private var t = 0f
  private var anim: ValueAnimator? = null
  var color = 0xFF30D158.toInt()

  fun start() {
    if (anim != null) return
    anim = ValueAnimator.ofFloat(0f, 1f).apply {
      duration = 2200
      repeatCount = ValueAnimator.INFINITE
      interpolator = android.view.animation.LinearInterpolator()
      addUpdateListener { t = it.animatedValue as Float; invalidate() }
      start()
    }
  }

  fun stop() {
    anim?.cancel()
    anim = null
    t = 0f
    invalidate()
  }

  override fun onDraw(canvas: Canvas) {
    if (anim == null) return
    val cx = width / 2f
    val cy = height / 2f
    val r0 = min(width, height) * 0.30f
    val r1 = min(width, height) * 0.5f
    for (k in 0 until 2) {
      val f = (t + k * 0.5f) % 1f
      val e = Motion.fade.getInterpolation(f)
      paint.color = color
      paint.alpha = ((1f - f) * 70).toInt()
      canvas.drawCircle(cx, cy, r0 + (r1 - r0) * e, paint)
    }
  }

  override fun onDetachedFromWindow() {
    stop()
    super.onDetachedFromWindow()
  }
}

/**
 * Appels : une seule **pilule** en haut de l'écran (choix de l'utilisateur en 0.6.1, à la place
 * de la grande carte). Quand ça sonne : photo entourée d'ondes, nom, « Appel entrant » en vert,
 * Refuser / Répondre ; le reste de Still passe en fondu derrière (voile noir) pour mettre l'appel
 * en évidence. Décroché : la même pilule garde la photo et le nom, affiche « En appel · durée » et
 * Raccrocher, et le voile s'en va. Au-dessus de tout, voile de nuit compris. Still garde le
 * paysage ; l'appli de téléphone peut afficher son propre écran ou son bandeau par-dessus.
 */
class CallView(context: Context) : FrameLayout(context) {
  private val scrim = View(context).apply {
    setBackgroundColor(0xB3000000.toInt())
    alpha = 0f
  }
  private fun round(color: Int, icon: Drawable, size: Int) = ImageView(context).apply {
    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
    setImageDrawable(icon)
    val p = (size * 0.27f).toInt()
    setPadding(p, p, p, p)
    isClickable = true
  }
  private val ripples = Ripples(context)
  private val avatar = ImageView(context).apply {
    scaleType = ImageView.ScaleType.CENTER_CROP
    roundCorners(dp(999f))
  }
  /** Photo de l'appelant, avec les ondes derrière tant que ça sonne. */
  private val face = FrameLayout(context).apply {
    clipChildren = false
    addView(ripples, LayoutParams(dpi(68), dpi(68), Gravity.CENTER))
    addView(avatar, LayoutParams(dpi(46), dpi(46), Gravity.CENTER))
  }
  private val name = TextView(context).apply {
    textSize = 18f
    setTextColor(Palette.TEXT)
    typeface = Fonts.medium
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
  }
  private val state = TextView(context).apply {
    textSize = 14f
    setTextColor(0xFF30D158.toInt())
    typeface = Fonts.regular
    fontFeatureSettings = "tnum"
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
  }
  val declineBtn = round(0xFFFF3B30.toInt(), handset(context, hangUp = true), dpi(52))
  val answerBtn = round(0xFF30D158.toInt(), handset(context, hangUp = false), dpi(52))
  val hangUpBtn = round(0xFFFF3B30.toInt(), handset(context, hangUp = true), dpi(52))
  private val pill = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    background = io.github.deepwaters82.still.pill(context, Palette.CARD)
    setPadding(dpi(4), dpi(6), dpi(12), dpi(6))
    clipChildren = false
    clipToPadding = false
    addView(face, LinearLayout.LayoutParams(dpi(68), dpi(68)))
    addView(LinearLayout(context).apply {
      orientation = LinearLayout.VERTICAL
      addView(name)
      addView(state)
    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dpi(6); marginEnd = dpi(12) })
    addView(declineBtn, LinearLayout.LayoutParams(dpi(52), dpi(52)))
    addView(answerBtn, LinearLayout.LayoutParams(dpi(52), dpi(52)).apply { marginStart = dpi(14) })
    addView(hangUpBtn, LinearLayout.LayoutParams(dpi(52), dpi(52)))
    isClickable = true
  }

  /** Ce qui est affiché : 0 rien, 1 appel entrant, 2 appel en cours. */
  var mode = 0
    private set
  private var since = 0L
  private val ticker = Handler(Looper.getMainLooper())
  private val tick = object : Runnable {
    override fun run() {
      if (mode != 2) return
      state.text = if (since > 0) "En appel · " + elapsed() else "En appel"
      ticker.postDelayed(this, 1000 - (System.currentTimeMillis() - since).mod(1000L) + 20)
    }
  }

  init {
    visibility = GONE
    clipChildren = false
    addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    addView(pill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dpi(16) })
    pill.visibility = GONE
  }

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val w = MeasureSpec.getSize(widthMeasureSpec)
    (pill.layoutParams as LayoutParams).width = min(w - dpi(24), dpi(460))
    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
  }

  private fun elapsed(): String {
    val s = ((System.currentTimeMillis() - since) / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
  }

  /** Le toucher [ev] (au début du geste) est-il pour l'appel ? Entrant : tout l'écran. */
  fun wantsTouch(ev: MotionEvent): Boolean = when (mode) {
    1 -> true
    2 -> pill.isShown && ev.x >= pill.left && ev.x < pill.right && ev.y >= pill.top && ev.y < pill.bottom
    else -> false
  }

  fun show(c: Call) {
    name.text = c.name
    avatar.setImageDrawable(c.avatar ?: Initials(c.name, Palette.blend(Palette.CARD, 0xFF8E8E93.toInt(), 0.55f)))
    if (c.incoming) {
      // « Appel vocal entrant » (WhatsApp), « Appel entrant » (Samsung), sinon l'appli.
      val says = c.detail.takeIf { Call.RINGING.containsMatchIn(it) }
      state.text = says ?: listOf("Appel entrant", c.app).filter { it.isNotBlank() }.joinToString(" · ")
      answerBtn.visibility = if (c.answer != null) VISIBLE else GONE
      if (mode != 1) enterRing()
    } else {
      since = c.since.takeIf { it > 0 } ?: if (mode == 2 && since > 0) since else System.currentTimeMillis()
      if (mode != 2) enterTalk()
      ticker.removeCallbacks(tick)
      tick.run()
    }
  }

  private fun enterRing() {
    mode = 1
    visibility = VISIBLE
    scrim.isClickable = true
    // Still passe en fondu derrière la pilule.
    scrim.animate().cancel()
    scrim.animate().alpha(1f).setStartDelay(0).setDuration(900).setInterpolator(Motion.fade).start()
    declineBtn.visibility = VISIBLE
    hangUpBtn.visibility = GONE
    pill.visibility = VISIBLE
    pill.animate().cancel()
    pill.alpha = 0f
    pill.scaleX = 0.86f
    pill.scaleY = 0.86f
    pill.translationY = -dp(36f)
    pill.springTo(1100, y = 0f, scale = 1f, alpha = 1f)
    ripples.start()
    for ((i, b) in listOf(declineBtn, answerBtn).withIndex()) {
      b.scaleX = 0.4f
      b.scaleY = 0.4f
      b.springTo(900, delay = 260L + i * 90L, spring = Motion.pop, scale = 1f)
    }
    nudgeAnswer()
  }

  /** Le bouton Répondre « sautille » doucement, toutes les deux secondes. */
  private val nudge = Runnable { nudgeAnswer() }
  private fun nudgeAnswer() {
    ticker.removeCallbacks(nudge)
    if (mode != 1) return
    answerBtn.animate().scaleX(1.12f).scaleY(1.12f).setStartDelay(0).setDuration(220).setInterpolator(Motion.standard)
      .withEndAction { answerBtn.springTo(700, spring = Motion.pop, scale = 1f) }.start()
    ticker.postDelayed(nudge, 2200)
  }

  private fun enterTalk() {
    val was = mode
    mode = 2
    visibility = VISIBLE
    scrim.isClickable = false
    ticker.removeCallbacks(nudge)
    ripples.stop()
    scrim.animate().cancel()
    scrim.animate().alpha(0f).setStartDelay(0).setDuration(700).setInterpolator(Motion.fade).start()
    answerBtn.animate().cancel()
    answerBtn.visibility = GONE
    declineBtn.visibility = GONE
    hangUpBtn.visibility = VISIBLE
    hangUpBtn.scaleX = 0.5f
    hangUpBtn.scaleY = 0.5f
    hangUpBtn.springTo(800, spring = Motion.pop, scale = 1f)
    pill.visibility = VISIBLE
    if (was == 1) {
      // Même pilule : petit rebond au décroché.
      pill.animate().cancel()
      pill.scaleX = 0.96f
      pill.scaleY = 0.96f
      pill.springTo(700, spring = Motion.pop, scale = 1f, alpha = 1f)
    } else {
      pill.animate().cancel()
      pill.alpha = 0f
      pill.translationY = -dp(30f)
      pill.springTo(1000, y = 0f, alpha = 1f)
    }
  }

  /** L'appel est terminé (ou refusé). */
  fun hide() {
    if (mode == 0) return
    mode = 0
    scrim.isClickable = false
    ticker.removeCallbacks(tick)
    ticker.removeCallbacks(nudge)
    ripples.stop()
    pill.animate().cancel()
    pill.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f).translationY(-dp(20f)).setStartDelay(0).setDuration(450)
      .setInterpolator(Motion.exit).withEndAction {
        if (mode == 0) {
          pill.visibility = GONE
          pill.scaleX = 1f; pill.scaleY = 1f; pill.translationY = 0f
        }
      }.start()
    scrim.animate().cancel()
    scrim.animate().alpha(0f).setStartDelay(0).setDuration(700).setInterpolator(Motion.fade)
      .withEndAction { if (mode == 0) visibility = GONE }.start()
  }

  fun clear() {
    mode = 0
    ticker.removeCallbacksAndMessages(null)
    ripples.stop()
    pill.visibility = GONE
    scrim.alpha = 0f
    visibility = GONE
  }
}

/** Branche la vue des appels sur les notifications (et sur les boutons). */
class CallLayer(private val view: CallView) : NotificationHub.Listener {
  private val ctx = view.context
  private var running = false
  private var current: Call? = null
  /** Un appel s'affiche ou s'en va (la nuit, écran éteint : on lève le voile). */
  var onShown: ((Boolean) -> Unit)? = null

  init {
    view.answerBtn.setOnClickListener {
      val c = current ?: return@setOnClickListener
      press(view.answerBtn)
      Call.fire(ctx, c.answer)
    }
    view.declineBtn.setOnClickListener {
      val c = current ?: return@setOnClickListener
      press(view.declineBtn)
      Call.fire(ctx, c.decline)
      // La notification disparaîtra ; sans attendre, la carte s'en va.
      end(c.key)
    }
    view.hangUpBtn.setOnClickListener {
      val c = current ?: return@setOnClickListener
      press(view.hangUpBtn)
      Call.fire(ctx, c.hangUp)
      end(c.key)
    }
  }

  private fun press(v: View) {
    v.animate().cancel()
    v.scaleX = 0.86f
    v.scaleY = 0.86f
    v.springTo(600, spring = Motion.pop, scale = 1f)
  }

  fun start() {
    running = true
    NotificationHub.listeners += this
    NotificationHub.calls().firstOrNull()?.let { onCall(it) }
  }

  fun stop() {
    running = false
    NotificationHub.listeners -= this
    handler.removeCallbacks(showPending)
    pending = null
    current = null
    view.clear()
  }

  /** Pour les essais (version de débogage) : un faux appel. */
  fun fake(c: Call?) { if (c == null) current?.let { end(it.key) } else onCall(c) }

  override fun onPosted(n: Notif) {}
  override fun onRemoved(key: String) = end(key)

  private val handler = Handler(Looper.getMainLooper())
  private var pending: Call? = null
  private val showPending = Runnable { pending?.let { pending = null; reveal(it) } }

  override fun onCall(c: Call) {
    if (!running) return
    handler.removeCallbacks(showPending)
    pending = null
    // Samsung pose d'abord la notification sans texte (« en cours », type 2), puis ~1 s plus tard
    // avec « Appel entrant » : un appel neuf vu « en cours » sans texte attend 1,5 s, sinon la
    // pastille « En appel » s'afficherait un instant avant la carte qui sonne.
    if (current == null && !c.incoming && c.detail.isBlank() && c.since == 0L) {
      pending = c
      handler.postDelayed(showPending, 1500)
      return
    }
    reveal(c)
  }

  private fun reveal(c: Call) {
    val wasShown = current != null
    current = c
    view.show(c)
    if (!wasShown) onShown?.invoke(true)
  }

  private fun end(key: String) {
    if (pending?.key == key) { handler.removeCallbacks(showPending); pending = null }
    if (current?.key != key) return
    current = null
    view.hide()
    onShown?.invoke(false)
  }
}
