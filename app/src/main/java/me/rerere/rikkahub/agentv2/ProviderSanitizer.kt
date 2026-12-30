package me.rerere.rikkahub.agentv2

/** A tool call recovered from any provider format. [rawArguments] still goes through ToolArgsRepair. */
data class ToolCall(val name: String, val rawArguments: String, val recovered: Boolean = true)

data class Extraction(val calls: List<ToolCall>, val visibleText: String, val problem: String? = null)

object ProviderSanitizer {
    /** xKiro/Qwen artifacts such as <value#94154d3a> or </value#94154d3a>. */
    private val VALUE_ARTIFACT = Regex("</?value#[^<>\\s]{1,64}>")
    private const val WRAPPERS = "arg_value|arg_key|parameter|tool_call|function_call|value|argument"
    private val WRAPPER_ANY = Regex("</?(?:$WRAPPERS)(?:[\\s=#][^<>]{0,80})?>")
    private val WRAPPER_EDGE = Regex(
        "^\\s*(?:<(?:arg_value|arg_key|tool_call|function_call)>)+|(?:</(?:arg_value|arg_key|parameter|tool_call|function_call)>)+\\s*$"
    )
    /** Fields whose value is file or prompt content: never rewrite their interior markup. */
    val CONTENT_FIELDS = setOf("content", "old_text", "new_text", "unified_diff", "text", "body", "stdin", "message", "command", "cmd")
    private val PATH_FIELDS = setOf("path", "dest", "file_path", "cwd", "from_path", "to_path")

    fun cleanString(field: String, value: String): String {
        var out = VALUE_ARTIFACT.replace(value, "")
        out = if (field in CONTENT_FIELDS) WRAPPER_EDGE.replace(out, "") else WRAPPER_ANY.replace(out, "").trim()
        return out
    }

    /** Recursively sanitises parsed arguments. Throws [UnsafePath] for traversal attempts. */
    fun cleanArgs(args: Map<String, Any?>): Map<String, Any?> = args.mapValues { (k, v) -> cleanValue(k, v) }

    private fun cleanValue(field: String, value: Any?): Any? = when (value) {
        is String -> {
            val cleaned = cleanString(field, value)
            if (field in PATH_FIELDS || field == "paths") normalizePath(cleaned) else cleaned
        }
        is List<*> -> value.map { cleanValue(field, it) }
        is Map<*, *> -> value.entries.associate { (k, v) -> k.toString() to cleanValue(k.toString(), v) }
        else -> value
    }

    class UnsafePath(message: String) : Exception(message)

    /** Repo/workspace relative path with forward slashes; ".." may never escape the root. */
    fun normalizePath(raw: String): String {
        var p = raw.trim().trim('`', '"', '\'').replace('\\', '/')
        if (p.any { it < ' ' }) throw UnsafePath("path contains control characters")
        if (Regex("^[A-Za-z]:/").containsMatchIn(p)) throw UnsafePath("drive-letter paths are not allowed: $p")
        val absolute = p.startsWith("/")
        val parts = ArrayList<String>()
        for (segment in p.split('/')) {
            when (segment) {
                "", "." -> {}
                ".." -> if (parts.isEmpty()) throw UnsafePath("path escapes workspace: $raw") else parts.removeAt(parts.size - 1)
                else -> parts += segment
            }
        }
        p = parts.joinToString("/")
        // Absolute paths are passed through for the bridge, which enforces its own root jail.
        return if (absolute) "/$p" else p.ifEmpty { "." }
    }

    // ---- fallback extraction -----------------------------------------------------------------

    private val TOOL_CALL_BLOCK = Regex("<(tool_call|function_call)>([\\s\\S]*?)</\\1>")
    private val FUNCTION_TAG = Regex("<function=([A-Za-z0-9_.-]+)>([\\s\\S]*?)</function>")
    private val PARAMETER_TAG = Regex("<parameter=([A-Za-z0-9_.-]+)>\\r?\\n?([\\s\\S]*?)\\r?\\n?</parameter>")
    private val ARG_PAIR = Regex("<arg_key>([\\s\\S]*?)</arg_key>\\s*<arg_value>([\\s\\S]*?)</arg_value>")
    private val INVOKE_TAG = Regex("<invoke name=\"([A-Za-z0-9_.-]+)\">([\\s\\S]*?)</invoke>")
    private val INVOKE_PARAM = Regex("<parameter name=\"([A-Za-z0-9_.-]+)\">([\\s\\S]*?)</parameter>")
    private val FENCE = Regex("```[A-Za-z0-9_-]*[ \\t]*\\r?\\n([\\s\\S]*?)```")

