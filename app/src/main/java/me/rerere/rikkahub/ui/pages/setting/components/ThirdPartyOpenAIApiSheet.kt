package me.rerere.rikkahub.ui.pages.setting.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderSetting
import me.rerere.common.http.await
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.hugeicons.stroke.Connect
import me.rerere.hugeicons.stroke.Search01
import me.rerere.hugeicons.stroke.Tick02
import me.rerere.hugeicons.stroke.View
import me.rerere.hugeicons.stroke.ViewOff
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.ui.toast.ToastType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

/**
 * Pure URL helper used by [ThirdPartyOpenAIApiSheet] and unit tests.
 */
internal object OpenAICompatUrlHelper {
    fun normalizeBaseUrl(raw: String): String = raw.trim().trimEnd('/')

    fun normalizeChatPath(raw: String): String {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return "/chat/completions"
        return if (cleaned.startsWith("/")) cleaned else "/$cleaned"
    }

    fun modelsUrl(baseUrl: String): String = "${normalizeBaseUrl(baseUrl)}/models"

    fun chatUrl(baseUrl: String, pathSuffix: String): String =
        "${normalizeBaseUrl(baseUrl)}${normalizeChatPath(pathSuffix)}"

    fun parseModelIds(rawJson: String, json: Json = Json { ignoreUnknownKeys = true }): List<String> {
        val root = json.parseToJsonElement(rawJson)
        val array = when (root) {
            is kotlinx.serialization.json.JsonArray -> root
            is kotlinx.serialization.json.JsonObject -> root["data"]?.jsonArray ?: root["models"]?.jsonArray
            else -> null
        } ?: return emptyList()
        return array.mapNotNull { elem ->
            when (elem) {
                is kotlinx.serialization.json.JsonObject ->
                    elem["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        ?: elem["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                is kotlinx.serialization.json.JsonPrimitive ->
                    elem.contentOrNull?.takeIf { it.isNotBlank() }
                else -> null
            }
        }.distinct()
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ThirdPartyOpenAIApiSheet(
    onSave: (ProviderSetting.OpenAI) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val okHttpClient: OkHttpClient = koinInject()
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val json = remember { Json { ignoreUnknownKeys = true } }

    var displayName by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf("") }
    var apiKey by remember { mutableStateOf("") }
    var pathSuffix by remember { mutableStateOf("/chat/completions") }
    var manualModelId by remember { mutableStateOf("") }
    var showApiKey by remember { mutableStateOf(false) }

    var discoveredModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedModels by remember { mutableStateOf<Set<String>>(emptySet()) }
    var discovering by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    val jsonMediaType = remember { "application/json; charset=utf-8".toMediaType() }

    fun validateBaseUrl(): String? {
        val clean = OpenAICompatUrlHelper.normalizeBaseUrl(baseUrl)
        if (clean.isBlank() || (!clean.startsWith("http://", true) && !clean.startsWith("https://", true))) {
            statusText = "Enter a valid http:// or https:// Base URL (e.g. https://api.myprovider.com/v1)."
            statusIsError = true
            return null
        }
        return clean
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Add Third-Party API (OpenAI Compatible)",
                style = MaterialTheme.typography.titleLargeEmphasized,
            )
            Text(
                text = "Connect any OpenAI-compatible cloud gateway, proxy, Ollama, LM Studio, or LAN server. Stored encrypted locally.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it },
                label = { Text("Display Name") },
                placeholder = { Text("e.g. My Local LLM") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = baseUrl,
                onValueChange = {
                    baseUrl = it
                    statusText = null
                },
                label = { Text("API Base URL / Host") },
                placeholder = { Text("http://192.168.1.5:11434/v1") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = apiKey,
                onValueChange = {
                    apiKey = it
                    statusText = null
                },
                label = { Text("API Key (optional)") },
                placeholder = { Text("Leave blank for local Ollama/LAN servers") },
                singleLine = true,
                visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showApiKey = !showApiKey }) {
                        Icon(
                            if (showApiKey) HugeIcons.ViewOff else HugeIcons.View,
                            contentDescription = if (showApiKey) "Hide key" else "Show key",
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = pathSuffix,
                onValueChange = { pathSuffix = it },
                label = { Text("API Path Suffix (optional)") },
                placeholder = { Text("/chat/completions") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    enabled = !discovering && !testing,
                    onClick = {
                        val cleanBase = validateBaseUrl() ?: return@FilledTonalButton
                        discovering = true
                        statusText = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    val reqBuilder = Request.Builder()
                                        .url(OpenAICompatUrlHelper.modelsUrl(cleanBase))
                                        .header("Accept", "application/json")
                                        .get()
                                    val key = apiKey.trim()
                                    if (key.isNotEmpty()) {
                                        reqBuilder.header("Authorization", "Bearer $key")
                                    }
                                    okHttpClient.newCall(reqBuilder.build()).await().use { resp ->
                                        val body = resp.body.string()
                                        if (!resp.isSuccessful) {
                                            error("HTTP ${resp.code}: ${body.take(180)}")
                                        }
                                        OpenAICompatUrlHelper.parseModelIds(body, json)
                                    }
                                }
                            }
                            result.onSuccess { ids ->
                                discoveredModels = ids
                                if (ids.isEmpty()) {
                                    statusText = "Connected to /models, but no model IDs returned. Enter a model ID below."
                                    statusIsError = true
                                } else {
                                    selectedModels = ids.take(10).toSet()
                                    if (manualModelId.isBlank()) manualModelId = ids.first()
                                    statusText = "Discovered ${ids.size} model(s). Tap chips below to select."
                                    statusIsError = false
                                    toaster.show("Found ${ids.size} models", type = ToastType.Success)
                                }
                            }.onFailure { err ->
                                statusText = "Discover failed: ${err.message ?: "Unknown error"}"
                                statusIsError = true
                                toaster.show("Model discovery failed", type = ToastType.Error)
                            }
                            discovering = false
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    if (discovering) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(HugeIcons.Search01, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Discover Models", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                OutlinedButton(
                    enabled = !testing && !discovering,
                    onClick = {
                        val cleanBase = validateBaseUrl() ?: return@OutlinedButton
                        val testModel = selectedModels.firstOrNull()
                            ?: manualModelId.trim().takeIf { it.isNotBlank() }
                        if (testModel.isNullOrBlank()) {
                            statusText = "Discover models or type a Model ID first to test connection."
                            statusIsError = true
                            return@OutlinedButton
                        }
                        testing = true
                        statusText = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    val payload = buildJsonObject {
                                        put("model", testModel)
                                        put(
                                            "messages",
                                            buildJsonArray {
                                                add(
                                                    buildJsonObject {
                                                        put("role", "user")
                                                        put("content", "hi")
                                                    }
                                                )
                                            },
                                        )
                                        put("max_tokens", 1)
                                        put("stream", false)
                                    }.toString()
                                    val reqBuilder = Request.Builder()
                                        .url(OpenAICompatUrlHelper.chatUrl(cleanBase, pathSuffix))
                                        .header("Accept", "application/json")
                                        .post(payload.toRequestBody(jsonMediaType))
                                    val key = apiKey.trim()
                                    if (key.isNotEmpty()) {
                                        reqBuilder.header("Authorization", "Bearer $key")
                                    }
                                    okHttpClient.newCall(reqBuilder.build()).await().use { resp ->
                                        val body = resp.body.string()
                                        if (!resp.isSuccessful) {
                                            error("HTTP ${resp.code}: ${body.take(200)}")
                                        }
                                        "Connected to '$testModel' (HTTP ${resp.code})"
                                    }
                                }
                            }
                            result.onSuccess { msg ->
                                statusText = msg
                                statusIsError = false
                                toaster.show("Connection successful!", type = ToastType.Success)
                            }.onFailure { err ->
                                statusText = "Test failed: ${err.message ?: "Unknown error"}"
                                statusIsError = true
                                toaster.show("Connection test failed", type = ToastType.Error)
                            }
                            testing = false
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    if (testing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(HugeIcons.Connect, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Test Connection", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            if (discoveredModels.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        "Discovered Models (${selectedModels.size}/${discoveredModels.size} selected)",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        discoveredModels.forEach { id ->
                            val isSelected = id in selectedModels
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    selectedModels = if (isSelected) selectedModels - id else selectedModels + id
                                },
                                label = {
                                    Text(id, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = manualModelId,
                onValueChange = { manualModelId = it },
                label = { Text("Model ID (fallback / extra)") },
                placeholder = { Text("e.g. llama3.2, qwen/qwen3.8-max:free") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            statusText?.let { msg ->
                Surface(
                    color = if (statusIsError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                    contentColor = if (statusIsError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (statusIsError) HugeIcons.Alert01 else HugeIcons.Tick02,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(msg, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            Button(
                enabled = baseUrl.isNotBlank(),
                onClick = {
                    val cleanBase = validateBaseUrl() ?: return@Button
                    val cleanName = displayName.trim().ifBlank { "Custom OpenAI API" }
                    val cleanPath = OpenAICompatUrlHelper.normalizeChatPath(pathSuffix)
                    val modelIds = buildList {
                        addAll(selectedModels)
                        val manual = manualModelId.trim()
                        if (manual.isNotEmpty() && manual !in this) add(manual)
                    }
                    val models = modelIds.map { modelId ->
                        Model(
                            id = Uuid.random(),
                            modelId = modelId,
                            displayName = modelId,
                            abilities = listOf(ModelAbility.TOOL),
                        )
                    }
                    val provider = ProviderSetting.OpenAI(
                        id = Uuid.random(),
                        name = cleanName,
                        baseUrl = cleanBase,
                        apiKey = apiKey.trim(),
                        chatCompletionsPath = cleanPath,
                        models = models,
                        enabled = true,
                    )
                    onSave(provider)
                    toaster.show("Saved $cleanName (${models.size} models)", type = ToastType.Success)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Icon(HugeIcons.Add01, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save Provider")
            }
        }
    }
}
