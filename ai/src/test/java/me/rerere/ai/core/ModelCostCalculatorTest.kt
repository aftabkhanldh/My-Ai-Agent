package me.rerere.ai.core

import me.rerere.ai.provider.Model
import me.rerere.ai.registry.ModelPricing
import me.rerere.ai.registry.ModelRegistry
import me.rerere.ai.registry.ModelsDevCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCostCalculatorTest {
    @Test
    fun `calculates cost with cached tokens separately from uncached input`() {
        val pricing = ModelPricing(input = 3.0, output = 15.0, cacheRead = 0.3)
        val usage = TokenUsage(promptTokens = 1_000_000, cachedTokens = 500_000, completionTokens = 100_000)
        val estimate = ModelCostCalculator.estimate(usage, pricing, isCustom = true)

        // 0.5M * $3 + 0.5M * $0.3 + 0.1M * $15 = 1.5 + 0.15 + 1.5 = $3.15
        assertEquals(3.15, estimate.usd, 0.0001)
        assertTrue(estimate.isCustom)
        assertEquals("$3.15", ModelCostCalculator.formatUsd(estimate.usd))
    }

    @Test
    fun `returns null when neither custom nor catalog pricing exists`() {
        try {
            ModelRegistry.installCatalog(null)
            val model = Model(modelId = "unknown-local-model")
            val result = ModelCostCalculator.estimate(TokenUsage(promptTokens = 100, completionTokens = 50), model)
            assertNull(result)
        } finally {
            ModelRegistry.installCatalog(null)
        }
    }

    @Test
    fun `prefers custom pricing over models_dev catalog and supports provider hint`() {
        val catalog = ModelsDevCatalog.decode(
            """
            {
              "anthropic": {
                "models": {
                  "claude-sonnet-4-5": {
                    "modalities": { "input": ["text"], "output": ["text"] },
                    "cost": { "input": 3, "output": 15, "cache_read": 0.3 }
                  }
                }
              },
              "amazon-bedrock": {
                "models": {
                  "claude-sonnet-4-5": {
                    "modalities": { "input": ["text"], "output": ["text"] },
                    "cost": { "input": 3.3, "output": 16.5, "cache_read": 0.33 }
                  }
                }
              }
            }
            """.trimIndent().byteInputStream()
        )
        try {
            ModelRegistry.installCatalog(catalog)
            val model = Model(modelId = "claude-sonnet-4-5")
            val bedrockEst = ModelCostCalculator.estimate(
                TokenUsage(promptTokens = 1_000_000, completionTokens = 0),
                model,
                providerHint = "amazon-bedrock",
            )!!
            assertEquals(3.3, bedrockEst.usd, 0.0001)

            val customModel = model.copy(customPricing = ModelPricing(input = 1.0, output = 2.0))
            val customEst = ModelCostCalculator.estimate(
                TokenUsage(promptTokens = 1_000_000, completionTokens = 0),
                customModel,
                providerHint = "amazon-bedrock",
            )!!
            assertEquals(1.0, customEst.usd, 0.0001)
            assertTrue(customEst.isCustom)
        } finally {
            ModelRegistry.installCatalog(null)
        }
    }
}
