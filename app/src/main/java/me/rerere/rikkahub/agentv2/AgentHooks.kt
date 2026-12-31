package me.rerere.rikkahub.agentv2

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import me.rerere.rikkahub.data.github.GitHubSecretScanner

/**
 * Pre- and post-tool hooks, following the hook ideas in affaan-m/ECC (MIT) but running
 * in process, so they cost nothing on a 2 GB phone. Hooks never add new approval prompts.
 */
object AgentHooks {
    private val REPO_WRITES = setOf(
        "github_patch_file", "github_batch_commit", "github_multi_edit",
        "github_stage_edit", "github_stage_new_file",
    )
    private val FILE_EDITS = REPO_WRITES + setOf("fs_patch_file", "fs_write_file")
    private val SHELLS = setOf("shell_exec", "run_terminal")
    private val NEW_TEXT_KEYS = setOf("content", "new_text", "new_str", "new_content")
    private val PROTECTED_CONFIG = Regex(
        """(\.github/workflows/|build\.gradle(\.kts)?$|proguard[^/]*\.pro$|lint\.xml$|\.eslintrc|eslint\.config|tsconfig[^/]*\.json$)"""
    )
    private val NO_VERIFY = Regex("""\bgit\s+(commit|push|merge)\b[^\n;&|]*--no-verify\b""")
    private val FAILED_EXIT = Regex("""^exit_code=(?!0\b)-?\d+""")
    private val FAILED_RUN = Regex(""""?conclusion"?\s*[:=]\s*"?(failure|timed_out|startup_failure)""")

    fun watches(tool: String) = tool in FILE_EDITS || tool in SHELLS || tool == "github_wait_workflow"

    /** A non-null result blocks the call and is returned to the model. */
    fun pre(tool: String, args: JsonElement): String? {
        if (tool in REPO_WRITES) {
            val found = newTexts(args).flatMap { GitHubSecretScanner.scanContent("new content", it) }
            if (found.isNotEmpty()) {
                val rules = found.map { it.ruleName }.distinct().joinToString()
                return blocked("Secret detected ($rules). Read it from an environment variable or a CI secret instead.")
            }
        }
        if (tool in SHELLS) {
            val command = strings(args, setOf("cmd", "command")).joinToString("\n")
            if (NO_VERIFY.containsMatchIn(command)) {
                return blocked("--no-verify skips the project's checks. Fix what the check reports instead.")
            }
        }
        return null
    }

    /** A short note appended to the tool result, or null. */
    fun post(tool: String, args: JsonElement, output: String): String? = when {
        tool in SHELLS && FAILED_EXIT.containsMatchIn(output) ->
            "[hook] The command failed. Read the error, fix the root cause and run it again; do not report success."
        tool == "github_wait_workflow" && FAILED_RUN.containsMatchIn(output) ->
            "[hook] CI failed. Read the logs with github_get_workflow_run_logs, fix the cause and re-run."
        tool in FILE_EDITS && strings(args, setOf("path")).any { PROTECTED_CONFIG.containsMatchIn(it) } ->
            "[hook] You changed build/CI/lint configuration. Never weaken a check just to make it pass."
        else -> null
    }

    private fun blocked(reason: String) = "{\"error\":\"blocked_by_hook\",\"message\":\"$reason\"}"

    private fun newTexts(args: JsonElement) = strings(args, NEW_TEXT_KEYS)

    /** Every string stored under one of [keys], at any depth. */
    private fun strings(element: JsonElement, keys: Set<String>): List<String> = when (element) {
        is JsonObject -> element.entries.flatMap { (key, value) ->
            if (key in keys && value is JsonPrimitive) listOfNotNull(value.contentOrNull) else strings(value, keys)
        }
        is JsonArray -> element.flatMap { strings(it, keys) }
        else -> emptyList()
    }
}
