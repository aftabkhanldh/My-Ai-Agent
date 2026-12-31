package me.rerere.rikkahub.data.media

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.rikkahub.utils.SecretCipher
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit

@Serializable
enum class MediaProviderType(
    val defaultBaseUrl: String,
    val defaultModel: String,
    val defaultSize: String,
) {
    OPENAI_IMAGES(
        defaultBaseUrl = "https://api.openai.com",
        defaultModel = "gpt-image-1",
        defaultSize = "1024x1024",
    ),
    GOOGLE_IMAGEN(
        defaultBaseUrl = "https://generativelanguage.googleapis.com",
        defaultModel = "imagen-3.0-generate-002",
        defaultSize = "1024x1024",
    ),
    FLUX_TOGETHER(
        defaultBaseUrl = "https://api.together.xyz",
        defaultModel = "black-forest-labs/Flux.1-schnell",
        defaultSize = "1024x1024",
    ),
    OPENROUTER_IMAGE(
        defaultBaseUrl = "https://openrouter.ai",
        defaultModel = "openai/gpt-image-1",
        defaultSize = "1024x1024",
    ),
    CUSTOM_REST(
        defaultBaseUrl = "https://example.com",
        defaultModel = "custom-image-model",
        defaultSize = "1024x1024",
    ),
}

/**
 * apiKey is encrypted by [MediaProviderStore] before it is written to SharedPreferences.
 * Plaintext is accepted here only for callers that construct a config directly.
 */
@Serializable
data class MediaProviderConfig(
    val id: String = "",
    val name: String = "",
    val type: MediaProviderType = MediaProviderType.OPENAI_IMAGES,
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
    val defaultSize: String = "1024x1024",
    val customBodyTemplate: String = "",
    val customHeadersJson: String = "",
) {
    companion object {
        fun forType(type: MediaProviderType, id: String = UUID.randomUUID().toString()): MediaProviderConfig {
            return MediaProviderConfig(
                id = id,
                name = type.name,
                model = type.defaultModel,
                type = type,
                baseUrl = type.defaultBaseUrl,
                defaultSize = type.defaultSize,
                customBodyTemplate = if (type == MediaProviderType.CUSTOM_REST) {
                    DEFAULT_CUSTOM_BODY_TEMPLATE
                } else {
                    ""
                },
                customHeadersJson = if (type == MediaProviderType.CUSTOM_REST) "{}" else "",
            )
        }
    }
}

@Serializable
data class GeneratedAsset(
    val id: String = "",
    val fileName: String = "",
    val filePath: String = "",
    val prompt: String = "",
    val providerName: String = "",
    val model: String = "",
    val size: String = "",
    val createdAtMs: Long = 0L,
)

