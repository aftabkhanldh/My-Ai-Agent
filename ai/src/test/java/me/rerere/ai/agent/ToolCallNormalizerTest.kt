package me.rerere.ai.agent

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.provider.providers.openai.ChatCompletionsStreamDecoder
import me.rerere.ai.provider.stream.SseEvent
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.util.HttpException
import me.rerere.ai.util.json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.net.SocketTimeoutException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

class ToolCallNormalizerTest {
    @Test
    fun `extractJsonString handles object string null and array`() {
        val obj = buildJsonObject { put("path", "README.md") }
        assertEquals("""{"path":"README.md"}""", ToolCallNormalizer.extractJsonString(obj, json))
        assertEquals("""{"path":"README.md"}""", ToolCallNormalizer.extractJsonString(JsonPrimitive("""{"path":"README.md"}"""), json))
        assertEquals("", ToolCallNormalizer.extractJsonString(null, json))
    }

    @Test
    fun `normalizeToolCallId fills blanks and deduplicates collisions`() {
        val used = mutableSetOf<String>()
        assertEquals("call_0", ToolCallNormalizer.normalizeToolCallId("", used, "call", 0))
        assertEquals("dup", ToolCallNormalizer.normalizeToolCallId("dup", used, "call", 1))
        assertEquals("dup_2", ToolCallNormalizer.normalizeToolCallId("dup", used, "call", 2))
        assertEquals("dup_3", ToolCallNormalizer.normalizeToolCallId("dup", used, "call", 3))
    }

    @Test
    fun `extractTextToolCalls parses xml tool_call tag`() {
        val raw = """
            Let me inspect that file.
            <tool_call>
            {"name": "github_read_file", "arguments": {"path": "app/build.gradle.kts"}}
            </tool_call>
        """.trimIndent()
        val result = ToolCallNormalizer.extractTextToolCalls(raw, setOf("github_read_file"))
        assertEquals("Let me inspect that file.", result.cleanedText)
        assertEquals(1, result.calls.size)
        assertEquals("github_read_file", result.calls[0].name)
        assertEquals("""{"path":"app/build.gradle.kts"}""", result.calls[0].argumentsJson)
    }

    @Test
    fun `extractTextToolCalls parses anthropic invoke xml`() {
        val raw = """
            <invoke name="github_stage_edit">
              <parameter name="path">README.md</parameter>
              <parameter name="old_text">hello</parameter>
              <parameter name="new_text">world</parameter>
            </invoke>
        """.trimIndent()
        val result = ToolCallNormalizer.extractTextToolCalls(raw, setOf("github_stage_edit"))
        assertEquals("", result.cleanedText)
        assertEquals(1, result.calls.size)
        assertEquals("github_stage_edit", result.calls[0].name)
        assertTrue(result.calls[0].argumentsJson.contains("\"README.md\""))
    }

    @Test
    fun `extractTextToolCalls parses fenced json and ignores unknown tools`() {
        val raw = """
            ```json
            {"name": "not_a_tool", "arguments": {"x": 1}}
            ```
            ```json
            {"tool": "github_list_files", "args": {"path": "src"}}
            ```
        """.trimIndent()
        val result = ToolCallNormalizer.extractTextToolCalls(raw, setOf("github_list_files"))
        assertEquals(1, result.calls.size)
        assertEquals("github_list_files", result.calls[0].name)
        assertEquals("""{"path":"src"}""", result.calls[0].argumentsJson)
        assertTrue(result.cleanedText.contains("not_a_tool"))
    }

    @Test
    fun `openai stream decoder handles object arguments blank ids and duplicate ids`() {
        val decoder = ChatCompletionsStreamDecoder()
        val r1 = decoder.accept(
            SseEvent(
                data = """{"id":"chatcmpl-1","choices":[{"delta":{"tool_calls":[{"index":0,"id":"","function":{"name":"github_read_file","arguments":{"path":"a.kt"}}},{"index":1,"id":"same","function":{"name":"github_read_file","arguments":"{\"path\":\"b.kt\"}"}},{"index":2,"id":"same","function":{"name":"github_read_file","arguments":"{\"path\":\"c.kt\"}"}}]}}]}"""
            )
        )
        val starts = r1.chunks.filterIsInstance<StreamChunk.ToolCallStart>()
        val deltas = r1.chunks.filterIsInstance<StreamChunk.ToolCallDelta>()
        assertEquals(3, starts.size)
        assertEquals(3, starts.map { it.id }.toSet().size)
        assertTrue(deltas.any { it.inputDelta.contains("a.kt") })
        assertTrue(deltas.any { it.inputDelta.contains("b.kt") })
        assertTrue(deltas.any { it.inputDelta.contains("c.kt") })
    }

