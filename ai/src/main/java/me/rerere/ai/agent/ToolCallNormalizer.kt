package me.rerere.ai.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.util.json

/**
 * Normalizes tool calls across OpenAI-compatible, Anthropic, and Gemini providers:
 * - Accepts arguments/input as JSON objects, JSON strings, arrays, primitives, or null.
 * - Generates stable non-blank IDs and resolves duplicate ID collisions within a batch.
 * - Extracts tool calls emitted as XML (`<tool_call>`, `<function_call>`, `<invoke>`),
 *   fenced JSON blocks, or standalone JSON objects inside assistant text.
 */
object ToolCallNormalizer {
    data class ExtractedToolCall(
        val id: String,
        val name: String,
        val argumentsJson: String,
    )

    data class ExtractionResult(
        val cleanedText: String,
        val calls: List<ExtractedToolCall>,
    )

    /** Converts a JSON `arguments` / `input` / `args` field to a JSON string without throwing on objects. */
    fun extractJsonString(element: JsonElement?, serializer: Json = json): String = when (element) {
        null, is JsonNull -> ""
        is JsonPrimitive -> if (element.isString) element.content else element.toString()
        is JsonObject, is JsonArray -> serializer.encodeToString(JsonElement.serializer(), element)
    }

    /** Returns a trimmed non-blank tool call ID unique within [usedIds]. */
    fun normalizeToolCallId(
        rawId: String?,
        usedIds: MutableSet<String>,
        prefix: String = "call",
        index: Int = 0,
    ): String {
        val base = rawId?.trim()?.takeIf { it.isNotEmpty() } ?: "${prefix}_$index"
        if (usedIds.add(base)) return base
        var suffix = 2
        while (true) {
            val candidate = "${base}_$suffix"
            if (usedIds.add(candidate)) return candidate
            suffix++
        }
    }

    /** Ensures all [UIMessagePart.Tool] parts in a message have non-blank, unique `toolCallId`s. */
    fun deduplicateToolIds(
        parts: List<UIMessagePart>,
        prefix: String = "call",
    ): List<UIMessagePart> {
        val used = mutableSetOf<String>()
        var idx = 0
        var changed = false
        val normalized = parts.map { part ->
            if (part is UIMessagePart.Tool) {
                val fixedId = normalizeToolCallId(part.toolCallId, used, prefix, idx++)
                if (fixedId != part.toolCallId) {
                    changed = true
                    part.copy(toolCallId = fixedId)
                } else {
                    part
                }
            } else {
                part
            }
        }
        return if (changed) normalized else parts
    }

    /**
     * Extracts tool calls written inside plain assistant text (XML tags, fenced JSON, or standalone JSON).
     *
     * When [allowedToolNames] is non-empty, only tool names present in that set are extracted so
     * illustrative JSON/XML snippets in prose are never falsely executed as tools.
     */
    fun extractTextToolCalls(
        text: String,
        allowedToolNames: Set<String>,
        existingIds: Set<String> = emptySet(),
        serializer: Json = json,
    ): ExtractionResult {
        if (text.isBlank()) return ExtractionResult(text, emptyList())
        val usedIds = existingIds.toMutableSet()
        val calls = mutableListOf<ExtractedToolCall>()
        val removedRanges = mutableListOf<IntRange>()

        fun accepts(name: String): Boolean =
            name.isNotBlank() && (allowedToolNames.isEmpty() || name in allowedToolNames)

        fun tryParseJsonCall(rawBlock: String, explicitTag: Boolean): ExtractedToolCall? {
            val sanitized = stripFenceWrapper(rawBlock.trim())
            val obj = runCatching { serializer.parseToJsonElement(sanitized) }.getOrNull() as? JsonObject
                ?: return null
            val name = obj.firstString("name", "tool_name", "tool", "function_name")
                ?: (obj["function"] as? JsonObject)?.firstString("name")
                ?: return null
            val cleanName = name.trim()
            if (!accepts(cleanName)) return null
            // For untagged JSON blocks, require an explicit arguments/parameters/args key or function wrapper
            // so ordinary metadata objects with just {"name": "..."} are not mistaken for tool calls.
            val hasArgKey = listOf("arguments", "parameters", "args", "input").any { it in obj } ||
                obj["function"] is JsonObject
            if (!explicitTag && !hasArgKey) return null
            val rawArgs = obj["arguments"]
                ?: obj["parameters"]
                ?: obj["args"]
                ?: obj["input"]
                ?: (obj["function"] as? JsonObject)?.get("arguments")
            val argsJson = extractJsonString(rawArgs, serializer).ifBlank { "{}" }
            val id = normalizeToolCallId(
                rawId = obj.firstString("id", "tool_call_id", "call_id"),
                usedIds = usedIds,
                prefix = "text_call",
                index = calls.size,
            )
            return ExtractedToolCall(id = id, name = cleanName, argumentsJson = argsJson)
        }

        fun overlaps(range: IntRange): Boolean = removedRanges.any {
            range.first <= it.last && it.first <= range.last
        }

        // 1. XML tags: <tool_call>...</tool_call>, <function_call>...</function_call>
        XML_TOOL_CALL_REGEX.findAll(text).forEach { match ->
            if (overlaps(match.range)) return@forEach
            val body = match.groupValues[2].trim()
            val parsed = tryParseJsonCall(body, explicitTag = true)
                ?: parseInvokeXml(body, usedIds, calls.size, allowedToolNames, serializer)
            if (parsed != null) {
                calls.add(parsed)
                removedRanges.add(match.range)
            }
        }

        // 2. Anthropic-style <invoke name="..."><parameter name="...">...</parameter></invoke>
        XML_INVOKE_REGEX.findAll(text).forEach { match ->
            if (overlaps(match.range)) return@forEach
            val parsed = parseInvokeXml(match.value, usedIds, calls.size, allowedToolNames, serializer)
            if (parsed != null) {
                calls.add(parsed)
                removedRanges.add(match.range)
            }
        }

        // 3. Fenced blocks: ```tool_call ... ``` or ```json { "name": ..., "arguments": ... } ```
        FENCED_BLOCK_REGEX.findAll(text).forEach { match ->
            if (overlaps(match.range)) return@forEach
            val lang = match.groupValues[1].trim().lowercase()
            val body = match.groupValues[2].trim()
            val explicit = lang == "tool_call" || lang == "function_call" || lang == "tool"
            if (!explicit && lang !in setOf("", "json", "json5")) return@forEach
            val parsed = tryParseJsonCall(body, explicitTag = explicit)
            if (parsed != null) {
                calls.add(parsed)
                removedRanges.add(match.range)
            }
        }

        // 4. Standalone single-line or trimmed JSON object if no structured calls found yet
        if (calls.isEmpty()) {
            val trimmed = text.trim()
            if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                val parsed = tryParseJsonCall(trimmed, explicitTag = false)
                if (parsed != null) {
                    calls.add(parsed)
                    removedRanges.add(0..text.lastIndex)
                }
            }
        }

