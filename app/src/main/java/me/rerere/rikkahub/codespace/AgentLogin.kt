package me.rerere.rikkahub.codespace

import org.json.JSONObject

/**
 * Drives a CLI's own sign-in inside a tmux session in the Codespace, so the user never needs a terminal.
 * The phone opens the printed link in a browser; a returned code is typed back with tmux send-keys.
 */
data class LoginProgress(
    val url: String? = null,
    val userCode: String? = null,
    val exitCode: Int? = null,
    val output: String = "",
)

private val LOGIN_URL = Regex("""https://[^\s"'<>]+""")
private val DEVICE_CODE = Regex("""\b[A-Z0-9]{4}-[A-Z0-9]{4,6}\b""")
private val EXIT_MARK = Regex("""RUAK_EXIT:(\d+)""")

private val AUTH_HOST_HINT = Regex("""(accounts\.google\.com|claude\.ai|anthropic\.com|auth\.openai\.com|openai\.com|github\.com/login)""", RegexOption.IGNORE_CASE)

internal fun parseLoginProgress(agent: ChatAgent, output: String): LoginProgress {
    val urls = LOGIN_URL.findAll(output)
        .map { it.value.trimEnd('.', ',', ')', ']', ';') }
        .toList()
    val pickedUrl = urls.lastOrNull { AUTH_HOST_HINT.containsMatchIn(it) } ?: urls.lastOrNull()
    return LoginProgress(
        url = pickedUrl,
        userCode = if (agent == ChatAgent.CODEX) DEVICE_CODE.find(output)?.value else null,
        exitCode = EXIT_MARK.find(output)?.groupValues?.get(1)?.toIntOrNull(),
        output = output,
    )
}

private fun installCommand(agent: ChatAgent) = when (agent) {
    ChatAgent.CLAUDE_CODE ->
        "command -v claude >/dev/null || curl -fsSL https://claude.ai/install.sh | bash || npm i -g @anthropic-ai/claude-code"
    ChatAgent.CODEX -> "command -v codex >/dev/null || npm i -g @openai/codex"
    ChatAgent.ANTIGRAVITY -> "command -v agy >/dev/null || curl -fsSL https://antigravity.google/cli/install.sh | bash"
    ChatAgent.RUAK -> error("RUAK AGENT needs no sign-in")
}

private fun loginCommand(agent: ChatAgent) = when (agent) {
    ChatAgent.CLAUDE_CODE -> "claude auth login"
    ChatAgent.CODEX -> "codex login --device-auth"
    ChatAgent.ANTIGRAVITY -> "agy login --no-browser"
    ChatAgent.RUAK -> error("RUAK AGENT needs no sign-in")
}

private const val PATH_EXPORT = "export PATH=\"\$HOME/.local/bin:\$PATH\""

private fun sessionName(agent: ChatAgent) = "ruak-login-" + agent.name.lowercase()

private suspend fun BridgeClient.shell(script: String, stdin: String? = null): JSONObject = post(
    "/api/exec",
    JSONObject()
        .put("cmd", loginShell("$PATH_EXPORT\n$script"))
        .put("timeout_s", 600)
        .apply { stdin?.let { put("stdin", it) } },
)

private suspend fun BridgeSessionManager.requireClient() = getOrRestoreClient()
    ?: error("Connect a Codespace first.")

