package me.rerere.rikkahub.codespace

import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.github.GitHubRepoRef
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import org.json.JSONArray
import org.json.JSONObject
import org.koin.compose.koinInject
import java.io.File

private data class CodespaceRow(val name: String, val displayName: String, val state: String, val repo: String, val branch: String)
private data class CliAgentInfo(val id: String, val label: String, val installed: Boolean, val installCmd: String)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CodespacePanelPage() {
    val context = LocalContext.current
    val navController = LocalNavController.current
    val settingsStore: SettingsStore = koinInject()
    val bridgeManager: BridgeSessionManager = koinInject()
    val setupService: CodespaceSetupService = koinInject()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val bridgeState by bridgeManager.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    var codespaces by remember { mutableStateOf<List<CodespaceRow>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var setupPlan by remember { mutableStateOf<BridgeSetupPlan?>(null) }
    var manualUrl by remember(settings.agentV2Config.bridgeUrlOverride) {
        mutableStateOf(settings.agentV2Config.bridgeUrlOverride.ifBlank { settings.bridgeEndpoint.url })
    }
    var manualToken by remember { mutableStateOf("") }
    var agents by remember { mutableStateOf<List<CliAgentInfo>>(emptyList()) }
    var treePath by remember { mutableStateOf(".") }
    var treeEntries by remember { mutableStateOf<List<String>>(emptyList()) }
    var viewingFile by remember { mutableStateOf<String?>(null) }
    var viewingContent by remember { mutableStateOf("") }
    var viewingPage by remember { mutableIntStateOf(1) }
    var viewingTotalLines by remember { mutableIntStateOf(0) }
    var uptimeSeconds by remember { mutableIntStateOf(0) }

    LaunchedEffect(bridgeState.connected, bridgeState.connectedAtMs) {
        while (bridgeState.connected && bridgeState.connectedAtMs > 0L) {
            uptimeSeconds = ((System.currentTimeMillis() - bridgeState.connectedAtMs) / 1000L).toInt().coerceAtLeast(0)
            delay(1000L)
        }
    }

    val uploadLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            errorMsg = null
            var tempFile: File? = null
            try {
                val (file, safe) = withContext(Dispatchers.IO) {
                    var name = "upload.bin"
                    context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                        if (c.moveToFirst()) {
                            c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }
                                ?.let { name = c.getString(it) ?: name }
                        }
                    }
                    val safeName = name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_")
                        .ifBlank { "upload.bin" }
                    val out = File(context.cacheDir, "cs_up_${System.currentTimeMillis()}_$safeName")
                    val input = context.contentResolver.openInputStream(uri)
                        ?: error("Could not open selected file.")
                    val maxBytes = 200L * 1024L * 1024L
                    var total = 0L
                    input.use { src ->
                        out.outputStream().use { dst ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val n = src.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > maxBytes) {
                                    out.delete()
                                    error("File exceeds 200 MB upload limit.")
                                }
                                dst.write(buf, 0, n)
                            }
                        }
                    }
                    out to safeName
                }
                tempFile = file
                bridgeManager.uploadLocalFile(file, safe).fold(
                    onSuccess = { Toast.makeText(context, it.summary, Toast.LENGTH_LONG).show() },
                    onFailure = { errorMsg = it.message },
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMsg = e.message ?: "Upload failed."
            } finally {
                tempFile?.delete()
                busy = false
            }
        }
    }

    suspend fun refreshCodespaces() {
        if (!settings.gitHubConfig.isConnected) return
        busy = true
        errorMsg = null
        runCatching {
            val arr: JSONArray = bridgeManager.api().list()
            List(arr.length()) { i ->
                val obj = arr.getJSONObject(i)
                val repoObj = obj.optJSONObject("repository")
                val gitStatus = obj.optJSONObject("git_status")
                CodespaceRow(
                    name = obj.optString("name"),
                    displayName = obj.optString("display_name").ifBlank { obj.optString("name") },
                    state = obj.optString("state"),
                    repo = repoObj?.optString("full_name").orEmpty(),
                    branch = gitStatus?.optString("ref").orEmpty(),
                )
            }
        }.onSuccess { codespaces = it }.onFailure { errorMsg = it.message }
        busy = false
    }

    suspend fun refreshBridgeData() {
        val client = bridgeState.client ?: return
        runCatching {
            val resp = client.get("/api/agents")
            val arr = resp.optJSONArray("agents") ?: JSONArray()
            agents = List(arr.length()) { i ->
                val a = arr.getJSONObject(i)
                CliAgentInfo(
                    id = a.optString("agent"),
                    label = a.optString("label"),
                    installed = a.optBoolean("installed"),
                    installCmd = a.optString("install_cmd"),
                )
            }
        }
        runCatching {
            val tree = client.post("/api/fs/tree", JSONObject().put("path", treePath).put("max_depth", 2).put("max_entries", 120))
            val arr = tree.optJSONArray("entries") ?: JSONArray()
            treeEntries = List(arr.length()) { arr.optString(it) }
        }
    }

    suspend fun loadFilePage(path: String, page: Int) {
        val client = bridgeState.client ?: return
        val start = ((page - 1) * 200) + 1
        val end = start + 199
        runCatching {
            val res = client.post(
                "/api/fs/read_range",
                JSONObject().put("path", path).put("start_line", start).put("end_line", end),
            )
            viewingFile = path
            viewingPage = page
            viewingTotalLines = res.optInt("total_lines", 0)
            viewingContent = res.optString("content")
        }.onFailure { errorMsg = it.message }
    }

    LaunchedEffect(Unit) {
        refreshCodespaces()
        bridgeManager.getOrRestoreClient()
    }
    LaunchedEffect(bridgeState.connected) {
        if (bridgeState.connected) refreshBridgeData()
    }

    setupPlan?.let { plan ->
        AlertDialog(
            onDismissRequest = { setupPlan = null },
            title = { Text("Commit Bridge Setup?") },
            text = {
                Text(
                    plan.diffPreview,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val toCommit = plan
                        setupPlan = null
                        scope.launch {
                            busy = true
                            runCatching { setupService.commitPlan(settings.gitHubConfig, toCommit) }
                                .onSuccess { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
                                .onFailure { errorMsg = it.message }
                            busy = false
                        }
                    }
                ) { Text("Commit") }
            },
            dismissButton = { TextButton(onClick = { setupPlan = null }) { Text("Cancel") } },
        )
    }

    viewingFile?.let { filePath ->
        AlertDialog(
            onDismissRequest = { viewingFile = null },
            title = { Text("$filePath (p.$viewingPage)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        viewingContent.ifBlank { "(empty)" },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    )
                    Text("Total lines: $viewingTotalLines", style = MaterialTheme.typography.labelSmall)
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (viewingPage > 1) {
                        TextButton(onClick = { scope.launch { loadFilePage(filePath, viewingPage - 1) } }) { Text("Prev 200") }
                    }
                    if (viewingPage * 200 < viewingTotalLines) {
                        TextButton(onClick = { scope.launch { loadFilePage(filePath, viewingPage + 1) } }) { Text("Next 200") }
                    }
                    TextButton(onClick = { viewingFile = null }) { Text("Close") }
                }
            },
        )
    }

    val liveGlass = me.rerere.rikkahub.ui.theme.LocalLiveAnimeEnabled.current
    me.rerere.rikkahub.ui.theme.RuakScaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("Codespace Native Panel") },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                modifier = Modifier.statusBarsPadding(),
                windowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
                colors = if (liveGlass) TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    scrolledContainerColor = me.rerere.rikkahub.ui.theme.ruakGlassSurfaceColor(0.75f),
                ) else CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = padding + PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            errorMsg?.let { err ->
                item("err") {
                    androidx.compose.material3.Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            androidx.compose.foundation.text.selection.SelectionContainer(
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(err, style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(onClick = { errorMsg = null }) {
                                Text("Dismiss")
                            }
                        }
                    }
                }
            }

            item("bridge_status") {
                CardGroup(title = { Text("Bridge Connection") }) {
                    formItem {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AssistChip(
                                    onClick = {},
                                    label = { Text(if (bridgeState.connected) "Live" else "Disconnected") },
                                )
                                if (bridgeState.connected) {
                                    Text(
                                        "${uptimeSeconds / 60}m ${uptimeSeconds % 60}s · v${bridgeState.bridgeVersion}",
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                            }
                            if (bridgeState.status.isNotBlank()) {
                                Text(bridgeState.status, style = MaterialTheme.typography.bodySmall)
                            }
                            if (bridgeState.branch.isNotBlank()) {
                                Text(
                                    "Branch: ${bridgeState.branch} · Changed: ${bridgeState.changedFiles.size}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = bridgeState.connected,
                                    onClick = { navController.navigate(Screen.NativeTerminal("main", agentMode = false)) },
                                ) { Text("Native Terminal") }
                                FilledTonalButton(
                                    enabled = bridgeState.connected,
                                    onClick = { uploadLauncher.launch(arrayOf("*/*")) },
                                ) { Text("Upload File") }
                                OutlinedButton(
                                    enabled = !busy && settings.gitHubConfig.isConnected && settings.gitHubConfig.activeRepo.isNotBlank(),
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            val ref = GitHubRepoRef.parse(settings.gitHubConfig.activeRepo)
                                            val br = settings.gitHubConfig.activeBranch.ifBlank { settings.gitHubConfig.activeBaseBranch.ifBlank { "main" } }
                                            if (ref != null) {
                                                runCatching {
                                                    setupService.buildPlan(
                                                        settings.gitHubConfig,
                                                        ref,
                                                        br,
                                                        settings.gitHubConfig.activeBaseBranch.ifBlank { "main" },
                                                    )
                                                }.onSuccess { setupPlan = it }.onFailure { errorMsg = it.message }
                                            }
                                            busy = false
                                        }
                                    },
                                ) { Text("Set up bridge") }
                                if (bridgeState.connected) {
                                    TextButton(onClick = { bridgeManager.disconnect() }) { Text("Disconnect") }
                                }
                            }
                        }
                    }
                }
            }

            item("codespaces_list") {
                CardGroup(title = { Text("Codespaces") }) {
                    formItem {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Paired: ${settings.agentV2Config.pairedCodespaceName.ifBlank { "None" }}", style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { scope.launch { refreshCodespaces() } }, enabled = !busy) { Text("Refresh") }
                        }
                    }
                    if (busy && codespaces.isEmpty()) {
                        formItem { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
                    }
                    codespaces.forEach { cs ->
                        formItem {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(cs.displayName, style = MaterialTheme.typography.titleSmall)
                                        Text("${cs.repo} (${cs.branch.ifBlank { "default" }})", style = MaterialTheme.typography.bodySmall)
                                    }
                                    AssistChip(onClick = {}, label = { Text(cs.state) })
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (cs.state.equals("Available", ignoreCase = true)) {
                                        Button(
                                            enabled = !busy,
                                            onClick = {
                                                scope.launch {
                                                    busy = true
                                                    bridgeManager.connectPaired(cs.name, cs.repo, cs.branch)
                                                        .onFailure { errorMsg = it.message }
                                                    busy = false
                                                }
                                            },
                                        ) { Text("Connect") }
                                        OutlinedButton(
                                            enabled = !busy,
                                            onClick = {
                                                scope.launch {
                                                    busy = true
                                                    runCatching { bridgeManager.api().stop(cs.name) }
                                                        .onSuccess { refreshCodespaces() }
                                                        .onFailure { errorMsg = it.message }
                                                    busy = false
                                                }
                                            },
                                        ) { Text("Stop") }
                                    } else {
                                        Button(
                                            enabled = !busy,
                                            onClick = {
                                                scope.launch {
                                                    busy = true
                                                    runCatching { bridgeManager.api().start(cs.name) }
                                                        .onSuccess { refreshCodespaces() }
                                                        .onFailure { errorMsg = it.message }
                                                    busy = false
                                                }
                                            },
                                        ) { Text("Start") }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (bridgeState.connected && agents.isNotEmpty()) {
                item("cli_agents") {
                    CardGroup(title = { Text("CLI Agents (Native Terminal)") }) {
                        agents.forEach { a ->
                            formItem {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(a.label, style = MaterialTheme.typography.titleSmall)
                                        Text(if (a.installed) "Installed" else "Not installed", style = MaterialTheme.typography.bodySmall)
                                    }
                                    if (a.installed) {
                                        FilledTonalButton(
                                            onClick = {
                                                scope.launch {
                                                    val client = bridgeState.client ?: return@launch
                                                    runCatching {
                                                        val res = client.post("/api/agents/launch", JSONObject().put("agent", a.id))
                                                        val sess = res.optString("session").ifBlank { a.id }
                                                        navController.navigate(Screen.NativeTerminal(sess, agentMode = true))
                                                    }.onFailure { errorMsg = it.message }
                                                }
                                            }
                                        ) { Text("Launch") }
                                    } else if (a.installCmd.isNotBlank()) {
                                        OutlinedButton(
                                            onClick = {
                                                scope.launch {
                                                    val client = bridgeState.client ?: return@launch
                                                    runCatching {
                                                        val res = client.post(
                                                            "/api/agents/launch",
                                                            JSONObject()
                                                                .put("agent", "custom")
                                                                .put("session", "install-${a.id}")
                                                                .put("command", a.installCmd),
                                                        )
                                                        val sess = res.optString("session").ifBlank { "install-${a.id}" }
                                                        navController.navigate(Screen.NativeTerminal(sess, agentMode = false))
                                                    }.onFailure { errorMsg = it.message }
                                                }
                                            }
                                        ) { Text("Install") }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (bridgeState.connected) {
                item("file_explorer") {
                    CardGroup(title = { Text("File Explorer ($treePath)") }) {
                        formItem {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = treePath,
                                    onValueChange = { treePath = it },
                                    singleLine = true,
                                    label = { Text("Path") },
                                    modifier = Modifier.weight(1f),
                                )
                                Button(onClick = { scope.launch { refreshBridgeData() } }) { Text("Browse") }
                            }
                        }
                        treeEntries.take(60).forEach { entry ->
                            item(
                                onClick = {
                                    if (entry.endsWith('/')) {
                                        treePath = entry.trimEnd('/')
                                        scope.launch { refreshBridgeData() }
                                    } else {
                                        val cleanPath = entry.replace(Regex("""\s+\(\d+b\)$"""), "")
                                        scope.launch { loadFilePage(cleanPath, 1) }
                                    }
                                },
                                headlineContent = { Text(entry, fontFamily = FontFamily.Monospace, fontSize = 12.sp) },
                            )
                        }
                    }
                }
            }

            item("manual_pairing") {
                CardGroup(title = { Text("Manual Pairing & URL Override") }) {
                    formItem {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = manualUrl,
                                onValueChange = { manualUrl = it },
                                singleLine = true,
                                label = { Text("Bridge HTTPS URL") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = manualToken,
                                onValueChange = { manualToken = it },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                label = { Text("Bridge Token (stored encrypted)") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = !busy && manualUrl.isNotBlank() && manualToken.isNotBlank(),
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            bridgeManager.connectManual(manualUrl, manualToken)
                                                .onSuccess { manualToken = "" }
                                                .onFailure { errorMsg = it.message }
                                            busy = false
                                        }
                                    },
                                ) { Text("Pair") }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            settingsStore.update { s ->
                                                s.copy(agentV2Config = s.agentV2Config.copy(bridgeUrlOverride = manualUrl.trim()))
                                            }
                                            Toast.makeText(context, "Saved URL override", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                ) { Text("Save URL Override") }
                            }
                        }
                    }
                }
            }
        }
    }
}
