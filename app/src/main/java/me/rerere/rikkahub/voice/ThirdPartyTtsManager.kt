package me.rerere.rikkahub.voice

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Base64
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import me.rerere.rikkahub.utils.SecretCipher
import me.rerere.tts.provider.providers.SpeechTextCleaner
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/* ------------------------------------------------------------------------------------------------
 * Model
 * ---------------------------------------------------------------------------------------------- */

enum class TtsProviderType(
    val displayName: String,
    val defaultBaseUrl: String,
    val defaultVoiceId: String,
    val defaultModel: String,
    /** Maximum characters sent in one synthesis request. */
    val maxChars: Int,
) {
    OPENAI("OpenAI", "https://api.openai.com", "onyx", "gpt-4o-mini-tts", 4000),
    ELEVENLABS("ElevenLabs", "https://api.elevenlabs.io", "JBFqnCBsd6RMkjVDRZzb", "eleven_multilingual_v2", 4000),
    AZURE_SPEECH(
        "Azure Speech",
        "https://centralindia.tts.speech.microsoft.com",
        "hi-IN-MadhurNeural",
        "",
        3000,
    ),
    SARVAM_AI("Sarvam AI", "https://api.sarvam.ai", "shubh", "bulbul:v3", 2500),
    CUSTOM_REST("Custom REST", "", "", "", 2000),
}

data class TtsProviderConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val type: TtsProviderType,
    val baseUrl: String = type.defaultBaseUrl,
    /** Plain text in memory only; [TtsProviderStore] encrypts it before persisting. */
    val apiKey: String = "",
    val voiceId: String = type.defaultVoiceId,
    val model: String = type.defaultModel,
    val languageCode: String = DEFAULT_LANGUAGE,
    val speechRate: Float = 1.0f,
    val pitch: Float = 1.0f,
    val customBodyTemplate: String = "",
    val customHeadersJson: String = "",
) {
    fun normalized(): TtsProviderConfig = copy(
        name = name.trim().ifEmpty { type.displayName },
        baseUrl = baseUrl.trim(),
        apiKey = apiKey.trim(),
        voiceId = voiceId.trim(),
        model = model.trim(),
        languageCode = languageCode.trim().ifEmpty { DEFAULT_LANGUAGE },
        speechRate = speechRate.sanitized(),
        pitch = pitch.sanitized(),
    )

    /** Returns a user-readable problem, or null when the config can be used. */
    fun validationError(): String? {
        val url = baseUrl.trim().ifEmpty { type.defaultBaseUrl }
        return when {
            url.isEmpty() -> "Base URL zaroori hai."
            url.toHttpUrlOrNull() == null -> "Base URL valid http(s) address nahi hai."
            type != TtsProviderType.CUSTOM_REST && apiKey.isBlank() -> "API key zaroori hai."
            type == TtsProviderType.ELEVENLABS && voiceId.isBlank() -> "Voice ID zaroori hai."
            type == TtsProviderType.CUSTOM_REST && customBodyTemplate.isBlank() ->
                "Custom REST ke liye JSON body template zaroori hai."
            customHeadersJson.isNotBlank() && parseHeaders(customHeadersJson) == null ->
                "Custom headers ek JSON object hona chahiye, jaise {\"X-Key\":\"value\"}."
            else -> null
        }
    }

    /** Never leak secrets through logs or crash reports. */
    override fun toString(): String = "TtsProviderConfig(id=$id, name=$name, type=$type)"

    companion object {
        const val DEFAULT_LANGUAGE = "hi-IN"
        const val MIN_TUNING = 0.5f
        const val MAX_TUNING = 2.0f
    }
}

private fun Float.sanitized(): Float =
    if (isNaN()) 1.0f else coerceIn(TtsProviderConfig.MIN_TUNING, TtsProviderConfig.MAX_TUNING)

private fun parseHeaders(json: String): Map<String, String>? = runCatching {
    (Json.parseToJsonElement(json) as JsonObject).mapValues { (_, value) ->
        (value as JsonPrimitive).contentOrNull.orEmpty()
    }
}.getOrNull()

/* ------------------------------------------------------------------------------------------------
 * Persistence
 * ---------------------------------------------------------------------------------------------- */

class TtsProviderStore private constructor(private val preferences: SharedPreferences) {

