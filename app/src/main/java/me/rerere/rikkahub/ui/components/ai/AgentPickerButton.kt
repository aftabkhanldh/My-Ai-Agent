package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.codespace.BridgeSessionManager
import me.rerere.rikkahub.codespace.ChatAgent
import me.rerere.rikkahub.codespace.ChatAgentStore
import org.koin.compose.koinInject

/** Switches who answers in this chat. CLI agents need a paired Codespace. */
@Composable
fun AgentPickerButton(
    pairedCodespace: String,
    onConnectCodespace: () -> Unit = {},
) {
    val context = LocalContext.current
    val bridge: BridgeSessionManager = koinInject()
    val bridgeState by bridge.state.collectAsStateWithLifecycle()
    val selection by remember { ChatAgentStore.selection(context) }.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf(false) }
    val available = bridgeState.connected || pairedCodespace.isNotBlank()

    Box {
        TextButton(onClick = { expanded = true }) {
            Text(selection.agent.shortLabel)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            ChatAgent.entries.forEach { agent ->
                DropdownMenuItem(
                    text = { Text(if (agent == selection.agent) "✓ ${agent.label}" else agent.label) },
                    enabled = agent == ChatAgent.RUAK || available,
                    onClick = {
                        ChatAgentStore.select(context, selection.copy(agent = agent))
                        expanded = false
                    },
                )
            }
            if (!available) {
                DropdownMenuItem(
                    text = { Text("Connect Codespace") },
                    onClick = {
                        expanded = false
                        onConnectCodespace()
                    },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Auto-run commands") },
                trailingIcon = { Switch(checked = selection.autoRun, onCheckedChange = null) },
                onClick = { ChatAgentStore.select(context, selection.copy(autoRun = !selection.autoRun)) },
            )
        }
    }
}
