package io.github.deepwaters82.still

import android.Manifest
import android.app.KeyguardManager
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.CalendarContract.Instances
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import java.text.DateFormatSymbols
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Page « Agenda » : les semaines du mois (un point sous les jours qui ont des rendez-vous)
 * et les rendez-vous du jour. Lecture seule de l'agenda du téléphone (Samsung Agenda,
 * Google Agenda, Exchange… synchronisés par Android) : aucune connexion Internet.
 * Mise à jour quand l'agenda change, et au changement de jour.
 */
class CalendarPage(context: Context) : ViewGroup(context) {
  private val month = MonthView(context)
  private val header = label(15f, Palette.TEXT_2, Fonts.medium)
  private val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
  private val list = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    addView(header)
    addView(rows, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dpi(6) })
  }
  /** Le contenu (déplacé de quelques pixels chaque minute contre le marquage). */
  val content = LinearLayout(context).apply {
    addView(month)
    addView(list)
  }
  private val main = Handler(Looper.getMainLooper())
  private var events: List<Ev> = emptyList()
  private var loadedDay = -1L
  private var hideTitles = false
  private var generation = 0
  private var started = false
  private var pad = 0
  private var land: Boolean? = null

  private val observer = object : ContentObserver(main) {
    override fun onChange(selfChange: Boolean) {
      // Plusieurs changements arrivent souvent d'un coup (synchronisation) : on attend un peu.
      main.removeCallbacks(reload)
      main.postDelayed(reload, 800)
    }
  }
  private val reload = Runnable { load() }

  private class Ev(
    val begin: Long, val end: Long, val allDay: Boolean, val title: String, val location: String,
    val color: Int, val startDay: Long, val endDay: Long,
  )

  init {
    addView(content)
  }

  fun start() {
    if (started) return
    started = true
    if (hasAccess(context)) runCatching {
      context.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer)
    }
    load()
  }

  fun stop() {
    if (!started) return
    started = false
    generation++
    main.removeCallbacks(reload)
    runCatching { context.contentResolver.unregisterContentObserver(observer) }
  }

  /** Chaque minute : nouveau jour → relecture ; sinon, les rendez-vous passés s'estompent. */
  fun tick() {
    if (!started) return
    if (LocalDate.now().toEpochDay() != loadedDay) load() else render()
  }

  fun dim(on: Boolean) {
    content.animate().alpha(if (on) 0.18f else 1f).setDuration(if (on) 700L else 1300L).setInterpolator(Motion.fade).start()
  }

  private fun load() {
    if (!hasAccess(context)) { events = emptyList(); render(); return }
    val gen = ++generation
    val today = LocalDate.now()
    val zone = ZoneId.systemDefault()
    val first = today.withDayOfMonth(1)
    val begin = first.atStartOfDay(zone).toInstant().toEpochMilli()
    val endDate = maxOf(first.plusMonths(1), today.plusDays(8))
    val end = endDate.atStartOfDay(zone).toInstant().toEpochMilli()
    val app = context.applicationContext
    Thread {
      val found = query(app, begin, end)
      val hide = privateNow(app)
      main.post {
        if (gen != generation) return@post
        events = found
        hideTitles = hide
        loadedDay = today.toEpochDay()
        render()
      }
    }.start()
  }

  private fun query(ctx: Context, begin: Long, end: Long): List<Ev> = runCatching {
    val uri = Instances.CONTENT_URI.buildUpon().also {
      ContentUris.appendId(it, begin)
      ContentUris.appendId(it, end)
    }.build()
    val proj = arrayOf(
      Instances.BEGIN, Instances.END, Instances.TITLE, Instances.ALL_DAY, Instances.DISPLAY_COLOR,
      Instances.EVENT_LOCATION, Instances.START_DAY, Instances.END_DAY, Instances.SELF_ATTENDEE_STATUS,
    )
    val out = ArrayList<Ev>()
    ctx.contentResolver.query(uri, proj, "${Instances.VISIBLE}=1", null, "${Instances.BEGIN} ASC")?.use { c ->
      while (c.moveToNext()) {
        if (!c.isNull(8) && c.getInt(8) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
        out += Ev(
          begin = c.getLong(0),
          end = c.getLong(1),
          allDay = c.getInt(3) != 0,
          title = c.getString(2).orEmpty().trim(),
          location = c.getString(5).orEmpty().trim(),
          color = if (c.isNull(4)) Palette.CLOCK else c.getInt(4) or 0xFF000000.toInt(),
          // Jours juliens (heure locale) → jours depuis 1970.
          startDay = c.getLong(6) - JULIAN_EPOCH,
          endDay = c.getLong(7) - JULIAN_EPOCH,
        )
      }
    }
    out
  }.getOrDefault(emptyList())

  /** Écran verrouillé et contenu privé masqué dans les réglages : pas de titres. */
  private fun privateNow(ctx: Context): Boolean {
    val locked = ctx.getSystemService(KeyguardManager::class.java)?.let { it.isKeyguardLocked && it.isDeviceSecure } == true
    if (!locked) return false
    val r = ctx.contentResolver
    val showAny = android.provider.Settings.Secure.getInt(r, "lock_screen_show_notifications", 1) != 0
    val showPrivate = android.provider.Settings.Secure.getInt(r, "lock_screen_allow_private_notifications", 1) != 0
    return !showAny || !showPrivate
  }

  // --- Affichage ---------------------------------------------------------------------

  private fun render() {
    val today = LocalDate.now()
    val day = today.toEpochDay()
    val marks = HashMap<Long, Int>()
    for (e in events) {
      var d = max(e.startDay, today.withDayOfMonth(1).toEpochDay())
      val last = min(e.endDay, d + 62)
      while (d <= last) { marks.putIfAbsent(d, e.color); d++ }
    }
    month.set(today, marks)

    rows.removeAllViews()
    val now = System.currentTimeMillis()
    val todays = events.filter { it.startDay <= day && it.endDay >= day }
      .sortedWith(compareBy<Ev>({ !it.allDay }, { it.begin }))
    val max = if (width > height) 4 else 6
    if (todays.isNotEmpty()) {
      header.text = "Aujourd'hui"
      todays.take(max).forEach { e -> rows.addView(row(e, timeOf(e, today), past = !e.allDay && e.end <= now)) }
      if (todays.size > max) rows.addView(more(todays.size - max))
    } else {
      header.text = "Aucun rendez-vous aujourd'hui"
      val next = events.filter { it.startDay > day && it.startDay <= day + 7 }.sortedBy { it.begin }
      if (next.isNotEmpty()) {
        rows.addView(label(15f, Palette.TEXT_3, Fonts.medium).apply {
          text = "À venir"
          setPadding(0, dpi(14), 0, 0)
        })
        next.take(max - 1).forEach { e -> rows.addView(row(e, upcomingTime(e, today), past = false)) }
      }
    }
  }

  private fun startOf(d: LocalDate) = d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

  private fun hm(ms: Long): String =
    SimpleDateFormat(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a", Locale.getDefault()).format(Date(ms))

  private fun timeOf(e: Ev, today: LocalDate): String {
    if (e.allDay) return "Toute la journée"
    val start = startOf(today)
    val next = startOf(today.plusDays(1))
    return when {
      e.begin < start && e.end >= next -> "Toute la journée"
      e.begin < start -> "Jusqu'à ${hm(e.end)}"
      e.end > next -> "${hm(e.begin)} →"
      else -> "${hm(e.begin)} – ${hm(e.end)}"
    }
  }

  private fun upcomingTime(e: Ev, today: LocalDate): String {
    val d = LocalDate.ofEpochDay(e.startDay)
    val dayName = if (d == today.plusDays(1)) "Demain" else {
      val name = d.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.getDefault())
      "${name.replaceFirstChar { it.titlecase(Locale.getDefault()) }} ${d.dayOfMonth}"
    }
    return if (e.allDay) dayName else "$dayName, ${hm(e.begin)}"
  }

  private fun row(e: Ev, time: String, past: Boolean): View {
    val texts = LinearLayout(context).apply {
      orientation = LinearLayout.VERTICAL
      addView(label(14f, Palette.TEXT_2, Fonts.regular).apply { text = time })
      addView(label(19f, Palette.TEXT, Fonts.regular).apply {
        text = if (hideTitles) "Rendez-vous" else e.title.ifEmpty { "Sans titre" }
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
      })
      if (!hideTitles && e.location.isNotEmpty()) addView(label(14f, Palette.TEXT_3, Fonts.regular).apply {
        text = e.location
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
      })
    }
    return LinearLayout(context).apply {
      orientation = LinearLayout.HORIZONTAL
      setPadding(0, dpi(9), 0, dpi(9))
      addView(View(context).apply { background = pill(context, e.color) },
        LinearLayout.LayoutParams(dpi(4), MATCH_PARENT).apply { marginEnd = dpi(14) })
      addView(texts, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
      alpha = if (past) 0.42f else 1f
    }
  }

  private fun more(n: Int) = label(14f, Palette.TEXT_3, Fonts.regular).apply {
    text = if (n == 1) "+ 1 autre" else "+ $n autres"
    setPadding(dpi(18), dpi(6), 0, 0)
  }

  private fun label(size: Float, color: Int, face: android.graphics.Typeface) = TextView(context).apply {
    textSize = size
    setTextColor(color)
    typeface = face
  }

  // --- Disposition -------------------------------------------------------------------

  override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
    val w = MeasureSpec.getSize(widthMeasureSpec)
    val h = MeasureSpec.getSize(heightMeasureSpec)
    setMeasuredDimension(w, h)
    pad = max(dpi(24), (min(w, h) * 0.06f).toInt())
    val l = w >= h
    if (l != land) {
      land = l
      // Paysage : le mois à gauche, la journée à droite. Portrait : l'un sous l'autre.
      content.orientation = if (l) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
      month.layoutParams = if (l) LinearLayout.LayoutParams(0, MATCH_PARENT, 0.47f)
      else LinearLayout.LayoutParams(MATCH_PARENT, 0)
      list.layoutParams = if (l) LinearLayout.LayoutParams(0, MATCH_PARENT, 0.53f).apply { marginStart = pad }
      else LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = pad / 2 }
      list.gravity = if (l) Gravity.CENTER_VERTICAL else Gravity.TOP
      if (started) post { render() }
    }
    val cut = rootWindowInsets?.displayCutout
    val cw = w - 2 * pad - (cut?.safeInsetLeft ?: 0) - (cut?.safeInsetRight ?: 0)
    val ch = h - 2 * pad - (cut?.safeInsetTop ?: 0) - (cut?.safeInsetBottom ?: 0)
    // Portrait : le mois a une hauteur fixe, la liste sa hauteur réelle, et le tout est centré
    // (sinon, un jour calme laissait le bas de l'écran vide).
    if (!l) (month.layoutParams as LinearLayout.LayoutParams).height = (max(ch, 0) * 0.48f).toInt()
    content.measure(
      MeasureSpec.makeMeasureSpec(max(cw, 0), MeasureSpec.EXACTLY),
      MeasureSpec.makeMeasureSpec(max(ch, 0), if (l) MeasureSpec.EXACTLY else MeasureSpec.AT_MOST),
    )
    contentTop = (max(ch, 0) - content.measuredHeight) / 2
  }

  private var contentTop = 0

  override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
    val cut = rootWindowInsets?.displayCutout
    val x = pad + (cut?.safeInsetLeft ?: 0)
    val y = pad + (cut?.safeInsetTop ?: 0) + contentTop
    content.layout(x, y, x + content.measuredWidth, y + content.measuredHeight)
  }

  companion object {
    /** Jour julien du 1er janvier 1970. */
    private const val JULIAN_EPOCH = 2440588L

    fun hasAccess(ctx: Context) =
      ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
  }
}

