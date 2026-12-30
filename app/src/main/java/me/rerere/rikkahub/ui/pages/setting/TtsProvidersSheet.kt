package me.rerere.rikkahub.ui.pages.setting

import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.rerere.rikkahub.voice.ThirdPartyTtsEngine
import me.rerere.rikkahub.voice.TtsProviderConfig
import me.rerere.rikkahub.voice.TtsProviderStore
import me.rerere.rikkahub.voice.TtsProviderType
import okhttp3.OkHttpClient
import java.util.Locale

private const val SAMPLE_TEXT =
    "नमस्ते! मैं आपकी voice assistant हूँ। Aaj main aapki kaise madad kar sakta hoon?"
private const val SYSTEM_ID = "system"
private const val DRAFT_ID = "draft"

/** Bottom-sheet wrapper around [TtsProvidersSection]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TtsProvidersSheet(okHttpClient: OkHttpClient, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        TtsProvidersSection(okHttpClient = okHttpClient)
    }
}

/** Provider management content; can also be used as the body of a full settings screen. */
@Composable
fun TtsProvidersSection(okHttpClient: OkHttpClient, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember(context) { TtsProviderStore.get(context) }
    val providers by store.providers.collectAsState()
    val activeId by store.activeProviderId.collectAsState()

    val scope = rememberCoroutineScope()
    val engine = remember(okHttpClient) { ThirdPartyTtsEngine(okHttpClient) }
    val systemVoice = remember(context) { SystemHindiVoice(context.applicationContext) }
    val tester = remember(engine, systemVoice) { VoiceTester(scope, engine, systemVoice) }

    var editorTarget by remember { mutableStateOf<EditorTarget?>(null) }
    var pendingDelete by remember { mutableStateOf<TtsProviderConfig?>(null) }
    var storageError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(systemVoice) {
        onDispose { systemVoice.shutdown() }
    }

    // Keystore encryption can fail on some devices; surface it instead of crashing.
    fun persist(action: () -> Unit): Boolean = runCatching(action)
        .onSuccess { storageError = null }
        .onFailure { storageError = "Save nahi hua: ${it.message ?: it.javaClass.simpleName}" }
        .isSuccess

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Voice Providers",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = {
                    tester.stop()
                    editorTarget = EditorTarget(null)
                }) {
                    Text("+ Add Provider")
                }
            }
            storageError?.let { ErrorText(it) }
        }

        item(key = SYSTEM_ID) {
            ProviderCard(
                title = "System Hindi TTS (India)",
                subtitle = "Built-in Android voice • hi-IN",
                selected = activeId == null,
                testing = tester.testingId == SYSTEM_ID,
                error = tester.errorFor(SYSTEM_ID),
                onSelect = { persist { store.setActive(null) } },
                onTest = { tester.toggleSystem() },
            )
        }

        items(providers, key = { it.id }) { provider ->
            ProviderCard(
                title = provider.name,
                subtitle = listOf(provider.type.displayName, provider.voiceId, provider.languageCode)
                    .filter { it.isNotBlank() }
                    .joinToString(" • "),
                selected = activeId == provider.id,
                testing = tester.testingId == provider.id,
                error = tester.errorFor(provider.id),
                onSelect = { persist { store.setActive(provider.id) } },
                onTest = { tester.toggle(context, provider.id, provider) },
                onEdit = {
                    tester.stop()
                    editorTarget = EditorTarget(provider)
                },
                onDelete = { pendingDelete = provider },
            )
        }
    }

    editorTarget?.let { target ->
        ProviderEditorDialog(
            existing = target.config,
            testing = tester.testingId == DRAFT_ID,
            testError = tester.errorFor(DRAFT_ID),
            onTest = { tester.toggle(context, DRAFT_ID, it) },
            onDismiss = {
                tester.stop()
                editorTarget = null
            },
            onSave = { config ->
                tester.stop()
                val saved = persist {
                    if (target.config == null) store.add(config) else store.update(config)
                }
                if (saved) editorTarget = null
                saved
            },
        )
    }

    pendingDelete?.let { provider ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Provider delete karein?") },
            text = { Text("\"${provider.name}\" aur uski API key is device se hata di jayegi.") },
            confirmButton = {
                TextButton(onClick = {
                    if (tester.testingId == provider.id) tester.stop()
                    persist { store.delete(provider.id) }
                    pendingDelete = null
                }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            },
        )
    }
}

