package me.rerere.rikkahub.voice

import java.util.Locale

/**
 * Pure JVM helpers for RUAK AGENT voice mode:
 * - [SpeechTextSanitizer] removes code blocks, diffs, inline code, and URLs before TTS speaks.
 * - [VoiceCommandParser] maps safe Hinglish/English voice commands; NEVER approves protected actions.
 * - [VoiceLocaleSelector] picks the best installed Indian/Hinglish TTS voice locale tag.
 */
object SpeechTextSanitizer {
    private val FENCED_CODE_REGEX = Regex("```[\\s\\S]*?```|~~~[\\s\\S]*?~~~")
    private val UNCLOSED_FENCE_REGEX = Regex("(```|~~~)[\\s\\S]*$")
    private val INLINE_CODE_REGEX = Regex("`[^`\\n]+`")
    private val MARKDOWN_LINK_REGEX = Regex("\\[([^\\]]+)\\]\\((?:https?|mailto|file|content|javascript):[^)]*\\)")
    private val MARKDOWN_IMAGE_REGEX = Regex("!\\[[^\\]]*\\]\\([^)]*\\)")
    private val URL_REGEX = Regex("\\b(?:https?://|www\\.)\\S+", RegexOption.IGNORE_CASE)
    private val DIFF_HEADER_REGEX = Regex("^(diff --git|index [0-9a-f]+\\.\\.[0-9a-f]+|--- |\\+\\+\\+ |@@ .* @@).*$")
    private val DIFF_LINE_REGEX = Regex("^[+-](?![+-]\\s).*")
    private val MULTISPACE_REGEX = Regex("[ \\t]{2,}")
    private val MULTI_NEWLINE_REGEX = Regex("\\n{2,}")

    fun stripForSpeech(raw: String): String {
        if (raw.isBlank()) return ""
        val withoutBlocks = raw
            .replace(MARKDOWN_IMAGE_REGEX, " ")
            .replace(FENCED_CODE_REGEX, " ")
            .replace(UNCLOSED_FENCE_REGEX, " ")
            .replace(MARKDOWN_LINK_REGEX) { match ->
                val label = match.groupValues[1].trim()
                if (URL_REGEX.matches(label)) "" else label
            }

        var inDiffHunk = false
        val keptLines = buildList {
            for (line in withoutBlocks.lineSequence()) {
                val trimmed = line.trim()
                if (DIFF_HEADER_REGEX.matches(trimmed)) {
                    inDiffHunk = trimmed.startsWith("@@") || trimmed.startsWith("diff --git")
                    continue
                }
                if (inDiffHunk) {
                    if (trimmed.isEmpty()) {
                        inDiffHunk = false
                        continue
                    }
                    if (line.startsWith("+") || line.startsWith("-") || line.startsWith("\\")) {
                        continue
                    }
                }
                if (trimmed.startsWith("diff --git ") || (DIFF_LINE_REGEX.matches(line) && line.length > 1 && line[1] != ' ')) {
                    continue
                }
                add(line)
            }
        }

        return keptLines.joinToString("\n")
            .replace(URL_REGEX, " ")
            .replace(INLINE_CODE_REGEX, " ")
            .replace(MULTISPACE_REGEX, " ")
            .replace(MULTI_NEWLINE_REGEX, "\n")
            .trim()
    }
}

sealed interface VoiceCommand {
    data object Status : VoiceCommand
    data object Stop : VoiceCommand
    data object Resume : VoiceCommand
    data object None : VoiceCommand
}

object VoiceCommandParser {
    // Explicit safety deny-list: voice must NEVER approve, confirm, or execute protected actions.
    private val PROTECTED_APPROVAL_WORDS = setOf(
        "approve", "approved", "merge", "yes", "ha", "haan", "han", "ok", "okay",
        "confirm", "confirmed", "allow", "accept", "delete", "push", "force",
        "publish", "release", "secret", "revert", "deploy", "kar do",
    )

    private val STATUS_PHRASES = listOf(
        "status batao",
        "status check",
        "kya status",
        "kahan tak pahuncha",
        "kaha tak pahuncha",
        "kahan pahuncha",
        "progress batao",
        "check status",
        "agent status",
    )

    private val STOP_PHRASES = listOf(
        "roko",
        "ruk jao",
        "band karo",
        "stop karo",
        "stop agent",
        "stop",
        "pause karo",
        "pause",
    )

    private val RESUME_PHRASES = listOf(
        "resume karo",
        "phir se shuru",
        "chalu karo",
        "continue karo",
        "resume",
        "continue",
    )

    private val CLEAN_REGEX = Regex("[^a-z0-9\\s]+")
    private val SPACE_REGEX = Regex("\\s+")

    fun parse(utterance: String): VoiceCommand {
        val normalized = utterance.lowercase(Locale.ROOT)
            .replace(CLEAN_REGEX, " ")
            .replace(SPACE_REGEX, " ")
            .trim()
        if (normalized.isEmpty()) return VoiceCommand.None

        // Hard safety guard: never map anything containing protected approval/destructive words to a command.
        val tokens = normalized.split(' ').toSet()
        if (tokens.any { it in PROTECTED_APPROVAL_WORDS } || normalized.contains("kar do")) {
            return VoiceCommand.None
        }

        // Only treat concise utterances as local control commands so normal coding prompts go to the model.
        if (normalized.length > 48) return VoiceCommand.None

        if (normalized == "status" || STATUS_PHRASES.any { normalized == it || normalized.contains(it) }) {
            return VoiceCommand.Status
        }
        if (STOP_PHRASES.any { normalized == it || (it.contains(' ') && normalized.contains(it)) }) {
            return VoiceCommand.Stop
        }
        if (RESUME_PHRASES.any { normalized == it || (it.contains(' ') && normalized.contains(it)) }) {
            return VoiceCommand.Resume
        }
        return VoiceCommand.None
    }
}

object VoiceLocaleSelector {
    val SUPPORTED_LANGUAGE_TAGS = listOf("en-IN", "hi-IN")

    fun pickBestTag(availableTags: Set<String>, preferredTag: String = "en-IN"): String? {
        if (availableTags.isEmpty()) return null
        val lowerMap = availableTags.associateBy { it.lowercase(Locale.ROOT).replace('_', '-') }
        val candidates = buildList {
            add(preferredTag)
            add("en-IN")
            add("hi-IN")
            add("en-GB")
            add("en-US")
            add("hi")
            add("en")
        }.distinct()
        for (tag in candidates) {
            lowerMap[tag.lowercase(Locale.ROOT)]?.let { return it }
        }
        return null
    }

    fun hasIndianVoice(availableTags: Set<String>): Boolean =
        availableTags.any { tag ->
            val norm = tag.lowercase(Locale.ROOT).replace('_', '-')
            norm.startsWith("en-in") || norm.startsWith("hi-in")
        }
}
