package me.rerere.ai.provider.providers.bedrock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class AwsSigV4SignerTest {
    @Test
    fun `signs request deterministically and includes session token when provided`() {
        val fixedTime = ZonedDateTime.of(2026, 1, 15, 12, 0, 0, 0, ZoneOffset.UTC)
        val creds = AwsSigV4Signer.Credentials(
            accessKeyId = "AKIAEXAMPLE123",
            secretAccessKey = "secret-example",
            sessionToken = "session-tok",
        )
        val canonicalPath = AwsSigV4Signer.canonicalizePath("/model/anthropic.claude-3-5-sonnet-20241022-v2:0/converse")
        assertTrue(canonicalPath.contains("%3A"))

        val headers = AwsSigV4Signer.signHeaders(
            credentials = creds,
            region = "us-east-1",
            service = "bedrock",
            method = "POST",
            host = "bedrock-runtime.us-east-1.amazonaws.com",
            encodedCanonicalUri = canonicalPath,
            headers = mapOf("content-type" to "application/json"),
            payload = """{"messages":[]}""".toByteArray(Charsets.UTF_8),
            now = fixedTime,
        )

        assertEquals("20260115T120000Z", headers["x-amz-date"])
        assertEquals("session-tok", headers["x-amz-security-token"])
        val auth = headers["authorization"]!!
        assertTrue(auth.startsWith("AWS4-HMAC-SHA256 Credential=AKIAEXAMPLE123/20260115/us-east-1/bedrock/aws4_request"))
        assertTrue(auth.contains("x-amz-security-token"))
        assertFalse(auth.contains("secret-example"))

        val headers2 = AwsSigV4Signer.signHeaders(
            credentials = creds,
            region = "us-east-1",
            service = "bedrock",
            method = "POST",
            host = "bedrock-runtime.us-east-1.amazonaws.com",
            encodedCanonicalUri = canonicalPath,
            headers = mapOf("content-type" to "application/json"),
            payload = """{"messages":[]}""".toByteArray(Charsets.UTF_8),
            now = fixedTime,
        )
        assertEquals(headers["authorization"], headers2["authorization"])
    }
}
