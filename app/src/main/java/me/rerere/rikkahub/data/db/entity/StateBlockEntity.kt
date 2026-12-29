package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

@Entity(
    tableName = "state_blocks",
    primaryKeys = ["sessionId", "upToTurn"],
)
data class StateBlockEntity(
    @ColumnInfo("sessionId")
    val sessionId: String,
    @ColumnInfo("upToTurn")
    val upToTurn: Int,
    @ColumnInfo("content")
    val content: String,
    @ColumnInfo("createdAt")
    val createdAt: Long,
)
