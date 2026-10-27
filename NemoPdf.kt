package com.nemo.ai

import android.content.ContentValues
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object NemoPdf {

    fun create(
        context: Context,
        title: String,
        body: String
    ): String {
        require(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "Automatic PDF saving requires Android 10 or later."
        }

        val document = PdfDocument()

        val pageWidth = 595
        val pageHeight = 842
        val left = 48f
        val right = 48f
        val top = 55f
        val bottom = 48f
        val lineHeight = 17f

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(25, 45, 90)
            textSize = 21f
            typeface = Typeface.create(
                Typeface.DEFAULT,
                Typeface.BOLD
            )
        }

        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 11f
        }

        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.GRAY
            textSize = 9f
        }

        val usableWidth = pageWidth - left - right
        val lines = mutableListOf<String>()

        body.replace("\r\n", "\n")
            .split("\n")
            .forEach { paragraph ->

                if (paragraph.isBlank()) {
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

                            if (space > 0) {
                                cut = space
                            }
                        }

                        lines.add(
                            remaining.substring(0, cut).trim()
                        )

                        remaining = remaining
                            .substring(cut)
                            .trimStart()
                    }
                }
            }

        val firstLineY = top + 42f

        val linesPerPage = (
            (pageHeight - bottom - firstLineY) / lineHeight
        ).toInt().coerceAtLeast(1)

        val pages = lines.chunked(linesPerPage)
            .ifEmpty { listOf(emptyList()) }

        try {
            pages.forEachIndexed { index, pageLines ->

                val info = PdfDocument.PageInfo.Builder(
                    pageWidth,
                    pageHeight,
                    index + 1
                ).create()

                val page = document.startPage(info)
                val canvas: Canvas = page.canvas

                canvas.drawColor(Color.WHITE)

                canvas.drawText(
                    title.take(65),
                    left,
                    top,
                    titlePaint
                )

                val divider = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(79, 124, 255)
                    strokeWidth = 2f
                }

                canvas.drawLine(
                    left,
                    top + 12f,
                    pageWidth - right,
                    top + 12f,
                    divider
                )

                var y = firstLineY

                pageLines.forEach { line ->
                    if (line.isNotEmpty()) {
                        canvas.drawText(
                            line,
                            left,
                            y,
                            bodyPaint
                        )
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

            val stamp = SimpleDateFormat(
                "yyyyMMdd_HHmmss",
                Locale.US
            ).format(Date())

            val safeTitle = title
                .replace(Regex("[^A-Za-z0-9_-]"), "_")
                .take(35)
                .ifBlank { "Nemo_Notes" }

            val values = ContentValues().apply {
                put(
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    "Nemo_${safeTitle}_$stamp.pdf"
                )

                put(
                    MediaStore.MediaColumns.MIME_TYPE,
                    "application/pdf"
                )

                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS
                )
            }

            val uri = context.contentResolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                values
            ) ?: error("Could not create the PDF.")

            try {
                context.contentResolver
                    .openOutputStream(uri)
                    .use { output ->

                        checkNotNull(output) {
                            "Could not open the PDF output stream."
                        }

                        document.writeTo(output)
                    }

            } catch (e: Exception) {
                context.contentResolver.delete(uri, null, null)
                throw e
            }

            return uri.toString()

        } finally {
            document.close()
        }
    }
}
