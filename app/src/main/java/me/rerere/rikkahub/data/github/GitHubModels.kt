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
    val oauthClientId: String = "",
    val authMethod: String = AUTH_METHOD_PAT,
    val activeRepo: String = "",
    val activeBranch: String = "",
    val activeBaseBranch: String = "main",
    val autoCommitFeatureBranches: Boolean = false,
    val approvalMode: String = APPROVAL_MODE_AUTO,
) {
    val isConnected: Boolean
        get() = accessToken.isNotBlank() && login.isNotBlank()

    val activeRepoRef: GitHubRepoRef?
        get() = GitHubRepoRef.parse(activeRepo)

    val effectiveOAuthClientId: String
        get() = oauthClientId.trim()

    val parsedApprovalMode: GitHubApprovalMode
        get() = GitHubApprovalPolicy.parseMode(approvalMode)

    companion object {
        const val DEFAULT_GITHUB_API_BASE_URL = "https://api.github.com"
        const val AUTH_METHOD_PAT = "pat"
        const val AUTH_METHOD_OAUTH = "oauth"
        const val APPROVAL_MODE_ASK = "ask"
        const val APPROVAL_MODE_AUTO = "auto"
        const val DEFAULT_OAUTH_SCOPES = "repo codespace workflow read:user"
    }
}

data class GitHubDeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresInSeconds: Int,
    val intervalSeconds: Int,
)

sealed interface GitHubOAuthPollResult {
    data class Success(val accessToken: String, val scope: String) : GitHubOAuthPollResult
    data object Pending : GitHubOAuthPollResult
    data class SlowDown(val nextIntervalSeconds: Int) : GitHubOAuthPollResult
    data class Error(val code: String, val description: String) : GitHubOAuthPollResult
}

data class GitHubWorkflow(
    val id: Long,
    val name: String,
    val path: String,
    val state: String,
    val htmlUrl: String,
)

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

data class GitHubMergePrResult(
    val prNumber: Int,
    val merged: Boolean,
    val sha: String,
    val message: String,
    val method: String,
    val headBranch: String,
    val baseBranch: String,
    val branchDeleted: Boolean,
    val branchDeleteNote: String? = null,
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

@Serializable
data class GitHubStagedChange(
    val path: String,
    val changeType: GitHubChangeType,
    val originalContent: String,
    val newContent: String,
    val baseSha: String?,
    val unifiedDiff: String,
    val additions: Int,
    val deletions: Int,
    val stagedAtEpochMs: Long = 0L,
    val conflictRemoteSha: String? = null,
    val conflictMessage: String? = null,
)

@Serializable
data class GitHubFileConflict(
    val path: String,
    val baseSha: String?,
    val remoteSha: String?,
    val message: String,
)

class GitHubConflictException(
    val conflicts: List<GitHubFileConflict>,
) : IllegalStateException(
    "Remote conflict detected on ${conflicts.size} file(s): " +
        conflicts.joinToString("; ") { "${it.path} (${it.message})" }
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

data class GitHubCompareResult(
    val base: String,
    val head: String,
    val status: String,
    val aheadBy: Int,
    val behindBy: Int,
    val totalCommits: Int,
    val changedFiles: List<String>,
    val htmlUrl: String,
)

data class GitHubCommitEntry(
    val sha: String,
    val message: String,
    val author: String,
    val date: String,
    val htmlUrl: String,
)

data class GitHubCommitFileDelta(
    val path: String,
    val status: String, // added, removed, modified, renamed
    val previousPath: String? = null,
    val additions: Int = 0,
    val deletions: Int = 0,
    val patch: String = "",
)

data class GitHubComment(
    val id: Long,
    val author: String,
    val body: String,
    val createdAt: String,
    val htmlUrl: String,
    val path: String? = null,
    val line: Int? = null,
)

data class GitHubIssue(
    val number: Int,
    val title: String,
    val body: String,
    val state: String,
    val author: String,
    val labels: List<String>,
    val commentsCount: Int,
    val htmlUrl: String,
    val createdAt: String,
    val updatedAt: String,
)

data class GitHubRelease(
    val id: Long,
    val tagName: String,
    val name: String,
    val body: String,
    val draft: Boolean,
    val prerelease: Boolean,
    val htmlUrl: String,
    val publishedAt: String,
    val assetNames: List<String>,
)

data class GitHubArtifact(
    val id: Long,
    val name: String,
    val sizeInBytes: Long,
    val expired: Boolean,
    val archiveDownloadUrl: String,
    val createdAt: String,
)

