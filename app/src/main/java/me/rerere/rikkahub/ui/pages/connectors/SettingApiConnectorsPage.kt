package me.rerere.rikkahub.ui.pages.connectors

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import me.rerere.rikkahub.ui.theme.RuakScaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import me.rerere.ai.provider.CustomHeader
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Connect
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.Play
import me.rerere.hugeicons.stroke.View
import me.rerere.hugeicons.stroke.ViewOff
import me.rerere.rikkahub.data.connectors.ApiAuthType
import me.rerere.rikkahub.data.connectors.ApiConnectorClient
import me.rerere.rikkahub.data.connectors.ApiConnectorConfig
import me.rerere.rikkahub.data.connectors.ApiConnectorResponse
import me.rerere.rikkahub.data.connectors.ApiHttpMethod
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import me.rerere.ui.toast.ToastType
import org.koin.compose.koinInject

@Composable
fun SettingApiConnectorsPage() {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val settingsStore: SettingsStore = koinInject()
    val connectorClient: ApiConnectorClient = koinInject()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val connectors = settings.apiConnectors
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current

    var editing by remember { mutableStateOf<ApiConnectorConfig?>(null) }

    RuakScaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("API Connectors") },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { editing = ApiConnectorConfig() },
            ) {
                Icon(HugeIcons.Add01, contentDescription = "Add API connector")
            }
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item("intro") {
                CardGroup(title = { Text("Third-Party REST Tools") }) {
                    item(
                        leadingContent = {
                            CardGroupIcon(
                                HugeIcons.Connect,
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        },
                        headlineContent = { Text("Expose any HTTP API as an AI Tool") },
                        supportingContent = {
                            Text(
                                "Secrets are encrypted with Android Keystore and stripped from backups. " +
                                    "Enable 'Require Approval' to review each call before execution."
                            )
                        },
                    )
                }
            }

            if (connectors.isEmpty()) {
                item("empty") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = MaterialTheme.shapes.extraLarge,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("No custom API connectors yet", style = MaterialTheme.typography.titleMediumEmphasized)
                            Text(
                                "Tap + to connect any REST API (Supabase, Notion, Linear, Slack webhooks, internal servers, etc.) with Bearer, Header API Key, or Basic auth.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FilledTonalButton(onClick = { editing = ApiConnectorConfig() }) {
                                Icon(HugeIcons.Add01, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text("  Add Connector")
                            }
                        }
                    }
                }
            } else {
                items(connectors, key = { it.id }) { connector ->
                    Surface(
                        onClick = { editing = connector },
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CardGroupIcon(
                                HugeIcons.Connect,
                                containerColor = if (connector.enabled) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                contentColor = if (connector.enabled) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    connector.name.ifBlank { "Unnamed Connector" },
                                    style = MaterialTheme.typography.titleMediumEmphasized,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${connector.method.name} ${connector.baseUrl}${connector.pathTemplate}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${connector.toolName} · Auth: ${connector.authType.name}" +
                                        if (connector.needsApproval) " · Approval required" else " · Auto-run",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = connector.enabled,
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        runCatching {
                                            settingsStore.update { cur ->
                                                cur.copy(
                                                    apiConnectors = cur.apiConnectors.map {
                                                        if (it.id == connector.id) it.copy(enabled = enabled) else it
                                                    }
                                                )
                                            }
                                        }.onFailure { err ->
                                            toaster.show(err.message ?: "Failed to update connector", type = ToastType.Error)
                                        }
                                    }
                                },
                            )
                            IconButton(onClick = { editing = connector }) {
                                Icon(HugeIcons.Edit01, contentDescription = "Edit")
                            }
                        }
                    }
                }
            }
        }
    }

    editing?.let { initial ->
        val isExisting = connectors.any { it.id == initial.id }
        ApiConnectorEditorSheet(
            initial = initial,
            isExisting = isExisting,
            client = connectorClient,
            onSave = { updated ->
                val duplicate = connectors.any { it.id != updated.id && it.toolName == updated.toolName }
                if (duplicate) {
                    toaster.show("Another connector already uses tool name '${updated.toolName}'", type = ToastType.Error)
                    return@ApiConnectorEditorSheet
                }
                scope.launch {
                    runCatching {
                        settingsStore.update { cur ->
                            val next = if (cur.apiConnectors.any { it.id == updated.id }) {
                                cur.apiConnectors.map { if (it.id == updated.id) updated else it }
                            } else {
                                cur.apiConnectors + updated
                            }
                            cur.copy(apiConnectors = next)
                        }
                    }.onSuccess {
                        toaster.show("Saved ${updated.name}", type = ToastType.Success)
                        editing = null
                    }.onFailure { err ->
                        toaster.show(err.message ?: "Failed to save connector", type = ToastType.Error)
                    }
                }
            },
            onDelete = if (isExisting) {
                {
                    scope.launch {
                        runCatching {
                            settingsStore.update { cur ->
                                cur.copy(apiConnectors = cur.apiConnectors.filterNot { it.id == initial.id })
                            }
                        }.onSuccess {
                            toaster.show("Deleted ${initial.name}", type = ToastType.Info)
                            editing = null
                        }.onFailure { err ->
                            toaster.show(err.message ?: "Failed to delete connector", type = ToastType.Error)
                        }
                    }
                }
            } else null,
            onDismiss = { editing = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ApiConnectorEditorSheet(
    initial: ApiConnectorConfig,
    isExisting: Boolean,
    client: ApiConnectorClient,
    onSave: (ApiConnectorConfig) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val json = remember { Json { ignoreUnknownKeys = true } }

    var name by remember { mutableStateOf(initial.name) }
    var description by remember { mutableStateOf(initial.description) }
    var baseUrl by remember { mutableStateOf(initial.baseUrl) }
    var pathTemplate by remember { mutableStateOf(initial.pathTemplate) }
    var method by remember { mutableStateOf(initial.method) }
    var authType by remember { mutableStateOf(initial.authType) }
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var authHeaderName by remember { mutableStateOf(initial.authHeaderName) }
    var basicUsername by remember { mutableStateOf(initial.basicUsername) }
    var password by remember { mutableStateOf(initial.password) }
    var schemaJson by remember { mutableStateOf(initial.parametersJsonSchema) }
    var timeoutInput by remember { mutableStateOf(initial.timeoutSeconds.toString()) }
    var customHeadersText by remember {
        mutableStateOf(initial.customHeaders.joinToString("\n") { "${it.name}: ${it.value}" })
    }
    var needsApproval by remember { mutableStateOf(initial.needsApproval) }
    var showSecret by remember { mutableStateOf(false) }

    var testArgsJson by remember { mutableStateOf("{}") }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<ApiConnectorResponse?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    fun parseCustomHeaders(): List<CustomHeader> = customHeadersText
        .lineSequence()
        .mapNotNull { line ->
            val idx = line.indexOf(':')
            if (idx <= 0) {
                null
            } else {
                val key = line.substring(0, idx).trim()
                val value = line.substring(idx + 1).trim()
                if (key.isEmpty()) null else CustomHeader(name = key, value = value)
            }
        }
        .toList()

    fun currentConfig() = initial.copy(
        name = name.trim(),
        description = description.trim(),
        baseUrl = baseUrl.trim(),
        pathTemplate = pathTemplate.trim(),
        method = method,
        authType = authType,
        apiKey = if (authType == ApiAuthType.BEARER || authType == ApiAuthType.API_KEY_HEADER) apiKey else "",
        authHeaderName = if (authType == ApiAuthType.API_KEY_HEADER) authHeaderName.trim().ifEmpty { "X-API-Key" } else "",
        basicUsername = if (authType == ApiAuthType.BASIC) basicUsername.trim() else "",
        password = if (authType == ApiAuthType.BASIC) password else "",
        customHeaders = parseCustomHeaders(),
        timeoutSeconds = timeoutInput.toIntOrNull()?.coerceIn(5, 120) ?: 30,
        parametersJsonSchema = schemaJson.trim().ifEmpty { ApiConnectorConfig.DEFAULT_SCHEMA },
        needsApproval = needsApproval,
    )

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                if (isExisting) "Edit API Connector" else "New API Connector",
                style = MaterialTheme.typography.titleLargeEmphasized,
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name (Tool: api__${ApiConnectorConfig.sanitizeToolSlug(name)})") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("Description (tells the AI when to call this)") },
                minLines = 2,
                maxLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            Text("HTTP Method", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ApiHttpMethod.entries.forEach { m ->
                    FilterChip(
                        selected = method == m,
                        onClick = { method = m },
                        label = { Text(m.name) },
                    )
                }
            }
            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                label = { Text("Base URL") },
                placeholder = { Text("https://api.example.com") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = pathTemplate,
                onValueChange = { pathTemplate = it },
                label = { Text("Path Template (supports {param})") },
                placeholder = { Text("/v1/items/{id}") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Text("Authentication", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ApiAuthType.entries.forEach { a ->
                    FilterChip(
                        selected = authType == a,
                        onClick = { authType = a },
                        label = { Text(a.name) },
                    )
                }
            }
            when (authType) {
                ApiAuthType.NONE -> Unit
                ApiAuthType.BEARER -> {
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text("Bearer Token") },
                        singleLine = true,
                        visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showSecret = !showSecret }) {
                                Icon(if (showSecret) HugeIcons.ViewOff else HugeIcons.View, contentDescription = null)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                ApiAuthType.API_KEY_HEADER -> {
                    OutlinedTextField(
                        value = authHeaderName,
                        onValueChange = { authHeaderName = it },
                        label = { Text("Header Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text("API Key Value") },
                        singleLine = true,
                        visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showSecret = !showSecret }) {
                                Icon(if (showSecret) HugeIcons.ViewOff else HugeIcons.View, contentDescription = null)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                ApiAuthType.BASIC -> {
                    OutlinedTextField(
                        value = basicUsername,
                        onValueChange = { basicUsername = it },
                        label = { Text("Username") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Password") },
                        singleLine = true,
                        visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showSecret = !showSecret }) {
                                Icon(if (showSecret) HugeIcons.ViewOff else HugeIcons.View, contentDescription = null)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            OutlinedTextField(
                value = schemaJson,
                onValueChange = { schemaJson = it },
                label = { Text("Parameters JSON Schema") },
                minLines = 3,
                maxLines = 6,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = customHeadersText,
                onValueChange = { customHeadersText = it },
                label = { Text("Custom Headers (optional, one Header: value per line)") },
                minLines = 2,
                maxLines = 4,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = timeoutInput,
                onValueChange = { timeoutInput = it.filter(Char::isDigit).take(3) },
                label = { Text("Timeout Seconds (5–120)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Require Approval Before AI Calls", style = MaterialTheme.typography.bodyMedium)
                    Text("Recommended for POST/PUT/PATCH/DELETE or paid APIs.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = needsApproval, onCheckedChange = { needsApproval = it })
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Test Request", style = MaterialTheme.typography.titleSmallEmphasized)
                    OutlinedTextField(
                        value = testArgsJson,
                        onValueChange = { testArgsJson = it },
                        label = { Text("Sample Arguments JSON") },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FilledTonalButton(
                        enabled = !testing && baseUrl.isNotBlank(),
                        onClick = {
                            testing = true
                            errorMsg = null
                            testResult = null
                            val cfg = currentConfig()
                            scope.launch {
                                runCatching {
                                    val argsObj: JsonObject = json.parseToJsonElement(testArgsJson.ifBlank { "{}" }).jsonObject
                                    client.execute(cfg, argsObj)
                                }.onSuccess {
                                    testResult = it
                                }.onFailure {
                                    errorMsg = it.message ?: "Request failed"
                                }
                                testing = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (testing) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(HugeIcons.Play, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("  Send Test Request")
                        }
                    }
                    testResult?.let { resp ->
                        Text(
                            "HTTP ${resp.statusCode} · ${resp.latencyMs}ms" + if (resp.truncated) " (truncated)" else "",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (resp.isSuccessful) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        )
                        SelectionContainer {
                            Text(
                                text = resp.body.take(2000),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 160.dp)
                                    .horizontalScroll(rememberScrollState())
                                    .verticalScroll(rememberScrollState()),
                            )
                        }
                    }
                }
            }

            errorMsg?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (onDelete != null) {
                    OutlinedButton(onClick = onDelete) {
                        Icon(HugeIcons.Delete01, contentDescription = "Delete", modifier = Modifier.size(16.dp))
                    }
                }
                Button(
                    enabled = name.isNotBlank() && baseUrl.isNotBlank(),
                    onClick = {
                        val validSchema = runCatching {
                            json.parseToJsonElement(schemaJson.ifBlank { ApiConnectorConfig.DEFAULT_SCHEMA }).jsonObject
                        }.isSuccess
                        if (!validSchema) {
                            errorMsg = "Parameters schema must be a valid JSON object."
                            return@Button
                        }
                        onSave(currentConfig())
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Save Connector")
                }
            }
        }
    }
}
