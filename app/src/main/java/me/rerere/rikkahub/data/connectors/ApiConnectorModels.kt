package me.rerere.rikkahub.data.connectors

import kotlinx.serialization.Serializable
import me.rerere.ai.provider.CustomHeader
import kotlin.uuid.Uuid

@Serializable
enum class ApiAuthType {
    NONE,
    BEARER,
    API_KEY_HEADER,
    BASIC,
}

@Serializable
enum class ApiHttpMethod {
    GET,
    POST,
    PUT,
    PATCH,
    DELETE,
}

/**
 * User-defined third-party REST API connector exposed as an AI tool (`api__<slug>`)
 * and testable directly from Settings.
 *
 * Stored encrypted inside Settings via Android Keystore.
 * Secret fields (`apiKey`, `password`, sensitive `customHeaders`) are stripped by BackupManager.
 */
@Serializable
data class ApiConnectorConfig(
    val id: Uuid = Uuid.random(),
    val name: String = "",
    val description: String = "",
    val enabled: Boolean = true,
    val baseUrl: String = "",
    val pathTemplate: String = "",
    val method: ApiHttpMethod = ApiHttpMethod.GET,
    val authType: ApiAuthType = ApiAuthType.NONE,
    val apiKey: String = "",
    val authHeaderName: String = "X-API-Key",
    val basicUsername: String = "",
    val password: String = "",
    val customHeaders: List<CustomHeader> = emptyList(),
    val parametersJsonSchema: String = DEFAULT_SCHEMA,
    val needsApproval: Boolean = true,
    val timeoutSeconds: Int = 30,
) {
    val toolName: String
        get() = "api__${sanitizeToolSlug(name)}"

    companion object {
        const val DEFAULT_SCHEMA = """{"type":"object","properties":{},"required":[]}"""

        fun sanitizeToolSlug(raw: String): String =
            raw.trim()
                .lowercase()
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .ifEmpty { "connector" }
                .take(40)
    }
}

data class ApiConnectorResponse(
    val statusCode: Int,
    val isSuccessful: Boolean,
    val latencyMs: Long,
    val contentType: String,
    val body: String,
    val truncated: Boolean,
)