    @Test
    fun `agent loop executes xml tool calls and stops with ToolCallFailed after 2 retries`() = runTest {
        val model = Model(id = kotlin.uuid.Uuid.random(), modelId = "test", displayName = "Test", type = ModelType.CHAT)
        val setting = ProviderSetting.OpenAI(apiKey = "k", baseUrl = "https://example.com")
        var stepIdx = 0
        val provider = object : Provider<ProviderSetting> {
            override suspend fun generateText(
                providerSetting: ProviderSetting,
                messages: List<UIMessage>,
                params: TextGenerationParams,
            ): TextGenerationResult = error("unused")

            override suspend fun streamText(
                providerSetting: ProviderSetting,
                messages: List<UIMessage>,
                params: TextGenerationParams,
            ): Flow<StreamChunk> = flow {
                stepIdx++
                when (stepIdx) {
                    1 -> emit(StreamChunk.TextDelta("t1", """<tool_call>{"name":"read_it","arguments":{"path":"ok.txt"}}</tool_call>"""))
                    2 -> emit(StreamChunk.ToolCallStart("bad-1", "read_it"))
                    3 -> emit(StreamChunk.ToolCallStart("bad-2", "read_it"))
                    else -> emit(StreamChunk.ToolCallStart("bad-3", "read_it"))
                }
                if (stepIdx >= 2) {
                    emit(StreamChunk.ToolCallDelta("bad-${stepIdx - 1}", inputDelta = "{broken json"))
                }
                emit(StreamChunk.Finish("stop"))
            }

            override suspend fun listModels(providerSetting: ProviderSetting): List<Model> = emptyList()
        }

        val readTool = Tool(
            name = "read_it",
            description = "Read a file",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("path", buildJsonObject { put("type", "string") })
                    },
                    required = listOf("path"),
                )
            },
            needsApproval = { false },
            execute = { listOf(UIMessagePart.Text("file-body")) },
        )

        var finishReason: AgentFinishReason? = null
        runAgent(
            AgentRequest(provider = provider, providerSetting = setting, messages = listOf(UIMessage.user("go")), tools = listOf(readTool)),
            object : AgentHooks {
                override suspend fun prepareStep(messages: List<UIMessage>) = StepRequest(messages, TextGenerationParams(model))
            },
        ).collect { event ->
            if (event is AgentEvent.Finished) finishReason = event.reason
        }

        assertTrue("Expected ToolCallFailed, got $finishReason", finishReason is AgentFinishReason.ToolCallFailed)
        val failed = finishReason as AgentFinishReason.ToolCallFailed
        assertEquals("read_it", failed.toolName)
        assertEquals(3, failed.attempts) // initial + 2 retries
    }

    @Test
    fun `agent loop skips already executed idempotent tool`() = runTest {
        val model = Model(id = kotlin.uuid.Uuid.random(), modelId = "test", displayName = "Test", type = ModelType.CHAT)
        val setting = ProviderSetting.OpenAI(apiKey = "k", baseUrl = "https://example.com")
        var execCount = 0
        var step = 0
        val provider = object : Provider<ProviderSetting> {
            override suspend fun generateText(
                providerSetting: ProviderSetting,
                messages: List<UIMessage>,
                params: TextGenerationParams,
            ): TextGenerationResult = error("unused")

            override suspend fun streamText(
                providerSetting: ProviderSetting,
                messages: List<UIMessage>,
                params: TextGenerationParams,
            ): Flow<StreamChunk> = flow {
                if (step++ == 0) {
                    emit(StreamChunk.ToolCallStart("c1", "github_commit_and_push"))
                    emit(StreamChunk.ToolCallDelta("c1", inputDelta = """{"message":"hi"}"""))
                } else {
                    emit(StreamChunk.TextDelta("t", "done"))
                }
                emit(StreamChunk.Finish("stop"))
            }

            override suspend fun listModels(providerSetting: ProviderSetting): List<Model> = emptyList()
        }
        val commitTool = Tool(
            name = "github_commit_and_push",
            description = "commit",
            parameters = { InputSchema.Obj(properties = buildJsonObject {}, required = listOf("message")) },
            needsApproval = { false },
            execute = {
                execCount++
                listOf(UIMessagePart.Text("fresh"))
            },
        )
        val events = mutableListOf<AgentEvent>()
        runAgent(
            AgentRequest(provider = provider, providerSetting = setting, messages = listOf(UIMessage.user("commit")), tools = listOf(commitTool)),
            object : AgentHooks {
                override suspend fun prepareStep(messages: List<UIMessage>) = StepRequest(messages, TextGenerationParams(model))
                override suspend fun skipAlreadyExecutedTool(tool: UIMessagePart.Tool) =
                    if (tool.toolName == "github_commit_and_push") listOf(UIMessagePart.Text("cached-sha")) else null
            },
        ).collect { events += it }

        assertEquals(0, execCount)
        val finished = events.filterIsInstance<AgentEvent.Finished>().single()
        assertEquals(AgentFinishReason.Completed, finished.reason)
        assertTrue(finished.message.getTools().single().output.filterIsInstance<UIMessagePart.Text>().single().text.contains("cached-sha"))
    }
}

class ProviderErrorClassifierTest {
    @Test
    fun `classifies quota 429 401 context timeout and stream drop`() {
        assertEquals(
            ProviderErrorKind.QUOTA_EXHAUSTED,
            ProviderErrorClassifier.classify(HttpException("insufficient_quota: exceeded your current quota", 429)).kind,
        )
        assertEquals(
            ProviderErrorKind.RATE_LIMITED,
            ProviderErrorClassifier.classify(HttpException("Too many requests", 429, retryAfter = 5.seconds)).kind,
        )
        assertEquals(
            ProviderErrorKind.AUTH_ERROR,
            ProviderErrorClassifier.classify(HttpException("Invalid API key", 401)).kind,
        )
        assertEquals(
            ProviderErrorKind.CONTEXT_TOO_LONG,
            ProviderErrorClassifier.classify(HttpException("context_length_exceeded: maximum context length", 400)).kind,
        )
        assertEquals(
            ProviderErrorKind.TIMEOUT,
            ProviderErrorClassifier.classify(SocketTimeoutException("Read timed out")).kind,
        )
        assertEquals(
            ProviderErrorKind.STREAM_INTERRUPTED,
            ProviderErrorClassifier.classify(EOFException("unexpected end of stream")).kind,
        )
        assertFalse(
            ProviderErrorClassifier.classify(HttpException("Invalid API key", 401)).retryable,
        )
    }
}
