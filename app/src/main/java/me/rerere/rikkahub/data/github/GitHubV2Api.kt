package me.rerere.rikkahub.data.github

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64

data class GitHubTreeResult(
    val entries: List<String>,
    val truncated: Boolean,
)

data class GitHubFileRangeResult(
    val path: String,
    val content: String,
    val totalLines: Int,
    val startLine: Int,
    val endLine: Int,
)

data class GitHubTag(val name: String, val sha: String)
data class GitHubRelease(val tagName: String, val name: String, val draft: Boolean, val prerelease: Boolean, val assets: List<String>, val htmlUrl: String)
data class GitHubCommitSummary(val sha: String, val message: String, val author: String, val date: String)
data class GitHubEdit(val oldText: String, val newText: String, val replaceAll: Boolean = false)
data class GitHubBatchFile(
    val path: String,
    val content: String? = null,
    val edits: List<GitHubEdit>? = null,
    val delete: Boolean = false,
)

data class GitHubMergeBranchResult(
    val statusCode: Int,
    val merged: Boolean,
    val message: String,
    val sha: String = "",
)

private fun encSegV2(v: String): String = URLEncoder.encode(v, "UTF-8").replace("+", "%20")
private fun encPathV2(p: String): String = p.trim('/').split('/').joinToString("/") { encSegV2(it) }
private fun encQueryV2(v: String): String = URLEncoder.encode(v, "UTF-8")

private fun JsonObject.str(k: String): String = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonObject.bool(k: String): Boolean = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
private fun JsonObject.longOrZero(k: String): Long = (this[k] as? JsonPrimitive)?.longOrNull ?: 0L

/** Apply exact search/replace edits all-or-nothing in memory (matches bridge semantics). */
internal fun applyExactEdits(original: String, edits: List<GitHubEdit>): String {
    require(edits.isNotEmpty()) { "edits must not be empty" }
    var text = original
    for ((idx, edit) in edits.withIndex()) {
        require(edit.oldText.isNotEmpty()) { "Edit #${idx + 1}: old_text must not be empty" }
        val first = text.indexOf(edit.oldText)
        if (first < 0) {
            throw IllegalStateException("Edit #${idx + 1}: old_text not found in file.")
        }
        if (edit.replaceAll) {
            text = text.replace(edit.oldText, edit.newText)
        } else {
            val second = text.indexOf(edit.oldText, first + edit.oldText.length)
            if (second >= 0) {
                throw IllegalStateException("Edit #${idx + 1}: old_text appears multiple times; provide more context or set replace_all=true.")
            }
            text = text.substring(0, first) + edit.newText + text.substring(first + edit.oldText.length)
        }
    }
    return text
}

suspend fun GitHubApiClient.getRepoMetadata(config: GitHubConfig, repo: GitHubRepoRef): String =
    withContext(Dispatchers.IO) {
        val body = executeGet(config, "/repos/${encSegV2(repo.owner)}/${encSegV2(repo.repo)}")
        val obj = json.parseToJsonElement(body).jsonObject
        val perms = obj["permissions"]?.jsonObject
        buildJsonObject {
            put("full_name", obj.str("full_name"))
            put("default_branch", obj.str("default_branch"))
            put("private", obj.bool("private"))
            put("size_kb", obj.longOrZero("size"))
            put("push_access", perms?.bool("push") ?: false)
            put("description", obj.str("description"))
            put("html_url", obj.str("html_url"))
        }.toString()
    }

suspend fun GitHubApiClient.getRepoTree(
    config: GitHubConfig,
    repo: GitHubRepoRef,
    ref: String,
    pathPrefix: String = "",
    maxEntries: Int = 800,
): GitHubTreeResult = withContext(Dispatchers.IO) {
    val body = executeGet(
        config,
        "/repos/${encSegV2(repo.owner)}/${encSegV2(repo.repo)}/git/trees/${encPathV2(ref)}?recursive=1",
    )
    val root = json.parseToJsonElement(body).jsonObject
    val apiTruncated = root.bool("truncated")
    val tree = root["tree"]?.jsonArray ?: return@withContext GitHubTreeResult(emptyList(), apiTruncated)
    val prefix = pathPrefix.trim().trim('/')
    val filtered = tree.mapNotNull { elem ->
        val obj = elem.jsonObject
        val path = obj.str("path")
        val isTree = obj.str("type") == "tree"
        if (prefix.isNotEmpty()) {
            val insideDir = path.startsWith("$prefix/")
            val exactFile = !isTree && path == prefix
            if (!insideDir && !exactFile) return@mapNotNull null
        }
        if (isTree) "$path/" else path
    }
    val capped = filtered.take(maxEntries.coerceIn(1, 5000))
    GitHubTreeResult(capped, apiTruncated || filtered.size > capped.size)
}

