package com.nemo.ai

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Retrieves real Panchang values for Chennai independently of Gemini.
 * Source: India API Panchang endpoint (Lahiri ayanamsa calculation).
 * This is an astronomical sidereal calculation, not a claim that it matches Vakya.
 */
object PanchangFetcher {
    private const val BASE = "https://api.dharun.dev/v1/panchang/"
    private val zone = TimeZone.getTimeZone("Asia/Kolkata")

    fun fetch(question: String): String? {
        return try {
            // This endpoint is currently configured for Chennai. Never label its values as another city.
            val qLower = question.lowercase(Locale.ROOT)
            if (Regex("\\b(madurai|coimbatore|tiruchirappalli|trichy|salem|tirunelveli|erode|vellore|thanjavur)\\b").containsMatchIn(qLower)) return null
            val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = zone }
            val today = dateFormat.format(Date())
            val explicitDate = Regex("\\b(20\\d{2}-\\d{2}-\\d{2})\\b").find(question)?.groupValues?.get(1)
            val requested = if (explicitDate != null) explicitDate else {
                val cal = Calendar.getInstance(zone)
                if (Regex("\\b(tomorrow)\\b").containsMatchIn(qLower)) cal.add(Calendar.DAY_OF_MONTH, 1)
                else if (Regex("\\b(yesterday)\\b").containsMatchIn(qLower)) cal.add(Calendar.DAY_OF_MONTH, -1)
                dateFormat.format(cal.time)
            }
            val url = BASE + requested + "?pincode=600001&tz=" + URLEncoder.encode("Asia/Kolkata", "UTF-8")
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 15000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Nemo-Android/1.0")
            }
            val raw: String
            try {
                val code = connection.responseCode
                raw = (if (code in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader()?.use { it.readText() } ?: return null
                if (code !in 200..299) return null
            } finally {
                connection.disconnect()
            }

            val root = JSONObject(raw)
            val data = root.optJSONObject("data") ?: return null
            val tithi = data.optJSONArray("tithi") ?: JSONArray()
            val nak = data.optJSONArray("nakshatra") ?: JSONArray()
            if (tithi.length() == 0 || nak.length() == 0) return null

            val anchor = if (requested == today) System.currentTimeMillis() else parseTime(requested + "T12:00:00+05:30")
            val activeTithi = activeEntry(tithi, anchor) ?: return null
            val activeNak = activeEntry(nak, anchor) ?: return null
            val tamilMonth = data.optJSONObject("tamilMonth")
            val weekday = data.optJSONObject("weekday")
            val place = data.optJSONObject("place")?.optString("name", "Chennai") ?: "Chennai"

            val out = StringBuilder()
            out.append("# 🪔 Chennai Panchang — ").append(requested).append("\n")
            if (weekday != null) out.append("• Day: ").append(weekday.optString("name")).append("\n")
            out.append("• Thithi: ").append(name(activeTithi)).append(paksha(activeTithi))
            if (activeTithi.optString("tamil").isNotBlank()) out.append(" (தமிழ்: ").append(activeTithi.optString("tamil")).append(")")
            out.append(" — ").append(timeText(activeTithi.optString("end"))).append(" வரை\n")
            out.append("• Nakshatra: ").append(name(activeNak))
            if (activeNak.optString("tamil").isNotBlank()) out.append(" (தமிழ்: ").append(activeNak.optString("tamil")).append(")")
            out.append(" — ").append(timeText(activeNak.optString("end"))).append(" வரை\n")
            if (tamilMonth != null) {
                out.append("• Tamil month: ").append(tamilMonth.optString("name"))
                if (tamilMonth.optString("tamil").isNotBlank()) out.append(" (").append(tamilMonth.optString("tamil")).append(")")
                if (tamilMonth.has("day")) out.append(" ").append(tamilMonth.optInt("day"))
                out.append("\n")
            }
            val nextTithi = nextEntry(tithi, activeTithi)
            if (nextTithi != null) out.append("• Then: ").append(name(nextTithi)).append(" from ").append(timeText(nextTithi.optString("start"))).append("\n")
            val nextNak = nextEntry(nak, activeNak)
            if (nextNak != null) out.append("• Then Nakshatra: ").append(name(nextNak)).append(" from ").append(timeText(nextNak.optString("start"))).append("\n")
            val rahu = data.optJSONObject("rahuKalam")
            if (rahu != null) out.append("• Rahu Kalam: ").append(timeText(rahu.optString("start"))).append(" – ").append(timeText(rahu.optString("end"))).append("\n")
            val yama = data.optJSONObject("yamagandam")
            if (yama != null) out.append("• Yamagandam: ").append(timeText(yama.optString("start"))).append(" – ").append(timeText(yama.optString("end"))).append("\n")
            val gulika = data.optJSONObject("gulikaKalam")
            if (gulika != null) out.append("• Gulikai: ").append(timeText(gulika.optString("start"))).append(" – ").append(timeText(gulika.optString("end"))).append("\n")
            out.append("• Location: ").append(place).append(", Tamil Nadu (IST)\n")
            out.append("• Source: api.dharun.dev Panchang — Lahiri ayanamsa calculation. This may differ from Vakya Panchangam.")
            // Reminders.kt reads this exact machine-readable line for Azhwar star reminders.
            out.append("\nNakshatra: ").append(activeNak.optString("name"))
                .append(" | Tamil month: ").append(tamilMonth?.optString("name") ?: "")
            out.toString()
        } catch (_: Exception) {
            null
        }
    }

    private fun activeEntry(items: JSONArray, at: Long): JSONObject? {
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val start = parseTime(item.optString("start"))
            val end = parseTime(item.optString("end"))
            if (start > 0L && end > 0L && at >= start && at < end) return item
        }
        return null
    }

    private fun nextEntry(items: JSONArray, current: JSONObject): JSONObject? {
        val end = current.optString("end")
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            if (item !== current && item.optString("start") == end) return item
        }
        return null
    }

    private fun name(item: JSONObject): String = item.optString("name").ifBlank { "Not provided" }
    private fun paksha(item: JSONObject): String = when (item.optString("paksha").lowercase(Locale.ROOT)) {
        "shukla" -> " (Shukla / Valarpirai)"
        "krishna" -> " (Krishna / Theipirai)"
        else -> ""
    }

    private fun parseTime(value: String): Long = try {
        if (value.isBlank()) 0L else SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).apply { timeZone = zone }.parse(value)?.time ?: 0L
    } catch (_: Exception) { 0L }

    private fun timeText(value: String): String {
        return try {
            val date = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).apply { timeZone = zone }.parse(value)
            if (date == null) "time unavailable"
            else SimpleDateFormat("hh:mm a, dd MMM", Locale.ENGLISH).apply { timeZone = zone }.format(date)
        } catch (_: Exception) { "time unavailable" }
    }
}
