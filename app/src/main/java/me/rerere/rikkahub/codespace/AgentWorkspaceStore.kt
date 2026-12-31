package me.rerere.rikkahub.codespace

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class AgentWorkspaceMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val steps: List<String> = emptyList(),
    val attachments: List<String> = emptyList(),
    val isRunning: Boolean = false,
    val isError: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class AgentWorkspaceAttachment(
    val id: String = UUID.randomUUID().toString(),
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long,
)

data class AgentWorkspaceUiState(
    val messages: List<AgentWorkspaceMessage> = emptyList(),
    val sessionId: String? = null,
    val autoRun: Boolean = false,
    val isRunning: Boolean = false,
    val statusText: String = "",
)

/**
 * Holds lightweight per-agent CLI workspace conversations for the Agents tab.
 *
 * Uses a process-wide scope so switching between Antigravity / Claude Code / Codex tabs
 * (or opening Settings) does not drop a running Codespace job. History is capped to keep
 * memory flat on 2 GB RAM devices.
 */
object AgentWorkspaceStore {
    private const val MAX_MESSAGES_PER_AGENT = 60
    private const val MAX_STEP_COUNT = 20
    private const val MAX_UPLOAD_BYTES = 100L * 1024L * 1024L
    private const val COPY_BUFFER_BYTES = 16 * 1024
    private const val PREFS_NAME = "agent_workspace_prefs"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val states = HashMap<ChatAgent, MutableStateFlow<AgentWorkspaceUiState>>()
    private val jobs = HashMap<ChatAgent, Job>()
    private val loadedAgents = HashSet<ChatAgent>()

    @Synchronized
    fun state(context: Context, agent: ChatAgent): StateFlow<AgentWorkspaceUiState> {
        val flow = states.getOrPut(agent) { MutableStateFlow(AgentWorkspaceUiState()) }
        if (agent !in loadedAgents) {
            loadedAgents.add(agent)
            val loaded = loadFromDisk(context.applicationContext, agent)
            flow.value = loaded
        }
        return flow.asStateFlow()
    }

    fun setAutoRun(context: Context, agent: ChatAgent, enabled: Boolean) {
        val flow = ensureFlow(context, agent)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean("auto_run:${agent.name}", enabled)
            .apply()
        flow.update { it.copy(autoRun = enabled) }
    }

    fun newSession(context: Context, agent: ChatAgent) {
        stop(context, agent)
        val flow = ensureFlow(context, agent)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove("session:${agent.name}")
            .apply()
        flow.update {
            it.copy(
                messages = emptyList(),
                sessionId = null,
                isRunning = false,
                statusText = "",
            )
        }
        scope.launch(Dispatchers.IO) {
            runCatching { historyFile(context.applicationContext, agent).delete() }
        }
    }

    fun stop(context: Context, agent: ChatAgent) {
        val active = synchronized(this) { jobs.remove(agent) }
        active?.cancel()
        ensureFlow(context, agent).update { current ->
            if (!current.isRunning && current.messages.none { it.isRunning }) {
                current
            } else {
                current.copy(
                    isRunning = false,
                    statusText = "",
                    messages = current.messages.map { msg ->
                        if (msg.isRunning) {
                            msg.copy(
                                isRunning = false,
                                text = msg.text.ifBlank { "${agent.label}: Stopped." },
                            )
                        } else {
                            msg
                        }
                    },
                )
            }
        }
    }

    fun sendPrompt(
        context: Context,
        agent: ChatAgent,
        bridgeManager: BridgeSessionManager,
        prompt: String,
        attachments: List<AgentWorkspaceAttachment>,
    ) {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty() && attachments.isEmpty()) return
        val appContext = context.applicationContext
        val flow = ensureFlow(appContext, agent)
        if (flow.value.isRunning) return

        val userMsg = AgentWorkspaceMessage(
            isUser = true,
            text = trimmed,
            attachments = attachments.map { it.displayName },
        )
        val assistantMsgId = UUID.randomUUID().toString()
        val assistantPlaceholder = AgentWorkspaceMessage(
            id = assistantMsgId,
            isUser = false,
            text = "",
            steps = emptyList(),
            isRunning = true,
        )