suspend fun GitHubApiClient.readFileRange(
    config: GitHubConfig,
    repo: GitHubRepoRef,
    path: String,
    ref: String,
    startLine: Int = 1,
    endLine: Int? = null,
): GitHubFileRangeResult = withContext(Dispatchers.IO) {
    val cleanPath = GitHubStagingStore.normalizePath(path)
    val req = buildRequest(
        baseUrl = config.apiBaseUrl,
        path = "/repos/${encSegV2(repo.owner)}/${encSegV2(repo.repo)}/contents/${encPathV2(cleanPath)}?ref=${encQueryV2(ref)}",
        token = config.accessToken,
        accept = "application/vnd.github.raw+json",
    )
    val raw = executeText(req)
    val lines = raw.replace("\r\n", "\n").split('\n')
    val total = lines.size
    val s = startLine.coerceIn(1, total.coerceAtLeast(1))
    val defaultEnd = (s + 199).coerceAtMost(total.coerceAtLeast(1))
    val maxEnd = (s + 799).coerceAtMost(total.coerceAtLeast(1))
    val e = (endLine ?: defaultEnd).coerceIn(s, maxEnd)
    val formatted = (s..e).joinToString("\n") { num -> "$num|${lines[num - 1]}" }
    GitHubFileRangeResult(cleanPath, formatted, total, s, e)
}

suspend fun GitHubApiClient.listTags(
    config: GitHubConfig,
    repo: GitHubRepoRef,
    page: Int = 1,
    perPage: Int = 30,
): List<GitHubTag> = withContext(Dispatchers.IO) {
    val body = executeGet(
        config,
        "/repos/${encSegV2(repo.owner)}/${encSegV2(repo.repo)}/tags?page=$page&per_page=${perPage.coerceIn(1, 100)}",
    )
    json.parseToJsonElement(body).jsonArray.map { elem ->
        val obj = elem.jsonObject
        GitHubTag(
            name = obj.str("name"),
            sha = obj["commit"]?.jsonObject?.str("sha").orEmpty(),
        )
    }
}

suspend fun GitHubApiClient.createTag(
    config: GitHubConfig,
    repo: GitHubRepoRef,
    tag: String,
    target: String,
    message: String? = null,
): GitHubTag = withContext(Dispatchers.IO) {
    val cleanTag = tag.trim()
    require(cleanTag.isNotEmpty()) { "tag is required" }
    val repoPath = "/repos/${encSegV2(repo.owner)}/${encSegV2(repo.repo)}"
    val targetSha = if (Regex("^[0-9a-fA-F]{40}$").matches(target.trim())) {
        target.trim()
    } else {
        val refBody = executeGet(config, "$repoPath/git/ref/heads/${encPathV2(target.trim())}")
        json.parseToJsonElement(refBody).jsonObject["object"]?.jsonObject?.str("sha")
            ?.takeIf { it.isNotBlank() } ?: throw IOException("Could not resolve ref '$target'")
    }
    val refTargetSha = if (!message.isNullOrBlank()) {
        val tagPayload = buildJsonObject {
            put("tag", cleanTag)
            put("message", message)
            put("object", targetSha)
            put("type", "commit")
        }
        val tagResp = executePost(config, "$repoPath/git/tags", tagPayload.toString())
        json.parseToJsonElement(tagResp).jsonObject.str("sha").ifBlank { targetSha }
    } else {
        targetSha
    }
    val refPayload = buildJsonObject {
        put("ref", "refs/tags/$cleanTag")
        put("sha", refTargetSha)
    }
    executePost(config, "$repoPath/git/refs", refPayload.toString())
    GitHubTag(cleanTag, refTargetSha)
}

