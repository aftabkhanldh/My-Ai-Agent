package me.rerere.rikkahub.codespace

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.rikkahub.agentv2.SgrParser
import me.rerere.rikkahub.agentv2.SgrStyle
import me.rerere.rikkahub.ui.context.LocalNavController
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.koin.compose.koinInject

data class TerminalState(
    val lines: List<String> = emptyList(),
    val connected: Boolean = false,
    val status: String = "Connecting...",
    val history: List<String>? = null,
    val ended: Boolean = false,
)

/** Reconnecting client for one tmux session. State lives on the server, so reconnecting is lossless. */
class TerminalSession(
    private val client: BridgeClient,
    private val name: String,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(TerminalState())
    val state = _state.asStateFlow()
    @Volatile private var socket: WebSocket? = null
    private var retry: Job? = null
    @Volatile private var attempts = 0
    @Volatile private var cols = 48
    @Volatile private var rows = 36
    @Volatile private var closed = true

    fun open(columns: Int, lines: Int) {
        cols = columns
        rows = lines
        closed = false
        connect()
    }

    private fun connect() {
        socket?.cancel()
        socket = client.terminal(name, cols, rows, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (webSocket !== socket) return
                attempts = 0
                _state.value = _state.value.copy(connected = true, status = "Live", ended = false)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (webSocket !== socket) return
                val message = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (message.optString("type")) {
                    "screen", "history" -> {
                        val array = message.optJSONArray("lines") ?: return
                        val lines = List(array.length()) { array.optString(it) }
                        _state.value = if (message.optString("type") == "screen") {
                            _state.value.copy(lines = lines)
                        } else {
                            _state.value.copy(history = lines)
                        }
                    }
                    "exit" -> {
                        closed = true
                        _state.value = _state.value.copy(ended = true, status = "Session ended")
                    }
                    "error" -> _state.value = _state.value.copy(status = message.optString("message"))
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost(webSocket, "Disconnected")
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (response?.code == 401) {
                    if (webSocket !== socket) return
                    closed = true
                    retry?.cancel()
                    _state.value = _state.value.copy(connected = false, status = "Token rejected — pair again")
                } else {
                    lost(webSocket, "Connection lost")
                }
            }
        })
    }

    private fun lost(which: WebSocket, why: String) {
        if (which !== socket || closed) return
        _state.value = _state.value.copy(connected = false, status = "$why. Reconnecting...")
        retry?.cancel()
        retry = scope.launch {
            delay(minOf(1000L shl minOf(attempts++, 5), 20_000L))
            if (!closed) connect()
        }
    }

    private fun send(json: JSONObject) = _state.value.connected && socket?.send(json.toString()) == true
    fun prompt(text: String) = send(JSONObject().put("type", "prompt").put("text", text))
    fun type(text: String) = send(JSONObject().put("type", "input").put("data", text))
    fun key(key: String) = send(JSONObject().put("type", "key").put("key", key))
    fun requestHistory() = send(JSONObject().put("type", "history").put("lines", 500))
    fun leaveHistory() { _state.value = _state.value.copy(history = null) }
    fun resize(columns: Int, lines: Int) {
        if (columns == cols && lines == rows) return
        cols = columns
        rows = lines
        send(JSONObject().put("type", "resize").put("cols", cols).put("rows", rows))
    }

    /** Call from ON_STOP / ON_START to stop radio usage in the background. */
    fun suspendSocket() {
        closed = true
        retry?.cancel()
        socket?.close(1000, "background")
        socket = null
    }

    fun resumeSocket() {
        if (closed && socket == null && !_state.value.ended) {
            closed = false
            connect()
        }
    }
}

private val PALETTE = longArrayOf(
    0xFF1C1C22, 0xFFE06C75, 0xFF98C379, 0xFFE5C07B, 0xFF61AFEF, 0xFFC678DD, 0xFF56B6C2, 0xFFABB2BF,
    0xFF5C6370, 0xFFFF7B86, 0xFFB5E08A, 0xFFFFD68A, 0xFF7CC4FF, 0xFFE294F5, 0xFF6FD6E3, 0xFFFFFFFF,
)

