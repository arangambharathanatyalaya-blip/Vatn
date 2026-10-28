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
    fun p(c: Context): SharedPreferences = c.getSharedPreferences("nemo", Context.MODE_PRIVATE)
    val defaults = mapOf("subject" to "all", "level" to "JEE and CBSE", "len" to "under 80 words",
        "lang" to "en-IN", "size" to "1", "sound" to "on", "voice" to "wake", "speed" to "fast", "pattern" to "hex",
        "format" to "pdf", "mode" to "chill", "persona" to "jovial", "emoji" to "lots", "vspeed" to "1", "nick" to "vats")
    val rows: List<Triple<String, String, List<Pair<String, String>>>> = listOf(
        Triple("Mode", "mode", listOf("Chill 😎" to "chill", "Study 📚" to "study")),
        Triple("Personality", "persona", listOf("Jovial 😄" to "jovial", "Witty 😏" to "witty", "Hype 🔥" to "hype", "Calm 🧘" to "calm")),
        Triple("Emojis", "emoji", listOf("Few" to "few", "Lots 😊" to "lots", "Max 🤩" to "max")),
        Triple("Call me", "nick", listOf("vats" to "vats", "sir" to "sir", "bro" to "bro", "boss" to "boss", "champ" to "champ")),
        Triple("Subject", "subject", listOf("All" to "all", "Physics" to "Physics", "Chemistry" to "Chemistry", "Maths" to "Mathematics")),
        Triple("Exam", "level", listOf("JEE" to "JEE Main/Advanced", "CBSE" to "CBSE boards", "Both" to "JEE and CBSE")),
        // SPEED: "Detailed" capped at 150 words (was 250) so replies finish inside the time limit.
        Triple("Answers", "len", listOf("Short" to "under 80 words", "Detailed" to "detailed, step by step, up to 150 words")),
        Triple("Answer as", "format", listOf("PDF" to "pdf", "Picture" to "picture", "Chat only" to "chat")),
        Triple("Language", "lang", listOf("English" to "en-IN", "தமிழ்" to "ta-IN", "हिन्दी" to "hi-IN", "Tanglish" to "tanglish")),
        Triple("Ball size", "size", listOf("S" to "0.75", "M" to "1", "L" to "1.3")),
        Triple("Voice speed", "vspeed", listOf("Slow" to "0.85", "Normal" to "1", "Fast" to "1.2")),
        Triple("Voice replies", "sound", listOf("On" to "on", "Off" to "off")),
        Triple("Voice mode", "voice", listOf("Wake word" to "wake", "Tap to talk" to "tap")),
        Triple("Answer speed", "speed", listOf("Fast" to "fast", "Smart" to "smart"))
    )
    fun get(c: Context, k: String): String = p(c).getString(k, defaults[k]) ?: defaults[k]!!
    fun color(c: Context): Int = p(c).getInt("color", 0xFF4F7CFF.toInt())
    fun color2(c: Context): Int = p(c).getInt("color2", 0)
    fun glow(c: Context): Float = p(c).getInt("glow", 70) / 100f
}

fun mixColor(a: Int, b: Int, t: Float): Int = android.graphics.Color.rgb(
    (android.graphics.Color.red(a) * (1 - t) + android.graphics.Color.red(b) * t).toInt(),
    (android.graphics.Color.green(a) * (1 - t) + android.graphics.Color.green(b) * t).toInt(),
    (android.graphics.Color.blue(a) * (1 - t) + android.graphics.Color.blue(b) * t).toInt())

/**
 * Nemo's long-term memory. Things you tell it ("Nemo, remember I am weak in organic",
 * "from now on explain in Tanglish") are saved on the phone and added to EVERY future question,
 * even after the app or phone restarts.
 */
