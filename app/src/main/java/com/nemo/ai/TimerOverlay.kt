package com.nemo.ai

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min

/** Understands typed/spoken commands like "set a timer for 1 hour 30 minutes" or "stop timer". */
object TimerParse {
    private val UNIT = Regex(
        "(\\d+(?:\\.\\d+)?)\\s*(hours?|hrs?|h|manineram|mani|minutes?|mins?|m|nimid\\w*|nimish\\w*|seconds?|secs?|s|vinadi\\w*)(?![a-z])",
        RegexOption.IGNORE_CASE)
    private val WORD = Regex("\\b(timer|countdown)\\b|டைமர்|टाइमर")
    private val STOP = Regex("\\b(stop|cancel|clear|dismiss|remove|end|close)\\b.*\\btimer\\b|\\btimer\\b.*\\b(off|stop|cancel)\\b")

    // Questions such as "explain the 555 timer circuit" must not start a timer.
    private val QUESTION = Regex("^(what|how|why|explain|define|describe|tell|who|when|which)\\b")
    private val BARE = Regex("\\s*(set|start|put)?\\s*(a\\s*)?(timer|countdown)\\s*(for|of)?\\s*\\d+\\s*")

    fun isStop(text: String) = STOP.containsMatchIn(text.lowercase())

    /** Returns the length in milliseconds, or null if this is not a timer command. */
    fun parse(text: String): Long? {
        var t = text.lowercase()
        if (!WORD.containsMatchIn(t) || isStop(t)) return null
        if (QUESTION.containsMatchIn(t.trim())) return null
        t = t.replace("half an hour", "30 min").replace("half hour", "30 min").replace("an hour", "1 hour")
            .replace("one hour", "1 hour").replace("a minute", "1 min").replace("one minute", "1 min")
        var total = 0.0
        UNIT.findAll(t).forEach { m ->
            val n = m.groupValues[1].toDouble()
            val u = m.groupValues[2]
            total += n * when {
                u.startsWith("mani") || u.startsWith("h") -> 3600000.0
                u.startsWith("m") || u.startsWith("nimi") -> 60000.0
                else -> 1000.0
            }
        }
        if (total == 0.0 && BARE.matches(t)) Regex("(\\d+)").find(t)?.let { total = it.groupValues[1].toDouble() * 60000.0 }
        val ms = total.toLong()
        return if (ms in 1000L..86400000L) ms else null
    }

    fun pretty(ms: Long): String {
        val s = ms / 1000
        val hh = s / 3600; val mm = (s % 3600) / 60; val ss = s % 60
        val parts = ArrayList<String>()
        if (hh > 0) parts.add("$hh hour" + (if (hh > 1) "s" else ""))
        if (mm > 0) parts.add("$mm minute" + (if (mm > 1) "s" else ""))
        if (ss > 0) parts.add("$ss second" + (if (ss > 1) "s" else ""))
        return parts.joinToString(" ")
    }
}

