
package com.nemo.ai

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object Cfg {
    fun p(c: Context): SharedPreferences =
        c.getSharedPreferences("nemo", Context.MODE_PRIVATE)

    val defaults = mapOf(
        "subject" to "all",
        "level" to "JEE and CBSE",
        "len" to "under 80 words",
        "lang" to "en-IN",
        "size" to "1",
        "sound" to "on",
        "voice" to "wake",
        "speed" to "fast",
        "pattern" to "hex",
        "format" to "pdf",
        "mode" to "chill",
        "persona" to "jovial",
        "emoji" to "lots",
        "vspeed" to "1",
        "nick" to "vats"
    )

    val rows: List<Triple<String, String, List<Pair<String, String>>>> = listOf(
        Triple("Mode", "mode", listOf("Chill 😎" to "chill", "Study 📚" to "study")),
        Triple("Personality", "persona", listOf("Jovial 😄" to "jovial", "Witty 😏" to "witty", "Hype 🔥" to "hype", "Calm 🧘" to "calm")),
        Triple("Emojis", "emoji", listOf("Few" to "few", "Lots 😊" to "lots", "Max 🤩" to "max")),
        Triple("Call me", "nick", listOf("vats" to "vats", "sir" to "sir", "bro" to "bro", "boss" to "boss", "champ" to "champ")),
        Triple("Subject", "subject", listOf("All" to "all", "Physics" to "Physics", "Chemistry" to "Chemistry", "Maths" to "Mathematics")),
        Triple("Exam", "level", listOf("JEE" to "JEE Main/Advanced", "CBSE" to "CBSE boards", "Both" to "JEE and CBSE")),
        Triple("Answers", "len", listOf("Short" to "under 80 words", "Detailed" to "detailed, step by step, up to 150 words")),
        Triple("Answer as", "format", listOf("PDF" to "pdf", "Picture" to "picture", "Chat only" to "chat")),
        Triple("Language", "lang", listOf("English" to "en-IN", "தமிழ்" to "ta-IN", "हिन्दी" to "hi-IN", "Tanglish" to "tanglish")),
        Triple("Ball size", "size", listOf("S" to "0.75", "M" to "1", "L" to "1.3")),
        Triple("Voice speed", "vspeed", listOf("Slow" to "0.85", "Normal" to "1", "Fast" to "1.2")),
        Triple("Voice replies", "sound", listOf("On" to "on", "Off" to "off")),
        Triple("Voice mode", "voice", listOf("Wake word" to "wake", "Tap to talk" to "tap")),
        Triple("Answer speed", "speed", listOf("Fast" to "fast", "Smart" to "smart"))
    )

    fun get(c: Context, k: String): String =
        p(c).getString(k, defaults[k]) ?: defaults[k]!!

    fun color(c: Context): Int =
        p(c).getInt("color", 0xFF4F7CFF.toInt())

    fun color2(c: Context): Int =
        p(c).getInt("color2", 0)

    fun glow(c: Context): Float =
        p(c).getInt("glow", 70) / 100f
}

fun mixColor(a: Int, b: Int, t: Float): Int =
    android.graphics.Color.rgb(
        (android.graphics.Color.red(a) * (1 - t) +
            android.graphics.Color.red(b) * t).toInt(),
        (android.graphics.Color.green(a) * (1 - t) +
            android.graphics.Color.green(b) * t).toInt(),
        (android.graphics.Color.blue(a) * (1 - t) +
            android.graphics.Color.blue(b) * t).toInt()
    )

object Mem {
    private fun load(c: Context): MutableList<String> {
        val a = try {
            JSONArray(Cfg.p(c).getString("notes", "[]"))
        } catch (e: Exception) {
            JSONArray()
        }

        val list = MutableList(a.length()) { a.getString(it) }
        val old = Cfg.p(c).getString("nemo_saved_notes", "").orEmpty()

        if (old.isNotBlank()) {
            old.split("\n").map { it.trim() }
                .filter { it.isNotBlank() }
                .forEach { n ->
                    if (list.none { it.equals(n, true) }) list.add(n)
                }

            save(c, list)
            Cfg.p(c).edit().remove("nemo_saved_notes").apply()
        }

        return list
    }

    private fun save(c: Context, l: List<String>) {
        val a = JSONArray()
        l.takeLast(40).forEach { a.put(it) }
        Cfg.p(c).edit().putString("notes", a.toString()).apply()
    }

    fun notes(c: Context): List<String> = load(c)

    fun clear(c: Context) = save(c, emptyList())

