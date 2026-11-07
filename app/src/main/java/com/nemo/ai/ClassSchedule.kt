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
import org.json.JSONObject

/**
 * Lets Nemo browse the WHOLE Vedantu website with your saved login.
 * Flow: open your course page -> collect every vedantu.com link on it -> the AI picks the pages that
 * hold the answer -> open them -> Nemo answers from all that text.
 * You can also paste any vedantu.com link in your question and Nemo opens it directly.
 */
object ClassSchedule {
    const val URL = "https://www.vedantu.com/learning/course-details/69932478d0bf3364a8a71333?bundleEnrollmentId=69f997fae422e83322ccfcc8&activeTab=schedule"
    private const val CACHE_MS = 5 * 60 * 1000L
    private val I = RegexOption.IGNORE_CASE

    class Result(val text: String, val needsLogin: Boolean)
    class Page(val url: String, val text: String, val links: List<Pair<String, String>>, val login: Boolean)

    // ---------- what counts as a Vedantu question ----------
    private val ASK = Regex("\\b(class|classes|lecture|lectures|session|sessions|timetable|time table|batch)\\b", I)
    private val WHEN = Regex("\\b(schedule|timing|timings|when|what time|next|today|today's|tomorrow|tomorrow's|tonight|upcoming|which|any)\\b", I)
    private val GRADE = Regex("\\bclass\\s*(?:\\d{1,2}|xi|xii|x)\\b|\\b\\d{1,2}(?:th)?\\s*class\\b", I)
    private val SITE = Regex("\\bvedantu\\b|\\bmy\\s+(?:homework|assignments?|worksheets?|tests?|test results?|recordings?|recorded classes|batch|courses?|attendance|doubts?|study material|notes|teachers?|classes|class|schedule|timetable|lectures?|performance|rank|marks|results?)\\b", I)
    private val LOGIN = Regex("\\b(?:log ?in|sign ?in)\\b.*\\bvedantu\\b|\\bvedantu\\b.*\\b(?:log ?in|sign ?in)\\b", I)
    private val LINK = Regex("https?://(?:[\\w-]+\\.)*vedantu\\.com[^\\s]*", I)

    fun wants(text: String): Boolean {
        val s = text.lowercase().trim()
        if (s.length > 160) return false
        if (SITE.containsMatchIn(s)) return true
        val g = s.replace(GRADE, " ")
        return ASK.containsMatchIn(g) && WHEN.containsMatchIn(g)
    }

    fun wantsLogin(text: String) = LOGIN.containsMatchIn(text.trim())

