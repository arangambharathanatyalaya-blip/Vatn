
package com.nemo.ai

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.provider.MediaStore
import android.util.Base64
import android.speech.*
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.*
import android.view.animation.OvershootInterpolator
import android.webkit.*
import android.widget.*
import org.json.JSONObject
import java.util.Locale
import kotlin.math.*

class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var prefs: SharedPreferences
    private lateinit var ball: BallView
    private lateinit var ballLp: WindowManager.LayoutParams
    private val h = Handler(Looper.getMainLooper())
    private val dp: Float get() = resources.displayMetrics.density

    private val FL =
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

    private val TYPE = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    private var menu: FrameLayout? = null
    private var bubble: FrameLayout? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private var bubbleW = 0
    private var lastH = 0
    private var fullBubble = false
    private var web: WebView? = null
    private var webReady = false
    private var shown = false
    private val pending = ArrayList<String>()
    private var lastQ = ""
    private var lastO: JSONObject? = null
    private var lastUri: Uri? = null
    private var lastMime = ""

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var rec: SpeechRecognizer? = null
    private var listening = false
    private var paused = false
    private var awake = false
    private var busy = false
    private var timer: TimerOverlay? = null
    private var lastVoice = "wake"
    private var beepMuted = false

    private val am by lazy {
        getSystemService(AUDIO_SERVICE) as AudioManager
    }

    private val prefL =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            applyPrefs()
            if (key != null && key in Reminders.KEYS) {
                Reminders.applySettings(this)
                if (key == "classrem" && Cfg.get(this, "classrem") != "off") {
                    Reminders.refreshClassesNow(applicationContext)
                }
            }
        }

    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private var moved = false
    private var longFired = false

    private val longRun = Runnable {
        if (!moved) {
            longFired = true
            ball.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            showMenu()
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()

        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = Cfg.p(this)

        try {
            startFg()
        } catch (e: Exception) {
            stopSelf()
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        ball = BallView(this)
        applyLook()

        val sz = ballSize()
        val s = screen()

        ballLp = WindowManager.LayoutParams(
            sz, sz, TYPE, FL, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = s.x - sz
            y = (s.y * .55f).toInt()
        }

        ball.setOnTouchListener { _, e -> touch(e) }
        wm.addView(ball, ballLp)

        prefs.registerOnSharedPreferenceChangeListener(prefL)
        initTts()
        try { Reminders.rearm(this) } catch (_: Exception) {}

        lastVoice = Cfg.get(this, "voice")

        if (
            lastVoice == "wake" &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            listening = true
            startRec()
        }
    }

    override fun onStartCommand(
        i: Intent?,
        f: Int,
        id: Int
    ): Int {
        when (i?.action) {
            "STOP" -> {
                stopSelf()
                return START_NOT_STICKY
            }

            "ASK" -> i.getStringExtra("text")?.let {
                if (::ball.isInitialized) ask(it)
            }

            "SHOW" -> i.getStringExtra("kind")?.let {
                if (::ball.isInitialized) showNotif(it)
            }

            "PHOTO" -> i.getStringExtra("uri")?.let { value ->
                if (::ball.isInitialized) askPhoto(Uri.parse(value))
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)

        try {
            prefs.unregisterOnSharedPreferenceChangeListener(prefL)
        } catch (_: Exception) {}

        closeMenu()
        hideBubble()
        timer?.stop()
        muteBeep(false)
        rec?.destroy()
        tts?.shutdown()
        web?.destroy()

        if (::ball.isInitialized) {
            try {
                wm.removeView(ball)
            } catch (_: Exception) {}
        }

        super.onDestroy()
    }

    private fun startFg() {
        val nm = getSystemService(NotificationManager::class.java)

        nm.createNotificationChannel(
            NotificationChannel(
                "nemo",
                "Nemo",
                NotificationManager.IMPORTANCE_LOW
            )
        )

        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, OverlayService::class.java).setAction("STOP"),
            PendingIntent.FLAG_IMMUTABLE
        )

        @Suppress("DEPRECATION")
        val n = Notification.Builder(this, "nemo")
            .setContentTitle("Nemo is active")
            .setContentText("Long-press the ball for options")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_delete,
                    "Stop",
                    stop
                ).build()
            )
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                1,
                n,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(1, n)
        }
    }

    @Suppress("DEPRECATION")
    private fun screen(): Point {
        val p = Point()
        wm.defaultDisplay.getRealSize(p)
        return p
    }

    private fun ballSize() =
        (110 * dp * Cfg.get(this, "size").toFloat()).toInt()

    /** Swaps the default "vats" for the nickname you chose (Call me: bro / boss / ...). */
    private fun nk(s: String): String {
        val n = Cfg.get(this, "nick")
        return if (n == "vats") s else s.replace(Regex("\\bvats\\b", RegexOption.IGNORE_CASE), n)
    }

    private fun nickFix(o: JSONObject): JSONObject {
        if (Cfg.get(this, "nick") == "vats") return o
        for (k in listOf("say", "doc")) if (o.has(k)) o.put(k, nk(o.optString(k)))
        return o
    }

    private fun toast(s: String) =
        Toast.makeText(this, nk(s), Toast.LENGTH_SHORT).show()

    private fun dark() =
        (resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun hex(c: Int) =
        String.format("#%06X", 0xFFFFFF and c)

    private fun setState(s: Int) {
        ball.state = s
    }

    private fun applyLook() {
        ball.tint = Cfg.color(this)
        ball.tint2 = Cfg.color2(this)
        ball.glow = Cfg.glow(this)
        ball.pattern = Cfg.get(this, "pattern")
    }

    private fun applyPrefs() {
        applyLook()

        val sz = ballSize()
        if (sz != ballLp.width) {
            ballLp.width = sz
            ballLp.height = sz
            try {
                wm.updateViewLayout(ball, ballLp)
            } catch (_: Exception) {}
        }

        js("setup('${hex(ball.tint)}',${dark()})")

        if (ttsReady) {
            tts?.language = Locale.forLanguageTag(vlang())
        }

        val v = Cfg.get(this, "voice")

        if (v != lastVoice) {
            lastVoice = v

            if (v == "tap" && listening) {
                listening = false
                rec?.destroy()
                rec = null
                muteBeep(false)
            } else if (
                v == "wake" &&
                !listening &&
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                listening = true
                startRec()
            }
        }

        if (listening) {
            rec?.cancel()
            again(400L)
        }
    }

    // ---------- touch ----------

    private fun touch(e: MotionEvent): Boolean {
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX
                downY = e.rawY
                startX = ballLp.x
                startY = ballLp.y
                moved = false
                longFired = false
                h.postDelayed(longRun, 480)
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - downX
                val dy = e.rawY - downY

                if (
                    !moved &&
                    !longFired &&
                    abs(dx) + abs(dy) > 20 * dp
                ) {
                    moved = true
                    h.removeCallbacks(longRun)
                    closeMenu()
                }

                if (moved) {
                    val s = screen()
                    ballLp.x = (startX + dx).toInt()
                        .coerceIn(0, s.x - ballLp.width)
                    ballLp.y = (startY + dy).toInt()
                        .coerceIn(0, s.y - ballLp.height)

                    wm.updateViewLayout(ball, ballLp)

                    if (shown) placeBubble()
                }
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                h.removeCallbacks(longRun)

                if (
                    e.action == MotionEvent.ACTION_UP &&
                    !moved &&
                    !longFired
                ) {
                    tapOrDouble()
                }
            }
        }

        return true
    }

    private var tapRun: Runnable? = null

    private fun tapOrDouble() {
        val r = tapRun

        if (r != null) {
            h.removeCallbacks(r)
            tapRun = null
            doubleTap()
            return
        }

        val run = Runnable {
            tapRun = null
            singleTap()
        }

        tapRun = run
        h.postDelayed(run, 280)
    }

    private fun doubleTap() {
        if (shown) {
            hideBubble()
            return
        }

        val e = History.last(this)

        if (e == null) {
            toast("No previous chat yet, vats")
            return
        }

        val o = try {
            JSONObject(e.optString("o"))
        } catch (_: Exception) {
            JSONObject().put(
                "say",
                "Sorry vats, I could not open the last chat."
            )
        }

        render("Previous: " + e.optString("q"), o)
    }

    private fun singleTap() {
        if (menu != null) {
            closeMenu()
            return
        }

        if (shown) {
            hideBubble()
            return
        }

        if (Cfg.get(this, "voice") == "tap") {
            talkOnce()
            return
        }

        if (bubble == null) launchQuick("type")
        else showBubbleWindow()
    }

    private fun launchQuick(mode: String) {
        startActivity(
            Intent(this, QuickActivity::class.java)
                .putExtra("mode", mode)
                .putExtra("bx", ballLp.x)
                .putExtra("by", ballLp.y)
                .putExtra("bw", ballLp.width)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
                )
        )
    }

    // ---------- radial menu ----------

    private fun showMenu() {
        closeMenu()
        hideBubble()

        val s = screen()
        val root = FrameLayout(this)
        root.setBackgroundColor(0x33000000)
        root.setOnClickListener { closeMenu() }

        val cx = ballLp.x + ballLp.width / 2f
        val cy = ballLp.y + ballLp.height / 2f
        val a0 = atan2(s.y / 2f - cy, s.x / 2f - cx)

        val spread = floatArrayOf(-100f, -75f, -50f, -25f, 0f, 25f, 50f, 75f, 100f)

        val items = listOf(
            "⌨️" to "Type",
            "🎙️" to "Voice",
            "🎨" to "Colour",
            "📝" to "Quiz",
            "📐" to "Formulas",
            "📰" to "News",
            "👁️" to "Screen",
            "🖼️" to "Photo",
            "⚙️" to "More"
        )

        val iw = (56 * dp).toInt()
        val circle = (48 * dp).toInt()

        items.forEachIndexed { i, (emo, label) ->
            val a = a0 + Math.toRadians(spread[i].toDouble()).toFloat()

            val x = (
                cx + 125 * dp * cos(a) - iw / 2f
            ).coerceIn(6 * dp, s.x - iw - 6 * dp)

            val y = (
                cy + 125 * dp * sin(a) - iw / 2f
            ).coerceIn(6 * dp, s.y - iw - 24 * dp)

            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }

            item.addView(
                TextView(this).apply {
                    text = emo
                    textSize = 20f
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(0xE61E212B.toInt())
                        setStroke(
                            (2 * dp).toInt(),
                            Cfg.color(this@OverlayService)
                        )
                    }
                },
                LinearLayout.LayoutParams(circle, circle)
            )

            item.addView(
                TextView(this).apply {
                    text = label
                    textSize = 10f
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    setShadowLayer(4f, 0f, 0f, Color.BLACK)
                }
            )

            item.setOnClickListener {
                closeMenu()
                onMenu(i)
            }

            root.addView(
                item,
                FrameLayout.LayoutParams(
                    iw,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    leftMargin = x.toInt()
                    topMargin = y.toInt()
                }
            )

            item.translationX = cx - x - iw / 2f
            item.translationY = cy - y - iw / 2f
            item.scaleX = .2f
            item.scaleY = .2f
            item.alpha = 0f

            item.animate()
                .translationX(0f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setStartDelay(i * 40L)
                .setDuration(300)
                .setInterpolator(OvershootInterpolator())
                .start()
        }

        val lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            TYPE,
            FL,
            PixelFormat.TRANSLUCENT
        )

        wm.addView(root, lp)
        menu = root
    }

    private fun closeMenu() {
        menu?.let {
            try {
                wm.removeView(it)
            } catch (_: Exception) {}
        }
        menu = null
    }

    private fun onMenu(i: Int) {
        when (i) {
            0 -> launchQuick("type")
            1 -> if (Cfg.get(this, "voice") == "tap") talkOnce()
                 else toggleVoice()
            2 -> launchQuick("colour")
            3 -> ask(
                "Quiz me: one " +
                Cfg.get(this, "subject").let {
                    if (it == "all") "" else "$it "
                } + "multiple-choice question"
            )
            4 -> launchQuick("formula")
            5 -> ask("Latest NTA and JEE news, then today's top current affairs and sports headlines")
            6 -> askScreen("Read my screen and help me with what is on it")
            7 -> startActivity(Intent(this, PhotoPickerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            else -> launchQuick("more")
        }
    }

    // ---------- chat bridge ----------

    private inner class Bridge {
        @JavascriptInterface
        fun resize(px: Int) = h.post {
            if (!fullBubble) {
                bubbleLp?.let { lp ->
                    lastH = min(
                        (px * dp).toInt(),
                        (screen().y * 0.62f).toInt()
                    )
                    lp.height = lastH
                    placeBubble()
                }
            }
        }

        @JavascriptInterface
        fun expand(on: Boolean) {
            h.post { setFull(on) }
        }

        @JavascriptInterface
        fun next() {
            h.post { ask("Quiz me again: a new, different question") }
        }

        @JavascriptInterface
        fun ask(text: String) {
            h.post { this@OverlayService.ask(text) }
        }

        @JavascriptInterface
        fun enableInput() {
            h.post { enableBubbleInput() }
        }

        @JavascriptInterface
        fun close() {
            h.post { hideBubble() }
        }

        @JavascriptInterface
        fun pdf() { h.post { exportLast("pdf", true) } }

        @JavascriptInterface
        fun pic() { h.post { exportLast("picture", true) } }

        @JavascriptInterface
        fun save3dImage(dataUrl: String) {
            h.post { save3dPicture(dataUrl) }
        }

        @JavascriptInterface
        fun share() { h.post { shareLast() } }

        @JavascriptInterface
        fun openLast() {
            h.post { lastUri?.let { Export.open(this@OverlayService, it, lastMime) } }
        }

        // PDF button in bubble.html calls this function.
        @JavascriptInterface
        fun openPdf(uri: String) {
            h.post {
                try {
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(
                            android.net.Uri.parse(uri),
                            "application/pdf"
                        )
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(intent)
                } catch (_: Exception) {
                    toast(
                        "PDF saved in Downloads, but no PDF viewer was found."
                    )
                }
            }
        }

        @JavascriptInterface
        fun openHtml(uri: String) {
            h.post {
                try {
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(android.net.Uri.parse(uri), "text/html")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(intent)
                } catch (_: Exception) {
                    toast("HTML deck saved in Downloads/Nemo. Open it with Chrome or another browser.")
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureBubble() {
        if (bubble != null) return

        val s = screen()
        val w = min((340 * dp).toInt(), s.x - (24 * dp).toInt())

        bubbleW = w
        lastH = (160 * dp).toInt()

        val wv = WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            addJavascriptInterface(Bridge(), "Android")

            webViewClient = object : WebViewClient() {
                override fun onPageFinished(v: WebView?, u: String?) {
                    webReady = true
                    web?.evaluateJavascript(
                        "setup('${hex(ball.tint)}',${dark()})",
                        null
                    )
                    pending.forEach {
                        web?.evaluateJavascript(it, null)
                    }
                    pending.clear()
                }
            }

            loadUrl("file:///android_asset/bubble.html")
        }

        web = wv

        bubble = FrameLayout(this).apply {
            addView(wv, FrameLayout.LayoutParams(-1, -1))
        }

        bubbleLp = WindowManager.LayoutParams(
            w,
            (160 * dp).toInt(),
            TYPE,
            FL or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            softInputMode =
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        }
    }

    private fun enableBubbleInput() {
        val lp = bubbleLp ?: return
        val wv = web ?: return

        try {
            lp.flags =
                lp.flags and
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()

            lp.softInputMode =
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE

            if (shown) wm.updateViewLayout(bubble, lp)

            wv.isFocusable = true
            wv.isFocusableInTouchMode = true
            wv.requestFocus()

            h.postDelayed({
                try {
                    wv.requestFocus()
                    val imm = getSystemService(INPUT_METHOD_SERVICE)
                        as android.view.inputmethod.InputMethodManager
                    imm.showSoftInput(
                        wv,
                        android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT
                    )
                } catch (_: Exception) {}
            }, 120L)
        } catch (_: Exception) {}
    }

    private fun js(code: String) {
        if (web == null) return
        if (webReady) web?.evaluateJavascript(code, null)
        else pending.add(code)
    }

    private fun showBubbleWindow() {
        ensureBubble()
        if (!shown) {
            wm.addView(bubble, bubbleLp)
            shown = true
        }
        placeBubble()
    }

    private fun hideBubble() {
        if (fullBubble) {
            fullBubble = false
            bubbleLp?.let {
                it.width = bubbleW
                it.height = lastH
            }
        }

        bubbleLp?.let { lp ->
            lp.flags =
                lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE

            lp.softInputMode =
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        }

        try {
            val imm = getSystemService(INPUT_METHOD_SERVICE)
                as android.view.inputmethod.InputMethodManager
            web?.let {
                imm.hideSoftInputFromWindow(it.windowToken, 0)
            }
        } catch (_: Exception) {}

        if (shown) {
            try {
                wm.removeView(bubble)
            } catch (_: Exception) {}
            shown = false
        }
    }

    private fun setFull(on: Boolean) {
        val lp = bubbleLp ?: return
        fullBubble = on

        if (on) {
            val s = screen()
            lp.width = s.x
            lp.height = s.y
            lp.x = 0
            lp.y = 0
        } else {
            lp.width = bubbleW
            lp.height = lastH
            placeBubble()
        }

        if (shown) {
            try {
                wm.updateViewLayout(bubble, lp)
            } catch (_: Exception) {}
        }
    }

    private fun placeBubble() {
        if (fullBubble) return
        val lp = bubbleLp ?: return
        val s = screen()
        val cx = ballLp.x + ballLp.width / 2
        val m = (8 * dp).toInt()

        lp.x = (cx - lp.width / 2)
            .coerceIn(m, max(m, s.x - lp.width - m))

        val above = ballLp.y + ballLp.height / 2 > s.y / 2

        val y = if (above) {
            ballLp.y - lp.height + (14 * dp).toInt()
        } else {
            ballLp.y + ballLp.height - (14 * dp).toInt()
        }

        lp.y = y.coerceIn(0, max(0, s.y - lp.height))

        if (shown) {
            try {
                wm.updateViewLayout(bubble, lp)
            } catch (_: Exception) {}
        }
    }

    private fun render(q: String, o0: JSONObject) {
        val o = nickFix(o0)
        if (!o.has("thinking")) {
            lastQ = q.removePrefix("Previous: ")
            lastO = o
            if (!o.has("image")) lastUri = null
        }
        ensureBubble()
        js("show(" + JSONObject.quote(q) + "," + o.toString() + ")")
        showBubbleWindow()
    }

    // ---------- PDF generation ----------

    private fun isPdfRequest(text: String): Boolean {
        val t = text.lowercase()

        val asksForPdf =
            Regex("\\b(pdf|pdf file|as a pdf)\\b").containsMatchIn(t)

        val asksToCreate =
            Regex("\\b(create|make|generate|prepare|save|export)\\b")
                .containsMatchIn(t)

        return asksForPdf && asksToCreate
    }

    private fun extractPdfTopic(text: String): String {
        var t = text.trim()

        t = t.replace(
            Regex("(?i)^\\s*nemo[,:]?\\s*"),
            ""
        )

        t = t.replace(
            Regex(
                "(?i)\\b(please|create|make|generate|prepare|save|export)\\b"
            ),
            " "
        )

        t = t.replace(
            Regex("(?i)\\b(a|an|the|detailed|comprehensive)\\b"),
            " "
        )

        t = t.replace(
            Regex("(?i)\\b(pdf|file|notes|study notes)\\b"),
            " "
        )

        t = t.replace(
            Regex("(?i)\\b(about|on|for me|for)\\b"),
            " "
        )

        t = t.replace(Regex("\\s+"), " ").trim()

        return t.ifBlank { "Class 11 Physics Study Notes" }
    }

    private fun createPdfFromChat(request: String) {
        if (busy) {
            render(
                request,
                JSONObject().put(
                    "say",
                    "Please wait for the current answer to finish."
                )
            )
            return
        }

        busy = true
        setState(2)
        render(request, JSONObject().put("thinking", true))

        Thread {
            var pdfUri: String? = null
            var errorMessage: String? = null

            try {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    error("Automatic PDF saving requires Android 10 or later.")
                }

                val topic = extractPdfTopic(request)
                val pref = Cfg.p(this@OverlayService)
                val oldLength = Cfg.get(this@OverlayService, "len")

                val notes = try {
                    pref.edit()
                        .putString(
                            "len",
                            "detailed, step by step, comprehensive study notes"
                        )
                        .commit()

                    val prompt = """
                        Prepare detailed study notes about: $topic.

                        Audience: CBSE Class 11/12 and JEE Main/Advanced students.
                        Write the actual notes in the JSON "say" field.

                        Include:
                        1. Introduction and definitions.
                        2. Detailed theory and explanations.
                        3. Important laws and concepts.
                        4. Important formulas and what each symbol means.
                        5. Step-by-step worked examples.
                        6. CBSE examination points.
                        7. JEE Main and Advanced tips where relevant.
                        8. Common mistakes.
                        9. Practice questions with answers and explanations.

                        Format: start heading lines with '# ', bullet points with '• ',
                        and put **bold** around key terms and formulas.
                        Keep the material accurate and organised with clear headings.
                        Use plain text and Unicode symbols rather than LaTeX.
                        Do not claim a topic is in the official syllabus unless certain.
                        Return the normal Nemo JSON response format.
                    """.trimIndent()

                    Brain.ask(this@OverlayService, prompt, record = false)
                } finally {
                    pref.edit().putString("len", oldLength).commit()
                }

                val body = buildString {
                    append(notes.optString("say", ""))

                    val table = notes.optJSONObject("table")
                    if (table != null) {
                        append("\n\nIMPORTANT TABLE\n")

                        val headers = table.optJSONArray("headers")
                        val rows = table.optJSONArray("rows")

                        if (headers != null) {
                            append(
                                (0 until headers.length()).joinToString(" | ") {
                                    headers.optString(it)
                                }
                            )
                            append('\n')
                        }

                        if (rows != null) {
                            for (i in 0 until rows.length()) {
                                val row = rows.optJSONArray(i) ?: continue
                                append(
                                    (0 until row.length()).joinToString(" | ") {
                                        row.optString(it)
                                    }
                                )
                                append('\n')
                            }
                        }
                    }
                }.trim()

                if (body.isBlank()) {
                    error("Nemo did not return any study notes.")
                }

                // Neat formatted PDF (headings, bullets, tables, diagrams); the plain NemoPdf is the fallback.
                val nice = try {
                    val data = JSONObject().put("doc", notes.optString("say", ""))
                    notes.optJSONObject("table")?.let { data.put("table", it) }
                    if (notes.optString("svg").isNotBlank()) data.put("svg", notes.optString("svg"))
                    Export.pdf(this@OverlayService, topic, data)
                } catch (_: Exception) { null }

                pdfUri = nice?.first?.toString() ?: NemoPdf.create(
                    this@OverlayService,
                    topic,
                    body
                )

                if (pdfUri.isBlank()) {
                    error("The PDF was not saved.")
                }
            } catch (e: Exception) {
                errorMessage = e.message ?: "Unknown error"
            }

            h.post {
                busy = false
                setState(0)

                if (pdfUri != null) {
                    val result = JSONObject()
                        .put(
                            "say",
                            "Your study notes PDF has been saved in Downloads."
                        )
                        .put("pdfUri", pdfUri)

                    render(request, result)
                    speak("Your study notes PDF has been saved in Downloads.")
                } else {
                    val result = JSONObject().put(
                        "say",
                        "I couldn't create the PDF. " +
                            (errorMessage ?: "Please try again.")
                    )
                    render(request, result)
                    speak(result.optString("say"))
                }
            }
        }.start()
    }

    // ---------- chat requests ----------

    private fun ask(text: String) {
        if (text.isBlank()) return

        val trimmed = text.trim()

        // Device navigation and interaction commands are handled locally, without an AI round trip.
        DeviceControl.handle(this, trimmed)?.let { message ->
            render(text, JSONObject().put("say", message))
            speak(message)
            return
        }

        // Open installed apps directly for typed and recognized voice commands.
        // Normal chat continues through the existing handlers below.
        AppLauncher.handleCommand(this, trimmed)?.let { message ->
            render(text, JSONObject().put("say", message))
            speak(message)
            return
        }

        // PDF requests are handled inside the existing floating chat.
        if (isPdfRequest(trimmed)) {
            createPdfFromChat(trimmed)
            return
        }

        // Topic tasks are saved locally and reminded even if the AI service is offline.
        TaskManager.handle(this, text)?.let { (show, say) ->
            render(text, JSONObject().put("say", show).put("err", true))
            speak(say)
            return
        }

        // Morning brief / class / Tiruppavai / festival reminders by voice.
        Reminders.command(this, text)?.let { (show, say) ->
            render(text, JSONObject().put("say", show).put("err", true))
            speak(say)
            return
        }

        // Settings by voice (study/chill mode, call me, emojis, ...) and long-term memory.
        Cmd.handle(this, text)?.let { (show, say) ->
            render(text, JSONObject().put("say", show).put("err", true))
            speak(say)
            return
        }

        Mem.handle(this, text)?.let {
            render(text, JSONObject().put("say", it).put("err", true))
            speak(it)
            return
        }

        if (ClassSchedule.wantsLogin(text)) {
            render(text, JSONObject().put("say", "# 🔑 Vedantu login\n• Log in on the page that opens, then tap **Done**\n• After that just ask me about your classes 😎").put("err", true))
            speak("Log in to Vedantu, then tap done.")
            ClassSchedule.openLogin(this)
            return
        }
        if (ClassSchedule.wants(text)) {
            if (busy) return
            askClasses(text)
            return
        }

        if (Notices.wants(text)) {
            if (busy) return
            askNotices(text)
            return
        }

        if (handleTimerCommand(text)) return

        ClockTalk.answer(text)?.let {
            render(text, JSONObject().put("say", it))
            speak(it)
            return
        }

        if (handleClock(text)) return
        if (busy) return

        if (Brain.wantsScreen(text)) {
            askScreen(text)
            return
        }

        runAsk(text, null, null)
    }

    /** "When is my next class?" : reads the Vedantu schedule page, then answers from it. */
    private fun askClasses(text: String) {
        busy = true
        setState(2)
        render(text, JSONObject().put("thinking", true))

        ClassSchedule.load(this, text) { res ->
            if (res == null || res.needsLogin) {
                busy = false
                setState(0)
                val m = if (res == null)
                    "# 😕 Could not load Vedantu\n• Check your internet and try again, vats"
                else
                    "# 🔑 Please log in to Vedantu\n• I am opening the page, log in once and tap **Done**\n• Then ask me again 🙌"
                render(text, JSONObject().put("say", m).put("err", true))
                speak(if (res == null) "I could not load Vedantu." else "Please log in to Vedantu first.")
                if (res != null) ClassSchedule.openLogin(this)
                return@load
            }
            Brain.classData = res.text
            Thread {
                val o = Brain.ask(this@OverlayService, text)
                Brain.classData = ""
                if (!o.optBoolean("err", false)) {
                    try { History.save(this@OverlayService, text, o) } catch (_: Exception) {}
                }
                h.post {
                    busy = false
                    setState(0)
                    render(text, o)
                    speak(o.optString("say").substringBefore(Brain.SRC))
                }
            }.start()
        }
    }

    /** "Latest CBSE notice", "NTA news": loads live headlines and official notices first, then answers from them. */
    private fun askNotices(text: String) {
        busy = true
        setState(2)
        render(text, JSONObject().put("thinking", true))
        Thread {
            val data = try { Notices.fetch(text) } catch (e: Exception) { "" }
            Brain.noticeData = data
            val o = Brain.ask(this@OverlayService, text)
            Brain.noticeData = ""
            if (!o.optBoolean("err", false)) {
                try { History.save(this@OverlayService, text, o) } catch (_: Exception) {}
            }
            h.post {
                busy = false
                setState(0)
                render(text, o)
                speak(o.optString("say").substringBefore(Brain.SRC))
            }
        }.start()
    }

    /** Opens a notification's full message (morning brief, Tiruppavai) in the Nemo bubble. */
    private fun showNotif(kind: String) {
        val raw = Cfg.p(this).getString("notif_$kind", null) ?: return
        val o = try { JSONObject(raw) } catch (e: Exception) { return }
        val ans = o.optJSONObject("answer") ?: return
        render(o.optString("title", "Nemo"), ans)
    }

    private fun askPhoto(uri: Uri) {
        if (busy) { toast("Please wait for the current answer to finish."); return }
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) { toast("I couldn't read that photo. Try another image."); return }
            var sample = 1
            while (bounds.outWidth / sample > 1800 || bounds.outHeight / sample > 1800) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            if (bitmap == null) { toast("I couldn't read that photo. Try another image."); return }
            runAsk("Please analyse this uploaded photo. Read any question or text, explain the diagram if present, and help me solve it step by step.", bitmap, null)
        } catch (_: Exception) { toast("I couldn't open that photo. Please select it again.") }
    }

    /** Saves a complete standalone HTML presentation in Downloads/Nemo. */
    private fun saveHtmlDeck(o: JSONObject): Boolean {
        val html = o.optString("htmlDeck")
        if (html.isBlank()) return true
        if (Build.VERSION.SDK_INT < 29) {
            o.remove("htmlDeck")
            o.put("err", true)
            o.put("say", "This HTML download feature needs Android 10 or newer.")
            return false
        }
        return try {
            val title = o.optString("deckTitle", "Nemo-Slides")
                .replace(Regex("[^A-Za-z0-9 _-]"), "")
                .trim().replace(Regex("\\s+"), "-").take(55).ifBlank { "Nemo-Slides" }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "Nemo-$title-${System.currentTimeMillis()}.html")
                put(MediaStore.MediaColumns.MIME_TYPE, "text/html")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Nemo")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Could not create download file")
            val written = contentResolver.openOutputStream(uri)?.use { it.write(html.toByteArray(Charsets.UTF_8)); true } ?: false
            if (!written) {
                contentResolver.delete(uri, null, null)
                throw IllegalStateException("Could not write HTML file")
            }
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            contentResolver.update(uri, done, null, null)
            o.put("htmlUri", uri.toString())
            o.remove("htmlDeck")
            lastUri = uri
            lastMime = "text/html"
            h.post { toast("Saved your HTML presentation in Downloads/Nemo 📄") }
            true
        } catch (e: Exception) {
            o.remove("htmlDeck")
            o.put("err", true)
            o.put("say", "The presentation was generated, but Android could not save the HTML file: ${e.message.orEmpty().take(120)}")
            false
        }
    }

    private fun runAsk(text: String, img: Bitmap?, scr: String?) {
        busy = true
        setState(2)
        render(text, JSONObject().put("thinking", true))

        Thread {
            val o = Brain.ask(this@OverlayService, text, img, scr)
            if (o.has("htmlDeck")) saveHtmlDeck(o)

            if (!o.optBoolean("err", false)) {
                try {
                    History.save(this@OverlayService, text, o)
                } catch (_: Exception) {}
            }

            h.post {
                busy = false
                setState(0)
                render(text, o)
                speak(o.optString("say").substringBefore(Brain.SRC))
                afterAnswer(o)
            }
        }.start()
    }

    /** Reads the screen (text + screenshot) through the accessibility service, then asks. Only when you ask. */
    private fun askScreen(text: String) {
        if (busy) return

        val a = NemoAccess.inst

        if (a == null) {
            val m = "# 👁️ Screen reading is off\n• Vats, please switch on **Nemo** in Accessibility settings 🙏\n• I am opening it for you now"
            render(text, JSONObject().put("say", m).put("err", true))
            speak("Vats, please switch on Nemo in Accessibility settings.")
            try {
                startActivity(
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {}
            return
        }

        busy = true
        setState(2)
        closeMenu()
        hideBubble()
        ball.visibility = View.INVISIBLE   // so the ball is not in the screenshot

        h.postDelayed({
            val scr = a.screenText()
            a.shot { bmp ->
                h.post {
                    ball.visibility = View.VISIBLE
                    busy = false
                    setState(0)

                    if (bmp == null && scr.isBlank()) {
                        render(
                            text,
                            JSONObject()
                                .put("say", "# 😕 I could not see the screen\n• Vats, try once more, or check that Nemo is switched on in Accessibility")
                                .put("err", true)
                        )
                    } else {
                        runAsk(text, bmp, scr)
                    }
                }
            }
        }, 500)
    }

    /** After an answer: make the PDF / picture you chose, or save a painted picture to the gallery. */
    private fun afterAnswer(o: JSONObject) {
        if (o.optBoolean("err", false) || o.has("thinking") || o.optBoolean("chat", false)) return

        if (o.has("image")) {
            val path = o.optString("imgPath")
            val mime = o.optString("imgMime", "image/png")
            Thread {
                val r = Export.keepImage(this, path, mime)
                h.post {
                    if (r != null) { lastUri = r.first; lastMime = r.second }
                    else toast("Could not save the picture (needs Android 10+)")
                }
            }.start()
            return
        }

        if (o.has("quiz")) return

        val fmt = Cfg.get(this, "format")
        if (fmt == "chat") return
        if (o.optString("say").length < 80 && !o.has("table") && !o.has("svg")) return

        exportLast(if (fmt == "picture") "picture" else "pdf", true)
    }

    private fun save3dPicture(dataUrl: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            toast("Saving 3D pictures requires Android 10 or newer")
            return
        }
        try {
            val encoded = dataUrl.substringAfter("base64,", "")
            if (encoded.isBlank()) {
                toast("Could not read the 3D picture")
                return
            }
            val bytes = Base64.decode(encoded, Base64.DEFAULT)
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "Nemo_3D_${System.currentTimeMillis()}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Nemo")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri == null) {
                toast("Could not save the 3D picture")
                return
            }
            val written = contentResolver.openOutputStream(uri)?.use { it.write(bytes); true } ?: false
            if (!written) {
                contentResolver.delete(uri, null, null)
                toast("Could not save the 3D picture")
                return
            }
            val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            contentResolver.update(uri, done, null, null)
            lastUri = uri
            lastMime = "image/png"
            toast("3D model and annotations saved in Pictures/Nemo 🖼️")
        } catch (_: Exception) {
            toast("Could not save the 3D picture")
        }
    }

    private fun exportLast(kind: String, open: Boolean) {
        val o = lastO ?: return
        val q = lastQ
        toast(if (kind == "pdf") "Making your PDF... 📄" else "Making your picture... 🖼️")

        Thread {
            val r = try {
                if (kind == "pdf") Export.pdf(this, q, o) else Export.png(this, q, o)
            } catch (_: Exception) { null }

            h.post {
                if (r == null) {
                    toast("Could not save the file, vats (needs Android 10+)")
                    return@post
                }
                lastUri = r.first
                lastMime = r.second
                toast(if (kind == "pdf") "Saved in Downloads/Nemo 📄" else "Saved in Pictures/Nemo 🖼️")
                if (open) Export.open(this, r.first, r.second)
            }
        }.start()
    }

    private fun shareLast() {
        val u = lastUri
        if (u == null) { toast("Make the PDF or picture first, vats"); return }
        Export.share(this, u, lastMime)
    }

    // ---------- voice out ----------

    private fun vlang() =
        Cfg.get(this, "lang").let {
            if (it == "tanglish") "en-IN" else it
        }

    private fun initTts() {
        tts = TextToSpeech(this) { st ->
            if (st == TextToSpeech.SUCCESS) {
                ttsReady = true
                tts?.language = Locale.forLanguageTag(vlang())

                tts?.setOnUtteranceProgressListener(
                    object : UtteranceProgressListener() {
                        override fun onStart(id: String?) {
                            h.post {
                                paused = true
                                rec?.cancel()
                                setState(3)
                            }
                        }

                        override fun onDone(id: String?) {
                            h.post {
                                paused = false
                                setState(if (awake) 1 else 0)
                                again(300L)
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(id: String?) {
                            h.post {
                                paused = false
                                setState(0)
                                again(300L)
                            }
                        }
                    }
                )
            }
        }
    }

    private fun speak(t: String) {
        if (!ttsReady || t.isBlank() || Cfg.get(this, "sound") != "on") return

        tts?.language = Locale.forLanguageTag(vlang())
        tts?.setSpeechRate(Cfg.get(this, "vspeed").toFloatOrNull() ?: 1f)
        tts?.speak(
            nk(t).replace(Regex("[*#_`•]"), "").replace(Export.EMOJI, "").take(700),
            TextToSpeech.QUEUE_FLUSH,
            null,
            "nemo"
        )
    }

    // ---------- date and time ----------

    private val CLOCK = listOf(
        Regex("^(hey |hi |ok )?(nemo[, ]*)?(what('?s| is)?\\s+)?(the\\s+)?(current\\s+)?(date|time|day)(\\s+and\\s+(date|time|day))?(\\s+(is it|is it now|now|today|right now))?\\s*\\??$"),
        Regex("^(what\\s+)?(time|day|date)\\s+(is\\s+it|is\\s+today)(\\s+now)?\\s*\\??$"),
        Regex("^(what('?s| is)\\s+)?today('?s)?(\\s+(date|day))?\\s*\\??$")
    )

    private fun handleClock(text: String): Boolean {
        val t = text.lowercase().trim().replace(Regex("[.!]+$"), "")
        if (CLOCK.none { it.matches(t) }) return false

        val now = java.time.ZonedDateTime.now()
        val say = "It is " +
            now.format(
                java.time.format.DateTimeFormatter.ofPattern(
                    "h:mm a", Locale.ENGLISH
                )
            ) +
            " on " +
            now.format(
                java.time.format.DateTimeFormatter.ofPattern(
                    "EEEE, d MMMM yyyy", Locale.ENGLISH
                )
            ) + ", vats."

        render(text, JSONObject().put("say", say))
        speak(say)
        return true
    }

    // ---------- timers ----------

    private fun handleTimerCommand(text: String): Boolean {
        if (TimerParse.isStop(text)) {
            timer?.stop()
            timer = null
            toast("Timer stopped")
            return true
        }

        val ms = TimerParse.parse(text) ?: return false

        timer?.stop()
        hideBubble()

        val t = TimerOverlay(this, wm, Cfg.color(this)) {
            speak("Time is up, vats!")
        }

        timer = t

        t.start(
            ms,
            "Timer · " + TimerParse.pretty(ms) +
                " · ends " +
                java.text.SimpleDateFormat(
                    "h:mm a", Locale.ENGLISH
                ).format(java.util.Date(System.currentTimeMillis() + ms))
        )

        speak("Timer set for " + TimerParse.pretty(ms) + ", vats")
        return true
    }

    // ---------- beep control and tap-to-talk ----------

    private fun muteBeep(on: Boolean) {
        if (on == beepMuted) return

        try {
            for (
                st in intArrayOf(
                    AudioManager.STREAM_NOTIFICATION,
                    AudioManager.STREAM_SYSTEM
                )
            ) {
                am.adjustStreamVolume(
                    st,
                    if (on) AudioManager.ADJUST_MUTE
                    else AudioManager.ADJUST_UNMUTE,
                    0
                )
            }
            beepMuted = on
        } catch (_: Exception) {}
    }

    private fun talkOnce() {
        if (busy) return

        if (
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            toast("Allow the microphone in the Nemo app")
            return
        }

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast("Speech recognition is not available on this phone")
            return
        }

        tts?.stop()
        rec?.destroy()
        setState(1)

        rec = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(b: Bundle?) {}
                override fun onEvent(t: Int, b: Bundle?) {}

                override fun onError(e: Int) {
                    setState(0)
                    toast("I did not hear anything, vats")
                }

                override fun onResults(b: Bundle?) {
                    val t = b?.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION
                    )?.firstOrNull()?.trim().orEmpty()

                    setState(0)
                    if (t.isNotEmpty()) ask(t)
                }
            })
        }

        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, vlang())

        try {
            rec?.startListening(i)
        } catch (_: Exception) {
            setState(0)
        }
    }

    // ---------- wake word ----------

    private val WAKE = Regex(
        "(?<!\\p{L})(nemo|nimo|neemo|nemou|memo|namo|நீமோ|நெமோ|நிமோ|नीमो|निमो|नेमो)(?!\\p{L})[,.!?]?\\s*",
        RegexOption.IGNORE_CASE
    )

    private fun toggleVoice() {
        if (listening) {
            listening = false
            rec?.destroy()
            rec = null
            muteBeep(false)
            toast("Nemo voice off")
            return
        }

        if (
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            toast("Allow the microphone in the Nemo app")
            return
        }

        listening = true
        startRec()
        toast("Say \"Nemo...\"")
    }

    private fun startRec() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast("Speech recognition is not available on this phone")
            listening = false
            return
        }

        muteBeep(true)
        rec?.destroy()

        rec = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(b: Bundle?) {}
                override fun onEvent(t: Int, b: Bundle?) {}

                override fun onError(e: Int) {
                    if (
                        e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                    ) {
                        listening = false
                        return
                    }

                    again(
                        if (e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
                            1000L else 250L
                    )
                }

                override fun onResults(b: Bundle?) {
                    val t = b?.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION
                    )?.firstOrNull()?.trim().orEmpty()

                    if (t.isNotEmpty()) heard(t)
                    again(200L)
                }
            })
        }

        listenOnce()
    }

    private fun listenOnce() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, vlang())

        try {
            rec?.startListening(i)
        } catch (_: Exception) {}
    }

    private fun again(ms: Long) {
        h.postDelayed({
            if (listening && !paused) listenOnce()
        }, ms)
    }

    /** Wake-word reply: playful in chill mode, short and focused in study mode. */
    private fun greet(): String {
        val l = if (Cfg.get(this, "mode") == "study")
            listOf("Ready vats! Let's focus.", "Yes vats, go ahead.", "I'm with you vats, ask away!")
        else
            listOf("Heyyy vats! What's up?", "Yo! Nemo here, tell me boss!", "Haan vats, I'm all ears!", "Ayyy, you called? Say it vats!", "Reporting for fun duty, vats!")
        return l.random()
    }

    private fun heard(t: String) {
        if (busy) return

        val m = WAKE.find(t)

        if (m != null) {
            val rest = t.substring(
                min(t.length, m.range.last + 1)
            ).trim()

            tts?.stop()

            if (rest.length > 2) {
                awake = false
                ask(rest)
            } else {
                awake = true
                setState(1)

                speak(greet())

                h.postDelayed({
                    awake = false
                    if (!busy) setState(0)
                }, 9000)
            }
        } else if (awake && t.length > 2) {
            awake = false
            ask(t)
        }
    }
}



