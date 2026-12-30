package me.rerere.rikkahub.voice

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import me.rerere.rikkahub.agentv2.SentenceChunker
import java.util.Locale
import kotlin.math.sqrt

enum class LiveState { OFF, LISTENING, THINKING, SPEAKING, PAUSED }

data class LiveUi(
    val state: LiveState = LiveState.OFF,
    val partial: String = "",
    val level: Float = 0f,
    val muted: Boolean = false,
    val error: String? = null,
)

/** Events from the existing agent loop. Live Mode reuses it; it does not create a second one. */
sealed class VoiceAgentEvent {
    data class TextDelta(val text: String) : VoiceAgentEvent()
    data class ToolStarted(val name: String) : VoiceAgentEvent()
    data class ToolFinished(val name: String, val ok: Boolean) : VoiceAgentEvent()
    data object NeedsConfirmation : VoiceAgentEvent()
    data object Done : VoiceAgentEvent()
    data class Failed(val message: String) : VoiceAgentEvent()
}

fun interface VoiceAgent {
    fun ask(userText: String): Flow<VoiceAgentEvent>
}

/** Short spoken status lines; raw tool names and JSON are never read aloud. */
object SpokenStatus {
    fun started(tool: String) = when {
        tool.startsWith("github_batch") || tool.contains("patch") -> "Patch apply kar raha hoon."
        tool.startsWith("github") -> "GitHub check kar raha hoon."
        tool == "shell_exec" -> "Codespace mein command chala raha hoon."
        tool.startsWith("fs_") || tool.startsWith("zip") -> "Files dekh raha hoon."
        tool.startsWith("device") -> "Screen dekh raha hoon."
        else -> null
    }

    fun finished(tool: String, ok: Boolean) = when {
        !ok -> "Ek step fail hua, dekh raha hoon."
        tool.contains("patch") || tool.contains("commit") -> "Patch apply ho gaya."
        else -> null
    }
}

