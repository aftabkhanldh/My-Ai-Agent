package me.rerere.rikkahub.data.agent

import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.utils.BackgroundPermissionHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase4BackgroundTest {
    @Test
    fun `formatElapsed formats seconds minutes and hours cleanly`() {
        assertEquals("0s", AgentStatusResponder.formatElapsed(0L, 10_000L))
        assertEquals("0s", AgentStatusResponder.formatElapsed(10_000L, 9_000L))
        assertEquals("45s", AgentStatusResponder.formatElapsed(1_000L, 46_000L))
        assertEquals("2m 05s", AgentStatusResponder.formatElapsed(1_000L, 126_000L))
        assertEquals("1h 04m", AgentStatusResponder.formatElapsed(1_000L, 3_841_000L))
    }

    @Test
    fun `formatNotificationSummary includes repo branch step tool and elapsed time`() {
        val run = SavedAgentRun(
            conversationId = "c1",
            status = AgentRunStatus.RUNNING,
            step = 4,
            repoFullName = "aftabkhanldh/AR11",
            branch = "ruak-agent/fix-jump",
            lastToolName = "github_stage_edit",
            startedAtEpochMs = 1_000L,
        )
        val (title, body) = AgentStatusResponder.formatNotificationSummary(
            run = run,
            fallbackTitle = "RUAK AGENT",
            fallbackActivity = "Generating",
            nowEpochMs = 76_000L,
        )
        assertEquals("AR11 (ruak-agent/fix-jump)", title)
        assertEquals("Step 4 · github_stage_edit · 1m 15s", body)

        val (fallbackTitle, fallbackBody) = AgentStatusResponder.formatNotificationSummary(
            run = null,
            fallbackTitle = "RUAK AGENT",
            fallbackActivity = "Generating",
        )
        assertEquals("RUAK AGENT", fallbackTitle)
        assertEquals("Generating", fallbackBody)
    }

    @Test
    fun `isStatusQuestion detects hinglish and english status queries without intercepting coding prompts`() {
        assertTrue(AgentStatusResponder.isStatusQuestion("kahan tak pahuncha?"))
        assertTrue(AgentStatusResponder.isStatusQuestion("Status?"))
        assertTrue(AgentStatusResponder.isStatusQuestion("kitna hua bhai"))
        assertTrue(AgentStatusResponder.isStatusQuestion("where are you right now"))
        assertTrue(AgentStatusResponder.isStatusQuestion("kitne tokens use hue"))

        assertFalse(AgentStatusResponder.isStatusQuestion(""))
        assertFalse(AgentStatusResponder.isStatusQuestion("Fix the player jump velocity in Player.gd"))
        assertFalse(
            AgentStatusResponder.isStatusQuestion(
                "Please refactor the entire authentication module, update every unit test, commit to a feature branch, open a PR, and tell me the status after finishing everything."
            )
        )
    }

    @Test
    fun `answerFromSavedRun summarizes running awaiting failed and null states cleanly`() {
        val emptyAnswer = AgentStatusResponder.answerFromSavedRun(null, "kahan tak pahuncha?")
        assertTrue(emptyAnswer.contains("active ya saved agent run nahi mila"))

        val running = SavedAgentRun(
            conversationId = "c2",
            status = AgentRunStatus.RUNNING,
            step = 7,
            repoFullName = "aftabkhanldh/My-Ai-Agent",
            branch = "upgrade/p4",
            lastToolName = "github_multi_edit",
            planItems = listOf(
                AgentPlanItem("1", "Inspect files", "done"),
                AgentPlanItem("2", "Patch service", "in_progress"),
            ),
            recentActions = listOf("Read FGS", "Added wake lock"),
            totalTokensUsed = 4200L,
            wipBranch = "ruak-wip/c2",
            wipCommitSha = "abcdef1234567",
            startedAtEpochMs = 0L,
        )
        val runningText = AgentStatusResponder.answerFromSavedRun(running, "status", nowEpochMs = 65_000L)
        assertTrue(runningText.contains("RUNNING"))
        assertTrue(runningText.contains("My-Ai-Agent @ upgrade/p4"))
        assertTrue(runningText.contains("Step: 7"))
        assertTrue(runningText.contains("Tokens: 4200"))
        assertTrue(runningText.contains("1/2 done"))
        assertTrue(runningText.contains("Patch service"))
        assertTrue(runningText.contains("ruak-wip/c2 (abcdef1)"))

        val awaiting = running.copy(status = AgentRunStatus.AWAITING_APPROVAL, lastErrorMessage = "Confirm merge PR #7")
        assertTrue(AgentStatusResponder.answerFromSavedRun(awaiting).contains("approval"))

        val failed = running.copy(status = AgentRunStatus.FAILED, lastErrorTitle = "Rate limited", lastErrorMessage = "Retry after 30s")
        val failedText = AgentStatusResponder.answerFromSavedRun(failed)
        assertTrue(failedText.contains("Rate limited"))
        assertTrue(failedText.contains("Retry after 30s"))
    }

    @Test
    fun `miui detection recognizes xiaomi redmi and poco devices`() {
        assertTrue(BackgroundPermissionHelper.isMiuiOrXiaomiDevice(manufacturer = "Xiaomi", brand = "Redmi"))
        assertTrue(BackgroundPermissionHelper.isMiuiOrXiaomiDevice(manufacturer = "xiaomi", brand = "POCO"))
        assertFalse(BackgroundPermissionHelper.isMiuiOrXiaomiDevice(manufacturer = "Google", brand = "google"))
        assertFalse(BackgroundPermissionHelper.isMiuiOrXiaomiDevice(manufacturer = "Samsung", brand = "samsung"))
    }

    @Test
    fun `phone use accessibility stays disabled by default on new assistants`() {
        val assistant = Assistant()
        assertFalse(assistant.localTools.contains(LocalToolOption.PhoneUse))
    }
}
