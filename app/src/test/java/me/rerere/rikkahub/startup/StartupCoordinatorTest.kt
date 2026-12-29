package me.rerere.rikkahub.startup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupCoordinatorTest {
    @Test
    fun `progress increases monotonically and completes at 3s when core stages finish`() {
        val t0 = StartupProgressCalculator.compute(
            completedStages = emptySet(),
            elapsedMs = 0L,
            migratingLabel = null,
            previousProgress = 0f,
        )
        assertEquals(0, t0.percent)
        assertFalse(t0.shouldFinish)

        val t1 = StartupProgressCalculator.compute(
            completedStages = setOf(StartupStage.CORE_SERVICES, StartupStage.SETTINGS),
            elapsedMs = 1_200L,
            migratingLabel = null,
            previousProgress = t0.progress,
        )
        assertTrue(t1.progress > t0.progress)
        assertTrue(t1.percent in 10..91)
        assertFalse(t1.shouldFinish)

        // Core ready before 3s -> still waits for ~3s cold-start splash
        val earlyReady = StartupProgressCalculator.compute(
            completedStages = setOf(
                StartupStage.CORE_SERVICES,
                StartupStage.FIRST_FRAME,
                StartupStage.SETTINGS,
                StartupStage.DATABASE,
            ),
            elapsedMs = 2_000L,
            migratingLabel = null,
            previousProgress = t1.progress,
        )
        assertFalse(earlyReady.shouldFinish)
        assertTrue(earlyReady.progress >= t1.progress)

        // Never regresses even if elapsed decreases
        val nonRegressing = StartupProgressCalculator.compute(
            completedStages = emptySet(),
            elapsedMs = 100L,
            migratingLabel = null,
            previousProgress = 0.65f,
        )
        assertEquals(0.65f, nonRegressing.progress, 0.0001f)

        // At 3s with core ready -> hits 100% and finishes
        val done = StartupProgressCalculator.compute(
            completedStages = setOf(
                StartupStage.CORE_SERVICES,
                StartupStage.FIRST_FRAME,
                StartupStage.SETTINGS,
                StartupStage.DATABASE,
            ),
            elapsedMs = StartupProgressCalculator.COLD_SPLASH_TARGET_MS,
            migratingLabel = null,
            previousProgress = earlyReady.progress,
        )
        assertEquals(100, done.percent)
        assertTrue(done.shouldFinish)
    }

    @Test
    fun `database migration holds splash open past 3s and 6s cap at max 95 percent`() {
        val migrating = StartupProgressCalculator.compute(
            completedStages = setOf(
                StartupStage.CORE_SERVICES,
                StartupStage.FIRST_FRAME,
                StartupStage.SETTINGS,
                StartupStage.DATABASE,
            ),
            elapsedMs = StartupProgressCalculator.COLD_SPLASH_SOFT_CAP_MS + 5_000L,
            migratingLabel = "Upgrading database (v34 → v36)…",
            previousProgress = 0.9f,
        )
        assertTrue(migrating.isMigrating)
        assertFalse(migrating.shouldFinish)
        assertTrue(migrating.percent <= 95)
        assertEquals("Upgrading database (v34 → v36)…", migrating.statusText)
    }

    @Test
    fun `soft timeout prevents splash deadlock when non-migrating dependency stalls`() {
        val timedOut = StartupProgressCalculator.compute(
            completedStages = setOf(StartupStage.CORE_SERVICES),
            elapsedMs = StartupProgressCalculator.COLD_SPLASH_SOFT_CAP_MS,
            migratingLabel = null,
            previousProgress = 0.5f,
        )
        assertEquals(100, timedOut.percent)
        assertTrue(timedOut.shouldFinish)
    }
}