    /** Ciphertexts that could not be decrypted, kept so a transient Keystore error loses nothing. */
    private val unreadableKeys = HashMap<String, String>()
    private val unreadableHeaders = HashMap<String, String>()

    private val _providers = MutableStateFlow(load())
    val providers: StateFlow<List<TtsProviderConfig>> = _providers.asStateFlow()

    private val _activeProviderId = MutableStateFlow(
        preferences.getString(KEY_ACTIVE, null)?.takeIf { id -> _providers.value.any { it.id == id } },
    )

    /** null means the built-in Android System TTS. */
    val activeProviderId: StateFlow<String?> = _activeProviderId.asStateFlow()

    fun activeProvider(): TtsProviderConfig? =
        _providers.value.firstOrNull { it.id == _activeProviderId.value }

    @Synchronized
    fun add(config: TtsProviderConfig) {
        val value = config.normalized()
        save(_providers.value.filterNot { it.id == value.id } + value)
    }

    @Synchronized
    fun update(config: TtsProviderConfig) {
        val value = config.normalized()
        if (value.apiKey.isNotEmpty()) unreadableKeys.remove(value.id)
        if (value.customHeadersJson.isNotBlank()) unreadableHeaders.remove(value.id)
        save(_providers.value.map { if (it.id == value.id) value else it })
    }

    @Synchronized
    fun delete(id: String) {
        unreadableKeys.remove(id)
        unreadableHeaders.remove(id)
        if (_activeProviderId.value == id) setActive(null)
        save(_providers.value.filterNot { it.id == id })
    }

    @Synchronized
    fun setActive(id: String?) {
        val valid = id?.takeIf { wanted -> _providers.value.any { it.id == wanted } }
        preferences.edit().apply {
            if (valid == null) remove(KEY_ACTIVE) else putString(KEY_ACTIVE, valid)
        }.apply()
        _activeProviderId.value = valid
    }

    private fun save(list: List<TtsProviderConfig>) {
        val array = buildJsonArray {
            list.forEach { config ->
                val encrypted = if (config.apiKey.isEmpty()) {
                    unreadableKeys[config.id].orEmpty()
                } else {
                    SecretCipher.encrypt(config.apiKey)
                }
                val encryptedHeaders = if (config.customHeadersJson.isBlank()) {
                    unreadableHeaders[config.id].orEmpty()
                } else {
                    SecretCipher.encrypt(config.customHeadersJson)
                }
                add(
                    buildJsonObject {
                        put("id", config.id)
                        put("name", config.name)
                        put("type", config.type.name)
                        put("baseUrl", config.baseUrl)
                        put("apiKey", encrypted)
                        put("voiceId", config.voiceId)
                        put("model", config.model)
                        put("languageCode", config.languageCode)
                        put("speechRate", config.speechRate)
                        put("pitch", config.pitch)
                        put("customBodyTemplate", config.customBodyTemplate)
                        // Custom headers frequently carry secrets too.
                        put("customHeaders", encryptedHeaders)
                    },
                )
            }
        }
        preferences.edit().putString(KEY_PROVIDERS, array.toString()).apply()
        _providers.value = list
    }

    private fun load(): List<TtsProviderConfig> {
        val stored = preferences.getString(KEY_PROVIDERS, null) ?: return emptyList()
        val array = runCatching { Json.parseToJsonElement(stored) as JsonArray }.getOrNull()
            ?: return emptyList()
        return array.mapNotNull { element -> runCatching { decode(element as JsonObject) }.getOrNull() }
    }

