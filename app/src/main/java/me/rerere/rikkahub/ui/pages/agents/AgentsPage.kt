package me.rerere.rikkahub.ui.pages.agents

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.AiMagic
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.hugeicons.stroke.ArrowUp02
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.CloudServer
import me.rerere.hugeicons.stroke.Code
import me.rerere.hugeicons.stroke.ComputerTerminal01
import me.rerere.hugeicons.stroke.Copy01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Earth
import me.rerere.hugeicons.stroke.Key01
import me.rerere.hugeicons.stroke.Login03
import me.rerere.hugeicons.stroke.Play
import me.rerere.hugeicons.stroke.Refresh01
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.hugeicons.stroke.Sparkles
import me.rerere.hugeicons.stroke.Stop
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.codespace.AgentWorkspaceAttachment
import me.rerere.rikkahub.codespace.AgentWorkspaceMessage
import me.rerere.rikkahub.codespace.AgentWorkspaceStore
import me.rerere.rikkahub.codespace.BridgeSessionManager
import me.rerere.rikkahub.codespace.ChatAgent
import me.rerere.rikkahub.codespace.agentSignedIn
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.github.CodespaceInfo
import me.rerere.rikkahub.data.github.CodespaceMachine
import me.rerere.rikkahub.data.github.CodespacesApiClient
import me.rerere.rikkahub.data.github.GitHubApiClient
import me.rerere.rikkahub.data.github.GitHubConfig
import me.rerere.rikkahub.data.github.GitHubRepo
import me.rerere.rikkahub.data.github.GitHubRepoRef
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.RuakScaffold
import me.rerere.rikkahub.utils.writeClipboardText
import me.rerere.ui.toast.ToastType
import org.koin.compose.koinInject

