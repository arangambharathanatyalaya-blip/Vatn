
package com.nemo.ai

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.AlarmClock
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Nemo's notifications:
 *  - Morning brief: today's Vedantu classes, tithi / nakshatra / Rahu Kalam, new CBSE & NTA notices.
 *  - Class reminders: 15 minutes before each Vedantu class.
 *  - Tiruppavai: that day's pasuram with its meaning, every day of Margazhi.
 *  - Festival & Ekadashi reminders: the evening before, with the correct observed day.
 * One daily alarm wakes a short foreground job (BriefService); everything else is scheduled from it.
 */
object Reminders {
    val KEYS = setOf("brief", "classrem", "tiruppavai", "festrem", "alvarrem", "alvarday")

    private const val CH = "nemo_remind"
    private const val ACT_SYNC = "com.nemo.ai.SYNC"
    private const val ACT_REMIND = "com.nemo.ai.REMIND"
    private const val RC_SYNC = 9001
    private const val RC_CLASS = 10000
    private const val RC_FEST = 20000
    private const val DAY = 86_400_000L
    private val I = RegexOption.IGNORE_CASE

    // Use Chennai/India civil date for every daily brief decision and date label.
    private val CHENNAI_TZ = java.util.TimeZone.getTimeZone("Asia/Kolkata")
    private fun chennaiDate(timeMillis: Long, pattern: String): String =
        SimpleDateFormat(pattern, Locale.ENGLISH).apply { timeZone = CHENNAI_TZ }
            .format(Date(timeMillis))

    /** Each Azhwar's star (nakshatra) comes round every Tamil month. When the Tamil month is also his or her own month it is the Thirunakshatram. */
    private const val ALVAR_STARS = "Poigai Azhwar - Thiruvonam (Aippasi); Bhoothath Azhwar - Avittam (Aippasi); Pey Azhwar - Sadayam (Aippasi); " +
        "Thirumazhisai Azhwar - Magam (Thai); Nammazhwar - Visakam (Vaikasi); Madhurakavi Azhwar - Chithirai (Chithirai); Kulasekara Azhwar - Punarpoosam (Masi); " +
        "Periyazhwar - Swathi (Aani); Andal - Pooram (Aadi); Thondaradippodi Azhwar - Kettai (Margazhi); Thiruppanazhwar - Rohini (Karthigai); Thirumangai Azhwar - Karthigai (Karthigai)"
    private val ALVAR_RE = Regex("\\b(alvar|alvars|azhwar|azhwars|azhvar|alwar|andal|nammalvar|nammazhwar|periyalvar|periyazhwar|thirumangai|poigai|bhoothath|kulasekara|thirumazhisai|madhurakavi|thondaradippodi|thiruppanalvar|thiruppanazhwar|mangalasasanam|thirunakshatram|tirunakshatram)\\b", I)

    private class Azhwar(val name: String, val who: Regex, val star: Regex, val month: Regex)

    private val AZHWARS = listOf(
        Azhwar("Poigai Azhwar", Regex("poigai", I), Regex("thiruvonam|tiruvonam|shravan|sravan", I), Regex("aippasi|ippasi|aipasi", I)),
        Azhwar("Bhoothath Azhwar", Regex("bhoothath|boothath", I), Regex("avittam|avitam|dhanish|shravish|sravish", I), Regex("aippasi|ippasi|aipasi", I)),
        Azhwar("Pey Azhwar", Regex("\\bpey\\b|peyalvar|peyazhwar|pey ?azhwar", I), Regex("sadayam|satayam|sathayam|shatabhish|satabhish", I), Regex("aippasi|ippasi|aipasi", I)),
        Azhwar("Thirumazhisai Azhwar", Regex("thirumazhisai", I), Regex("\\bmagam\\b|\\bmagha\\b|\\bmakam\\b", I), Regex("\\bthai\\b", I)),
        Azhwar("Nammazhwar", Regex("nammalvar|nammazhwar|nammaazhwar|satakopan", I), Regex("visakam|vishakha|visakha|vishaka", I), Regex("vaikasi|vaigasi", I)),
        Azhwar("Madhurakavi Azhwar", Regex("madhurakavi|madurakavi", I), Regex("chithirai|chitra|chittirai|chithra", I), Regex("chithirai|chittirai|chitrai", I)),
        Azhwar("Kulasekara Azhwar", Regex("kulasekara|kulasekhara", I), Regex("punarpoosam|punarpusam|punarvasu", I), Regex("\\bmasi\\b|maasi", I)),
        Azhwar("Periyazhwar", Regex("periyalvar|periyazhwar|periazhwar", I), Regex("swathi|swati|svati", I), Regex("\\baani\\b|\\bani\\b", I)),
        Azhwar("Andal", Regex("\\bandal\\b|aandal", I), Regex("\\bpooram\\b|purva ?phalguni|\\bpuram\\b", I), Regex("\\baadi\\b|\\badi\\b", I)),
        Azhwar("Thondaradippodi Azhwar", Regex("thondaradippodi|tondaradippodi", I), Regex("kettai|kaettai|jyeshth|jyesht", I), Regex("margazhi|margali", I)),
        Azhwar("Thiruppanazhwar", Regex("thiruppanalvar|thiruppanazhwar|thiruppan", I), Regex("rohini", I), Regex("karthigai|karthikai|kartigai|kartika|karthika", I)),
        Azhwar("Thirumangai Azhwar", Regex("thirumangai", I), Regex("karthigai|karthikai|kartigai|karthika|krittika|krithika|kiruthigai", I), Regex("karthigai|karthikai|kartigai|kartika|karthika", I)))

    private fun alvarFor(name: String): String? = AZHWARS.firstOrNull { it.who.containsMatchIn(name) }?.name

    /** "Today is Thirumangai Azhwar's star day" on any day of the Karthigai nakshatra, or "...Mangalasasanam" when the Tamil month is Karthigai too. */
    private fun azhwarStarLines(nak: String, month: String): String? {
        val hits = AZHWARS.filter { it.star.containsMatchIn(nak) }.sortedBy { it.star.find(nak)!!.range.first }
        if (hits.isEmpty()) return null
        return hits.joinToString("\n") { a ->
            val shown = a.star.find(nak)!!.value.replaceFirstChar { it.uppercase() }
            if (month.isNotBlank() && a.month.containsMatchIn(month)) "📿 Today is ${a.name}'s Mangalasasanam ($shown, ${month.trim()})"
            else "📿 Today is ${a.name}'s star day ($shown nakshatra)"
        }
    }

