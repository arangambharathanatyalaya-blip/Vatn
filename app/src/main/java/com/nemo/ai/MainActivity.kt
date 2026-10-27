package com.nemo.ai

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.*

class MainActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val dp = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * dp).toInt(), (32 * dp).toInt(), (24 * dp).toInt(), (24 * dp).toInt())
        }
        setContentView(ScrollView(this).apply { addView(root) })
        root.addView(TextView(this).apply { text = "Nemo"; textSize = 30f })
        root.addView(TextView(this).apply {
            text = "Your floating buddy 😎 Do the steps below once, then press Start. " +
                "Long-press the ball for options; say \"Nemo, ...\" to ask. " +
                "Try: \"Nemo, solve this\" (reads your screen), \"Nemo, draw a picture of ...\", " +
                "\"Nemo, remember that ...\", \"Nemo, latest NTA news\". " +
                "Nemo stays in chill mode until you say \"I am going to study\"; say \"I am done studying\" to relax again."
            setPadding(0, (8 * dp).toInt(), 0, (16 * dp).toInt())
        })
        val key = EditText(this).apply {
            hint = "Claude key (sk-ant-...) or free Gemini key (AIza...)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(Cfg.p(this@MainActivity).getString("apiKey", ""))
        }
        root.addView(key)
        key.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { Cfg.p(this@MainActivity).edit().putString("apiKey", s.toString().trim()).apply() }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        val key2 = EditText(this).apply {
            hint = "Gemini key for pictures (only if the box above is a Claude key)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(Cfg.p(this@MainActivity).getString("geminiKey", ""))
        }
        root.addView(key2)
        key2.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { Cfg.p(this@MainActivity).edit().putString("geminiKey", s.toString().trim()).apply() }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        fun btn(t: String, f: () -> Unit) = Button(this).apply { text = t; setOnClickListener { f() } }
        root.addView(btn("1.  Allow display over other apps") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        root.addView(btn("2.  Allow microphone & notifications") {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS), 1)
        })
        root.addView(btn("3.  Start Nemo") {
            Cfg.p(this).edit().putString("apiKey", key.text.toString().trim()).putString("geminiKey", key2.text.toString().trim()).apply()
            if (!Settings.canDrawOverlays(this)) { toast("Please do step 1 first"); return@btn }
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { toast("Please do step 2 first"); return@btn }
            startForegroundService(Intent(this, OverlayService::class.java))
            moveTaskToBack(true)
        })
        root.addView(btn("4.  (Optional) Let Nemo read my screen") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(TextView(this).apply {
            text = "In Accessibility, open Nemo and switch it on. Nemo only looks at the screen when you ask. " +
                "If the switch is greyed out: Settings > Apps > Nemo > the three dots > Allow restricted settings."
            textSize = 12f
            setPadding(0, 0, 0, (8 * dp).toInt())
        })
        root.addView(btn("📄 PDF from my own notes") {
            startActivity(Intent(this, PdfGeneratorActivity::class.java))
        })
        root.addView(btn("Test my key") {
            toast("Testing...")
            Thread {
                val o = Brain.ask(this, "Say hello in five words.", record = false)
                runOnUiThread { Toast.makeText(this, o.optString("say").replace(Regex("[#*•]"), ""), Toast.LENGTH_LONG).show() }
            }.start()
        })
        root.addView(btn("Stop Nemo") { startService(Intent(this, OverlayService::class.java).setAction("STOP")) })
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
