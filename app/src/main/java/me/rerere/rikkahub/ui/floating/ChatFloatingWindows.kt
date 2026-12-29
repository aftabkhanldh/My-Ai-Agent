package me.rerere.rikkahub.ui.floating

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.conversationIntent
import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import me.rerere.rikkahub.data.agent.AgentRunStore
import me.rerere.rikkahub.data.agent.AgentStatusResponder
import me.rerere.rikkahub.data.agent.SavedAgentRun
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.GenerationPhase
import me.rerere.rikkahub.data.model.generationPhase
import me.rerere.rikkahub.data.model.pendingToolCalls
import me.rerere.rikkahub.phoneuse.PhoneUseManager
import me.rerere.rikkahub.service.ChatError
import me.rerere.rikkahub.service.ChatFloatingTracker
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.service.InboxState
import me.rerere.rikkahub.ui.theme.RikkahubTheme
import me.rerere.ui.overlay.OverlayAnimation
import me.rerere.ui.overlay.OverlayDock
import me.rerere.ui.overlay.OverlayEdge
import me.rerere.ui.overlay.OverlayPlacement
import me.rerere.ui.overlay.OverlayWindow
import me.rerere.ui.overlay.canDrawOverlays
import me.rerere.ui.overlay.overlaySafeArea
import kotlin.uuid.Uuid

private const val TAG = "ChatFloatingWindows"
private val PANEL_TOP_OFFSET = 8.dp

private const val PREFS_NAME = "chat_floating_window"
private const val KEY_BUBBLE_EDGE = "bubble_edge"
private const val KEY_BUBBLE_BIAS = "bubble_bias"
private val DEFAULT_BUBBLE_DOCK = OverlayDock(OverlayEdge.Right, verticalBias = 0.4f)

/**
 * 把 [ChatFloatingTracker] 的结果显示成系统悬浮窗：收起时是贴边的小图标，展开是固定在顶部的面板。
 * 两个窗口共用这里汇总的一份 [FloatingChatUiState]。窗口只能在主线程操作，协程都跑在 AppScope 上。
 */