private fun ansiColor(value: Int?, fallback: Color): Color = when {
    value == null -> fallback
    value and 0x1000000 != 0 -> Color(0xFF000000 or (value and 0xFFFFFF).toLong())
    value < 16 -> Color(PALETTE[value])
    value < 232 -> {
        val n = value - 16
        fun ch(v: Int) = if (v == 0) 0 else 55 + v * 40
        Color(ch(n / 36), ch(n / 6 % 6), ch(n % 6))
    }
    else -> (8 + (value - 232) * 10).let { Color(it, it, it) }
}

private val FG = Color(0xFFD7D7DE)
private val BG = Color(0xFF0B0B0F)

private fun annotate(line: String, carry: SgrStyle): Pair<AnnotatedString, SgrStyle> {
    val (spans, next) = SgrParser.parseLine(line, carry)
    val text = buildAnnotatedString {
        for (span in spans) {
            val s = span.style
            var fg = ansiColor(s.fg, FG)
            var bg = ansiColor(s.bg, BG)
            if (s.inverse) fg = bg.also { bg = fg }
            withStyle(
                SpanStyle(
                    color = if (s.dim) fg.copy(alpha = 0.6f) else fg,
                    background = if (bg == BG) Color.Transparent else bg,
                    fontWeight = if (s.bold) FontWeight.Bold else null,
                    textDecoration = if (s.underline) TextDecoration.Underline else null,
                )
            ) { append(span.text) }
        }
    }
    return text to next
}

private val SHORTCUTS = listOf(
    "Esc" to "Escape",
    "Tab" to "Tab",
    "S-Tab" to "BTab",
    "\u2191" to "Up",
    "\u2193" to "Down",
    "\u2190" to "Left",
    "\u2192" to "Right",
    "^C" to "C-c",
    "^D" to "C-d",
    "^L" to "C-l",
    "PgUp" to "PageUp",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NativeTerminalPage(
    sessionName: String = "main",
    agentMode: Boolean = false,
) {
    val navController = LocalNavController.current
    val bridgeManager: BridgeSessionManager = koinInject()
    val bridgeState by bridgeManager.state.collectAsState()
    val scope = rememberCoroutineScope()

    val liveGlass = me.rerere.rikkahub.ui.theme.LocalLiveAnimeEnabled.current
    me.rerere.rikkahub.ui.theme.RuakScaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (agentMode) "Agent · $sessionName" else "Terminal · $sessionName") },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(HugeIcons.ArrowLeft01, contentDescription = "Back")
                    }
                },
                modifier = Modifier.statusBarsPadding(),
                windowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
                colors = if (liveGlass) androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = me.rerere.rikkahub.ui.theme.ruakGlassSurfaceColor(0.8f),
                ) else androidx.compose.material3.TopAppBarDefaults.topAppBarColors(),
            )
        },
        containerColor = Color(0xFF0B0B0F),
    ) { padding ->
        val client = bridgeState.client
        if (client == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        bridgeState.status.ifBlank { "No active Codespace bridge connection." },
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Row {
                        Button(onClick = { scope.launch { bridgeManager.connectPaired() } }) {
                            Text("Reconnect")
                        }
                        Spacer(Modifier.width(12.dp))
                        TextButton(onClick = { navController.popBackStack() }) {
                            Text("Back to Panel")
                        }
                    }
                }
            }
        } else {
            val session = remember(client, sessionName) { TerminalSession(client, sessionName, scope) }
            NativeTerminalScreen(
                session = session,
                agentMode = agentMode,
                modifier = Modifier.padding(padding),
            )
        }
    }
}