    private fun decode(json: JsonObject): TtsProviderConfig {
        fun string(key: String): String = (json[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

        val id = string("id").ifEmpty { UUID.randomUUID().toString() }
        val type = TtsProviderType.valueOf(string("type"))
        val encryptedKey = string("apiKey")
        val apiKey = if (encryptedKey.isEmpty()) {
            ""
        } else {
            SecretCipher.decryptOrNull(encryptedKey)
                ?: "".also { unreadableKeys[id] = encryptedKey }
        }
        val headers = string("customHeaders")
        val decryptedHeaders = if (headers.isEmpty()) {
            ""
        } else {
            SecretCipher.decryptOrNull(headers)
                ?: "".also { unreadableHeaders[id] = headers }
        }

        return TtsProviderConfig(
            id = id,
            name = string("name"),
            type = type,
            baseUrl = string("baseUrl"),
            apiKey = apiKey,
            voiceId = string("voiceId"),
            model = string("model"),
            languageCode = string("languageCode"),
            speechRate = string("speechRate").toFloatOrNull() ?: 1.0f,
            pitch = string("pitch").toFloatOrNull() ?: 1.0f,
            customBodyTemplate = string("customBodyTemplate"),
            customHeadersJson = decryptedHeaders,
        ).normalized()
    }

    companion object {
        private const val PREFS_NAME = "third_party_tts"
        private const val KEY_PROVIDERS = "providers"
        private const val KEY_ACTIVE = "active_provider_id"

        @Volatile
        private var instance: TtsProviderStore? = null

        /** One instance per process so every screen and service observes the same flows. */
        fun get(context: Context): TtsProviderStore = instance ?: synchronized(this) {
            instance ?: TtsProviderStore(
                context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
            ).also { instance = it }
        }
    }
}

/* ------------------------------------------------------------------------------------------------
 * Playback
 * ---------------------------------------------------------------------------------------------- */

/**
 * The only [MediaPlayer] in the process. Starting a new session releases the previous player, so
 * native audio buffers never pile up on low-RAM devices. All player access is on the main thread.
 */
object TtsAudioPlayer {
    private val session = AtomicInteger()
    private var player: MediaPlayer? = null
    private var waiter: CancellableContinuation<Boolean>? = null

    /** Stops whatever is speaking and returns a token for the next utterance. */
    suspend fun newSession(): Int = withContext(Dispatchers.Main.immediate) {
        val token = session.incrementAndGet()
        release(completed = false)
        token
    }

    suspend fun stop() {
        newSession()
    }

    fun isCurrent(token: Int): Boolean = session.get() == token

    /**
     * Plays [file] and suspends until it ends. Returns false if another session took over.
     * Cancelling the caller stops playback immediately.
     */
    suspend fun play(file: File, speed: Float, pitch: Float, token: Int): Boolean =
        withContext(Dispatchers.Main.immediate) {
            if (!isCurrent(token)) return@withContext false
            release(completed = false)
            suspendCancellableCoroutine { continuation ->
                val mediaPlayer = MediaPlayer()
                player = mediaPlayer
                waiter = continuation
                continuation.invokeOnCancellation {
                    // Cancellation can arrive on any thread.
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        if (player === mediaPlayer) release(completed = false)
                    }
                }
                try {
                    mediaPlayer.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    mediaPlayer.setDataSource(file.absolutePath)
                    mediaPlayer.setOnPreparedListener { prepared ->
                        if (player !== prepared) return@setOnPreparedListener
                        try {
                            if (speed != 1.0f || pitch != 1.0f) {
                                // Some vendor decoders reject tuning; normal playback is the fallback.
                                runCatching {
                                    prepared.playbackParams =
                                        prepared.playbackParams.setSpeed(speed).setPitch(pitch)
                                }
                            }
                            prepared.start()
                        } catch (error: IllegalStateException) {
                            fail(prepared, "Audio start nahi ho paya.")
                        }
                    }
                    mediaPlayer.setOnCompletionListener { done ->
                        if (player === done) release(completed = true)
                    }
                    mediaPlayer.setOnErrorListener { failed, what, extra ->
                        fail(failed, "Audio play nahi hua (error $what/$extra).")
                        true
                    }
                    mediaPlayer.prepareAsync()
                } catch (error: Exception) {
                    fail(mediaPlayer, "Audio file play nahi ho saki: ${error.message}")
                }
            }
        }

    private fun fail(source: MediaPlayer, message: String) {
        if (player !== source) return
        val pending = waiter
        waiter = null
        release(completed = false)
        if (pending?.isActive == true) pending.resumeWithException(IOException(message))
    }

    private fun release(completed: Boolean) {
        player?.let { current ->
            current.setOnPreparedListener(null)
            current.setOnCompletionListener(null)
            current.setOnErrorListener(null)
            runCatching { current.reset() }
            current.release()
        }
        player = null
        val pending = waiter
        waiter = null
        if (pending?.isActive == true) pending.resume(completed)
    }
}

/* ------------------------------------------------------------------------------------------------
 * Engine
 * ---------------------------------------------------------------------------------------------- */

class ThirdPartyTtsEngine(okHttpClient: OkHttpClient) {