    /** Reads "Nakshatra: X | Tamil month: Y" from the panchang answer (or finds the nakshatra in the text). */
    private fun parseStar(text: String): Pair<String, String> {
        val clean = text.replace("**", "")
        val m = Regex("nakshatra\\s*:\\s*([^|\\n]+?)\\s*\\|\\s*tamil month\\s*:\\s*([^\\n|]+)", I).find(clean)
        if (m != null) return m.groupValues[1].trim() to m.groupValues[2].trim()
        val line = clean.lines().firstOrNull { l -> Regex("nakshatra|star", I).containsMatchIn(l) && AZHWARS.any { it.star.containsMatchIn(l) } } ?: ""
        val mm = Regex("tamil month\\s*:?\\s*([A-Za-z]+)|\\b(chithirai|vaikasi|aani|aadi|aavani|purattasi|aippasi|karthigai|margazhi|thai|masi|panguni)\\b", I).find(clean)
        val month = if (mm == null) "" else mm.groupValues[1].ifBlank { mm.groupValues[2] }
        return line to month
    }

    private class Alarm(val at: Long, val title: String, val body: String, val link: String)

    // ---------------------------------------------------------------- settings / alarm plumbing

    private fun on(c: Context, k: String) = Cfg.get(c, k) != "off"
    private fun setPref(c: Context, k: String, v: String) { Cfg.p(c).edit().putString(k, v).apply() }
    private fun alarmMgr(c: Context) = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private fun piFlags() = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    private fun receiverPi(c: Context, code: Int, action: String, extras: Intent.() -> Unit = {}): PendingIntent {
        val i = Intent(c, NemoAlarmReceiver::class.java).setAction(action)
        i.extras()
        return PendingIntent.getBroadcast(c, code, i, piFlags())
    }

    private fun setAt(c: Context, at: Long, pi: PendingIntent) {
        val a = alarmMgr(c)
        try {
            // Class reminders must be exact: an inexact fallback can arrive late.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !a.canScheduleExactAlarms()) {
                android.util.Log.e("NemoReminders", "Exact-alarm access is not granted; exact reminder was NOT scheduled")
                return
            }
            a.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (e: SecurityException) {
            android.util.Log.e("NemoReminders", "Exact alarm was rejected by Android", e)
        } catch (e: Exception) {
            android.util.Log.e("NemoReminders", "Could not schedule exact reminder", e)
        }
    }

    private fun midnight(ms: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = ms
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    /** Time of the daily job: the brief time, or 6:00 when only the other reminders are on. */
    private fun syncTime(c: Context): Pair<Int, Int>? {
        val m = Regex("^(\\d{1,2}):(\\d{2})$").find(Cfg.get(c, "brief"))
        if (m != null) return m.groupValues[1].toInt() to m.groupValues[2].toInt()
        if (on(c, "classrem") || on(c, "tiruppavai") || on(c, "festrem") || on(c, "alvarrem") || on(c, "alvarday")) return 6 to 0
        return null
    }

    fun scheduleSync(c: Context) {
        val pi = receiverPi(c, RC_SYNC, ACT_SYNC)
        val t = syncTime(c)
        if (t == null) { alarmMgr(c).cancel(pi); return }
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, t.first); cal.set(Calendar.MINUTE, t.second); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
        if (cal.timeInMillis <= System.currentTimeMillis() + 60_000L) cal.add(Calendar.DAY_OF_YEAR, 1)
        setAt(c, cal.timeInMillis, pi)
    }

    /** Call when a setting changes. */
    fun applySettings(c: Context) {
        scheduleSync(c)
        if (!on(c, "classrem")) clearAlarms(c, "cls_alarms", RC_CLASS)
        pruneFest(c)
    }

    /** Keep only the festival alarms (and Alvar star alarms) whose switch is still on. */
    private fun pruneFest(c: Context) {
        val all = loadAlarms(c, "fest_alarms")
        if (all.isEmpty()) return
        val keep = all.filter { if (ALVAR_RE.containsMatchIn(it.title)) on(c, "alvarrem") else on(c, "festrem") }
        if (keep.size != all.size) setAlarms(c, "fest_alarms", RC_FEST, keep)
    }

    /** Call on app start, phone restart and app update: alarms do not survive a restart by themselves. */
    fun rearm(c: Context) {
        applySettings(c)
        rearmStored(c, "cls_alarms", RC_CLASS)
        rearmStored(c, "fest_alarms", RC_FEST)
    }

    /** Refresh the Vedantu timetable now, without waiting for the next daily sync. */
    fun refreshClassesNow(c: Context) {
        if (on(c, "classrem")) startWork(c.applicationContext, "sync")
    }

    // ---------------------------------------------------------------- stored reminder alarms

    private fun loadAlarms(c: Context, key: String): List<Alarm> = try {
        val a = JSONArray(Cfg.p(c).getString(key, "[]"))
        List(a.length()) {
            val o = a.getJSONObject(it)
            Alarm(o.getLong("at"), o.getString("title"), o.getString("body"), o.optString("link"))
        }
    } catch (e: Exception) { emptyList() }

    private fun armOne(c: Context, code: Int, a: Alarm) {
        setAt(c, a.at, receiverPi(c, code, ACT_REMIND) {
            putExtra("title", a.title); putExtra("body", a.body); putExtra("link", a.link); putExtra("id", code)
        })
    }

    private fun clearAlarms(c: Context, key: String, base: Int) {
        val n = loadAlarms(c, key).size
        for (i in 0 until n) alarmMgr(c).cancel(receiverPi(c, base + i, ACT_REMIND))
        Cfg.p(c).edit().remove(key).apply()
    }

    private fun setAlarms(c: Context, key: String, base: Int, list: List<Alarm>) {
        clearAlarms(c, key, base)
        val now = System.currentTimeMillis()
        val keep = list.filter { it.at > now }.sortedBy { it.at }.take(60)
        val arr = JSONArray()
        keep.forEachIndexed { i, a ->
            arr.put(JSONObject().put("at", a.at).put("title", a.title).put("body", a.body).put("link", a.link))
            armOne(c, base + i, a)
        }
        Cfg.p(c).edit().putString(key, arr.toString()).apply()
    }

    private fun rearmStored(c: Context, key: String, base: Int) {
        val now = System.currentTimeMillis()
        loadAlarms(c, key).forEachIndexed { i, a -> if (a.at > now) armOne(c, base + i, a) }
    }

    // ---------------------------------------------------------------- notifications

