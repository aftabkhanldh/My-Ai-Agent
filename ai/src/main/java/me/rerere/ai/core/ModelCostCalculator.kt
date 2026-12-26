package me.rerere.ai.core

import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.registry.ModelPricing
import me.rerere.ai.registry.ModelRegistry
import java.util.Locale

data class CostEstimate(
    val usd: Double,
    val pricing: ModelPricing,
    val isCustom: Boolean,
)

object ModelCostCalculator {
    fun providerHint(setting: ProviderSetting): String = when (setting) {
        is ProviderSetting.Claude -> "anthropic"
        is ProviderSetting.Google -> "google"
        is ProviderSetting.Bedrock -> "amazon-bedrock"
        is ProviderSetting.ChatGPT -> "openai"
        is ProviderSetting.Grok -> "xai"
        is ProviderSetting.OpenAI -> {
            val url = setting.baseUrl.lowercase()
            when {
                "openrouter.ai" in url -> "openrouter"
                "deepseek.com" in url -> "deepseek"
                "api.x.ai" in url -> "xai"
                "groq.com" in url -> "groq"
                "mistral.ai" in url -> "mistral"
                "together.xyz" in url -> "togetherai"
                "fireworks.ai" in url -> "fireworks-ai"
                "vercel.sh" in url -> "vercel"
                else -> "openai"
            }
        }
    }

    fun resolvePricing(model: Model, providerHint: String? = null): Pair<ModelPricing, Boolean>? {
        model.customPricing?.let { return it to true }
        val catalogPricing = ModelRegistry.findPricing(model.modelId, providerHint) ?: return null
        return catalogPricing to false
    }

    fun estimate(usage: TokenUsage, model: Model, providerHint: String? = null): CostEstimate? {
        val (pricing, isCustom) = resolvePricing(model, providerHint) ?: return null
        return estimate(usage, pricing, isCustom)
    }

    fun estimate(usage: TokenUsage, pricing: ModelPricing, isCustom: Boolean = false): CostEstimate {
        val cached = usage.cachedTokens.coerceIn(0, usage.promptTokens.coerceAtLeast(0))
        val uncachedInput = (usage.promptTokens - cached).coerceAtLeast(0)
        val output = usage.completionTokens.coerceAtLeast(0)
        val inputCost = uncachedInput * pricing.input / 1_000_000.0
        val cacheCost = cached * (pricing.cacheRead ?: pricing.input) / 1_000_000.0
        val outputCost = output * pricing.output / 1_000_000.0
        return CostEstimate(
            usd = (inputCost + cacheCost + outputCost).coerceAtLeast(0.0),
            pricing = pricing,
            isCustom = isCustom,
        )
    }

    fun formatUsd(usd: Double): String {
        if (usd <= 0.0) return "$0.00"
        if (usd < 0.0001) return "<$0.0001"
        if (usd < 0.01) return String.format(Locale.US, "$%.4f", usd)
        if (usd < 1.0) return String.format(Locale.US, "$%.3f", usd)
        return String.format(Locale.US, "$%.2f", usd)
    }
}
