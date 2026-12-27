package me.rerere.rikkahub.data.agent

import java.util.Locale

/**
 * Pure helper formatting live agent progress for foreground notifications and answering
 * status questions (e.g., "kahan tak pahuncha?") directly from [SavedAgentRun] without
 * interrupting the running generation.
 */
object AgentStatusResponder {
    private val STATUS_KEYWORDS = listOf(
        "kahan tak",
        "kaha tak",
        "pahuncha",
        "pohcha",
        "kitna hua",
        "kya chal raha",
        "kya ho raha",
        "kya status",
        "status",
        "progress",
        "update",
        "how far",
        "where are you",
        "what are you doing",
        "which step",
        "current step",
        "last action",
        "kitne token",
        "token",
        "elapsed",
        "wip",
        "checkpoint",
    )

    fun formatElapsed(startedAtEpochMs: Long, nowEpochMs: Long = System.currentTimeMillis()): String {
        if (startedAtEpochMs <= 0L || nowEpochMs <= startedAtEpochMs) return "0s"
        val totalSeconds = (nowEpochMs - startedAtEpochMs) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return when {
            hours > 0L -> "${hours}h ${minutes.toString().padStart(2, '0')}m"
            minutes > 0L -> "${minutes}m ${seconds.toString().padStart(2, '0')}s"
            else -> "${seconds}s"
        }
    }

    fun formatNotificationSummary(
        run: SavedAgentRun?,
        fallbackTitle: String,
        fallbackActivity: String,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): Pair<String, String> {
        val repoShort = run?.repoFullName?.takeIf { it.isNotBlank() }?.substringAfterLast('/')
        val title = if (repoShort != null) {
            val branchSuffix = run.branch?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            "$repoShort$branchSuffix"
        } else {
            fallbackTitle
        }
        val parts = buildList {
            if (run != null && run.step > 0) add("Step ${run.step}")
            val toolOrActivity = run?.lastToolName?.takeIf { it.isNotBlank() } ?: fallbackActivity
            if (toolOrActivity.isNotBlank()) add(toolOrActivity)
            if (run != null && run.startedAtEpochMs > 0L) add(formatElapsed(run.startedAtEpochMs, nowEpochMs))
        }
        return title to parts.joinToString(" · ").ifBlank { fallbackActivity }
    }

    fun isStatusQuestion(rawText: String): Boolean {
        val normalized = rawText.trim().lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return false
        // Only treat concise queries as local status checks so real follow-up instructions still reach the model.
        if (normalized.length > 90) return false
        return STATUS_KEYWORDS.any { normalized.contains(it) }
    }

    fun answerFromSavedRun(
        run: SavedAgentRun?,
        question: String = "",
        nowEpochMs: Long = System.currentTimeMillis(),
    ): String {
        if (run == null) {
            return "Abhi koi active ya saved agent run nahi mila. Naya task start hone par yahan live step aur tokens dikhenge."
        }
        val statusLabel = when (run.status) {
            AgentRunStatus.RUNNING -> "Chal raha hai (RUNNING)"
            AgentRunStatus.PAUSED -> "Paused hai — Resume se continue hoga"
            AgentRunStatus.AWAITING_APPROVAL -> "Aapke approval ka wait kar raha hai"
            AgentRunStatus.FAILED -> "Error par ruk gaya (${run.lastErrorTitle ?: "Failed"})"
            AgentRunStatus.STOPPED -> "Stop kiya gaya hai — work saved hai"
            AgentRunStatus.COMPLETED -> "Complete ho gaya"
        }
        val lines = buildList {
            add("Status: $statusLabel")
            if (!run.repoFullName.isNullOrBlank()) {
                val branchPart = run.branch?.takeIf { it.isNotBlank() }?.let { " @ $it" }.orEmpty()
                add("Repo: ${run.repoFullName}$branchPart")
            }
            val elapsed = if (run.startedAtEpochMs > 0L) formatElapsed(run.startedAtEpochMs, nowEpochMs) else null
            val stepBits = buildList {
                add("Step: ${run.step}")
                if (elapsed != null) add("Time: $elapsed")
                if (run.totalTokensUsed > 0L) add("Tokens: ${run.totalTokensUsed}")
            }
            add(stepBits.joinToString(" · "))
            if (!run.lastToolName.isNullOrBlank()) {
                add("Last tool: ${run.lastToolName}")
            }
            if (run.planItems.isNotEmpty()) {
                val done = run.planItems.count { it.status == "done" }
                val active = run.planItems.firstOrNull { it.status == "in_progress" }?.title
                add(
                    if (active != null) "Plan: $done/${run.planItems.size} done (abhi: $active)"
                    else "Plan: $done/${run.planItems.size} done"
                )
            }
            if (run.recentActions.isNotEmpty()) {
                add("Recent: ${run.recentActions.takeLast(3).joinToString(" → ")}")
            }
            if (!run.wipBranch.isNullOrBlank()) {
                val sha = run.wipCommitSha?.take(7)?.let { " ($it)" }.orEmpty()
                add("WIP backup: ${run.wipBranch}$sha")
            }
            if (!run.lastErrorMessage.isNullOrBlank() && run.status in setOf(AgentRunStatus.FAILED, AgentRunStatus.PAUSED, AgentRunStatus.AWAITING_APPROVAL)) {
                add("Note: ${run.lastErrorMessage.take(140)}")
            }
        }
        return lines.joinToString("\n")
    }
}
