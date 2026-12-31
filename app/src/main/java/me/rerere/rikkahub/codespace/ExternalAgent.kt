package me.rerere.rikkahub.codespace

import android.content.Context
import me.rerere.rikkahub.utils.SecretCipher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Who answers in the chat screen: the built-in agent, or a CLI agent inside the paired Codespace. */
enum class ChatAgent(val label: String, val shortLabel: String) {
    RUAK("RUAK AGENT", "RUAK"),
    ANTIGRAVITY("Antigravity", "AGY"),
    CLAUDE_CODE("Claude Code", "Claude"),
    CODEX("Codex", "Codex"),
}

data class ChatAgentSelection(val agent: ChatAgent = ChatAgent.RUAK, val autoRun: Boolean = false)

object ChatAgentStore {
    private val state = MutableStateFlow(ChatAgentSelection())
    private var loaded = false

    private fun prefs(context: Context) = context.getSharedPreferences("chat_agent", Context.MODE_PRIVATE)

    @Synchronized
    fun selection(context: Context): StateFlow<ChatAgentSelection> {
        if (!loaded) {
            val stored = prefs(context)
            state.value = ChatAgentSelection(
                agent = ChatAgent.entries.firstOrNull { it.name == stored.getString("agent", null) }
                    ?: ChatAgent.RUAK,
                autoRun = stored.getBoolean("auto_run", false),
            )
            loaded = true
        }
        return state.asStateFlow()
    }

    fun select(context: Context, selection: ChatAgentSelection) {
        prefs(context).edit()
            .putString("agent", selection.agent.name)
            .putBoolean("auto_run", selection.autoRun)
            .apply()
        state.value = selection
    }

    fun apiConfig(context: Context, agent: ChatAgent): AgentApiConfig {
        val stored = prefs(context)
        return AgentApiConfig(
            baseUrl = stored.getString("api_url:${agent.name}", "").orEmpty(),
            apiKey = SecretCipher.decryptOrNull(stored.getString("api_key:${agent.name}", "").orEmpty()).orEmpty(),
            model = stored.getString("api_model:${agent.name}", "").orEmpty(),
            region = stored.getString("api_region:${agent.name}", "").orEmpty(),
        )
    }

    fun saveApiConfig(context: Context, agent: ChatAgent, config: AgentApiConfig) {
        prefs(context).edit()
            .putString("api_url:${agent.name}", config.baseUrl)
            .putString("api_key:${agent.name}", SecretCipher.encrypt(config.apiKey))
            .putString("api_model:${agent.name}", config.model)
            .putString("api_region:${agent.name}", config.region)
            .apply()
    }

    fun sessionId(context: Context, conversationId: String, agent: ChatAgent): String? =
        prefs(context).getString("session:$conversationId:${agent.name}", null)

    fun saveSessionId(context: Context, conversationId: String, agent: ChatAgent, id: String) {
        prefs(context).edit().putString("session:$conversationId:${agent.name}", id).apply()
    }
}

/**
 * Optional third-party API for one agent. The key is stored encrypted with the Android Keystore.
 * A non-blank [region] means AWS Bedrock, where [apiKey] is the Bedrock API key and there is no base URL.
 */
data class AgentApiConfig(
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
    val region: String = "",
) {
    val bedrock: Boolean get() = region.isNotBlank()
    val enabled: Boolean get() = apiKey.isNotBlank() && (baseUrl.isNotBlank() || bedrock)
}

private val SAFE_URL = Regex("https://[A-Za-z0-9._~:/-]+")
private val SAFE_MODEL = Regex("[A-Za-z0-9._:/-]*")
private val SAFE_REGION = Regex("[a-z]{2}(-gov)?-[a-z]+-[0-9]")

internal fun validateApiConfig(config: AgentApiConfig): String? = when {
    config.bedrock && !SAFE_REGION.matches(config.region) -> "Invalid AWS region (e.g. us-east-1)"
    !config.bedrock && !SAFE_URL.matches(config.baseUrl) -> "Base URL must start with https://"
    config.apiKey.isBlank() -> "API key is empty"
    !SAFE_MODEL.matches(config.model) -> "Model name contains invalid characters"
    else -> null
}

data class AgentReply(val text: String, val sessionId: String?)

private val SAFE_SESSION_ID = Regex("[A-Za-z0-9_-]{6,128}")

/**
 * Shell script for one headless turn. The prompt arrives on stdin, so it is never shell-quoted.
 * The CLI is installed on first use.
 */
