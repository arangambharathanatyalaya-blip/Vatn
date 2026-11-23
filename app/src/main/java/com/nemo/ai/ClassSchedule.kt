
package com.nemo.ai

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ContextThemeWrapper
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * Nemo's Vedantu timetable reader.
 *
 * Uses the saved Vedantu login cookies.
 * Loads the schedule page and extracts its visible text.
 */
object ClassSchedule {

    const val URL =
        "https://www.vedantu.com/learning/course-details/69932478d0bf3364a8a71333?bundleEnrollmentId=69f997fae422e83322ccfcc8&activeTab=schedule"

    private const val CACHE_MS = 2 * 60 * 1000L
    private val I = RegexOption.IGNORE_CASE

    class Result(
        val text: String,
        val needsLogin: Boolean
    )

    class Page(
        val url: String,
        val text: String,
        val links: List<Pair<String, String>>,
        val login: Boolean
    )

    private val ASK = Regex(
        "\\b(class|classes|lecture|lectures|session|sessions|timetable|time table|batch)\\b",
        I
    )

    private val WHEN = Regex(
        "\\b(schedule|timing|timings|when|what time|next|today|today's|tomorrow|tomorrow's|tonight|upcoming|which|any)\\b",
        I
    )

    private val GRADE = Regex(
        "\\bclass\\s*(?:\\d{1,2}|xi|xii|x)\\b|\\b\\d{1,2}(?:th)?\\s*class\\b",
        I
    )

    private val SITE = Regex(
        "\\bvedantu\\b|\\bmy\\s+(?:homework|assignments?|worksheets?|tests?|test results?|recordings?|recorded classes|batch|courses?|attendance|doubts?|study material|notes|teachers?|classes|class|schedule|timetable|lectures?|performance|rank|marks|results?)\\b",
        I
    )

    private val LOGIN = Regex(
        "\\b(?:log ?in|sign ?in)\\b.*\\bvedantu\\b|\\bvedantu\\b.*\\b(?:log ?in|sign ?in)\\b",
        I
    )

    private val LINK = Regex(
        "https?://(?:[\\w-]+\\.)*vedantu\\.com[^\\s]*",
        I
    )

    fun wants(text: String): Boolean {
        val s = text.lowercase().trim()

        if (s.length > 160) return false
        if (SITE.containsMatchIn(s)) return true

        val g = s.replace(GRADE, " ")

        return ASK.containsMatchIn(g) &&
            WHEN.containsMatchIn(g)
    }

    fun wantsLogin(text: String): Boolean {
        return LOGIN.containsMatchIn(text.trim())
    }

