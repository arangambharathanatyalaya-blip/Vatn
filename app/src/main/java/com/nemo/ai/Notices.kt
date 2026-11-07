package com.nemo.ai

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Live CBSE / NTA headlines (Google News RSS, last 7 days) and notices (read from the official websites).
 * Blocking: call [fetch] on a background thread. Returns "" if nothing could be loaded.
 */
object Notices {
    private val I = RegexOption.IGNORE_CASE
    private val ORG = Regex("\\b(cbse|nta|national testing agency|jee ?main|jee ?mains|jee|neet|cuet|ugc ?net|csir ?net|josaa|board exams?)\\b", I)
    private val Q = Regex("\\b(news|headlines?|notices?|notifications?|circulars?|latest|updates?|announcements?|announced|advisory|advisories|what's new|whats new|any new|new rules?|recent|recently|this week|breaking)\\b", I)
    private val NTA = Regex("\\b(nta|national testing agency|jee|neet|cuet|ugc ?net|csir ?net)\\b", I)
    private val CBSE = Regex("\\b(cbse|board exams?)\\b", I)
    private val KEY = Regex("notice|notification|circular|public|advisory|admit|result|answer key|registration|extension|extended|schedule|date ?sheet|exam|bulletin|sample|syllabus|revised|postpon|re-exam|reschedul|declared|released|counselling|scheme|cut ?off|city|slip|challenge|\\d{4}", I)
    private val A = Regex("<a\\b[^>]*?href\\s*=\\s*[\"']([^\"'#][^\"']*)[\"'][^>]*>(.*?)</a>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    private const val CACHE_MS = 10 * 60 * 1000L
    private val cache = HashMap<String, Pair<Long, String>>()

    /** "latest CBSE notice", "NTA news", "any JEE Main update", "NEET headlines" ... */
    fun wants(text: String): Boolean {
        val s = text.lowercase().trim()
        if (s.length > 160 || s.startsWith("quiz") || s.startsWith("formula sheet:")) return false
        if (Regex("\\b(explain|solve|derive|prove|chapter|formula|numerical|calculate|mcq|question paper)\\b").containsMatchIn(s)) return false
        return ORG.containsMatchIn(s) && Q.containsMatchIn(s)
    }

    private fun unesc(s: String) = s.replace("<![CDATA[", "").replace("]]>", "")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&apos;", "'").replace("&nbsp;", " ")

    private fun get(url: String): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 7000
        c.readTimeout = 12000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36")
        c.setRequestProperty("Accept-Language", "en-IN,en;q=0.9")
        try {
            if (c.responseCode !in 200..299) null
            else c.inputStream.bufferedReader().use { it.readText() }.take(400_000)
        } finally { c.disconnect() }
    } catch (e: Exception) { null }

