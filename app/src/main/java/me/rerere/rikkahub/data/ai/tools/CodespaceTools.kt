package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.codespace.AgentApiConfig
import me.rerere.rikkahub.codespace.BridgeSessionManager
import me.rerere.rikkahub.codespace.ChatAgent
import me.rerere.rikkahub.codespace.JobStatus
import me.rerere.rikkahub.codespace.awaitJob
import me.rerere.rikkahub.codespace.cancelJob
import me.rerere.rikkahub.codespace.isJobId
import me.rerere.rikkahub.codespace.newJobId
import me.rerere.rikkahub.codespace.runAgentTurn
import me.rerere.rikkahub.codespace.shellQuote
import me.rerere.rikkahub.codespace.startJob
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.github.GitHubRepoRef
import me.rerere.rikkahub.data.files.AttachmentStore
import org.json.JSONArray
import org.json.JSONObject

private val DANGEROUS_CMD_REGEX = Regex(
    """(\brm\s+-[a-zA-Z]*[rf]|\bgit\s+push\b.*(--force|-f\b)|\bgit\s+reset\s+--hard|\bgit\s+clean\s+-[a-z]*f|\bmkfs\b|\bdd\s+if=|\bcurl\b[^|]*\|\s*(ba)?sh|\bsudo\b)""",
    RegexOption.IGNORE_CASE,
)

private val TERMINAL_ACTIONS = listOf("run", "status", "stop")

private val DELEGATES = mapOf(
    "claude" to ChatAgent.CLAUDE_CODE,
    "codex" to ChatAgent.CODEX,
    "antigravity" to ChatAgent.ANTIGRAVITY,
)

private val ROLES = mapOf(
    "plan" to "You are the planner. Read the code and return a short step-by-step plan with files and risks. " +
        "Do not change files.",
    "review" to "You are the code reviewer. Report real bugs and security problems with file and line. " +
        "Do not change files.",
    "implement" to "Implement the task with minimal, complete changes, then run the project's tests.",
    "test" to "Write or run tests for the task and report the real results.",
    "fix_build" to "Reproduce the build or CI failure, fix its root cause without weakening checks, and verify.",
)

private val READ_ONLY_ROLES = setOf("plan", "review")

private fun terminalReport(jobId: String, status: JobStatus): String = buildString {
    appendLine(if (status.done) "exit_code=${status.exitCode}" else "still running, job_id=$jobId")
    if (status.text.isNotBlank()) appendLine(status.text)
    if (status.stderr.isNotBlank()) appendLine("[stderr]\n${status.stderr}")
}.trim()

private val CODESPACE_ACTIONS =
    listOf("list", "status", "machines", "create", "start", "stop", "delete", "connect")

/**
 * Codespace & Archive tools matching 02_COMPLETE_TOOL_SCHEMAS.json and ruak_bridge.py routes.
 */
