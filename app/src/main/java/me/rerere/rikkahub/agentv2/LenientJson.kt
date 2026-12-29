package me.rerere.rikkahub.agentv2

/**
 * Dependency-free JSON reader/writer that repairs the mistakes LLMs actually make:
 * code fences, trailing commas, raw newlines/tabs inside strings, single-quoted strings,
 * unquoted keys, Python literals (True/False/None) and invalid backslash escapes.
 *
 * It deliberately does NOT close truncated input: executing a half-written file is worse
 * than asking the model to resend it.
 */
object LenientJson {
    class ParseError(message: String) : Exception(message)

    data class Result(val value: Any?, val repairs: List<String>)

    private const val MAX_DEPTH = 64

    fun parse(input: String): Result {
        val repairs = linkedSetOf<String>()
        var text = input.trim().removePrefix("\uFEFF")
        val fence = Regex("^```[A-Za-z0-9_-]*[ \\t]*\\r?\\n?([\\s\\S]*?)\\r?\\n?```$").find(text)
        if (fence != null) {
            text = fence.groupValues[1].trim()
            repairs += "stripped code fence"
        }
        val reader = Reader(text, repairs)
        val value = reader.value(0)
        reader.skipSpace()
        if (!reader.atEnd()) throw ParseError("unexpected characters after JSON value at ${reader.pos}")
        return Result(value, repairs.toList())
    }

    fun parseOrNull(input: String): Any? = try { parse(input).value } catch (e: ParseError) { null }

    private class Reader(val s: String, val repairs: MutableSet<String>) {
        var pos = 0
        fun atEnd() = pos >= s.length
        fun skipSpace() { while (pos < s.length && s[pos].isWhitespace()) pos++ }

        fun value(depth: Int): Any? {
            if (depth > MAX_DEPTH) throw ParseError("nesting too deep")
            skipSpace()
            if (atEnd()) throw ParseError("unexpected end of input (truncated?)")
            return when (val c = s[pos]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"', '\'' -> string(c)
                else -> literal()
            }
        }

        private fun obj(depth: Int): Map<String, Any?> {
            pos++
            val map = LinkedHashMap<String, Any?>()
            while (true) {
                skipSpace()
                if (atEnd()) throw ParseError("unterminated object")
                if (s[pos] == '}') { pos++; return map }
                val key = if (s[pos] == '"' || s[pos] == '\'') string(s[pos]) else bareKey()
                skipSpace()
                if (atEnd() || s[pos] != ':') throw ParseError("expected ':' after key \"$key\"")
                pos++
                map[key] = value(depth + 1)
                skipSpace()
                if (atEnd()) throw ParseError("unterminated object")
                when (s[pos]) {
                    ',' -> { pos++; skipSpace(); if (!atEnd() && s[pos] == '}') repairs += "removed trailing comma" }
                    '}' -> {}
                    else -> throw ParseError("expected ',' or '}' at $pos")
                }
            }
        }

        private fun arr(depth: Int): List<Any?> {
            pos++
            val list = ArrayList<Any?>()
            while (true) {
                skipSpace()
                if (atEnd()) throw ParseError("unterminated array")
                if (s[pos] == ']') { pos++; return list }
                list += value(depth + 1)
                skipSpace()
                if (atEnd()) throw ParseError("unterminated array")
                when (s[pos]) {
                    ',' -> { pos++; skipSpace(); if (!atEnd() && s[pos] == ']') repairs += "removed trailing comma" }
                    ']' -> {}
                    else -> throw ParseError("expected ',' or ']' at $pos")
                }
            }
        }

        private fun bareKey(): String {
            val start = pos
            while (pos < s.length && (s[pos].isLetterOrDigit() || s[pos] == '_' || s[pos] == '-')) pos++
            if (start == pos) throw ParseError("expected object key at $pos")
            repairs += "quoted bare key"
            return s.substring(start, pos)
        }

        private fun string(quote: Char): String {
            pos++
            if (quote == '\'') repairs += "converted single quotes"
            val out = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                if (c == quote) return out.toString()
                if (c != '\\') {
                    if (c < ' ') repairs += "escaped raw control character"
                    out.append(c)
                    continue
                }
                if (pos >= s.length) break
                when (val e = s[pos++]) {
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    'r' -> out.append('\r')
                    'b' -> out.append('\b')
                    'f' -> out.append('\u000C')
                    '"', '\\', '/', '\'' -> out.append(e)
                    'u' -> {
                        val hex = s.substring(pos, minOf(pos + 4, s.length))
                        val code = if (hex.length == 4) hex.toIntOrNull(16) else null
                        if (code == null) { out.append("\\u"); repairs += "kept invalid escape" }
                        else { out.append(code.toChar()); pos += 4 }
                    }
                    else -> { out.append('\\').append(e); repairs += "kept invalid escape" }
                }
            }
            throw ParseError("unterminated string (truncated?)")
        }

        private fun literal(): Any? {
            val start = pos
            while (pos < s.length && (s[pos].isLetterOrDigit() || s[pos] in "+-._")) pos++
            val word = s.substring(start, pos)
            return when (word) {
                "true" -> true
                "false" -> false
                "null" -> null
                "True" -> true.also { repairs += "converted Python literal" }
                "False" -> false.also { repairs += "converted Python literal" }
                "None" -> null.also { repairs += "converted Python literal" }
                else -> word.toLongOrNull()
                    ?: word.toDoubleOrNull()?.takeIf { it.isFinite() && word.first() in "+-.0123456789" }
                    ?: throw ParseError("unexpected token '${word.ifEmpty { s[start].toString() }}' at $start")
            }
        }
    }

    fun write(value: Any?): String = StringBuilder().also { write(value, it) }.toString()

    private fun write(value: Any?, out: StringBuilder) {
        when (value) {
            null -> out.append("null")
            is Boolean, is Int, is Long -> out.append(value)
            is Double -> out.append(if (value.isFinite()) value.toString() else "null")
            is Map<*, *> -> {
                out.append('{')
                value.entries.forEachIndexed { i, e ->
                    if (i > 0) out.append(',')
                    quote(e.key.toString(), out); out.append(':'); write(e.value, out)
                }
                out.append('}')
            }
            is List<*> -> {
                out.append('[')
                value.forEachIndexed { i, v -> if (i > 0) out.append(','); write(v, out) }
                out.append(']')
            }
            else -> quote(value.toString(), out)
        }
    }

    private fun quote(s: String, out: StringBuilder) {
        out.append('"')
        for (c in s) when (c) {
            '"' -> out.append("\\\"")
            '\\' -> out.append("\\\\")
            '\n' -> out.append("\\n")
            '\r' -> out.append("\\r")
            '\t' -> out.append("\\t")
            else -> if (c < ' ') out.append("\\u%04x".format(c.code)) else out.append(c)
        }
        out.append('"')
    }
}
