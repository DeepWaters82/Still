package io.github.deepwaters82.still

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import java.util.concurrent.Executors

/** Réglages : mise en route, horloge, éléments affichés, albums. */
class SettingsActivity : Activity() {
  private lateinit var prefs: Prefs
  private lateinit var content: LinearLayout
  private lateinit var photoStatus: Row
  private lateinit var listenerStatus: Row
  private lateinit var calendarStatus: Row
  private lateinit var albumBox: LinearLayout
  private lateinit var appBox: LinearLayout
  private val io = Executors.newSingleThreadExecutor()
  private val main = Handler(Looper.getMainLooper())
  private var accent = 0
  private var textPrimary = 0
  private var textSecondary = 0
  private var surface = 0
  // Couleurs Material You (Android 12+), sinon tirées de l'accent du thème.
  private var primary = 0
  private var onPrimary = 0
  private var tonal = 0
  private var onTonal = 0

  private class Row(val view: View, val subtitle: TextView, val button: Button?)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // Lancée depuis l'écran verrouillé (raccourci de l'écran de verrouillage chez Samsung, qui ne
    // propose qu'une entrée par appli ; One UI ajoute alors `fromLockscreen=true`, relevé sur le
    // S23 en 0.7.6) : Still s'ouvre tout de suite, comme « Activer Still ». Les réglages, eux, ne
    // s'affichent jamais par-dessus l'écran verrouillé.
    if (intent.getBooleanExtra("fromLockscreen", false) ||
      getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true
    ) {
      startActivity(Intent(this, LiveActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
      finish()
      return
    }
    // `showWhenLocked` du manifeste ne sert qu'au lancement depuis l'écran verrouillé : ouverts
    // normalement, les réglages restent derrière l'écran de verrouillage quand il revient.
    if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(false)
    prefs = Prefs(this)
    readTheme()

    content = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(dpi(20), dpi(12), dpi(20), dpi(32))
    }
    val scroll = ScrollView(this).apply {
      addView(content)
      isFillViewport = true
      // Le contenu s'arrête sous la barre d'état au lieu de passer derrière ses icônes.
      clipToPadding = true
    }
    scroll.setOnApplyWindowInsetsListener { v, insets ->
      if (Build.VERSION.SDK_INT >= 30) {
        val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        v.setPadding(b.left, b.top, b.right, b.bottom)
      } else {
        @Suppress("DEPRECATION")
        v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
      }
      insets
    }
    setContentView(scroll)
    build()
  }

  override fun onResume() {
    super.onResume()
    refreshStatus()
  }

  override fun onDestroy() {
    io.shutdownNow()
    super.onDestroy()
  }

  private fun readTheme() {
    val a = theme.obtainStyledAttributes(intArrayOf(
      android.R.attr.colorAccent,
      android.R.attr.textColorPrimary,
      android.R.attr.textColorSecondary,
      android.R.attr.colorBackgroundFloating,
    ))
    accent = a.getColor(0, 0xFF8AB4F8.toInt())
    textPrimary = a.getColor(1, 0xFF000000.toInt())
    textSecondary = a.getColor(2, 0xFF666666.toInt())
    surface = a.getColor(3, 0x14888888)
    a.recycle()
    val dark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
      android.content.res.Configuration.UI_MODE_NIGHT_YES
    if (Build.VERSION.SDK_INT >= 31) {
      fun c(id: Int) = getColor(id)
      primary = c(if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600)
      onPrimary = c(if (dark) android.R.color.system_accent1_800 else android.R.color.system_accent1_0)
      tonal = c(if (dark) android.R.color.system_accent2_700 else android.R.color.system_accent2_100)
      onTonal = c(if (dark) android.R.color.system_accent2_100 else android.R.color.system_accent2_900)
      accent = primary
    } else {
      primary = accent
      onPrimary = 0xFFFFFFFF.toInt()
      tonal = (accent and 0x00FFFFFF) or 0x38000000
      onTonal = textPrimary
    }
  }

