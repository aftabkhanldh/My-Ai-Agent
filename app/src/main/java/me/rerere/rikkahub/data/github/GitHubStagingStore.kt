package me.rerere.rikkahub.data.github

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import me.rerere.rikkahub.utils.generateUnifiedDiff
import me.rerere.ui.richtext.DiffStats
import me.rerere.ui.richtext.parseDiffStats
import java.util.concurrent.ConcurrentHashMap

/**
 * Holds staged GitHub edits/creates/deletes per conversation + repo + branch.
 * Changes never touch GitHub until the user explicitly approves a commit.
 */
class GitHubStagingStore {
    private val keyStates = ConcurrentHashMap<String, MutableStateFlow<List<GitHubStagedChange>>>()

    private fun bucketKey(conversationId: String, repoFullName: String, branch: String): String =
        "$conversationId|$repoFullName|$branch"

    private fun flowFor(key: String): MutableStateFlow<List<GitHubStagedChange>> =
        keyStates.getOrPut(key) { MutableStateFlow(emptyList()) }

    fun observeChanges(conversationId: String, repoFullName: String, branch: String): StateFlow<List<GitHubStagedChange>> =
        flowFor(bucketKey(conversationId, repoFullName, branch)).asStateFlow()

    fun getChanges(conversationId: String, repoFullName: String, branch: String): List<GitHubStagedChange> =
        flowFor(bucketKey(conversationId, repoFullName, branch)).value

    fun getChange(conversationId: String, repoFullName: String, branch: String, path: String): GitHubStagedChange? =
        getChanges(conversationId, repoFullName, branch).firstOrNull { it.path == normalizePath(path) }

    fun stageEdit(
        conversationId: String,
        repoFullName: String,
        branch: String,
        path: String,
        originalContent: String,
        newContent: String,
        baseSha: String?,
    ): GitHubStagedChange {
        val cleanPath = normalizePath(path)
        val existing = getChange(conversationId, repoFullName, branch, cleanPath)
        val effectiveOriginal = existing?.originalContent ?: originalContent
        val effectiveBaseSha = existing?.baseSha ?: baseSha
        val effectiveType = if (existing?.changeType == GitHubChangeType.CREATE) {
            GitHubChangeType.CREATE
        } else {
            GitHubChangeType.EDIT
        }
        val diff = generateUnifiedDiff(effectiveOriginal, newContent, cleanPath)
            ?: "--- a/$cleanPath\n+++ b/$cleanPath\n(no changes)"
        val stats = parseDiffStats(diff)
        val change = GitHubStagedChange(
            path = cleanPath,
            changeType = effectiveType,
            originalContent = effectiveOriginal,
            newContent = newContent,
            baseSha = effectiveBaseSha,
            unifiedDiff = diff,
            additions = stats.additions,
            deletions = stats.deletions,
        )
        upsert(bucketKey(conversationId, repoFullName, branch), change)
        return change
    }

    fun stageCreate(
        conversationId: String,
        repoFullName: String,
        branch: String,
        path: String,
        newContent: String,
    ): GitHubStagedChange {
        val cleanPath = normalizePath(path)
        val diff = generateUnifiedDiff("", newContent, cleanPath)
            ?: buildNewFileDiff(cleanPath, newContent)
        val stats = parseDiffStats(diff)
        val change = GitHubStagedChange(
            path = cleanPath,
            changeType = GitHubChangeType.CREATE,
            originalContent = "",
            newContent = newContent,
            baseSha = null,
            unifiedDiff = diff,
            additions = stats.additions,
            deletions = stats.deletions,
        )
        upsert(bucketKey(conversationId, repoFullName, branch), change)
        return change
    }