        flow.update { current ->
            current.copy(
                isRunning = true,
                statusText = if (attachments.isNotEmpty()) "Uploading files…" else "Starting ${agent.label}…",
                messages = (current.messages + userMsg + assistantPlaceholder).takeLast(MAX_MESSAGES_PER_AGENT),
            )
        }

        lateinit var launchedJob: Job
        launchedJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val uploadedPaths = mutableListOf<String>()
                for (att in attachments) {
                    flow.update { it.copy(statusText = "Uploading ${att.displayName}…") }
                    val staged = copyUriToTempFile(appContext, att)
                    try {
                        val remote = bridgeManager.uploadLocalFile(
                            file = staged,
                            displayName = "${assistantMsgId.take(8)}-${att.displayName}",
                        ).getOrThrow().remotePath
                        uploadedPaths.add(remote)
                    } finally {
                        staged.delete()
                    }
                }

                val fullPrompt = if (uploadedPaths.isEmpty()) {
                    trimmed
                } else {
                    buildString {
                        if (trimmed.isNotBlank()) append(trimmed).append("\n\n")
                        append("Attached files:\n")
                        uploadedPaths.forEach { append(it).append('\n') }
                    }.trim()
                }

                val snapshot = flow.value
                flow.update { it.copy(statusText = "${agent.label} running…") }
                val reply = bridgeManager.runAgentTurn(
                    agent = agent,
                    prompt = fullPrompt,
                    sessionId = snapshot.sessionId,
                    autoRun = snapshot.autoRun,
                    api = ChatAgentStore.apiConfig(appContext, agent),
                    onProgress = { steps ->
                        flow.update { current ->
                            current.copy(
                                statusText = steps.lastOrNull()?.take(80) ?: "${agent.label} running…",
                                messages = current.messages.map { msg ->
                                    if (msg.id == assistantMsgId) {
                                        msg.copy(steps = steps.takeLast(MAX_STEP_COUNT))
                                    } else {
                                        msg
                                    }
                                },
                            )
                        }
                    },
                )

                val newSessionId = reply.sessionId ?: snapshot.sessionId
                if (!reply.sessionId.isNullOrBlank()) {
                    appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putString("session:${agent.name}", reply.sessionId)
                        .apply()
                }

