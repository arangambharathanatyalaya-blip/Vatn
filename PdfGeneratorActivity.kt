package com.nemo.ai

import android.app.Activity
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.IOException

class PdfGeneratorActivity : Activity() {

    private lateinit var titleInput: EditText
    private lateinit var bodyInput: EditText

    private var pendingTitle = "Nemo Notes"
    private var pendingBody = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val pad = (18 * resources.displayMetrics.density).toInt()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(pad, pad, pad, pad)
        root.setBackgroundColor(Color.rgb(247, 248, 252))

        val heading = TextView(this)
        heading.text = "📄 Nemo PDF Generator"
        heading.textSize = 22f
        heading.setTextColor(Color.rgb(32, 36, 58))
        heading.typeface = Typeface.DEFAULT_BOLD
        root.addView(heading)

        val description = TextView(this)
        description.text =
            "Enter a title and your notes. Save them as a PDF on your device."
        description.textSize = 14f
        description.setTextColor(Color.rgb(85, 91, 110))
        root.addView(description)

        titleInput = EditText(this)
        titleInput.hint = "PDF title"
        titleInput.setSingleLine(true)
        titleInput.setText("Nemo Notes")
        titleInput.textSize = 16f
        root.addView(titleInput)

        bodyInput = EditText(this)
        bodyInput.hint = "Type or paste your notes here..."
        bodyInput.gravity = Gravity.TOP or Gravity.START
        bodyInput.minLines = 10
        bodyInput.textSize = 15f
        bodyInput.setPadding(pad / 2, pad / 2, pad / 2, pad / 2)

        val scroll = ScrollView(this)
        scroll.addView(bodyInput)
        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        val saveButton = Button(this)
        saveButton.text = "Save as PDF"

        saveButton.setOnClickListener {
            val body = bodyInput.text.toString().trim()

            if (body.isEmpty()) {
                Toast.makeText(
                    this,
                    "Enter some text first",
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }

            pendingTitle = titleInput.text.toString()
                .trim()
                .ifEmpty { "Nemo Notes" }

            pendingBody = body

            val safeName = pendingTitle
                .replace(Regex("[^A-Za-z0-9 _-]"), "")
                .trim()
                .ifEmpty { "Nemo Notes" }

            val createIntent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            createIntent.addCategory(Intent.CATEGORY_OPENABLE)
            createIntent.type = "application/pdf"
            createIntent.putExtra(
                Intent.EXTRA_TITLE,
                "$safeName.pdf"
            )

            startActivityForResult(
                createIntent,
                REQUEST_CREATE_PDF
            )
        }

        root.addView(saveButton)
        setContentView(root)
    }

    @Deprecated("Uses Android's document picker")
    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)

        if (
            requestCode != REQUEST_CREATE_PDF ||
            resultCode != RESULT_OK
        ) {
            return
        }

        val uri: Uri = data?.data ?: return
        var document: PdfDocument? = null

        try {
            document = makePdf(pendingTitle, pendingBody)

            val output = contentResolver.openOutputStream(uri)
                ?: throw IOException("Could not open selected file")

            output.use {
                document.writeTo(it)
            }

            Toast.makeText(
                this,
                "PDF saved successfully! 📄",
                Toast.LENGTH_LONG
            ).show()

            finish()

        } catch (e: Exception) {
            Toast.makeText(
                this,
                "Could not save PDF: ${e.message ?: "Unknown error"}",
                Toast.LENGTH_LONG
            ).show()
        } finally {
            document?.close()
        }
    }

    private fun makePdf(
        title: String,
        body: String
    ): PdfDocument {

        val document = PdfDocument()

        val pageWidth = 595
        val pageHeight = 842
        val left = 48f
        val right = 48f
        val top = 54f
        val bottom = 48f

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        titlePaint.color = Color.rgb(37, 52, 91)
        titlePaint.textSize = 22f
        titlePaint.typeface =
            Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        bodyPaint.color = Color.rgb(32, 33, 36)
        bodyPaint.textSize = 12f
        bodyPaint.typeface =
            Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)

        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        footerPaint.color = Color.rgb(107, 114, 128)
        footerPaint.textSize = 9f

        val usableWidth = pageWidth - left - right
        val lineHeight = 18f
        val lines = mutableListOf<String>()

        body.replace("\r\n", "\n")
            .split("\n")
            .forEach { paragraph ->
                if (paragraph.isEmpty()) {
                    lines.add("")
                } else {
                    var remaining = paragraph

                    while (remaining.isNotEmpty()) {
                        val count = bodyPaint.breakText(
                            remaining,
                            true,
                            usableWidth,
                            null
                        ).coerceAtLeast(1)

                        var cut = count

                        if (count < remaining.length) {
                            val space = remaining.lastIndexOf(
                                ' ',
                                count - 1
                            )
                            if (space > 0) cut = space
                        }

                        lines.add(
                            remaining.substring(0, cut).trimEnd()
                        )
                        remaining = remaining.substring(cut).trimStart()
                    }
                }
            }

        val firstLineY = top + 40f
        val linesPerPage = (
            (pageHeight - bottom - firstLineY) / lineHeight
        ).toInt().coerceAtLeast(1)

        val pages = if (lines.isEmpty()) {
            listOf(emptyList<String>())
        } else {
            lines.chunked(linesPerPage)
        }

        try {
            pages.forEachIndexed { index, pageLines ->
                val pageInfo = PdfDocument.PageInfo.Builder(
                    pageWidth,
                    pageHeight,
                    index + 1
                ).create()

                val page = document.startPage(pageInfo)
                val canvas: Canvas = page.canvas
                canvas.drawColor(Color.WHITE)

                canvas.drawText(
                    title.take(70),
                    left,
                    top,
                    titlePaint
                )

                val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
                dividerPaint.color = Color.rgb(79, 124, 255)
                dividerPaint.strokeWidth = 2f

                canvas.drawLine(
                    left,
                    top + 12f,
                    pageWidth - right,
                    top + 12f,
                    dividerPaint
                )

                var y = firstLineY
                pageLines.forEach { line ->
                    if (line.isNotEmpty()) {
                        canvas.drawText(line, left, y, bodyPaint)
                    }
                    y += lineHeight
                }

                canvas.drawText(
                    "Created with Nemo | Page ${index + 1} of ${pages.size}",
                    left,
                    pageHeight - 24f,
                    footerPaint
                )

                document.finishPage(page)
            }

            return document
        } catch (e: Exception) {
            document.close()
            throw e
        }
    }

    companion object {
        private const val REQUEST_CREATE_PDF = 4127
    }
}
