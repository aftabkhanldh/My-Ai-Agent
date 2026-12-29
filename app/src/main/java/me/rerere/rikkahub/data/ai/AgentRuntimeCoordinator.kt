package me.rerere.rikkahub.data.ai

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ModelCostCalculator
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.util.HttpException
import me.rerere.rikkahub.agentv2.ArgsOutcome
import me.rerere.rikkahub.agentv2.CallRef
import me.rerere.rikkahub.agentv2.ContextHygiene
import me.rerere.rikkahub.agentv2.Effect
import me.rerere.rikkahub.agentv2.FallbackAction
import me.rerere.rikkahub.agentv2.FallbackController
import me.rerere.rikkahub.agentv2.FallbackPolicy
import me.rerere.rikkahub.agentv2.GuardLimits
import me.rerere.rikkahub.agentv2.HygieneConfig
import me.rerere.rikkahub.agentv2.LoopGuard
import me.rerere.rikkahub.agentv2.ModelRef
import me.rerere.rikkahub.agentv2.ModelUiState
import me.rerere.rikkahub.agentv2.Msg
import me.rerere.rikkahub.agentv2.ProviderSanitizer
import me.rerere.rikkahub.agentv2.RegisteredTool
import me.rerere.rikkahub.agentv2.Role
import me.rerere.rikkahub.agentv2.SchemaRetryTracker
import me.rerere.rikkahub.agentv2.ToolArgsRepair
import me.rerere.rikkahub.agentv2.ToolRegistryLoader
import me.rerere.rikkahub.agentv2.Verdict
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.db.dao.AgentStateDAO
import me.rerere.rikkahub.data.db.entity.StateBlockEntity
import me.rerere.rikkahub.data.model.Conversation
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.uuid.Uuid

private const val TAG = "AgentRuntimeCoord"
private const val QUOTA_COOLDOWN_MS = 15L * 60L * 1000L

data class FallbackAskPrompt(
    val primaryLabel: String,
    val candidateLabel: String,
    val candidateModelId: String,
    val reason: String,
    private val decision: CompletableDeferred<Boolean>,
) {
    fun respond(approved: Boolean) {
        if (!decision.isCompleted) decision.complete(approved)
    }
}

class AgentSessionRuntime(
    val conversationId: Uuid,
    initialLimits: GuardLimits,
    primaryModel: ModelRef,
) {
    val guard = LoopGuard(initialLimits)
    val schemaRetries = SchemaRetryTracker(maxRetries = 2)
    val loadedGroups: MutableSet<String> = Collections.synchronizedSet(linkedSetOf("core", "github_read"))

    private val _modelUiState = MutableStateFlow(ModelUiState(primaryModel, isFallback = false))
    val modelUiState: StateFlow<ModelUiState> = _modelUiState.asStateFlow()

    private val _pendingFallbackPrompt = MutableStateFlow<FallbackAskPrompt?>(null)
    val pendingFallbackPrompt: StateFlow<FallbackAskPrompt?> = _pendingFallbackPrompt.asStateFlow()

    private val _pausedReason = MutableStateFlow<String?>(null)
    val pausedReason: StateFlow<String?> = _pausedReason.asStateFlow()

    private val _compactionNotice = MutableStateFlow<String?>(null)
    val compactionNotice: StateFlow<String?> = _compactionNotice.asStateFlow()

    private val _costUnknown = MutableStateFlow(false)
    val costUnknown: StateFlow<Boolean> = _costUnknown.asStateFlow()

    private val _errorChip = MutableStateFlow<String?>(null)
    val errorChip: StateFlow<String?> = _errorChip.asStateFlow()

    @Volatile
    var fallbackController: FallbackController? = null

    @Volatile
    var activeModel: Model? = null

    @Volatile
    var activeProviderSetting: ProviderSetting? = null

    @Volatile
    var screenTaintedThisTurn: Boolean = false
    var screenReadApprovedThisSession: Boolean = false

    @Volatile
    var currentTurnNumber: Int = 1

    @Volatile
    var latestHistory: List<Msg> = emptyList()

    val lastQuotaFailAtMs = ConcurrentHashMap<String, Long>()

    fun updateModelUi(state: ModelUiState) {
        _modelUiState.value = state
    }

    fun setPendingPrompt(prompt: FallbackAskPrompt?) {
        _pendingFallbackPrompt.value = prompt
    }

    fun setPausedReason(reason: String?) {
        _pausedReason.value = reason
    }

    fun setCompactionNotice(notice: String?) {
        _compactionNotice.value = notice
    }

    fun setCostUnknown(unknown: Boolean) {
        _costUnknown.value = unknown
    }

    fun setErrorChip(msg: String?) {
        _errorChip.value = msg
    }

    fun resumeAfterPause() {
        guard.resume()
        _pausedReason.value = null
        _errorChip.value = null
    }

    fun startNewTurn(settings: Settings, primary: ModelRef) {
        val limits = AgentRuntimeCoordinator.limitsFrom(settings)
        guard.startTurn(limits)
        schemaRetries.reset()
        screenTaintedThisTurn = false
        _pausedReason.value = null
        _errorChip.value = null
        val cooldownActive = lastQuotaFailAtMs[primary.id]?.let {
            System.currentTimeMillis() - it < QUOTA_COOLDOWN_MS
        } == true
        if (!cooldownActive) {
            _modelUiState.value = ModelUiState(primary, isFallback = false)
        }
    }
}

