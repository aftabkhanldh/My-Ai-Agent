package me.rerere.rikkahub.ui.pages.github

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.rikkahub.data.github.GitHubApiClient
import me.rerere.rikkahub.data.github.GitHubConfig
import me.rerere.rikkahub.data.github.GitHubRepo
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.ui.toast.ToastType

private val GITIGNORE_TEMPLATES = listOf("None", "Kotlin", "Android", "Node", "Python", "Unity", "Godot")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GitHubNewRepoSheet(
    gitHubConfig: GitHubConfig,
    gitHubClient: GitHubApiClient,
    onCreated: (GitHubRepo) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current

    var repoName by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var isPrivate by remember { mutableStateOf(true) }
    var initReadme by remember { mutableStateOf(true) }
    var gitignoreTemplate by remember { mutableStateOf("None") }
    var creating by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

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
            Text(
                text = "New Project Repository",
                style = MaterialTheme.typography.titleLargeEmphasized,
            )
            Text(
                text = "Creates a repository on your GitHub account and binds it as your Active Workspace.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
                value = repoName,
                onValueChange = {
                    repoName = it.replace(' ', '-')
                    errorMsg = null
                },
                label = { Text("Repository Name") },
                placeholder = { Text("e.g. my-android-game") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("Description (optional)") },
                placeholder = { Text("What are you building?") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Private repository", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (isPrivate) "Only you can see this project" else "Visible to everyone on GitHub",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = isPrivate, onCheckedChange = { isPrivate = it })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Initialize with README.md", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Recommended so branches & AI commits work right away",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = initReadme, onCheckedChange = { initReadme = it })
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(".gitignore template", style = MaterialTheme.typography.labelLarge)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    GITIGNORE_TEMPLATES.forEach { tpl ->
                        FilterChip(
                            selected = gitignoreTemplate == tpl,
                            onClick = { gitignoreTemplate = tpl },
                            label = { Text(tpl, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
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

            Button(
                enabled = !creating && repoName.isNotBlank(),
                onClick = {
                    creating = true
                    errorMsg = null
                    scope.launch {
                        runCatching {
                            gitHubClient.createRepository(
                                config = gitHubConfig,
                                name = repoName.trim(),
                                description = description.trim(),
                                isPrivate = isPrivate,
                                autoInit = initReadme || gitignoreTemplate != "None",
                                gitignoreTemplate = gitignoreTemplate.takeIf { it != "None" },
                            )
                        }.onSuccess { created ->
                            toaster.show("Created ${created.fullName}", type = ToastType.Success)
                            onCreated(created)
                        }.onFailure { err ->
                            errorMsg = err.message ?: "Failed to create repository"
                        }
                        creating = false
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                if (creating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    Icon(HugeIcons.Add01, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text("Create Project")
                }
            }
        }
    }
}
