package me.rerere.rikkahub.agentv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Keeps the JSON schema file and the Kotlin loop guard in sync. */
class RegistryTest {
    private val registry by lazy {
        val candidates = listOfNotNull(
            System.getProperty("ruak.schemas")?.let { File(it) },
            File("src/main/assets/02_COMPLETE_TOOL_SCHEMAS.json"),
            File("app/src/main/assets/02_COMPLETE_TOOL_SCHEMAS.json"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not find 02_COMPLETE_TOOL_SCHEMAS.json in ${candidates.map { it.path }}")
        ToolRegistryLoader.load(file.readText())
    }

    @Test fun everyToolEffectMatchesTheLoopGuard() {
        for ((name, tool) in registry) {
            val args = if (name == "shell_exec") mapOf<String, Any?>("cmd" to "make") else emptyMap()
            assertEquals(name, tool.effect.uppercase(), LoopGuard.effectOf(name, args).name)
        }
    }

    @Test fun requestedToolsAreAllRegistered() {
        val wanted = ("github_get_repo_tree github_list_tags github_create_tag github_list_branches github_create_branch " +
            "github_delete_branch github_merge_branch github_create_pr github_merge_pr github_read_file_range " +
            "github_patch_file github_batch_commit github_delete_file github_search_code github_list_commits " +
            "github_get_commit_diff github_list_workflows github_trigger_workflow github_get_workflow_run_logs " +
            "github_upload_binary_or_zip shell_exec fs_read_range fs_patch_file fs_write_file fs_grep fs_tree " +
            "zip_inspect zip_extract task_plan_update scratchpad_save scratchpad_read").split(" ")
        assertEquals(emptyList<String>(), wanted.filter { it !in registry })
    }

    @Test fun realSchemaRepairsTheOriginalPlanError() {
        val outcome = ToolArgsRepair.repair(registry.getValue("task_plan_update").spec,
            """{"items": "[{\"title\":\"Fix save\",\"status\":\"Done\"}]"}""")
        assertTrue(outcome.toString(), outcome is ArgsOutcome.Ok)
    }

    @Test fun codespaceControlAcceptsAllActionsIncludingConnect() {
        val spec = registry.getValue("codespace_control").spec
        for (action in listOf("list", "status", "machines", "create", "start", "stop", "delete", "connect")) {
            val outcome = ToolArgsRepair.repair(spec, """{"action":"$action","name":"demo-cs","repo":"owner/repo"}""")
            assertTrue("$action failed: $outcome", outcome is ArgsOutcome.Ok)
        }
    }
}