private enum class AgentSection(
    val title: String,
    val cliName: String,
    val icon: ImageVector,
    val chatAgent: ChatAgent,
) {
    ANTIGRAVITY("Antigravity", "agy", HugeIcons.Sparkles, ChatAgent.ANTIGRAVITY),
    CLAUDE("Claude Code", "claude", HugeIcons.Code, ChatAgent.CLAUDE_CODE),
    CODEX("Codex", "codex", HugeIcons.AiMagic, ChatAgent.CODEX),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AgentsPage() {
    val navController = LocalNavController.current
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val settingsStore: SettingsStore = koinInject()
    val gitHubClient: GitHubApiClient = koinInject()
    val codespacesClient: CodespacesApiClient = koinInject()
    val bridgeManager: BridgeSessionManager = koinInject()

    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val bridgeState by bridgeManager.state.collectAsStateWithLifecycle()
    val activeTurnAgent by bridgeManager.activeTurnAgent.collectAsStateWithLifecycle()
    val config = settings.gitHubConfig
    val pairedCodespace = settings.agentV2Config.pairedCodespaceName
    val connected = bridgeState.connected || pairedCodespace.isNotBlank()

    val scope = rememberCoroutineScope()
    var selectedSection by rememberSaveable { mutableStateOf(AgentSection.ANTIGRAVITY) }
    val activeAgent = selectedSection.chatAgent
    val workspaceState by remember(activeAgent) {
        AgentWorkspaceStore.state(context, activeAgent)
    }.collectAsStateWithLifecycle()

    var signedIn by remember(activeAgent) { mutableStateOf<Boolean?>(null) }
    var promptText by rememberSaveable(activeAgent.name) { mutableStateOf("") }
    var pendingAttachments by remember { mutableStateOf<List<AgentWorkspaceAttachment>>(emptyList()) }
    var showAgentSheet by rememberSaveable { mutableStateOf(false) }
    var showCodespacesSheet by rememberSaveable { mutableStateOf(false) }
    var headerExpanded by rememberSaveable { mutableStateOf(false) }

    var codespaces by remember { mutableStateOf<List<CodespaceInfo>>(emptyList()) }
    var loadingCodespaces by remember { mutableStateOf(false) }
    var actionBusyName by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showCreateSheet by rememberSaveable { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<CodespaceInfo?>(null) }

    val attachLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val described = uris.map { uri -> AgentWorkspaceStore.describeUri(context, uri) }
            pendingAttachments = (pendingAttachments + described).distinctBy { it.uri }
        }
    }

    fun refreshCodespaces() {
        if (!config.isConnected) return
        scope.launch {
            loadingCodespaces = true
            errorMessage = null
            codespacesClient.listCodespaces(config)
                .onSuccess { list -> codespaces = list }
                .onFailure { err -> errorMessage = err.message ?: "Failed to load Codespaces" }
            loadingCodespaces = false
        }
    }

    LaunchedEffect(connected, activeAgent) {
        if (connected) {
            signedIn = try {
                bridgeManager.agentSignedIn(activeAgent)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        } else {
            signedIn = null
        }
    }

    LaunchedEffect(showCodespacesSheet, config.isConnected, config.accessToken) {
        if (showCodespacesSheet && config.isConnected) {
            refreshCodespaces()
        } else if (!config.isConnected) {
            codespaces = emptyList()
            errorMessage = null
        }
    }

    LaunchedEffect(codespaces, config.isConnected, showCodespacesSheet) {
        if (showCodespacesSheet && config.isConnected && codespaces.any { it.isTransitioning }) {
            delay(5000L)
            codespacesClient.listCodespaces(config)
                .onSuccess { list -> codespaces = list }
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(activeAgent, workspaceState.messages.size, workspaceState.messages.lastOrNull()?.steps?.size) {
        if (workspaceState.messages.isNotEmpty()) {
            listState.animateScrollToItem(workspaceState.messages.lastIndex)
        }
    }

    RuakScaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Agents", style = MaterialTheme.typography.titleLargeEmphasized)
                        StatusPill(
                            connected = connected,
                            label = when {
                                bridgeState.connected -> bridgeState.codespaceName.ifBlank { "Online" }
                                pairedCodespace.isNotBlank() -> pairedCodespace
                                else -> "Offline"
                            },
                            onClick = { showCodespacesSheet = true },
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showCodespacesSheet = true }) {
                        Icon(HugeIcons.CloudServer, contentDescription = "Codespaces & SSH")
                    }
                    IconButton(onClick = { showAgentSheet = true }) {
                        Icon(HugeIcons.Settings03, contentDescription = "Agent Sign-in & API")
                    }
                },
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
        ) {
            // Segmented Agent Switcher
            Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                AgentSectionTabs(
                    selected = selectedSection,
                    onSelect = { selectedSection = it },
                )
            }

            // Compact collapsible header strip: Connection, Sign-in, API presets, Auto-run, New Session
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AssistChip(
                            onClick = { headerExpanded = !headerExpanded },
                            label = {
                                val authText = when (signedIn) {
                                    true -> "Signed in"
                                    false -> "Sign in"
                                    null -> if (connected) "Auth" else "Connect"
                                }
                                Text(authText, maxLines = 1)
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (connected) HugeIcons.Key01 else HugeIcons.Login03,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = when {
                                        !connected -> MaterialTheme.colorScheme.error
                                        signedIn == true -> MaterialTheme.colorScheme.primary
                                        signedIn == false -> MaterialTheme.colorScheme.tertiary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            },
                        )
                        FilterChip(
                            selected = workspaceState.autoRun,
                            onClick = {
                                AgentWorkspaceStore.setAutoRun(context, activeAgent, !workspaceState.autoRun)
                            },
                            label = { Text("Auto-run", maxLines = 1) },
                        )
                        AssistChip(
                            onClick = {
                                AgentWorkspaceStore.newSession(context, activeAgent)
                                pendingAttachments = emptyList()
                                toaster.show("Started new ${activeAgent.label} session", type = ToastType.Info)
                            },
                            label = { Text("New Session", maxLines = 1) },
                            leadingIcon = {
                                Icon(HugeIcons.Refresh01, contentDescription = null, modifier = Modifier.size(15.dp))
                            },
                        )
                    }

                    AnimatedVisibility(visible = headerExpanded) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp, bottom = 2.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (connected) {
                                        "CLI: ${selectedSection.cliName} · ${bridgeState.branch.ifBlank { "default branch" }}"
                                    } else {
                                        "Codespace not connected"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                TextButton(onClick = { showAgentSheet = true }) {
                                    Text("Sign in & API")
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { showCodespacesSheet = true },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Icon(HugeIcons.CloudServer, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Codespaces", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { navController.navigate(Screen.Workspaces) },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Icon(HugeIcons.ComputerTerminal01, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("SSH Term", maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            // Busy banner when Home Chat or another agent holds the Codespace turn mutex
            val busyElsewhere = activeTurnAgent != null && activeTurnAgent != activeAgent
            if (busyElsewhere) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 2.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text(
                            text = "${activeTurnAgent?.label ?: "Agent"} is running a turn on this Codespace",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Scrollable Native CLI Chat Workspace
            if (workspaceState.messages.isEmpty()) {
                AgentEmptyWorkspace(
                    section = selectedSection,
                    connected = connected,
                    signedIn = signedIn,
                    codespaceLabel = bridgeState.codespaceName.ifBlank { pairedCodespace },
                    onOpenSignIn = { showAgentSheet = true },
                    onOpenCodespaces = {
                        if (!config.isConnected) navController.navigate(Screen.SettingGitHub)
                        else showCodespacesSheet = true
                    },
                    onOpenSsh = { navController.navigate(Screen.Workspaces) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(workspaceState.messages, key = { it.id }) { msg ->
                        AgentMessageItem(
                            message = msg,
                            agentLabel = activeAgent.label,
                            onCopy = {
                                context.writeClipboardText(msg.text)
                                toaster.show("Copied", type = ToastType.Success)
                            },
                        )
                    }
                }
            }

            // Pending attachment chips
            if (pendingAttachments.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    pendingAttachments.forEach { att ->
                        InputChip(
                            selected = true,
                            onClick = { pendingAttachments = pendingAttachments.filterNot { it.id == att.id } },
                            label = {
                                Text(
                                    text = att.displayName,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 160.dp),
                                )
                            },
                            trailingIcon = {
                                Icon(HugeIcons.Cancel01, contentDescription = "Remove", modifier = Modifier.size(14.dp))
                            },
                        )
                    }
                }
            }

            // Bottom Composer Bar
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilledTonalIconButton(
                        onClick = { attachLauncher.launch(arrayOf("*/*")) },
                        enabled = !workspaceState.isRunning,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(HugeIcons.Add01, contentDescription = "Attach file")
                    }

                    OutlinedTextField(
                        value = promptText,
                        onValueChange = { promptText = it },
                        placeholder = {
                            Text(
                                text = "Ask ${activeAgent.label} (${selectedSection.cliName})…",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        maxLines = 5,
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier.weight(1f),
                    )

                    if (workspaceState.isRunning) {
                        FilledIconButton(
                            onClick = { AgentWorkspaceStore.stop(context, activeAgent) },
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            ),
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(HugeIcons.Stop, contentDescription = "Stop")
                        }
                    } else {
                        val canSend = (promptText.isNotBlank() || pendingAttachments.isNotEmpty()) && !busyElsewhere
                        FilledIconButton(
                            onClick = {
                                if (!connected) {
                                    toaster.show("Connect a Codespace first", type = ToastType.Info)
                                    showCodespacesSheet = true
                                    return@FilledIconButton
                                }
                                val toSend = promptText
                                val files = pendingAttachments
                                promptText = ""
                                pendingAttachments = emptyList()
                                AgentWorkspaceStore.sendPrompt(
                                    context = context,
                                    agent = activeAgent,
                                    bridgeManager = bridgeManager,
                                    prompt = toSend,
                                    attachments = files,
                                )
                            },
                            enabled = canSend,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(HugeIcons.ArrowUp02, contentDescription = "Send")
                        }
                    }
                }
            }
        }
    }

    // Agent Connection / Sign-in / Third-party API Sheet
    if (showAgentSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showAgentSheet = false },
            sheetState = sheetState,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "${activeAgent.label} Setup & API",
                    style = MaterialTheme.typography.titleLargeEmphasized,
                )
                AgentConnectPanel(
                    agent = activeAgent,
                    pairedCodespace = pairedCodespace,
                    onConnectCodespace = {
                        if (pairedCodespace.isNotBlank()) {
                            scope.launch {
                                toaster.show("Connecting to $pairedCodespace…", type = ToastType.Info)
                                bridgeManager.connectPaired(codespaceName = pairedCodespace)
                                    .onSuccess {
                                        showAgentSheet = false
                                        toaster.show("Connected to $pairedCodespace", type = ToastType.Success)
                                    }
                                    .onFailure { err ->
                                        errorMessage = err.message ?: "Failed to connect bridge"
                                        showAgentSheet = false
                                        showCodespacesSheet = true
                                    }
                            }
                        } else {
                            showAgentSheet = false
                            if (!config.isConnected) navController.navigate(Screen.SettingGitHub)
                            else showCodespacesSheet = true
                        }
                    },
                    onOpenChat = {
                        showAgentSheet = false
                        navController.popBackStack()
                    },
                )
            }
        }
    }

    // Codespaces & SSH Terminal Management Sheet
    if (showCodespacesSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showCodespacesSheet = false },
            sheetState = sheetState,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Codespaces & SSH",
                        style = MaterialTheme.typography.titleLargeEmphasized,
                        modifier = Modifier.weight(1f),
                    )
                    if (config.isConnected) {
                        IconButton(onClick = { showCreateSheet = true }) {
                            Icon(HugeIcons.Add01, contentDescription = "Create Codespace")
                        }
                        IconButton(onClick = { refreshCodespaces() }, enabled = !loadingCodespaces) {
                            Icon(HugeIcons.Refresh01, contentDescription = "Refresh Codespaces")
                        }
                    }
                }

                CardGroup(title = { Text("GitHub Codespaces (Cloud VM)") }) {
                    if (!config.isConnected) {
                        formItem {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = "Sign in with GitHub to create, start, and stop private cloud Codespaces for agy, Claude Code, and Codex.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Button(
                                    onClick = {
                                        showCodespacesSheet = false
                                        navController.navigate(Screen.SettingGitHub)
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(HugeIcons.Login03, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                                    Text("Sign in with GitHub")
                                }
                            }
                        }
                    } else {
                        if (bridgeState.busy && bridgeState.status.isNotBlank()) {
                            formItem {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Text(
                                        text = bridgeState.status,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        errorMessage?.let { err ->
                            formItem {
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                    shape = MaterialTheme.shapes.medium,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(HugeIcons.Alert01, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Text(err, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                        if (loadingCodespaces && codespaces.isEmpty()) {
                            formItem {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(10.dp))
                                    Text("Loading Codespaces…", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        } else if (codespaces.isEmpty() && errorMessage == null) {
                            formItem {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(
                                        text = "No Codespaces yet. Create a 2-core free-tier cloud VM for your active repository.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Button(
                                        onClick = { showCreateSheet = true },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Icon(HugeIcons.Add01, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                                        Text("Create Codespace")
                                    }
                                }
                            }
                        } else {
                            codespaces.forEach { cs ->
                                val isBusy = actionBusyName == cs.name
                                formItem {
                                    CodespaceCardRow(
                                        cs = cs,
                                        busy = isBusy,
                                        onStart = {
                                            scope.launch {
                                                actionBusyName = cs.name
                                                errorMessage = null
                                                codespacesClient.startCodespace(config, cs.name)
                                                    .onSuccess { updated ->
                                                        codespaces = codespaces.map { if (it.name == updated.name) updated else it }
                                                        toaster.show("Starting ${cs.displayName}…", type = ToastType.Info)
                                                    }
                                                    .onFailure { err -> errorMessage = err.message }
                                                actionBusyName = null
                                            }
                                        },
                                        onStop = {
                                            scope.launch {
                                                actionBusyName = cs.name
                                                errorMessage = null
                                                codespacesClient.stopCodespace(config, cs.name)
                                                    .onSuccess { updated ->
                                                        if (bridgeState.codespaceName == cs.name) bridgeManager.disconnect()
                                                        codespaces = codespaces.map { if (it.name == updated.name) updated else it }
                                                        toaster.show("Stopping ${cs.displayName} to save free hours…", type = ToastType.Info)
                                                    }
                                                    .onFailure { err -> errorMessage = err.message }
                                                actionBusyName = null
                                            }
                                        },
                                        onConnectPanel = {
                                            scope.launch {
                                                actionBusyName = cs.name
                                                errorMessage = null
                                                bridgeManager.connectPaired(
                                                    codespaceName = cs.name,
                                                    repoFullName = cs.repositoryFullName,
                                                    branch = cs.branch,
                                                ).onSuccess {
                                                    showCodespacesSheet = false
                                                    navController.navigate(Screen.CodespacePanel)
                                                    toaster.show("Connected to ${cs.displayName}", type = ToastType.Success)
                                                }.onFailure { err ->
                                                    errorMessage = err.message ?: "Failed to connect bridge for ${cs.displayName}"
                                                }
                                                actionBusyName = null
                                            }
                                        },
                                        onConnectAgents = {
                                            scope.launch {
                                                actionBusyName = cs.name
                                                errorMessage = null
                                                bridgeManager.connectPaired(
                                                    codespaceName = cs.name,
                                                    repoFullName = cs.repositoryFullName,
                                                    branch = cs.branch,
                                                ).onSuccess {
                                                    showCodespacesSheet = false
                                                    toaster.show("Connected ${cs.displayName} — Agents ready", type = ToastType.Success)
                                                }.onFailure { err ->
                                                    errorMessage = err.message ?: "Failed to connect bridge for ${cs.displayName}"
                                                }
                                                actionBusyName = null
                                            }
                                        },
                                        onDelete = { deleteTarget = cs },
                                    )
                                }
                            }
                            formItem {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { showCreateSheet = true },
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text("New VM")
                                    }
                                    FilledTonalButton(
                                        onClick = {
                                            showCodespacesSheet = false
                                            navController.navigate(Screen.CodespacePanel)
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text("Native Panel")
                                    }
                                }
                            }
                        }
                    }
                }

                CardGroup(title = { Text("Terminal Access & Own SSH Server") }) {
                    item(
                        onClick = {
                            showCodespacesSheet = false
                            navController.navigate(Screen.Workspaces)
                        },
                        leadingContent = {
                            CardGroupIcon(
                                HugeIcons.ComputerTerminal01,
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        },
                        headlineContent = { Text("Open Native SSH Terminal") },
                        supportingContent = { Text("Connect to your own SSH server using the built-in dark terminal UI (works on 32-bit)") },
                    )
                }
            }
        }
    }

    if (showCreateSheet) {
        CreateCodespaceSheet(
            config = config,
            gitHubClient = gitHubClient,
            codespacesClient = codespacesClient,
            onCreated = { created ->
                showCreateSheet = false
                showCodespacesSheet = false
                codespaces = listOf(created) + codespaces.filterNot { it.name == created.name }
                navController.navigate(Screen.CodespacePanel)
                toaster.show("Codespace created (${created.state}). Opening native panel…", type = ToastType.Success)
            },
            onDismiss = { showCreateSheet = false },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete Codespace?") },
            text = { Text("Delete \"${target.displayName}\"? Any uncommitted changes inside it will be lost.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val toDelete = target
                        deleteTarget = null
                        scope.launch {
                            actionBusyName = toDelete.name
                            codespacesClient.deleteCodespace(config, toDelete.name)
                                .onSuccess {
                                    codespaces = codespaces.filterNot { it.name == toDelete.name }
                                    toaster.show("Codespace deleted", type = ToastType.Success)
                                }
                                .onFailure { err -> errorMessage = err.message }
                            actionBusyName = null
                        }
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun StatusPill(
    connected: Boolean,
    label: String,
    onClick: () -> Unit,
) {
    val dotColor = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
    Surface(
        color = dotColor.copy(alpha = 0.14f),
        shape = RoundedCornerShape(50),
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = dotColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 110.dp),
            )
        }
    }
}

@Composable
private fun AgentEmptyWorkspace(
    section: AgentSection,
    connected: Boolean,
    signedIn: Boolean?,
    codespaceLabel: String,
    onOpenSignIn: () -> Unit,
    onOpenCodespaces: () -> Unit,
    onOpenSsh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.size(52.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = section.icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
                Text(
                    text = section.title,
                    style = MaterialTheme.typography.titleMediumEmphasized,
                )
                Text(
                    text = when {
                        !connected -> "Connect a GitHub Codespace to run ${section.cliName} directly in this native CLI workspace."
                        signedIn == false -> "Sign in to ${section.title} or configure a Third-party API to start."
                        else -> "Native CLI workspace ready on ${codespaceLabel.ifBlank { "Codespace" }}. Send a prompt or attach files below."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    if (!connected) {
                        Button(onClick = onOpenCodespaces) {
                            Text("Connect Codespace")
                        }
                        OutlinedButton(onClick = onOpenSsh) {
                            Text("SSH")
                        }
                    } else {
                        FilledTonalButton(onClick = onOpenSignIn) {
                            Icon(HugeIcons.Key01, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (signedIn == true) "Account & API" else "Sign in / API")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentMessageItem(
    message: AgentWorkspaceMessage,
    agentLabel: String,
    onCopy: () -> Unit,
) {
    val isUser = message.isUser
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            color = when {
                isUser -> MaterialTheme.colorScheme.primaryContainer
                message.isError -> MaterialTheme.colorScheme.errorContainer
                else -> MaterialTheme.colorScheme.surfaceContainerHigh
            },
            contentColor = when {
                isUser -> MaterialTheme.colorScheme.onPrimaryContainer
                message.isError -> MaterialTheme.colorScheme.onErrorContainer
                else -> MaterialTheme.colorScheme.onSurface
            },
            shape = RoundedCornerShape(
                topStart = if (isUser) 20.dp else 6.dp,
                topEnd = if (isUser) 6.dp else 20.dp,
                bottomStart = 20.dp,
                bottomEnd = 20.dp,
            ),
            modifier = Modifier.widthIn(max = 330.dp),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!isUser) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (message.isRunning) {
                                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp)
                            }
                            Text(
                                text = if (message.isRunning) "$agentLabel running…" else agentLabel,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            )
                        }
                        if (!message.isRunning && message.text.isNotBlank()) {
                            IconButton(onClick = onCopy, modifier = Modifier.size(24.dp)) {
                                Icon(
                                    imageVector = HugeIcons.Copy01,
                                    contentDescription = "Copy",
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                }

                if (message.attachments.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        message.attachments.forEach { file ->
                            Surface(
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Text(
                                    text = file,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                if (message.steps.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        message.steps.forEach { step ->
                            CliToolStepCard(step)
                        }
                    }
                }

                if (message.text.isNotBlank()) {
                    SelectionContainer {
                        Text(
                            text = message.text,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                } else if (message.isRunning && message.steps.isEmpty()) {
                    Text(
                        text = "Waiting for output…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun CliToolStepCard(rawStep: String) {
    val trimmed = rawStep.trim()
    val (badge, content, badgeColor) = when {
        trimmed.startsWith("$ ") -> Triple("CMD", trimmed.removePrefix("$ "), MaterialTheme.colorScheme.primary)
        trimmed.startsWith("edit ", ignoreCase = true) -> Triple("EDIT", trimmed.substring(5), MaterialTheme.colorScheme.tertiary)
        trimmed.startsWith("search ", ignoreCase = true) -> Triple("SEARCH", trimmed.substring(7), MaterialTheme.colorScheme.secondary)
        else -> Triple("TOOL", trimmed, MaterialTheme.colorScheme.outline)
    }
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Surface(
                color = badgeColor.copy(alpha = 0.16f),
                shape = RoundedCornerShape(6.dp),
            ) {
                Text(
                    text = badge,
                    color = badgeColor,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                    ),
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                    maxLines = 1,
                )
            }
            Text(
                text = content,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun AgentSectionTabs(
    selected: AgentSection,
    onSelect: (AgentSection) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AgentSection.entries.forEach { section ->
                val isSelected = section == selected
                val bg by animateColorAsState(
                    targetValue = if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                    animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
                    label = "agent_tab_bg_${section.name}",
                )
                val fg by animateColorAsState(
                    targetValue = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
                    label = "agent_tab_fg_${section.name}",
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(bg)
                        .clickable { onSelect(section) }
                        .padding(vertical = 10.dp, horizontal = 6.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(section.icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = section.title,
                        color = fg,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CodespaceCardRow(
    cs: CodespaceInfo,
    busy: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onConnectPanel: () -> Unit,
    onConnectAgents: () -> Unit,
    onDelete: () -> Unit,
) {
    val stateColor = when {
        cs.isAvailable -> MaterialTheme.colorScheme.primary
        cs.isTransitioning -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = cs.displayName,
                    style = MaterialTheme.typography.titleSmallEmphasized,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = listOfNotNull(
                    cs.repositoryFullName.takeIf { it.isNotBlank() },
                    cs.branch.takeIf { it.isNotBlank() },
                    cs.machineDisplayName.takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Surface(
                color = stateColor.copy(alpha = 0.16f),
                shape = RoundedCornerShape(50),
            ) {
                Text(
                    text = cs.state,
                    color = stateColor,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (cs.isStopped) {
                Button(onClick = onStart, enabled = !busy) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(HugeIcons.Play, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Start")
                }
            } else if (cs.isAvailable) {
                Button(onClick = onConnectPanel, enabled = !busy) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(HugeIcons.ComputerTerminal01, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Native Panel")
                }
                FilledTonalButton(onClick = onConnectAgents, enabled = !busy) {
                    Icon(HugeIcons.Sparkles, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("CLI Agents")
                }
                OutlinedButton(onClick = onStop, enabled = !busy) {
                    Icon(HugeIcons.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Stop")
                }
            } else {
                OutlinedButton(onClick = onConnectPanel, enabled = !busy) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(HugeIcons.CloudServer, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Native Panel")
                }
            }
            IconButton(onClick = onDelete, enabled = !busy) {
                Icon(
                    HugeIcons.Delete01,
                    contentDescription = "Delete Codespace",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreateCodespaceSheet(
    config: GitHubConfig,
    gitHubClient: GitHubApiClient,
    codespacesClient: CodespacesApiClient,
    onCreated: (CodespaceInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    var repos by remember { mutableStateOf<List<GitHubRepo>>(emptyList()) }
    var selectedRepo by remember { mutableStateOf<GitHubRepo?>(null) }
    var branchInput by remember { mutableStateOf("") }
    var machines by remember { mutableStateOf<List<CodespaceMachine>>(emptyList()) }
    var selectedMachine by remember { mutableStateOf<CodespaceMachine?>(null) }
    var loadingRepos by remember { mutableStateOf(true) }
    var creating by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var repoExpanded by remember { mutableStateOf(false) }
    var machineExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        loadingRepos = true
        runCatching { gitHubClient.listRepos(config, page = 1, perPage = 100) }
            .onSuccess { list ->
                repos = list
                val preferred = config.activeRepo.takeIf { it.isNotBlank() }?.let { active ->
                    list.firstOrNull { it.fullName.equals(active, ignoreCase = true) }
                } ?: list.firstOrNull { it.fullName.equals("aftabkhanldh/My-Ai-Agent", ignoreCase = true) }
                    ?: list.firstOrNull()
                selectedRepo = preferred
                branchInput = if (preferred != null && preferred.fullName.equals(config.activeRepo, ignoreCase = true) && config.activeBranch.isNotBlank()) {
                    config.activeBranch
                } else {
                    preferred?.defaultBranch.orEmpty()
                }
            }
            .onFailure { errorMsg = it.message ?: "Failed to load repos" }
        loadingRepos = false
    }

    LaunchedEffect(selectedRepo) {
        val repo = selectedRepo ?: return@LaunchedEffect
        machines = emptyList()
        selectedMachine = null
        codespacesClient.listMachines(config, repo.owner, repo.name, repo.defaultBranch)
            .onSuccess { list ->
                machines = list
                selectedMachine = list.firstOrNull { it.cpus == 2 } ?: list.minByOrNull { it.cpus }
            }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Create GitHub Codespace", style = MaterialTheme.typography.titleLargeEmphasized)
            Text(
                text = "Uses .devcontainer/devcontainer.json if present (2-core default, private ports only, 30-min idle timeout).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (loadingRepos) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp))
                }
            } else {
                ExposedDropdownMenuBox(
                    expanded = repoExpanded,
                    onExpandedChange = { repoExpanded = !repoExpanded },
                ) {
                    OutlinedTextField(
                        value = selectedRepo?.fullName.orEmpty(),
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Repository") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = repoExpanded) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                    )
                    ExposedDropdownMenu(
                        expanded = repoExpanded,
                        onDismissRequest = { repoExpanded = false },
                    ) {
                        repos.forEach { repo ->
                            DropdownMenuItem(
                                text = { Text(repo.fullName) },
                                onClick = {
                                    selectedRepo = repo
                                    branchInput = repo.defaultBranch
                                    repoExpanded = false
                                },
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = branchInput,
                    onValueChange = { branchInput = it },
                    label = { Text("Branch") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                if (machines.isNotEmpty()) {
                    ExposedDropdownMenuBox(
                        expanded = machineExpanded,
                        onExpandedChange = { machineExpanded = !machineExpanded },
                    ) {
                        OutlinedTextField(
                            value = selectedMachine?.let { "${it.displayName} (${it.summary})" }.orEmpty(),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Machine") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = machineExpanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(
                            expanded = machineExpanded,
                            onDismissRequest = { machineExpanded = false },
                        ) {
                            machines.forEach { m ->
                                DropdownMenuItem(
                                    text = { Text("${m.displayName} · ${m.summary}") },
                                    onClick = {
                                        selectedMachine = m
                                        machineExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
            }

            errorMsg?.let { err ->
                Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            Button(
                onClick = {
                    val repo = selectedRepo ?: return@Button
                    scope.launch {
                        creating = true
                        errorMsg = null
                        val targetBranch = branchInput.trim().ifBlank { repo.defaultBranch }
                        val hasDevcontainer = runCatching {
                            gitHubClient.readFile(
                                config = config,
                                repo = GitHubRepoRef(repo.owner, repo.name),
                                branch = targetBranch,
                                path = ".devcontainer/devcontainer.json",
                            )
                            true
                        }.getOrDefault(false)
                        codespacesClient.createCodespace(
                            config = config,
                            owner = repo.owner,
                            repo = repo.name,
                            branch = targetBranch,
                            machine = selectedMachine?.name,
                            devcontainerPath = if (hasDevcontainer) ".devcontainer/devcontainer.json" else null,
                        ).onSuccess { onCreated(it) }
                            .onFailure { errorMsg = it.message ?: "Failed to create Codespace" }
                        creating = false
                    }
                },
                enabled = selectedRepo != null && !creating && !loadingRepos,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                if (creating) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text("Create Codespace")
                }
            }
        }
    }
}
