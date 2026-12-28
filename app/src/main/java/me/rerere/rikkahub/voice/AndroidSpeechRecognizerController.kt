package me.rerere.rikkahub.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import me.rerere.asr.ASRController
import me.rerere.asr.ASRState
import me.rerere.asr.ASRStatus
import me.rerere.asr.ASRVoiceTurn
import java.util.UUID

/**
 * Zero-setup [ASRController] backed by Android's built-in [SpeechRecognizer].
 * Supports `en-IN` / `hi-IN` (Hinglish), live partial transcripts, and clean turn completion
 * for hands-free voice mode when no cloud ASR provider is configured.
 */
class AndroidSpeechRecognizerController(
    private val context: Context,
    private val languageTagProvider: () -> String = { "en-IN" },
) : ASRController {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var onTranscriptChange: ((String) -> Unit)? = null
    private var currentTurnId: String = ""

    private val available: Boolean
        get() = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)

    private val mutableState = MutableStateFlow(
        ASRState(isAvailable = available)
    )
    override val state: StateFlow<ASRState> = mutableState.asStateFlow()

    override fun start(onTranscriptChange: (String) -> Unit) {
        this.onTranscriptChange = onTranscriptChange
        runOnMain {
            if (!available) {
                mutableState.update {
                    it.copy(
                        isAvailable = false,
                        status = ASRStatus.Error,
                        errorMessage = "Android speech recognition is not available on this device. Install Google app / Speech Services or add a cloud ASR provider.",
                    )
                }
                return@runOnMain
            }
            destroyRecognizer()
            currentTurnId = UUID.randomUUID().toString()
            val lang = languageTagProvider().ifBlank { "en-IN" }
            val instance = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
            if (instance == null) {
                mutableState.update {
                    it.copy(
                        status = ASRStatus.Error,
                        errorMessage = "Could not start Android SpeechRecognizer.",
                    )
                }
                return@runOnMain
            }
            recognizer = instance
            instance.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    mutableState.update {
                        it.copy(
                            isAvailable = true,
                            status = ASRStatus.Listening,
                            errorMessage = null,
                            transcript = "",
                            voiceTurn = ASRVoiceTurn(itemId = currentTurnId),
                        )
                    }
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {
                    val normalized = ((rmsdB + 2f) / 12f).coerceIn(0.05f, 1f)
                    mutableState.update { prev ->
                        prev.copy(amplitudes = (prev.amplitudes + normalized).takeLast(24))
                    }
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    mutableState.update {
                        it.copy(
                            status = ASRStatus.Stopping,
                            voiceTurn = it.voiceTurn.stopped(currentTurnId),
                        )
                    }
                }

                override fun onError(error: Int) {
                    val message = when (error) {
                        SpeechRecognizer.ERROR_AUDIO -> "Microphone audio error."
                        SpeechRecognizer.ERROR_CLIENT -> null
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required."
                        SpeechRecognizer.ERROR_NETWORK,
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network error during speech recognition."
                        SpeechRecognizer.ERROR_NO_MATCH -> "Koi awaaz samajh nahi aayi. Dobara try karo."
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer busy. Try again in a moment."
                        SpeechRecognizer.ERROR_SERVER -> "Speech recognition server error."
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Kuch sunai nahi diya."
                        else -> "Speech recognition error ($error)."
                    }
                    destroyRecognizer()
                    mutableState.update {
                        it.copy(
                            status = if (message == null) ASRStatus.Idle else ASRStatus.Error,
                            errorMessage = message,
                            voiceTurn = it.voiceTurn.stopped(currentTurnId).completed(currentTurnId, ""),
                        )
                    }
                }

                override fun onResults(results: Bundle?) {
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    destroyRecognizer()
                    onTranscriptChange?.invoke(text)
                    mutableState.update {
                        it.copy(
                            status = ASRStatus.Idle,
                            transcript = text,
                            errorMessage = null,
                            voiceTurn = it.voiceTurn.stopped(currentTurnId).completed(currentTurnId, text),
                        )
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (partial.isNotBlank()) {
                        onTranscriptChange?.invoke(partial)
                        mutableState.update {
                            it.copy(
                                status = ASRStatus.Listening,
                                transcript = partial,
                            )
                        }
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            mutableState.update {
                it.copy(
                    isAvailable = true,
                    status = ASRStatus.Connecting,
                    errorMessage = null,
                    transcript = "",
                    voiceTurn = ASRVoiceTurn(itemId = currentTurnId),
                )
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            }
            runCatching {
                instance.startListening(intent)
            }.onFailure { err ->
                destroyRecognizer()
                mutableState.update {
                    it.copy(
                        status = ASRStatus.Error,
                        errorMessage = err.message ?: "Failed to start SpeechRecognizer.",
                    )
                }
            }
        }
    }

    override fun pauseCapture() {
        runOnMain {
            runCatching { recognizer?.stopListening() }
        }
    }

    override fun stop() {
        runOnMain {
            runCatching { recognizer?.stopListening() }
            mutableState.update { it.copy(status = ASRStatus.Stopping) }
        }
    }

    override fun dispose() {
        onTranscriptChange = null
        runOnMain {
            destroyRecognizer()
            mutableState.update { ASRState(isAvailable = available) }
        }
    }

    private fun destroyRecognizer() {
        runCatching {
            recognizer?.cancel()
            recognizer?.destroy()
        }
        recognizer = null
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }
}
