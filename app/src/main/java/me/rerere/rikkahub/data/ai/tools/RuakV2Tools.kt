package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.AgentSessionRuntime
import me.rerere.rikkahub.data.db.dao.AgentStateDAO
import me.rerere.rikkahub.data.db.entity.ScratchpadEntity
import me.rerere.rikkahub.data.files.AttachmentStore
import me.rerere.rikkahub.data.github.GitHubApiClient
import me.rerere.rikkahub.data.github.GitHubBatchFile
import me.rerere.rikkahub.data.github.GitHubBranchGuard
import me.rerere.rikkahub.data.github.GitHubConfig
import me.rerere.rikkahub.data.github.GitHubEdit
import me.rerere.rikkahub.data.github.GitHubRepoRef
import me.rerere.rikkahub.data.github.batchCommit
import me.rerere.rikkahub.data.github.createTag
import me.rerere.rikkahub.data.github.deleteBranch
import me.rerere.rikkahub.data.github.deleteFile
import me.rerere.rikkahub.data.github.getCommitDiff
import me.rerere.rikkahub.data.github.getRepoMetadata
import me.rerere.rikkahub.data.github.getRepoTree
import me.rerere.rikkahub.data.github.listTags
import me.rerere.rikkahub.data.github.mergeBranch
import me.rerere.rikkahub.data.github.patchFile
import me.rerere.rikkahub.data.github.readFileRange
import me.rerere.rikkahub.data.github.uploadFileToRepoStreaming
import me.rerere.rikkahub.data.github.uploadReleaseAssetStreaming
import java.util.concurrent.ConcurrentHashMap
import kotlin.uuid.Uuid

data class TaskPlanItem(val title: String, val status: String = "pending")

/** Observable per-conversation checklist updated by task_plan_update tool. */
object TaskPlanStore {
    private val plans = ConcurrentHashMap<String, MutableStateFlow<List<TaskPlanItem>>>()
    fun flow(conversationId: String): StateFlow<List<TaskPlanItem>> =
        plans.getOrPut(conversationId) { MutableStateFlow(emptyList()) }.asStateFlow()
    fun update(conversationId: String, items: List<TaskPlanItem>) {
        plans.getOrPut(conversationId) { MutableStateFlow(emptyList()) }.value = items
    }
}

/**
 * Core V2 tools (`load_tool_group`, `task_plan_update`, `scratchpad_save`, `scratchpad_read`)
 * plus the complete Bug 3 GitHub tools matching 02_COMPLETE_TOOL_SCHEMAS.json.
 * Only tools with real working executors are returned here.
 */