internal fun agentScript(
    agent: ChatAgent,
    sessionId: String?,
    autoRun: Boolean,
    api: AgentApiConfig = AgentApiConfig(),
): String {
    // URL and model are validated by validateApiConfig; the key travels only in the environment.
    val custom = api.enabled && validateApiConfig(api) == null
    val session = sessionId?.takeIf { SAFE_SESSION_ID.matches(it) }
    val body = when (agent) {
        ChatAgent.CLAUDE_CODE -> {
            // Without auto-run, Bash is removed: acceptEdits alone would still run simple file commands.
            val tools = if (autoRun) {
                "--allowedTools \"Bash,Read,Edit,Write,Glob,Grep,WebSearch,WebFetch\""
            } else {
                "--allowedTools \"Read,Edit,Write,Glob,Grep,WebSearch,WebFetch\" --disallowedTools Bash"
            }
            val resume = session?.let { " --resume $it" }.orEmpty()
            val setup = when {
                custom && api.bedrock -> "unset ANTHROPIC_API_KEY ANTHROPIC_AUTH_TOKEN ANTHROPIC_BASE_URL\n" +
                    "export CLAUDE_CODE_USE_BEDROCK=1 AWS_REGION='${api.region}' AWS_BEARER_TOKEN_BEDROCK=\"${'$'}api_key\"" +
                    if (api.model.isBlank()) "" else " ANTHROPIC_MODEL='${api.model}'"
                custom -> {
                    // Anthropic itself wants x-api-key; gateways (OpenRouter, xKiro...) want a bearer token.
                    val anthropic = api.baseUrl.removePrefix("https://").substringBefore('/') == "api.anthropic.com"
                    val keyVar = if (anthropic) "ANTHROPIC_API_KEY" else "ANTHROPIC_AUTH_TOKEN"
                    "unset ANTHROPIC_API_KEY ANTHROPIC_AUTH_TOKEN CLAUDE_CODE_USE_BEDROCK\n" +
                        "export ANTHROPIC_BASE_URL='${api.baseUrl.trimEnd('/').removeSuffix("/v1")}' $keyVar=\"${'$'}api_key\"" +
                        if (api.model.isBlank()) "" else " ANTHROPIC_MODEL='${api.model}'"
                }
                // The in-app sign-in wins; Codespace secrets are only a fallback.
                else -> "if ! claude auth status >/dev/null 2>&1 && command -v ruak-claude >/dev/null && " +
                    "[ -n \"${'$'}{CUSTOM_ANTHROPIC_API_KEY:-}${'$'}{XKIRO_API_KEY:-}${'$'}{AWS_BEARER_TOKEN_BEDROCK:-}\" ]; then BIN=ruak-claude; fi"
            }
            listOf(
                "command -v claude >/dev/null || curl -fsSL https://claude.ai/install.sh | bash >&2 || npm i -g @anthropic-ai/claude-code >&2",
                "BIN=claude",
                setup,
                "${'$'}BIN -p --output-format stream-json --verbose --permission-mode acceptEdits $tools$resume",
            ).joinToString("\n")
        }
        ChatAgent.CODEX -> {
            val command = if (session != null) "exec resume" else "exec"
            val id = session?.let { " $it" }.orEmpty()
            var options = ""
            val setup = when {
                custom && api.bedrock -> {
                    options = " -c model_provider=amazon-bedrock-runtime" +
                        if (api.model.isBlank()) "" else " -c 'model=\"${api.model}\"'"
                    "export AWS_REGION='${api.region}' AWS_BEARER_TOKEN_BEDROCK=\"${'$'}api_key\""
                }
                custom -> {
                    // Codex custom providers must speak the OpenAI Responses API.
                    options = " -c model_provider=ruak -c model_providers.ruak.name=ruak" +
                        " -c 'model_providers.ruak.base_url=\"${api.baseUrl.trimEnd('/')}\"'" +
                        " -c model_providers.ruak.env_key=api_key -c model_providers.ruak.wire_api=responses" +
                        if (api.model.isBlank()) "" else " -c 'model=\"${api.model}\"'"
                    ""
                }
                else -> "OVERRIDE=\n" +
                    "if ! codex login status >/dev/null 2>&1 && command -v ruak-codex >/dev/null && " +
                    "[ -n \"${'$'}{CUSTOM_OPENAI_API_KEY:-}${'$'}{XKIRO_API_KEY:-}${'$'}{AWS_BEARER_TOKEN_BEDROCK:-}\" ]; then BIN=ruak-codex\n" +
                    // ruak-codex leaves a custom provider in config.toml; a signed-in account must not inherit it.
                    "elif grep -q 'Auto-generated by ruak-codex' \"${'$'}HOME/.codex/config.toml\" 2>/dev/null; then OVERRIDE='-c model_provider=openai'; fi"
            }
            val override = if (custom) "" else " ${'$'}OVERRIDE"
            // Containers often cannot create Codex's sandbox; the Codespace itself is then the isolation.
            val noSandbox = if (autoRun) {
                "SANDBOX=danger-full-access"
            } else {
                "echo 'Codex sandbox cannot run in this Codespace. Enable Auto-run commands in the Agent menu.' >&2; exit 1"
            }
            val sandbox = if (autoRun) "workspace-write" else "read-only"
            listOf(
                "command -v codex >/dev/null || npm i -g @openai/codex >&2",
                "SANDBOX=$sandbox",
                "if ! codex sandbox -- true >/dev/null 2>&1 && ! codex sandbox linux -- true >/dev/null 2>&1; then $noSandbox; fi",
                "BIN=codex",
                setup,
                "${'$'}BIN $command --json --skip-git-repo-check -c \"sandbox_mode=\\\"${'$'}SANDBOX\\\"\" " +
                    "-c 'approval_policy=\"never\"'$options$override$id -",
            ).joinToString("\n")
        }
        ChatAgent.ANTIGRAVITY -> {
            val approve = if (autoRun) " --dangerously-skip-permissions" else ""
            val resume = session?.let { " --conversation $it" }.orEmpty()
            "command -v agy >/dev/null || curl -fsSL https://antigravity.google/cli/install.sh | bash >&2\n" +
                "agy -p \"${'$'}(cat)\" --output-format json$approve$resume"
        }
        ChatAgent.RUAK -> error("RUAK AGENT does not run through the bridge")
    }
    return "export PATH=\"${'$'}HOME/.local/bin:${'$'}PATH\"\n" + body
}

internal fun shellQuote(text: String) = "'" + text.replace("'", "'\\''") + "'"

internal fun loginShell(script: String) = "bash -lc " + shellQuote(script)
