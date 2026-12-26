package me.rerere.rikkahub.ui.pages.github

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.hugeicons.stroke.GitFork
import me.rerere.hugeicons.stroke.Github
import me.rerere.hugeicons.stroke.Refresh03
import me.rerere.hugeicons.stroke.Search01
import me.rerere.hugeicons.stroke.Tick02
import me.rerere.rikkahub.data.github.GitHubApiClient
import me.rerere.rikkahub.data.github.GitHubBranch
import me.rerere.rikkahub.data.github.GitHubBranchGuard
import me.rerere.rikkahub.data.github.GitHubConfig
import me.rerere.rikkahub.data.github.GitHubRepo
import me.rerere.rikkahub.data.github.GitHubRepoRef
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.ui.toast.ToastType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitHubRepoBranchSheet(
    gitHubConfig: GitHubConfig,
    gitHubClient: GitHubApiClient,
    currentRepo: String?,
    currentBranch: String?,
    currentBaseBranch: String?,
    currentAgentEnabled: Boolean,
    onSelect: (repo: String?, branch: String?, baseBranch: String?, agentEnabled: Boolean) -> Unit,
    onOpenGitHubSettings: () -> Unit,
    onCreateNewProject: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current

    var repos by remember { mutableStateOf<List<GitHubRepo>>(emptyList()) }
    var repoFilter by remember { mutableStateOf("") }
    var loadingRepos by remember { mutableStateOf(false) }
    var repoError by remember { mutableStateOf<String?>(null) }

    var selectedRepo by remember { mutableStateOf<GitHubRepo?>(null) }
    var branches by remember { mutableStateOf<List<GitHubBranch>>(emptyList()) }
    var loadingBranches by remember { mutableStateOf(false) }
    var selectedBranch by remember { mutableStateOf(currentBranch.orEmpty()) }
    var agentEnabled by remember(currentRepo, currentAgentEnabled) {
        mutableStateOf(if (currentRepo.isNullOrBlank()) true else currentAgentEnabled)
    }

    var showCreateBranch by remember { mutableStateOf(false) }
    var newBranchName by remember { mutableStateOf(GitHubBranchGuard.suggestFeatureBranch()) }
    var creatingBranch by remember { mutableStateOf(false) }

    fun loadRepos() {
        if (!gitHubConfig.isConnected) return
        loadingRepos = true
        repoError = null
        scope.launch {
            runCatching {
                val all = mutableListOf<GitHubRepo>()
                for (page in 1..3) {
                    val batch = gitHubClient.listRepos(gitHubConfig, page = page, perPage = 100)
                    all.addAll(batch)
                    if (batch.size < 100) break
                }
                all
            }.onSuccess { list ->
                repos = list
                if (selectedRepo == null && !currentRepo.isNullOrBlank()) {
                    selectedRepo = list.firstOrNull { it.fullName.equals(currentRepo, ignoreCase = true) }
                }
            }.onFailure { err ->
                repoError = err.message ?: "Failed to load repositories"
            }
            loadingRepos = false
        }
    }

    fun loadBranchesFor(repo: GitHubRepo) {
        val ref = GitHubRepoRef.parse(repo.fullName) ?: return
        val expectedRepo = repo.fullName
        branches = emptyList()
        loadingBranches = true
        scope.launch {
            runCatching {
                gitHubClient.listBranches(gitHubConfig, ref)
            }.onSuccess { list ->
                if (selectedRepo?.fullName != expectedRepo) return@onSuccess
                branches = list
                if (selectedBranch.isBlank() || list.none { it.name == selectedBranch }) {
                    selectedBranch = if (repo.fullName == currentRepo && !currentBranch.isNullOrBlank()) {
                        currentBranch
                    } else {
                        repo.defaultBranch
                    }
                }
            }.onFailure { err ->
                if (selectedRepo?.fullName == expectedRepo) {
                    toaster.show(err.message ?: "Failed to load branches", type = ToastType.Error)
                }
            }
            if (selectedRepo?.fullName == expectedRepo) {
                loadingBranches = false
            }
        }
    }

    LaunchedEffect(gitHubConfig.isConnected) {
        if (gitHubConfig.isConnected) loadRepos()
    }

    LaunchedEffect(selectedRepo?.fullName) {
        selectedRepo?.let { loadBranchesFor(it) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(HugeIcons.Github, contentDescription = null)
                    Text("GitHub Repo & Branch", style = MaterialTheme.typography.titleLargeEmphasized)
                }
                if (gitHubConfig.isConnected) {
                    IconButton(onClick = { loadRepos() }, enabled = !loadingRepos) {
                        Icon(HugeIcons.Refresh03, contentDescription = "Refresh repositories")
                    }
                }
            }

            if (!gitHubConfig.isConnected) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("GitHub is not connected", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Add a Personal Access Token in GitHub settings to select repositories and enable Agent mode.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = {
                                onDismiss()
                                onOpenGitHubSettings()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Open GitHub Settings")
                        }
                    }
                }
                return@Column
            }

            val activeRepo = selectedRepo
            if (activeRepo == null) {
                OutlinedTextField(
                    value = repoFilter,
                    onValueChange = { repoFilter = it },
                    placeholder = { Text("Search repositories…") },
                    singleLine = true,
                    leadingIcon = { Icon(HugeIcons.Search01, contentDescription = null) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (onCreateNewProject != null) {
                    FilledTonalButton(
                        onClick = {
                            onDismiss()
                            onCreateNewProject()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(HugeIcons.Add01, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("  New Project Repository")
                    }
                }
                if (loadingRepos) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                } else if (repoError != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(repoError.orEmpty(), modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    val filtered = remember(repos, repoFilter) {
                        val q = repoFilter.trim().lowercase()
                        if (q.isEmpty()) repos else repos.filter {
                            it.fullName.lowercase().contains(q) || it.description.lowercase().contains(q)
                        }
                    }
                    if (filtered.isEmpty()) {
                        Text(
                            "No matching repositories found.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 16.dp),
                        )
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                            items(filtered, key = { it.fullName }) { repo ->
                                val isActive = repo.fullName.equals(currentRepo, ignoreCase = true)
                                Surface(
                                    onClick = {
                                        selectedRepo = repo
                                        selectedBranch = if (isActive && !currentBranch.isNullOrBlank()) {
                                            currentBranch
                                        } else {
                                            repo.defaultBranch
                                        }
                                    },
                                    color = if (isActive) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    },
                                    shape = MaterialTheme.shapes.medium,
                                ) {
                                    ListItem(
                                        headlineContent = {
                                            Text(
                                                repo.fullName,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        },
                                        supportingContent = {
                                            val updated = repo.updatedAt.take(10).takeIf { it.length == 10 }
                                            val meta = listOfNotNull(
                                                if (isActive) "Active" else null,
                                                if (repo.isPrivate) "Private" else "Public",
                                                repo.language,
                                                updated?.let { "Updated $it" },
                                                "branch: ${repo.defaultBranch}",
                                            ).joinToString(" · ")
                                            Text(
                                                text = if (repo.description.isNotBlank()) "${repo.description} · $meta" else meta,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        },
                                        leadingContent = {
                                            Icon(
                                                HugeIcons.Github,
                                                contentDescription = null,
                                                tint = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        },
                                        trailingContent = if (isActive) {
                                            { Icon(HugeIcons.Tick02, contentDescription = "Active", tint = MaterialTheme.colorScheme.primary) }
                                        } else null,
                                    )
                                }
                            }
                        }
                    }
                }
                if (!currentRepo.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = {
                            onSelect(null, null, null, false)
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Detach Current Repo ($currentRepo)")
                    }
                }
            } else {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(activeRepo.fullName, style = MaterialTheme.typography.titleMediumEmphasized)
                            Text(
                                "Default branch: ${activeRepo.defaultBranch}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(onClick = { selectedRepo = null }) {
                            Text("Change Repo")
                        }
                    }
                }

                if (loadingBranches) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                } else {
                    Text("Branch", style = MaterialTheme.typography.labelLarge)
                    LazyColumn(modifier = Modifier.heightIn(max = 220.dp)) {
                        items(branches, key = { it.name }) { branch ->
                            val isProtected = branch.isProtected ||
                                GitHubBranchGuard.isProtectedBranch(branch.name, activeRepo.defaultBranch)
                            Surface(
                                onClick = { selectedBranch = branch.name },
                                color = if (branch.name == selectedBranch) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                                shape = MaterialTheme.shapes.medium,
                            ) {
                                ListItem(
                                    headlineContent = { Text(branch.name) },
                                    supportingContent = {
                                        val tags = buildList {
                                            if (branch.name == activeRepo.defaultBranch) add("Default")
                                            if (isProtected) add("Protected (commit blocked)")
                                            add(branch.sha.take(7))
                                        }
                                        Text(tags.joinToString(" · "))
                                    },
                                    leadingContent = { Icon(HugeIcons.GitFork, contentDescription = null) },
                                    trailingContent = if (branch.name == selectedBranch) {
                                        { Icon(HugeIcons.Tick02, contentDescription = "Selected") }
                                    } else null,
                                )
                            }
                        }
                    }
                }

                if (showCreateBranch) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = newBranchName,
                            onValueChange = { newBranchName = it },
                            label = { Text("New branch from ${selectedBranch.ifBlank { activeRepo.defaultBranch }}") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            enabled = !creatingBranch && newBranchName.isNotBlank(),
                            onClick = {
                                val ref = GitHubRepoRef.parse(activeRepo.fullName) ?: return@Button
                                creatingBranch = true
                                scope.launch {
                                    runCatching {
                                        gitHubClient.createBranch(
                                            config = gitHubConfig,
                                            repo = ref,
                                            newBranchName = newBranchName.trim(),
                                            fromBranch = selectedBranch.ifBlank { activeRepo.defaultBranch },
                                        )
                                    }.onSuccess { created ->
                                        branches = (listOf(created) + branches).distinctBy { it.name }
                                        selectedBranch = created.name
                                        showCreateBranch = false
                                        toaster.show("Created branch '${created.name}'", type = ToastType.Success)
                                    }.onFailure { err ->
                                        toaster.show(err.message ?: "Branch creation failed", type = ToastType.Error)
                                    }
                                    creatingBranch = false
                                }
                            },
                        ) {
                            Text(if (creatingBranch) "…" else "Create")
                        }
                    }
                } else {
                    FilledTonalButton(
                        onClick = {
                            newBranchName = GitHubBranchGuard.suggestFeatureBranch()
                            showCreateBranch = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(HugeIcons.Add01, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("  Create Feature Branch")
                    }
                }

                if (selectedBranch.isNotBlank() &&
                    GitHubBranchGuard.isProtectedBranch(selectedBranch, activeRepo.defaultBranch)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(HugeIcons.Alert01, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(
                                "Reading, searching & Actions work on '$selectedBranch'. Direct commits are blocked — create a feature branch to push changes.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Enable Coding Agent Tools", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Lets the selected model read, search, stage diffs, check Actions & propose PRs.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = agentEnabled, onCheckedChange = { agentEnabled = it })
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!currentRepo.isNullOrBlank()) {
                        OutlinedButton(
                            onClick = {
                                onSelect(null, null, null, false)
                                onDismiss()
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Detach")
                        }
                    }
                    Button(
                        enabled = selectedBranch.isNotBlank(),
                        onClick = {
                            onSelect(
                                activeRepo.fullName,
                                selectedBranch,
                                activeRepo.defaultBranch.ifBlank { currentBaseBranch ?: "main" },
                                agentEnabled,
                            )
                            onDismiss()
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Attach Repo")
                    }
                }
            }
        }
    }
}