private object Collections {
    fun <T> synchronizedSet(backing: MutableSet<T>): MutableSet<T> =
        java.util.Collections.synchronizedSet(backing)
}

/**
 * Coordinates RUAK AGENT V2 reliability controls around the existing `:ai` AgentLoop:
 * - Registry loading from assets/02_COMPLETE_TOOL_SCHEMAS.json
 * - ToolArgsRepair + ProviderSanitizer + LoopGuard + untrusted-screen escalation
 * - ContextHygiene (Layer 1 cap, Layer 2 collapse, Layer 3 compaction into state_blocks)
 * - FallbackController with ASK dialog, tight limits, 15-min quota cooldown, honest ModelUiState
 * - Fallback XML/tag tool-call extraction and "Preparing tool..." streaming guard
 */
class AgentRuntimeCoordinator(
    private val context: Context,
    private val providerManager: ProviderManager,
    private val agentStateDao: AgentStateDAO,
) {
    private val runtimes = ConcurrentHashMap<Uuid, AgentSessionRuntime>()

    @Volatile
    private var cachedRegistry: Map<String, RegisteredTool>? = null

    fun registry(): Map<String, RegisteredTool> {
        cachedRegistry?.let { return it }
        synchronized(this) {
            cachedRegistry?.let { return it }
            val loaded = runCatching {
                context.assets.open("02_COMPLETE_TOOL_SCHEMAS.json").bufferedReader().use { it.readText() }
                    .let { ToolRegistryLoader.load(it) }
            }.onFailure {
                Log.w(TAG, "Failed to load 02_COMPLETE_TOOL_SCHEMAS.json from assets", it)
            }.getOrDefault(emptyMap())
            cachedRegistry = loaded
            return loaded
        }
    }

    fun getOrCreate(
        conversationId: Uuid,
        settings: Settings,
        model: Model,
        providerName: String,
    ): AgentSessionRuntime {
        val ref = ModelRef(providerName, model.modelId, model.displayName.ifBlank { model.modelId })
        return runtimes.getOrPut(conversationId) {
            AgentSessionRuntime(conversationId, limitsFrom(settings), ref)
        }.also {
            it.activeModel = model
        }
    }

    fun peek(conversationId: Uuid): AgentSessionRuntime? = runtimes[conversationId]

    fun clear(conversationId: Uuid) {
        runtimes.remove(conversationId)
    }

    fun hygieneConfigFrom(settings: Settings): HygieneConfig = HygieneConfig(
        compactThresholdTokens = settings.agentCompactThresholdTokens,
    )

    fun estimateCostUsd(usage: TokenUsage?, model: Model, settings: Settings): Double? {
        if (usage == null) return null
        val custom = settings.agentV2Config.modelPrices.firstOrNull { entry ->
            entry.modelPattern.isNotBlank() &&
                model.modelId.contains(entry.modelPattern, ignoreCase = true)
        }
        if (custom != null) {
            val uncached = (usage.promptTokens - usage.cachedTokens).coerceAtLeast(0).toDouble()
            val cached = usage.cachedTokens.coerceAtLeast(0).toDouble()
            val output = usage.completionTokens.coerceAtLeast(0).toDouble()
            return (uncached * custom.inputPerMillionUsd +
                cached * custom.cachedInputPerMillionUsd +
                output * custom.outputPerMillionUsd) / 1_000_000.0
        }
        val provider = model.findProvider(settings.providers)
        val hint = provider?.let { ModelCostCalculator.providerHint(it) }
        return ModelCostCalculator.estimate(usage, model, hint)?.usd
    }

    /**
     * Synthesizes "INTERRUPTED" outputs for unmatched pending tool calls left in Room after crash/kill.
     * Preserves the OpenAI protocol pairing invariant.
     */
    fun synthesizeInterruptedToolResults(conversation: Conversation): Conversation {
        val updatedNodes = conversation.messageNodes.map { node ->
            var changed = false
            val updatedMessages = node.messages.map { msg ->
                if (msg.role != MessageRole.ASSISTANT) return@map msg
                val newParts = msg.parts.map { part ->
                    if (part is UIMessagePart.Tool && !part.isExecuted && !part.isPending && !part.canResumeExecution) {
                        changed = true
                        part.copy(output = listOf(UIMessagePart.Text("INTERRUPTED")))
                    } else {
                        part
                    }
                }
                if (newParts !== msg.parts) msg.copy(parts = newParts) else msg
            }
            if (changed) node.copy(messages = updatedMessages) else node
        }
        return if (updatedNodes != conversation.messageNodes) conversation.copy(messageNodes = updatedNodes) else conversation
    }

    /** Wraps every active tool with ToolArgsRepair, ProviderSanitizer, LoopGuard, capToolOutput & taint checks. */
    fun wrapTools(
        runtime: AgentSessionRuntime,
        tools: List<Tool>,
        settings: Settings,
    ): List<Tool> {
        val schemas = registry()
        val hygiene = hygieneConfigFrom(settings)
        return tools.map { tool ->
            val reg = schemas[tool.name]
            val originalNeedsApproval = tool.needsApproval
            val originalExecute = tool.execute
            tool.copy(
                needsApproval = { input ->
                    val effect = LoopGuard.effectOf(tool.name, jsonElementToMap(input))
                    if (runtime.screenTaintedThisTurn && effect != Effect.READ && effect != Effect.NEUTRAL) {
                        true
                    } else {
                        originalNeedsApproval(input)
                    }
                },
                execute = execute@{ input ->
                    val rawJson = if (input is JsonPrimitive && input.isString) input.content else input.toString()
                    val repairedMap: Map<String, Any?> = if (reg != null) {
                        when (val outcome = ToolArgsRepair.repair(reg.spec, rawJson)) {
                            is ArgsOutcome.Invalid -> {
                                val canRetry = runtime.schemaRetries.registerFailure(tool.name)
                                if (!canRetry) {
                                    runtime.setErrorChip("${tool.name}: invalid args 3 times")
                                    runtime.setPausedReason("${tool.name} failed argument validation 3 times.")
                                    return@execute listOf(UIMessagePart.Text("PAUSED: ${outcome.modelMessage}"))
                                }
                                return@execute listOf(UIMessagePart.Text(outcome.modelMessage))
                            }
                            is ArgsOutcome.Ok -> {
                                runtime.schemaRetries.registerSuccess(tool.name)
                                outcome.args
                            }
                        }
                    } else {
                        jsonElementToMap(input)
                    }

                    val cleanedArgs = try {
                        ProviderSanitizer.cleanArgs(repairedMap)
                    } catch (e: ProviderSanitizer.UnsafePath) {
                        return@execute listOf(UIMessagePart.Text("ERROR: unsafe path (${e.message}). Use a relative path inside the repo/workspace."))
                    }

                    val verbatim = ContextHygiene.verbatimSteps(runtime.latestHistory, runtime.currentTurnNumber, hygiene)
                    val verdict = runtime.guard.beforeCall(tool.name, cleanedArgs) { step -> step in verbatim }
                    when (verdict) {
                        is Verdict.Skip -> {
                            return@execute listOf(UIMessagePart.Text(verdict.message))
                        }
                        is Verdict.Pause -> {
                            runtime.setPausedReason(verdict.reason)
                            return@execute listOf(UIMessagePart.Text("PAUSED: ${verdict.reason}"))
                        }
                        is Verdict.Run -> {
                            if (tool.name == "device_get_screen") {
                                runtime.screenTaintedThisTurn = true
                            }
                            val cap = reg?.maxOutputChars ?: hygiene.toolOutputCapChars
                            val resultParts = try {
                                val element = mapToJsonElement(cleanedArgs)
                                originalExecute(element)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (t: Throwable) {
                                runtime.guard.afterCall(tool.name, cleanedArgs, success = false)
                                val err = "ERROR: ${t.message ?: t.javaClass.simpleName}. Check arguments or try an alternative."
                                return@execute listOf(UIMessagePart.Text(err))
                            }
                            val textOutput = resultParts.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
                            val success = !textOutput.trimStart().startsWith("ERROR:") &&
                                !textOutput.trimStart().startsWith("SCHEMA_ERROR")
                            runtime.guard.afterCall(tool.name, cleanedArgs, success = success)

                            val nonText = resultParts.filterNot { it is UIMessagePart.Text }
                            val capped = ContextHygiene.capToolOutput(textOutput, cap)
                            val finalText = if (verdict.directive != null) "$capped\n\n${verdict.directive}" else capped
                            listOf(UIMessagePart.Text(finalText)) + nonText
                        }
                    }
                },
            )
        }
    }

    /** Applies ContextHygiene Layer 2 (age/intra-turn collapse) to messages before sending to the model. */
    fun applyHygieneToMessages(
        runtime: AgentSessionRuntime,
        messages: List<UIMessage>,
        settings: Settings,
    ): List<UIMessage> {
        val hygiene = hygieneConfigFrom(settings)
        val turns = toCoreMsgs(messages)
        val currentTurn = turns.maxOfOrNull { it.turn } ?: 1
        runtime.currentTurnNumber = currentTurn
        runtime.latestHistory = turns
        val collapsed = ContextHygiene.buildPayload(turns, currentTurn, hygiene)

        // Map collapsed tool output text back onto UIMessage copies without mutating Room history.
        val collapsedByCallId = collapsed
            .filter { it.role == Role.TOOL && it.toolCallId != null }
            .associate { it.toolCallId!! to it.content }
        val collapsedArgsByCallId = collapsed
            .flatMap { it.toolCalls }
            .associate { it.id to it.arguments }

        return messages.map { msg ->
            if (msg.role != MessageRole.ASSISTANT) return@map msg
            val newParts = msg.parts.map { part ->
                if (part is UIMessagePart.Tool && part.isExecuted) {
                    val shrunkOutput = collapsedByCallId[part.toolCallId]
                    val shrunkArgs = collapsedArgsByCallId[part.toolCallId]
                    val originalText = part.output.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
                    val updatedOut = if (shrunkOutput != null && shrunkOutput != originalText) {
                        listOf(UIMessagePart.Text(shrunkOutput))
                    } else {
                        part.output
                    }
                    val updatedInput = if (shrunkArgs != null && shrunkArgs.length < part.input.length) {
                        shrunkArgs
                    } else {
                        part.input
                    }
                    if (updatedOut !== part.output || updatedInput != part.input) {
                        part.copy(input = updatedInput, output = updatedOut)
                    } else {
                        part
                    }
                } else {
                    part
                }
            }
            if (newParts != msg.parts) msg.copy(parts = newParts) else msg
        }
    }

    /** Runs Layer 3 compaction using the cheapest configured model, falling back to localStateBlock. */
    suspend fun compactNow(
        runtime: AgentSessionRuntime,
        settings: Settings,
        history: List<UIMessage>,
        force: Boolean = true,
    ): String? {
        val hygiene = hygieneConfigFrom(settings)
        val coreHistory = toCoreMsgs(history)
        val currentTurn = coreHistory.maxOfOrNull { it.turn } ?: 1
        val plan = ContextHygiene.planCompaction(coreHistory, currentTurn, hygiene, force = force) ?: return null
        val beforeTokens = ContextHygiene.estimateTokens(coreHistory)

        val stateBlock = runCatching {
            val summarizer = pickCheapestModel(settings)
            val providerSetting = summarizer?.findProvider(settings.providers)
            if (summarizer != null && providerSetting != null) {
                val transcript = plan.toSummarise.joinToString("\n") { "${it.role}: ${it.content.take(1000)}" }
                val provider = providerManager.getProviderByType(providerSetting)
                val res = provider.generateText(
                    providerSetting = providerSetting,
                    messages = listOf(UIMessage.user("${ContextHygiene.COMPACTION_PROMPT}\n\n$transcript")),
                    params = TextGenerationParams(
                        model = summarizer,
                        maxTokens = 600,
                        tools = emptyList(),
                        sessionId = runtime.conversationId.toString(),
                    ),
                )
                res.message.toText().trim().takeIf { it.isNotBlank() } ?: ContextHygiene.localStateBlock(plan.toSummarise)
            } else {
                ContextHygiene.localStateBlock(plan.toSummarise)
            }
        }.getOrElse {
            ContextHygiene.localStateBlock(plan.toSummarise)
        }

        val cutTurn = (currentTurn - hygiene.compactKeepTurns + 1).coerceAtLeast(1)
        runCatching {
            agentStateDao.putStateBlock(
                StateBlockEntity(
                    sessionId = runtime.conversationId.toString(),
                    upToTurn = cutTurn,
                    content = stateBlock,
                    createdAt = System.currentTimeMillis(),
                )
            )
        }
        val compacted = ContextHygiene.applyCompaction(plan, stateBlock, currentTurn)
        val afterTokens = ContextHygiene.estimateTokens(compacted)
        val notice = "Compacted: ${beforeTokens / 1000}K -> ${afterTokens / 1000}K"
        runtime.setCompactionNotice(notice)
        return stateBlock
    }

    suspend fun scratchpadKeys(conversationId: Uuid): List<String> =
        runCatching { agentStateDao.listScratchpadKeys(conversationId.toString()) }.getOrDefault(emptyList())

    suspend fun latestStateBlock(conversationId: Uuid): StateBlockEntity? =
        runCatching { agentStateDao.getLatestStateBlock(conversationId.toString()) }.getOrNull()

    /** Wraps the Provider passed to AgentLoop with honest fallback, usage caps, length retry & fallback XML extractor. */
    fun wrapProvider(
        baseProvider: Provider<ProviderSetting>,
        runtime: AgentSessionRuntime,
        settings: Settings,
        primaryModel: Model,
        primaryProviderSetting: ProviderSetting,
        knownToolNames: Set<String>,
        onActualModel: (modelId: String, isFallback: Boolean) -> Unit,
    ): Provider<ProviderSetting> {
        val allModels = buildList {
            settings.providers.forEach { p -> p.models.forEach { m -> add(p to m) } }
        }
        val fallbackPairs = settings.agentV2Config.fallbackModelIds.mapNotNull { fid ->
            allModels.firstOrNull { (_, m) -> m.id.toString() == fid || m.modelId == fid }
        }.filter { (_, m) -> m.id != primaryModel.id }

        val primaryRef = ModelRef(primaryProviderSetting.name, primaryModel.modelId, primaryModel.displayName.ifBlank { primaryModel.modelId })
        val fallbackRefs = fallbackPairs.map { (p, m) -> ModelRef(p.name, m.modelId, m.displayName.ifBlank { m.modelId }) }
        val policy = runCatching { FallbackPolicy.valueOf(settings.agentFallbackPolicy) }.getOrDefault(FallbackPolicy.ASK)
        val normalLimits = limitsFrom(settings)
        val controller = FallbackController(
            primary = primaryRef,
            fallbacks = fallbackRefs,
            policy = policy,
            normalLimits = normalLimits,
            onState = { state -> runtime.updateModelUi(state) },
        )
        runtime.fallbackController = controller
        runtime.activeModel = primaryModel
        runtime.activeProviderSetting = primaryProviderSetting

        // If primary hit quota within the last 15 minutes and a fallback is configured, start on fallback transparently.
        val quotaFailedRecently = runtime.lastQuotaFailAtMs[primaryRef.id]?.let {
            System.currentTimeMillis() - it < QUOTA_COOLDOWN_MS
        } == true
        if (quotaFailedRecently && fallbackPairs.isNotEmpty()) {
            val (fbProv, fbModel) = fallbackPairs.first()
            controller.activate(fallbackRefs.first(), "Primary hit quota recently")
            runtime.activeModel = fbModel
            runtime.activeProviderSetting = fbProv
        } else {
            runtime.updateModelUi(controller.state)
        }

        fun resolvePair(ref: ModelRef): Pair<ProviderSetting, Model>? =
            if (ref.id == primaryRef.id) primaryProviderSetting to primaryModel
            else allModels.firstOrNull { (_, m) -> m.modelId == ref.id }

        return object : Provider<ProviderSetting> {
            override suspend fun listModels(providerSetting: ProviderSetting): List<Model> =
                baseProvider.listModels(providerSetting)

            override suspend fun generateText(
                providerSetting: ProviderSetting,
                messages: List<UIMessage>,
                params: TextGenerationParams,
            ): TextGenerationResult {
                var currentSetting = runtime.activeProviderSetting ?: providerSetting
                var currentModel = runtime.activeModel ?: params.model
                var currentParams = params.copy(model = currentModel)
                var raisedTokensOnce = false

                while (true) {
                    val activeProvider = if (currentSetting.id == primaryProviderSetting.id) {
                        baseProvider
                    } else {
                        providerManager.getProviderByType(currentSetting)
                    }
                    try {
                        val result = activeProvider.generateText(currentSetting, messages, currentParams)
                        val reported = result.model.takeIf { it.isNotBlank() }
                        controller.onResponseModel(reported)
                        onActualModel(controller.state.active.id, controller.state.isFallback)
                        val cost = estimateCostUsd(result.usage, currentModel, settings)
                        runtime.setCostUnknown(cost == null && result.usage != null)
                        val totalTok = result.usage?.let { (it.promptTokens + it.completionTokens).toLong() } ?: 0L
                        runtime.guard.addUsage(totalTok, cost ?: 0.0)?.let { pause ->
                            runtime.setPausedReason(pause.reason)
                        }
                        if (result.finishReason == "length" && !raisedTokensOnce) {
                            raisedTokensOnce = true
                            val bumped = ((currentParams.maxTokens ?: 4096) * 2).coerceAtMost(16384)
                            currentParams = currentParams.copy(maxTokens = bumped)
                            continue
                        }
                        val hasNativeTools = result.message.getTools().isNotEmpty()
                        if (!hasNativeTools && knownToolNames.isNotEmpty()) {
                            val extracted = ProviderSanitizer.extract(result.message.toText(), knownToolNames)
                            if (extracted.calls.isNotEmpty()) {
                                val syntheticTools = extracted.calls.map { call ->
                                    UIMessagePart.Tool(
                                        toolCallId = "call_${UUID.randomUUID().toString().take(12)}",
                                        toolName = call.name,
                                        input = call.rawArguments,
                                        output = emptyList(),
                                    )
                                }
                                val parts = buildList {
                                    if (extracted.visibleText.isNotBlank()) add(UIMessagePart.Text(extracted.visibleText))
                                    addAll(syntheticTools)
                                }
                                return result.copy(message = result.message.copy(parts = parts))
                            }
                            if (extracted.problem != null && runtime.schemaRetries.registerFailure("__format__")) {
                                return result.copy(
                                    message = result.message.copy(parts = listOf(UIMessagePart.Text(extracted.problem)))
                                )
                            }
                        }
                        return result
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        val action = handleFailure(controller, runtime, t, primaryRef)
                        when (action) {
                            is FallbackAction.Retry -> delay(action.delayMs)
                            is FallbackAction.Fail -> throw IllegalStateException(action.message, t)
                            is FallbackAction.Switch -> {
                                val next = resolvePair(action.to) ?: throw t
                                currentSetting = next.first
                                currentModel = next.second
                                runtime.activeProviderSetting = currentSetting
                                runtime.activeModel = currentModel
                                runtime.guard.startTurn(action.limits)
                                currentParams = currentParams.copy(model = currentModel)
                            }
                            is FallbackAction.AskUser -> {
                                val approved = askUserFallback(runtime, controller.state.active.label, action)
                                if (!approved) throw IllegalStateException("Stopped: ${action.reason}", t)
                                val sw = controller.activate(action.candidate, action.reason)
                                val next = resolvePair(sw.to) ?: throw t
                                currentSetting = next.first
                                currentModel = next.second
                                runtime.activeProviderSetting = currentSetting
                                runtime.activeModel = currentModel
                                runtime.guard.startTurn(sw.limits)
                                currentParams = currentParams.copy(model = currentModel)
                            }
                        }
                    }
                }
            }

            override suspend fun streamText(
                providerSetting: ProviderSetting,
                messages: List<UIMessage>,
                params: TextGenerationParams,
            ): Flow<StreamChunk> = flow {
                var currentSetting = runtime.activeProviderSetting ?: providerSetting
                var currentModel = runtime.activeModel ?: params.model
                var currentParams = params.copy(model = currentModel)
                var raisedTokensOnce = false

                while (true) {
                    val activeProvider = if (currentSetting.id == primaryProviderSetting.id) {
                        baseProvider
                    } else {
                        providerManager.getProviderByType(currentSetting)
                    }
                    var emittedAny = false
                    var sawNativeTool = false
                    var textBuffer = StringBuilder()
                    var maskingToolMarkup = false
                    var finishChunk: StreamChunk.Finish? = null
                    var lastUsage: TokenUsage? = null
                    var activeTextId = "text_0"

                    try {
                        activeProvider.streamText(currentSetting, messages, currentParams).collect { chunk ->
                            when (chunk) {
                                is StreamChunk.TextStart -> {
                                    activeTextId = chunk.id
                                    emittedAny = true
                                    emit(chunk)
                                }
                                is StreamChunk.TextDelta -> {
                                    emittedAny = true
                                    textBuffer.append(chunk.text)
                                    val acc = textBuffer.toString()
                                    if (!sawNativeTool && containsToolMarkupPrefix(acc)) {
                                        if (!maskingToolMarkup) {
                                            maskingToolMarkup = true
                                            emit(StreamChunk.TextDelta(chunk.id, "\nPreparing tool..."))
                                        }
                                    } else {
                                        emit(chunk)
                                    }
                                }
                                is StreamChunk.ToolCallStart, is StreamChunk.ToolCallDelta -> {
                                    sawNativeTool = true
                                    emittedAny = true
                                    emit(chunk)
                                }
                                is StreamChunk.Usage -> {
                                    lastUsage = chunk.usage
                                    emit(chunk)
                                }
                                is StreamChunk.Finish -> {
                                    finishChunk = chunk
                                    controller.onResponseModel(chunk.model)
                                    onActualModel(controller.state.active.id, controller.state.isFallback)
                                }
                                else -> emit(chunk)
                            }
                        }

                        val cost = estimateCostUsd(lastUsage, currentModel, settings)
                        runtime.setCostUnknown(cost == null && lastUsage != null)
                        val totalTok = lastUsage?.let { (it.promptTokens + it.completionTokens).toLong() } ?: 0L
                        runtime.guard.addUsage(totalTok, cost ?: 0.0)?.let { pause ->
                            runtime.setPausedReason(pause.reason)
                        }

                        if (finishChunk?.finishReason == "length" && !sawNativeTool && !raisedTokensOnce && !emittedAny) {
                            raisedTokensOnce = true
                            currentParams = currentParams.copy(maxTokens = ((currentParams.maxTokens ?: 4096) * 2).coerceAtMost(16384))
                            continue
                        }

                        // Fallback XML/tag tool extraction only when API emitted zero native tool_calls.
                        if (!sawNativeTool && knownToolNames.isNotEmpty() && textBuffer.isNotEmpty()) {
                            val extracted = ProviderSanitizer.extract(textBuffer.toString(), knownToolNames)
                            if (extracted.calls.isNotEmpty()) {
                                extracted.calls.forEach { call ->
                                    val callId = "call_${UUID.randomUUID().toString().take(12)}"
                                    emit(StreamChunk.ToolCallStart(callId, call.name))
                                    emit(StreamChunk.ToolCallDelta(callId, inputDelta = call.rawArguments))
                                    emit(StreamChunk.ToolCallEnd(callId))
                                }
                            } else if (extracted.problem != null && runtime.schemaRetries.registerFailure("__format__")) {
                                emit(StreamChunk.TextDelta(activeTextId, "\n${extracted.problem}"))
                            }
                        }
                        finishChunk?.let { emit(it) }
                        return@flow
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        // Do not replay mid-stream failures after tool calls or text already committed.
                        if (emittedAny && sawNativeTool) throw t
                        val action = handleFailure(controller, runtime, t, primaryRef)
                        when (action) {
                            is FallbackAction.Retry -> delay(action.delayMs)
                            is FallbackAction.Fail -> throw IllegalStateException(action.message, t)
                            is FallbackAction.Switch -> {
                                val next = resolvePair(action.to) ?: throw t
                                currentSetting = next.first
                                currentModel = next.second
                                runtime.activeProviderSetting = currentSetting
                                runtime.activeModel = currentModel
                                runtime.guard.startTurn(action.limits)
                                currentParams = currentParams.copy(model = currentModel)
                            }
                            is FallbackAction.AskUser -> {
                                val approved = askUserFallback(runtime, controller.state.active.label, action)
                                if (!approved) throw IllegalStateException("Stopped: ${action.reason}", t)
                                val sw = controller.activate(action.candidate, action.reason)
                                val next = resolvePair(sw.to) ?: throw t
                                currentSetting = next.first
                                currentModel = next.second
                                runtime.activeProviderSetting = currentSetting
                                runtime.activeModel = currentModel
                                runtime.guard.startTurn(sw.limits)
                                currentParams = currentParams.copy(model = currentModel)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun handleFailure(
        controller: FallbackController,
        runtime: AgentSessionRuntime,
        throwable: Throwable,
        primaryRef: ModelRef,
    ): FallbackAction {
        val status = (throwable as? HttpException)?.statusCode
            ?: Regex("HTTP\\s+(\\d{3})").find(throwable.message.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
        val failure = controller.classify(status, throwable.message.orEmpty())
        if (failure == me.rerere.rikkahub.agentv2.ProviderFailure.QUOTA &&
            controller.state.active.id == primaryRef.id
        ) {
            runtime.lastQuotaFailAtMs[primaryRef.id] = System.currentTimeMillis()
        }
        return controller.onFailure(failure)
    }

    private suspend fun askUserFallback(
        runtime: AgentSessionRuntime,
        primaryLabel: String,
        action: FallbackAction.AskUser,
    ): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        runtime.setPendingPrompt(
            FallbackAskPrompt(
                primaryLabel = primaryLabel,
                candidateLabel = action.candidate.label,
                candidateModelId = action.candidate.id,
                reason = action.reason,
                decision = deferred,
            )
        )
        return try {
            deferred.await()
        } finally {
            runtime.setPendingPrompt(null)
        }
    }

    private fun pickCheapestModel(settings: Settings): Model? {
        val fast = settings.providers.flatMap { it.models }.firstOrNull { it.id == settings.fastModelId }
        if (fast != null) return fast
        return settings.providers.flatMap { it.models }.firstOrNull()
    }

    companion object {
        fun limitsFrom(settings: Settings): GuardLimits = GuardLimits(
            maxStepsPerTurn = settings.agentMaxSteps.coerceIn(5, 40),
            maxReadOnlyStreak = settings.agentMaxReadStreak.coerceIn(2, 20),
            maxTokensPerTurn = settings.agentMaxTokensPerTurn.toLong(),
            maxCostUsdPerTurn = settings.agentMaxCostPerTurnUsd.toDouble(),
            continueSteps = 8,
        )

        private fun containsToolMarkupPrefix(text: String): Boolean =
            text.contains("<tool_call") || text.contains("<function=") || text.contains("<invoke ")

        fun toCoreMsgs(messages: List<UIMessage>): List<Msg> {
            val out = mutableListOf<Msg>()
            var turn = 0
            var step = 0
            for (msg in messages) {
                when (msg.role) {
                    MessageRole.SYSTEM -> out += Msg(Role.SYSTEM, msg.toText(), turn)
                    MessageRole.USER -> {
                        turn++
                        out += Msg(Role.USER, msg.toText(), turn)
                    }
                    MessageRole.ASSISTANT -> {
                        val tools = msg.getTools()
                        val calls = tools.map { CallRef(it.toolCallId, it.toolName, it.input) }
                        out += Msg(Role.ASSISTANT, msg.toText(), turn, toolCalls = calls)
                        for (t in tools) {
                            if (t.isExecuted) {
                                step++
                                val text = t.output.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
                                out += Msg(Role.TOOL, text, turn, toolCallId = t.toolCallId, toolName = t.toolName, step = step)
                            }
                        }
                    }
                    MessageRole.TOOL -> {
                        // Legacy tool role messages (if any)
                        out += Msg(Role.TOOL, msg.toText(), turn)
                    }
                }
            }
            return out
        }

        fun jsonElementToMap(element: JsonElement): Map<String, Any?> = when (element) {
            is JsonObject -> element.entries.associate { (k, v) -> k to jsonElementToAny(v) }
            else -> emptyMap()
        }

        private fun jsonElementToAny(element: JsonElement): Any? = when (element) {
            is JsonNull -> null
            is JsonPrimitive -> when {
                element.isString -> element.content
                element.content == "true" -> true
                element.content == "false" -> false
                element.content.toLongOrNull() != null -> element.content.toLong()
                element.content.toDoubleOrNull() != null -> element.content.toDouble()
                else -> element.content
            }
            is JsonArray -> element.map { jsonElementToAny(it) }
            is JsonObject -> element.entries.associate { (k, v) -> k to jsonElementToAny(v) }
        }

        fun mapToJsonElement(value: Any?): JsonElement = when (value) {
            null -> JsonNull
            is JsonElement -> value
            is Boolean -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            is String -> JsonPrimitive(value)
            is List<*> -> JsonArray(value.map { mapToJsonElement(it) })
            is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k.toString() to mapToJsonElement(v) })
            else -> JsonPrimitive(value.toString())
        }
    }
}
