package io.github.deepwaters82.still

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.window.OnBackInvokedDispatcher

/**
 * Aperçu plein écran de l'économiseur, sans attendre la charge. Avec [EXTRA_LIVE] (bouton
 * « Activer ») : Still comme s'il était lancé par le système, même débranché — par-dessus
 * l'écran de verrouillage, luminosité basse la nuit.
 */
open class PreviewActivity : Activity() {
  private lateinit var scene: StillScene
  private val live by lazy { intent.getBooleanExtra(EXTRA_LIVE, false) || this is LiveActivity }

  companion object {
    const val EXTRA_LIVE = "live"
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    window.attributes = window.attributes.apply {
      layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }
    window.limitRefreshRate()
    // Essais (version de test seulement) : --ez debug_portrait true force le portrait.
    if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0 &&
      intent.getBooleanExtra("debug_portrait", false)
    ) requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    // Écran éteint puis rallumé : Still revient avant l'écran de verrouillage.
    if (live && Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true)
    scene = StillScene(this, onExit = ::leave, onNight = { dim ->
      if (live) window.attributes = window.attributes.apply {
        screenBrightness = if (dim) 0.02f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
      }
    })
    setContentView(scene.root)
    immersive()
    if (Build.VERSION.SDK_INT >= 33) {
      onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { leave() }
    }
  }

  @Suppress("DEPRECATION")
  private fun immersive() {
    if (Build.VERSION.SDK_INT >= 30) {
      window.setDecorFitsSystemWindows(false)
      window.insetsController?.let {
        it.hide(WindowInsets.Type.systemBars())
        it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      }
    } else {
      window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
        View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
        View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }
  }

  override fun onStart() {
    super.onStart()
    scene.start()
  }

  override fun onStop() {
    scene.stop()
    super.onStop()
  }

  override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
    if (keyCode == KeyEvent.KEYCODE_BACK) { leave(); return true }
    return super.onKeyDown(keyCode, event)
  }

  private fun leave() = scene.exit { finish() }
}

/**
 * Seconde entrée du lanceur, « Activer Still » (0.7.5) : ouvre directement Still comme le bouton
 * Activer. Choisissable en raccourci de l'écran de verrouillage chez Samsung ; s'affiche par-dessus
 * l'écran de verrouillage (`showWhenLocked`). Tâche à part, hors des applis récentes.
 */
class LiveActivity : PreviewActivity()
