package me.rerere.rikkahub.codespace

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.agentv2.ArchiveInspector
import me.rerere.rikkahub.agentv2.AttachmentKind
import me.rerere.rikkahub.data.datastore.BridgeEndpointConfig
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.files.AttachmentUploadHooks
import me.rerere.rikkahub.data.files.CodespaceUploadResult
import me.rerere.rikkahub.data.github.GitHubRepoRef
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class BridgeSessionState(
    val connected: Boolean = false,
    val busy: Boolean = false,
    val status: String = "",
    val endpointUrl: String = "",
    val codespaceName: String = "",
    val repoFullName: String = "",
    val branch: String = "",
    val bridgeVersion: String = "",
    val workspaceRoot: String = "",
    val changedFiles: List<String> = emptyList(),
    val client: BridgeClient? = null,
    val connectedAtMs: Long = 0L,
)

/**
 * Manages the active native Codespace bridge connection, persists its endpoint/token encrypted
 * via SecretCipher (`bridge_endpoint` DataStore key), and wires AttachmentUploadHooks.
 */
class BridgeSessionManager(
    private val okHttpClient: OkHttpClient,
    private val settingsStore: SettingsStore,
) {
    private val _state = MutableStateFlow(BridgeSessionState())
    val state: StateFlow<BridgeSessionState> = _state.asStateFlow()

    /** Prevents overlapping CLI turns from Home Chat, Agents tab, and delegate_to_agent on one Codespace. */
    internal val agentTurnMutex = Mutex()
    private val _activeTurnAgent = MutableStateFlow<ChatAgent?>(null)
    val activeTurnAgent: StateFlow<ChatAgent?> = _activeTurnAgent.asStateFlow()

    internal fun setActiveTurnAgent(agent: ChatAgent?) {
        _activeTurnAgent.value = agent
    }

    init {
        AttachmentUploadHooks.codespaceUploader = { file, displayName ->
            uploadLocalFile(file, displayName)
        }
        AttachmentUploadHooks.codespaceExtractor = { remotePath ->
            extractRemoteArchive(remotePath)
        }
    }

    fun restClient(): me.rerere.rikkahub.data.github.CodespacesApiClient =
        me.rerere.rikkahub.data.github.CodespacesApiClient(okHttpClient)

    fun api(): CodespacesApi {
        val current = settingsStore.settingsFlow.value.gitHubConfig
        return CodespacesApi(
            http = okHttpClient,
            pat = { current.accessToken.trim() },
            apiBaseUrl = current.apiBaseUrl,
        )
    }

    suspend fun getOrRestoreClient(): BridgeClient? {
        _state.value.client?.let { return it }
        val settings = settingsStore.awaitLoaded()
        val stored = settings.bridgeEndpoint
        val overrideUrl = settings.agentV2Config.bridgeUrlOverride.trim()
        val targetUrl = overrideUrl.ifBlank { stored.url.trim() }
        if (targetUrl.startsWith("https://") && stored.token.isNotBlank()) {
            val client = BridgeClient(okHttpClient, BridgeEndpoint(targetUrl, stored.token))
            if (client.healthy()) {
                attachClient(
                    client = client,
                    codespaceName = settings.agentV2Config.pairedCodespaceName,
                    repoFullName = settings.agentV2Config.pairedCodespaceRepo,
                )
                return client
            }
        }
        return null
    }

    suspend fun connectManual(url: String, token: String, codespaceName: String = "", repoFullName: String = ""): Result<BridgeClient> =
        runCatching {
            val cleanUrl = url.trim().trimEnd('/')
            val cleanToken = token.trim()
            require(cleanUrl.startsWith("https://")) { "Bridge URL must start with https://" }
            require(cleanToken.length >= 16) { "Bridge token is too short" }
            _state.value = _state.value.copy(busy = true, status = "Checking bridge health...")
            val client = BridgeClient(okHttpClient, BridgeEndpoint(cleanUrl, cleanToken))
            check(client.healthy()) { "Bridge /healthz check failed at $cleanUrl" }
            settingsStore.update { s ->
                s.copy(
                    bridgeEndpoint = BridgeEndpointConfig(cleanUrl, cleanToken),
                    agentV2Config = s.agentV2Config.copy(
                        pairedCodespaceName = codespaceName.ifBlank { s.agentV2Config.pairedCodespaceName },
                        pairedCodespaceRepo = repoFullName.ifBlank { s.agentV2Config.pairedCodespaceRepo },
                    ),
                )
            }
            attachClient(client, codespaceName, repoFullName)
            client
        }.onFailure { err ->
            _state.value = _state.value.copy(busy = false, status = err.message ?: "Connection failed")
        }

    suspend fun connectPaired(
        codespaceName: String? = null,
        repoFullName: String? = null,
        branch: String? = null,
    ): Result<BridgeClient> = runCatching {
        val settings = settingsStore.awaitLoaded()
        val csName = codespaceName?.takeIf { it.isNotBlank() } ?: settings.agentV2Config.pairedCodespaceName
        val repoStr = repoFullName?.takeIf { it.isNotBlank() }
            ?: settings.agentV2Config.pairedCodespaceRepo.ifBlank { settings.gitHubConfig.activeRepo }
        val repoRef = GitHubRepoRef.parse(repoStr)
            ?: error("Pair a repository first (Settings → GitHub).")
        require(csName.isNotBlank()) { "Select or pair a Codespace first." }
        _state.value = _state.value.copy(busy = true, status = "Connecting to $csName...")
        val (ep, client) = api().startAndConnect(
            owner = repoRef.owner,
            repo = repoRef.repo,
            name = csName,
            http = okHttpClient,
            urlOverride = settings.agentV2Config.bridgeUrlOverride,
            existingToken = settings.bridgeEndpoint.token,
            progress = { msg -> _state.value = _state.value.copy(status = msg) },
        )
        settingsStore.update { s ->
            s.copy(
                bridgeEndpoint = BridgeEndpointConfig(ep.url, ep.token),
                agentV2Config = s.agentV2Config.copy(
                    pairedCodespaceName = csName,
                    pairedCodespaceRepo = repoRef.fullName,
                    pairedCodespaceBranch = branch?.takeIf { it.isNotBlank() } ?: s.agentV2Config.pairedCodespaceBranch,
                ),
            )
        }
        attachClient(client, csName, repoRef.fullName)
        client
    }.onFailure { err ->
        _state.value = _state.value.copy(busy = false, status = err.message ?: "Could not connect")
    }

    private suspend fun attachClient(client: BridgeClient, codespaceName: String, repoFullName: String) {
        val info = runCatching { client.get("/api/info") }.getOrNull()
        val changed = mutableListOf<String>()
        val filesArr: JSONArray? = info?.optJSONArray("changed_files") ?: info?.optJSONArray("status")
        if (filesArr != null) {
            for (i in 0 until filesArr.length()) {
                val item = filesArr.optString(i).trim()
                if (item.isNotEmpty()) changed += item
            }
        }
        _state.value = BridgeSessionState(
            connected = true,
            busy = false,
            status = "Connected",
            endpointUrl = client.endpoint.url,
            codespaceName = codespaceName.ifBlank { info?.optString("codespace").orEmpty() },
            repoFullName = repoFullName.ifBlank { info?.optString("repository").orEmpty() },
            branch = info?.optString("branch").orEmpty(),
            bridgeVersion = info?.optString("version").orEmpty(),
            workspaceRoot = info?.optString("root").orEmpty(),
            changedFiles = changed,
            client = client,
            connectedAtMs = System.currentTimeMillis(),
        )
    }

    suspend fun refreshInfo() {
        val client = _state.value.client ?: return
        runCatching { attachClient(client, _state.value.codespaceName, _state.value.repoFullName) }
    }

    fun disconnect() {
        _state.value = BridgeSessionState(status = "Disconnected")
    }

    suspend fun uploadLocalFile(file: File, displayName: String, overwrite: Boolean = true): Result<CodespaceUploadResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val client = getOrRestoreClient()
                    ?: error("Codespace bridge not connected. Open Codespace Panel to connect.")
                require(file.exists() && file.isFile) { "File not found: ${file.name}" }
                val safeName = displayName.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { file.name }
                val remotePath = "uploads/$safeName"
                val resp = client.upload(
                    path = remotePath,
                    length = file.length(),
                    open = { file.inputStream() },
                    overwrite = overwrite,
                )
                val finalPath = resp.optString("path").ifBlank { remotePath }
                val kind = ArchiveInspector.classify(safeName, null)
                val isArchive = kind == AttachmentKind.ZIP || kind == AttachmentKind.TAR_GZ
                CodespaceUploadResult(
                    remotePath = finalPath,
                    sizeBytes = file.length(),
                    isArchive = isArchive,
                    summary = "Uploaded '$safeName' (${file.length()} bytes) to $finalPath",
                )
            }
        }

    suspend fun extractRemoteArchive(remotePath: String, dest: String = ""): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val client = getOrRestoreClient()
                    ?: error("Codespace bridge not connected.")
                val targetDest = dest.ifBlank { remotePath.substringBeforeLast('/', "uploads") }
                val res = client.post(
                    "/api/fs/zip_extract",
                    JSONObject()
                        .put("path", remotePath)
                        .put("dest", targetDest)
                        .put("overwrite", true),
                )
                "Extracted ${res.optInt("files_written", res.optInt("written", 0))} files into ${res.optString("dest", targetDest)}"
            }
        }
}
