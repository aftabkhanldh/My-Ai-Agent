package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.DiffMetadata
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.toMetadata
import me.rerere.rikkahub.data.agent.AgentPlanItem
import me.rerere.rikkahub.data.agent.AgentRunStore
import me.rerere.rikkahub.data.github.GitHubAgentAction
import me.rerere.rikkahub.data.github.GitHubApiClient
import me.rerere.rikkahub.data.github.GitHubApprovalPolicy
import me.rerere.rikkahub.data.github.GitHubChangeType
import me.rerere.rikkahub.data.github.GitHubConfig
import me.rerere.rikkahub.data.github.GitHubRepoRef
import me.rerere.rikkahub.data.github.GitHubStagingStore
import me.rerere.rikkahub.data.github.GodotWorkflowTemplate
import me.rerere.rikkahub.data.github.PromptInjectionGuard
import java.io.File

data class AtomicEditSpec(
    val path: String,
    val oldText: String,
    val newText: String,
    val replaceAll: Boolean = false,
)

data class PreparedAtomicEdit(
    val path: String,
    val baseOriginal: String,
    val updatedContent: String,
    val baseSha: String?,
)

/**
 * Pure helper validating and computing multiple text replacements atomically:
 * if ANY replacement fails, returns failure without modifying [stagingStore].
 */
internal fun computeAtomicMultiEdits(
    edits: List<AtomicEditSpec>,
    loadCurrent: (String) -> Triple<String, String, String?>, // returns (current, baseOriginal, baseSha)
): Result<List<PreparedAtomicEdit>> = runCatching {
    require(edits.isNotEmpty()) { "edits array cannot be empty" }
    val working = LinkedHashMap<String, Triple<String, String, String?>>()
    for ((index, spec) in edits.withIndex()) {
        val cleanPath = GitHubStagingStore.normalizePath(spec.path)
        require(spec.oldText.isNotEmpty()) { "Edit #$index old_text cannot be empty ($cleanPath)" }
        val (current, baseOriginal, baseSha) = working[cleanPath] ?: loadCurrent(cleanPath)
        val replaced = replaceText(current, spec.oldText, spec.newText, spec.replaceAll)
        working[cleanPath] = Triple(replaced.updated, baseOriginal, baseSha)
    }
    working.entries.map { (path, triple) ->
        PreparedAtomicEdit(
            path = path,
            baseOriginal = triple.second,
            updatedContent = triple.first,
            baseSha = triple.third,
        )
    }
}

/**
 * Additional Phase 3 GitHub & Agent Autonomy tools that do not duplicate existing tools
 * (`github_read_file` already supports line ranges, `github_list_files` already supports
 * recursive trees, and `github_trigger_workflow` already supports `rerun_run_id`).
 */
