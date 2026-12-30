package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

@Entity(
    tableName = "scratchpad",
    primaryKeys = ["sessionId", "key"],
)
data class ScratchpadEntity(
    @ColumnInfo("sessionId")
    val sessionId: String,
    @ColumnInfo("key")
    val key: String,
    @ColumnInfo("content")
    val content: String,
    @ColumnInfo("updatedAt")
    val updatedAt: Long,
)
