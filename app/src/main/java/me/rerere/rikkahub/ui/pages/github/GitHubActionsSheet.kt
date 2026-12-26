package me.rerere.rikkahub.ui.pages.github

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.Bug01
import me.rerere.hugeicons.stroke.Play
import me.rerere.hugeicons.stroke.Refresh03
import me.rerere.hugeicons.stroke.Tick02
import me.rerere.rikkahub.data.github.GitHubApiClient
import me.rerere.rikkahub.data.github.GitHubConfig
import me.rerere.rikkahub.data.github.GitHubRepoRef
import me.rerere.rikkahub.data.github.GitHubWorkflowJob
import me.rerere.rikkahub.data.github.GitHubWorkflowRun
import me.rerere.rikkahub.utils.openUrl

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitHubActionsSheet(
    repoFullName: String,
    branch: String?,
    gitHubConfig: GitHubConfig,
    gitHubClient: GitHubApiClient,
    onSendErrorToAgent: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val repoRef = remember(repoFullName) { GitHubRepoRef.parse(repoFullName) }

    var filterCurrentBranch by remember { mutableStateOf(!branch.isNullOrBlank()) }
    var runs by remember { mutableStateOf<List<GitHubWorkflowRun>>(emptyList()) }
    var loadingRuns by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var selectedRun by remember { mutableStateOf<GitHubWorkflowRun?>(null) }
    var jobs by remember { mutableStateOf<List<GitHubWorkflowJob>>(emptyList()) }
    var loadingJobs by remember { mutableStateOf(false) }

    var logTitle by remember { mutableStateOf<String?>(null) }
    var logContent by remember { mutableStateOf<String?>(null) }
    var loadingLogs by remember { mutableStateOf(false) }

    fun loadRuns() {
        val ref = repoRef ?: return
        loadingRuns = true
        errorMessage = null
        scope.launch {
            runCatching {
                gitHubClient.listWorkflowRuns(
                    config = gitHubConfig,
                    repo = ref,
                    branch = if (filterCurrentBranch) branch else null,
                    perPage = 25,
                )
            }.onSuccess {
                runs = it
            }.onFailure {
                errorMessage = it.message ?: "Failed to load workflow runs"
            }
            loadingRuns = false
        }
    }

    fun openRun(run: GitHubWorkflowRun) {
        val ref = repoRef ?: return
        selectedRun = run
        jobs = emptyList()
        logTitle = null
        logContent = null
        loadingJobs = true
        scope.launch {
            runCatching {
                gitHubClient.listWorkflowJobs(gitHubConfig, ref, run.id)
            }.onSuccess {
                jobs = it
            }.onFailure {
                errorMessage = it.message ?: "Failed to load jobs"
            }
            loadingJobs = false
        }
    }

    LaunchedEffect(repoFullName, filterCurrentBranch) {
        loadRuns()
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
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (selectedRun != null) {
                    IconButton(onClick = {
                        if (logContent != null) {
                            logContent = null
                            logTitle = null
                        } else {
                            selectedRun = null
                        }
                    }) {
                        Icon(HugeIcons.ArrowLeft01, contentDescription = "Back")
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = logTitle ?: selectedRun?.let { "Run #${it.runNumber}" } ?: "GitHub Actions",
                        style = MaterialTheme.typography.titleLargeEmphasized,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = repoFullName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (selectedRun == null) {
                    IconButton(onClick = { loadRuns() }, enabled = !loadingRuns) {
                        Icon(HugeIcons.Refresh03, contentDescription = "Refresh runs")
                    }
                }
            }

            errorMessage?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(err, modifier = Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall)
                }
            }

            val activeRun = selectedRun
            when {
                logContent != null && activeRun != null -> {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                    ) {
                        SelectionContainer {
                            Text(
                                text = logContent.orEmpty(),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                modifier = Modifier
                                    .verticalScroll(rememberScrollState())
                                    .horizontalScroll(rememberScrollState())
                                    .padding(10.dp),
                            )
                        }
                    }
                    Button(
                        onClick = {
                            val prompt = buildString {
                                appendLine("Fix the failing GitHub Actions run in `$repoFullName` (branch `${activeRun.headBranch}`, run #${activeRun.runNumber}, `${activeRun.name}`).")
                                appendLine("Log excerpt (${logTitle ?: "run logs"}):")
                                appendLine("```")
                                appendLine(logContent.orEmpty().take(8000))
                                appendLine("```")
                                appendLine("Inspect the relevant files, stage the minimal fix with diffs, and wait for my approval before committing.")
                            }
                            onSendErrorToAgent(prompt)
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(HugeIcons.Bug01, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("  Send Error to AI Agent to Fix")
                    }
                }

                activeRun != null -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilledTonalButton(
                            onClick = {
                                val ref = repoRef ?: return@FilledTonalButton
                                loadingLogs = true
                                errorMessage = null
                                scope.launch {
                                    runCatching {
                                        gitHubClient.getWorkflowRunLogs(gitHubConfig, ref, activeRun.id)
                                    }.onSuccess { text ->
                                        logTitle = "Run #${activeRun.runNumber} Logs"
                                        logContent = text
                                    }.onFailure {
                                        errorMessage = it.message ?: "Failed to download run logs"
                                    }
                                    loadingLogs = false
                                }
                            },
                            enabled = !loadingLogs,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (loadingLogs) "Loading…" else "View Full Run Logs")
                        }
                        OutlinedButton(onClick = { context.openUrl(activeRun.htmlUrl) }) {
                            Text("Open")
                        }
                    }

                    if (loadingJobs) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            CircularProgressIndicator()
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 320.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(jobs, key = { it.id }) { job ->
                                val failed = job.conclusion == "failure"
                                Surface(
                                    color = if (failed) {
                                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    },
                                    shape = MaterialTheme.shapes.medium,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Icon(
                                                imageVector = runStatusIcon(job.status, job.conclusion),
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                                tint = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(job.name, style = MaterialTheme.typography.titleSmall)
                                                Text(
                                                    job.conclusion ?: job.status,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            FilledTonalButton(
                                                onClick = {
                                                    val ref = repoRef ?: return@FilledTonalButton
                                                    loadingLogs = true
                                                    errorMessage = null
                                                    scope.launch {
                                                        runCatching {
                                                            gitHubClient.getJobLogs(gitHubConfig, ref, job.id)
                                                        }.onSuccess { text ->
                                                            logTitle = job.name
                                                            logContent = text
                                                        }.onFailure {
                                                            errorMessage = it.message ?: "Failed to load job logs"
                                                        }
                                                        loadingLogs = false
                                                    }
                                                },
                                                enabled = !loadingLogs,
                                            ) {
                                                Text("Logs")
                                            }
                                        }
                                        val failedSteps = job.steps.filter { it.conclusion == "failure" }
                                        failedSteps.forEach { step ->
                                            Text(
                                                "✕ Step ${step.number}: ${step.name}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.error,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                else -> {
                    if (!branch.isNullOrBlank()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = filterCurrentBranch,
                                onClick = { filterCurrentBranch = true },
                                label = { Text(branch) },
                            )
                            FilterChip(
                                selected = !filterCurrentBranch,
                                onClick = { filterCurrentBranch = false },
                                label = { Text("All branches") },
                            )
                        }
                    }

                    if (loadingRuns) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            CircularProgressIndicator()
                        }
                    } else if (runs.isEmpty()) {
                        Text(
                            "No workflow runs found.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 16.dp),
                        )
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                            items(runs, key = { it.id }) { run ->
                                val isFailure = run.conclusion == "failure"
                                Surface(
                                    onClick = { openRun(run) },
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surface,
                                ) {
                                    ListItem(
                                        leadingContent = {
                                            Icon(
                                                imageVector = runStatusIcon(run.status, run.conclusion),
                                                contentDescription = null,
                                                tint = when (run.conclusion) {
                                                    "success" -> MaterialTheme.colorScheme.primary
                                                    "failure" -> MaterialTheme.colorScheme.error
                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                            )
                                        },
                                        headlineContent = {
                                            Text(
                                                "${run.name} #${run.runNumber}",
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        },
                                        supportingContent = {
                                            Text(
                                                "${run.headBranch} · ${run.headSha.take(7)} · ${run.conclusion ?: run.status}",
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                color = if (isFailure) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun runStatusIcon(status: String, conclusion: String?) = when {
    conclusion == "success" -> HugeIcons.Tick02
    conclusion == "failure" -> HugeIcons.Alert01
    status == "in_progress" || status == "queued" -> HugeIcons.Play
    else -> HugeIcons.Bug01
}
