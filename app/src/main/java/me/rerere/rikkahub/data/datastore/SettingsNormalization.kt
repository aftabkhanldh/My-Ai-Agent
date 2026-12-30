package me.rerere.rikkahub.data.datastore

import me.rerere.rikkahub.data.model.Avatar

/** 读盘后和每次修改后都要过一遍，保证内存里的设置始终是规整的。 */
internal fun Settings.normalized(): Settings =
    withBuiltInDefaults().withoutInvalidReferences().withValuesInRange()

// 补齐缺失的内置提供商/助手/TTS，内置提供商和推荐提供商的描述信息始终以代码里的为准
internal fun Settings.withBuiltInDefaults(): Settings {
    var providers = this.providers.ifEmpty { DEFAULT_PROVIDERS }.toMutableList()
    DEFAULT_PROVIDERS.forEach { defaultProvider ->
        if (providers.none { it.id == defaultProvider.id }) {
            providers.add(defaultProvider.copyProvider())
        }
    }
    providers = providers.map { provider ->
        val defaultProvider = DEFAULT_PROVIDERS.find { it.id == provider.id }
        val recommendedProvider = RECOMMENDED_PROVIDERS.find { it.id == provider.id }
        when {
            defaultProvider != null -> provider.copyProvider(
                builtIn = defaultProvider.builtIn,
                description = defaultProvider.description,
                shortDescription = defaultProvider.shortDescription,
            )

            // 描述不落盘，从推荐列表添加的提供商读盘后按 id 补回
            recommendedProvider != null -> provider.copyProvider(
                description = recommendedProvider.description,
                shortDescription = recommendedProvider.shortDescription,
            )

            else -> provider
        }
    }.toMutableList()
    // 内置助手可以删除，只在一个都不剩时补回，不按 id 逐个补齐
    val assistants = migrateLegacyAssistants(this.assistants.ifEmpty { DEFAULT_ASSISTANTS })
    val newNickname = displaySetting.userNickname.ifBlank { DEFAULT_USER_NICKNAME }
    val newAvatar = if (displaySetting.userAvatar is Avatar.Dummy) {
        Avatar.Image(DEFAULT_USER_AVATAR_URI)
    } else {
        displaySetting.userAvatar
    }
    val updatedDisplay = if (newNickname != displaySetting.userNickname || newAvatar != displaySetting.userAvatar) {
        displaySetting.copy(
            userNickname = newNickname,
            userAvatar = newAvatar,
        )
    } else {
        displaySetting
    }
    val ttsProviders = this.ttsProviders.ifEmpty { DEFAULT_TTS_PROVIDERS }.toMutableList()
    DEFAULT_TTS_PROVIDERS.forEach { defaultTTSProvider ->
        if (ttsProviders.none { provider -> provider.id == defaultTTSProvider.id }) {
            ttsProviders.add(defaultTTSProvider.copyProvider())
        }
    }
    return copy(
        providers = providers,
        assistants = assistants,
        displaySetting = updatedDisplay,
        ttsProviders = ttsProviders,
    )
}

/**
 * Safe upgrade migration for existing installs:
 * - Upgrades ONLY untouched blank built-in `DEFAULT_ASSISTANT_ID` to `RUAK AGENT` (keeping any chosen model).
 * - Removes untouched `LEGACY_BLANK_ASSISTANT_ID` ONLY when completely unmodified (blank name, Dummy avatar, exact old prompt or blank).
 * - Never deletes or overwrites any assistant the user customized.
 */
internal fun migrateLegacyAssistants(existing: List<me.rerere.rikkahub.data.model.Assistant>): List<me.rerere.rikkahub.data.model.Assistant> {
    if (existing.isEmpty()) return DEFAULT_ASSISTANTS
    var changed = false
    val upgraded = existing.map { assistant ->
        val isUntouchedPrimaryBlank = assistant.id == DEFAULT_ASSISTANT_ID &&
            assistant.name.isBlank() &&
            assistant.systemPrompt.isBlank() &&
            assistant.avatar is Avatar.Dummy
        if (isUntouchedPrimaryBlank) {
            changed = true
            assistant.copy(
                name = RUAK_AGENT_NAME,
                avatar = Avatar.Image(RUAK_LOGO_AVATAR_URI),
                useAssistantAvatar = true,
                systemPrompt = RUAK_AGENT_SYSTEM_PROMPT,
            )
        } else {
            assistant
        }
    }
    val hasOtherAssistant = upgraded.any { it.id != LEGACY_BLANK_ASSISTANT_ID }
    val filtered = if (!hasOtherAssistant) {
        upgraded
    } else {
        upgraded.filterNot { assistant ->
            val shouldRemove = assistant.id == LEGACY_BLANK_ASSISTANT_ID &&
                assistant.name.isBlank() &&
                assistant.avatar is Avatar.Dummy &&
                (assistant.systemPrompt.isBlank() || assistant.systemPrompt.trim() == LEGACY_BLANK_ASSISTANT_PROMPT.trim())
            if (shouldRemove) changed = true
            shouldRemove
        }
    }
    return if (changed) filtered else existing
}

