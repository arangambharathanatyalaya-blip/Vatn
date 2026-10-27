package com.nemo.ai

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.*

/** Small dialog used for: type, formula, colour, more (settings). */
class QuickActivity : Activity() {
    private val dp: Float get() = resources.displayMetrics.density
    private fun d(v: Int) = (v * dp).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val mode = intent.getStringExtra("mode") ?: "type"
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(d(20), d(18), d(20), d(18)) }
        setContentView(ScrollView(this).apply { addView(root) })
        when (mode) {
            "type" -> typeUi(root, false)
            "formula" -> typeUi(root, true)
            "colour" -> colourUi(root)
            else -> settingsUi(root)
        }
        if (mode == "type" || mode == "formula") placeSmall()
        else window.setLayout((resources.displayMetrics.widthPixels * 0.92f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    /** Small text box that appears next to the ball instead of a big dialog. */
    private fun placeSmall() {
        val m = resources.displayMetrics
        val w = minOf(d(300), (m.widthPixels * 0.9f).toInt())
        window.setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        window.setDimAmount(0f)
        val bx = intent.getIntExtra("bx", -1)
        val by = intent.getIntExtra("by", -1)
        val bw = intent.getIntExtra("bw", 0)
        if (bx >= 0) {
            val a = window.attributes
            a.gravity = Gravity.TOP or Gravity.START
            a.x = (if (bx > m.widthPixels / 2) bx - w - d(8) else bx + bw + d(8)).coerceIn(d(4), maxOf(d(4), m.widthPixels - w - d(4)))
            a.y = (by + bw / 2 - d(30)).coerceIn(d(4), maxOf(d(4), m.heightPixels - d(120)))
            window.attributes = a
        }
    }

    private fun typeUi(root: LinearLayout, formula: Boolean) {
        root.setPadding(d(10), d(8), d(10), d(8))
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val e = EditText(this).apply {
            hint = if (formula) "Formula topic..." else "Ask Nemo or \"timer 10 min\""
            textSize = 14f
            imeOptions = EditorInfo.IME_ACTION_SEND
            isSingleLine = true
            setPadding(d(6), d(6), d(6), d(6))
        }
        fun send() {
            val t = e.text.toString().trim()
            if (t.isEmpty()) return
            startService(Intent(this, OverlayService::class.java).setAction("ASK")
                .putExtra("text", if (formula) "Formula sheet: $t" else t))
            finish()
        }
        e.setOnEditorActionListener { _, _, _ -> send(); true }
        row.addView(e, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(this).apply {
            text = "\u27a4"; textSize = 18f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Cfg.color(this@QuickActivity)) }
            setOnClickListener { send() }
        }, LinearLayout.LayoutParams(d(38), d(38)).apply { leftMargin = d(6) })
        root.addView(row)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN)
        e.requestFocus()
    }

    private fun orb2(c1: Int, c2: Int = 0) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        gradientType = GradientDrawable.RADIAL_GRADIENT
        gradientRadius = d(30).toFloat()
        setGradientCenter(.32f, .28f)
        colors = if (c2 != 0) intArrayOf(mixColor(c1, Color.WHITE, .45f), c1, c2)
        else intArrayOf(mixColor(c1, Color.WHITE, .5f), c1, mixColor(c1, Color.BLACK, .6f))
    }

    private fun slider(root: LinearLayout, label: String, max: Int, start: Int, onChange: (Int) -> Unit) {
        root.addView(TextView(this).apply { text = label; textSize = 12f; setTextColor(0xFF666666.toInt()); setPadding(0, d(6), 0, d(2)) })
        root.addView(SeekBar(this).apply {
            this.max = max; progress = start
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) onChange(p) }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
    }

    private fun colourUi(root: LinearLayout) {
        val p = Cfg.p(this)
        val solids = listOf(
            "Ocean" to 0xFF4F7CFF, "Sky" to 0xFF38BDF8, "Cyan" to 0xFF22D3EE, "Mint" to 0xFF00C2A8, "Emerald" to 0xFF10B981, "Lime" to 0xFF84CC16,
            "Amber" to 0xFFFFB020, "Gold" to 0xFFFACC15, "Ember" to 0xFFFF6B35, "Crimson" to 0xFFE11D48, "Rose" to 0xFFFF5C8A, "Pink" to 0xFFF472B6,
            "Violet" to 0xFF9B6BFF, "Indigo" to 0xFF6366F1, "Purple" to 0xFFC026D3, "Slate" to 0xFF64748B, "Pearl" to 0xFFE5E7EB, "Onyx" to 0xFF1F2937)
        val duals = listOf(
            Triple("Aurora", 0xFF22D3EE, 0xFF9B6BFF), Triple("Sunset", 0xFFFF6B35, 0xFFE11D48), Triple("Galaxy", 0xFF6366F1, 0xFFC026D3),
            Triple("Lagoon", 0xFF00C2A8, 0xFF4F7CFF), Triple("Candy", 0xFFFF5C8A, 0xFFFFB020), Triple("Forest", 0xFF84CC16, 0xFF0F766E))

        root.addView(TextView(this).apply { text = "Colour studio"; textSize = 20f; setTextColor(0xFF111111.toInt()) })
        val nameTv = TextView(this).apply { text = "Pick a colour"; textSize = 13f; setTextColor(0xFF666666.toInt()); setPadding(0, 0, 0, d(6)) }
        root.addView(nameTv)
        val preview = BallView(this)
        fun refresh() {
            preview.tint = Cfg.color(this); preview.tint2 = Cfg.color2(this)
            preview.glow = Cfg.glow(this); preview.pattern = Cfg.get(this, "pattern")
        }
        refresh()
        root.addView(preview, LinearLayout.LayoutParams(d(150), d(150)).apply { gravity = Gravity.CENTER_HORIZONTAL })

        fun heading(t: String) = root.addView(TextView(this).apply {
            text = t; textSize = 12f; setTextColor(0xFF666666.toInt()); setPadding(0, d(14), 0, d(6))
        })
        fun orbRow(items: List<Triple<String, Int, Int>>) {
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, d(8)) }
            items.forEach { (name, c1, c2) ->
                row.addView(View(this).apply {
                    background = orb2(c1, c2)
                    setOnClickListener {
                        p.edit().putInt("color", c1).putInt("color2", c2).apply()
                        nameTv.text = "Colour: $name"; refresh()
                    }
                }, LinearLayout.LayoutParams(d(36), d(36)).apply { setMargins(d(5), 0, d(5), 0) })
            }
            root.addView(row)
        }
        heading("Colours")
        solids.chunked(6).forEach { chunk -> orbRow(chunk.map { Triple(it.first, it.second.toInt(), 0) }) }
        heading("Dual-tone themes")
        orbRow(duals.map { Triple(it.first, it.second.toInt(), it.third.toInt()) })

        heading("Mix your own")
        val hsv = FloatArray(3)
        Color.colorToHSV(Cfg.color(this), hsv)
        var hueV = hsv[0].toInt()
        var briV = (hsv[2] * 100).toInt().coerceIn(35, 100)
        fun applySolid() {
            val c = Color.HSVToColor(floatArrayOf(hueV.toFloat(), .85f, briV / 100f))
            p.edit().putInt("color", c).putInt("color2", 0).apply(); nameTv.text = "Custom colour"; refresh()
        }
        slider(root, "Hue", 360, hueV) { hueV = it; applySolid() }
        slider(root, "Brightness", 100, briV) { briV = it.coerceIn(35, 100); applySolid() }

        heading("Glow")
        slider(root, "Glow strength", 100, (Cfg.glow(this) * 100).toInt()) { p.edit().putInt("glow", it).apply(); refresh() }

        heading("Pattern")
        val patRow = LinearLayout(this)
        fun drawPat() {
            patRow.removeAllViews()
            listOf("Hex" to "hex", "Dots" to "dots", "Plain" to "plain").forEach { (n, v) ->
                val on = Cfg.get(this, "pattern") == v
                patRow.addView(TextView(this).apply {
                    text = n; textSize = 14f; setPadding(d(16), d(7), d(16), d(7))
                    setTextColor(if (on) Color.WHITE else 0xFF222222.toInt())
                    background = GradientDrawable().apply {
                        cornerRadius = d(20).toFloat()
                        setColor(if (on) Cfg.color(this@QuickActivity) else 0xFFEAEAF0.toInt())
                    }
                    setOnClickListener { p.edit().putString("pattern", v).apply(); refresh(); drawPat() }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = d(8) })
            }
        }
        root.addView(patRow)
        drawPat()
    }

    private fun settingsUi(root: LinearLayout) {
        root.removeAllViews()
        Cfg.rows.forEach { (title, key, opts) ->
            root.addView(TextView(this).apply { text = title; textSize = 12f; setTextColor(0xFF666666.toInt()); setPadding(0, d(10), 0, d(4)) })
            val hs = HorizontalScrollView(this)
            val row = LinearLayout(this)
            hs.addView(row); root.addView(hs)
            opts.forEach { (name, v) ->
                val on = Cfg.get(this, key) == v
                row.addView(TextView(this).apply {
                    text = name; textSize = 14f
                    setPadding(d(14), d(7), d(14), d(7))
                    setTextColor(if (on) Color.WHITE else 0xFF222222.toInt())
                    background = GradientDrawable().apply {
                        cornerRadius = d(20).toFloat()
                        setColor(if (on) Cfg.color(this@QuickActivity) else 0xFFEAEAF0.toInt())
                    }
                    setOnClickListener { Cfg.p(this@QuickActivity).edit().putString(key, v).apply(); settingsUi(root) }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = d(8) })
            }
        }
        val notes = Mem.notes(this)
        root.addView(TextView(this).apply {
            text = if (notes.isEmpty()) "🧠 Saved notes: none yet (say \"Nemo, remember ...\")"
                   else "🧠 Nemo remembers:\n" + notes.joinToString("\n") { "• $it" }
            textSize = 12f; setTextColor(0xFF444444.toInt()); setPadding(0, d(12), 0, d(6))
        })
        root.addView(Button(this).apply {
            text = "Clear chat history"
            setOnClickListener { Brain.clear(this@QuickActivity); Toast.makeText(this@QuickActivity, "Chat history cleared", Toast.LENGTH_SHORT).show() }
        })
        root.addView(Button(this).apply {
            text = "Forget my saved notes"
            setOnClickListener { Mem.clear(this@QuickActivity); settingsUi(root) }
        })
    }
}
