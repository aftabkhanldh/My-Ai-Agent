package me.rerere.rikkahub.data.agent

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

@Serializable
enum class AgentRunStatus {
    RUNNING,
    PAUSED,
    AWAITING_APPROVAL,
    FAILED,
    STOPPED,
    COMPLETED,
}

@Serializable
data class CompletedToolAction(
    val toolCallId: String,
    val toolName: String,
    val argsHash: String,
    val outputJson: String,
    val completedAtEpochMs: Long,
)

@Serializable
data class SavedAgentRun(
    val conversationId: String,
    val status: AgentRunStatus = AgentRunStatus.RUNNING,
    val step: Int = 0,
    val modelId: String? = null,
    val modelName: String? = null,
    val repoFullName: String? = null,
    val branch: String? = null,
    val wipBranch: String? = null,
    val wipCommitSha: String? = null,
    val planItems: List<AgentPlanItem> = emptyList(),
    val lastToolName: String? = null,
    val lastErrorKind: String? = null,
    val lastErrorTitle: String? = null,
    val lastErrorMessage: String? = null,
    val suggestCompact: Boolean = false,
    val suggestSwitchModel: Boolean = false,
    val recentActions: List<String> = emptyList(),
    val totalTokensUsed: Long = 0L,
    val startedAtEpochMs: Long = 0L,
    val updatedAtEpochMs: Long = 0L,
    val downloadedApkPath: String? = null,
    val completedSideEffects: List<CompletedToolAction> = emptyList(),
)

@Serializable
data class AgentPlanItem(
    val id: String,
    val title: String,
    val status: String = "pending", // pending | in_progress | done | blocked
)

/**
 * Atomic file-backed persistence for active/interrupted agent runs keyed by conversation ID.
 * Tracks steps, plan items, WIP checkpoint info, friendly failure info, and completed
 * side-effecting tool calls so Resume never re-runs a commit, PR, or merge twice.
 */
