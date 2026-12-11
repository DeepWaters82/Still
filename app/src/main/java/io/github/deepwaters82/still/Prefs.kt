package io.github.deepwaters82.still

import android.content.Context

/** Réglages de Still, dans un simple fichier de préférences. */
class Prefs(context: Context) {
  private val p = context.getSharedPreferences("still", Context.MODE_PRIVATE)
  private val custom = context.getSharedPreferences("still_albums", Context.MODE_PRIVATE)

  private fun bool(key: String, def: Boolean) = p.getBoolean(key, def)
  private fun put(key: String, v: Boolean) = p.edit().putBoolean(key, v).apply()

  var analogClock: Boolean
    get() = bool("analog", false)
    set(v) = put("analog", v)

  var showBattery: Boolean
    get() = bool("battery", true)
    set(v) = put("battery", v)

  /** Forme de la batterie : [BATTERY_PILL], [BATTERY_HORIZONTAL], [BATTERY_VERTICAL] ou [BATTERY_NOTHING]. */
  var batteryStyle: Int
    get() = p.getInt("batteryStyle", BATTERY_PILL)
    set(v) = p.edit().putInt("batteryStyle", v).apply()

  var showPhotos: Boolean
    get() = bool("photos", true)
    set(v) = put("photos", v)

  var showNotifications: Boolean
    get() = bool("notifications", true)
    set(v) = put("notifications", v)

  /** Double toucher sur une notification : la liste s'ouvre à droite (sinon carte et pile seulement). */
  var notifPanel: Boolean
    get() = bool("notifPanel", true)
    set(v) = put("notifPanel", v)

  /** Liste des notifications affichée (à la place de la carte et de la pile), gardée d'un affichage à l'autre. */
  var notifDocked: Boolean
    get() = bool("notifDocked", false)
    set(v) = put("notifDocked", v)

  /** Dernier arrêt de Still (ms) : les appels manqués arrivés depuis sont montrés en grand au retour. */
  var lastStop: Long
    get() = p.getLong("lastStop", 0L)
    set(v) = p.edit().putLong("lastStop", v).apply()

  /** Notifications de toutes les applis (sinon seulement [notifApps]). */
  var notifAllApps: Boolean
    get() = bool("notifAllApps", true)
    set(v) = put("notifAllApps", v)

  /** Applis dont les notifications passent quand [notifAllApps] est faux. */
  var notifApps: Set<String>
    get() = p.getStringSet("notifApps", emptySet())!!.toSet()
    // Toujours une copie (voir [albums]).
    set(v) = p.edit().putStringSet("notifApps", HashSet(v)).apply()

  fun notifAllowed(pkg: String) = notifAllApps || pkg in notifApps

  /** Carte d'appel entrant (Répondre / Refuser) et pastille pendant l'appel. */
  var showCalls: Boolean
    get() = bool("calls", true)
    set(v) = put("calls", v)

  var showMedia: Boolean
    get() = bool("media", true)
    set(v) = put("media", v)

  /**
   * Style du lecteur (carte et page) : [MEDIA_STILL], [MEDIA_ANDROID] ou [MEDIA_ONEUI] (0.7.5).
   * Avant la 0.7.5 : le booléen « mediaStock » (style Android ou non), repris s'il est seul.
   */
  var mediaStyle: Int
    get() = if (p.contains("mediaStyle")) p.getInt("mediaStyle", MEDIA_STILL)
    else if (bool("mediaStock", false)) MEDIA_ANDROID else MEDIA_STILL
    set(v) = p.edit().putInt("mediaStyle", v).apply()

  /** Lecteur dans le style d'Android (Réglages rapides d'Android 13+). */
  val mediaStock: Boolean get() = mediaStyle == MEDIA_ANDROID

  /** Lecteur dans le style de One UI (volet de Samsung). */
  val mediaOneUi: Boolean get() = mediaStyle == MEDIA_ONEUI

  /** Couleurs tirées du thème du système (Android 12+). */
  var materialYou: Boolean
    get() = bool("materialYou", false)
    set(v) = put("materialYou", v)

  /** Photo en plein écran, l'horloge par-dessus (sinon côte à côte). */
  var fullBleed: Boolean
    get() = bool("fullBleed", false)
    set(v) = put("fullBleed", v)

  /** De 22 h à 7 h : [NIGHT_NONE], [NIGHT_RED] ou [NIGHT_OFF]. */
  var nightMode: Int
    get() = if (p.contains("nightMode")) p.getInt("nightMode", NIGHT_RED)
    else if (bool("night", true)) NIGHT_RED else NIGHT_NONE
    set(v) = p.edit().putInt("nightMode", v).apply()

  /** Position pour démarrer : [LAUNCH_LANDSCAPE] (posé de côté, comme StandBy) ou [LAUNCH_ANY]. */
  var launchPosition: Int
    get() = p.getInt("launchPosition", LAUNCH_LANDSCAPE)
    set(v) = p.edit().putInt("launchPosition", v).apply()

  /** Charge pour démarrer : [POWER_ANY], [POWER_WIRED] ou [POWER_WIRELESS]. */
  var launchPower: Int
    get() = p.getInt("launchPower", POWER_ANY)
    set(v) = p.edit().putInt("launchPower", v).apply()