/** Big on-screen countdown. Buttons: Pause, +1 min, Small, Stop. Rings when finished. */
class TimerOverlay(
    private val ctx: Context,
    private val wm: WindowManager,
    private val tint: Int,
    private val onDone: () -> Unit
) {
    private val h = Handler(Looper.getMainLooper())
    private val dens = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * dens).toInt()

    private var card: LinearLayout? = null
    private var bg: GradientDrawable? = null
    private lateinit var title: TextView
    private lateinit var digits: TextView
    private lateinit var row: LinearLayout
    private lateinit var leftCol: LinearLayout
    private lateinit var pauseBtn: TextView
    private lateinit var lp: WindowManager.LayoutParams
    private var endAt = 0L
    private var remain = 0L
    private var running = false
    private var mini = false
    private var finished = false
    private var lastLen = -1
    private var lastW = -1
    private var ring: Ringtone? = null
    private var label = "Timer"

    private val tick = object : Runnable {
        override fun run() { update(); if (running) h.postDelayed(this, 200) }
    }

    @Suppress("DEPRECATION")
    private fun screen(): Point { val p = Point(); wm.defaultDisplay.getRealSize(p); return p }

    private fun cm() = LinearLayout.LayoutParams(dp(110), ViewGroup.LayoutParams.WRAP_CONTENT)
        .apply { setMargins(dp(14), dp(6), 0, dp(6)) }

    private fun chip(text: String, onClick: () -> Unit): TextView = TextView(ctx).apply {
        this.text = text; textSize = 16f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        setPadding(dp(16), dp(10), dp(16), dp(10))
        background = GradientDrawable().apply {
            cornerRadius = dp(22).toFloat()
            setColor(Color.argb(170, Color.red(tint), Color.green(tint), Color.blue(tint)))
        }
        setOnClickListener { onClick() }
    }

    fun start(ms: Long, name: String) {
        label = name
        remain = ms; endAt = SystemClock.elapsedRealtime() + ms; running = true
        val g = GradientDrawable().apply { cornerRadius = dp(32).toFloat(); setColor(0xEB0F1322.toInt()); setStroke(dp(3), tint) }
        bg = g
        val c = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = g
        }
        title = TextView(ctx).apply { text = label; textSize = 22f; setTextColor(0xFFB8C0D8.toInt()); gravity = Gravity.CENTER }
        digits = TextView(ctx).apply {
            setTextColor(Color.WHITE); typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            gravity = Gravity.CENTER; includeFontPadding = false; isSingleLine = true
        }
        leftCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        leftCol.addView(title); leftCol.addView(digits)
        row = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        pauseBtn = chip("Pause") { togglePause() }
        row.addView(pauseBtn, cm())
        row.addView(chip("+1 min") { addMinute() }, cm())
        row.addView(chip("Small") { setMini(true) }, cm())
        row.addView(chip("Stop") { stop() }, cm())
        c.addView(leftCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        c.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.CENTER }

        // In small mode: drag to move, tap to enlarge again.
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var drag = false
        c.setOnTouchListener { _, e ->
            if (!mini) return@setOnTouchListener false
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; drag = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - sx; val dy = e.rawY - sy
                    if (!drag && abs(dx) + abs(dy) > dp(8)) drag = true
                    if (drag) { lp.x = ox - dx.toInt(); lp.y = oy + dy.toInt(); wm.updateViewLayout(c, lp) }
                }
                MotionEvent.ACTION_UP -> { if (!drag) setMini(false) }
            }
            true
        }
        card = c
        wm.addView(c, lp)
        setMini(false)
        h.post(tick)
    }

    private fun fmt(s: Long): String {
        val hh = s / 3600; val mm = (s % 3600) / 60; val ss = s % 60
        return if (hh > 0) String.format("%d:%02d:%02d", hh, mm, ss) else String.format("%02d:%02d", mm, ss)
    }

    private fun sizeFor(len: Int): Float {
        val s = screen()
        return if (mini) 0.075f * min(s.x, s.y) else min(0.36f * s.y, (0.92f * s.x - dp(200)) / (len * 0.62f))
    }

    /** Sizes the digits to fit on ONE line in the space that is really available (never wraps). */
    private fun fitDigits(txt: String) {
        val s = screen()
        val maxSize = if (mini) 0.075f * min(s.x, s.y) else 0.36f * s.y
        val avail: Float = if (mini) Float.MAX_VALUE else {
            val w = leftCol.width - leftCol.paddingLeft - leftCol.paddingRight
            if (w > 0) w.toFloat() else 0.55f * s.x
        }
        val p = Paint(digits.paint)
        p.textSize = maxSize
        val w = p.measureText(txt)
        val size = if (w > avail) maxSize * avail / w * 0.95f else maxSize
        digits.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
    }

    private fun setMini(m: Boolean) {
        mini = m; lastLen = -1; lastW = -1
        title.visibility = if (m) View.GONE else View.VISIBLE
        row.visibility = if (m) View.GONE else View.VISIBLE
        card?.setPadding(if (m) dp(16) else dp(36), if (m) dp(8) else dp(20), if (m) dp(16) else dp(28), if (m) dp(8) else dp(20))
        (leftCol.layoutParams as? LinearLayout.LayoutParams)?.let { it.width = if (m) ViewGroup.LayoutParams.WRAP_CONTENT else 0; it.weight = if (m) 0f else 1f }
        lp.width = if (m) ViewGroup.LayoutParams.WRAP_CONTENT else (screen().x * 0.92f).toInt()
        if (m) { lp.gravity = Gravity.TOP or Gravity.END; lp.x = dp(16); lp.y = dp(48) }
        else { lp.gravity = Gravity.CENTER; lp.x = 0; lp.y = 0 }
        if (finished) fitDigits("00:00") else update()
        try { card?.let { wm.updateViewLayout(it, lp) } } catch (e: Exception) {}
    }

    private fun update() {
        if (finished) return
        val left = if (running) endAt - SystemClock.elapsedRealtime() else remain
        if (left <= 0) { finish(); return }
        val txt = fmt(ceil(left / 1000.0).toLong())
        digits.text = txt
        digits.setTextColor(if (left <= 10000) 0xFFFF7A7A.toInt() else Color.WHITE)
        val lw = leftCol.width
        if (txt.length != lastLen || lw != lastW) { lastLen = txt.length; lastW = lw; fitDigits(txt) }
    }

    private fun togglePause() {
        if (finished) return
        if (running) {
            remain = endAt - SystemClock.elapsedRealtime(); running = false; pauseBtn.text = "Resume"
        } else {
            endAt = SystemClock.elapsedRealtime() + remain; running = true; pauseBtn.text = "Pause"; h.post(tick)
        }
    }

    private fun addMinute() {
        if (finished) {
            finished = false
            try { ring?.stop() } catch (e: Exception) {}
            bg?.setStroke(dp(3), tint); title.text = label; pauseBtn.visibility = View.VISIBLE; pauseBtn.text = "Pause"
            remain = 60000L; endAt = SystemClock.elapsedRealtime() + remain; running = true
            lastLen = -1; h.post(tick)
        } else {
            if (running) endAt += 60000L else remain += 60000L
            update()
        }
    }

    private fun finish() {
        finished = true; running = false
        digits.text = "00:00"; digits.setTextColor(0xFFFF5A5A.toInt()); title.text = "Time's up!"
        pauseBtn.visibility = View.GONE
        bg?.setStroke(dp(5), 0xFFFF4D4D.toInt())
        setMini(false)
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val r = RingtoneManager.getRingtone(ctx, uri)
            r.audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            if (Build.VERSION.SDK_INT >= 28) r.isLooping = true
            r.play()
            ring = r
        } catch (e: Exception) {}
        onDone()
        h.postDelayed({ try { ring?.stop() } catch (e: Exception) {} }, 30000)
    }

    fun stop() {
        h.removeCallbacksAndMessages(null)
        try { ring?.stop() } catch (e: Exception) {}
        try { card?.let { wm.removeView(it) } } catch (e: Exception) {}
        card = null; running = false
    }
}