class ChatFloatingWindows(
    private val context: Application,
    private val appScope: AppScope,
    private val tracker: ChatFloatingTracker,
    private val phoneUseManager: PhoneUseManager,
    lazyChatService: Lazy<ChatService>,
    private val agentRunStore: AgentRunStore? = null,
) {
    private val chatService by lazyChatService
    private var bubble: OverlayWindow? = null
    private var panel: OverlayWindow? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private val localStatusAnswer = MutableStateFlow<String?>(null)
    private val micListening = MutableStateFlow(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    // 悬浮窗显示期间一直汇总，气泡和面板切换时直接拿到当前状态，不会先空一帧
    private val uiState: StateFlow<FloatingChatUiState?> = tracker.window
        .map { it?.conversationId }
        .distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) flowOf(null) else chatState(id) }
        .stateIn(appScope, SharingStarted.Eagerly, null)

    // 悬浮窗的 Context 不是 Activity，默认的 UriHandler 打开链接时缺少 NEW_TASK 会崩溃
    private val uriHandler = object : UriHandler {
        override fun openUri(uri: String) {
            val intent = Intent(Intent.ACTION_VIEW, uri.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "openUri: no activity for $uri", e)
            }
        }
    }

    init {
        appScope.launch {
            tracker.window.map { it?.expanded }.distinctUntilChanged().collect(::render)
        }
        appScope.launch {
            phoneUseManager.acting.collect(::yieldScreen)
        }
    }

    private fun yieldScreen(yielding: Boolean) {
        if (yielding) tracker.collapse()
        listOfNotNull(bubble, panel).forEach { window ->
            window.alpha = if (yielding) 0f else 1f
            window.touchable = !yielding
        }
    }

    private fun chatState(id: Uuid): Flow<FloatingChatUiState> {
        val error = combine(chatService.errors, chatService.getGenerationStartedAtFlow(id)) { errors, since ->
            since?.let { errors.lastOrNull { it.conversationId == id && it.timestamp >= since } }
        }
        val conversation = combine(chatService.getConversationFlow(id), chatService.getReplyMessageIdFlow(id), ::Pair)
        val runFlow: Flow<SavedAgentRun?> = agentRunStore?.observe(id.toString()) ?: flowOf(null)
        val baseFlow = combine(
            conversation,
            chatService.getGenerationJobStateFlow(id).map { it != null },
            chatService.getProcessingStatusFlow(id),
            chatService.getInboxFlow(id),
            error,
        ) { (conv, replyMessageId), generating, processingStatus, queue, err ->
            buildFloatingChatUiState(conv, replyMessageId, generating, processingStatus, queue, err, agentRun = null)
        }
        return combine(baseFlow, runFlow) { state, run ->
            state.copy(agentRun = run)
        }.flowOn(Dispatchers.Default)
    }

    private fun render(expanded: Boolean?) {
        if (expanded == null || !canDrawOverlays(context)) {
            stopSpeechRecognizer()
            localStatusAnswer.value = null
            bubble?.dispose()
            panel?.dispose()
            bubble = null
            panel = null
            return
        }
        val bubble = bubble ?: createBubble().also { bubble = it }
        if (expanded) {
            bubble.hide()
            (panel ?: createPanel().also { panel = it }).show()
        } else {
            stopSpeechRecognizer()
            panel?.hide()
            bubble.show()
        }
    }

    private fun answerStatusLocally(conversationId: Uuid, question: String) {
        val saved = agentRunStore?.get(conversationId.toString())
        localStatusAnswer.value = AgentStatusResponder.answerFromSavedRun(saved, question)
    }

    private fun toggleMicForStatusQuestion(conversationId: Uuid) {
        if (micListening.value) {
            stopSpeechRecognizer()
            return
        }
        val hasAudio = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasAudio) {
            localStatusAnswer.value = "Mic permission nahi hai. Text mein 'kahan tak pahuncha?' likhein ya Settings mein Microphone allow karein."
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            localStatusAnswer.value = "Is phone par speech recognizer available nahi hai. Type karke ya 'Status?' chip tap karke puchein."
            return
        }
        mainHandler.post {
            runCatching {
                stopSpeechRecognizer()
                val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
                speechRecognizer = recognizer
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        micListening.value = true
                    }

                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {
                        micListening.value = false
                    }

                    override fun onError(error: Int) {
                        micListening.value = false
                        stopSpeechRecognizer()
                        localStatusAnswer.value = "Awaaz samajh nahi aayi — phir se mic tap karein ya 'Status?' chip dabayein."
                    }

                    override fun onResults(results: Bundle?) {
                        micListening.value = false
                        val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                        stopSpeechRecognizer()
                        if (heard.isBlank()) {
                            answerStatusLocally(conversationId, "kahan tak pahuncha?")
                        } else if (AgentStatusResponder.isStatusQuestion(heard)) {
                            answerStatusLocally(conversationId, heard)
                        } else {
                            // Show current run status instantly; follow-up task text is answered safely without killing the run
                            answerStatusLocally(conversationId, heard)
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
                micListening.value = true
                recognizer.startListening(intent)
            }.onFailure {
                micListening.value = false
                stopSpeechRecognizer()
                localStatusAnswer.value = "Mic start nahi ho saka: ${it.message ?: "unknown error"}"
            }
        }
    }

    private fun stopSpeechRecognizer() {
        micListening.value = false
        mainHandler.post {
            runCatching {
                speechRecognizer?.stopListening()
                speechRecognizer?.destroy()
            }
            speechRecognizer = null
        }
    }

    private fun createBubble(): OverlayWindow = OverlayWindow(
        context = context,
        placement = OverlayPlacement.EdgeDocked(
            margin = 8.dp,
            initial = loadBubbleDock(),
            onDockChanged = ::saveBubbleDock,
        ),
        animation = OverlayAnimation.Scale,
    ) {
        WindowContent { state -> ChatFloatingBubble(state = state, onClick = tracker::expand) }
    }

    private fun createPanel(): OverlayWindow = OverlayWindow(
        context = context,
        placement = OverlayPlacement.Top(offset = PANEL_TOP_OFFSET),
        animation = OverlayAnimation.Fade,
        focusable = true,
        onBackPressed = {
            tracker.collapse()
            true
        },
    ) {
        WindowContent { state ->
            val conversationId = state.conversationId
            val statusAnswer by localStatusAnswer.collectAsStateWithLifecycle()
            val listening by micListening.collectAsStateWithLifecycle()
            ChatFloatingPanel(
                state = state,
                maxHeight = rememberPanelMaxHeight(),
                onCollapse = tracker::collapse,
                onDismiss = tracker::dismiss,
                onOpenConversation = { openConversation(conversationId) },
                onToolApproval = { toolCallId, approved ->
                    chatService.handleToolApproval(conversationId, toolCallId, approved)
                },
                onStop = { appScope.launch { chatService.stopGeneration(conversationId) } },
                onSend = { text ->
                    if (AgentStatusResponder.isStatusQuestion(text)) {
                        answerStatusLocally(conversationId, text)
                    } else {
                        chatService.sendMessage(conversationId, listOf(UIMessagePart.Text(text)))
                    }
                },
                onResumeQueue = { chatService.resumeInbox(conversationId) },
                localStatusAnswer = statusAnswer,
                micListening = listening,
                onAskStatusQuick = { answerStatusLocally(conversationId, "kahan tak pahuncha?") },
                onMicClick = { toggleMicForStatusQuestion(conversationId) },
                onClearStatusAnswer = { localStatusAnswer.value = null },
            )
        }
    }

    private fun loadBubbleDock(): OverlayDock {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val edge = prefs.getString(KEY_BUBBLE_EDGE, null)?.let { name -> OverlayEdge.entries.find { it.name == name } }
            ?: return DEFAULT_BUBBLE_DOCK
        return OverlayDock(edge, prefs.getFloat(KEY_BUBBLE_BIAS, DEFAULT_BUBBLE_DOCK.verticalBias))
    }

    private fun saveBubbleDock(dock: OverlayDock) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(KEY_BUBBLE_EDGE, dock.edge.name)
            putFloat(KEY_BUBBLE_BIAS, dock.verticalBias)
        }
    }

    @Composable
    private fun WindowContent(content: @Composable (FloatingChatUiState) -> Unit) {
        val state by uiState.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)
        val view = LocalView.current
        val generating = state?.generating == true
        DisposableEffect(view, generating) {
            view.keepScreenOn = generating
            onDispose { view.keepScreenOn = false }
        }
        RikkahubTheme {
            CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                state?.let { content(it) }
            }
        }
    }

    @Composable
    private fun rememberPanelMaxHeight(): Dp {
        val configuration = LocalConfiguration.current
        val density = LocalDensity.current
        return remember(configuration, density) {
            with(density) { overlaySafeArea(context).height().toDp() } - PANEL_TOP_OFFSET
        }
    }

    private fun openConversation(conversationId: Uuid) {
        context.startActivity(
            conversationIntent(context, conversationId.toString()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

/** [replyMessageId] 是本轮正在写的助手消息，这一轮还没有输出时为空 */
internal fun buildFloatingChatUiState(
    conversation: Conversation,
    replyMessageId: Uuid?,
    generating: Boolean,
    processingStatus: String?,
    queue: InboxState,
    error: ChatError?,
    agentRun: SavedAgentRun? = null,
): FloatingChatUiState {
    val reply = replyMessageId?.let { id ->
        conversation.messageNodes.firstNotNullOfOrNull { node -> node.messages.firstOrNull { it.id == id } }
    }
    val text = reply?.parts?.filterIsInstance<UIMessagePart.Text>()?.lastOrNull()?.text?.trim().orEmpty()
    val reasoning = reply?.parts?.filterIsInstance<UIMessagePart.Reasoning>()?.lastOrNull()?.reasoning?.trim().orEmpty()
    return FloatingChatUiState(
        conversationId = conversation.id,
        title = conversation.title,
        generating = generating,
        processingStatus = processingStatus,
        phase = reply?.generationPhase() ?: GenerationPhase.Waiting,
        hasReply = reply != null,
        preview = text.ifEmpty { reasoning },
        previewIsReasoning = text.isEmpty(),
        pendingTools = conversation.pendingToolCalls,
        queuedCount = queue.items.size,
        queuePaused = queue.paused,
        error = error,
        agentRun = agentRun,
    )
}
