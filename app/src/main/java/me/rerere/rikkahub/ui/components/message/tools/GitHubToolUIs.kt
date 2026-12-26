package me.rerere.rikkahub.ui.components.message.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.ai.ui.DiffMetadata
import me.rerere.ai.ui.metadataAs
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Bug01
import me.rerere.hugeicons.stroke.FileAdd
import me.rerere.hugeicons.stroke.FileEdit
import me.rerere.hugeicons.stroke.FileView
import me.rerere.hugeicons.stroke.GitFork
import me.rerere.hugeicons.stroke.Github
import me.rerere.hugeicons.stroke.Search01
import me.rerere.rikkahub.utils.generateUnifiedDiff
import me.rerere.ui.richtext.DiffAddedColor
import me.rerere.ui.richtext.DiffRemovedColor
import me.rerere.ui.richtext.DiffView
import me.rerere.ui.richtext.parseDiffStats

object GitHubToolUIs {
    val all: List<ToolUIRenderer> = listOf(
        GitHubDiffToolUI("github_stage_edit", "Stage Edit", HugeIcons.FileEdit),
        GitHubDiffToolUI("github_stage_new_file", "Stage New File", HugeIcons.FileAdd),
        GitHubDiffToolUI("github_stage_delete", "Stage Delete", HugeIcons.FileEdit),
        GitHubDiffToolUI("github_preview_diff", "Preview Staged Diff", HugeIcons.FileView),
        SimpleGitHubToolUI("github_repo_info", "GitHub Repo Info", HugeIcons.Github),
        SimpleGitHubToolUI("github_list_branches", "List Branches", HugeIcons.GitFork),
        SimpleGitHubToolUI("github_create_branch", "Create Branch", HugeIcons.GitFork, "branch_name"),
        SimpleGitHubToolUI("github_list_files", "List Repo Files", HugeIcons.FileView, "path"),
        SimpleGitHubToolUI("github_read_file", "Read Repo File", HugeIcons.FileView, "path"),
        SimpleGitHubToolUI("github_search_code", "Search Repo Code", HugeIcons.Search01, "query"),
        SimpleGitHubToolUI("github_commit_and_push", "Commit & Push", HugeIcons.GitFork, "message"),
        SimpleGitHubToolUI("github_create_pr", "Create Pull Request", HugeIcons.GitFork, "title"),
        SimpleGitHubToolUI("github_list_workflow_runs", "Check GitHub Actions", HugeIcons.Bug01),
        SimpleGitHubToolUI("github_get_workflow_logs", "Read Actions Logs", HugeIcons.Bug01, "run_id"),
        SimpleGitHubToolUI("github_get_pr_status", "Check PR Status", HugeIcons.GitFork),
    )
}

private class SimpleGitHubToolUI(
    override val toolName: String,
    private val label: String,
    private val toolIcon: ImageVector,
    private val argKey: String? = null,
) : ToolUIRenderer {
    override fun icon(context: ToolUIContext): ImageVector = toolIcon

    @Composable
    override fun title(context: ToolUIContext): String {
        val detail = argKey?.let { context.arguments.getStringContent(it) }?.takeIf { it.isNotBlank() }
        return if (detail != null) "$label: $detail" else label
    }
}

private class GitHubDiffToolUI(
    override val toolName: String,
    private val label: String,
    private val toolIcon: ImageVector,
) : ToolUIRenderer {
    override fun icon(context: ToolUIContext): ImageVector = toolIcon

    @Composable
    override fun title(context: ToolUIContext): String {
        val path = context.arguments.getStringContent("path")
        return if (!path.isNullOrBlank()) "$label: $path" else label
    }

    private fun diffOf(context: ToolUIContext): String? {
        if (context.tool.isExecuted) {
            return context.tool.output.firstOrNull()?.metadataAs<DiffMetadata>()?.diff
        }
        val path = context.arguments.getStringContent("path") ?: return null
        val oldText = context.arguments.getStringContent("old_text") ?: return null
        val newText = context.arguments.getStringContent("new_text") ?: return null
        return generateUnifiedDiff(oldText, newText, path)
    }

    override fun hasSummary(context: ToolUIContext): Boolean = diffOf(context) != null

    @Composable
    override fun Summary(context: ToolUIContext) {
        val diff = remember(context) { diffOf(context) } ?: return
        val stats = remember(diff) { parseDiffStats(diff) }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("+${stats.additions}", style = MaterialTheme.typography.labelSmall, color = DiffAddedColor)
            Text("-${stats.deletions}", style = MaterialTheme.typography.labelSmall, color = DiffRemovedColor)
        }
        DiffView(
            diff = diff,
            modifier = Modifier.fillMaxWidth(),
            maxLines = 12,
            showFileHeader = false,
        )
    }

    @Composable
    override fun Preview(context: ToolUIContext, onDismissRequest: () -> Unit) {
        val diff = remember(context) { diffOf(context) }
        if (diff == null) {
            DefaultToolPreview(context = context)
            return
        }
        val stats = remember(diff) { parseDiffStats(diff) }
        Column(
            modifier = Modifier
                .fillMaxHeight(0.8f)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = context.arguments.getStringContent("path") ?: label,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text("+${stats.additions}", style = MaterialTheme.typography.labelMedium, color = DiffAddedColor)
                Text("-${stats.deletions}", style = MaterialTheme.typography.labelMedium, color = DiffRemovedColor)
            }
            DiffView(diff = diff, modifier = Modifier.fillMaxWidth())
        }
    }
}
