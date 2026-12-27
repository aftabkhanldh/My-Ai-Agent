package me.rerere.rikkahub.data.usage

import me.rerere.rikkahub.data.db.dao.UsageTotals

enum class BudgetAlertLevel {
    NONE,
    WARN_80,
    WARN_90,
    EXCEEDED,
}

/**
 * Per-conversation usage meter computed strictly from measured usage totals and optional
 * user-configured budgets. Never invents or guesses remaining provider quota.
 */
data class ConversationUsageSnapshot(
    val promptTokens: Long = 0L,
    val completionTokens: Long = 0L,
    val cachedTokens: Long = 0L,
    val estimatedCostUsd: Double? = null,
    val requestCount: Int = 0,
    val pricedRequestCount: Int = 0,
    val tokenBudget: Long = 0L,
    val costBudgetUsd: Double = 0.0,
) {
    val totalTokens: Long get() = promptTokens + completionTokens

    val tokenFraction: Float?
        get() = if (tokenBudget > 0L) (totalTokens.toFloat() / tokenBudget.toFloat()) else null

    val costFraction: Float?
        get() = if (costBudgetUsd > 0.0 && estimatedCostUsd != null) {
            (estimatedCostUsd / costBudgetUsd).toFloat()
        } else {
            null
        }

    val highestFraction: Float?
        get() = listOfNotNull(tokenFraction, costFraction).maxOrNull()

    val alertLevel: BudgetAlertLevel
        get() {
            val f = highestFraction ?: return BudgetAlertLevel.NONE
            return when {
                f >= 1.0f -> BudgetAlertLevel.EXCEEDED
                f >= 0.9f -> BudgetAlertLevel.WARN_90
                f >= 0.8f -> BudgetAlertLevel.WARN_80
                else -> BudgetAlertLevel.NONE
            }
        }

    val warningText: String?
        get() = when (alertLevel) {
            BudgetAlertLevel.NONE -> null
            BudgetAlertLevel.WARN_80 -> "Budget alert: ${(highestFraction!! * 100).toInt()}% of your set budget used (80% threshold)."
            BudgetAlertLevel.WARN_90 -> "Budget alert: ${(highestFraction!! * 100).toInt()}% of your set budget used (90% threshold)."
            BudgetAlertLevel.EXCEEDED -> "Budget reached: ${(highestFraction!! * 100).toInt()}% of your set budget used."
        }

    companion object {
        fun fromTotals(
            totals: UsageTotals,
            tokenBudget: Long,
            costBudgetUsd: Double,
        ): ConversationUsageSnapshot = ConversationUsageSnapshot(
            promptTokens = totals.promptTokens,
            completionTokens = totals.completionTokens,
            cachedTokens = totals.cachedTokens,
            estimatedCostUsd = totals.estimatedCostUsd,
            requestCount = totals.requestCount,
            pricedRequestCount = totals.pricedRequestCount,
            tokenBudget = tokenBudget.coerceAtLeast(0L),
            costBudgetUsd = costBudgetUsd.coerceAtLeast(0.0),
        )
    }
}