    private fun flagsTap() = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    private fun showPi(c: Context, kind: String): PendingIntent {
        val i = Intent(c, OverlayService::class.java).setAction("SHOW").putExtra("kind", kind)
        return if (Build.VERSION.SDK_INT >= 26) PendingIntent.getForegroundService(c, 9200 + kind.hashCode() % 50, i, flagsTap())
        else PendingIntent.getService(c, 9200 + kind.hashCode() % 50, i, flagsTap())
    }

    private fun linkPi(c: Context, code: Int, url: String): PendingIntent =
        PendingIntent.getActivity(c, code, Intent(Intent.ACTION_VIEW, Uri.parse(url)), flagsTap())

    private fun notify(c: Context, id: Int, title: String, body: String, tap: PendingIntent?) {
        if (Build.VERSION.SDK_INT >= 33 &&
            c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CH, "Nemo reminders", NotificationManager.IMPORTANCE_HIGH))
        }
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(c, CH) else Notification.Builder(c).setPriority(Notification.PRIORITY_HIGH)
        b.setContentTitle(title)
            .setContentText(body.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty())
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setAutoCancel(true)
        if (tap != null) b.setContentIntent(tap)
        nm.notify(id, b.build())
    }

    fun fireReminder(c: Context, i: Intent) {
        val id = i.getIntExtra("id", 0)
        val link = i.getStringExtra("link").orEmpty()
        notify(c, 5000 + id, i.getStringExtra("title").orEmpty(), i.getStringExtra("body").orEmpty(),
            if (link.isNotBlank()) linkPi(c, id, link) else null)
    }

    fun fireSync(c: Context) {
        scheduleSync(c)               // tomorrow's alarm first, so a failure today never stops the chain
        startWork(c, "all")
    }

    /** mode: all (daily job), brief (brief now), tir (Tiruppavai now), sync (refresh class + festival alarms). */
    fun startWork(c: Context, mode: String) {
        val i = Intent(c, BriefService::class.java).putExtra("mode", mode)
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
        } catch (e: Exception) {
            // Android refused to start it in the background: let one tap start it instead.
            val pi = if (Build.VERSION.SDK_INT >= 26) PendingIntent.getForegroundService(c, 9100, i, flagsTap())
            else PendingIntent.getService(c, 9100, i, flagsTap())
            notify(c, 4000, "☀️ Tap to get your Nemo brief", "Android paused Nemo in the background. Tap here to prepare it now.", pi)
        }
    }

    // ---------------------------------------------------------------- the daily job (background thread)

    private const val BRIEF_PROMPT = "Prepare my MORNING BRIEF for the exact Chennai calendar date {BRIEF_DATE}, {BRIEF_WEEKDAY}, using the data supplied below. " +
        "This date is authoritative. Every use of today, today's, or current day means {BRIEF_DATE} ({BRIEF_WEEKDAY}) in Chennai, India. " +
        "Do not move the brief forward by one day, do not use tomorrow's date, and do not write tomorrow's weekday in the greeting. " +
        "The first line MUST show exactly {BRIEF_WEEKDAY}, {BRIEF_DATE}. All date-dependent sections in the main brief must describe {BRIEF_DATE}, not the following day. " +
        "Keep the existing morning Preview format and preserve all its existing sections and information. " +
        "Reply in short plain lines: no table, no markdown symbols such as # or **, at most 18 lines, in this order. " +
        "Line 1: a warm greeting with the weekday and date. " +
        "Then the line 'Classes today:' followed by each class dated today on its own line as time - subject - topic (if there is none, say there are no classes today; if the section says NOT AVAILABLE, say Vedantu could not be read and why). " +
        "Then the line 'Panchang:' using ONLY the supplied Chennai Panchang data for {BRIEF_DATE}. If it says NOT AVAILABLE, say the Panchang data is unavailable; never guess or substitute tomorrow's details. " +
        "Then the line 'CBSE / NTA:' with up to 3 new items, one line each, or 'No new notices'. " +
        "Finally add exactly one new section named 'Vedantu schedule:' using only the supplied Vedantu timetable text. " +
        "List all identifiable upcoming Vedantu live classes for today and tomorrow as date - time - subject - topic, one class per line. " +
        "Do not invent or guess dates, times, subjects, topics, teachers or class links. If the timetable data says NOT AVAILABLE, write 'Vedantu timetable unavailable' and include the supplied reason. If the timetable loaded but contains no upcoming classes for today or tomorrow, write 'No upcoming Vedantu classes found'. " +
        "Do not remove, rename, reorder or rewrite the existing Preview sections; only append the Vedantu schedule section."

    fun runWork(c: Context, mode: String) {
        val p = Cfg.p(c)
        val today = chennaiDate(System.currentTimeMillis(), "yyyyMMdd")
        val doBrief = mode == "brief" || (mode == "all" && on(c, "brief") && p.getString("brief_last", "") != today)
        val doTir = mode == "tir" || (mode == "all" && on(c, "tiruppavai") && p.getString("tir_last", "") != today)
        val doAlvar = mode == "alvar" || (mode == "all" && on(c, "alvarday") && p.getString("alvar_last", "") != today)
        val doCls = (mode == "all" || mode == "brief" || mode == "sync") && on(c, "classrem")
        val doFest = (mode == "all" || mode == "sync") && (on(c, "festrem") || on(c, "alvarrem"))

        var schedule = ""
        var note = ""
        if (doBrief || doCls) {
            val r = loadSchedule(c)
            when {
                r == null -> note = "the Vedantu page could not be loaded"
                r.needsLogin -> note = "Vedantu needs you to log in (say: login to vedantu)"
                else -> schedule = r.text
            }
        }
        if (doBrief) try { postBrief(c, schedule, note) } catch (_: Exception) {}
        if (doTir) try { postTiruppavai(c, mode == "tir") } catch (_: Exception) {}
        if (doAlvar) try { postAlvarDay(c) } catch (_: Exception) {}
        if (doCls) {
            when {
                schedule.isNotBlank() -> try { syncClasses(c, schedule) } catch (e: Exception) {
                    notify(c, 4004, "⚠️ Nemo class reminders", "Nemo could read Vedantu, but could not process the timetable. Existing reminders were kept. Try Refresh reminders.", null)
                }
                else -> {
                    val why = when {
                        note.contains("login", true) -> "Vedantu needs you to log in. Open Vedantu in Nemo and sign in, then refresh reminders."
                        else -> "Nemo could not load your Vedantu timetable. Existing reminders were kept. Check your internet connection and Vedantu login, then refresh reminders."
                    }
                    notify(c, 4004, "⚠️ Class timetable unavailable", why, null)
                }
            }
        }
        if (doFest) try { syncFestivals(c, mode == "sync") } catch (_: Exception) {}
    }

    private fun loadSchedule(c: Context): ClassSchedule.Result? {
        val latch = CountDownLatch(1)
        val box = arrayOfNulls<ClassSchedule.Result>(1)
        Handler(Looper.getMainLooper()).post {
            ClassSchedule.loadSchedule(c) { r -> box[0] = r; latch.countDown() }
        }
        latch.await(80, TimeUnit.SECONDS)
        return box[0]
    }

    /** Flat plain text of an answer (markdown symbols removed, table rows turned into lines). */
    private fun plain(o: JSONObject): String {
        var s = o.optString("say").substringBefore(Brain.SRC)
        val rows = o.optJSONObject("table")?.optJSONArray("rows")
        if (rows != null) for (r in 0 until rows.length()) {
            val a = rows.optJSONArray(r) ?: continue
            s += "\n" + (0 until a.length()).joinToString(" · ") { a.optString(it) }
        }
        return s.replace("**", "").replace(Regex("(?m)^#+\\s*"), "").trim()
    }

    private fun storeForTap(c: Context, kind: String, title: String, body: String) {
        val ans = JSONObject().put("say", body).put("doc", body)
        Cfg.p(c).edit().putString("notif_$kind", JSONObject().put("title", title).put("answer", ans).toString()).apply()
    }

    // ---- notices: only what is new since the last brief

    private fun onlyNew(c: Context, data: String): Pair<String, List<String>> {
        val seen = (Cfg.p(c).getString("seen_notices", "") ?: "").split(",").filter { it.isNotBlank() }.toSet()
        val out = StringBuilder()
        val keys = ArrayList<String>()
        var header = ""
        for (l in data.lines()) {
            if (l.startsWith("==")) { header = l; continue }
            if (!l.startsWith("- ")) continue
            val k = Integer.toHexString(l.lowercase().replace(Regex("^- \\[[^\\]]*\\]\\s*"), "").trim().hashCode())
            keys.add(k)
            if (k !in seen) {
                if (header.isNotEmpty()) { out.append(header).append('\n'); header = "" }
                out.append(l).append('\n')
            }
        }
        return out.toString().trim() to keys
    }

    private fun markSeen(c: Context, keys: List<String>) {
        val old = (Cfg.p(c).getString("seen_notices", "") ?: "").split(",").filter { it.isNotBlank() }
        Cfg.p(c).edit().putString("seen_notices", (keys + old).distinct().take(400).joinToString(",")).apply()
    }

    // ---- 1. morning brief

    private fun postBrief(c: Context, schedule: String, note: String) {
        val briefNow = System.currentTimeMillis()
        val briefDate = chennaiDate(briefNow, "d MMMM yyyy")
        val briefWeekday = chennaiDate(briefNow, "EEEE")
        val briefIsoDate = chennaiDate(briefNow, "yyyy-MM-dd")
        val alvarAsk = if (on(c, "alvarrem")) " End your answer with exactly one line in this format for $briefDate: Nakshatra: <today's nakshatra> | Tamil month: <today's Tamil month>." else ""
        // Fetch Panchang directly for the exact same Chennai date used in the greeting.
        // Never let an AI/search fallback substitute the following day's Panchang.
        val panText = PanchangFetcher.fetchDate(briefIsoDate)
            ?: "NOT AVAILABLE: Chennai Panchang data for $briefIsoDate could not be verified. No other date has been substituted."
        val (nak, tamilMonth) = parseStar(panText)
        val alvarLine = if (on(c, "alvarrem")) azhwarStarLines(nak, tamilMonth) else null
        val news = try { Notices.fetch("latest CBSE NTA notices") } catch (e: Exception) { "" }
        val (fresh, keys) = onlyNew(c, news)

        val data = StringBuilder()
        data.append("== AUTHORITATIVE BRIEF DATE ==\n")
        data.append("Chennai, India date: $briefIsoDate ($briefWeekday, $briefDate). This entire morning brief is for this date only.\n\n")
        data.append("== TODAY'S CLASSES (Vedantu schedule page text) ==\n")
        data.append(if (schedule.isNotBlank()) schedule.take(5500) else "NOT AVAILABLE: $note").append("\n\n")
        data.append("== PANCHANG for today in Chennai (searched just now) ==\n").append(panText.take(1500)).append("\n\n")
        data.append("== NEW CBSE / NTA ITEMS since the last brief ==\n").append(if (fresh.isNotBlank()) fresh.take(2500) else "none").append("\n")

        Brain.classData = data.toString()
        val datedPrompt = BRIEF_PROMPT
            .replace("{BRIEF_DATE}", briefDate)
            .replace("{BRIEF_WEEKDAY}", briefWeekday)
        val o = try { Brain.ask(c, datedPrompt, record = false, includeHistory = false) } finally { Brain.classData = "" }

        val title = "☀️ Good morning · " + chennaiDate(briefNow, "EEE d MMM")
        if (o.optBoolean("err", false)) {
            notify(c, 4001, "Nemo could not prepare your brief", plain(o).take(200), null)
            return
        }
        var body = plain(o)
        // The greeting date is generated by the device clock, never by the language model.
        val deterministicGreeting = "☀️ Good morning · $briefWeekday, $briefDate"
        body = body.lines().dropWhile { it.isBlank() }.drop(1).let { rest ->
            (listOf(deterministicGreeting) + rest).joinToString("\n")
        }
        if (alvarLine != null) {                                   // the Azhwar line goes right under the greeting
            val ls = body.lines()
            body = ls.first() + "\n" + alvarLine + (if (ls.size > 1) "\n" + ls.drop(1).joinToString("\n") else "")
        }
        storeForTap(c, "brief", title, body)
        notify(c, 4001, title, body, showPi(c, "brief"))
        if (news.isNotBlank()) markSeen(c, keys)
        Cfg.p(c).edit().putString("brief_last", chennaiDate(briefNow, "yyyyMMdd")).apply()
    }

    // ---- 2. Tiruppavai (Margazhi)

    private fun margazhiStart(c: Context, year: Int): Long? {
        // The verified 2026 Margazhi start is fixed to 16 December.
        // Check this BEFORE reading the saved preference so an older incorrect
        // AI-generated date cannot shift the Pasuram number for this year.
        val startDate = if (year == 2026) "2026-12-16" else null
        val p = Cfg.p(c)
        val f = SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH).apply {
            timeZone = CHENNAI_TZ
            isLenient = false
        }

        if (startDate != null) {
            p.edit().putString("marg_$year", startDate).apply()
            return try { f.parse(startDate)?.time } catch (_: Exception) { null }
        }

        p.getString("marg_$year", null)?.let { saved ->
            try { return f.parse(saved)?.time } catch (_: Exception) { }
        }

        val answer = Brain.ask(
            c,
            "On which date in December $year does the Tamil month Margazhi begin (the first day of Margazhi, Dhanu Sankranti) as per the Tamil Nadu panchang? Reply with the date in yyyy-MM-dd format.",
            record = false
        )
        val failed = answer.optBoolean("err", false)
        val match = Regex("(\\d{4})-(\\d{2})-(\\d{2})").find(answer.optString("say"))
        val valid = !failed && match != null &&
            match.groupValues[1].toInt() == year &&
            match.groupValues[2] == "12" &&
            match.groupValues[3].toInt() in 14..18
        val date = if (valid) match!!.value else "$year-12-16"
        if (valid) p.edit().putString("marg_$year", date).apply()
        return try { f.parse(date)?.time } catch (_: Exception) { null }
    }

    /** 1..30 while Margazhi is running, else 0, using Chennai's civil date. */
    private fun tiruppavaiDay(c: Context): Int {
        val today = Calendar.getInstance(CHENNAI_TZ).apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val y = today.get(Calendar.YEAR)
        val year = when (today.get(Calendar.MONTH)) {
            Calendar.DECEMBER -> y
            Calendar.JANUARY -> y - 1
            else -> return 0
        }
        val startMillis = margazhiStart(c, year) ?: return 0
        val start = Calendar.getInstance(CHENNAI_TZ).apply {
            timeInMillis = startMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val days = TimeUnit.MILLISECONDS.toDays(today.timeInMillis - start.timeInMillis).toInt() + 1
        return if (days in 1..30) days else 0
    }

    private fun postTiruppavai(c: Context, manual: Boolean) {
        val d = tiruppavaiDay(c)
        if (d == 0) {
            if (manual) notify(c, 4002, "🪔 Tiruppavai", "Margazhi is not running right now. I will send a pasuram every morning from the first day of Margazhi (mid December).", null)
            return
        }
        val o = Brain.ask(c, "Tiruppavai pasuram $d by Andal: give the Tamil text, the transliteration, a simple meaning in 3 short lines and the central idea in one line", record = false)
        if (o.optBoolean("err", false)) return
        val title = "🪔 Tiruppavai · Day $d of 30"
        val body = plain(o)
        storeForTap(c, "tir", title, body)
        notify(c, 4002, title, body, showPi(c, "tir"))
        Cfg.p(c).edit().putString("tir_last", SimpleDateFormat("yyyyMMdd", Locale.ENGLISH).format(Date())).apply()
    }

    // ---- Alvar of the day (every day, not only on a star day)

    private fun postAlvarDay(c: Context) {
        val p = Cfg.p(c)
        val iso = SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH).format(Date())
        val raw = try { JSONObject(p.getString("alvar_days", "{}") ?: "{}").optString(iso) } catch (e: Exception) { "" }
        val parts = raw.split("|")
        val starAlvar = parts.getOrNull(0)?.takeIf { it.isNotBlank() }      // today is this Azhwar's star day
        val annual = parts.getOrNull(1) == "annual"
        val name = starAlvar ?: AZHWARS[Calendar.getInstance().get(Calendar.DAY_OF_YEAR) % 12].name
        val q = "Tell me about " + name + " of the Divya Prabandham in 5 short lines: birthplace and Tamil month-star, the works composed, " +
            "one well-known pasuram (its Tamil opening words and a simple meaning) and one lesson for a student. If you are not certain of a verse, give only its name and meaning."
        val o = Brain.ask(c, q, record = false)
        if (o.optBoolean("err", false)) return
        val title = when {
            starAlvar != null && annual -> "📿 Today is $name's Mangalasasanam"
            starAlvar != null -> "📿 Today is $name's star day"
            else -> "📿 Alvar of the day · $name"
        }
        val body = plain(o)
        storeForTap(c, "alvar", title, body)
        notify(c, 4003, title, body, showPi(c, "alvar"))
        p.edit().putString("alvar_last", SimpleDateFormat("yyyyMMdd", Locale.ENGLISH).format(Date())).apply()
    }

    // ---- 3. class reminders (15 minutes before)

    private fun syncClasses(c: Context, schedule: String) {
        // Parse timetable locally: class reminders must not depend on Gemini quota.
        val parsed = VedantuClassParser.parse(schedule)
        if (parsed.isEmpty()) {
            notify(c, 4004, "⚠️ Vedantu timetable needs checking",
                "Nemo loaded the timetable but could not find clearly dated upcoming class rows. Existing reminders were kept. Please check that the timetable shows dates, start times and class details, then refresh.", null)
            return
        }
        val tf = SimpleDateFormat("h:mm a", Locale.ENGLISH).apply {
            timeZone = java.util.TimeZone.getTimeZone("Asia/Kolkata")
        }
        val now = System.currentTimeMillis()
        val list = parsed.map { item ->
            val planned = item.startMillis - 15 * 60_000L
            val at = if (planned > now) planned else now + 5_000L
            val title = if (planned > now) "⏰ Class in 15 min" else "⏰ Class starting soon"
            Alarm(at, title, item.title + "\nStarts at " + tf.format(Date(item.startMillis)), ClassSchedule.URL)
        }
        // Replace stored alarms only after at least one valid class was extracted.
        setAlarms(c, "cls_alarms", RC_CLASS, list)
        notify(c, 4004, "✅ Vedantu reminders updated",
            "${list.size} class reminder(s) scheduled. Nemo will notify you 15 minutes before each class.", null)
    }

    // ---- 4. festival and Ekadashi reminders (evening before, correct observed day)

    private fun syncFestivals(c: Context, force: Boolean) {
        val p = Cfg.p(c)
        val now = System.currentTimeMillis()
        if (!force && p.getLong("fest_until", 0L) - now > 7 * DAY && loadAlarms(c, "fest_alarms").isNotEmpty()) return
        val f = SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH)
        val q = "List the major Hindu festivals and every Ekadashi, Amavasya and Pournami from " + f.format(Date(now)) + " to " + f.format(Date(now + 30 * DAY)) +
            " for Chennai, Tamil Nadu (Tamil / Sri Vaishnava panchang)." +
            (if (on(c, "alvarrem")) " Also, for each of the 12 Azhwars, list every day in this period when the Azhwar's own star (nakshatra) is running, which comes round every month: " + ALVAR_STARS + ". Write each as 'Azhwar name star day' in the Festival column and the nakshatra in the Tithi column. On the day when the Tamil month in brackets also matches, write 'Azhwar name Mangalasasanam' instead." else "") +
            " Give ONE table with the columns: Date (yyyy-MM-dd, the day it is actually observed) | Festival or vrat | Tithi | Observed-day note. " +
            "When a tithi spans two days, put the observed day in Date and explain why in the note (for Ekadashi give the Vaishnava day and mention the Smarta day if it differs); otherwise write - in the note."
        val o = Brain.ask(c, q, record = false)
        if (o.optBoolean("err", false)) return
        val rows = o.optJSONObject("table")?.optJSONArray("rows") ?: return
        val shown = SimpleDateFormat("EEE d MMM", Locale.ENGLISH)
        val list = ArrayList<Alarm>()
        val alvarDays = JSONObject()
        val today0 = midnight(now)
        for (r in 0 until rows.length()) {
            val a = rows.optJSONArray(r) ?: continue
            val m = Regex("(\\d{4})-(\\d{2})-(\\d{2})").find(a.optString(0)) ?: continue
            val day = try { f.parse(m.value)!!.time } catch (e: Exception) { continue }
            if (day < today0) continue
            val name = a.optString(1).replace("**", "").trim()
            if (name.isBlank() || name == "-") continue
            val isAlvar = ALVAR_RE.containsMatchIn(name)
            if (isAlvar && !on(c, "alvarrem")) continue
            val alvar = if (isAlvar) alvarFor(name) else null
            val annual = alvar != null && Regex("mangalasasanam|thirunakshatram|tirunakshatram", I).containsMatchIn(name)
            val label = if (alvar != null) (if (annual) "$alvar's Mangalasasanam" else "$alvar's star day") else name
            if (alvar != null) alvarDays.put(f.format(Date(day)), alvar + (if (annual) "|annual" else "|star"))
            if (!isAlvar && !on(c, "festrem")) continue
            val tithi = a.optString(2).replace("**", "").trim().takeIf { it.isNotBlank() && it != "-" }
            val note = a.optString(3).replace("**", "").trim().takeIf { it.isNotBlank() && it != "-" }
            val body = shown.format(Date(day)) + listOfNotNull(tithi, note).joinToString("") { "\n$it" }
            val eve = day - 4 * 3_600_000L                       // 8:00 PM the day before
            if (eve > now) list.add(Alarm(eve, "🪔 Tomorrow: $label", body, ""))
            if (!on(c, "brief")) {                                // the morning brief already covers the day itself
                val morning = day + 6 * 3_600_000L + 30 * 60_000L
                if (morning > now) list.add(Alarm(morning, "🪔 Today: $label", body, ""))
            }
        }
        if (alvarDays.length() > 0) p.edit().putString("alvar_days", alvarDays.toString()).apply()
        if (list.isEmpty()) return
        setAlarms(c, "fest_alarms", RC_FEST, list)
        p.edit().putLong("fest_until", now + 30 * DAY).apply()
    }


    // ---------------------------------------------------------------- alarms (your phone's Clock app)

    private val ALARM_WORD = Regex("\\balarms?\\b|\\bwake me\\b", I)
    private val ALARM_SET = Regex("\\b(?:set|make|create|schedule|wake me)\\b|^alarm\\b|\\balarm (?:for|at|in)\\b", I)
    private val ALARM_STRONG = Regex("^(?:please |can you |nemo )*(?:set|make|create)\\b|\\bset (?:an? |my |the )?alarm\\b|\\bwake me\\b|^alarm\\b", I)
    private val ALARM_LIST = Regex("\\b(?:show|open|list|see|check|view|which)\\b.*\\balarms?\\b|\\bmy alarms\\b", I)
    private val ALARM_DEL = Regex("\\b(?:cancel|delete|remove|turn off|switch off|disable|clear)\\b.*\\balarms?\\b", I)
    private val REL_H = Regex("(\\d+(?:\\.\\d+)?|an?|one|half an?)\\s*(?:hours?|hrs?)\\b", I)
    private val REL_M = Regex("(\\d+)\\s*(?:minutes?|mins?)\\b", I)
    private val T_COLON = Regex("(\\d{1,2})\\s*[:.]\\s*(\\d{2})\\s*(a\\.?m\\.?|p\\.?m\\.?)?", I)
    private val T_AMPM = Regex("\\b(\\d{1,2})\\s*(a\\.?m\\.?|p\\.?m\\.?)(?![a-z])", I)
    private val T_OCLOCK = Regex("\\b(\\d{1,2})\\s*o'?\\s*clock\\b", I)
    private val T_AT = Regex("\\b(?:at|for|by|around)\\s+(\\d{1,2})\\b(?!\\s*(?:minutes?|mins?|hours?|hrs?|days?))", I)

    private class AlarmTime(val h: Int, val m: Int)

    private fun nextOccurrence(h: Int, m: Int): Long {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, h); c.set(Calendar.MINUTE, m); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        if (c.timeInMillis <= System.currentTimeMillis()) c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis
    }

    private fun parseAlarmTime(t: String): AlarmTime? {
        // relative: "in 30 minutes", "in 2 hours", "after 1 hour 30 minutes", "for 10 minutes"
        if (Regex("\\b(?:in|after|for)\\b", I).containsMatchIn(t)) {
            var mins = 0.0
            var found = false
            REL_H.find(t)?.let { r ->
                val v = r.groupValues[1].lowercase()
                mins += 60 * when {
                    v.startsWith("half") -> 0.5
                    v == "a" || v == "an" || v == "one" -> 1.0
                    else -> v.toDoubleOrNull() ?: 0.0
                }
                found = true
            }
            REL_M.find(t)?.let { r -> mins += r.groupValues[1].toInt(); found = true }
            if (found && mins > 0) {
                val c = Calendar.getInstance()
                c.add(Calendar.MINUTE, Math.round(mins).toInt())
                return AlarmTime(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
            }
        }
        if (Regex("\\bmidnight\\b", I).containsMatchIn(t)) return AlarmTime(0, 0)
        if (Regex("\\bnoon\\b", I).containsMatchIn(t)) return AlarmTime(12, 0)

        var h = -1
        var m = 0
        var ap = ""
        T_COLON.find(t)?.let { r -> h = r.groupValues[1].toInt(); m = r.groupValues[2].toInt(); ap = r.groupValues[3].lowercase() }
        if (h < 0) T_AMPM.find(t)?.let { r -> h = r.groupValues[1].toInt(); ap = r.groupValues[2].lowercase() }
        if (h < 0) T_OCLOCK.find(t)?.let { r -> h = r.groupValues[1].toInt() }
        if (h < 0) T_AT.find(t)?.let { r -> h = r.groupValues[1].toInt() }
        if (h < 0 || h > 23 || m > 59) return null

        val pm = ap.startsWith("p")
        val am = ap.startsWith("a")
        if (pm && h < 12) h += 12
        else if (am && h == 12) h = 0
        else if (ap.isEmpty() && h in 1..12) {
            val morning = Regex("\\bmorning\\b", I).containsMatchIn(t)
            val evening = Regex("\\b(?:evening|night|tonight|afternoon)\\b", I).containsMatchIn(t)
            if (morning) { if (h == 12) h = 0 }
            else if (evening) { if (h < 12) h += 12 }
            else {                                   // no am/pm: take whichever 6 o'clock comes first
                val a = nextOccurrence(h % 12, m)
                val b = nextOccurrence(h % 12 + 12, m)
                h = if (a <= b) h % 12 else h % 12 + 12
            }
        }
        return AlarmTime(h, m)
    }

    private fun parseDays(t: String): ArrayList<Int>? {
        val l = t.lowercase()
        if (Regex("\\b(?:every ?day|daily|each day)\\b").containsMatchIn(l))
            return arrayListOf(Calendar.SUNDAY, Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY)
        if (Regex("\\bweekdays?\\b|\\bmonday (?:to|through|-) friday\\b|\\bmon (?:to|-) fri\\b").containsMatchIn(l))
            return arrayListOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY)
        if (Regex("\\bweekends?\\b").containsMatchIn(l)) return arrayListOf(Calendar.SATURDAY, Calendar.SUNDAY)
        val names = listOf("sunday" to Calendar.SUNDAY, "monday" to Calendar.MONDAY, "tuesday" to Calendar.TUESDAY, "wednesday" to Calendar.WEDNESDAY,
            "thursday" to Calendar.THURSDAY, "friday" to Calendar.FRIDAY, "saturday" to Calendar.SATURDAY)
        val picked = ArrayList<Int>()
        for ((n, d) in names) if (Regex("\\b(?:every |on )?" + n + "s?\\b").containsMatchIn(l)) picked.add(d)
        return if (picked.isEmpty()) null else picked
    }

    private fun fmt12(h: Int, m: Int): String =
        (if (h % 12 == 0) 12 else h % 12).toString() + ":" + "%02d".format(m) + (if (h < 12) " AM" else " PM")

    private fun openClock(c: Context, action: String): Boolean = try {
        c.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (e: Exception) { false }

    /** "set alarm for 6 am", "wake me up at 5:30", "alarm in 45 minutes", "alarm every day at 5", "show my alarms". */
    private fun alarmCommand(c: Context, text: String): Pair<String, String>? {
        val t = text.trim().trimEnd('.', '!', '?')
        if (t.length > 140 || !ALARM_WORD.containsMatchIn(t) || Regex("\\btimer\\b", I).containsMatchIn(t)) return null

        if (ALARM_DEL.containsMatchIn(t)) {
            openClock(c, AlarmClock.ACTION_SHOW_ALARMS)
            return "# ⏰ Opening your alarms\n• Switch off or delete the one you do not want" to "Opening your alarms. Switch off the one you do not want."
        }
        if (ALARM_LIST.containsMatchIn(t)) {
            openClock(c, AlarmClock.ACTION_SHOW_ALARMS)
            return "# ⏰ Opening your alarms" to "Opening your alarms."
        }
        if (!ALARM_SET.containsMatchIn(t)) return null

        val tm = parseAlarmTime(t)
        if (tm == null) {
            if (!ALARM_STRONG.containsMatchIn(t)) return null
            return "# ⏰ What time?\n• Say, for example, **set alarm for 6 am**, **wake me up at 5:30** or **alarm in 45 minutes**" to "What time should I set the alarm for?"
        }

        val days = parseDays(t)
        val label = (Regex("\\b(?:called|named|labell?ed|label)\\s+(.{2,40})$", I).find(t)?.groupValues?.get(1)
            ?: Regex("\\bto\\s+([a-z][a-z ]{2,30})$", I).find(t)?.groupValues?.get(1))?.trim()

        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, tm.h)
            .putExtra(AlarmClock.EXTRA_MINUTES, tm.m)
            .putExtra(AlarmClock.EXTRA_MESSAGE, label ?: "Nemo alarm")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (days != null) i.putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, days)
        try { c.startActivity(i) } catch (e: Exception) {
            return "# ⏰ I could not open your Clock app\n• Please set it there once, then ask me again" to "I could not open your clock app."
        }

        val shown = fmt12(tm.h, tm.m)
        val sb = StringBuilder("# ⏰ Alarm set for **$shown**\n• It is in your phone's Clock app, so it rings even when Nemo is closed")
        if (days != null) sb.append("\n• Repeats on the days you said (delete it in the Clock app when you no longer need it)")
        if (label != null) sb.append("\n• Label: $label")
        val tomorrow = Regex("\\btomorrow\\b", I).containsMatchIn(t)
        val nextDay = Calendar.getInstance().also { it.timeInMillis = nextOccurrence(tm.h, tm.m) }.get(Calendar.DAY_OF_YEAR)
        if (tomorrow && days == null && nextDay == Calendar.getInstance().get(Calendar.DAY_OF_YEAR))
            sb.append("\n• The Clock app cannot pick a date, so this rings at the next $shown, which is today")
        return sb.toString() to ("Alarm set for $shown.")
    }

    // ---------------------------------------------------------------- voice / typed commands

    private val OFFW = Regex("\\b(off|stop|disable|cancel|no more|turn off)\\b", I)
    private val ONW = Regex("\\b(on|enable|start|turn on)\\b", I)
    private val BRIEF = Regex("\\b(?:morning|daily|my) brief\\b|\\bbrief me\\b", I)
    private val BRIEF_AT = Regex("\\bat\\s+(\\d{1,2})(?:[:.](\\d{2}))?\\s*(am|pm)?\\b", I)
    private val CLS = Regex("\\bclass(?:es)? (?:reminders?|alerts?|notifications?)\\b|\\bremind me (?:before|of|about) (?:my |every )?class(?:es)?\\b", I)
    private val TIR = Regex("\\btiruppavai (?:reminders?|notifications?|daily)\\b|\\bdaily tiruppavai\\b", I)
    private val FEST = Regex("\\b(?:festival|ekadashi)(?: (?:and|&) (?:festival|ekadashi))? (?:reminders?|alerts?|notifications?)\\b", I)
    private val ALVDAY = Regex("\\b(?:alvar|azhwar|alwar) of the day\\b|\\bdaily (?:alvar|azhwar)\\b", I)
    private val ALV = Regex("\\b(?:alvar|alvars|azhwar|azhwars|azhvar|alwar)s? (?:star|stars|thirunakshatram|reminders?|alerts?|notifications?)\\b", I)
    private val REFRESH = Regex("\\b(?:refresh|sync|update) (?:my )?(?:reminders?|alarms?)\\b", I)

    /** Returns (text to show, line to speak), or null if [text] is not a reminders command. */
    fun command(c: Context, text: String): Pair<String, String>? {
        alarmCommand(c, text)?.let { return it }
        val t = text.trim().trimEnd('.', '!', '?')
        if (t.length > 90) return null
        val off = OFFW.containsMatchIn(t)
        val on = ONW.containsMatchIn(t)

        if (BRIEF.containsMatchIn(t)) {
            if (off) {
                setPref(c, "brief", "off"); applySettings(c)
                return "# ☀️ Morning brief OFF\n• Say **morning brief on** to turn it back on" to "Morning brief is off."
            }
            val m = BRIEF_AT.find(t)
            if (m != null) {
                var h = m.groupValues[1].toInt()
                val min = m.groupValues[2].ifEmpty { "0" }.toInt()
                val ap = m.groupValues[3].lowercase()
                if (ap == "pm" && h < 12) h += 12
                if (ap == "am" && h == 12) h = 0
                if (h in 0..23 && min in 0..59) {
                    val v = "%02d:%02d".format(h, min)
                    setPref(c, "brief", v); applySettings(c)
                    return "# ☀️ Morning brief at **$v**\n• Classes, tithi, Rahu Kalam and new CBSE / NTA notices, every morning" to "Morning brief set for $v."
                }
            }
            if (on) {
                setPref(c, "brief", "06:30"); applySettings(c)
                return "# ☀️ Morning brief ON\n• Every day at **06:30** (change it in settings or say **morning brief at 7 am**)" to "Morning brief is on."
            }
            startWork(c, "brief")
            return "# ☀️ Preparing your brief…\n• I will send it as a notification in about a minute 🔔" to "Preparing your brief."
        }
        if (CLS.containsMatchIn(t)) {
            return if (off) {
                setPref(c, "classrem", "off"); applySettings(c)
                "# ⏰ Class reminders OFF" to "Class reminders are off."
            } else {
                setPref(c, "classrem", "on"); applySettings(c); startWork(c, "sync")
                "# ⏰ Class reminders ON\n• 15 minutes before every Vedantu class\n• Log in once with **login to vedantu** if you have not" to "Class reminders are on."
            }
        }
        if (TIR.containsMatchIn(t)) {
            return if (off) {
                setPref(c, "tiruppavai", "off"); applySettings(c)
                "# 🪔 Tiruppavai OFF" to "Tiruppavai reminders are off."
            } else {
                setPref(c, "tiruppavai", "on"); applySettings(c)
                "# 🪔 Tiruppavai ON\n• One pasuram with its meaning every morning of Margazhi" to "Tiruppavai reminders are on."
            }
        }
        if (FEST.containsMatchIn(t)) {
            return if (off) {
                setPref(c, "festrem", "off"); applySettings(c)
                "# 🪔 Festival and Ekadashi reminders OFF" to "Festival reminders are off."
            } else {
                setPref(c, "festrem", "on"); applySettings(c); startWork(c, "sync")
                "# 🪔 Festival and Ekadashi reminders ON\n• Every evening before, with the correct day when a tithi spans two days" to "Festival reminders are on."
            }
        }
        if (ALVDAY.containsMatchIn(t)) {
            return if (off) {
                setPref(c, "alvarday", "off"); applySettings(c)
                "# 📿 Alvar of the day OFF" to "Alvar of the day is off."
            } else if (on) {
                setPref(c, "alvarday", "on"); applySettings(c)
                "# 📿 Alvar of the day ON\n• Every morning: one Alvar, their works, a pasuram and a lesson" to "Alvar of the day is on."
            } else {
                startWork(c, "alvar")
                "# 📿 Preparing today's Alvar…\n• It will arrive as a notification in about a minute" to "Preparing today's Alvar."
            }
        }
        if (ALV.containsMatchIn(t) && (off || on)) {
            return if (off) {
                setPref(c, "alvarrem", "off"); applySettings(c)
                "# 🪔 Alvar star-day reminders OFF" to "Alvar star reminders are off."
            } else {
                setPref(c, "alvarrem", "on"); applySettings(c); startWork(c, "sync")
                "# 🪔 Alvar star-day reminders ON\n• I will tell you the evening before an Alvar's thirunakshatram, and in your morning brief on the day" to "Alvar star reminders are on."
            }
        }
        if (REFRESH.containsMatchIn(t)) {
            startWork(c, "sync")
            return "# 🔄 Refreshing reminders…\n• Classes and festival dates are being updated" to "Refreshing your reminders."
        }
        return null
    }
}

