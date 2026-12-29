package me.rerere.rikkahub.ui.pages.github

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.hugeicons.stroke.CloudServer
import me.rerere.hugeicons.stroke.ComputerTerminal01
import me.rerere.hugeicons.stroke.Earth
import me.rerere.hugeicons.stroke.Play
import me.rerere.hugeicons.stroke.Refresh01
import me.rerere.hugeicons.stroke.Stop
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.github.CodespaceInfo
import me.rerere.rikkahub.data.github.CodespacesApiClient
import me.rerere.rikkahub.data.github.GitHubApiClient
import me.rerere.rikkahub.data.github.GitHubConfig
import me.rerere.rikkahub.data.github.GitHubRepoRef
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.ui.toast.ToastType

/**
 * Direct "Open in Codespace" escape hatch sheet shared by the GitHub tab, Chat Active Repo Pill,
 * and Agents tab. Supports starting/opening existing Codespaces natively via the RUAK bridge,
 * stopping to conserve free monthly hours, and creating a new 2-core Codespace if none exists.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GitHubCodespaceQuickSheet(
    repoFullName: String,
    branch: String?,
    gitHubConfig: GitHubConfig,
    gitHubClient: GitHubApiClient,
    codespacesClient: CodespacesApiClient,
    onOpenGitHubSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val navController = LocalNavController.current
    val toaster = LocalToaster.current

    var codespaces by remember { mutableStateOf<List<CodespaceInfo>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busyAction by remember { mutableStateOf<String?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        if (!gitHubConfig.isConnected) {
            loading = false
            return
        }
        scope.launch {
            loading = true
            errorMsg = null
            codespacesClient.listCodespacesForRepo(gitHubConfig, repoFullName)
                .onSuccess { list -> codespaces = list }
                .onFailure { err -> errorMsg = err.message ?: "Failed to check Codespaces" }
            loading = false
        }
    }

    LaunchedEffect(repoFullName, gitHubConfig.isConnected) {
        refresh()
    }

    LaunchedEffect(codespaces, gitHubConfig.isConnected) {
        if (gitHubConfig.isConnected && codespaces.any { it.isTransitioning }) {
            delay(5000L)
            codespacesClient.listCodespacesForRepo(gitHubConfig, repoFullName)
                .onSuccess { list -> codespaces = list }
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(HugeIcons.CloudServer, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column {
                        Text(
                            "Open in Codespace",
                            style = MaterialTheme.typography.titleLargeEmphasized,
                        )
                        Text(
                            text = buildString {
                                append(repoFullName)
                                if (!branch.isNullOrBlank()) append(" ($branch)")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (gitHubConfig.isConnected) {
                    IconButton(onClick = { refresh() }, enabled = !loading && busyAction == null) {
                        Icon(HugeIcons.Refresh01, contentDescription = "Refresh Codespaces")
                    }
                }
            }

            if (!gitHubConfig.isConnected) {
                Text(
                    "Sign in to GitHub first so RUAK AGENT can check and launch Codespaces.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = {
                        onDismiss()
                        onOpenGitHubSettings()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Sign in with GitHub")
                }
                return@Column
            }

            errorMsg?.let { err ->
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

            if (loading) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Checking Codespaces for $repoFullName…", style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                if (codespaces.isEmpty() && errorMsg == null) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "No Codespace yet for this repo",
                                style = MaterialTheme.typography.titleSmallEmphasized,
                            )
                            Text(
                                "Creates a 2-core free-tier machine (30-min idle timeout). If the repo has .devcontainer/devcontainer.json it uses it automatically; otherwise GitHub's default cloud IDE opens.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                codespaces.forEach { cs ->
                    val stateColor = when {
                        cs.isAvailable -> MaterialTheme.colorScheme.primary
                        cs.isTransitioning -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        cs.displayName,
                                        style = MaterialTheme.typography.titleSmallEmphasized,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val meta = listOfNotNull(
                                        cs.branch.takeIf { it.isNotBlank() },
                                        cs.machineDisplayName.takeIf { it.isNotBlank() },
                                    ).joinToString(" · ")
                                    if (meta.isNotBlank()) {
                                        Text(
                                            meta,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                                    Button(
                                        enabled = busyAction == null,
                                        onClick = {
                                            busyAction = cs.name
                                            errorMsg = null
                                            scope.launch {
                                                codespacesClient.startCodespace(gitHubConfig, cs.name)
                                                    .onSuccess { updated ->
                                                        codespaces = codespaces.map {
                                                            if (it.name == updated.name) updated else it
                                                        }
                                                        onDismiss()
                                                        navController.navigate(Screen.CodespacePanel)
                                                        toaster.show("Starting ${cs.displayName} in native panel…", type = ToastType.Success)
                                                    }
                                                    .onFailure { err -> errorMsg = err.message }
                                                busyAction = null
                                            }
                                        },
                                    ) {
                                        if (busyAction == cs.name) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        } else {
                                            Icon(HugeIcons.Play, contentDescription = null, modifier = Modifier.size(16.dp))
                                        }
                                        Spacer(Modifier.width(6.dp))
                                        Text("Start & Open Panel")
                                    }
                                } else {
                                    Button(
                                        enabled = busyAction == null,
                                        onClick = {
                                            onDismiss()
                                            navController.navigate(Screen.CodespacePanel)
                                        },
                                    ) {
                                        Icon(HugeIcons.Earth, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Open Native Panel")
                                    }
                                    if (cs.isAvailable) {
                                        FilledTonalButton(
                                            enabled = busyAction == null,
                                            onClick = {
                                                onDismiss()
                                                navController.navigate(Screen.NativeTerminal("main", agentMode = false))
                                            },
                                        ) {
                                            Icon(HugeIcons.ComputerTerminal01, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Native Terminal")
                                        }
                                    }
                                    if (cs.isAvailable || cs.isTransitioning) {
                                        OutlinedButton(
                                            enabled = busyAction == null,
                                            onClick = {
                                                busyAction = cs.name
                                                errorMsg = null
                                                scope.launch {
                                                    codespacesClient.stopCodespace(gitHubConfig, cs.name)
                                                        .onSuccess { updated ->
                                                            codespaces = codespaces.map {
                                                                if (it.name == updated.name) updated else it
                                                            }
                                                            toaster.show("Stopping ${cs.displayName} to save free hours", type = ToastType.Info)
                                                        }
                                                        .onFailure { err -> errorMsg = err.message }
                                                    busyAction = null
                                                }
                                            },
                                        ) {
                                            Icon(HugeIcons.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Stop Codespace")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Button(
                    enabled = busyAction == null,
                    onClick = {
                        val ref = GitHubRepoRef.parse(repoFullName)
                        if (ref == null) {
                            errorMsg = "Invalid repository name: $repoFullName"
                            return@Button
                        }
                        busyAction = "create"
                        errorMsg = null
                        scope.launch {
                            runCatching {
                                val targetBranch = branch?.takeIf { it.isNotBlank() }
                                    ?: gitHubClient.getRepoDefaultBranch(gitHubConfig, ref)
                                val hasDevcontainer = runCatching {
                                    gitHubClient.readFile(
                                        config = gitHubConfig,
                                        repo = ref,
                                        branch = targetBranch,
                                        path = ".devcontainer/devcontainer.json",
                                    )
                                    true
                                }.getOrDefault(false)
                                val machines = codespacesClient.listMachines(gitHubConfig, ref.owner, ref.repo, targetBranch)
                                    .getOrDefault(emptyList())
                                val twoCore = machines.firstOrNull { it.cpus == 2 } ?: machines.minByOrNull { it.cpus }
                                codespacesClient.createCodespace(
                                    config = gitHubConfig,
                                    owner = ref.owner,
                                    repo = ref.repo,
                                    branch = targetBranch,
                                    machine = twoCore?.name,
                                    devcontainerPath = if (hasDevcontainer) ".devcontainer/devcontainer.json" else null,
                                ).getOrThrow()
                            }.onSuccess { created ->
                                codespaces = listOf(created) + codespaces.filterNot { it.name == created.name }
                                if (created.webUrl.isNotBlank()) {
                                    context.openUrl(created.webUrl)
                                }
                                toaster.show("Codespace created & opening…", type = ToastType.Success)
                            }.onFailure { err ->
                                errorMsg = err.message ?: "Failed to create Codespace"
                            }
                            busyAction = null
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (busyAction == "create") {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Icon(HugeIcons.Add01, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    }
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(if (codespaces.isEmpty()) "Create & Open New Codespace" else "Create Another Codespace (2-core)")
                }

                Text(
                    "Tip: Stop your Codespace when finished to save free monthly GitHub hours (60h/month on 2-core).",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
