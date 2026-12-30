package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.ui.DiffMetadata
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.metadataAs
import me.rerere.rikkahub.data.github.GitHubApiClient
import me.rerere.rikkahub.data.github.GitHubConfig
import me.rerere.rikkahub.data.github.GitHubStagingStore
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class GitHubAgentToolsTest {
    private val connectedConfig = GitHubConfig(
        accessToken = "ghp_testtoken1234567890",
        login = "aftab",
    )

    @Test
    fun `returns empty tool list when github is not connected`() {
        val tools = createGitHubAgentTools(
            gitHubConfig = GitHubConfig(),
            gitHubClient = GitHubApiClient(OkHttpClient()),
            stagingStore = GitHubStagingStore(),
            conversationId = Uuid.random(),
            repoFullName = "aftab/demo",
            branch = "ai-coder/fix",
            defaultBranch = "main",
        )
        assertTrue(tools.isEmpty())
    }

    @Test
    fun `commit pr and branch creation always require explicit user approval`() {
        val tools = createGitHubAgentTools(
            gitHubConfig = connectedConfig.copy(approvalMode = GitHubConfig.APPROVAL_MODE_ASK),
            gitHubClient = GitHubApiClient(OkHttpClient()),
            stagingStore = GitHubStagingStore(),
            conversationId = Uuid.random(),
            repoFullName = "aftab/demo",
            branch = "ai-coder/fix",
            defaultBranch = "main",
        ).associateBy { it.name }

        val empty = buildJsonObject {}
        assertTrue(tools.getValue("github_commit_and_push").needsApproval(empty))
        assertTrue(tools.getValue("github_create_pr").needsApproval(empty))
        assertTrue(tools.getValue("github_create_branch").needsApproval(empty))

        assertFalse(tools.getValue("github_repo_info").needsApproval(empty))
        assertFalse(tools.getValue("github_read_file").needsApproval(empty))
        assertFalse(tools.getValue("github_search_code").needsApproval(empty))
        assertFalse(tools.getValue("github_stage_edit").needsApproval(empty))
        assertFalse(tools.getValue("github_stage_new_file").needsApproval(empty))
        assertFalse(tools.getValue("github_preview_diff").needsApproval(empty))
        assertFalse(tools.getValue("github_list_workflow_runs").needsApproval(empty))
        assertFalse(tools.getValue("github_get_workflow_logs").needsApproval(empty))
    }

    @Test
    fun `stage new edit read and preview work locally without pushing`() = runBlocking {
        val store = GitHubStagingStore()
        val cid = Uuid.random()
        val tools = createGitHubAgentTools(
            gitHubConfig = connectedConfig,
            gitHubClient = GitHubApiClient(OkHttpClient()),
            stagingStore = store,
            conversationId = cid,
            repoFullName = "aftab/demo",
            branch = "ai-coder/feature",
            defaultBranch = "main",
        ).associateBy { it.name }

        val createOut = tools.getValue("github_stage_new_file").execute(
            buildJsonObject {
                put("path", "app/Sample.kt")
                put("content", "fun greet() = \"hello\"\n")
            }
        )
        assertNotNull(createOut.first().metadataAs<DiffMetadata>())

        val editOut = tools.getValue("github_stage_edit").execute(
            buildJsonObject {
                put("path", "app/Sample.kt")
                put("old_text", "\"hello\"")
                put("new_text", "\"world\"")
            }
        )
        val diffText = editOut.first().metadataAs<DiffMetadata>()?.diff
        assertNotNull(diffText)
        assertTrue(diffText!!.contains("+\"world\"") || diffText.contains("world"))

        val readOut = tools.getValue("github_read_file").execute(
            buildJsonObject { put("path", "app/Sample.kt") }
        )
        val readText = (readOut.first() as UIMessagePart.Text).text
        assertTrue(readText.contains("world"))
        assertTrue(readText.contains("staged"))

        val previewOut = tools.getValue("github_preview_diff").execute(buildJsonObject {})
        val previewText = (previewOut.first() as UIMessagePart.Text).text
        assertTrue(previewText.contains("app/Sample.kt"))
        assertEquals(1, store.getChanges(cid.toString(), "aftab/demo", "ai-coder/feature").size)
    }

    @Test
    fun `commit tool refuses direct commit to main`() = runBlocking {
        val store = GitHubStagingStore()
        val cid = Uuid.random()
        store.stageCreate(cid.toString(), "aftab/demo", "main", "a.txt", "hi\n")
        val tools = createGitHubAgentTools(
            gitHubConfig = connectedConfig,
            gitHubClient = GitHubApiClient(OkHttpClient()),
            stagingStore = store,
            conversationId = cid,
            repoFullName = "aftab/demo",
            branch = "main",
            defaultBranch = "main",
        ).associateBy { it.name }

        var threwSecurity = false
        try {
            tools.getValue("github_commit_and_push").execute(
                buildJsonObject { put("message", "Direct commit test") }
            )
        } catch (_: SecurityException) {
            threwSecurity = true
        }
        assertTrue("Direct commit to main must be blocked by SecurityException", threwSecurity)
    }
}
