package me.rerere.tts.provider.providers

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.suspendCancellableCoroutine
import me.rerere.common.android.appTempFolder
import me.rerere.tts.model.AudioChunk
import me.rerere.tts.model.TTSRequest
import me.rerere.tts.provider.TTSProvider
import me.rerere.tts.provider.TTSProviderSetting
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val TAG = "SystemTTSProvider"
private val LIKELY_MALE_VOICE_IDS = listOf("hi-in-x-hid", "hi-in-x-hie", "en-in-x-end", "en-in-x-ene")

class SystemTTSProvider : TTSProvider<TTSProviderSetting.SystemTTS> {
    override fun generateSpeech(
        context: Context,
        providerSetting: TTSProviderSetting.SystemTTS,
        request: TTSRequest
    ): Flow<AudioChunk> = flow {
        val cleanedText = SpeechTextCleaner.cleanForSpeech(request.text)
        if (cleanedText.isBlank()) {
            Log.i(TAG, "generateSpeech: skipping empty text after SpeechTextCleaner")
            return@flow
        }
        val audioData = suspendCancellableCoroutine<ByteArray> { continuation ->
            var tts: TextToSpeech? = null
            val listener = TextToSpeech.OnInitListener { status ->
                try {
                    if (status == TextToSpeech.SUCCESS) {
                        val ttsInstance = tts ?: error("TextToSpeech instance is null")

                        // Hindi text (and by default) gets hi-IN; Latin-only text gets en-IN.
                        val wantsHindi = cleanedText.any { it in '\u0900'..'\u097F' } ||
                            Locale.getDefault().language == "hi"
                        val primaryTag = if (wantsHindi) "hi-IN" else "en-IN"
                        val preferredVoice = runCatching {
                            ttsInstance.voices.orEmpty()
                                .filter { voice ->
                                    val tag = voice.locale.toLanguageTag()
                                    (tag.equals("hi-IN", true) || tag.equals("en-IN", true)) &&
                                        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in voice.features.orEmpty()
                                }
                                .sortedWith(
                                    compareByDescending<android.speech.tts.Voice> {
                                        it.locale.toLanguageTag().equals(primaryTag, true)
                                    }
                                        // Android exposes no gender; these Google voice ids are a best-effort male guess.
                                        .thenByDescending { voice -> LIKELY_MALE_VOICE_IDS.any { it in voice.name } }
                                        .thenBy { it.isNetworkConnectionRequired }
                                )
                                .firstOrNull()
                        }.getOrNull()

                        // setLanguage resets the voice, so it must come before setVoice.
                        val locale = preferredVoice?.locale ?: Locale.forLanguageTag(primaryTag)
                        val langResult = ttsInstance.setLanguage(locale)
                        if (langResult == TextToSpeech.LANG_MISSING_DATA ||
                            langResult == TextToSpeech.LANG_NOT_SUPPORTED
                        ) {
                            Log.w(TAG, "generateSpeech: Language $locale not supported")
                            ttsInstance.setLanguage(Locale.getDefault())
                        }
                        preferredVoice?.let { runCatching { ttsInstance.voice = it } }

                        // Set speech parameters
                        ttsInstance.setSpeechRate(providerSetting.speechRate)
                        ttsInstance.setPitch(providerSetting.pitch)

                        // Unique temp file avoids collisions during concurrent prefetch.
                        val tempDir = context.appTempFolder
                        val utteranceId = UUID.randomUUID().toString()
                        val audioFile = File(tempDir, "tts_$utteranceId.wav")

                        ttsInstance.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {
                                Log.i(TAG, "onStart: TTS engine started!")
                            }

                            override fun onDone(utteranceId: String?) {
                                try {
                                    if (audioFile.exists()) {
                                        val audioData = audioFile.readBytes()
                                        if (continuation.isActive) continuation.resume(audioData)
                                    } else {
                                        if (continuation.isActive) continuation.resumeWithException(
                                            Exception("Failed to generate audio file")
                                        )
                                    }
                                } catch (e: Exception) {
                                    if (continuation.isActive) continuation.resumeWithException(e)
                                } finally {
                                    runCatching { audioFile.delete() }
                                    ttsInstance.shutdown()
                                }
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                Log.e(TAG, "onError: TTS synthesis failed!")
                                runCatching { audioFile.delete() }
                                if (continuation.isActive) continuation.resumeWithException(
                                    Exception("TTS synthesis failed")
                                )
                                ttsInstance.shutdown()
                            }

                            override fun onError(utteranceId: String?, errorCode: Int) {
                                Log.e(TAG, "onError: TTS synthesis failed (code=$errorCode)!")
                                runCatching { audioFile.delete() }
                                if (continuation.isActive) continuation.resumeWithException(
                                    Exception("TTS synthesis failed (code=$errorCode)")
                                )
                                ttsInstance.shutdown()
                            }

                            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                                runCatching { audioFile.delete() }
                                if (continuation.isActive) continuation.resumeWithException(
                                    Exception("TTS synthesis stopped")
                                )
                                ttsInstance.shutdown()
                            }
                        })

                        val result = ttsInstance.synthesizeToFile(
                            cleanedText,
                            null,
                            audioFile,
                            utteranceId
                        )

                        if (result != TextToSpeech.SUCCESS) {
                            runCatching { audioFile.delete() }
                            if (continuation.isActive) continuation.resumeWithException(
                                Exception("Failed to start TTS synthesis")
                            )
                            ttsInstance.shutdown()
                        }
                    } else {
                        if (continuation.isActive) continuation.resumeWithException(
                            Exception("Failed to initialize TextToSpeech engine")
                        )
                    }
                } catch (e: Exception) {
                    runCatching { tts?.shutdown() }
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
            }
            tts = TextToSpeech(context, listener)

            continuation.invokeOnCancellation {
                runCatching { tts?.shutdown() }
            }
        }

        emit(
            AudioChunk(
                data = audioData,
                format = me.rerere.tts.model.AudioFormat.WAV,
                isLast = true,
                metadata = mapOf(
                    "provider" to "system",
                    "speechRate" to providerSetting.speechRate.toString(),
                    "pitch" to providerSetting.pitch.toString()
                )
            )
        )
    }
}
