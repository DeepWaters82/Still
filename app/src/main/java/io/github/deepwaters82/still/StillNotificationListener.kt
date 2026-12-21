package io.github.deepwaters82.still

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Drawable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.CopyOnWriteArraySet

/** Notification simplifiée, telle qu'affichée par Still. */
class Notif(
  val key: String,
  val pkg: String,
  val app: String,
  val icon: Drawable?,
  val title: String,
  val text: String,
  val time: Long,
  val onlyAlertOnce: Boolean,
  /** Contenu complet (texte long, lignes, conversation), montré quand on déplie la carte. */
  val full: String = text,
  /** Appel manqué (catégorie `missed_call`) : carte à part, mise en avant au retour de Still. */
  val missed: Boolean = false,
  /** Photo de l'appelant (appel manqué). */
  val avatar: Drawable? = null,
  /** Boutons de la notification (appel manqué : Rappeler, Message), au plus deux. */
  val actions: List<Pair<String, android.app.PendingIntent>> = emptyList(),
)

/** Relais entre le service d'écoute (lié par le système) et l'écran de veille. */
object NotificationHub {
  interface Listener {
    fun onPosted(n: Notif)
    fun onRemoved(key: String)
    /** Appel entrant ou en cours (sa notification). */
    fun onCall(c: Call) {}
  }

  @Volatile var service: StillNotificationListener? = null
  val listeners = CopyOnWriteArraySet<Listener>()

  fun component(ctx: Context) = ComponentName(ctx, StillNotificationListener::class.java)

  fun isGranted(ctx: Context): Boolean =
    ctx.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component(ctx))

  fun active(): List<Notif> = service?.snapshot() ?: emptyList()

  /** Supprime la notification sur le téléphone (balayage à droite de la carte). */
  fun cancel(key: String) {
    runCatching { service?.cancelNotification(key) }
  }

  fun calls(): List<Call> = service?.calls() ?: emptyList()
}

/**
 * Accès aux notifications : sert aussi de clé pour lire les sessions média
 * (titre, pochette, commandes du lecteur).
 */
class StillNotificationListener : NotificationListenerService() {
  private val labels = HashMap<String, String>()
  private val prefs by lazy { Prefs(this) }

  override fun onListenerConnected() {
    // Still a pu s'arrêter sans refermer son mode Ne pas déranger (appli tuée) : on le referme.
    if (StillScene.running == 0) Quiet.off(this)
    NotificationHub.service = this
  }

  override fun onListenerDisconnected() {
    if (NotificationHub.service === this) NotificationHub.service = null
  }

  override fun onDestroy() {
    if (NotificationHub.service === this) NotificationHub.service = null
    super.onDestroy()
  }

