package me.rerere.rikkahub.data.ai.tools

import android.content.Context
import android.util.Log
import kotlinx.serialization.json.jsonObject
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.BuiltInTools
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.agentv2.InstinctStore
import me.rerere.rikkahub.data.ai.AgentSessionRuntime
import me.rerere.rikkahub.data.ai.mcp.McpManager
import me.rerere.rikkahub.data.ai.tools.local.LocalTools
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.db.dao.AgentStateDAO
import me.rerere.rikkahub.data.files.AttachmentStore
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.data.skills.SkillManager
import me.rerere.rikkahub.service.BackgroundShellManager
import me.rerere.workspace.WorkspaceShellStatus
import java.io.File
import kotlin.uuid.Uuid

private const val TAG = "ChatToolFactory"
private const val MAX_TOOL_OUTPUT_CHARS = 32 * 1024
private const val TOOL_OUTPUT_PREVIEW_CHARS = 4 * 1024

// 搜索结果的体积由用户设置的结果数决定，且结果列表 UI 与引用跳转都依赖完整的 JSON 结构，不参与截断
private val TOOLS_WITHOUT_OUTPUT_TRUNCATION = setOf("search_web")

private val GITHUB_WRITE_TOOLS = setOf(
    "github_create_tag",
    "github_create_branch",
    "github_delete_branch",
    "github_merge_branch",
    "github_create_pr",
    "github_merge_pr",
    "github_patch_file",
    "github_multi_edit",
    "github_batch_commit",
    "github_delete_file",
    "github_revert_commit",
    "github_upload_binary_or_zip",
    "github_stage_edit",
    "github_stage_new_file",
    "github_stage_delete",
    "github_stage_godot_workflow",
    "github_preview_diff",
    "github_commit_and_push",
    "github_create_issue",
    "github_comment_issue",
)

private val GITHUB_CI_TOOLS = setOf(
    "github_list_workflows",
    "github_list_workflow_runs",
    "github_get_workflow_run",
    "github_get_workflow_logs",
    "github_get_workflow_run_logs",
    "github_trigger_workflow",
    "github_cancel_workflow",
    "github_wait_workflow",
    "github_download_apk_artifact",
)

private val CODESPACE_TOOLS = setOf(
    "codespace_list",
    "codespace_control",
    "shell_exec",
    "run_terminal",
    "delegate_to_agent",
    "fs_tree",
    "fs_read_range",
    "fs_grep",
    "fs_patch_file",
    "fs_write_file",
    "terminal_read",
    "terminal_send",
)

private val ARCHIVE_TOOLS = setOf(
    "zip_inspect",
    "zip_extract",
    "codespace_upload_attachment",
)

private val DEVICE_TOOLS = setOf(
    "device_get_screen",
    "device_action",
)

private val CODESPACE_INTENT_REGEX = Regex(
    """\b(codespaces?|terminal|shell)\b""",
    RegexOption.IGNORE_CASE,
)

internal fun shouldUseExternalWebSearch(assistant: Assistant, model: Model): Boolean {
    return assistant.enableWebSearch && BuiltInTools.Search !in model.tools
}

class InvalidMcpServerNamesException(val names: List<String>) :
    IllegalStateException("Invalid MCP server names: ${names.joinToString(", ")}")