    /** Headlines from Google News RSS. */
    private fun news(label: String, query: String): String {
        val url = "https://news.google.com/rss/search?q=" + URLEncoder.encode("$query when:7d", "UTF-8") + "&hl=en-IN&gl=IN&ceid=IN:en"
        val xml = get(url) ?: return ""
        val inFmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.ENGLISH)
        val outFmt = SimpleDateFormat("d MMM", Locale.ENGLISH)
        val out = ArrayList<String>()
        for (m in Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL).findAll(xml)) {
            val item = m.groupValues[1]
            var title = unesc(Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL).find(item)?.groupValues?.get(1).orEmpty()).trim()
            if (title.isEmpty()) continue
            val src = unesc(Regex("<source[^>]*>(.*?)</source>", RegexOption.DOT_MATCHES_ALL).find(item)?.groupValues?.get(1).orEmpty()).trim()
            if (src.isNotEmpty() && title.endsWith(" - $src")) title = title.removeSuffix(" - $src").trim()
            val d = Regex("<pubDate>(.*?)</pubDate>").find(item)?.groupValues?.get(1).orEmpty().let { s ->
                try { outFmt.format(inFmt.parse(s)!!) } catch (e: Exception) { "" }
            }
            out.add("- " + (if (d.isNotEmpty()) "[$d] " else "") + title + (if (src.isNotEmpty()) " (" + src + ")" else ""))
            if (out.size >= 8) break
        }
        return if (out.isEmpty()) "" else "== NEWS HEADLINES: $label (Google News, last 7 days, newest first) ==\n" + out.joinToString("\n")
    }

    /** Notice links read from an official page (layout-independent: every link with a notice-like title). */
    private fun official(name: String, base: String): String {
        val html = get(base) ?: return ""
        val seen = HashSet<String>()
        val out = ArrayList<String>()
        for (m in A.findAll(html)) {
            val href = m.groupValues[1].trim()
            if (href.startsWith("javascript", true) || href.startsWith("mailto", true) || href.startsWith("tel", true)) continue
            val t = unesc(m.groupValues[2].replace(Regex("<[^>]+>"), " ")).replace(Regex("\\s+"), " ").trim()
            if (t.length < 18 || t.length > 220) continue
            val full = try { URL(URL(base), href).toString() } catch (e: Exception) { continue }
            val pdf = full.contains(".pdf", true)
            if (!pdf && !KEY.containsMatchIn(t)) continue
            if (!seen.add(t.lowercase())) continue
            val d = Regex("(20\\d{2})(\\d{2})(\\d{2})\\d{6}").find(full)?.let { "${it.groupValues[1]}-${it.groupValues[2]}-${it.groupValues[3]}" }
            out.add("- " + (if (d != null) "[$d] " else "") + t + (if (pdf) " (PDF notice)" else ""))
            if (out.size >= 14) break
        }
        return if (out.isEmpty()) "" else "== OFFICIAL NOTICES: $name ($base, as listed on the page, usually newest first) ==\n" + out.joinToString("\n")
    }

    fun fetch(text: String): String {
        val s = text.lowercase()
        val nta = NTA.containsMatchIn(s)
        val cbse = CBSE.containsMatchIn(s)
        val jee = Regex("\\bjee\\b").containsMatchIn(s)
        val neet = Regex("\\bneet\\b").containsMatchIn(s)
        val cuet = Regex("\\bcuet\\b").containsMatchIn(s)
        val net = Regex("\\bugc ?net\\b").containsMatchIn(s)
        val key = "$nta|$cbse|$jee|$neet|$cuet|$net"
        cache[key]?.let { if (System.currentTimeMillis() - it.first < CACHE_MS) return it.second }

        val jobs = ArrayList<() -> String>()
        if (cbse || !nta) {
            jobs.add { news("CBSE", "CBSE") }
            jobs.add { official("CBSE", "https://www.cbse.gov.in/cbsenew/cbse.html") }
            jobs.add { official("CBSE Academic", "https://cbseacademic.nic.in/") }
        }
        if (nta || !cbse) {
            val q = when {
                jee -> "JEE Main NTA"
                neet -> "NEET UG NTA"
                cuet -> "CUET UG NTA"
                net -> "UGC NET NTA"
                else -> "NTA exam notice"
            }
            jobs.add { news("NTA / $q", q) }
            jobs.add { official("NTA", "https://nta.ac.in/") }
            if (jee) jobs.add { official("JEE Main", "https://jeemain.nta.nic.in/") }
            if (neet) jobs.add { official("NEET UG", "https://neet.nta.nic.in/") }
            if (cuet) jobs.add { official("CUET UG", "https://cuet.nta.nic.in/") }
        }

        val res = Array(jobs.size) { "" }
        val threads = jobs.mapIndexed { i, j ->
            Thread { res[i] = try { j() } catch (e: Exception) { "" } }.also { it.start() }
        }
        val end = System.currentTimeMillis() + 20000
        threads.forEach { it.join(maxOf(1L, end - System.currentTimeMillis())) }

        val body = res.filter { it.isNotBlank() }.joinToString("\n\n")
        val out = if (body.isBlank()) "" else "FETCHED: ${Brain.nowText()}\n\n$body"
        if (out.isNotBlank()) cache[key] = System.currentTimeMillis() to out
        return out
    }
}
