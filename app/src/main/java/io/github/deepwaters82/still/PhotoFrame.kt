package io.github.deepwaters82.still

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.random.Random

/**
 * Diaporama : deux images superposées qui se relaient en fondu enchaîné,
 * avec un zoom très lent pendant que chaque photo reste affichée.
 */
class PhotoFrame(context: Context) : FrameLayout(context) {
  private val a = image()
  private val b = image()
  private var front = a
  private val main = Handler(Looper.getMainLooper())
  private var io: ExecutorService? = null
  private var photos: List<Uri> = emptyList()
  private var index = 0
  private var generation = 0
  // Zoom lent : 6 % sur toute la durée d'une photo, à 20 images par seconde (largement assez
  // pour un mouvement de moins d'un pixel par image ; 120 images par seconde ne se verraient pas).
  private var driftView: View? = null
  private var driftStart = 0L
  private var driftSpan = 1L
  /**
   * Fondu enchaîné puis zoom lent, sur un seul minuteur à petite cadence : 30 images/s
   * pendant le fondu, 20 ensuite (au lieu des 120 de l'écran). À cette vitesse, rien ne saccade.
   */
  private val drift = SlowTicker(this, 30) {
    val v = driftView ?: return@SlowTicker
    val e = (android.os.SystemClock.uptimeMillis() - driftStart).toFloat()
    if (fading) {
      val f = (e / FADE).coerceIn(0f, 1f)
      v.alpha = Motion.fade.getInterpolation(f)
      if (f >= 1f) fadeDone(v)
    }
    val t = (e / driftSpan).coerceIn(0f, 1f)
    val s = 1f + 0.06f * t
    v.scaleX = s
    v.scaleY = s
    if (t >= 1f) stopDrift()
  }
  private var fading = false
  private var fadeOut: ImageView? = null

  private fun fadeDone(v: View) {
    fading = false
    drift.fps = 20
    if (front === v) fadeOut?.setImageDrawable(null)
    fadeOut = null
  }

  private fun stopDrift() {
    drift.stop()
    driftView = null
  }
  private var failures = 0

  var intervalMs = 8_000L

  /** Appelé quand il n'y a aucune photo à montrer. */
  var onEmpty: (() -> Unit)? = null

  // Rayon relu par le contour à chaque changement : animable image par image.
  var radius = 0f
    set(v) {
      if (v == field) return
      field = v
      clipToOutline = v > 0f
      invalidateOutline()
    }

  init {
    setBackgroundColor(0xFF000000.toInt())
    outlineProvider = object : android.view.ViewOutlineProvider() {
      override fun getOutline(view: View, outline: android.graphics.Outline) {
        outline.setRoundRect(0, 0, view.width, view.height, radius)
      }
    }
    addView(a, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    addView(b, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
  }

  private fun image() = ImageView(context).apply {
    scaleType = ImageView.ScaleType.CENTER_CROP
    alpha = 0f
  }

  override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
    super.onSizeChanged(w, h, oldw, oldh)
    invalidateOutline()
  }

  fun start(uris: List<Uri>) {
    stop()
    photos = uris
    index = 0
    failures = 0
    if (photos.isEmpty()) { onEmpty?.invoke(); return }
    io = Executors.newSingleThreadExecutor()
    val gen = ++generation
    loadNext(gen)
  }

  fun stop() {
    generation++
    main.removeCallbacksAndMessages(null)
    io?.shutdownNow()
    io = null
    stopDrift()
  }

  /** Passe tout de suite à la photo suivante (balayage). */
  fun next() {
    if (photos.isEmpty() || io == null) return
    main.removeCallbacksAndMessages(null)
    loadNext(generation)
  }

  private fun loadNext(gen: Int) {
    val exec = io ?: return
    if (photos.isEmpty()) return
    if (width == 0 || height == 0) {
      main.postDelayed({ if (gen == generation) loadNext(gen) }, 120)
      return
    }
    val uri = photos[index++ % photos.size]
    if (index % photos.size == 0) photos = photos.shuffled()
    // Un peu de marge pour le zoom lent.
    val w = (width * 1.1f).toInt().coerceAtLeast(1)
    val h = (height * 1.1f).toInt().coerceAtLeast(1)
    runCatching {
      exec.execute {
        val bmp = PhotoSource.decode(context, uri, w, h)
        main.post { if (gen == generation) show(bmp, gen) }
      }
    }
  }

  private fun show(bmp: Bitmap?, gen: Int) {
    if (bmp == null) {
      if (++failures >= photos.size.coerceAtMost(20)) { onEmpty?.invoke(); return }
      main.postDelayed({ if (gen == generation) loadNext(gen) }, 200)
      return
    }
    failures = 0
    val incoming = if (front === a) b else a
    val outgoing = front
    front = incoming

    incoming.setImageBitmap(bmp)
    incoming.bringToFront()
    incoming.alpha = 0f
    incoming.scaleX = 1f
    incoming.scaleY = 1f
    incoming.pivotX = width * Random.nextFloat()
    incoming.pivotY = height * Random.nextFloat()

    fading = true
    fadeOut = outgoing
    drift.fps = 30
    driftView = incoming
    driftStart = android.os.SystemClock.uptimeMillis()
    driftSpan = intervalMs + FADE.toLong()
    drift.start()
    main.postDelayed({ if (gen == generation) loadNext(gen) }, intervalMs)
  }

  /** Disparition douce (passage en mode nuit, photos désactivées). */
  fun clear() {
    stop()
    a.animate().alpha(0f).setDuration(800).start()
    b.animate().alpha(0f).setDuration(800).start()
  }
}

/** Durée du fondu enchaîné entre deux photos (ms). */
private const val FADE = 2400f