suspend fun GitHubApiClient.listReleases(
    config: GitHubConfig,
    repo: GitHubRepoRef,
    perPage: Int = 10,
): List<GitHubRelease> = withContext(Dispatchers.IO) {
    val body = executeGet(
        config,
        "/repos/${encSegV2(repo.owner)}/${encSegV2(repo.repo)}/releases?per_page=${perPage.coerceIn(1, 50)}",
    )
    json.parseToJsonElement(body).jsonArray.map { elem ->
        val obj = elem.jsonObject
        val assets = obj["assets"]?.jsonArray?.map { it.jsonObject.str("name") }.orEmpty()
        GitHubRelease(
            tagName = obj.str("tag_name"),
            name = obj.str("name").ifBlank { obj.str("tag_name") },
            draft = obj.bool("draft"),
            prerelease = obj.bool("prerelease"),
            assets = assets,
            htmlUrl = obj.str("html_url"),
        )
    }
}

suspend fun GitHubApiClient.listCommits(
    config: GitHubConfig,
    repo: GitHubRepoRef,
    ref: String? = null,
    path: String? = null,
    perPage: Int = 15,
): List<GitHubCommitSummary> = withContext(Dispatchers.IO) {
    val qs = buildList {
        add("per_page=${perPage.coerceIn(1, 50)}")
        if (!ref.isNullOrBlank()) add("sha=${encQueryV2(ref)}")
        if (!path.isNullOrBlank()) add("path=${encQueryV2(path)}")
    }.joinToString("&")
    val body = executeGet(config, "/repos/${encSegV2(repo.owner)}/${encSegV2(repo.repo)}/commits?$qs")
    json.parseToJsonElement(body).jsonArray.map { elem ->
        val obj = elem.jsonObject
        val c = obj["commit"]?.jsonObject
        val author = c?.get("author")?.jsonObject
        GitHubCommitSummary(
            sha = obj.str("sha").take(7),
            message = c?.str("message")?.lineSequence()?.firstOrNull().orEmpty(),
            author = author?.str("name").orEmpty(),
            date = author?.str("date").orEmpty(),
        )
    }
}

suspend fun GitHubApiClient.getCommitDiff(
    config: GitHubConfig,
    repo: GitHubRepoRef,
    sha: String? = null,
    base: String? = null,
    head: String? = null,
    pathFilter: String? = null,
): String = withContext(Dispatchers.IO) {
    val repoPath = "/repos/${encSegV2(repo.owner)}/${encSegV2(repo.repo)}"
    val endpoint = when {
        !sha.isNullOrBlank() -> "$repoPath/commits/${encSegV2(sha)}"
        !base.isNullOrBlank() && !head.isNullOrBlank() -> "$repoPath/compare/${encPathV2(base)}...${encPathV2(head)}"
        else -> throw IllegalArgumentException("Provide either 'sha' or both 'base' and 'head'.")
    }
    val obj = json.parseToJsonElement(executeGet(config, endpoint)).jsonObject
    val files = obj["files"]?.jsonArray ?: return@withContext "(no changed files)"
    val filtered = if (pathFilter.isNullOrBlank()) files else files.filter {
        it.jsonObject.str("filename") == pathFilter.trim()
    }
    filtered.joinToString("\n\n") { f ->
        val fo = f.jsonObject
        "=== ${fo.str("filename")} (${fo.str("status")}) +${fo.longOrZero("additions")}/-${fo.longOrZero("deletions")} ===\n${fo.str("patch")}"
    }.take(10_000).ifBlank { "(no matching diff)" }
}

/** Hard-refuses deleting default or protected branches regardless of model arguments. */
suspend fun GitHubApiClient.deleteBranch(
    config: GitHubConfig,
    repo: GitHubRepoRef,
    branch: String,
): String = withContext(Dispatchers.IO) {
    val cleanBranch = branch.trim()
    require(cleanBranch.isNotEmpty()) { "branch is required" }
    val defaultBranch = getRepoDefaultBranch(config, repo)
    if (GitHubBranchGuard.isProtectedBranch(cleanBranch, defaultBranch)) {
        throw SecurityException("ERROR: Refusing to delete protected or default branch '$cleanBranch'.")
    }
    val remote = listBranches(config, repo).firstOrNull { it.name == cleanBranch }
    if (remote?.isProtected == true) {
        throw SecurityException("ERROR: Refusing to delete protected branch '$cleanBranch'.")
    }
    executeDelete(
        config,
        "/repos/${encSegV2(repo.owner)}/${encSegV2(repo.repo)}/git/refs/heads/${encPathV2(cleanBranch)}",
    )
    "Deleted branch '$cleanBranch'."
}

