package com.nemo.ai

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Live Chennai Panchang retrieval.
 *
 * Data source: India API, GET /v1/panchang/{date}?pincode=600001&tz=Asia/Kolkata
 * The API documents an astronomical sidereal calculation using Lahiri ayanamsa.
 * This is NOT Vakya Panchangam. Do not describe these values as Vakya values.
 *
 * For today, the running tithi/nakshatra are selected at the current Chennai time.
 * For another date, the running tithi/nakshatra are selected at local sunrise,
 * which is the conventional day reference for a daily Panchang.
 */
object PanchangFetcher {
    private const val BASE = "https://api.dharun.dev/v1/panchang/"
    private const val PINCODE = "600001"
    private const val TIME_ZONE = "Asia/Kolkata"
    private val zone = TimeZone.getTimeZone(TIME_ZONE)

    private val otherCityPattern = Regex(
        """\b(madurai|coimbatore|tiruchirappalli|trichy|salem|tirunelveli|erode|vellore|thanjavur|""" +
            """bengaluru|bangalore|mumbai|delhi|new delhi|hyderabad|kochi|ernakulam|""" +
            """thiruvananthapuram|trivandrum|puducherry|pondicherry|mysuru|mysore|""" +
            """tiruppur|hosur|kanchipuram|chennai)\b""",
        RegexOption.IGNORE_CASE
    )

    fun fetch(question: String): String? {
        return try {
            val q = question.lowercase(Locale.ROOT)
            val requested = requestedDate(question) ?: return null

            // This build uses the Chennai pincode. Never label its result as another city.
            val cityMention = otherCityPattern.find(q)?.value
            if (cityMention != null && !cityMention.equals("chennai", true)) return null

            val url = URL(
                BASE + requested +
                    "?pincode=" + PINCODE +
                    "&tz=" + URLEncoder.encode(TIME_ZONE, "UTF-8")
            )

            val connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12000
                readTimeout = 18000
                useCaches = false
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Nemo-Android/1.1")
            }

            val raw: String
            try {
                val status = connection.responseCode
                val stream = if (status in 200..299) {
                    connection.inputStream
                } else {
                    connection.errorStream
                }

                raw = stream?.bufferedReader(Charsets.UTF_8)?.use {
                    it.readText()
                } ?: return null

                if (status !in 200..299) return null
            } finally {
                connection.disconnect()
            }

            val root = JSONObject(raw)
            val data = root.optJSONObject("data") ?: return null

            val tithis = data.optJSONArray("tithi") ?: JSONArray()
            val nakshatras = data.optJSONArray("nakshatra") ?: JSONArray()

            if (tithis.length() == 0 || nakshatras.length() == 0) {
                return null
            }

            val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                timeZone = zone
            }

            val today = dateFormat.format(Date())
            val sunrise = data.optString("sunrise")

            val anchor = if (requested == today) {
                System.currentTimeMillis()
            } else {
                parseTime(sunrise).takeIf { it > 0L }
                    ?: parseTime(requested + "T06:00:00+05:30")
            }

            val activeTithi = activeEntry(tithis, anchor) ?: return null
            val activeNak = activeEntry(nakshatras, anchor) ?: return null

            val place = data.optJSONObject("place")
                ?.optString("name")
                .orEmpty()
                .ifBlank { "Chennai" }

            if (!place.equals("Chennai", true)) return null

            val out = StringBuilder()

            out.append("🪔 CHENNAI PANCHANG — ")
                .append(requested)
                .append('\n')

            appendObjectLine(out, "Day", data.optJSONObject("weekday"))
            appendObjectLine(
                out,
                "Tamil date",
                data.optJSONObject("tamilMonth"),
                includeDay = true
            )
            appendObjectLine(out, "Tamil year", data.optJSONObject("tamilYear"))

            out.append('\n')

            out.append("RUNNING AT ")
                .append(if (requested == today) "CURRENT TIME" else "SUNRISE")
                .append('\n')

            out.append("• Thithi: ")
                .append(displayName(activeTithi))
                .append(paksha(activeTithi))
                .append('\n')