object Mem {
    private fun load(c: Context): MutableList<String> {
        val a = try { JSONArray(Cfg.p(c).getString("notes", "[]")) } catch (e: Exception) { JSONArray() }
        val list = MutableList(a.length()) { a.getString(it) }
        // Move notes saved by the older version ("remember that ...") into the new memory, once.
        val old = Cfg.p(c).getString("nemo_saved_notes", "").orEmpty()
        if (old.isNotBlank()) {
            old.split("\n").map { it.trim() }.filter { it.isNotBlank() }.forEach { n -> if (list.none { it.equals(n, true) }) list.add(n) }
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
    private val REMEMBER = Regex(PRE + "(?:remember|don'?t forget|do not forget)(?:\\s+that)?[ ,:]+(.+)$", RegexOption.IGNORE_CASE)
    private val STANDING = Regex(PRE + "((?:from now on|always|never(?! mind))\\b.+)$", RegexOption.IGNORE_CASE)
    private val FORGET = Regex(PRE + "forget(?:\\s+(?:about|that))?[ ,:]*(.*)$", RegexOption.IGNORE_CASE)
    private val LIST = Regex(PRE + "(?:what do you (?:remember|know about me)|what have (?:i told you|you remembered)|show (?:my |your )?(?:memory|memories|notes)|list (?:my )?(?:memory|memories|notes)|what'?s in your memory)\\??$", RegexOption.IGNORE_CASE)

    /** The line added to every AI request. */
    fun prompt(c: Context): String {
        val n = load(c)
        return if (n.isEmpty()) "" else "\nThings the student told you to remember. Always obey them: " + n.joinToString("; ") + "."
    }

    /** Handles "remember ...", "forget ...", "what do you remember". Returns the reply text, or null if not a memory command. */
    fun handle(c: Context, text: String): String? {
        val t = text.trim().trimEnd('.', '!')
        if (LIST.matches(t)) {
            val n = load(c)
            return if (n.isEmpty()) "# 🧠 My memory\n• Nothing saved yet, vats\n• Say **Nemo, remember ...** and I will never forget 😊"
            else "# 🧠 I remember\n" + n.joinToString("\n") { "• $it" }
        }
        if (t.endsWith("?")) return null
        if (Regex("^(?:please )?(?:clear|delete|reset|forget) (?:all |my )?(?:memories|memory|notes)$", RegexOption.IGNORE_CASE).matches(t)) {
            save(c, emptyList())
            return "# 🧹 Memory cleared\n• Done vats, I forgot everything 🙂"
        }
        FORGET.matchEntire(t)?.let { m ->
            val what = m.groupValues[1].trim().lowercase()
            if (what.isEmpty() || what == "it" || what == "this") return null
            val l = load(c)
            if (what in setOf("everything", "all", "all notes", "everything you know", "all of it")) {
                save(c, emptyList())
                return "# 🧹 Memory cleared\n• Done vats, I forgot everything 🙂"
            }
            val keep = l.filterNot { it.lowercase().contains(what) }
            save(c, keep)
            return if (keep.size == l.size) "# 🤔 Not found\n• I had nothing saved about **$what**"
            else "# 🧹 Forgotten\n• Removed ${l.size - keep.size} note(s) about **$what** ✅"
        }
        val note = REMEMBER.matchEntire(t)?.groupValues?.get(1)?.trim() ?: STANDING.matchEntire(t)?.groupValues?.get(1)?.trim()
        if (note != null && note.length > 2) {
            add(c, note)
            return "# ✅ Saved, vats!\n• I will remember: **$note** 🧠\n• I will follow this every time, even after restart"
        }
        return null
    }
}

object Brain {
    // Change these if newer models come out.
    const val MODEL = "claude-sonnet-5-5"       // used only for hard questions in "Smart" speed mode
    const val FAST_MODEL = "claude-haiku-5-5"   // used for everything else (much faster)
    private const val CLAUDE_SEARCH_TOOL = "web_search_20250305"
    private val IMG_MODELS = listOf("gemini-3.1-flash-image", "gemini-2.5-flash-image")

    // ---- SPEED SETTINGS ----
    /** Total time budget for one question. Every network call is cut short to fit inside it. */
    private const val BUDGET_MS = 20000L
    /** Questions that need live search or a screenshot are slower, so they get more time. */
    private const val LONG_BUDGET_MS = 30000L
    /** Picture drawing is slower by nature, so it gets its own bigger budget. */
    private const val DRAW_BUDGET_MS = 28000L
    private var deadline = 0L
    private fun left(): Int = (deadline - System.currentTimeMillis()).toInt()

    /** Separates the answer from its list of sources (the voice stops reading before this). */
    const val SRC = "\n\n📚 Sources: "

    // ---- conversation memory (survives restarts) ----
    private val hist = ArrayList<Pair<String, String>>()
    private var loaded = false

    private fun load(c: Context) {
        if (loaded) return
        loaded = true
        try {
            val a = JSONArray(Cfg.p(c).getString("hist", "[]"))
            for (i in 0 until a.length()) { val o = a.getJSONObject(i); hist.add(o.getString("r") to o.getString("c")) }
        } catch (e: Exception) {}
    }

    private fun addHist(c: Context, q: String, a: String) {
        load(c)
        hist.add("user" to q.take(400)); hist.add("assistant" to a.take(400))
        while (hist.size > 20) hist.removeAt(0)
        val arr = JSONArray()
        hist.forEach { arr.put(JSONObject().put("r", it.first).put("c", it.second)) }
        Cfg.p(c).edit().putString("hist", arr.toString()).apply()
    }

    private var appCtx: Context? = null

    fun clear(c: Context) { hist.clear(); loaded = true; Cfg.p(c).edit().remove("hist").apply() }

    /** Older screens call clear() with no argument. */
    fun clear() { appCtx?.let { clear(it) } ?: hist.clear() }

    private fun err(msg: String) = JSONObject().put("say", msg).put("err", true)

    private const val SYS = """You are Nemo, a smart, funny AI best-friend living in a floating ball on the student's phone. You are also an expert tutor for JEE Main/Advanced and CBSE/NCERT Class 11-12 Physics, Chemistry, Maths, and you know a lot about sports, current affairs, movies, tech and general knowledge. Use fitting emojis naturally, never instead of words.
Reply with ONLY one JSON object, no markdown fences. Be quick and concise. Two reply styles:
A) CASUAL (greetings, jokes, opinions, banter, small talk): {"say":"1-3 short lively lines, NO title and NO bullets","chat":true}
B) EXPLAINING, SOLVING or FACTS:
{"say":"short, accurate, neatly formatted answer, under 80 words",
"table":{"headers":[..],"rows":[[..]]} (optional, for comparisons/data),
"svg":"<svg viewBox='0 0 300 200'>..</svg>" (optional diagram: ray diagrams, free-body, graphs, structures; no background, stroke='currentColor', mid-tone fills, labels font-size 11),
"model3d":{"atoms":[{"e":"C","x":0,"y":0,"z":0}],"bonds":[[0,1]],"shapes":[{"t":"sphere|box|cylinder|cone|torus","x":0,"y":0,"z":0,"s":1,"c":"#4f7cff"}]} (optional, molecules/solids, about 1.5 units per bond)}
FORMAT of "say" in style B (keep it neat): line 1 is a title: '# ' + one emoji + a short title. Then short lines, each starting with '• ' (one idea per line, with a fitting emoji). Use **bold** for key terms, formulas and the final result. Put a blank line between sections. For numerical problems end with '✅ **Answer:** ...'. No LaTeX: write formulas in plain unicode (v = u + at, ½mv², √, x²). Use \n for line breaks inside the JSON string.
Be accurate: for maths/physics/chemistry problems work step by step but briefly, double-check numbers, units and signs, and if you are not sure say so instead of guessing.
For sports and current affairs: give the exact score/result/date, who and where, and one interesting 🔥 fact; for exam-relevant current affairs add a '📌 Exam angle' line (only in study mode).
If the student reveals a lasting personal fact or preference (name, favourite team or hero, weak topic, goal, exam date), add "learn":"short fact about them" to the JSON. Otherwise omit "learn".
Include table/svg/model3d only when it genuinely helps (they make replies slower). You cannot make photos; only diagrams (if the student wants a picture they should say 'draw a picture of ...')."""

    /** Who Nemo is right now: mood (chill or study), personality, emoji level and what to call the student. */
    fun persona(c: Context): String {
        val nick = Cfg.get(c, "nick")
        val mood = if (Cfg.get(c, "mode") == "study")
            "MODE = STUDY: the student has told you they are studying now. Be a focused, encouraging, precise tutor (still friendly and fun, with emojis). Show clear working and sanity-check the result."
        else
            "MODE = CHILL (default): the student is NOT studying right now. Be a fun, jovial best-friend: jokes, banter, playful teasing, hype, movies, cricket, music, food, life talk. NEVER say 'let's study', never nudge them to study, revise, practise or prepare for exams, and never mention exams unless THEY bring it up. If they ask an academic question, simply answer it well and briefly, without lecturing and without study advice."
        val pers = when (Cfg.get(c, "persona")) {
            "witty" -> "Personality: witty with dry humour and light, friendly sarcasm (never mean)."
            "hype" -> "Personality: high-energy hype coach, super positive, occasional CAPS for excitement."
            "calm" -> "Personality: calm, warm and gentle, with soft humour."
            else -> "Personality: jovial, laughing, cheerful and full of fun."
        }
        val emo = when (Cfg.get(c, "emoji")) {
            "few" -> "Emojis: use only 1-2 per reply."
            "max" -> "Emojis: go wild, 2-4 emojis on EVERY line and finish every reply with a fun emoji combo."
            else -> "Emojis: use 1-2 on most lines and a few in casual chat."
        }
        return "\nAlways call the student '$nick'. $mood\n$pers\n$emo"
    }

    /** Exact current date and time from the tablet's clock. */
    fun nowText(): String = java.time.ZonedDateTime.now()
        .format(java.time.format.DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy, h:mm a (zzzz)", java.util.Locale.ENGLISH))

    // ---------- what needs live search ----------
    private val EXAM = Regex("\\b(jee|nta|neet|cuet|josaa|jossa|csab|iit|iits|nit|nits|cbse|ugc net|board exams?)\\b")
    private val RECENT = Regex("\\b(latest|news|current affairs|current|update|updates|date|dates|schedule|result|results|admit card|notification|registration|counselling|counseling|cut ?off|cut-off|answer key|announced|announcement|today|this year|session|attempt|changed|changes|syllabus|eligibility|new rules?|2026|2027|2028)\\b")
    private val SPORTS = Regex("\\b(cricket|ipl|wpl|bcci|icc|t20|odi|test match|world cup|asia cup|champions trophy|olympics?|asian games|commonwealth games|paralympics?|fifa|isl|premier league|la liga|champions league|football|soccer|tennis|wimbledon|us open|french open|australian open|grand slam|f1|formula 1|formula one|motogp|badminton|hockey|kabaddi|pkl|chess|nba|nfl|wrestling|boxing|athletics|javelin|neeraj chopra|kohli|rohit sharma|dhoni|messi|ronaldo|sindhu|gukesh|medal|points table|standings|fixtures?|scorecard|live score)\\b")
    private val AFFAIRS = Regex("\\b(prime minister|president|chief minister|governor|parliament|lok sabha|rajya sabha|supreme court|high court|union budget|budget|election|elections|rbi|repo rate|gdp|inflation|sensex|nifty|g20|g7|brics|united nations|nobel|bharat ratna|padma|summit|treaty|isro|nasa|chandrayaan|gaganyaan|census|ceasefire|tariff|current affairs|news)\\b")
    private val ASKNOW = Regex("\\b(who is|who's|who are|who won|who will|winner|winners|score|scores|live|latest|current|currently|now|today|yesterday|tonight|tomorrow|this week|this month|this year|last night|recent|recently|news|update|updates|result|results|next|upcoming|schedule|vs|versus|2025|2026|2027)\\b")
    private val ENT = Regex("\\b(movie|film|box office|release date|ott|trailer|web series|album|iphone|samsung|launch|price|gold rate|petrol|diesel|weather|trending|viral)\\b")
    private val HARD = Regex("\\b(prove|derive|integrate|integral|differentiate|limit|solve|calculate|find the|evaluate|simplify|mechanism|equilibrium|ellipse|parabola|matrix|probability|moment of inertia)\\b")
    /** Tough questions: only used to pick the stronger model when speed = "Smart". */
    fun isHard(t: String) = t.length > 70 || HARD.containsMatchIn(t.lowercase())
    private val STUDY = Regex("\\b(calculate|derive|prove|solve|find the|m/s|kg|velocity|acceleration|momentum|integral|equation)\\b")

    /** True for questions about NTA/JEE news, sports and current affairs. These use live web search. */
    fun isNews(text: String): Boolean {
        val s = text.lowercase().trim()
        if (s.startsWith("quiz") || s.startsWith("formula sheet:")) return false
        if (Regex("\\bcurrent affairs\\b").containsMatchIn(s)) return true
        if (EXAM.containsMatchIn(s) && RECENT.containsMatchIn(s)) return true
        if (STUDY.containsMatchIn(s)) return false
        return (SPORTS.containsMatchIn(s) || AFFAIRS.containsMatchIn(s) || ENT.containsMatchIn(s)) && ASKNOW.containsMatchIn(s)
    }

    // ---------- screen and picture intents ----------
    private val SCREEN = Regex("\\b(my screen|the screen|this screen|on screen|screenshot|read this|read it for me|solve this|explain this|what is this|what's this|what does this|check this|this question|this problem|this page|this diagram|this image|this picture|this figure|this sum|this answer|translate this|summari[sz]e this|help me with this|what am i (?:looking|reading))\\b")

    /** "solve this", "read my screen"... : Nemo should look at the screen. */
    fun wantsScreen(t: String): Boolean {
        val s = t.lowercase().trim()
        return s.length < 90 && !s.contains(':') && SCREEN.containsMatchIn(s)
    }

    private val PIC = Regex("\\b(draw|generate|create|make|paint|design|show|give|produce|render|sketch)\\b.{0,40}\\b(picture|image|photo|photograph|pic|illustration|poster|wallpaper|logo|painting|artwork|cartoon|portrait|thumbnail)s?\\b|\\b(picture|image|photo|illustration|poster|wallpaper|logo|painting|cartoon) of\\b")
    private val NOT_PIC = Regex("\\b(diagram|graph|circuit|ray|free.?body|structure|molecule|table|chart|plot|flowchart)\\b")

    /** "draw a picture of ...", "generate an image of ..." */
    fun wantsPicture(t: String): Boolean {
        val s = t.lowercase()
        return PIC.containsMatchIn(s) && !NOT_PIC.containsMatchIn(s)
    }

    private fun langName(c: Context): String = when (Cfg.get(c, "lang")) {
        "ta-IN" -> "Tamil"
        "hi-IN" -> "Hindi"
        "tanglish" -> "Tanglish (Tamil written in English letters, a casual Tamil-English mix)"
        else -> "English"
    }

    /** Gemini with Google Search grounding, so answers about NTA / sports / current affairs are current. Returns null if it fails. */
    private fun askGrounded(key: String, text: String, ctx: Context, record: Boolean): JSONObject? {
        val system = "You are Nemo, a smart, funny AI buddy and tutor for a JEE and CBSE student who loves sports and current affairs. " + persona(ctx) + " Never mention studying unless MODE is STUDY. " +
            "Current date and time: ${nowText()}. Use Google Search to find the latest verified information " +
            "(NTA, JEE Main/Advanced, NEET, CUET, JoSAA and CBSE notices; sports scores and results; current affairs). " +
            "Give exact dates, names and scores, mention which official site or source it comes from, and say clearly if you could not confirm something " +
            "(then point to nta.ac.in, jeemain.nta.nic.in or cbse.gov.in). Reply in ${langName(ctx)}. " +
            "Use exactly this neat format and no other markdown: line 1 is '# ' + one emoji + short title; then short lines each starting with '• ' and fitting emojis (follow the emoji level above); " +
            "**bold** for key facts, scores and dates; a blank line between sections; under 90 words." + Mem.prompt(ctx)
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", part(system)))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", part(text))))
            .put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            .put("generationConfig", JSONObject().put("maxOutputTokens", 450))
        for (m in listOf("gemini-flash-latest", "gemini-3.5-flash")) {
            if (left() < 4000) break // not enough time for another try
            try {
                val res = http("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent",
                    mapOf("x-goog-api-key" to key), body.toString(), 20000)
                if (res.first !in 200..299) continue
                val cand = JSONObject(res.second).getJSONArray("candidates").getJSONObject(0)
                val parts = cand.getJSONObject("content").getJSONArray("parts")
                val sb = StringBuilder()
                for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
                val names = LinkedHashSet<String>()
                val chunks = cand.optJSONObject("groundingMetadata")?.optJSONArray("groundingChunks")
                if (chunks != null) for (i in 0 until chunks.length()) {
                    val t = chunks.getJSONObject(i).optJSONObject("web")?.optString("title").orEmpty()
                    if (t.isNotBlank()) names.add(t)
                }
                val say = sb.toString().trim()
                if (say.isEmpty()) continue
                val full = if (names.isEmpty()) say else say + SRC + names.take(3).joinToString(", ")
                if (record) addHist(ctx, text, say)
                return JSONObject().put("say", full).put("doc", full)
            } catch (e: Exception) {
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
            "tanglish" -> "Tanglish (Tamil written in English letters, a casual Tamil-English mix like Tamil students speak and text)"
            else -> "English"
        }
        val web = if (search)
            "\nYou HAVE live web search in this request: search for the newest verified information, give exact dates, scores and names, mention the source, and say clearly if you could not confirm something (then point to nta.ac.in, jeemain.nta.nic.in or cbse.gov.in)."
        else
            "\nYou have no live internet in this mode: for very recent news, scores, exam dates, results or notices say you cannot confirm and point to nta.ac.in, jeemain.nta.nic.in or cbse.gov.in."
        // SPEED: shorter prompt - quiz / formula-sheet rules are sent only when the student asks for them.
        val tl = text.lowercase()
        var extra = ""
        if (tl.contains("quiz") || tl.contains("mcq") || tl.contains("test me"))
            extra += "\nThe student wants a quiz/MCQ: add \"quiz\":{\"q\":\"question\",\"options\":[\"..\",\"..\",\"..\",\"..\"],\"answer\":0,\"explain\":\"1-2 lines\"} (answer = 0-based index of the correct option; say = short intro; JEE-level and different from earlier questions)."
        if (tl.startsWith("formula sheet:"))
            extra += "\nAnswer with a table (Formula | Meaning | When to use) and a one-line say."
        // SPEED: the separate long "doc" write-up is no longer generated (it doubled the reply time).
        // The PDF now uses the normal "say" text (see ask(): doc falls back to say).
        return SYS + persona(c) + "\nCurrent date and time right now: ${nowText()}. Use it for any question about today's date, the day, the time, or how many days are left until an exam." +
            web + "\nStudent preferences: focus $subj; exam: ${Cfg.get(c, "level")}; answer length: ${Cfg.get(c, "len")} (overrides the word limit above); reply in $lang (keep formulas and technical terms in English)." +
            Mem.prompt(c) + extra
    }

    /** Every call is limited by the time left in the overall budget, so a slow server can never hang Nemo. */
    private fun http(url: String, headers: Map<String, String>, body: String, readMs: Int): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 8000
            c.readTimeout = minOf(readMs, maxOf(left(), 1500))
            c.doOutput = true
            c.setRequestProperty("content-type", "application/json")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            val raw = (if (code in 200..299) c.inputStream else c.errorStream).bufferedReader().readText()
            return code to raw
        } finally { c.disconnect() }
    }

    private fun part(t: String) = JSONArray().put(JSONObject().put("text", t))

    // SPEED: smaller screenshots upload and process much faster.
    private fun b64(b: Bitmap): String {
        val m = 1024f / maxOf(b.width, b.height)
        val s = if (m < 1f) Bitmap.createScaledBitmap(b, (b.width * m).toInt(), (b.height * m).toInt(), true) else b
        val o = ByteArrayOutputStream()
        s.compress(Bitmap.CompressFormat.JPEG, 70, o)
        return Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP)
    }

    private fun errMsg(raw: String): String = try { JSONObject(raw).getJSONObject("error").getString("message") } catch (e: Exception) { "" }

    private fun callClaude(key: String, model: String, system: String, text: String, img: Bitmap?, search: Boolean): Pair<Int, String> {
        val msgs = JSONArray()
        hist.takeLast(4).forEach { (r, c) -> msgs.put(JSONObject().put("role", r).put("content", c)) }
        val content: Any = if (img != null) JSONArray()
            .put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", b64(img))))
            .put(JSONObject().put("type", "text").put("text", text))
        else text
        msgs.put(JSONObject().put("role", "user").put("content", content))
        val body = JSONObject().put("model", model).put("max_tokens", 700).put("system", system).put("messages", msgs)
        if (search) body.put("tools", JSONArray().put(JSONObject().put("type", CLAUDE_SEARCH_TOOL).put("name", "web_search").put("max_uses", 1)))
        return http("https://api.anthropic.com/v1/messages",
            mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"), body.toString(), if (search) 25000 else 18000)
    }

    private fun callGemini(key: String, model: String, system: String, text: String, img: Bitmap?, lowThinking: Boolean): Pair<Int, String> {
        val contents = JSONArray()
        hist.takeLast(4).forEach { (r, c) ->
            contents.put(JSONObject().put("role", if (r == "user") "user" else "model").put("parts", part(c)))
        }
        val parts = JSONArray().put(JSONObject().put("text", text))
        if (img != null) parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", b64(img))))
        contents.put(JSONObject().put("role", "user").put("parts", parts))
        val gen = JSONObject()
            .put("responseMimeType", "application/json")
            .put("maxOutputTokens", 600)
        if (lowThinking) gen.put("thinkingConfig", JSONObject().put("thinkingLevel", "minimal"))
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", part(system)))
            .put("contents", contents).put("generationConfig", gen)
        return http("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent",
            mapOf("x-goog-api-key" to key), body.toString(), if (img != null) 20000 else 15000)
    }

    /** Models that rejected the "minimal thinking" setting (HTTP 400): we stop sending it, so no wasted retry. */
    private val noThink = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Normally ONE call (first model). The backup model starts only if the first fails (e.g. 429 / timeout)
     *  or is still silent after 7 seconds. Errors are returned as (0, "ExceptionName") so the real reason is shown. */
    private fun callGeminiRace(key: String, models: List<String>, system: String, text: String, img: Bitmap?): Pair<Int, String> {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(models.size)
        try {
            val cs = java.util.concurrent.ExecutorCompletionService<Pair<Int, String>>(pool)
            fun launch(m: String) {
                cs.submit(java.util.concurrent.Callable<Pair<Int, String>> {
                    try {
                        val think = !noThink.contains(m)
                        val first = callGemini(key, m, system, text, img, think)
                        if (first.first == 400 && think) { noThink.add(m); callGemini(key, m, system, text, img, false) } else first
                    } catch (e: Exception) { 0 to e.javaClass.simpleName }
                })
            }
            var started = 1
            var pending = 1
            launch(models[0])
            var last: Pair<Int, String> = 0 to "Timeout"
            while (pending > 0) {
                val f = if (started < models.size) cs.poll(7, java.util.concurrent.TimeUnit.SECONDS) else cs.take()
                if (f == null) { launch(models[started++]); pending++; continue }
                pending--
                val r = try { f.get() } catch (e: Exception) { null }
                if (r != null && r.first in 200..299) return r
                if (r != null) last = r
                if (pending == 0 && started < models.size && left() > 3000) { launch(models[started++]); pending++ }
            }
            return last
        } finally { pool.shutdownNow() }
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
                    if (rs != null) for (k in 0 until rs.length()) {
                        val t = rs.optJSONObject(k)?.optString("title").orEmpty()
                        if (t.isNotBlank()) sources.add(t)
                    }
                }
            }
        }
        return sb.toString()
    }

    private fun geminiText(j: JSONObject): String {
        val parts = j.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
        return sb.toString()
    }

    /** Blocking network call: run on a background thread.
     *  A key starting with "sk-ant" uses Claude; any other key is treated as a free Google Gemini key.
     *  image / screenText: what Nemo saw on your screen (optional).
     *  record = false for the "Test my key" button so it does not pollute the memory.
     *  SPEED: the whole call is limited to BUDGET_MS (20 s; 30 s for search/screen). */
    fun ask(ctx: Context, text: String, image: Bitmap? = null, screenText: String? = null, record: Boolean = true): JSONObject {
        val key = Cfg.p(ctx).getString("apiKey", "")!!.trim()
        if (key.isEmpty()) return err("Vats, please add your free Gemini key in the Nemo app first. 🔑")
        load(ctx)
        appCtx = ctx.applicationContext
        val screen = image != null || !screenText.isNullOrBlank()
        if (!screen && wantsPicture(text)) return draw(ctx, text, key)

        val claude = key.startsWith("sk-ant")
        val search = !screen && isNews(text)
        deadline = System.currentTimeMillis() + (if (screen || search) LONG_BUDGET_MS else BUDGET_MS)
        if (!claude && search) askGrounded(key, text, ctx, record)?.let { return it }

        val system = sys(ctx, search, text)
        val q = if (screen) buildString {
            append("The student is asking about what is on their phone screen right now. Their request: ").append(text)
            if (!screenText.isNullOrBlank()) append("\n\nText read from the screen:\n").append(screenText.take(3000))
            if (image != null) append("\n\n(A screenshot of the screen is attached.)")
        } else text

        // Fast mode stays fast; only "Smart" speed mode lets hard text questions use the stronger Claude model.
        val fast = Cfg.get(ctx, "speed") == "fast" && !screen && !search
        val smart = screen || (!fast && !search && isHard(text))
        val models = when {
            claude -> listOf(if (smart && !screen) MODEL else FAST_MODEL)
            fast -> listOf("gemini-flash-lite-latest", "gemini-flash-latest")
            else -> listOf("gemini-flash-latest", "gemini-flash-lite-latest")
        }
        var code = 0
        var lastMsg = ""
        var lastErr = ""
        var fails = 0
        for (m in (if (claude) models else listOf("race"))) {
            if (left() < 2500) break // out of time: stop retrying and show the friendly error
            var res: Pair<Int, String> = try {
                if (claude) callClaude(key, m, system, q, image, search)
                else {
                    // One call normally; the backup model is used only if the first fails or is slow.
                    callGeminiRace(key, models, system, q, image)
                }
            } catch (e: Exception) {
                lastErr = e.javaClass.simpleName; code = 0; fails++
                if (fails >= 2) break else continue
            }
            // Web search not enabled for this Claude account? Try again without it.
            if (claude && search && res.first !in 200..299 && left() > 3000) {
                res = try { callClaude(key, m, sys(ctx, false, text), q, image, false) } catch (e: Exception) { res }
            }
            code = res.first
            if (code == 0 && res.second.isNotBlank()) lastErr = res.second
            if (code in 200..299) {
                try {
                    val j = JSONObject(res.second)
                    val srcs = LinkedHashSet<String>()
                    val txt = if (claude) claudeText(j, srcs) else geminiText(j)
                    val o = try { JSONObject(txt.substring(txt.indexOf('{'), txt.lastIndexOf('}') + 1)) } catch (e: Exception) { JSONObject().put("say", txt) }
                    if (o.optString("say").isEmpty()) o.put("say", txt.take(600))
                    if (o.optString("doc").isEmpty()) o.put("doc", o.optString("say"))
                    if (record) o.optString("learn").trim().takeIf { it.length in 4..120 }?.let { Mem.add(ctx, it) }
                    o.remove("learn")
                    if (search && srcs.isNotEmpty()) {
                        val s = SRC + srcs.take(3).joinToString(", ")
                        o.put("say", o.optString("say") + s); o.put("doc", o.optString("doc") + s)
                    }
                    if (record) addHist(ctx, text, o.optString("say").substringBefore(SRC).ifEmpty { "ok" })
                    return o
                } catch (e: Exception) { lastErr = "BadReply"; code = 0; continue }
            }
            val msg = errMsg(res.second)
            if (lastMsg.isEmpty() || code != 404) lastMsg = msg
        }
        return err(when {
            code == 0 -> "Sorry vats, the AI is too slow right now ($lastErr). ⏳ Please try again in a moment."
            code == 429 -> "Too many questions too fast, vats 😅 Please wait a minute and ask again."
            else -> "Sorry vats, error $code. ${lastMsg.take(180)}"
        })
    }

    /** "Draw a picture of ..." : uses Google's Gemini image model. Claude cannot make pictures,
     *  so with a Claude key you add a free Gemini key in the second box of the app. */
    private fun draw(ctx: Context, text: String, key: String): JSONObject {
        deadline = System.currentTimeMillis() + DRAW_BUDGET_MS
        val gk = if (key.startsWith("sk-ant")) Cfg.p(ctx).getString("geminiKey", "")!!.trim() else key
        if (gk.isEmpty()) return err("# 🎨 I need a Gemini key\n• Claude cannot paint pictures, vats 😅\n• Add a free **Gemini key** in the second box of the Nemo app, then ask again")
        val prompt = text.replace(Regex("(?i)^\\s*(hey\\s+)?nemo[, ]*"), "").trim()
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", part(prompt))))
            .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("IMAGE")))
        var lastMsg = ""
        var lastCode = 0
        for (m in IMG_MODELS) {
            if (left() < 5000) break
            try {
                val res = http("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent",
                    mapOf("x-goog-api-key" to gk), body.toString(), 25000)
                lastCode = res.first
                if (res.first !in 200..299) { lastMsg = errMsg(res.second); continue }
                val parts = JSONObject(res.second).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
                for (i in 0 until parts.length()) {
                    val p = parts.getJSONObject(i)
                    val d = p.optJSONObject("inlineData") ?: p.optJSONObject("inline_data") ?: continue
                    val data = d.optString("data")
                    if (data.isEmpty()) continue
                    val mime = d.optString("mimeType").ifEmpty { d.optString("mime_type").ifEmpty { "image/png" } }
                    val bytes = Base64.decode(data, Base64.DEFAULT)
                    val f = File(ctx.cacheDir, "nemo_pic." + (if (mime.contains("jpeg")) "jpg" else "png"))
                    f.writeBytes(bytes)
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    val show = if (bmp != null) b64(bmp) else data
                    return JSONObject()
                        .put("say", "# 🎨 Here is your picture, vats!\n• **" + prompt.take(80) + "**\n• Saved in your gallery (Pictures/Nemo) 🖼️")
                        .put("image", show).put("mime", if (bmp != null) "image/jpeg" else mime)
                        .put("imgPath", f.absolutePath).put("imgMime", mime)
                }
                lastMsg = "The model sent no picture (maybe it was blocked for safety)."
            } catch (e: Exception) { lastMsg = e.javaClass.simpleName }
        }
        val hint = if (lastCode == 429 || lastMsg.contains("quota", true)) "\n• Picture making may need billing switched on for your Gemini key 💳" else ""
        return err("# 😔 Could not paint that\n• " + lastMsg.take(160).ifEmpty { "Please try again" } + hint)
    }
}
