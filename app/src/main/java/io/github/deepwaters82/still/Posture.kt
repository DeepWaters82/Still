package io.github.deepwaters82.still

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import kotlin.math.abs

/**
 * Position du téléphone, lue par les capteurs :
 * - [sideways] : posé de côté (paysage physique, comme sur un support), même rotation verrouillée ;
 * - [halfFolded] : écran pliant à demi ouvert (Flip en mode Flex), par le capteur de charnière.
 * L'accéléromètre ne sert qu'au démarrage ([sample]) ; la charnière est suivie tant que l'écran est affiché.
 */
class Posture(context: Context, private val onFold: (Boolean) -> Unit = {}) {
  private val sm = context.getSystemService(SensorManager::class.java)
  private val accel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
  private val hinge = if (Build.VERSION.SDK_INT >= 30) sm?.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE) else null

  val hasHinge get() = hinge != null
  var halfFolded = false
    private set
  /** Gravité lue au démarrage, null si l'accéléromètre n'a rien donné. */
  private var gravity: FloatArray? = null

  /** Posé de côté : la gravité tire le long de la largeur de l'écran, pas à plat. */
  val sideways: Boolean?
    get() = gravity?.let { g -> abs(g[0]) > 5f && abs(g[0]) > abs(g[1]) }

  /** Debout (portrait) et immobile, donc sur un support et pas dans la main ; mesuré par [sampleNow]. */
  var standing = false
    private set

  private fun upright(g: FloatArray) = abs(g[1]) > 5f && abs(g[1]) >= abs(g[0])

  private val hingeListener = object : SensorEventListener {
    override fun onSensorChanged(e: SensorEvent) {
      // 180° : ouvert à plat ; 0° : fermé. Entre les deux, debout comme un petit portable.
      val folded = e.values[0] in 40f..150f
      if (folded != halfFolded) { halfFolded = folded; onFold(folded) }
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
  }

  private var watching = false

  fun watchHinge() {
    if (watching) return
    hinge?.let { watching = sm?.registerListener(hingeListener, it, SensorManager.SENSOR_DELAY_NORMAL) == true }
  }

  fun stopHinge() {
    if (!watching) return
    watching = false
    runCatching { sm?.unregisterListener(hingeListener) }
  }

  // --- Remis debout --------------------------------------------------------------
  private var uprightListener: SensorEventListener? = null

  /**
   * Prévient une fois quand le téléphone est remis debout (gravité le long de la hauteur,
   * environ une demi-seconde), l'écran restant verrouillé en paysage. Cinq mesures par seconde.
   */
  fun watchUpright(onUpright: () -> Unit) {
    val a = accel ?: return
    stopUpright()
    val g = FloatArray(3)
    var seeded = false
    var count = 0
    val listener = object : SensorEventListener {
      override fun onSensorChanged(e: SensorEvent) {
        if (!seeded) { e.values.copyInto(g, 0, 0, 3); seeded = true }
        for (i in 0..2) g[i] = g[i] * 0.5f + e.values[i] * 0.5f
        val up = abs(g[1]) > 6.5f && abs(g[1]) > abs(g[0]) * 1.6f
        count = if (up) count + 1 else 0
        if (count >= 3) { stopUpright(); onUpright() }
      }
      override fun onAccuracyChanged(s: Sensor?, acc: Int) {}
    }
    uprightListener = listener
    // Sans regroupement des mesures (latence 0) : la sortie suit le geste.
    sm?.registerListener(listener, a, 200_000, 0)
  }

  fun stopUpright() {
    val l = uprightListener ?: return
    uprightListener = null
    runCatching { sm?.unregisterListener(l) }
  }

  /**
   * Mesure immédiate, en bloquant l'appelant au plus [timeoutMs] : quatre mesures de
   * l'accéléromètre reçues sur un fil à part. Sert à décider avant qu'Android n'ouvre la
   * fenêtre de l'économiseur. Renvoie [sideways] (null : aucun capteur ou rien reçu à temps).
   */
  fun sampleNow(timeoutMs: Long): Boolean? {
    val a = accel ?: return null
    val end = android.os.SystemClock.uptimeMillis() + timeoutMs
    val thread = android.os.HandlerThread("still-posture").apply { start() }
    val latch = java.util.concurrent.CountDownLatch(4)
    val more = java.util.concurrent.CountDownLatch(12)
    val lo = FloatArray(3) { Float.MAX_VALUE }
    val hi = FloatArray(3) { -Float.MAX_VALUE }
    val g = FloatArray(3)
    var seeded = false
    val listener = object : SensorEventListener {
      override fun onSensorChanged(e: SensorEvent) {
        synchronized(g) {
          if (!seeded) { e.values.copyInto(g, 0, 0, 3); seeded = true }
          for (i in 0..2) {
            g[i] = g[i] * 0.6f + e.values[i] * 0.4f
            lo[i] = minOf(lo[i], e.values[i])
            hi[i] = maxOf(hi[i], e.values[i])
          }
        }
        latch.countDown()
        more.countDown()
      }
      override fun onAccuracyChanged(s: Sensor?, acc: Int) {}
    }
    try {
      sm?.registerListener(listener, a, SensorManager.SENSOR_DELAY_GAME, android.os.Handler(thread.looper))
      latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
      // Redressé en hauteur : quelques mesures de plus pour savoir s'il est immobile.
      if (synchronized(g) { seeded && upright(g) }) {
        val left = end - android.os.SystemClock.uptimeMillis()
        val got = left > 0 && more.await(left, java.util.concurrent.TimeUnit.MILLISECONDS)
        synchronized(g) {
          val shake = (0..2).maxOf { hi[it] - lo[it] }
          standing = got && upright(g) && shake < STILL_RANGE
        }
      }
    } catch (_: Exception) {
    } finally {
      runCatching { sm?.unregisterListener(listener) }
      thread.quitSafely()
    }
    synchronized(g) { if (seeded) gravity = g.copyOf() }
    return sideways
  }

  /** Quelques mesures de l'accéléromètre, puis [done] (au plus tard après [timeoutMs]). */
  fun sample(timeoutMs: Long, done: () -> Unit) {
    val a = accel ?: return done()
    val handler = android.os.Handler(android.os.Looper.getMainLooper())
    var n = 0
    var finished = false
    lateinit var listener: SensorEventListener
    fun finish() {
      if (finished) return
      finished = true
      runCatching { sm?.unregisterListener(listener) }
      done()
    }
    listener = object : SensorEventListener {
      override fun onSensorChanged(e: SensorEvent) {
        val g = gravity ?: e.values.copyOf(3).also { gravity = it }
        for (i in 0..2) g[i] = g[i] * 0.6f + e.values[i] * 0.4f
        if (++n >= 6) handler.post { finish() }
      }
      override fun onAccuracyChanged(s: Sensor?, acc: Int) {}
    }
    sm?.registerListener(listener, a, SensorManager.SENSOR_DELAY_GAME)
    handler.postDelayed({ finish() }, timeoutMs)
  }

  companion object {
    /** Écart maximal (m/s²) entre les mesures d'un téléphone immobile ; une main bouge davantage. */
    private const val STILL_RANGE = 0.2f

    /** La charge en cours convient-elle au réglage [power] ([Prefs.POWER_ANY]…) ? */
    fun powerOk(ctx: Context, power: Int): Boolean {
      val plugged = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
      val wireless = plugged and BatteryManager.BATTERY_PLUGGED_WIRELESS != 0
      val wired = plugged and (BatteryManager.BATTERY_PLUGGED_AC or BatteryManager.BATTERY_PLUGGED_USB or
        BatteryManager.BATTERY_PLUGGED_DOCK) != 0
      return when (power) {
        Prefs.POWER_WIRED -> wired
        Prefs.POWER_WIRELESS -> wireless
        else -> wired || wireless
      }
    }
  }
}
