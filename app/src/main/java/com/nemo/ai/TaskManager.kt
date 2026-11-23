
package com.nemo.ai

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.Manifest
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Local topic tracker. Tasks remain on-device and reminders are re-armed after reboot. */
object TaskManager {
    private const val KEY = "items"
    private const val CHANNEL = "nemo_tasks"
    private const val BASE = 31000

    data class Task(
        val id: Long,
        val topic: String,
        val due: Long,
        val done: Boolean
    )

    private fun read(c: Context): MutableList<Task> = try {
        val a = JSONArray(Cfg.p(c).getString(KEY, "[]"))
        MutableList(a.length()) { i ->
            val o = a.getJSONObject(i)
            Task(
                o.getLong("id"),
                o.getString("topic"),
                o.getLong("due"),
                o.optBoolean("done")
            )
        }
    } catch (_: Exception) {
        mutableListOf()
    }

    private fun write(c: Context, list: List<Task>) {
        val a = JSONArray()
        list.forEach {
            a.put(
                JSONObject()
                    .put("id", it.id)
                    .put("topic", it.topic)
                    .put("due", it.due)
                    .put("done", it.done)
            )
        }
        Cfg.p(c).edit().putString(KEY, a.toString()).apply()
        rearm(c)
    }

    private fun dueDate(text: String): Long {
        val cal = Calendar.getInstance()
        val t = text.lowercase(Locale.ENGLISH)

        when {
            Regex("\\bday after tomorrow\\b").containsMatchIn(t) ->
                cal.add(Calendar.DAY_OF_YEAR, 2)

            Regex("\\btomorrow\\b").containsMatchIn(t) ->
                cal.add(Calendar.DAY_OF_YEAR, 1)

            else -> {
                val match = Regex(
                    "\\b(monday|tuesday|wednesday|thursday|friday|saturday|sunday)\\b"
                ).find(t)

                if (match != null) {
                    val day = match.groupValues[1]
                    val target = listOf(
                        "sunday", "monday", "tuesday", "wednesday",
                        "thursday", "friday", "saturday"
                    ).indexOf(day) + 1

                    var add =
                        (target - cal.get(Calendar.DAY_OF_WEEK) + 7) % 7

                    if (add == 0) add = 7
                    cal.add(Calendar.DAY_OF_YEAR, add)
                }
            }
        }

        cal.set(Calendar.HOUR_OF_DAY, 18)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)

