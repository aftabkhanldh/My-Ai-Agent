package me.rerere.rikkahub.ui.pages.github

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.hugeicons.stroke.CheckList
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Github
import me.rerere.hugeicons.stroke.Key01
import me.rerere.hugeicons.stroke.Link01
import me.rerere.hugeicons.stroke.Tick02
import me.rerere.hugeicons.stroke.View
import me.rerere.hugeicons.stroke.ViewOff
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.github.GitHubApiClient
import me.rerere.rikkahub.data.github.GitHubConfig
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.openUrl
import me.rerere.rikkahub.utils.plus
import me.rerere.ui.toast.ToastType
import org.koin.compose.koinInject

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingGitHubPage() {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val settingsStore: SettingsStore = koinInject()
    val gitHubClient: GitHubApiClient = koinInject()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val config = settings.gitHubConfig
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    val context = LocalContext.current

    var tokenInput by remember(config.accessToken) { mutableStateOf(config.accessToken) }
    var apiBaseUrlInput by remember(config.apiBaseUrl) { mutableStateOf(config.apiBaseUrl) }
    var showToken by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("GitHub Integration") },
                navigationIcon = { BackButton() },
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
            item("status") {
                val containerColor = if (config.isConnected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                }
                val contentColor = if (config.isConnected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                CardGroup(title = { Text("Account Status") }) {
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
                                    containerColor = containerColor,
                                    contentColor = contentColor,
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (config.isConnected) {
                                        config.displayName.ifBlank { config.login }
                                    } else {
                                        "Not connected"
                                    },
                                    style = MaterialTheme.typography.titleMediumEmphasized,
                                )
                                Text(
                                    text = if (config.isConnected) {
                                        "@${config.login} · Token encrypted in Keystore"
                                    } else {
                                        "Connect a Personal Access Token to browse repos, create branches, commit diffs, and fix Actions failures."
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
                        if (config.isConnected && config.scopes.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(top = 10.dp),
                            ) {
                                config.scopes.forEach { scopeName ->
                                    SuggestionChip(
                                        onClick = {},
                                        enabled = false,
                                        label = { Text(scopeName, style = MaterialTheme.typography.labelSmall) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item("credentials") {
                val containerColor = MaterialTheme.colorScheme.tertiaryContainer
                val contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                CardGroup(title = { Text("Personal Access Token") }) {
                    formItem {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedTextField(
                                value = tokenInput,
                                onValueChange = {
                                    tokenInput = it
                                    errorMessage = null
                                },
                                label = { Text("GitHub Token (PAT)") },
                                placeholder = { Text("github_pat_... or ghp_...") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                visualTransformation = if (showToken) {
                                    VisualTransformation.None
                                } else {
                                    PasswordVisualTransformation()
                                },
                                leadingIcon = {
                                    Icon(HugeIcons.Key01, contentDescription = null)
                                },
                                trailingIcon = {
                                    IconButton(onClick = { showToken = !showToken }) {
                                        Icon(
                                            if (showToken) HugeIcons.ViewOff else HugeIcons.View,
                                            contentDescription = if (showToken) "Hide token" else "Show token",
                                        )
                                    }
                                },
                                supportingText = {
                                    Text("Stored encrypted with Android Keystore. Stripped from backups & logs.")
                                },
                            )
                            OutlinedTextField(
                                value = apiBaseUrlInput,
                                onValueChange = {
                                    apiBaseUrlInput = it
                                    errorMessage = null
                                },
                                label = { Text("GitHub API Base URL") },
                                placeholder = { Text(GitHubConfig.DEFAULT_GITHUB_API_BASE_URL) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                leadingIcon = {
                                    Icon(HugeIcons.Link01, contentDescription = null)
                                },
                                supportingText = {
                                    Text("Keep default for github.com, or enter your GitHub Enterprise /api/v3 URL.")
                                },
                            )
                            errorMessage?.let { err ->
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
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = {
                                        val cleanToken = tokenInput.trim()
                                        val cleanBase = apiBaseUrlInput.trim()
                                            .ifEmpty { GitHubConfig.DEFAULT_GITHUB_API_BASE_URL }
                                        if (cleanToken.isEmpty()) {
                                            errorMessage = "Please enter a GitHub Personal Access Token."
                                            return@Button
                                        }
                                        verifying = true
                                        errorMessage = null
                                        scope.launch {
                                            runCatching {
                                                gitHubClient.verifyToken(cleanToken, cleanBase)
                                            }.onSuccess { user ->
                                                settingsStore.update { current ->
                                                    current.copy(
                                                        gitHubConfig = GitHubConfig(
                                                            accessToken = cleanToken,
                                                            apiBaseUrl = cleanBase,
                                                            login = user.login,
                                                            displayName = user.name,
                                                            avatarUrl = user.avatarUrl,
                                                            scopes = user.scopes,
                                                        )
                                                    )
                                                }
                                                toaster.show("Connected as @${user.login}", type = ToastType.Success)
                                            }.onFailure { err ->
                                                errorMessage = err.message ?: "Verification failed"
                                                toaster.show("GitHub verification failed", type = ToastType.Error)
                                            }
                                            verifying = false
                                        }
                                    },
                                    enabled = !verifying,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    if (verifying) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                        )
                                    } else {
                                        Text("Verify & Save")
                                    }
                                }
                                if (config.isConnected || config.accessToken.isNotBlank()) {
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                settingsStore.update { current ->
                                                    current.copy(gitHubConfig = GitHubConfig())
                                                }
                                                tokenInput = ""
                                                apiBaseUrlInput = GitHubConfig.DEFAULT_GITHUB_API_BASE_URL
                                                errorMessage = null
                                                toaster.show("GitHub disconnected", type = ToastType.Info)
                                            }
                                        },
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            contentColor = MaterialTheme.colorScheme.error,
                                        ),
                                    ) {
                                        Icon(HugeIcons.Delete01, contentDescription = null, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                            FilledTonalButton(
                                onClick = { context.openUrl("https://github.com/settings/personal-access-tokens/new") },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(HugeIcons.Github, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(
                                    text = "  Create Fine-Grained Token on GitHub",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                    item(
                        leadingContent = {
                            CardGroupIcon(HugeIcons.CheckList, containerColor = containerColor, contentColor = contentColor)
                        },
                        headlineContent = { Text("Recommended Token Permissions") },
                        supportingContent = {
                            Text(
                                "Fine-grained PAT: Contents (Read & Write), Pull requests (Read & Write), " +
                                    "Actions (Read-only), Metadata (Read-only). Classic PAT: repo + workflow."
                            )
                        },
                    )
                }
            }

            item("safety") {
                val containerColor = MaterialTheme.colorScheme.secondaryContainer
                val contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                CardGroup(title = { Text("Safety Guarantees") }) {
                    item(
                        leadingContent = {
                            CardGroupIcon(HugeIcons.Tick02, containerColor = containerColor, contentColor = contentColor)
                        },
                        headlineContent = { Text("No direct push to main / master") },
                        supportingContent = {
                            Text("Commits to main, master, trunk, the repo's default branch, or protected branches are hard-blocked.")
                        },
                    )
                    item(
                        leadingContent = {
                            CardGroupIcon(HugeIcons.Tick02, containerColor = containerColor, contentColor = contentColor)
                        },
                        headlineContent = { Text("Diff preview & approval gate") },
                        supportingContent = {
                            Text("AI agent stages edits locally; you inspect the unified diff and approve before any commit or PR is created.")
                        },
                    )
                    item(
                        leadingContent = {
                            CardGroupIcon(HugeIcons.Tick02, containerColor = containerColor, contentColor = contentColor)
                        },
                        headlineContent = { Text("Automatic secret scanning") },
                        supportingContent = {
                            Text("Staged changes are scanned for tokens, API keys, and private keys before committing to GitHub.")
                        },
                    )
                }
            }
        }
    }
}