internal fun createGitHubPhase3Tools(
    gitHubConfig: GitHubConfig,
    gitHubClient: GitHubApiClient,
    stagingStore: GitHubStagingStore,
    cid: String,
    repoRef: GitHubRepoRef,
    activeBranchProvider: () -> String,
    effectiveBase: String,
    onAutoCheckpoint: (suspend (String) -> Unit)?,
    agentRunStore: AgentRunStore?,
    artifactDownloadDir: File?,
    onApkDownloaded: ((File) -> Unit)?,
): List<Tool> {
    val mode = gitHubConfig.parsedApprovalMode
    val token = gitHubConfig.accessToken

    return listOf(
        Tool(
            name = "github_multi_edit",
            description = "Apply multiple text replacements atomically across one or more repository files. If any edit fails, NOTHING is staged.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put(
                            "edits",
                            buildJsonObject {
                                put("type", "array")
                                put("description", "Array of {path, old_text, new_text, replace_all?}")
                                put(
                                    "items",
                                    buildJsonObject {
                                        put("type", "object")
                                        put(
                                            "properties",
                                            buildJsonObject {
                                                put("path", buildJsonObject { put("type", "string") })
                                                put("old_text", buildJsonObject { put("type", "string") })
                                                put("new_text", buildJsonObject { put("type", "string") })
                                                put("replace_all", buildJsonObject { put("type", "boolean") })
                                            },
                                        )
                                        put("required", buildJsonArray { add(JsonPrimitive("path")); add(JsonPrimitive("old_text")); add(JsonPrimitive("new_text")) })
                                    },
                                )
                            },
                        )
                    },
                    required = listOf("edits"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val activeBranch = activeBranchProvider()
                val arr = input.jsonObject["edits"]?.jsonArray ?: error("edits array is required")
                val specs = arr.map { elem ->
                    val o = elem.jsonObject
                    AtomicEditSpec(
                        path = o["path"]?.jsonPrimitive?.contentOrNull ?: error("path required"),
                        oldText = o["old_text"]?.jsonPrimitive?.contentOrNull ?: error("old_text required"),
                        newText = o["new_text"]?.jsonPrimitive?.contentOrNull ?: "",
                        replaceAll = o["replace_all"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false,
                    )
                }
                val loadedCache = HashMap<String, Triple<String, String, String?>>()
                for (cleanPath in specs.map { GitHubStagingStore.normalizePath(it.path) }.distinct()) {
                    val staged = stagingStore.getChange(cid, repoRef.fullName, activeBranch, cleanPath)
                    loadedCache[cleanPath] = if (staged != null) {
                        if (staged.changeType == GitHubChangeType.DELETE) {
                            error("Cannot edit '$cleanPath': staged for deletion.")
                        }
                        Triple(staged.newContent, staged.originalContent, staged.baseSha)
                    } else {
                        val file = gitHubClient.readFile(gitHubConfig, repoRef, activeBranch, cleanPath)
                        if (file.isBinary) error("Cannot edit binary file '$cleanPath'.")
                        Triple(file.content, file.content, file.sha)
                    }
                }
                val prepared = computeAtomicMultiEdits(specs) { path ->
                    loadedCache[path] ?: error("File not loaded: $path")
                }.getOrThrow()

                val combinedDiff = StringBuilder()
                prepared.forEach { item ->
                    val change = stagingStore.stageEdit(
                        conversationId = cid,
                        repoFullName = repoRef.fullName,
                        branch = activeBranch,
                        path = item.path,
                        originalContent = item.baseOriginal,
                        newContent = item.updatedContent,
                        baseSha = item.baseSha,
                    )
                    combinedDiff.appendLine("=== ${change.path} (+${change.additions}/-${change.deletions}) ===")
                    combinedDiff.appendLine(change.unifiedDiff)
                }
                runCatching { onAutoCheckpoint?.invoke("multi-edit-${prepared.size}-files") }
                listOf(
                    UIMessagePart.Text(
                        text = buildJsonObject {
                            put("status", "staged_atomic")
                            put("files_updated", prepared.size)
                            put("replacements_applied", specs.size)
                            put("paths", buildJsonArray { prepared.forEach { add(JsonPrimitive(it.path)) } })
                        }.toString(),
                        metadata = DiffMetadata(combinedDiff.toString().take(24_000)).toMetadata(),
                    )
                )
            },
        ),
        Tool(
            name = "github_compare_branches",
            description = "Compare two branches or refs (base...head) and return ahead/behind counts and changed file paths.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("base", buildJsonObject { put("type", "string"); put("description", "Base branch (default '$effectiveBase').") })
                        put("head", buildJsonObject { put("type", "string"); put("description", "Head branch (default active branch).") })
                    },
                )
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val base = obj["base"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: effectiveBase
                val head = obj["head"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: activeBranchProvider()
                val res = gitHubClient.compareBranches(gitHubConfig, repoRef, base, head)
                listOf(
                    UIMessagePart.Text(
                        buildJsonObject {
                            put("base", res.base)
                            put("head", res.head)
                            put("status", res.status)
                            put("ahead_by", res.aheadBy)
                            put("behind_by", res.behindBy)
                            put("total_commits", res.totalCommits)
                            put("url", res.htmlUrl)
                            put("changed_files", buildJsonArray { res.changedFiles.forEach { add(JsonPrimitive(it)) } })
                        }.toString()
                    )
                )
            },
        ),
        Tool(
            name = "github_commit_history",
            description = "List recent commits on the active branch (or specified branch/file path).",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("branch", buildJsonObject { put("type", "string") })
                        put("path", buildJsonObject { put("type", "string") })
                        put("limit", buildJsonObject { put("type", "integer") })
                    },
                )
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val branch = obj["branch"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: activeBranchProvider()
                val path = obj["path"]?.jsonPrimitive?.contentOrNull
                val limit = obj["limit"]?.jsonPrimitive?.intOrNull ?: 15
                val commits = gitHubClient.listCommits(gitHubConfig, repoRef, branch, path, limit)
                val body = buildJsonObject {
                    put("branch", branch)
                    put(
                        "commits",
                        buildJsonArray {
                            commits.forEach { c ->
                                add(
                                    buildJsonObject {
                                        put("sha", c.sha.take(10))
                                        put("full_sha", c.sha)
                                        put("message", PromptInjectionGuard.scrubSecret(c.message, token))
                                        put("author", c.author)
                                        put("date", c.date)
                                        put("url", c.htmlUrl)
                                    }
                                )
                            }
                        },
                    )
                }.toString()
                listOf(UIMessagePart.Text(body))
            },
        ),
        Tool(
            name = "github_revert_commit",
            description = "Safely stage a revert of a commit onto the active non-protected feature branch (never rewrites history or force pushes). ALWAYS requires confirmation.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("commit_sha", buildJsonObject { put("type", "string"); put("description", "Full or short SHA of the commit to revert.") })
                    },
                    required = listOf("commit_sha"),
                )
            },
            needsApproval = {
                GitHubApprovalPolicy.requiresConfirmation(mode, GitHubAgentAction.REVERT_COMMIT)
            },
            execute = { input ->
                val sha = input.jsonObject["commit_sha"]?.jsonPrimitive?.contentOrNull?.trim()
                    ?: error("commit_sha is required")
                val activeBranch = activeBranchProvider()
                val (parents, files) = gitHubClient.getCommitFilesAndParents(gitHubConfig, repoRef, sha)
                val parentSha = parents.firstOrNull()
                    ?: error("Cannot revert initial root commit with no parent.")
                val touched = mutableListOf<String>()
                for (delta in files) {
                    when (delta.status) {
                        "added" -> {
                            val current = runCatching { gitHubClient.readFile(gitHubConfig, repoRef, activeBranch, delta.path) }.getOrNull()
                            if (current != null && !current.isBinary) {
                                stagingStore.stageDelete(cid, repoRef.fullName, activeBranch, delta.path, current.content, current.sha)
                                touched.add("delete:${delta.path}")
                            }
                        }
                        "removed", "modified" -> {
                            val parentFile = gitHubClient.readFile(gitHubConfig, repoRef, parentSha, delta.path)
                            val current = runCatching { gitHubClient.readFile(gitHubConfig, repoRef, activeBranch, delta.path) }.getOrNull()
                            if (!parentFile.isBinary) {
                                if (current == null) {
                                    stagingStore.stageCreate(cid, repoRef.fullName, activeBranch, delta.path, parentFile.content)
                                    touched.add("restore:${delta.path}")
                                } else {
                                    stagingStore.stageEdit(cid, repoRef.fullName, activeBranch, delta.path, current.content, parentFile.content, current.sha)
                                    touched.add("revert:${delta.path}")
                                }
                            }
                        }
                    }
                }
                listOf(
                    UIMessagePart.Text(
                        buildJsonObject {
                            put("status", "revert_staged")
                            put("reverted_sha", sha)
                            put("parent_sha", parentSha)
                            put("branch", activeBranch)
                            put("staged_operations", buildJsonArray { touched.forEach { add(JsonPrimitive(it)) } })
                            put("note", "Revert staged locally without rewriting history. Review diff and commit when ready.")
                        }.toString()
                    )
                )
            },
        ),
        Tool(
            name = "github_pr_diff",
            description = "Fetch the unified diff and review/issue comments for a Pull Request.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("pr_number", buildJsonObject { put("type", "integer") })
                    },
                    required = listOf("pr_number"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val prNum = input.jsonObject["pr_number"]?.jsonPrimitive?.intOrNull ?: error("pr_number required")
                val diff = gitHubClient.getPullRequestDiff(gitHubConfig, repoRef, prNum)
                val comments = gitHubClient.listPullRequestComments(gitHubConfig, repoRef, prNum)
                val text = buildString {
                    appendLine("PR #$prNum diff & ${comments.size} comment(s):")
                    appendLine(PromptInjectionGuard.wrapUntrustedData("pr:$prNum:diff", diff, token, 18_000))
                    if (comments.isNotEmpty()) {
                        appendLine()
                        val joined = comments.joinToString("\n\n") { c ->
                            val loc = c.path?.let { " [$it:${c.line ?: 0}]" }.orEmpty()
                            "@${c.author}$loc (${c.createdAt}):\n${c.body}"
                        }
                        append(PromptInjectionGuard.wrapUntrustedData("pr:$prNum:comments", joined, token, 6_000))
                    }
                }
                listOf(UIMessagePart.Text(text, metadata = DiffMetadata(diff.take(24_000)).toMetadata()))
            },
        ),
        Tool(
            name = "github_cancel_workflow",
            description = "Cancel an in-progress or queued GitHub Actions workflow run.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("run_id", buildJsonObject { put("type", "integer") })
                    },
                    required = listOf("run_id"),
                )
            },
            needsApproval = {
                GitHubApprovalPolicy.requiresConfirmation(mode, GitHubAgentAction.CANCEL_WORKFLOW)
            },
            execute = { input ->
                val runId = input.jsonObject["run_id"]?.jsonPrimitive?.longOrNull ?: error("run_id required")
                gitHubClient.cancelWorkflowRun(gitHubConfig, repoRef, runId)
                listOf(
                    UIMessagePart.Text(
                        buildJsonObject {
                            put("status", "cancel_requested")
                            put("run_id", runId)
                        }.toString()
                    )
                )
            },
        ),
        Tool(
            name = "github_wait_workflow",
            description = "Poll a GitHub Actions workflow run until it completes (bounded timeout up to 180 seconds).",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("run_id", buildJsonObject { put("type", "integer") })
                        put("timeout_seconds", buildJsonObject { put("type", "integer"); put("description", "Max wait seconds (default 120, max 180).") })
                    },
                    required = listOf("run_id"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val obj = input.jsonObject
                val runId = obj["run_id"]?.jsonPrimitive?.longOrNull ?: error("run_id required")
                val timeoutSec = (obj["timeout_seconds"]?.jsonPrimitive?.intOrNull ?: 120).coerceIn(10, 180)
                val deadline = System.currentTimeMillis() + timeoutSec * 1000L
                var latest = gitHubClient.getWorkflowRun(gitHubConfig, repoRef, runId)
                while (latest.status != "completed" && System.currentTimeMillis() < deadline) {
                    delay(10_000L)
                    latest = gitHubClient.getWorkflowRun(gitHubConfig, repoRef, runId)
                }
                val jobs = runCatching { gitHubClient.listWorkflowJobs(gitHubConfig, repoRef, runId) }.getOrDefault(emptyList())
                val artifacts = if (latest.status == "completed") {
                    runCatching { gitHubClient.listWorkflowArtifacts(gitHubConfig, repoRef, runId) }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }
                listOf(
                    UIMessagePart.Text(
                        buildJsonObject {
                            put("run_id", latest.id)
                            put("name", latest.name)
                            put("status", latest.status)
                            put("conclusion", latest.conclusion ?: "")
                            put("url", latest.htmlUrl)
                            put("failed_jobs", buildJsonArray { jobs.filter { it.conclusion == "failure" }.forEach { add(JsonPrimitive(it.name)) } })
                            put("artifacts", buildJsonArray { artifacts.forEach { add(JsonPrimitive("${it.name} (id=${it.id}, ${it.sizeInBytes / 1024}KB)")) } })
                        }.toString()
                    )
                )
            },
        ),
        Tool(
            name = "github_download_apk_artifact",
            description = "Download an APK artifact from a completed GitHub Actions workflow run and offer it for installation on the phone.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("run_id", buildJsonObject { put("type", "integer") })
                        put("artifact_id", buildJsonObject { put("type", "integer"); put("description", "Optional specific artifact ID; picks the first APK artifact if omitted.") })
                    },
                    required = listOf("run_id"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val destDir = artifactDownloadDir ?: error("Artifact download directory is not configured.")
                val obj = input.jsonObject
                val runId = obj["run_id"]?.jsonPrimitive?.longOrNull ?: error("run_id required")
                val explicitId = obj["artifact_id"]?.jsonPrimitive?.longOrNull
                val artifacts = gitHubClient.listWorkflowArtifacts(gitHubConfig, repoRef, runId)
                    .filter { !it.expired }
                val target = if (explicitId != null && explicitId > 0L) {
                    artifacts.firstOrNull { it.id == explicitId } ?: error("Artifact $explicitId not found or expired.")
                } else {
                    artifacts.firstOrNull { it.name.contains("apk", ignoreCase = true) || it.name.contains("armv7", ignoreCase = true) }
                        ?: artifacts.firstOrNull()
                        ?: error("No unexpired artifacts found for run $runId.")
                }
                val apkFile = gitHubClient.downloadArtifactApk(gitHubConfig, repoRef, target.id, destDir)
                onApkDownloaded?.invoke(apkFile)
                agentRunStore?.update(cid) { existing ->
                    (existing ?: me.rerere.rikkahub.data.agent.SavedAgentRun(conversationId = cid)).copy(
                        recentActions = (existing?.recentActions.orEmpty() + "Downloaded ${apkFile.name}").takeLast(8),
                    )
                }
                listOf(
                    UIMessagePart.Text(
                        buildJsonObject {
                            put("status", "downloaded")
                            put("artifact_name", target.name)
                            put("apk_file", apkFile.name)
                            put("size_mb", "%.2f".format(apkFile.length() / (1024.0 * 1024.0)))
                            put("install_prompt", "APK saved. User can tap Install APK in chat.")
                        }.toString()
                    )
                )
            },
        ),
        Tool(
            name = "github_list_issues",
            description = "List GitHub issues in the connected repository (excludes pull requests).",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("state", buildJsonObject { put("type", "string"); put("description", "open, closed, or all (default open).") })
                        put("limit", buildJsonObject { put("type", "integer") })
                    },
                )
            },
            needsApproval = { false },
            execute = { input ->
                val state = input.jsonObject["state"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "open"
                val limit = input.jsonObject["limit"]?.jsonPrimitive?.intOrNull ?: 20
                val issues = gitHubClient.listIssues(gitHubConfig, repoRef, state, limit)
                val summary = issues.joinToString("\n") { "#${it.number} [${it.state}] ${it.title} (@${it.author}, ${it.commentsCount} comments)" }
                listOf(
                    UIMessagePart.Text(
                        PromptInjectionGuard.wrapUntrustedData("issues:$state", summary.ifBlank { "(no issues)" }, token)
                    )
                )
            },
        ),
        Tool(
            name = "github_read_issue",
            description = "Read a GitHub issue body and its comments.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("issue_number", buildJsonObject { put("type", "integer") })
                    },
                    required = listOf("issue_number"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val num = input.jsonObject["issue_number"]?.jsonPrimitive?.intOrNull ?: error("issue_number required")
                val issue = gitHubClient.getIssue(gitHubConfig, repoRef, num)
                val comments = gitHubClient.listIssueComments(gitHubConfig, repoRef, num)
                val content = buildString {
                    appendLine("#${issue.number} [${issue.state}] ${issue.title} (@${issue.author})")
                    if (issue.labels.isNotEmpty()) appendLine("Labels: ${issue.labels.joinToString(", ")}")
                    appendLine()
                    appendLine(issue.body)
                    if (comments.isNotEmpty()) {
                        appendLine("\n--- Comments (${comments.size}) ---")
                        comments.forEach { appendLine("@${it.author} (${it.createdAt}): ${it.body}\n") }
                    }
                }
                listOf(UIMessagePart.Text(PromptInjectionGuard.wrapUntrustedData("issue:$num", content, token)))
            },
        ),
        Tool(
            name = "github_create_issue",
            description = "Create a new GitHub issue in the connected repository.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("title", buildJsonObject { put("type", "string") })
                        put("body", buildJsonObject { put("type", "string") })
                        put("labels", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
                    },
                    required = listOf("title", "body"),
                )
            },
            needsApproval = {
                GitHubApprovalPolicy.requiresConfirmation(mode, GitHubAgentAction.ISSUE_WRITE)
            },
            execute = { input ->
                val o = input.jsonObject
                val title = o["title"]?.jsonPrimitive?.contentOrNull ?: error("title required")
                val body = o["body"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val labels = (o["labels"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
                val created = gitHubClient.createIssue(gitHubConfig, repoRef, title, body, labels)
                listOf(
                    UIMessagePart.Text(
                        buildJsonObject {
                            put("number", created.number)
                            put("title", created.title)
                            put("url", created.htmlUrl)
                        }.toString()
                    )
                )
            },
        ),
        Tool(
            name = "github_comment_issue",
            description = "Post a comment on a GitHub issue or Pull Request.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("issue_number", buildJsonObject { put("type", "integer") })
                        put("body", buildJsonObject { put("type", "string") })
                    },
                    required = listOf("issue_number", "body"),
                )
            },
            needsApproval = {
                GitHubApprovalPolicy.requiresConfirmation(mode, GitHubAgentAction.ISSUE_WRITE)
            },
            execute = { input ->
                val o = input.jsonObject
                val num = o["issue_number"]?.jsonPrimitive?.intOrNull ?: error("issue_number required")
                val body = o["body"]?.jsonPrimitive?.contentOrNull ?: error("body required")
                val comment = gitHubClient.commentOnIssue(gitHubConfig, repoRef, num, body)
                listOf(
                    UIMessagePart.Text(
                        buildJsonObject {
                            put("comment_id", comment.id)
                            put("issue_number", num)
                            put("url", comment.htmlUrl)
                        }.toString()
                    )
                )
            },
        ),
        Tool(
            name = "github_list_releases",
            description = "List releases in the connected repository (read-only; publishing releases always requires manual confirmation).",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("limit", buildJsonObject { put("type", "integer") })
                    },
                )
            },
            needsApproval = { false },
            execute = { input ->
                val limit = input.jsonObject["limit"]?.jsonPrimitive?.intOrNull ?: 10
                val releases = gitHubClient.listReleases(gitHubConfig, repoRef, limit)
                val summary = releases.joinToString("\n") { r ->
                    "${r.tagName} (${r.name}) — ${if (r.prerelease) "pre-release" else "release"}, assets: ${r.assetNames.joinToString(", ")}"
                }
                listOf(UIMessagePart.Text(PromptInjectionGuard.wrapUntrustedData("releases", summary.ifBlank { "(no releases)" }, token)))
            },
        ),
        Tool(
            name = "github_read_release",
            description = "Read release notes and asset names for a tag (or 'latest').",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("tag", buildJsonObject { put("type", "string"); put("description", "Release tag or 'latest'.") })
                    },
                )
            },
            needsApproval = { false },
            execute = { input ->
                val tag = input.jsonObject["tag"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "latest"
                val rel = gitHubClient.getRelease(gitHubConfig, repoRef, tag)
                val content = "Tag: ${rel.tagName}\nName: ${rel.name}\nPublished: ${rel.publishedAt}\nAssets: ${rel.assetNames.joinToString(", ")}\nURL: ${rel.htmlUrl}\n\n${rel.body}"
                listOf(UIMessagePart.Text(PromptInjectionGuard.wrapUntrustedData("release:${rel.tagName}", content, token)))
            },
        ),
        Tool(
            name = "github_stage_godot_workflow",
            description = "Stage the Godot 4 headless import & GDScript error check GitHub Actions workflow template (`.github/workflows/godot-headless-check.yml`, great for AR11). Committing workflow files ALWAYS requires explicit user confirmation.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("godot_version", buildJsonObject { put("type", "string"); put("description", "Godot 4 version (default '4.3').") })
                        put("project_dir", buildJsonObject { put("type", "string"); put("description", "Relative path containing project.godot (default '.').") })
                    },
                )
            },
            needsApproval = { false },
            execute = { input ->
                val o = input.jsonObject
                val version = o["godot_version"]?.jsonPrimitive?.contentOrNull ?: "4.3"
                val projectDir = o["project_dir"]?.jsonPrimitive?.contentOrNull ?: "."
                val yaml = GodotWorkflowTemplate.buildYaml(version, projectDir)
                val change = stagingStore.stageCreate(cid, repoRef.fullName, activeBranchProvider(), GodotWorkflowTemplate.WORKFLOW_PATH, yaml)
                listOf(
                    UIMessagePart.Text(
                        text = buildJsonObject {
                            put("status", "staged_workflow")
                            put("path", change.path)
                            put("note", "Workflow file staged locally. Committing .github/workflows/* ALWAYS requires user confirmation.")
                        }.toString(),
                        metadata = DiffMetadata(change.unifiedDiff).toMetadata(),
                    )
                )
            },
        ),
        Tool(
            name = "agent_update_plan",
            description = "Update the visible task plan/to-do list shown in chat so the user can track progress step by step.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put(
                            "items",
                            buildJsonObject {
                                put("type", "array")
                                put(
                                    "items",
                                    buildJsonObject {
                                        put("type", "object")
                                        put(
                                            "properties",
                                            buildJsonObject {
                                                put("id", buildJsonObject { put("type", "string") })
                                                put("title", buildJsonObject { put("type", "string") })
                                                put("status", buildJsonObject { put("type", "string"); put("description", "pending, in_progress, done, or blocked") })
                                            },
                                        )
                                        put("required", buildJsonArray { add(JsonPrimitive("title")); add(JsonPrimitive("status")) })
                                    },
                                )
                            },
                        )
                    },
                    required = listOf("items"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val arr = input.jsonObject["items"]?.jsonArray ?: error("items array required")
                val parsed = arr.mapIndexed { idx, elem ->
                    val o = elem.jsonObject
                    AgentPlanItem(
                        id = o["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "step_${idx + 1}",
                        title = o["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        status = o["status"]?.jsonPrimitive?.contentOrNull?.lowercase()?.takeIf {
                            it in setOf("pending", "in_progress", "done", "blocked")
                        } ?: "pending",
                    )
                }
                agentRunStore?.update(cid) { existing ->
                    (existing ?: me.rerere.rikkahub.data.agent.SavedAgentRun(conversationId = cid)).copy(
                        planItems = parsed,
                    )
                }
                val doneCount = parsed.count { it.status == "done" }
                listOf(
                    UIMessagePart.Text(
                        buildJsonObject {
                            put("status", "plan_updated")
                            put("done", doneCount)
                            put("total", parsed.size)
                        }.toString()
                    )
                )
            },
        ),
        Tool(
            name = "save_progress",
            description = "Save a progress checkpoint summary locally and push staged edits to the safe `ruak-wip/<conversation>` backup branch.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("summary", buildJsonObject { put("type", "string"); put("description", "Brief note of what is done and what comes next.") })
                    },
                    required = listOf("summary"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val summary = input.jsonObject["summary"]?.jsonPrimitive?.contentOrNull?.take(300).orEmpty()
                agentRunStore?.update(cid) { existing ->
                    (existing ?: me.rerere.rikkahub.data.agent.SavedAgentRun(conversationId = cid)).copy(
                        recentActions = (existing?.recentActions.orEmpty() + "Checkpoint: $summary").takeLast(8),
                    )
                }
                runCatching { onAutoCheckpoint?.invoke("save_progress") }
                val wip = agentRunStore?.get(cid)
                listOf(
                    UIMessagePart.Text(
                        buildJsonObject {
                            put("status", "saved")
                            put("summary", summary)
                            wip?.wipBranch?.let { put("wip_branch", it) }
                            wip?.wipCommitSha?.let { put("wip_sha", it) }
                        }.toString()
                    )
                )
            },
        ),
    )
}