fun createCodespaceTools(
    settings: Settings,
    bridgeManager: BridgeSessionManager,
    attachmentStore: AttachmentStore,
    agentApi: (ChatAgent) -> AgentApiConfig = { AgentApiConfig() },
): List<Tool> {
    val pairedCs = settings.agentV2Config.pairedCodespaceName

    suspend fun requireClient() = bridgeManager.getOrRestoreClient()
        ?: error(
            if (pairedCs.isNotBlank()) {
                "Codespace '$pairedCs' bridge is offline or stopped. Call codespace_control(action='start', name='$pairedCs') or open Codespace Panel."
            } else {
                "No Codespace bridge connected. Open Codespace Panel to pair or start one."
            }
        )

    return listOf(
        Tool(
            name = "codespace_list",
            description = "List GitHub Codespaces with state, repo, and branch.",
            parameters = { InputSchema.Obj(properties = buildJsonObject {}) },
            needsApproval = { false },
            execute = {
                val arr = bridgeManager.api().list()
                val lines = List(arr.length()) { i ->
                    val o = arr.getJSONObject(i)
                    "${o.optString("name")} [${o.optString("state")}] ${o.optJSONObject("repository")?.optString("full_name").orEmpty()}"
                }
                csText(if (lines.isEmpty()) "No Codespaces found." else lines.joinToString("\n"))
            },
        ),
        Tool(
            name = "codespace_control",
            description = "Manage GitHub Codespaces. action: list, status, machines, create, start, stop, delete, " +
                "connect (start, then wait for the bridge and health-check it). " +
                "create/machines need repo as owner/name; create also accepts branch and machine.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("action", buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray {
                                CODESPACE_ACTIONS.forEach { add(JsonPrimitive(it)) }
                            })
                        })
                        listOf("name", "repo", "branch", "machine").forEach { key ->
                            put(key, buildJsonObject { put("type", "string") })
                        }
                    },
                    required = listOf("action"),
                )
            },
            needsApproval = { el ->
                val action = (el as? JsonObject)?.csStr("action").orEmpty().trim().lowercase()
                action !in setOf("list", "status", "machines")
            },
            execute = { input ->
                val obj = input.jsonObject
                val action = obj.csStr("action").orEmpty().trim().lowercase()
                val name = obj.csStr("name")?.takeIf { it.isNotBlank() } ?: pairedCs
                val repoText = obj.csStr("repo")?.takeIf { it.isNotBlank() }
                    ?: settings.agentV2Config.pairedCodespaceRepo.ifBlank { settings.gitHubConfig.activeRepo }
                val repo = GitHubRepoRef.parse(repoText)
                val rest = bridgeManager.restClient()
                val config = settings.gitHubConfig
                val result: String = when {
                    action !in CODESPACE_ACTIONS ->
                        "ERROR: action must be one of ${CODESPACE_ACTIONS.joinToString()}."
                    action == "list" -> rest.listCodespaces(config).getOrThrow()
                        .joinToString("\n") { "${it.name} [${it.state}] ${it.repositoryFullName}@${it.branch}" }
                        .ifBlank { "No Codespaces found." }
                    (action == "create" || action == "machines") && repo == null ->
                        "ERROR: 'repo' (owner/name) is required."
                    action == "machines" -> rest.listMachines(config, repo!!.owner, repo.repo, obj.csStr("branch"))
                        .getOrThrow()
                        .joinToString("\n") { "${it.name}: ${it.summary}" }
                    action == "create" -> {
                        val created = rest.createCodespace(
                            config = config,
                            owner = repo!!.owner,
                            repo = repo.repo,
                            branch = obj.csStr("branch").orEmpty(),
                            machine = obj.csStr("machine"),
                            devcontainerPath = null,
                        ).getOrThrow()
                        "Created Codespace '${created.name}' [${created.state}]."
                    }
                    name.isBlank() -> "ERROR: 'name' is required (no paired Codespace configured)."
                    // Never delete the paired Codespace just because 'name' was left out.
                    action == "delete" && obj.csStr("name").isNullOrBlank() ->
                        "ERROR: 'name' must be given explicitly for delete."
                    action == "status" -> {
                        val info = rest.listCodespaces(config).getOrThrow().firstOrNull { it.name == name }
                        if (info == null) "Codespace '$name' not found."
                        else "${info.name} [${info.state}] ${info.repositoryFullName}@${info.branch} " +
                            "(${info.machineDisplayName}); bridge connected=${bridgeManager.state.value.connected}"
                    }
                    action == "start" -> {
                        rest.startCodespace(config, name).getOrThrow()
                        "Starting Codespace '$name'."
                    }
                    action == "stop" -> {
                        rest.stopCodespace(config, name).getOrThrow()
                        if (name == pairedCs) bridgeManager.disconnect()
                        "Stopping Codespace '$name'."
                    }
                    action == "delete" -> {
                        rest.deleteCodespace(config, name).getOrThrow()
                        if (name == pairedCs) bridgeManager.disconnect()
                        "Deleted Codespace '$name'."
                    }
                    else -> {
                        bridgeManager.connectPaired(
                            codespaceName = name,
                            repoFullName = repo?.fullName,
                            branch = obj.csStr("branch"),
                        ).getOrThrow()
                        "Bridge connected to '$name'."
                    }
                }
                csText(result)
            },
        ),
        Tool(
            name = "shell_exec",
            description = "Run a shell command inside the paired Codespace via native bridge.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("cmd", buildJsonObject { put("type", "string") })
                        put("cwd", buildJsonObject { put("type", "string") })
                        put("timeout_s", buildJsonObject { put("type", "integer") })
                        put("max_output_chars", buildJsonObject { put("type", "integer") })
                    },
                    required = listOf("cmd"),
                )
            },
            needsApproval = { el ->
                val cmd = (el as? JsonObject)?.csStr("cmd").orEmpty()
                DANGEROUS_CMD_REGEX.containsMatchIn(cmd)
            },
            execute = { input ->
                val obj = input.jsonObject
                val client = requireClient()
                val body = JSONObject()
                    .put("cmd", obj.csStr("cmd").orEmpty())
                    .put("cwd", obj.csStr("cwd") ?: ".")
                    .put("timeout_s", obj.csInt("timeout_s") ?: 120)
                obj.csInt("max_output_chars")?.let { body.put("max_output_chars", it) }
                val res = client.post("/api/exec", body)
                val out = buildString {
                    appendLine("exit_code=${res.optInt("exit_code")}")
                    val stdout = res.optString("stdout")
                    val stderr = res.optString("stderr")
                    if (stdout.isNotBlank()) appendLine(stdout)
                    if (stderr.isNotBlank()) appendLine("[stderr]\n$stderr")
                }.trim()
                csText(out)
            },
        ),
        Tool(
            name = "run_terminal",
            description = "Run a command in the Codespace (git, gradle, npm, python, godot, curl...), including " +
                "long builds. action run waits up to wait_s seconds and returns stdout, stderr and the exit code; " +
                "if still running it returns a job_id: use action status with it to keep waiting, or stop.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("action", buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray { TERMINAL_ACTIONS.forEach { add(JsonPrimitive(it)) } })
                        })
                        listOf("command", "cwd", "job_id").forEach { key ->
                            put(key, buildJsonObject { put("type", "string") })
                        }
                        put("wait_s", buildJsonObject { put("type", "integer") })
                    },
                )
            },
            needsApproval = { el ->
                DANGEROUS_CMD_REGEX.containsMatchIn((el as? JsonObject)?.csStr("command").orEmpty())
            },
            execute = { input ->
                val obj = input.jsonObject
                val action = obj.csStr("action")?.takeIf { it.isNotBlank() } ?: "run"
                val waitMs = (obj.csInt("wait_s") ?: 60).coerceIn(5, 900) * 1000L
                val given = obj.csStr("job_id").orEmpty()
                val result: String = when {
                    action !in TERMINAL_ACTIONS -> "ERROR: action must be one of ${TERMINAL_ACTIONS.joinToString()}."
                    action == "run" -> {
                        val command = obj.csStr("command").orEmpty()
                        if (command.isBlank()) {
                            "ERROR: 'command' is required."
                        } else {
                            val client = requireClient()
                            val jobId = newJobId()
                            val cwd = obj.csStr("cwd")?.takeIf { it.isNotBlank() }
                            val cd = cwd?.let { "cd ${shellQuote(it)} || exit 1\n" }.orEmpty()
                            client.startJob(jobId, "export PATH=\"\$HOME/.local/bin:\$PATH\"\n$cd$command", "")
                            terminalReport(jobId, client.awaitJob(jobId, false, waitMs, pollMs = 1500))
                        }
                    }
                    !isJobId(given) -> "ERROR: a valid 'job_id' is required."
                    action == "stop" -> {
                        requireClient().cancelJob(given)
                        "Stopped job $given."
                    }
                    else -> terminalReport(given, requireClient().awaitJob(given, false, waitMs, pollMs = 1500))
                }
                csText(result)
            },
        ),
        Tool(
            name = "delegate_to_agent",
            description = "Hand a self-contained task to a second coding agent in the Codespace (claude, codex or " +
                "antigravity) and get its answer. role plan and review only read and edit nothing on their own; " +
                "implement, test and fix_build may run commands. Give all needed context in 'task'.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("agent", buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray { DELEGATES.keys.forEach { add(JsonPrimitive(it)) } })
                        })
                        put("role", buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray { ROLES.keys.forEach { add(JsonPrimitive(it)) } })
                        })
                        put("task", buildJsonObject { put("type", "string") })
                    },
                    required = listOf("agent", "role", "task"),
                )
            },
            needsApproval = { true },
            execute = { input ->
                val obj = input.jsonObject
                val agent = DELEGATES[obj.csStr("agent")]
                val role = obj.csStr("role").orEmpty()
                val instruction = ROLES[role]
                val task = obj.csStr("task").orEmpty()
                val result = if (agent == null || instruction == null || task.isBlank()) {
                    "ERROR: need agent (${DELEGATES.keys.joinToString()}), role (${ROLES.keys.joinToString()}) and task."
                } else {
                    bridgeManager.runAgentTurn(
                        agent = agent,
                        prompt = "$instruction\n\nTask:\n$task",
                        sessionId = null,
                        autoRun = role !in READ_ONLY_ROLES,
                        api = agentApi(agent),
                    ).text
                }
                csText(result)
            },
        ),
        Tool(
            name = "fs_tree",
            description = "List directory tree inside the Codespace workspace.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("path", buildJsonObject { put("type", "string") })
                        put("max_depth", buildJsonObject { put("type", "integer") })
                        put("max_entries", buildJsonObject { put("type", "integer") })
                    },
                )
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val client = requireClient()
                val res = client.post(
                    "/api/fs/tree",
                    JSONObject()
                        .put("path", obj.csStr("path") ?: ".")
                        .put("max_depth", obj.csInt("max_depth") ?: 4)
                        .put("max_entries", obj.csInt("max_entries") ?: 400),
                )
                val arr = res.optJSONArray("entries") ?: JSONArray()
                val lines = List(arr.length()) { arr.optString(it) }
                csText(lines.joinToString("\n") + if (res.optBoolean("truncated")) "\n[truncated]" else "")
            },
        ),
        Tool(
            name = "fs_read_range",
            description = "Read numbered lines of a file inside the Codespace.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("path", buildJsonObject { put("type", "string") })
                        put("start_line", buildJsonObject { put("type", "integer") })
                        put("end_line", buildJsonObject { put("type", "integer") })
                    },
                    required = listOf("path"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val client = requireClient()
                val res = client.post(
                    "/api/fs/read_range",
                    JSONObject()
                        .put("path", obj.csStr("path").orEmpty())
                        .put("start_line", obj.csInt("start_line") ?: 1)
                        .apply { obj.csInt("end_line")?.let { put("end_line", it) } },
                )
                csText("${res.optString("path")} (total=${res.optInt("total_lines")}):\n${res.optString("content")}")
            },
        ),
        Tool(
            name = "fs_grep",
            description = "Search text/regex in the Codespace workspace.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("pattern", buildJsonObject { put("type", "string") })
                        put("path", buildJsonObject { put("type", "string") })
                        put("glob", buildJsonObject { put("type", "string") })
                        put("ignore_case", buildJsonObject { put("type", "boolean") })
                        put("fixed_string", buildJsonObject { put("type", "boolean") })
                        put("max_results", buildJsonObject { put("type", "integer") })
                    },
                    required = listOf("pattern"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val client = requireClient()
                val body = JSONObject()
                    .put("pattern", obj.csStr("pattern").orEmpty())
                    .put("path", obj.csStr("path") ?: ".")
                    .put("glob", obj.csStr("glob") ?: "")
                    .put("ignore_case", obj.csBool("ignore_case") ?: false)
                obj.csBool("fixed_string")?.let { body.put("fixed_string", it) }
                obj.csInt("max_results")?.let { body.put("max_results", it) }
                val res = client.post("/api/fs/grep", body)
                csText(res.toString())
            },
        ),
        Tool(
            name = "fs_patch_file",
            description = "Patch a Codespace file with exact search/replace edits or unified diff.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("path", buildJsonObject { put("type", "string") })
                        put("edits", buildJsonObject { put("type", "array") })
                        put("unified_diff", buildJsonObject { put("type", "string") })
                        put("expected_sha256", buildJsonObject { put("type", "string") })
                    },
                )
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val client = requireClient()
                val body = JSONObject()
                obj.csStr("path")?.let { body.put("path", it) }
                obj.csStr("unified_diff")?.let { body.put("unified_diff", it) }
                obj.csStr("expected_sha256")?.let { body.put("expected_sha256", it) }
                obj["edits"]?.let { editsEl ->
                    if (editsEl is JsonArray) {
                        val arr = JSONArray()
                        editsEl.forEach { e ->
                            val eo = e.jsonObject
                            arr.put(
                                JSONObject()
                                    .put("old_text", eo.csStr("old_text").orEmpty())
                                    .put("new_text", eo.csStr("new_text").orEmpty())
                                    .put("replace_all", eo.csBool("replace_all") ?: false)
                            )
                        }
                        body.put("edits", arr)
                    }
                }
                val res = client.post("/api/fs/patch", body)
                csText(res.toString())
            },
        ),
        Tool(
            name = "fs_write_file",
            description = "Write a file inside the Codespace workspace.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("path", buildJsonObject { put("type", "string") })
                        put("content", buildJsonObject { put("type", "string") })
                        put("create_only", buildJsonObject { put("type", "boolean") })
                    },
                    required = listOf("path", "content"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val client = requireClient()
                val body = JSONObject()
                    .put("path", obj.csStr("path").orEmpty())
                    .put("content", obj.csStr("content").orEmpty())
                obj.csBool("create_only")?.let { body.put("create_only", it) }
                val res = client.post("/api/fs/write", body)
                csText(res.toString())
            },
        ),
        Tool(
            name = "zip_inspect",
            description = "List entries in a zip/tar.gz archive inside the Codespace or a local chat attachment.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("path", buildJsonObject { put("type", "string") })
                        put("attachment_id", buildJsonObject { put("type", "string") })
                        put("max_entries", buildJsonObject { put("type", "integer") })
                    },
                )
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val remotePath = obj.csStr("path")?.takeIf { it.isNotBlank() }
                val attId = obj.csStr("attachment_id")?.takeIf { it.isNotBlank() }
                val maxEntries = (obj.csInt("max_entries") ?: 200).coerceIn(1, 1000)
                if (remotePath != null) {
                    val client = requireClient()
                    val res = client.post(
                        "/api/fs/zip_inspect",
                        JSONObject()
                            .put("path", remotePath)
                            .put("max_entries", maxEntries),
                    )
                    csText(res.toString())
                } else if (attId != null) {
                    val file = attachmentStore.findOrResolve(attId)
                        ?: return@Tool csText("ERROR: Attachment '$attId' not found on device.")
                    val summary = runCatching {
                        java.util.zip.ZipFile(file).use { zf ->
                            val names = zf.entries().asSequence().take(maxEntries).map {
                                "${it.name} (${it.size}B)"
                            }.toList()
                            "Local zip '${file.name}' (${names.size} entries shown):\n" + names.joinToString("\n")
                        }
                    }.getOrElse { "ERROR inspecting local archive '${file.name}': ${it.message}" }
                    csText(summary)
                } else {
                    csText("ERROR: Provide either 'path' (Codespace archive) or 'attachment_id' (local zip).")
                }
            },
        ),
        Tool(
            name = "zip_extract",
            description = "Safely extract a zip/tar.gz archive inside the Codespace.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("path", buildJsonObject { put("type", "string") })
                        put("dest", buildJsonObject { put("type", "string") })
                        put("overwrite", buildJsonObject { put("type", "boolean") })
                    },
                    required = listOf("path", "dest"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val client = requireClient()
                val res = client.post(
                    "/api/fs/zip_extract",
                    JSONObject()
                        .put("path", obj.csStr("path").orEmpty())
                        .put("dest", obj.csStr("dest").orEmpty())
                        .put("overwrite", obj.csBool("overwrite") ?: false),
                )
                csText(res.toString())
            },
        ),
        Tool(
            name = "codespace_upload_attachment",
            description = "Stream a local phone attachment directly to the Codespace workspace.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("attachment_id", buildJsonObject { put("type", "string") })
                        put("path", buildJsonObject { put("type", "string") })
                        put("dest_name", buildJsonObject { put("type", "string") })
                        put("overwrite", buildJsonObject { put("type", "boolean") })
                    },
                    required = listOf("attachment_id"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val id = obj.csStr("attachment_id").orEmpty()
                val file = attachmentStore.findOrResolve(id)
                    ?: return@Tool csText("ERROR: Attachment '$id' not found.")
                val targetName = obj.csStr("path")?.takeIf { it.isNotBlank() }
                    ?: obj.csStr("dest_name")?.takeIf { it.isNotBlank() }
                    ?: file.name
                val overwrite = obj.csBool("overwrite") ?: true
                val res = bridgeManager.uploadLocalFile(file, targetName, overwrite = overwrite)
                csText(res.fold({ it.summary }, { "ERROR: ${it.message}" }))
            },
        ),
        Tool(
            name = "terminal_read",
            description = "Capture recent text from a tmux terminal session inside the Codespace.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("session", buildJsonObject { put("type", "string") })
                        put("history", buildJsonObject { put("type", "integer") })
                    },
                    required = listOf("session"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val client = requireClient()
                val res = client.post(
                    "/api/term/capture",
                    JSONObject()
                        .put("session", obj.csStr("session").orEmpty())
                        .put("history", obj.csInt("history") ?: 200),
                )
                csText(res.optString("text"))
            },
        ),
        Tool(
            name = "terminal_send",
            description = "Send text or keys to a tmux terminal session inside the Codespace.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("session", buildJsonObject { put("type", "string") })
                        put("text", buildJsonObject { put("type", "string") })
                        put("enter", buildJsonObject { put("type", "boolean") })
                        put("keys", buildJsonObject { put("type", "array") })
                    },
                    required = listOf("session"),
                )
            },
            needsApproval = { true },
            execute = { input ->
                val obj = input.jsonObject
                val client = requireClient()
                val keys = JSONArray()
                (obj["keys"] as? JsonArray)?.forEach { k -> (k as? JsonPrimitive)?.contentOrNull?.let { keys.put(it) } }
                client.post(
                    "/api/term/send",
                    JSONObject()
                        .put("session", obj.csStr("session").orEmpty())
                        .put("text", obj.csStr("text").orEmpty())
                        .put("enter", obj.csBool("enter") ?: false)
                        .put("keys", keys),
                )
                csText("Sent to terminal session '${obj.csStr("session")}'.")
            },
        ),
    )
}

private fun csText(s: String) = listOf(UIMessagePart.Text(s))
private fun JsonObject.csStr(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.csBool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull
private fun JsonObject.csInt(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull
