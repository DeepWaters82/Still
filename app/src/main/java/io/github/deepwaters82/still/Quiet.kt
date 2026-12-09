package io.github.deepwaters82.still

import android.app.AutomaticZenRule
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Build
import android.service.notification.Condition
import android.service.notification.ZenPolicy

/**
 * Mode Ne pas déranger « Still », actif seulement pendant l'affichage : les bandeaux des
 * autres applis ne passent plus par-dessus l'écran (Still montre déjà les notifications).
 * Appels, réveils, médias et sons du système passent toujours ; les autres notifications
 * arrivent en silence, sans bandeau.
 *
 * L'accès à Ne pas déranger est accordé d'office aux écouteurs de notifications activés :
 * rien de plus à autoriser. Sans cet accès, rien ne se passe.
 */
object Quiet {
  private val condition: Uri = Uri.parse("condition://io.github.deepwaters82.still/standby")
  private const val KEY = "quietRuleId"

  fun on(ctx: Context) = set(ctx, true)
  fun off(ctx: Context) = set(ctx, false)

  private fun set(ctx: Context, active: Boolean) {
    runCatching {
      val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
      if (!nm.isNotificationPolicyAccessGranted) return
      val prefs = ctx.getSharedPreferences("still", Context.MODE_PRIVATE)
      var id = prefs.getString(KEY, null)
      if (id != null && nm.getAutomaticZenRule(id) == null) id = null
      if (id == null) {
        if (!active) return
        id = nm.addAutomaticZenRule(rule(ctx)) ?: return
        prefs.edit().putString(KEY, id).apply()
      }
      val state = if (active) Condition.STATE_TRUE else Condition.STATE_FALSE
      val c = if (Build.VERSION.SDK_INT >= 35) Condition(condition, "Still", state, Condition.SOURCE_CONTEXT)
      else Condition(condition, "Still", state)
      nm.setAutomaticZenRuleState(id, c)
    }
  }

  /** Option désactivée : la règle disparaît des modes du système. */
  fun remove(ctx: Context) {
    runCatching {
      val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
      val prefs = ctx.getSharedPreferences("still", Context.MODE_PRIVATE)
      val id = prefs.getString(KEY, null) ?: return
      if (nm.isNotificationPolicyAccessGranted) nm.removeAutomaticZenRule(id)
      prefs.edit().remove(KEY).apply()
    }
  }

  private fun rule(ctx: Context): AutomaticZenRule {
    val policy = ZenPolicy.Builder()
      .allowCalls(ZenPolicy.PEOPLE_TYPE_ANYONE)
      .allowRepeatCallers(true)
      .allowAlarms(true)
      .allowMedia(true)
      .allowSystem(true)
      .allowMessages(ZenPolicy.PEOPLE_TYPE_NONE)
      .allowReminders(false)
      .allowEvents(false)
      .apply { if (Build.VERSION.SDK_INT >= 30) allowConversations(ZenPolicy.CONVERSATION_SENDERS_NONE) }
      // Seuls les bandeaux sont retirés : la liste, les icônes et les pastilles restent.
      .showPeeking(false)
      .showFullScreenIntent(true)
      .showStatusBarIcons(true)
      .showBadges(true)
      .showInNotificationList(true)
      .showLights(true)
      .showInAmbientDisplay(true)
      .build()
    @Suppress("DEPRECATION")
    return AutomaticZenRule(
      "Still",
      null,
      ComponentName(ctx, SettingsActivity::class.java),
      condition,
      policy,
      NotificationManager.INTERRUPTION_FILTER_PRIORITY,
      true,
    )
  }
}