    // Shares the app's connection pool. Redirects are off so API keys never follow to another host.
    private val client = okHttpClient.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /**
     * Synthesizes one request's worth of text. Use [speak] or [chunkForSpeech] for long answers.
     * The caller owns the returned file; stale files are also purged automatically.
     */
    suspend fun synthesizeToTempFile(context: Context, config: TtsProviderConfig, text: String): File {
        val settings = config.normalized()
        settings.validationError()?.let { throw IllegalArgumentException(it) }
        val spoken = SpeechTextCleaner.cleanForSpeech(text)
        require(spoken.isNotEmpty()) { "Bolne layak koi text nahi mila." }
        require(spoken.length <= settings.type.maxChars) {
            "Text ${settings.type.maxChars} characters se lamba hai; speak() ya chunkForSpeech() use karein."
        }
        return synthesizeCleaned(context.applicationContext, settings, spoken)
    }

    /** Splits cleaned text at sentence boundaries to respect the provider's request limit. */
    fun chunkForSpeech(config: TtsProviderConfig, text: String): List<String> =
        split(SpeechTextCleaner.cleanForSpeech(text), config.type.maxChars)

    /** Synthesizes and plays [text] chunk by chunk, deleting each temp file after playback. */
    suspend fun speak(context: Context, config: TtsProviderConfig, text: String) {
        val settings = config.normalized()
        settings.validationError()?.let { throw IllegalArgumentException(it) }
        val chunks = chunkForSpeech(settings, text)
        require(chunks.isNotEmpty()) { "Bolne layak koi text nahi mila." }

        val token = TtsAudioPlayer.newSession()
        for (chunk in chunks) {
            if (!TtsAudioPlayer.isCurrent(token)) return
            val file = synthesizeCleaned(context.applicationContext, settings, chunk)
            try {
                if (!play(file, settings, token)) return
            } finally {
                file.delete()
            }
        }
    }

    /** Plays a synthesized file, applying whatever rate/pitch the provider could not. */
    suspend fun play(file: File, config: TtsProviderConfig): Boolean =
        play(file, config.normalized(), TtsAudioPlayer.newSession())

    suspend fun stop() = TtsAudioPlayer.stop()

    private suspend fun play(file: File, config: TtsProviderConfig, token: Int): Boolean =
        TtsAudioPlayer.play(
            file = file,
            speed = (config.speechRate / providerRate(config)).sanitized(),
            pitch = (config.pitch / providerPitch(config)).sanitized(),
            token = token,
        )

    /** The speed factor already baked into the provider's audio. */
    private fun providerRate(config: TtsProviderConfig): Float = when (config.type) {
        // Only the tts-1 family honours "speed"; newer speech models ignore or reject it.
        TtsProviderType.OPENAI -> if (supportsOpenAiSpeed(config)) config.speechRate else 1.0f
        TtsProviderType.ELEVENLABS ->
            if (supportsElevenLabsSpeed(config)) config.speechRate.coerceIn(0.7f, 1.2f) else 1.0f
        TtsProviderType.AZURE_SPEECH, TtsProviderType.SARVAM_AI -> config.speechRate
        TtsProviderType.CUSTOM_REST -> 1.0f
    }

    private fun providerPitch(config: TtsProviderConfig): Float =
        if (config.type == TtsProviderType.AZURE_SPEECH) azurePitch(config) else 1.0f

    private fun supportsOpenAiSpeed(config: TtsProviderConfig) = config.model.startsWith("tts-1")

    private fun supportsElevenLabsSpeed(config: TtsProviderConfig) =
        !config.model.startsWith("eleven_v3") && !config.model.startsWith("eleven_v4")

    private fun azurePitch(config: TtsProviderConfig) = config.pitch.coerceIn(0.5f, 1.5f)

    private suspend fun synthesizeCleaned(context: Context, config: TtsProviderConfig, text: String): File {
        val directory = withContext(Dispatchers.IO) { prepareTempDirectory(context) }
        val request = buildRequest(config, text)
        return execute(request, config, directory)
    }

    /* ---------------------------------------- Requests ---------------------------------------- */

    private fun buildRequest(config: TtsProviderConfig, text: String): Request = when (config.type) {
        TtsProviderType.OPENAI -> openAiRequest(config, text)
        TtsProviderType.ELEVENLABS -> elevenLabsRequest(config, text)
        TtsProviderType.AZURE_SPEECH -> azureRequest(config, text)
        TtsProviderType.SARVAM_AI -> sarvamRequest(config, text)
        TtsProviderType.CUSTOM_REST -> customRequest(config, text)
    }

