package me.rerere.rikkahub.data.datastore

import android.util.Log
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import me.rerere.ai.core.ReasoningLevel
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.rikkahub.utils.SecretCipher
import me.rerere.rikkahub.utils.SecretStringCodec
import kotlin.reflect.KProperty1
import kotlin.uuid.Uuid

private const val FIELDS_TAG = "SettingsFields"

/**
 * Maps a [Settings] property to its DataStore key.
 * Secret-bearing fields are encrypted at rest with Android Keystore via [SecretCipher].
 */
internal class SettingsField<T, P : Any>(
    val key: Preferences.Key<P>,
    val property: KProperty1<Settings, T>,
    private val set: Settings.(T) -> Settings,
    private val encode: (T, SecretStringCodec) -> P?,
    private val decode: (P, SecretStringCodec) -> T,
    val encrypted: Boolean = false,
) {
    fun changed(old: Settings, new: Settings): Boolean = property.get(old) != property.get(new)

    fun read(
        preferences: Preferences,
        settings: Settings,
        secretCodec: SecretStringCodec = SecretCipher,
    ): Settings {
        val stored = preferences[key] ?: return settings
        return settings.set(decode(stored, secretCodec))
    }

    fun needsReencryption(
        preferences: Preferences,
        secretCodec: SecretStringCodec = SecretCipher,
    ): Boolean {
        if (!encrypted) return false
        val stored = preferences[key] as? String ?: return false
        return stored.isNotEmpty() && !secretCodec.isEncrypted(stored)
    }

    fun reset(settings: Settings): Settings = settings.set(property.get(MISSING_KEY_DEFAULTS))

    fun write(
        preferences: MutablePreferences,
        settings: Settings,
        secretCodec: SecretStringCodec = SecretCipher,
    ) {
        val encoded = encode(property.get(settings), secretCodec)
        if (encoded != null) preferences[key] = encoded else preferences.remove(key)
    }
}

private fun <T : Any> plain(
    key: Preferences.Key<T>,
    property: KProperty1<Settings, T>,
    set: Settings.(T) -> Settings,
) = SettingsField(key, property, set, encode = { v, _ -> v }, decode = { v, _ -> v })

private fun encryptedPlain(
    key: Preferences.Key<String>,
    property: KProperty1<Settings, String>,
    set: Settings.(String) -> Settings,
) = SettingsField(
    key = key,
    property = property,
    set = set,
    encrypted = true,
    encode = { value, codec -> if (value.isEmpty()) "" else codec.encrypt(value) },
    decode = { stored, codec ->
        if (stored.isEmpty()) {
            ""
        } else if (codec.isEncrypted(stored)) {
            runCatching { codec.decrypt(stored) }.getOrElse {
                Log.w(FIELDS_TAG, "Failed to decrypt ${key.name}; resetting field")
                ""
            }
        } else {
            stored
        }
    },
)

private inline fun <reified T> json(
    key: Preferences.Key<String>,
    property: KProperty1<Settings, T>,
    noinline set: Settings.(T) -> Settings,
) = SettingsField(
    key,
    property,
    set,
    encode = { v, _ -> JsonInstant.encodeToString(v) },
    decode = { v, _ -> JsonInstant.decodeFromString<T>(v) },
)

private inline fun <reified T> encryptedJson(
    key: Preferences.Key<String>,
    property: KProperty1<Settings, T>,
    noinline set: Settings.(T) -> Settings,
) = SettingsField(
    key = key,
    property = property,
    set = set,
    encrypted = true,
    encode = { value, codec -> codec.encrypt(JsonInstant.encodeToString(value)) },
    decode = { stored, codec ->
        val raw = if (codec.isEncrypted(stored)) {
            runCatching { codec.decrypt(stored) }.getOrElse {
                Log.w(FIELDS_TAG, "Failed to decrypt ${key.name}; using default")
                return@SettingsField property.get(MISSING_KEY_DEFAULTS)
            }
        } else {
            stored
        }
        JsonInstant.decodeFromString<T>(raw)
    },
)

private fun uuid(
    key: Preferences.Key<String>,
    property: KProperty1<Settings, Uuid>,
    set: Settings.(Uuid) -> Settings,
) = SettingsField(key, property, set, encode = { v, _ -> v.toString() }, decode = { v, _ -> Uuid.parse(v) })

private fun reasoningLevel(
    key: Preferences.Key<String>,
    property: KProperty1<Settings, ReasoningLevel>,
    set: Settings.(ReasoningLevel) -> Settings,
) = SettingsField(
    key,
    property,
    set,
    encode = { v, _ -> v.name },
    decode = { name, _ -> ReasoningLevel.entries.find { it.name == name } ?: ReasoningLevel.AUTO },
)

