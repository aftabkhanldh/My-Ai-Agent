package me.rerere.ai.provider.providers.bedrock

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BedrockProviderTest {
    private val provider = BedrockProvider(OkHttpClient())

    @Test
    fun `builds Converse body with system prompt, toolConfig, and thinking without temperature`() {
        val model = Model(
            modelId = "anthropic.claude-3-7-sonnet-20250219-v1:0",
            abilities = listOf(ModelAbility.TOOL, ModelAbility.REASONING),
        )
        val tool = Tool(
            name = "read_file",
            description = "Read a file",
            parameters = { InputSchema.Obj(properties = kotlinx.serialization.json.buildJsonObject {}) },
            execute = { emptyList() },
        )
        val body = provider.buildConverseBody(
            providerSetting = ProviderSetting.Bedrock(promptCaching = true),
            messages = listOf(
                UIMessage(role = MessageRole.SYSTEM, parts = listOf(UIMessagePart.Text("Be concise."))),
                UIMessage(role = MessageRole.USER, parts = listOf(UIMessagePart.Text("Hi"))),
            ),
            params = TextGenerationParams(
                model = model,
                temperature = 0.7f,
                reasoningLevel = ReasoningLevel.MEDIUM,
                tools = listOf(tool),
            ),
        )

        assertEquals(2, body["system"]!!.jsonArray.size)
        assertTrue(body.containsKey("toolConfig"))
        assertTrue(body.containsKey("additionalModelRequestFields"))
        assertFalse(body["inferenceConfig"]?.jsonObject?.containsKey("temperature") == true)
    }

    @Test
    fun `decodes streaming text, tool call, and metadata usage events`() {
        val state = mutableMapOf<Int, BedrockProvider.BlockAccumulator>()
        val chunks = mutableListOf<StreamChunk>()
        var stopReason: String? = null
        var usage: TokenUsage? = null

        provider.handleStreamEvent(
            "contentBlockDelta",
            """{"contentBlockIndex":0,"delta":{"text":"Hi!"}}""",
            state, { stopReason = it }, { usage = it }, { chunks += it },
        )
        provider.handleStreamEvent("contentBlockStop", """{"contentBlockIndex":0}""", state, { stopReason = it }, { usage = it }, { chunks += it })
        provider.handleStreamEvent(
            "contentBlockStart",
            """{"contentBlockIndex":1,"start":{"toolUse":{"toolUseId":"call_1","name":"search"}}}""",
            state, { stopReason = it }, { usage = it }, { chunks += it },
        )
        provider.handleStreamEvent(
            "contentBlockDelta",
            """{"contentBlockIndex":1,"delta":{"toolUse":{"input":"{\"q\":\"hi\"}"}}}""",
            state, { stopReason = it }, { usage = it }, { chunks += it },
        )
        provider.handleStreamEvent("contentBlockStop", """{"contentBlockIndex":1}""", state, { stopReason = it }, { usage = it }, { chunks += it })
        provider.handleStreamEvent("messageStop", """{"stopReason":"tool_use"}""", state, { stopReason = it }, { usage = it }, { chunks += it })
        provider.handleStreamEvent(
            "metadata",
            """{"usage":{"inputTokens":100,"cacheReadInputTokens":50,"outputTokens":25}}""",
            state, { stopReason = it }, { usage = it }, { chunks += it },
        )

        assertEquals("tool_use", stopReason)
        assertEquals(TokenUsage(promptTokens = 150, completionTokens = 25, cachedTokens = 50, totalTokens = 175), usage)
        assertTrue(chunks.any { it is StreamChunk.TextDelta && it.text == "Hi!" })
        assertTrue(chunks.any { it is StreamChunk.ToolCallStart && it.toolName == "search" })
        assertTrue(chunks.any { it is StreamChunk.ToolCallEnd && it.id == "call_1" })
    }
}
