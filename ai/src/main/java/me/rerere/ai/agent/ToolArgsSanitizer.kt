package me.rerere.ai.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.util.json

/**
 * Defensive tool-call argument sanitizer & schema coercer for OpenAI-compatible / free models
 * (e.g., qwen3.8-max:free) that occasionally emit fenced JSON, double-encoded strings, trailing
 * commas, or scalar values where arrays/objects/booleans/numbers are expected.
 */
object ToolArgsSanitizer {
    sealed interface Result {
        data class Ok(
            val element: JsonElement,
            val coerced: Boolean,
        ) : Result

        data class Invalid(
            val reason: String,
            val expectedSchema: String,
        ) : Result
    }

    fun sanitize(
        rawInput: String,
        schema: InputSchema?,
        serializer: Json = json,
    ): Result {
        val objSchema = schema as? InputSchema.Obj
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            val emptyObj = JsonObject(emptyMap())
            val missing = findMissingRequired(emptyObj, objSchema)
            return if (missing.isEmpty()) {
                Result.Ok(emptyObj, coerced = false)
            } else {
                Result.Invalid(
                    reason = "Missing required argument(s): ${missing.joinToString(", ")}",
                    expectedSchema = describeSchema(objSchema),
                )
            }
        }

        val (parsed, parseCoerced) = parseLenient(trimmed, serializer)
            ?: return Result.Invalid(
                reason = "Could not parse tool arguments as valid JSON",
                expectedSchema = describeSchema(objSchema),
            )

        if (objSchema == null) {
            return Result.Ok(parsed, coerced = parseCoerced)
        }

        val obj = parsed as? JsonObject
            ?: return Result.Invalid(
                reason = "Expected a JSON object for tool arguments, got ${parsed::class.simpleName}",
                expectedSchema = describeSchema(objSchema),
            )

