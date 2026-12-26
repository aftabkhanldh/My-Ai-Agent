package me.rerere.rikkahub.data.github

import kotlinx.serialization.Serializable

/**
 * Stored encrypted inside Settings via [me.rerere.rikkahub.data.datastore.SettingsFields].
 * Note: `accessToken` is automatically stripped by BackupManager.SECRET_JSON_KEYS during backup export.
 */
@Serializable
data class GitHubConfig(
    val accessToken: String = "",
    val apiBaseUrl: String = DEFAULT_GITHUB_API_BASE_URL,
    val login: String = "",
    val displayName: String = "",
    val avatarUrl: String = "",
    val scopes: List<String> = emptyList(),
) {
    val isConnected: Boolean
        get() = accessToken.isNotBlank() && login.isNotBlank()

    companion object {
        const val DEFAULT_GITHUB_API_BASE_URL = "https://api.github.com"
    }
}

data class GitHubUser(
    val login: String,
    val name: String,
    val avatarUrl: String,
    val scopes: List<String>,
)

data class GitHubRepo(
    val fullName: String,
    val owner: String,
    val name: String,
    val description: String,
    val isPrivate: Boolean,
    val defaultBranch: String,
    val htmlUrl: String,
    val updatedAt: String,
    val language: String?,
)

data class GitHubBranch(
    val name: String,
    val sha: String,
    val isProtected: Boolean,
)

data class GitHubContentEntry(
    val name: String,
    val path: String,
    val type: String, // "file", "dir", "symlink", "submodule"
    val size: Long,
    val sha: String,
)

data class GitHubFileContent(
    val path: String,
    val sha: String,
    val size: Long,
    val content: String,
    val isBinary: Boolean = false,
)

data class GitHubCodeSearchHit(
    val path: String,
    val sha: String,
    val htmlUrl: String,
    val textMatches: List<String>,
)

data class GitHubWorkflowRun(
    val id: Long,
    val name: String,
    val displayTitle: String,
    val headBranch: String,
    val headSha: String,
    val event: String,
    val status: String, // queued, in_progress, completed
    val conclusion: String?, // success, failure, cancelled, skipped, etc.
    val htmlUrl: String,
    val runNumber: Int,
    val createdAt: String,
    val updatedAt: String,
)

data class GitHubWorkflowStep(
    val name: String,
    val status: String,
    val conclusion: String?,
    val number: Int,
)

data class GitHubWorkflowJob(
    val id: Long,
    val name: String,
    val status: String,
    val conclusion: String?,
    val htmlUrl: String,
    val steps: List<GitHubWorkflowStep>,
)

data class GitHubPullRequest(
    val number: Int,
    val title: String,
    val body: String,
    val state: String,
    val draft: Boolean,
    val headRef: String,
    val baseRef: String,
    val htmlUrl: String,
    val mergeableState: String?,
    val createdAt: String,
    val updatedAt: String,
)

data class GitHubCommitResult(
    val commitSha: String,
    val treeSha: String,
    val branch: String,
    val message: String,
    val htmlUrl: String,
    val fileCount: Int,
)

@Serializable
enum class GitHubChangeType {
    EDIT,
    CREATE,
    DELETE,
}

data class GitHubStagedChange(
    val path: String,
    val changeType: GitHubChangeType,
    val originalContent: String,
    val newContent: String,
    val baseSha: String?,
    val unifiedDiff: String,
    val additions: Int,
    val deletions: Int,
)

data class GitHubSecretFinding(
    val path: String,
    val lineNumber: Int,
    val ruleName: String,
    val redactedPreview: String,
)

data class GitHubRepoRef(
    val owner: String,
    val repo: String,
) {
    val fullName: String get() = "$owner/$repo"

    companion object {
        fun parse(fullName: String?): GitHubRepoRef? {
            if (fullName.isNullOrBlank()) return null
            val parts = fullName.trim().split('/')
            if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) return null
            return GitHubRepoRef(parts[0], parts[1])
        }
    }
}
