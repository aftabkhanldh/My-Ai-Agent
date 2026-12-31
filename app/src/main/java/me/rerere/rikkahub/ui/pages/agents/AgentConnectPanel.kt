package me.rerere.rikkahub.ui.pages.agents

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.rikkahub.codespace.AgentApiConfig
import me.rerere.rikkahub.codespace.BridgeSessionManager
import me.rerere.rikkahub.codespace.ChatAgent
import me.rerere.rikkahub.codespace.ChatAgentStore
import me.rerere.rikkahub.codespace.LoginProgress
import me.rerere.rikkahub.codespace.agentSignedIn
import me.rerere.rikkahub.codespace.pollAgentLogin
import me.rerere.rikkahub.codespace.startAgentLogin
import me.rerere.rikkahub.codespace.submitAgentLoginCode
import me.rerere.rikkahub.codespace.validateApiConfig
import me.rerere.rikkahub.utils.openUrl
import me.rerere.rikkahub.utils.writeClipboardText
import org.koin.compose.koinInject

/** Sign-in, API settings and "open chat" for one CLI agent. */
@Composable
fun AgentConnectPanel(
    agent: ChatAgent,
    pairedCodespace: String,
    onConnectCodespace: () -> Unit,
    onOpenChat: () -> Unit,
) = key(agent) {
    val context = LocalContext.current
    val bridge: BridgeSessionManager = koinInject()
    val bridgeState by bridge.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val connected = bridgeState.connected || pairedCodespace.isNotBlank()

    var signedIn by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var waiting by remember { mutableStateOf(false) }
    var browserFallbackHint by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(LoginProgress()) }
    var code by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var webViewAuthUrl by remember { mutableStateOf<String?>(null) }

    fun attempt(keepWaitingOnError: Boolean = false, block: suspend () -> Unit) {
        scope.launch {
            busy = true
            message = null
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message
                if (!keepWaitingOnError) waiting = false
            }
            busy = false
        }
    }

    LaunchedEffect(connected, agent) {
        if (connected) {
            signedIn = try {
                bridge.agentSignedIn(agent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            // Recover an active login tmux session if Android killed the app while signing in via Chrome.
            if (!waiting && signedIn != true) {
                val existing = try {
                    bridge.pollAgentLogin(agent)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (existing != null && existing.exitCode == null && existing.url != null) {
                    progress = existing
                    waiting = true
                    browserFallbackHint = true
                }
            }
        }
    }

    // Poll the CLI until it prints the link and finishes.
    LaunchedEffect(waiting) {
        var opened = progress.url != null
        var tries = 0
        while (waiting) {
            try {
                progress = bridge.pollAgentLogin(agent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message
                waiting = false
                break
            }
            val url = progress.url
            if (!opened && url != null && (agent != ChatAgent.CODEX || progress.userCode != null)) {
                opened = true
                progress.userCode?.let { context.writeClipboardText(it) }
                webViewAuthUrl = url
            }
            progress.exitCode?.let { exit ->
                waiting = false
                browserFallbackHint = false
                webViewAuthUrl = null
                signedIn = exit == 0
                message = if (exit == 0) "Signed in" else progress.output.takeLast(600)
            }
            if (waiting && ++tries > 300) {
                waiting = false
                webViewAuthUrl = null
                message = "Sign-in timed out. Please try again."
            }
            delay(2000)
        }
    }

    webViewAuthUrl?.let { authUrl ->
        InAppAuthWebViewDialog(
            url = authUrl,
            onDismiss = { webViewAuthUrl = null },
            onAuthCodeCaptured = if (agent != ChatAgent.CODEX) {
                { capturedValue ->
                    code = capturedValue
                    webViewAuthUrl = null
                    attempt(keepWaitingOnError = true) {
                        bridge.submitAgentLoginCode(agent, capturedValue)
                        message = "Code submitted — verifying…"
                    }
                }
            } else {
                null
            },
            passFullCallbackUrl = agent == ChatAgent.ANTIGRAVITY,
            onOpenInBrowser = {
                webViewAuthUrl = null
                browserFallbackHint = true
                context.openUrl(authUrl)
            },
        )
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(agent.label, style = MaterialTheme.typography.titleMedium)
            if (!connected) {
                Button(onClick = onConnectCodespace, modifier = Modifier.fillMaxWidth()) {
                    Text("Connect Codespace")
                }
            } else {
                if (signedIn == true) Text("✓ Signed in", color = MaterialTheme.colorScheme.primary)
                else if (signedIn == false) Text("Sign-in required", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Button(
                    onClick = {
                        attempt {
                            progress = LoginProgress()
                            code = ""
                            browserFallbackHint = false
                            webViewAuthUrl = null
                            bridge.startAgentLogin(agent)
                            waiting = true
                        }
                    },
                    enabled = !busy && !waiting,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (signedIn == true) "Re-sign in" else "Sign in")
                }
                if (busy || waiting) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                progress.url?.let { url ->
                    if (waiting) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { webViewAuthUrl = url }) { Text("In-App Sign in") }
                            TextButton(onClick = {
                                browserFallbackHint = true
                                context.openUrl(url)
                            }) { Text("Open in Browser (Fallback)") }
                        }
                    }
                }
                if (waiting && browserFallbackHint && agent != ChatAgent.CODEX) {
                    Text(
                        "After signing in in Chrome, a 'localhost' page error is expected. Copy the full URL from Chrome's address bar and paste it below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (waiting && progress.userCode != null) {
                    Text(
                        "Enter this code in the browser (copied): ${progress.userCode}",
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
                if (waiting && agent != ChatAgent.CODEX && progress.url != null) {
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it },
                        label = { Text("Paste Code / Callback URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            attempt(keepWaitingOnError = true) {
                                bridge.submitAgentLoginCode(agent, code)
                                message = "Code submitted — verifying…"
                            }
                        },
                        enabled = code.isNotBlank() && !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Submit Code") }
                }
                OutlinedButton(
                    onClick = {
                        ChatAgentStore.select(
                            context,
                            ChatAgentStore.selection(context).value.copy(agent = agent),
                        )
                        onOpenChat()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Open Chat") }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (agent != ChatAgent.ANTIGRAVITY) ApiSettings(agent)
        }
    }
}

@Composable
private fun ApiSettings(agent: ChatAgent) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var config by remember { mutableStateOf(ChatAgentStore.apiConfig(context, agent)) }
    var status by remember { mutableStateOf<String?>(null) }

    TextButton(onClick = { expanded = !expanded }) { Text("Third-party API (optional)") }
    if (expanded) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            presets(agent).forEach { (name, url) ->
                val bedrock = url.isEmpty()
                FilterChip(
                    selected = if (bedrock) config.bedrock else !config.bedrock && config.baseUrl == url,
                    onClick = {
                        config = config.copy(baseUrl = url, region = if (bedrock) "us-east-1" else "")
                        status = null
                    },
                    label = { Text(name) },
                )
            }
        }
        if (config.bedrock) {
            OutlinedTextField(
                value = config.region,
                onValueChange = { config = config.copy(region = it.trim()) },
                label = { Text("AWS region") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            OutlinedTextField(
                value = config.baseUrl,
                onValueChange = { config = config.copy(baseUrl = it.trim()) },
                label = {
                    Text(if (agent == ChatAgent.CODEX) "Base URL (Responses API)" else "Base URL (Anthropic API)")
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        OutlinedTextField(
            value = config.apiKey,
            onValueChange = { config = config.copy(apiKey = it.trim()) },
            label = { Text("API key") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = config.model,
            onValueChange = { config = config.copy(model = it.trim()) },
            label = { Text("Model (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                val error = validateApiConfig(config)
                if (error == null) ChatAgentStore.saveApiConfig(context, agent, config)
                status = error ?: "Saved"
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Save") }
        TextButton(
            onClick = {
                config = AgentApiConfig()
                ChatAgentStore.saveApiConfig(context, agent, config)
                status = "Cleared"
            },
        ) { Text("Clear API & Use Account Login") }
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

/** Name to base URL; an empty URL means AWS Bedrock. */
private fun presets(agent: ChatAgent) = if (agent == ChatAgent.CODEX) {
    listOf(
        "OpenAI" to "https://api.openai.com/v1",
        "OpenRouter" to "https://openrouter.ai/api/v1",
        "xKiro" to "https://api.xkiro.com/v1",
        "AWS Bedrock" to "",
    )
} else {
    listOf(
        "Anthropic" to "https://api.anthropic.com",
        "OpenRouter" to "https://openrouter.ai/api",
        "xKiro" to "https://api.xkiro.com",
        "AWS Bedrock" to "",
    )
}