/** POST /repos/{o}/{r}/merges handling 201 merged, 204 nothing to merge, 409 conflict (never force). */
suspend fun GitHubApiClient.mergeBranch(
    config: GitHubConfig,
    repo: GitHubRepoRef,
    base: String,
    head: String,
    commitMessage: String? = null,
): GitHubMergeBranchResult = withContext(Dispatchers.IO) {
    val payload = buildJsonObject {
        put("base", base.trim())
        put("head", head.trim())
        if (!commitMessage.isNullOrBlank()) put("commit_message", commitMessage.trim())
    }
    val req = buildRequest(
        baseUrl = config.apiBaseUrl,
        path = "/repos/${encSegV2(repo.owner)}/${encSegV2(repo.repo)}/merges",
        token = config.accessToken,
    ).newBuilder().post(payload.toString().toRequestBody(jsonMediaType)).build()
    okHttpClient.newCall(req).execute().use { resp ->
        val body = resp.body.string()
        when (resp.code) {
            201 -> {
                val sha = runCatching { json.parseToJsonElement(body).jsonObject.str("sha") }.getOrDefault("")
                GitHubMergeBranchResult(201, true, "Merged '$head' into '$base'.", sha)
            }
            204 -> GitHubMergeBranchResult(204, false, "Nothing to merge: '$base' already contains '$head'.")
            409 -> GitHubMergeBranchResult(409, false, "ERROR: Merge conflict merging '$head' into '$base'. Resolve manually; never force-merged.")
            else -> throw parseApiError(resp.code, body)
        }
    }
}

/** GET contents + sha -> apply edits in memory -> PUT with sha; retries ONCE on 409 conflict. */
suspend fun GitHubApiClient.patchFile(
    config: GitHubConfig,
    repo: GitHubRepoRef,
    path: String,
    branch: String,
    edits: List<GitHubEdit>,
    message: String,
): String = withContext(Dispatchers.IO) {
    val cleanPath = GitHubStagingStore.normalizePath(path)
    val defaultBranch = runCatching { getRepoDefaultBranch(config, repo) }.getOrNull()
    val guard = GitHubBranchGuard.checkCommitAllowed(branch, defaultBranch)
    if (guard is GitHubBranchGuard.CheckResult.Blocked) {
        throw SecurityException(guard.reason)
    }

    for (attempt in 1..2) {
        val current = readFile(config, repo, branch, cleanPath)
        if (current.isBinary) throw IOException("Cannot patch binary file '$cleanPath'.")
        val updated = applyExactEdits(current.content, edits)
        val encoded = Base64.getEncoder().encodeToString(updated.toByteArray(StandardCharsets.UTF_8))
        val payload = buildJsonObject {
            put("message", message.trim())
            put("content", encoded)
            put("sha", current.sha)
            put("branch", branch.trim())
        }
        val req = buildRequest(
            baseUrl = config.apiBaseUrl,
            path = "/repos/${encSegV2(repo.owner)}/${encSegV2(repo.repo)}/contents/${encPathV2(cleanPath)}",
            token = config.accessToken,
        ).newBuilder().put(payload.toString().toRequestBody(jsonMediaType)).build()
        val resp = okHttpClient.newCall(req).execute()
        resp.use {
            val body = it.body.string()
            if (it.isSuccessful) {
                val sha = runCatching {
                    json.parseToJsonElement(body).jsonObject["commit"]?.jsonObject?.str("sha").orEmpty()
                }.getOrDefault("")
                return@withContext "Patched '$cleanPath' on '$branch' (${sha.take(7)})."
            }
            if (it.code == 409 && attempt == 1) {
                // Refetch once on stale sha conflict.
            } else {
                throw parseApiError(it.code, body)
            }
        }
    }
    throw IOException("ERROR: Failed to patch '$cleanPath' after 409 retry.")
}