/** Instant, exact answers (from the tablet's own clock) for "what time is it", "today's date", "what day is it". */
object ClockTalk {
    private val ASK = Regex("^(hey\\s+nemo[, ]*)?(what('?s| is)\\s+)?(the\\s+)?(current\\s+|today'?s\\s+)?(date|time|day)(\\s*(and|&)\\s*(date|time|day))?(\\s+(is it|now|today|right now))?\\s*\\??$")
    private val ASK2 = Regex("^what\\s+(time|day|date)\\s+is\\s+it(\\s+now|\\s+today)?\\s*\\??$")

    fun answer(text: String): String? {
        val t = text.lowercase().trim().trimEnd('.', '!')
        if (!ASK.matches(t) && !ASK2.matches(t)) return null
        val now = java.util.Date()
        val tz = java.util.TimeZone.getDefault()
        val time = java.text.SimpleDateFormat("h:mm a", java.util.Locale.ENGLISH).format(now)
        val date = java.text.SimpleDateFormat("EEEE, d MMMM yyyy", java.util.Locale.ENGLISH).format(now)
        val zone = tz.getDisplayName(tz.inDaylightTime(now), java.util.TimeZone.SHORT, java.util.Locale.ENGLISH)
        val wantsTime = Regex("\\btime\\b").containsMatchIn(t)
        val wantsDate = Regex("\\b(date|day)\\b").containsMatchIn(t)
        return when {
            wantsTime && wantsDate -> "It's $time $zone on $date, vats."
            wantsTime -> "It's $time $zone, vats."
            else -> "Today is $date, vats."
        }
    }
}
