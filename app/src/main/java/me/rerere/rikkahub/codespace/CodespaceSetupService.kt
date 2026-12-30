package me.rerere.rikkahub.codespace

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.rikkahub.data.github.GitHubApiClient
import me.rerere.rikkahub.data.github.GitHubBatchFile
import me.rerere.rikkahub.data.github.GitHubConfig
import me.rerere.rikkahub.data.github.GitHubRepoRef
import me.rerere.rikkahub.data.github.batchCommit

data class BridgeSetupPlan(
    val repo: GitHubRepoRef,
    val branch: String,
    val defaultBranch: String,
    val files: List<GitHubBatchFile>,
    val diffPreview: String,
)

/**
 * Prepares and commits the RUAK Codespace bridge (.ruak/bridge/ files, .ruak/pairing.pub,
 * and JSONC-safe merged .devcontainer/devcontainer.json) in ONE atomic github_batch_commit.
 */
class CodespaceSetupService(
    private val context: Context,
    private val gitHubClient: GitHubApiClient,
) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    suspend fun buildPlan(
        config: GitHubConfig,
        repo: GitHubRepoRef,
        branch: String,
        defaultBranch: String,
    ): BridgeSetupPlan = withContext(Dispatchers.IO) {
        val bridgePy = context.assets.open("bridge/ruak_bridge.py").bufferedReader().use { it.readText() }
        val setupSh = context.assets.open("bridge/setup_ruak_bridge.sh").bufferedReader().use { it.readText() }
        val pubPem = PairingKeys.publicKeyPem()

        val existingDc = runCatching {
            gitHubClient.readFile(config, repo, branch, ".devcontainer/devcontainer.json").content
        }.getOrNull()
        val mergedDc = mergeDevcontainerJson(existingDc)

        val files = listOf(
            GitHubBatchFile(path = ".ruak/bridge/ruak_bridge.py", content = bridgePy),
            GitHubBatchFile(path = ".ruak/bridge/setup_ruak_bridge.sh", content = setupSh),
            GitHubBatchFile(path = ".ruak/pairing.pub", content = pubPem),
            GitHubBatchFile(path = ".devcontainer/devcontainer.json", content = mergedDc),
        )
        val preview = buildString {
            appendLine("Branch: $branch (repo ${repo.fullName})")
            appendLine("+ .ruak/bridge/ruak_bridge.py (${bridgePy.length} bytes)")
            appendLine("+ .ruak/bridge/setup_ruak_bridge.sh (${setupSh.length} bytes)")
            appendLine("+ .ruak/pairing.pub (RSA-2048 Keystore public key)")
            appendLine(if (existingDc == null) "+ .devcontainer/devcontainer.json:" else "~ .devcontainer/devcontainer.json (merged):")
            append(mergedDc.take(1200))
        }
        BridgeSetupPlan(repo, branch, defaultBranch, files, preview)
    }

    suspend fun commitPlan(config: GitHubConfig, plan: BridgeSetupPlan): String {
        val res = gitHubClient.batchCommit(
            config = config,
            repo = plan.repo,
            branch = plan.branch,
            defaultBranch = plan.defaultBranch,
            message = "chore(ruak): set up native Codespace bridge and pairing key",
            files = plan.files,
        )
        return "Committed ${res.fileCount} bridge files to ${res.branch} (${res.commitSha.take(7)})."
    }

    internal fun mergeDevcontainerJson(existing: String?): String =
        Companion.mergeDevcontainerJson(existing)

    companion object {
        private val prettyJson = Json { prettyPrint = true; ignoreUnknownKeys = true }

        internal fun mergeDevcontainerJson(existing: String?): String {
            val startCmd = "bash .ruak/bridge/setup_ruak_bridge.sh start"
            if (existing.isNullOrBlank()) {
                return buildJsonObject {
                    put("image", "mcr.microsoft.com/devcontainers/universal:2")
                    put("forwardPorts", buildJsonArray { add(JsonPrimitive(8787)) })
                    put("portsAttributes", buildJsonObject {
                        put("8787", buildJsonObject {
                            put("label", "RUAK Bridge")
                            put("onAutoForward", "silent")
                        })
                    })
                    put("postStartCommand", startCmd)
                }.let { prettyJson.encodeToString(JsonObject.serializer(), it) }
            }
            val stripped = stripJsoncCommentsAndTrailingCommas(existing)
            val root = runCatching { prettyJson.parseToJsonElement(stripped).jsonObject }.getOrNull()
                ?: return existing + "\n// Note: Could not auto-merge JSONC; add: \"postStartCommand\": \"$startCmd\"\n"
            val mutable = root.toMutableMap()
            val ports = (mutable["forwardPorts"] as? JsonArray)?.toMutableList() ?: mutableListOf()
            if (ports.none { (it as? JsonPrimitive)?.content == "8787" }) {
                ports.add(JsonPrimitive(8787))
            }
            mutable["forwardPorts"] = JsonArray(ports)

            val portAttrs = ((mutable["portsAttributes"] as? JsonObject)?.toMutableMap() ?: mutableMapOf())
            if (!portAttrs.containsKey("8787")) {
                portAttrs["8787"] = buildJsonObject {
                    put("label", "RUAK Bridge")
                    put("onAutoForward", "silent")
                }
            }
            mutable["portsAttributes"] = JsonObject(portAttrs)

            val existingCmd = mutable["postStartCommand"]
            when (existingCmd) {
                null -> mutable["postStartCommand"] = JsonPrimitive(startCmd)
                is JsonPrimitive -> {
                    if (!existingCmd.content.contains("setup_ruak_bridge.sh")) {
                        mutable["postStartCommand"] = JsonPrimitive("${existingCmd.content} && $startCmd")
                    }
                }
                is JsonObject -> {
                    val map = existingCmd.toMutableMap()
                    if (!map.containsKey("ruak-bridge")) {
                        map["ruak-bridge"] = JsonPrimitive(startCmd)
                    }
                    mutable["postStartCommand"] = JsonObject(map)
                }
                else -> mutable["postStartCommand"] = JsonPrimitive(startCmd)
            }
            return prettyJson.encodeToString(JsonObject.serializer(), JsonObject(mutable))
        }

        /** Strips // line comments, block comments, and trailing commas outside string literals. */
        private fun stripJsoncCommentsAndTrailingCommas(raw: String): String {
            val sb = StringBuilder(raw.length)
            var i = 0
            var inStr = false
            var escape = false
            while (i < raw.length) {
                val c = raw[i]
                if (inStr) {
                    sb.append(c)
                    if (escape) escape = false
                    else if (c == '\\') escape = true
                    else if (c == '"') inStr = false
                    i++
                } else {
                    when {
                        c == '"' -> { inStr = true; sb.append(c); i++ }
                        c == '/' && i + 1 < raw.length && raw[i + 1] == '/' -> {
                            i += 2
                            while (i < raw.length && raw[i] != '\n') i++
                        }
                        c == '/' && i + 1 < raw.length && raw[i + 1] == '*' -> {
                            i += 2
                            while (i + 1 < raw.length && !(raw[i] == '*' && raw[i + 1] == '/')) i++
                            i += 2
                        }
                        else -> { sb.append(c); i++ }
                    }
                }
            }
            return sb.toString().replace(Regex(",\\s*([}\\]])"), "$1")
        }
    }
}
