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
import me.rerere.rikkahub.codespace.BridgeSessionManager
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.files.AttachmentStore
import org.json.JSONArray
import org.json.JSONObject

private val DANGEROUS_CMD_REGEX = Regex(
    """(\brm\s+-[a-zA-Z]*[rf]|\bgit\s+push\b.*(--force|-f\b)|\bgit\s+reset\s+--hard|\bgit\s+clean\s+-[a-z]*f|\bmkfs\b|\bdd\s+if=|\bcurl\b[^|]*\|\s*(ba)?sh|\bsudo\b)""",
    RegexOption.IGNORE_CASE,
)

/**
 * Codespace & Archive tools matching 02_COMPLETE_TOOL_SCHEMAS.json and ruak_bridge.py routes.
 */
fun createCodespaceTools(
    settings: Settings,
    bridgeManager: BridgeSessionManager,
    attachmentStore: AttachmentStore,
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
            description = "Start or stop a GitHub Codespace by name (defaults to paired codespace).",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("action", buildJsonObject { put("type", "string") })
                        put("name", buildJsonObject { put("type", "string") })
                        put("branch", buildJsonObject { put("type", "string") })
                    },
                    required = listOf("action"),
                )
            },
            needsApproval = { true },
            execute = { input ->
                val obj = input.jsonObject
                val action = obj.csStr("action").orEmpty().lowercase()
                val name = obj.csStr("name")?.takeIf { it.isNotBlank() } ?: pairedCs
                if (name.isBlank()) return@Tool csText("ERROR: 'name' is required (no paired Codespace configured).")
                when (action) {
                    "start" -> {
                        bridgeManager.api().start(name)
                        csText("Starting Codespace '$name'.")
                    }
                    "stop" -> {
                        bridgeManager.api().stop(name)
                        bridgeManager.disconnect()
                        csText("Stopping Codespace '$name'.")
                    }
                    else -> csText("ERROR: action must be 'start' or 'stop'.")
                }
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
