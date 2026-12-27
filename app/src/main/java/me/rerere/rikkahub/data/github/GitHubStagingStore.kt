package me.rerere.rikkahub.data.github

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.utils.generateUnifiedDiff
import me.rerere.ui.richtext.DiffStats
import me.rerere.ui.richtext.parseDiffStats
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class GitHubStagedBucket(
    val conversationId: String,
    val repoFullName: String,
    val branch: String,
    val changes: List<GitHubStagedChange>,
    val updatedAtEpochMs: Long = 0L,
)

/**
 * Holds staged GitHub edits/creates/deletes per conversation + repo + branch.
 * When [persistenceDir] is provided, every mutation is atomically written to disk so staged work
 * survives Android process death / force-stop.
 */
class GitHubStagingStore(
    private val persistenceDir: File? = null,
) {
    private val keyStates = ConcurrentHashMap<String, MutableStateFlow<List<GitHubStagedChange>>>()
    private val keyMeta = ConcurrentHashMap<String, Triple<String, String, String>>()
    private val ioLock = Any()

    init {
        loadFromDisk()
    }

    private fun bucketKey(conversationId: String, repoFullName: String, branch: String): String {
        val key = "$conversationId|$repoFullName|$branch"
        keyMeta.putIfAbsent(key, Triple(conversationId, repoFullName, branch))
        return key
    }

    private fun flowFor(key: String): MutableStateFlow<List<GitHubStagedChange>> =
        keyStates.getOrPut(key) { MutableStateFlow(emptyList()) }

    fun observeChanges(conversationId: String, repoFullName: String, branch: String): StateFlow<List<GitHubStagedChange>> =
        flowFor(bucketKey(conversationId, repoFullName, branch)).asStateFlow()

    fun getChanges(conversationId: String, repoFullName: String, branch: String): List<GitHubStagedChange> =
        flowFor(bucketKey(conversationId, repoFullName, branch)).value

    fun getChange(conversationId: String, repoFullName: String, branch: String, path: String): GitHubStagedChange? =
        getChanges(conversationId, repoFullName, branch).firstOrNull { it.path == normalizePath(path) }

    fun listBucketsForConversation(conversationId: String): List<GitHubStagedBucket> =
        keyStates.entries.mapNotNull { (key, flow) ->
            val changes = flow.value
            if (changes.isEmpty()) return@mapNotNull null
            val meta = keyMeta[key] ?: return@mapNotNull null
            if (meta.first != conversationId) return@mapNotNull null
            GitHubStagedBucket(
                conversationId = meta.first,
                repoFullName = meta.second,
                branch = meta.third,
                changes = changes,
                updatedAtEpochMs = changes.maxOfOrNull { it.stagedAtEpochMs } ?: 0L,
            )
        }

    fun stageEdit(
        conversationId: String,
        repoFullName: String,
        branch: String,
        path: String,
        originalContent: String,
        newContent: String,
        baseSha: String?,
    ): GitHubStagedChange {
        val cleanPath = normalizePath(path)
        val existing = getChange(conversationId, repoFullName, branch, cleanPath)
        val effectiveOriginal = existing?.originalContent ?: originalContent
        val effectiveBaseSha = existing?.baseSha ?: baseSha
        val effectiveType = if (existing?.changeType == GitHubChangeType.CREATE) {
            GitHubChangeType.CREATE
        } else {
            GitHubChangeType.EDIT
        }
        val diff = generateUnifiedDiff(effectiveOriginal, newContent, cleanPath)
            ?: "--- a/$cleanPath\n+++ b/$cleanPath\n(no changes)"
        val stats = parseDiffStats(diff)
        val change = GitHubStagedChange(
            path = cleanPath,
            changeType = effectiveType,
            originalContent = effectiveOriginal,
            newContent = newContent,
            baseSha = effectiveBaseSha,
            unifiedDiff = diff,
            additions = stats.additions,
            deletions = stats.deletions,
            stagedAtEpochMs = System.currentTimeMillis(),
            conflictRemoteSha = null,
            conflictMessage = null,
        )
        val key = bucketKey(conversationId, repoFullName, branch)
        upsert(key, change)
        persistBucket(key)
        return change
    }

    fun stageCreate(
        conversationId: String,
        repoFullName: String,
        branch: String,
        path: String,
        newContent: String,
    ): GitHubStagedChange {
        val cleanPath = normalizePath(path)
        val diff = generateUnifiedDiff("", newContent, cleanPath)
            ?: buildNewFileDiff(cleanPath, newContent)
        val stats = parseDiffStats(diff)
        val change = GitHubStagedChange(
            path = cleanPath,
            changeType = GitHubChangeType.CREATE,
            originalContent = "",
            newContent = newContent,
            baseSha = null,
            unifiedDiff = diff,
            additions = stats.additions,
            deletions = stats.deletions,
            stagedAtEpochMs = System.currentTimeMillis(),
        )
        val key = bucketKey(conversationId, repoFullName, branch)
        upsert(key, change)
        persistBucket(key)
        return change
    }

    fun stageDelete(
        conversationId: String,
        repoFullName: String,
        branch: String,
        path: String,
        originalContent: String,
        baseSha: String?,
    ): GitHubStagedChange {
        val cleanPath = normalizePath(path)
        val existing = getChange(conversationId, repoFullName, branch, cleanPath)
        val key = bucketKey(conversationId, repoFullName, branch)
        if (existing?.changeType == GitHubChangeType.CREATE) {
            flowFor(key).update { list -> list.filterNot { it.path == cleanPath } }
            persistBucket(key)
            return existing.copy(changeType = GitHubChangeType.DELETE, newContent = "", additions = 0, deletions = 0)
        }
        val effectiveOriginal = existing?.originalContent ?: originalContent
        val effectiveBaseSha = existing?.baseSha ?: baseSha
        val diff = generateUnifiedDiff(effectiveOriginal, "", cleanPath)
            ?: "--- a/$cleanPath\n+++ b/$cleanPath\n(deleted)"
        val stats = parseDiffStats(diff)
        val change = GitHubStagedChange(
            path = cleanPath,
            changeType = GitHubChangeType.DELETE,
            originalContent = effectiveOriginal,
            newContent = "",
            baseSha = effectiveBaseSha,
            unifiedDiff = diff,
            additions = stats.additions,
            deletions = stats.deletions,
            stagedAtEpochMs = System.currentTimeMillis(),
        )
        upsert(key, change)
        persistBucket(key)
        return change
    }

    fun markConflicts(
        conversationId: String,
        repoFullName: String,
        branch: String,
        conflicts: List<GitHubFileConflict>,
    ) {
        if (conflicts.isEmpty()) return
        val byPath = conflicts.associateBy { normalizePath(it.path) }
        val key = bucketKey(conversationId, repoFullName, branch)
        flowFor(key).update { list ->
            list.map { change ->
                val conflict = byPath[change.path]
                if (conflict != null) {
                    change.copy(
                        conflictRemoteSha = conflict.remoteSha,
                        conflictMessage = conflict.message,
                    )
                } else {
                    change
                }
            }
        }
        persistBucket(key)
    }

    fun clearConflicts(conversationId: String, repoFullName: String, branch: String) {
        val key = bucketKey(conversationId, repoFullName, branch)
        flowFor(key).update { list ->
            list.map {
                if (it.conflictMessage != null || it.conflictRemoteSha != null) {
                    it.copy(conflictRemoteSha = null, conflictMessage = null)
                } else {
                    it
                }
            }
        }
        persistBucket(key)
    }

    fun discard(conversationId: String, repoFullName: String, branch: String, path: String) {
        val cleanPath = normalizePath(path)
        val key = bucketKey(conversationId, repoFullName, branch)
        flowFor(key).update { list ->
            list.filterNot { it.path == cleanPath }
        }
        persistBucket(key)
    }

    fun clear(conversationId: String, repoFullName: String, branch: String) {
        val key = bucketKey(conversationId, repoFullName, branch)
        flowFor(key).value = emptyList()
        persistBucket(key)
    }

    /**
     * Moves all staged local edits from [fromBranch] to [toBranch] so switching branches
     * preserves uncommitted work. Returns the number of staged files carried over.
     */
    fun carryOver(
        conversationId: String,
        repoFullName: String,
        fromBranch: String,
        toBranch: String,
    ): Int {
        if (fromBranch == toBranch) {
            return getChanges(conversationId, repoFullName, toBranch).size
        }
        val sourceKey = bucketKey(conversationId, repoFullName, fromBranch)
        val sourceFlow = flowFor(sourceKey)
        val sourceChanges = sourceFlow.value
        if (sourceChanges.isEmpty()) return 0
        val targetKey = bucketKey(conversationId, repoFullName, toBranch)
        val targetFlow = flowFor(targetKey)
        targetFlow.update { existing ->
            val sourcePaths = sourceChanges.mapTo(HashSet()) { it.path }
            (existing.filterNot { it.path in sourcePaths } + sourceChanges).sortedBy { it.path }
        }
        sourceFlow.value = emptyList()
        persistBucket(targetKey)
        persistBucket(sourceKey)
        return sourceChanges.size
    }

    fun totalStats(changes: List<GitHubStagedChange>): DiffStats = DiffStats(
        additions = changes.sumOf { it.additions },
        deletions = changes.sumOf { it.deletions },
    )

    fun formatCombinedDiff(changes: List<GitHubStagedChange>): String =
        changes.joinToString("\n\n") { change ->
            val tag = when (change.changeType) {
                GitHubChangeType.CREATE -> "[NEW] ${change.path}"
                GitHubChangeType.EDIT -> "[EDIT] ${change.path}"
                GitHubChangeType.DELETE -> "[DELETE] ${change.path}"
            }
            val conflictNote = change.conflictMessage?.let { " [CONFLICT: $it]" }.orEmpty()
            "=== $tag (+${change.additions}/-${change.deletions})$conflictNote ===\n${change.unifiedDiff}"
        }

    private fun upsert(key: String, change: GitHubStagedChange) {
        flowFor(key).update { current ->
            val filtered = current.filterNot { it.path == change.path }
            (filtered + change).sortedBy { it.path }
        }
    }

    private fun loadFromDisk() {
        val dir = persistenceDir ?: return
        synchronized(ioLock) {
            if (!dir.exists()) return
            dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty().forEach { file ->
                runCatching {
                    val bucket = stagingJson.decodeFromString(GitHubStagedBucket.serializer(), file.readText())
                    if (bucket.changes.isNotEmpty()) {
                        val key = bucketKey(bucket.conversationId, bucket.repoFullName, bucket.branch)
                        flowFor(key).value = bucket.changes.sortedBy { it.path }
                    }
                }
            }
        }
    }

    private fun persistBucket(key: String) {
        val dir = persistenceDir ?: return
        val meta = keyMeta[key] ?: return
        val changes = keyStates[key]?.value.orEmpty()
        synchronized(ioLock) {
            if (!dir.exists()) dir.mkdirs()
            val target = File(dir, "${sha256Hex(key)}.json")
            if (changes.isEmpty()) {
                if (target.exists()) target.delete()
                return
            }
            val bucket = GitHubStagedBucket(
                conversationId = meta.first,
                repoFullName = meta.second,
                branch = meta.third,
                changes = changes,
                updatedAtEpochMs = System.currentTimeMillis(),
            )
            val tmp = File(dir, "${target.name}.tmp")
            tmp.writeText(stagingJson.encodeToString(GitHubStagedBucket.serializer(), bucket))
            if (!tmp.renameTo(target)) {
                target.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }

    private fun buildNewFileDiff(path: String, content: String): String {
        val lines = content.lines()
        val body = lines.joinToString("\n") { "+$it" }
        return "--- /dev/null\n+++ b/$path\n@@ -0,0 +1,${lines.size} @@\n$body"
    }

    companion object {
        private val stagingJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        private fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }.take(32)
        }

        fun normalizePath(path: String): String {
            val cleaned = path.trim().replace('\\', '/').trimStart('/')
            require(cleaned.isNotEmpty()) { "File path cannot be empty" }
            require(!cleaned.split('/').any { it == ".." || it.isEmpty() || it == "." }) {
                "Invalid repository path: $path"
            }
            return cleaned
        }
    }
}
