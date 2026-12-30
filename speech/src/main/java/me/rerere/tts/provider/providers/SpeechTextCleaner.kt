package me.rerere.tts.provider.providers

/**
 * Turns chat-style markdown into plain prose that sounds natural when spoken.
 *
 * Pure Kotlin with no Android or app dependencies. Devanagari (including danda and
 * ZWJ/ZWNJ), Hinglish and English text pass through untouched; only markup, code,
 * links, tables and decorative symbols are removed.
 */
object SpeechTextCleaner {

    // Braces and brackets are always escaped: Android's ICU regex engine is stricter than the JVM's.
    private val fencePrefix = Regex("""^\s*(?:>\s*)*(?:(?:[-*+]|\d{1,3}[.)])\s+)?""")
    private val fenceLanguageTag = Regex("""[A-Za-z0-9_+#.\-]*\s*""")
    private val inlineCode = Regex("""(?<!`)(`+)(?!`)[^\n]*?(?<!`)\1(?!`)""")
    private val htmlComment = Regex("""<!--[\s\S]*?-->""")
    private val image = Regex("""!\[[^\]\n]*+\]\((?:[^()\n]++|\([^()\n]*+\))*+\)""")
    private val link = Regex("""\[([^\]\n]*+)\]\((?:[^()\n]++|\([^()\n]*+\))*+\)""")
    private val referenceDefinition = Regex("""(?m)^\s*\[[^\]\n]+\]:\s*\S+.*$""")
    private val citation = Regex("""\[\^?\d{1,3}\]""")
    private val autoLink = Regex("""<(?:https?://|www\.|mailto:)[^>\s]*>""", RegexOption.IGNORE_CASE)
    private val htmlTag = Regex("""</?[A-Za-z][A-Za-z0-9\-]*(?:\s[^<>\n]*)?/?>""")

    /** URL characters are printable ASCII only, so Hindi text glued to a link survives. */
    private val url = Regex(
        """(?<![A-Za-z0-9_])(?:https?://|www\.)[\x21\x23-\x3B\x3D\x3F-\x5F\x61-\x7B\x7D\x7E]+?""" +
            """(?=[.,;:!?)\]\}'*_~]*(?:[^\x21\x23-\x3B\x3D\x3F-\x5F\x61-\x7B\x7D\x7E]|$))""",
        RegexOption.IGNORE_CASE,
    )

    private val heading = Regex("""^\s{0,3}(?:#{1,6}(?=\s|$)|#{2,6})\s*""")
    private val headingClose = Regex("""\s+#+\s*$""")
    private val blockQuote = Regex("""^\s*(?:>\s*)+""")
    private val horizontalRule = Regex("""^\s*(?:(?:-\s*){3,}|(?:\*\s*){3,}|(?:_\s*){3,}|={3,}\s*)$""")
    private val bullet = Regex("""^\s*(?:[-*+]\s+|[•‣◦▪▫●○■□➤►▶⁃–]\s*)""")
    private val taskBox = Regex("""^\s*\[[ xX]\]\s*""")
    private val numberedItem = Regex("""^\s*\d{1,3}[.)]\s+""")

    private val escapedChar = Regex("""\\([\\`*_\{\}\[\]()#+\-.!|>~])""")
    private val multiplication = Regex("""(?<=\d)[ \t]*\*[ \t]*(?=\d)""")
    private val emphasis = Regex("""\*+|~~|_{2,}""")
    private val underscore = Regex("_")
    private val arrows = Regex("""\s*(?:->|=>|[→⇒➔➜])\s*""")
    private val emoji = Regex("""[\x{1F000}-\x{1FAFF}\x{2600}-\x{27BF}\x{2B00}-\x{2BFF}\x{FE0F}\x{20E3}]""")
    private val symbolRuns = Regex("""[\-=~^#|<>+]{2,}(?<!\+\+)""")
    private val strayMarkup = Regex("""[`|^\\]|(?<![A-Za-z])#(?![0-9])|~(?![0-9])""")
    private val emptyBrackets = Regex("""\(\s*[,;:]?\s*\)|\[\s*\]|\{\s*\}""")

    private val ellipsis = Regex("""\.{2,}|…""")
    private val repeatedMarks = Regex("""([!?,;:।॥])(?:\s*[!?,;:।॥])+""")
    private val periodThenMarks = Regex("""\.(?:\s*[.,;:])+(?=\s|$)""")
    private val softBeforeStop = Regex("""[,;:]+\s*(?=[.!?।॥](?:\s|$))""")
    private val spaceBeforeMark = Regex("""[ \t]+(?=[,;:!?।॥.](?:\s|$))""")
    private val whitespace = Regex("""[\s\u00A0\u200B\uFEFF]+""")
    private val devanagari = Regex("""[\u0900-\u097F]""")
    private val speakable = Regex("""[\p{L}\p{N}]""")

    private const val SENTENCE_ENDINGS = ".!?।॥,;:"