        var coerced = parseCoerced
        val coercedEntries = LinkedHashMap<String, JsonElement>(obj.size)
        for ((key, value) in obj) {
            val propSchema = objSchema.properties[key] as? JsonObject
            val (nextValue, wasCoerced) = coerceValue(value, propSchema, serializer)
            coercedEntries[key] = nextValue
            if (wasCoerced) coerced = true
        }
        val finalObj = JsonObject(coercedEntries)
        val missing = findMissingRequired(finalObj, objSchema)
        if (missing.isNotEmpty()) {
            return Result.Invalid(
                reason = "Missing required argument(s): ${missing.joinToString(", ")}",
                expectedSchema = describeSchema(objSchema),
            )
        }
        return Result.Ok(finalObj, coerced = coerced)
    }

    internal fun describeSchema(schema: InputSchema.Obj?): String {
        if (schema == null) return "{}"
        return buildJsonObject {
            put("type", "object")
            put("properties", schema.properties)
            val req = schema.required.orEmpty()
            if (req.isNotEmpty()) {
                put("required", buildJsonArray { req.forEach { add(JsonPrimitive(it)) } })
            }
        }.toString()
    }

    private fun findMissingRequired(obj: JsonObject, schema: InputSchema.Obj?): List<String> {
        val required = schema?.required ?: return emptyList()
        return required.filter { key ->
            val elem = obj[key]
            elem == null || elem is JsonNull
        }
    }

    private fun parseLenient(raw: String, serializer: Json): Pair<JsonElement, Boolean>? {
        runCatching { serializer.parseToJsonElement(raw) }.getOrNull()?.let { elem ->
            // Handle double-encoded JSON strings such as "{\"path\":\"README.md\"}"
            if (elem is JsonPrimitive && elem.isString) {
                val inner = elem.content.trim()
                if (inner.startsWith("{") || inner.startsWith("[")) {
                    val unwrapped = parseLenient(inner, serializer)
                    if (unwrapped != null && unwrapped.first !is JsonPrimitive) {
                        return unwrapped.first to true
                    }
                }
            }
            return elem to false
        }

        val unfenced = stripCodeFence(raw)
        if (unfenced != raw) {
            runCatching { serializer.parseToJsonElement(unfenced) }.getOrNull()?.let {
                return it to true
            }
        }

        val candidate = extractBalancedObject(unfenced) ?: unfenced
        val noTrailingCommas = TRAILING_COMMA_REGEX.replace(candidate, "$1")
        runCatching { serializer.parseToJsonElement(noTrailingCommas) }.getOrNull()?.let {
            return it to true
        }

        val singleQuotedFixed = fixSimpleSingleQuotes(noTrailingCommas)
        if (singleQuotedFixed != noTrailingCommas) {
            runCatching { serializer.parseToJsonElement(singleQuotedFixed) }.getOrNull()?.let {
                return it to true
            }
        }

        return null
    }

    private fun coerceValue(
        value: JsonElement,
        propSchema: JsonObject?,
        serializer: Json,
    ): Pair<JsonElement, Boolean> {
        if (propSchema == null || value is JsonNull) return value to false
        val expectedType = (propSchema["type"] as? JsonPrimitive)?.contentOrNull?.lowercase()
            ?: return value to false

        return when (expectedType) {
            "array" -> when (value) {
                is JsonArray -> value to false
                is JsonPrimitive -> {
                    if (value.isString) {
                        val s = stripCodeFence(value.content.trim())
                        if (s.startsWith("[")) {
                            val parsed = runCatching {
                                serializer.parseToJsonElement(TRAILING_COMMA_REGEX.replace(s, "$1"))
                            }.getOrNull()
                            if (parsed is JsonArray) return parsed to true
                        }
                        if (s.isEmpty()) JsonArray(emptyList()) to true
                        else JsonArray(listOf(JsonPrimitive(s))) to true
                    } else {
                        JsonArray(listOf(value)) to true
                    }
                }
                is JsonObject -> JsonArray(listOf(value)) to true
            }

            "object" -> when (value) {
                is JsonObject -> value to false
                is JsonPrimitive -> {
                    if (value.isString) {
                        val parsed = parseLenient(value.content.trim(), serializer)?.first
                        if (parsed is JsonObject) parsed to true else value to false
                    } else {
                        value to false
                    }
                }
                else -> value to false
            }

            "boolean" -> when (value) {
                is JsonPrimitive -> {
                    if (!value.isString && (value.content == "true" || value.content == "false")) {
                        value to false
                    } else {
                        when (value.content.trim().lowercase()) {
                            "true", "1", "yes" -> JsonPrimitive(true) to true
                            "false", "0", "no" -> JsonPrimitive(false) to true
                            else -> value to false
                        }
                    }
                }
                else -> value to false
            }

            "integer" -> when (value) {
                is JsonPrimitive -> {
                    if (!value.isString && value.content.toLongOrNull() != null) {
                        value to false
                    } else {
                        val asLong = value.content.trim().toLongOrNull()
                            ?: value.content.trim().toDoubleOrNull()?.takeIf { it % 1.0 == 0.0 }?.toLong()
                        if (asLong != null) JsonPrimitive(asLong) to true else value to false
                    }
                }
                else -> value to false
            }

            "number" -> when (value) {
                is JsonPrimitive -> {
                    if (!value.isString && value.content.toDoubleOrNull() != null) {
                        value to false
                    } else {
                        val asDouble = value.content.trim().toDoubleOrNull()
                        if (asDouble != null) JsonPrimitive(asDouble) to true else value to false
                    }
                }
                else -> value to false
            }

            "string" -> when (value) {
                is JsonPrimitive -> if (value.isString) value to false else JsonPrimitive(value.content) to true
                else -> JsonPrimitive(value.toString()) to true
            }

            else -> value to false
        }
    }

    private fun stripCodeFence(text: String): String {
        val trimmed = text.trim()
        val match = CODE_FENCE_REGEX.find(trimmed) ?: return trimmed
        return match.groupValues[1].trim()
    }

    private fun extractBalancedObject(text: String): String? {
        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escape = false
        for (i in start until text.length) {
            val ch = text[i]
            if (escape) {
                escape = false
                continue
            }
            if (ch == '\\' && inString) {
                escape = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == '{') depth++
                else if (ch == '}') {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
        }
        return null
    }

    private fun fixSimpleSingleQuotes(text: String): String {
        if (!text.contains('\'')) return text
        // Only apply when there are no double quotes at all to avoid corrupting contractions/code strings.
        if (text.contains('"')) return text
        return text.replace('\'', '"')
    }

    private val CODE_FENCE_REGEX = Regex("^```(?:json|JSON)?\\s*\\n([\\s\\S]*?)\\n?```$")
    private val TRAILING_COMMA_REGEX = Regex(",(\\s*[}\\]])")
}