    private fun openAiRequest(config: TtsProviderConfig, text: String): Request {
        val body = buildJsonObject {
            put("model", config.model.ifEmpty { config.type.defaultModel })
            put("input", text)
            put("voice", config.voiceId.ifEmpty { config.type.defaultVoiceId })
            put("response_format", "mp3")
            if (supportsOpenAiSpeed(config)) put("speed", config.speechRate)
        }
        return jsonRequest(config, endpoint(config, "/v1/audio/speech"), body.toString())
            .header("Authorization", "Bearer ${config.apiKey}")
            .withCustomHeaders(config)
            .build()
    }

    private fun elevenLabsRequest(config: TtsProviderConfig, text: String): Request {
        val model = config.model.ifEmpty { config.type.defaultModel }
        val body = buildJsonObject {
            put("text", text)
            put("model_id", model)
            // language_code is only accepted by the low-latency v2.5 models.
            if (model.endsWith("_v2_5")) put("language_code", config.languageCode.substringBefore('-'))
            putJsonObject("voice_settings") {
                put("stability", 0.5f)
                put("similarity_boost", 0.75f)
                if (supportsElevenLabsSpeed(config)) put("speed", providerRate(config))
            }
        }
        val root = endpoint(config, "/v1/text-to-speech").toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Base URL valid nahi hai.")
        val url = root.newBuilder()
            .addPathSegment(config.voiceId)
            .addQueryParameter("output_format", "mp3_44100_64")
            .build()
        return jsonRequest(config, url.toString(), body.toString())
            .header("xi-api-key", config.apiKey)
            .withCustomHeaders(config)
            .build()
    }

    private fun azureRequest(config: TtsProviderConfig, text: String): Request {
        var base = config.baseUrl.ifEmpty { config.type.defaultBaseUrl }.trimEnd('/')
        // The Azure portal shows the generic regional endpoint; speech synthesis uses the tts host.
        base = base.replace(".api.cognitive.microsoft.com", ".tts.speech.microsoft.com")
        val url = if (base.endsWith("/cognitiveservices/v1")) base else "$base/cognitiveservices/v1"
        val voice = config.voiceId.ifEmpty { config.type.defaultVoiceId }
        val rate = percentChange(config.speechRate)
        val pitch = percentChange(azurePitch(config))
        val ssml = "<speak version=\"1.0\" xmlns=\"http://www.w3.org/2001/10/synthesis\" " +
            "xml:lang=\"${escapeXml(config.languageCode)}\">" +
            "<voice name=\"${escapeXml(voice)}\">" +
            "<prosody rate=\"$rate\" pitch=\"$pitch\">${escapeXml(text)}</prosody>" +
            "</voice></speak>"
        return Request.Builder()
            .url(url)
            .post(ssml.toByteArray(Charsets.UTF_8).toRequestBody("application/ssml+xml".toMediaType()))
            .header("Ocp-Apim-Subscription-Key", config.apiKey)
            .header("X-Microsoft-OutputFormat", "audio-24khz-48kbitrate-mono-mp3")
            .header("User-Agent", "RikkaHub-TTS")
            .withCustomHeaders(config)
            .build()
    }

    private fun sarvamRequest(config: TtsProviderConfig, text: String): Request {
        // bulbul:v1/v2 are retired; their speakers do not exist on v3, so map them to a v3 male voice.
        val model = config.model
            .takeUnless { it.isEmpty() || it == "bulbul:v1" || it == "bulbul:v2" }
            ?: config.type.defaultModel
        val speaker = config.voiceId.lowercase()
            .takeUnless { it.isEmpty() || (model == "bulbul:v3" && it in LEGACY_SARVAM_SPEAKERS) }
            ?: config.type.defaultVoiceId
        val body = buildJsonObject {
            put("text", text)
            put("target_language_code", config.languageCode)
            put("speaker", speaker)
            put("model", model)
            put("pace", config.speechRate)
            put("speech_sample_rate", 22050)
            put("output_audio_codec", "wav")
        }
        return jsonRequest(config, endpoint(config, "/text-to-speech"), body.toString())
            .header("api-subscription-key", config.apiKey)
            .withCustomHeaders(config)
            .build()
    }