private class EditorTarget(val config: TtsProviderConfig?)

@Composable
private fun ProviderCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    testing: Boolean,
    error: String?,
    onSelect: () -> Unit,
    onTest: () -> Unit,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = if (selected) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else {
            CardDefaults.cardColors()
        },
    ) {
        Column(Modifier.padding(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected, onClick = null)
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall)
                }
                if (selected) Text("Active", style = MaterialTheme.typography.labelMedium)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TestButton(testing = testing, onClick = onTest)
                if (onEdit != null) TextButton(onClick = onEdit) { Text("Edit") }
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            error?.let { ErrorText(it, Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) }
        }
    }
}

@Composable
private fun TestButton(testing: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        if (testing) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text("Stop", Modifier.padding(start = 8.dp))
        } else {
            Text("Test Voice")
        }
    }
}

@Composable
private fun ErrorText(message: String, modifier: Modifier = Modifier) {
    Text(
        text = message,
        modifier = modifier,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
    )
}

/* ------------------------------------------------------------------------------------------------
 * Add / Edit dialog
 * ---------------------------------------------------------------------------------------------- */

private fun presetConfig(type: TtsProviderType) = TtsProviderConfig(
    name = when (type) {
        TtsProviderType.AZURE_SPEECH -> "Azure Madhur (Hindi Male)"
        TtsProviderType.SARVAM_AI -> "Sarvam Shubh (Hindi Male)"
        else -> type.displayName
    },
    type = type,
    customBodyTemplate = if (type == TtsProviderType.CUSTOM_REST) {
        """{"text":"{{text}}","voice":"{{voice}}","model":"{{model}}","lang":"{{lang}}"}"""
    } else {
        ""
    },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProviderEditorDialog(
    existing: TtsProviderConfig?,
    testing: Boolean,
    testError: String?,
    onTest: (TtsProviderConfig) -> Unit,
    onDismiss: () -> Unit,
    onSave: (TtsProviderConfig) -> Boolean,
) {
    var draft by remember { mutableStateOf(existing ?: presetConfig(TtsProviderType.OPENAI)) }
    var showKey by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }
    val type = draft.type

    fun change(value: TtsProviderConfig) {
        draft = value
        formError = null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add Provider" else "Edit Provider") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (existing == null) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TtsProviderType.entries.forEach { preset ->
                            FilterChip(
                                selected = type == preset,
                                onClick = { if (type != preset) change(presetConfig(preset)) },
                                label = { Text(preset.displayName) },
                            )
                        }
                    }
                }

                Field("Name", draft.name) { change(draft.copy(name = it)) }
                Field(
                    label = if (type == TtsProviderType.CUSTOM_REST) "Full endpoint URL" else "Base URL",
                    value = draft.baseUrl,
                    keyboardType = KeyboardType.Uri,
                ) { change(draft.copy(baseUrl = it)) }

                OutlinedTextField(
                    value = draft.apiKey,
                    onValueChange = { change(draft.copy(apiKey = it)) },
                    label = {
                        Text(if (type == TtsProviderType.CUSTOM_REST) "API key (optional)" else "API key")
                    },
                    singleLine = true,
                    visualTransformation = if (showKey) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        TextButton(onClick = { showKey = !showKey }) {
                            Text(if (showKey) "Hide" else "Show")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                Field("Voice ID", draft.voiceId) { change(draft.copy(voiceId = it)) }
                if (type == TtsProviderType.SARVAM_AI) {
                    SuggestionChips(listOf("shubh", "aditya", "rahul", "amit"), draft.voiceId) {
                        change(draft.copy(voiceId = it))
                    }
                }
                if (type != TtsProviderType.AZURE_SPEECH) {
                    Field("Model", draft.model) { change(draft.copy(model = it)) }
                }
                Field("Language code", draft.languageCode) { change(draft.copy(languageCode = it)) }

                TuningSlider("Speech Rate", draft.speechRate) { change(draft.copy(speechRate = it)) }
                TuningSlider("Pitch", draft.pitch) { change(draft.copy(pitch = it)) }

                if (type == TtsProviderType.CUSTOM_REST) {
                    Field(
                        label = "JSON body template",
                        value = draft.customBodyTemplate,
                        singleLine = false,
                    ) { change(draft.copy(customBodyTemplate = it)) }
                    Text(
                        "Placeholders: {{text}}, {{voice}}, {{model}}, {{lang}}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Field(
                    label = "Custom headers JSON (optional)",
                    value = draft.customHeadersJson,
                    singleLine = false,
                ) { change(draft.copy(customHeadersJson = it)) }

                TestButton(testing = testing) {
                    formError = draft.validationError()
                    if (testing || formError == null) onTest(draft)
                }
                (formError ?: testError)?.let { ErrorText(it) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                formError = draft.validationError()
                if (formError == null && !onSave(draft)) {
                    formError = "Secure storage mein save nahi ho paya."
                }
            }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun Field(
    label: String,
    value: String,
    singleLine: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else 5,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = Modifier.fillMaxWidth(),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SuggestionChips(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { option ->
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                label = { Text(option) },
            )
        }
    }
}

@Composable
private fun TuningSlider(label: String, value: Float, onChange: (Float) -> Unit) {
    Column {
        Text("$label: ${String.format(Locale.US, "%.1f", value)}x")
        Slider(
            value = value,
            onValueChange = { onChange(Math.round(it * 10) / 10f) },
            valueRange = TtsProviderConfig.MIN_TUNING..TtsProviderConfig.MAX_TUNING,
            steps = 14, // 0.1x increments
        )
    }
}

/* ------------------------------------------------------------------------------------------------
 * Voice testing
 * ---------------------------------------------------------------------------------------------- */

/** Runs at most one test at a time and exposes its loading and error state to Compose. */
@Stable
private class VoiceTester(
    private val scope: CoroutineScope,
    private val engine: ThirdPartyTtsEngine,
    private val systemVoice: SystemHindiVoice,
) {
    var testingId by mutableStateOf<String?>(null)
        private set
    private var error by mutableStateOf<Pair<String, String>?>(null)
    private var job: Job? = null

    fun errorFor(id: String): String? = error?.takeIf { it.first == id }?.second

    fun toggle(context: android.content.Context, id: String, config: TtsProviderConfig) {
        if (testingId == id) return stop()
        stop()
        testingId = id
        // LAZY so that `job` is assigned before the body can run and compare against it.
        val next = scope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            try {
                engine.speak(context.applicationContext, config, SAMPLE_TEXT)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (job === self) error = id to (failure.message ?: "Voice test fail ho gaya.")
            } finally {
                if (job === self) testingId = null
            }
        }
        job = next
        next.start()
    }

    fun toggleSystem() {
        if (testingId == SYSTEM_ID) return stop()
        stop()
        testingId = SYSTEM_ID
        // Silence any third-party audio before the system engine starts.
        job = scope.launch {
            engine.stop()
            systemVoice.speak(SAMPLE_TEXT) { message ->
                scope.launch {
                    if (testingId == SYSTEM_ID) {
                        testingId = null
                        if (message != null) error = SYSTEM_ID to message
                    }
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        systemVoice.stop()
        testingId = null
        error = null
    }
}

/** Lazily initialised wrapper around the platform TTS engine, so it costs no RAM until tested. */
private class SystemHindiVoice(private val context: android.content.Context) {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null
    private var onDone: ((String?) -> Unit)? = null

    /** [done] receives null on success, otherwise a readable error. */
    fun speak(text: String, done: (String?) -> Unit) {
        onDone = done
        pending = text
        when {
            tts == null -> tts = TextToSpeech(context) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ready = true
                    speakPending()
                } else {
                    finish("System TTS engine start nahi hua.")
                    shutdown()
                }
            }
            ready -> speakPending()
        }
    }

    private fun speakPending() {
        val engine = tts ?: return
        val text = pending ?: return
        pending = null
        val language = engine.setLanguage(Locale("hi", "IN"))
        if (language == TextToSpeech.LANG_MISSING_DATA || language == TextToSpeech.LANG_NOT_SUPPORTED) {
            finish("Hindi voice data installed nahi hai. Android Settings > Text-to-speech mein install karein.")
            return
        }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) = finish(null)

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finish("System TTS bol nahi paya.")
        })
        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "tts-test") == TextToSpeech.ERROR) {
            finish("System TTS bol nahi paya.")
        }
    }

    private fun finish(message: String?) {
        onDone?.invoke(message)
    }

    fun stop() {
        pending = null
        onDone = null
        tts?.stop()
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
        ready = false
    }
}
