package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.DiffMetadata
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.toMetadata
import me.rerere.rikkahub.data.github.GitHubApiClient
import me.rerere.rikkahub.data.github.GitHubBranchGuard
import me.rerere.rikkahub.data.github.GitHubChangeType
import me.rerere.rikkahub.data.github.GitHubConfig
import me.rerere.rikkahub.data.github.GitHubRepoRef
import me.rerere.rikkahub.data.github.GitHubSecretScanner
import me.rerere.rikkahub.data.github.GitHubStagingStore
import kotlin.uuid.Uuid

/**
 * Coding Agent tools operating against a connected GitHub repository and branch.
 *
 * Safety invariants:
 * - Edits/creates/deletes are ONLY staged locally in [GitHubStagingStore].
 * - `github_commit_and_push` and `github_create_pr` ALWAYS require explicit user approval.
 * - Commits to `main`/`master`/`trunk`/default/protected branches are hard-blocked inside
 *   [GitHubApiClient.commitChangesAtomic] and pre-checked here.
 * - Secret scanning runs before every commit.
 */
fun createGitHubAgentTools(
    gitHubConfig: GitHubConfig,
    gitHubClient: GitHubApiClient,
    stagingStore: GitHubStagingStore,
    conversationId: Uuid,
    repoFullName: String,
    branch: String,
    defaultBranch: String?,
    autoCommitFeatureBranches: Boolean = false,
    onSwitchBranch: (suspend (String) -> Unit)? = null,
    onAutoCheckpoint: (suspend (String) -> Unit)? = null,
    agentRunStore: me.rerere.rikkahub.data.agent.AgentRunStore? = null,
    artifactDownloadDir: java.io.File? = null,
    onApkDownloaded: ((java.io.File) -> Unit)? = null,
): List<Tool> {
    if (!gitHubConfig.isConnected) return emptyList()
    val repoRef = GitHubRepoRef.parse(repoFullName) ?: return emptyList()
    val cid = conversationId.toString()
    var activeBranch = branch.ifBlank { defaultBranch.orEmpty().ifBlank { "main" } }
    val effectiveBase = defaultBranch?.takeIf { it.isNotBlank() } ?: "main"
    val approvalMode = gitHubConfig.parsedApprovalMode
    val autoCommitAllowed: () -> Boolean = {
        (autoCommitFeatureBranches || approvalMode == me.rerere.rikkahub.data.github.GitHubApprovalMode.AUTO) &&
            GitHubBranchGuard.checkCommitAllowed(activeBranch, effectiveBase) is GitHubBranchGuard.CheckResult.Allowed
    }
    var editsSinceCheckpoint = 0
    val maybeAutoCheckpoint: suspend () -> Unit = {
        editsSinceCheckpoint++
        if (editsSinceCheckpoint >= me.rerere.rikkahub.data.github.GitHubWipCheckpointer.AUTO_EDIT_INTERVAL) {
            editsSinceCheckpoint = 0
            runCatching { onAutoCheckpoint?.invoke("auto-${me.rerere.rikkahub.data.github.GitHubWipCheckpointer.AUTO_EDIT_INTERVAL}-edits") }
        }
    }

    return listOf(
        Tool(
            name = "github_repo_info",
            description = "Get active GitHub repository, branch, branch-protection status, and count of locally staged changes.",
            parameters = { InputSchema.Obj(properties = buildJsonObject {}) },
            needsApproval = { false },
            execute = {
                val liveDefault = runCatching { gitHubClient.getRepoDefaultBranch(gitHubConfig, repoRef) }
                    .getOrDefault(effectiveBase)
                val staged = stagingStore.getChanges(cid, repoRef.fullName, activeBranch)
                val guard = GitHubBranchGuard.checkCommitAllowed(activeBranch, liveDefault)
                val stats = stagingStore.totalStats(staged)
                textPart(
                    buildJsonObject {
                        put("repo", repoRef.fullName)
                        put("active_branch", activeBranch)
                        put("default_branch", liveDefault)
                        put("direct_commit_allowed", guard is GitHubBranchGuard.CheckResult.Allowed)
                        if (guard is GitHubBranchGuard.CheckResult.Blocked) {
                            put("protection_note", guard.reason)
                        }
                        put("staged_files", staged.size)
                        put("staged_additions", stats.additions)
                        put("staged_deletions", stats.deletions)
                    }.toString()
                )
            },
        ),
        Tool(
            name = "github_list_branches",
            description = "List branches in the connected GitHub repository.",
            parameters = { InputSchema.Obj(properties = buildJsonObject {}) },
            needsApproval = { false },
            execute = {
                val branches = gitHubClient.listBranches(gitHubConfig, repoRef)
                textPart(
                    buildJsonObject {
                        put("repo", repoRef.fullName)
                        put(
                            "branches",
                            buildJsonArray {
                                branches.forEach { b ->
                                    add(
                                        buildJsonObject {
                                            put("name", b.name)
                                            put("sha", b.sha.take(7))
                                            put(
                                                "protected",
                                                b.isProtected || GitHubBranchGuard.isProtectedBranch(b.name, effectiveBase)
                                            )
                                        }
                                    )
                                }
                            }
                        )
                    }.toString()
                )
            },
        ),
        Tool(
            name = "github_create_branch",
            description = "Create a new feature branch on GitHub from an existing branch (defaults to repository default branch). Safe for starting PR work.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        putString("branch_name", "New feature branch name, e.g. ai-coder/fix-ci")
                        putString("from_branch", "Optional base branch name. Defaults to '$effectiveBase'.")
                    },
                    required = listOf("branch_name"),
                )
            },
            needsApproval = {
                me.rerere.rikkahub.data.github.GitHubApprovalPolicy.requiresConfirmation(
                    mode = approvalMode,
                    action = me.rerere.rikkahub.data.github.GitHubAgentAction.CREATE_BRANCH,
                )
            },
            execute = { input ->
                val params = input.jsonObject
                val newName = params.reqString("branch_name")
                val from = params.optString("from_branch") ?: effectiveBase
                val created = gitHubClient.createBranch(gitHubConfig, repoRef, newName, from)
                textPart(
                    buildJsonObject {
                        put("created_branch", created.name)
                        put("base_branch", from)
                        put("sha", created.sha)
                        put("note", "Switch the chat's active branch to '${created.name}' to commit staged edits to it.")
                    }.toString()
                )
            },
        ),
        Tool(
            name = "github_list_files",
            description = "List directory entries or recursive file tree paths in the connected GitHub repository.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        putString("path", "Optional folder path or prefix (empty for repo root).")
                        putBool("recursive", "If true, returns recursive file tree paths (max 250). Defaults to false.")
                    },
                )
            },
            needsApproval = { false },
            execute = { input ->
                val params = input.jsonObject
                val path = params.optString("path").orEmpty()
                val recursive = params.optBool("recursive") ?: false
                if (recursive) {
                    val paths = gitHubClient.getFileTreePaths(gitHubConfig, repoRef, activeBranch, pathPrefix = path)
                    textPart(
                        buildJsonObject {
                            put("repo", repoRef.fullName)
                            put("branch", activeBranch)
                            put("count", paths.size)
                            put("paths", buildJsonArray { paths.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
                        }.toString()
                    )
                } else {
                    val entries = gitHubClient.listDirectory(gitHubConfig, repoRef, activeBranch, path)
                    textPart(
                        buildJsonObject {
                            put("repo", repoRef.fullName)
                            put("branch", activeBranch)
                            put("path", path.ifEmpty { "/" })
                            put(
                                "entries",
                                buildJsonArray {
                                    entries.forEach { e ->
                                        add(
                                            buildJsonObject {
                                                put("name", e.name)
                                                put("path", e.path)
                                                put("type", e.type)
                                                put("size", e.size)
                                            }
                                        )
                                    }
                                }
                            )
                        }.toString()
                    )
                }
            },
        ),
        Tool(
            name = "github_read_file",
            description = "Read a UTF-8 file from the connected GitHub repository (returns staged local version if edited in this chat).",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        putString("path", "Repository-relative file path.")
                        putInt("start_line", "Optional 1-indexed start line.")
                        putInt("end_line", "Optional 1-indexed end line (inclusive).")
                    },
                    required = listOf("path"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val params = input.jsonObject
                val path = params.reqString("path")
                val staged = stagingStore.getChange(cid, repoRef.fullName, activeBranch, path)
                val (content, source, isBinary) = if (staged != null) {
                    if (staged.changeType == GitHubChangeType.DELETE) {
                        error("File '$path' is staged for deletion in this chat.")
                    }
                    Triple(staged.newContent, "staged", false)
                } else {
                    val file = gitHubClient.readFile(gitHubConfig, repoRef, activeBranch, path)
                    Triple(file.content, "github:$activeBranch", file.isBinary)
                }
                if (isBinary) {
                    return@Tool textPart("Binary file '$path' cannot be displayed as text.")
                }
                val lines = content.lines()
                val totalLines = lines.size
                val start = (params.optInt("start_line") ?: 1).coerceIn(1, totalLines.coerceAtLeast(1))
                val end = (params.optInt("end_line") ?: totalLines).coerceIn(start, totalLines.coerceAtLeast(1))
                val slice = if (content.isEmpty() || (params.optInt("start_line") ?: 1) > totalLines) {
                    ""
                } else {
                    lines.subList(start - 1, end).mapIndexed { i, line -> "${start + i}: $line" }.joinToString("\n")
                }
                textPart(
                    buildJsonObject {
                        put("path", path)
                        put("source", source)
                        put("total_lines", totalLines)
                        put("range", if (slice.isEmpty()) "0-0" else "$start-$end")
                        put("content", me.rerere.rikkahub.data.github.PromptInjectionGuard.wrapUntrustedData("file:$path", slice, gitHubConfig.accessToken, 48_000))
                    }.toString()
                )
            },
        ),
        Tool(
            name = "github_search_code",
            description = "Search code in the connected GitHub repository's default branch using GitHub code search syntax (does not search unmerged feature branches or local staged edits).",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        putString("query", "Search query (symbol name, string literal, filename, etc.).")
                    },
                    required = listOf("query"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val query = input.jsonObject.reqString("query")
                val hits = gitHubClient.searchCode(gitHubConfig, repoRef, query)
                textPart(
                    buildJsonObject {
                        put("query", query)
                        put("count", hits.size)
                        put(
                            "results",
                            buildJsonArray {
                                hits.forEach { h ->
                                    add(
                                        buildJsonObject {
                                            put("path", h.path)
                                            put("url", h.htmlUrl)
                                            put(
                                                "matches",
                                                if (h.textMatches.isEmpty()) {
                                                    ""
                                                } else {
                                                    me.rerere.rikkahub.data.github.PromptInjectionGuard.wrapUntrustedData(
                                                        source = "search:${h.path}",
                                                        content = h.textMatches.joinToString("\n"),
                                                        secretToken = gitHubConfig.accessToken,
                                                        maxChars = 4_000,
                                                    )
                                                }
                                            )
                                        }
                                    )
                                }
                            }
                        )
                    }.toString()
                )
            },
        ),
        Tool(
            name = "github_stage_edit",
            description = "Stage an edit to an existing file locally without committing. Provide old_text and new_text. User reviews the diff before approving any commit.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        putString("path", "Repository-relative file path.")
                        putString("old_text", "Exact text to replace.")
                        putString("new_text", "Replacement text.")
                        putBool("replace_all", "Replace all occurrences if true. Defaults to false.")
                    },
                    required = listOf("path", "old_text", "new_text"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val params = input.jsonObject
                val path = params.reqString("path")
                val oldText = params.reqString("old_text")
                val newText = params.reqString("new_text")
                val replaceAll = params.optBool("replace_all") ?: false

                val staged = stagingStore.getChange(cid, repoRef.fullName, activeBranch, path)
                val (currentText, baseOriginal, baseSha) = if (staged != null) {
                    if (staged.changeType == GitHubChangeType.DELETE) {
                        error("Cannot edit '$path' because it is staged for deletion.")
                    }
                    Triple(staged.newContent, staged.originalContent, staged.baseSha)
                } else {
                    val file = gitHubClient.readFile(gitHubConfig, repoRef, activeBranch, path)
                    if (file.isBinary) error("Cannot edit binary file '$path'.")
                    Triple(file.content, file.content, file.sha)
                }

                val result = replaceText(currentText, oldText, newText, replaceAll)
                val change = stagingStore.stageEdit(
                    conversationId = cid,
                    repoFullName = repoRef.fullName,
                    branch = activeBranch,
                    path = path,
                    originalContent = baseOriginal,
                    newContent = result.updated,
                    baseSha = baseSha,
                )
                maybeAutoCheckpoint()
                val summary = buildJsonObject {
                    put("status", "staged")
                    put("path", change.path)
                    put("additions", change.additions)
                    put("deletions", change.deletions)
                    put("note", "Staged locally only. Call github_preview_diff or github_commit_and_push when ready.")
                }.toString()
                listOf(UIMessagePart.Text(text = summary, metadata = DiffMetadata(change.unifiedDiff).toMetadata()))
            },
        ),
        Tool(
            name = "github_stage_new_file",
            description = "Stage creation of a new file locally without committing. User reviews the diff before approving any commit.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        putString("path", "Repository-relative path for the new file.")
                        putString("content", "Full UTF-8 file content.")
                    },
                    required = listOf("path", "content"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val params = input.jsonObject
                val path = params.reqString("path")
                val content = params.optString("content") ?: error("content is required")
                val change = stagingStore.stageCreate(cid, repoRef.fullName, activeBranch, path, content)
                maybeAutoCheckpoint()
                val summary = buildJsonObject {
                    put("status", "staged_create")
                    put("path", change.path)
                    put("additions", change.additions)
                }.toString()
                listOf(UIMessagePart.Text(text = summary, metadata = DiffMetadata(change.unifiedDiff).toMetadata()))
            },
        ),
        Tool(
            name = "github_stage_delete",
            description = "Stage deletion of a repository file locally without committing.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        putString("path", "Repository-relative file path to delete.")
                    },
                    required = listOf("path"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val path = input.jsonObject.reqString("path")
                val staged = stagingStore.getChange(cid, repoRef.fullName, activeBranch, path)
                val (original, sha) = if (staged != null) {
                    staged.originalContent to staged.baseSha
                } else {
                    val file = gitHubClient.readFile(gitHubConfig, repoRef, activeBranch, path)
                    file.content to file.sha
                }
                val change = stagingStore.stageDelete(cid, repoRef.fullName, activeBranch, path, original, sha)
                maybeAutoCheckpoint()
                val summary = buildJsonObject {
                    put("status", "staged_delete")
                    put("path", change.path)
                    put("deletions", change.deletions)
                }.toString()
                listOf(UIMessagePart.Text(text = summary, metadata = DiffMetadata(change.unifiedDiff).toMetadata()))
            },
        ),
        Tool(
            name = "github_preview_diff",
            description = "Preview all locally staged edits/creates/deletes, unified diff, branch protection status, and secret scan findings.",
            parameters = { InputSchema.Obj(properties = buildJsonObject {}) },
            needsApproval = { false },
            execute = {
                val changes = stagingStore.getChanges(cid, repoRef.fullName, activeBranch)
                if (changes.isEmpty()) {
                    return@Tool textPart("No staged changes for ${repoRef.fullName} ($activeBranch).")
                }
                val stats = stagingStore.totalStats(changes)
                val guard = GitHubBranchGuard.checkCommitAllowed(activeBranch, effectiveBase)
                val secrets = GitHubSecretScanner.scanChanges(changes)
                val combined = stagingStore.formatCombinedDiff(changes)
                val header = buildString {
                    appendLine("Repo: ${repoRef.fullName} | Branch: $activeBranch")
                    appendLine("Files: ${changes.size} (+${stats.additions}/-${stats.deletions})")
                    if (guard is GitHubBranchGuard.CheckResult.Blocked) {
                        appendLine("WARNING: ${guard.reason}")
                    }
                    if (secrets.isNotEmpty()) {
                        appendLine("SECRET SCAN BLOCKED (${secrets.size} finding(s)):")
                        secrets.take(5).forEach {
                            appendLine("  - ${it.path}:${it.lineNumber} [${it.ruleName}] ${it.redactedPreview}")
                        }
                    }
                }
                listOf(
                    UIMessagePart.Text(
                        text = "$header\n$combined".take(24_000),
                        metadata = DiffMetadata(combined.take(24_000)).toMetadata(),
                    )
                )
            },
        ),
        Tool(
            name = "github_commit_and_push",
            description = if (autoCommitAllowed()) {
                "Commit and push ALL locally staged changes atomically to the active non-protected feature branch '$activeBranch' (Auto-Commit enabled). Still blocked on main/master/default/protected branches and blocked if secrets are detected."
            } else {
                "Commit and push ALL locally staged changes atomically to the active non-protected branch. Requires explicit user approval. Blocked on main/master/default/protected branches and blocked if secrets are detected."
            },
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        putString("message", "Clear, descriptive commit message.")
                    },
                    required = listOf("message"),
                )
            },
            // Safe Diff default requires approval; Auto-Commit bypasses approval ONLY on non-protected feature branches.
            // Protected branch & secret scan hard-blocks still run unconditionally inside commitChangesAtomic.
            needsApproval = {
                val stagedPaths = stagingStore.getChanges(cid, repoRef.fullName, activeBranch).map { it.path }
                me.rerere.rikkahub.data.github.GitHubApprovalPolicy.requiresConfirmation(
                    mode = approvalMode,
                    action = me.rerere.rikkahub.data.github.GitHubAgentAction.COMMIT_FEATURE,
                    targetBranch = activeBranch,
                    defaultBranch = effectiveBase,
                    touchedPaths = stagedPaths,
                )
            },
            execute = { input ->
                val message = input.jsonObject.reqString("message")
                val changes = stagingStore.getChanges(cid, repoRef.fullName, activeBranch)
                require(changes.isNotEmpty()) { "No staged changes to commit. Stage edits first." }
                val result = try {
                    gitHubClient.commitChangesAtomic(
                        config = gitHubConfig,
                        repo = repoRef,
                        branch = activeBranch,
                        repoDefaultBranch = effectiveBase,
                        commitMessage = message,
                        changes = changes,
                        checkConflicts = true,
                    )
                } catch (conflict: me.rerere.rikkahub.data.github.GitHubConflictException) {
                    stagingStore.markConflicts(cid, repoRef.fullName, activeBranch, conflict.conflicts)
                    return@Tool textPart(
                        buildJsonObject {
                            put("status", "conflict")
                            put("error", "Conflict detected: remote changed since staging. Did not overwrite.")
                            put(
                                "conflicts",
                                buildJsonArray {
                                    conflict.conflicts.forEach { c ->
                                        add(
                                            buildJsonObject {
                                                put("path", c.path)
                                                put("base_sha", c.baseSha ?: "")
                                                put("remote_sha", c.remoteSha ?: "")
                                                put("message", c.message)
                                            }
                                        )
                                    }
                                },
                            )
                        }.toString()
                    )
                }
                stagingStore.clear(cid, repoRef.fullName, activeBranch)
                textPart(
                    buildJsonObject {
                        put("status", "committed")
                        put("commit_sha", result.commitSha)
                        put("branch", result.branch)
                        put("file_count", result.fileCount)
                        put("message", result.message)
                        put("url", result.htmlUrl)
                        put("auto_commit", autoCommitAllowed())
                    }.toString()
                )
            },
        ),
        Tool(
            name = "github_create_pr",
            description = "Open a GitHub Pull Request from the active branch (or specified head branch) into base branch. Auto-runs in Auto mode; requires confirmation in Ask mode.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        putString("title", "Pull Request title.")
                        putString("body", "Pull Request description summarizing changes and testing.")
                        putString("head", "Optional source branch. Defaults to '$activeBranch'.")
                        putString("base", "Optional target branch. Defaults to '$effectiveBase'.")
                        putBool("draft", "Create as draft PR if true. Defaults to false.")
                    },
                    required = listOf("title", "body"),
                )
            },
            needsApproval = {
                me.rerere.rikkahub.data.github.GitHubApprovalPolicy.requiresConfirmation(
                    mode = approvalMode,
                    action = me.rerere.rikkahub.data.github.GitHubAgentAction.CREATE_PR,
                )
            },
            execute = { input ->
                val params = input.jsonObject
                val title = params.reqString("title")
                val body = params.optString("body").orEmpty()
                val head = params.optString("head") ?: activeBranch
                val base = params.optString("base") ?: effectiveBase
                val draft = params.optBool("draft") ?: false
                val pr = gitHubClient.createPullRequest(gitHubConfig, repoRef, title, body, head, base, draft)
                textPart(
                    buildJsonObject {
                        put("number", pr.number)
                        put("title", pr.title)
                        put("head", pr.headRef)
                        put("base", pr.baseRef)
                        put("state", pr.state)
                        put("url", pr.htmlUrl)
                    }.toString()
                )
            },
        ),
        Tool(
            name = "github_list_workflow_runs",
            description = "List recent GitHub Actions workflow runs and their pass/fail status.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        putString("branch", "Optional branch filter. Omit to inspect all branches.")
                        putInt("limit", "Maximum runs to return (default 10, max 30).")
                    },
                )
            },
            needsApproval = { false },
            execute = { input ->
                val params = input.jsonObject
                val filterBranch = params.optString("branch")
                val limit = (params.optInt("limit") ?: 10).coerceIn(1, 30)
                val runs = gitHubClient.listWorkflowRuns(gitHubConfig, repoRef, filterBranch, perPage = limit)
                textPart(
                    buildJsonObject {
                        put("repo", repoRef.fullName)
                        put(
                            "runs",
                            buildJsonArray {
                                runs.forEach { r ->
                                    add(
                                        buildJsonObject {
                                            put("id", r.id)
                                            put("run_number", r.runNumber)
                                            put("name", r.name)
                                            put("branch", r.headBranch)
                                            put("sha", r.headSha.take(7))
                                            put("status", r.status)
                                            put("conclusion", r.conclusion ?: "")
                                            put("url", r.htmlUrl)
                                        }
                                    )
                                }
                            }
                        )
                    }.toString()
                )
            },
        ),
        Tool(
            name = "github_get_workflow_logs",
            description = "Read jobs/steps and redacted failure logs for a GitHub Actions run_id (or specific job_id) to diagnose and fix CI errors.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        putLong("run_id", "Workflow run ID from github_list_workflow_runs.")
                        putLong("job_id", "Optional specific job ID to fetch focused logs.")
                    },
                    required = listOf("run_id"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val params = input.jsonObject
                val runId = params.optLong("run_id") ?: error("run_id is required")
                val jobId = params.optLong("job_id")
                val jobs = if (jobId != null && jobId > 0L) {
                    emptyList()
                } else {
                    gitHubClient.listWorkflowJobs(gitHubConfig, repoRef, runId)
                }
                val logs = if (jobId != null && jobId > 0L) {
                    gitHubClient.getJobLogs(gitHubConfig, repoRef, jobId)
                } else {
                    val failedJobs = jobs.filter { it.conclusion == "failure" }
                    if (failedJobs.isNotEmpty()) {
                        buildList {
                            for (failedJob in failedJobs.take(4)) {
                                val jobLog = runCatching { gitHubClient.getJobLogs(gitHubConfig, repoRef, failedJob.id) }
                                    .getOrElse { "Could not fetch job logs: ${it.message}" }
                                add("Failed job: ${failedJob.name}\n$jobLog")
                            }
                        }.joinToString("\n\n---\n\n")
                    } else {
                        gitHubClient.getWorkflowRunLogs(gitHubConfig, repoRef, runId)
                    }
                }
                textPart(
                    buildJsonObject {
                        put("run_id", runId)
                        put(
                            "jobs",
                            buildJsonArray {
                                jobs.forEach { j ->
                                    add(
                                        buildJsonObject {
                                            put("id", j.id)
                                            put("name", j.name)
                                            put("conclusion", j.conclusion ?: j.status)
                                            put(
                                                "failed_steps",
                                                buildJsonArray {
                                                    j.steps.filter { it.conclusion == "failure" }.forEach {
                                                        add(kotlinx.serialization.json.JsonPrimitive(it.name))
                                                    }
                                                }
                                            )
                                        }
                                    )
                                }
                            }
                        )
                        put("logs", me.rerere.rikkahub.data.github.PromptInjectionGuard.wrapUntrustedData("workflow:$runId", logs, gitHubConfig.accessToken, 24_000))
                    }.toString()
                )
            },
        ),
        Tool(
            name = "github_get_pr_status",
            description = "List open pull requests or fetch details for a specific PR number.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        putInt("pr_number", "Optional PR number. Omit to list open PRs.")
                    },
                )
            },
            needsApproval = { false },
            execute = { input ->
                val prNum = input.jsonObject.optInt("pr_number")
                if (prNum != null && prNum > 0) {
                    val pr = gitHubClient.getPullRequest(gitHubConfig, repoRef, prNum)
                    textPart(
                        buildJsonObject {
                            put("number", pr.number)
                            put("title", pr.title)
                            put("state", pr.state)
                            put("head", pr.headRef)
                            put("base", pr.baseRef)
                            put("mergeable_state", pr.mergeableState ?: "")
                            put("url", pr.htmlUrl)
                        }.toString()
                    )
                } else {
                    val prs = gitHubClient.listPullRequests(gitHubConfig, repoRef, state = "open")
                    textPart(
                        buildJsonObject {
                            put("repo", repoRef.fullName)
                            put(
                                "pull_requests",
                                buildJsonArray {
                                    prs.forEach { pr ->
                                        add(
                                            buildJsonObject {
                                                put("number", pr.number)
                                                put("title", pr.title)
                                                put("head", pr.headRef)
                                                put("base", pr.baseRef)
                                                put("url", pr.htmlUrl)
                                            }
                                        )
                                    }
                                }
                            )
                        }.toString()
                    )
                }
            },
        ),
        Tool(
            name = "github_list_workflows",
            description = "List GitHub Actions workflow definitions in the active repository.",
            parameters = { InputSchema.Obj(properties = buildJsonObject {}) },
            needsApproval = { false },
            execute = {
                val workflows = gitHubClient.listWorkflows(gitHubConfig, repoRef)
                textPart(
                    buildJsonObject {
                        put("repo", repoRef.fullName)
                        put(
                            "workflows",
                            buildJsonArray {
                                workflows.forEach { wf ->
                                    add(
                                        buildJsonObject {
                                            put("id", wf.id)
                                            put("name", wf.name)
                                            put("path", wf.path)
                                            put("state", wf.state)
                                            put("url", wf.htmlUrl)
                                        }
                                    )
                                }
                            },
                        )
                    }.toString()
                )
            },
        ),
        Tool(
            name = "github_trigger_workflow",
            description = "Dispatch a GitHub Actions workflow by file name/ID (e.g. 'ci.yml') or rerun failed jobs of an existing run_id.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        putString("workflow", "Workflow filename (e.g. 'ci.yml') or numeric ID to dispatch.")
                        putString("ref", "Branch to run workflow on. Defaults to '$activeBranch'.")
                        putLong("rerun_run_id", "Optional failed workflow run_id to rerun failed jobs instead of dispatching.")
                    },
                )
            },
            needsApproval = {
                me.rerere.rikkahub.data.github.GitHubApprovalPolicy.requiresConfirmation(
                    mode = approvalMode,
                    action = me.rerere.rikkahub.data.github.GitHubAgentAction.RUN_WORKFLOW,
                )
            },
            execute = { input ->
                val params = input.jsonObject
                val rerunId = params.optLong("rerun_run_id")
                if (rerunId != null && rerunId > 0L) {
                    gitHubClient.rerunFailedJobs(gitHubConfig, repoRef, rerunId)
                    textPart(
                        buildJsonObject {
                            put("status", "rerun_requested")
                            put("run_id", rerunId)
                            put("repo", repoRef.fullName)
                        }.toString()
                    )
                } else {
                    val wf = params.optString("workflow")?.takeIf { it.isNotBlank() }
                        ?: error("Provide either 'workflow' (e.g. 'ci.yml') or 'rerun_run_id'.")
                    val ref = params.optString("ref")?.takeIf { it.isNotBlank() } ?: activeBranch
                    gitHubClient.dispatchWorkflow(gitHubConfig, repoRef, wf, ref)
                    textPart(
                        buildJsonObject {
                            put("status", "dispatched")
                            put("workflow", wf)
                            put("ref", ref)
                            put("repo", repoRef.fullName)
                        }.toString()
                    )
                }
            },
        ),
        Tool(
            name = "github_merge_pr",
            description = "Merge an open Pull Request into the base branch. ALWAYS requires explicit user approval in every mode. Optionally deletes the head branch after merge (skips protected/default branches).",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        putInt("pr_number", "The open Pull Request number to merge.")
                        putString("method", "Merge method: 'merge', 'squash', or 'rebase'. Defaults to 'squash'.")
                        putBool("delete_branch", "Delete the PR head branch after merge. Defaults to true.")
                    },
                    required = listOf("pr_number"),
                )
            },
            // Hard invariant: merging a PR ALWAYS requires explicit user approval in EVERY mode.
            needsApproval = {
                me.rerere.rikkahub.data.github.GitHubApprovalPolicy.requiresConfirmation(
                    mode = approvalMode,
                    action = me.rerere.rikkahub.data.github.GitHubAgentAction.MERGE_PR,
                )
            },
            execute = { input ->
                val params = input.jsonObject
                val prNumber = params.optInt("pr_number")
                    ?: error("pr_number is required")
                val method = params.optString("method")?.takeIf { it.isNotBlank() } ?: "squash"
                val deleteBranch = params.optBool("delete_branch") ?: true
                val result = gitHubClient.mergePullRequest(
                    config = gitHubConfig,
                    repo = repoRef,
                    prNumber = prNumber,
                    method = method,
                    deleteBranch = deleteBranch,
                )
                textPart(
                    buildJsonObject {
                        put("status", "merged")
                        put("pr_number", result.prNumber)
                        put("method", result.method)
                        put("sha", result.sha)
                        put("head", result.headBranch)
                        put("base", result.baseBranch)
                        put("branch_deleted", result.branchDeleted)
                        result.branchDeleteNote?.let { put("branch_delete_note", it) }
                        put("message", result.message)
                    }.toString()
                )
            },
        ),
        Tool(
            name = "github_switch_branch",
            description = "Switch the active working branch of this chat session to an existing remote branch. Staged local edits carry over automatically. Branch protection is checked at commit time.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        putString("branch_name", "Target branch name (must already exist on remote).")
                    },
                    required = listOf("branch_name"),
                )
            },
            needsApproval = { false },
            execute = { input ->
                val targetName = input.jsonObject.reqString("branch_name").trim()
                val verified = gitHubClient.getBranch(gitHubConfig, repoRef, targetName)
                val previous = activeBranch
                val carriedOver = stagingStore.carryOver(cid, repoRef.fullName, previous, verified.name)
                activeBranch = verified.name
                onSwitchBranch?.invoke(verified.name)
                textPart(
                    buildJsonObject {
                        put("status", "switched")
                        put("repo", repoRef.fullName)
                        put("previous_branch", previous)
                        put("active_branch", verified.name)
                        put("sha", verified.sha.take(7))
                        put("carried_over_staged_files", carriedOver)
                    }.toString()
                )
            },
        ),
    ) + createGitHubPhase3Tools(
        gitHubConfig = gitHubConfig,
        gitHubClient = gitHubClient,
        stagingStore = stagingStore,
        cid = cid,
        repoRef = repoRef,
        activeBranchProvider = { activeBranch },
        effectiveBase = effectiveBase,
        onAutoCheckpoint = onAutoCheckpoint,
        agentRunStore = agentRunStore,
        artifactDownloadDir = artifactDownloadDir,
        onApkDownloaded = onApkDownloaded,
    )
}