/** All public methods must be called on the main thread. Dangerous actions are NEVER approved by voice. */
class LiveVoiceEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val agent: VoiceAgent,
    private val inputLocale: String = "en-IN",  // en-IN returns Roman Hinglish; hi-IN returns Devanagari
    private val voiceBargeIn: Boolean = false,  // Default Tap until tested on real phone
) {
    private val main = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var focusRequest: AudioFocusRequest? = null
    private val _ui = MutableStateFlow(LiveUi())
    val ui = _ui.asStateFlow()

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var turnJob: Job? = null
    private val chunker = SentenceChunker()
    private var queued = 0
    private var streamDone = true
    private var utteranceSeq = 0
    private var generation = 0
    private var silentRounds = 0
    private var bargeMonitor: BargeInMonitor? = null
    @Volatile
    private var ignoreFocusLossUntilMs = 0L

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        val now = android.os.SystemClock.elapsedRealtime()
        if (shouldPauseForAudioFocusChange(change, now, ignoreFocusLossUntilMs, _ui.value.state)) {
            main.post {
                if (_ui.value.state != LiveState.OFF && _ui.value.state != LiveState.PAUSED) {
                    pause("Paused for another audio app.")
                }
            }
        }
    }

    private fun set(block: LiveUi.() -> LiveUi) {
        _ui.value = _ui.value.block()
    }

    private fun extendSelfAudioGrace(durationMs: Long = SELF_AUDIO_FOCUS_GRACE_MS) {
        ignoreFocusLossUntilMs = maxOf(
            ignoreFocusLossUntilMs,
            android.os.SystemClock.elapsedRealtime() + durationMs,
        )
    }

    private fun requestAudioFocus() {
        extendSelfAudioGrace()
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attrs)
            .setWillPauseWhenDucked(false)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener(focusListener, main)
            .build()
        focusRequest = req
        runCatching { audioManager.requestAudioFocus(req) }
    }

    private fun abandonAudioFocus() {
        focusRequest?.let { runCatching { audioManager.abandonAudioFocusRequest(it) } }
        focusRequest = null
    }

    fun start() {
        if (_ui.value.state != LiveState.OFF) return
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            set { copy(error = "No speech recognition service on this phone.") }
            return
        }
        requestAudioFocus()
        tts = TextToSpeech(context.applicationContext) { status ->
            main.post {
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    tts?.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    tts?.setOnUtteranceProgressListener(progress)
                } else {
                    set { copy(error = "Text-to-speech unavailable; replies are shown as text.") }
                }
            }
        }
        listen()
    }

    private fun listen() {
        stopBargeMonitor()
        if (_ui.value.muted) {
            set { copy(state = LiveState.PAUSED, level = 0f) }
            return
        }
        // SpeechRecognizer acquires its own transient audio focus when starting the mic.
        extendSelfAudioGrace()
        set { copy(state = LiveState.LISTENING, partial = "", level = 0f, error = null) }
        val engine = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also {
            it.setRecognitionListener(listener)
            recognizer = it
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, inputLocale)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
        runCatching { engine.startListening(intent) }.onFailure { pause("Could not start the microphone.") }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { extendSelfAudioGrace(800L) }
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) { set { copy(level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)) } }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() { set { copy(level = 0f) } }
        override fun onEvent(eventType: Int, params: Bundle?) {}
        override fun onPartialResults(partial: Bundle?) {
            partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { set { copy(partial = it) } }
        }

        override fun onResults(results: Bundle?) {
            if (_ui.value.state != LiveState.LISTENING) return
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
            if (text.isNullOrEmpty()) retryListening() else {
                silentRounds = 0
                submit(text)
            }
        }

        override fun onError(error: Int) {
            if (_ui.value.state != LiveState.LISTENING) return
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> retryListening()
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> {
                    recognizer?.destroy()
                    recognizer = null
                    retryListening()
                }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> pause("Microphone permission missing.")
                else -> pause("Speech service error $error. Tap to resume.")
            }
        }
    }

    private fun retryListening() {
        if (++silentRounds >= 3) return pause("Paused after silence. Tap to resume.")
        val expected = generation
        main.postDelayed({ if (expected == generation && _ui.value.state == LiveState.LISTENING) listen() }, 400)
    }

    private fun submit(text: String) {
        val myGeneration = ++generation
        streamDone = false
        chunker.reset()
        set { copy(state = LiveState.THINKING, partial = text, level = 0f, error = null) }
        turnJob = scope.launch {
            var lastStatus: String? = null
            try {
                agent.ask(text).collect { event ->
                    if (myGeneration != generation) return@collect
                    when (event) {
                        is VoiceAgentEvent.TextDelta -> chunker.feed(event.text).forEach(::speak)
                        is VoiceAgentEvent.ToolStarted -> SpokenStatus.started(event.name)
                            ?.takeIf { it != lastStatus }?.let {
                                lastStatus = it
                                speak(it)
                            }
                        is VoiceAgentEvent.ToolFinished -> SpokenStatus.finished(event.name, event.ok)?.let(::speak)
                        VoiceAgentEvent.NeedsConfirmation ->
                            speak("Action ke liye screen par approve button dabao. Voice se approve nahi hota.")
                        is VoiceAgentEvent.Failed -> {
                            set { copy(error = event.message) }
                            speak("Problem aa gaya. Details screen par hain.")
                        }
                        VoiceAgentEvent.Done -> {}
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (myGeneration == generation) {
                    set { copy(error = e.message ?: "Live voice error.") }
                }
            } finally {
                if (myGeneration == generation) {
                    chunker.flush().forEach(::speak)
                    streamDone = true
                    finishIfSilent()
                }
            }
        }
    }

    private fun speak(sentence: String) {
        val engine = tts ?: return
        if (!ttsReady) return
        val devanagari = sentence.any { it in '\u0900'..'\u097F' }
        val locale = if (devanagari) Locale.forLanguageTag("hi-IN") else Locale.forLanguageTag("en-IN")
        if (engine.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) engine.language = locale
        extendSelfAudioGrace()
        val enqueueStatus = engine.speak(sentence, TextToSpeech.QUEUE_ADD, null, "g$generation-${utteranceSeq++}")
        if (enqueueStatus == TextToSpeech.SUCCESS) {
            queued++
            if (_ui.value.state != LiveState.SPEAKING) {
                set { copy(state = LiveState.SPEAKING, level = 0f) }
                if (voiceBargeIn && !_ui.value.muted) startBargeMonitor()
            }
        }
    }

    private val progress = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) { extendSelfAudioGrace(800L) }
        override fun onDone(utteranceId: String?) = finished(utteranceId)
        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) = finished(utteranceId)
        private fun finished(id: String?) {
            main.post {
                if (id?.startsWith("g$generation-") != true) return@post
                queued = (queued - 1).coerceAtLeast(0)
                finishIfSilent()
            }
        }
    }

    private fun finishIfSilent() {
        if (queued > 0 || _ui.value.state == LiveState.OFF || _ui.value.state == LiveState.PAUSED) return
        if (streamDone) listen() else set { copy(state = LiveState.THINKING, level = 0f) }
    }

    fun interrupt() {
        if (_ui.value.state == LiveState.OFF) return
        cancelTurn()
        silentRounds = 0
        requestAudioFocus()
        set { copy(error = null) }
        listen()
    }

    private fun cancelTurn() {
        generation++
        turnJob?.cancel()
        turnJob = null
        tts?.stop()
        queued = 0
        streamDone = true
        chunker.reset()
        stopBargeMonitor()
        recognizer?.cancel()
    }

    fun pause(reason: String? = null) {
        cancelTurn()
        set { copy(state = LiveState.PAUSED, level = 0f, error = reason) }
    }

    fun toggleMute() {
        val muted = !_ui.value.muted
        set { copy(muted = muted) }
        if (muted) {
            stopBargeMonitor()
            if (_ui.value.state == LiveState.LISTENING) {
                recognizer?.cancel()
                set { copy(state = LiveState.PAUSED, level = 0f) }
            }
        } else if (_ui.value.state == LiveState.PAUSED) {
            requestAudioFocus()
            silentRounds = 0
            listen()
        }
    }

    companion object {
        internal const val SELF_AUDIO_FOCUS_GRACE_MS = 1800L

        /**
         * Only genuine permanent audio focus loss outside our own SpeechRecognizer/TTS startup
         * grace window pauses Live Mode. Transient/duck focus changes (including Android's own
         * SpeechRecognizer and TTS focus requests) must NOT self-pause the session.
         */
        internal fun shouldPauseForAudioFocusChange(
            change: Int,
            nowElapsedMs: Long,
            ignoreFocusLossUntilMs: Long,
            currentState: LiveState,
        ): Boolean {
            if (currentState == LiveState.OFF || currentState == LiveState.PAUSED) return false
            if (change != AudioManager.AUDIOFOCUS_LOSS) return false
            return nowElapsedMs >= ignoreFocusLossUntilMs
        }
    }

    fun stop() {
        cancelTurn()
        abandonAudioFocus()
        recognizer?.destroy()
        recognizer = null
        tts?.shutdown()
        tts = null
        ttsReady = false
        set { LiveUi() }
    }

    private fun startBargeMonitor() {
        stopBargeMonitor()
        bargeMonitor = BargeInMonitor {
            main.post { if (_ui.value.state == LiveState.SPEAKING) interrupt() }
        }.also { it.start() }
    }

    private fun stopBargeMonitor() {
        bargeMonitor?.stop()
        bargeMonitor = null
    }
}