  /** Écran intérieur d'un Flip à demi plié : [FLIP_AUTO], [FLIP_ALWAYS] ou [FLIP_NEVER]. */
  var flipMode: Int
    get() = p.getInt("flipMode", FLIP_AUTO)
    set(v) = p.edit().putInt("flipMode", v).apply()

  /** Masque les bandeaux des autres applis pendant Still (mode Ne pas déranger « Still »). */
  var hideBanners: Boolean
    // Décoché par défaut depuis la 0.7.7 (demandé) : Ne pas déranger seulement si on le choisit.
    get() = bool("hideBanners", false)
    set(v) = put("hideBanners", v)

  /** Pages (glisser de côté : photo, horloge et widgets, grande horloge, agenda) ou écran unique. */
  var pages: Boolean
    get() = bool("pages", true)
    set(v) = put("pages", v)

  /** Rouvre Still sur la dernière page vue (sinon la première). */
  var resumePage: Boolean
    get() = bool("resumePage", true)
    set(v) = put("resumePage", v)

  /** Dernière page choisie : [PAGE_PHOTO], [PAGE_WIDGETS], [PAGE_BIG], [PAGE_CALENDAR] ou [PAGE_MEDIA]. */
  var lastPage: Int
    get() = p.getInt("lastPage", PAGE_PHOTO)
    set(v) = p.edit().putInt("lastPage", v).apply()

  /** La nuit, la grande horloge d'office. */
  var nightBigClock: Boolean
    get() = bool("nightBigClock", false)
    set(v) = put("nightBigClock", v)

  /** Grande horloge analogique (sinon numérique). */
  var bigAnalog: Boolean
    get() = bool("bigAnalog", false)
    set(v) = put("bigAnalog", v)

  /** Grande horloge épaisse, deux tons (sinon fine). */
  var bigBold: Boolean
    get() = bool("bigBold", false)
    set(v) = put("bigBold", v)

  /** Pages gardées (balayage de côté). Au moins une reste cochée (réglages). */
  var pagePhoto: Boolean
    get() = bool("pagePhoto", true)
    set(v) = put("pagePhoto", v)

  var pageWidgets: Boolean
    get() = bool("pageWidgets", true)
    set(v) = put("pageWidgets", v)

  var pageBig: Boolean
    get() = bool("pageBig", true)
    set(v) = put("pageBig", v)

  /** Page Lecteur plein écran, seulement pendant une lecture (ne compte pas parmi les pages gardées). */
  var pageMedia: Boolean
    get() = bool("pageMedia", true)
    set(v) = put("pageMedia", v)

  /** Page Agenda (avec l'autorisation Agenda). */
  var showCalendar: Boolean
    get() = bool("calendar", true)
    set(v) = put("calendar", v)

  var photoSeconds: Int
    get() = p.getInt("seconds", 12)
    set(v) = p.edit().putInt("seconds", v).apply()

  /** Albums choisis : BUCKET_ID, ou « custom:Nom » pour un album Still. Vide : toutes les photos. */
  var albums: Set<String>
    get() = p.getStringSet("albums", emptySet())!!.toSet()
    // Toujours une copie : si l'ensemble enregistré est modifié ensuite, Android le croit
    // inchangé et n'écrit plus rien sur le disque (le choix d'albums se perdait).
    set(v) = p.edit().putStringSet("albums", HashSet(v)).apply()

  // --- Albums Still (photos partagées depuis la Galerie) -------------------------

  /** Nom → identifiants MediaStore. */
  fun customAlbums(): Map<String, Set<String>> =
    custom.all.mapNotNull { (k, v) -> (v as? Set<*>)?.let { k to it.filterIsInstance<String>().toSet() } }
      .sortedBy { it.first.lowercase() }.toMap()

  fun addToCustom(name: String, ids: Collection<Long>) {
    val merged = (custom.getStringSet(name, emptySet())!! + ids.map { it.toString() }).toSet()
    custom.edit().putStringSet(name, merged).apply()
  }

  fun deleteCustom(name: String) {
    custom.edit().remove(name).apply()
    albums = albums - (CUSTOM + name)
    // Le nom n'est plus proposé au prochain partage.
    if (p.getString("lastCustom", null) == name) p.edit().remove("lastCustom").apply()
  }

  companion object {
    val DURATIONS = intArrayOf(5, 8, 12, 16, 20)
    const val CUSTOM = "custom:"
    const val BATTERY_PILL = 0
    const val BATTERY_HORIZONTAL = 1
    const val BATTERY_VERTICAL = 2
    const val BATTERY_NOTHING = 3
    const val NIGHT_NONE = 0
    const val NIGHT_RED = 1
    const val NIGHT_OFF = 2
    const val MEDIA_STILL = 0
    const val MEDIA_ANDROID = 1
    const val MEDIA_ONEUI = 2
    const val LAUNCH_LANDSCAPE = 0
    const val LAUNCH_ANY = 1
    const val POWER_ANY = 0
    const val POWER_WIRED = 1
    const val POWER_WIRELESS = 2
    const val FLIP_AUTO = 0
    const val FLIP_ALWAYS = 1
    const val FLIP_NEVER = 2
    const val PAGE_PHOTO = 0
    const val PAGE_WIDGETS = 1
    const val PAGE_BIG = 2
    const val PAGE_CALENDAR = 3
    const val PAGE_MEDIA = 4
  }
}