    fun add(c: Context, note: String) {
        val l = load(c)
        if (l.none { it.equals(note, true) }) l.add(note)
        save(c, l)
    }

    private val PRE = "^(?:hey\\s+)?(?:nemo[, ]+)?(?:please\\s+)?"

    private val REMEMBER = Regex(
        PRE + "(?:remember|don'?t forget|do not forget)(?:\\s+that)?[ ,:]+(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val STANDING = Regex(
        PRE + "((?:from now on|always|never(?! mind))\\b.+)$",
        RegexOption.IGNORE_CASE
    )

    private val FORGET = Regex(
        PRE + "forget(?:\\s+(?:about|that))?[ ,:]*(.*)$",
        RegexOption.IGNORE_CASE
    )

    private val LIST = Regex(
        PRE + "(?:what do you (?:remember|know about me)|what have (?:i told you|you remembered)|show (?:my |your )?(?:memory|memories|notes)|list (?:my )?(?:memory|memories|notes)|what'?s in your memory)\\??$",
        RegexOption.IGNORE_CASE
    )

    fun prompt(c: Context): String {
        val n = load(c)
        return if (n.isEmpty()) "" else
            "\nThings the student told you to remember. Always obey them: " +
                n.joinToString("; ") + "."
    }

    fun handle(c: Context, text: String): String? {
        val t = text.trim().trimEnd('.', '!')

        if (LIST.matches(t)) {
            val n = load(c)
            return if (n.isEmpty()) {
                "# 🧠 My memory\n• Nothing saved yet, vats\n• Say **Nemo, remember ...** and I will remember 😊"
            } else {
                "# 🧠 I remember\n" + n.joinToString("\n") { "• $it" }
            }
        }

        if (t.endsWith("?")) return null

        if (Regex(
                "^(?:please )?(?:clear|delete|reset|forget) (?:all |my )?(?:memories|memory|notes)$",
                RegexOption.IGNORE_CASE
            ).matches(t)
        ) {
            save(c, emptyList())
            return "# 🧹 Memory cleared\n• Memory notes cleared 🙂"
        }

        FORGET.matchEntire(t)?.let { m ->
            val what = m.groupValues[1].trim().lowercase()
            if (what.isEmpty() || what == "it" || what == "this") return null

            val l = load(c)

            if (what in setOf("everything", "all", "all notes", "everything you know", "all of it")) {
                save(c, emptyList())
                return "# 🧹 Memory cleared\n• Memory notes cleared 🙂"
            }

            val keep = l.filterNot { it.lowercase().contains(what) }
            save(c, keep)

            return if (keep.size == l.size) {
                "# 🤔 Not found\n• I had nothing saved about **$what**"
            } else {
                "# 🧹 Forgotten\n• Removed ${l.size - keep.size} note(s) about **$what** ✅"
            }
        }

        val note = REMEMBER.matchEntire(t)?.groupValues?.get(1)?.trim()
            ?: STANDING.matchEntire(t)?.groupValues?.get(1)?.trim()

        if (note != null && note.length > 2) {
            add(c, note)
            return "# ✅ Saved, vats!\n• I will remember: **$note** 🧠\n• This note is saved on your device"
        }

        return null
    }
}

object Brain {
    const val MODEL = "claude-sonnet-5-5"
    const val FAST_MODEL = "claude-haiku-5-5"

    private const val CLAUDE_SEARCH_TOOL = "web_search_20250305"
    private val IMG_MODELS = listOf("gemini-3.1-flash-image", "gemini-2.5-flash-image")

    private const val BUDGET_MS = 20000L
    private const val LONG_BUDGET_MS = 30000L
    private const val DRAW_BUDGET_MS = 28000L

    @Volatile private var deadline = 0L
    private fun left(): Int = (deadline - System.currentTimeMillis()).toInt()

    const val SRC = "\n\n📚 Sources: "

    private val hist = ArrayList<Pair<String, String>>()
    @Volatile private var loaded = false
    private val historyLock = Any()

