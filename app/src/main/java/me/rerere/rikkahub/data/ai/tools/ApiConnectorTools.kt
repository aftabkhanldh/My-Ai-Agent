package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.connectors.ApiConnectorClient
import me.rerere.rikkahub.data.connectors.ApiConnectorConfig

fun createApiConnectorTools(
    connectors: List<ApiConnectorConfig>,
    client: ApiConnectorClient,
    json: Json = Json { ignoreUnknownKeys = true },
): List<Tool> = connectors
    .filter { it.enabled && it.name.isNotBlank() && it.baseUrl.isNotBlank() }
    .distinctBy { it.toolName }
    .map { connector ->
        Tool(
            name = connector.toolName,
            description = connector.description.ifBlank {
                "Call custom ${connector.method.name} API connector '${connector.name}' (${connector.baseUrl}${connector.pathTemplate})."
            },
            parameters = { parseInputSchema(connector.parametersJsonSchema, json) },
            needsApproval = { connector.needsApproval },
            execute = { args ->
                val resp = client.execute(connector, args.jsonObject)
                listOf(
                    UIMessagePart.Text(
                        buildJsonObject {
                            put("status", resp.statusCode)
                            put("ok", resp.isSuccessful)
                            put("latency_ms", resp.latencyMs)
                            put("content_type", resp.contentType)
                            put("truncated", resp.truncated)
                            put("body", resp.body)
                        }.toString()
                    )
                )
            },
        )
    }

internal fun parseInputSchema(schemaJson: String, json: Json): InputSchema {
    val parsed = runCatching {
        json.parseToJsonElement(schemaJson).jsonObject
    }.getOrNull() ?: return InputSchema.Obj(properties = buildJsonObject {})
    val properties = parsed["properties"] as? JsonObject ?: buildJsonObject {}
    val required = runCatching {
        parsed["required"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
    }.getOrDefault(emptyList())
    return InputSchema.Obj(properties = properties, required = required)
}