/** Git Trees API batch commit: supports content, edits, delete (sha: null), force=false, retries ONCE on 422 non-FF. */
suspend fun GitHubApiClient.batchCommit(
    config: GitHubConfig,
    repo: GitHubRepoRef,
    branch: String,
    defaultBranch: String?,
    message: String,
    files: List<GitHubBatchFile>,
): GitHubCommitResult = withContext(Dispatchers.IO) {
    require(files.isNotEmpty()) { "files must not be empty" }
    val actualDefault = defaultBranch?.takeIf { it.isNotBlank() } ?: getRepoDefaultBranch(config, repo)
    val guard = GitHubBranchGuard.checkCommitAllowed(branch, actualDefault)
    if (guard is GitHubBranchGuard.CheckResult.Blocked) throw SecurityException(guard.reason)

    val repoPath = "/repos/${encSegV2(repo.owner)}/${encSegV2(repo.repo)}"
    for (attempt in 1..2) {
        val refJson = executeGet(config, "$repoPath/git/ref/heads/${encPathV2(branch)}")
        val parentCommitSha = json.parseToJsonElement(refJson).jsonObject["object"]?.jsonObject?.str("sha")
            ?.takeIf { it.isNotBlank() } ?: throw IOException("Could not resolve ref '$branch'")
        val commitJson = executeGet(config, "$repoPath/git/commits/${encSegV2(parentCommitSha)}")
        val baseTreeSha = json.parseToJsonElement(commitJson).jsonObject["tree"]?.jsonObject?.str("sha")
            ?.takeIf { it.isNotBlank() } ?: throw IOException("Could not resolve base tree SHA")

        val treeEntries = mutableListOf<JsonObject>()
        for (item in files) {
            val cleanPath = GitHubStagingStore.normalizePath(item.path)
            if (item.delete) {
                treeEntries += buildJsonObject {
                    put("path", cleanPath)
                    put("mode", "100644")
                    put("type", "blob")
                    put("sha", JsonNull)
                }
            } else {
                val finalContent = when {
                    item.content != null -> item.content
                    !item.edits.isNullOrEmpty() -> {
                        val existing = readFile(config, repo, branch, cleanPath)
                        applyExactEdits(existing.content, item.edits)
                    }
                    else -> throw IllegalArgumentException("File '$cleanPath' needs content, edits, or delete=true")
                }
                val blobPayload = buildJsonObject {
                    put("content", finalContent)
                    put("encoding", "utf-8")
                }
                val blobSha = json.parseToJsonElement(
                    executePost(config, "$repoPath/git/blobs", blobPayload.toString())
                ).jsonObject.str("sha")
                treeEntries += buildJsonObject {
                    put("path", cleanPath)
                    put("mode", "100644")
                    put("type", "blob")
                    put("sha", blobSha)
                }
            }
        }
        val treePayload = buildJsonObject {
            put("base_tree", baseTreeSha)
            put("tree", buildJsonArray { treeEntries.forEach { add(it) } })
        }
        val newTreeSha = json.parseToJsonElement(
            executePost(config, "$repoPath/git/trees", treePayload.toString())
        ).jsonObject.str("sha")

        val commitPayload = buildJsonObject {
            put("message", message.trim())
            put("tree", newTreeSha)
            put("parents", buildJsonArray { add(JsonPrimitive(parentCommitSha)) })
        }
        val newCommitObj = json.parseToJsonElement(
            executePost(config, "$repoPath/git/commits", commitPayload.toString())
        ).jsonObject
        val newCommitSha = newCommitObj.str("sha")
        val htmlUrl = newCommitObj.str("html_url")
            .ifBlank { "https://github.com/${repo.fullName}/commit/$newCommitSha" }

        val patchPayload = buildJsonObject {
            put("sha", newCommitSha)
            put("force", false)
        }
        val patchReq = buildRequest(
            baseUrl = config.apiBaseUrl,
            path = "$repoPath/git/refs/heads/${encPathV2(branch)}",
            token = config.accessToken,
        ).newBuilder().patch(patchPayload.toString().toRequestBody(jsonMediaType)).build()
        okHttpClient.newCall(patchReq).execute().use { resp ->
            val body = resp.body.string()
            if (resp.isSuccessful) {
                return@withContext GitHubCommitResult(newCommitSha, newTreeSha, branch, message, htmlUrl, files.size)
            }
            if (resp.code == 422 && attempt == 1) {
                // Non-fast-forward: rebuild ONCE on fresh head.
            } else {
                throw parseApiError(resp.code, body)
            }
        }
    }
    throw IOException("ERROR: Non-fast-forward conflict on '$branch' after retry.")
}

suspend fun GitHubApiClient.deleteFile(
    config: GitHubConfig,
    repo: GitHubRepoRef,
    path: String,
    branch: String,
    message: String,
): String = withContext(Dispatchers.IO) {
    val cleanPath = GitHubStagingStore.normalizePath(path)
    val defaultBranch = runCatching { getRepoDefaultBranch(config, repo) }.getOrNull()
    val guard = GitHubBranchGuard.checkCommitAllowed(branch, defaultBranch)
    if (guard is GitHubBranchGuard.CheckResult.Blocked) throw SecurityException(guard.reason)
    val current = readFile(config, repo, branch, cleanPath)
    val payload = buildJsonObject {
        put("message", message.trim())
        put("sha", current.sha)
        put("branch", branch.trim())
    }
    val req = buildRequest(
        baseUrl = config.apiBaseUrl,
        path = "/repos/${encSegV2(repo.owner)}/${encSegV2(repo.repo)}/contents/${encPathV2(cleanPath)}",
        token = config.accessToken,
    ).newBuilder().delete(payload.toString().toRequestBody(jsonMediaType)).build()
    executeText(req)
    "Deleted '$cleanPath' from '$branch'."
}

