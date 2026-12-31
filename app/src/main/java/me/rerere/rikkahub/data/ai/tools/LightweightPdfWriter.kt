package me.rerere.rikkahub.data.ai.tools

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.IOException
import java.io.OutputStream

private const val PAGE_WIDTH = 595
private const val PAGE_HEIGHT = 842
private const val MARGIN_X = 48f
private const val MARGIN_TOP = 56f
private const val CONTENT_BOTTOM = PAGE_HEIGHT - 60f
private const val FOOTER_BASELINE = PAGE_HEIGHT - 30f
private const val CONTENT_WIDTH = PAGE_WIDTH - 2 * 48
private const val CODE_PADDING = 8
private const val MAX_BLOCK_CHARS = 2000

/** PdfDocument keeps every page in memory until written, so the page count is bounded. */
private const val MAX_PAGES = 300

/**
 * Renders [text] (plain text or light markdown) as an A4 PDF into [out].
 *
 * This is blocking work: call it on Dispatchers.IO. The stream is flushed but not closed.
 * Output longer than 300 pages is truncated and the last footer says so.
 *
 * @throws IOException if writing to [out] fails.
 */
@Throws(IOException::class)
fun writeTextAsPdf(title: String, text: String, out: OutputStream) {
    val writer = PdfTextWriter()
    try {
        writer.render(title, text)
        writer.writeTo(out)
        out.flush()
    } finally {
        writer.close()
    }
}

private enum class BlockStyle { TITLE, H1, H2, H3, BODY, CODE }

private class PdfTextWriter {
    private val document = PdfDocument()
    private var page: PdfDocument.Page? = null
    private var pageNumber = 0
    private var y = MARGIN_TOP
    private var truncated = false

    private val titlePaint = textPaint(22f, Typeface.DEFAULT_BOLD)
    private val h1Paint = textPaint(18f, Typeface.DEFAULT_BOLD)
    private val h2Paint = textPaint(15f, Typeface.DEFAULT_BOLD)
    private val h3Paint = textPaint(13f, Typeface.DEFAULT_BOLD)
    private val bodyPaint = textPaint(11f, Typeface.DEFAULT)
    private val codePaint = textPaint(9.5f, Typeface.MONOSPACE)
    private val footerPaint = textPaint(9f, Typeface.DEFAULT).apply {
        color = Color.GRAY
        textAlign = Paint.Align.CENTER
    }
    private val codeBackground = Paint().apply { color = Color.rgb(242, 242, 242) }
    private val rulePaint = Paint().apply {
        color = Color.LTGRAY
        strokeWidth = 0.8f
    }