internal val SETTINGS_FIELDS: List<SettingsField<*, *>> = with(SettingsStore) {
    listOf(
        // UI settings
        plain(DYNAMIC_COLOR, Settings::dynamicColor) { copy(dynamicColor = it) },
        plain(THEME_ID, Settings::themeId) { copy(themeId = it) },
        json(CUSTOM_THEMES, Settings::customThemes) { copy(customThemes = it) },
        json(DISPLAY_SETTING, Settings::displaySetting) { copy(displaySetting = it) },
        encryptedJson(NETWORK_SETTING, Settings::networkSetting) { copy(networkSetting = it) },
        plain(DEVELOPER_MODE, Settings::developerMode) { copy(developerMode = it) },

        // Model selection
        json(FAVORITE_MODELS, Settings::favoriteModels) { copy(favoriteModels = it) },
        uuid(SELECT_MODEL, Settings::chatModelId) { copy(chatModelId = it) },
        uuid(FAST_MODEL, Settings::fastModelId) { copy(fastModelId = it) },
        reasoningLevel(FAST_MODEL_REASONING_LEVEL, Settings::fastModelReasoningLevel) {
            copy(fastModelReasoningLevel = it)
        },
        SettingsField(
            MEMORY_MODEL,
            Settings::memoryModelId,
            { copy(memoryModelId = it) },
            encode = { v, _ -> v?.toString() },
            decode = { v, _ -> Uuid.parse(v) },
        ),
        reasoningLevel(MEMORY_MODEL_REASONING_LEVEL, Settings::memoryModelReasoningLevel) {
            copy(memoryModelReasoningLevel = it)
        },
        uuid(TRANSLATE_MODEL, Settings::translateModeId) { copy(translateModeId = it) },
        plain(ENABLE_SUGGESTION, Settings::enableSuggestion) { copy(enableSuggestion = it) },
        uuid(IMAGE_GENERATION_MODEL, Settings::imageGenerationModelId) { copy(imageGenerationModelId = it) },
        plain(ENABLE_AUTO_TITLE, Settings::enableAutoTitle) { copy(enableAutoTitle = it) },
        plain(TITLE_PROMPT, Settings::titlePrompt) { copy(titlePrompt = it) },
        plain(TRANSLATION_PROMPT, Settings::translatePrompt) { copy(translatePrompt = it) },
        plain(TRANSLATE_THINKING_BUDGET, Settings::translateThinkingBudget) { copy(translateThinkingBudget = it) },
        plain(TRANSLATE_TARGET_LANGUAGE, Settings::translateTargetLanguage) { copy(translateTargetLanguage = it) },
        plain(SUGGESTION_PROMPT, Settings::suggestionPrompt) { copy(suggestionPrompt = it) },
        uuid(OCR_MODEL, Settings::ocrModelId) { copy(ocrModelId = it) },
        plain(OCR_PROMPT, Settings::ocrPrompt) { copy(ocrPrompt = it) },

        // Auto compression
        plain(ENABLE_AUTO_COMPRESS, Settings::enableAutoCompress) { copy(enableAutoCompress = it) },
        plain(AUTO_COMPRESS_THRESHOLD, Settings::autoCompressThreshold) { copy(autoCompressThreshold = it) },
        json(FALLBACK_MODEL_IDS, Settings::fallbackModelIds) { copy(fallbackModelIds = it) },
        plain(TOKEN_BUDGET_PER_CONVERSATION, Settings::tokenBudgetPerConversation) {
            copy(tokenBudgetPerConversation = it)
        },
        plain(COST_BUDGET_USD_PER_CONVERSATION, Settings::costBudgetUsdPerConversation) {
            copy(costBudgetUsdPerConversation = it)
        },

        // Providers (encrypted at rest: API keys, OAuth tokens, custom headers, private keys)
        encryptedJson(PROVIDERS, Settings::providers) { copy(providers = it) },

        // Assistants
        uuid(SELECT_ASSISTANT, Settings::assistantId) { copy(assistantId = it) },
        json(ASSISTANTS, Settings::assistants) { copy(assistants = it) },
        json(ASSISTANT_TAGS, Settings::assistantTags) { copy(assistantTags = it) },

        // Search (encrypted at rest: search API keys)
        encryptedJson(SEARCH_SERVICES, Settings::searchServices) { copy(searchServices = it) },
        json(SEARCH_COMMON, Settings::searchCommonOptions) { copy(searchCommonOptions = it) },
        plain(SEARCH_SELECTED, Settings::searchServiceSelected) { copy(searchServiceSelected = it) },

        // MCP (encrypted at rest: custom headers and OAuth tokens/secrets)
        encryptedJson(MCP_SERVERS, Settings::mcpServers) { copy(mcpServers = it) },

        // GitHub (encrypted at rest: Personal Access Token)
        encryptedJson(GITHUB_CONFIG, Settings::gitHubConfig) { copy(gitHubConfig = it) },

        // Custom REST API Connectors (encrypted at rest: API keys, passwords, custom headers)
        encryptedJson(API_CONNECTORS, Settings::apiConnectors) { copy(apiConnectors = it) },

        // WebDAV (encrypted at rest: password)
        encryptedJson(WEBDAV_CONFIG, Settings::webDavConfig) { copy(webDavConfig = it) },

        // S3 (encrypted at rest: accessKeyId and secretAccessKey)
        encryptedJson(S3_CONFIG, Settings::s3Config) { copy(s3Config = it) },
        encryptedJson(UPLOAD_S3_CONFIG, Settings::uploadS3Config) { copy(uploadS3Config = it) },

        // Media generation (encrypted at rest: API keys)
        encryptedJson(MEDIA_GENERATION_PROVIDERS, Settings::mediaGenerationProviders) {
            copy(mediaGenerationProviders = it)
        },

        // TTS (encrypted at rest: API keys)
        encryptedJson(TTS_PROVIDERS, Settings::ttsProviders) { copy(ttsProviders = it) },
        uuid(SELECTED_TTS_PROVIDER, Settings::selectedTTSProviderId) { copy(selectedTTSProviderId = it) },
        plain(DEFAULT_TTS_PLAYBACK_SPEED, Settings::defaultTTSPlaybackSpeed) { copy(defaultTTSPlaybackSpeed = it) },

        // ASR (encrypted at rest: API keys)
        encryptedJson(ASR_PROVIDERS, Settings::asrProviders) { copy(asrProviders = it) },
        SettingsField(
            SELECTED_ASR_PROVIDER,
            Settings::selectedASRProviderId,
            { copy(selectedASRProviderId = it) },
            encode = { v, _ -> v?.toString() },
            decode = { v, _ -> Uuid.parse(v) },
        ),

        // Web Server
        plain(WEB_SERVER_ENABLED, Settings::webServerEnabled) { copy(webServerEnabled = it) },
        plain(WEB_SERVER_PORT, Settings::webServerPort) { copy(webServerPort = it) },
        plain(WEB_SERVER_JWT_ENABLED, Settings::webServerJwtEnabled) { copy(webServerJwtEnabled = it) },
        encryptedPlain(WEB_SERVER_ACCESS_PASSWORD, Settings::webServerAccessPassword) {
            copy(webServerAccessPassword = it)
        },
        plain(WEB_SERVER_LOCALHOST_ONLY, Settings::webServerLocalhostOnly) { copy(webServerLocalhostOnly = it) },

        // Prompt injections
        json(MODE_INJECTIONS, Settings::modeInjections) { copy(modeInjections = it) },
        json(LOREBOOKS, Settings::lorebooks) { copy(lorebooks = it) },
        json(QUICK_MESSAGES, Settings::quickMessages) { copy(quickMessages = it) },

        // Backup reminder
        json(BACKUP_REMINDER_CONFIG, Settings::backupReminderConfig) { copy(backupReminderConfig = it) },

        // Legacy preference key kept for schema compatibility
        plain(SPONSOR_ALERT_DISMISSED_AT, Settings::sponsorAlertDismissedAt) { copy(sponsorAlertDismissedAt = it) },

        // RUAK AGENT V2 additive reliability / cost / codespace / voice fields
        plain(MAX_STEPS, Settings::agentMaxSteps) { copy(agentMaxSteps = it) },
        plain(MAX_READ_STREAK, Settings::agentMaxReadStreak) { copy(agentMaxReadStreak = it) },
        plain(MAX_TOKENS_TURN, Settings::agentMaxTokensPerTurn) { copy(agentMaxTokensPerTurn = it) },
        plain(MAX_COST_TURN, Settings::agentMaxCostPerTurnUsd) { copy(agentMaxCostPerTurnUsd = it) },
        plain(COMPACT_THRESHOLD, Settings::agentCompactThresholdTokens) { copy(agentCompactThresholdTokens = it) },
        plain(FALLBACK_POLICY, Settings::agentFallbackPolicy) { copy(agentFallbackPolicy = it) },
        json(AGENT_V2_CONFIG, Settings::agentV2Config) { copy(agentV2Config = it) },
        encryptedJson(BRIDGE_ENDPOINT, Settings::bridgeEndpoint) { copy(bridgeEndpoint = it) },
    )
}

private val MISSING_KEY_DEFAULTS = Settings(
    chatModelId = DEFAULT_AUTO_MODEL_ID,
    fastModelId = DEFAULT_AUTO_MODEL_ID,
    translateModeId = DEFAULT_AUTO_MODEL_ID,
)

internal fun Preferences.hasUnencryptedSecrets(secretCodec: SecretStringCodec = SecretCipher): Boolean =
    SETTINGS_FIELDS.any { it.needsReencryption(this, secretCodec) }

internal fun Preferences.toSettings(secretCodec: SecretStringCodec = SecretCipher): Settings =
    SETTINGS_FIELDS.fold(MISSING_KEY_DEFAULTS) { settings, field -> field.read(this, settings, secretCodec) }

internal fun MutablePreferences.putSettings(
    settings: Settings,
    persisted: Settings? = null,
    secretCodec: SecretStringCodec = SecretCipher,
) {
    SETTINGS_FIELDS.forEach { field ->
        if (persisted == null || field.changed(persisted, settings)) {
            field.write(this, settings, secretCodec)
        }
    }
}
