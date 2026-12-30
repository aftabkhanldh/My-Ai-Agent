package me.rerere.rikkahub.ui.pages.chat

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import me.rerere.rikkahub.ui.theme.RuakScaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.adaptive.currentWindowDpSize
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ui.components.RikkaConfirmDialog
import me.rerere.ui.toast.ToastType
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.Bug01
import me.rerere.hugeicons.stroke.CloudServer
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.GitFork
import me.rerere.hugeicons.stroke.Github
import me.rerere.hugeicons.stroke.LeftToRightListBullet
import me.rerere.hugeicons.stroke.Menu03
import me.rerere.hugeicons.stroke.MessageAdd01
import me.rerere.hugeicons.stroke.MoreVertical
import me.rerere.hugeicons.stroke.Share04
import me.rerere.hugeicons.stroke.Tick02
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.ChatScrollMode
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.datastore.getSelectedASRProvider
import me.rerere.rikkahub.data.github.CodespacesApiClient
import me.rerere.rikkahub.data.github.GitHubApiClient
import me.rerere.rikkahub.data.github.GitHubStagingStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.service.BackgroundShellStatus
import me.rerere.rikkahub.service.ChatError
import me.rerere.rikkahub.service.SessionActivity
import me.rerere.rikkahub.ui.components.ai.BackgroundTasksSheet
import me.rerere.rikkahub.ui.components.ai.ChatAttachmentPickerActions
import me.rerere.rikkahub.ui.components.ai.ChatInput
import me.rerere.rikkahub.ui.components.ai.ChatTopBarCapsule
import me.rerere.rikkahub.ui.components.ai.FilesPicker
import me.rerere.rikkahub.ui.components.ai.SearchMode
import me.rerere.rikkahub.ui.components.ai.completion.WorkspaceCompletionProvider
import me.rerere.rikkahub.ui.components.ai.rememberChatAttachmentPickerActions
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.context.Navigator
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.rikkahub.ui.hooks.EditStateContent
import me.rerere.rikkahub.ui.hooks.useEditState
import me.rerere.rikkahub.ui.pages.github.GitHubActionsSheet
import me.rerere.rikkahub.ui.pages.github.GitHubCodespaceQuickSheet
import me.rerere.rikkahub.ui.pages.github.GitHubDiffCommitSheet
import me.rerere.rikkahub.ui.pages.github.GitHubNewRepoSheet
import me.rerere.rikkahub.ui.pages.github.GitHubRepoBranchSheet
import me.rerere.rikkahub.ui.pages.home.isHomeTwoPane
import me.rerere.rikkahub.utils.base64Decode
import me.rerere.rikkahub.utils.navigateToChatPage
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import kotlin.uuid.Uuid

@Composable
fun ChatPage(id: Uuid, text: String?, files: List<Uri>, nodeId: Uuid? = null, assistantId: Uuid? = null) {
    val vm: ChatVM = koinViewModel(
        parameters = {
            parametersOf(id.toString(), assistantId?.toString())
        }
    )
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()

    val setting by vm.settings.collectAsStateWithLifecycle()
    val conversation by vm.conversation.collectAsStateWithLifecycle()
    val loadingJob by vm.conversationJob.collectAsStateWithLifecycle()
    val processingStatus by vm.processingStatus.collectAsStateWithLifecycle()
    val currentChatModel by vm.currentChatModel.collectAsStateWithLifecycle()
    val assistant by vm.assistant.collectAsStateWithLifecycle()
    val errors by vm.errors.collectAsStateWithLifecycle()

    // 新会话发出第一条消息前，跟随抽屉当前选中的文件夹（#2133）
    val drawerVm: ChatDrawerVM = koinViewModel(viewModelStoreOwner = LocalContext.current as ComponentActivity)
    val selectedFolderId by drawerVm.selectedFolderId.collectAsStateWithLifecycle()
    // IM 模式没有抽屉，新会话不归入任何文件夹
    val imMode = navController.isImMode
    LaunchedEffect(selectedFolderId, imMode) {
        vm.updateDraftFolder(if (imMode) null else selectedFolderId)
    }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val softwareKeyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    // Handle back press when drawer is open
    // IM 模式不显示抽屉：从打开的抽屉进设置再开启 IM 模式时，恢复出的抽屉状态仍是打开的，不能拦截返回
    BackHandler(enabled = !imMode && drawerState.isOpen) {
        scope.launch {
            drawerState.close()
        }
    }

    // Clear input focus so popup transitions cannot reopen the keyboard.
    LaunchedEffect(drawerState.isOpen) {
        if (drawerState.isOpen) {
            focusManager.clearFocus(force = true)
            softwareKeyboardController?.hide()
        }
    }

    val windowAdaptiveInfo = currentWindowDpSize()
    val isBigScreen =
        windowAdaptiveInfo.width > windowAdaptiveInfo.height && windowAdaptiveInfo.width >= 1100.dp

    // 进入大屏（永久抽屉）模式时重置抽屉状态为关闭，
    // 避免从横屏旋转回竖屏后，模态抽屉残留为打开状态且无法关闭（#1304）
    LaunchedEffect(isBigScreen) {
        if (isBigScreen && drawerState.isOpen) {
            drawerState.close()
        }
    }

    val startVoiceMode = rememberVoiceModeStarter(vm, setting)

    val inputState = vm.inputState

    // 处理传入的 files 和 text 参数，和草稿的先后由 VM 决定
    LaunchedEffect(files, text) {
        vm.applyIncomingContent(files, text?.base64Decode())
    }

    val chatListState = rememberLazyListState()
    LaunchedEffect(nodeId, conversation.messageNodes.size) {
        if (!vm.chatListInitialized && conversation.messageNodes.isNotEmpty()) {
            if (nodeId != null) {
                val index = conversation.messageNodes.indexOfFirst { it.id == nodeId }
                if (index >= 0) {
                    chatListState.scrollToItem(index)
                }
            } else {
                chatListState.requestScrollToItem(conversation.currentMessages.size + 5)
            }
            vm.chatListInitialized = true
        }
    }

    when {
        // IM 模式下聊天页是从 Home 推进来的二级页面，不带抽屉；宽屏时它在首页右侧，不需要返回按钮
        imMode -> {
            ChatPageContent(
                onStartVoiceMode = startVoiceMode,
                inputState = inputState,
                loadingJob = loadingJob,
                processingStatus = processingStatus,
                setting = setting,
                conversation = conversation,
                drawerState = drawerState,
                navController = navController,
                vm = vm,
                chatListState = chatListState,
                assistant = assistant,
                currentChatModel = currentChatModel,
                bigScreen = isHomeTwoPane(),
                imMode = true,
                errors = errors,
                onDismissError = { vm.dismissError(it) },
                onClearAllErrors = { vm.clearAllErrors() },
            )
        }

        isBigScreen -> {
            PermanentNavigationDrawer(
                drawerContent = {
                    ChatDrawerContent(
                        navController = navController,
                        current = conversation,
                        vm = vm,
                        settings = setting
                    )
                }
            ) {
                ChatPageContent(
                    onStartVoiceMode = startVoiceMode,
                    inputState = inputState,
                    loadingJob = loadingJob,
                    processingStatus = processingStatus,
                    setting = setting,
                    conversation = conversation,
                    drawerState = drawerState,
                    navController = navController,
                    vm = vm,
                    chatListState = chatListState,
                    assistant = assistant,
                    currentChatModel = currentChatModel,
                    bigScreen = true,
                    errors = errors,
                    onDismissError = { vm.dismissError(it) },
                    onClearAllErrors = { vm.clearAllErrors() },
                )
            }
        }

        else -> {
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ChatDrawerContent(
                        navController = navController,
                        current = conversation,
                        vm = vm,
                        settings = setting
                    )
                }
            ) {
                ChatPageContent(
                    onStartVoiceMode = startVoiceMode,
                    inputState = inputState,
                    loadingJob = loadingJob,
                    processingStatus = processingStatus,
                    setting = setting,
                    conversation = conversation,
                    drawerState = drawerState,
                    navController = navController,
                    vm = vm,
                    chatListState = chatListState,
                    assistant = assistant,
                    currentChatModel = currentChatModel,
                    bigScreen = false,
                    errors = errors,
                    onDismissError = { vm.dismissError(it) },
                    onClearAllErrors = { vm.clearAllErrors() },
                )
            }
            BackHandler(drawerState.isOpen) {
                scope.launch { drawerState.close() }
            }
        }
    }
}

