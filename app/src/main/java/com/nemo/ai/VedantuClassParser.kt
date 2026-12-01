package com.nemo.ai

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Conservative, on-device Vedantu timetable parser. It never calls an AI API. */
object VedantuClassParser {
    data class ClassItem(val title: String, val startMillis: Long)

    private val tz = TimeZone.getTimeZone("Asia/Kolkata")
    private val datePatterns = listOf(
        Regex("\\b(20\\d{2})-(\\d{1,2})-(\\d{1,2})\\b"),
        Regex("\\b(\\d{1,2})[/-](\\d{1,2})[/-](20\\d{2})\\b"),
        Regex("\\b(\\d{1,2})\\s+(Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:tember)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)\\s+(20\\d{2})\\b", RegexOption.IGNORE_CASE)
    )
    private val timeRe = Regex("\\b(0?[1-9]|1[0-2])(?::([0-5]\\d))?\\s*(AM|PM)\\b|\\b([01]?\\d|2[0-3]):([0-5]\\d)\\b", RegexOption.IGNORE_CASE)
    private val signal = Regex("\\b(live|class|lecture|session|subject|topic|batch)\\b", RegexOption.IGNORE_CASE)
    private val noise = Regex("\\b(deadline|assignment|recording|recorded|uploaded|duration|ends at)\\b", RegexOption.IGNORE_CASE)

    private fun dateMillis(s: String): Long? {
        for ((i, re) in datePatterns.withIndex()) {
            val m = re.find(s) ?: continue
            val fmt = when (i) { 0 -> "yyyy-M-d"; 1 -> "d-M-yyyy"; else -> "d MMMM yyyy" }
            val value = when (i) {
                0 -> "${m.groupValues[1]}-${m.groupValues[2]}-${m.groupValues[3]}"
                1 -> "${m.groupValues[1]}-${m.groupValues[2]}-${m.groupValues[3]}"
                else -> "${m.groupValues[1]} ${m.groupValues[2].take(3)} ${m.groupValues[3]}"
            }
            return try { SimpleDateFormat(fmt, Locale.ENGLISH).apply { isLenient = false; timeZone = tz }.parse(value)?.time } catch (_: Exception) { null }
        }
        return null
    }

    private fun timeParts(s: String): Pair<Int, Int>? {
        val m = timeRe.find(s) ?: return null
        return try {
            if (m.groupValues[1].isNotEmpty()) {
                var h = m.groupValues[1].toInt(); val min = m.groupValues[2].ifBlank { "00" }.toInt()
                if (m.groupValues[3].equals("PM", true) && h != 12) h += 12
                if (m.groupValues[3].equals("AM", true) && h == 12) h = 0
                h to min
            } else m.groupValues[4].toInt() to m.groupValues[5].toInt()
        } catch (_: Exception) { null }
    }

    fun parse(text: String, now: Long = System.currentTimeMillis()): List<ClassItem> {
        val lines = text.replace('\u00a0', ' ').lines().map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotBlank() }
        val out = LinkedHashMap<Long, ClassItem>()
        // Vedantu's rendered table may place date, time and subject in adjacent DOM text lines.
        for (i in lines.indices) {
            val window = lines.subList(i, minOf(lines.size, i + 5))
            val block = window.joinToString(" | ")
            if (noise.containsMatchIn(block)) continue
            if (!signal.containsMatchIn(block)) continue
            val date = window.firstNotNullOfOrNull { dateMillis(it) } ?: continue
            val timeLine = window.firstOrNull { timeRe.containsMatchIn(it) } ?: continue
            val hm = timeParts(timeLine) ?: continue
            val cal = Calendar.getInstance(tz, Locale.ENGLISH).apply {
                timeInMillis = date
                set(Calendar.HOUR_OF_DAY, hm.first); set(Calendar.MINUTE, hm.second)
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
            val start = cal.timeInMillis
            if (start <= now || start > now + 49L * 60 * 60 * 1000) continue
            val title = window.filter { it != timeLine && dateMillis(it) == null && !signal.matches(it) }
                .joinToString(" - ").take(120).ifBlank { "Vedantu live class" }
            out[start] = ClassItem(title, start)
        }
        return out.values.sortedBy { it.startMillis }
    }
}
