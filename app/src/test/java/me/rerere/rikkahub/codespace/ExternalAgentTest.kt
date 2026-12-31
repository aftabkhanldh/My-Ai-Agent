package me.rerere.rikkahub.codespace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalAgentTest {
    private fun status(text: String = "", error: String = "", stderr: String = "", exit: Int = 0) =
        JobStatus(true, exit, text, "s-123456", error, emptyList(), stderr)

    @Test
    fun `unsafe session id never reaches the shell`() {
        assertFalse(agentScript(ChatAgent.CLAUDE_CODE, "x; rm -rf /", false).contains("rm -rf"))
    }

    @Test
    fun `claude cannot run bash without auto-run`() {
        assertTrue(agentScript(ChatAgent.CLAUDE_CODE, null, false).contains("--disallowedTools Bash"))
        assertFalse(agentScript(ChatAgent.CLAUDE_CODE, null, true).contains("--disallowedTools"))
    }

    @Test
    fun `api key is never written into the script`() {
        val api = AgentApiConfig("https://openrouter.ai/api", "sk-secret-value", "m")
        ChatAgent.entries.filter { it != ChatAgent.RUAK }.forEach {
            assertFalse(agentScript(it, null, true, api).contains("sk-secret-value"))
        }
    }

    @Test
    fun `bedrock needs a region and no base url`() {
        assertNull(validateApiConfig(AgentApiConfig(apiKey = "k", region = "us-east-1")))
        assertNotNull(validateApiConfig(AgentApiConfig(apiKey = "k", region = "us'; id")))
        assertNotNull(validateApiConfig(AgentApiConfig("http://x.test", "k")))
    }

    @Test
    fun `lost session is retried only when nothing ran`() {
        assertTrue(isMissingSession(status(stderr = "No conversation found with session ID: x", exit = 1)))
        assertFalse(isMissingSession(status(stderr = "npm: package not found", exit = 1)))
    }

    @Test
    fun `reply keeps the session id`() {
        assertEquals(AgentReply("done", "s-123456"), replyFrom(ChatAgent.CODEX, status(text = "done")))
    }
}
