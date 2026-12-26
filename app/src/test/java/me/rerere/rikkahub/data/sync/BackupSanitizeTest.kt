package me.rerere.rikkahub.data.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BackupSanitizeTest {
    @Test
    fun `strips nested API keys, passwords, tokens, and sensitive headers from backup JSON`() {
        val raw = Json.parseToJsonElement(
            """
            {
              "webServerAccessPassword": "top-secret-password",
              "providers": [
                {
                  "name": "OpenAI",
                  "apiKey": "sk-live-secret",
                  "customHeaders": [
                    { "name": "Authorization", "value": "Bearer xyz" },
                    { "name": "X-Custom-Mode", "value": "fast" }
                  ]
                }
              ],
              "mcpServers": [
                {
                  "headers": [
                    { "first": "X-Api-Key", "second": "mcp-secret" },
                    { "first": "X-Env", "second": "prod" }
                  ],
                  "oauthState": {
                    "clientSecret": "oauth-secret",
                    "accessToken": "oauth-access",
                    "refreshToken": "oauth-refresh"
                  }
                }
              ]
            }
            """.trimIndent()
        )

        val sanitized = BackupManager.sanitizeSettingsElement(raw).jsonObject
        val serialized = sanitized.toString()

        assertFalse(serialized.contains("top-secret-password"))
        assertFalse(serialized.contains("sk-live-secret"))
        assertFalse(serialized.contains("Bearer xyz"))
        assertFalse(serialized.contains("mcp-secret"))
        assertFalse(serialized.contains("oauth-secret"))
        assertFalse(serialized.contains("oauth-access"))
        assertFalse(serialized.contains("oauth-refresh"))

        val provider = sanitized["providers"]!!.jsonArray[0].jsonObject
        assertEquals("OpenAI", provider["name"]!!.jsonPrimitive.content)
        assertEquals("fast", provider["customHeaders"]!!.jsonArray[1].jsonObject["value"]!!.jsonPrimitive.content)

        val mcpHeaders = sanitized["mcpServers"]!!.jsonArray[0].jsonObject["headers"]!!.jsonArray
        assertEquals("prod", mcpHeaders[1].jsonObject["second"]!!.jsonPrimitive.content)
    }
}
