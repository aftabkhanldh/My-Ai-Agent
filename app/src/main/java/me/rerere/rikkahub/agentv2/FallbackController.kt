package me.rerere.rikkahub.agentv2

enum class FallbackPolicy { ASK, AUTO_TIGHT, AUTO_NORMAL }

data class ModelRef(val provider: String, val id: String, val label: String)

enum class ProviderFailure { QUOTA, RATE_LIMIT, SERVER, NETWORK, AUTH, BAD_REQUEST }

sealed class FallbackAction {
    data class Retry(val delayMs: Long) : FallbackAction()
    data class AskUser(val candidate: ModelRef, val reason: String) : FallbackAction()
    data class Switch(val to: ModelRef, val limits: GuardLimits, val banner: String) : FallbackAction()
    data class Fail(val message: String) : FallbackAction()
}

/** UI state. The header, status chip and every new message badge read ONLY from here. */
data class ModelUiState(val active: ModelRef, val isFallback: Boolean, val reason: String? = null) {
    val headerText get() = if (isFallback) "Fallback Active: ${active.label}" else active.label
}

class FallbackController(
    private val primary: ModelRef,
    private val fallbacks: List<ModelRef>,
    private val policy: FallbackPolicy,
    private val normalLimits: GuardLimits = GuardLimits(),
    private val onState: (ModelUiState) -> Unit = {},
) {
    var state = ModelUiState(primary, false)
        private set(value) { field = value; onState(value) }
    private var attempts = 0
    private val exhausted = HashSet<String>()

    val tightLimits = normalLimits.copy(maxStepsPerTurn = 6, maxTokensPerTurn = 50_000, continueSteps = 4)

    fun classify(httpStatus: Int?, body: String = ""): ProviderFailure {
        val text = body.lowercase()
        return when {
            httpStatus == null -> ProviderFailure.NETWORK
            httpStatus == 402 || "insufficient_quota" in text || "quota" in text && httpStatus == 429 ||
                "credit balance" in text -> ProviderFailure.QUOTA
            httpStatus == 401 || httpStatus == 403 -> ProviderFailure.AUTH
            httpStatus == 429 -> ProviderFailure.RATE_LIMIT
            httpStatus >= 500 -> ProviderFailure.SERVER
            else -> ProviderFailure.BAD_REQUEST
        }
    }

    fun onFailure(failure: ProviderFailure): FallbackAction {
        when (failure) {
            // Never hide a wrong key or a malformed request behind another (paid) model.
            ProviderFailure.AUTH -> return FallbackAction.Fail("${state.active.label}: API key rejected. Check Settings.")
            ProviderFailure.BAD_REQUEST -> return FallbackAction.Fail("${state.active.label}: request rejected by provider.")
            ProviderFailure.QUOTA -> {}
            else -> if (attempts < 2) { attempts++; return FallbackAction.Retry(1500L * attempts * attempts) }
        }
        attempts = 0
        exhausted += state.active.id
        val next = fallbacks.firstOrNull { it.id !in exhausted }
            ?: return FallbackAction.Fail("All configured models failed (${failure.name}).")
        val reason = "${state.active.label} ${if (failure == ProviderFailure.QUOTA) "hit its quota" else "is unavailable"}"
        return if (policy == FallbackPolicy.ASK) FallbackAction.AskUser(next, reason) else activate(next, reason)
    }

    /** Also used when the user accepts an AskUser dialog. */
    fun activate(model: ModelRef, reason: String): FallbackAction.Switch {
        state = ModelUiState(model, model.id != primary.id, reason)
        val limits = if (policy == FallbackPolicy.AUTO_NORMAL) normalLimits else tightLimits
        return FallbackAction.Switch(model, limits, "$reason. Now running ${model.label}.")
    }

    /**
     * Call with the `model` field of every response. Gateways sometimes route elsewhere;
     * the badge must show what actually executed, not what was requested.
     */
    fun onResponseModel(reported: String?): String {
        attempts = 0
        if (reported.isNullOrBlank() || reported.equals(state.active.id, true) || reported.startsWith(state.active.id))
            return state.active.label
        state = ModelUiState(ModelRef(state.active.provider, reported, reported), true, "Provider served $reported")
        return reported
    }

    fun userSelected(model: ModelRef) { exhausted.clear(); attempts = 0; state = ModelUiState(model, false) }
}