/** Creates the complete tool set for one generation run, including approval resumption. */
class ChatToolFactory(
    private val context: Context,
    private val memoryRepository: MemoryRepository,
    private val conversationRepository: ConversationRepository,
    private val localTools: LocalTools,
    private val mcpManager: McpManager,
    private val skillManager: SkillManager,
    private val workspaceRepository: WorkspaceRepository,
    private val backgroundShellManager: BackgroundShellManager,
    private val gitHubClient: me.rerere.rikkahub.data.github.GitHubApiClient,
    private val gitHubStagingStore: me.rerere.rikkahub.data.github.GitHubStagingStore,
    private val apiConnectorClient: me.rerere.rikkahub.data.connectors.ApiConnectorClient,
    private val agentStateDao: AgentStateDAO? = null,
    private val attachmentStore: AttachmentStore? = null,
    private val codespaceToolsProvider: (suspend (Settings, Uuid) -> List<Tool>)? = null,
    private val deviceToolsProvider: ((Uuid) -> List<Tool>)? = null,
    private val agentRunStore: me.rerere.rikkahub.data.agent.AgentRunStore? = null,
    private val okHttpClient: okhttp3.OkHttpClient? = null,
) {
    suspend fun createTools(
        settings: Settings,
        assistant: Assistant,
        model: Model,
        conversationId: Uuid,
        workspaceCwd: String? = null,
        githubRepo: String? = null,
        githubBranch: String? = null,
        githubBaseBranch: String? = null,
        githubAgentEnabled: Boolean = false,
        githubAutoCommit: Boolean = false,
        onSwitchGitHubBranch: (suspend (String) -> Unit)? = null,
        runtime: AgentSessionRuntime? = null,
        latestUserText: String = "",
        hasArchiveAttachment: Boolean = false,
        hasPairedCodespace: Boolean = false,
        fromOverlayScreen: Boolean = false,
        onAutoCheckpoint: (suspend (String) -> Unit)? = null,
    ): List<Tool> {
        val activeGroups = computeActiveGroups(
            runtime = runtime,
            latestUserText = latestUserText,
            hasArchiveAttachment = hasArchiveAttachment,
            hasPairedCodespace = hasPairedCodespace,
            fromOverlayScreen = fromOverlayScreen,
            githubAgentEnabled = githubAgentEnabled,
        )
        val workspaceTools =
            createWorkspaceToolsIfReady(assistant.workspaceId?.toString(), workspaceCwd, conversationId)
        val tools = buildList {
            if (agentStateDao != null) {
                addAll(createCoreV2Tools(conversationId, agentStateDao, runtime))
            }
            if (assistant.enableMemory) {
                addAll(buildMemoryTools(memoryRepository, assistant.memoryId))
            }
            if (shouldUseExternalWebSearch(assistant, model)) {
                addAll(createSearchTools(settings))
            }
            addAll(localTools.getTools(assistant.localTools))
            if (settings.gitHubConfig.accessToken.isNotBlank()) {
                add(createListReposTool(gitHubClient, settings.gitHubConfig))
            }
            if (githubAgentEnabled || hasPairedCodespace || workspaceTools.isNotEmpty()) {
                val store = InstinctStore(File(context.filesDir, "ruak/instincts.json"))
                add(createInstinctTool(store, githubRepo?.takeIf { it.isNotBlank() }))
            }
            add(createExportFileTool(context))
            okHttpClient?.let { client ->
                add(createGenerateImageTool(context, client))
                add(createFetchUrlTool(client))
            }
            if (assistant.enableRecentChatsReference) {
                addAll(createConversationTools(conversationRepository, assistant.id))
            }
            addAll(workspaceTools)
            if (githubAgentEnabled && !githubRepo.isNullOrBlank()) {
                addAll(
                    createGitHubAgentTools(
                        gitHubConfig = settings.gitHubConfig,
                        gitHubClient = gitHubClient,
                        stagingStore = gitHubStagingStore,
                        conversationId = conversationId,
                        repoFullName = githubRepo,
                        branch = githubBranch.orEmpty(),
                        defaultBranch = githubBaseBranch,
                        autoCommitFeatureBranches = githubAutoCommit,
                        onSwitchBranch = onSwitchGitHubBranch,
                        onAutoCheckpoint = onAutoCheckpoint,
                        agentRunStore = agentRunStore,
                        artifactDownloadDir = java.io.File(context.cacheDir, "artifacts"),
                        onApkDownloaded = { apkFile ->
                            val cid = conversationId.toString()
                            agentRunStore?.update(cid) { existing ->
                                (existing ?: me.rerere.rikkahub.data.agent.SavedAgentRun(conversationId = cid)).copy(
                                    downloadedApkPath = apkFile.absolutePath,
                                )
                            }
                        },
                    )
                )
                if (attachmentStore != null) {
                    addAll(
                        createGitHubV2ExtraTools(
                            gitHubConfig = settings.gitHubConfig,
                            gitHubClient = gitHubClient,
                            attachmentStore = attachmentStore,
                            defaultRepoFullName = githubRepo,
                            activeBranch = githubBranch.orEmpty(),
                            defaultBranch = githubBaseBranch,
                        )
                    )
                }
            }
            if (codespaceToolsProvider != null && ("codespace" in activeGroups || "archive" in activeGroups)) {
                addAll(codespaceToolsProvider.invoke(settings, conversationId))
            }
            if (deviceToolsProvider != null && "device" in activeGroups) {
                addAll(deviceToolsProvider.invoke(conversationId))
            }
            if (settings.apiConnectors.isNotEmpty()) {
                addAll(createApiConnectorTools(settings.apiConnectors, apiConnectorClient))
            }
            if (assistant.enabledSkills.isNotEmpty()) {
                addAll(
                    createSkillTools(
                        enabledSkills = assistant.enabledSkills,
                        allSkills = skillManager.listSkills(),
                    )
                )
            }

            val mcpTools = mcpManager.getAllAvailableTools(assistant)
            val invalidNames = mcpTools
                .map { it.second }
                .distinct()
                .filter { name -> name.isEmpty() || !name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' } }
            if (invalidNames.isNotEmpty()) {
                throw InvalidMcpServerNamesException(invalidNames)
            }
            mcpTools.forEach { (serverId, serverName, tool) ->
                add(
                    Tool(
                        name = "mcp__${serverName}__${tool.name}",
                        description = tool.description ?: "",
                        parameters = { tool.inputSchema },
                        needsApproval = { tool.needsApproval },
                        execute = { mcpManager.callTool(serverId, tool.name, it.jsonObject) },
                    )
                )
            }
        }.distinctBy { it.name }
        val filtered = (
            if (runtime != null) tools.filter { isToolEnabledForGroups(it.name, activeGroups) } else tools
            ).map { it.withAgentHooks() }
        // 过长的输出存成文件让模型用 shell 按需读取；没有 shell 时模型读不到文件，只能原样返回。
        // 文件放在本机, 只有本地 Rootfs 挂载了 /tool_outputs, 远程工作区同样读不到
        val canReadToolOutputs = workspaceTools.isNotEmpty() &&
            assistant.workspaceId?.let { workspaceRepository.getById(it.toString()) }?.capabilities()?.rootfs == true
        val wrappedTools = if (agentRunStore != null) {
            val cid = conversationId.toString()
            filtered.map { tool ->
                if (tool.name !in me.rerere.rikkahub.data.agent.AgentRunStore.IDEMPOTENT_SIDE_EFFECT_TOOLS) {
                    tool
                } else {
                    val originalExec = tool.execute
                    tool.copy(execute = { input ->
                        val result = originalExec(input)
                        val textOut = result.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
                        val looksLikeError = textOut.trimStart().startsWith("{\"error\"") ||
                            textOut.contains("Conflict detected", ignoreCase = true)
                        if (!looksLikeError) {
                            agentRunStore.recordSideEffectCompleted(
                                conversationId = cid,
                                toolCallId = "",
                                toolName = tool.name,
                                argsJson = input.toString(),
                                outputJson = textOut,
                            )
                        }
                        result
                    })
                }
            }
        } else {
            filtered
        }
        return if (canReadToolOutputs) wrappedTools.map(::withOutputTruncation) else wrappedTools
    }

    private fun computeActiveGroups(
        runtime: AgentSessionRuntime?,
        latestUserText: String,
        hasArchiveAttachment: Boolean,
        hasPairedCodespace: Boolean,
        fromOverlayScreen: Boolean,
        githubAgentEnabled: Boolean,
    ): Set<String> {
        val groups = linkedSetOf("core", "github_read")
        runtime?.loadedGroups?.let { groups.addAll(it) }
        // Without this, an unpaired user could never reach codespace_control to create the first Codespace.
        if (hasPairedCodespace || CODESPACE_INTENT_REGEX.containsMatchIn(latestUserText)) groups.add("codespace")
        if (hasArchiveAttachment) groups.add("archive")
        if (fromOverlayScreen) groups.add("device")
        // With the GitHub agent on, every GitHub tool is offered: guessing intent from English words
        // left Hindi/Hinglish requests without the write and CI tools. Approvals still apply.
        if (githubAgentEnabled) groups.addAll(listOf("github_write", "github_ci"))
        runtime?.loadedGroups?.addAll(groups)
        return groups
    }

    private fun isToolEnabledForGroups(toolName: String, activeGroups: Set<String>): Boolean = when {
        toolName in GITHUB_WRITE_TOOLS -> "github_write" in activeGroups
        toolName in GITHUB_CI_TOOLS -> "github_ci" in activeGroups
        toolName in CODESPACE_TOOLS -> "codespace" in activeGroups
        toolName in ARCHIVE_TOOLS -> "archive" in activeGroups
        toolName in DEVICE_TOOLS -> "device" in activeGroups
        else -> true
    }

    private fun withOutputTruncation(tool: Tool): Tool {
        if (tool.name in TOOLS_WITHOUT_OUTPUT_TRUNCATION) return tool
        val execute = tool.execute
        return tool.copy(execute = { truncateOutput(execute(it)) })
    }

    private fun truncateOutput(output: List<UIMessagePart>): List<UIMessagePart> {
        val textParts = output.filterIsInstance<UIMessagePart.Text>()
        val totalChars = textParts.sumOf { it.text.length }
        if (totalChars <= MAX_TOOL_OUTPUT_CHARS) return output

        val fileName = "${Uuid.random()}.txt"
        Log.i(TAG, "truncateOutput: saving $totalChars chars to $fileName")
        val fullText = textParts.joinToString("\n") { it.text }
        val outputDir = File(context.filesDir, FileFolders.TOOL_OUTPUTS).apply { mkdirs() }
        File(outputDir, fileName).writeText(fullText)

        return listOf(
            UIMessagePart.Text(
                buildString {
                    appendLine("[Tool output truncated: $totalChars characters total]")
                    appendLine("Full output saved to: /tool_outputs/$fileName")
                    appendLine("Use shell to read: `cat /tool_outputs/$fileName`")
                    appendLine("Use shell to search: `grep \"pattern\" /tool_outputs/$fileName`")
                    appendLine()
                    append(fullText.take(TOOL_OUTPUT_PREVIEW_CHARS))
                }
            )
        ) + output.filter { it !is UIMessagePart.Text }
    }

    private suspend fun createWorkspaceToolsIfReady(
        workspaceId: String?,
        cwd: String?,
        conversationId: Uuid,
    ): List<Tool> {
        if (workspaceId.isNullOrBlank()) return emptyList()
        val workspace = workspaceRepository.getById(workspaceId) ?: return emptyList()
        if (workspace.shellStatus != WorkspaceShellStatus.READY.name) {
            Log.d(
                TAG,
                "createWorkspaceToolsIfReady: skip workspace tools, workspace=$workspaceId, status=${workspace.shellStatus}"
            )
            return emptyList()
        }
        return createWorkspaceTools(workspaceId, workspaceRepository, cwd, conversationId, backgroundShellManager)
    }
}