/** Terminal and Agent view in one: [agentMode] adds the quick-reply chips. */
@Composable
fun NativeTerminalScreen(
    session: TerminalSession,
    agentMode: Boolean,
    onMic: ((onText: (String) -> Unit) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val state by session.state.collectAsState()
    var input by remember { mutableStateOf("") }
    var fontSize by remember { mutableFloatStateOf(11f) }
    var ctrl by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val owner = LocalLifecycleOwner.current

    // Drop the socket while the app is in the background; tmux keeps the session running.
    DisposableEffect(session, owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) session.suspendSocket()
            if (event == Lifecycle.Event.ON_START) session.resumeSocket()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    Column(modifier.fillMaxSize().background(BG).imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                state.status,
                color = if (state.connected) Color(0xFF7BD88F) else Color(0xFFE0A526),
                fontSize = 12.sp,
                modifier = Modifier.weight(1f).padding(top = 12.dp),
            )
            TextButton(onClick = { fontSize = (fontSize - 1f).coerceAtLeast(8f) }) { Text("A-") }
            TextButton(onClick = { fontSize = (fontSize + 1f).coerceAtMost(18f) }) { Text("A+") }
            TextButton(onClick = { if (state.history == null) session.requestHistory() else session.leaveHistory() }) {
                Text(if (state.history == null) "Scrollback" else "Live")
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val density = LocalDensity.current
            val (cols, rows) = with(density) {
                val charWidth = fontSize.sp.toPx() * 0.6f
                val lineHeight = (fontSize * 1.25f).sp.toPx()
                ((constraints.maxWidth / charWidth).toInt()).coerceIn(20, 250) to
                    ((constraints.maxHeight / lineHeight).toInt()).coerceIn(10, 100)
            }
            // Debounce: the keyboard animation changes the height many times.
            LaunchedEffect(cols, rows) { delay(250); session.resize(cols, rows) }
            DisposableEffect(session) { session.open(cols, rows); onDispose { session.suspendSocket() } }

            val source = state.history ?: state.lines
            val rendered = remember(source) {
                var style = SgrStyle()
                source.map { line -> annotate(line, style).also { style = it.second }.first }
            }
            LaunchedEffect(rendered.size, state.history != null) {
                if (rendered.isNotEmpty()) list.scrollToItem(rendered.lastIndex)
            }
            LazyColumn(
                state = list,
                contentPadding = PaddingValues(horizontal = 4.dp),
                modifier = Modifier.fillMaxSize().horizontalScroll(rememberScrollState()),
            ) {
                itemsIndexed(rendered) { _, line ->
                    Text(
                        line,
                        fontFamily = FontFamily.Monospace,
                        fontSize = fontSize.sp,
                        lineHeight = (fontSize * 1.25f).sp,
                        softWrap = false,
                        maxLines = 1,
                    )
                }
            }
        }
        // Login flows print a URL: offer to open it (light page) or copy it.
        val link = remember(state.lines) { Regex("https://[^\\s\"'<>\\u001B]+").find(state.lines.joinToString(""))?.value }
        if (link != null) Row {
            TextButton(onClick = { runCatching { uriHandler.openUri(link) } }) { Text("Open link") }
            TextButton(onClick = { clipboard.setText(AnnotatedString(link)) }) { Text("Copy link") }
        }
        if (agentMode) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            listOf<Pair<String, () -> Unit>>(
                "y" to { session.type("y"); Unit },
                "n" to { session.type("n"); Unit },
                "1" to { session.type("1"); Unit },
                "2" to { session.type("2"); Unit },
                "Enter" to { session.key("Enter"); Unit },
                "Approve" to { session.key("Enter"); Unit },
                "Abort" to { session.key("Escape"); Unit },
                "Ctrl+C" to { session.key("C-c"); Unit },
            ).forEach { (label, action) -> TextButton(onClick = action, enabled = state.connected) { Text(label) } }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            TextButton(onClick = { ctrl = !ctrl }) { Text(if (ctrl) "[Ctrl]" else "Ctrl") }
            SHORTCUTS.forEach { (label, key) -> TextButton(onClick = { session.key(key) }, enabled = state.connected) { Text(label) } }
            TextButton(onClick = { clipboard.getText()?.text?.let { session.type(it) } }, enabled = state.connected) { Text("Paste") }
            TextButton(onClick = { session.key("C-l") }, enabled = state.connected) { Text("Clear") }
        }
        Row(Modifier.fillMaxWidth().padding(6.dp)) {
            OutlinedTextField(
                value = input,
                onValueChange = { value ->
                    // Ctrl latch: the next typed letter becomes a control key.
                    val added = value.removePrefix(input)
                    if (ctrl && added.length == 1 && added[0].lowercaseChar() in 'a'..'z') {
                        session.key("C-${added[0].lowercaseChar()}")
                        ctrl = false
                    } else {
                        input = value
                    }
                },
                modifier = Modifier.weight(1f),
                maxLines = 4,
                placeholder = { Text(if (agentMode) "Message the agent..." else "Command...") },
            )
            if (onMic != null) {
                TextButton(onClick = { onMic { spoken -> scope.launch { input = "$input $spoken".trim() } } }) {
                    Text("Mic")
                }
            }
            TextButton(
                onClick = {
                    val sent = if (input.isEmpty()) session.key("Enter") else session.prompt(input)
                    if (sent) input = "" // keep the text if the socket was down
                },
                enabled = state.connected,
            ) { Text("Send") }
        }
    }
}