class MediaProviderStore private constructor(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val _providers = MutableStateFlow<List<MediaProviderConfig>>(emptyList())
    private val _activeProviderId = MutableStateFlow<String?>(null)

    val providers: StateFlow<List<MediaProviderConfig>> = _providers
    val activeProviderId: StateFlow<String?> = _activeProviderId

    init {
        load()
    }

    @Synchronized
    private fun load() {
        val stored = preferences.getString(PROVIDERS_KEY, null)
        val loaded = if (stored.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching {
                mediaJson.decodeFromString(ListSerializer(MediaProviderConfig.serializer()), stored)
            }.getOrElse {
                Log.w(TAG, "Could not decode stored media providers")
                emptyList()
            }
        }
        _providers.value = loaded
        val active = preferences.getString(ACTIVE_PROVIDER_KEY, null)
        _activeProviderId.value = active?.takeIf { id -> loaded.any { it.id == id } }
    }

    @Synchronized
    fun addProvider(config: MediaProviderConfig): MediaProviderConfig {
        val normalized = normalizeForStorage(config)
        require(_providers.value.none { it.id == normalized.id }) { "Provider id already exists" }
        val updated = _providers.value + normalized
        _providers.value = updated
        persistProviders()
        return normalized
    }

    @Synchronized
    fun updateProvider(config: MediaProviderConfig): MediaProviderConfig {
        val index = _providers.value.indexOfFirst { it.id == config.id }
        require(index >= 0) { "Provider does not exist" }
        val existing = _providers.value[index]
        val normalized = normalizeForStorage(config, existing)
        val updated = _providers.value.toMutableList().apply { set(index, normalized) }
        _providers.value = updated
        persistProviders()
        return normalized
    }

    @Synchronized
    fun deleteProvider(providerId: String): Boolean {
        val updated = _providers.value.filterNot { it.id == providerId }
        if (updated.size == _providers.value.size) return false
        _providers.value = updated
        persistProviders()
        if (_activeProviderId.value == providerId) {
            val newActive = updated.firstOrNull()?.id
            _activeProviderId.value = newActive
            preferences.edit().putString(ACTIVE_PROVIDER_KEY, newActive).apply()
        }
        return true
    }

    @Synchronized
    fun setActive(providerId: String?) {
        if (providerId != null && _providers.value.none { it.id == providerId }) {
            throw IllegalArgumentException("Provider does not exist")
        }
        _activeProviderId.value = providerId
        preferences.edit().putString(ACTIVE_PROVIDER_KEY, providerId).apply()
    }

    fun activeProvider(): MediaProviderConfig? {
        val activeId = _activeProviderId.value ?: return null
        return _providers.value.firstOrNull { it.id == activeId }
    }

    fun providerById(providerId: String): MediaProviderConfig? {
        return _providers.value.firstOrNull { it.id == providerId }
    }

    @Synchronized
    private fun normalizeForStorage(
        config: MediaProviderConfig,
        existing: MediaProviderConfig? = null,
    ): MediaProviderConfig {
        val type = config.type
        val id = config.id.ifBlank { existing?.id ?: UUID.randomUUID().toString() }
        val apiKey = when {
            config.apiKey.isBlank() && existing?.apiKey?.isNotBlank() == true -> existing.apiKey
            config.apiKey.isBlank() -> ""
            SecretCipher.isEncrypted(config.apiKey.trim()) -> config.apiKey.trim()
            else -> SecretCipher.encrypt(config.apiKey.trim())
        }
        return config.copy(
            id = id,
            name = config.name.trim().ifEmpty { type.name },
            baseUrl = config.baseUrl.trim().ifEmpty { type.defaultBaseUrl },
            model = config.model.trim().ifEmpty { type.defaultModel },
            defaultSize = config.defaultSize.trim().ifEmpty { type.defaultSize },
            apiKey = apiKey,
            customBodyTemplate = config.customBodyTemplate.ifBlank {
                if (type == MediaProviderType.CUSTOM_REST) DEFAULT_CUSTOM_BODY_TEMPLATE else ""
            },
            customHeadersJson = config.customHeadersJson.ifBlank { "{}" },
        )
    }

    @Synchronized
    private fun persistProviders() {
        val encoded = mediaJson.encodeToString(ListSerializer(MediaProviderConfig.serializer()), _providers.value)
        preferences.edit().putString(PROVIDERS_KEY, encoded).apply()
    }

    companion object {
        private const val TAG = "MediaProviderStore"
        private const val PREFERENCES_NAME = "media_provider_store"
        private const val PROVIDERS_KEY = "providers"
        private const val ACTIVE_PROVIDER_KEY = "active_provider_id"

        @Volatile
        private var instance: MediaProviderStore? = null

        fun getInstance(context: Context): MediaProviderStore {
            return instance ?: synchronized(this) {
                instance ?: MediaProviderStore(context.applicationContext).also { instance = it }
            }
        }
    }
}

object MediaAssetStore {
    private const val DIRECTORY_NAME = "media_assets"