private fun textPart(text: String) = listOf(UIMessagePart.Text(text))

private fun JsonObjectBuilder.putString(name: String, desc: String) = put(
    name,
    buildJsonObject {
        put("type", "string")
        put("description", desc)
    }
)

private fun JsonObjectBuilder.putBool(name: String, desc: String) = put(
    name,
    buildJsonObject {
        put("type", "boolean")
        put("description", desc)
    }
)

private fun JsonObjectBuilder.putInt(name: String, desc: String) = put(
    name,
    buildJsonObject {
        put("type", "integer")
        put("description", desc)
    }
)

private fun JsonObjectBuilder.putLong(name: String, desc: String) = put(
    name,
    buildJsonObject {
        put("type", "integer")
        put("description", desc)
    }
)

private fun JsonObject.reqString(name: String): String =
    optString(name)?.takeIf { it.isNotEmpty() } ?: error("$name is required")

private fun JsonObject.optString(name: String): String? =
    (this[name] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull

private fun JsonObject.optBool(name: String): Boolean? =
    (this[name] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

private fun JsonObject.optInt(name: String): Int? =
    (this[name] as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull

private fun JsonObject.optLong(name: String): Long? =
    (this[name] as? kotlinx.serialization.json.JsonPrimitive)?.longOrNull