@Composable
private fun ChatPageContent(
    onStartVoiceMode: () -> Unit,
    inputState: ChatInputState,
    loadingJob: Job?,
    processingStatus: String? = null,
    setting: Settings,
    bigScreen: Boolean,
    imMode: Boolean = false,
    conversation: Conversation,
    drawerState: DrawerState,
    navController: Navigator,
    vm: ChatVM,
    chatListState: LazyListState,
    assistant: Assistant,
    currentChatModel: Model?,
    errors: List<ChatError>,
    onDismissError: (Uuid) -> Unit,
    onClearAllErrors: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    val workspaceRepository: WorkspaceRepository = koinInject()
    val settingsStore: SettingsStore = koinInject()
    val gitHubClient: GitHubApiClient = koinInject()
    val codespacesClient: CodespacesApiClient = koinInject()
    val gitHubStagingStore: GitHubStagingStore = koinInject()
    val sessionActivity by vm.sessionActivity.collectAsStateWithLifecycle()

    val ghConfig = setting.gitHubConfig
    val hasChatRepo = !conversation.config?.githubRepo.isNullOrBlank()
    val githubRepo = if (hasChatRepo) {
        conversation.config?.githubRepo
    } else {
        ghConfig.activeRepo.takeIf { ghConfig.isConnected && it.isNotBlank() }
    }
    val githubBranch = if (hasChatRepo) {
        conversation.config?.githubBranch
    } else {
        ghConfig.activeBranch.takeIf { it.isNotBlank() }
    }
    val githubBaseBranch = if (hasChatRepo) {
        conversation.config?.githubBaseBranch ?: "main"
    } else {
        ghConfig.activeBaseBranch.ifBlank { "main" }
    }
    val githubAgentEnabled = if (hasChatRepo) {
        conversation.config?.githubAgentEnabled ?: false
    } else {
        ghConfig.isConnected && !githubRepo.isNullOrBlank()
    }
    val stagedChangesFlow = remember(conversation.id, githubRepo, githubBranch) {
        if (!githubRepo.isNullOrBlank() && !githubBranch.isNullOrBlank()) {
            gitHubStagingStore.observeChanges(conversation.id.toString(), githubRepo, githubBranch)
        } else {
            null
        }
    }
    val stagedChanges = stagedChangesFlow?.collectAsStateWithLifecycle()?.value.orEmpty()

    var showGitHubRepoSheet by remember { mutableStateOf(false) }
    var showGitHubDiffSheet by remember { mutableStateOf(false) }
    var showGitHubActionsSheet by remember { mutableStateOf(false) }
    var showGitHubCodespaceSheet by remember { mutableStateOf(false) }
    var showGitHubNewRepoSheet by remember { mutableStateOf(false) }

    var previewMode by rememberSaveable { mutableStateOf(false) }
    val selectionState = rememberChatSelectionState()
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val hazeState = rememberHazeState()
    var showFilesSheet by remember { mutableStateOf(false) }
    val attachmentPickerActions = rememberChatAttachmentPickerActions(
        inputState = inputState,
        setting = setting,
        onAttachmentAdded = { showFilesSheet = false },
    )
    val allowAudioVideoAttachments =
        currentChatModel?.findProvider(setting.providers) is ProviderSetting.Google

    val completionProviders = remember(assistant.workspaceId, conversation.workspaceCwd, workspaceRepository) {
        assistant.workspaceId?.let { workspaceId ->
            listOf(
                WorkspaceCompletionProvider(
                    workspaceId = workspaceId.toString(),
                    repository = workspaceRepository,
                    currentCwd = conversation.workspaceCwd,
                )
            )
        }.orEmpty()
    }

    // 列表滚到标题栏下面时才显示胶囊背景，空页面或在顶部时按钮直接浮在背景上
    // 概览页有自己的列表，切过去后跟着它判断
    val previewListState = rememberLazyListState()
    val chatScrollAnchor = remember(setting.displaySetting.chatScrollMode) {
        ChatScrollAnchorState(followReply = setting.displaySetting.chatScrollMode == ChatScrollMode.FOLLOW_REPLY)
    }
    val listScrolledUnderTopBar by remember(chatListState, previewListState) {
        derivedStateOf {
            if (previewMode) previewListState.canScrollBackward else chatListState.canScrollBackward
        }
    }

    TTSAutoPlay(vm = vm, setting = setting, conversation = conversation)

    BackHandler(previewMode) {
        previewMode = false
    }

    val v2RuntimeTop = remember(conversation.id, loadingJob) { vm.getAgentRuntime() }
    val v2ModelUiTop = v2RuntimeTop?.modelUiState?.collectAsStateWithLifecycle()?.value
    val liveAnimeOn = me.rerere.rikkahub.ui.theme.LocalLiveAnimeEnabled.current
    Surface(
        color = if (liveAnimeOn) Color.Transparent else MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize()
    ) {
        if (!liveAnimeOn) {
            AssistantBackground(setting = setting, modifier = Modifier.hazeSource(hazeState))
        }
        RuakScaffold(
            topBar = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    TopBar(
                        settings = setting,
                        assistant = assistant,
                        chatModel = currentChatModel,
                        conversation = conversation,
                        bigScreen = bigScreen,
                        drawerState = drawerState,
                        onBack = if (imMode && !bigScreen) navController::popBackStack else null,
                        hazeState = hazeState,
                        showCapsuleBackground = listScrolledUnderTopBar,
                        onNewChat = {
                            navigateToChatPage(navController)
                        },
                        onShowOverview = {
                            selectionState.selecting = false
                            previewMode = true
                        },
                        onExport = {
                            // 跟消息上的分享一样进入多选，默认全选，用户可以再挑
                            previewMode = false
                            selectionState.start(conversation.messageNodes.map { it.id })
                        },
                        onDelete = {
                            showDeleteConfirm = true
                        },
                        onUpdateTitle = {
                            vm.updateTitle(it)
                        },
                        githubRepo = githubRepo,
                        githubBranch = githubBranch,
                        stagedCount = stagedChanges.size,
                        onOpenGitHubRepo = { showGitHubRepoSheet = true },
                        onOpenGitHubDiff = { showGitHubDiffSheet = true },
                        onOpenGitHubActions = { showGitHubActionsSheet = true },
                        modelHeaderOverride = v2ModelUiTop?.takeIf { it.isFallback }?.headerText,
                    )
                    if (ghConfig.isConnected) {
                        ActiveRepoPillBar(
                            repoFullName = githubRepo,
                            branch = githubBranch,
                            stagedCount = stagedChanges.size,
                            autoCommitEnabled = ghConfig.autoCommitFeatureBranches,
                            onSelectRepo = { showGitHubRepoSheet = true },
                            onNewProject = { showGitHubNewRepoSheet = true },
                            onOpenCodespace = {
                                if (!githubRepo.isNullOrBlank()) showGitHubCodespaceSheet = true
                                else navController.navigate(Screen.Agents)
                            },
                            onOpenDiff = { showGitHubDiffSheet = true },
                            onOpenActions = { showGitHubActionsSheet = true },
                            onToggleAutoCommit = { enabled ->
                                scope.launch {
                                    settingsStore.update { current ->
                                        current.copy(
                                            gitHubConfig = current.gitHubConfig.copy(
                                                autoCommitFeatureBranches = enabled
                                            )
                                        )
                                    }
                                    toaster.show(
                                        if (enabled) "Auto-Commit ON for feature branches"
                                        else "Safe Diff mode ON (approval required)",
                                        type = ToastType.Info,
                                    )
                                }
                            },
                        )
                    }
                    // RUAK V2: Quick access pills (Agent access X/6, Codespace, Live) + honest fallback banner
                    val v2Context = androidx.compose.ui.platform.LocalContext.current
                    val (accessGranted, accessTotal) = remember(previewMode, loadingJob) {
                        me.rerere.rikkahub.permissions.accessSummary(v2Context)
                    }
                    val liveEngine by me.rerere.rikkahub.voice.VoiceAgentProvider.activeEngine.collectAsStateWithLifecycle()
                    var hideLiveHud by remember { mutableStateOf(false) }
                    LaunchedEffect(liveEngine) { if (liveEngine == null) hideLiveHud = false }

                    val v2PillColor = if (liveAnimeOn) {
                        me.rerere.rikkahub.ui.theme.ruakGlassSurfaceColor(0.65f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            onClick = { navController.navigate(Screen.PermissionsCenter) },
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                            color = v2PillColor,
                        ) {
                            Text(
                                text = "Agent access $accessGranted/$accessTotal",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                        Surface(
                            onClick = { navController.navigate(Screen.CodespacePanel) },
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                            color = v2PillColor,
                        ) {
                            Text(
                                text = "Codespace",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                        Surface(
                            onClick = {
                                hideLiveHud = false
                                runCatching {
                                    v2Context.startActivity(
                                        android.content.Intent(
                                            v2Context,
                                            me.rerere.rikkahub.voice.LiveTrampolineActivity::class.java,
                                        )
                                    )
                                }
                            },
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                            color = if (liveEngine != null) Color(0xFFE0A526).copy(alpha = 0.25f)
                            else v2PillColor,
                        ) {
                            Text(
                                text = if (liveEngine != null) "Live ON" else "Live",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (liveEngine != null) Color(0xFFE0A526) else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }

                    val activeLive = liveEngine
                    if (activeLive != null && !hideLiveHud) {
                        androidx.compose.ui.window.Dialog(
                            onDismissRequest = { hideLiveHud = true },
                            properties = androidx.compose.ui.window.DialogProperties(
                                usePlatformDefaultWidth = false,
                                decorFitsSystemWindows = false,
                            ),
                        ) {
                            me.rerere.rikkahub.voice.LiveHud(
                                engine = activeLive,
                                onSwitchToText = { hideLiveHud = true },
                                onEnd = {
                                    me.rerere.rikkahub.voice.LiveSessionService.end(v2Context)
                                    hideLiveHud = false
                                },
                            )
                        }
                    }

                    val v2Runtime = remember(conversation.id, loadingJob) { vm.getAgentRuntime() }
                    val v2ModelUi = v2Runtime?.modelUiState?.collectAsStateWithLifecycle()?.value
                    val v2Paused = v2Runtime?.pausedReason?.collectAsStateWithLifecycle()?.value
                    val v2CompactNotice = v2Runtime?.compactionNotice?.collectAsStateWithLifecycle()?.value
                    val v2CostUnknown = v2Runtime?.costUnknown?.collectAsStateWithLifecycle()?.value == true
                    val v2ErrorChip = v2Runtime?.errorChip?.collectAsStateWithLifecycle()?.value
                    val v2AskPrompt = v2Runtime?.pendingFallbackPrompt?.collectAsStateWithLifecycle()?.value

                    if (v2ModelUi?.isFallback == true) {
                        Surface(
                            color = Color(0xFFE0A526).copy(alpha = 0.18f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = v2ModelUi.headerText + if (v2CostUnknown) " · cost unknown" else "",
                                    color = Color(0xFFE0A526),
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { vm.stopGeneration() }) { Text("Stop", color = Color(0xFFFF6B6B)) }
                                TextButton(onClick = { navController.navigate(Screen.SettingModels) }) { Text("Switch model") }
                            }
                        }
                    }
                    if (v2Paused != null || v2CompactNotice != null || v2ErrorChip != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = v2Paused ?: v2ErrorChip ?: v2CompactNotice.orEmpty(),
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (v2Paused != null) {
                                    TextButton(onClick = { vm.continuePausedTurn() }) { Text("Continue (+8 steps)") }
                                }
                                TextButton(onClick = {
                                    vm.compactV2 { summary ->
                                        toaster.show(
                                            if (summary != null) "Context compacted" else "Nothing old to compact yet",
                                            type = ToastType.Info,
                                        )
                                    }
                                }) { Text("Compact") }
                            }
                        }
                    }
                    if (v2AskPrompt != null) {
                        AlertDialog(
                            onDismissRequest = { vm.respondFallbackPrompt(false) },
                            title = { Text("Switch to fallback model?") },
                            text = { Text("${v2AskPrompt.reason}. Switch to ${v2AskPrompt.candidateLabel} (tight caps: 6 steps / 50K tokens)?") },
                            confirmButton = {
                                TextButton(onClick = { vm.respondFallbackPrompt(true) }) { Text("Switch Model") }
                            },
                            dismissButton = {
                                TextButton(onClick = { vm.respondFallbackPrompt(false) }) { Text("Stop") }
                            },
                        )
                    }
                }
            },
            bottomBar = {
                val messageQueue by vm.messageQueue.collectAsStateWithLifecycle()
                val voiceState by vm.voiceSession.state.collectAsStateWithLifecycle()
                val backgroundTasks by vm.backgroundTasks.collectAsStateWithLifecycle()
                var showBackgroundTasks by remember { mutableStateOf(false) }
                val agentRunStore: me.rerere.rikkahub.data.agent.AgentRunStore = koinInject()
                val chatService: me.rerere.rikkahub.service.ChatService = koinInject()
                val usageRecordDao: me.rerere.rikkahub.data.db.dao.UsageRecordDAO = koinInject()
                val savedRun by agentRunStore.observe(conversation.id.toString()).collectAsStateWithLifecycle()
                var usageSnapshot by remember(conversation.id) {
                    mutableStateOf(me.rerere.rikkahub.data.usage.ConversationUsageSnapshot())
                }
                var showSwitchModelDialog by remember { mutableStateOf(false) }
                androidx.compose.runtime.LaunchedEffect(
                    conversation.id,
                    loadingJob,
                    setting.tokenBudgetPerConversation,
                    setting.costBudgetUsdPerConversation,
                ) {
                    val totals = runCatching {
                        usageRecordDao.getConversationTotals(conversation.id.toString())
                    }.getOrNull() ?: me.rerere.rikkahub.data.db.dao.UsageTotals()
                    usageSnapshot = me.rerere.rikkahub.data.usage.ConversationUsageSnapshot.fromTotals(
                        totals = totals,
                        tokenBudget = setting.tokenBudgetPerConversation,
                        costBudgetUsd = setting.costBudgetUsdPerConversation,
                    )
                }
                if (showBackgroundTasks) {
                    BackgroundTasksSheet(
                        tasks = backgroundTasks,
                        onStop = vm::stopBackgroundTask,
                        onDismiss = { showBackgroundTasks = false },
                    )
                }
                if (showSwitchModelDialog) {
                    val allModels = remember(setting.providers) {
                        setting.providers.filter { it.enabled }.flatMap { p -> p.models.map { m -> p.name to m } }
                    }
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { showSwitchModelDialog = false },
                        title = { Text("Switch Model & Fallback Order") },
                        text = {
                            Column(
                                modifier = Modifier.verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "Tap a model to switch now, or toggle Fallback to try it automatically on quota/429/timeout.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                allModels.forEach { (providerName, model) ->
                                    val fallbackIdx = setting.fallbackModelIds.indexOf(model.id)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                vm.setChatModel(model)
                                                showSwitchModelDialog = false
                                                toaster.show("Switched to ${model.displayName}", type = ToastType.Info)
                                            }
                                            .padding(vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(model.displayName, style = MaterialTheme.typography.bodyMedium)
                                            Text(providerName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        androidx.compose.material3.TextButton(
                                            onClick = {
                                                scope.launch {
                                                    settingsStore.update { cur ->
                                                        val next = cur.fallbackModelIds.toMutableList()
                                                        if (model.id in next) next.remove(model.id) else next.add(model.id)
                                                        cur.copy(fallbackModelIds = next)
                                                    }
                                                }
                                            }
                                        ) {
                                            Text(if (fallbackIdx >= 0) "Fallback #${fallbackIdx + 1}" else "+ Fallback")
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            androidx.compose.material3.TextButton(onClick = { showSwitchModelDialog = false }) {
                                Text("Done")
                            }
                        },
                    )
                }
                Column {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    val apkPath = savedRun?.downloadedApkPath
                    val apkFile = remember(apkPath) { apkPath?.let { java.io.File(it) }?.takeIf { it.exists() } }
                    me.rerere.rikkahub.ui.components.agent.AgentPlanAndArtifactBar(
                        planItems = savedRun?.planItems.orEmpty(),
                        downloadedApkName = apkFile?.name,
                        onInstallApk = {
                            if (apkFile != null) {
                                when (val res = me.rerere.rikkahub.data.github.ApkInstaller.launchInstall(context, apkFile)) {
                                    is me.rerere.rikkahub.data.github.ApkInstallLaunchResult.LaunchedInstaller ->
                                        toaster.show("Opening installer for ${apkFile.name}", type = ToastType.Info)
                                    is me.rerere.rikkahub.data.github.ApkInstallLaunchResult.NeedsInstallPermission ->
                                        toaster.show("Allow 'Install unknown apps', then tap Install again.", type = ToastType.Warning)
                                    is me.rerere.rikkahub.data.github.ApkInstallLaunchResult.Failed ->
                                        toaster.show(res.message, type = ToastType.Error)
                                }
                            }
                        },
                        onDismissApk = {
                            agentRunStore.update(conversation.id.toString()) { existing ->
                                (existing ?: me.rerere.rikkahub.data.agent.SavedAgentRun(conversationId = conversation.id.toString()))
                                    .copy(downloadedApkPath = null)
                            }
                        },
                    )
                    me.rerere.rikkahub.ui.components.agent.ConversationUsageBar(
                        snapshot = usageSnapshot,
                        onUpdateBudget = { tokenBudget, costBudgetUsd ->
                            scope.launch {
                                settingsStore.update { cur ->
                                    cur.copy(
                                        tokenBudgetPerConversation = tokenBudget,
                                        costBudgetUsdPerConversation = costBudgetUsd,
                                    )
                                }
                                toaster.show("Usage budget updated", type = ToastType.Success)
                            }
                        },
                    )
                    val recoverableRun = savedRun?.takeIf {
                        loadingJob == null && it.status in setOf(
                            me.rerere.rikkahub.data.agent.AgentRunStatus.PAUSED,
                            me.rerere.rikkahub.data.agent.AgentRunStatus.STOPPED,
                            me.rerere.rikkahub.data.agent.AgentRunStatus.FAILED,
                        )
                    }
                    if (recoverableRun != null) {
                        me.rerere.rikkahub.ui.components.agent.AgentRecoveryBanner(
                            run = recoverableRun,
                            onResume = { chatService.resumeAgentRun(conversation.id) },
                            onSwitchModel = { showSwitchModelDialog = true },
                            onDismiss = { agentRunStore.clear(conversation.id.toString()) },
                        )
                    }
                    if (loadingJob != null && me.rerere.rikkahub.ui.theme.LocalLiveAnimeEnabled.current) {
                        AgentHudStrip(
                            step = savedRun?.step ?: 1,
                            toolName = savedRun?.lastToolName ?: processingStatus ?: "Thinking…",
                            startedAtMs = savedRun?.startedAtEpochMs ?: 0L,
                        )
                    }
                    ChatInput(
                    onStartVoiceMode = onStartVoiceMode,
                    voiceState = voiceState,
                    onStopVoiceMode = vm.voiceSession::stop,
                    state = inputState,
                    messageQueue = messageQueue,
                    onRemoveQueuedMessage = vm::removeQueuedMessage,
                    onBeginEditQueuedMessage = vm::beginEditQueuedMessage,
                    onFinishEditQueuedMessage = vm::finishEditQueuedMessage,
                    onResumeMessageQueue = vm::resumeMessageQueue,
                    runningBackgroundTasks = backgroundTasks.count { it.status == BackgroundShellStatus.RUNNING },
                    onShowBackgroundTasks = { showBackgroundTasks = true },
                    loading = loadingJob != null,
                    settings = setting,
                    assistant = assistant,
                    chatModel = currentChatModel,
                    hazeState = hazeState,
                    completionProviders = completionProviders,
                    onCancelClick = {
                        vm.stopGeneration()
                    },
                    onSendClick = {
                        if (currentChatModel == null) {
                            toaster.show("请先选择模型", type = ToastType.Error)
                            return@ChatInput
                        }
                        if (inputState.isEditing()) {
                            vm.handleMessageEdit(
                                parts = inputState.getContents(),
                                messageId = inputState.editingMessage!!,
                            )
                        } else {
                            chatScrollAnchor.anchorNextUserMessage(conversation.messageNodes)
                            vm.handleMessageSend(inputState.getContents())
                        }
                        inputState.clearInput()
                    },
                    onLongSendClick = {
                        if (inputState.isEditing()) {
                            vm.handleMessageEdit(
                                parts = inputState.getContents(),
                                messageId = inputState.editingMessage!!,
                            )
                        } else {
                            chatScrollAnchor.anchorNextUserMessage(conversation.messageNodes)
                            vm.handleMessageSend(content = inputState.getContents(), answer = false)
                        }
                        inputState.clearInput()
                    },
                    onUpdateChatModel = vm::setChatModel,
                    onUpdateAssistant = vm::updateAssistant,
                    onMoreClick = {
                        showFilesSheet = true
                    },
                )
                }
            },
            containerColor = Color.Transparent,
        ) { innerPadding ->
            ChatList(
                innerPadding = innerPadding,
                conversation = conversation,
                state = chatListState,
                previewListState = previewListState,
                selectionState = selectionState,
                scrollAnchor = chatScrollAnchor,
                loading = loadingJob != null,
                compressing = sessionActivity == SessionActivity.Compressing,
                processingStatus = processingStatus,
                previewMode = previewMode,
                onPreviewModeChange = { previewMode = it },
                settings = setting,
                hazeState = hazeState,
                errors = errors,
                onDismissError = onDismissError,
                onClearAllErrors = onClearAllErrors,
                onRegenerate = {
                    chatScrollAnchor.anchorTurnOf(conversation.messageNodes, it.id)
                    vm.regenerateAtMessage(it)
                },
                onEdit = {
                    inputState.editingMessage = it.id
                    inputState.setContents(it.parts)
                },
                onForkMessage = {
                    scope.launch {
                        val fork = vm.forkMessage(message = it)
                        navigateToChatPage(navController, chatId = fork.id)
                    }
                },
                onDelete = {
                    if (loadingJob != null) {
                        vm.showDeleteBlockedWhileGeneratingError()
                    } else {
                        vm.deleteMessage(it)
                    }
                },
                onUpdateMessage = { newNode ->
                    vm.selectMessageNode(newNode.id, newNode.selectIndex)
                },
                onClickSuggestion = { suggestion ->
                    inputState.exitEditing()
                    inputState.setMessageText(suggestion)
                },
                onTranslate = { message, locale ->
                    vm.translateMessage(message, locale)
                },
                onClearTranslation = { message ->
                    vm.clearTranslationField(message.id)
                },
                onJumpToMessage = { index ->
                    previewMode = false
                    scope.launch {
                        chatListState.requestScrollToItem(index)
                    }
                },
                onToolApproval = { toolCallId, approved, reason ->
                    vm.handleToolApproval(toolCallId, approved, reason)
                },
                onToolAnswer = { toolCallId, answer ->
                    vm.handleToolAnswer(toolCallId, answer)
                },
                onToggleFavorite = { node ->
                    vm.toggleMessageFavorite(node)
                },
                onConversationSystemPromptChange = { newPrompt ->
                    vm.updateConversationSystemPrompt(newPrompt)
                },
            )
        }

        RikkaConfirmDialog(
            show = showDeleteConfirm,
            title = stringResource(R.string.confirm_delete),
            confirmText = stringResource(R.string.delete),
            dismissText = stringResource(R.string.cancel),
            onConfirm = {
                showDeleteConfirm = false
                scope.launch {
                    vm.deleteConversation(conversation).join()
                    // IM 模式删完回到会话列表，经典模式开一个新会话
                    if (imMode) navController.popBackStack() else navigateToChatPage(navController)
                }
            },
            onDismiss = { showDeleteConfirm = false },
            text = { Text(stringResource(R.string.chat_page_delete_conversation_confirm)) },
        )

        if (showFilesSheet) {
            ChatFilesPickerSheet(
                inputState = inputState,
                setting = setting,
                conversation = conversation,
                assistant = assistant,
                chatModel = currentChatModel,
                vm = vm,
                attachmentPickerActions = attachmentPickerActions,
                onStartVoiceMode = onStartVoiceMode,
                onDismiss = { showFilesSheet = false },
            )
        }

        if (showGitHubRepoSheet) {
            GitHubRepoBranchSheet(
                gitHubConfig = setting.gitHubConfig,
                gitHubClient = gitHubClient,
                currentRepo = githubRepo,
                currentBranch = githubBranch,
                currentBaseBranch = githubBaseBranch,
                currentAgentEnabled = githubAgentEnabled,
                onSelect = { repo, branch, baseBranch, agentEnabled ->
                    vm.updateGitHubTarget(repo, branch, baseBranch, agentEnabled)
                    scope.launch {
                        settingsStore.update { current ->
                            current.copy(
                                gitHubConfig = current.gitHubConfig.copy(
                                    activeRepo = repo.orEmpty(),
                                    activeBranch = branch.orEmpty(),
                                    activeBaseBranch = baseBranch?.ifBlank { "main" } ?: "main",
                                )
                            )
                        }
                    }
                },
                onOpenGitHubSettings = {
                    navController.navigate(Screen.SettingGitHub)
                },
                onCreateNewProject = {
                    showGitHubNewRepoSheet = true
                },
                onDismiss = { showGitHubRepoSheet = false },
            )
        }

        if (showGitHubNewRepoSheet) {
            GitHubNewRepoSheet(
                gitHubConfig = setting.gitHubConfig,
                gitHubClient = gitHubClient,
                onCreated = { created ->
                    vm.updateGitHubTarget(created.fullName, created.defaultBranch, created.defaultBranch, true)
                    scope.launch {
                        settingsStore.update { current ->
                            current.copy(
                                gitHubConfig = current.gitHubConfig.copy(
                                    activeRepo = created.fullName,
                                    activeBranch = created.defaultBranch,
                                    activeBaseBranch = created.defaultBranch,
                                )
                            )
                        }
                    }
                    showGitHubNewRepoSheet = false
                },
                onDismiss = { showGitHubNewRepoSheet = false },
            )
        }

        if (showGitHubCodespaceSheet && !githubRepo.isNullOrBlank()) {
            GitHubCodespaceQuickSheet(
                repoFullName = githubRepo,
                branch = githubBranch,
                gitHubConfig = setting.gitHubConfig,
                gitHubClient = gitHubClient,
                codespacesClient = codespacesClient,
                onOpenGitHubSettings = {
                    showGitHubCodespaceSheet = false
                    navController.navigate(Screen.SettingGitHub)
                },
                onDismiss = { showGitHubCodespaceSheet = false },
            )
        }

        if (showGitHubDiffSheet && !githubRepo.isNullOrBlank() && !githubBranch.isNullOrBlank()) {
            GitHubDiffCommitSheet(
                conversationId = conversation.id.toString(),
                repoFullName = githubRepo,
                branch = githubBranch,
                baseBranch = githubBaseBranch,
                gitHubConfig = setting.gitHubConfig,
                gitHubClient = gitHubClient,
                stagingStore = gitHubStagingStore,
                onOpenRepoPicker = { showGitHubRepoSheet = true },
                onDismiss = { showGitHubDiffSheet = false },
            )
        }

        if (showGitHubActionsSheet && !githubRepo.isNullOrBlank()) {
            GitHubActionsSheet(
                repoFullName = githubRepo,
                branch = githubBranch,
                gitHubConfig = setting.gitHubConfig,
                gitHubClient = gitHubClient,
                onSendErrorToAgent = { prompt ->
                    val existing = inputState.textContent.text.toString()
                    val merged = if (existing.isBlank()) prompt else "$existing\n\n$prompt"
                    inputState.setMessageText(merged)
                },
                onDismiss = { showGitHubActionsSheet = false },
            )
        }
    }
}

@Composable
private fun ChatFilesPickerSheet(
    inputState: ChatInputState,
    setting: Settings,
    conversation: Conversation,
    assistant: Assistant,
    chatModel: Model?,
    vm: ChatVM,
    attachmentPickerActions: ChatAttachmentPickerActions,
    onStartVoiceMode: () -> Unit,
    onDismiss: () -> Unit,
) {
    val voiceState by vm.voiceSession.state.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var showCompressDialog by remember { mutableStateOf(false) }

    fun dismissAll() {
        showCompressDialog = false
        onDismiss()
    }

    val filesSheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    ModalBottomSheet(
        sheetState = filesSheetState,
        onDismissRequest = { dismissAll() },
    ) {
        FilesPicker(
            conversation = conversation,
            state = inputState,
            assistant = assistant,
            chatModel = chatModel,
            mcpManager = vm.mcpManager,
            onCompressContext = vm::handleCompressContext,
            onUpdateAssistant = vm::updateAssistant,
            onUpdateWorkspaceCwd = vm::updateWorkspaceCwd,
            onUpdateSearchMode = { mode ->
                vm.updateSearch(
                    enableWebSearch = mode == SearchMode.LOCAL,
                    builtInSearch = mode == SearchMode.BUILT_IN,
                )
            },
            onUpdateSearchService = { index ->
                vm.updateSettings { it.copy(searchServiceSelected = index) }
            },
            showCompressDialog = showCompressDialog,
            onShowCompressDialogChange = { showCompressDialog = it },
            onDismiss = { dismissAll() },
            onTakePic = attachmentPickerActions.onTakePicture,
            onPickImage = attachmentPickerActions.onPickImage,
            onPickVideo = attachmentPickerActions.onPickVideo,
            onPickAudio = attachmentPickerActions.onPickAudio,
            onPickFile = attachmentPickerActions.onPickFile,
            onSketch = attachmentPickerActions.onSketch,
            onStartVoiceMode = if (voiceState.phase == VoicePhase.Off) {
                {
                    dismissAll()
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    onStartVoiceMode()
                }
            } else null,
        )
    }
}

@Composable
private fun TopBar(
    settings: Settings,
    assistant: Assistant,
    chatModel: Model?,
    conversation: Conversation,
    drawerState: DrawerState,
    bigScreen: Boolean,
    onBack: (() -> Unit)?,
    hazeState: HazeState,
    showCapsuleBackground: Boolean,
    onNewChat: () -> Unit,
    onShowOverview: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onUpdateTitle: (String) -> Unit,
    githubRepo: String?,
    githubBranch: String?,
    stagedCount: Int,
    onOpenGitHubRepo: () -> Unit,
    onOpenGitHubDiff: () -> Unit,
    onOpenGitHubActions: () -> Unit,
    modelHeaderOverride: String? = null,
) {
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    val titleState = useEditState<String> {
        onUpdateTitle(it)
    }

    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        navigationIcon = {
            if (onBack != null) {
                ChatTopBarCapsule(
                    hazeState = hazeState,
                    displaySetting = settings.displaySetting,
                    showBackground = showCapsuleBackground,
                    modifier = Modifier.padding(start = 8.dp, end = 4.dp),
                ) {
                    IconButton(onClick = onBack) {
                        Icon(HugeIcons.ArrowLeft01, stringResource(R.string.back))
                    }
                }
            } else if (!bigScreen) {
                ChatTopBarCapsule(
                    hazeState = hazeState,
                    displaySetting = settings.displaySetting,
                    showBackground = showCapsuleBackground,
                    modifier = Modifier.padding(start = 8.dp, end = 4.dp),
                ) {
                    IconButton(
                        onClick = {
                            scope.launch { drawerState.open() }
                        }
                    ) {
                        Icon(HugeIcons.Menu03, stringResource(R.string.chat_page_open_conversation_list))
                    }
                }
            }
        },
        title = {
            val editTitleWarning = stringResource(R.string.chat_page_edit_title_warning)
            Surface(
                onClick = {
                    if (conversation.messageNodes.isNotEmpty()) {
                        titleState.open(conversation.title)
                    } else {
                        toaster.show(editTitleWarning, type = ToastType.Warning)
                    }
                },
                color = Color.Transparent,
            ) {
                Column {
                    val provider = chatModel?.findProvider(providers = settings.providers, checkOverwrite = false)
                    Text(
                        text = conversation.title.ifBlank { stringResource(R.string.chat_page_new_chat) },
                        maxLines = 1,
                        style = MaterialTheme.typography.bodyMedium,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (chatModel != null && provider != null) {
                        val chatTotals = remember(conversation.messageNodes, settings.providers) {
                            var tokens = 0L
                            var cost = 0.0
                            var pricedCount = 0
                            var totalUsageMsgs = 0
                            conversation.messageNodes.forEach { node ->
                                val msg = node.messages.getOrNull(node.selectIndex) ?: return@forEach
                                val usage = msg.usage ?: return@forEach
                                tokens += (usage.promptTokens + usage.completionTokens).toLong()
                                           val msgModel = settings.findModelById(msg.modelId)
                                val hint = msgModel?.findProvider(settings.providers)
                                    ?.let { me.rerere.ai.core.ModelCostCalculator.providerHint(it) }
                                val est = msgModel?.let {
                                    me.rerere.ai.core.ModelCostCalculator.estimate(usage, it, hint)
                                }
                                if (est != null) {
                                    cost += est.usd
                                    pricedCount += 1
                                }
                            }
                            Triple(tokens, cost, pricedCount to totalUsageMsgs)
                        }
                        val baseSubtitle = modelHeaderOverride
                            ?: "${assistant.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) }} / ${chatModel.displayName} (${provider.name})"
                        val repoSuffix = if (!githubRepo.isNullOrBlank()) {
                            " · $githubRepo@${githubBranch.orEmpty().ifBlank { "main" }}"
                        } else {
                            ""
                        }
                        val fullSubtitle = if (chatTotals.first > 0L) {
                            val tokText = formatCompactTokens(chatTotals.first)
                            val costText = if (chatTotals.third.first > 0) {
                                " · ${me.rerere.ai.core.ModelCostCalculator.formatUsd(chatTotals.second)}"
                            } else {
                                ""
                            }
                            "$baseSubtitle · $tokText tok$costText$repoSuffix"
                        } else {
                            "$baseSubtitle$repoSuffix"
                        }
                        Text(
                            text = fullSubtitle,
                            overflow = TextOverflow.Ellipsis,
                            maxLines = 1,
                            color = LocalContentColor.current.copy(0.65f),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 8.sp,
                            )
                        )
                    }
                }
            }
        },
        actions = {
            ChatTopBarCapsule(
                hazeState = hazeState,
                displaySetting = settings.displaySetting,
                showBackground = showCapsuleBackground,
                modifier = Modifier.padding(start = 4.dp, end = 8.dp),
            ) {
                if (stagedCount > 0) {
                    IconButton(onClick = onOpenGitHubDiff) {
                        Icon(
                            HugeIcons.GitFork,
                            contentDescription = "Diff preview ($stagedCount staged)",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                IconButton(
                    onClick = {
                        onNewChat()
                    }
                ) {
                    Icon(HugeIcons.MessageAdd01, stringResource(R.string.chat_page_new_conversation))
                }
                ChatPageMenu(
                    enabled = conversation.messageNodes.isNotEmpty(),
                    githubRepoAttached = !githubRepo.isNullOrBlank(),
                    stagedCount = stagedCount,
                    onOpenGitHubRepo = onOpenGitHubRepo,
                    onOpenGitHubDiff = onOpenGitHubDiff,
                    onOpenGitHubActions = onOpenGitHubActions,
                    onShowOverview = onShowOverview,
                    onExport = onExport,
                    onDelete = onDelete,
                )
            }
        },
    )
    titleState.EditStateContent { title, onUpdate ->
        AlertDialog(
            onDismissRequest = {
                titleState.dismiss()
            },
            title = {
                Text(stringResource(R.string.chat_page_edit_title))
            },
            text = {
                OutlinedTextField(
                    value = title,
                    onValueChange = onUpdate,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        titleState.confirm()
                    }
                ) {
                    Text(stringResource(R.string.chat_page_save))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        titleState.dismiss()
                    }
                ) {
                    Text(stringResource(R.string.chat_page_cancel))
                }
            }
        )
    }
}

// 顶栏右侧的会话菜单；空对话没有内容可概览、导出或删除，菜单项全部置灰
@Composable
private fun ChatPageMenu(
    enabled: Boolean,
    githubRepoAttached: Boolean,
    stagedCount: Int,
    onOpenGitHubRepo: () -> Unit,
    onOpenGitHubDiff: () -> Unit,
    onOpenGitHubActions: () -> Unit,
    onShowOverview: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    @Composable
    fun MenuItem(
        text: String,
        icon: ImageVector,
        index: Int,
        count: Int,
        itemEnabled: Boolean = enabled,
        destructive: Boolean = false,
        onClick: () -> Unit,
    ) {
        DropdownMenuItem(
            text = { Text(text) },
            onClick = {
                expanded = false
                onClick()
            },
            shape = MenuDefaults.itemShape(index = index, count = count).shape,
            leadingIcon = { Icon(icon, contentDescription = null) },
            enabled = itemEnabled,
            colors = if (destructive) {
                val errorColor = MaterialTheme.colorScheme.error
                MenuDefaults.itemColors(textColor = errorColor, leadingIconColor = errorColor)
            } else {
                MenuDefaults.itemColors()
            },
        )
    }

    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(HugeIcons.MoreVertical, stringResource(R.string.more_options))
        }
        DropdownMenuPopup(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(index = 0, count = 3)) {
                val ghCount = if (githubRepoAttached) 3 else 1
                MenuItem(
                    text = if (githubRepoAttached) "GitHub Repo & Branch" else "Connect GitHub Repo",
                    icon = HugeIcons.Github,
                    index = 0,
                    count = ghCount,
                    itemEnabled = true,
                    onClick = onOpenGitHubRepo,
                )
                if (githubRepoAttached) {
                    MenuItem(
                        text = if (stagedCount > 0) "Diff & Commit ($stagedCount)" else "Diff & Commit",
                        icon = HugeIcons.GitFork,
                        index = 1,
                        count = ghCount,
                        itemEnabled = true,
                        onClick = onOpenGitHubDiff,
                    )
                    MenuItem(
                        text = "GitHub Actions",
                        icon = HugeIcons.Bug01,
                        index = 2,
                        count = ghCount,
                        itemEnabled = true,
                        onClick = onOpenGitHubActions,
                    )
                }
            }
            Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(index = 1, count = 3)) {
                MenuItem(
                    text = stringResource(R.string.chat_page_conversation_map),
                    icon = HugeIcons.LeftToRightListBullet,
                    index = 0,
                    count = 2,
                    onClick = onShowOverview,
                )
                MenuItem(
                    text = stringResource(R.string.export_title),
                    icon = HugeIcons.Share04,
                    index = 1,
                    count = 2,
                    onClick = onExport,
                )
            }
            Spacer(Modifier.height(MenuDefaults.GroupSpacing))
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(index = 2, count = 3)) {
                MenuItem(
                    text = stringResource(R.string.delete),
                    icon = HugeIcons.Delete01,
                    index = 0,
                    count = 1,
                    destructive = true,
                    onClick = onDelete,
                )
            }
        }
    }
}

