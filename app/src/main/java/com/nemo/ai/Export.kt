package com.nemo.ai

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.LeadingMarginSpan
import android.text.style.StyleSpan
import android.widget.Toast
import com.caverock.androidsvg.SVG
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Turns an answer into a neat A4 PDF (saved in Downloads/Nemo) or one long picture (saved in Pictures/Nemo).
 * Needs Android 10 or newer for saving. No extra permission is needed.
 */
object Export {
    /** Emoji are removed from PDFs because many PDF viewers show them as empty boxes. Set to true to try them. */
    const val PDF_EMOJI = false

    /** Emoji / pictograph characters (also used to keep them out of the spoken voice). */
    val EMOJI = Regex("[\\x{1F000}-\\x{1FAFF}\\u2600-\\u27BF\\u2B00-\\u2BFF\\u200D\\uFE0F\\u20E3]")

    private class Blk(val h: Int, val draw: (Canvas) -> Unit)

    private val HEAD = Regex("^#{1,3}\\s+(.*)$")
    private val BULLET = Regex("^[•\\-*]\\s+(.*)$")
    private val INK = 0xFF1B1F2A.toInt()

    private fun clean(s: String, pdf: Boolean): String =
        if (pdf && !PDF_EMOJI) s.replace(EMOJI, "").replace(Regex("[ \\t]{2,}"), " ").trim() else s

