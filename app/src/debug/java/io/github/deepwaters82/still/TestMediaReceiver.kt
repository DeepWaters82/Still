package io.github.deepwaters82.still

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState

/**
 * Version de débogage seulement : une fausse session média (aucun son, aucune autre appli) pour
 * voir le lecteur de Still sans lancer de lecture sur le téléphone.
 * adb shell am broadcast -a io.github.deepwaters82.still.TEST_MEDIA -p io.github.deepwaters82.still --es state play|pause|stop
 */
class TestMediaReceiver : BroadcastReceiver() {
  override fun onReceive(ctx: Context, i: Intent) {
    // Position de départ pour l'essai : --es launch any|landscape (réglage de Still, à remettre après).
    i.getStringExtra("launch")?.let {
      Prefs(ctx).launchPosition = if (it == "any") Prefs.LAUNCH_ANY else Prefs.LAUNCH_LANDSCAPE
      return
    }
    // Style du lecteur pour l'essai : --es style still|android|oneui (réglage de Still, à remettre après).
    i.getStringExtra("style")?.let {
      Prefs(ctx).mediaStyle = when (it) { "android" -> Prefs.MEDIA_ANDROID; "oneui" -> Prefs.MEDIA_ONEUI; else -> Prefs.MEDIA_STILL }
      return
    }
    when (i.getStringExtra("state") ?: "play") {
      "stop" -> { session?.release(); session = null }
      else -> {
        val s = session ?: MediaSession(ctx.applicationContext, "still-test").also { session = it }
        s.setMetadata(
          MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, i.getStringExtra("title") ?: "Morceau d'essai")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "Still")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, 214_000L)
            .apply { if (i.getBooleanExtra("art", false)) putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, fakeArt()) }
            .build(),
        )
        val playing = i.getStringExtra("state") != "pause"
        fun state(pos: Long) = s.setPlaybackState(
          PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
              PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO)
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, pos, if (playing) 1f else 0f)
            .build(),
        )
        state(47_000L)
        // Se déplacer dans le morceau (barre de progression touchable) ; noté dans logcat.
        s.setCallback(object : MediaSession.Callback() {
          override fun onSeekTo(pos: Long) {
            android.util.Log.i("StillTest", "seekTo " + pos)
            state(pos)
          }
        })
        s.isActive = true
      }
    }
  }

  /** Pochette inventée : dégradé orangé et un disque. */
  private fun fakeArt(): android.graphics.Bitmap {
    val b = android.graphics.Bitmap.createBitmap(300, 300, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(b)
    val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    p.shader = android.graphics.LinearGradient(0f, 0f, 300f, 300f, 0xFFE8633A.toInt(), 0xFF7A1E5C.toInt(), android.graphics.Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, 300f, 300f, p)
    p.shader = null
    p.color = 0xFFFFD27A.toInt()
    c.drawCircle(190f, 120f, 60f, p)
    return b
  }

  companion object {
    private var session: MediaSession? = null
  }
}