@Composable
private fun ActiveRepoPillBar(
    repoFullName: String?,
    branch: String?,
    stagedCount: Int,
    autoCommitEnabled: Boolean,
    onSelectRepo: () -> Unit,
    onNewProject: () -> Unit,
    onOpenCodespace: () -> Unit,
    onOpenDiff: () -> Unit,
    onOpenActions: () -> Unit,
    onToggleAutoCommit: (Boolean) -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val shortName = repoFullName?.substringAfter('/') ?: "Select repo"
    val branchText = branch?.takeIf { it.isNotBlank() } ?: "main"
    val label = if (!repoFullName.isNullOrBlank()) "$shortName ($branchText)" else "Select Active Repo"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Surface(
                onClick = { menuExpanded = true },
                color = if (!repoFullName.isNullOrBlank()) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                contentColor = if (!repoFullName.isNullOrBlank()) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                shape = RoundedCornerShape(50),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(HugeIcons.Github, contentDescription = null, modifier = Modifier.size(14.dp))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (stagedCount > 0) {
                        Surface(
                            color = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            shape = RoundedCornerShape(50),
                        ) {
                            Text(
                                text = "$stagedCount",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text("Switch Repo / Branch") },
                    leadingIcon = { Icon(HugeIcons.GitFork, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    onClick = {
                        menuExpanded = false
                        onSelectRepo()
                    },
                )
                DropdownMenuItem(
                    text = { Text("New Project Repo") },
                    leadingIcon = { Icon(HugeIcons.Add01, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    onClick = {
                        menuExpanded = false
                        onNewProject()
                    },
                )
                if (!repoFullName.isNullOrBlank()) {
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Open in Codespace") },
                        leadingIcon = { Icon(HugeIcons.CloudServer, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        onClick = {
                            menuExpanded = false
                            onOpenCodespace()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(if (stagedCount > 0) "Approve Diff & Commit ($stagedCount)" else "Diff & Commit") },
                        leadingIcon = { Icon(HugeIcons.GitFork, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        onClick = {
                            menuExpanded = false
                            onOpenDiff()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("GitHub Actions Runs") },
                        leadingIcon = { Icon(HugeIcons.Bug01, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        onClick = {
                            menuExpanded = false
                            onOpenActions()
                        },
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text(if (autoCommitEnabled) "Auto-Commit: ON (feature branches)" else "Auto-Commit: OFF (Safe Diff)") },
                        leadingIcon = {
                            if (autoCommitEnabled) {
                                Icon(HugeIcons.Tick02, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                        },
                        onClick = {
                            menuExpanded = false
                            onToggleAutoCommit(!autoCommitEnabled)
                        },
                    )
                }
            }
        }
        if (!repoFullName.isNullOrBlank()) {
            Surface(
                onClick = onOpenCodespace,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shape = RoundedCornerShape(50),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(HugeIcons.CloudServer, contentDescription = null, modifier = Modifier.size(14.dp))
                    Text(
                        text = "Codespace",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private fun formatCompactTokens(tokens: Long): String = when {
    tokens >= 1_000_000L -> "%.2fM".format(tokens / 1_000_000.0)
    tokens >= 1_000L -> "%.1fK".format(tokens / 1_000.0)
    else -> tokens.toString()
}

@Composable
private fun AgentHudStrip(
    step: Int,
    toolName: String,
    startedAtMs: Long,
) {
    val config = me.rerere.rikkahub.ui.theme.LocalLiveAnimeConfig.current
    val palette = me.rerere.rikkahub.ui.theme.LiveAnimePolicy.paletteFor(config.style)
    var nowMs by remember { androidx.compose.runtime.mutableLongStateOf(System.currentTimeMillis()) }
    val originMs = remember(startedAtMs) { if (startedAtMs > 0L) startedAtMs else System.currentTimeMillis() }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            kotlinx.coroutines.delay(1000L)
        }
    }
    val elapsedSec = ((nowMs - originMs) / 1000L).coerceAtLeast(0L)
    val timerText = "%02d:%02d".format(elapsedSec / 60L, elapsedSec % 60L)
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "hud_scan")
    val scanPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = androidx.compose.animation.core.tween(1600, easing = androidx.compose.animation.core.LinearEasing),
            repeatMode = androidx.compose.animation.core.RepeatMode.Restart,
        ),
        label = "hud_scan_phase",
    )
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .clip(shape)
            .background(me.rerere.rikkahub.ui.theme.ruakGlassSurfaceColor(0.68f))
            .border(1.dp, palette.primary.copy(alpha = 0.58f), shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(palette.primary),
            )
            Text(
                text = "STEP ${step.coerceAtLeast(1)}",
                color = palette.primary,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            )
            Text(
                text = toolName,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = timerText,
                color = palette.secondary,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            )
        }
        androidx.compose.foundation.Canvas(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(2.dp),
        ) {
            val barW = size.width * 0.28f
            val x = (size.width + barW) * scanPhase - barW
            val left = x.coerceAtLeast(0f)
            val width = (x + barW).coerceAtMost(size.width) - left
            if (width > 0f) {
                drawRect(
                    color = palette.primary,
                    topLeft = androidx.compose.ui.geometry.Offset(left, 0f),
                    size = androidx.compose.ui.geometry.Size(width, size.height),
                )
            }
        }
    }
}