  // --- Construction ----------------------------------------------------------------

  private fun build() {
    // En-tête : la petite Lune et le nom.
    val header = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      setPadding(dpi(4), dpi(24), 0, dpi(20))
      addView(ImageView(context).apply { setImageResource(R.mipmap.ic_launcher) }, LinearLayout.LayoutParams(dpi(60), dpi(60)))
      addView(LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(label("Still", 30f, textPrimary, Fonts.light))
        addView(label("Un mode veille simple et discret.", 15f, textSecondary, Fonts.regular))
      }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dpi(16) })
    }
    content.addView(header)

    // Mise en route.
    section("Mise en route").apply {
      addView(row("Économiseur d'écran", "Choisissez Still, puis « Pendant la charge ».", "Ouvrir") {
        openFirst(Intent(Settings.ACTION_DREAM_SETTINGS), Intent(Settings.ACTION_DISPLAY_SETTINGS))
      }.view)
      photoStatus = row("Photos", "", "Autoriser") { askPhotos() }
      addView(photoStatus.view)
      listenerStatus = row("Notifications et lecteur", "", "Autoriser") { askListener() }
      addView(listenerStatus.view)
      calendarStatus = row("Agenda", "", "Autoriser") { askCalendar() }
      addView(calendarStatus.view)
    }

    content.addView(LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      addView(pillButton("Aperçu", filled = false) {
        startActivity(Intent(this@SettingsActivity, PreviewActivity::class.java))
      }.apply { textSize = 16f }, LinearLayout.LayoutParams(0, dpi(56), 1f))
      addView(pillButton("Activer", filled = true) {
        startActivity(Intent(this@SettingsActivity, PreviewActivity::class.java).putExtra(PreviewActivity.EXTRA_LIVE, true))
      }.apply { textSize = 16f }, LinearLayout.LayoutParams(0, dpi(56), 1f).apply { marginStart = dpi(12) })
    }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dpi(16) })
    content.addView(label(
      "Activer : Still s'affiche tout de suite, même débranché, et reste allumé jusqu'à ce que vous en sortiez " +
        "(l'écran ne se met pas en veille : attention à la batterie). Il revient par-dessus l'écran de verrouillage " +
        "et baisse la luminosité la nuit. " +
        "Touchez deux fois l'écran pour quitter. Touchez l'horloge pour laisser toute la place à la photo. " +
        "Balayez de côté pour changer de page, vers le haut ou le bas pour changer d'horloge. " +
        "Avec les pages, touchez la photo pour passer à la suivante. " +
        "Touchez une notification pour la lire en entier, balayez-la de côté pour passer à la suivante.",
      13f, textSecondary, Fonts.regular,
    ).apply { setPadding(dpi(6), dpi(8), dpi(6), 0) })

    // Démarrage.
    section("Démarrage").apply {
      addView(sub("Position du téléphone"))
      addView(choices(listOf("Posé en paysage", "Toutes"), prefs.launchPosition.coerceIn(0, 1)) { prefs.launchPosition = it })
      addView(sub("Charge"))
      addView(choices(listOf("Toutes", "Filaire", "Sans fil"), prefs.launchPower.coerceIn(0, 2)) { prefs.launchPower = it })
      addView(note(
        "Comme StandBy : Still s'affiche quand le téléphone charge, posé de côté (sur un support, par exemple). " +
          "Sinon, l'écran s'éteint comme d'habitude. Remis debout, Still se ferme."
      ))
    }

    // Pages.
    section("Pages").apply {
      addView(choices(listOf("Pages", "Écran unique"), if (prefs.pages) 0 else 1) { prefs.pages = it == 0 })
      addView(note(
        "Comme StandBy : balayez de côté pour passer d'une page à l'autre. " +
          "Écran unique : la photo et l'horloge seulement."
      ))
      addView(sub("Pages affichées"))
      // Une page au moins reste cochée : décocher la dernière la remet aussitôt.
      val pageGetters = listOf({ prefs.pagePhoto }, { prefs.pageWidgets }, { prefs.pageBig }, { prefs.showCalendar })
      fun pageToggle(title: String, subtitle: String, i: Int, set: (Boolean) -> Unit): View {
        var sw: Switch? = null
        val v = toggle(title, subtitle, pageGetters[i]()) { on ->
          if (!on && pageGetters.withIndex().none { (j, get) -> j != i && get() }) {
            sw?.isChecked = true
            android.widget.Toast.makeText(this@SettingsActivity, "Gardez au moins une page", android.widget.Toast.LENGTH_SHORT).show()
          } else set(on)
        }
        sw = (v as android.view.ViewGroup).getChildAt(v.childCount - 1) as Switch
        return v
      }
      addView(pageToggle("Photos", "Le diaporama avec l'heure", 0) { prefs.pagePhoto = it })
      addView(pageToggle("Horloge et widgets", "L'heure, la batterie et le lecteur, sans photo", 1) { prefs.pageWidgets = it })
      // Page conditionnelle (seulement pendant une lecture) : hors du garde-fou « au moins une page ».
      addView(toggle("Lecteur", "Pochette, titre et commandes sur tout l'écran, pendant une lecture", prefs.pageMedia) { prefs.pageMedia = it })
      addView(pageToggle("Grande horloge", "L'heure sur tout l'écran", 2) { prefs.pageBig = it })
      addView(pageToggle("Agenda", "Le mois et les rendez-vous du jour (autorisation Agenda)", 3) { prefs.showCalendar = it })
      addView(toggle("Reprendre la dernière page", "Sinon, Still s'ouvre toujours sur la première", prefs.resumePage) { prefs.resumePage = it })
      addView(toggle("La nuit, grande horloge", "De 22 h à 7 h, Still s'ouvre sur la grande horloge (même décochée plus haut)", prefs.nightBigClock) { prefs.nightBigClock = it })
    }

    // Horloge.
    section("Horloge").apply {
      addView(sub("Horloge et widgets"))
      addView(choices(listOf("Numérique", "Analogique"), if (prefs.analogClock) 1 else 0) { prefs.analogClock = it == 1 })
      addView(sub("Grande horloge"))
      addView(choices(listOf("Numérique", "Analogique"), if (prefs.bigAnalog) 1 else 0) { prefs.bigAnalog = it == 1 })
      addView(sub("Chiffres"))
      addView(choices(listOf("Fine", "Épaisse"), if (prefs.bigBold) 1 else 0) { prefs.bigBold = it == 1 })
      addView(note(
        "Pour toutes les horloges numériques. Fine : chiffres légers, comme One UI. Épaisse : chiffres pleins " +
          "en deux tons, comme l'horloge d'Android (couleurs du fond d'écran avec Material You)."
      ))
    }

    // Éléments affichés.
    section("Affichage").apply {
      addView(toggle("Batterie", "Niveau et temps restant avant la charge complète, ou avant la limite de charge choisie (protection de la batterie)", prefs.showBattery) { prefs.showBattery = it })
      addView(choices(listOf("Pilule", "Horizontale", "Verticale", "Nothing"), prefs.batteryStyle.coerceIn(0, 3)) { prefs.batteryStyle = it })
      addView(toggle("Notifications", "Apparaissent en douceur, puis rejoignent une pile discrète", prefs.showNotifications) { prefs.showNotifications = it })
      addView(toggle(
        "Liste des notifications",
        "Double toucher sur une notification ou sur la pile : la liste reste affichée à droite (en bas en portrait), " +
          "à la place de la carte et de la pile. Double toucher sur la liste pour revenir à la carte et à la pile",
        prefs.notifPanel,
      ) { prefs.notifPanel = it })
      addView(toggle(
        "Toutes les applis",
        "Sinon, seulement les notifications des applis cochées",
        prefs.notifAllApps,
      ) { prefs.notifAllApps = it; showApps() })
      appBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
      addView(appBox)
      showApps()
      addView(toggle(
        "Appels",
        "Appel entrant : Répondre ou Refuser sans quitter Still, puis la durée de l'appel. " +
          "L'appli Téléphone peut aussi afficher son propre écran par-dessus",
        prefs.showCalls,
      ) { prefs.showCalls = it })
      addView(toggle(
        "Masquer les bandeaux",
        "Les autres applis ne passent plus par-dessus Still : Still met le mode Ne pas déranger « Still » le temps de l'affichage, " +
          "aussi avec Activer (son icône apparaît dans la barre d'état), et le retire en sortant. " +
          "Appels et réveils sonnent toujours ; les autres notifications arrivent sans son ni vibration, dans Still. " +
          "Décochez pour garder les sons et les bandeaux.",
        prefs.hideBanners,
      ) { prefs.hideBanners = it; if (!it) Quiet.remove(this@SettingsActivity) })
      addView(toggle("Lecteur", "Musique ou vidéo en cours. Un toucher sur le lecteur le masque, un toucher à droite de l'écran le ramène", prefs.showMedia) { prefs.showMedia = it })
      addView(sub("Style du lecteur"))
      addView(choices(listOf("Still", "Android", "One UI"), prefs.mediaStyle) { prefs.mediaStyle = it })
      addView(note("Android : comme le lecteur des Réglages rapides, pochette en fond, bouton lecture coloré et barre ondulée. " +
        "One UI : comme celui du volet des Galaxy, pochette assombrie en fond, titre et artiste sur une ligne, curseur rond à la couleur de la pochette et boutons ronds. " +
        "Vaut aussi pour la page Lecteur."))
      addView(toggle("Photos", "Diaporama des albums choisis", prefs.showPhotos) { prefs.showPhotos = it })
      addView(toggle("Photo en plein écran", "L'heure par-dessus la photo, au lieu de côte à côte", prefs.fullBleed) { prefs.fullBleed = it })
      val you = Build.VERSION.SDK_INT >= 31
      addView(toggle(
        "Material You",
        if (you) "Couleurs tirées de votre fond d'écran" else "Nécessite Android 12 ou plus récent",
        prefs.materialYou && you,
      ) { prefs.materialYou = it }.apply { if (!you) { isEnabled = false; alpha = 0.5f; getChildAt(1).isEnabled = false } })
    }

    // La nuit.
    section("La nuit (22 h – 7 h)").apply {
      addView(choices(listOf("Normal", "Rouge", "Éteint"), prefs.nightMode.coerceIn(0, 2)) { prefs.nightMode = it })
      addView(label(
        "Rouge : écran rouge sombre, photos masquées. Éteint : écran noir ; touchez-le pour voir l'heure quelques secondes.",
        13f, textSecondary, Fonts.regular,
      ).apply { setPadding(dpi(16), 0, dpi(16), dpi(12)) })
    }

    // Photos.
    section("Photos").apply {
      addView(label("Chaque photo reste", 15f, textPrimary, Fonts.regular).apply { setPadding(dpi(16), dpi(14), dpi(16), 0) })
      val durations = Prefs.DURATIONS
      val current = durations.indexOf(prefs.photoSeconds).let { if (it < 0) durations.indexOf(12) else it }
      addView(choices(durations.map { "$it s" }, current) { prefs.photoSeconds = durations[it] })
      addView(label("Albums", 15f, textPrimary, Fonts.regular).apply { setPadding(dpi(16), dpi(10), dpi(16), 0) })
      addView(label(
        "Aucun album coché : toutes les photos. Pour un album de personnes (ou toute sélection) : " +
          "dans la Galerie, sélectionnez les photos puis Partager › Album Still. Appui long pour supprimer un album Still.",
        13f, textSecondary, Fonts.regular,
      ).apply {
        setPadding(dpi(16), dpi(2), dpi(16), dpi(6))
      })
      albumBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
      addView(albumBox)
    }

    // Écran pliant : tout en bas, et grisé sur un téléphone qui ne se plie pas.
    val foldable = Posture(this).hasHinge
    section("Écran pliant (Flip)").apply {
      addView(choices(listOf("Auto", "Toujours", "Jamais"), prefs.flipMode.coerceIn(0, 2)) { prefs.flipMode = it })
      addView(note(
        if (foldable) "À demi plié et posé comme un petit portable : l'heure et la photo dans la moitié du haut, " +
          "le lecteur dans celle du bas. « Auto » suit la charnière."
        else "Pour les téléphones pliants (Galaxy Z Flip…). Ce téléphone ne se plie pas : réglage sans effet."
      ))
      if (!foldable) {
        alpha = 0.45f
        disableAll(this)
        content.getChildAt(content.indexOfChild(this) - 1)?.alpha = 0.45f // le titre de la section
      }
    }

    val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: ""
    content.addView(label("Still $version · aucune connexion Internet", 12f, textSecondary, Fonts.regular).apply {
      gravity = Gravity.CENTER
      setPadding(0, dpi(28), 0, 0)
    }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
  }

  private fun section(title: String): LinearLayout {
    content.addView(label(title, 14f, accent, Fonts.medium).apply {
      setPadding(dpi(6), dpi(28), 0, dpi(8))
    })
    val box = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      background = pill(context, surface, dp(24f))
      setPadding(0, dpi(4), 0, dpi(4))
    }
    content.addView(box, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    return box
  }

  private fun label(text: String, size: Float, color: Int, face: Typeface) = TextView(this).apply {
    this.text = text
    textSize = size
    setTextColor(color)
    typeface = face
  }

  private fun row(title: String, subtitle: String, action: String, onClick: () -> Unit): Row {
    val sub = label(subtitle, 13f, textSecondary, Fonts.regular)
    val btn = pillButton(action, filled = false, onClick)
    val v = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      setPadding(dpi(16), dpi(10), dpi(8), dpi(10))
      addView(LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(label(title, 16f, textPrimary, Fonts.regular))
        addView(sub)
      }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
      addView(btn, LinearLayout.LayoutParams(WRAP_CONTENT, dpi(40)).apply { marginStart = dpi(12) })
    }
    return Row(v, sub, btn)
  }

  /** Rend une partie des réglages inerte (elle reste visible, grisée par l'appelant). */
  private fun disableAll(v: View) {
    v.isEnabled = false
    if (v is android.view.ViewGroup) for (i in 0 until v.childCount) disableAll(v.getChildAt(i))
  }

  @Suppress("DEPRECATION")
  private fun toggle(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit): View {
    val sw = Switch(this).apply {
      // Couleurs Material You plutôt que le bleu du système.
      val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
      thumbTintList = android.content.res.ColorStateList(states, intArrayOf(onPrimary, textSecondary))
      trackTintList = android.content.res.ColorStateList(states, intArrayOf(primary, (textPrimary and 0x00FFFFFF) or 0x24000000))
      isChecked = checked
      setOnCheckedChangeListener { _, on -> onChange(on) }
    }
    return LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
      setPadding(dpi(16), dpi(12), dpi(16), dpi(12))
      addView(LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(label(title, 16f, textPrimary, Fonts.regular))
        addView(label(subtitle, 13f, textSecondary, Fonts.regular))
      }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dpi(12) })
      addView(sw)
      setOnClickListener { sw.toggle() }
    }
  }

  /**
   * Choix en segments (Material You) : une pilule par option, la choisie remplie.
   * Le texte se réduit au besoin : rien ne se chevauche sur un écran étroit.
   */
  private fun choices(options: List<String>, selected: Int, onPick: (Int) -> Unit): View {
    val bar = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      background = pill(context, (textPrimary and 0x00FFFFFF) or 0x12000000)
      setPadding(dpi(4), dpi(4), dpi(4), dpi(4))
    }
    val items = options.map { text ->
      TextView(this).apply {
        this.text = text
        gravity = Gravity.CENTER
        typeface = Fonts.medium
        maxLines = 1
        setAutoSizeTextTypeUniformWithConfiguration(10, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        setPadding(dpi(6), 0, dpi(6), 0)
      }
    }
    var current = selected
    fun paint(animate: Boolean) {
      items.forEachIndexed { i, v ->
        val on = i == current
        v.setTextColor(if (on) onTonal else textSecondary)
        v.background = if (on) pill(this, tonal).also { d ->
          if (animate) android.animation.ValueAnimator.ofInt(0, 255).apply {
            duration = 240
            interpolator = Motion.standard
            addUpdateListener { d.alpha = it.animatedValue as Int }
            start()
          }
        } else null
      }
    }
    items.forEachIndexed { i, v ->
      v.setOnClickListener {
        if (i == current) return@setOnClickListener
        current = i
        paint(animate = true)
        onPick(i)
      }
      bar.addView(v, LinearLayout.LayoutParams(0, dpi(40), 1f))
    }
    paint(animate = false)
    // Chaque segment ajuste son texte à sa largeur : on les ramène tous au plus petit,
    // sinon « Pilule » et « Horizontale » n'ont pas la même taille et ne s'alignent plus.
    bar.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
      override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
        if (r - l <= 0) return
        v.removeOnLayoutChangeListener(this)
        val size = items.minOf { it.textSize }
        items.forEach {
          it.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE)
          it.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size)
        }
      }
    })
    return FrameLayout(this).apply {
      setPadding(dpi(12), dpi(8), dpi(12), dpi(10))
      addView(bar, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }
  }

  /** Bouton en pilule : plein (action principale) ou tonal. */
  private fun pillButton(text: String, filled: Boolean, onClick: () -> Unit) = Button(this).apply {
    this.text = text
    isAllCaps = false
    typeface = Fonts.medium
    textSize = 15f
    stateListAnimator = null
    minHeight = 0
    minimumHeight = 0
    minWidth = 0
    minimumWidth = 0
    setPadding(dpi(20), 0, dpi(20), 0)
    val bg = if (filled) primary else tonal
    val fg = if (filled) onPrimary else onTonal
    setTextColor(fg)
    background = android.graphics.drawable.RippleDrawable(
      android.content.res.ColorStateList.valueOf((fg and 0x00FFFFFF) or 0x33000000),
      pill(context, bg), null,
    )
    setOnClickListener { onClick() }
  }

  /** Petit intitulé au-dessus d'un choix. */
  private fun sub(text: String) = label(text, 15f, textPrimary, Fonts.regular).apply {
    setPadding(dpi(16), dpi(12), dpi(16), 0)
  }

  /** Explication discrète sous un réglage. */
  private fun note(text: String) = label(text, 13f, textSecondary, Fonts.regular).apply {
    setPadding(dpi(16), dpi(2), dpi(16), dpi(12))
  }

  // --- Autorisations ----------------------------------------------------------------

  private fun refreshStatus() {
    val photos = PhotoSource.hasAccess(this)
    photoStatus.subtitle.text = when {
      PhotoSource.isPartial(this) -> "Accès limité aux photos choisies"
      photos -> "Autorisé"
      else -> "Nécessaire pour le diaporama"
    }
    photoStatus.button?.text = if (photos) "Modifier" else "Autoriser"

    val listener = NotificationHub.isGranted(this)
    listenerStatus.subtitle.text = if (listener) "Autorisé"
    else "Pour voir les notifications et piloter la musique. Si l'option est grisée : " +
      "Infos sur l'appli › ⋮ › Autoriser les paramètres restreints."
    listenerStatus.button?.visibility = if (listener) View.GONE else View.VISIBLE

    val agenda = CalendarPage.hasAccess(this)
    calendarStatus.subtitle.text = if (agenda) "Autorisé" else "Pour la page Agenda (lecture seule)"
    calendarStatus.button?.visibility = if (agenda) View.GONE else View.VISIBLE

    loadAlbums()
  }

  private fun askPhotos() {
    val perms = PhotoSource.permissions()
    val asked = getSharedPreferences("still", MODE_PRIVATE).getBoolean("askedPhotos", false)
    val blocked = asked && perms.none { shouldShowRequestPermissionRationale(it) } && !PhotoSource.isPartial(this)
    if (PhotoSource.hasAccess(this) && !PhotoSource.isPartial(this) || blocked) {
      startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
      return
    }
    getSharedPreferences("still", MODE_PRIVATE).edit().putBoolean("askedPhotos", true).apply()
    requestPermissions(perms, 1)
  }

  private fun askCalendar() {
    val perm = android.Manifest.permission.READ_CALENDAR
    val asked = getSharedPreferences("still", MODE_PRIVATE).getBoolean("askedCalendar", false)
    // Refusée deux fois : Android ne redemande plus, on ouvre la fiche de l'appli.
    if (asked && !shouldShowRequestPermissionRationale(perm)) {
      startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
      return
    }
    getSharedPreferences("still", MODE_PRIVATE).edit().putBoolean("askedCalendar", true).apply()
    requestPermissions(arrayOf(perm), 2)
  }

  override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
    super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    refreshStatus()
  }

  private fun askListener() {
    val detail = if (Build.VERSION.SDK_INT >= 30) Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
      .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, NotificationHub.component(this).flattenToString())
    else null
    openFirst(*listOfNotNull(detail, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)).toTypedArray())
  }

  private fun openFirst(vararg intents: Intent) {
    for (i in intents) {
      if (runCatching { startActivity(i) }.isSuccess) return
    }
  }

  // --- Applis (filtre des notifications) ----------------------------------------------

  private var apps: List<Triple<String, String, android.graphics.drawable.Drawable?>>? = null

  /** Liste des applis à cocher, seulement quand « Toutes les applis » est décoché. */
  private fun showApps() {
    appBox.removeAllViews()
    if (prefs.notifAllApps) return
    val list = apps
    if (list == null) {
      appBox.addView(label("Chargement des applis…", 14f, textSecondary, Fonts.regular).apply {
        setPadding(dpi(16), dpi(4), dpi(16), dpi(12))
      })
      io.execute {
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val found = pm.queryIntentActivities(launcher, 0)
          .map { it.activityInfo.packageName }
          .distinct()
          .filter { it != packageName }
          .map { pkg ->
            val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
            Triple(pkg, info?.let { pm.getApplicationLabel(it).toString() } ?: pkg, info?.let { runCatching { pm.getApplicationIcon(it) }.getOrNull() })
          }
          .sortedBy { it.second.lowercase() }
        main.post { if (!isDestroyed) { apps = found; showApps() } }
      }
      return
    }
    val chosen = prefs.notifApps.toMutableSet()
    fun hint() = if (chosen.isEmpty()) "Aucune appli cochée : aucune notification ne s'affichera."
      else if (chosen.size == 1) "Seule l'appli cochée s'affiche." else "Seules les ${chosen.size} applis cochées s'affichent."
    val note = label(hint(), 13f, textSecondary, Fonts.regular).apply { setPadding(dpi(16), dpi(2), dpi(16), dpi(6)) }
    appBox.addView(note)
    for ((pkg, name, icon) in list) {
      val check = CheckBox(this).apply {
        buttonTintList = android.content.res.ColorStateList(
          arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
          intArrayOf(primary, textSecondary),
        )
        isChecked = pkg in chosen
        setOnCheckedChangeListener { _, on ->
          if (on) chosen += pkg else chosen -= pkg
          prefs.notifApps = chosen
          note.text = hint()
        }
      }
      appBox.addView(LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpi(16), dpi(6), dpi(8), dpi(6))
        addView(ImageView(context).apply { setImageDrawable(icon) }, LinearLayout.LayoutParams(dpi(36), dpi(36)))
        addView(label(name, 16f, textPrimary, Fonts.regular).apply {
          maxLines = 1
          ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dpi(14) })
        addView(check)
        setOnClickListener { check.toggle() }
      })
    }
  }

  // --- Albums ---------------------------------------------------------------------

  private fun loadAlbums() {
    if (!PhotoSource.hasAccess(this)) {
      albumBox.removeAllViews()
      albumBox.addView(label("Autorisez l'accès aux photos pour choisir les albums.", 14f, textSecondary, Fonts.regular).apply {
        setPadding(dpi(16), dpi(8), dpi(16), dpi(14))
      })
      return
    }
    io.execute {
      // Albums Still d'abord (partagés depuis la Galerie), puis les dossiers.
      val custom = prefs.customAlbums().mapNotNull { (name, ids) ->
        val first = ids.firstNotNullOfOrNull { it.toLongOrNull() } ?: return@mapNotNull null
        PhotoSource.Album(Prefs.CUSTOM + name, name, ids.size, PhotoSource.uriOf(first))
      }
      val albums = custom + PhotoSource.albums(this)
      main.post { if (!isDestroyed) showAlbums(albums) }
    }
  }

  private fun showAlbums(albums: List<PhotoSource.Album>) {
    albumBox.removeAllViews()
    if (albums.isEmpty()) {
      val msg = if (PhotoSource.isPartial(this))
        "Accès limité, et aucune photo choisie. Touchez « Modifier » (Photos, en haut) pour en sélectionner ou tout autoriser."
      else "Aucune photo trouvée."
      albumBox.addView(label(msg, 14f, textSecondary, Fonts.regular).apply {
        setPadding(dpi(16), dpi(8), dpi(16), dpi(14))
      })
      return
    }
    val chosen = prefs.albums.toMutableSet()
    val thumbPx = dpi(44)
    for (album in albums) {
      val thumb = ImageView(this).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = pill(context, surface, dp(10f))
        roundCorners(dp(10f))
      }
      val check = CheckBox(this).apply {
        buttonTintList = android.content.res.ColorStateList(
          arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
          intArrayOf(primary, textSecondary),
        )
        isChecked = album.id in chosen
        setOnCheckedChangeListener { _, on ->
          if (on) chosen += album.id else chosen -= album.id
          prefs.albums = chosen
        }
      }
      val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dpi(16), dpi(8), dpi(8), dpi(8))
        addView(thumb, LinearLayout.LayoutParams(thumbPx, thumbPx))
        addView(LinearLayout(context).apply {
          orientation = LinearLayout.VERTICAL
          addView(label(album.name, 16f, textPrimary, Fonts.regular).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
          })
          addView(label((if (album.count == 1) "1 photo" else "${album.count} photos") + (if (album.id.startsWith(Prefs.CUSTOM)) " · album Still" else ""), 13f, textSecondary, Fonts.regular))
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dpi(14) })
        addView(check)
        setOnClickListener { check.toggle() }
        if (album.id.startsWith(Prefs.CUSTOM)) setOnLongClickListener { confirmDelete(album.name); true }
      }
      albumBox.addView(row)
      io.execute {
        val bmp = PhotoSource.thumbnail(this, album.cover, thumbPx)
        main.post { if (!isDestroyed && bmp != null) thumb.setImageBitmap(bmp) }
      }
    }
  }

  private fun confirmDelete(name: String) {
    android.app.AlertDialog.Builder(this)
      .setTitle("Supprimer « $name » ?")
      .setMessage("L'album Still disparaît ; les photos restent dans la Galerie.")
      .setPositiveButton("Supprimer") { _, _ -> prefs.deleteCustom(name); loadAlbums() }
      .setNegativeButton("Annuler", null)
      .show()
  }
}