    @Synchronized
    fun saveAsset(
        context: Context,
        bytes: ByteArray,
        prompt: String,
        providerName: String,
        model: String,
        size: String,
    ): GeneratedAsset {
        require(bytes.isNotEmpty()) { "Image bytes must not be empty" }
        val extension = detectImageExtension(bytes)
            ?: throw IOException("Unsupported or invalid image data")
        val directory = File(context.filesDir, DIRECTORY_NAME).apply {
            if (!exists() && !mkdirs()) throw IOException("Could not create media_assets directory")
        }
        val id = UUID.randomUUID().toString()
        val fileName = "ruak_${System.currentTimeMillis()}_${id.take(8)}.$extension"
        val imageFile = File(directory, fileName)
        val sidecar = File(directory, "$id.json")
        val asset = GeneratedAsset(
            id = id,
            fileName = fileName,
            filePath = imageFile.absolutePath,
            prompt = prompt,
            providerName = providerName,
            model = model,
            size = size,
            createdAtMs = System.currentTimeMillis(),
        )
        var completed = false
        try {
            imageFile.outputStream().buffered().use { it.write(bytes) }
            val metadata = mediaJson.encodeToString(GeneratedAsset.serializer(), asset)
            sidecar.outputStream().buffered().use { it.write(metadata.toByteArray(Charsets.UTF_8)) }
            completed = true
        } finally {
            if (!completed) {
                imageFile.delete()
                sidecar.delete()
            }
        }
        return asset
    }

    fun listAssets(context: Context): List<GeneratedAsset> {
        val directory = File(context.filesDir, DIRECTORY_NAME)
        val sidecars = directory.listFiles { file ->
            file.isFile && file.extension.equals("json", ignoreCase = true)
        } ?: return emptyList()
        return sidecars.mapNotNull { sidecar ->
            runCatching {
                val asset = mediaJson.decodeFromString(GeneratedAsset.serializer(), sidecar.readText())
                if (File(asset.filePath).isFile) asset else null
            }.getOrNull()
        }.sortedByDescending { it.createdAtMs }
    }

    @Synchronized
    fun deleteAsset(context: Context, asset: GeneratedAsset): Boolean {
        return try {
            val directory = File(context.filesDir, DIRECTORY_NAME).canonicalFile
            val image = File(asset.filePath).canonicalFile
            if (image.parentFile != directory) return false
            val sidecar = File(directory, "${asset.id}.json").canonicalFile
            image.delete()
            sidecar.delete()
            !image.exists() && !sidecar.exists()
        } catch (e: Exception) {
            false
        }
    }

    fun exportAssetToDownloads(context: Context, asset: GeneratedAsset): String {
        val source = File(asset.filePath)
        if (!source.isFile) throw IOException("Generated image no longer exists")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return exportUsingMediaStore(context, source, asset.fileName)
        }
        val externalDownloads = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: throw IOException("External downloads directory is unavailable")
        val directory = File(externalDownloads, "RUAK").apply {
            if (!exists() && !mkdirs()) throw IOException("Could not create Downloads/RUAK")
        }
        val target = uniqueFile(directory, asset.fileName)
        try {
            copyFile(source, target)
        } catch (t: Throwable) {
            target.delete()
            throw t
        }
        return target.absolutePath
    }

    @Suppress("NewApi")
    private fun exportUsingMediaStore(context: Context, source: File, fileName: String): String {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeTypeFor(fileName))
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/RUAK/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values)
            ?: throw IOException("Could not create a Downloads media entry")
        try {
            resolver.openOutputStream(uri, "w")?.use { output ->
                source.inputStream().buffered().use { input -> input.copyTo(output) }
            } ?: throw IOException("Could not open the Downloads output stream")
            resolver.update(
                uri,
                ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                null,
                null,
            )
            return uri.toString()
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    private fun copyFile(source: File, target: File) {
        source.inputStream().buffered().use { input ->
            target.outputStream().buffered().use { output -> input.copyTo(output) }
        }
    }

    private fun uniqueFile(directory: File, fileName: String): File {
        val base = fileName.substringBeforeLast('.', fileName)
        val extension = fileName.substringAfterLast('.', "")
        var candidate = File(directory, fileName)
        var index = 1
        while (candidate.exists()) {
            candidate = if (extension.isEmpty()) {
                File(directory, "${base}_$index")
            } else {
                File(directory, "${base}_$index.$extension")
            }
            index++
        }
        return candidate
    }

    private fun mimeTypeFor(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            else -> "image/*"
        }
    }
}

class MediaProviderEngine(private val okHttpClient: OkHttpClient) {
    private val client = okHttpClient.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(150, TimeUnit.SECONDS)
        .build()

