package me.rerere.rikkahub.agentv2

/**
 * Turns a token stream into speakable sentences as early as possible.
 * Handles Hindi danda, decimals/file names (v2.1, wallet.gd) and skips code blocks.
 */
class SentenceChunker(private val minChars: Int = 12, private val maxChars: Int = 220) {
    private val buffer = StringBuilder()
    private var inCode = false
    private var pending = ""

    fun feed(delta: String): List<String> {
        pending += delta
        // Hold back trailing backticks: a ``` fence may be split across two deltas.
        val hold = pending.length - pending.trimEnd('`').length
        var text = pending.substring(0, pending.length - hold)
        pending = pending.substring(pending.length - hold)
        val out = ArrayList<String>()
        while (true) {
            val fence = text.indexOf("```")
            if (fence < 0) break
            if (!inCode) { buffer.append(text, 0, fence); drain(out, true); out += "Code screen par hai." }
            inCode = !inCode
            text = text.substring(fence + 3)
        }
        if (!inCode) { buffer.append(text); drain(out, false) }
        return out
    }

    fun flush(): List<String> {
        val out = ArrayList<String>()
        if (!inCode) { buffer.append(pending.replace("`", "")); drain(out, true) }
        reset()
        return out
    }

    fun reset() { buffer.setLength(0); pending = ""; inCode = false }

    private fun drain(out: MutableList<String>, force: Boolean) {
        while (true) {
            val cut = boundary() ?: break
            emit(buffer.substring(0, cut), out)
            buffer.delete(0, cut)
        }
        if (force && buffer.isNotEmpty()) { emit(buffer.toString(), out); buffer.setLength(0) }
    }

    private fun boundary(): Int? {
        for (i in buffer.indices) {
            val c = buffer[i]
            val end = when (c) {
                '।', '\n' -> true
                '.', '!', '?' -> i + 1 < buffer.length && buffer[i + 1].isWhitespace()
                else -> false
            }
            if (end && i + 1 >= minChars) return i + 1
        }
        if (buffer.length > maxChars) {
            val soft = buffer.lastIndexOfAny(charArrayOf(',', ';', ':'), maxChars)
            val space = buffer.lastIndexOf(" ", maxChars)
            return when { soft > minChars -> soft + 1; space > minChars -> space + 1; else -> maxChars }
        }
        return null
    }

    private fun emit(raw: String, out: MutableList<String>) {
        val clean = raw
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            .replace(Regex("https?://\\S+"), "link")
            .replace(Regex("(?m)^\\s*(#{1,6}|[-*+]|\\d+\\.)\\s+"), "")
            .replace(Regex("[*_`|>#]"), "")
            .replace(Regex("\\s+"), " ").trim()
        if (clean.any { it.isLetterOrDigit() }) out += clean
    }
}

/** ANSI colour: index 0..255, or 0x1000000 | RGB for truecolor, or null for the theme default. */
data class SgrStyle(val fg: Int? = null, val bg: Int? = null, val bold: Boolean = false,
                    val dim: Boolean = false, val underline: Boolean = false, val inverse: Boolean = false)

data class Span(val text: String, val style: SgrStyle)

/**
 * The bridge sends `tmux capture-pane -e` rows, which contain only SGR (colour) sequences,
 * so the phone needs this ~60 line parser instead of a full VT emulator.
 */
object SgrParser {
    private val ESCAPE = Regex("\u001B(?:\\[([0-9;:?]*)([@-~])|\\][^\u0007\u001B]*(?:\u0007|\u001B\\\\)|[()][A-Z0-9]|[=>78])")

    fun parseLine(line: String, initial: SgrStyle = SgrStyle()): Pair<List<Span>, SgrStyle> {
        val spans = ArrayList<Span>()
        var style = initial
        var last = 0
        for (m in ESCAPE.findAll(line)) {
            if (m.range.first > last) spans += Span(line.substring(last, m.range.first), style)
            last = m.range.last + 1
            if (m.groupValues[2] == "m") style = apply(style, m.groupValues[1])
        }
        if (last < line.length) spans += Span(line.substring(last), style)
        return spans.map { it.copy(text = it.text.filter { c -> c >= ' ' }) }.filter { it.text.isNotEmpty() } to style
    }

    private fun apply(start: SgrStyle, params: String): SgrStyle {
        val codes = if (params.isEmpty()) listOf(0) else params.split(';', ':').map { it.toIntOrNull() ?: 0 }
        var s = start
        var i = 0
        while (i < codes.size) {
            val c = codes[i]
            when (c) {
                0 -> s = SgrStyle()
                1 -> s = s.copy(bold = true)
                2 -> s = s.copy(dim = true)
                4 -> s = s.copy(underline = true)
                7 -> s = s.copy(inverse = true)
                22 -> s = s.copy(bold = false, dim = false)
                24 -> s = s.copy(underline = false)
                27 -> s = s.copy(inverse = false)
                in 30..37 -> s = s.copy(fg = c - 30)
                39 -> s = s.copy(fg = null)
                in 40..47 -> s = s.copy(bg = c - 40)
                49 -> s = s.copy(bg = null)
                in 90..97 -> s = s.copy(fg = c - 90 + 8)
                in 100..107 -> s = s.copy(bg = c - 100 + 8)
                38, 48 -> {
                    var color: Int? = null
                    if (codes.getOrNull(i + 1) == 5) { color = codes.getOrNull(i + 2); i += 2 }
                    else if (codes.getOrNull(i + 1) == 2 && i + 4 < codes.size) {
                        color = 0x1000000 or (codes[i + 2] shl 16) or (codes[i + 3] shl 8) or codes[i + 4]; i += 4
                    }
                    s = if (c == 38) s.copy(fg = color) else s.copy(bg = color)
                }
            }
            i++
        }
        return s
    }
}
