package com.nemo.ai

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import org.json.JSONArray

/** Reads the Vedantu class-schedule page (using your saved login) so Nemo can answer "when is my next class?". */
object ClassSchedule {
    const val URL = "https://www.vedantu.com/learning/course-details/69932478d0bf3364a8a71333?bundleEnrollmentId=69f997fae422e83322ccfcc8&activeTab=schedule"
    private const val CACHE_MS = 5 * 60 * 1000L
    private val I = RegexOption.IGNORE_CASE

    class Result(val text: String, val needsLogin: Boolean)

    private val ASK = Regex("\\b(class|classes|lecture|lectures|session|sessions|timetable|time table|batch|vedantu)\\b", I)
    private val WHEN = Regex("\\b(schedule|timing|timings|when|what time|next|today|today's|tomorrow|tomorrow's|tonight|upcoming|timetable|time table|which|any)\\b", I)
    private val GRADE = Regex("\\bclass\\s*(?:\\d{1,2}|xi|xii|x)\\b|\\b\\d{1,2}(?:th)?\\s*class\\b", I)
    private val LOGIN = Regex("\\b(?:log ?in|login to vedantu|vedantu log ?in)\\b.*\\bvedantu\\b|\\bvedantu\\b.*\\blog ?in\\b", I)

    /** "what's my class schedule", "when is my next class", "any class tomorrow" ... */
    fun wants(text: String): Boolean {
        val s = text.lowercase().trim().replace(GRADE, " ")
        return s.length < 120 && ASK.containsMatchIn(s) && WHEN.containsMatchIn(s)
    }

    /** "login to vedantu" */
    fun wantsLogin(text: String) = LOGIN.containsMatchIn(text.trim())

    fun openLogin(ctx: Context) {
        try { ctx.startActivity(Intent(ctx, VedantuLoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }

    private fun looksLogin(t: String, url: String?): Boolean {
        if (url?.contains("login", true) == true) return true
        val hasTime = Regex("\\d{1,2}:\\d{2}\\s?(am|pm)?", I).containsMatchIn(t)
        return !hasTime && Regex("\\b(log ?in|sign ?in|otp|enter (?:your )?(?:mobile|phone))\\b", I).containsMatchIn(t)
    }

    /** Call on the main thread. [done] is called on the main thread with the page text (or null on failure). */
    @SuppressLint("SetJavaScriptEnabled")
    fun load(ctx: Context, done: (Result?) -> Unit) {
        val app = ctx.applicationContext
        val p = Cfg.p(app)
        val cached = p.getString("cls_txt", "").orEmpty()
        if (cached.isNotBlank() && System.currentTimeMillis() - p.getLong("cls_time", 0L) < CACHE_MS) {
            done(Result(cached, false)); return
        }
        val h = Handler(Looper.getMainLooper())
        val wv = WebView(app)
        var finished = false
        fun finish(r: Result?) {
            if (finished) return
            finished = true
            try { wv.stopLoading(); wv.destroy() } catch (_: Exception) {}
            done(r)
        }
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        wv.webViewClient = WebViewClient()
        wv.loadUrl(URL)

        var last = ""
        var tries = 0
        val poll = object : Runnable {
            override fun run() {
                if (finished) return
                wv.evaluateJavascript("(function(){return document.body ? document.body.innerText : ''})()") { raw ->
                    var txt = try { JSONArray("[$raw]").getString(0) } catch (e: Exception) { "" }
                    if (txt == "null") txt = ""
                    txt = txt.replace(Regex("\\n{3,}"), "\n\n").trim()
                    tries++
                    val stable = txt.length > 300 && txt == last
                    last = txt
                    when {
                        tries >= 3 && looksLogin(txt, wv.url) -> finish(Result(txt, true))
                        stable -> {
                            p.edit().putString("cls_txt", txt).putLong("cls_time", System.currentTimeMillis()).apply()
                            finish(Result(txt, false))
                        }
                        tries >= 14 -> finish(if (txt.length > 100) Result(txt, false) else null)
                        else -> h.postDelayed(this, 1500)
                    }
                }
            }
        }
        h.postDelayed(poll, 3000)
    }
}

/** Opens the Vedantu page once so you can log in. The login is saved and reused by Nemo. */
class VedantuLoginActivity : Activity() {
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = FrameLayout(this)
        val wv = WebView(this)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        wv.webViewClient = WebViewClient()
        wv.loadUrl(ClassSchedule.URL)
        root.addView(wv, FrameLayout.LayoutParams(-1, -1))
        val btn = Button(this).apply {
            text = "Done ✅ I'm logged in"
            setOnClickListener {
                CookieManager.getInstance().flush()
                Cfg.p(this@VedantuLoginActivity).edit().remove("cls_time").apply()
                finish()
            }
        }
        root.addView(btn, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = 96 })
        setContentView(root)
    }

    override fun onPause() { CookieManager.getInstance().flush(); super.onPause() }
}
