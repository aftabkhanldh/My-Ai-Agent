package me.rerere.rikkahub.data.github

import java.util.Locale

enum class GitHubApprovalMode {
    ASK,
    AUTO,
}

enum class GitHubAgentAction {
    READ,
    EDIT_LOCAL,
    CREATE_BRANCH,
    COMMIT_FEATURE,
    CREATE_PR,
    RUN_WORKFLOW,
    CANCEL_WORKFLOW,
    ISSUE_WRITE,
    MERGE_PR,
    DELETE_BRANCH,
    DELETE_REPO,
    FORCE_PUSH,
    HISTORY_REWRITE,
    REVERT_COMMIT,
    CHANGE_SECRETS,
    CHANGE_SETTINGS,
    PUBLISH_RELEASE,
}

/**
 * Central approval policy for all GitHub coding agent actions.
 *
 * - Default mode is [GitHubApprovalMode.AUTO]: read, stage/edit, create branch, commit/push to
 *   non-protected feature branches, create PR, run/read/cancel workflows, and issue ops run without prompts.
 * - Protected actions ALWAYS require explicit confirmation in EVERY mode:
 *   merging PRs (default/any branch), deleting branches/repos, force push, history rewrite,
 *   reverting commits, changing secrets/settings, touching workflow files (`.github/workflows/`),
 *   and publishing releases.
 */
object GitHubApprovalPolicy {
    private val PROTECTED_ACTIONS = setOf(
        GitHubAgentAction.MERGE_PR,
        GitHubAgentAction.DELETE_BRANCH,
        GitHubAgentAction.DELETE_REPO,
        GitHubAgentAction.FORCE_PUSH,
        GitHubAgentAction.HISTORY_REWRITE,
        GitHubAgentAction.REVERT_COMMIT,
        GitHubAgentAction.CHANGE_SECRETS,
        GitHubAgentAction.CHANGE_SETTINGS,
        GitHubAgentAction.PUBLISH_RELEASE,
    )

    fun touchesWorkflowOrProtectedPath(paths: Collection<String>): Boolean = paths.any { raw ->
        val p = raw.trim().replace('\\', '/').trimStart('/').lowercase(Locale.ROOT)
        p.startsWith(".github/workflows/") ||
            p.startsWith(".github/actions/") ||
            p.startsWith(".github/secrets") ||
            p == ".github/codeowners" ||
            p.endsWith("/.env") ||
            p == ".env" ||
            p.endsWith(".keystore") ||
            p.endsWith(".jks")
    }

    fun requiresConfirmation(
        mode: GitHubApprovalMode,
        action: GitHubAgentAction,
        targetBranch: String? = null,
        defaultBranch: String? = null,
        touchedPaths: Collection<String> = emptyList(),
    ): Boolean {
        if (action in PROTECTED_ACTIONS) return true
        if (touchesWorkflowOrProtectedPath(touchedPaths)) return true
        if (action == GitHubAgentAction.COMMIT_FEATURE) {
            val branch = targetBranch.orEmpty()
            if (GitHubBranchGuard.isProtectedBranch(branch, defaultBranch)) return true
        }
        return when (mode) {
            GitHubApprovalMode.AUTO -> false
            GitHubApprovalMode.ASK -> action !in setOf(
                GitHubAgentAction.READ,
                GitHubAgentAction.EDIT_LOCAL,
            )
        }
    }

    fun parseMode(raw: String?): GitHubApprovalMode = when (raw?.trim()?.lowercase(Locale.ROOT)) {
        "ask" -> GitHubApprovalMode.ASK
        else -> GitHubApprovalMode.AUTO
    }
}