    fun cleanForSpeech(raw: String): String {
        if (raw.isBlank()) return ""

        var text = raw.replace("\r\n", "\n").replace('\r', '\n')
        text = removeFencedBlocks(text)
        text = htmlComment.replace(text, " ")
        text = inlineCode.replace(text, " ")
        text = image.replace(text, " ")
        text = link.replace(text) { it.groupValues[1] }
        text = referenceDefinition.replace(text, " ")
        text = citation.replace(text, "")
        text = autoLink.replace(text, " ")
        text = htmlTag.replace(text, " ")
        text = url.replace(text, " ")
        text = decodeEntities(text)
        text = removeTables(text)

        text = text.split('\n')
            .map(::cleanLine)
            .filter { it.isNotEmpty() }
            .joinToString(" ")

        text = emptyBrackets.replace(text, " ")
        text = whitespace.replace(text, " ")
        text = ellipsis.replace(text, ".")
        text = spaceBeforeMark.replace(text, "")
        text = softBeforeStop.replace(text, "")
        text = repeatedMarks.replace(text) { it.groupValues[1] }
        text = periodThenMarks.replace(text, ".")
        text = text.trim().trimStart { it in SENTENCE_ENDINGS }.trim()

        return if (speakable.containsMatchIn(text)) text else ""
    }

    /** Line-based scanner: handles ``` and ~~~ fences, including unterminated (streaming) ones. */
    private fun removeFencedBlocks(text: String): String {
        val output = StringBuilder(text.length)
        var openFence: String? = null

        for (line in text.split('\n')) {
            val content = line.substring(fencePrefix.find(line)?.value?.length ?: 0)
            val fence = openFence
            if (fence != null) {
                if (content.trimEnd().endsWith(fence) || content.startsWith(fence)) openFence = null
                continue
            }

            val start = listOf(line.indexOf("```"), line.indexOf("~~~"))
                .filter { it >= 0 }
                .minOrNull()
            if (start == null) {
                output.append(line).append('\n')
                continue
            }

            val marker = line.substring(start).takeWhile { it == line[start] }
            val rest = line.substring(start + marker.length)
            val closeOnSameLine = rest.indexOf(marker)
            when {
                // ```code``` on one line
                closeOnSameLine >= 0 -> output
                    .append(line, 0, start)
                    .append(' ')
                    .append(rest.substring(closeOnSameLine + marker.length))
                    .append('\n')

                // Opening fence, at line start or after some prose ("Code: ```kotlin")
                content.startsWith(marker) || fenceLanguageTag.matches(rest) -> {
                    openFence = marker
                    if (!content.startsWith(marker)) output.append(line, 0, start).append('\n')
                }

                else -> output.append(line).append('\n')
            }
        }
        return output.toString()
    }

    private fun isTableDelimiter(line: String): Boolean =
        '|' in line && '-' in line && line.all { it == '|' || it == '-' || it == ':' || it.isWhitespace() }

    private fun removeTables(text: String): String {
        val lines = text.split('\n')
        val kept = ArrayList<String>(lines.size)
        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            val trimmed = line.trim()
            if (isTableDelimiter(trimmed)) {
                if (kept.isNotEmpty() && '|' in kept.last()) kept.removeAt(kept.lastIndex)
                index++
                while (index < lines.size && '|' in lines[index]) index++
                continue
            }
            // Orphan rows such as a half-streamed table without its delimiter line.
            val orphanRow = trimmed.length > 1 && trimmed.startsWith('|') && trimmed.endsWith('|')
            if (!orphanRow) kept.add(line)
            index++
        }
        return kept.joinToString("\n")
    }

    private fun cleanLine(line: String): String {
        if (horizontalRule.matches(line)) return ""

        var value = blockQuote.replaceFirst(line, "")
        var isBlockItem = false

        heading.find(value)?.let {
            value = headingClose.replace(value.substring(it.value.length), "")
            isBlockItem = true
        }
        bullet.find(value)?.let {
            value = taskBox.replaceFirst(value.substring(it.value.length), "")
            isBlockItem = true
        }
        if (numberedItem.containsMatchIn(value)) isBlockItem = true

        value = escapedChar.replace(value) { it.groupValues[1] }
        value = multiplication.replace(value, " x ")
        value = emphasis.replace(value, "")
        value = underscore.replace(value, " ")
        value = arrows.replace(value, ", ")
        value = emoji.replace(value, " ")
        value = symbolRuns.replace(value, " ")
        value = strayMarkup.replace(value, " ")
        value = whitespace.replace(value, " ").trim()

        // Headings and list items get a full stop so the voice pauses between them.
        if (isBlockItem && value.isNotEmpty() && value.last() !in SENTENCE_ENDINGS) {
            value += if (devanagari.containsMatchIn(value)) "।" else "."
        }
        return value
    }

    private fun decodeEntities(text: String): String =
        if ('&' !in text) {
            text
        } else {
            text.replace("&nbsp;", " ")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&")
        }
}