/** True when the CLI says it is already signed in; Antigravity check is best-effort. */
suspend fun BridgeSessionManager.agentSignedIn(agent: ChatAgent): Boolean? {
    val client = requireClient()
    return when (agent) {
        ChatAgent.CLAUDE_CODE -> client.shell("claude auth status >/dev/null 2>&1").optInt("exit_code", -1) == 0
        ChatAgent.CODEX -> client.shell("codex login status >/dev/null 2>&1").optInt("exit_code", -1) == 0
        ChatAgent.ANTIGRAVITY -> {
            val check = """
                if ! command -v agy >/dev/null 2>&1; then echo UNKNOWN; exit 0; fi
                if agy auth status >/dev/null 2>&1 || agy status >/dev/null 2>&1; then echo YES; exit 0; fi
                out="${'$'}(agy auth status 2>&1 || agy status 2>&1 || true)"
                if printf '%s' "${'$'}out" | grep -qiE 'not logged in|not signed in|unauthenticated|login required'; then echo NO; exit 0; fi
                for f in "${'$'}HOME/.config/agy/credentials.json" "${'$'}HOME/.config/agy/auth.json" "${'$'}HOME/.config/antigravity/credentials.json" "${'$'}HOME/.antigravity/auth.json" "${'$'}HOME/.antigravity/credentials.json" "${'$'}HOME/.gemini/oauth_creds.json"; do
                    if [ -s "${'$'}f" ]; then echo YES; exit 0; fi
                done
                echo UNKNOWN
            """.trimIndent()
            val stdout = client.shell(check).optString("stdout")
            when (stdout.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() }) {
                "YES" -> true
                "NO" -> false
                else -> null
            }
        }
        ChatAgent.RUAK -> null
    }
}

private val QUERY_CODE_REGEX = Regex("""[?&]code=([^&#\s]+)""")
private val QUERY_STATE_REGEX = Regex("""[?&]state=([^&#\s]+)""")

/**
 * Normalizes a pasted sign-in code or full callback URL for tmux send-keys.
 * - Antigravity (`agy`) accepts either a raw code OR the full `http://localhost:...` redirect URL.
 * - Claude Code accepts a raw code; if a redirect URL is pasted, extracts its `code` (and `state` when present).
 */
internal fun normalizeAgentLoginInput(agent: ChatAgent, raw: String): String {
    val clean = raw.replace(Regex("[\\r\\n]+"), "").trim()
    require(clean.isNotEmpty()) { "Code or callback URL is empty." }
    val isUrl = clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)
    if (!isUrl) return clean
    if (agent == ChatAgent.ANTIGRAVITY) return clean
    val extractedCode = QUERY_CODE_REGEX.find(clean)?.groupValues?.get(1)
    if (extractedCode != null) {
        val decodedCode = runCatching { java.net.URLDecoder.decode(extractedCode, "UTF-8") }.getOrDefault(extractedCode)
        val extractedState = QUERY_STATE_REGEX.find(clean)?.groupValues?.get(1)
        return if (agent == ChatAgent.CLAUDE_CODE && extractedState != null) {
            val decodedState = runCatching { java.net.URLDecoder.decode(extractedState, "UTF-8") }.getOrDefault(extractedState)
            "$decodedCode#$decodedState"
        } else {
            decodedCode
        }
    }
    return clean
}

suspend fun BridgeSessionManager.startAgentLogin(agent: ChatAgent) {
    val name = sessionName(agent)
    val inner = "$PATH_EXPORT; ${loginCommand(agent)}; echo RUAK_EXIT:\$?; sleep 900"
    val result = requireClient().shell(
        """
        { ${installCommand(agent)}; } >&2
        tmux kill-session -t $name 2>/dev/null
        tmux new-session -d -s $name -x 1000 -y 50 ${shellQuote(loginShell(inner))}
        """.trimIndent()
    )
    check(result.optInt("exit_code", -1) == 0) {
        "Failed to start sign-in: " + result.optString("stderr").takeLast(600)
    }
}

suspend fun BridgeSessionManager.pollAgentLogin(agent: ChatAgent): LoginProgress {
    val result = requireClient().shell("tmux capture-pane -p -J -S -200 -t ${sessionName(agent)}")
    check(result.optInt("exit_code", -1) == 0) { "Sign-in session closed. Tap Sign in again." }
    return parseLoginProgress(agent, result.optString("stdout"))
}

suspend fun BridgeSessionManager.submitAgentLoginCode(agent: ChatAgent, code: String) {
    val normalized = normalizeAgentLoginInput(agent, code)
    val name = sessionName(agent)
    val result = requireClient().shell(
        "IFS= read -r code\ntmux send-keys -t $name -l -- \"\$code\"\nsleep 1\ntmux send-keys -t $name Enter",
        stdin = normalized + "\n",
    )
    check(result.optInt("exit_code", -1) == 0) {
        "Sign-in session closed. Tap Sign in again."
    }
}
