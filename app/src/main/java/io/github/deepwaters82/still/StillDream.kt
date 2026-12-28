package io.github.deepwaters82.still

import android.service.dreams.DreamService
import android.view.WindowManager

/**
 * Économiseur d'écran Still, lancé par Android pendant la charge
 * (Paramètres › Écran › Économiseur d'écran › « Pendant la charge »).
 *
 * Comme StandBy, il ne s'affiche que dans la bonne situation (par défaut : posé de côté et
 * en charge, filaire ou sans fil ; ou Flip à demi plié). Sinon il s'arrête aussitôt et
 * l'écran s'éteint normalement.
 */
class StillDream : DreamService() {
  private var scene: StillScene? = null
  private var prefs: Prefs? = null

  override fun onCreate() {
    super.onCreate()
    // L'écran n'est retenu allumé qu'une fois la décision de s'afficher prise (begin). Sinon,
    // quand Still refuse de démarrer (pas posé de côté), Android prend la fin de cette retenue
    // pour une activité de l'utilisateur : il rallume le téléphone au lieu de le laisser
    // s'endormir, l'économiseur revient 15 s plus tard, refuse encore… et la veille n'arrive jamais.
    isScreenBright = false
    // Décision prise ici, avant qu'Android n'ouvre la fenêtre de l'économiseur : un refus
    // à ce moment-là ne montre rien. Refuser plus tard (fenêtre déjà ouverte) faisait clignoter
    // l'écran au moment de la veille : fenêtre noire, puis retour de l'accueil en fondu
    // (animation de fermeture), puis extinction.
    val p = Prefs(this)
    prefs = p
    // Refus : on ne finit plus ici (0.7.7), voir [hold]… sauf debout et immobile (0.8.2) : sur un
    // support, c'est la veille automatique, pas l'appui sur Marche/Arrêt ; Android éteint aussitôt.
    if (refuseEarly(p)) {
      refused = true
      if (standing) finish()
    }
  }

  /** Refus certain (charge qui ne convient pas, ou pas posé de côté) ; dans le doute, non. */
  private var refused = false
  /** Posé de côté d'après la mesure de [refuseEarly] (null : pas mesuré ou inconnu). */
  private var earlySideways: Boolean? = null
  private var hasHinge = false
  /** Debout sur un support (voir [Posture.standing]). */
  private var standing = false