    suspend fun generateImage(
        context: Context,
        config: MediaProviderConfig,
        prompt: String,
        size: String? = null,
    ): GeneratedAsset = withContext(Dispatchers.IO) {
        if (prompt.isBlank()) throw IllegalArgumentException("Prompt must not be blank")
        val secrets = mutableListOf(config.apiKey)
        try {
            val effectiveConfig = config.copy(
                name = config.name.ifBlank { config.type.name },
                baseUrl = config.baseUrl.ifBlank { config.type.defaultBaseUrl },
                model = config.model.ifBlank { config.type.defaultModel },
                defaultSize = config.defaultSize.ifBlank { config.type.defaultSize },
            )
            val selectedSize = size?.takeIf { it.isNotBlank() } ?: effectiveConfig.defaultSize
            val apiKey = decryptApiKey(config.apiKey)
            if (apiKey.isNotBlank()) secrets += apiKey
            secrets += customHeaderSecrets(effectiveConfig)
            val bytes = when (effectiveConfig.type) {
                MediaProviderType.OPENAI_IMAGES -> generateOpenAi(
                    effectiveConfig, prompt, selectedSize, apiKey, secrets,
                )
                MediaProviderType.GOOGLE_IMAGEN -> generateGoogle(
                    effectiveConfig, prompt, selectedSize, apiKey, secrets,
                )
                MediaProviderType.FLUX_TOGETHER -> generateTogether(
                    effectiveConfig, prompt, selectedSize, apiKey, secrets,
                )
                MediaProviderType.OPENROUTER_IMAGE -> generateOpenRouter(
                    effectiveConfig, prompt, selectedSize, apiKey, secrets,
                )
                MediaProviderType.CUSTOM_REST -> generateCustomRest(
                    effectiveConfig, prompt, selectedSize, apiKey, secrets,
                )
            }
            if (detectImageExtension(bytes) == null) {
                throw IOException("Provider returned data that is not a supported raster image")
            }
            MediaAssetStore.saveAsset(
                context = context,
                bytes = bytes,
                prompt = prompt,
                providerName = effectiveConfig.name,
                model = effectiveConfig.model,
                size = selectedSize,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = sanitize(e.message ?: e.javaClass.simpleName, secrets)
            Log.w(TAG, "Image generation failed for ${config.type.name}: $message")
            throw IOException(message)
        }
    }

    private fun generateOpenAi(
        config: MediaProviderConfig,
        prompt: String,
        size: String,
        apiKey: String,
        secrets: List<String>,
    ): ByteArray {
        val body = buildJsonObject {
            put("model", config.model)
            put("prompt", prompt)
            put("size", size)
            if (!config.model.startsWith("gpt-image-", ignoreCase = true)) {
                put("response_format", "b64_json")
            }
        }.toString()
        val response = postJson(
            requestBuilder(endpoint(config.baseUrl, "/v1/images/generations"), apiKey),
            body,
            secrets,
        )
        return imageBytesFromResponse(response, secrets)
    }

    private fun generateTogether(
        config: MediaProviderConfig,
        prompt: String,
        size: String,
        apiKey: String,
        secrets: List<String>,
    ): ByteArray {
        val dimensions = parseDimensions(size)
        val body = buildJsonObject {
            put("model", config.model)
            put("prompt", prompt)
            put("response_format", "b64_json")
            if (dimensions != null) {
                put("width", dimensions.first)
                put("height", dimensions.second)
            } else {
                put("size", size)
            }
        }.toString()
        val response = postJson(
            requestBuilder(endpoint(config.baseUrl, "/v1/images/generations"), apiKey),
            body,
            secrets,
        )
        return imageBytesFromResponse(response, secrets)
    }

    private fun generateGoogle(
        config: MediaProviderConfig,
        prompt: String,
        size: String,
        apiKey: String,
        secrets: List<String>,
    ): ByteArray {
        val model = config.model
        val generateContent = "/v1beta/models/${encodePathSegment(model)}:generateContent"
        val predict = "/v1/models/${encodePathSegment(model)}:predict"
        val generateContentBody = buildJsonObject {
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", prompt) })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("responseModalities", buildJsonArray {
                    add("TEXT")
                    add("IMAGE")
                })
                put("imageConfig", buildJsonObject {
                    put("aspectRatio", aspectRatio(size))
                })
            })
        }.toString()
        val predictBody = buildJsonObject {
            put("instances", buildJsonArray {
                add(buildJsonObject { put("prompt", prompt) })
            })
            put("parameters", buildJsonObject {
                put("sampleCount", 1)
                put("aspectRatio", aspectRatio(size))
            })
        }.toString()
        val attempts = if (model.contains("gemini", ignoreCase = true)) {
            listOf(generateContent to generateContentBody, predict to predictBody)
        } else {
            listOf(predict to predictBody, generateContent to generateContentBody)
        }
        var lastError: String? = null
        for ((path, body) in attempts) {
            try {
                val response = postJson(
                    requestBuilder(endpoint(config.baseUrl, path), apiKey, google = true),
                    body,
                    secrets,
                )
                return imageBytesFromResponse(response, secrets)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
            }
        }
        throw IOException("Google image request failed: ${lastError ?: "no image returned"}")
    }

    private fun generateOpenRouter(
        config: MediaProviderConfig,
        prompt: String,
        size: String,
        apiKey: String,
        secrets: List<String>,
    ): ByteArray {
        val body = buildJsonObject {
            put("model", config.model)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "text")
                            put("text", prompt)
                        })
                    })
                })
            })
            put("modalities", buildJsonArray {
                add("image")
                add("text")
            })
            put("image_config", buildJsonObject {
                put("aspect_ratio", aspectRatio(size))
                put("image_size", openRouterImageSize(size))
            })
        }.toString()
        val response = postJson(
            requestBuilder(endpoint(config.baseUrl, "/api/v1/chat/completions"), apiKey),
            body,
            secrets,
        )
        return imageBytesFromResponse(response, secrets)
    }

    private fun generateCustomRest(
        config: MediaProviderConfig,
        prompt: String,
        size: String,
        apiKey: String,
        secrets: List<String>,
    ): ByteArray {
        val template = config.customBodyTemplate.ifBlank { DEFAULT_CUSTOM_BODY_TEMPLATE }
        val body = renderCustomBody(template, prompt, config.model, size)
        val builder = requestBuilder(config.baseUrl.trim(), apiKey)
        parseCustomHeaders(config.customHeadersJson).forEach { (name, value) ->
            builder.header(name, value)
        }
        val response = postJson(builder, body, secrets)
        return imageBytesFromResponse(response, secrets)
    }

    private fun requestBuilder(url: String, apiKey: String, google: Boolean = false): Request.Builder {
        val parsed = url.toHttpUrlOrNull()
            ?: throw IOException("Invalid provider URL")
        if (parsed.scheme != "http" && parsed.scheme != "https") {
            throw IOException("Provider URL must use http or https")
        }
        val builder = Request.Builder()
            .url(parsed)
            .header("Accept", "application/json, image/*")
        if (apiKey.isNotBlank()) {
            if (google) {
                builder.header("x-goog-api-key", apiKey)
            } else {
                builder.header("Authorization", "Bearer $apiKey")
            }
        }
        return builder
    }

    private fun endpoint(baseUrl: String, path: String): String {
        var base = baseUrl.trim().trimEnd('/')
        if (base.isEmpty()) throw IOException("Provider base URL is empty")
        if (path.startsWith("/api/v1/") && base.endsWith("/api/v1")) {
            base = base.removeSuffix("/api/v1")
        } else if (path.startsWith("/v1/") && base.endsWith("/v1")) {
            base = base.removeSuffix("/v1")
        }
        return base + path
    }

    private fun postJson(builder: Request.Builder, body: String, secrets: List<String>): HttpResult {
        val request = builder.post(body.toRequestBody(jsonMediaType)).build()
        return execute(request, secrets)
    }

    private fun execute(request: Request, secrets: List<String>): HttpResult {
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val snippet = readErrorSnippet(response.body).take(600)
                    val suffix = if (snippet.isBlank()) "" else ": $snippet"
                    throw IOException("HTTP ${response.code}$suffix")
                }
                if (response.body.contentLength() > MAX_RESPONSE_BYTES.toLong()) {
                    throw IOException("Response exceeds $MAX_RESPONSE_BYTES bytes")
                }
                val bytes = response.body.byteStream().use { input ->
                    readCapped(input, MAX_RESPONSE_BYTES)
                }
                HttpResult(bytes, response.header("Content-Type").orEmpty())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IOException(sanitize(e.message ?: e.javaClass.simpleName, secrets))
        }
    }

    private fun downloadImage(url: String, secrets: List<String>): ByteArray {
        val parsed = url.toHttpUrlOrNull()
            ?: throw IOException("Provider returned an invalid image URL")
        if (parsed.scheme != "http" && parsed.scheme != "https") {
            throw IOException("Image URL must use http or https")
        }
        val request = Request.Builder()
            .url(parsed)
            .header("Accept", "image/*")
            .build()
        val result = execute(request, secrets)
        if (detectImageExtension(result.body) == null) {
            throw IOException("Downloaded URL did not contain a supported raster image")
        }
        return result.body
    }

    private fun imageBytesFromResponse(result: HttpResult, secrets: List<String>): ByteArray {
        if (detectImageExtension(result.body) != null) return result.body
        if (result.contentType.startsWith("image/", ignoreCase = true)) {
            throw IOException("Provider returned an unsupported image format")
        }
        val text = String(result.body, Charsets.UTF_8).removePrefix("\uFEFF")
        val json = runCatching { Json.parseToJsonElement(text) }.getOrNull()
        if (json != null) {
            val source = findImageSource(json)
            if (source != null) return resolveImageSource(source, secrets)
        }
        decodeBase64Image(text.trim())?.let { return it }
        throw IOException("Provider response did not contain base64 image data or an image URL")
    }

    private fun resolveImageSource(source: ImageSource, secrets: List<String>): ByteArray {
        source.bytes?.let { bytes ->
            if (detectImageExtension(bytes) != null) return bytes
        }
        source.url?.let { url ->
            if (url.isNotBlank()) return downloadImage(url, secrets)
        }
        throw IOException("Provider returned an unreadable image payload")
    }

    private fun findImageSource(element: JsonElement, keyHint: String? = null): ImageSource? {
        when (element) {
            is JsonObject -> {
                val mime = element.stringValue("mimeType") ?: element.stringValue("mime_type")
                val data = element.stringValue("data")
                if (data != null && (
                        mime?.startsWith("image/", ignoreCase = true) == true ||
                            (keyHint != null && keyHint in IMAGE_CONTAINER_KEYS)
                        )
                    ) {
                    imageSourceFromString(data, allowUrl = true)?.let { return it }
                }
                val directKeys = listOf(
                    "b64_json", "bytesBase64Encoded", "imageData", "image_base64", "base64", "image",
                )
                for (name in directKeys) {
                    val value = element[name] ?: continue
                    if (value is JsonPrimitive) {
                        imageSourceFromString(
                            value.content,
                            allowUrl = name == "image" || name == "imageData",
                        )?.let { return it }
                    } else {
                        findImageSource(value, name)?.let { return it }
                    }
                }
                val urlKeys = listOf("url", "imageUrl", "image_url", "fileUri", "file_uri")
                for (name in urlKeys) {
                    val value = element[name] ?: continue
                    if (value is JsonPrimitive) {
                        imageSourceFromString(value.content, allowUrl = true)?.let { return it }
                    } else {
                        findImageSource(value, name)?.let { return it }
                    }
                }
                for ((name, value) in element) {
                    if (name in directKeys || name in urlKeys ||
                        name == "mimeType" || name == "mime_type"
                    ) {
                        continue
                    }
                    if (value is JsonPrimitive && value.content.startsWith("data:image/", ignoreCase = true)) {
                        imageSourceFromString(value.content)?.let { return it }
                    } else {
                        findImageSource(value, name)?.let { return it }
                    }
                }
            }
            is JsonArray -> {
                for (item in element) {
                    findImageSource(item, keyHint)?.let { return it }
                }
            }
            is JsonPrimitive -> {
                val allowUrl = keyHint != null && (
                    keyHint in URL_VALUE_KEYS || keyHint in IMAGE_VALUE_KEYS
                    )
                imageSourceFromString(element.content, allowUrl = allowUrl)?.let { return it }
            }
            else -> Unit
        }
        return null
    }

    private fun imageSourceFromString(value: String, allowUrl: Boolean = false): ImageSource? {
        val trimmed = value.trim()
        if (trimmed.startsWith("data:", ignoreCase = true)) {
            val comma = trimmed.indexOf(',')
            if (comma < 0) return null
            val header = trimmed.substring(0, comma)
            val mime = header.substring(5).substringBefore(';')
            if (!mime.startsWith("image/", ignoreCase = true) ||
                !header.contains(";base64", ignoreCase = true)
            ) {
                return null
            }
            return decodeBase64Image(trimmed.substring(comma + 1))?.let { ImageSource(bytes = it) }
        }
        if (allowUrl && (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true))
        ) {
            return ImageSource(url = trimmed)
        }
        return decodeBase64Image(trimmed)?.let { ImageSource(bytes = it) }
    }

    private fun decodeBase64Image(value: String): ByteArray? {
        val compact = value.filterNot { it.isWhitespace() }
        if (compact.length < 16) return null
        val decoded = runCatching { Base64.getDecoder().decode(compact) }.getOrNull()
            ?: runCatching { Base64.getMimeDecoder().decode(compact) }.getOrNull()
            ?: runCatching { Base64.getUrlDecoder().decode(compact) }.getOrNull()
        return decoded?.takeIf { detectImageExtension(it) != null }
    }

    private fun renderCustomBody(template: String, prompt: String, model: String, size: String): String {
        val values = mapOf("prompt" to prompt, "model" to model, "size" to size)
        val insideQuotes = replaceTemplate(template, values) { jsonStringContent(it) }
        if (runCatching { Json.parseToJsonElement(insideQuotes) }.getOrNull() is JsonObject) {
            return insideQuotes
        }
        val completeJsonValues = replaceTemplate(template, values) { JsonPrimitive(it).toString() }
        if (runCatching { Json.parseToJsonElement(completeJsonValues) }.getOrNull() is JsonObject) {
            return completeJsonValues
        }
        throw IOException("Custom body template must produce a valid JSON object")
    }

    private fun replaceTemplate(
        template: String,
        values: Map<String, String>,
        transform: (String) -> String,
    ): String {
        return Regex("\\{\\{(prompt|model|size)\\}\\}").replace(template) { match ->
            transform(values.getValue(match.groupValues[1]))
        }
    }

    private fun jsonStringContent(value: String): String {
        val encoded = JsonPrimitive(value).toString()
        return encoded.substring(1, encoded.length - 1)
    }

    private fun parseCustomHeaders(value: String): List<Pair<String, String>> {
        if (value.isBlank()) return emptyList()
        val obj = runCatching { Json.parseToJsonElement(value) }.getOrNull() as? JsonObject
            ?: throw IOException("Custom headers must be a JSON object")
        return obj.map { (name, element) ->
            val headerName = name.trim()
            if (headerName.isEmpty()) throw IOException("Custom header name is empty")
            val headerValue = (element as? JsonPrimitive)?.content ?: element.toString()
            headerName to headerValue
        }
    }

    private fun customHeaderSecrets(config: MediaProviderConfig): List<String> {
        return runCatching { parseCustomHeaders(config.customHeadersJson).map { it.second } }
            .getOrElse { emptyList() }
    }

    private fun decryptApiKey(value: String): String {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return ""
        if (!SecretCipher.isEncrypted(trimmed)) return trimmed
        return SecretCipher.decryptOrNull(trimmed)
            ?: throw IOException("Stored API key could not be decrypted")
    }

    private fun sanitize(message: String, secrets: List<String>): String {
        var result = message
        secrets.filter { it.isNotBlank() }.distinct().forEach { secret ->
            val masked = maskSecret(secret)
            result = result.replace(secret, masked)
            val encoded = java.net.URLEncoder.encode(secret, "UTF-8")
            if (encoded != secret) result = result.replace(encoded, masked)
        }
        return result.take(1200)
    }

    private fun maskSecret(secret: String): String {
        return if (secret.length <= 8) "********" else "${secret.take(4)}***${secret.takeLast(4)}"
    }

    private fun readCapped(input: InputStream, maxBytes: Int): ByteArray {
        val output = ByteArrayOutputStream(minOf(maxBytes, 8192))
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            if (read == 0) continue
            if (total + read > maxBytes) {
                throw IOException("Response exceeds $maxBytes bytes")
            }
            output.write(buffer, 0, read)
            total += read
        }
        return output.toByteArray()
    }

    private fun readErrorSnippet(body: ResponseBody): String {
        return try {
            val output = ByteArrayOutputStream(minOf(ERROR_SNIPPET_BYTES, 4096))
            val buffer = ByteArray(4096)
            var total = 0
            body.byteStream().use { input ->
                while (total < ERROR_SNIPPET_BYTES) {
                    val read = input.read(buffer, 0, minOf(buffer.size, ERROR_SNIPPET_BYTES - total))
                    if (read == -1) break
                    if (read == 0) continue
                    output.write(buffer, 0, read)
                    total += read
                }
            }
            String(output.toByteArray(), Charsets.UTF_8)
        } catch (e: Exception) {
            ""
        }
    }

    private fun aspectRatio(size: String): String {
        val dimensions = parseDimensions(size) ?: return size
        val (width, height) = dimensions
        val divisor = gcd(width, height)
        if (divisor <= 0) return size
        return "${width / divisor}:${height / divisor}"
    }

    private fun openRouterImageSize(size: String): String {
        val dimensions = parseDimensions(size) ?: return "1K"
        val largestSide = maxOf(dimensions.first, dimensions.second)
        return when {
            largestSide >= 4096 -> "4K"
            largestSide >= 2048 -> "2K"
            else -> "1K"
        }
    }

    private fun parseDimensions(size: String): Pair<Int, Int>? {
        val match = Regex("^\\s*(\\d+)\\s*[xX×]\\s*(\\d+)\\s*$").find(size) ?: return null
        val width = match.groupValues[1].toIntOrNull() ?: return null
        val height = match.groupValues[2].toIntOrNull() ?: return null
        if (width <= 0 || height <= 0) return null
        return width to height
    }

    private fun gcd(a: Int, b: Int): Int {
        var x = a
        var y = b
        while (y != 0) {
            val remainder = x % y
            x = y
            y = remainder
        }
        return x
    }

    private fun encodePathSegment(value: String): String {
        return java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }

    private fun JsonObject.stringValue(key: String): String? {
        return (this[key] as? JsonPrimitive)?.content
    }

    private data class HttpResult(val body: ByteArray, val contentType: String)
    private data class ImageSource(val bytes: ByteArray? = null, val url: String? = null)

    companion object {
        private const val TAG = "MediaProviderEngine"
        private const val MAX_RESPONSE_BYTES = 15_000_000
        private const val ERROR_SNIPPET_BYTES = 64 * 1024
        private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
        private val IMAGE_CONTAINER_KEYS = setOf("inlineData", "inline_data", "image", "imageData")
        private val URL_VALUE_KEYS = setOf("url", "imageUrl", "image_url", "fileUri", "file_uri", "data")
        private val IMAGE_VALUE_KEYS = setOf("image", "imageData", "image_base64", "base64", "b64_json")
    }
}

private const val DEFAULT_CUSTOM_BODY_TEMPLATE =
    "{\"prompt\":\"{{prompt}}\",\"model\":\"{{model}}\",\"size\":\"{{size}}\"}"
private val mediaJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

private fun detectImageExtension(bytes: ByteArray): String? {
    if (bytes.size < 12) return null
    return when {
        hasPrefix(bytes, byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) -> "png"
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpg"
        hasPrefix(bytes, "GIF87a".toByteArray()) || hasPrefix(bytes, "GIF89a".toByteArray()) -> "gif"
        hasPrefix(bytes, "RIFF".toByteArray()) &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte() -> "webp"
        else -> null
    }
}

private fun hasPrefix(bytes: ByteArray, prefix: ByteArray): Boolean {
    if (bytes.size < prefix.size) return false
    for (index in prefix.indices) {
        if (bytes[index] != prefix[index]) return false
    }
    return true
}

