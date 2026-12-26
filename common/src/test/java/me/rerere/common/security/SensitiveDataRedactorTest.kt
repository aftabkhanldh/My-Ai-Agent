package me.rerere.common.security

import okhttp3.Headers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveDataRedactorTest {
    @Test
    fun `redacts sensitive headers case insensitively`() {
        val headers = Headers.Builder()
            .add("Authorization", "Bearer sk-1234567890abcdef")
            .add("x-api-key", "ant-secret")
            .add("X-Goog-Api-Key", "AIzaSyD12345678901234567890")
            .add("X-Amz-Security-Token", "aws-session")
            .add("Content-Type", "application/json")
            .build()

        val redacted = SensitiveDataRedactor.redactHeaders(headers)

        assertEquals("[REDACTED]", redacted["Authorization"])
        assertEquals("[REDACTED]", redacted["x-api-key"])
        assertEquals("[REDACTED]", redacted["X-Goog-Api-Key"])
        assertEquals("[REDACTED]", redacted["X-Amz-Security-Token"])
        assertEquals("application/json", redacted["Content-Type"])
    }

    @Test
    fun `redacts sensitive query parameters without removing safe ones`() {
        val url = "https://generativelanguage.googleapis.com/v1beta/models?key=AIzaSecret&alt=sse&api_key=abc123"
        val redacted = SensitiveDataRedactor.redactUrl(url)

        assertFalse(redacted.contains("AIzaSecret"))
        assertFalse(redacted.contains("abc123"))
        assertTrue(redacted.contains("alt=sse"))
    }

    @Test
    fun `redacts secret tokens and json fields in text`() {
        val raw = """{"apiKey":"sk-abcdef1234567890","note":"token ghp_abcdefghijklmnopqrstuvwxyz123456"}"""
        val redacted = SensitiveDataRedactor.redactText(raw).orEmpty()

        assertFalse(redacted.contains("sk-abcdef1234567890"))
        assertFalse(redacted.contains("ghp_abcdefghijklmnopqrstuvwxyz123456"))
        assertTrue(redacted.contains("[REDACTED]"))
    }
}
