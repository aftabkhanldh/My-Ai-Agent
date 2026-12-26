package me.rerere.rikkahub.data.connectors

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.rikkahub.data.ai.tools.createApiConnectorTools
import me.rerere.rikkahub.data.ai.tools.parseInputSchema
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiConnectorTest {
    private val client = ApiConnectorClient(OkHttpClient())

    @Test
    fun `builds GET request with path templating query params and bearer auth`() {
        val cfg = ApiConnectorConfig(
            name = "Issue Lookup",
            baseUrl = "https://api.example.com/",
            pathTemplate = "repos/{owner}/{repo}/issues",
            method = ApiHttpMethod.GET,
            authType = ApiAuthType.BEARER,
            apiKey = "tok-123",
        )
        val req = client.buildRequest(
            cfg,
            buildJsonObject {
                put("owner", "aftab")
                put("repo", "my app")
                put("state", "open")
            },
        )
        assertEquals("GET", req.method)
        assertEquals("Bearer tok-123", req.header("Authorization"))
        assertEquals("https://api.example.com/repos/aftab/my%20app/issues?state=open", req.url.toString())
    }

    @Test
    fun `builds POST request with custom api key header and json body`() {
        val cfg = ApiConnectorConfig(
            name = "Trigger Hook",
            baseUrl = "https://hooks.example.com",
            pathTemplate = "/v1/events",
            method = ApiHttpMethod.POST,
            authType = ApiAuthType.API_KEY_HEADER,
            authHeaderName = "X-Custom-Key",
            apiKey = "secret-xyz",
        )
        val req = client.buildRequest(cfg, buildJsonObject { put("event", "deploy") })
        assertEquals("POST", req.method)
        assertEquals("secret-xyz", req.header("X-Custom-Key"))
        assertTrue(req.url.encodedQuery == null)
    }

    @Test
    fun `connector tools preserve approval policy and parse JSON schema`() {
        val cfg = ApiConnectorConfig(
            name = "Weather Check!",
            baseUrl = "https://weather.example.com",
            pathTemplate = "/forecast",
            needsApproval = true,
            parametersJsonSchema = """{"type":"object","properties":{"city":{"type":"string"}},"required":["city"]}""",
        )
        val tools = createApiConnectorTools(listOf(cfg), client)
        assertEquals(1, tools.size)
        assertEquals("api__weather_check", tools[0].name)
        assertTrue(tools[0].needsApproval(buildJsonObject {}))

        val schema = parseInputSchema(cfg.parametersJsonSchema, Json { ignoreUnknownKeys = true })
        assertTrue(schema.toString().contains("city"))

        val autoTool = createApiConnectorTools(listOf(cfg.copy(needsApproval = false)), client).first()
        assertFalse(autoTool.needsApproval(buildJsonObject {}))
    }
}