class AgentRunStore(
    private val persistenceDir: File? = null,
) {
    private val flows = ConcurrentHashMap<String, MutableStateFlow<SavedAgentRun?>>()
    private val ioLock = Any()

    init {
        loadAllFromDisk()
    }

    fun observe(conversationId: String): StateFlow<SavedAgentRun?> =
        flowFor(conversationId).asStateFlow()

    fun get(conversationId: String): SavedAgentRun? = flowFor(conversationId).value

    fun getActiveRun(): SavedAgentRun? =
        flows.values.mapNotNull { it.value }
            .filter { it.status == AgentRunStatus.RUNNING }
            .maxByOrNull { it.updatedAtEpochMs }

    fun update(conversationId: String, transform: (SavedAgentRun?) -> SavedAgentRun): SavedAgentRun {
        val flow = flowFor(conversationId)
        val next = synchronized(ioLock) {
            val updated = transform(flow.value).copy(
                conversationId = conversationId,
                updatedAtEpochMs = System.currentTimeMillis(),
            )
            flow.value = updated
            persistLocked(updated)
            updated
        }
        return next
    }

    fun recordSideEffectCompleted(
        conversationId: String,
        toolCallId: String,
        toolName: String,
        argsJson: String,
        outputJson: String,
    ) {
        val hash = argsHash(toolName, argsJson)
        update(conversationId) { existing ->
            val base = existing ?: SavedAgentRun(
                conversationId = conversationId,
                startedAtEpochMs = System.currentTimeMillis(),
            )
            val already = base.completedSideEffects.any {
                (toolCallId.isNotBlank() && it.toolCallId == toolCallId) || (it.toolName == toolName && it.argsHash == hash)
            }
            if (already) return@update base
            base.copy(
                completedSideEffects = (base.completedSideEffects + CompletedToolAction(
                    toolCallId = toolCallId,
                    toolName = toolName,
                    argsHash = hash,
                    outputJson = outputJson.take(MAX_CACHED_OUTPUT_CHARS),
                    completedAtEpochMs = System.currentTimeMillis(),
                )).takeLast(MAX_SIDE_EFFECT_RECORDS),
            )
        }
    }

    fun findCompletedSideEffect(
        conversationId: String,
        toolCallId: String,
        toolName: String,
        argsJson: String,
    ): CompletedToolAction? {
        val run = get(conversationId) ?: return null
        val hash = argsHash(toolName, argsJson)
        return run.completedSideEffects.firstOrNull {
            (toolCallId.isNotBlank() && it.toolCallId == toolCallId) || (it.toolName == toolName && it.argsHash == hash)
        }
    }

    fun clear(conversationId: String) {
        synchronized(ioLock) {
            flows[conversationId]?.value = null
            persistenceDir?.let { dir ->
                val f = fileFor(dir, conversationId)
                if (f.exists()) f.delete()
            }
        }
    }

    /**
     * Marks stale `RUNNING` runs (left behind after process death or force-stop) as `PAUSED`
     * with a clear explanation so the UI immediately offers Resume.
     */
    fun recoverStaleRunningRuns(activeConversationIds: Set<String> = emptySet()) {
        val now = System.currentTimeMillis()
        flows.keys.toList().forEach { cid ->
            if (cid in activeConversationIds) return@forEach
            val current = get(cid) ?: return@forEach
            if (current.status == AgentRunStatus.RUNNING) {
                update(cid) {
                    (it ?: current).copy(
                        status = AgentRunStatus.PAUSED,
                        lastErrorTitle = "Run interrupted",
                        lastErrorMessage = "The app was stopped or restarted before this run finished. Saved state and tool results are intact — tap Resume to continue.",
                        suggestSwitchModel = false,
                        updatedAtEpochMs = now,
                    )
                }
            }
        }
    }

    private fun flowFor(conversationId: String): MutableStateFlow<SavedAgentRun?> =
        flows.getOrPut(conversationId) { MutableStateFlow(null) }

    private fun loadAllFromDisk() {
        val dir = persistenceDir ?: return
        synchronized(ioLock) {
            if (!dir.exists()) return
            dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty().forEach { file ->
                runCatching {
                    val parsed = runJson.decodeFromString(SavedAgentRun.serializer(), file.readText())
                    if (parsed.conversationId.isNotBlank()) {
                        flowFor(parsed.conversationId).value = parsed
                    }
                }
            }
        }
    }

    private fun persistLocked(run: SavedAgentRun) {
        val dir = persistenceDir ?: return
        if (!dir.exists()) dir.mkdirs()
        val target = fileFor(dir, run.conversationId)
        val tmp = File(dir, "${target.name}.tmp")
        tmp.writeText(runJson.encodeToString(SavedAgentRun.serializer(), run))
        if (!tmp.renameTo(target)) {
            target.writeText(tmp.readText())
            tmp.delete()
        }
    }

    private fun fileFor(dir: File, conversationId: String): File =
        File(dir, "${sha256Hex(conversationId).take(32)}.json")

    companion object {
        private const val MAX_SIDE_EFFECT_RECORDS = 80
        private const val MAX_CACHED_OUTPUT_CHARS = 16_000

        /** Mutating remote tools that must never execute twice on resume after succeeding. */
        val IDEMPOTENT_SIDE_EFFECT_TOOLS = setOf(
            "github_commit_and_push",
            "github_create_pr",
            "github_merge_pr",
            "github_create_branch",
            "github_trigger_workflow",
            "github_create_issue",
            "github_comment_issue",
            "github_revert_commit",
            "github_cancel_workflow",
            "github_rerun_workflow",
        )

        private val runJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun argsHash(toolName: String, argsJson: String): String {
            val normalized = argsJson.trim().replace(Regex("\\s+"), " ")
            return sha256Hex("$toolName|$normalized").take(24)
        }

        private fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
