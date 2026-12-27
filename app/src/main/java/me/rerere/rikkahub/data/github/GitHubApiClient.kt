package me.rerere.rikkahub.data.github

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import me.rerere.common.security.SensitiveDataRedactor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.ZipInputStream

class GitHubApiException(
    val statusCode: Int,
    message: String,
) : IOException(message)

/**
 * Pure OkHttp client for the GitHub REST API (v2022-11-28).
 * Uses the app's shared OkHttpClient so proxy rules and redacted debug logging apply automatically.
 */
class GitHubApiClient(
    private val okHttpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun verifyToken(
        token: String,
        apiBaseUrl: String = GitHubConfig.DEFAULT_GITHUB_API_BASE_URL,
    ): GitHubUser = withContext(Dispatchers.IO) {
        val cleanToken = token.trim()
        require(cleanToken.isNotEmpty()) { "GitHub token cannot be empty" }
        val request = buildRequest(
            baseUrl = apiBaseUrl,
            path = "/user",
            token = cleanToken,
        )
        okHttpClient.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                throw parseApiError(response.code, body)
            }
            val obj = json.parseToJsonElement(body).jsonObject
            val scopes = response.header("X-OAuth-Scopes")
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?: emptyList()
            GitHubUser(
                login = obj.string("login"),
                name = obj.string("name").ifBlank { obj.string("login") },
                avatarUrl = obj.string("avatar_url"),
                scopes = scopes,
            )
        }
    }

    suspend fun listRepos(
        config: GitHubConfig,
        page: Int = 1,
        perPage: Int = 50,
    ): List<GitHubRepo> = withContext(Dispatchers.IO) {
        val body = executeGet(
            config = config,
            path = "/user/repos?affiliation=owner,collaborator,organization_member&sort=updated&per_page=$perPage&page=$page",
        )
        val array = json.parseToJsonElement(body).jsonArray
        array.map { item -> parseRepo(item.jsonObject) }
    }

    suspend fun createRepository(
        config: GitHubConfig,
        name: String,
        description: String = "",
        isPrivate: Boolean = true,
        autoInit: Boolean = true,
        gitignoreTemplate: String? = null,
    ): GitHubRepo = withContext(Dispatchers.IO) {
        val cleanName = name.trim()
        require(cleanName.isNotBlank()) { "Repository name cannot be empty" }
        require(REPO_NAME_REGEX.matches(cleanName)) {
            "Use letters, numbers, '.', '-', or '_' for repository name"
        }
        val payload = buildJsonObject {
            put("name", cleanName)
            if (description.isNotBlank()) put("description", description.trim())
            put("private", isPrivate)
            put("auto_init", autoInit)
            if (!gitignoreTemplate.isNullOrBlank() && !gitignoreTemplate.equals("None", ignoreCase = true)) {
                put("gitignore_template", gitignoreTemplate.trim())
            }
        }
        val body = executePost(config, "/user/repos", payload.toString())
        parseRepo(json.parseToJsonElement(body).jsonObject)
    }

    private fun parseRepo(obj: JsonObject): GitHubRepo {
        val ownerObj = obj["owner"]?.jsonObject
        val ownerLogin = ownerObj?.string("login").orEmpty()
        val repoName = obj.string("name")
        return GitHubRepo(
            fullName = obj.string("full_name").ifBlank { "$ownerLogin/$repoName" },
            owner = ownerLogin,
            name = repoName,
            description = obj.string("description"),
            isPrivate = obj.boolean("private"),
            defaultBranch = obj.string("default_branch").ifBlank { "main" },
            htmlUrl = obj.string("html_url"),
            updatedAt = obj.string("updated_at"),
            language = obj.stringOrNull("language"),
        )
    }

    suspend fun listBranches(
        config: GitHubConfig,
        repo: GitHubRepoRef,
    ): List<GitHubBranch> = withContext(Dispatchers.IO) {
        val all = mutableListOf<GitHubBranch>()
        for (page in 1..5) {
            val body = executeGet(
                config = config,
                path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/branches?per_page=100&page=$page",
            )
            val array = json.parseToJsonElement(body).jsonArray
            val parsed = array.map { item ->
                val obj = item.jsonObject
                GitHubBranch(
                    name = obj.string("name"),
                    sha = obj["commit"]?.jsonObject?.string("sha").orEmpty(),
                    isProtected = obj.boolean("protected"),
                )
            }
            all.addAll(parsed)
            if (parsed.size < 100) break
        }
        all
    }

    suspend fun getRepoDefaultBranch(
        config: GitHubConfig,
        repo: GitHubRepoRef,
    ): String = withContext(Dispatchers.IO) {
        val body = executeGet(
            config = config,
            path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}",
        )
        json.parseToJsonElement(body).jsonObject.string("default_branch").ifBlank { "main" }
    }

    suspend fun createBranch(
        config: GitHubConfig,
        repo: GitHubRepoRef,
        newBranchName: String,
        fromBranch: String,
    ): GitHubBranch = withContext(Dispatchers.IO) {
        val validationError = GitHubBranchGuard.validateBranchName(newBranchName)
        if (validationError != null) {
            throw IllegalArgumentException("Invalid branch name '$newBranchName': $validationError")
        }
        val cleanName = newBranchName.trim()
        val refJson = executeGet(
            config = config,
            path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/git/ref/heads/${encPath(fromBranch)}",
        )
        val baseSha = json.parseToJsonElement(refJson).jsonObject["object"]?.jsonObject?.string("sha")
            ?.takeIf { it.isNotBlank() }
            ?: throw IOException("Could not resolve commit SHA for branch '$fromBranch'")

        val payload = buildJsonObject {
            put("ref", "refs/heads/$cleanName")
            put("sha", baseSha)
        }
        val created = executePost(
            config = config,
            path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/git/refs",
            bodyJson = payload.toString(),
        )
        val sha = json.parseToJsonElement(created).jsonObject["object"]?.jsonObject?.string("sha") ?: baseSha
        GitHubBranch(name = cleanName, sha = sha, isProtected = false)
    }

    suspend fun listDirectory(
        config: GitHubConfig,
        repo: GitHubRepoRef,
        branch: String,
        path: String = "",
    ): List<GitHubContentEntry> = withContext(Dispatchers.IO) {
        val cleanPath = path.trim().trim('/')
        val encodedPath = if (cleanPath.isEmpty()) "" else "/${encPath(cleanPath)}"
        val body = executeGet(
            config = config,
            path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/contents$encodedPath?ref=${encQuery(branch)}",
        )
        val element = json.parseToJsonElement(body)
        val array = when (element) {
            is JsonArray -> element
            is JsonObject -> JsonArray(listOf(element))
            else -> JsonArray(emptyList())
        }
        array.map { item ->
            val obj = item.jsonObject
            GitHubContentEntry(
                name = obj.string("name"),
                path = obj.string("path"),
                type = obj.string("type"),
                size = obj.long("size"),
                sha = obj.string("sha"),
            )
        }.sortedWith(compareBy<GitHubContentEntry> { it.type != "dir" }.thenBy { it.name.lowercase() })
    }

    suspend fun getFileTreePaths(
        config: GitHubConfig,
        repo: GitHubRepoRef,
        branch: String,
        pathPrefix: String = "",
        maxEntries: Int = 250,
    ): List<String> = withContext(Dispatchers.IO) {
        val body = executeGet(
            config = config,
            path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/git/trees/${encPath(branch)}?recursive=1",
        )
        val tree = json.parseToJsonElement(body).jsonObject["tree"]?.jsonArray ?: return@withContext emptyList()
        val prefix = pathPrefix.trim().trim('/')
        tree.mapNotNull { item ->
            val obj = item.jsonObject
            val path = obj.string("path")
            val type = obj.string("type")
            if (prefix.isNotEmpty() && !path.startsWith(prefix)) return@mapNotNull null
            if (type == "tree") "$path/" else path
        }.take(maxEntries)
    }

    suspend fun readFile(
        config: GitHubConfig,
        repo: GitHubRepoRef,
        branch: String,
        path: String,
    ): GitHubFileContent = withContext(Dispatchers.IO) {
        val cleanPath = GitHubStagingStore.normalizePath(path)
        val body = executeGet(
            config = config,
            path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/contents/${encPath(cleanPath)}?ref=${encQuery(branch)}",
        )
        val obj = json.parseToJsonElement(body).jsonObject
        val type = obj.string("type")
        if (type != "file") {
            throw IOException("Path '$cleanPath' is a $type, not a file")
        }
        val sha = obj.string("sha")
        val size = obj.long("size")
        val encoding = obj.string("encoding")
        val rawContent = obj.string("content")
        if (size > MAX_BLOB_FETCH_BYTES) {
            return@withContext GitHubFileContent(
                path = cleanPath,
                sha = sha,
                size = size,
                content = "",
                isBinary = true,
            )
        }
        val bytes = when {
            rawContent.isEmpty() && size > 0L -> {
                // GitHub contents API omits inline content for files >1MB; fall back to blob endpoint (bounded).
                val blobBody = executeGet(
                    config = config,
                    path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/git/blobs/${encSeg(sha)}",
                )
                val blobObj = json.parseToJsonElement(blobBody).jsonObject
                Base64.getMimeDecoder().decode(blobObj.string("content"))
            }
            encoding.equals("base64", ignoreCase = true) -> {
                Base64.getMimeDecoder().decode(rawContent)
            }
            else -> rawContent.toByteArray(StandardCharsets.UTF_8)
        }
        val isBinary = bytes.take(4096).any { it == 0.toByte() }
        val text = if (isBinary) {
            ""
        } else if (bytes.size > MAX_TEXT_FILE_BYTES) {
            val truncated = String(bytes, 0, MAX_TEXT_FILE_BYTES, StandardCharsets.UTF_8)
            "$truncated\n\n... [truncated at ${MAX_TEXT_FILE_BYTES / 1024} KB of ${bytes.size / 1024} KB for 2GB RAM safety]"
        } else {
            String(bytes, StandardCharsets.UTF_8)
        }
        GitHubFileContent(
            path = cleanPath,
            sha = sha,
            size = size,
            content = text,
            isBinary = isBinary,
        )
    }

    suspend fun searchCode(
        config: GitHubConfig,
        repo: GitHubRepoRef,
        query: String,
        perPage: Int = 20,
    ): List<GitHubCodeSearchHit> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        require(cleanQuery.isNotEmpty()) { "Search query cannot be empty" }
        val q = "$cleanQuery repo:${repo.fullName}"
        val request = buildRequest(
            baseUrl = config.apiBaseUrl,
            path = "/search/code?q=${encQuery(q)}&per_page=$perPage",
            token = config.accessToken,
            accept = "application/vnd.github.text-match+json",
        )
        okHttpClient.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                throw parseApiError(response.code, body)
            }
            val items = json.parseToJsonElement(body).jsonObject["items"]?.jsonArray ?: return@use emptyList()
            items.map { elem ->
                val obj = elem.jsonObject
                val matches = obj["text_matches"]?.jsonArray?.mapNotNull { m ->
                    m.jsonObject.stringOrNull("fragment")
                }.orEmpty()
                GitHubCodeSearchHit(
                    path = obj.string("path"),
                    sha = obj.string("sha"),
                    htmlUrl = obj.string("html_url"),
                    textMatches = matches,
                )
            }
        }
    }

    /**
     * Atomically commits staged edits/creates/deletes to [branch] using the Git Data API.
     * Hard-blocks protected/default branches and blocks commits containing detected secrets.
     */
    suspend fun commitChangesAtomic(
        config: GitHubConfig,
        repo: GitHubRepoRef,
        branch: String,
        repoDefaultBranch: String?,
        commitMessage: String,
        changes: List<GitHubStagedChange>,
        checkConflicts: Boolean = true,
    ): GitHubCommitResult = withContext(Dispatchers.IO) {
        require(changes.isNotEmpty()) { "No staged changes to commit" }
        val message = commitMessage.trim()
        require(message.isNotEmpty()) { "Commit message cannot be empty" }

        // Always double-check protection against the authoritative default branch from GitHub
        val actualDefault = repoDefaultBranch?.takeIf { it.isNotBlank() } ?: getRepoDefaultBranch(config, repo)
        val guard = GitHubBranchGuard.checkCommitAllowed(
            targetBranch = branch,
            repoDefaultBranch = actualDefault,
        )
        if (guard is GitHubBranchGuard.CheckResult.Blocked) {
            throw SecurityException(guard.reason)
        }

        // Also check remote branch protection flag if present
        val remoteBranch = listBranches(config, repo).firstOrNull { it.name == branch }
        if (remoteBranch == null) {
            throw IOException("Target branch '$branch' does not exist on GitHub. Create it first.")
        }
        if (remoteBranch.isProtected) {
            throw SecurityException(
                "Branch '$branch' is marked as protected on GitHub. Create a feature branch and open a PR."
            )
        }

        val findings = GitHubSecretScanner.scanChanges(changes)
        if (findings.isNotEmpty()) {
            val summary = findings.take(5).joinToString("; ") {
                "${it.path}:${it.lineNumber} (${it.ruleName})"
            }
            throw SecurityException("Commit blocked by secret scanner: $summary")
        }

        val repoPath = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}"
        val refJson = executeGet(config, "$repoPath/git/ref/heads/${encPath(branch)}")
        val parentCommitSha = json.parseToJsonElement(refJson).jsonObject["object"]?.jsonObject?.string("sha")
            ?.takeIf { it.isNotBlank() }
            ?: throw IOException("Failed to resolve HEAD commit for branch '$branch'")

        val commitJson = executeGet(config, "$repoPath/git/commits/${encSeg(parentCommitSha)}")
        val baseTreeSha = json.parseToJsonElement(commitJson).jsonObject["tree"]?.jsonObject?.string("sha")
            ?.takeIf { it.isNotBlank() }
            ?: throw IOException("Failed to resolve base tree SHA")

        if (checkConflicts) {
            val conflicts = detectRemoteConflicts(config, repo, branch, changes)
            if (conflicts.isNotEmpty()) {
                throw GitHubConflictException(conflicts)
            }
        }

        val blobShas = mutableMapOf<String, String>()
        changes.filter { it.changeType != GitHubChangeType.DELETE }.forEach { change ->
            val blobPayload = buildJsonObject {
                put("content", change.newContent)
                put("encoding", "utf-8")
            }
            val blobResp = executePost(config, "$repoPath/git/blobs", blobPayload.toString())
            val blobSha = json.parseToJsonElement(blobResp).jsonObject.string("sha")
            blobShas[change.path] = blobSha
        }

        val treePayload = buildGitTreePayload(baseTreeSha, changes, blobShas)
        val treeResp = executePost(config, "$repoPath/git/trees", treePayload.toString())
        val newTreeSha = json.parseToJsonElement(treeResp).jsonObject.string("sha")

        val newCommitPayload = buildJsonObject {
            put("message", message)
            put("tree", newTreeSha)
            put("parents", buildJsonArray { add(JsonPrimitive(parentCommitSha)) })
        }
        val newCommitResp = executePost(config, "$repoPath/git/commits", newCommitPayload.toString())
        val newCommitObj = json.parseToJsonElement(newCommitResp).jsonObject
        val newCommitSha = newCommitObj.string("sha")
        val htmlUrl = newCommitObj.string("html_url")
            .ifBlank { "https://github.com/${repo.fullName}/commit/$newCommitSha" }

        val updateRefPayload = buildJsonObject {
            put("sha", newCommitSha)
            put("force", false)
        }
        executePatch(config, "$repoPath/git/refs/heads/${encPath(branch)}", updateRefPayload.toString())

        GitHubCommitResult(
            commitSha = newCommitSha,
            treeSha = newTreeSha,
            branch = branch,
            message = message,
            htmlUrl = htmlUrl,
            fileCount = changes.size,
        )
    }

    /**
     * Checks whether any staged EDIT/DELETE file changed on the remote branch since it was read.
     * Returns a list of conflicting files rather than silently overwriting remote edits.
     */
    suspend fun detectRemoteConflicts(
        config: GitHubConfig,
        repo: GitHubRepoRef,
        branch: String,
        changes: List<GitHubStagedChange>,
    ): List<GitHubFileConflict> = withContext(Dispatchers.IO) {
        val repoPath = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}"
        val conflicts = mutableListOf<GitHubFileConflict>()
        for (change in changes) {
            if (change.changeType == GitHubChangeType.CREATE) continue
            val baseSha = change.baseSha?.takeIf { it.isNotBlank() } ?: continue
            val remoteCheck = runCatching {
                val body = executeGet(config, "$repoPath/contents/${encPath(change.path)}?ref=${encQuery(branch)}")
                json.parseToJsonElement(body).jsonObject.stringOrNull("sha")
            }
            val remoteSha = remoteCheck.getOrNull()
            if (remoteCheck.isFailure) {
                val msg = remoteCheck.exceptionOrNull()?.message.orEmpty()
                if (msg.contains("404") || msg.contains("Not Found", ignoreCase = true)) {
                    conflicts.add(
                        GitHubFileConflict(
                            path = change.path,
                            baseSha = baseSha,
                            remoteSha = null,
                            message = "File was deleted on remote branch '$branch' after you staged edits.",
                        )
                    )
                }
            } else if (!remoteSha.isNullOrBlank() && remoteSha != baseSha) {
                conflicts.add(
                    GitHubFileConflict(
                        path = change.path,
                        baseSha = baseSha,
                        remoteSha = remoteSha,
                        message = "Remote changed (${baseSha.take(7)} -> ${remoteSha.take(7)}). Re-read file before committing.",
                    )
                )
            }
        }
        conflicts
    }

    suspend fun createPullRequest(
        config: GitHubConfig,
        repo: GitHubRepoRef,
        title: String,
        body: String,
        head: String,
        base: String,
        draft: Boolean = false,
    ): GitHubPullRequest = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim()
        require(cleanTitle.isNotEmpty()) { "Pull Request title cannot be empty" }
        val payload = buildJsonObject {
            put("title", cleanTitle)
            put("body", body)
            put("head", head.trim())
            put("base", base.trim())
            put("draft", draft)
        }
        val resp = executePost(
            config = config,
            path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/pulls",
            bodyJson = payload.toString(),
        )
        parsePullRequest(json.parseToJsonElement(resp).jsonObject)
    }

    suspend fun listPullRequests(
        config: GitHubConfig,
        repo: GitHubRepoRef,
        state: String = "open",
    ): List<GitHubPullRequest> = withContext(Dispatchers.IO) {
        val body = executeGet(
            config = config,
            path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/pulls?state=${encQuery(state)}&per_page=30",
        )
        json.parseToJsonElement(body).jsonArray.map { parsePullRequest(it.jsonObject) }
    }

    suspend fun getPullRequest(
        config: GitHubConfig,
        repo: GitHubRepoRef,
        number: Int,
    ): GitHubPullRequest = withContext(Dispatchers.IO) {
        val body = executeGet(
            config = config,
            path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/pulls/$number",
        )
        parsePullRequest(json.parseToJsonElement(body).jsonObject)
    }

    suspend fun getBranch(
        config: GitHubConfig,
        repo: GitHubRepoRef,
        branchName: String,
    ): GitHubBranch = withContext(Dispatchers.IO) {
        val cleanBranch = branchName.trim()
        require(cleanBranch.isNotEmpty()) { "Branch name cannot be empty" }
        val body = executeGet(
            config = config,
            path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/branches/${encPath(cleanBranch)}",
        )
        val obj = json.parseToJsonElement(body).jsonObject
        GitHubBranch(
            name = obj.string("name").ifBlank { cleanBranch },
            sha = obj["commit"]?.jsonObject?.string("sha").orEmpty(),
            isProtected = obj.boolean("protected"),
        )
    }

    suspend fun mergePullRequest(
        config: GitHubConfig,
        repo: GitHubRepoRef,
        prNumber: Int,
        method: String = "squash",
        deleteBranch: Boolean = true,
    ): GitHubMergePrResult = withContext(Dispatchers.IO) {
        require(prNumber > 0) { "pr_number must be positive" }
        val cleanMethod = method.trim().lowercase().ifBlank { "squash" }
        require(cleanMethod in ALLOWED_MERGE_METHODS) {
            "Invalid merge method '$method'. Use 'merge', 'squash', or 'rebase'."
        }
        val pr = getPullRequest(config, repo, prNumber)
        if (!pr.state.equals("open", ignoreCase = true)) {
            error("PR #$prNumber is not open (state: ${pr.state}).")
        }
        val payload = buildJsonObject {
            put("merge_method", cleanMethod)
        }
        val mergeResp = executePut(
            config = config,
            path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/pulls/$prNumber/merge",
            bodyJson = payload.toString(),
        )
        val obj = json.parseToJsonElement(mergeResp).jsonObject
        val merged = obj.boolean("merged")
        val sha = obj.string("sha")
        val msg = obj.string("message").ifBlank {
            if (merged) "Pull request merged" else "Pull request could not be merged"
        }
        if (!merged) {
            error("PR #$prNumber merge failed: $msg")
        }

        var branchDeleted = false
        var deleteNote: String? = null
        if (deleteBranch && pr.headRef.isNotBlank()) {
            val defaultBranch = runCatching { getRepoDefaultBranch(config, repo) }.getOrNull()
            if (GitHubBranchGuard.isProtectedBranch(pr.headRef, defaultBranch)) {
                deleteNote = "Skipped deleting protected/default branch '${pr.headRef}'."
            } else {
                runCatching {
                    executeDelete(
                        config = config,
                        path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/git/refs/heads/${encPath(pr.headRef)}",
                    )
                }.onSuccess {
                    branchDeleted = true
                }.onFailure { err ->
                    deleteNote = "PR merged, but failed to delete branch '${pr.headRef}': ${err.message}"
                }
            }
        }
        GitHubMergePrResult(
            prNumber = prNumber,
            merged = true,
            sha = sha,
            message = msg,
            method = cleanMethod,
            headBranch = pr.headRef,
            baseBranch = pr.baseRef,
            branchDeleted = branchDeleted,
            branchDeleteNote = deleteNote,
        )
    }

    suspend fun listWorkflowRuns(
        config: GitHubConfig,
        repo: GitHubRepoRef,
        branch: String? = null,
        perPage: Int = 20,
    ): List<GitHubWorkflowRun> = withContext(Dispatchers.IO) {
        val branchQuery = branch?.takeIf { it.isNotBlank() }?.let { "&branch=${encQuery(it)}" }.orEmpty()
        val body = executeGet(
            config = config,
            path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/actions/runs?per_page=$perPage$branchQuery",
        )
        val runs = json.parseToJsonElement(body).jsonObject["workflow_runs"]?.jsonArray ?: return@withContext emptyList()
        runs.map { item ->
            val obj = item.jsonObject
            GitHubWorkflowRun(
                id = obj.long("id"),
                name = obj.string("name"),
                displayTitle = obj.string("display_title").ifBlank { obj.string("name") },
                headBranch = obj.string("head_branch"),
                headSha = obj.string("head_sha"),
                event = obj.string("event"),
                status = obj.string("status"),
                conclusion = obj.stringOrNull("conclusion"),
                htmlUrl = obj.string("html_url"),
                runNumber = obj.int("run_number"),
                createdAt = obj.string("created_at"),
                updatedAt = obj.string("updated_at"),
            )
        }
    }

    suspend fun listWorkflowJobs(
        config: GitHubConfig,
        repo: GitHubRepoRef,
        runId: Long,
    ): List<GitHubWorkflowJob> = withContext(Dispatchers.IO) {
        val body = executeGet(
            config = config,
            path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/actions/runs/$runId/jobs?per_page=50",
        )
        val jobs = json.parseToJsonElement(body).jsonObject["jobs"]?.jsonArray ?: return@withContext emptyList()
        jobs.map { item ->
            val obj = item.jsonObject
            val steps = obj["steps"]?.jsonArray?.map { stepElem ->
                val s = stepElem.jsonObject
                GitHubWorkflowStep(
                    name = s.string("name"),
                    status = s.string("status"),
                    conclusion = s.stringOrNull("conclusion"),
                    number = s.int("number"),
                )
            }.orEmpty()
            GitHubWorkflowJob(
                id = obj.long("id"),
                name = obj.string("name"),
                status = obj.string("status"),
                conclusion = obj.stringOrNull("conclusion"),
                htmlUrl = obj.string("html_url"),
                steps = steps,
            )
        }
    }

    suspend fun getWorkflowRunLogs(
        config: GitHubConfig,
        repo: GitHubRepoRef,
        runId: Long,
        maxChars: Int = 24_000,
    ): String = withContext(Dispatchers.IO) {
        val request = buildRequest(
            baseUrl = config.apiBaseUrl,
            path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/actions/runs/$runId/logs",
            token = config.accessToken,
            accept = "application/vnd.github+json",
        )
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw parseApiError(response.code, response.body.string())
            }
            val bytes = readBoundedBytes(response.body.byteStream(), MAX_LOG_ZIP_BYTES)
            val extracted = extractZipLogs(bytes, maxChars)
            SensitiveDataRedactor.redactText(extracted) ?: extracted
        }
    }

    suspend fun getJobLogs(
        config: GitHubConfig,
        repo: GitHubRepoRef,
        jobId: Long,
        maxChars: Int = 16_000,
    ): String = withContext(Dispatchers.IO) {
        val request = buildRequest(
            baseUrl = config.apiBaseUrl,
            path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/actions/jobs/$jobId/logs",
            token = config.accessToken,
            accept = "application/vnd.github+json",
        )
        okHttpClient.newCall(request).execute().use { response ->
            val raw = if (!response.isSuccessful) {
                throw parseApiError(response.code, response.body.string())
            } else {
                String(readBoundedBytes(response.body.byteStream(), MAX_SINGLE_LOG_BYTES), StandardCharsets.UTF_8)
            }
            val focused = prioritizeErrorLines(raw, maxChars)
            SensitiveDataRedactor.redactText(focused) ?: focused
        }
    }

    suspend fun listWorkflows(
        config: GitHubConfig,
        repo: GitHubRepoRef,
    ): List<GitHubWorkflow> = withContext(Dispatchers.IO) {
        val body = executeGet(
            config = config,
            path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/actions/workflows?per_page=50",
        )
        val root = json.parseToJsonElement(body).jsonObject
        val items = root["workflows"]?.jsonArray ?: JsonArray(emptyList())
        items.map { item ->
            val obj = item.jsonObject
            GitHubWorkflow(
                id = obj.long("id"),
                name = obj.string("name"),
                path = obj.string("path"),
                state = obj.string("state"),
                htmlUrl = obj.string("html_url"),
            )
        }
    }

    suspend fun dispatchWorkflow(
        config: GitHubConfig,
        repo: GitHubRepoRef,
        workflowIdOrFile: String,
        ref: String,
        inputs: Map<String, String> = emptyMap(),
    ): Unit = withContext(Dispatchers.IO) {
        val cleanWorkflow = workflowIdOrFile.trim()
        require(cleanWorkflow.isNotBlank()) { "Workflow file name or ID is required" }
        val cleanRef = ref.trim()
        require(cleanRef.isNotBlank()) { "Target branch/ref is required" }
        val payload = buildJsonObject {
            put("ref", cleanRef)
            if (inputs.isNotEmpty()) {
                put(
                    "inputs",
                    buildJsonObject {
                        inputs.forEach { (k, v) -> put(k, v) }
                    },
                )
            }
        }
        val request = buildRequest(
            baseUrl = config.apiBaseUrl,
            path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/actions/workflows/${encSeg(cleanWorkflow)}/dispatches",
            token = config.accessToken,
        )
            .newBuilder()
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                throw parseApiError(response.code, body)
            }
        }
    }

    suspend fun rerunFailedJobs(
        config: GitHubConfig,
        repo: GitHubRepoRef,
        runId: Long,
    ): Unit = withContext(Dispatchers.IO) {
        require(runId > 0L) { "runId must be positive" }
        val request = buildRequest(
            baseUrl = config.apiBaseUrl,
            path = "/repos/${encSeg(repo.owner)}/${encSeg(repo.repo)}/actions/runs/$runId/rerun-failed-jobs",
            token = config.accessToken,
        )
            .newBuilder()
            .post("{}".toRequestBody(jsonMediaType))
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                throw parseApiError(response.code, body)
            }
        }
    }

    private fun executeGet(config: GitHubConfig, path: String): String {
        val request = buildRequest(config.apiBaseUrl, path, config.accessToken)
        return executeText(request)
    }

    private fun executePost(config: GitHubConfig, path: String, bodyJson: String): String {
        val request = buildRequest(config.apiBaseUrl, path, config.accessToken)
            .newBuilder()
            .post(bodyJson.toRequestBody(jsonMediaType))
            .build()
        return executeText(request)
    }

    private fun executePatch(config: GitHubConfig, path: String, bodyJson: String): String {
        val request = buildRequest(config.apiBaseUrl, path, config.accessToken)
            .newBuilder()
            .patch(bodyJson.toRequestBody(jsonMediaType))
            .build()
        return executeText(request)
    }

    private fun executePut(config: GitHubConfig, path: String, bodyJson: String): String {
        val request = buildRequest(config.apiBaseUrl, path, config.accessToken)
            .newBuilder()
            .put(bodyJson.toRequestBody(jsonMediaType))
            .build()
        return executeText(request)
    }

    private fun executeDelete(config: GitHubConfig, path: String): String {
        val request = buildRequest(config.apiBaseUrl, path, config.accessToken)
            .newBuilder()
            .delete()
            .build()
        return executeText(request)
    }

    private fun executeText(request: Request): String {
        okHttpClient.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                throw parseApiError(response.code, body)
            }
            return body
        }
    }

    private fun buildRequest(
        baseUrl: String,
        path: String,
        token: String,
        accept: String = "application/vnd.github+json",
    ): Request {
        val root = baseUrl.trim().trimEnd('/').ifEmpty { GitHubConfig.DEFAULT_GITHUB_API_BASE_URL }
        return Request.Builder()
            .url("$root$path")
            .header("Accept", accept)
            .header("Authorization", "Bearer ${token.trim()}")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .get()
            .build()
    }

    private fun parsePullRequest(obj: JsonObject): GitHubPullRequest = GitHubPullRequest(
        number = obj.int("number"),
        title = obj.string("title"),
        body = obj.string("body"),
        state = obj.string("state"),
        draft = obj.boolean("draft"),
        headRef = obj["head"]?.jsonObject?.string("ref").orEmpty(),
        baseRef = obj["base"]?.jsonObject?.string("ref").orEmpty(),
        htmlUrl = obj.string("html_url"),
        mergeableState = obj.stringOrNull("mergeable_state"),
        createdAt = obj.string("created_at"),
        updatedAt = obj.string("updated_at"),
    )

    private fun parseApiError(statusCode: Int, rawBody: String): GitHubApiException {
        val messageFromJson = runCatching {
            json.parseToJsonElement(rawBody).jsonObject.stringOrNull("message")
        }.getOrNull()
        val hint = when (statusCode) {
            401 -> "Authentication failed — check or regenerate your GitHub token."
            403 -> "Forbidden — verify token permissions/scopes or API rate limit."
            404 -> "Not found — check repository/branch name and token access."
            409 -> "Conflict — branch moved or repository is empty."
            422 -> "Validation failed."
            else -> ""
        }
        val combined = listOfNotNull(messageFromJson?.takeIf { it.isNotBlank() }, hint.takeIf { it.isNotBlank() })
            .joinToString(" — ")
            .ifBlank { "GitHub API request failed (HTTP $statusCode)" }
        val redacted = SensitiveDataRedactor.redactText(combined) ?: combined
        return GitHubApiException(statusCode, "HTTP $statusCode: $redacted")
    }

    private fun readBoundedBytes(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val read = input.read(buffer)
            if (read == -1) break
            val toWrite = minOf(read, maxBytes - total)
            out.write(buffer, 0, toWrite)
            total += toWrite
            if (toWrite < read) break
        }
        return out.toByteArray()
    }

    private fun extractZipLogs(zipBytes: ByteArray, maxChars: Int): String {
        val sections = mutableListOf<String>()
        var totalExtracted = 0
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            var count = 0
            while (entry != null && count < MAX_ZIP_ENTRIES && totalExtracted < MAX_EXTRACTED_LOG_BYTES) {
                if (!entry.isDirectory && entry.name.endsWith(".txt")) {
                    val remaining = MAX_EXTRACTED_LOG_BYTES - totalExtracted
                    val contentBytes = readBoundedBytes(zis, minOf(remaining, MAX_SINGLE_LOG_BYTES))
                    totalExtracted += contentBytes.size
                    val text = String(contentBytes, StandardCharsets.UTF_8)
                    val trimmed = prioritizeErrorLines(text, maxChars = 6000)
                    sections.add("=== ${entry.name} ===\n$trimmed")
                    count++
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        if (sections.isEmpty()) return "(No readable text logs found in workflow archive.)"
        val perSectionBudget = ((maxChars - sections.size * 8) / sections.size).coerceAtLeast(300)
        val combined = sections.joinToString("\n\n") { section ->
            if (section.length <= perSectionBudget) {
                section
            } else {
                val nl = section.indexOf('\n')
                val header = if (nl in 0..200) section.substring(0, nl + 1) else ""
                val body = section.removePrefix(header)
                val bodyBudget = (perSectionBudget - header.length - 18).coerceAtLeast(100)
                val headBudget = (bodyBudget / 3).coerceAtLeast(40)
                val tailBudget = (bodyBudget - headBudget).coerceAtLeast(60)
                header + body.take(headBudget) + "\n... (truncated)\n" + body.takeLast(tailBudget)
            }
        }
        return if (combined.length > maxChars) {
            combined.take(maxChars / 2) + "\n... (truncated)\n" + combined.takeLast(maxChars - maxChars / 2 - 18)
        } else {
            combined
        }
    }

    internal fun prioritizeErrorLines(rawLog: String, maxChars: Int): String {
        val normalized = rawLog.replace("\r\n", "\n")
        if (normalized.length <= maxChars) return normalized
        val lines = normalized.lines()
        val errorHits = lines.mapIndexedNotNull { idx, line ->
            val lower = line.lowercase()
            if (
                lower.contains("##[error]") ||
                lower.contains("error:") ||
                lower.contains("exception") ||
                lower.contains("failed") ||
                lower.contains("failure")
            ) {
                idx
            } else {
                null
            }
        }
        val errorIndices = linkedSetOf<Int>()
        errorHits.takeLast(30).forEach { hit ->
            val start = (hit - 2).coerceAtLeast(0)
            val end = (hit + 3).coerceAtMost(lines.lastIndex)
            for (i in start..end) errorIndices.add(i)
        }
        val selectedIndices = linkedSetOf<Int>()
        var usedChars = 0
        for (idx in errorIndices.sortedDescending()) {
            val lineLen = lines[idx].length + 8
            if (usedChars + lineLen > maxChars && selectedIndices.isNotEmpty()) break
            selectedIndices.add(idx)
            usedChars += lineLen
        }
        val tailStart = (lines.size - 120).coerceAtLeast(0)
        for (idx in lines.lastIndex downTo tailStart) {
            if (idx in selectedIndices) continue
            val lineLen = lines[idx].length + 8
            if (usedChars + lineLen > maxChars) break
            selectedIndices.add(idx)
            usedChars += lineLen
        }
        val snippet = selectedIndices.sorted().joinToString("\n") { "${it + 1}: ${lines[it]}" }
        return "... (filtered to errors & tail)\n$snippet"
    }

    companion object {
        private val REPO_NAME_REGEX = Regex("^[A-Za-z0-9._-]+$")
        private val ALLOWED_MERGE_METHODS = setOf("merge", "squash", "rebase")
        private const val MAX_BLOB_FETCH_BYTES = 2 * 1024 * 1024L
        private const val MAX_TEXT_FILE_BYTES = 512 * 1024
        private const val MAX_LOG_ZIP_BYTES = 12 * 1024 * 1024
        private const val MAX_SINGLE_LOG_BYTES = 2 * 1024 * 1024
        private const val MAX_EXTRACTED_LOG_BYTES = 6 * 1024 * 1024
        private const val MAX_ZIP_ENTRIES = 40

        internal fun buildGitTreePayload(
            baseTreeSha: String,
            changes: List<GitHubStagedChange>,
            blobShas: Map<String, String>,
        ): JsonObject = buildJsonObject {
            put("base_tree", baseTreeSha)
            put(
                "tree",
                buildJsonArray {
                    changes.forEach { change ->
                        add(
                            buildJsonObject {
                                put("path", change.path)
                                put("mode", "100644")
                                put("type", "blob")
                                if (change.changeType == GitHubChangeType.DELETE) {
                                    put("sha", JsonNull)
                                } else {
                                    val sha = requireNotNull(blobShas[change.path]) {
                                        "Missing uploaded blob SHA for ${change.path}"
                                    }
                                    put("sha", sha)
                                }
                            }
                        )
                    }
                }
            )
        }

        private fun encSeg(value: String): String =
            URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        private fun encPath(path: String): String =
            path.trim('/').split('/').joinToString("/") { encSeg(it) }

        private fun encQuery(value: String): String =
            URLEncoder.encode(value, "UTF-8")

        private fun JsonObject.string(key: String): String =
            stringOrNull(key).orEmpty()

        private fun JsonObject.stringOrNull(key: String): String? =
            (this[key] as? JsonPrimitive)?.contentOrNull

        private fun JsonObject.boolean(key: String): Boolean =
            (this[key] as? JsonPrimitive)?.booleanOrNull ?: false

        private fun JsonObject.int(key: String): Int =
            (this[key] as? JsonPrimitive)?.intOrNull ?: 0

        private fun JsonObject.long(key: String): Long =
            (this[key] as? JsonPrimitive)?.longOrNull ?: 0L
    }
}
