package me.rerere.rikkahub.ui.pages.agents

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import me.rerere.rikkahub.ui.theme.RuakScaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.AiMagic
import me.rerere.hugeicons.stroke.Alert01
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
import me.rerere.hugeicons.stroke.Sparkles
import me.rerere.hugeicons.stroke.Stop
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.github.CodespaceInfo
import me.rerere.rikkahub.data.github.CodespaceMachine
import me.rerere.rikkahub.data.github.CodespacesApiClient
import me.rerere.rikkahub.data.github.GitHubApiClient
import me.rerere.rikkahub.data.github.GitHubConfig
import me.rerere.rikkahub.data.github.GitHubRepo
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.pages.github.GitHubCodespaceQuickSheet
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.openUrl
import me.rerere.rikkahub.utils.plus
import me.rerere.rikkahub.utils.writeClipboardText
import me.rerere.ui.toast.ToastType
import org.koin.compose.koinInject

private enum class AgentSection(
    val title: String,
    val cliName: String,
    val icon: ImageVector,
) {
    ANTIGRAVITY("Antigravity", "agy", HugeIcons.Sparkles),
    CLAUDE("Claude Code", "claude", HugeIcons.Code),
    CODEX("Codex", "codex", HugeIcons.AiMagic),
}

private enum class AgentProviderMode(val label: String) {
    CUSTOM("Custom API (Default)"),
    BEDROCK("AWS Bedrock"),
}

private enum class ClaudePreset(val label: String, val baseUrl: String, val model: String, val secretName: String) {
    XKIRO("xKiro", "https://api.xkiro.com", "qwen/qwen3.8-max:free", "XKIRO_API_KEY"),
    CUSTOM("Custom", "", "", "CUSTOM_ANTHROPIC_API_KEY"),
}

private enum class CodexPreset(val label: String, val baseUrl: String, val model: String, val envKey: String) {
    XKIRO("xKiro", "https://api.xkiro.com/v1", "qwen/qwen3.8-max:free", "XKIRO_API_KEY"),
    FREEMODEL("FreeModel", "https://api.freemodel.dev/v1", "GPT-6.2 Astra", "CUSTOM_OPENAI_API_KEY"),
    CUSTOM("Custom", "", "", "CUSTOM_OPENAI_API_KEY"),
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
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val config = settings.gitHubConfig
    val activeRepo = config.activeRepo.takeIf { it.isNotBlank() }
    val activeBranch = config.activeBranch.takeIf { it.isNotBlank() } ?: config.activeBaseBranch.ifBlank { "main" }
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    var selectedSection by rememberSaveable { mutableStateOf(AgentSection.ANTIGRAVITY) }
    var codespaces by remember { mutableStateOf<List<CodespaceInfo>>(emptyList()) }
    var loadingCodespaces by remember { mutableStateOf(false) }
    var actionBusyName by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var showCreateSheet by rememberSaveable { mutableStateOf(false) }
    var showQuickCodespaceSheet by rememberSaveable { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<CodespaceInfo?>(null) }
    var showSshExplanation by rememberSaveable { mutableStateOf(false) }
    var agyOAuthUrl by rememberSaveable { mutableStateOf("") }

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

    LaunchedEffect(config.isConnected, config.accessToken) {
        if (config.isConnected) {
            refreshCodespaces()
        } else {
            codespaces = emptyList()
            errorMessage = null
        }
    }

    LaunchedEffect(codespaces, config.isConnected) {
        if (config.isConnected && codespaces.any { it.isTransitioning }) {
            delay(5000L)
            codespacesClient.listCodespaces(config)
                .onSuccess { list -> codespaces = list }
        }
    }

    RuakScaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("Agents") },
                actions = {
                    if (config.isConnected) {
                        IconButton(onClick = { showCreateSheet = true }) {
                            Icon(HugeIcons.Add01, contentDescription = "Create Codespace")
                        }
                        IconButton(onClick = { refreshCodespaces() }, enabled = !loadingCodespaces) {
                            Icon(HugeIcons.Refresh01, contentDescription = "Refresh Codespaces")
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item("open_in_codespace_banner") {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            HugeIcons.CloudServer,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "All 3 Agents Pre-Installed",
                                style = MaterialTheme.typography.titleSmallEmphasized,
                            )
                            Text(
                                text = if (activeRepo != null) {
                                    "Active repo: $activeRepo ($activeBranch)"
                                } else {
                                    "ruak-agy · ruak-claude · ruak-codex ready in devcontainer"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Button(
                            onClick = {
                                if (!config.isConnected) {
                                    navController.navigate(Screen.SettingGitHub)
                                } else if (activeRepo != null) {
                                    showQuickCodespaceSheet = true
                                } else {
                                    showCreateSheet = true
                                }
                            },
                        ) {
                            Text(if (!config.isConnected) "Sign In" else "Open Codespace")
                        }
                    }
                }
            }

            item("agent_tabs") {
                AgentSectionTabs(
                    selected = selectedSection,
                    onSelect = { selectedSection = it },
                )
            }

            item("agent_detail") {
                val enterEffects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
                val exitEffects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
                AnimatedContent(
                    targetState = selectedSection,
                    transitionSpec = {
                        val forward = targetState.ordinal >= initialState.ordinal
                        val offset = if (forward) 1 else -1
                        (fadeIn(enterEffects) +
                            slideInHorizontally { it / 6 * offset }) togetherWith
                            (fadeOut(exitEffects) +
                                slideOutHorizontally { -it / 6 * offset })
                    },
                    label = "agent_section_content",
                ) { section ->
                    when (section) {
                        AgentSection.ANTIGRAVITY -> AntigravitySectionCard(
                            oauthUrl = agyOAuthUrl,
                            onOAuthUrlChange = { agyOAuthUrl = it },
                            onOpenOAuthUrl = { rawUrl ->
                                val trimmed = rawUrl.trim()
                                val validHttps = trimmed.startsWith("https://", ignoreCase = true)
                                if (!validHttps) {
                                    toaster.show("Paste the full https:// sign-in URL printed by agy", type = ToastType.Error)
                                } else {
                                    context.openUrl(trimmed)
                                }
                            },
                            onOpenCodespace = {
                                if (!config.isConnected) navController.navigate(Screen.SettingGitHub)
                                else if (activeRepo != null) showQuickCodespaceSheet = true
                                else showCreateSheet = true
                            },
                            onCopy = { label, text ->
                                context.writeClipboardText(text)
                                toaster.show("Copied $label", type = ToastType.Success)
                            },
                        )

                        AgentSection.CLAUDE -> ClaudeSectionCard(
                            onOpenSecretsPage = { context.openUrl("https://github.com/settings/codespaces") },
                            onOpenCodespace = {
                                if (!config.isConnected) navController.navigate(Screen.SettingGitHub)
                                else if (activeRepo != null) showQuickCodespaceSheet = true
                                else showCreateSheet = true
                            },
                            onCopy = { label, text ->
                                context.writeClipboardText(text)
                                toaster.show("Copied $label", type = ToastType.Success)
                            },
                        )

                        AgentSection.CODEX -> CodexSectionCard(
                            onOpenSecretsPage = { context.openUrl("https://github.com/settings/codespaces") },
                            onOpenCodespace = {
                                if (!config.isConnected) navController.navigate(Screen.SettingGitHub)
                                else if (activeRepo != null) showQuickCodespaceSheet = true
                                else showCreateSheet = true
                            },
                            onCopy = { label, text ->
                                context.writeClipboardText(text)
                                toaster.show("Copied $label", type = ToastType.Success)
                            },
                        )
                    }
                }
            }

            item("codespaces_section") {
                CardGroup(title = { Text("GitHub Codespaces (Cloud VM)") }) {
                    if (!config.isConnected) {
                        formItem {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = "Sign in with GitHub to create, start, and stop private cloud Codespaces for agy, Claude Code, and Codex.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "Required scopes: repo, codespace, workflow, read:user (automatic with OAuth Device Flow).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Button(
                                    onClick = { navController.navigate(Screen.SettingGitHub) },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(HugeIcons.Login03, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                                    Text("Sign in with GitHub")
                                }
                            }
                        }
                    } else {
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
                                                codespacesClient.stopCodespace(config, cs.name)
                                                    .onSuccess { updated ->
                                                        codespaces = codespaces.map { if (it.name == updated.name) updated else it }
                                                        toaster.show("Stopping ${cs.displayName} to save free hours…", type = ToastType.Info)
                                                    }
                                                    .onFailure { err -> errorMessage = err.message }
                                                actionBusyName = null
                                            }
                                        },
                                        onOpenWeb = {
                                            if (cs.webUrl.isNotBlank()) context.openUrl(cs.webUrl)
                                        },
                                        onOpenPrivateTerminal = {
                                            val url = cs.privateWebTerminalUrl()
                                            if (url != null) {
                                                context.openUrl(url)
                                            } else {
                                                toaster.show("Start the Codespace first", type = ToastType.Info)
                                            }
                                        },
                                        onDelete = { deleteTarget = cs },
                                    )
                                }
                            }
                            formItem {
                                OutlinedButton(
                                    onClick = { showCreateSheet = true },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(HugeIcons.Add01, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                                    Text("Create Another Codespace")
                                }
                            }
                        }
                    }
                }
            }

            item("terminal_access") {
                CardGroup(title = { Text("Terminal Access & Own SSH Server") }) {
                    item(
                        onClick = { navController.navigate(Screen.Workspaces) },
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
                    item(
                        onClick = { showSshExplanation = !showSshExplanation },
                        leadingContent = { CardGroupIcon(HugeIcons.CloudServer) },
                        headlineContent = { Text("Why no plain SSH to Codespaces?") },
                        supportingContent = {
                            Text(
                                if (showSshExplanation) {
                                    "GitHub Codespaces has no raw TCP port 22 exposed to the internet; `gh codespace ssh` uses GitHub's encrypted Dev Tunnels WebSocket relay. On Android, keep ports PRIVATE and open Codespaces Web or the private ttyd port (7681) in Chrome Custom Tab (your GitHub session authenticates it), or connect your own SSH server above."
                                } else {
                                    "Tap to see official GitHub Docs details & private port security model"
                                }
                            )
                        },
                    )
                }
            }
        }
    }

    if (showQuickCodespaceSheet && activeRepo != null) {
        GitHubCodespaceQuickSheet(
            repoFullName = activeRepo,
            branch = activeBranch,
            gitHubConfig = config,
            gitHubClient = gitHubClient,
            codespacesClient = codespacesClient,
            onOpenGitHubSettings = {
                showQuickCodespaceSheet = false
                navController.navigate(Screen.SettingGitHub)
            },
            onDismiss = { showQuickCodespaceSheet = false },
        )
    }

    if (showCreateSheet) {
        CreateCodespaceSheet(
            config = config,
            gitHubClient = gitHubClient,
            codespacesClient = codespacesClient,
            onCreated = { created ->
                showCreateSheet = false
                codespaces = listOf(created) + codespaces.filterNot { it.name == created.name }
                if (created.webUrl.isNotBlank()) context.openUrl(created.webUrl)
                toaster.show("Codespace created (${created.state})", type = ToastType.Success)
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
private fun ProviderModeToggleRow(
    selected: AgentProviderMode,
    onSelect: (AgentProviderMode) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AgentProviderMode.entries.forEach { mode ->
            FilterChip(
                selected = selected == mode,
                onClick = { onSelect(mode) },
                label = { Text(mode.label, style = MaterialTheme.typography.labelMedium) },
            )
        }
    }
}

@Composable
private fun AntigravitySectionCard(
    oauthUrl: String,
    onOAuthUrlChange: (String) -> Unit,
    onOpenOAuthUrl: (String) -> Unit,
    onOpenCodespace: () -> Unit,
    onCopy: (label: String, text: String) -> Unit,
) {
    CardGroup(title = { Text("Google Antigravity CLI (ruak-agy)") }) {
        formItem {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Pre-installed by default in `.devcontainer`. Start `ruak-agy` in your Codespace terminal, paste the printed Google sign-in URL below to open in Chrome Custom Tab, then paste the returned code back.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = oauthUrl,
                    onValueChange = onOAuthUrlChange,
                    label = { Text("Antigravity Sign-In URL") },
                    placeholder = { Text("https://accounts.google.com/...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { onOpenOAuthUrl(oauthUrl) },
                        enabled = oauthUrl.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(HugeIcons.Login03, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text("Open Sign-In")
                    }
                    FilledTonalButton(onClick = onOpenCodespace) {
                        Icon(HugeIcons.CloudServer, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text("Codespace")
                    }
                }
                CommandSnippetRow(
                    label = "Launch command (pre-installed)",
                    command = "ruak-agy",
                    onCopy = onCopy,
                )
                CommandSnippetRow(
                    label = "Sign out",
                    command = "agy logout",
                    onCopy = onCopy,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClaudeSectionCard(
    onOpenSecretsPage: () -> Unit,
    onOpenCodespace: () -> Unit,
    onCopy: (label: String, text: String) -> Unit,
) {
    var mode by rememberSaveable { mutableStateOf(AgentProviderMode.CUSTOM) }
    var preset by rememberSaveable { mutableStateOf(ClaudePreset.XKIRO) }
    var customBaseUrl by rememberSaveable { mutableStateOf(ClaudePreset.XKIRO.baseUrl) }
    var customModel by rememberSaveable { mutableStateOf(ClaudePreset.XKIRO.model) }

    val secretsText = when (mode) {
        AgentProviderMode.CUSTOM -> {
            val base = if (preset == ClaudePreset.XKIRO) ClaudePreset.XKIRO.baseUrl else customBaseUrl.ifBlank { "https://your-gateway.example" }
            val model = if (preset == ClaudePreset.XKIRO) ClaudePreset.XKIRO.model else customModel.ifBlank { "your-model-id" }
            buildString {
                appendLine("${preset.secretName}=<your-api-key>")
                appendLine("CUSTOM_ANTHROPIC_BASE_URL=$base")
                append("CUSTOM_CLAUDE_MODEL=$model")
            }
        }
        AgentProviderMode.BEDROCK -> """
            AWS_BEARER_TOKEN_BEDROCK=<key>
            AWS_REGION=us-east-1
            # Optional:
            ANTHROPIC_MODEL=us.anthropic.claude-sonnet-4-6
        """.trimIndent()
    }
    val launchCmd = if (mode == AgentProviderMode.CUSTOM) "ruak-claude --custom" else "ruak-claude --bedrock"

    CardGroup(title = { Text("Claude Code (ruak-claude)") }) {
        formItem {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ProviderModeToggleRow(selected = mode, onSelect = { mode = it })

                if (mode == AgentProviderMode.CUSTOM) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ClaudePreset.entries.forEach { p ->
                            FilterChip(
                                selected = preset == p,
                                onClick = {
                                    preset = p
                                    if (p != ClaudePreset.CUSTOM) {
                                        customBaseUrl = p.baseUrl
                                        customModel = p.model
                                    }
                                },
                                label = { Text(p.label, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                    if (preset == ClaudePreset.CUSTOM) {
                        OutlinedTextField(
                            value = customBaseUrl,
                            onValueChange = { customBaseUrl = it },
                            label = { Text("Anthropic Base URL") },
                            placeholder = { Text("https://api.xkiro.com") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = customModel,
                            onValueChange = { customModel = it },
                            label = { Text("Model ID") },
                            placeholder = { Text("qwen/qwen3.8-max:free") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Text(
                        text = "`ruak-claude --custom` unsets Bedrock variables, exports ANTHROPIC_BASE_URL / AUTH_TOKEN / API_KEY / MODEL from Codespaces Secrets, and starts `claude`.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = "Uses your Amazon Bedrock API key stored ONLY in GitHub Codespaces Secrets (never in this app, repo, or logs).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                CommandSnippetRow(
                    label = "Required Codespaces Secrets",
                    command = secretsText,
                    onCopy = onCopy,
                )
                CommandSnippetRow(
                    label = "Launch command (auto-detects or force flag)",
                    command = launchCmd,
                    onCopy = onCopy,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onOpenSecretsPage,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(HugeIcons.Key01, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text("Codespaces Secrets")
                    }
                    FilledTonalButton(onClick = onOpenCodespace) {
                        Icon(HugeIcons.CloudServer, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text("Codespace")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CodexSectionCard(
    onOpenSecretsPage: () -> Unit,
    onOpenCodespace: () -> Unit,
    onCopy: (label: String, text: String) -> Unit,
) {
    var mode by rememberSaveable { mutableStateOf(AgentProviderMode.CUSTOM) }
    var preset by rememberSaveable { mutableStateOf(CodexPreset.XKIRO) }
    var customBaseUrl by rememberSaveable { mutableStateOf(CodexPreset.XKIRO.baseUrl) }
    var customModel by rememberSaveable { mutableStateOf(CodexPreset.XKIRO.model) }

    val effectiveBase = when (preset) {
        CodexPreset.CUSTOM -> customBaseUrl.trim().ifBlank { "https://your-gateway.example/v1" }
        else -> customBaseUrl.trim().ifBlank { preset.baseUrl }
    }
    val effectiveModel = when (preset) {
        CodexPreset.CUSTOM -> customModel.trim().ifBlank { "your-model-id" }
        else -> customModel.trim().ifBlank { preset.model }
    }

    val configSnippet = when (mode) {
        AgentProviderMode.CUSTOM -> """
            model_provider = "custom"
            model = "$effectiveModel"
            web_search = "disabled"

            [model_providers.custom]
            name = "${preset.label}"
            base_url = "$effectiveBase"
            env_key = "${preset.envKey}"
            wire_api = "chat"
        """.trimIndent()
        AgentProviderMode.BEDROCK -> """
            model_provider = "amazon-bedrock-runtime"
            model = "global.openai.gpt-6-sol"
            web_search = "disabled"
        """.trimIndent()
    }
    val secretsSnippet = when (mode) {
        AgentProviderMode.CUSTOM -> buildString {
            appendLine("${preset.envKey}=<your-api-key>")
            appendLine("CUSTOM_OPENAI_BASE_URL=$effectiveBase")
            append("CUSTOM_CODEX_MODEL=$effectiveModel")
        }
        AgentProviderMode.BEDROCK -> """
            AWS_BEARER_TOKEN_BEDROCK=<key>
            AWS_REGION=us-east-1
        """.trimIndent()
    }
    val launchCmd = if (mode == AgentProviderMode.CUSTOM) "ruak-codex --custom" else "ruak-codex --bedrock"

    CardGroup(title = { Text("Codex CLI (ruak-codex)") }) {
        formItem {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ProviderModeToggleRow(selected = mode, onSelect = { mode = it })

                if (mode == AgentProviderMode.CUSTOM) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        CodexPreset.entries.forEach { p ->
                            FilterChip(
                                selected = preset == p,
                                onClick = {
                                    preset = p
                                    if (p != CodexPreset.CUSTOM) {
                                        customBaseUrl = p.baseUrl
                                        customModel = p.model
                                    }
                                },
                                label = { Text(p.label, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                    if (preset == CodexPreset.FREEMODEL || preset == CodexPreset.CUSTOM) {
                        OutlinedTextField(
                            value = customBaseUrl,
                            onValueChange = { customBaseUrl = it },
                            label = { Text("OpenAI-Compatible Base URL") },
                            placeholder = { Text("https://api.xkiro.com/v1") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = customModel,
                            onValueChange = { customModel = it },
                            label = { Text("Model ID") },
                            placeholder = { Text("qwen/qwen3.8-max:free") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else {
                    Text(
                        text = "Uses OpenAI Codex's built-in `amazon-bedrock-runtime` provider with `AWS_BEARER_TOKEN_BEDROCK` + `AWS_REGION` from Codespaces Secrets.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                CommandSnippetRow(
                    label = "Codespaces Secrets",
                    command = secretsSnippet,
                    onCopy = onCopy,
                )
                CommandSnippetRow(
                    label = "~/.codex/config.toml (auto-written by ruak-codex)",
                    command = configSnippet,
                    onCopy = onCopy,
                )
                CommandSnippetRow(
                    label = "Launch command",
                    command = launchCmd,
                    onCopy = onCopy,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onOpenSecretsPage,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(HugeIcons.Key01, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text("Codespaces Secrets")
                    }
                    FilledTonalButton(onClick = onOpenCodespace) {
                        Icon(HugeIcons.CloudServer, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text("Codespace")
                    }
                }
            }
        }
    }
}

@Composable
private fun CommandSnippetRow(
    label: String,
    command: String,
    onCopy: (label: String, text: String) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = command,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            IconButton(onClick = { onCopy(label, command) }) {
                Icon(HugeIcons.Copy01, contentDescription = "Copy $label", modifier = Modifier.size(18.dp))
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
    onOpenWeb: () -> Unit,
    onOpenPrivateTerminal: () -> Unit,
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
                Button(onClick = onOpenPrivateTerminal, enabled = !busy) {
                    Icon(HugeIcons.ComputerTerminal01, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Private Terminal")
                }
                FilledTonalButton(onClick = onOpenWeb, enabled = !busy && cs.webUrl.isNotBlank()) {
                    Icon(HugeIcons.Earth, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Codespace Web")
                }
                OutlinedButton(onClick = onStop, enabled = !busy) {
                    Icon(HugeIcons.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Stop")
                }
            } else {
                OutlinedButton(onClick = onOpenWeb, enabled = cs.webUrl.isNotBlank()) {
                    Icon(HugeIcons.Earth, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Open Web")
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
                                repo = me.rerere.rikkahub.data.github.GitHubRepoRef(repo.owner, repo.name),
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