    private fun customRequest(config: TtsProviderConfig, text: String): Request {
        val values = mapOf(
            "text" to text,
            "voice" to config.voiceId,
            "model" to config.model,
            "lang" to config.languageCode,
        )
        // Single pass, so placeholder-like content inside the spoken text is never expanded.
        val body = PLACEHOLDER.replace(config.customBodyTemplate) { match ->
            JsonPrimitive(values.getValue(match.groupValues[1])).toString().removeSurrounding("\"")
        }
        require(runCatching { Json.parseToJsonElement(body) }.isSuccess) {
            "Body template valid JSON nahi hai. Placeholders quotes ke andar likhein: \"{{text}}\"."
        }
        val builder = jsonRequest(config, config.baseUrl, body)
        if (config.apiKey.isNotEmpty()) builder.header("Authorization", "Bearer ${config.apiKey}")
        return builder.withCustomHeaders(config).build()
    }

    private fun jsonRequest(config: TtsProviderConfig, url: String, body: String): Request.Builder {
        require(url.toHttpUrlOrNull() != null) { "${config.type.displayName}: URL valid nahi hai." }
        // A byte body keeps OkHttp from appending a charset that strict APIs reject.
        return Request.Builder()
            .url(url)
            .post(body.toByteArray(Charsets.UTF_8).toRequestBody("application/json".toMediaType()))
    }

    private fun Request.Builder.withCustomHeaders(config: TtsProviderConfig): Request.Builder {
        if (config.customHeadersJson.isNotBlank()) {
            parseHeaders(config.customHeadersJson)?.forEach { (name, value) -> header(name, value) }
        }
        return this
    }

    /** Accepts a bare host, a host ending in /v1, or the full endpoint URL. */
    private fun endpoint(config: TtsProviderConfig, path: String): String {
        val base = config.baseUrl.ifEmpty { config.type.defaultBaseUrl }.trimEnd('/')
        return when {
            base.endsWith(path) -> base
            base.endsWith("/v1") && path.startsWith("/v1/") -> base + path.removePrefix("/v1")
            else -> base + path
        }
    }

    /* ---------------------------------------- Responses --------------------------------------- */

