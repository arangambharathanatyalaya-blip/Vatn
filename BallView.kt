package com.nemo.ai

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import kotlin.math.*

/** The glossy sphere. state: 0 idle, 1 awake, 2 thinking, 3 speaking.
 *  tint2 != 0 gives a two-colour (dual-tone) ball; pattern is "hex", "dots" or "plain"; glow is 0..1. */
class BallView(ctx: Context) : View(ctx) {
    var tint: Int = 0xFF4F7CFF.toInt()
    var tint2: Int = 0
    var glow: Float = 0.7f
    var pattern: String = "hex"
    var state = 0
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * ctx.resources.displayMetrics.density
        color = 0x70FFFFFF
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x99FFFFFF.toInt()
    }
    private val path = Path()

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val t = SystemClock.uptimeMillis() / 1000f
        val w = width.toFloat()
        val cx = w / 2f
        val cy = w / 2f + sin(t * 1.6f) * 4f * d
        val pulse = if (state == 1 || state == 3) 1f + 0.07f * sin(t * (if (state == 3) 12f else 6f)) else 1f
        val r = w / 2f * 0.72f * pulse

        val glowAlpha = (170 * glow).toInt().coerceIn(0, 255)
        if (glowAlpha > 0) {
            p.shader = RadialGradient(cx, cy, r * 1.35f,
                intArrayOf(Color.argb(glowAlpha, Color.red(tint), Color.green(tint), Color.blue(tint)), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r * 1.35f, p)
        }

        val dual = tint2 != 0
        val cols = if (dual) intArrayOf(mixColor(tint, Color.WHITE, .55f), tint, tint2, mixColor(tint2, Color.BLACK, .5f))
        else intArrayOf(mixColor(tint, Color.WHITE, .55f), tint, mixColor(tint, Color.BLACK, .65f))
        val pos = if (dual) floatArrayOf(0f, .35f, .7f, 1f) else floatArrayOf(0f, .45f, 1f)
        p.shader = RadialGradient(cx - r * .35f, cy - r * .4f, r * 1.6f, cols, pos, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, p)

        if (pattern != "plain") {
            c.save()
            c.clipPath(Path().apply { addCircle(cx, cy, r, Path.Direction.CW) })
            val hr = 0.30f
            val dx = hr * 1.7320508f
            val dy = hr * 1.5f
            val shift = (t * (if (state == 2) 0.9f else 0.12f)) % dx
            for (row in -4..4) for (col in -5..5) {
                val ox = col * dx + (if ((row and 1) == 1) dx / 2 else 0f) + shift
                val oy = row * dy
                if (pattern == "dots") {
                    if (abs(ox) < 1.45f && abs(oy) < 1.45f) {
                        val x = cx + r * cos(oy) * sin(ox)
                        val y = cy + r * sin(oy)
                        c.drawCircle(x, y, r * 0.06f * cos(ox) * cos(oy) + 1f, dot)
                    }
                    continue
                }
                path.reset()
                var ok = true
                for (k in 0..5) {
                    val a = Math.toRadians(60.0 * k + 30.0).toFloat()
                    val vx = ox + hr * cos(a)
                    val vy = oy + hr * sin(a)
                    if (abs(vx) > 1.45f || abs(vy) > 1.45f) { ok = false; break }
                    val x = cx + r * cos(vy) * sin(vx)
                    val y = cy + r * sin(vy)
                    if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                if (ok) { path.close(); c.drawPath(path, line) }
            }
            c.restore()
        }

        p.shader = RadialGradient(cx - r * .4f, cy - r * .5f, r * .5f,
            intArrayOf(0xB0FFFFFF.toInt(), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx - r * .4f, cy - r * .5f, r * .5f, p)
        postInvalidateOnAnimation()
    }
}