        if (calls.isEmpty()) return ExtractionResult(text, emptyList())

        val cleaned = buildString {
            var cursor = 0
            for (range in removedRanges.sortedBy { it.first }) {
                if (range.first > cursor) append(text.substring(cursor, range.first))
                cursor = range.last + 1
            }
            if (cursor < text.length) append(text.substring(cursor))
        }.replace(Regex("\n{3,}"), "\n\n").trim()

        return ExtractionResult(cleanedText = cleaned, calls = calls)
    }

    private fun parseInvokeXml(
        xml: String,
        usedIds: MutableSet<String>,
        index: Int,
        allowedToolNames: Set<String>,
        serializer: Json,
    ): ExtractedToolCall? {
        val invokeMatch = XML_INVOKE_REGEX.find(xml) ?: return null
        val toolName = invokeMatch.groupValues[1].trim()
        if (toolName.isBlank()) return null
        if (allowedToolNames.isNotEmpty() && toolName !in allowedToolNames) return null
        val body = invokeMatch.groupValues[2]
        val argsMap = LinkedHashMap<String, JsonElement>()
        XML_PARAM_REGEX.findAll(body).forEach { pm ->
            val key = pm.groupValues[1].trim()
            val rawVal = pm.groupValues[2].trim()
            val parsedVal = if (rawVal.startsWith("{") || rawVal.startsWith("[")) {
                runCatching { serializer.parseToJsonElement(rawVal) }.getOrNull() ?: JsonPrimitive(rawVal)
            } else {
                JsonPrimitive(rawVal)
            }
            if (key.isNotEmpty()) argsMap[key] = parsedVal
        }
        val argsObj = if (argsMap.isEmpty()) buildJsonObject {} else JsonObject(argsMap)
        val id = normalizeToolCallId(null, usedIds, prefix = "xml_call", index = index)
        return ExtractedToolCall(
            id = id,
            name = toolName,
            argumentsJson = serializer.encodeToString(JsonObject.serializer(), argsObj),
        )
    }

    private fun stripFenceWrapper(block: String): String {
        val match = FENCED_BLOCK_REGEX.find(block) ?: return block
        return match.groupValues[2].trim()
    }

    private fun JsonObject.firstString(vararg keys: String): String? {
        for (key in keys) {
            val value = (this[key] as? JsonPrimitive)?.contentOrNull
            if (!value.isNullOrBlank()) return value
        }
        return null
    }

    private val XML_TOOL_CALL_REGEX = Regex(
        """<(tool_call|function_call)\b[^>]*>([\s\S]*?)</\1>""",
        setOf(RegexOption.IGNORE_CASE),
    )
    private val XML_INVOKE_REGEX = Regex(
        """<invoke\s+name=["']([^"']+)["'][^>]*>([\s\S]*?)</invoke>""",
        setOf(RegexOption.IGNORE_CASE),
    )
    private val XML_PARAM_REGEX = Regex(
        """<parameter\s+name=["']([^"']+)["'][^>]*>([\s\S]*?)</parameter>""",
        setOf(RegexOption.IGNORE_CASE),
    )
    private val FENCED_BLOCK_REGEX = Regex(
        """```([a-zA-Z0-9_-]*)\s*\r?\n([\s\S]*?)\r?\n?```""",
    )
}