    /**
     * Only call this for ASSISTANT text when the API returned no native tool_calls.
     * Never call it on user input, file contents or tool results (prompt-injection risk).
     */
    fun extract(text: String, knownTools: Set<String>): Extraction {
        val calls = ArrayList<ToolCall>()
        val consumed = ArrayList<IntRange>()
        val source = VALUE_ARTIFACT.replace(text, "")
        // Markup shown inside a code fence is an example, not an instruction.
        val fenced = FENCE.findAll(source).map { it.range }.toList()
        fun insideFence(i: Int) = fenced.any { i in it }
        fun overlaps(r: IntRange) = consumed.any { r.first <= it.last && it.first <= r.last }
        fun accept(name: String, args: String, range: IntRange) {
            if (name in knownTools) { calls += ToolCall(name, args); consumed += range }
        }

        for (m in TOOL_CALL_BLOCK.findAll(source)) {
            if (insideFence(m.range.first)) continue
            val body = m.groupValues[2].trim()
            val fn = FUNCTION_TAG.find(body)
            when {
                fn != null -> accept(fn.groupValues[1], tagArgs(PARAMETER_TAG, fn.groupValues[2]), m.range)
                body.contains("<arg_key>") -> {
                    val name = body.substringBefore("<arg_key>").trim()
                    accept(name, tagArgs(ARG_PAIR, body), m.range)
                }
                else -> jsonCall(body)?.let { accept(it.first, it.second, m.range) }
            }
        }
        for (m in FUNCTION_TAG.findAll(source)) {
            if (insideFence(m.range.first) || overlaps(m.range)) continue
            accept(m.groupValues[1], tagArgs(PARAMETER_TAG, m.groupValues[2]), m.range)
        }
        for (m in INVOKE_TAG.findAll(source)) {
            if (insideFence(m.range.first) || overlaps(m.range)) continue
            accept(m.groupValues[1], tagArgs(INVOKE_PARAM, m.groupValues[2]), m.range)
        }
        if (calls.isEmpty()) {
            // Fenced or bare JSON is executed only when it IS the reply, not an example inside prose.
            val prose = FENCE.replace(source, "").trim()
            val candidates = FENCE.findAll(source).map { it.groupValues[1].trim() to it.range }.toList()
            if (candidates.isNotEmpty() && prose.length <= 200) {
                for ((body, range) in candidates) jsonCall(body)?.let { accept(it.first, it.second, range) }
            } else if (source.trim().startsWith("{")) {
                jsonCall(source.trim())?.let { accept(it.first, it.second, source.indices) }
            }
        }

        val problem = if (calls.isEmpty() && Regex("<(tool_call|function=|invoke )").findAll(source)
                .any { !insideFence(it.range.first) })
            "TOOL_FORMAT_ERROR: the tool call was incomplete or named an unknown tool. " +
                "Use native function calling with one of the registered tools."
        else null

        val visible = StringBuilder(source)
        consumed.sortedByDescending { it.first }.forEach { visible.delete(it.first, it.last + 1) }
        val cleanedVisible = visible.toString().replace(Regex("</?(tool_call|function_calls?)>"), "").trim()
        return Extraction(calls, if (calls.isEmpty()) source.trim() else cleanedVisible, problem)
    }

    private fun tagArgs(regex: Regex, body: String): String {
        val map = LinkedHashMap<String, Any?>()
        for (m in regex.findAll(body)) map[m.groupValues[1].trim()] = m.groupValues[2]
        return LenientJson.write(map) // values stay strings; schema coercion types them later
    }

    private fun jsonCall(body: String): Pair<String, String>? {
        val obj = LenientJson.parseOrNull(body) as? Map<*, *> ?: return null
        val inner = (obj["function"] as? Map<*, *>) ?: obj
        val name = (inner["name"] ?: inner["tool"]) as? String ?: return null
        val args = inner["arguments"] ?: inner["parameters"] ?: inner["input"] ?: return null
        return name to (args as? String ?: LenientJson.write(args))
    }
}
