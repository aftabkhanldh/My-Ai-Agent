package me.rerere.ai.provider.providers.bedrock

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.util.encodeBase64
import me.rerere.ai.util.mergeCustomBody
import me.rerere.ai.util.mergeCustomHeaders
import me.rerere.common.http.await
import me.rerere.common.security.SensitiveDataRedactor
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

private val JSON_MEDIA_TYPE = "application/json".toMediaType()

class BedrockProvider(
    private val client: OkHttpClient,
) : Provider<ProviderSetting.Bedrock> {

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    override suspend fun listModels(providerSetting: ProviderSetting.Bedrock): List<Model> =
        withContext(Dispatchers.IO) {
            val region = providerSetting.region.trim().ifEmpty { "us-east-1" }
            val host = "bedrock.$region.amazonaws.com"
            val path = "/foundation-models"
            val url = "https://$host$path"
            val requestBuilder = Request.Builder().url(url).get()
            applyAuthAndHeaders(
                requestBuilder = requestBuilder,
                providerSetting = providerSetting,
                service = "bedrock",
                method = "GET",
                host = host,
                canonicalPath = path,
                payload = ByteArray(0),
            )
            client.newCall(requestBuilder.build()).await().use { response ->
                if (!response.isSuccessful) {
                    val code = response.code
                    val hint = if (code == 401 || code == 403) {
                        " (ensure credentials allow bedrock:ListFoundationModels, or add model IDs manually)"
                    } else {
                        ""
                    }
                    error("Failed to list Bedrock models: HTTP $code$hint")
                }
                val root = json.parseToJsonElement(response.body.string()).jsonObject
                val summaries = root["modelSummaries"]?.jsonArray ?: return@use emptyList()
                summaries.mapNotNull { entry ->
                    val obj = entry.jsonObject
                    val modelId = obj["modelId"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val outputModalities = obj["outputModalities"]?.jsonArray
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                        .orEmpty()
                    if ("TEXT" !in outputModalities && outputModalities.isNotEmpty()) return@mapNotNull null
                    val inputModalities = obj["inputModalities"]?.jsonArray
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                        .orEmpty()
                    val name = obj["modelName"]?.jsonPrimitive?.contentOrNull ?: modelId
                    val providerName = obj["providerName"]?.jsonPrimitive?.contentOrNull
                    Model(
                        modelId = modelId,
                        displayName = if (providerName != null) "$providerName $name" else name,
                        inputModalities = buildList {
                            add(Modality.TEXT)
                            if ("IMAGE" in inputModalities) add(Modality.IMAGE)
                        },
                        outputModalities = listOf(Modality.TEXT),
                        abilities = listOf(ModelAbility.TOOL),
                    )
                }.sortedBy { it.displayName.lowercase() }
            }
        }

    override suspend fun generateText(
        providerSetting: ProviderSetting.Bedrock,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): TextGenerationResult = withContext(Dispatchers.IO) {
        val modelId = params.model.modelId.trim()
        val rawBody = buildConverseBody(providerSetting, messages, params)
        val payload = json.encodeToString(rawBody).toByteArray(Charsets.UTF_8)
        val request = buildRuntimeRequest(
            providerSetting = providerSetting,
            modelId = modelId,
            action = "converse",
            payload = payload,
            params = params,
        )
        client.newCall(request).await().use { response ->
            val bodyText = response.body.string()
            if (!response.isSuccessful) {
                error("Bedrock error HTTP ${response.code}: ${extractErrorMessage(bodyText)}")
            }
            parseConverseResponse(modelId, bodyText)
        }
    }

    override suspend fun streamText(
        providerSetting: ProviderSetting.Bedrock,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): Flow<StreamChunk> = kotlinx.coroutines.flow.channelFlow {
        val modelId = params.model.modelId.trim()
        val rawBody = buildConverseBody(providerSetting, messages, params)
        val payload = json.encodeToString(rawBody).toByteArray(Charsets.UTF_8)
        val request = buildRuntimeRequest(
            providerSetting = providerSetting,
            modelId = modelId,
            action = "converse-stream",
            payload = payload,
            params = params,
        )
        val response = client.newCall(request).await()
        response.use { res ->
            if (!res.isSuccessful) {
                val errorText = res.body.string()
                error("Bedrock stream error HTTP ${res.code}: ${extractErrorMessage(errorText)}")
            }
            val blockState = mutableMapOf<Int, BlockAccumulator>()
            var stopReason: String? = null
            var latestUsage: TokenUsage? = null

            AwsEventStreamDecoder.readFrames(res.body.byteStream()) { frame ->
                when (frame.messageType) {
                    "exception", "error" -> {
                        val type = frame.exceptionType ?: frame.errorCode ?: "BedrockStreamException"
                        error("Bedrock stream $type: ${extractErrorMessage(frame.payloadText())}")
                    }
                    "event" -> {
                        handleStreamEvent(
                            eventType = frame.eventType,
                            payloadText = frame.payloadText(),
                            blockState = blockState,
                            onStopReason = { stopReason = it },
                            onUsage = { latestUsage = it },
                            emitChunk = { chunk ->
                                val result = trySend(chunk)
                                if (result.isFailure && !result.isClosed) {
                                    kotlinx.coroutines.runBlocking { send(chunk) }
                                }
                            },
                        )
                    }
                }
            }
            latestUsage?.let { send(StreamChunk.Usage(it)) }
            send(StreamChunk.Finish(finishReason = stopReason, model = modelId))
        }
    }.flowOn(Dispatchers.IO)

    private fun buildRuntimeRequest(
        providerSetting: ProviderSetting.Bedrock,
        modelId: String,
        action: String,
        payload: ByteArray,
        params: TextGenerationParams,
    ): Request {
        val region = providerSetting.region.trim().ifEmpty { "us-east-1" }
        val base = providerSetting.baseUrl.trim().trimEnd('/')
            .ifEmpty { "https://bedrock-runtime.$region.amazonaws.com" }
        val encodedModelId = AwsSigV4Signer.awsEncodeSegment(modelId)
        val baseUrl = base.toHttpUrl()
        val fullUrl = "$base/model/$encodedModelId/$action"
        val canonicalPath = AwsSigV4Signer.canonicalizePath(
            baseUrl.encodedPath.trimEnd('/') + "/model/$modelId/$action"
        )
        val host = if (
            (baseUrl.scheme == "https" && baseUrl.port == 443) ||
            (baseUrl.scheme == "http" && baseUrl.port == 80)
        ) {
            baseUrl.host
        } else {
            "${baseUrl.host}:${baseUrl.port}"
        }

        val builder = Request.Builder()
            .url(fullUrl)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header(
                "Accept",
                if (action == "converse-stream") "application/vnd.amazon.eventstream" else "application/json"
            )

        applyAuthAndHeaders(
            requestBuilder = builder,
            providerSetting = providerSetting,
            service = "bedrock",
            method = "POST",
            host = host,
            canonicalPath = canonicalPath,
            payload = payload,
            params = params,
        )
        return builder.build()
    }

    private fun applyAuthAndHeaders(
        requestBuilder: Request.Builder,
        providerSetting: ProviderSetting.Bedrock,
        service: String,
        method: String,
        host: String,
        canonicalPath: String,
        payload: ByteArray,
        params: TextGenerationParams? = null,
    ) {
        val mergedHeaders = providerSetting.mergeCustomHeaders(params?.customHeaders.orEmpty())
        val headerMap = LinkedHashMap<String, String>()
        mergedHeaders.names().forEach { name ->
            headerMap[name] = mergedHeaders[name].orEmpty()
        }
        if (method == "POST") {
            headerMap["content-type"] = "application/json"
        }

        val useBearer = providerSetting.useBearerToken ||
            (providerSetting.apiKey.isNotBlank() &&
                providerSetting.accessKeyId.isBlank() &&
                providerSetting.secretAccessKey.isBlank())

        if (useBearer) {
            require(providerSetting.apiKey.isNotBlank()) { "Bedrock API key is missing" }
            headerMap.forEach { (k, v) -> requestBuilder.header(k, v) }
            requestBuilder.header("Authorization", "Bearer ${providerSetting.apiKey.trim()}")
        } else {
            val accessKey = providerSetting.accessKeyId.trim()
            val secretKey = providerSetting.secretAccessKey.trim()
            require(accessKey.isNotEmpty() && secretKey.isNotEmpty()) {
                "AWS Access Key ID and Secret Access Key are required (or enable Bedrock API Key mode)"
            }
            val signedHeaders = AwsSigV4Signer.signHeaders(
                credentials = AwsSigV4Signer.Credentials(
                    accessKeyId = accessKey,
                    secretAccessKey = secretKey,
                    sessionToken = providerSetting.sessionToken.trim().ifEmpty { null },
                ),
                region = providerSetting.region.trim().ifEmpty { "us-east-1" },
                service = service,
                method = method,
                host = host,
                encodedCanonicalUri = canonicalPath,
                headers = headerMap,
                payload = payload,
            )
            signedHeaders.forEach { (k, v) -> requestBuilder.header(k, v) }
        }
    }

    internal fun buildConverseBody(
        providerSetting: ProviderSetting.Bedrock,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): JsonObject {
        val systemBlocks = mutableListOf<JsonObject>()
        val converseMessages = mutableListOf<JsonObject>()

        messages.forEach { msg ->
            when (msg.role) {
                MessageRole.SYSTEM -> {
                    val text = msg.parts.filterIsInstance<UIMessagePart.Text>()
                        .joinToString("\n") { it.text }
                        .trim()
                    if (text.isNotEmpty()) {
                        systemBlocks += buildJsonObject { put("text", text) }
                        if (providerSetting.promptCaching) {
                            systemBlocks += buildJsonObject {
                                put("cachePoint", buildJsonObject { put("type", "default") })
                            }
                        }
                    }
                }
                MessageRole.USER -> {
                    val content = buildUserOrAssistantContent(msg.parts, isAssistant = false)
                    if (content.isNotEmpty()) {
                        converseMessages += buildJsonObject {
                            put("role", "user")
                            put("content", JsonArray(content))
                        }
                    }
                }
                MessageRole.ASSISTANT -> {
                    val content = buildUserOrAssistantContent(msg.parts, isAssistant = true)
                    if (content.isNotEmpty()) {
                        converseMessages += buildJsonObject {
                            put("role", "assistant")
                            put("content", JsonArray(content))
                        }
                    }
                    val toolResults = msg.parts.filterIsInstance<UIMessagePart.Tool>()
                        .filter { it.isExecuted || it.approvalState is ToolApprovalState.Denied }
                        .map { buildToolResultBlock(it) }
                    if (toolResults.isNotEmpty()) {
                        converseMessages += buildJsonObject {
                            put("role", "user")
                            put("content", JsonArray(toolResults))
                        }
                    }
                }
                MessageRole.TOOL -> {
                    val toolResults = msg.parts.filterIsInstance<UIMessagePart.Tool>()
                        .map { buildToolResultBlock(it) }
                    if (toolResults.isNotEmpty()) {
                        converseMessages += buildJsonObject {
                            put("role", "user")
                            put("content", JsonArray(toolResults))
                        }
                    }
                }
            }
        }

        val reasoningBudget = resolveClaudeThinkingBudget(params.model.modelId, params.reasoningLevel)
        val inferenceConfig = buildJsonObject {
            params.maxTokens?.let { put("maxTokens", it) }
            if (reasoningBudget == null) {
                params.temperature?.let { put("temperature", it) }
                params.topP?.let { put("topP", it) }
            }
        }

        val baseObj = buildJsonObject {
            put("messages", JsonArray(converseMessages))
            if (systemBlocks.isNotEmpty()) {
                put("system", JsonArray(systemBlocks))
            }
            if (inferenceConfig.isNotEmpty()) {
                put("inferenceConfig", inferenceConfig)
            }
            if (ModelAbility.TOOL in params.model.abilities && params.tools.isNotEmpty()) {
                put("toolConfig", buildToolConfig(params.tools))
            }
            if (reasoningBudget != null) {
                put(
                    "additionalModelRequestFields",
                    buildJsonObject {
                        put(
                            "thinking",
                            buildJsonObject {
                                put("type", "enabled")
                                put("budget_tokens", reasoningBudget)
                            }
                        )
                    }
                )
            }
        }
        return baseObj.mergeCustomBody(params.customBody)
    }

    private fun buildUserOrAssistantContent(parts: List<UIMessagePart>, isAssistant: Boolean): List<JsonObject> {
        val blocks = mutableListOf<JsonObject>()
        parts.forEach { part ->
            when (part) {
                is UIMessagePart.Text -> if (part.text.isNotEmpty()) {
                    blocks += buildJsonObject { put("text", part.text) }
                }
                is UIMessagePart.Image -> if (!isAssistant) {
                    val encoded = part.encodeBase64(withPrefix = false).getOrNull()
                    if (encoded != null) {
                        val format = when (encoded.mimeType.lowercase()) {
                            "image/png" -> "png"
                            "image/gif" -> "gif"
                            "image/webp" -> "webp"
                            else -> "jpeg"
                        }
                        blocks += buildJsonObject {
                            put(
                                "image",
                                buildJsonObject {
                                    put("format", format)
                                    put("source", buildJsonObject { put("bytes", encoded.base64) })
                                }
                            )
                        }
                    }
                }
                is UIMessagePart.Tool -> if (isAssistant) {
                    val inputObj = runCatching {
                        json.parseToJsonElement(part.input.ifBlank { "{}" }).jsonObject
                    }.getOrElse { buildJsonObject {} }
                    blocks += buildJsonObject {
                        put(
                            "toolUse",
                            buildJsonObject {
                                put("toolUseId", part.toolCallId)
                                put("name", part.toolName)
                                put("input", inputObj)
                            }
                        )
                    }
                }
                else -> {}
            }
        }
        return blocks
    }

    private fun buildToolResultBlock(part: UIMessagePart.Tool): JsonObject {
        val denied = part.approvalState as? ToolApprovalState.Denied
        val text = if (denied != null && part.output.isEmpty()) {
            denied.reason.ifBlank { "Tool call denied by user" }
        } else {
            part.output.filterIsInstance<UIMessagePart.Text>()
                .joinToString("\n") { it.text }
                .ifEmpty { "OK" }
        }
        return buildJsonObject {
            put(
                "toolResult",
                buildJsonObject {
                    put("toolUseId", part.toolCallId)
                    put("status", if (denied != null && part.output.isEmpty()) "error" else "success")
                    put(
                        "content",
                        buildJsonArray {
                            add(buildJsonObject { put("text", text) })
                        }
                    )
                }
            )
        }
    }

    private fun buildToolConfig(tools: List<Tool>): JsonObject = buildJsonObject {
        put(
            "tools",
            buildJsonArray {
                tools.forEach { tool ->
                    val schema = tool.parameters() as? InputSchema.Obj
                    val schemaJson = buildJsonObject {
                        put("type", "object")
                        put("properties", schema?.properties ?: buildJsonObject {})
                        schema?.required?.let { req ->
                            put("required", buildJsonArray { req.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
                        }
                    }
                    add(
                        buildJsonObject {
                            put(
                                "toolSpec",
                                buildJsonObject {
                                    put("name", tool.name)
                                    put("description", tool.description)
                                    put(
                                        "inputSchema",
                                        buildJsonObject { put("json", schemaJson) }
                                    )
                                }
                            )
                        }
                    )
                }
            }
        )
    }

    private fun resolveClaudeThinkingBudget(modelId: String, level: ReasoningLevel): Int? {
        if (!level.isEnabled) return null
        if (!modelId.lowercase().contains("claude")) return null
        return when (level) {
            ReasoningLevel.AUTO, ReasoningLevel.OFF -> null
            ReasoningLevel.LOW -> 1024
            ReasoningLevel.MEDIUM -> 4096
            ReasoningLevel.HIGH -> 8192
            ReasoningLevel.XHIGH -> 16384
            ReasoningLevel.MAX -> 32768
        }
    }

    internal fun parseConverseResponse(modelId: String, bodyText: String): TextGenerationResult {
        val root = json.parseToJsonElement(bodyText).jsonObject
        val messageObj = root["output"]?.jsonObject?.get("message")?.jsonObject
        val parts = mutableListOf<UIMessagePart>()
        messageObj?.get("content")?.jsonArray?.forEach { blockEl ->
            val block = blockEl.jsonObject
            block["text"]?.jsonPrimitive?.contentOrNull?.let { text ->
                parts += UIMessagePart.Text(text)
            }
            block["reasoningContent"]?.jsonObject?.get("reasoningText")?.jsonObject
                ?.get("text")?.jsonPrimitive?.contentOrNull?.let { reasoning ->
                    parts += UIMessagePart.Reasoning(reasoning)
                }
            block["toolUse"]?.jsonObject?.let { toolUse ->
                val callId = toolUse["toolUseId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val name = toolUse["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val args = toolUse["input"]?.toString() ?: "{}"
                parts += UIMessagePart.Tool(
                    toolCallId = callId,
                    toolName = name,
                    input = args,
                )
            }
        }
        val usage = root["usage"]?.jsonObject?.let(::parseUsage)
        val stopReason = root["stopReason"]?.jsonPrimitive?.contentOrNull
        return TextGenerationResult(
            id = "",
            model = modelId,
            message = UIMessage(role = MessageRole.ASSISTANT, parts = parts),
            finishReason = stopReason,
            usage = usage,
        )
    }

    internal fun handleStreamEvent(
        eventType: String?,
        payloadText: String,
        blockState: MutableMap<Int, BlockAccumulator>,
        onStopReason: (String?) -> Unit,
        onUsage: (TokenUsage) -> Unit,
        emitChunk: (StreamChunk) -> Unit,
    ) {
        if (payloadText.isBlank()) return
        val obj = json.parseToJsonElement(payloadText).jsonObject
        when (eventType) {
            "contentBlockStart" -> {
                val idx = obj["contentBlockIndex"]?.jsonPrimitive?.intOrNull ?: 0
                val toolUse = obj["start"]?.jsonObject?.get("toolUse")?.jsonObject
                if (toolUse != null) {
                    val callId = toolUse["toolUseId"]?.jsonPrimitive?.contentOrNull ?: "tool-$idx"
                    val name = toolUse["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    blockState[idx] = BlockAccumulator(kind = BlockKind.TOOL, toolCallId = callId)
                    emitChunk(StreamChunk.ToolCallStart(id = callId, toolName = name))
                } else {
                    blockState[idx] = BlockAccumulator(kind = BlockKind.UNKNOWN)
                }
            }
            "contentBlockDelta" -> {
                val idx = obj["contentBlockIndex"]?.jsonPrimitive?.intOrNull ?: 0
                val delta = obj["delta"]?.jsonObject ?: return
                val acc = blockState.getOrPut(idx) { BlockAccumulator() }
                delta["text"]?.jsonPrimitive?.contentOrNull?.let { text ->
                    if (acc.kind == BlockKind.UNKNOWN) {
                        acc.kind = BlockKind.TEXT
                        emitChunk(StreamChunk.TextStart(id = "text-$idx"))
                    }
                    emitChunk(StreamChunk.TextDelta(id = "text-$idx", text = text))
                }
                delta["reasoningContent"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull?.let { reasoning ->
                    if (acc.kind == BlockKind.UNKNOWN) {
                        acc.kind = BlockKind.REASONING
                        emitChunk(StreamChunk.ReasoningStart(id = "reason-$idx"))
                    }
                    emitChunk(StreamChunk.ReasoningDelta(id = "reason-$idx", text = reasoning))
                }
                delta["toolUse"]?.jsonObject?.get("input")?.jsonPrimitive?.contentOrNull?.let { inputDelta ->
                    val callId = acc.toolCallId ?: "tool-$idx"
                    acc.kind = BlockKind.TOOL
                    emitChunk(StreamChunk.ToolCallDelta(id = callId, inputDelta = inputDelta))
                }
            }
            "contentBlockStop" -> {
                val idx = obj["contentBlockIndex"]?.jsonPrimitive?.intOrNull ?: 0
                val acc = blockState.remove(idx) ?: return
                when (acc.kind) {
                    BlockKind.TEXT -> emitChunk(StreamChunk.TextEnd(id = "text-$idx"))
                    BlockKind.REASONING -> emitChunk(StreamChunk.ReasoningEnd(id = "reason-$idx"))
                    BlockKind.TOOL -> emitChunk(StreamChunk.ToolCallEnd(id = acc.toolCallId ?: "tool-$idx"))
                    BlockKind.UNKNOWN -> {}
                }
            }
            "messageStop" -> {
                onStopReason(obj["stopReason"]?.jsonPrimitive?.contentOrNull)
            }
            "metadata" -> {
                obj["usage"]?.jsonObject?.let { usageObj ->
                    onUsage(parseUsage(usageObj))
                }
            }
        }
    }

    internal enum class BlockKind { UNKNOWN, TEXT, REASONING, TOOL }

    internal data class BlockAccumulator(
        var kind: BlockKind = BlockKind.UNKNOWN,
        val toolCallId: String? = null,
    )

    private fun parseUsage(obj: JsonObject): TokenUsage {
        val input = obj["inputTokens"]?.jsonPrimitive?.intOrNull ?: 0
        val cacheRead = obj["cacheReadInputTokens"]?.jsonPrimitive?.intOrNull ?: 0
        val cacheWrite = obj["cacheWriteInputTokens"]?.jsonPrimitive?.intOrNull ?: 0
        val output = obj["outputTokens"]?.jsonPrimitive?.intOrNull ?: 0
        val prompt = input + cacheRead + cacheWrite
        val total = obj["totalTokens"]?.jsonPrimitive?.intOrNull ?: (prompt + output)
        return TokenUsage(
            promptTokens = prompt,
            completionTokens = output,
            cachedTokens = cacheRead,
            totalTokens = total,
        )
    }

    private fun extractErrorMessage(bodyText: String): String {
        val raw = runCatching {
            val obj = json.parseToJsonElement(bodyText).jsonObject
            obj["message"]?.jsonPrimitive?.contentOrNull ?: bodyText
        }.getOrDefault(bodyText)
        return SensitiveDataRedactor.redactText(raw)?.take(500).orEmpty()
    }
}