    private fun tp(size: Float, color: Int, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; this.color = color
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    private fun lay(t: CharSequence, p: TextPaint, w: Int): StaticLayout =
        StaticLayout.Builder.obtain(t, 0, t.length, p, w).setLineSpacing(0f, 1.18f).setIncludePad(false).build()

    /** **bold** markup, plus an optional hanging indent for bullet lines. */
    private fun styled(line: String, indent: Int = 0): SpannableStringBuilder {
        val sb = SpannableStringBuilder()
        line.split("**").forEachIndexed { i, s ->
            val st = sb.length
            sb.append(s)
            if (i % 2 == 1 && sb.length > st) sb.setSpan(StyleSpan(Typeface.BOLD), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (indent > 0 && sb.isNotEmpty()) sb.setSpan(LeadingMarginSpan.Standard(0, indent), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return sb
    }

    private fun textBlocks(text: String, cw: Int, tint: Int, pdf: Boolean, out: MutableList<Blk>) {
        val strong = mixColor(tint, Color.BLACK, .3f)
        for (raw in text.split("\n")) {
            val line = clean(raw.trimEnd(), pdf)
            if (line.isBlank()) { out.add(Blk(6) {}); continue }
            val head = HEAD.find(line)
            if (head != null) {
                val l = lay(styled(head.groupValues[1]), tp(16f, strong, true), cw)
                out.add(Blk(l.height + 8) { c -> c.translate(0f, 3f); l.draw(c) })
                continue
            }
            val bullet = BULLET.find(line)
            val l = if (bullet != null) lay(styled("•  " + bullet.groupValues[1], 12), tp(11.5f, INK), cw)
            else lay(styled(line), tp(11.5f, INK), cw)
            out.add(Blk(l.height + 3) { c -> l.draw(c) })
        }
    }

    private fun tableBlocks(t: JSONObject, cw: Int, tint: Int, pdf: Boolean, out: MutableList<Blk>) {
        val hs = t.optJSONArray("headers") ?: return
        val rs = t.optJSONArray("rows") ?: return
        val n = hs.length()
        if (n == 0) return
        val heads = List(n) { clean(hs.optString(it), pdf) }
        val rows = List(rs.length()) { r ->
            val a = rs.optJSONArray(r)
            List(n) { c -> clean(a?.optString(c) ?: "", pdf) }
        }
        val wts = DoubleArray(n) { c -> maxOf(heads[c].length, rows.maxOfOrNull { it[c].length } ?: 0).coerceIn(5, 28).toDouble() }
        val sum = wts.sum()
        val ws = IntArray(n) { (cw * wts[it] / sum).toInt() }
        val pad = 4
        val headFill = mixColor(tint, Color.BLACK, .35f)

        fun rowBlk(cells: List<String>, head: Boolean, stripe: Boolean) {
            val ls = cells.mapIndexed { i, s ->
                lay(styled(s), tp(10f, if (head) Color.WHITE else INK, head), maxOf(10, ws[i] - 2 * pad))
            }
            val h = ls.maxOf { it.height } + 2 * pad
            out.add(Blk(h) { c ->
                val fill = Paint().apply { color = if (head) headFill else if (stripe) 0xFFF1F3F8.toInt() else Color.WHITE }
                val bd = Paint().apply { style = Paint.Style.STROKE; color = 0xFFC9CEDA.toInt(); strokeWidth = 0.6f }
                var x = 0f
                ls.forEachIndexed { i, l ->
                    c.drawRect(x, 0f, x + ws[i], h.toFloat(), fill)
                    c.drawRect(x, 0f, x + ws[i], h.toFloat(), bd)
                    c.save(); c.translate(x + pad, pad.toFloat()); l.draw(c); c.restore()
                    x += ws[i]
                }
            })
        }
        out.add(Blk(6) {})
        rowBlk(heads, true, false)
        rows.forEachIndexed { i, r -> rowBlk(r, false, i % 2 == 1) }
        out.add(Blk(8) {})
    }

    private fun svgBlock(s: String, cw: Int, out: MutableList<Blk>) {
        try {
            val svg = SVG.getFromString(s.replace("currentColor", "#222222"))
            val vb = svg.documentViewBox
            var aw = if (vb != null) vb.width() else svg.documentWidth
            var ah = if (vb != null) vb.height() else svg.documentHeight
            if (aw <= 0f || ah <= 0f) { aw = 300f; ah = 200f }
            val w = minOf(cw, 420).toFloat()
            val h = w * ah / aw
            svg.documentWidth = w
            svg.documentHeight = h
            out.add(Blk(h.toInt() + 20) { c ->
                val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF4F6FB.toInt() }
                c.drawRoundRect(0f, 4f, cw.toFloat(), h + 16f, 8f, 8f, bg)
                c.save(); c.translate((cw - w) / 2f, 10f)
                try { svg.renderToCanvas(c) } catch (e: Exception) {}
                c.restore()
            })
        } catch (e: Exception) {}
    }

    private fun header(q: String, cw: Int, tint: Int, pdf: Boolean): Blk {
        val title = lay("Nemo · JEE & CBSE study buddy", tp(13f, Color.WHITE, true), cw - 24)
        val date = SimpleDateFormat("d MMM yyyy, h:mm a", Locale.ENGLISH).format(Date())
        val sub = lay(date, tp(9f, 0xCCFFFFFF.toInt()), cw - 24)
        val qq = clean(q, pdf).replace("\n", " ")
        val ql = lay(if (qq.isBlank()) " " else "Q: " + qq.take(300), tp(11f, INK, true), cw)
        val bandH = title.height + sub.height + 18
        val fill = mixColor(tint, Color.BLACK, .35f)
        return Blk(bandH + 10 + ql.height + 8) { c ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill }
            c.drawRoundRect(0f, 0f, cw.toFloat(), bandH.toFloat(), 10f, 10f, p)
            c.save(); c.translate(12f, 8f); title.draw(c); c.translate(0f, title.height.toFloat()); sub.draw(c); c.restore()
            c.save(); c.translate(0f, bandH + 10f); ql.draw(c); c.restore()
        }
    }

    private fun blocks(ctx: Context, q: String, o: JSONObject, cw: Int, pdf: Boolean): List<Blk> {
        val tint = Cfg.color(ctx)
        val out = ArrayList<Blk>()
        out.add(header(q, cw, tint, pdf))
        val body = o.optString("doc").ifEmpty { o.optString("say") }
        val src = body.substringAfter(Brain.SRC, "")
        textBlocks(body.substringBefore(Brain.SRC), cw, tint, pdf, out)
        o.optJSONObject("table")?.let { tableBlocks(it, cw, tint, pdf, out) }
        o.optJSONArray("tables")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { tableBlocks(it, cw, tint, pdf, out) } }
        val svg = o.optString("svg")
        if (svg.isNotBlank()) svgBlock(svg, cw, out)
        o.optJSONObject("quiz")?.let { z ->
            val opts = z.optJSONArray("options")
            val sb = StringBuilder("# Quiz\n**" + z.optString("q") + "**\n")
            if (opts != null) for (i in 0 until opts.length()) sb.append("• ").append(('A' + i)).append(". ").append(opts.optString(i)).append("\n")
            val a = z.optInt("answer", 0)
            sb.append("✅ **Answer:** ").append(('A' + a)).append("  ").append(z.optString("explain"))
            textBlocks(sb.toString(), cw, tint, pdf, out)
        }
        if (src.isNotEmpty()) {
            out.add(Blk(8) {})
            textBlocks("📚 Sources: $src", cw, tint, pdf, out)
        }
        return out
    }

    private fun stamp() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ENGLISH).format(Date())