fun createCoreV2Tools(
    conversationId: Uuid,
    agentStateDao: AgentStateDAO,
    runtime: AgentSessionRuntime?,
): List<Tool> {
    val cid = conversationId.toString()
    return listOf(
        Tool(
            name = "load_tool_group",
            description = "Make another tool group available from the next step (github_read, github_write, github_ci, codespace, archive, device).",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("group", buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray {
                                listOf("github_read", "github_write", "github_ci", "codespace", "archive", "device")
                                    .forEach { add(JsonPrimitive(it)) }
                            })
                        })
                    },
                    required = listOf("group"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val group = input.jsonObject.v2Str("group").orEmpty()
                runtime?.loadedGroups?.add(group)
                v2Text("Loaded tool group '$group'. Its tools will be active on the next step.")
            },
        ),
        Tool(
            name = "task_plan_update",
            description = "Create or replace the visible task checklist. Call once at start and when status changes.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("items", buildJsonObject {
                            put("type", "array")
                            put("items", buildJsonObject {
                                put("type", "object")
                                put("properties", buildJsonObject {
                                    put("title", buildJsonObject { put("type", "string") })
                                    put("status", buildJsonObject { put("type", "string") })
                                })
                            })
                        })
                    },
                    required = listOf("items"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val arr = input.jsonObject["items"] as? JsonArray ?: JsonArray(emptyList())
                val items = arr.mapNotNull { elem ->
                    when (elem) {
                        is JsonObject -> elem.v2Str("title")?.let {
                            TaskPlanItem(it, elem.v2Str("status") ?: "pending")
                        }
                        is JsonPrimitive -> elem.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                            TaskPlanItem(it, "pending")
                        }
                        else -> null
                    }
                }
                TaskPlanStore.update(cid, items)
                v2Text("Updated task plan (${items.size} items).")
            },
        ),
        Tool(
            name = "scratchpad_save",
            description = "Persist a short note (max 4000 chars) that survives context compaction.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("key", buildJsonObject { put("type", "string") })
                        put("content", buildJsonObject { put("type", "string") })
                        put("append", buildJsonObject { put("type", "boolean") })
                    },
                    required = listOf("key", "content"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val key = obj.v2Str("key")?.trim().orEmpty()
                val content = obj.v2Str("content").orEmpty().take(4000)
                val append = obj.v2Bool("append") ?: false
                if (key.isEmpty()) return@Tool v2Text("ERROR: 'key' is required.")
                val finalContent = if (append) {
                    val prev = agentStateDao.getScratchpad(cid, key)?.content.orEmpty()
                    (prev + "\n" + content).trim().take(4000)
                } else content
                agentStateDao.putScratchpad(ScratchpadEntity(cid, key, finalContent, System.currentTimeMillis()))
                v2Text("Saved scratchpad note '$key' (${finalContent.length} chars).")
            },
        ),
        Tool(
            name = "scratchpad_read",
            description = "Read one saved scratchpad note, or list keys when 'key' is omitted.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("key", buildJsonObject { put("type", "string") })
                    },
                )
            },
            needsApproval = { false },
            execute = { input ->
                val key = input.jsonObject.v2Str("key")?.trim()
                if (key.isNullOrEmpty()) {
                    val keys = agentStateDao.listScratchpadKeys(cid)
                    v2Text(if (keys.isEmpty()) "No scratchpad notes saved." else "Keys: ${keys.joinToString(", ")}")
                } else {
                    val entry = agentStateDao.getScratchpad(cid, key)
                    v2Text(entry?.content ?: "ERROR: scratchpad key '$key' not found.")
                }
            },
        ),
    )
}

