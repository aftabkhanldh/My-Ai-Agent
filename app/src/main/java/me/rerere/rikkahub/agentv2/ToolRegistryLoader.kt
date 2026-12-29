package me.rerere.rikkahub.agentv2

data class RegisteredTool(
    val spec: ToolSpec,
    val group: String,
    val effect: String,
    val confirm: String,
    val maxOutputChars: Int,
    /** Provider-ready JSON ({"type":"function","function":{...}}) without x_ruak. */
    val providerJson: String,
)

/** Loads assets/02_COMPLETE_TOOL_SCHEMAS.json so schemas live in exactly one place. */
object ToolRegistryLoader {
    private val ALIASES = mapOf("path" to listOf("file_path", "filepath", "file"), "cmd" to listOf("command"),
        "items" to listOf("tasks", "plan"), "content" to listOf("contents"))

    fun load(json: String): Map<String, RegisteredTool> {
        val root = LenientJson.parse(json).value as Map<*, *>
        return (root["tools"] as List<*>).map { entry ->
            val tool = entry as Map<*, *>
            val fn = tool["function"] as Map<*, *>
            val meta = tool["x_ruak"] as Map<*, *>
            val name = fn["name"] as String
            val schema = fn["parameters"] as Map<*, *>
            val required = (schema["required"] as List<*>).toSet()
            val properties = schema["properties"] as Map<*, *>
            val params = properties.entries.associate { (key, value) ->
                val p = value as Map<*, *>
                val paramName = key as String
                paramName to Param(
                    type = typeOf(p["type"]),
                    required = paramName in required,
                    itemType = (p["items"] as? Map<*, *>)?.let { typeOf(it["type"]) },
                    enum = (p["enum"] as? List<*>)?.map { it as String },
                    // An alias must never shadow a real parameter of the same tool.
                    aliases = ALIASES[paramName].orEmpty().filter { it !in properties.keys },
                    splitLines = name == "task_plan_update" && paramName == "items",
                )
            }
            name to RegisteredTool(
                spec = ToolSpec(name, params),
                group = meta["group"] as String,
                effect = meta["effect"] as String,
                confirm = meta["confirm"] as String,
                maxOutputChars = (meta["max_output_chars"] as Long).toInt(),
                providerJson = LenientJson.write(tool.filterKeys { it != "x_ruak" }),
            )
        }.toMap()
    }

    private fun typeOf(type: Any?) = when (type) {
        "integer" -> ParamType.INTEGER
        "number" -> ParamType.NUMBER
        "boolean" -> ParamType.BOOLEAN
        "array" -> ParamType.ARRAY
        "object" -> ParamType.OBJECT
        else -> ParamType.STRING
    }
}