                flow.update { current ->
                    current.copy(
                        sessionId = newSessionId,
                        isRunning = false,
                        statusText = "",
                        messages = current.messages.map { msg ->
                            if (msg.id == assistantMsgId) {
                                msg.copy(
                                    text = reply.text,
                                    isRunning = false,
                                    isError = reply.text.startsWith("Error: "),
                                )
                            } else {
                                msg
                            }
                        },
                    )
                }
                persistAsync(appContext, agent, flow.value.messages)
            } catch (e: CancellationException) {
                flow.update { current ->
                    current.copy(
                        isRunning = false,
                        statusText = "",
                        messages = current.messages.map { msg ->
                            if (msg.id == assistantMsgId) {
                                msg.copy(
                                    text = msg.text.ifBlank { "${agent.label}: Stopped." },
                                    isRunning = false,
                                )
                            } else {
                                msg
                            }
                        },
                    )
                }
                persistAsync(appContext, agent, flow.value.messages)
                throw e
            } catch (e: Exception) {
                flow.update { current ->
                    current.copy(
                        isRunning = false,
                        statusText = "",
                        messages = current.messages.map { msg ->
                            if (msg.id == assistantMsgId) {
                                msg.copy(
                                    text = e.message ?: "Unexpected error",
                                    isRunning = false,
                                    isError = true,
                                )
                            } else {
                                msg
                            }
                        },
                    )
                }
                persistAsync(appContext, agent, flow.value.messages)
            } finally {
                synchronized(this@AgentWorkspaceStore) {
                    if (jobs[agent] === launchedJob) jobs.remove(agent)
                }
            }
        }

        synchronized(this) {
            jobs[agent] = launchedJob
        }
        launchedJob.start()
    }

    suspend fun describeUri(context: Context, uri: Uri): AgentWorkspaceAttachment =
        withContext(Dispatchers.IO) {
            var name = uri.lastPathSegment?.substringAfterLast('/').orEmpty().ifBlank { "attachment" }
            var size = -1L
            runCatching {
                context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }
                            ?.let { idx -> cursor.getString(idx)?.let { name = it } }
                        cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !cursor.isNull(it) }
                            ?.let { idx -> size = cursor.getLong(idx) }
                    }
                }
            }
            val safeName = name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._ -]"), "_").takeLast(100)
                .ifBlank { "attachment" }
            AgentWorkspaceAttachment(uri = uri, displayName = safeName, sizeBytes = size.coerceAtLeast(0L))
        }

    private suspend fun copyUriToTempFile(context: Context, att: AgentWorkspaceAttachment): File =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "agent_uploads").apply { mkdirs() }
            val temp = File(dir, "${UUID.randomUUID().toString().take(8)}_${att.displayName.replace(' ', '_')}")
            var total = 0L
            try {
                val input = context.contentResolver.openInputStream(att.uri)
                    ?: error("Could not read ${att.displayName}")
                input.use { src ->
                    temp.outputStream().use { dst ->
                        val buffer = ByteArray(COPY_BUFFER_BYTES)
                        while (true) {
                            val read = src.read(buffer)
                            if (read < 0) break
                            total += read
                            require(total <= MAX_UPLOAD_BYTES) { "${att.displayName} is larger than 100 MB" }
                            dst.write(buffer, 0, read)
                        }
                    }
                }
                temp
            } catch (t: Throwable) {
                temp.delete()
                throw t
            }
        }

    @Synchronized
    private fun ensureFlow(context: Context, agent: ChatAgent): MutableStateFlow<AgentWorkspaceUiState> {
        val flow = states.getOrPut(agent) { MutableStateFlow(AgentWorkspaceUiState()) }
        if (agent !in loadedAgents) {
            loadedAgents.add(agent)
            flow.value = loadFromDisk(context.applicationContext, agent)
        }
        return flow
    }

    private fun historyFile(context: Context, agent: ChatAgent): File {
        val dir = File(context.filesDir, "ruak").apply { mkdirs() }
        return File(dir, "agent_workspace_${agent.name.lowercase()}.json")
    }

    private fun loadFromDisk(context: Context, agent: ChatAgent): AgentWorkspaceUiState {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val sessionId = prefs.getString("session:${agent.name}", null)
        val autoRun = prefs.getBoolean("auto_run:${agent.name}", false)
        val file = historyFile(context, agent)
        if (!file.exists()) {
            return AgentWorkspaceUiState(sessionId = sessionId, autoRun = autoRun)
        }
        val messages = runCatching {
            val arr = JSONArray(file.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val stepsArr = o.optJSONArray("steps")
                    val attArr = o.optJSONArray("attachments")
                    add(
                        AgentWorkspaceMessage(
                            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                            isUser = o.optBoolean("isUser"),
                            text = o.optString("text"),
                            steps = List(stepsArr?.length() ?: 0) { stepsArr!!.optString(it) },
                            attachments = List(attArr?.length() ?: 0) { attArr!!.optString(it) },
                            isRunning = false,
                            isError = o.optBoolean("isError"),
                            timestampMs = o.optLong("timestampMs"),
                        )
                    )
                }
            }.takeLast(MAX_MESSAGES_PER_AGENT)
        }.getOrDefault(emptyList())
        return AgentWorkspaceUiState(
            messages = messages,
            sessionId = sessionId,
            autoRun = autoRun,
        )
    }

    private fun persistAsync(context: Context, agent: ChatAgent, messages: List<AgentWorkspaceMessage>) {
        val snapshot = messages.filter { !it.isRunning }.takeLast(MAX_MESSAGES_PER_AGENT)
        scope.launch(Dispatchers.IO) {
            runCatching {
                val arr = JSONArray()
                snapshot.forEach { msg ->
                    arr.put(
                        JSONObject()
                            .put("id", msg.id)
                            .put("isUser", msg.isUser)
                            .put("text", msg.text.take(40_000))
                            .put("steps", JSONArray(msg.steps.takeLast(MAX_STEP_COUNT)))
                            .put("attachments", JSONArray(msg.attachments))
                            .put("isError", msg.isError)
                            .put("timestampMs", msg.timestampMs)
                    )
                }
                val file = historyFile(context, agent)
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.writeText(arr.toString())
                if (!tmp.renameTo(file)) {
                    file.writeText(arr.toString())
                    tmp.delete()
                }
            }
        }
    }
}
