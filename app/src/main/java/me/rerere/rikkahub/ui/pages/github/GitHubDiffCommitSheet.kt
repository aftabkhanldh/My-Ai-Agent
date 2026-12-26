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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.GitFork
import me.rerere.hugeicons.stroke.Tick02
import me.rerere.rikkahub.data.github.GitHubApiClient
import me.rerere.rikkahub.data.github.GitHubBranchGuard
import me.rerere.rikkahub.data.github.GitHubChangeType
import me.rerere.rikkahub.data.github.GitHubCommitResult
import me.rerere.rikkahub.data.github.GitHubConfig
import me.rerere.rikkahub.data.github.GitHubPullRequest
import me.rerere.rikkahub.data.github.GitHubRepoRef
import me.rerere.rikkahub.data.github.GitHubSecretScanner
import me.rerere.rikkahub.data.github.GitHubStagingStore
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.utils.openUrl
import me.rerere.ui.richtext.DiffAddedColor
import me.rerere.ui.richtext.DiffRemovedColor
import me.rerere.ui.richtext.DiffView
import me.rerere.ui.toast.ToastType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitHubDiffCommitSheet(
    conversationId: String,
    repoFullName: String,
    branch: String,
    baseBranch: String,
    gitHubConfig: GitHubConfig,
    gitHubClient: GitHubApiClient,
    stagingStore: GitHubStagingStore,
    onOpenRepoPicker: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    val context = LocalContext.current

    val changesFlow = remember(conversationId, repoFullName, branch) {
        stagingStore.observeChanges(conversationId, repoFullName, branch)
    }
    val changes by changesFlow.collectAsState()
    val totals = remember(changes) { stagingStore.totalStats(changes) }
    val branchCheck = remember(branch, baseBranch) {
        GitHubBranchGuard.checkCommitAllowed(targetBranch = branch, repoDefaultBranch = baseBranch)
    }
    val secretFindings = remember(changes) { GitHubSecretScanner.scanChanges(changes) }

    var commitMessage by remember { mutableStateOf("") }
    var committing by remember { mutableStateOf(false) }
    var commitResult by remember { mutableStateOf<GitHubCommitResult?>(null) }
    var prTitle by remember { mutableStateOf("") }
    var prBody by remember { mutableStateOf("") }
    var creatingPr by remember { mutableStateOf(false) }
    var createdPr by remember { mutableStateOf<GitHubPullRequest?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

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
                Column(modifier = Modifier.weight(1f)) {
                    Text("Diff Preview & Commit", style = MaterialTheme.typography.titleLargeEmphasized)
                    Text(
                        "$repoFullName · $branch",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (changes.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("+${totals.additions}", color = DiffAddedColor, style = MaterialTheme.typography.labelMedium)
                        Text("-${totals.deletions}", color = DiffRemovedColor, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            if (commitResult != null) {
                val result = commitResult!!
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(HugeIcons.Tick02, contentDescription = null)
                            Text(
                                "Committed ${result.fileCount} file(s)",
                                style = MaterialTheme.typography.titleMediumEmphasized,
                            )
                        }
                        Text(
                            "${result.commitSha.take(8)} on ${result.branch}: ${result.message}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                        FilledTonalButton(
                            onClick = { context.openUrl(result.htmlUrl) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("View Commit on GitHub")
                        }
                    }
                }

                if (createdPr != null) {
                    val pr = createdPr!!
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("PR #${pr.number} Created", style = MaterialTheme.typography.titleMediumEmphasized)
                            Text(pr.title, style = MaterialTheme.typography.bodySmall)
                            Button(
                                onClick = { context.openUrl(pr.htmlUrl) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(HugeIcons.GitFork, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text("  Open Pull Request")
                            }
                        }
                    }
                } else {
                    Text("Open Pull Request → $baseBranch", style = MaterialTheme.typography.labelLarge)
                    OutlinedTextField(
                        value = prTitle,
                        onValueChange = { prTitle = it },
                        label = { Text("PR Title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = prBody,
                        onValueChange = { prBody = it },
                        label = { Text("PR Summary (optional)") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        enabled = !creatingPr && prTitle.isNotBlank(),
                        onClick = {
                            val ref = GitHubRepoRef.parse(repoFullName) ?: return@Button
                            creatingPr = true
                            scope.launch {
                                runCatching {
                                    gitHubClient.createPullRequest(
                                        config = gitHubConfig,
                                        repo = ref,
                                        title = prTitle.trim(),
                                        body = prBody.trim(),
                                        head = branch,
                                        base = baseBranch,
                                    )
                                }.onSuccess { pr ->
                                    createdPr = pr
                                    toaster.show("Opened PR #${pr.number}", type = ToastType.Success)
                                }.onFailure { err ->
                                    errorMessage = err.message ?: "Failed to create PR"
                                }
                                creatingPr = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (creatingPr) "Creating PR…" else "Create Pull Request")
                    }
                }
                errorMessage?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                return@Column
            }

            if (changes.isEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "No staged edits yet. Ask the AI agent to inspect and stage changes in $repoFullName.",
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                return@Column
            }

            if (branchCheck is GitHubBranchGuard.CheckResult.Blocked) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(HugeIcons.Alert01, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(branchCheck.reason, style = MaterialTheme.typography.bodySmall)
                        }
                        FilledTonalButton(onClick = {
                            onDismiss()
                            onOpenRepoPicker()
                        }) {
                            Text("Switch / Create Feature Branch")
                        }
                    }
                }
            }

            if (secretFindings.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            "Commit blocked: possible secret detected",
                            style = MaterialTheme.typography.titleSmallEmphasized,
                        )
                        secretFindings.take(5).forEach { finding ->
                            Text(
                                "${finding.path}:${finding.lineNumber} — ${finding.ruleName}: ${finding.redactedPreview}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(changes, key = { it.path }) { change ->
                    val tag = when (change.changeType) {
                        GitHubChangeType.CREATE -> "NEW"
                        GitHubChangeType.EDIT -> "EDIT"
                        GitHubChangeType.DELETE -> "DELETE"
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    "[$tag]",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = when (change.changeType) {
                                        GitHubChangeType.CREATE -> DiffAddedColor
                                        GitHubChangeType.DELETE -> DiffRemovedColor
                                        GitHubChangeType.EDIT -> MaterialTheme.colorScheme.primary
                                    },
                                )
                                Text(
                                    change.path,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text("+${change.additions}", color = DiffAddedColor, style = MaterialTheme.typography.labelSmall)
                                Text("-${change.deletions}", color = DiffRemovedColor, style = MaterialTheme.typography.labelSmall)
                                IconButton(
                                    onClick = { stagingStore.discard(conversationId, repoFullName, branch, change.path) },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(
                                        HugeIcons.Delete01,
                                        contentDescription = "Discard ${change.path}",
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                            DiffView(
                                diff = change.unifiedDiff,
                                modifier = Modifier.fillMaxWidth(),
                                maxLines = 140,
                                showFileHeader = false,
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = commitMessage,
                onValueChange = {
                    commitMessage = it
                    errorMessage = null
                },
                label = { Text("Commit message") },
                placeholder = { Text("Describe your change…") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            errorMessage?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            val canCommit = branchCheck is GitHubBranchGuard.CheckResult.Allowed &&
                secretFindings.isEmpty() &&
                commitMessage.isNotBlank() &&
                !committing

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { stagingStore.clear(conversationId, repoFullName, branch) },
                    enabled = !committing,
                ) {
                    Text("Discard All")
                }
                Button(
                    enabled = canCommit,
                    onClick = {
                        val ref = GitHubRepoRef.parse(repoFullName) ?: return@Button
                        committing = true
                        errorMessage = null
                        val snapshot = changes.toList()
                        val msg = commitMessage.trim()
                        scope.launch {
                            runCatching {
                                gitHubClient.commitChangesAtomic(
                                    config = gitHubConfig,
                                    repo = ref,
                                    branch = branch,
                                    repoDefaultBranch = baseBranch,
                                    commitMessage = msg,
                                    changes = snapshot,
                                )
                            }.onSuccess { result ->
                                stagingStore.clear(conversationId, repoFullName, branch)
                                commitResult = result
                                prTitle = msg
                                prBody = "Committed ${result.fileCount} file(s) from RUAK AGENT (${result.commitSha.take(8)})."
                                toaster.show("Committed to $branch", type = ToastType.Success)
                            }.onFailure { err ->
                                errorMessage = err.message ?: "Commit failed"
                                toaster.show("Commit failed", type = ToastType.Error)
                            }
                            committing = false
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    if (committing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text("Approve & Commit")
                    }
                }
            }
        }
    }
}