            out.append("  Starts: ")
                .append(timeText(activeTithi.optString("start")))
                .append('\n')

            out.append("  Ends: ")
                .append(timeText(activeTithi.optString("end")))
                .append('\n')

            out.append("• Nakshatra: ")
                .append(displayName(activeNak))
                .append('\n')

            if (activeNak.has("pada")) {
                out.append("  Pada: ")
                    .append(activeNak.optInt("pada"))
                    .append('\n')
            }

            out.append("  Starts: ")
                .append(timeText(activeNak.optString("start")))
                .append('\n')

            out.append("  Ends: ")
                .append(timeText(activeNak.optString("end")))
                .append('\n')

            appendActiveAndNext(out, "Yoga", data.optJSONArray("yoga"), anchor)
            appendActiveAndNext(out, "Karana", data.optJSONArray("karana"), anchor)

            out.append('\n')

            appendTime(out, "Sunrise", data.optString("sunrise"))
            appendTime(out, "Sunset", data.optString("sunset"))
            appendTime(out, "Moonrise", data.optString("moonrise"))
            appendTime(out, "Moonset", data.optString("moonset"))

            appendWindow(out, "Rahu Kalam", data.optJSONObject("rahuKalam"))
            appendWindow(out, "Yamagandam", data.optJSONObject("yamagandam"))
            appendWindow(out, "Gulikai", data.optJSONObject("gulikaKalam"))
            appendWindow(
                out,
                "Abhijit Muhurta",
                data.optJSONObject("abhijitMuhurta")
            )

            appendObjectLine(out, "Sun sign", data.optJSONObject("sunSign"))
            appendObjectLine(out, "Moon sign", data.optJSONObject("moonSign"))

            val lunar = data.optJSONObject("lunarMonth")

            if (lunar != null) {
                val amanta = lunar.optString("amanta")
                val purnimanta = lunar.optString("purnimanta")

                if (amanta.isNotBlank() || purnimanta.isNotBlank()) {
                    out.append("• Lunar month: ")

                    if (amanta.isNotBlank()) {
                        out.append(amanta).append(" (Amanta)")
                    }

                    if (purnimanta.isNotBlank()) {
                        if (amanta.isNotBlank()) out.append(" / ")
                        out.append(purnimanta).append(" (Purnimanta)")
                    }

                    if (lunar.optBoolean("adhika")) {
                        out.append(" — Adhika")
                    }

                    out.append('\n')
                }
            }

            val ayanamsa = data.opt("ayanamsa")

            if (ayanamsa is Number) {
                out.append("• Ayanamsa: Lahiri (")
                    .append(
                        String.format(
                            Locale.US,
                            "%.6f°",
                            ayanamsa.toDouble()
                        )
                    )
                    .append(")\n")
            }

            out.append("\nLocation: ")
                .append(place)
                .append(", Tamil Nadu (")
                .append(TIME_ZONE)
                .append(")\n")

            out.append(
                "Calculation/source: India API astronomical sidereal Panchang, Lahiri ayanamsa. "
            )
            out.append(
                "This is not Vakya Panchangam. Festival/vrat observance is not supplied by this endpoint."
            )

            // Keep this exact machine-readable suffix:
            // Reminders.kt reads it for Azhwar-star logic.
            out.append("\nNakshatra: ")
                .append(activeNak.optString("name"))
                .append(" | Tamil month: ")
                .append(
                    data.optJSONObject("tamilMonth")
                        ?.optString("name")
                        .orEmpty()
                )