// 去重并清理无效引用
internal fun Settings.withoutInvalidReferences(): Settings {
    val settings = this
    val validMcpServerIds = settings.mcpServers.map { it.id }.toSet()
    val validModeInjectionIds = settings.modeInjections.map { it.id }.toSet()
    val validLorebookIds = settings.lorebooks.map { it.id }.toSet()
    val validQuickMessageIds = settings.quickMessages.map { it.id }.toSet()
    val validModelIds by lazy { settings.providers.flatMap { it.models }.mapTo(HashSet()) { it.id } }
    val asrProviders = settings.asrProviders.distinctBy { it.id }
    return settings.copy(
        // 选中的助手被删除后改选第一个，避免直接读 assistantId 的地方拿到失效的 ID
        assistantId = settings.assistantId
            .takeIf { id -> settings.assistants.any { it.id == id } }
            ?: settings.assistants.firstOrNull()?.id
            ?: settings.assistantId,
        providers = settings.providers.distinctBy { it.id }.map { provider ->
            provider.copyProvider(models = provider.models.distinctBy { model -> model.id })
        },
        assistants = settings.assistants.distinctBy { it.id }.map { assistant ->
            assistant.copy(
                // 过滤掉不存在的 MCP 服务器 ID
                mcpServers = assistant.mcpServers.filter { serverId ->
                    serverId in validMcpServerIds
                }.toSet(),
                // 过滤掉不存在的模式注入 ID
                modeInjectionIds = assistant.modeInjectionIds.filter { id ->
                    id in validModeInjectionIds
                }.toSet(),
                // 过滤掉不存在的 Lorebook ID
                lorebookIds = assistant.lorebookIds.filter { id ->
                    id in validLorebookIds
                }.toSet(),
                // 过滤掉不存在的快捷消息 ID
                quickMessageIds = assistant.quickMessageIds.filter { id ->
                    id in validQuickMessageIds
                }.toSet()
            )
        },
        ttsProviders = settings.ttsProviders.distinctBy { it.id },
        asrProviders = asrProviders,
        selectedASRProviderId = settings.selectedASRProviderId
            ?.takeIf { id -> asrProviders.any { provider -> provider.id == id } }
            ?: asrProviders.firstOrNull()?.id,
        favoriteModels = settings.favoriteModels.filter { it in validModelIds }.distinct(),
        modeInjections = settings.modeInjections.distinctBy { it.id },
        lorebooks = settings.lorebooks.distinctBy { it.id },
        quickMessages = settings.quickMessages.distinctBy { it.id },
    )
}

// 把取值收回合法范围，比如删掉搜索服务后选中的下标可能越界
private fun Settings.withValuesInRange(): Settings = copy(
    searchServiceSelected = searchServiceSelected.coerceIn(0, (searchServices.size - 1).coerceAtLeast(0)),
    defaultTTSPlaybackSpeed = defaultTTSPlaybackSpeed.coerceIn(0.5f, 2.0f),
    autoCompressThreshold = autoCompressThreshold.coerceIn(AUTO_COMPRESS_THRESHOLD_RANGE),
    agentMaxSteps = agentMaxSteps.coerceIn(5, 40),
    agentMaxReadStreak = agentMaxReadStreak.coerceIn(2, 20),
    agentMaxTokensPerTurn = agentMaxTokensPerTurn.coerceIn(10_000, 1_000_000),
    agentMaxCostPerTurnUsd = agentMaxCostPerTurnUsd.coerceIn(0.05f, 50f),
    agentCompactThresholdTokens = agentCompactThresholdTokens.coerceIn(8_000, 200_000),
    agentFallbackPolicy = agentFallbackPolicy.takeIf { it in setOf("ASK", "AUTO_TIGHT", "AUTO_NORMAL") } ?: "ASK",
)

/** 自动压缩触发比例的可选范围，设置页的滑块也用它 */
val AUTO_COMPRESS_THRESHOLD_RANGE = 0.5f..0.95f
