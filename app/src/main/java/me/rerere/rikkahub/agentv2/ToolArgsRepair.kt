package me.rerere.rikkahub.agentv2

/** Minimal schema model. Build it from 02_COMPLETE_TOOL_SCHEMAS.json at app start. */
enum class ParamType { STRING, INTEGER, NUMBER, BOOLEAN, ARRAY, OBJECT }

data class Param(
    val type: ParamType,
    val required: Boolean = false,
    val itemType: ParamType? = null,
    val enum: List<String>? = null,
    val aliases: List<String> = emptyList(),
    /** A plain multi-line string may be split into array items (task_plan_update). */
    val splitLines: Boolean = false,
)

data class ToolSpec(val name: String, val params: Map<String, Param>)

sealed class ArgsOutcome {
    data class Ok(val args: Map<String, Any?>, val repairs: List<String>) : ArgsOutcome()
    /** [modelMessage] is a single line meant to be returned as the tool result. */
    data class Invalid(val modelMessage: String) : ArgsOutcome()
}

object ToolArgsRepair {

    fun repair(spec: ToolSpec, rawArguments: String): ArgsOutcome {
        val repairs = mutableListOf<String>()
        val root: Any? = if (rawArguments.isBlank()) emptyMap<String, Any?>() else try {
            LenientJson.parse(rawArguments).also { repairs += it.repairs }.value
        } catch (e: LenientJson.ParseError) {
            return invalid(spec, "arguments are not valid JSON (${e.message})")
        }
        // Some providers double-encode: "{\"path\": ...}" as a JSON string.
        val unwrapped = if (root is String) {
            repairs += "decoded double-encoded arguments"
            LenientJson.parseOrNull(root)
        } else root
        val source = unwrapped as? Map<*, *> ?: return invalid(spec, "arguments must be a JSON object")

        val input = LinkedHashMap<String, Any?>()
        source.forEach { (k, v) -> input[k.toString()] = v }
        for ((name, param) in spec.params) {
            if (name in input) continue
            val alias = param.aliases.firstOrNull { it in input } ?: continue
            input[name] = input.remove(alias)
            repairs += "renamed '$alias' to '$name'"
        }

        val output = LinkedHashMap<String, Any?>()
        for ((name, param) in spec.params) {
            val value = input[name]
            if (value == null) {
                if (param.required) return invalid(spec, "\"$name\" is required")
                continue
            }
            val coerced = coerce(value, param, name, repairs)
                ?: return invalid(spec, "\"$name\": expected ${describe(param)}, got ${typeName(value)}")
            if (param.enum != null && coerced is String && coerced !in param.enum) {
                val match = param.enum.firstOrNull { it.equals(coerced.trim(), ignoreCase = true) }
                    ?: return invalid(spec, "\"$name\" must be one of ${param.enum.joinToString("|")}")
                output[name] = match
                repairs += "normalised enum '$name'"
            } else output[name] = coerced
        }
        (input.keys - spec.params.keys).forEach { repairs += "ignored unknown argument '$it'" }
        return ArgsOutcome.Ok(output, repairs)
    }

    private fun coerce(value: Any, param: Param, name: String, repairs: MutableList<String>): Any? {
        fun note(what: String) { repairs += "$what for '$name'" }
        return when (param.type) {
            ParamType.STRING -> when (value) {
                is String -> value
                is Number, is Boolean -> value.toString().also { note("stringified scalar") }
                else -> LenientJson.write(value).also { note("serialised JSON to string") }
            }
            ParamType.INTEGER -> when (value) {
                is Long -> value
                is Int -> value.toLong()
                is Double -> if (value % 1.0 == 0.0) value.toLong() else null
                is String -> value.trim().toLongOrNull()?.also { note("parsed integer") }
                else -> null
            }
            ParamType.NUMBER -> when (value) {
                is Number -> value.toDouble()
                is String -> value.trim().toDoubleOrNull()?.also { note("parsed number") }
                else -> null
            }
            ParamType.BOOLEAN -> when {
                value is Boolean -> value
                value is String && value.trim().lowercase() in listOf("true", "false") ->
                    value.trim().lowercase().toBooleanStrict().also { note("parsed boolean") }
                else -> null
            }
            ParamType.ARRAY -> {
                var list: List<*>? = value as? List<*>
                if (list == null && value is String) {
                    val trimmed = value.trim()
                    val parsed = LenientJson.parseOrNull(trimmed)
                    list = when {
                        parsed is List<*> -> parsed.also { note("parsed stringified array") }
                        trimmed.startsWith("[") -> null // broken JSON array: ask again
                        param.splitLines -> trimmed.lines()
                            .map { it.trim().removePrefix("-").removePrefix("*").trim() }
                            .filter { it.isNotEmpty() }.also { note("split lines into array") }
                        else -> null
                    }
                }
                if (list == null && value is Map<*, *>) list = listOf(value).also { note("wrapped object in array") }
                val itemType = param.itemType
                if (list != null && itemType != null) {
                    list = list.map { item ->
                        if (item == null) return null
                        if (itemType == ParamType.OBJECT && item is String && param.splitLines &&
                            LenientJson.parseOrNull(item) !is Map<*, *>) item // plan items may be plain strings
                        else coerce(item, Param(itemType), name, repairs) ?: return null
                    }
                }
                list
            }
            ParamType.OBJECT -> when (value) {
                is Map<*, *> -> value
                is String -> (LenientJson.parseOrNull(value) as? Map<*, *>)?.also { note("parsed stringified object") }
                else -> null
            }
        }
    }

    private fun describe(p: Param) = p.type.name.lowercase() + (p.itemType?.let { " of ${it.name.lowercase()}" } ?: "")

    private fun typeName(v: Any) = when (v) {
        is String -> "string"; is Boolean -> "boolean"; is Number -> "number"
        is List<*> -> "array"; is Map<*, *> -> "object"; else -> "unknown"
    }

    private fun invalid(spec: ToolSpec, problem: String): ArgsOutcome.Invalid {
        val signature = spec.params.entries.joinToString(", ") { (n, p) ->
            "$n${if (p.required) "" else "?"}:${describe(p)}"
        }
        return ArgsOutcome.Invalid("SCHEMA_ERROR ${spec.name}: $problem. Expected {$signature}. Resend this one call.")
    }
}

/** Caps automatic retries so a confused model cannot loop on bad arguments. */
class SchemaRetryTracker(private val maxRetries: Int = 2) {
    private val failures = HashMap<String, Int>()

    /** True = send the error back to the model; false = stop the turn and show the error to the user. */
    fun registerFailure(tool: String): Boolean {
        val count = (failures[tool] ?: 0) + 1
        failures[tool] = count
        return count <= maxRetries
    }

    fun registerSuccess(tool: String) { failures.remove(tool) }
    fun reset() = failures.clear()
}
