package me.rerere.rikkahub.data.github

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Safety guard that prevents direct commits/pushes to default or primary branches
 * and validates new branch names before calling the GitHub API.
 */
object GitHubBranchGuard {
    private val PROTECTED_BRANCH_NAMES = setOf("main", "master", "trunk")

    sealed class CheckResult {
        data object Allowed : CheckResult()
        data class Blocked(val reason: String) : CheckResult()
    }

    fun isProtectedBranch(branch: String, repoDefaultBranch: String? = null): Boolean {
        val normalized = branch.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return true
        if (normalized in PROTECTED_BRANCH_NAMES) return true
        if (!repoDefaultBranch.isNullOrBlank() && normalized == repoDefaultBranch.trim().lowercase(Locale.ROOT)) {
            return true
        }
        return false
    }

    fun checkCommitAllowed(
        targetBranch: String,
        repoDefaultBranch: String? = null,
        isBranchProtectedOnRemote: Boolean = false,
    ): CheckResult {
        val clean = targetBranch.trim()
        val nameError = validateBranchName(clean)
        if (nameError != null) {
            return CheckResult.Blocked("Invalid branch name '$clean': $nameError")
        }
        if (isProtectedBranch(clean, repoDefaultBranch)) {
            val suffix = if (!repoDefaultBranch.isNullOrBlank() && clean.equals(repoDefaultBranch, ignoreCase = true)) {
                " (repository default branch)"
            } else {
                ""
            }
            return CheckResult.Blocked(
                "Direct commits to '$clean'$suffix are blocked. Create a feature branch (e.g. " +
                    "'${suggestFeatureBranch()}') and open a Pull Request instead."
            )
        }
        if (isBranchProtectedOnRemote) {
            return CheckResult.Blocked(
                "Branch '$clean' is protected on GitHub. Create a feature branch and open a Pull Request instead."
            )
        }
        return CheckResult.Allowed
    }

    fun validateBranchName(name: String): String? {
        val clean = name.trim()
        if (clean.isEmpty()) return "cannot be empty"
        if (clean.startsWith("/") || clean.endsWith("/")) return "cannot start or end with '/'"
        if (clean.startsWith("-") || clean.endsWith(".")) return "cannot start with '-' or end with '.'"
        if (clean.endsWith(".lock")) return "cannot end with '.lock'"
        if (".." in clean || "//" in clean || "@{" in clean) return "contains forbidden sequence"
        if (clean.any { it.isWhitespace() || it in setOf('~', '^', ':', '?', '*', '[', '\\') || it.code < 32 || it.code == 127 }) {
            return "contains invalid characters"
        }
        if (clean.length > 120) return "too long (max 120 chars)"
        return null
    }

    fun suggestFeatureBranch(prefix: String = "ruak-agent", topic: String = "changes"): String {
        val slug = topic
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(28)
            .ifEmpty { "changes" }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())
        return "$prefix/$slug-$stamp"
    }

    fun wipBranchName(conversationId: String): String {
        val clean = conversationId
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(12)
            .ifEmpty { "session" }
        return "ruak-wip/$clean"
    }
}