  private fun refuseEarly(p: Prefs): Boolean {
    if (!Posture.powerOk(this, p.launchPower)) return true
    if (p.launchPosition == Prefs.LAUNCH_ANY || p.flipMode == Prefs.FLIP_ALWAYS) return false
    val posture = Posture(this)
    hasHinge = posture.hasHinge
    // Flip en automatique : la charnière ne se lit qu'avec la fenêtre ouverte (décision plus tard).
    if (posture.hasHinge && p.flipMode == Prefs.FLIP_AUTO) return false
    // Environ 0,1 s : quelques mesures de l'accéléromètre. Inconnu → on décidera plus tard.
    val side = posture.sampleNow(300)
    earlySideways = side
    standing = posture.standing
    return side == false
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    if (refused) { hold(); return }
    // Interactif : le lecteur et les notifications se touchent ; un double toucher (ou Retour) quitte.
    isInteractive = true
    isFullscreen = true
    window?.let { w ->
      w.attributes = w.attributes.apply {
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        // Pivotement sans l'animation d'Android (l'image qui tourne) : coupe franche, invisible
        // puisque tout est noir à ce moment-là (0.7.2 : on la voyait encore à l'entrée).
        rotationAnimation = WindowManager.LayoutParams.ROTATION_ANIMATION_JUMPCUT
      }
      w.limitRefreshRate()
    }
    // Fond noir sous la scène : pendant les pivotements (entrée, sortie), on ne voit que du noir.
    window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK))
    val s = StillScene(this, onExit = { wakeUp() }, onNight = { isScreenBright = !it })
    // Rien de visible tant que la décision de démarrer n'est pas prise.
    s.root.alpha = 0f
    scene = s
    setContentView(s.root)
    // Déjà posé de côté (mesure de onCreate) : le paysage est demandé tout de suite, pour que
    // l'écran pivote pendant que tout est encore noir. Avant (0.7.0), Still apparaissait en
    // portrait (écran de verrouillage oblige) et ne pivotait qu'une à deux secondes plus tard.
    if (prefs?.launchPosition != Prefs.LAUNCH_ANY && earlySideways == true && !hasHinge) lockLandscape()
  }

  private val handler = android.os.Handler(android.os.Looper.getMainLooper())

  /**
   * Refus (pas posé de côté, charge qui ne convient pas) : écran noir, éteint autant que la
   * fenêtre le permet, puis fin une fois passé le délai de mise en veille du téléphone.
   *
   * Finir tout de suite ne marche que si l'économiseur vient de la mise en veille automatique.
   * Sur un Pixel (Android 17), le bouton Marche/Arrêt lance l'économiseur pendant la charge ;
   * l'utilisateur venait de se servir du téléphone, et Android traite un économiseur qui s'arrête
   * aussitôt comme un réveil (« DREAM_FINISHED ») : l'écran se rallumait, impossible de l'éteindre.
   * Après le délai de mise en veille, Android éteint l'écran au lieu de le rallumer. Un toucher
   * réveille (écran de verrouillage) ; un nouvel appui sur Marche/Arrêt éteint tout de suite.
   */
  private fun hold() {
    refused = true
    scene?.let { it.stop(); scene = null }
    // Interactif : sinon la fin d'appui sur Marche/Arrêt, reçue par la fenêtre, réveillait tout de
    // suite (vu sur le Pixel). Un toucher réveille quand même (voir la vue noire).
    isInteractive = true
    isFullscreen = true
    isScreenBright = false
    window?.let { w ->
      w.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK))
      // 0 : luminosité la plus basse possible (rétroéclairage coupé là où Android le permet).
      w.attributes = w.attributes.apply { screenBrightness = 0f }
    }
    setContentView(android.view.View(this).apply {
      setBackgroundColor(android.graphics.Color.BLACK)
      setOnTouchListener { _, e -> if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) wakeUp(); true }
    })
    val timeout = runCatching {
      android.provider.Settings.System.getLong(contentResolver, android.provider.Settings.System.SCREEN_OFF_TIMEOUT)
    }.getOrDefault(60_000L).coerceIn(5_000L, 30 * 60_000L)
    handler.removeCallbacksAndMessages(null)
    handler.postDelayed({ finish() }, timeout + 1_500L)
  }

  private fun lockLandscape() {
    (window?.context as? android.app.Activity)?.requestedOrientation =
      android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
  }

  /**
   * Attend que l'écran ait l'orientation voulue ([land] : paysage, sinon portrait ; null : peu
   * importe), puis encore [settleMs] de noir, avant [then]. Au plus 2,5 s d'attente.
   */
  private fun afterRotation(s: StillScene, land: Boolean?, settleMs: Long, then: () -> Unit) {
    val root = s.root
    val t0 = android.os.SystemClock.uptimeMillis()
    val check = object : Runnable {
      override fun run() {
        if (scene !== s) return
        val w = root.width
        val h = root.height
        val ok = land == null || (w > 0 && h > 0 && (if (land) w > h else h > w))
        if (ok || android.os.SystemClock.uptimeMillis() - t0 > 2500) root.postDelayed({ if (scene === s) then() }, settleMs)
        else root.postDelayed(this, 40)
      }
    }
    root.post(check)
  }

  override fun onDreamingStarted() {
    super.onDreamingStarted()
    val s = scene ?: return
    val p = prefs ?: Prefs(this)
    if (refused) return
    if (!Posture.powerOk(this, p.launchPower)) { hold(); return }
    if (p.launchPosition == Prefs.LAUNCH_ANY) { begin(s); return }
    // Posé de côté (accéléromètre), ou Flip à demi plié ; à défaut de capteur, l'écran en paysage.
    if (p.flipMode == Prefs.FLIP_AUTO) s.posture.watchHinge()
    s.posture.sample(700) {
      if (scene !== s) return@sample
      val landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
      val ok = s.flexAllowed() || (s.posture.sideways ?: landscape)
      if (ok) begin(s) else hold()
    }
  }

  private fun begin(s: StillScene) {
    isScreenBright = true
    if (prefs?.launchPosition != Prefs.LAUNCH_ANY) {
      // Comme StandBy : l'écran reste en paysage (l'un ou l'autre sens) ; remis debout, Still
      // s'efface en paysage puis quitte, et seul l'écran de verrouillage pivote. Sans ce verrou,
      // tout basculait d'abord en portrait (disposition refaite, sautillement) avant le fondu.
      // Pas sur un pliant : le Flip à demi plié s'affiche en portrait.
      locked = !s.posture.hasHinge
      if (locked) {
        lockLandscape()
        s.posture.watchUpright { if (!s.flexAllowed()) wakeUp() }
      }
      // Filet de sécurité (verrou refusé, pliant) : l'écran est passé en portrait.
      s.onPortrait = { if (!s.flexAllowed()) wakeUp() }
    }
    // Still n'apparaît qu'une fois l'écran pivoté et posé (un instant de noir en plus) :
    // plus de disposition en portrait vue avant le paysage.
    afterRotation(s, if (locked) true else null, ENTER_BLACK_MS) { s.start() }
  }

  /** Orientation figée en paysage pendant l'affichage. */
  private var locked = false

  override fun onDreamingStopped() {
    scene?.stop()
    super.onDreamingStopped()
  }

  /**
   * Le système demande la sortie : fondu au noir, puis, si l'écran était figé en paysage, retour
   * en portrait **dans le noir** avant de finir. L'écran de verrouillage ne pivote qu'en portrait :
   * sans cela, on le voyait apparaître en paysage puis tourner (0.7.0).
   */
  override fun onWakeUp() {
    val s = scene ?: return super.onWakeUp()
    s.exit {
      if (!locked) { finish(); return@exit }
      (window?.context as? android.app.Activity)?.requestedOrientation =
        android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
      afterRotation(s, false, EXIT_BLACK_MS) { finish() }
    }
  }

  companion object {
    /**
     * Noir gardé après le pivotement, avant l'entrée et avant la fin. 0.7.7 : allongé (demandé,
     * vu sur un Pixel) : l'animation de pivotement du système dure plus longtemps que le
     * changement de taille de la fenêtre, et on en voyait la fin au début du fondu.
     */
    const val ENTER_BLACK_MS = 900L
    const val EXIT_BLACK_MS = 800L
  }

  override fun onDetachedFromWindow() {
    handler.removeCallbacksAndMessages(null)
    scene?.stop()
    scene = null
    super.onDetachedFromWindow()
  }
}
