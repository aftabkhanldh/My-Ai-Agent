package me.rerere.rikkahub.agentv2

enum class Effect { READ, WRITE, EXEC, NEUTRAL }

data class GuardLimits(
    val maxStepsPerTurn: Int = 12,          // user adjustable 5..40
    val maxReadOnlyStreak: Int = 6,
    val maxTokensPerTurn: Long = 150_000,
    val maxCostUsdPerTurn: Double = 0.50,
    val continueSteps: Int = 8,
)

sealed class Verdict {
    /** Run the tool. [directive] (if any) is appended to the tool result as a system notice. */
    data class Run(val directive: String? = null) : Verdict()
    /** Do not run; return [message] as the tool result. */
    data class Skip(val message: String) : Verdict()
    /** End the turn and show the "Continue (+8 steps)" button. */
    data class Pause(val reason: String) : Verdict()
}

private data class ReadRecord(val step: Int, val start: Int, val end: Int, val epoch: Int, var rereadUsed: Boolean = false)

/**
 * Deterministic guard around the agent loop. One instance per chat session;
 * call [startTurn] for every new user message and [resume] for the Continue button.
 */
class LoopGuard(private var limits: GuardLimits = GuardLimits()) {
    private val reads = HashMap<String, MutableList<ReadRecord>>()
    private val pathEpoch = HashMap<String, Int>()
    private var workspaceEpoch = 0
    private val signatures = HashMap<String, Int>()

    var step = 0; private set
    private var stepCeiling = limits.maxStepsPerTurn
    private var tokenCeiling = limits.maxTokensPerTurn
    private var costCeiling = limits.maxCostUsdPerTurn
    private var tokens = 0L
    private var cost = 0.0
    private var readStreak = 0
    private var blockedSinceDirective = 0

    val stepsLimit get() = stepCeiling

    fun startTurn(newLimits: GuardLimits = limits) {
        limits = newLimits
        step = 0; tokens = 0; cost = 0.0; readStreak = 0; blockedSinceDirective = 0
        stepCeiling = limits.maxStepsPerTurn.coerceIn(5, 40)
        tokenCeiling = limits.maxTokensPerTurn
        costCeiling = limits.maxCostUsdPerTurn
        signatures.clear()
    }

    /** The user tapped "Continue (+8 steps)". */
    fun resume() {
        stepCeiling = step + limits.continueSteps
        tokenCeiling = tokens + limits.maxTokensPerTurn / 2
        costCeiling = cost + limits.maxCostUsdPerTurn / 2
        readStreak = 0; blockedSinceDirective = 0
        signatures.clear()
    }

    /** Feed provider usage after every completion. Returns Pause when a hard stop is crossed. */
    fun addUsage(totalTokens: Long, costUsd: Double): Verdict.Pause? {
        tokens += totalTokens; cost += costUsd
        return budgetPause()
    }

    private fun budgetPause(): Verdict.Pause? = when {
        tokens >= tokenCeiling -> Verdict.Pause("Token cap reached (${tokens / 1000}K tokens this turn).")
        cost >= costCeiling -> Verdict.Pause("Cost cap reached ($${"%.2f".format(cost)} this turn).")
        else -> null
    }

    /**
     * @param resultStillInContext answers "is the tool output of step N still verbatim in the prompt?"
     *        If the context engine collapsed it, one re-read is allowed so the model is not blind.
     */
    fun beforeCall(tool: String, args: Map<String, Any?>, resultStillInContext: (Int) -> Boolean = { true }): Verdict {
        budgetPause()?.let { return it }
        if (step >= stepCeiling) return Verdict.Pause("Step limit reached ($stepCeiling tool steps).")
        step++
        val effect = effectOf(tool, args)

        val signature = tool + LenientJson.write(args.toSortedMap())
        val seen = (signatures[signature] ?: 0) + 1
        signatures[signature] = seen
        if (effect != Effect.READ && seen >= 3) {
            return blocked("Identical '$tool' call issued $seen times. Change the approach or report the blocker.")
        }

        if (effect != Effect.READ) return Verdict.Run()

        readStreak++
        if (readStreak > limits.maxReadOnlyStreak) {
            return blocked("BLOCKED: $readStreak reads with no edit or command. " +
                "STOP reading. Execute the edit/command now or summarize the blocker and stop.")
        }

        val key = readKey(tool, args)
        val start = (args["start_line"] as? Number)?.toInt() ?: 1
        val end = (args["end_line"] as? Number)?.toInt() ?: Int.MAX_VALUE
        val epoch = epochFor(args)
        val previous = reads[key]?.firstOrNull { it.epoch == epoch && it.start <= start && it.end >= end }
        if (previous != null) {
            if (resultStillInContext(previous.step) || previous.rereadUsed) {
                return Verdict.Skip("Already read at step ${previous.step}; use prior summary or specify new line range.")
            }
            previous.rereadUsed = true
        } else {
            reads.getOrPut(key) { ArrayList() }.add(ReadRecord(step, start, end, epoch))
        }

        return if (readStreak == limits.maxReadOnlyStreak)
            Verdict.Run("SYSTEM: STOP reading. Execute the edit/command now or summarize the blocker and stop.")
        else Verdict.Run()
    }

