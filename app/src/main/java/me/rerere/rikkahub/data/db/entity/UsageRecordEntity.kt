package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "usage_record",
    indices = [
        Index(value = ["created_at"]),
        Index(value = ["conversation_id"]),
        Index(value = ["provider_id"]),
    ]
)
data class UsageRecordEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo("created_at")
    val createdAt: Long,
    @ColumnInfo("source")
    val source: String,
    @ColumnInfo("provider_id")
    val providerId: String?,
    @ColumnInfo("model_id")
    val modelId: String?,
    @ColumnInfo("model_name")
    val modelName: String?,
    @ColumnInfo("assistant_id")
    val assistantId: String?,
    @ColumnInfo("conversation_id")
    val conversationId: String?,
    @ColumnInfo("prompt_tokens")
    val promptTokens: Int,
    @ColumnInfo("completion_tokens")
    val completionTokens: Int,
    @ColumnInfo("cached_tokens")
    val cachedTokens: Int,
    // Null when no verified pricing exists (custom model override or models.dev); never fake $0.00.
    @ColumnInfo(name = "estimated_cost_usd", defaultValue = "NULL")
    val estimatedCostUsd: Double? = null,
)
