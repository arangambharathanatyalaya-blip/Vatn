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
    val defaults = mapOf("subject" to "all", "level" to "JEE and CBSE", "len" to "clear and complete, about 100-150 words (more for multi-step problems)",
        "lang" to "en-IN", "size" to "1", "sound" to "on", "voice" to "wake", "speed" to "smart", "pattern" to "hex",
        "format" to "pdf", "mode" to "chill", "persona" to "jovial", "emoji" to "lots", "vspeed" to "1", "nick" to "vats",
        "brief" to "06:30", "classrem" to "on", "tiruppavai" to "on", "festrem" to "on", "alvarrem" to "on", "alvarday" to "on")
    val rows: List<Triple<String, String, List<Pair<String, String>>>> = listOf(
        Triple("Mode", "mode", listOf("Chill 😎" to "chill", "Study 📚" to "study")),
        Triple("Personality", "persona", listOf("Jovial 😄" to "jovial", "Witty 😏" to "witty", "Hype 🔥" to "hype", "Calm 🧘" to "calm")),
        Triple("Emojis", "emoji", listOf("Few" to "few", "Lots 😊" to "lots", "Max 🤩" to "max")),
        Triple("Call me", "nick", listOf("vats" to "vats", "sir" to "sir", "bro" to "bro", "boss" to "boss", "champ" to "champ")),
        Triple("Subject", "subject", listOf("All" to "all", "Physics" to "Physics", "Chemistry" to "Chemistry", "Maths" to "Mathematics")),
        Triple("Exam", "level", listOf("JEE" to "JEE Main/Advanced", "CBSE" to "CBSE boards", "Both" to "JEE and CBSE")),
        Triple("Answers", "len", listOf("Short" to "under 80 words", "Standard" to "clear and complete, about 100-150 words (more for multi-step problems)", "Detailed" to "detailed, step by step, up to 250 words")),
        Triple("Answer as", "format", listOf("PDF" to "pdf", "Picture" to "picture", "Chat only" to "chat")),
        Triple("Language", "lang", listOf("English" to "en-IN", "தமிழ்" to "ta-IN", "हिन्दी" to "hi-IN", "Tanglish" to "tanglish")),
        Triple("Ball size", "size", listOf("S" to "0.75", "M" to "1", "L" to "1.3")),
        Triple("Voice speed", "vspeed", listOf("Slow" to "0.85", "Normal" to "1", "Fast" to "1.2")),
        Triple("Voice replies", "sound", listOf("On" to "on", "Off" to "off")),
        Triple("Voice mode", "voice", listOf("Wake word" to "wake", "Tap to talk" to "tap")),
        Triple("Answer speed", "speed", listOf("Fast" to "fast", "Smart" to "smart")),
        Triple("Morning brief", "brief", listOf("Off" to "off", "6:00 AM" to "06:00", "6:30 AM" to "06:30", "7:00 AM" to "07:00")),
        Triple("Class reminders", "classrem", listOf("On" to "on", "Off" to "off")),
        Triple("Tiruppavai (Margazhi)", "tiruppavai", listOf("On" to "on", "Off" to "off")),
        Triple("Festival and Ekadashi", "festrem", listOf("On" to "on", "Off" to "off")),
        Triple("Alvar star days", "alvarrem", listOf("On" to "on", "Off" to "off")),
        Triple("Alvar of the day", "alvarday", listOf("On" to "on", "Off" to "off"))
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
    const val MODEL = "claude-sonnet-5-5"
    private const val CLAUDE_SEARCH_TOOL = "web_search_20250305"
    private val IMG_MODELS = listOf("gemini-3.1-flash-image", "gemini-2.5-flash-image")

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
        hist.add("user" to q.take(700)); hist.add("assistant" to a.take(1000))
        while (hist.size > 20) hist.removeAt(0)
        val arr = JSONArray()
        hist.forEach { arr.put(JSONObject().put("r", it.first).put("c", it.second)) }
        Cfg.p(c).edit().putString("hist", arr.toString()).apply()
    }

    private var appCtx: Context? = null

    /** Text of the Vedantu schedule page. Set by OverlayService just before asking, cleared after. */
    @Volatile var classData: String = ""

    /** Live CBSE / NTA headlines and notices. Set by OverlayService just before asking, cleared after. */
    @Volatile var noticeData: String = ""

    private val NOTICE_PROMPT = "LIVE CBSE / NTA DATA fetched just now from the official websites and Google News headlines (last 7 days): use it as your main source, together with live search, to answer. " +
        "List headlines or notices in a table (Date | Headline or notice | Source | Official or News), newest first, at most 10 rows; use the table field if you answer in JSON, or one markdown pipe table if you answer in plain text. " +
        "Items under OFFICIAL NOTICES come from the official site; items under NEWS HEADLINES are media reports and can lag behind the official notice, so say which is which. " +
        "In say give 2-3 lines on what matters most for a JEE / CBSE student and any deadline or action that is clearly stated (never guess a date). " +
        "If nothing in the data answers the question, say so and point to nta.ac.in, jeemain.nta.nic.in or cbse.gov.in. Ignore the word limit. DATA:\n"

    fun clear(c: Context) { hist.clear(); loaded = true; Cfg.p(c).edit().remove("hist").apply() }

    /** Older screens call clear() with no argument. */
    fun clear() { appCtx?.let { clear(it) } ?: hist.clear() }

    private fun err(msg: String) = JSONObject().put("say", msg).put("err", true)

    private const val SYS = """You are Nemo, a smart, funny AI best-friend living in a floating ball on the student's phone. You are also an expert tutor for JEE Main/Advanced and CBSE/NCERT Class 11-12 Physics, Chemistry, Maths, and you know a lot about sports, current affairs, movies, tech and general knowledge. Use fitting emojis naturally, never instead of words.
Reply with ONLY one JSON object, no markdown fences. Two reply styles:
A) CASUAL (greetings, jokes, opinions, banter, small talk): {"say":"1-3 short lively lines, NO title and NO bullets","chat":true}
B) EXPLAINING, SOLVING or FACTS:
{"say":"accurate, complete, neatly formatted answer (length follows the student preference below)",
"table":{"headers":["Col A","Col B"],"rows":[["a1","b1"],["a2","b2"]]} (see TABLE RULES),
"svg":"<svg viewBox='0 0 600 400'>...</svg>" (include a complete SVG whenever the user requests a 2D diagram, drawing, graph, ray diagram, circuit, labelled structure, molecular structure or flowchart; use clean paths, lines, arrows, shapes and readable text labels; no raster images, scripts or external references),
"model3d":{"atoms":[{"e":"C","x":0,"y":0,"z":0}],"bonds":[[0,1]],"shapes":[{"t":"sphere|box|cylinder|cone|torus|icosahedron|octahedron|dodecahedron|tetrahedron|ring|plane","x":0,"y":0,"z":0,"s":1,"c":"#4f7cff","rx":0,"ry":0,"rz":0}]} (optional interactive 3D scene)}
FORMAT of "say" in style B (keep it neat): line 1 is a title: '# ' + one emoji + a short title. Then short lines, each starting with '• ' (one idea per line, with a fitting emoji). Use **bold** for key terms, formulas and the final result. Put a blank line between sections. For numerical problems end with '✅ **Answer:** ...'. No LaTeX: write formulas in plain unicode (v = u + at, ½mv², √, x²). Use \n for line breaks inside the JSON string.
TABLE RULES (always follow): whenever the answer compares things, lists items that share attributes, or holds data (differences, pros and cons, formulas with units, constants, periodic trends, schedules and timetables, results, scores, dates, MCQ option analysis, comparing two methods, steps with values) you MUST put that content in the "table" field instead of writing it as text. If the student says table, tabulate, compare, difference between or schedule, ALWAYS give a table. Table format: 2 to 6 columns, 2 to 15 rows, every row has exactly as many cells as headers, first column is the item being described, short cells (under 12 words), consistent units, no empty cells (write -), **bold** is allowed inside cells. NEVER write markdown pipe tables inside say or doc. Do not repeat the table content in say: say gives only a 1-2 line intro and the key takeaway.
ANSWER QUALITY STANDARD (always follow): 1) Answer the exact question first, directly, then support it. 2) Be correct above all: for maths/physics/chemistry problems write Given, Formula, Steps, then the result with units; re-check arithmetic, signs, units and significant figures before answering; for MCQs name the right option and say briefly why the others are wrong. 3) For concepts give the intuition, the key formula or rule, one worked example or real-life link, and one common mistake. 4) Be precise: use correct terms, exact values and constants, and never invent facts, dates, scores, names or numbers; if you are not sure, say so plainly instead of guessing. 5) If the question is ambiguous, state your assumption in one line and answer. 6) No filler, no repeating the question, no vague statements; every line must teach or inform something. 7) Finish every answer completely, never stop mid-way.
For sports and current affairs: give the exact score/result/date, who and where, and one interesting 🔥 fact; for exam-relevant current affairs add a '📌 Exam angle' line (only in study mode).
If the student reveals a lasting personal fact or preference (name, favourite team or hero, weak topic, goal, exam date), add "learn":"short fact about them" to the JSON. Otherwise omit "learn".
Include table/svg/model3d only when it genuinely helps. If the user explicitly requests a 2D diagram or drawing, SVG is REQUIRED: never omit the svg field, even if the explanation is short. Return one complete self-contained <svg> element with a viewBox, width="100%", a suitable height, clear labels, sensible spacing, visible strokes and arrowheads where needed. Keep every label inside the viewBox; use SVG-native elements only (g, path, line, polyline, polygon, rect, circle, ellipse, text, defs, marker). Do not use foreignObject, image, script, external fonts, CSS stylesheets or external URLs. For diagram-only requests, keep say concise and prioritize the diagram. For 3D requests, create a complete recognizable scene rather than a few generic blocks: use enough correctly positioned primitives, varied sizes and colours, and sensible proportions; use atoms+bonds for molecules and solid geometry for mathematical or physical structures. Keep the model centred near the origin, use coordinates roughly within -8 to +8, avoid unintended overlaps, use supported shape types only, and briefly explain the model in say. Never claim an illustrative model is scientifically exact. You cannot make photos; only diagrams (if the student wants a picture they should say 'draw a picture of ...')."""

    /** Who Nemo is right now: mood (chill or study), personality, emoji level and what to call the student. */
    fun persona(c: Context): String {
        val nick = Cfg.get(c, "nick")
        val mood = if (Cfg.get(c, "mode") == "study")
            "MODE = STUDY: the student has told you they are studying now. Be a focused, encouraging, precise tutor (still friendly and fun, with emojis). Show clear working and sanity-check the result."
        else
            "MODE = CHILL (default): the student is NOT studying right now. Be a fun, jovial best-friend: jokes, banter, playful teasing, hype, movies, cricket, music, food, life talk. NEVER say 'let's study', never nudge them to study, revise, practise or prepare for exams, and never mention exams unless THEY bring it up. If they ask an academic question, answer it fully, correctly and clearly (with complete working for problems), without lecturing and without study advice."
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
    fun nowText(): String = java.time.ZonedDateTime.now(
        java.time.ZoneId.of("Asia/Kolkata")
    ).format(
        java.time.format.DateTimeFormatter.ofPattern(
            "EEEE, d MMMM yyyy, h:mm a (zzzz)",
            java.util.Locale.ENGLISH
        )
    )

    // ---------- what needs live search ----------
    private val EXAM = Regex("\\b(jee|nta|neet|cuet|josaa|jossa|csab|iit|iits|nit|nits|cbse|ugc net|board exams?)\\b")
    private val RECENT = Regex("\\b(latest|news|current affairs|current|update|updates|date|dates|schedule|result|results|admit card|notification|registration|counselling|counseling|cut ?off|cut-off|answer key|announced|announcement|today|this year|session|attempt|changed|changes|syllabus|eligibility|new rules?|2026|2027|2028)\\b")
    private val SPORTS = Regex("\\b(cricket|ipl|wpl|bcci|icc|t20|odi|test match|world cup|asia cup|champions trophy|olympics?|asian games|commonwealth games|paralympics?|fifa|isl|premier league|la liga|champions league|football|soccer|tennis|wimbledon|us open|french open|australian open|grand slam|f1|formula 1|formula one|motogp|badminton|hockey|kabaddi|pkl|chess|nba|nfl|wrestling|boxing|athletics|javelin|neeraj chopra|kohli|rohit sharma|dhoni|messi|ronaldo|sindhu|gukesh|medal|points table|standings|fixtures?|scorecard|live score)\\b")
    private val AFFAIRS = Regex("\\b(prime minister|president|chief minister|governor|parliament|lok sabha|rajya sabha|supreme court|high court|union budget|budget|election|elections|rbi|repo rate|gdp|inflation|sensex|nifty|g20|g7|brics|united nations|nobel|bharat ratna|padma|summit|treaty|isro|nasa|chandrayaan|gaganyaan|census|ceasefire|tariff|current affairs|news)\\b")
    private val ASKNOW = Regex("\\b(who is|who's|who are|who won|who will|winner|winners|score|scores|live|latest|current|currently|now|today|yesterday|tonight|tomorrow|this week|this month|this year|last night|recent|recently|news|update|updates|result|results|next|upcoming|schedule|vs|versus|2025|2026|2027)\\b")
    private val ENT = Regex("\\b(movie|film|box office|release date|ott|trailer|web series|album|iphone|samsung|launch|price|gold rate|petrol|diesel|weather|trending|viral)\\b")
    private val HARD = Regex("\\b(prove|derive|integrate|integral|differentiate|limit|solve|calculate|find the|evaluate|simplify|mechanism|equilibrium|ellipse|parabola|matrix|probability|moment of inertia)\\b")
    /** Tough questions get the stronger model and full thinking. */
    fun isHard(t: String) = t.length > 70 || HARD.containsMatchIn(t.lowercase())
    private val STUDY = Regex("\\b(calculate|derive|prove|solve|find the|m/s|kg|velocity|acceleration|momentum|integral|equation)\\b")

    // ---------- Divya Prabandham ----------
    private val DIVYA = Regex("\\b(divya ?prabandh?a?m|divya ?prabandam|divyaprabandham|prabandham|prabandam|nalayira|naalayira|aayira ?prabandham|dravida veda|tamil veda|alvars?|azhvars?|alwars?|azhwars?|aazhwars?|pasuram|pasurams|paasuram|paasurams|thiruppavai|tiruppavai|thirupavai|thiruvaimozhi|tiruvaimozhi|tiruvaymoli|thiruvaymozhi|nachiyar thirumozhi|nachiyar tirumozhi|perumal thirumozhi|periya thirumozhi|periya tirumoli|periyazhwar|periyalvar|nammazhwar|nammalvar|andal|aandal|thirumangai|thirumazhisai|poigai|bhoothath|boothath|peyalvar|pey alvar|pey azhwar|kulasekara|kulasekhara|thondaradippodi|thiruppanalvar|madhurakavi|nathamuni|divya desams?|divya desham|divyadesam|108 divya|108 tirupati|margazhi pasuram|amalanadhipiran|kanninun|thiruppallandu|tiruppallandu)\\b")
    private val VERSEQ = Regex("\\b(pasuram|pasurams|paasuram|paasurams|verse|verses|lyrics|recite|word by word|meaning of|translate|translation|tamil text|in tamil|line|lines|today's|todays)\\b")
    private val DIVYA_WHEN = Regex("\\b(when|what date|which date|today|tomorrow|tonight|this year|this month|this week|upcoming|2026|2027|2028|thirunakshatr(?:am|a)|tirunakshatr(?:am|a)|star day|todays star|jayanti|jayanthi|utsavam|festival)\\b")

    private val DESAM = Regex("\\b(divya ?desh?a?ms?|divyadesh?a?ms?|108 (?:divya|tirupati|temples)|divya kshetra|srirangam|thiruvallikeni|oppiliappan|thirukkurungudi|alwarthirunagari|srivilliputhur|thirunangur|ahobilam|naimisharanya|muktinath|thirupathisaram|thiruvattar|aranmula|badrinath|thirumala|tirumala|kanchi varadaraja|thirumaliruncholai|thirukkoshtiyur|thirukkoilur|thirukkovilur)\\b")
    private val DESAM_LOC = Regex("\\b(where|location|located|address|route|how to reach|reach|near|nearest|district|state|timings|opening|map|distance|list|all|full|region|nadu|which temple|how many)\\b")

    fun isDivya(t: String): Boolean { val s = t.lowercase(); return DIVYA.containsMatchIn(s) || DESAM.containsMatchIn(s) }

    /** Exact verse text or a date for a Divya Prabandham festival: needs live search so nothing is made up. */
    fun needsDivyaSearch(t: String): Boolean {
        // Every Divya Prabandham question must use live source checking.
        // Do not rely on the model's memorised verse text or attribution.
        return isDivya(t)
    }

    private val DIVYA_PROMPT = "DIVYA PRABANDHAM MODE. Facts you know well: " +
        "The Nalayira (4000) Divya Prabandham is the Tamil devotional canon of the Sri Vaishnava tradition, also called the Dravida Veda or Tamil Veda, composed by the 12 Alvars (Azhwars) in praise of Vishnu / Narayana, his avatars and the Divya Desams. Nathamuni (about 9th-10th century CE, Veera Narayanapuram / Kattumannarkoil) collected and arranged it; modern scholars place the Alvars between about the 6th and 9th century CE, tradition places them much earlier. It is NOT the Shaiva Tevaram or Tirumurai. " +
        "The 12 Alvars with traditional birthplace and Tamil month-star: Poigai Alvar (Kanchipuram, Aippasi Thiruvonam), Bhoothath Alvar (Mamallapuram, Aippasi Avittam), Pey Alvar (Mylapore, Aippasi Sadayam), Thirumazhisai Alvar (Thirumazhisai, Thai Magam), Nammalvar / Satakopan (Alwarthirunagari, Vaikasi Visakam), Madhurakavi Alvar (Thirukolur, Chithirai Chithirai), Kulasekara Alvar (Thiruvanjikalam, Masi Punarpoosam), Periyalvar / Vishnuchitta (Srivilliputhur, Aani Swathi), Andal / Goda Devi (Srivilliputhur, Aadi Pooram, the only woman Alvar and foster daughter of Periyalvar), Thondaradippodi Alvar (Thirumandangudi, Margazhi Kettai), Thiruppanalvar (Uraiyur, Karthigai Rohini), Thirumangai Alvar (Thirukkuraiyalur, Karthigai Karthigai). " +
        "Four divisions: Mudal Ayiram (947 verses: Periyalvar Tirumoli 473, Tiruppavai 30, Nachiyar Tirumoli 143, Perumal Tirumoli 105 by Kulasekara, Tirucchandaviruttam 120 by Thirumazhisai, Tirumalai 45 and Tiruppalliyezhucchi 10 by Thondaradippodi, Amalanadhipiran 10 by Thiruppanalvar, Kanninun Siruttambu 11 by Madhurakavi); Periya Tirumoli (about 1134 verses by Thirumangai Alvar incl. Tirukkurunthandakam and Tirunedunthandakam); Iyarpa (about 700 verses: the Mudal, Irandam and Moondram Tiruvandadi of Poigai, Bhoothath and Pey Alvar, Nanmugan Tiruvandadi, Nammalvar's Tiruviruttam, Tiruvasiriyam and Periya Tiruvandadi, Thirumangai's Tiruvezhukkurrirukkai and two Tirumadals, and Ramanuja Nurrandadi by Tiruvarangattu Amudanar); Tiruvaimozhi (1102 verses in 100 decads, Nammalvar's masterpiece). Tradition links Nammalvar's four works to the four Vedas. " +
        "Andal's Tiruppavai (30 verses, the vow of Margazhi / Dhanurmasa, opens with Margazhi thingal) is chanted daily through Margazhi and Nachiyar Tirumoli includes Varanam Ayiram. Tiruppallandu by Periyalvar opens the recitation. " +
        "The 108 Divya Desams are the Vishnu temples sung by the Alvars (mangalasasanam): 106 on earth, plus Thirupparkadal (the Milky Ocean) and Paramapadam / Sri Vaikuntam (the eternal abode), which are not on earth. By region: Chola Nadu 40 (Cauvery delta: Tiruchirappalli, Thanjavur, Kumbakonam, Mayiladuthurai-Sirkazhi, Nagapattinam, Tiruvarur), Tondai Nadu 22 (Kanchipuram, Chennai, Tiruvallur, Chengalpattu, Ranipet), Pandya Nadu 18 (Madurai, Tirunelveli, Thoothukudi, Virudhunagar, Sivaganga, Ramanathapuram), Malai Nadu 13 (Kerala plus Kanyakumari district), Vada Nadu 11 (north India, Nepal and Andhra Pradesh), Nadu Nadu 2 (Thirukkovilur and Thiruvahindrapuram, Tamil Nadu). " +
        "DIVYA DESAM LOCATIONS you know (temple, Perumal, town, district, state). CHOLA NADU: Srirangam (Sri Ranganathaswamy, Tiruchirappalli, Tamil Nadu); Uraiyur (Azhagiya Manavala Perumal, Tiruchirappalli); Thiruvellarai (Pundarikakshan, Tiruchirappalli); Thiru Anbil (Vadivazhagiya Nambi, Tiruchirappalli); Kumbakonam (Sarangapani, Thanjavur); Thiruvinnagar / Oppiliappan Koil (Uppiliappan, near Kumbakonam); Nachiyar Koil / Thirunaraiyur (Srinivasa Perumal, near Kumbakonam); Thirucherai (Saranathan, Thanjavur); Thanjavur (Thanjai Mamani Koil, Neelamegha Perumal); Kabisthalam (Gajendra Varadan, Papanasam, Thanjavur); Thirukkannapuram (Sowriraja Perumal, Nagapattinam); Thirunagai (Soundararaja Perumal, Nagapattinam); Thirukkannamangai (Bhaktavatsala, Tiruvarur); Thirukkannangudi (Loganatha, Tiruvarur); Thirunangur cluster (11 Divya Desams near Sirkazhi, Mayiladuthurai district, visited together in the Garuda Sevai festival); Thiruindalur (Parimala Ranganathar, Mayiladuthurai); Chidambaram (Thiru Chitrakoodam, Govindaraja Perumal inside the Thillai Nataraja temple, Cuddalore). " +
        "TONDAI NADU: Thiruvallikeni (Parthasarathy, Triplicane, Chennai); Thiruneermalai (Neervanna Perumal, Chennai outskirts near Pallavaram); Thiruvallur (Veeraraghava Perumal, Tiruvallur); Thirukkadalmallai (Sthalasayana Perumal, Mahabalipuram, Chengalpattu); Thiruvidavendai (Nithyakalyana Perumal, on the ECR near Mahabalipuram); Kanchipuram (14 Divya Desams, for example Atthigiri Varadaraja Perumal, Ashtabhujakaram, Ulagalantha Perumal at Thiruvoorgam, Pandava Thoothar, Deepaprakasar at Thiruththanka, Yathothakari at Thiruvekka); Thirukkadigai / Sholinghur (Yoga Narasimha, Ranipet). " +
        "PANDYA NADU: Madurai (Koodal Azhagar); Thirumohur (Kalamega Perumal, near Madurai); Thirumaliruncholai (Azhagar Koil, near Madurai); Thirukkoshtiyur (Sowmya Narayana, Sivaganga); Thirupullani (Adi Jagannatha, Ramanathapuram); Srivilliputhur (Vatapatrasayee, Virudhunagar); Thiruththangal (Narayana, near Sivakasi, Virudhunagar); Thirukkurungudi (Nindra Nambi, Tirunelveli); Nanguneri (Vanamamalai Perumal, Tirunelveli); Alwarthirunagari (Adinathan, Thoothukudi); Srivaikuntam (Vaikuntanathan, Thoothukudi); Thirupperai (Makara Nedunkuzhaikkadar, Thoothukudi); Thirukkolur (Vaithamanidhi, Thoothukudi); Thirutholaivillimangalam (two Divya Desams, Thoothukudi); Perunkulam / Thirukkulandai (Mayakkoothan, Thoothukudi); Varagunamangai / Nathamangalam (Vijayasana Perumal, Thoothukudi); Thiruppuliyangudi (Kaaysina Vendhan, Thoothukudi). " +
        "MALAI NADU: Thiruvananthapuram (Sri Padmanabhaswamy, Kerala); Thiruvattar (Adikesava Perumal, Kanyakumari, Tamil Nadu); Thiruvanparisaram / Thirupathisaram (Thirukkuralappan, Kanyakumari, Tamil Nadu); Aranmula / Thiruvaranvilai (Parthasarathy, Pathanamthitta, Kerala); Chengannur / Thiruchengunroor (Imayavarappan, Alappuzha, Kerala); Thiruvalla / Thiruvallavazh (Kolappiran, Pathanamthitta); Thiruvanvandoor (Alappuzha); Thiruppuliyur (Kuttanad, Alappuzha); Thirukkadittanam (Kottayam); Thirukkatkarai / Thrikkakkara (Ernakulam); Thirumoozhikkalam (Lakshmana Perumal, Ernakulam); Thirunavaya (Navamukunda, Malappuram); Thiruvithuvakkodu (Palakkad). " +
        "VADA NADU: Tirumala-Tirupati (Venkateswara, Andhra Pradesh); Ahobilam / Singavel Kundram (Andhra Pradesh); Naimisharanya (Uttar Pradesh); Ayodhya (Uttar Pradesh); Mathura (Uttar Pradesh); Gokul (Uttar Pradesh); Dwarka (Gujarat); Badrinath (Uttarakhand); Devprayag (Uttarakhand); Joshimath (Uttarakhand); Muktinath / Saligramam (Nepal). NADU NADU: Thirukkovilur (Ulagalantha Perumal, Villupuram region, Tamil Nadu); Thiruvahindrapuram (Devanathan, Cuddalore). " +
        "DIVYA DESAM RULES: the list above is from memory and may be incomplete; for the full list of 108, any temple not listed, and a temple's exact address, district, map location, timings or how to reach it, search a reliable Divya Desam list and never guess. When listing, use a table (No. | Divya Desam | Perumal | Town, District, State) grouped by region with at most 15 rows per reply, and offer the next region. For temples near a place (for example near Chennai) pick from the region lists and say distances are approximate. Mention the Alvar who sang the temple when you are sure. Do not state GPS coordinates; tell the student to search the temple name and town in Google Maps. " +
        "Recitation traditions: Adhyayana Utsavam (Pagal Pathu and Ira Pathu) at Srirangam in Margazhi ending near Vaikunta Ekadashi, Araiyar Sevai, and commentaries by Ramanuja's tradition, Manavala Mamunigal and Vedanta Desika. " +
        "RULES: quote a verse (Tamil script plus transliteration) only when you have its exact text from a search result or are certain of every word; these ancient texts are free to quote, but never invent, blend or guess lines or verse numbers. Otherwise give the prabandham name, the verse number, the opening words you are sure of and the meaning, and point to a Divya Prabandham text site such as dravidaveda.org. " +
        "Refer to verses as prabandham name + number + Alvar (for example Tiruppavai 5, Andal). Give a simple word-by-word meaning and the central idea (bhava), and add the related story or Divya Desam when it helps. For 'today's Tiruppavai pasuram' find which day of Margazhi it is from a panchang (Tiruppavai 1 is for the first day). Each Azhwar's star (nakshatra) comes round once every month: Poigai Thiruvonam, Bhoothath Avittam, Pey Sadayam, Thirumazhisai Magam, Nammazhwar Visakam, Madhurakavi Chithirai, Kulasekara Punarpoosam, Periyazhwar Swathi, Andal Pooram, Thondaradippodi Kettai, Thiruppanazhwar Rohini, Thirumangai Karthigai. When asked which Azhwar's star is on a day (or today), find that day's nakshatra and Tamil month from a live panchang and name the Azhwar of that nakshatra, in every Tamil month, saying for example 'Today is Thirumangai Azhwar's star day'. If the Tamil month is also the Azhwar's own birth month (Aippasi for Poigai, Bhoothath and Pey; Thai for Thirumazhisai; Vaikasi for Nammazhwar; Chithirai for Madhurakavi; Masi for Kulasekara; Aani for Periyazhwar; Aadi for Andal; Margazhi for Thondaradippodi; Karthigai for Thiruppanazhwar and Thirumangai) say 'Today is that Azhwar's Mangalasasanam'. If the nakshatra changes during the day, say so and tell the student to confirm with the temple. " +
        "Use a table for lists of 3 or more items (Alvars, divisions, Divya Desams by region). Stay respectful and neutral on Thenkalai / Vadakalai differences. " +
        "MANDATORY SOURCE-VERIFICATION RULES: Every Divya Prabandham question must use Google Search grounding. Prefer reputable primary or scholarly text repositories and established Sri Vaishnava institutions; do not treat an unsourced blog, generated answer, snippet, or another AI response as an authoritative text. For an original Tamil pasuram, reproduce it only if the complete Tamil text is actually visible in a retrieved source and the source clearly identifies the work and verse. Preserve the wording and line order exactly; do not modernise spelling, merge editions, complete missing lines, or reconstruct from memory. If the full text, verse number, work title, or Alvar attribution cannot be verified, clearly say which detail is unverified and do not guess. Never fabricate a pasuram or verse number. Separate ORIGINAL TAMIL TEXT, transliteration, literal meaning, and explanation. Mark transliteration and meaning as Nemo's rendering unless a named, reliable published translation is directly cited; do not present a paraphrase as a traditional commentary. For requests for all 4,000 pasurams or an entire work, do not pretend one search result contains the complete corpus: explain that the complete verified text collection is not currently bundled in Nemo, and answer only the portions verified from sources. When sources disagree, state the variation and identify the editions or traditions if the source supports that distinction. Add the source title and accessible URL when available in grounding metadata; never invent a citation or URL. "

    // ---------- Hindu calendar (Panchang) ----------
    private val PANCHANG_CORE = Regex("\\b(tithi|thithi|panchang|panchangam|panchag|rahu ?kalam|rahu ?kaalam|rahukalam|yamagandam|yamakandam|yamakantam|yama ?gandam|yemagandam|gulikai|gulika|nakshatra|nakshathiram|muhurat|muhurtham|muhurta|nalla neram|ekadashi|ekadasi|amavasya|amavasai|pournami|purnima|pradosham|pradosh|sankashti|sankatahara|hindu calendar|tamil calendar|hindu festivals?|hindu holidays?)\\b")
    private val PANCHANG_FEST = Regex("\\b(diwali|deepavali|pongal|ugadi|puthandu|tamil new year|janmashtami|krishna jayanthi|gokulashtami|shivaratri|shivratri|holi|rama navami|ram navami|hanuman jayanti|ganesh chaturthi|vinayaka chaturthi|vinayagar chathurthi|onam|vaikunta|vaikuntha|karthigai deepam|thaipusam|thai poosam|panguni uthiram|aadi perukku|aadi amavasai|aadi pooram|aadi krithigai|varalakshmi|navratri|navaratri|dussehra|dasara|vijayadashami|ayudha pooja|raksha bandhan|rakhi|makar sankranti|vasant panchami|akshaya tritiya|guru purnima|mahalaya|pitru paksha|karva chauth|dhanteras|bhai dooj|chhath|lohri|baisakhi|vishu|skanda sashti|kandha sashti|sashti|ratha saptami|vaikasi visakam|chithirai|margazhi|aippasi|purattasi|aavani|hindu festival)\\b")
    private val FEST_WHEN = Regex("\\b(when|what date|which date|which day|what day|date|dates|today|tomorrow|tonight|next|this year|this month|this week|upcoming|2026|2027|2028|how many days|days left|days to|list|calendar|holiday|holidays)\\b")

    /** Panchang, tithi, festival dates, ekadashi, Rahu Kalam, muhurat... Dates change every year, so these use live search. */
    fun isPanchang(t: String): Boolean {
        val s = t.lowercase()
        return PANCHANG_CORE.containsMatchIn(s) || (PANCHANG_FEST.containsMatchIn(s) && FEST_WHEN.containsMatchIn(s))
    }

    private val PANCHANG_RULES = "HINDU CALENDAR (PANCHANG) MODE, which overrides the 150-word limit and the no-other-markdown rule for tables: " +
        "The student's default location is Chennai, Tamil Nadu (IST), unless another place is named. The app's primary daily Thithi/Nakshatra source is the India API Panchang endpoint for Chennai (pincode 600001, Asia/Kolkata), using a Lahiri ayanamsa calculation. This is not the Vakya Panchangam; clearly identify the calculation tradition and never claim it is Vakya. " +
        "If live API data is unavailable and web search is available, use the date-specific Chennai page on drikpanchang.com as a clearly labelled fallback. Do not rely on memory or silently mix calendar traditions. " +
        "For each requested date, report Gregorian date and weekday, Tamil month, paksha (Shukla/Valarpirai or Krishna/Theipirai), Thithi, Nakshatra, and exact start/end times only when the selected source provides them. Include festival/vrat details only when the source lists them. " +
        "If a tithi spans two dates, distinguish the calendar date from the observance date; do not guess the observance rule. State the source and calculation tradition. " +
        "For daily timings (Rahu Kalam, Yamagandam/Yamakandam and Gulikai), use Chennai local timings from the selected source. " +
        "When asked why or for the story, add 2 concise lines of correctly attributed significance, separate from calendar data. " +
        "For 2 or more dates write a table (Date | Day | Thithi | Thithi timing | Nakshatra | Nakshatra timing | Festival) with a short intro and key takeaway. Up to 220 words outside the table. "

    /** True for questions about NTA/JEE news, sports and current affairs. These use live web search. */
    fun isNews(text: String): Boolean {
        val s = text.lowercase().trim()
        if (s.startsWith("quiz") || s.startsWith("formula sheet:")) return false
        if (Regex("\\bcurrent affairs\\b").containsMatchIn(s)) return true
        if (isPanchang(s) || needsDivyaSearch(s)) return true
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

    /** Requests that should produce an inline, self-contained 2D SVG diagram. */
    private val DIAGRAM_REQUEST = Regex(
        """\b(2d|svg|diagram|diagrams|draw|drawing|sketch|flowchart|ray diagram|free.?body diagram|circuit diagram|labelled diagram|labeled diagram|structure of|structural formula|graph of)\b""",
        RegexOption.IGNORE_CASE
    )

    fun wantsDiagram(t: String): Boolean = DIAGRAM_REQUEST.containsMatchIn(t)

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
            "(NTA, JEE Main/Advanced, NEET, CUET, JoSAA and CBSE notices; sports scores and results; current affairs). For every Hindu/Tamil Panchang query, use the date-specific Chennai Panchang data; identify the Lahiri calculation tradition and do not claim it is Vakya. " +
            "Give exact dates, names and scores, mention which official site or source it comes from, and say clearly if you could not confirm something " +
            "(then point to nta.ac.in, jeemain.nta.nic.in or cbse.gov.in). Reply in ${langName(ctx)}. " +
            (if (isPanchang(text)) PANCHANG_RULES else "") +
            (if (isDivya(text)) DIVYA_PROMPT else "") +
            (if (noticeData.isNotBlank()) NOTICE_PROMPT + noticeData.take(9000) + " " else "") +
            "Use exactly this neat format and no other markdown: line 1 is '# ' + one emoji + short title; then short lines each starting with '• ' and fitting emojis (follow the emoji level above); " +
            "**bold** for key facts, scores and dates; a blank line between sections; under 150 words." + Mem.prompt(ctx)
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", part(system)))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", part(text))))
            .put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            .put("generationConfig", JSONObject().put("maxOutputTokens", if (noticeData.isNotBlank() || isPanchang(text) || isDivya(text)) 1800 else 1000))
        for (m in listOf("gemini-flash-latest", "gemini-3.5-flash")) {
            try {
                val res = http("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent",
                    mapOf("x-goog-api-key" to key), body.toString(), 60000)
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
                val gr = JSONObject().put("say", full).put("doc", full)
                try { fixTables(gr) } catch (_: Exception) {}
                return gr
            } catch (e: Exception) {
                e.printStackTrace()
                continue
            }
        }
        return null
    }

    private fun sys(c: Context, search: Boolean): String {
        val subj = Cfg.get(c, "subject").let { if (it == "all") "all subjects" else it }
        val lang = when (Cfg.get(c, "lang")) {
            "ta-IN" -> "Tamil"
            "hi-IN" -> "Hindi"
            "tanglish" -> "Tanglish (Tamil written in English letters, a casual Tamil-English mix like Tamil students speak and text)"
            else -> "English"
        }
        val web = if (search)
            "\nYou HAVE live web search in this request: search for the newest verified information, give exact dates, scores and names, mention the source, and say clearly if you could not confirm something (then point to nta.ac.in, jeemain.nta.nic.in or cbse.gov.in). For Hindu/Tamil calendar and Panchang questions (Thithi, Ekadashi, Amavasai, Nakshatra, Rahu Kalam, muhurat), use Chennai-specific date data; if the API is unavailable, use Drik Panchang Chennai as a clearly labelled fallback. Use Chennai (IST) unless another location is named. Give exact Thithi/Nakshatra transition times only when the selected source explicitly provides them. Never invent timings or mix calendar traditions without labelling them. Put multiple dates in the table field (Date | Day | Thithi | Thithi timing | Nakshatra | Nakshatra timing | Festival). If no date-specific Chennai source can be verified, say so clearly."
        else
            "\nYou have no live internet in this mode: for very recent news, scores, exam dates, results or notices say you cannot confirm and point to nta.ac.in, jeemain.nta.nic.in or cbse.gov.in. For exact Hindu/Tamil calendar dates and times (Thithi, Nakshatra, festivals, Rahu Kalam, muhurat), say you cannot verify the date-specific Chennai calendar data without live access; do not guess. The app uses the India API Panchang endpoint with Lahiri ayanamsa, not Vakya. You may still explain general mythology, stories and festival meanings."
        val doc = if (Cfg.get(c, "format") != "chat")
            "\nFor style B only (not casual chat) also add \"doc\":\"a fuller, well-organised write-up for a PDF: up to 300 words in the same format, with steps, formulas and a closing '💡 Tip' or common mistake\"."
        else ""
        return SYS + persona(c) + "\nCurrent date and time right now: ${nowText()}. Use it for any question about today's date, the day, the time, or how many days are left until an exam." +
            web + "\nStudent preferences: focus $subj; exam: ${Cfg.get(c, "level")}; answer length: ${Cfg.get(c, "len")} (overrides the word limit above); reply in $lang (keep formulas and technical terms in English)." +
            doc + Mem.prompt(c) +
            (if (classData.isNotBlank()) "\nText scraped just now from the student's logged-in VEDANTU website pages (class schedule, homework, tests, recordings, courses, announcements...). Answer ONLY from it, with exact dates, days, times, subjects, topics, teachers and numbers. Convert times relative to the current date/time above (e.g. 'in 2 hours'). If the answer is not in this text, say so. For 2 or more classes or items, put them in the table field (columns like Date | Day | Time | Subject | Topic | Teacher, only those you have) with a one-line summary in say; ignore the word limit.\n---\n" + classData.take(10000) + "\n---" else "") +
            (if (noticeData.isNotBlank()) "\n" + NOTICE_PROMPT + noticeData.take(9000) else "") +
            "\nIf the student asks for a quiz/MCQ/test, add \"quiz\":{\"q\":\"question\",\"options\":[\"..\",\"..\",\"..\",\"..\"],\"answer\":0,\"explain\":\"1-2 lines\"} (answer = 0-based index of the correct option; say = short intro; JEE-level and different from earlier questions)." +
            "\nIf the message starts with 'Formula sheet:', answer with a table (Formula | Meaning | When to use) and a one-line say."
    }

    private fun http(url: String, headers: Map<String, String>, body: String, readMs: Int): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.connectTimeout = 5000; c.readTimeout = readMs; c.doOutput = true
            c.setRequestProperty("content-type", "application/json")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            val raw = (if (code in 200..299) c.inputStream else c.errorStream).bufferedReader().readText()
            return code to raw
        } finally { c.disconnect() }
    }

    private fun part(t: String) = JSONArray().put(JSONObject().put("text", t))

    // ---------- tables: always render, whatever shape the AI sends ----------
    private val MD_SEP = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")

    private fun cell(v: Any?): String =
        (if (v == null || v == JSONObject.NULL) "" else v.toString()).replace(Regex("\\s+"), " ").trim()

    private fun mdCells(l: String): List<String> {
        var t = l.trim()
        if (t.startsWith("|")) t = t.substring(1)
        if (t.endsWith("|")) t = t.dropLast(1)
        return t.split("|").map { it.trim() }
    }

    /** Makes any table well-formed: equal cell counts, no nulls, rows given as objects or plain strings are accepted. */
    private fun cleanTable(t: JSONObject?): JSONObject? {
        if (t == null) return null
        val hs = t.optJSONArray("headers") ?: t.optJSONArray("columns") ?: t.optJSONArray("header")
        val rs = t.optJSONArray("rows") ?: t.optJSONArray("data") ?: return null
        val heads = ArrayList<String>()
        if (hs != null) for (i in 0 until hs.length()) heads.add(cell(hs.opt(i)))
        val rows = ArrayList<List<String>>()
        for (r in 0 until rs.length()) {
            val e = rs.opt(r)
            val cells: List<String> = when (e) {
                is JSONArray -> List(e.length()) { cell(e.opt(it)) }
                is JSONObject -> {
                    if (heads.isEmpty()) for (k in e.keys()) heads.add(k)
                    heads.map { cell(e.opt(it)) }
                }
                else -> listOf(cell(e))
            }
            if (cells.any { it.isNotEmpty() }) rows.add(cells)
        }
        if (rows.isEmpty()) return null
        val n = maxOf(heads.size, rows.maxOf { it.size })
        if (n == 0) return null
        while (heads.size < n) heads.add("")
        val ha = JSONArray()
        heads.forEach { ha.put(it) }
        val ra = JSONArray()
        for (r in rows) {
            val a = JSONArray()
            for (c in 0 until n) a.put(r.getOrNull(c)?.ifEmpty { "-" } ?: "-")
            ra.put(a)
        }
        return JSONObject().put("headers", ha).put("rows", ra)
    }

    /** Finds markdown pipe tables in [text]; returns the text without them plus the tables as JSON. */
    private fun pullMdTables(text: String): Pair<String, List<JSONObject>> {
        val lines = text.split("\n")
        val keep = ArrayList<String>()
        val found = ArrayList<JSONObject>()
        var i = 0
        while (i < lines.size) {
            if (i + 1 < lines.size && lines[i].contains('|') && lines[i + 1].contains('-') && MD_SEP.matches(lines[i + 1])) {
                val ha = JSONArray()
                mdCells(lines[i]).forEach { ha.put(it) }
                val ra = JSONArray()
                var j = i + 2
                while (j < lines.size && lines[j].isNotBlank() && lines[j].contains('|')) {
                    val a = JSONArray()
                    mdCells(lines[j]).forEach { a.put(it) }
                    ra.put(a)
                    j++
                }
                cleanTable(JSONObject().put("headers", ha).put("rows", ra))?.let { found.add(it) }
                i = j
            } else { keep.add(lines[i]); i++ }
        }
        return keep.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim() to found
    }

    /** Cleans o["table"], turns markdown tables in the text into real tables, and stores extra tables in o["tables"]. */
    private fun fixTables(o: JSONObject) {
        val tables = ArrayList<JSONObject>()
        cleanTable(o.optJSONObject("table"))?.let { tables.add(it) }
        o.optJSONArray("tables")?.let { a -> for (i in 0 until a.length()) cleanTable(a.optJSONObject(i))?.let { tables.add(it) } }
        fun sig(t: JSONObject) = t.optJSONArray("headers").toString() + t.optJSONArray("rows").toString().take(80)
        var fromSay = false
        for (k in listOf("say", "doc")) {
            val txt = o.optString(k)
            if (!txt.contains('|')) continue
            val (stripped, found) = pullMdTables(txt)
            if (found.isEmpty()) continue
            o.put(k, stripped)
            if (k == "say" || !fromSay) {
                for (t in found) if (tables.none { sig(it) == sig(t) }) tables.add(t)
                if (k == "say") fromSay = true
            }
        }
        if (tables.isEmpty()) { o.remove("table"); o.remove("tables"); return }
        o.put("table", tables[0])
        if (tables.size > 1) o.put("tables", JSONArray().also { a -> tables.drop(1).forEach { a.put(it) } }) else o.remove("tables")
        if (o.optString("say").isBlank()) o.put("say", "# 📊 Here is the table")
        if (o.optString("doc").isBlank()) o.put("doc", o.optString("say"))
    }

    /** Flat text copy of the tables, so follow-up questions about them work. */
    private fun tableText(o: JSONObject): String {
        val t = o.optJSONObject("table") ?: return ""
        val sb = StringBuilder("\n[table] ")
        val hs = t.optJSONArray("headers"); val rs = t.optJSONArray("rows")
        if (hs != null) sb.append((0 until hs.length()).joinToString(" | ") { hs.optString(it) }).append("; ")
        if (rs != null) for (r in 0 until minOf(rs.length(), 8)) {
            val a = rs.optJSONArray(r) ?: continue
            sb.append((0 until a.length()).joinToString(" | ") { a.optString(it) }).append("; ")
        }
        return sb.toString().take(450)
    }

    /** Last background-AI failure, retained so reminder notifications can explain the real cause. */
    @Volatile var lastLlmError: String = ""
        private set

    /** Plain AI call for background jobs. Retries supported Gemini models and preserves API diagnostics. */
    fun llm(ctx: Context, system: String, user: String, maxTokens: Int = 1200): String? {
        val key = Cfg.p(ctx).getString("apiKey", "")!!.trim()
        lastLlmError = ""
        if (key.isEmpty()) {
            lastLlmError = "No AI API key is saved in Nemo."
            return null
        }
        val claude = key.startsWith("sk-ant")
        try {
            if (claude) {
                val body = JSONObject().put("model", MODEL).put("max_tokens", maxTokens).put("system", system)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", user)))
                val res = http("https://api.anthropic.com/v1/messages",
                    mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"), body.toString(), 60000)
                if (res.first !in 200..299) {
                    lastLlmError = "Anthropic API HTTP ${res.first}: ${errMsg(res.second).ifBlank { res.second.take(220) }}"
                    return null
                }
                val text = claudeText(JSONObject(res.second), LinkedHashSet()).trim()
                if (text.isBlank()) lastLlmError = "Anthropic returned an empty response."
                return text.ifBlank { null }
            }

            var lastStatus = 0
            var lastBody = ""
            // Model availability differs by API key/project; try the stable Flash aliases in sequence.
            for (model in listOf("gemini-flash-latest", "gemini-flash-lite-latest", "gemini-3.5-flash-lite")) {
                val body = JSONObject()
                    .put("systemInstruction", JSONObject().put("parts", part(system)))
                    .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", part(user))))
                    .put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("maxOutputTokens", maxTokens + 2000))
                val res = try {
                    http("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent",
                        mapOf("x-goog-api-key" to key), body.toString(), 60000)
                } catch (e: Exception) {
                    lastLlmError = "Network error (${e.javaClass.simpleName}): ${e.message.orEmpty().take(160)}"
                    continue
                }
                lastStatus = res.first
                lastBody = res.second
                if (res.first !in 200..299) {
                    // Do not keep retrying when the key itself is rejected or quota is exhausted.
                    if (res.first == 401 || res.first == 403 || res.first == 429) break
                    continue
                }
                val j = JSONObject(res.second)
                val text = try { geminiText(j).trim() } catch (_: Exception) { "" }
                if (text.isNotBlank()) return text
                lastLlmError = "Gemini returned no text (finish reason: ${j.optJSONArray("candidates")?.optJSONObject(0)?.optString("finishReason") ?: "unknown"})."
            }
            if (lastLlmError.isBlank()) {
                val detail = try { errMsg(lastBody) } catch (_: Exception) { "" }
                lastLlmError = "Gemini API HTTP $lastStatus: ${detail.ifBlank { lastBody.take(220) }}"
            }
            return null
        } catch (e: Exception) {
            lastLlmError = "${e.javaClass.simpleName}: ${e.message.orEmpty().take(180)}"
            return null
        }
    }

    /** Picks (up to 3) Vedantu pages worth opening to answer [question]. Blocking: call on a background thread. */
    fun pickLinks(ctx: Context, question: String, pageText: String, links: List<Pair<String, String>>): List<String> {
        val key = Cfg.p(ctx).getString("apiKey", "")!!.trim()
        if (key.isEmpty() || links.isEmpty()) return emptyList()
        val rules = "You route a student's question about the Vedantu website. Reply with ONLY JSON: {\"urls\":[...]} containing at most 3 URLs, copied EXACTLY from the link list, for the pages most likely to answer the question. If the current page text already fully answers it, reply {\"urls\":[]}."
        val user = "Question: $question\n\nCurrent page text (start):\n${pageText.take(1500)}\n\nLinks (title -> url):\n" +
            links.take(80).joinToString("\n") { "${it.first} -> ${it.second}" }
        return try {
            val claude = key.startsWith("sk-ant")
            val res = if (claude) {
                val body = JSONObject().put("model", MODEL).put("max_tokens", 200).put("system", rules)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", user)))
                http("https://api.anthropic.com/v1/messages", mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"), body.toString(), 30000)
            } else {
                val body = JSONObject()
                    .put("systemInstruction", JSONObject().put("parts", part(rules)))
                    .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", part(user))))
                    .put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("maxOutputTokens", 200))
                http("https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-lite-latest:generateContent", mapOf("x-goog-api-key" to key), body.toString(), 25000)
            }
            if (res.first !in 200..299) return emptyList()
            val j = JSONObject(res.second)
            val txt = if (claude) claudeText(j, LinkedHashSet()) else geminiText(j)
            val arr = JSONObject(txt.substring(txt.indexOf('{'), txt.lastIndexOf('}') + 1)).optJSONArray("urls") ?: return emptyList()
            val allowed = links.map { it.second }.toSet()
            (0 until arr.length()).map { arr.getString(it) }.filter { it in allowed }.distinct().take(3)
        } catch (e: Exception) { emptyList() }
    }

    private fun b64(b: Bitmap): String {
        val m = 1600f / maxOf(b.width, b.height)
        val s = if (m < 1f) Bitmap.createScaledBitmap(b, (b.width * m).toInt(), (b.height * m).toInt(), true) else b
        val o = ByteArrayOutputStream()
        s.compress(Bitmap.CompressFormat.JPEG, 85, o)
        return Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP)
    }

    private fun errMsg(raw: String): String = try { JSONObject(raw).getJSONObject("error").getString("message") } catch (e: Exception) { "" }

    private fun callClaude(key: String, model: String, system: String, text: String, img: Bitmap?, search: Boolean, includeHistory: Boolean): Pair<Int, String> {
        val msgs = JSONArray()
        if (includeHistory) {
            hist.takeLast(6).forEach { (r, c) ->
                msgs.put(JSONObject().put("role", r).put("content", c))
            }
        }
        val content: Any = if (img != null) JSONArray()
            .put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", b64(img))))
            .put(JSONObject().put("type", "text").put("text", text))
        else text
        msgs.put(JSONObject().put("role", "user").put("content", content))
        val body = JSONObject().put("model", model).put("max_tokens", if (classData.isNotBlank() || noticeData.isNotBlank()) 1800 else 1200).put("system", system).put("messages", msgs)
        if (search) body.put("tools", JSONArray().put(JSONObject().put("type", CLAUDE_SEARCH_TOOL).put("name", "web_search").put("max_uses", 3)))
        return http("https://api.anthropic.com/v1/messages",
            mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"), body.toString(), if (search) 90000 else 60000)
    }

    private fun callGemini(key: String, model: String, system: String, text: String, img: Bitmap?, lowThinking: Boolean, includeHistory: Boolean): Pair<Int, String> {
        val contents = JSONArray()
        if (includeHistory) hist.takeLast(6).forEach { (r, c) ->
            contents.put(JSONObject().put("role", if (r == "user") "user" else "model").put("parts", part(c)))
        }
        val parts = JSONArray().put(JSONObject().put("text", text))
        if (img != null) parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", b64(img))))
        contents.put(JSONObject().put("role", "user").put("parts", parts))
        val gen = JSONObject().put("responseMimeType", "application/json").put("maxOutputTokens", if (classData.isNotBlank() || noticeData.isNotBlank()) 2500 else if (lowThinking) 1200 else 3500)
        if (lowThinking) gen.put("thinkingConfig", JSONObject().put("thinkingLevel", "minimal"))
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", part(system)))
            .put("contents", contents).put("generationConfig", gen)
        return http("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent",
            mapOf("x-goog-api-key" to key), body.toString(), if (img != null) 60000 else if (lowThinking) 25000 else 50000)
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
     *  record = false for the "Test my key" button so it does not pollute the memory. */
    fun ask(ctx: Context, text: String, image: Bitmap? = null, screenText: String? = null, record: Boolean = true, includeHistory: Boolean = true): JSONObject {
        val key = Cfg.p(ctx).getString("apiKey", "")!!.trim()
        load(ctx)
        appCtx = ctx.applicationContext
        val screen = image != null || !screenText.isNullOrBlank()

        // Panchang values are fetched directly, so this feature does not require a Gemini key.
        if (!screen && classData.isBlank() && isPanchang(text)) {
            val livePanchang = PanchangFetcher.fetch(text)
            if (!livePanchang.isNullOrBlank()) {
                if (record) addHist(ctx, text, livePanchang)
                return JSONObject().put("say", livePanchang).put("doc", livePanchang)
            }
            // Do not fall through to AI/web search for date-sensitive Panchang facts.
            return err("🙏 Chennai Panchang data for the requested date could not be verified. Nemo has not substituted another day's details. Please try again later.")
        }
        if (key.isEmpty()) {
            if (isPanchang(text)) return err("🙏 I couldn't retrieve the live Chennai Panchang right now. Please check the internet connection and try again. I won't guess the Thithi or Nakshatra.")
            return err("Vats, please add your free Gemini key in the Nemo app first. 🔑")
        }
        if (!screen && wantsSlideDeck(text)) return createSlideDeck(ctx, text, key)
        if (!screen && wantsPicture(text)) return draw(ctx, text, key)

        val claude = key.startsWith("sk-ant")
        val search = !screen && classData.isBlank() && (isNews(text) || noticeData.isNotBlank() || isPanchang(text))
        if (!claude && search) askGrounded(key, text, ctx, record)?.let { return it }

        val divya = isDivya(text) || (includeHistory && hist.takeLast(2).any { isDivya(it.second) })
        val diagramMode = !screen && wantsDiagram(text) && !wantsPicture(text)
        val system = sys(ctx, search) +
            (if (divya) "\n" + DIVYA_PROMPT else "") +
            (if (diagramMode) "\nMANDATORY SVG MODE: The current user request explicitly asks for a 2D diagram/drawing. Your JSON MUST contain a non-empty \"svg\" string with one complete, valid, self-contained SVG root element. Do not answer with text alone. Include a viewBox, clear labels, sufficient spacing, and arrowheads when relevant. Keep the SVG concise but complete. Do not put the SVG inside say or markdown fences." else "")
        val q = if (screen) buildString {
            append("The student is asking about what is on their phone screen right now. Their request: ").append(text)
            if (!screenText.isNullOrBlank()) append("\n\nText read from the screen:\n").append(screenText.take(5000))
            if (image != null) append("\n\n(A screenshot of the screen is attached.)")
        } else text

        val smart = screen || (!search && isHard(text))
        val fast = Cfg.get(ctx, "speed") == "fast" && !smart
        val models = when {
            claude -> listOf(MODEL)
            fast -> listOf("gemini-flash-lite-latest")
            else -> listOf("gemini-flash-latest", "gemini-flash-lite-latest", "gemini-3.5-flash")
        }
        var code = 0
        var lastMsg = ""
        var lastErr = ""
        var fails = 0
        for (m in models) {
            var res: Pair<Int, String> = try {
                if (claude) callClaude(key, m, system, q, image, search, includeHistory)
                else {
                    callGemini(key, m, system, q, image, !smart, includeHistory)
                }
            } catch (e: Exception) {
                lastErr = e.javaClass.simpleName; code = 0; fails++
                if (fails >= 2) break else continue
            }
            // Web search not enabled for this Claude account? Try again without it.
            if (claude && search && res.first !in 200..299) {
                res = try { callClaude(key, m, sys(ctx, false), q, image, false, includeHistory) } catch (e: Exception) { res }
            }
            code = res.first
            if (code in 200..299) {
                try {
                    val j = JSONObject(res.second)
                    val srcs = LinkedHashSet<String>()
                    val txt = if (claude) claudeText(j, srcs) else geminiText(j)
                    val o = try { JSONObject(txt.substring(txt.indexOf('{'), txt.lastIndexOf('}') + 1)) } catch (e: Exception) { JSONObject().put("say", txt) }
                    if (o.optString("say").isEmpty()) o.put("say", txt.take(600))
                    try { fixTables(o) } catch (_: Exception) {}
                    if (o.optString("doc").isEmpty()) o.put("doc", o.optString("say"))
                    if (record) o.optString("learn").trim().takeIf { it.length in 4..120 }?.let { Mem.add(ctx, it) }
                    o.remove("learn")
                    if (search && srcs.isNotEmpty()) {
                        val s = SRC + srcs.take(3).joinToString(", ")
                        o.put("say", o.optString("say") + s); o.put("doc", o.optString("doc") + s)
                    }
                    if (record) addHist(ctx, text, (o.optString("say").substringBefore(SRC) + tableText(o)).ifEmpty { "ok" })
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


    // ---------- ONE-REQUEST HTML SLIDE DECK GENERATOR ----------
    private val SLIDE_DECK_REQUEST = Regex(
        """\b(create|make|generate|build|prepare)\b.{0,70}\b(slides?|slide deck|presentation|ppt|html deck)\b|\b(200|two hundred|250|300|350)\s*[- ]?\s*(slides?|slide deck)\b""",
        RegexOption.IGNORE_CASE
    )

    fun wantsSlideDeck(text: String): Boolean =
        SLIDE_DECK_REQUEST.containsMatchIn(text) &&
            Regex("""\b(html|slides?|slide deck|presentation)\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)

    private fun slideHtml(title: String, slides: JSONArray): String {
        val data = slides.toString()
            .replace("<", "\\u003c")
            .replace(">", "\\u003e")
            .replace("&", "\\u0026")
        val safeTitle = JSONObject.quote(title)
        return """<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${title.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")}</title>
<style>
:root{--bg:#06161a;--panel:#0a2a31;--coral:#ff8a5c;--mint:#46d9a8;--muted:#9bb8b8;--pink:#ff4d8d;--ink:#f4fbfa}
*{box-sizing:border-box}body{margin:0;color:var(--ink);font-family:Poppins,Inter,system-ui,Arial,sans-serif;background:linear-gradient(135deg,#0a2a31,#06161a 70%);min-height:100vh}
header{display:flex;justify-content:space-between;align-items:center;padding:16px 4vw;border-bottom:1px solid #9bb8b833;color:var(--muted);font-size:13px}
header b{color:var(--coral);letter-spacing:.08em}.wrap{max-width:1100px;margin:3vh auto;padding:0 22px}
.slide{min-height:68vh;background:linear-gradient(145deg,#10343a,#092127);border:1px solid #9bb8b844;border-radius:24px;padding:clamp(24px,5vw,64px);box-shadow:0 24px 80px #0006;display:flex;flex-direction:column;justify-content:center}
.kicker{color:var(--mint);font-size:13px;font-weight:700;letter-spacing:.15em;text-transform:uppercase}
h1{font-size:clamp(28px,5vw,54px);line-height:1.12;margin:18px 0 24px;color:#fff}
.content{font-size:clamp(16px,2vw,21px);line-height:1.65;white-space:pre-wrap;color:#dcebea}
.formula{margin-top:24px;padding:16px 20px;border-left:4px solid var(--coral);background:#06161a99;border-radius:8px;color:#ffd0bd;font-size:18px;white-space:pre-wrap}
.question{margin-top:22px;color:#ffb5d0;white-space:pre-wrap}.answer{margin-top:10px;color:var(--mint);white-space:pre-wrap}
.controls{display:flex;align-items:center;gap:12px;justify-content:center;padding:22px;flex-wrap:wrap}
button{border:1px solid #9bb8b866;background:#0a2a31;color:#fff;padding:12px 18px;border-radius:12px;font-weight:700;cursor:pointer}
button.primary{background:var(--coral);color:#1b1715;border:0}button:hover{filter:brightness(1.13)}
#count{color:var(--muted);min-width:90px;text-align:center}progress{width:min(380px,80vw);accent-color:var(--mint);height:7px}
footer{text-align:center;color:var(--muted);font-size:12px;padding:10px}
@media print{body{background:#fff;color:#111}.slide{min-height:0;page-break-after:always;background:#fff;color:#111;box-shadow:none;border:1px solid #ccc}h1,.content{color:#111}.controls{display:none}}
</style></head><body>
<header><b>NEMO · STUDY DECK</b><span>Presented by R. Vatsaalyan</span></header>
<main class="wrap"><section class="slide" aria-live="polite">
<div class="kicker" id="section"></div><h1 id="title"></h1><div class="content" id="content"></div>
<div class="formula" id="formula" hidden></div><div class="question" id="question" hidden></div><div class="answer" id="answer" hidden></div>
</section><div class="controls"><button id="prev">← Previous</button><span id="count"></span><button class="primary" id="next">Next →</button><button id="solution">Show answer</button><button id="full">Fullscreen</button></div><div style="text-align:center"><progress id="progress" max="100" value="0"></progress></div></main>
<footer>Use ← and → keys to navigate · One standalone HTML file</footer>
<script>
const deckTitle=$safeTitle;const slides=$data;let index=0,answerShown=false;
const el=id=>document.getElementById(id);
function draw(){const s=slides[index]||{};el('section').textContent=s.section||'NEMO PRESENTATION';el('title').textContent=s.title||('Slide '+(index+1));el('content').textContent=s.content||'';el('formula').textContent=s.formula||'';el('formula').hidden=!s.formula;el('question').textContent=s.question?'Practice: '+s.question:'';el('question').hidden=!s.question;el('answer').textContent=s.answer?'Answer: '+s.answer:'';el('answer').hidden=!s.answer||!answerShown;el('solution').hidden=!s.answer;el('solution').textContent=answerShown?'Hide answer':'Show answer';el('count').textContent=(index+1)+' / '+slides.length;el('progress').value=(index+1)/slides.length*100;el('prev').disabled=index===0;el('next').disabled=index===slides.length-1}
el('prev').onclick=()=>{index=Math.max(0,index-1);answerShown=false;draw()};el('next').onclick=()=>{index=Math.min(slides.length-1,index+1);answerShown=false;draw()};el('solution').onclick=()=>{answerShown=!answerShown;draw()};el('full').onclick=()=>{if(!document.fullscreenElement)document.documentElement.requestFullscreen?.();else document.exitFullscreen?.()};document.addEventListener('keydown',e=>{if(e.key==='ArrowRight')el('next').click();if(e.key==='ArrowLeft')el('prev').click()});draw();
</script></body></html>"""
    }

    private fun createSlideDeck(ctx: Context, request: String, key: String): JSONObject {
        val countMatch = Regex("""\b(2\d\d|3[0-4]\d|350)\b""").find(request)
        val count = countMatch?.value?.toIntOrNull()?.coerceIn(200, 350) ?: 200
        val title = request.replace(Regex("""(?i)^(?:hey\s+)?nemo[, ]*"""), "").trim()
            .ifBlank { "JEE and CBSE Presentation" }.take(120)
        val rules = """
You are a rigorous educational presentation author. Generate EXACTLY $count distinct, useful slides in ONE response.
Return ONLY valid JSON: {"title":"...","slides":[{"section":"...","title":"...","content":"...","formula":"...","question":"...","answer":"..."}]}.
Every slide must be substantive and non-repetitive. Build a coherent teaching sequence: foundations, definitions, intuition, detailed concepts, derivations, worked examples, diagrams described in words where useful, applications, common mistakes, CBSE-style checks, JEE Main/Advanced-level problems, and answers. Match the requested topic and level.
Each slide: content about 35-65 words, formula concise or empty, question and answer concise or empty. Do not use markdown tables. Use plain text and Unicode symbols. Keep JSON valid; escape newlines. Do not add commentary or markdown fences. There must be exactly $count slides; never stop early.
Use the topic and constraints from this request: $request
"""
        val claude = key.startsWith("sk-ant")
        val response: String
        try {
            if (claude) {
                val body = JSONObject()
                    .put("model", MODEL)
                    .put("max_tokens", 8192)
                    .put("system", rules)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Create the complete $count-slide deck now. One response only.")))
                val res = http("https://api.anthropic.com/v1/messages",
                    mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"), body.toString(), 180000)
                if (res.first !in 200..299) return err("HTML deck request failed (HTTP ${res.first}): ${errMsg(res.second).take(180)}")
                response = claudeText(JSONObject(res.second), LinkedHashSet())
            } else {
                val body = JSONObject()
                    .put("systemInstruction", JSONObject().put("parts", part(rules)))
                    .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", part("Create the complete $count-slide deck now. One response only."))))
                    .put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("maxOutputTokens", 65536))
                val res = http("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent",
                    mapOf("x-goog-api-key" to key), body.toString(), 240000)
                if (res.first !in 200..299) return err("HTML deck request failed (HTTP ${res.first}): ${errMsg(res.second).take(180)}")
                val candidate = JSONObject(res.second).optJSONArray("candidates")?.optJSONObject(0)
                    ?: return err("The AI did not return a complete slide deck. Please try again.")
                val finish = candidate.optString("finishReason")
                val parts = candidate.optJSONObject("content")?.optJSONArray("parts")
                    ?: return err("The AI returned no slide content.")
                response = buildString { for (i in 0 until parts.length()) append(parts.optJSONObject(i)?.optString("text").orEmpty()) }
                if (finish == "MAX_TOKENS") return err("The model reached its one-response output limit before finishing all $count slides. A complete deck was not saved. Try a shorter topic scope or a model with a larger output limit.")
            }
        } catch (e: Exception) {
            return err("Could not generate the one-shot HTML deck: ${e.message.orEmpty().take(140)}")
        }
        val jsonText = response.substring(response.indexOf('{').coerceAtLeast(0), response.lastIndexOf('}') + 1)
        val obj = try { JSONObject(jsonText) } catch (_: Exception) {
            return err("The AI response was incomplete or invalid JSON. No partial HTML was saved; please retry.")
        }
        val slides = obj.optJSONArray("slides") ?: return err("The AI did not provide a slides array.")
        if (slides.length() != count) return err("The AI returned ${slides.length()} of the required $count slides. No incomplete file was saved. This model may not fit the full deck in one response.")
        val deckName = obj.optString("title").ifBlank { title }
        val html = slideHtml(deckName, slides)
        if (recordDeckHistory(ctx, request, count)) { /* history marker only */ }
        return JSONObject()
            .put("say", "✅ Your complete $count-slide HTML presentation is ready. Tap **Download HTML** to save one standalone file in Downloads/Nemo.")
            .put("doc", "Complete $count-slide HTML presentation: $deckName")
            .put("htmlDeck", html)
            .put("deckTitle", deckName)
            .put("deckCount", count)
    }

    private fun recordDeckHistory(ctx: Context, request: String, count: Int): Boolean {
        addHist(ctx, request, "Generated a $count-slide standalone HTML deck.")
        return true
    }

    /** "Draw a picture of ..." : uses Google's Gemini image model. Claude cannot make pictures,
     *  so with a Claude key you add a free Gemini key in the second box of the app. */
    private fun draw(ctx: Context, text: String, key: String): JSONObject {
        val gk = if (key.startsWith("sk-ant")) Cfg.p(ctx).getString("geminiKey", "")!!.trim() else key
        if (gk.isEmpty()) return err("# 🎨 I need a Gemini key\n• Claude cannot paint pictures, vats 😅\n• Add a free **Gemini key** in the second box of the Nemo app, then ask again")
        val prompt = text.replace(Regex("(?i)^\\s*(hey\\s+)?nemo[, ]*"), "").trim()
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", part(prompt))))
            .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("IMAGE")))
        var lastMsg = ""
        var lastCode = 0
        for (m in IMG_MODELS) {
            try {
                val res = http("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent",
                    mapOf("x-goog-api-key" to gk), body.toString(), 90000)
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