    private fun blocked(message: String): Verdict {
        blockedSinceDirective++
        return if (blockedSinceDirective >= 3) Verdict.Pause("Agent kept repeating blocked calls without progress.")
        else Verdict.Skip(message)
    }

    /** Call after execution. Only SUCCESSFUL writes/commands count as progress. */
    fun afterCall(tool: String, args: Map<String, Any?>, success: Boolean) {
        val effect = effectOf(tool, args)
        if (effect == Effect.READ && !success) {
            reads.remove(readKey(tool, args)) // failed reads may be retried
        }
        if (effect == Effect.EXEC) workspaceEpoch++ // a command may change any workspace file
        if (effect == Effect.WRITE) {
            val paths = ArrayList<String>()
            (args["path"] as? String)?.let { paths += it }
            (args["files"] as? List<*>)?.forEach { f -> ((f as? Map<*, *>)?.get("path") as? String)?.let { paths += it } }
            if (paths.isEmpty()) workspaceEpoch++ else paths.forEach { pathEpoch[it] = (pathEpoch[it] ?: 0) + 1 }
        }
        if (success && (effect == Effect.WRITE || effect == Effect.EXEC)) {
            readStreak = 0; blockedSinceDirective = 0
        }
        // After a real edit, re-running the same build or test command is legitimate.
        if (success && effect == Effect.WRITE) signatures.clear()
    }

    private fun readKey(tool: String, args: Map<String, Any?>) =
        tool + "|" + args.filterKeys { it != "start_line" && it != "end_line" && it != "max_chars" }
            .toSortedMap().let { LenientJson.write(it) }

    private fun epochFor(args: Map<String, Any?>): Int {
        val path = args["path"] as? String
        return workspaceEpoch * 10_000 + (path?.let { pathEpoch[it] } ?: pathEpoch.values.sum())
    }

    companion object {
        private val NEUTRAL = setOf("task_plan_update", "scratchpad_save", "scratchpad_read", "load_tool_group", "instinct")
        private val READS = setOf(
            "github_get_repo", "github_get_repo_tree", "github_read_file_range", "github_search_code",
            "github_list_tags", "github_list_releases", "github_list_branches", "github_list_commits", "github_get_commit_diff",
            "github_list_workflows", "github_list_workflow_runs", "github_get_workflow_run",
            "github_get_workflow_run_logs", "github_get_pr", "github_list_repos",
            "fs_read_range", "fs_grep", "fs_tree",
            "zip_inspect", "terminal_read", "codespace_list", "device_get_screen")
        private val EXEC = setOf("shell_exec", "run_terminal", "delegate_to_agent", "github_trigger_workflow", "terminal_send", "codespace_control", "device_action")

        private val READ_PROGRAMS = setOf("cat", "ls", "head", "tail", "grep", "rg", "find", "tree", "wc",
            "stat", "file", "pwd", "which", "echo", "sed", "awk", "nl", "less", "du", "cd")
        private val READ_GIT = setOf("status", "log", "diff", "show", "ls-files", "rev-parse", "blame", "grep", "ls-tree")

        /** `shell_exec "cat x"` is still a read. Without this the breaker is trivially bypassed. */
        fun isReadOnlyCommand(command: String): Boolean {
            if (command.isBlank()) return true
            if (Regex("(?<![0-9&>])>(?!&)|>>|\\btee\\b|\\bxargs\\b|-exec\\b|-delete\\b|\\$\\(|`").containsMatchIn(
                    command.replace("2>/dev/null", "").replace(">/dev/null", ""))) return false
            return command.split(Regex("&&|\\|\\||[;|\\n]")).map { it.trim() }.filter { it.isNotEmpty() }.all { part ->
                val words = part.split(Regex("\\s+"))
                when (words[0]) {
                    "git" -> words.getOrNull(1) in READ_GIT
                    "sed" -> words.none { it.startsWith("-i") || it == "--in-place" }
                    else -> words[0] in READ_PROGRAMS
                }
            }
        }

        fun effectOf(tool: String, args: Map<String, Any?> = emptyMap()): Effect = when {
            tool == "shell_exec" && isReadOnlyCommand(args["cmd"] as? String ?: "") -> Effect.READ
            // Polling a long job repeats the same arguments on purpose.
            tool == "run_terminal" && args["action"] == "status" -> Effect.NEUTRAL
            tool in NEUTRAL -> Effect.NEUTRAL
            tool in READS -> Effect.READ
            tool in EXEC -> Effect.EXEC
            else -> Effect.WRITE
        }
    }
}
