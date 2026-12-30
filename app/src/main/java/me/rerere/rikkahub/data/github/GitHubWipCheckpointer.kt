package me.rerere.rikkahub.data.github

import android.util.Log

/**
 * Result of attempting an automatic WIP checkpoint commit onto `ruak-wip/<conversation>`.
 */
sealed interface WipCheckpointResult {
    data class Committed(
        val branch: String,
        val commitSha: String,
        val fileCount: Int,
        val reason: String,
    ) : WipCheckpointResult

    data class Skipped(val reason: String) : WipCheckpointResult
    data class BlockedBySecrets(val findingCount: Int, val summary: String) : WipCheckpointResult
    data class Failed(val errorMessage: String) : WipCheckpointResult
}

/**
 * Commits staged local edits to a dedicated `ruak-wip/<conversation>` branch on edit intervals,
 * errors, quota/rate-limits, and Stop — never touching default or protected branches, and always
 * running [GitHubSecretScanner] before pushing.
 *
 * Active branch staged edits are NOT cleared so the user can still review and commit them cleanly.
 */
class GitHubWipCheckpointer(
    private val gitHubClient: GitHubApiClient,
    private val stagingStore: GitHubStagingStore,
) {
    suspend fun checkpoint(
        config: GitHubConfig,
        conversationId: String,
        repoFullName: String,
        sourceBranch: String,
        defaultBranch: String?,
        reason: String,
    ): WipCheckpointResult {
        if (!config.isConnected) return WipCheckpointResult.Skipped("GitHub not connected")
        val repo = GitHubRepoRef.parse(repoFullName) ?: return WipCheckpointResult.Skipped("Invalid repo")
        val changes = stagingStore.getChanges(conversationId, repo.fullName, sourceBranch)
        if (changes.isEmpty()) return WipCheckpointResult.Skipped("No staged edits")

        val wipBranch = GitHubBranchGuard.wipBranchName(conversationId)
        val guard = GitHubBranchGuard.checkCommitAllowed(wipBranch, defaultBranch)
        if (guard is GitHubBranchGuard.CheckResult.Blocked) {
            return WipCheckpointResult.Failed("WIP branch blocked: ${guard.reason}")
        }

        val findings = GitHubSecretScanner.scanChanges(changes)
        if (findings.isNotEmpty()) {
            val summary = findings.take(3).joinToString("; ") { "${it.path}:${it.lineNumber} (${it.ruleName})" }
            Log.w(TAG, "WIP checkpoint blocked by secret scanner: $summary")
            return WipCheckpointResult.BlockedBySecrets(findings.size, summary)
        }

        return try {
            val baseRef = sourceBranch.ifBlank { defaultBranch.orEmpty().ifBlank { "main" } }
            runCatching { gitHubClient.getBranch(config, repo, wipBranch) }.getOrElse {
                gitHubClient.createBranch(config, repo, wipBranch, baseRef)
            }
            val result = gitHubClient.commitChangesAtomic(
                config = config,
                repo = repo,
                branch = wipBranch,
                repoDefaultBranch = defaultBranch,
                commitMessage = "wip(ruak): checkpoint ($reason, ${changes.size} file${if (changes.size == 1) "" else "s"})",
                changes = changes,
                checkConflicts = false,
            )
            WipCheckpointResult.Committed(
                branch = wipBranch,
                commitSha = result.commitSha,
                fileCount = result.fileCount,
                reason = reason,
            )
        } catch (e: Exception) {
            Log.w(TAG, "WIP checkpoint failed for ${repo.fullName} ($wipBranch): ${e.message}")
            WipCheckpointResult.Failed(e.message ?: "WIP checkpoint failed")
        }
    }

    companion object {
        const val AUTO_EDIT_INTERVAL = 3
        private const val TAG = "GitHubWipCheckpointer"
    }
}
