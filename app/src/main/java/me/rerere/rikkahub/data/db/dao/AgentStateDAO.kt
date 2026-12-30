package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import me.rerere.rikkahub.data.db.entity.ScratchpadEntity
import me.rerere.rikkahub.data.db.entity.StateBlockEntity

@Dao
interface AgentStateDAO {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putScratchpad(entry: ScratchpadEntity)

    @Query("SELECT * FROM scratchpad WHERE sessionId = :sessionId AND key = :key LIMIT 1")
    suspend fun getScratchpad(sessionId: String, key: String): ScratchpadEntity?

    @Query("SELECT key FROM scratchpad WHERE sessionId = :sessionId ORDER BY updatedAt DESC")
    suspend fun listScratchpadKeys(sessionId: String): List<String>

    @Query("DELETE FROM scratchpad WHERE sessionId = :sessionId")
    suspend fun clearScratchpad(sessionId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putStateBlock(block: StateBlockEntity)

    @Query("SELECT * FROM state_blocks WHERE sessionId = :sessionId ORDER BY upToTurn DESC LIMIT 1")
    suspend fun getLatestStateBlock(sessionId: String): StateBlockEntity?

    @Query("DELETE FROM state_blocks WHERE sessionId = :sessionId")
    suspend fun clearStateBlocks(sessionId: String)
}