fun createGitHubV2ExtraTools(
    gitHubConfig: GitHubConfig,
    gitHubClient: GitHubApiClient,
    attachmentStore: AttachmentStore,
    defaultRepoFullName: String,
    activeBranch: String,
    defaultBranch: String?,
): List<Tool> {
    if (!gitHubConfig.isConnected) return emptyList()
    val fallbackRepo = GitHubRepoRef.parse(defaultRepoFullName) ?: return emptyList()
    val effectiveBase = defaultBranch?.takeIf { it.isNotBlank() } ?: "main"

    fun resolveRepo(obj: JsonObject): GitHubRepoRef {
        val o = obj.v2Str("owner")?.takeIf { it.isNotBlank() } ?: fallbackRepo.owner
        val r = obj.v2Str("repo")?.takeIf { it.isNotBlank() } ?: fallbackRepo.repo
        return GitHubRepoRef(o, r)
    }

    fun isDefaultBranch(branch: String): Boolean =
        GitHubBranchGuard.isProtectedBranch(branch, effectiveBase)

    return listOf(
        Tool(
            name = "github_get_repo",
            description = "Repository metadata: default branch, visibility, permissions, size.",
            parameters = { repoParams() },
            needsApproval = { false },
            execute = { input ->
                val ref = resolveRepo(input.jsonObject)
                v2Text(gitHubClient.getRepoMetadata(gitHubConfig, ref))
            },
        ),
        Tool(
            name = "github_get_repo_tree",
            description = "Full recursive file tree in ONE call. Always prefer this over listing folders.",
            parameters = {
                repoParams {
                    put("ref", buildJsonObject { put("type", "string") })
                    put("path_prefix", buildJsonObject { put("type", "string") })
                    put("max_entries", buildJsonObject { put("type", "integer") })
                }
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val ref = obj.v2Str("ref")?.takeIf { it.isNotBlank() } ?: activeBranch.ifBlank { effectiveBase }
                val res = gitHubClient.getRepoTree(
                    gitHubConfig,
                    resolveRepo(obj),
                    ref = ref,
                    pathPrefix = obj.v2Str("path_prefix").orEmpty(),
                    maxEntries = obj.v2Int("max_entries") ?: 800,
                )
                val note = if (res.truncated) "\n[truncated=true; narrow with path_prefix]" else ""
                v2Text("Tree ($ref, ${res.entries.size} entries, truncated=${res.truncated}):\n" + res.entries.joinToString("\n") + note)
            },
        ),
        Tool(
            name = "github_read_file_range",
            description = "Read numbered lines (N|line) of a file. Default lines 1-200; max 800 per call.",
            parameters = {
                repoParams(required = listOf("path")) {
                    put("path", buildJsonObject { put("type", "string") })
                    put("ref", buildJsonObject { put("type", "string") })
                    put("start_line", buildJsonObject { put("type", "integer") })
                    put("end_line", buildJsonObject { put("type", "integer") })
                }
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val path = obj.v2Str("path") ?: return@Tool v2Text("ERROR: path is required.")
                val ref = obj.v2Str("ref")?.takeIf { it.isNotBlank() } ?: activeBranch.ifBlank { effectiveBase }
                val res = gitHubClient.readFileRange(
                    gitHubConfig,
                    resolveRepo(obj),
                    path = path,
                    ref = ref,
                    startLine = obj.v2Int("start_line") ?: 1,
                    endLine = obj.v2Int("end_line"),
                )
                v2Text("${res.path} (${res.startLine}-${res.endLine} of total_lines=${res.totalLines}):\n${res.content}")
            },
        ),
        Tool(
            name = "github_list_tags",
            description = "List git tags with commit SHAs.",
            parameters = {
                repoParams {
                    put("page", buildJsonObject { put("type", "integer") })
                    put("per_page", buildJsonObject { put("type", "integer") })
                }
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val tags = gitHubClient.listTags(
                    gitHubConfig,
                    resolveRepo(obj),
                    page = obj.v2Int("page") ?: 1,
                    perPage = obj.v2Int("per_page") ?: 30,
                )
                v2Text(if (tags.isEmpty()) "No tags found." else tags.joinToString("\n") { "${it.name} ${it.sha.take(7)}" })
            },
        ),
        Tool(
            name = "github_create_tag",
            description = "Create a lightweight or annotated git tag.",
            parameters = {
                repoParams(required = listOf("tag", "target")) {
                    put("tag", buildJsonObject { put("type", "string") })
                    put("target", buildJsonObject { put("type", "string") })
                    put("message", buildJsonObject { put("type", "string") })
                }
            },
            needsApproval = { true },
            execute = { input ->
                val obj = input.jsonObject
                val tag = gitHubClient.createTag(
                    gitHubConfig,
                    resolveRepo(obj),
                    tag = obj.v2Str("tag").orEmpty(),
                    target = obj.v2Str("target").orEmpty(),
                    message = obj.v2Str("message"),
                )
                v2Text("Created tag '${tag.name}' -> ${tag.sha.take(7)}.")
            },
        ),
        Tool(
            name = "github_list_releases",
            description = "List published GitHub Releases and their assets.",
            parameters = {
                repoParams {
                    put("per_page", buildJsonObject { put("type", "integer") })
                    put("limit", buildJsonObject { put("type", "integer") })
                }
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val count = (obj.v2Int("per_page") ?: obj.v2Int("limit") ?: 10).coerceIn(1, 30)
                val releases = gitHubClient.listReleases(gitHubConfig, resolveRepo(obj), count)
                v2Text(
                    if (releases.isEmpty()) "No releases found."
                    else releases.joinToString("\n") {
                        "${it.tagName} (${it.name})${if (it.prerelease) " [prerelease]" else ""} assets=${it.assetNames.joinToString()}"
                    }
                )
            },
        ),
        Tool(
            name = "github_list_commits",
            description = "Recent commits, one line each.",
            parameters = {
                repoParams {
                    put("ref", buildJsonObject { put("type", "string") })
                    put("path", buildJsonObject { put("type", "string") })
                    put("per_page", buildJsonObject { put("type", "integer") })
                }
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val commits = gitHubClient.listCommits(
                    gitHubConfig,
                    resolveRepo(obj),
                    branch = obj.v2Str("ref")?.takeIf { it.isNotBlank() } ?: activeBranch.ifBlank { effectiveBase },
                    path = obj.v2Str("path"),
                    perPage = obj.v2Int("per_page") ?: 15,
                )
                v2Text(commits.joinToString("\n") { "${it.sha.take(7)} ${it.date.take(10)} ${it.author}: ${it.message}" })
            },
        ),
        Tool(
            name = "github_get_commit_diff",
            description = "Diff of one commit (sha) or compare (base...head).",
            parameters = {
                repoParams {
                    put("sha", buildJsonObject { put("type", "string") })
                    put("base", buildJsonObject { put("type", "string") })
                    put("head", buildJsonObject { put("type", "string") })
                    put("path", buildJsonObject { put("type", "string") })
                }
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                v2Text(
                    gitHubClient.getCommitDiff(
                        gitHubConfig,
                        resolveRepo(obj),
                        sha = obj.v2Str("sha"),
                        base = obj.v2Str("base"),
                        head = obj.v2Str("head"),
                        pathFilter = obj.v2Str("path"),
                    )
                )
            },
        ),
        Tool(
            name = "github_get_pr",
            description = "Pull request status, mergeability, and metadata.",
            parameters = {
                repoParams(required = listOf("number")) {
                    put("number", buildJsonObject { put("type", "integer") })
                }
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val pr = gitHubClient.getPullRequest(gitHubConfig, resolveRepo(obj), obj.v2Int("number") ?: 0)
                v2Text("PR #${pr.number} [${pr.state}] ${pr.title}\n${pr.headRef} -> ${pr.baseRef} mergeable=${pr.mergeableState}\n${pr.htmlUrl}")
            },
        ),
        Tool(
            name = "github_delete_branch",
            description = "Delete a non-default, non-protected branch. Always asks confirmation.",
            parameters = {
                repoParams(required = listOf("branch")) {
                    put("branch", buildJsonObject { put("type", "string") })
                }
            },
            needsApproval = { true },
            execute = { input ->
                val obj = input.jsonObject
                v2Text(gitHubClient.deleteBranch(gitHubConfig, resolveRepo(obj), obj.v2Str("branch").orEmpty()))
            },
        ),
        Tool(
            name = "github_merge_branch",
            description = "Merge head into base without a PR (201 merged, 204 nothing to merge, 409 conflict).",
            parameters = {
                repoParams(required = listOf("base", "head")) {
                    put("base", buildJsonObject { put("type", "string") })
                    put("head", buildJsonObject { put("type", "string") })
                    put("commit_message", buildJsonObject { put("type", "string") })
                }
            },
            needsApproval = { el -> isDefaultBranch((el as? JsonObject)?.v2Str("base").orEmpty()) },
            execute = { input ->
                val obj = input.jsonObject
                val res = gitHubClient.mergeBranch(
                    gitHubConfig,
                    resolveRepo(obj),
                    base = obj.v2Str("base").orEmpty(),
                    head = obj.v2Str("head").orEmpty(),
                    commitMessage = obj.v2Str("commit_message"),
                )
                v2Text(res.message + if (res.sha.isNotBlank()) " (${res.sha.take(7)})" else "")
            },
        ),
        Tool(
            name = "github_patch_file",
            description = "Edit part of one file with search/replace and commit it (retries once on 409 conflict).",
            parameters = {
                repoParams(required = listOf("path", "branch", "edits", "message")) {
                    put("path", buildJsonObject { put("type", "string") })
                    put("branch", buildJsonObject { put("type", "string") })
                    put("edits", buildJsonObject { put("type", "array") })
                    put("message", buildJsonObject { put("type", "string") })
                }
            },
            needsApproval = { el -> isDefaultBranch((el as? JsonObject)?.v2Str("branch").orEmpty()) },
            execute = { input ->
                val obj = input.jsonObject
                val editsArr = obj["edits"]?.jsonArray ?: JsonArray(emptyList())
                val edits = editsArr.map {
                    val e = it.jsonObject
                    GitHubEdit(e.v2Str("old_text").orEmpty(), e.v2Str("new_text").orEmpty(), e.v2Bool("replace_all") ?: false)
                }
                v2Text(
                    gitHubClient.patchFile(
                        gitHubConfig,
                        resolveRepo(obj),
                        path = obj.v2Str("path").orEmpty(),
                        branch = obj.v2Str("branch").orEmpty(),
                        edits = edits,
                        message = obj.v2Str("message").orEmpty(),
                    )
                )
            },
        ),
        Tool(
            name = "github_batch_commit",
            description = "Commit multiple file adds/edits/deletes atomically in ONE call (retries once on 422 non-FF).",
            parameters = {
                repoParams(required = listOf("branch", "message", "files")) {
                    put("branch", buildJsonObject { put("type", "string") })
                    put("message", buildJsonObject { put("type", "string") })
                    put("files", buildJsonObject { put("type", "array") })
                }
            },
            needsApproval = { el -> isDefaultBranch((el as? JsonObject)?.v2Str("branch").orEmpty()) },
            execute = { input ->
                val obj = input.jsonObject
                val arr = obj["files"]?.jsonArray ?: JsonArray(emptyList())
                val files = arr.map { elem ->
                    val f = elem.jsonObject
                    val attId = f.v2Str("attachment_id")
                    val attText = if (!attId.isNullOrBlank()) {
                        attachmentStore.findOrResolve(attId)?.bufferedReader()?.use { it.readText() }
                    } else null
                    val edits = f["edits"]?.jsonArray?.map {
                        val eo = it.jsonObject
                        GitHubEdit(eo.v2Str("old_text").orEmpty(), eo.v2Str("new_text").orEmpty(), eo.v2Bool("replace_all") ?: false)
                    }
                    GitHubBatchFile(
                        path = f.v2Str("path").orEmpty(),
                        content = f.v2Str("content") ?: attText,
                        edits = edits,
                        delete = f.v2Bool("delete") ?: false,
                    )
                }
                val res = gitHubClient.batchCommit(
                    gitHubConfig,
                    resolveRepo(obj),
                    branch = obj.v2Str("branch").orEmpty(),
                    defaultBranch = effectiveBase,
                    message = obj.v2Str("message").orEmpty(),
                    files = files,
                )
                v2Text("Committed ${res.fileCount} file(s) to '${res.branch}': ${res.commitSha.take(7)} (${res.htmlUrl})")
            },
        ),
        Tool(
            name = "github_delete_file",
            description = "Delete one file in a commit.",
            parameters = {
                repoParams(required = listOf("path", "branch", "message")) {
                    put("path", buildJsonObject { put("type", "string") })
                    put("branch", buildJsonObject { put("type", "string") })
                    put("message", buildJsonObject { put("type", "string") })
                }
            },
            needsApproval = { true },
            execute = { input ->
                val obj = input.jsonObject
                v2Text(
                    gitHubClient.deleteFile(
                        gitHubConfig,
                        resolveRepo(obj),
                        path = obj.v2Str("path").orEmpty(),
                        branch = obj.v2Str("branch").orEmpty(),
                        message = obj.v2Str("message").orEmpty(),
                    )
                )
            },
        ),
        Tool(
            name = "github_upload_binary_or_zip",
            description = "Stream a chat attachment (zip, image, binary) to a repo file (<=40MB) or release asset.",
            parameters = {
                repoParams(required = listOf("attachment_id", "destination", "path")) {
                    put("attachment_id", buildJsonObject { put("type", "string") })
                    put("destination", buildJsonObject { put("type", "string") })
                    put("path", buildJsonObject { put("type", "string") })
                    put("branch", buildJsonObject { put("type", "string") })
                    put("release_tag", buildJsonObject { put("type", "string") })
                    put("message", buildJsonObject { put("type", "string") })
                }
            },
            needsApproval = { true },
            execute = { input ->
                val obj = input.jsonObject
                val id = obj.v2Str("attachment_id").orEmpty()
                val file = attachmentStore.findOrResolve(id)
                    ?: return@Tool v2Text("ERROR: Attachment '$id' not found on device.")
                val repo = resolveRepo(obj)
                val dest = obj.v2Str("destination").orEmpty()
                val path = obj.v2Str("path").orEmpty()
                val result = if (dest == "release_asset") {
                    gitHubClient.uploadReleaseAssetStreaming(
                        gitHubConfig,
                        repo,
                        releaseTag = obj.v2Str("release_tag").orEmpty(),
                        file = file,
                        assetName = path,
                    )
                } else {
                    gitHubClient.uploadFileToRepoStreaming(
                        gitHubConfig,
                        repo,
                        file = file,
                        repoPath = path,
                        branch = obj.v2Str("branch")?.takeIf { it.isNotBlank() } ?: activeBranch,
                        message = obj.v2Str("message")?.takeIf { it.isNotBlank() } ?: "Upload ${file.name}",
                    )
                }
                v2Text(result)
            },
        ),
        Tool(
            name = "github_get_workflow_run",
            description = "One workflow run plus its jobs and failed step names.",
            parameters = {
                repoParams(required = listOf("run_id")) {
                    put("run_id", buildJsonObject { put("type", "integer") })
                }
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val runId = obj.v2Long("run_id") ?: return@Tool v2Text("ERROR: run_id required.")
                val jobs = gitHubClient.listWorkflowJobs(gitHubConfig, resolveRepo(obj), runId)
                val lines = jobs.map { j ->
                    val failed = j.steps.filter { it.conclusion == "failure" }.joinToString { it.name }
                    "${j.name} [${j.conclusion ?: j.status}]" + if (failed.isNotEmpty()) " failed_steps: $failed" else ""
                }
                v2Text("Run $runId jobs:\n" + lines.joinToString("\n"))
            },
        ),
        Tool(
            name = "github_get_workflow_run_logs",
            description = "Logs of failed jobs only, filtered around error/FAIL and tail-trimmed.",
            parameters = {
                repoParams(required = listOf("run_id")) {
                    put("run_id", buildJsonObject { put("type", "integer") })
                    put("job_id", buildJsonObject { put("type", "integer") })
                    put("grep", buildJsonObject { put("type", "string") })
                    put("tail_lines", buildJsonObject { put("type", "integer") })
                }
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val ref = resolveRepo(obj)
                val runId = obj.v2Long("run_id") ?: return@Tool v2Text("ERROR: run_id required.")
                val jobId = obj.v2Long("job_id")
                val raw = if (jobId != null && jobId > 0L) {
                    gitHubClient.getJobLogs(gitHubConfig, ref, jobId)
                } else {
                    val failedJobs = gitHubClient.listWorkflowJobs(gitHubConfig, ref, runId)
                        .filter { it.conclusion == "failure" }
                    if (failedJobs.isNotEmpty()) {
                        val blocks = mutableListOf<String>()
                        for (j in failedJobs.take(3)) {
                            blocks += "Failed job: ${j.name}\n" + gitHubClient.getJobLogs(gitHubConfig, ref, j.id)
                        }
                        blocks.joinToString("\n\n---\n\n")
                    } else {
                        gitHubClient.getWorkflowRunLogs(gitHubConfig, ref, runId)
                    }
                }
                val grep = obj.v2Str("grep")?.takeIf { it.isNotBlank() }
                val tailLines = (obj.v2Int("tail_lines") ?: 120).coerceIn(10, 500)
                val filtered = if (grep != null) {
                    val lines = raw.lines()
                    val hits = lines.indices.filter { lines[it].contains(grep, ignoreCase = true) }
                    val keep = linkedSetOf<Int>()
                    hits.forEach { h -> ((h - 2).coerceAtLeast(0)..(h + 2).coerceAtMost(lines.lastIndex)).forEach { keep += it } }
                    keep.sorted().joinToString("\n") { "${it + 1}: ${lines[it]}" }.ifBlank { raw.lines().takeLast(tailLines).joinToString("\n") }
                } else {
                    raw.lines().takeLast(tailLines).joinToString("\n")
                }
                v2Text(filtered.take(8000))
            },
        ),
    )
}

private fun repoParams(
    required: List<String> = emptyList(),
    extra: JsonObjectBuilder.() -> Unit = {},
) = InputSchema.Obj(
    properties = buildJsonObject {
        put("owner", buildJsonObject { put("type", "string") })
        put("repo", buildJsonObject { put("type", "string") })
        extra()
    },
    required = required.takeIf { it.isNotEmpty() },
)

private fun v2Text(text: String) = listOf(UIMessagePart.Text(text))
private fun JsonObject.v2Str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.v2Bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull
private fun JsonObject.v2Int(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull
private fun JsonObject.v2Long(k: String): Long? = (this[k] as? JsonPrimitive)?.longOrNull
