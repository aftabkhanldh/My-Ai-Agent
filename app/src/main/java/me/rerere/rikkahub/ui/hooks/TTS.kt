package me.rerere.rikkahub.ui.hooks

import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import me.rerere.tts.model.PlaybackState
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getSelectedTTSProvider
import me.rerere.rikkahub.utils.stripMarkdown
import me.rerere.tts.model.TTSResponse
import me.rerere.tts.provider.TTSManager
import me.rerere.tts.provider.TTSProviderSetting
import me.rerere.tts.controller.TtsController
import org.koin.compose.koinInject
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private const val TAG = "TTS"

/**
 * Composable function to remember and manage custom TTS state.
 * Uses user-configured TTS providers instead of system TTS.
 */
@Composable
fun rememberCustomTtsState(): CustomTtsState {
    val context = LocalContext.current
    val settingsStore = koinInject<SettingsStore>()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()

    // Remember the CustomTtsState instance across recompositions
    val ttsState = remember {
        CustomTtsStateImpl(
            context = context.applicationContext,
            settingsStore = settingsStore
        )
    }

    // Update the provider when settings change
    DisposableEffect(
        settings.selectedTTSProviderId,
        settings.ttsProviders,
        settings.defaultTTSPlaybackSpeed,
    ) {
        ttsState.updateProvider(settings.getSelectedTTSProvider())
        ttsState.setSpeed(settings.defaultTTSPlaybackSpeed)
        onDispose { }
    }

    // Cleanup resources when the state is disposed
    DisposableEffect(ttsState) {
        onDispose {
            ttsState.cleanup()
        }
    }

    return ttsState
}

/**
 * Interface defining the public API of our custom TTS state holder.
 */
interface CustomTtsState {
    /** Flow indicating if the TTS provider is available and ready. */
    val isAvailable: StateFlow<Boolean>

    /** Flow indicating if the TTS is currently speaking. */
    val isSpeaking: StateFlow<Boolean>

    /** Flow holding any error message. */
    val error: StateFlow<String?>

    /** Flow indicating current chunk being processed (index) */
    val currentChunk: StateFlow<Int>

    /** Flow indicating total chunks in queue */
    val totalChunks: StateFlow<Int>

    /** Unified playback state (status, position, duration, speed, etc.) */
    val playbackState: StateFlow<PlaybackState>

    /**
     * Speaks the given text using the selected TTS provider.
     * Long texts will be automatically chunked and queued.
     */
    fun speak(text: String, flushCalled: Boolean = true)

    /** Stops the current speech and clears the queue. */
    fun stop()

    /** Pauses the current playback. */
    fun pause()

    /** Resumes the paused playback. */
    fun resume()

    /** Skips to the next chunk in the queue. */
    fun skipNext()

    /** Fast forward current playback by [ms]. */
    fun fastForward(ms: Long = 5_000)

    /** Set playback [speed]. */
    fun setSpeed(speed: Float)

    /** Cleanup resources. */
    fun cleanup()
}

/**
 * Internal implementation of CustomTtsState.
 */
