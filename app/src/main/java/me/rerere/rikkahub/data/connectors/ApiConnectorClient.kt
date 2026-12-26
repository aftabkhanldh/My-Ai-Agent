package me.rerere.rikkahub.data.connectors

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import me.rerere.common.security.SensitiveDataRedactor
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.TimeUnit

class ApiConnectorClient(
    private val okHttpClient: OkHttpClient,
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun execute(
        connector: ApiConnectorConfig,
        arguments: JsonObject,
    ): ApiConnectorResponse = withContext(Dispatchers.IO) {
        val request = buildRequest(connector, arguments)
        val client = okHttpClient.newBuilder()
            .callTimeout(connector.timeoutSeconds.coerceIn(5, 120).toLong(), TimeUnit.SECONDS)
            .build()
        val startNanos = System.nanoTime()
        client.newCall(request).execute().use { response ->
            val latencyMs = (System.nanoTime() - startNanos) / 1_000_000L
            val (rawBytes, truncated) = response.body.byteStream().use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                var hitLimit = false
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    val remaining = MAX_RESPONSE_BYTES - total
                    if (remaining <= 0) {
                        hitLimit = true
                        break
                    }
                    val toWrite = minOf(read, remaining)
                    out.write(buf, 0, toWrite)
                    total += toWrite
                    if (toWrite < read) {
                        hitLimit = true
                        break
                    }
                }
                out.toByteArray() to hitLimit
            }
            val text = String(rawBytes, StandardCharsets.UTF_8)
            val redacted = SensitiveDataRedactor.redactText(text) ?: text
            ApiConnectorResponse(
                statusCode = response.code,
                isSuccessful = response.isSuccessful,
                latencyMs = latencyMs,
                contentType = response.header("Content-Type").orEmpty(),
                body = redacted,
                truncated = truncated,
            )
        }
    }

    internal fun buildRequest(connector: ApiConnectorConfig, arguments: JsonObject): Request {
        val base = connector.baseUrl.trim().trimEnd('/')
        require(base.startsWith("https://") || base.startsWith("http://")) {
            "Connector base URL must start with http:// or https://"
        }

        val usedKeys = mutableSetOf<String>()
        val path = PATH_PLACEHOLDER_REGEX.replace(connector.pathTemplate.trim()) { match ->
            val key = match.groupValues[1]
            usedKeys.add(key)
            val rawValue = arguments[key]?.asPlainString()
                ?: throw IllegalArgumentException("Missing required path parameter '$key'")
            URLEncoder.encode(rawValue, "UTF-8").replace("+", "%20")
        }.let { raw ->
            when {
                raw.isEmpty() -> ""
                raw.startsWith("/") -> raw
                else -> "/$raw"
            }
        }

        val urlBuilder = (base + path).toHttpUrlOrNull()?.newBuilder()
            ?: throw IllegalArgumentException("Invalid connector URL: $base$path")

        val remaining = arguments.filterKeys { it !in usedKeys }
        val isBodyMethod = connector.method in setOf(ApiHttpMethod.POST, ApiHttpMethod.PUT, ApiHttpMethod.PATCH)
        if (!isBodyMethod) {
            remaining.forEach { (key, elem) ->
                val value = elem.asPlainString()
                if (value != null) {
                    urlBuilder.addQueryParameter(key, value)
                }
            }
        }

        val builder = Request.Builder().url(urlBuilder.build())
        when (connector.authType) {
            ApiAuthType.NONE -> Unit
            ApiAuthType.BEARER -> {
                if (connector.apiKey.isNotBlank()) {
                    builder.header("Authorization", "Bearer ${connector.apiKey.trim()}")
                }
            }
            ApiAuthType.API_KEY_HEADER -> {
                val headerName = connector.authHeaderName.trim()
                if (headerName.isNotEmpty() && connector.apiKey.isNotBlank()) {
                    builder.header(headerName, connector.apiKey.trim())
                }
            }
            ApiAuthType.BASIC -> {
                val creds = "${connector.basicUsername}:${connector.password}"
                val encoded = Base64.getEncoder().encodeToString(creds.toByteArray(StandardCharsets.UTF_8))
                builder.header("Authorization", "Basic $encoded")
            }
        }
        connector.customHeaders.forEach { header ->
            if (header.name.isNotBlank()) {
                builder.header(header.name.trim(), header.value)
            }
        }

        val body = if (isBodyMethod) {
            buildJsonObject {
                remaining.forEach { (k, v) -> put(k, v) }
            }.toString().toRequestBody(jsonMediaType)
        } else {
            null
        }

        return when (connector.method) {
            ApiHttpMethod.GET -> builder.get().build()
            ApiHttpMethod.DELETE -> builder.delete(body).build()
            ApiHttpMethod.POST -> builder.post(body ?: "".toRequestBody(jsonMediaType)).build()
            ApiHttpMethod.PUT -> builder.put(body ?: "".toRequestBody(jsonMediaType)).build()
            ApiHttpMethod.PATCH -> builder.patch(body ?: "".toRequestBody(jsonMediaType)).build()
        }
    }

    private fun JsonElement.asPlainString(): String? = when (this) {
        is JsonNull -> null
        is JsonPrimitive -> content
        is JsonArray, is JsonObject -> toString()
    }

    companion object {
        private const val MAX_RESPONSE_BYTES = 64 * 1024
        private val PATH_PLACEHOLDER_REGEX = Regex("""\{([A-Za-z0-9_]+)\}""")
    }
}
