package io.github.deepwaters82.still

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast

/**
 * « Partager › Still » depuis la Galerie : les photos choisies (par exemple celles d'un album
 * de personnes, que Samsung ne laisse lire à aucune autre appli) forment un album Still.
 */
class ShareActivity : Activity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val uris = shared()
    if (uris.isEmpty()) { finish(); return }
    Thread {
      val ids = uris.mapNotNull { PhotoSource.idOf(this, it) }.distinct()
      runOnUiThread { if (!isFinishing) ask(ids, uris.size) }
    }.start()
  }

  @Suppress("DEPRECATION")
  private fun shared(): List<Uri> {
    val list = ArrayList<Uri>()
    when (intent.action) {
      Intent.ACTION_SEND -> (intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let(list::add)
      Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let(list::addAll)
    }
    if (list.isEmpty()) intent.clipData?.let { c -> for (i in 0 until c.itemCount) c.getItemAt(i).uri?.let(list::add) }
    return list
  }

  private fun ask(ids: List<Long>, total: Int) {
    if (ids.isEmpty()) {
      Toast.makeText(this, "Ces photos ne sont pas dans la galerie du téléphone.", Toast.LENGTH_LONG).show()
      finish()
      return
    }
    val prefs = Prefs(this)
    val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val theme = if (dark) android.R.style.Theme_DeviceDefault_Dialog_Alert else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
    // Le dernier album Still utilisé est proposé : partager à nouveau le complète.
    val last = getSharedPreferences("still", MODE_PRIVATE).getString("lastCustom", null)
      ?.takeIf { it in prefs.customAlbums() }
    // Champ au thème du dialogue (l'activité, transparente, n'a qu'un thème ancien).
    val name = EditText(android.view.ContextThemeWrapper(this, theme)).apply {
      setText(last ?: "Sélection")
      selectAll()
      inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
      setSingleLine()
    }
    val box = FrameLayout(this).apply {
      setPadding(dpi(22), dpi(8), dpi(22), 0)
      addView(name)
    }
    val count = if (ids.size == 1) "1 photo" else "${ids.size} photos"
    val skipped = total - ids.size
    val msg = "$count à montrer pendant la charge." +
      (if (skipped > 0) " ($skipped hors de la galerie, ignorée${if (skipped > 1) "s" else ""}.)" else "") +
      "\nNom de l'album :"
    val dialog = AlertDialog.Builder(this, theme)
      .setTitle("Album Still")
      .setMessage(msg)
      .setView(box)
      .setPositiveButton("Ajouter") { _, _ ->
        val n = name.text.toString().trim().ifEmpty { "Sélection" }
        prefs.addToCustom(n, ids)
        prefs.albums = prefs.albums + (Prefs.CUSTOM + n)
        getSharedPreferences("still", MODE_PRIVATE).edit().putString("lastCustom", n).apply()
        Toast.makeText(this, "$count dans l'album « $n »", Toast.LENGTH_SHORT).show()
      }
      .setNegativeButton("Annuler", null)
      .setOnDismissListener { finish() }
      .create()
    dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    dialog.show()
  }
}