private class CustomTtsStateImpl(
    private val context: Context,
    private val settingsStore: SettingsStore
) : CustomTtsState, KoinComponent {

    private val ttsManager by inject<TTSManager>()
    private val okHttpClient by inject<okhttp3.OkHttpClient>()
    private val controller by lazy { TtsController(context, ttsManager) }
    private val thirdPartyStore by lazy { me.rerere.rikkahub.voice.TtsProviderStore.get(context) }
    private val thirdPartyEngine by lazy { me.rerere.rikkahub.voice.ThirdPartyTtsEngine(okHttpClient) }

    private val scope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main.immediate)
    private var thirdPartyJob: Job? = null

    private val _isAvailable = kotlinx.coroutines.flow.MutableStateFlow(false)
    override val isAvailable: StateFlow<Boolean> get() = _isAvailable

    private val _isSpeaking = kotlinx.coroutines.flow.MutableStateFlow(false)
    override val isSpeaking: StateFlow<Boolean> get() = _isSpeaking

    private val _error = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    override val error: StateFlow<String?> get() = _error

    private val _currentChunk = kotlinx.coroutines.flow.MutableStateFlow(0)
    override val currentChunk: StateFlow<Int> get() = _currentChunk

    private val _totalChunks = kotlinx.coroutines.flow.MutableStateFlow(0)
    override val totalChunks: StateFlow<Int> get() = _totalChunks

    private val _playbackState = kotlinx.coroutines.flow.MutableStateFlow(PlaybackState())
    override val playbackState: StateFlow<PlaybackState> get() = _playbackState

    private var thirdPartyActive = false

    init {
        scope.launch {
            kotlinx.coroutines.flow.combine(
                controller.isAvailable,
                thirdPartyStore.activeProviderId,
            ) { builtinAvail, thirdPartyId -> builtinAvail || thirdPartyId != null }
                .collect { _isAvailable.value = it }
        }
        scope.launch {
            controller.isSpeaking.collect { if (!thirdPartyActive) _isSpeaking.value = it }
        }
        scope.launch {
            controller.error.collect { if (!thirdPartyActive) _error.value = it }
        }
        scope.launch {
            controller.currentChunk.collect { if (!thirdPartyActive) _currentChunk.value = it }
        }
        scope.launch {
            controller.totalChunks.collect { if (!thirdPartyActive) _totalChunks.value = it }
        }
        scope.launch {
            controller.playbackState.collect { if (!thirdPartyActive) _playbackState.value = it }
        }
    }

    fun updateProvider(provider: TTSProviderSetting?) {
        controller.setProvider(provider)
    }

    override fun speak(text: String, flushCalled: Boolean) {
        val cleaned = me.rerere.tts.provider.providers.SpeechTextCleaner.cleanForSpeech(text)
        if (cleaned.isBlank()) return

        val activeThirdParty = thirdPartyStore.activeProvider()
        if (activeThirdParty != null) {
            controller.stop()
            if (flushCalled) thirdPartyJob?.cancel()
            thirdPartyActive = true
            val tuned = activeThirdParty.copy(
                speechRate = activeThirdParty.speechRate.takeIf { it in 0.5f..2.0f }
                    ?: settingsStore.settingsFlow.value.defaultTTSPlaybackSpeed.coerceIn(0.5f, 2.0f),
            )
            _error.value = null
            _isSpeaking.value = true
            _currentChunk.value = 1
            _totalChunks.value = 1
            _playbackState.value = PlaybackState(
                status = me.rerere.tts.model.PlaybackStatus.Buffering,
                speed = tuned.speechRate,
                currentChunkIndex = 1,
                totalChunks = 1,
            )
            val prevJob = if (flushCalled) null else thirdPartyJob
            lateinit var currentJob: kotlinx.coroutines.Job
            currentJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                try {
                    prevJob?.join()
                    _playbackState.value = _playbackState.value.copy(status = me.rerere.tts.model.PlaybackStatus.Playing)
                    thirdPartyEngine.speak(context, tuned, cleaned)
                    if (thirdPartyJob === currentJob) {
                        _playbackState.value = _playbackState.value.copy(status = me.rerere.tts.model.PlaybackStatus.Ended)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    if (thirdPartyJob === currentJob) {
                        _playbackState.value = _playbackState.value.copy(status = me.rerere.tts.model.PlaybackStatus.Idle)
                    }
                    throw e
                } catch (e: Exception) {
                    val msg = e.message ?: "Third-party TTS playback failed"
                    Log.w(TAG, "Third-party TTS error: $msg", e)
                    if (thirdPartyJob === currentJob) {
                        _error.value = msg
                        _playbackState.value = _playbackState.value.copy(
                            status = me.rerere.tts.model.PlaybackStatus.Error,
                            errorMessage = msg,
                        )
                    }
                } finally {
                    if (thirdPartyJob === currentJob) {
                        _isSpeaking.value = false
                        thirdPartyActive = false
                        thirdPartyJob = null
                    }
                }
            }
            thirdPartyJob = currentJob
            currentJob.start()
            return
        }

        thirdPartyJob?.cancel()
        thirdPartyJob = null
        thirdPartyActive = false
        val sanitized = me.rerere.rikkahub.voice.SpeechTextSanitizer.stripForSpeech(cleaned)
        val processed = sanitized.ifBlank { cleaned }.stripMarkdown().ifBlank { cleaned }
        if (processed.isNotBlank()) {
            controller.speak(processed, flushCalled)
        }
    }

    override fun stop() {
        thirdPartyJob?.cancel()
        thirdPartyJob = null
        if (thirdPartyActive) {
            thirdPartyActive = false
            _isSpeaking.value = false
            _playbackState.value = _playbackState.value.copy(status = me.rerere.tts.model.PlaybackStatus.Idle)
            scope.launch { runCatching { thirdPartyEngine.stop() } }
        }
        controller.stop()
    }

    override fun pause() {
        if (thirdPartyActive) {
            stop()
            return
        }
        controller.pause()
        Log.d("CustomTtsState", "TTS paused")
    }

    override fun resume() {
        controller.resume()
        Log.d("CustomTtsState", "TTS resumed")
    }

    override fun skipNext() {
        controller.skipNext()
    }

    override fun fastForward(ms: Long) {
        controller.fastForward(ms)
    }

    override fun setSpeed(speed: Float) {
        controller.setSpeed(speed)
    }

    override fun cleanup() {
        thirdPartyJob?.cancel()
        thirdPartyJob = null
        thirdPartyActive = false
        kotlinx.coroutines.CoroutineScope(Dispatchers.Main.immediate).launch {
            runCatching { thirdPartyEngine.stop() }
        }
        controller.dispose()
        scope.cancel()
    }
}
