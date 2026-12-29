package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import me.rerere.rikkahub.data.db.DatabaseMigrationTracker

/**
 * Explicit additive migration matching the v35 -> v36 UsageRecordEntity update
 * (so bumping to v37 does not require a missing historical 36.json AutoMigration file).
 */
val Migration_35_36 = object : Migration(35, 36) {
    override fun migrate(db: SupportSQLiteDatabase) {
        DatabaseMigrationTracker.onMigrationStart(35, 36)
        try {
            db.execSQL("ALTER TABLE `usage_record` ADD COLUMN `estimated_cost_usd` REAL DEFAULT NULL")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_usage_record_conversation_id` ON `usage_record` (`conversation_id`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_usage_record_provider_id` ON `usage_record` (`provider_id`)")
        } finally {
            DatabaseMigrationTracker.onMigrationEnd()
        }
    }
}

/**
 * RUAK AGENT V2 additive migration (36 -> 37).
 * Preserves all existing conversations, message nodes, and usage records intact.
 */
val Migration_36_37 = object : Migration(36, 37) {
    override fun migrate(db: SupportSQLiteDatabase) {
        DatabaseMigrationTracker.onMigrationStart(36, 37)
        try {
            db.execSQL("ALTER TABLE `message_node` ADD COLUMN `modelId` TEXT DEFAULT NULL")
            db.execSQL("ALTER TABLE `message_node` ADD COLUMN `isFallback` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `message_node` ADD COLUMN `collapsedSummary` TEXT DEFAULT NULL")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `scratchpad` (" +
                    "`sessionId` TEXT NOT NULL, " +
                    "`key` TEXT NOT NULL, " +
                    "`content` TEXT NOT NULL, " +
                    "`updatedAt` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`sessionId`, `key`))"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `state_blocks` (" +
                    "`sessionId` TEXT NOT NULL, " +
                    "`upToTurn` INTEGER NOT NULL, " +
                    "`content` TEXT NOT NULL, " +
                    "`createdAt` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`sessionId`, `upToTurn`))"
            )
        } finally {
            DatabaseMigrationTracker.onMigrationEnd()
        }
    }
}