    fun openLogin(ctx: Context) {
        try {
            ctx.startActivity(
                Intent(
                    ctx,
                    VedantuLoginActivity::class.java
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
        }
    }

    private fun looksLogin(
        text: String,
        url: String?
    ): Boolean {

        if (url?.contains("login", true) == true) {
            return true
        }

        if (text.length > 1500) return false

        val hasTime = Regex(
            "\\d{1,2}:\\d{2}\\s?(am|pm)?",
            I
        ).containsMatchIn(text)

        return !hasTime &&
            Regex(
                "\\b(log ?in|sign ?in|otp|enter (?:your )?(?:mobile|phone))\\b",
                I
            ).containsMatchIn(text)
    }

    private var generation = 0

    private val cache =
        HashMap<String, Pair<Long, Page>>()

    private val JS = """
        (function() {
            try {
                window.scrollTo(0, document.body.scrollHeight);
            } catch(e) {}

            var o = [];
            var s = {};

            document.querySelectorAll('a[href]').forEach(function(a) {
                var h = a.href.split('#')[0];

                if (
                    h.indexOf('vedantu.com') < 0 ||
                    s[h]
                ) return;

                var t = (
                    a.innerText ||
                    a.getAttribute('aria-label') ||
                    ''
                ).replace(/\s+/g, ' ').trim().slice(0, 60);

                if (!t) return;

                s[h] = 1;
                o.push([t, h]);
            });

            return JSON.stringify({
                t: document.body
                    ? document.body.innerText
                    : '',
                l: o.slice(0, 120)
            });
        })()
    """.trimIndent()

    /**
     * Call on the main thread.
     */
    private fun loadPage(
        wv: WebView,
        h: Handler,
        url: String,
        maxTries: Int,
        callback: (Page?) -> Unit
    ) {

        val cached = cache[url]

        if (
            cached != null &&
            System.currentTimeMillis() - cached.first < CACHE_MS
        ) {
            callback(cached.second)
            return
        }

        val myGeneration = ++generation

        wv.loadUrl(url)

        var lastText = ""
        var tries = 0

        val poll = object : Runnable {

            override fun run() {

                if (myGeneration != generation) {
                    return
                }

                try {

                    wv.evaluateJavascript(JS) { raw ->

                        if (myGeneration != generation) {
                            return@evaluateJavascript
                        }

                        var text = ""
                        val links =
                            ArrayList<Pair<String, String>>()

                        try {

                            val wrapped = JSONArray("[$raw]")
                            val jsonString =
                                wrapped.getString(0)

                            val json =
                                JSONObject(jsonString)

                            text = json.optString("t")
                                .replace(
                                    Regex("\\n{3,}"),
                                    "\n\n"
                                )
                                .trim()

                            val linkArray =
                                json.optJSONArray("l")

                            if (linkArray != null) {

                                for (
                                    i in 0 until linkArray.length()
                                ) {

                                    val entry =
                                        linkArray.optJSONArray(i)
                                            ?: continue

                                    if (entry.length() < 2) {
                                        continue
                                    }

                                    links.add(
                                        entry.optString(0) to
                                            entry.optString(1)
                                    )
                                }
                            }

                        } catch (_: Exception) {
                        }

                        tries++

                        val stable =
                            text.length > 300 &&
                                text == lastText

                        lastText = text

                        val login =
                            tries >= 3 &&
                                looksLogin(text, wv.url)

                        when {

                            login -> {
                                callback(
                                    Page(
                                        url,
                                        text,
                                        links,
                                        true
                                    )
                                )
                            }

                            stable -> {

                                val page = Page(
                                    url,
                                    text,
                                    links,
                                    false
                                )

                                cache[url] =
                                    System.currentTimeMillis() to page

                                callback(page)
                            }

                            tries >= maxTries -> {

                                callback(
                                    if (text.length > 100) {
                                        Page(
                                            url,
                                            text,
                                            links,
                                            false
                                        )
                                    } else {
                                        null
                                    }
                                )
                            }

                            else -> {
                                h.postDelayed(this, 1500)
                            }
                        }
                    }

                } catch (_: Exception) {
                    callback(null)
                }
            }
        }

        h.postDelayed(poll, 3000)
    }

    /**
     * Reads the Vedantu schedule page.
     *
     * The callback is always returned on the main thread.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun loadSchedule(
        ctx: Context,
        done: (Result?) -> Unit
    ) {

        val handler = Handler(Looper.getMainLooper())

        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post {
                loadSchedule(ctx, done)
            }
            return
        }

        val themedContext = ContextThemeWrapper(
            ctx,
            android.R.style.Theme_Material_Light_NoActionBar
        )

        val webView = try {
            WebView(themedContext)
        } catch (_: Exception) {
            done(null)
            return
        }

        try {

            webView.settings.javaScriptEnabled = true
            webView.settings.domStorageEnabled = true
            webView.settings.loadsImagesAutomatically = false
            webView.settings.blockNetworkImage = true

            CookieManager.getInstance().setAcceptCookie(true)

            CookieManager.getInstance()
                .setAcceptThirdPartyCookies(webView, true)

            webView.webViewClient = WebViewClient()

            loadPage(
                webView,
                handler,
                URL,
                20
            ) { page ->

                val result = try {

                    if (page == null) {
                        null
                    } else {
                        Result(
                            page.text,
                            page.login
                        )
                    }

                } catch (_: Exception) {
                    null
                }

                try {
                    webView.stopLoading()
                    webView.destroy()
                } catch (_: Exception) {
                }

                done(result)
            }

        } catch (_: Exception) {

            try {
                webView.destroy()
            } catch (_: Exception) {
            }

            done(null)
        }
    }

    /**
     * Loads Vedantu pages relevant to a user's question.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun load(
        ctx: Context,
        question: String,
        done: (Result?) -> Unit
    ) {

        val handler = Handler(Looper.getMainLooper())

        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post {
                load(ctx, question, done)
            }
            return
        }

        val themedContext = ContextThemeWrapper(
            ctx,
            android.R.style.Theme_Material_Light_NoActionBar
        )

        val webView = try {
            WebView(themedContext)
        } catch (_: Exception) {
            done(null)
            return
        }

        var closed = false

        fun finish(result: Result?) {

            if (closed) return

            closed = true
            generation++

            try {
                webView.stopLoading()
                webView.destroy()
            } catch (_: Exception) {
            }

            done(result)
        }

        try {

            webView.settings.javaScriptEnabled = true
            webView.settings.domStorageEnabled = true
            webView.settings.loadsImagesAutomatically = false
            webView.settings.blockNetworkImage = true

            CookieManager.getInstance().setAcceptCookie(true)

            CookieManager.getInstance()
                .setAcceptThirdPartyCookies(webView, true)

            webView.webViewClient = WebViewClient()

        } catch (_: Exception) {
            finish(null)
            return
        }

        val pages = ArrayList<Page>()

        fun combine(): String {

            return pages.joinToString("\n\n") {
                "=== PAGE: ${it.url} ===\n" +
                    it.text.take(4000)
            }.take(10000)
        }

        fun next(urls: Iterator<String>) {

            if (
                !urls.hasNext() ||
                pages.size >= 4
            ) {
                finish(
                    Result(
                        combine(),
                        false
                    )
                )
                return
            }

            loadPage(
                webView,
                handler,
                urls.next(),
                12
            ) { page ->

                if (page != null && !page.login) {
                    pages.add(page)
                }

                next(urls)
            }
        }

        val direct = LINK.find(question)
            ?.value
            ?.trimEnd('.', ',', ')', '?', '!')

        loadPage(
            webView,
            handler,
            direct ?: URL,
            20
        ) { firstPage ->

            when {

                firstPage == null -> {
                    finish(null)
                }

                firstPage.login -> {
                    finish(
                        Result(
                            firstPage.text,
                            true
                        )
                    )
                }

                else -> {

                    pages.add(firstPage)

                    if (direct != null) {

                        finish(
                            Result(
                                combine(),
                                false
                            )
                        )

                    } else {

                        Thread {

                            val urls = try {
                                Brain.pickLinks(
                                    ctx.applicationContext,
                                    question,
                                    firstPage.text,
                                    firstPage.links
                                )
                            } catch (_: Exception) {
                                emptyList()
                            }

                            handler.post {
                                if (!closed) {
                                    next(urls.iterator())
                                }
                            }

                        }.start()
                    }
                }
            }
        }
    }
}

/**
 * Opens Vedantu so the student can log in.
 * The WebView cookies are reused by Nemo.
 */
class VedantuLoginActivity : Activity() {

    private var webView: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = FrameLayout(this)

        val wv = WebView(this)
        webView = wv

        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true

        CookieManager.getInstance().setAcceptCookie(true)

        CookieManager.getInstance()
            .setAcceptThirdPartyCookies(wv, true)

        wv.webViewClient = WebViewClient()
        wv.loadUrl(ClassSchedule.URL)

        root.addView(
            wv,
            FrameLayout.LayoutParams(
                -1,
                -1
            )
        )

        val button = Button(this).apply {

            text = "Done ✅ I'm logged in"

            setOnClickListener {
                CookieManager.getInstance().flush()
                finish()
            }
        }

        root.addView(
            button,
            FrameLayout.LayoutParams(
                -2,
                -2,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = 96
            }
        )

        setContentView(root)
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onDestroy() {
        try {
            webView?.stopLoading()
            webView?.destroy()
        } catch (_: Exception) {
        }

        webView = null
        super.onDestroy()
    }
}