private class BargeInMonitor(private val onSpeech: () -> Unit) {
    @Volatile
    private var running = false
    private var thread: Thread? = null

    @SuppressLint("MissingPermission")
    fun start() {
        running = true
        thread = Thread {
            val rate = 16_000
            val size = maxOf(
                AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT),
                3200,
            )
            val record = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    size * 2,
                )
            }.getOrNull() ?: return@Thread
            var aec: AcousticEchoCanceler? = null
            try {
                if (record.state != AudioRecord.STATE_INITIALIZED) return@Thread
                if (AcousticEchoCanceler.isAvailable()) {
                    aec = AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true }
                }
                record.startRecording()
                val frame = ShortArray(640)
                var floor = 0.0
                var frames = 0
                var loud = 0
                while (running) {
                    val n = record.read(frame, 0, frame.size)
                    if (n <= 0) break
                    var sum = 0.0
                    for (i in 0 until n) sum += frame[i].toDouble() * frame[i]
                    val rms = sqrt(sum / n)
                    frames++
                    if (frames <= 15) {
                        floor = maxOf(floor, rms)
                        continue
                    }
                    if (rms > maxOf(floor * 2.2, 1400.0)) loud++ else {
                        loud = 0
                        floor = floor * 0.95 + rms * 0.05
                    }
                    if (loud >= 7) {
                        onSpeech()
                        break
                    }
                }
            } finally {
                runCatching { record.stop() }
                record.release()
                aec?.release()
            }
        }.also { it.start() }
    }

    fun stop() {
        running = false
        thread = null
    }
}