    private suspend fun execute(request: Request, config: TtsProviderConfig, directory: File): File =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(IOException("Network error: ${e.message}", e))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    val part = File(directory, "tts_${UUID.randomUUID()}.part")
                    try {
                        val audio = response.use { handleResponse(it, config, part) }
                        if (continuation.isActive) continuation.resume(audio) else audio.delete()
                    } catch (error: Throwable) {
                        // Includes OutOfMemoryError: on a 2 GB device fail the request, not the app.
                        part.delete()
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                }
            })
        }

    private fun handleResponse(response: Response, config: TtsProviderConfig, part: File): File {
        if (!response.isSuccessful) {
            var detail = runCatching { response.peekBody(2048).string() }.getOrDefault("").trim()
            if (config.apiKey.isNotEmpty()) detail = detail.replace(config.apiKey, "***")
            throw IOException("${config.type.displayName} HTTP ${response.code}: ${detail.take(300)}")
        }
        val body = response.body ?: throw IOException("Server se empty response aaya.")
        val contentType = response.header("Content-Type").orEmpty().lowercase()
        val isJson = when (config.type) {
            TtsProviderType.SARVAM_AI -> true
            TtsProviderType.CUSTOM_REST -> "json" in contentType || looksLikeJson(response)
            else -> false
        }

        if (isJson) {
            val source = body.source()
            if (source.request(MAX_RESPONSE_BYTES + 1)) throw IOException("Audio response bahut bada hai.")
            val encoded = findBase64Audio(Json.parseToJsonElement(source.readUtf8()))
                ?: throw IOException("JSON response mein base64 audio nahi mila.")
            val bytes = try {
                Base64.decode(encoded, Base64.DEFAULT)
            } catch (error: IllegalArgumentException) {
                throw IOException("Base64 audio corrupt hai.", error)
            }
            part.writeBytes(bytes)
        } else {
            if (contentType.startsWith("text/")) throw IOException("Audio ki jagah text response aaya.")
            body.byteStream().use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(8 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_RESPONSE_BYTES) throw IOException("Audio response bahut bada hai.")
                        output.write(buffer, 0, count)
                    }
                }
            }
        }

        if (part.length() == 0L) throw IOException("Server se empty audio aaya.")
        val result = File(part.parentFile, "${part.nameWithoutExtension}.${audioExtension(part)}")
        if (!part.renameTo(result)) throw IOException("Temp audio file save nahi hui.")
        return result
    }

    private fun looksLikeJson(response: Response): Boolean {
        val head = response.peekBody(64).string().trimStart()
        return head.startsWith("{\"") || head.startsWith("[{") || head.startsWith("{\n")
    }

    /** Finds base64 audio in the common response shapes (audios[0], audioContent, data.audio...). */
    private fun findBase64Audio(element: JsonElement, depth: Int = 0): String? {
        if (depth > 4) return null
        return when (element) {
            is JsonPrimitive -> element.contentOrNull
                ?.takeIf { element.isString }
                ?.let { if (it.startsWith("data:")) it.substringAfter(',') else it }
                ?.takeIf { it.length > 64 && BASE64_HEAD.matches(it.take(64)) }
            is JsonArray -> element.firstOrNull()?.let { findBase64Audio(it, depth + 1) }
            is JsonObject -> AUDIO_KEYS.firstNotNullOfOrNull { key ->
                element[key]?.let { findBase64Audio(it, depth + 1) }
            }
        }
    }

    private fun audioExtension(file: File): String {
        val header = ByteArray(12)
        val read = file.inputStream().use { it.read(header) }
        val text = String(header, 0, read.coerceAtLeast(0), Charsets.ISO_8859_1)
        return when {
            text.startsWith("RIFF") -> "wav"
            text.startsWith("OggS") -> "ogg"
            text.startsWith("fLaC") -> "flac"
            text.length >= 8 && text.substring(4, 8) == "ftyp" -> "m4a"
            else -> "mp3"
        }
    }

    /* ----------------------------------------- Helpers ---------------------------------------- */

    private fun prepareTempDirectory(context: Context): File {
        val directory = File(context.cacheDir, "tts_temp")
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("TTS cache folder nahi bana.")
        val expiry = System.currentTimeMillis() - TEMP_FILE_TTL_MS
        directory.listFiles().orEmpty()
            .sortedByDescending { it.lastModified() }
            .forEachIndexed { index, file ->
                // In-flight .part files are only removed once they are clearly abandoned.
                val surplus = index >= MAX_TEMP_FILES && file.extension != "part"
                if (surplus || file.lastModified() < expiry) file.delete()
            }
        return directory
    }

    private fun split(text: String, limit: Int): List<String> {
        val chunks = ArrayList<String>()
        var rest = text.trim()
        while (rest.length > limit) {
            val window = rest.substring(0, limit)
            var cut = window.indexOfLast { it in ".!?।॥" } + 1
            if (cut < limit / 2) cut = window.lastIndexOf(' ')
            if (cut <= 0) {
                cut = if (Character.isHighSurrogate(window.last())) limit - 1 else limit
            }
            chunks.add(rest.substring(0, cut).trim())
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) chunks.add(rest)
        return chunks
    }

    private fun percentChange(multiplier: Float): String {
        val percent = Math.round((multiplier - 1.0f) * 100)
        return if (percent >= 0) "+$percent%" else "$percent%"
    }

    private fun escapeXml(value: String): String = buildString(value.length) {
        value.forEach { char ->
            when {
                char == '&' -> append("&amp;")
                char == '<' -> append("&lt;")
                char == '>' -> append("&gt;")
                char == '"' -> append("&quot;")
                char == '\'' -> append("&apos;")
                char < ' ' && char != '\n' && char != '\t' -> append(' ')
                else -> append(char)
            }
        }
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 16L * 1024 * 1024
        const val MAX_TEMP_FILES = 6
        const val TEMP_FILE_TTL_MS = 10 * 60 * 1000L
        val LEGACY_SARVAM_SPEAKERS = setOf(
            "abhilash", "arvind", "karun", "hitesh", "amol", "amartya",
            "anushka", "manisha", "vidya", "arya", "meera", "pavithra", "maitreyi",
        )
        val AUDIO_KEYS = listOf(
            "audios", "audio", "audioContent", "audio_content", "audio_base64", "audioBase64",
            "b64_json", "data", "result", "output",
        )
        val PLACEHOLDER = Regex("""\{\{\s*(text|voice|model|lang)\s*\}\}""")
        val BASE64_HEAD = Regex("""[A-Za-z0-9+/=_\-\r\n]+""")
    }
}