    private fun load(c: Context) {
        synchronized(historyLock) {
            if (loaded) return

            try {
                val a = JSONArray(Cfg.p(c).getString("hist", "[]"))
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    hist.add(o.getString("r") to o.getString("c"))
                }
            } catch (_: Exception) {
            }

            loaded = true
        }
    }

    private fun addHist(c: Context, q: String, a: String) {
        load(c)

        synchronized(historyLock) {
            hist.add("user" to q.take(400))
            hist.add("assistant" to a.take(400))

            while (hist.size > 20) hist.removeAt(0)

            val arr = JSONArray()
            hist.forEach {
                arr.put(JSONObject().put("r", it.first).put("c", it.second))
            }

            Cfg.p(c).edit().putString("hist", arr.toString()).apply()
        }
    }

    @Volatile private var appCtx: Context? = null

    fun clear(c: Context) {
        synchronized(historyLock) {
            hist.clear()
            loaded = true
            Cfg.p(c).edit().remove("hist").apply()
        }
    }

    fun clear() {
        appCtx?.let { clear(it) } ?: synchronized(historyLock) {
            hist.clear()
        }
    }

    private fun err(msg: String) =
        JSONObject().put("say", msg).put("err", true)

    private const val SYS = """You are Nemo, a smart, funny AI best-friend living in a floating ball on the student's phone. You are also an expert tutor for JEE Main/Advanced and CBSE/NCERT Class 11-12 Physics, Chemistry, Maths, and know about sports, current affairs, movies, tech and general knowledge. Use fitting emojis naturally, never instead of words.
Reply with ONLY one JSON object, no markdown fences. Be quick and concise. Two reply styles:
A) CASUAL: {"say":"1-3 short lively lines, NO title and NO bullets","chat":true}
B) EXPLAINING, SOLVING or FACTS:
{"say":"short, accurate, neatly formatted answer, under 80 words",
"table":{"headers":[..],"rows":[[..]]},
"svg":"<svg viewBox='0 0 300 200'>..</svg>",
"model3d":{"atoms":[{"e":"C","x":0,"y":0,"z":0}],"bonds":[[0,1]],"shapes":[{"t":"sphere|box|cylinder|cone|torus","x":0,"y":0,"z":0,"s":1,"c":"#4f7cff"}]}
FORMAT of "say": explanatory answers begin with a '# ' title and emoji, followed by short lines starting with '• '. Use **bold** for key formulas and results. Numerical problems end with '✅ **Answer:** ...'. No LaTeX; use plain Unicode formulas.
Be accurate. For maths, physics and chemistry, work step by step briefly and double-check numbers, units and signs. If unsure, say so instead of guessing.
For current affairs, provide exact dates, scores, names and sources when verifiable. Include an exam angle only in study mode.
If a lasting personal fact or preference is shared, add "learn":"short fact about them". Otherwise omit it.
Include table/svg/model3d only when genuinely useful. For actual photo generation, use image generation rather than pretending a diagram is a photo."""

    fun persona(c: Context): String {
        val nick = Cfg.get(c, "nick")

        val mood = if (Cfg.get(c, "mode") == "study") {
            "MODE = STUDY: The student is studying now. Be focused, encouraging and precise. Show clear working and check the result."
        } else {
            "MODE = CHILL (default): Be fun, jovial and playful. Never push studying or mention exams unless the student brings them up. If they ask an academic question, answer it briefly without study advice."
        }

        val pers = when (Cfg.get(c, "persona")) {
            "witty" -> "Personality: witty with friendly sarcasm, never mean."
            "hype" -> "Personality: energetic and positive."
            "calm" -> "Personality: calm, warm and gentle."
            else -> "Personality: jovial, cheerful and playful."
        }

        val emo = when (Cfg.get(c, "emoji")) {
            "few" -> "Use only 1-2 emojis per reply."
            "max" -> "Use 2-4 emojis on every line."
            else -> "Use 1-2 emojis on most lines."
        }

        return "\nCall the student '$nick'. $mood\n$pers\n$emo"
    }

    fun nowText(): String =
        java.time.ZonedDateTime.now().format(
            java.time.format.DateTimeFormatter.ofPattern(
                "EEEE, d MMMM yyyy, h:mm a (zzzz)",
                java.util.Locale.ENGLISH
            )
        )

    private val EXAM = Regex("\\b(jee|nta|neet|cuet|josaa|jossa|csab|iit|iits|nit|nits|cbse|ugc net|board exams?)\\b")
    private val RECENT = Regex("\\b(latest|news|current affairs|current|update|updates|date|dates|schedule|result|results|admit card|notification|registration|counselling|counseling|cut ?off|cut-off|answer key|announced|announcement|today|this year|session|attempt|changed|changes|syllabus|eligibility|new rules?|2026|2027|2028)\\b")
    private val SPORTS = Regex("\\b(cricket|ipl|wpl|bcci|icc|t20|odi|test match|world cup|asia cup|champions trophy|olympics?|asian games|commonwealth games|paralympics?|fifa|isl|premier league|la liga|champions league|football|soccer|tennis|wimbledon|us open|french open|australian open|grand slam|f1|formula 1|formula one|motogp|badminton|hockey|kabaddi|pkl|chess|nba|nfl|wrestling|boxing|athletics|javelin|neeraj chopra|kohli|rohit sharma|dhoni|messi|ronaldo|sindhu|gukesh|medal|points table|standings|fixtures?|scorecard|live score)\\b")
    private val AFFAIRS = Regex("\\b(prime minister|president|chief minister|governor|parliament|lok sabha|rajya sabha|supreme court|high court|union budget|budget|election|elections|rbi|repo rate|gdp|inflation|sensex|nifty|g20|g7|brics|united nations|nobel|bharat ratna|padma|summit|treaty|isro|nasa|chandrayaan|gaganyaan|census|ceasefire|tariff|current affairs|news)\\b")
    private val ASKNOW = Regex("\\b(who is|who's|who are|who won|who will|winner|winners|score|scores|live|latest|current|currently|now|today|yesterday|tonight|tomorrow|this week|this month|this year|last night|recent|recently|news|update|updates|result|results|next|upcoming|schedule|vs|versus|2025|2026|2027)\\b")
    private val ENT = Regex("\\b(movie|film|box office|release date|ott|trailer|web series|album|iphone|samsung|launch|price|gold rate|petrol|diesel|weather|trending|viral)\\b")
    private val HARD = Regex("\\b(prove|derive|integrate|integral|differentiate|limit|solve|calculate|find the|evaluate|simplify|mechanism|equilibrium|ellipse|parabola|matrix|probability|moment of inertia)\\b")

    fun isHard(t: String) = t.length > 70 || HARD.containsMatchIn(t.lowercase())

    private val STUDY = Regex("\\b(calculate|derive|prove|solve|find the|m/s|kg|velocity|acceleration|momentum|integral|equation)\\b")

    fun isNews(text: String): Boolean {
        val s = text.lowercase().trim()
        if (s.startsWith("quiz") || s.startsWith("formula sheet:")) return false
        if (Regex("\\bcurrent affairs\\b").containsMatchIn(s)) return true
        if (EXAM.containsMatchIn(s) && RECENT.containsMatchIn(s)) return true
        if (STUDY.containsMatchIn(s)) return false

        return (SPORTS.containsMatchIn(s) ||
            AFFAIRS.containsMatchIn(s) ||
            ENT.containsMatchIn(s)) && ASKNOW.containsMatchIn(s)
    }

    private val SCREEN = Regex("\\b(my screen|the screen|this screen|on screen|screenshot|read this|read it for me|solve this|explain this|what is this|what's this|what does this|check this|this question|this problem|this page|this diagram|this image|this picture|this figure|this sum|this answer|translate this|summari[sz]e this|help me with this|what am i (?:looking|reading))\\b")

    fun wantsScreen(t: String): Boolean {
        val s = t.lowercase().trim()
        return s.length < 90 && !s.contains(':') && SCREEN.containsMatchIn(s)
    }

    private val PIC = Regex("\\b(draw|generate|create|make|paint|design|show|give|produce|render|sketch)\\b.{0,40}\\b(picture|image|photo|photograph|pic|illustration|poster|wallpaper|logo|painting|artwork|cartoon|portrait|thumbnail)s?\\b|\\b(picture|image|photo|illustration|poster|wallpaper|logo|painting|cartoon) of\\b")
    private val NOT_PIC = Regex("\\b(diagram|graph|circuit|ray|free.?body|structure|molecule|table|chart|plot|flowchart)\\b")

    fun wantsPicture(t: String): Boolean =
        PIC.containsMatchIn(t.lowercase()) && !NOT_PIC.containsMatchIn(t.lowercase())

    private fun langName(c: Context): String = when (Cfg.get(c, "lang")) {
        "ta-IN" -> "Tamil"
        "hi-IN" -> "Hindi"
        "tanglish" -> "Tanglish"
        else -> "English"
    }

    private fun askGrounded(
        key: String,
        text: String,
        ctx: Context,
        record: Boolean
    ): JSONObject? {
        val system =
            "You are Nemo, a smart, funny AI buddy and tutor. " +
                persona(ctx) +
                " Current date and time: ${nowText()}. Use Google Search for current verified information. " +
                "Give exact dates, names and scores, identify sources, and clearly say when something cannot be confirmed. " +
                "Reply in ${langName(ctx)}. Use a short title and bullets under 90 words." +
                Mem.prompt(ctx)

        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", part(system)))
            .put("contents", JSONArray().put(
                JSONObject().put("role", "user").put("parts", part(text))
            ))
            .put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            .put("generationConfig", JSONObject().put("maxOutputTokens", 450))

        for (m in listOf("gemini-flash-latest", "gemini-3.5-flash")) {
            if (left() < 4000) break

            try {
                val res = http(
                    "https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent",
                    mapOf("x-goog-api-key" to key),
                    body.toString(),
                    20000
                )

                if (res.first !in 200..299) {
                    if (res.first == 429) return err("Nemo is being rate-limited right now. Please wait before trying again. ⏳")
                    continue
                }

                val cand = JSONObject(res.second).getJSONArray("candidates").getJSONObject(0)
                val parts = cand.getJSONObject("content").getJSONArray("parts")
                val sb = StringBuilder()

                for (i in 0 until parts.length()) {
                    sb.append(parts.getJSONObject(i).optString("text"))
                }

                val names = LinkedHashSet<String>()
                val chunks = cand.optJSONObject("groundingMetadata")?.optJSONArray("groundingChunks")

                if (chunks != null) {
                    for (i in 0 until chunks.length()) {
                        val title = chunks.getJSONObject(i).optJSONObject("web")?.optString("title").orEmpty()
                        if (title.isNotBlank()) names.add(title)
                    }
                }

                val say = sb.toString().trim()
                if (say.isEmpty()) continue

                val full = if (names.isEmpty()) say else say + SRC + names.take(3).joinToString(", ")
                if (record) addHist(ctx, text, say)

                return JSONObject().put("say", full).put("doc", full)
            } catch (_: Exception) {
                continue
            }
        }

        return null
    }

    private fun sys(c: Context, search: Boolean, text: String = ""): String {
        val subj = Cfg.get(c, "subject").let { if (it == "all") "all subjects" else it }

        val lang = when (Cfg.get(c, "lang")) {
            "ta-IN" -> "Tamil"
            "hi-IN" -> "Hindi"
            "tanglish" -> "Tanglish"
            else -> "English"
        }

        val web = if (search) {
            "\nYou HAVE live web search. Search for newest verified information, give exact dates, scores, names and sources."
        } else {
            "\nYou do not have live internet in this mode. For very recent news, scores, dates or results, say you cannot confirm them."
        }

        val tl = text.lowercase()
        var extra = ""

        if (tl.contains("quiz") || tl.contains("mcq") || tl.contains("test me")) {
            extra += "\nThe student wants a quiz/MCQ: add \"quiz\":{\"q\":\"question\",\"options\":[\"..\",\"..\",\"..\",\"..\"],\"answer\":0,\"explain\":\"1-2 lines\"}."
        }

        if (tl.startsWith("formula sheet:")) {
            extra += "\nAnswer with a table containing Formula, Meaning and When to use."
        }

        return SYS + persona(c) +
            "\nCurrent date and time: ${nowText()}." + web +
            "\nPreferences: focus $subj; exam: ${Cfg.get(c, "level")}; answer length: ${Cfg.get(c, "len")}; reply in $lang." +
            Mem.prompt(c) + extra
    }

    private fun http(
        url: String,
        headers: Map<String, String>,
        body: String,
        readMs: Int
    ): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection

        try {
            c.requestMethod = "POST"
            c.connectTimeout = 5000
            c.readTimeout = minOf(readMs, maxOf(left(), 1500))
            c.doOutput = true
            c.setRequestProperty("content-type", "application/json")

            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }

            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()

            return code to raw
        } finally {
            c.disconnect()
        }
    }

    private fun part(t: String) =
        JSONArray().put(JSONObject().put("text", t))

    private fun b64(b: Bitmap): String {
        val m = 1024f / maxOf(b.width, b.height)
        val s = if (m < 1f) {
            Bitmap.createScaledBitmap(
                b,
                (b.width * m).toInt().coerceAtLeast(1),
                (b.height * m).toInt().coerceAtLeast(1),
                true
            )
        } else b

        val o = ByteArrayOutputStream()
        s.compress(Bitmap.CompressFormat.JPEG, 70, o)
        if (s !== b) s.recycle()

        return Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP)
    }

    private fun errMsg(raw: String): String =
        try {
            JSONObject(raw).getJSONObject("error").getString("message")
        } catch (_: Exception) {
            ""
        }

    private fun callClaude(
        key: String,
        model: String,
        system: String,
        text: String,
        img: Bitmap?,
        search: Boolean
    ): Pair<Int, String> {
        val msgs = JSONArray()

        synchronized(historyLock) {
            hist.takeLast(4).forEach { (r, c) ->
                msgs.put(JSONObject().put("role", r).put("content", c))
            }
        }

        val content: Any = if (img != null) {
            JSONArray()
                .put(JSONObject().put(
                    "type", "image"
                ).put("source", JSONObject()
                    .put("type", "base64")
                    .put("media_type", "image/jpeg")
                    .put("data", b64(img))))
                .put(JSONObject().put("type", "text").put("text", text))
        } else text

        msgs.put(JSONObject().put("role", "user").put("content", content))

        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 700)
            .put("system", system)
            .put("messages", msgs)

        if (search) {
            body.put("tools", JSONArray().put(
                JSONObject()
                    .put("type", CLAUDE_SEARCH_TOOL)
                    .put("name", "web_search")
                    .put("max_uses", 1)
            ))
        }

        return http(
            "https://api.anthropic.com/v1/messages",
            mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"),
            body.toString(),
            if (search) 25000 else 18000
        )
    }

    private fun callGemini(
        key: String,
        model: String,
        system: String,
        text: String,
        img: Bitmap?,
        lowThinking: Boolean
    ): Pair<Int, String> {
        val contents = JSONArray()

        synchronized(historyLock) {
            hist.takeLast(4).forEach { (r, c) ->
                contents.put(JSONObject()
                    .put("role", if (r == "user") "user" else "model")
                    .put("parts", part(c)))
            }
        }

        val parts = JSONArray().put(JSONObject().put("text", text))

        if (img != null) {
            parts.put(JSONObject().put(
                "inlineData",
                JSONObject().put("mimeType", "image/jpeg").put("data", b64(img))
            ))
        }

        contents.put(JSONObject().put("role", "user").put("parts", parts))

        val gen = JSONObject()
            .put("responseMimeType", "application/json")
            .put("maxOutputTokens", 600)

        if (lowThinking) {
            gen.put("thinkingConfig", JSONObject().put("thinkingLevel", "minimal"))
        }

        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", part(system)))
            .put("contents", contents)
            .put("generationConfig", gen)

        return http(
            "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent",
            mapOf("x-goog-api-key" to key),
            body.toString(),
            if (img != null) 20000 else 15000
        )
    }

    private val noThink =
        java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * FIX: Gemini models are tried sequentially.
     * A 429 rate-limit response stops retries immediately.
     * No parallel duplicate requests are started.
     */
    private fun callGeminiRace(
        key: String,
        models: List<String>,
        system: String,
        text: String,
        img: Bitmap?
    ): Pair<Int, String> {
        var last: Pair<Int, String> = 0 to "Timeout"

        for (model in models.distinct()) {
            if (left() < 2500) break

            val result = try {
                val thinking = !noThink.contains(model)
                val first = callGemini(
                    key, model, system, text, img, thinking
                )

                if (first.first == 400 && thinking) {
                    noThink.add(model)
                    callGemini(key, model, system, text, img, false)
                } else {
                    first
                }
            } catch (e: Exception) {
                0 to e.javaClass.simpleName
            }

            last = result

            if (result.first in 200..299) return result

            // Never launch another model after a rate-limit response.
            if (result.first == 429) return result

            // These errors need a corrected key or model, not another retry.
            if (result.first == 401 ||
                result.first == 403 ||
                result.first == 404
            ) {
                return result
            }
        }

        return last
    }

    private fun claudeText(j: JSONObject, sources: MutableSet<String>): String {
        val arr = j.getJSONArray("content")
        val sb = StringBuilder()

        for (i in 0 until arr.length()) {
            val b = arr.getJSONObject(i)

            when (b.optString("type")) {
                "text" -> sb.append(b.optString("text"))

                "web_search_tool_result" -> {
                    val rs = b.optJSONArray("content")
                    if (rs != null) {
                        for (k in 0 until rs.length()) {
                            val title = rs.optJSONObject(k)?.optString("title").orEmpty()
                            if (title.isNotBlank()) sources.add(title)
                        }
                    }
                }
            }
        }

        return sb.toString()
    }

    private fun geminiText(j: JSONObject): String {
        val parts = j.getJSONArray("candidates")
            .getJSONObject(0)
            .getJSONObject("content")
            .getJSONArray("parts")

        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            sb.append(parts.getJSONObject(i).optString("text"))
        }

        return sb.toString()
    }

    private fun instantGreeting(text: String): String? {
        val t = text.trim().lowercase()
            .replace(Regex("[!?.]+$"), "")
            .replace(Regex("\\s+"), " ")

        return when (t) {
            "hi", "hello", "hey", "hii", "hiii",
            "hey nemo", "hi nemo", "hello nemo" ->
                "Hey vats! 😄✨ What's happening?"

            "good morning", "good morning nemo" ->
                "Good morning vats! ☀️😄"

            "good afternoon", "good afternoon nemo" ->
                "Good afternoon vats! 😎✨"

            "good evening", "good evening nemo" ->
                "Good evening vats! 🌆😄"

            "good night", "good night nemo" ->
                "Good night vats! 🌙💙"

            "thanks", "thank you", "thanks nemo", "thank you nemo" ->
                "Anytime vats! 😄💙"

            "bye", "bye nemo", "goodbye" ->
                "Bye vats! 👋✨"

            else -> null
        }
    }

    fun ask(
        ctx: Context,
        text: String,
        image: Bitmap? = null,
        screenText: String? = null,
        record: Boolean = true
    ): JSONObject {
        val app = ctx.applicationContext
        appCtx = app
        load(app)

        val hasScreenInput = image != null || !screenText.isNullOrBlank()

        if (!hasScreenInput) {
            Mem.handle(app, text)?.let {
                return JSONObject()
                    .put("say", it)
                    .put("doc", it)
                    .put("chat", true)
            }

            instantGreeting(text)?.let {
                if (record) addHist(app, text, it)

                return JSONObject()
                    .put("say", it)
                    .put("doc", it)
                    .put("chat", true)
            }
        }

        val key = Cfg.p(app).getString("apiKey", "").orEmpty().trim()

        if (key.isEmpty()) {
            return err("Vats, please add your free Gemini key in the Nemo app first. 🔑")
        }

        val screen = hasScreenInput

        if (!screen && wantsPicture(text)) {
            return draw(app, text, key)
        }

        val claude = key.startsWith("sk-ant")
        val search = !screen && isNews(text)

        deadline = System.currentTimeMillis() +
            if (screen || search) LONG_BUDGET_MS else BUDGET_MS

        if (!claude && search) {
            askGrounded(key, text, app, record)?.let { return it }
        }

        val system = sys(app, search, text)

        val q = if (screen) {
            buildString {
                append("The student is asking about their phone screen. Request: ")
                append(text)

                if (!screenText.isNullOrBlank()) {
                    append("\n\nText read from the screen:\n")
                    append(screenText.take(3000))
                }

                if (image != null) {
                    append("\n\nA screenshot of the screen is attached.")
                }
            }
        } else text

        val fast = Cfg.get(app, "speed") == "fast" && !screen && !search
        val smart = screen || (!fast && !search && isHard(text))

        val models = when {
            claude -> listOf(if (smart && !screen) MODEL else FAST_MODEL)
            fast -> listOf("gemini-flash-lite-latest", "gemini-flash-latest")
            else -> listOf("gemini-flash-latest", "gemini-flash-lite-latest")
        }

        val res: Pair<Int, String> = try {
            if (claude) {
                callClaude(key, models.first(), system, q, image, search)
            } else {
                callGeminiRace(key, models, system, q, image)
            }
        } catch (e: Exception) {
            0 to e.javaClass.simpleName
        }

        var code = res.first
        var raw = res.second

        if (claude && search && code !in 200..299 && left() > 3000) {
            val retry = try {
                callClaude(
                    key,
                    models.first(),
                    sys(app, false, text),
                    q,
                    image,
                    false
                )
            } catch (_: Exception) {
                res
            }

            if (retry.first in 200..299) {
                code = retry.first
                raw = retry.second
            }
        }

        if (code in 200..299) {
            try {
                val j = JSONObject(raw)
                val srcs = LinkedHashSet<String>()
                val txt = if (claude) claudeText(j, srcs) else geminiText(j)

                val firstBrace = txt.indexOf('{')
                val lastBrace = txt.lastIndexOf('}')

                val o = if (firstBrace >= 0 && lastBrace > firstBrace) {
                    try {
                        JSONObject(txt.substring(firstBrace, lastBrace + 1))
                    } catch (_: Exception) {
                        JSONObject().put("say", txt)
                    }
                } else {
                    JSONObject().put("say", txt)
                }

                if (o.optString("say").isEmpty()) {
                    o.put("say", txt.take(600))
                }

                if (o.optString("doc").isEmpty()) {
                    o.put("doc", o.optString("say"))
                }

                if (record) {
                    o.optString("learn").trim()
                        .takeIf { it.length in 4..120 }
                        ?.let { Mem.add(app, it) }
                }

                o.remove("learn")

                if (search && srcs.isNotEmpty()) {
                    val s = SRC + srcs.take(3).joinToString(", ")
                    o.put("say", o.optString("say") + s)
                    o.put("doc", o.optString("doc") + s)
                }

                if (record) {
                    addHist(
                        app,
                        text,
                        o.optString("say").substringBefore(SRC).ifEmpty { "ok" }
                    )
                }

                return o
            } catch (_: Exception) {
                return err("Sorry vats, I couldn't read the AI reply. Please try again. 😅")
            }
        }

        val message = errMsg(raw)

        return err(
            when {
                code == 0 ->
                    "Sorry vats, the AI connection failed or timed out. ⏳ Please try again."

                code == 429 ->
                    "Too many questions too fast, vats 😅 The AI provider is rate-limiting requests. Please wait a little and try again."

                code == 401 || code == 403 ->
                    "Vats, your API key was rejected. Check the key in Nemo's settings. 🔑"

                code == 404 ->
                    "Vats, the selected AI model was not found. Check the model name in Brain.kt. ⚙️"

                else ->
                    "Sorry vats, error $code. ${message.take(180)}"
            }
        )
    }

    private fun draw(ctx: Context, text: String, key: String): JSONObject {
        deadline = System.currentTimeMillis() + DRAW_BUDGET_MS

        val gk = if (key.startsWith("sk-ant")) {
            Cfg.p(ctx).getString("geminiKey", "").orEmpty().trim()
        } else key

        if (gk.isEmpty()) {
            return err(
                "# 🎨 I need a Gemini key\n" +
                    "• Claude cannot generate pictures directly, vats 😅\n" +
                    "• Add a Gemini key in Nemo's settings, then ask again."
            )
        }

        val prompt = text.replace(
            Regex("(?i)^\\s*(hey\\s+)?nemo[, ]*"),
            ""
        ).trim()

        val body = JSONObject()
            .put("contents", JSONArray().put(
                JSONObject().put("parts", part(prompt))
            ))
            .put("generationConfig", JSONObject().put(
                "responseModalities",
                JSONArray().put("IMAGE")
            ))

        var lastMsg = ""
        var lastCode = 0

        for (m in IMG_MODELS) {
            if (left() < 5000) break

            try {
                val res = http(
                    "https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent",
                    mapOf("x-goog-api-key" to gk),
                    body.toString(),
                    25000
                )

                lastCode = res.first

                if (res.first !in 200..299) {
                    lastMsg = errMsg(res.second)
                    if (res.first == 429) break
                    continue
                }

                val parts = JSONObject(res.second)
                    .getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")

                for (i in 0 until parts.length()) {
                    val p = parts.getJSONObject(i)
                    val d = p.optJSONObject("inlineData")
                        ?: p.optJSONObject("inline_data")
                        ?: continue

                    val data = d.optString("data")
                    if (data.isEmpty()) continue

                    val mime = d.optString("mimeType")
                        .ifEmpty { d.optString("mime_type").ifEmpty { "image/png" } }

                    val bytes = Base64.decode(data, Base64.DEFAULT)
                    val f = File(
                        ctx.cacheDir,
                        "nemo_pic." + if (mime.contains("jpeg")) "jpg" else "png"
                    )

                    f.writeBytes(bytes)

                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    val show = if (bmp != null) b64(bmp) else data
                    bmp?.recycle()

                    return JSONObject()
                        .put(
                            "say",
                            "# 🎨 Here is your picture, vats!\n" +
                                "• **${prompt.take(80)}**\n" +
                                "• Picture generated 🖼️"
                        )
                        .put("image", show)
                        .put("mime", if (mime.contains("jpeg")) "image/jpeg" else "image/png")
                        .put("imgPath", f.absolutePath)
                        .put("imgMime", mime)
                }

                lastMsg = "The model sent no picture."
            } catch (e: Exception) {
                lastMsg = e.javaClass.simpleName
            }
        }

        val hint = if (lastCode == 429 || lastMsg.contains("quota", true)) {
            "\n• Your Gemini image quota may have been reached."
        } else ""

        return err(
            "# 😔 Could not generate that picture\n" +
                "• ${lastMsg.take(160).ifEmpty { "Please try again" }}" + hint
        )
    }
}