  override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap?) {
    if (NotificationHub.listeners.isEmpty()) return
    // Les appels ont leur propre carte (Répondre / Refuser), quel que soit le filtre des applis.
    if (sbn.packageName != packageName) Call.of(this, sbn, label(sbn.packageName))?.let { c ->
      NotificationHub.listeners.forEach { it.onCall(c) }
      return
    }
    val n = convert(sbn, rankingMap) ?: return
    NotificationHub.listeners.forEach { it.onPosted(n) }
  }

  override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap?) {
    NotificationHub.listeners.forEach { it.onRemoved(sbn.key) }
  }

  fun calls(): List<Call> = runCatching {
    activeNotifications.orEmpty().filter { it.packageName != packageName }
      .mapNotNull { Call.of(this, it, label(it.packageName)) }
  }.getOrDefault(emptyList())

  fun snapshot(): List<Notif> = runCatching {
    val ranking = currentRanking
    activeNotifications.orEmpty().mapNotNull { convert(it, ranking) }.sortedByDescending { it.time }
  }.getOrDefault(emptyList())

  private fun convert(sbn: StatusBarNotification, rankingMap: RankingMap?): Notif? {
    val n = sbn.notification ?: return null
    if (sbn.packageName == packageName) return null
    val missed = n.category == Notification.CATEGORY_MISSED_CALL
    // Filtre des réglages : seulement les applis choisies (les appels manqués passent toujours,
    // comme les appels).
    if (!missed && !prefs.notifAllowed(sbn.packageName)) return null
    if (!sbn.isClearable || sbn.isOngoing) return null
    if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
    if (n.category == Notification.CATEGORY_TRANSPORT || n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return null
    var visibility = n.visibility
    if (rankingMap != null) {
      val r = Ranking()
      if (rankingMap.getRanking(sbn.key, r)) {
        if (r.importance < NotificationManager.IMPORTANCE_DEFAULT || r.isSuspended) return null
        // Réglage par catégorie de notification (« Afficher sur l'écran de verrouillage »).
        if (r.lockscreenVisibilityOverride != NotificationListenerService.Ranking.VISIBILITY_NO_OVERRIDE) {
          visibility = r.lockscreenVisibilityOverride
        }
      }
    }

    // Écran verrouillé : on suit les réglages d'Android pour l'écran de verrouillage.
    val locked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
    val secure = contentResolver
    val showAny = android.provider.Settings.Secure.getInt(secure, "lock_screen_show_notifications", 1) != 0
    val showPrivate = android.provider.Settings.Secure.getInt(secure, "lock_screen_allow_private_notifications", 1) != 0
    if (locked && (!showAny || visibility == Notification.VISIBILITY_SECRET)) return null
    val hide = locked && !showPrivate && visibility == Notification.VISIBILITY_PRIVATE
    val shown = if (hide) n.publicVersion else n

    val app = label(sbn.packageName)
    var title = shown?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
    var text = (shown?.extras?.getCharSequence(Notification.EXTRA_TEXT)
      ?: shown?.extras?.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString().orEmpty()
    if (shown == null) { title = app; text = "Contenu masqué" }
    val full = if (shown == null) text else fullText(shown.extras).ifBlank { text }
    if (title.isBlank() && text.isBlank()) title = app

    val icon = runCatching { packageManager.getApplicationIcon(sbn.packageName) }.getOrNull()
      ?: runCatching { n.smallIcon?.loadDrawable(this) }.getOrNull()

    return Notif(
      key = sbn.key,
      pkg = sbn.packageName,
      app = app,
      icon = icon,
      title = title.trim(),
      text = text.trim(),
      time = sbn.postTime,
      onlyAlertOnce = n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0,
      full = full.trim(),
      missed = missed,
      avatar = if (missed && shown === n) runCatching { n.getLargeIcon()?.loadDrawable(this) }.getOrNull() else null,
      // Comme sur l'écran de verrouillage d'Android : boutons visibles si le contenu l'est.
      actions = if (missed && shown === n) n.actions.orEmpty()
        .filter { it.actionIntent != null && it.remoteInputs.isNullOrEmpty() && !it.title.isNullOrBlank() }
        .take(2).map { it.title.toString() to it.actionIntent }
      else emptyList(),
    )
  }

  /** Texte long, ou lignes d'une boîte de réception, ou derniers messages d'une conversation. */
  private fun fullText(x: android.os.Bundle): String {
    x.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.takeIf { it.isNotBlank() }?.let { return it }
    x.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.takeIf { it.isNotEmpty() }
      ?.let { return it.joinToString("\n") }
    @Suppress("DEPRECATION")
    val msgs = x.getParcelableArray(Notification.EXTRA_MESSAGES)
    if (!msgs.isNullOrEmpty()) {
      return msgs.takeLast(8).mapNotNull { p ->
        val b = p as? android.os.Bundle ?: return@mapNotNull null
        val t = b.getCharSequence("text")?.toString() ?: return@mapNotNull null
        @Suppress("DEPRECATION")
        val who = b.getCharSequence("sender")
          ?: (b.getParcelable("sender_person") as? android.app.Person)?.name
        if (who.isNullOrBlank()) t else "$who : $t"
      }.joinToString("\n")
    }
    return ""
  }

  private fun label(pkg: String): String = labels.getOrPut(pkg) {
    runCatching {
      packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)
  }
}