    private fun fileName(q: String, ext: String): String {
        val slug = q.replace(Regex("[^A-Za-z0-9 ]"), " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(4).joinToString("-").ifEmpty { "answer" }
        return "Nemo-" + slug + "-" + stamp() + "." + ext
    }

    /** A4 PDF, several pages if needed. Returns (uri, mime) or null if it could not be saved. */
    fun pdf(ctx: Context, q: String, o: JSONObject): Pair<Uri, String>? {
        val pw = 595; val ph = 842; val m = 40
        val bl = blocks(ctx, q, o, pw - 2 * m, true)
        val doc = PdfDocument()
        var page: PdfDocument.Page? = null
        var no = 0
        var y = 0
        val foot = tp(8f, 0xFF8A90A0.toInt())
        fun finish() {
            val pg = page ?: return
            pg.canvas.drawText("Nemo · page $no", m.toFloat(), (ph - 22).toFloat(), foot)
            doc.finishPage(pg)
            page = null
        }
        fun next() {
            finish()
            no++
            page = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, no).create())
            y = m
        }
        next()
        val limit = ph - m - 24
        for (b in bl) {
            if (y + b.h > limit && y > m) next()
            val c = page!!.canvas
            c.save(); c.translate(m.toFloat(), y.toFloat()); b.draw(c); c.restore()
            y += b.h
        }
        finish()
        val uri = save(ctx, fileName(q, "pdf"), "application/pdf", true) { doc.writeTo(it) }
        doc.close()
        return if (uri != null) uri to "application/pdf" else null
    }

    /** One long, sharp picture (PNG) of the answer. */
    fun png(ctx: Context, q: String, o: JSONObject): Pair<Uri, String>? {
        val w = 595; val m = 36
        val bl = blocks(ctx, q, o, w - 2 * m, false)
        val h = bl.sumOf { it.h } + 2 * m
        val s = minOf(2.2f, 14000f / h)
        val bmp = Bitmap.createBitmap((w * s).toInt(), (h * s).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        c.scale(s, s)
        var y = m
        for (b in bl) {
            c.save(); c.translate(m.toFloat(), y.toFloat()); b.draw(c); c.restore()
            y += b.h
        }
        val uri = save(ctx, fileName(q, "png"), "image/png", false) { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return if (uri != null) uri to "image/png" else null
    }

    /** Copies a generated picture (from the cache) into the gallery: Pictures/Nemo. */
    fun keepImage(ctx: Context, path: String, mime: String): Pair<Uri, String>? {
        val f = File(path)
        if (!f.exists()) return null
        val ext = if (mime.contains("jpeg")) "jpg" else "png"
        val u = save(ctx, "Nemo-picture-" + stamp() + "." + ext, mime, false) { os -> f.inputStream().use { it.copyTo(os) } } ?: return null
        return u to mime
    }

    private fun save(ctx: Context, name: String, mime: String, isPdf: Boolean, write: (OutputStream) -> Unit): Uri? {
        if (Build.VERSION.SDK_INT < 29) return null
        return try {
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, (if (isPdf) "Download" else "Pictures") + "/Nemo")
            }
            val col = if (isPdf) MediaStore.Downloads.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val u = ctx.contentResolver.insert(col, cv) ?: return null
            ctx.contentResolver.openOutputStream(u)?.use(write)
            u
        } catch (e: Exception) { null }
    }

    fun open(ctx: Context, uri: Uri, mime: String) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: Exception) {
            Toast.makeText(ctx, "No app found to open it, vats. It is saved in Downloads/Nemo or Pictures/Nemo.", Toast.LENGTH_LONG).show()
        }
    }

    fun share(ctx: Context, uri: Uri, mime: String) {
        try {
            val i = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ctx.startActivity(Intent.createChooser(i, "Share via").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Toast.makeText(ctx, "Could not share it, vats", Toast.LENGTH_SHORT).show()
        }
    }
}
