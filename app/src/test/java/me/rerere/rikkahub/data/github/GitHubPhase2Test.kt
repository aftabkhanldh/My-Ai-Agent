package me.rerere.rikkahub.data.github

import me.rerere.rikkahub.data.agent.AgentRunStatus
import me.rerere.rikkahub.data.agent.AgentRunStore
import me.rerere.rikkahub.data.agent.SavedAgentRun
import me.rerere.rikkahub.data.db.dao.UsageTotals
import me.rerere.rikkahub.data.usage.BudgetAlertLevel
import me.rerere.rikkahub.data.usage.ConversationUsageSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class GitHubPhase2Test {
    @Test
    fun `staging store persists edits across restart and marks conflicts`() {
        val dir = Files.createTempDirectory("ruak-staging-test").toFile()
        try {
            val store1 = GitHubStagingStore(persistenceDir = dir)
            store1.stageEdit(
                conversationId = "conv-1",
                repoFullName = "aftabkhanldh/AR11",
                branch = "ruak-agent/fix",
                path = "scripts/player.gd",
                originalContent = "var speed = 100\n",
                newContent = "var speed = 150\n",
                baseSha = "abc1234",
            )

            // Simulate process death by constructing a fresh instance pointing at the same dir
            val store2 = GitHubStagingStore(persistenceDir = dir)
            val restored = store2.getChange("conv-1", "aftabkhanldh/AR11", "ruak-agent/fix", "scripts/player.gd")
            assertNotNull(restored)
            assertEquals("abc1234", restored!!.baseSha)
            assertEquals("var speed = 150\n", restored.newContent)

            store2.markConflicts(
                "conv-1",
                "aftabkhanldh/AR11",
                "ruak-agent/fix",
                listOf(GitHubFileConflict("scripts/player.gd", "abc1234", "def5678", "Remote changed")),
            )
            val store3 = GitHubStagingStore(persistenceDir = dir)
            val conflicted = store3.getChange("conv-1", "aftabkhanldh/AR11", "ruak-agent/fix", "scripts/player.gd")
            assertEquals("def5678", conflicted!!.conflictRemoteSha)
            assertEquals("Remote changed", conflicted.conflictMessage)

            store3.clearConflicts("conv-1", "aftabkhanldh/AR11", "ruak-agent/fix")
            assertNull(store3.getChange("conv-1", "aftabkhanldh/AR11", "ruak-agent/fix", "scripts/player.gd")!!.conflictMessage)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `wip branch names are valid and never match protected branches`() {
        val wip = GitHubBranchGuard.wipBranchName("0950e2dc-9bd5-4801-afa3-aa887aa36b4e")
        assertTrue(wip.startsWith("ruak-wip/"))
        assertTrue(GitHubBranchGuard.checkCommitAllowed(wip, "main") is GitHubBranchGuard.CheckResult.Allowed)
        assertTrue(GitHubBranchGuard.checkCommitAllowed(wip, "master") is GitHubBranchGuard.CheckResult.Allowed)
    }

    @Test
    fun `agent run store recovers stale runs and enforces side-effect idempotency`() {
        val dir = Files.createTempDirectory("ruak-run-test").toFile()
        try {
            val store1 = AgentRunStore(persistenceDir = dir)
            store1.update("conv-42") {
                SavedAgentRun(
                    conversationId = "conv-42",
                    status = AgentRunStatus.RUNNING,
                    step = 4,
                    repoFullName = "aftabkhanldh/AR11",
                    branch = "ruak-agent/fix",
                )
            }
            store1.recordSideEffectCompleted(
                conversationId = "conv-42",
                toolCallId = "call-commit-1",
                toolName = "github_commit_and_push",
                argsJson = """{"message":"fix jump"}""",
                outputJson = """{"status":"committed","commit_sha":"deadbeef"}""",
            )
            store1.recordSideEffectCompleted(
                conversationId = "conv-42",
                toolCallId = "",
                toolName = "github_create_pr",
                argsJson = """{"title":"Fix jump"}""",
                outputJson = """{"number":7}""",
            )

            val store2 = AgentRunStore(persistenceDir = dir)
            store2.recoverStaleRunningRuns()
            val recovered = store2.get("conv-42")!!
            assertEquals(AgentRunStatus.PAUSED, recovered.status)
            assertEquals(4, recovered.step)

            // Same toolCallId or same args hash must hit cache
            assertNotNull(store2.findCompletedSideEffect("conv-42", "call-commit-1", "github_commit_and_push", """{"message":"other"}"""))
            assertNotNull(store2.findCompletedSideEffect("conv-42", "new-id", "github_commit_and_push", """{"message":"fix jump"}"""))
            // Blank IDs must NOT falsely match unrelated calls
            assertNull(store2.findCompletedSideEffect("conv-42", "", "github_create_pr", """{"title":"Different PR"}"""))
            assertNotNull(store2.findCompletedSideEffect("conv-42", "", "github_create_pr", """{"title":"Fix jump"}"""))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `usage meter triggers 80 90 and exceeded warnings without guessing quota`() {
        val base = UsageTotals(promptTokens = 600, completionTokens = 200, estimatedCostUsd = 0.8)
        assertEquals(BudgetAlertLevel.NONE, ConversationUsageSnapshot.fromTotals(base, 0L, 0.0).alertLevel)
        assertEquals(BudgetAlertLevel.WARN_80, ConversationUsageSnapshot.fromTotals(base, 1000L, 0.0).alertLevel)
        assertEquals(BudgetAlertLevel.WARN_90, ConversationUsageSnapshot.fromTotals(UsageTotals(900, 0), 1000L, 0.0).alertLevel)
        assertEquals(BudgetAlertLevel.EXCEEDED, ConversationUsageSnapshot.fromTotals(UsageTotals(1000, 50), 1000L, 0.0).alertLevel)
        assertEquals(BudgetAlertLevel.WARN_80, ConversationUsageSnapshot.fromTotals(base, 0L, 1.0).alertLevel)
    }
}