/** Streams a local file (<= 40 MB) as base64 JSON without loading it into RAM. */
suspend fun GitHubApiClient.uploadFileToRepoStreaming(
    config: GitHubConfig,
    repo: GitHubRepoRef,
    file: File,
    repoPath: String,
    branch: String,
    message: String,
): String = withContext(Dispatchers.IO) {
    require(file.exists() && file.isFile) { "Attachment file not found" }
    require(file.length() <= 40L * 1024 * 1024) {
        "ERROR: Repo files via Contents API must be <= 40 MB. Use destination='release_asset' instead."
    }
    val cleanPath = GitHubStagingStore.normalizePath(repoPath)
    val defaultBranch = runCatching { getRepoDefaultBranch(config, repo) }.getOrNull()
    val guard = GitHubBranchGuard.checkCommitAllowed(branch, defaultBranch)
    if (guard is GitHubBranchGuard.CheckResult.Blocked) throw SecurityException(guard.reason)

    val existingSha = runCatching { readFile(config, repo, branch, cleanPath).sha }.getOrNull()
    val escapedMsg = json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(message.trim()))
    val escapedBranch = json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(branch.trim()))

    val streamingBody = object : RequestBody() {
        override fun contentType() = jsonMediaType
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) {
            sink.writeUtf8("""{"message":$escapedMsg,"branch":$escapedBranch,""")
            if (!existingSha.isNullOrBlank()) {
                sink.writeUtf8(""""sha":"$existingSha",""")
            }
            sink.writeUtf8(""""content":"""")
            // Stream base64 in 24 KB aligned chunks so heap usage stays tiny.
            file.inputStream().use { input ->
                val rawBuf = ByteArray(3 * 8192)
                val enc = Base64.getEncoder()
                while (true) {
                    val read = input.read(rawBuf)
                    if (read <= 0) break
                    val chunk = if (read == rawBuf.size) rawBuf else rawBuf.copyOf(read)
                    sink.writeUtf8(enc.encodeToString(chunk))
                }
            }
            sink.writeUtf8(""""}""")
        }
    }
    val req = buildRequest(
        baseUrl = config.apiBaseUrl,
        path = "/repos/${encSegV2(repo.owner)}/${encSegV2(repo.repo)}/contents/${encPathV2(cleanPath)}",
        token = config.accessToken,
    ).newBuilder().put(streamingBody).build()
    executeText(req)
    "Uploaded '${file.name}' (${file.length()} bytes) to '$cleanPath' on '$branch'."
}

suspend fun GitHubApiClient.uploadReleaseAssetStreaming(
    config: GitHubConfig,
    repo: GitHubRepoRef,
    releaseTag: String,
    file: File,
    assetName: String,
): String = withContext(Dispatchers.IO) {
    require(file.exists() && file.isFile) { "Attachment file not found" }
    val relJson = executeGet(
        config,
        "/repos/${encSegV2(repo.owner)}/${encSegV2(repo.repo)}/releases/tags/${encSegV2(releaseTag.trim())}",
    )
    val relObj = json.parseToJsonElement(relJson).jsonObject
    val uploadUrlTemplate = relObj.str("upload_url").substringBefore('{')
    require(uploadUrlTemplate.startsWith("https://")) { "Invalid release upload URL" }
    val url = "$uploadUrlTemplate?name=${encQueryV2(assetName.trim().ifBlank { file.name })}"
    val body = object : RequestBody() {
        override fun contentType() = "application/octet-stream".toMediaType()
        override fun contentLength() = file.length()
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) {
            file.inputStream().source().use { sink.writeAll(it) }
        }
    }
    val req = Request.Builder()
        .url(url)
        .header("Accept", "application/vnd.github+json")
        .header("Authorization", "Bearer ${config.accessToken.trim()}")
        .post(body)
        .build()
    executeText(req)
    "Uploaded release asset '$assetName' to release '$releaseTag'."
}