    fun render(title: String, text: String) {
        startPage()
        val heading = clean(title.take(300)).trim()
        if (heading.isNotEmpty()) {
            drawBlock(heading, BlockStyle.TITLE)
            page?.canvas?.drawLine(MARGIN_X, y + 2f, PAGE_WIDTH - MARGIN_X, y + 2f, rulePaint)
            y += 14f
        }

        var inFence = false
        for (rawLine in text.lineSequence()) {
            if (truncated) break
            val line = clean(rawLine)
            val trimmed = line.trimStart()

            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                inFence = !inFence
                y += 4f
                continue
            }
            when {
                inFence -> drawLongLine(line.ifEmpty { " " }, BlockStyle.CODE)
                trimmed.isEmpty() -> y += 7f
                trimmed.startsWith("# ") -> drawLongLine(inline(trimmed.drop(2)), BlockStyle.H1)
                trimmed.startsWith("## ") -> drawLongLine(inline(trimmed.drop(3)), BlockStyle.H2)
                trimmed.startsWith("### ") -> drawLongLine(inline(trimmed.drop(4)), BlockStyle.H3)
                line.startsWith("    ") && !isListItem(trimmed) ->
                    drawLongLine(line.substring(4), BlockStyle.CODE)
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    val indent = " ".repeat((line.length - trimmed.length).coerceAtMost(12))
                    drawLongLine(indent + "•  " + inline(trimmed.drop(2)), BlockStyle.BODY)
                }
                else -> drawLongLine(inline(line), BlockStyle.BODY)
            }
        }
        finishPage()
    }

    fun writeTo(out: OutputStream) = document.writeTo(out)

    fun close() {
        // PdfDocument.close() throws while a page is still open.
        try {
            page?.let { document.finishPage(it) }
            page = null
        } finally {
            document.close()
        }
    }

    /** Splits huge lines so that no single StaticLayout grows without bound. */
    private fun drawLongLine(line: String, style: BlockStyle) {
        var start = 0
        while (start < line.length && !truncated) {
            val end = safeBreak(line, start)
            drawBlock(line.substring(start, end), style)
            start = end
        }
    }

    private fun safeBreak(line: String, start: Int): Int {
        val limit = start + MAX_BLOCK_CHARS
        if (limit >= line.length) return line.length

        val space = line.lastIndexOf(' ', limit)
        if (space > start + MAX_BLOCK_CHARS / 2) return space + 1

        // No usable space: avoid cutting surrogate pairs, matras or conjuncts.
        var end = limit
        while (end > start + 1 && joinsPrevious(line, end)) end--
        return if (end > start + 1) end else limit
    }

    private fun joinsPrevious(line: String, index: Int): Boolean {
        val current = line[index]
        val previous = line[index - 1]
        val type = Character.getType(current).toByte()
        return Character.isLowSurrogate(current) ||
            type == Character.NON_SPACING_MARK ||
            type == Character.COMBINING_SPACING_MARK ||
            type == Character.ENCLOSING_MARK ||
            current == '\u200D' ||
            previous == '\u200D' ||
            previous == '\u094D'
    }

    private fun drawBlock(content: String, style: BlockStyle) {
        if (truncated) return
        val paint = when (style) {
            BlockStyle.TITLE -> titlePaint
            BlockStyle.H1 -> h1Paint
            BlockStyle.H2 -> h2Paint
            BlockStyle.H3 -> h3Paint
            BlockStyle.BODY -> bodyPaint
            BlockStyle.CODE -> codePaint
        }
        val isCode = style == BlockStyle.CODE
        val isHeading = style == BlockStyle.H1 || style == BlockStyle.H2 || style == BlockStyle.H3
        val inset = if (isCode) CODE_PADDING else 0
        val layout = buildLayout(content, paint, CONTENT_WIDTH - 2 * inset)

        if (isHeading) {
            if (y > MARGIN_TOP) y += 8f
            // Keep a heading together with at least two lines of the following text.
            if (y + layout.height + 36f > CONTENT_BOTTOM && y > MARGIN_TOP) {
                if (!nextPage()) return
            }
        }

        var first = 0
        while (first < layout.lineCount) {
            val top = layout.getLineTop(first)
            var end = first
            while (end < layout.lineCount && y + (layout.getLineBottom(end) - top) <= CONTENT_BOTTOM) {
                end++
            }
            if (end == first) {
                if (y > MARGIN_TOP) {
                    if (!nextPage()) return
                    continue
                }
                end = first + 1 // A line taller than the page: draw it anyway to guarantee progress.
            }

            val height = (layout.getLineBottom(end - 1) - top).toFloat()
            val canvas = page?.canvas ?: return
            if (isCode) {
                canvas.drawRect(MARGIN_X, y, MARGIN_X + CONTENT_WIDTH, y + height, codeBackground)
            }
            drawLines(canvas, layout, MARGIN_X + inset, top, height)
            y += height
            first = end
        }

        y += when (style) {
            BlockStyle.CODE -> 0f
            BlockStyle.BODY -> 3f
            else -> 5f
        }
    }

    private fun drawLines(canvas: Canvas, layout: StaticLayout, x: Float, top: Int, height: Float) {
        canvas.save()
        canvas.translate(x, y - top)
        // Layout.draw only records the lines inside the clip.
        canvas.clipRect(-4f, top.toFloat(), layout.width + 4f, top + height)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun buildLayout(content: String, paint: TextPaint, width: Int): StaticLayout {
        val builder = StaticLayout.Builder
            .obtain(content, 0, content.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(1f, 1.05f)
            .setIncludePad(true)
            .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // Gives Devanagari and other tall fallback fonts enough line height.
            builder.setUseLineSpacingFromFallbacks(true)
        }
        return builder.build()
    }

    private fun startPage() {
        pageNumber++
        val info = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create()
        page = document.startPage(info)
        y = MARGIN_TOP
    }

    private fun finishPage() {
        val current = page ?: return
        val label = if (truncated) "Page $pageNumber (output truncated)" else "Page $pageNumber"
        current.canvas.drawText(label, PAGE_WIDTH / 2f, FOOTER_BASELINE, footerPaint)
        document.finishPage(current)
        page = null
    }

    private fun nextPage(): Boolean {
        if (pageNumber >= MAX_PAGES) {
            truncated = true
            return false
        }
        finishPage()
        startPage()
        return true
    }

    private fun textPaint(size: Float, face: Typeface) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        typeface = face
        color = Color.BLACK
    }

    private fun clean(value: String): String =
        value.replace("\t", "    ").filterNot { it.isISOControl() }

    private fun inline(value: String): String =
        value.replace(BOLD, "$1").replace(INLINE_CODE, "$1")

    private fun isListItem(trimmed: String): Boolean =
        trimmed.startsWith("- ") || trimmed.startsWith("* ") || NUMBERED.containsMatchIn(trimmed)

    private companion object {
        val BOLD = Regex("\\*\\*(.+?)\\*\\*")
        val INLINE_CODE = Regex("`([^`]+)`")
        val NUMBERED = Regex("^\\d+[.)] ")
    }
}
