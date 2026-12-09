package io.github.deepwaters82.still

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.util.Log

/**
 * Version de débogage seulement : faux opérateur d'appels. Un appel entrant passe par Telecom
 * comme un vrai : l'appli Téléphone du système sonne et affiche son écran ou son bandeau, et pose
 * sa notification d'appel — ce que Still lit. Sert à tester les appels sur un téléphone sans SIM.
 */
class TestCallService : ConnectionService() {
  override fun onCreateIncomingConnection(manager: PhoneAccountHandle?, request: ConnectionRequest?): Connection {
    val extras = request?.extras
    val name = extras?.getString(EXTRA_NAME) ?: "Camille Martin"
    val c = TestConnection().apply {
      setAddress(ADDRESS, TelecomManager.PRESENTATION_ALLOWED)
      setCallerDisplayName(name, TelecomManager.PRESENTATION_ALLOWED)
      connectionCapabilities = Connection.CAPABILITY_HOLD or Connection.CAPABILITY_SUPPORT_HOLD
      audioModeIsVoip = true
      setRinging()
    }
    current = c
    Log.i(TAG, "appel entrant : $name")
    return c
  }

  override fun onCreateIncomingConnectionFailed(manager: PhoneAccountHandle?, request: ConnectionRequest?) {
    Log.w(TAG, "appel entrant refusé par Telecom")
  }

  class TestConnection : Connection() {
    override fun onAnswer() { setActive(); Log.i(TAG, "décroché") }
    override fun onAnswer(videoState: Int) = onAnswer()
    override fun onReject() = end(DisconnectCause.REJECTED)
    override fun onDisconnect() = end(DisconnectCause.LOCAL)
    override fun onAbort() = end(DisconnectCause.CANCELED)
    fun end(cause: Int) {
      setDisconnected(DisconnectCause(cause))
      destroy()
      if (current === this) current = null
      Log.i(TAG, "fin ($cause)")
    }
  }

  companion object {
    const val TAG = "StillTestCall"
    const val EXTRA_NAME = "still_name"
    var current: TestConnection? = null

    /**
     * Adresse SIP inventée : avec un numéro (06 12 34 56 78, puis 01 00 00 00 00), le Téléphone
     * de Google a trouvé de vrais contacts de l'utilisateur et affiché leur nom.
     */
    val ADDRESS: Uri = Uri.fromParts(PhoneAccount.SCHEME_SIP, "essai@still.invalid", null)

    fun handle(ctx: Context) = PhoneAccountHandle(ComponentName(ctx, TestCallService::class.java), "still-test")
  }
}

/** `am broadcast -a io.github.deepwaters82.still.TEST_TELECOM --es state setup|ring|answer|end|miss`. */
class TestCallReceiver : BroadcastReceiver() {
  override fun onReceive(ctx: Context, i: Intent) {
    val tm = ctx.getSystemService(TelecomManager::class.java)
    val handle = TestCallService.handle(ctx)
    when (i.getStringExtra("state") ?: "ring") {
      // Une fois : enregistrer le compte (le réenregistrer le désactive), puis l'activer par adb.
      "setup" -> tm.registerPhoneAccount(
        PhoneAccount.builder(handle, "Still (essais)")
          .setCapabilities(PhoneAccount.CAPABILITY_CALL_PROVIDER)
          .addSupportedUriScheme(PhoneAccount.SCHEME_TEL)
          .addSupportedUriScheme(PhoneAccount.SCHEME_SIP)
          .build(),
      )
      "ring" -> {
        val extras = Bundle().apply {
          putParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS, TestCallService.ADDRESS)
          putBundle(TelecomManager.EXTRA_INCOMING_CALL_EXTRAS, Bundle().apply {
            putString(TestCallService.EXTRA_NAME, i.getStringExtra("name") ?: "Camille Martin")
          })
        }
        runCatching { tm.addNewIncomingCall(handle, extras) }
          .onFailure { Log.w(TestCallService.TAG, "addNewIncomingCall", it) }
      }
      "answer" -> TestCallService.current?.onAnswer()
      // Sans décrocher : l'appli Téléphone compte un appel manqué (et pose sa notification).
      "miss" -> TestCallService.current?.let { it.setDisconnected(DisconnectCause(DisconnectCause.MISSED)); it.destroy(); TestCallService.current = null }
      "end" -> TestCallService.current?.let { it.setDisconnected(DisconnectCause(DisconnectCause.REMOTE)); it.destroy(); TestCallService.current = null }
    }
  }
}
