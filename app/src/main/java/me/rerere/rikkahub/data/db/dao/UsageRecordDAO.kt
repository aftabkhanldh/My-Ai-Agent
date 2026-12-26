package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import me.rerere.rikkahub.data.db.entity.UsageRecordEntity

@Dao
interface UsageRecordDAO {
    @Insert
    suspend fun insert(record: UsageRecordEntity)

    @Query(
        "SELECT COALESCE(SUM(prompt_tokens), 0) AS promptTokens, " +
            "COALESCE(SUM(completion_tokens), 0) AS completionTokens, " +
            "COALESCE(SUM(cached_tokens), 0) AS cachedTokens, " +
            "SUM(estimated_cost_usd) AS estimatedCostUsd, " +
            "COUNT(*) AS requestCount, " +
            "COUNT(estimated_cost_usd) AS pricedRequestCount " +
            "FROM usage_record WHERE created_at >= :since"
    )
    suspend fun getTotals(since: Long = 0): UsageTotals

    @Query(
        "SELECT COALESCE(SUM(prompt_tokens), 0) AS promptTokens, " +
            "COALESCE(SUM(completion_tokens), 0) AS completionTokens, " +
            "COALESCE(SUM(cached_tokens), 0) AS cachedTokens, " +
            "SUM(estimated_cost_usd) AS estimatedCostUsd, " +
            "COUNT(*) AS requestCount, " +
            "COUNT(estimated_cost_usd) AS pricedRequestCount " +
            "FROM usage_record WHERE conversation_id = :conversationId"
    )
    suspend fun getConversationTotals(conversationId: String): UsageTotals

    @Query(
        "SELECT strftime(:format, created_at / 1000, 'unixepoch', 'localtime') AS bucket, " +
            "SUM(prompt_tokens) AS promptTokens, SUM(completion_tokens) AS completionTokens, " +
            "SUM(cached_tokens) AS cachedTokens, " +
            "SUM(estimated_cost_usd) AS estimatedCostUsd " +
            "FROM usage_record WHERE created_at >= :since GROUP BY bucket ORDER BY bucket"
    )
    suspend fun getTotalsByBucket(format: String, since: Long): List<UsageBucket>

    @Query(
        "SELECT strftime('%Y-%m-%d', created_at / 1000, 'unixepoch', 'localtime') AS day, COUNT(*) AS count " +
            "FROM usage_record WHERE source = :source AND created_at >= :since GROUP BY day"
    )
    suspend fun getRequestCountPerDay(source: String, since: Long): List<DayCount>

    @Query(
        "SELECT model_id AS modelId, MAX(model_name) AS modelName, " +
            "SUM(prompt_tokens) AS promptTokens, SUM(completion_tokens) AS completionTokens, " +
            "SUM(cached_tokens) AS cachedTokens, " +
            "SUM(estimated_cost_usd) AS estimatedCostUsd, " +
            "COUNT(*) AS requestCount, " +
            "COUNT(estimated_cost_usd) AS pricedRequestCount " +
            "FROM usage_record WHERE created_at >= :since " +
            "GROUP BY COALESCE(model_id, model_name) " +
            "ORDER BY SUM(prompt_tokens + completion_tokens) DESC"
    )
    suspend fun getTotalsByModel(since: Long): List<ModelUsage>

    @Query(
        "SELECT provider_id AS providerId, " +
            "SUM(prompt_tokens) AS promptTokens, SUM(completion_tokens) AS completionTokens, " +
            "SUM(cached_tokens) AS cachedTokens, " +
            "SUM(estimated_cost_usd) AS estimatedCostUsd, " +
            "COUNT(*) AS requestCount, " +
            "COUNT(estimated_cost_usd) AS pricedRequestCount " +
            "FROM usage_record WHERE created_at >= :since " +
            "GROUP BY provider_id " +
            "ORDER BY SUM(prompt_tokens + completion_tokens) DESC"
    )
    suspend fun getTotalsByProvider(since: Long): List<ProviderUsage>

    @Query(
        "SELECT source, SUM(prompt_tokens) AS promptTokens, SUM(completion_tokens) AS completionTokens, " +
            "SUM(cached_tokens) AS cachedTokens, " +
            "SUM(estimated_cost_usd) AS estimatedCostUsd " +
            "FROM usage_record WHERE created_at >= :since " +
            "GROUP BY source ORDER BY SUM(prompt_tokens + completion_tokens) DESC"
    )
    suspend fun getTotalsBySource(since: Long): List<SourceUsage>
}

data class UsageTotals(
    val promptTokens: Long = 0,
    val completionTokens: Long = 0,
    val cachedTokens: Long = 0,
    val estimatedCostUsd: Double? = null,
    val requestCount: Int = 0,
    val pricedRequestCount: Int = 0,
)

data class DayCount(
    val day: String,
    val count: Int,
)

data class UsageBucket(
    val bucket: String,
    val promptTokens: Long,
    val completionTokens: Long,
    val cachedTokens: Long,
    val estimatedCostUsd: Double? = null,
)

data class ModelUsage(
    val modelId: String?,
    val modelName: String?,
    val promptTokens: Long,
    val completionTokens: Long,
    val cachedTokens: Long,
    val estimatedCostUsd: Double? = null,
    val requestCount: Int = 0,
    val pricedRequestCount: Int = 0,
)

data class ProviderUsage(
    val providerId: String?,
    val promptTokens: Long,
    val completionTokens: Long,
    val cachedTokens: Long,
    val estimatedCostUsd: Double? = null,
    val requestCount: Int = 0,
    val pricedRequestCount: Int = 0,
)

data class SourceUsage(
    val source: String,
    val promptTokens: Long,
    val completionTokens: Long,
    val cachedTokens: Long,
    val estimatedCostUsd: Double? = null,
)
