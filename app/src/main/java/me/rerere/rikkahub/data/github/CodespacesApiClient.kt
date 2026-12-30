package me.rerere.rikkahub.data.github

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import me.rerere.common.http.await
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * GitHub Codespaces REST API client reusing the shared, proxy-aware, log-redacted OkHttpClient.
 * Uses the user's encrypted GitHub PAT from [GitHubConfig].
 */
class CodespacesApiClient(
    private val okHttpClient: OkHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun listCodespaces(config: GitHubConfig): Result<List<CodespaceInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val body = execute(
                config = config,
                method = "GET",
                path = "/user/codespaces?per_page=30",
            )
            val root = json.parseToJsonElement(body).jsonObject
            val items = root["codespaces"]?.jsonArray ?: JsonArray(emptyList())
            items.mapNotNull { runCatching { parseCodespace(it.jsonObject) }.getOrNull() }
        }
    }

    suspend fun listCodespacesForRepo(
        config: GitHubConfig,
        repoFullName: String,
    ): Result<List<CodespaceInfo>> = listCodespaces(config).map { list ->
        val target = repoFullName.trim()
        if (target.isBlank()) list
        else list.filter { it.repositoryFullName.equals(target, ignoreCase = true) }
    }

    suspend fun listMachines(
        config: GitHubConfig,
        owner: String,
        repo: String,
        ref: String? = null,
    ): Result<List<CodespaceMachine>> = withContext(Dispatchers.IO) {
        runCatching {
            val query = if (!ref.isNullOrBlank()) "?ref=${java.net.URLEncoder.encode(ref, "UTF-8")}" else ""
            val body = execute(
                config = config,
                method = "GET",
                path = "/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/codespaces/machines$query",
            )
            val root = json.parseToJsonElement(body).jsonObject
            val items = root["machines"]?.jsonArray ?: JsonArray(emptyList())
            items.mapNotNull { elem ->
                runCatching {
                    val obj = elem.jsonObject
                    val name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (name.isBlank()) return@runCatching null
                    CodespaceMachine(
                        name = name,
                        displayName = obj["display_name"]?.jsonPrimitive?.contentOrNull ?: name,
                        cpus = obj["cpus"]?.jsonPrimitive?.intOrNull ?: 0,
                        memoryBytes = obj["memory_in_bytes"]?.jsonPrimitive?.longOrNull ?: 0L,
                        storageBytes = obj["storage_in_bytes"]?.jsonPrimitive?.longOrNull ?: 0L,
                    )
                }.getOrNull()
            }
        }
    }

    suspend fun createCodespace(
        config: GitHubConfig,
        owner: String,
        repo: String,
        branch: String,
        machine: String? = null,
        devcontainerPath: String? = ".devcontainer/devcontainer.json",
    ): Result<CodespaceInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildJsonObject {
                if (branch.isNotBlank()) put("ref", branch)
                if (!machine.isNullOrBlank()) put("machine", machine)
                if (!devcontainerPath.isNullOrBlank()) put("devcontainer_path", devcontainerPath)
                put("idle_timeout_minutes", 30)
            }
            val body = execute(
                config = config,
                method = "POST",
                path = "/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/codespaces",
                jsonBody = payload.toString(),
            )
            parseCodespace(json.parseToJsonElement(body).jsonObject)
        }
    }

    suspend fun startCodespace(config: GitHubConfig, name: String): Result<CodespaceInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val body = execute(
                config = config,
                method = "POST",
                path = "/user/codespaces/${encodeSegment(name)}/start",
                jsonBody = "{}",
            )
            parseCodespace(json.parseToJsonElement(body).jsonObject)
        }
    }

    suspend fun stopCodespace(config: GitHubConfig, name: String): Result<CodespaceInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val body = execute(
                config = config,
                method = "POST",
                path = "/user/codespaces/${encodeSegment(name)}/stop",
                jsonBody = "{}",
            )
            parseCodespace(json.parseToJsonElement(body).jsonObject)
        }
    }

    suspend fun deleteCodespace(config: GitHubConfig, name: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            execute(
                config = config,
                method = "DELETE",
                path = "/user/codespaces/${encodeSegment(name)}",
            )
            Unit
        }
    }

    private fun parseCodespace(obj: JsonObject): CodespaceInfo {
        val repoObj = obj["repository"]?.jsonObject
        val gitStatusObj = obj["git_status"]?.jsonObject
        val machineObj = obj["machine"]?.jsonObject
        val name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
        return CodespaceInfo(
            id = obj["id"]?.jsonPrimitive?.longOrNull ?: 0L,
            name = name,
            displayName = obj["display_name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: name,
            state = obj["state"]?.jsonPrimitive?.contentOrNull ?: "Unknown",
            repositoryFullName = repoObj?.get("full_name")?.jsonPrimitive?.contentOrNull.orEmpty(),
            branch = gitStatusObj?.get("ref")?.jsonPrimitive?.contentOrNull.orEmpty(),
            machineName = machineObj?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty(),
            machineDisplayName = machineObj?.get("display_name")?.jsonPrimitive?.contentOrNull.orEmpty(),
            webUrl = obj["web_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            createdAt = obj["created_at"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            lastUsedAt = obj["last_used_at"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        )
    }

    private suspend fun execute(
        config: GitHubConfig,
        method: String,
        path: String,
        jsonBody: String? = null,
    ): String {
        val token = GitHubApiClient.sanitizeToken(config.accessToken)
        require(token.isNotBlank()) { "Sign in to GitHub first in Settings → GitHub." }
        val baseUrl = GitHubApiClient.normalizeApiBaseUrl(config.apiBaseUrl)
        val reqBuilder = Request.Builder()
            .url("$baseUrl$path")
            .addHeader("Accept", "application/vnd.github+json")
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-GitHub-Api-Version", "2022-11-28")
            .addHeader("User-Agent", "RUAK-AGENT-Android")

        when (method) {
            "GET" -> reqBuilder.get()
            "DELETE" -> reqBuilder.delete()
            "POST" -> reqBuilder.post((jsonBody ?: "{}").toRequestBody(jsonMediaType))
            else -> error("Unsupported HTTP method: $method")
        }

        val response = okHttpClient.newCall(reqBuilder.build()).await()
        response.use {
            val bodyStr = it.body.string()
            if (!it.isSuccessful) {
                val msg = GitHubApiClient.extractGitHubErrorDetails(bodyStr, json)
                    ?: "GitHub API request failed (HTTP ${it.code})"
                val hint = when (it.code) {
                    400 -> "Bad request — check repo, branch, codespace name, or API URL."
                    401 -> "Check that your GitHub sign-in is valid and not expired."
                    403 -> "Your GitHub sign-in needs the 'codespace' scope (OAuth/classic PAT) or 'Codespaces: Read & write' (fine-grained)."
                    404 -> "Codespace/repo not found or token lacks access."
                    else -> ""
                }
                val suffix = if (hint.isNotBlank()) " — $hint" else ""
                val rawErr = "HTTP ${it.code}: $msg$suffix"
                val redacted = me.rerere.common.security.SensitiveDataRedactor.redactText(rawErr) ?: rawErr
                error(redacted)
            }
            return bodyStr
        }
    }

    private fun encodeSegment(value: String): String =
        java.net.URLEncoder.encode(value.trim(), "UTF-8").replace("+", "%20")
}