            out.toString()
        } catch (_: Exception) {
            null
        }
    }

    private fun requestedDate(question: String): String? {
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = zone
            isLenient = false
        }

        val explicit = Regex("""\b(20\d{2}-\d{2}-\d{2})\b""")
            .find(question)
            ?.groupValues
            ?.get(1)

        if (explicit != null) {
            return try {
                format.parse(explicit)?.let { format.format(it) }
            } catch (_: Exception) {
                null
            }
        }

        val cal = Calendar.getInstance(zone)
        val q = question.lowercase(Locale.ROOT)

        when {
            Regex("""\btomorrow\b""").containsMatchIn(q) ->
                cal.add(Calendar.DAY_OF_MONTH, 1)

            Regex("""\byesterday\b""").containsMatchIn(q) ->
                cal.add(Calendar.DAY_OF_MONTH, -1)

            Regex("""\btoday\b|\bnow\b|\bcurrent\b""")
                .containsMatchIn(q) -> Unit

            else -> Unit
        }

        return format.format(cal.time)
    }

    private fun activeEntry(items: JSONArray, at: Long): JSONObject? {
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val start = parseTime(item.optString("start"))
            val end = parseTime(item.optString("end"))

            if (start > 0L && end > 0L && at >= start && at < end) {
                return item
            }
        }

        return null
    }

    private fun appendActiveAndNext(
        out: StringBuilder,
        label: String,
        items: JSONArray?,
        at: Long
    ) {
        if (items == null || items.length() == 0) return

        val current = activeEntry(items, at) ?: return

        out.append("• ")
            .append(label)
            .append(": ")
            .append(displayName(current))
            .append(" until ")
            .append(timeText(current.optString("end")))
            .append('\n')

        val next = (0 until items.length())
            .mapNotNull { items.optJSONObject(it) }
            .firstOrNull {
                it.optString("start") == current.optString("end")
            }

        if (next != null) {
            out.append("  Next: ")
                .append(displayName(next))
                .append(" from ")
                .append(timeText(next.optString("start")))
                .append('\n')
        }
    }

    private fun appendObjectLine(
        out: StringBuilder,
        label: String,
        obj: JSONObject?,
        includeDay: Boolean = false
    ) {
        if (obj == null) return

        val name = obj.optString("name")
            .ifBlank { obj.optString("tamil") }

        if (name.isBlank()) return

        out.append("• ")
            .append(label)
            .append(": ")
            .append(name)

        val tamil = obj.optString("tamil")

        if (tamil.isNotBlank() && !name.contains(tamil)) {
            out.append(" (").append(tamil).append(')')
        }

        if (includeDay && obj.has("day")) {
            out.append(" ").append(obj.optInt("day"))
        }

        out.append('\n')
    }

    private fun appendTime(
        out: StringBuilder,
        label: String,
        value: String
    ) {
        if (value.isNotBlank()) {
            out.append("• ")
                .append(label)
                .append(": ")
                .append(timeText(value))
                .append('\n')
        }
    }

    private fun appendWindow(
        out: StringBuilder,
        label: String,
        obj: JSONObject?
    ) {
        if (obj == null) return

        val start = obj.optString("start")
        val end = obj.optString("end")

        if (start.isBlank() || end.isBlank()) return

        out.append("• ")
            .append(label)
            .append(": ")
            .append(timeText(start))
            .append(" – ")
            .append(timeText(end))
            .append('\n')
    }

    private fun displayName(item: JSONObject): String {
        val english = item.optString("name")
            .ifBlank { "Not provided" }

        val tamil = item.optString("tamil")

        return if (tamil.isNotBlank()) {
            "$english ($tamil)"
        } else {
            english
        }
    }

    private fun paksha(item: JSONObject): String = when (
        item.optString("paksha").lowercase(Locale.ROOT)
    ) {
        "shukla" -> " — Shukla Paksha (Valarpirai)"
        "krishna" -> " — Krishna Paksha (Theipirai)"
        else -> ""
    }

    private fun parseTime(value: String): Long {
        if (value.isBlank()) return 0L

        val patterns = arrayOf(
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mmXXX",
            "yyyy-MM-dd'T'HH:mm:ss'Z'"
        )

        for (pattern in patterns) {
            try {
                val parser = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = zone
                    isLenient = false
                }

                parser.parse(value)?.let {
                    return it.time
                }
            } catch (_: Exception) {
                // Try the next supported ISO timestamp shape.
            }
        }

        return 0L
    }

    private fun timeText(value: String): String {
        val timestamp = parseTime(value)

        if (timestamp <= 0L) return "time unavailable"

        return SimpleDateFormat(
            "hh:mm a, dd MMM",
            Locale.ENGLISH
        ).apply {
            timeZone = zone
        }.format(Date(timestamp))
    }
}