/** Fires the alarms. */
class NemoAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            "com.nemo.ai.REMIND" -> Reminders.fireReminder(c, i)
            "com.nemo.ai.SYNC" -> Reminders.fireSync(c)
        }
    }
}

/** Alarms are lost when the phone restarts or the app updates: set them again. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        try { Reminders.rearm(c) } catch (_: Exception) {}
    }
}

/** Short-lived foreground service that does the daily job (it needs the network for about a minute). */
class BriefService : Service() {
    private val h = Handler(Looper.getMainLooper())

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        try { startFg() } catch (e: Exception) { stopSelf(); return START_NOT_STICKY }
        val mode = i?.getStringExtra("mode") ?: "all"
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nemo:brief")
        wl.setReferenceCounted(false)
        wl.acquire(6 * 60 * 1000L)
        Thread {
            try { Reminders.runWork(applicationContext, mode) } catch (_: Exception) {}
            finally {
                try { if (wl.isHeld) wl.release() } catch (_: Exception) {}
                h.post {
                    @Suppress("DEPRECATION") stopForeground(true)
                    stopSelf()
                }
            }
        }.start()
        return START_NOT_STICKY
    }

    private fun startFg() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("nemo_work", "Nemo background work", NotificationManager.IMPORTANCE_LOW))
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "nemo_work") else Notification.Builder(this)
        val n = b.setContentTitle("Nemo is preparing your brief…").setSmallIcon(android.R.drawable.ic_popup_sync).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(4100, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(4100, n)
    }
}



