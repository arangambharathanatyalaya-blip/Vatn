
package com.nemo.ai

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.*

class MainActivity : Activity() {

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)

        try {
            Reminders.rearm(applicationContext)
            Reminders.refreshClassesNow(applicationContext)
        } catch (_: Exception) {}

        val dp = resources.displayMetrics.density
        fun d(v: Int) = (v * dp).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(24), d(32), d(24), d(24))
        }

        setContentView(ScrollView(this).apply {
            addView(root)
        })

        root.addView(TextView(this).apply {
            text = "Nemo"
            textSize = 30f
        })

        root.addView(TextView(this).apply {
            text = "Your floating buddy 😎\n\n" +
                "Allow display over other apps, then press Start.\n\n" +
                "Long-press the ball for options. You can type questions " +
                "even if your microphone does not work.\n\n" +
                "Try: \"Nemo, solve this\", \"Nemo, draw a picture of ...\", " +
                "\"Nemo, remember that ...\", or \"Nemo, latest NTA news\".\n\n" +
                "Nemo stays in chill mode until you say \"I am going to study\"."
            setPadding(0, d(8), 0, d(16))
        })

        val prefs = Cfg.p(this)

        val key = EditText(this).apply {
            hint = "Claude key (sk-ant-...) or Gemini key (AIza...)"
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs.getString("apiKey", ""))
        }

        root.addView(key)

        key.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                prefs.edit().putString("apiKey", s.toString().trim()).apply()
            }

            override fun beforeTextChanged(
                s: CharSequence?, a: Int, c: Int, n: Int
            ) {}

            override fun onTextChanged(
                s: CharSequence?, a: Int, before: Int, count: Int
            ) {}
        })

        val key2 = EditText(this).apply {
            hint = "Optional Gemini key for pictures"
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs.getString("geminiKey", ""))
        }

        root.addView(key2)

        key2.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                prefs.edit().putString("geminiKey", s.toString().trim()).apply()
            }

            override fun beforeTextChanged(
                s: CharSequence?, a: Int, c: Int, n: Int
            ) {}

            override fun onTextChanged(
                s: CharSequence?, a: Int, before: Int, count: Int
            ) {}
        })

        fun btn(title: String, action: () -> Unit) =
            Button(this).apply {
                text = title
                setOnClickListener { action() }
            }

        root.addView(btn("1. Allow display over other apps") {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        })

        root.addView(btn("2. Allow notifications (required for reminders) & microphone") {
            val permissions = mutableListOf<String>()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                permissions.add(Manifest.permission.RECORD_AUDIO)
            }

            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                permissions.add(Manifest.permission.POST_NOTIFICATIONS)
            }

            if (permissions.isNotEmpty()) {
                requestPermissions(permissions.toTypedArray(), 1)
            } else {
                toast("Permissions already granted")
            }
        })

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            root.addView(btn("Allow precise class reminders") {
                try {
                    val alarmManager =
                        getSystemService(android.app.AlarmManager::class.java)

                    if (alarmManager == null) {
                        toast("Alarm service is unavailable on this device")
                    } else if (alarmManager.canScheduleExactAlarms()) {
                        toast("Precise reminders are already allowed")
                    } else {
                        val request = Intent(
                            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:$packageName")
                        )
                        startActivity(request)
                    }
                } catch (e: Exception) {
                    android.util.Log.e("Nemo", "Could not open exact-alarm permission", e)
                    toast("Could not open alarm permission. Open Settings > Apps > Special access > Alarms and reminders.")
                }
            })
        }

        root.addView(btn("3. Start Nemo 🚀") {

            prefs.edit()
                .putString("apiKey", key.text.toString().trim())
                .putString("geminiKey", key2.text.toString().trim())
                .apply()

            // Refresh Vedantu classes after saving the API key.
            if (Cfg.get(this, "classrem") != "off") {
                Reminders.refreshClassesNow(applicationContext)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                !Settings.canDrawOverlays(this)
            ) {
                toast("Please allow display over other apps first")
                return@btn
            }

            try {
                val serviceIntent =
                    Intent(this, OverlayService::class.java)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent)
                } else {
                    startService(serviceIntent)
                }

                moveTaskToBack(true)

            } catch (e: Exception) {
                toast(
                    "Could not start Nemo: " +
                        "${e.localizedMessage ?: "Check app setup"}"
                )
            }
        })

        root.addView(btn("4. Optional: enable screen reading") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })

        root.addView(TextView(this).apply {
            text = "In Accessibility, enable Nemo if available. " +
                "Screen reading works only when its accessibility service " +
                "is correctly configured."
            textSize = 12f
            setPadding(0, 0, 0, d(8))
        })

        root.addView(btn("📄 PDF from my own notes") {
            startActivity(Intent(this, PdfGeneratorActivity::class.java))
        })

        root.addView(btn("Test my AI key") {
            toast("Testing Nemo's AI connection...")

            Thread {
                val result = try {
                    Brain.ask(
                        this,
                        "Say hello in five words.",
                        record = false
                    )
                } catch (e: Exception) {
                    org.json.JSONObject().put(
                        "say",
                        "Connection failed: " +
                            "${e.localizedMessage ?: "Unknown error"}"
                    )
                }

                runOnUiThread {
                    Toast.makeText(
                        this,
                        result.optString(
                            "say",
                            "No response received"
                        ),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }.start()
        })

        root.addView(btn("Stop Nemo") {
            startService(
                Intent(this, OverlayService::class.java)
                    .setAction("STOP")
            )
        })

        // Android 13+ notification permission.
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED &&
            !prefs.getBoolean("notification_prompted", false)
        ) {
            prefs.edit()
                .putBoolean("notification_prompted", true)
                .apply()

            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                2
            )
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
