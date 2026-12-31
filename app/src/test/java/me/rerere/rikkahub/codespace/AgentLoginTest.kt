package me.rerere.rikkahub.codespace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AgentLoginTest {
    @Test
    fun `reads link, device code and exit status`() {
        val progress = parseLoginProgress(
            ChatAgent.CODEX,
            "Open https://auth.openai.com/codex/device\nEnter ABCD-12345\nRUAK_EXIT:0",
        )
        assertEquals("https://auth.openai.com/codex/device", progress.url)
        assertEquals("ABCD-12345", progress.userCode)
        assertEquals(0, progress.exitCode)
    }

    @Test
    fun `api key is never part of the script`() {
        val api = AgentApiConfig("https://example.com/v1", "sk-secret-value", "m1")
        assertFalse(agentScript(ChatAgent.CODEX, null, false, api).contains("sk-secret-value"))
        assertFalse(agentScript(ChatAgent.CLAUDE_CODE, null, false, api).contains("sk-secret-value"))
    }

    @Test
    fun `login submission keeps localhost URL for agy and extracts code for claude`() {
        val callback = "http://localhost:43210/oauth-callback?code=abc123&state=xyz789"
        assertEquals(callback, normalizeAgentLoginInput(ChatAgent.ANTIGRAVITY, "  $callback\n"))
        assertEquals("raw-code-123", normalizeAgentLoginInput(ChatAgent.ANTIGRAVITY, "raw-code-123"))
        assertEquals("abc123#xyz789", normalizeAgentLoginInput(ChatAgent.CLAUDE_CODE, callback))
        assertEquals("direct-code", normalizeAgentLoginInput(ChatAgent.CLAUDE_CODE, "direct-code"))
    }
}