/** Les semaines du mois : aujourd'hui dans un disque, un point sous les jours occupés. */
private class MonthView(context: Context) : View(context) {
  private var today: LocalDate = LocalDate.now()
  private var marks: Map<Long, Int> = emptyMap()
  private val title = paint(Palette.TEXT, Fonts.medium)
  private val weekday = paint(Palette.TEXT_3, Fonts.medium)
  private val number = paint(Palette.TEXT, Fonts.regular)
  private val past = paint(Palette.TEXT_3, Fonts.regular)
  private val todayFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.CLOCK }
  private val todayText = paint(Palette.BG or 0xFF000000.toInt(), Fonts.medium)
  private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
  private val first: DayOfWeek = Calendar.getInstance().firstDayOfWeek.let { if (it == Calendar.SUNDAY) DayOfWeek.SUNDAY else DayOfWeek.of(it - 1) }
  private val initials: List<String> = DateFormatSymbols.getInstance(Locale.getDefault()).shortWeekdays.let { names ->
    // shortWeekdays : 1 = dimanche … 7 = samedi.
    (0 until 7).map { i ->
      val dow = first.plus(i.toLong())
      val idx = if (dow == DayOfWeek.SUNDAY) 1 else dow.value + 1
      names[idx].trim().take(1).uppercase(Locale.getDefault())
    }
  }

  private fun paint(c: Int, f: android.graphics.Typeface) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = c
    typeface = f
    textAlign = Paint.Align.CENTER
  }

  fun set(day: LocalDate, m: Map<Long, Int>) {
    today = day
    marks = m
    invalidate()
  }

  override fun onDraw(canvas: Canvas) {
    if (width == 0 || height == 0) return
    val firstDay = today.withDayOfMonth(1)
    val offset = (firstDay.dayOfWeek.value - first.value + 7) % 7
    val days = today.lengthOfMonth()
    val weeks = ceil((offset + days) / 7f).toInt()
    val cellW = width / 7f
    val titleSize = min(cellW * 0.55f, height * 0.085f)
    val titleH = titleSize * 1.9f
    val weekH = titleSize * 1.4f
    val cellH = min(cellW * 0.92f, (height - titleH - weekH) / weeks)
    val block = titleH + weekH + weeks * cellH
    var y = (height - block) / 2f

    // Mois et année, alignés sur la première colonne.
    title.textSize = titleSize
    title.textAlign = Paint.Align.LEFT
    val name = SimpleDateFormat("LLLL yyyy", Locale.getDefault()).format(Date.from(firstDay.atStartOfDay(ZoneId.systemDefault()).toInstant()))
      .replaceFirstChar { it.titlecase(Locale.getDefault()) }
    canvas.drawText(name, cellW * 0.5f - titleSize * 0.35f, y + titleSize, title)
    y += titleH

    weekday.textSize = titleSize * 0.62f
    for (i in 0 until 7) canvas.drawText(initials[i], cellW * (i + 0.5f), y + weekday.textSize, weekday)
    y += weekH

    val size = min(cellW, cellH) * 0.38f
    number.textSize = size
    past.textSize = size
    todayText.textSize = size
    val r = min(cellW, cellH) * 0.40f
    for (d in 1..days) {
      val pos = offset + d - 1
      val cx = cellW * (pos % 7 + 0.5f)
      val cy = y + cellH * (pos / 7 + 0.5f)
      val date = firstDay.plusDays((d - 1).toLong())
      val base = cy + size * 0.36f
      val isToday = date == today
      if (isToday) {
        canvas.drawCircle(cx, cy, r, todayFill)
        canvas.drawText(d.toString(), cx, base, todayText)
      } else canvas.drawText(d.toString(), cx, base, if (date.isBefore(today)) past else number)
      marks[date.toEpochDay()]?.let { c ->
        if (isToday) return@let
        dot.color = c
        canvas.drawCircle(cx, cy + r * 0.78f, r * 0.09f, dot)
      }
    }
  }
}