    fun openLogin(ctx: Context) {
        try { ctx.startActivity(Intent(ctx, VedantuLoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }

    private fun looksLogin(t: String, url: String?): Boolean {
        if (url?.contains("login", true) == true) return true
        if (t.length > 1500) return false
        val hasTime = Regex("\\d{1,2}:\\d{2}\\s?(am|pm)?", I).containsMatchIn(t)
        return !hasTime && Regex("\\b(log ?in|sign ?in|otp|enter (?:your )?(?:mobile|phone))\\b", I).containsMatchIn(t)
    }

    // ---------- page loading (main thread) ----------
    private var gen = 0
    private val cache = HashMap<String, Pair<Long, Page>>()

    private val JS = """(function(){try{window.scrollTo(0,document.body.scrollHeight)}catch(e){}var o=[],s={};document.querySelectorAll('a[href]').forEach(function(a){var h=a.href.split('#')[0];if(h.indexOf('vedantu.com')<0||s[h])return;var t=(a.innerText||a.getAttribute('aria-label')||'').replace(/\s+/g,' ').trim().slice(0,60);if(!t)return;s[h]=1;o.push([t,h])});return JSON.stringify({t:document.body?document.body.innerText:'',l:o.slice(0,120)})})()"""

    private fun loadPage(wv: WebView, h: Handler, url: String, maxTries: Int, cb: (Page?) -> Unit) {
        cache[url]?.let { if (System.currentTimeMillis() - it.first < CACHE_MS) { cb(it.second); return } }
        val my = ++gen
        wv.loadUrl(url)
        var last = ""
        var tries = 0
        val poll = object : Runnable {
            override fun run() {
                if (my != gen) return
                wv.evaluateJavascript(JS) { raw ->
                    if (my != gen) return@evaluateJavascript
                    var txt = ""
                    val links = ArrayList<Pair<String, String>>()
                    try {
                        val j = JSONObject(JSONArray("[$raw]").getString(0))
                        txt = j.optString("t").replace(Regex("\\n{3,}"), "\n\n").trim()
                        val l = j.optJSONArray("l")
                        if (l != null) for (i in 0 until l.length()) { val e = l.getJSONArray(i); links.add(e.getString(0) to e.getString(1)) }
                    } catch (_: Exception) {}
                    tries++
                    val stable = txt.length > 300 && txt == last
                    last = txt
                    val login = tries >= 3 && looksLogin(txt, wv.url)
                    when {
                        login -> cb(Page(url, txt, links, true))
                        stable -> {
                            val pg = Page(url, txt, links, false)
                            cache[url] = System.currentTimeMillis() to pg
                            cb(pg)
                        }
                        tries >= maxTries -> cb(if (txt.length > 100) Page(url, txt, links, false) else null)
                        else -> h.postDelayed(this, 1500)
                    }
                }
            }
        }
        h.postDelayed(poll, 3000)
    }

    /** Loads only the schedule page (for the morning brief and class reminders). Call on the main thread. */
    @SuppressLint("SetJavaScriptEnabled")
    fun loadSchedule(ctx: Context, done: (Result?) -> Unit) {
        val h = Handler(Looper.getMainLooper())
        val wv = WebView(ctx.applicationContext)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        wv.webViewClient = WebViewClient()
        loadPage(wv, h, URL, 14) { p ->
            try { wv.stopLoading(); wv.destroy() } catch (_: Exception) {}
            done(if (p == null) null else Result(p.text, p.login))
        }
    }

    /** Call on the main thread. [done] runs on the main thread: null = could not load, Result.needsLogin = log in first. */
    @SuppressLint("SetJavaScriptEnabled")
    fun load(ctx: Context, question: String, done: (Result?) -> Unit) {
        val app = ctx.applicationContext
        val h = Handler(Looper.getMainLooper())
        val wv = WebView(app)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        wv.webViewClient = WebViewClient()

        var closed = false
        fun finish(r: Result?) {
            if (closed) return
            closed = true
            gen++
            try { wv.stopLoading(); wv.destroy() } catch (_: Exception) {}
            done(r)
        }

        val pages = ArrayList<Page>()
        fun combine(): String = pages.joinToString("\n\n") { "=== PAGE: ${it.url} ===\n" + it.text.take(4000) }.take(10000)

        fun next(it: Iterator<String>) {
            if (!it.hasNext() || pages.size >= 4) { finish(Result(combine(), false)); return }
            loadPage(wv, h, it.next(), 10) { p ->
                if (p != null && !p.login) pages.add(p)
                next(it)
            }
        }

        val direct = LINK.find(question)?.value?.trimEnd('.', ',', ')', '?', '!')
        loadPage(wv, h, direct ?: URL, 14) { p1 ->
            when {
                p1 == null -> finish(null)
                p1.login -> finish(Result(p1.text, true))
                else -> {
                    pages.add(p1)
                    if (direct != null) { finish(Result(combine(), false)) }
                    else Thread {
                        val urls = Brain.pickLinks(app, question, p1.text, p1.links)
                        h.post { next(urls.iterator()) }
                    }.start()
                }
            }
        }
    }
}

/** Opens Vedantu once so you can log in. The login is saved and reused by Nemo for every Vedantu page. */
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
                finish()
            }
        }
        root.addView(btn, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = 96 })
        setContentView(root)
    }

    override fun onPause() { CookieManager.getInstance().flush(); super.onPause() }
}
