package me.rerere.rikkahub.data.db.migrations

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class Migration_36_37_Test {
    @Test
    fun `migration 35 to 36 is purely additive`() {
        val statements = mutableListOf<String>()
        val db = recordingDb(statements)
        Migration_35_36.migrate(db)

        assertEquals(35, Migration_35_36.startVersion)
        assertEquals(36, Migration_35_36.endVersion)
        assertTrue(statements.any { it.contains("ALTER TABLE `usage_record` ADD COLUMN `estimated_cost_usd`") })
        assertTrue(statements.any { it.contains("index_usage_record_conversation_id") })
        assertTrue(statements.any { it.contains("index_usage_record_provider_id") })
        assertFalse(statements.any { it.contains("DROP ", ignoreCase = true) || it.contains("DELETE ", ignoreCase = true) })
    }

    @Test
    fun `migration 36 to 37 adds columns to message_node and creates scratchpad and state_blocks`() {
        val statements = mutableListOf<String>()
        val db = recordingDb(statements)
        Migration_36_37.migrate(db)

        assertEquals(36, Migration_36_37.startVersion)
        assertEquals(37, Migration_36_37.endVersion)
        assertTrue(statements.contains("ALTER TABLE `message_node` ADD COLUMN `modelId` TEXT DEFAULT NULL"))
        assertTrue(statements.contains("ALTER TABLE `message_node` ADD COLUMN `isFallback` INTEGER NOT NULL DEFAULT 0"))
        assertTrue(statements.contains("ALTER TABLE `message_node` ADD COLUMN `collapsedSummary` TEXT DEFAULT NULL"))
        assertTrue(statements.any { it.startsWith("CREATE TABLE IF NOT EXISTS `scratchpad`") && it.contains("PRIMARY KEY(`sessionId`, `key`)") })
        assertTrue(statements.any { it.startsWith("CREATE TABLE IF NOT EXISTS `state_blocks`") && it.contains("PRIMARY KEY(`sessionId`, `upToTurn`)") })
        assertFalse(statements.any { it.contains("DROP ", ignoreCase = true) || it.contains("DELETE ", ignoreCase = true) })
    }

    private fun recordingDb(statements: MutableList<String>): SupportSQLiteDatabase =
        Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            when (method.name) {
                "execSQL" -> {
                    statements += args[0] as String
                    null
                }
                "query" -> Proxy.newProxyInstance(
                    Cursor::class.java.classLoader,
                    arrayOf(Cursor::class.java),
                ) { _, _, _ -> false }
                else -> when (method.returnType) {
                    Boolean::class.javaPrimitiveType -> false
                    Int::class.javaPrimitiveType -> 0
                    Long::class.javaPrimitiveType -> 0L
                    else -> null
                }
            }
        } as SupportSQLiteDatabase
}
