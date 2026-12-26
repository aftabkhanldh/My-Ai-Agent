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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.BubbleChat
import me.rerere.hugeicons.stroke.CloudServer
import me.rerere.hugeicons.stroke.GitFork
import me.rerere.hugeicons.stroke.Github
import me.rerere.hugeicons.stroke.Key01
import me.rerere.hugeicons.stroke.Play
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.hugeicons.stroke.Tick02
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.github.GitHubApiClient
import me.rerere.rikkahub.data.github.GitHubBranchGuard
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.openUrl
import me.rerere.rikkahub.utils.plus
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

@Composable
fun GitHubHubPage() {
    val navController = LocalNavController.current
    val context = LocalContext.current
    val settingsStore: SettingsStore = koinInject()
    val gitHubClient: GitHubApiClient = koinInject()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val config = settings.gitHubConfig
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    var selectedRepo by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedBranch by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedBaseBranch by rememberSaveable { mutableStateOf<String?>(null) }
    var agentEnabled by rememberSaveable { mutableStateOf(true) }

    var showRepoPicker by rememberSaveable { mutableStateOf(false) }
    var showActionsSheet by rememberSaveable { mutableStateOf(false) }

    Scaffold(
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
                                Text(
                                    text = if (config.isConnected) {
                                        config.displayName.ifBlank { config.login }
                                    } else {
                                        "GitHub not connected"
                                    },
                                    style = MaterialTheme.typography.titleMediumEmphasized,
                                )
                                Text(
                                    text = if (config.isConnected) {
                                        "@${config.login} · Keystore encrypted PAT"
                                    } else {
                                        "Connect a Personal Access Token to browse repos, create branches, review diffs, PRs & Actions."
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
                        Button(
                            onClick = { navController.navigate(Screen.SettingGitHub) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(HugeIcons.Key01, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                            Text(if (config.isConnected) "Manage GitHub Token" else "Connect GitHub PAT")
                        }
                    }
                }
            }

            if (config.isConnected) {
                item("workspace") {
                    val hasRepo = !selectedRepo.isNullOrBlank()
                    val isProtected = hasRepo && GitHubBranchGuard.isProtectedBranch(
                        branch = selectedBranch.orEmpty(),
                        repoDefaultBranch = selectedBaseBranch,
                    )
                    CardGroup(title = { Text("Repository & Branch") }) {
                        item(
                            onClick = { showRepoPicker = true },
                            leadingContent = { CardGroupIcon(HugeIcons.GitFork) },
                            headlineContent = {
                                Text(selectedRepo ?: "Select Repository & Branch")
                            },
                            supportingContent = {
                                Text(
                                    when {
                                        !hasRepo -> "Tap to load your repos, choose a branch, or create a feature branch."
                                        isProtected -> "Branch: ${selectedBranch.orEmpty()} (protected — direct commits blocked)"
                                        else -> "Branch: ${selectedBranch.orEmpty()} · base ${selectedBaseBranch.orEmpty()}"
                                    }
                                )
                            },
                        )
                        if (hasRepo) {
                            item(
                                onClick = { showActionsSheet = true },
                                leadingContent = { CardGroupIcon(HugeIcons.Play) },
                                headlineContent = { Text("GitHub Actions Runs") },
                                supportingContent = { Text("Inspect workflow runs, failed jobs, and redacted logs") },
                            )
                            item(
                                onClick = {
                                    val repo = selectedRepo.orEmpty()
                                    val branch = selectedBranch.orEmpty()
                                    navController.navigate(
                                        Screen.Chat(
                                            id = Uuid.random().toString(),
                                            text = "Let's work on `$repo` (branch `$branch`). First inspect the repo layout.",
                                        )
                                    )
                                },
                                leadingContent = { CardGroupIcon(HugeIcons.BubbleChat) },
                                headlineContent = { Text("Start Coding Chat") },
                                supportingContent = { Text("Open a chat pre-filled for this repository & branch") },
                            )
                            item(
                                onClick = {
                                    context.openUrl("https://github.com/${selectedRepo.orEmpty()}")
                                },
                                leadingContent = { CardGroupIcon(HugeIcons.Github) },
                                headlineContent = { Text("Open Repository on GitHub") },
                                supportingContent = { Text("https://github.com/${selectedRepo.orEmpty()}") },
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
                        supportingContent = { Text("Create, start, stop Codespaces & launch agy, Claude Code, or Codex") },
                    )
                    if (!config.isConnected) {
                        formItem {
                            FilledTonalButton(
                                onClick = { context.openUrl("https://github.com/settings/tokens") },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Create GitHub Token in Browser")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showRepoPicker) {
        GitHubRepoBranchSheet(
            gitHubConfig = config,
            gitHubClient = gitHubClient,
            currentRepo = selectedRepo,
            currentBranch = selectedBranch,
            currentBaseBranch = selectedBaseBranch,
            currentAgentEnabled = agentEnabled,
            onSelect = { repo, branch, baseBranch, enabled ->
                selectedRepo = repo
                selectedBranch = branch
                selectedBaseBranch = baseBranch
                agentEnabled = enabled
                showRepoPicker = false
            },
            onOpenGitHubSettings = {
                showRepoPicker = false
                navController.navigate(Screen.SettingGitHub)
            },
            onDismiss = { showRepoPicker = false },
        )
    }

    val activeRepo = selectedRepo
    if (showActionsSheet && !activeRepo.isNullOrBlank()) {
        GitHubActionsSheet(
            repoFullName = activeRepo,
            branch = selectedBranch,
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
}