        return if (cal.timeInMillis <= System.currentTimeMillis()) {
            System.currentTimeMillis() + 10_000L
        } else {
            cal.timeInMillis
        }
    }

    private fun extractTopic(text: String): String {
        var s = text.trim().trimEnd('.', '!', '?')

        s = s.replace(
            Regex(
                "(?i)^\\s*(nemo[, ]*)?(i have to|i need to|i must|please )?\\s*(complete|finish|study|revise|do)\\s+"
            ),
            ""
        )

        s = s.replace(
            Regex(
                "(?i)\\s+(today|tomorrow|day after tomorrow|on monday|on tuesday|on wednesday|on thursday|on friday|on saturday|on sunday|by monday|by tuesday|by wednesday|by thursday|by friday|by saturday|by sunday)$"
            ),
            ""
        )

        s = s.replace(
            Regex("(?i)\\s+(today|tomorrow)$"),
            ""
        )

        return s.trim().take(100)
    }

    private fun reminderAt(c: Context, task: Task) {
        val i = Intent(c, TaskAlarmReceiver::class.java)
            .setAction("com.nemo.ai.TASK_REMINDER")
            .putExtra("id", task.id)

        val pi = PendingIntent.getBroadcast(
            c,
            (BASE + (task.id % 100000)).toInt(),
            i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    task.due,
                    pi
                )
            } else {
                am.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    task.due,
                    pi
                )
            }
        } catch (_: SecurityException) {
            try {
                am.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    task.due,
                    pi
                )
            } catch (_: Exception) {
            }
        }
    }

    fun rearm(c: Context) {
        read(c)
            .filter {
                !it.done && it.due > System.currentTimeMillis()
            }
            .forEach {
                reminderAt(c, it)
            }
    }

    fun handle(c: Context, raw: String): Pair<String, String>? {
        val t = raw.trim()
        val low = t.lowercase(Locale.ENGLISH)

        // Show pending tasks
        if (
            Regex(
                "\\b(show|list|view)\\s+(my\\s+)?(tasks|topics)\\b|\\bmy pending (tasks|topics)\\b"
            ).containsMatchIn(low)
        ) {
            val pending = read(c)
                .filter { !it.done }
                .sortedBy { it.due }

            if (pending.isEmpty()) {
                return (
                    "# 📚 No pending topics\n" +
                    "Tell me a topic you need to complete, for example: " +
                    "**I have to complete Rotational Motion tomorrow**."
                ) to "You have no pending topics."
            }

            val f = SimpleDateFormat(
                "EEE, d MMM · h:mm a",
                Locale.getDefault()
            )

            val body = pending.joinToString("\n") {
                "• ${it.topic} — ${f.format(Date(it.due))}"
            }

            return (
                "# 📚 Your pending topics\n$body"
            ) to "You have ${pending.size} pending topics."
        }

        // Mark a task completed
        val doneMatch = Regex(
            "(?i)^(?:i )?(?:completed|finished|done with)\\s+(.+)$"
        ).find(t)

        if (doneMatch != null) {
            val topic = doneMatch.groupValues[1]
                .trim()
                .trimEnd('.', '!')

            val list = read(c)

            val idx = list.indexOfLast {
                !it.done && it.topic.equals(topic, true)
            }

            if (idx < 0) {
                return (
                    "I couldn't find **$topic** in your pending topics. " +
                    "Say **show my tasks** to see them."
                ) to "I couldn't find that topic."
            }

            list[idx] = list[idx].copy(done = true)
            write(c, list)

            return (
                "# ✅ Completed\n**$topic** is marked as finished. Great work!"
            ) to "Marked $topic as completed."
        }

        // Let normal AI handle teaching requests
        val assist = Regex(
            "(?i)^(?:help me with|teach me|explain)\\s+(.+)$"
        ).find(t)

        if (assist != null) return null

        val explicitTask = Regex(
            "(?i)\\b(i have to|i need to|i must|need to|have to|must)\\s+(complete|finish|study|revise)\\b|^(?:complete|finish|study|revise)\\s+.+"
        ).containsMatchIn(t)

        // Recognise common academic topics when spoken alone
        val academicTopic = Regex(
            "(?i)\\b(motion|gravitation|rotation|rotational|projectile|kinematics|thermodynamics|chemical bonding|atomic structure|equilibrium|redox|periodic table|trigonometry|quadratic|binomial|permutation|combination|straight lines|conic sections|work energy|mechanical properties|fluids|electrostatics|current electricity|waves|optics|organic chemistry|limits|derivatives|integration)\\b"
        ).containsMatchIn(t)

        val bareTopic =
            academicTopic &&
            t.length <= 90 &&
            !t.contains('?') &&
            !Regex(
                "(?i)\\b(what|why|how|explain|solve|teach|help|define)\\b"
            ).containsMatchIn(t)

        if ((!explicitTask && !bareTopic) || t.length > 180) {
            return null
        }

        val topic = extractTopic(t)
        if (topic.length < 2) return null

        val due = dueDate(t)
        val list = read(c)

        val existing = list.indexOfFirst {
            !it.done && it.topic.equals(topic, true)
        }

        val task = Task(
            if (existing >= 0) list[existing].id
            else System.currentTimeMillis(),
            topic,
            due,
            false
        )

        if (existing >= 0) {
            list[existing] = task
        } else {
            list.add(task)
        }

        write(c, list)

        val f = SimpleDateFormat(
            "EEEE, d MMMM",
            Locale.getDefault()
        ).format(Date(due))

        return (
            "# 📚 Topic saved!\n" +
            "**$topic**\n" +
            "• Completion day: **$f**\n" +
            "• Reminder: **6:00 PM**\n\n" +
            "I can help you learn it, make a study plan, explain concepts " +
            "and practise CBSE/JEE questions. Say **help me with $topic** " +
            "whenever you're ready."
        ) to "Saved $topic. I'll remind you at 6 PM on $f."
    }

    fun fire(c: Context, id: Long) {
        val task = read(c).firstOrNull {
            it.id == id && !it.done
        } ?: return

        if (
            Build.VERSION.SDK_INT >= 33 &&
            c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return

        val nm = c.getSystemService(NotificationManager::class.java) ?: return

        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    "Nemo topic reminders",
                    NotificationManager.IMPORTANCE_HIGH
                )
            )
        }

        val open = Intent(c, OverlayService::class.java)
            .setAction("ASK")
            .putExtra(
                "text",
                "Help me complete ${task.topic}. Teach the topic step by step and give me practice questions."
            )

        val pi =
            if (Build.VERSION.SDK_INT >= 26) {
                PendingIntent.getForegroundService(
                    c,
                    id.toInt(),
                    open,
                    PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                PendingIntent.getService(
                    c,
                    id.toInt(),
                    open,
                    PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
                )
            }

        @Suppress("DEPRECATION")
        val b =
            if (Build.VERSION.SDK_INT >= 26) {
                android.app.Notification.Builder(c, CHANNEL)
            } else {
                android.app.Notification.Builder(c)
                    .setPriority(
                        android.app.Notification.PRIORITY_HIGH
                    )
            }

        nm.notify(
            (BASE + id % 100000).toInt(),
            b.setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle("📚 Time to complete: ${task.topic}")
                .setContentText(
                    "Nemo is ready to help you study this topic."
                )
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
        )
    }
}

class TaskAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == "com.nemo.ai.TASK_REMINDER") {
            TaskManager.fire(
                c,
                i.getLongExtra("id", 0L)
            )
        }
    }
}
