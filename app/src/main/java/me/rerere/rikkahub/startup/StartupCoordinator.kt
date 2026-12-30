package me.rerere.rikkahub.startup

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections

private const val TAG = "RuakStartup"

enum class StartupStage(val weight: Float, val label: String) {
    CORE_SERVICES(0.20f, "Starting core services…"),
    FIRST_FRAME(0.15f, "Preparing workspace…"),
    SETTINGS(0.25f, "Loading settings…"),
    DATABASE(0.25f, "Opening database…"),
    READY(0.15f, "Ready"),
}

data class StartupSnapshot(
    val progress: Float = 0f,
    val percent: Int = 0,
    val statusText: String = "Starting RUAK AGENT…",
    val isMigrating: Boolean = false,
    val shouldFinish: Boolean = false,
)

/**
 * Pure calculator computing monotonic startup progress (0..100%) from real completed milestones
 * and elapsed cold-start time, holding below 95% whenever a database migration is running.
 */
object StartupProgressCalculator {
    const val COLD_SPLASH_TARGET_MS = 3_000L
    const val COLD_SPLASH_SOFT_CAP_MS = 6_000L

    fun compute(
        completedStages: Set<StartupStage>,
        elapsedMs: Long,
        migratingLabel: String?,
        previousProgress: Float = 0f,
    ): StartupSnapshot {
        val isMigrating = migratingLabel != null
        val milestoneFraction = completedStages.sumOf { it.weight.toDouble() }.toFloat().coerceIn(0f, 1f)
        val timeFraction = (elapsedMs.coerceAtLeast(0L).toFloat() / COLD_SPLASH_TARGET_MS.toFloat()).coerceIn(0f, 1f)
        val coreReady = StartupStage.SETTINGS in completedStages && StartupStage.DATABASE in completedStages
        val minTimeMet = elapsedMs >= COLD_SPLASH_TARGET_MS
        val softTimedOut = elapsedMs >= COLD_SPLASH_SOFT_CAP_MS

        val blended = (milestoneFraction * 0.55f + timeFraction * 0.45f).coerceIn(0f, 1f)
        val capped = when {
            isMigrating -> blended.coerceAtMost(0.95f)
            coreReady && minTimeMet -> 1f
            !coreReady && !softTimedOut -> blended.coerceAtMost(0.92f)
            softTimedOut -> 1f
            else -> blended.coerceAtMost(0.98f)
        }
        val monotonic = maxOf(previousProgress.coerceIn(0f, 1f), capped)
        val percent = (monotonic * 100f).toInt().coerceIn(0, 100)

        val status = when {
            isMigrating -> migratingLabel
            StartupStage.SETTINGS !in completedStages -> StartupStage.SETTINGS.label
            StartupStage.DATABASE !in completedStages -> StartupStage.DATABASE.label
            StartupStage.FIRST_FRAME !in completedStages -> StartupStage.FIRST_FRAME.label
            monotonic >= 1f -> "Ready"
            else -> "Finalizing startup…"
        }
        val shouldFinish = !isMigrating && ((coreReady && minTimeMet) || softTimedOut)
        return StartupSnapshot(
            progress = monotonic,
            percent = percent,
            statusText = status,
            isMigrating = isMigrating,
            shouldFinish = shouldFinish,
        )
    }
}

/**
 * In-process cold-start telemetry and milestone coordinator.
 * Ensures the branded ~3 s splash plays once per cold start (zero delay on warm starts)
 * and logs real startup timings under logcat tag `RuakStartup`.
 */
object StartupCoordinator {
    @Volatile
    private var appCreateStartMs: Long = 0L

    @Volatile
    private var appCreateDoneMs: Long = 0L

    @Volatile
    private var firstFrameMs: Long = 0L

    @Volatile
    private var splashDoneMs: Long = 0L

    @Volatile
    private var coldSplashCompleted: Boolean = false

    @Volatile
    var lastSummary: String = "Pending"
        private set

    private val completedStages: MutableSet<StartupStage> =
        Collections.synchronizedSet(mutableSetOf())

    private val _completedSnapshot = MutableStateFlow<Set<StartupStage>>(emptySet())
    val completedStagesFlow: StateFlow<Set<StartupStage>> = _completedSnapshot.asStateFlow()

    fun markAppCreateStart(nowMs: Long = SystemClock.elapsedRealtime()) {
        if (appCreateStartMs == 0L) {
            appCreateStartMs = nowMs
        }
    }

    fun markAppCreateDone(nowMs: Long = SystemClock.elapsedRealtime()) {
        if (appCreateDoneMs == 0L) {
            appCreateDoneMs = nowMs
            val delta = (appCreateDoneMs - appCreateStartMs).coerceAtLeast(0L)
            Log.i(TAG, "Application.onCreate completed in ${delta}ms")
        }
    }

    fun markFirstFrameRendered(nowMs: Long = SystemClock.elapsedRealtime()) {
        if (firstFrameMs == 0L) {
            firstFrameMs = nowMs
            completeStage(StartupStage.FIRST_FRAME)
            val delta = if (appCreateStartMs > 0L) (firstFrameMs - appCreateStartMs).coerceAtLeast(0L) else 0L
            Log.i(TAG, "First frame rendered at +${delta}ms from Application.onCreate")
        }
    }

    fun completeStage(stage: StartupStage) {
        if (completedStages.add(stage)) {
            _completedSnapshot.value = completedStages.toSet()
        }
    }

    fun elapsedSinceAppStart(nowMs: Long = SystemClock.elapsedRealtime()): Long {
        if (appCreateStartMs <= 0L) return 0L
        return (nowMs - appCreateStartMs).coerceAtLeast(0L)
    }

    fun shouldShowColdSplash(): Boolean = !coldSplashCompleted

    fun markColdSplashCompleted(nowMs: Long = SystemClock.elapsedRealtime()) {
        if (coldSplashCompleted) return
        coldSplashCompleted = true
        splashDoneMs = nowMs
        completeStage(StartupStage.READY)
        val createMs = if (appCreateStartMs > 0L && appCreateDoneMs > 0L) (appCreateDoneMs - appCreateStartMs).coerceAtLeast(0L) else -1L
        val frameMs = if (appCreateStartMs > 0L && firstFrameMs > 0L) (firstFrameMs - appCreateStartMs).coerceAtLeast(0L) else -1L
        val totalMs = if (appCreateStartMs > 0L) (splashDoneMs - appCreateStartMs).coerceAtLeast(0L) else -1L
        lastSummary = "appCreate=${createMs}ms, firstFrame=${frameMs}ms, splashDone=${totalMs}ms"
        Log.i(TAG, "Cold start complete: $lastSummary")
    }
}
