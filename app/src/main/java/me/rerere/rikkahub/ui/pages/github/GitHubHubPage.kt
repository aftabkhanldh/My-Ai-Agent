package me.rerere.rikkahub.ui.pages.github

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import me.rerere.rikkahub.ui.theme.RuakScaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.BubbleChat
import me.rerere.hugeicons.stroke.CloudServer
import me.rerere.hugeicons.stroke.GitFork
import me.rerere.hugeicons.stroke.Github
import me.rerere.hugeicons.stroke.Login03
import me.rerere.hugeicons.stroke.Play
import me.rerere.hugeicons.stroke.Search01
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.hugeicons.stroke.Tick02
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.github.CodespacesApiClient
import me.rerere.rikkahub.data.github.GitHubApiClient
import me.rerere.rikkahub.data.github.GitHubBranchGuard
import me.rerere.rikkahub.data.github.GitHubConfig
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.openUrl
import me.rerere.rikkahub.utils.plus
import me.rerere.ui.toast.ToastType
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

@Composable
fun GitHubHubPage() {
    val navController = LocalNavController.current
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val settingsStore: SettingsStore = koinInject()
    val gitHubClient: GitHubApiClient = koinInject()
    val codespacesClient: CodespacesApiClient = koinInject()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val config = settings.gitHubConfig
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    val activeRepo = config.activeRepo.takeIf { it.isNotBlank() }
    val activeBranch = config.activeBranch.takeIf { it.isNotBlank() } ?: config.activeBaseBranch.ifBlank { "main" }
    val activeBaseBranch = config.activeBaseBranch.ifBlank { "main" }

    var showRepoPicker by rememberSaveable { mutableStateOf(false) }
    var showNewProjectSheet by rememberSaveable { mutableStateOf(false) }
    var showActionsSheet by rememberSaveable { mutableStateOf(false) }
    var showCodespaceSheet by rememberSaveable { mutableStateOf(false) }

    RuakScaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("GitHub") },
                actions = {
                    IconButton(onClick = { navController.navigate(Screen.SettingGitHub) }) {
                        Icon(HugeIcons.Settings03, contentDescription = "GitHub settings")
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
            item("account") {
                CardGroup(title = { Text("Account") }) {
                    formItem {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            if (config.isConnected && config.avatarUrl.isNotBlank()) {
                                AsyncImage(
                                    model = config.avatarUrl,
                                    contentDescription = config.login,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape),
                                )
                            } else {
                                CardGroupIcon(
                                    HugeIcons.Github,
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = if (config.isConnected) {
                                            config.displayName.ifBlank { config.login }
                                        } else {
                                            "GitHub not connected"
                                        },
                                        style = MaterialTheme.typography.titleMediumEmphasized,
                                    )
                                    if (config.isConnected) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                            shape = RoundedCornerShape(50),
                                        ) {
                                            Text(
                                                text = "Connected",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = if (config.isConnected) {
                                        val mode = if (config.authMethod == GitHubConfig.AUTH_METHOD_OAUTH) "OAuth" else "PAT"
                                        "@${config.login} · $mode · Encrypted session"
                                    } else {
                                        "Sign in once with GitHub OAuth Device Flow (or PAT) to create projects, edit code, run Actions & open Codespaces."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (config.isConnected) {
                                Icon(
                                    HugeIcons.Tick02,
                                    contentDescription = "Connected",
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        Spacer(Modifier.size(12.dp))
                        if (config.isConnected) {
                            OutlinedButton(
                                onClick = { navController.navigate(Screen.SettingGitHub) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(HugeIcons.Settings03, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                                Text("Manage GitHub Account")
                            }
                        } else {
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
                }
            }

            if (config.isConnected) {
                item("quick_actions") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = { showNewProjectSheet = true },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(HugeIcons.Add01, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("New Project")
                        }
                        FilledTonalButton(
                            onClick = { showRepoPicker = true },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(HugeIcons.Search01, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Select Repo")
                        }
                    }
                }

                item("workspace") {
                    val hasRepo = !activeRepo.isNullOrBlank()
                    val isProtected = hasRepo && GitHubBranchGuard.isProtectedBranch(
                        branch = activeBranch,
                        repoDefaultBranch = activeBaseBranch,
                    )
                    CardGroup(title = { Text("Active Workspace") }) {
                        item(
                            onClick = { showRepoPicker = true },
                            leadingContent = {
                                CardGroupIcon(
                                    HugeIcons.GitFork,
                                    containerColor = if (hasRepo) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    contentColor = if (hasRepo) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                            headlineContent = {
                                Text(activeRepo ?: "Import / Select Repository")
                            },
                            supportingContent = {
                                Text(
                                    when {
                                        !hasRepo -> "Pick a repo like AR11 or create a New Project. It syncs across Chat, GitHub, and Agents."
                                        isProtected -> "Branch: $activeBranch (protected — direct commits blocked; create a feature branch)"
                                        else -> "Branch: $activeBranch · base $activeBaseBranch · Synced with Chat & Agents"
                                    }
                                )
                            },
                        )
                        if (hasRepo) {
                            formItem {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    val isAuto = config.parsedApprovalMode == me.rerere.rikkahub.data.github.GitHubApprovalMode.AUTO
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            if (isAuto) "Approval Mode: Auto (Default)" else "Approval Mode: Ask",
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                        Text(
                                            if (isAuto) {
                                                "No prompts for read, edit, feature-branch commit/push, PR, or workflow runs. Always confirms: merge, revert, delete, secrets, workflows, settings & releases."
                                            } else {
                                                "Ask mode: prompts before branch creation, commits, PRs, workflow triggers, and all protected actions."
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Switch(
                                        checked = isAuto,
                                        onCheckedChange = { autoEnabled ->
                                            scope.launch {
                                                settingsStore.update { current ->
                                                    current.copy(
                                                        gitHubConfig = current.gitHubConfig.copy(
                                                            approvalMode = if (autoEnabled) {
                                                                me.rerere.rikkahub.data.github.GitHubConfig.APPROVAL_MODE_AUTO
                                                            } else {
                                                                me.rerere.rikkahub.data.github.GitHubConfig.APPROVAL_MODE_ASK
                                                            },
                                                            autoCommitFeatureBranches = autoEnabled,
                                                        )
                                                    )
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                            formItem {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Button(
                                        onClick = {
                                            navController.navigate(
                                                Screen.Chat(
                                                    id = Uuid.random().toString(),
                                                    text = "Let's work on `$activeRepo` (branch `$activeBranch`). First inspect the repo layout.",
                                                )
                                            )
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Icon(HugeIcons.BubbleChat, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Code in Chat")
                                    }
                                    FilledTonalButton(
                                        onClick = { showCodespaceSheet = true },
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Icon(HugeIcons.CloudServer, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Open Codespace")
                                    }
                                }
                            }
                            item(
                                onClick = { showActionsSheet = true },
                                leadingContent = { CardGroupIcon(HugeIcons.Play) },
                                headlineContent = { Text("GitHub Actions Runs") },
                                supportingContent = { Text("Inspect workflow runs, failed jobs, and redacted logs") },
                            )
                            item(
                                onClick = { navController.navigate(Screen.SettingPreferencesNotification) },
                                leadingContent = { CardGroupIcon(HugeIcons.Settings03) },
                                headlineContent = { Text("Background & Floating Permissions") },
                                supportingContent = { Text("Notifications, floating status bubble, battery optimisation & MIUI Autostart") },
                            )
                            item(
                                onClick = { context.openUrl("https://github.com/$activeRepo") },
                                leadingContent = { CardGroupIcon(HugeIcons.Github) },
                                headlineContent = { Text("Open Repository on GitHub") },
                                supportingContent = { Text("https://github.com/$activeRepo") },
                            )
                        }
                    }
                }
            }

            item("cloud") {
                CardGroup(title = { Text("Cloud Coding") }) {
                    item(
                        onClick = { navController.navigate(Screen.Agents) },
                        leadingContent = {
                            CardGroupIcon(
                                HugeIcons.CloudServer,
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        },
                        headlineContent = { Text("Cloud Agents (Codespaces)") },
                        supportingContent = { Text("Antigravity, Claude Code & Codex ready with xKiro, FreeModel, Custom API & Bedrock") },
                    )
                }
            }
        }
    }

    if (showRepoPicker) {
        GitHubRepoBranchSheet(
            gitHubConfig = config,
            gitHubClient = gitHubClient,
            currentRepo = activeRepo,
            currentBranch = activeBranch,
            currentBaseBranch = activeBaseBranch,
            currentAgentEnabled = true,
            onSelect = { repo, branch, baseBranch, _ ->
                scope.launch {
                    settingsStore.update { current ->
                        current.copy(
                            gitHubConfig = current.gitHubConfig.copy(
                                activeRepo = repo.orEmpty(),
                                activeBranch = branch.orEmpty(),
                                activeBaseBranch = baseBranch?.ifBlank { "main" } ?: "main",
                            )
                        )
                    }
                    if (!repo.isNullOrBlank()) {
                        toaster.show("Active workspace: $repo ($branch)", type = ToastType.Success)
                    } else {
                        toaster.show("Active workspace cleared", type = ToastType.Info)
                    }
                }
                showRepoPicker = false
            },
            onOpenGitHubSettings = {
                showRepoPicker = false
                navController.navigate(Screen.SettingGitHub)
            },
            onCreateNewProject = {
                showNewProjectSheet = true
            },
            onDismiss = { showRepoPicker = false },
        )
    }

    if (showNewProjectSheet) {
        GitHubNewRepoSheet(
            gitHubConfig = config,
            gitHubClient = gitHubClient,
            onCreated = { created ->
                scope.launch {
                    settingsStore.update { current ->
                        current.copy(
                            gitHubConfig = current.gitHubConfig.copy(
                                activeRepo = created.fullName,
                                activeBranch = created.defaultBranch,
                                activeBaseBranch = created.defaultBranch,
                            )
                        )
                    }
                }
                showNewProjectSheet = false
            },
            onDismiss = { showNewProjectSheet = false },
        )
    }

    if (showActionsSheet && !activeRepo.isNullOrBlank()) {
        GitHubActionsSheet(
            repoFullName = activeRepo,
            branch = activeBranch,
            gitHubConfig = config,
            gitHubClient = gitHubClient,
            onSendErrorToAgent = { prompt ->
                showActionsSheet = false
                navController.navigate(
                    Screen.Chat(
                        id = Uuid.random().toString(),
                        text = prompt,
                    )
                )
            },
            onDismiss = { showActionsSheet = false },
        )
    }

    if (showCodespaceSheet && !activeRepo.isNullOrBlank()) {
        GitHubCodespaceQuickSheet(
            repoFullName = activeRepo,
            branch = activeBranch,
            gitHubConfig = config,
            gitHubClient = gitHubClient,
            codespacesClient = codespacesClient,
            onOpenGitHubSettings = {
                showCodespaceSheet = false
                navController.navigate(Screen.SettingGitHub)
            },
            onDismiss = { showCodespaceSheet = false },
        )
    }
}