    fun stageDelete(
        conversationId: String,
        repoFullName: String,
        branch: String,
        path: String,
        originalContent: String,
        baseSha: String?,
    ): GitHubStagedChange {
        val cleanPath = normalizePath(path)
        val existing = getChange(conversationId, repoFullName, branch, cleanPath)
        val key = bucketKey(conversationId, repoFullName, branch)
        if (existing?.changeType == GitHubChangeType.CREATE) {
            // Deleting a newly staged file simply cancels it
            flowFor(key).update { list -> list.filterNot { it.path == cleanPath } }
            return existing.copy(changeType = GitHubChangeType.DELETE, newContent = "", additions = 0, deletions = 0)
        }
        val effectiveOriginal = existing?.originalContent ?: originalContent
        val effectiveBaseSha = existing?.baseSha ?: baseSha
        val diff = generateUnifiedDiff(effectiveOriginal, "", cleanPath)
            ?: "--- a/$cleanPath\n+++ b/$cleanPath\n(deleted)"
        val stats = parseDiffStats(diff)
        val change = GitHubStagedChange(
            path = cleanPath,
            changeType = GitHubChangeType.DELETE,
            originalContent = effectiveOriginal,
            newContent = "",
            baseSha = effectiveBaseSha,
            unifiedDiff = diff,
            additions = stats.additions,
            deletions = stats.deletions,
        )
        upsert(key, change)
        return change
    }

    fun discard(conversationId: String, repoFullName: String, branch: String, path: String) {
        val cleanPath = normalizePath(path)
        flowFor(bucketKey(conversationId, repoFullName, branch)).update { list ->
            list.filterNot { it.path == cleanPath }
        }
    }

    fun clear(conversationId: String, repoFullName: String, branch: String) {
        flowFor(bucketKey(conversationId, repoFullName, branch)).value = emptyList()
    }

    /**
     * Moves all staged local edits from [fromBranch] to [toBranch] so switching branches
     * preserves uncommitted work. Returns the number of staged files carried over.
     */
    fun carryOver(
        conversationId: String,
        repoFullName: String,
        fromBranch: String,
        toBranch: String,
    ): Int {
        if (fromBranch == toBranch) {
            return getChanges(conversationId, repoFullName, toBranch).size
        }
        val sourceFlow = flowFor(bucketKey(conversationId, repoFullName, fromBranch))
        val sourceChanges = sourceFlow.value
        if (sourceChanges.isEmpty()) return 0
        val targetFlow = flowFor(bucketKey(conversationId, repoFullName, toBranch))
        targetFlow.update { existing ->
            val sourcePaths = sourceChanges.mapTo(HashSet()) { it.path }
            (existing.filterNot { it.path in sourcePaths } + sourceChanges).sortedBy { it.path }
        }
        sourceFlow.value = emptyList()
        return sourceChanges.size
    }

    fun totalStats(changes: List<GitHubStagedChange>): DiffStats = DiffStats(
        additions = changes.sumOf { it.additions },
        deletions = changes.sumOf { it.deletions },
    )

    fun formatCombinedDiff(changes: List<GitHubStagedChange>): String =
        changes.joinToString("\n\n") { change ->
            val tag = when (change.changeType) {
                GitHubChangeType.CREATE -> "[NEW] ${change.path}"
                GitHubChangeType.EDIT -> "[EDIT] ${change.path}"
                GitHubChangeType.DELETE -> "[DELETE] ${change.path}"
            }
            "=== $tag (+${change.additions}/-${change.deletions}) ===\n${change.unifiedDiff}"
        }

    private fun upsert(key: String, change: GitHubStagedChange) {
        flowFor(key).update { current ->
            val filtered = current.filterNot { it.path == change.path }
            (filtered + change).sortedBy { it.path }
        }
    }

    private fun buildNewFileDiff(path: String, content: String): String {
        val lines = content.lines()
        val body = lines.joinToString("\n") { "+$it" }
        return "--- /dev/null\n+++ b/$path\n@@ -0,0 +1,${lines.size} @@\n$body"
    }

    companion object {
        fun normalizePath(path: String): String {
            val cleaned = path.trim().replace('\\', '/').trimStart('/')
            require(cleaned.isNotEmpty()) { "File path cannot be empty" }
            require(!cleaned.split('/').any { it == ".." || it.isEmpty() || it == "." }) {
                "Invalid repository path: $path"
            }
            return cleaned
        }
    }
}
