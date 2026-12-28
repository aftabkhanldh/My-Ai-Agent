package me.rerere.rikkahub.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color

enum class LiveAnimeStyle(
    val key: String,
    val label: String,
    val description: String,
) {
    MATRIX("matrix", "Matrix / Code Rain", "Falling cyan and emerald procedural code streaks"),
    PARTICLES("particles", "Neon Particles", "Drifting energy orbs with soft proximity links"),
    GRID("grid", "Grid Scan", "Perspective cyber grid with slow radar scan beam");

    companion object {
        fun fromKey(key: String?): LiveAnimeStyle =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: MATRIX
    }
}

enum class LiveAnimeQuality(
    val key: String,
    val label: String,
    val frameIntervalMs: Long,
    val columnCount: Int,
    val particleCount: Int,
) {
    LOW("low", "Low (30 FPS)", 33L, 14, 18),
    MEDIUM("medium", "Medium (30 FPS)", 33L, 22, 30),
    HIGH("high", "High (60 FPS)", 16L, 30, 44);

    companion object {
        fun fromKey(key: String?): LiveAnimeQuality =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: MEDIUM
    }
}

data class LiveAnimeRuntimeConfig(
    val enabled: Boolean = false,
    val style: LiveAnimeStyle = LiveAnimeStyle.MATRIX,
    val quality: LiveAnimeQuality = LiveAnimeQuality.MEDIUM,
    val animatedBorder: Boolean = true,
)

object LiveAnimePolicy {
    fun shouldAnimate(
        enabled: Boolean,
        isResumed: Boolean,
        isPowerSaveMode: Boolean,
        animatorDurationScale: Float,
    ): Boolean = enabled && isResumed && !isPowerSaveMode && animatorDurationScale > 0f

    fun frameIntervalMs(quality: LiveAnimeQuality): Long = quality.frameIntervalMs

    fun neonColorScheme(base: ColorScheme, dark: Boolean): ColorScheme =
        if (dark) {
            base.copy(
                primary = Color(0xFF00E5FF),
                onPrimary = Color(0xFF001F24),
                primaryContainer = Color(0xFF083B4C),
                onPrimaryContainer = Color(0xFFB5F4FF),
                secondary = Color(0xFFA855F7),
                onSecondary = Color(0xFF1F003D),
                secondaryContainer = Color(0xFF2D164F),
                onSecondaryContainer = Color(0xFFECD6FF),
                tertiary = Color(0xFFFF4D94),
                onTertiary = Color(0xFF3A001B),
                tertiaryContainer = Color(0xFF51102E),
                onTertiaryContainer = Color(0xFFFFD8E6),
                background = Color(0xFF070B14),
                onBackground = Color(0xFFF0F6FF),
                surface = Color(0xFF070B14),
                onSurface = Color(0xFFF0F6FF),
                surfaceVariant = Color(0xFF111A2E),
                onSurfaceVariant = Color(0xFFB9C9E3),
                surfaceContainerLowest = Color(0xCC060912),
                surfaceContainerLow = Color(0xCC0C1424),
                surfaceContainer = Color(0xD9101A2E),
                surfaceContainerHigh = Color(0xE615223B),
                surfaceContainerHighest = Color(0xEE1B2B49),
                outline = Color(0xFF2D7F9C),
                outlineVariant = Color(0x6600E5FF),
            )
        } else {
            base.copy(
                primary = Color(0xFF007B99),
                onPrimary = Color(0xFFFFFFFF),
                primaryContainer = Color(0xFFD2F5FF),
                onPrimaryContainer = Color(0xFF00242E),
                secondary = Color(0xFF7B2FD0),
                onSecondary = Color(0xFFFFFFFF),
                secondaryContainer = Color(0xFFF0E1FF),
                onSecondaryContainer = Color(0xFF2A0057),
                tertiary = Color(0xFFD41E6B),
                onTertiary = Color(0xFFFFFFFF),
                background = Color(0xFFF1F7FF),
                onBackground = Color(0xFF0B1424),
                surface = Color(0xFFF1F7FF),
                onSurface = Color(0xFF0B1424),
                surfaceContainerLow = Color(0xDCE8F2FF),
                surfaceContainer = Color(0xE6E0ECFF),
                outlineVariant = Color(0x66007B99),
            )
        }
}
