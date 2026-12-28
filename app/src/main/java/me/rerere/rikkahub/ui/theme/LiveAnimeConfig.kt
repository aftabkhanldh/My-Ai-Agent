package me.rerere.rikkahub.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color

enum class LiveAnimeStyle(
    val key: String,
    val label: String,
    val description: String,
) {
    MATRIX("matrix", "Matrix Code Rain", "Full-screen falling green/cyan code glyphs with bright heads"),
    PARTICLES("particles", "Neon Bubbles", "Large glowing floating bubbles across 3 depth layers with energy links"),
    GRID("grid", "Grid Scan", "Full-screen moving perspective grid with scan beam and data pulses");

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
    // Hard 30 FPS cap (<= 30 FPS) across all qualities for smooth 2 GB RAM / Redmi 9A performance.
    LOW("low", "Low (20 FPS)", 50L, 18, 12),
    MEDIUM("medium", "Medium (30 FPS)", 33L, 26, 18),
    HIGH("high", "High (30 FPS)", 33L, 34, 24);

    companion object {
        fun fromKey(key: String?): LiveAnimeQuality =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: MEDIUM
    }
}

enum class LiveAnimePauseReason(val label: String) {
    ACTIVE("Running"),
    OFF("Off"),
    BACKGROUND("Paused (app in background)"),
    BATTERY_SAVER("Paused (Battery Saver is on)"),
    REDUCED_MOTION("Paused (system animations are off)"),
}

data class LiveAnimeRuntimeConfig(
    val enabled: Boolean = false,
    val style: LiveAnimeStyle = LiveAnimeStyle.MATRIX,
    val quality: LiveAnimeQuality = LiveAnimeQuality.MEDIUM,
    val animatedBorder: Boolean = true,
)

data class LiveAnimePalette(
    val baseBg: Color,
    val scrimDark: Color,
    val scrimLight: Color,
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val glassDark: Color,
    val glassLight: Color,
    val opaqueSheetDark: Color,
    val opaqueSheetLight: Color,
)

object LiveAnimePolicy {
    fun pauseReason(
        enabled: Boolean,
        isResumed: Boolean,
        isPowerSaveMode: Boolean,
        animatorDurationScale: Float,
    ): LiveAnimePauseReason = when {
        !enabled -> LiveAnimePauseReason.OFF
        !isResumed -> LiveAnimePauseReason.BACKGROUND
        isPowerSaveMode -> LiveAnimePauseReason.BATTERY_SAVER
        animatorDurationScale <= 0f -> LiveAnimePauseReason.REDUCED_MOTION
        else -> LiveAnimePauseReason.ACTIVE
    }

    fun shouldAnimate(
        enabled: Boolean,
        isResumed: Boolean,
        isPowerSaveMode: Boolean,
        animatorDurationScale: Float,
    ): Boolean = pauseReason(enabled, isResumed, isPowerSaveMode, animatorDurationScale) == LiveAnimePauseReason.ACTIVE

    fun frameIntervalMs(quality: LiveAnimeQuality): Long = quality.frameIntervalMs

    fun paletteFor(style: LiveAnimeStyle): LiveAnimePalette = when (style) {
        LiveAnimeStyle.MATRIX -> LiveAnimePalette(
            baseBg = Color(0xFF020B07),
            scrimDark = Color(0x36020B07),
            scrimLight = Color(0x55ECFDF5),
            primary = Color(0xFF00FF87),
            secondary = Color(0xFF00E5FF),
            tertiary = Color(0xFF7CFF4A),
            glassDark = Color(0x78061C12),
            glassLight = Color(0x99E6FFF3),
            opaqueSheetDark = Color(0xFF07160F),
            opaqueSheetLight = Color(0xFFF0FDF6),
        )
        LiveAnimeStyle.PARTICLES -> LiveAnimePalette(
            baseBg = Color(0xFF07051A),
            scrimDark = Color(0x3407051A),
            scrimLight = Color(0x55F3E8FF),
            primary = Color(0xFFB56CFF),
            secondary = Color(0xFFFF4D94),
            tertiary = Color(0xFF4FC3FF),
            glassDark = Color(0x7A150E36),
            glassLight = Color(0x99F6EEFF),
            opaqueSheetDark = Color(0xFF120C2B),
            opaqueSheetLight = Color(0xFFF8F3FF),
        )
        LiveAnimeStyle.GRID -> LiveAnimePalette(
            baseBg = Color(0xFF030A18),
            scrimDark = Color(0x36030A18),
            scrimLight = Color(0x55E0F2FE),
            primary = Color(0xFF00E5FF),
            secondary = Color(0xFF4C8DFF),
            tertiary = Color(0xFFFF5CA8),
            glassDark = Color(0x78091B36),
            glassLight = Color(0x99E8F4FF),
            opaqueSheetDark = Color(0xFF081427),
            opaqueSheetLight = Color(0xFFF0F7FF),
        )
    }

    /**
     * Mode-specific neon Material3 ColorScheme.
     * IMPORTANT: background, surface, and ALL surfaceContainer* slots stay 100% OPAQUE (`0xFF...`)
     * so ModalDrawerSheet, ModalBottomSheet, AlertDialog, and DropdownMenu never bleed text through!
     * Translucent glass is applied explicitly by RuakScaffold, CustomColors, CardGroup, and dock.
     */
    fun neonColorScheme(
        base: ColorScheme,
        dark: Boolean,
        style: LiveAnimeStyle = LiveAnimeStyle.MATRIX,
    ): ColorScheme {
        val p = paletteFor(style)
        return if (dark) {
            base.copy(
                primary = p.primary,
                onPrimary = Color(0xFF031312),
                primaryContainer = p.opaqueSheetDark.copy(alpha = 1f),
                onPrimaryContainer = p.primary,
                secondary = p.secondary,
                onSecondary = Color(0xFF080A1A),
                secondaryContainer = p.opaqueSheetDark.copy(alpha = 1f),
                onSecondaryContainer = p.secondary,
                tertiary = p.tertiary,
                onTertiary = Color(0xFF140718),
                tertiaryContainer = p.opaqueSheetDark.copy(alpha = 1f),
                onTertiaryContainer = p.tertiary,
                background = p.baseBg,
                onBackground = Color(0xFFF2F8FF),
                surface = p.baseBg,
                onSurface = Color(0xFFF2F8FF),
                surfaceVariant = p.opaqueSheetDark,
                onSurfaceVariant = Color(0xFFC2D2E8),
                surfaceContainerLowest = p.baseBg,
                surfaceContainerLow = p.opaqueSheetDark,
                surfaceContainer = p.opaqueSheetDark,
                surfaceContainerHigh = Color(
                    red = (p.opaqueSheetDark.red + 0.03f).coerceAtMost(1f),
                    green = (p.opaqueSheetDark.green + 0.03f).coerceAtMost(1f),
                    blue = (p.opaqueSheetDark.blue + 0.04f).coerceAtMost(1f),
                    alpha = 1f,
                ),
                surfaceContainerHighest = Color(
                    red = (p.opaqueSheetDark.red + 0.06f).coerceAtMost(1f),
                    green = (p.opaqueSheetDark.green + 0.06f).coerceAtMost(1f),
                    blue = (p.opaqueSheetDark.blue + 0.08f).coerceAtMost(1f),
                    alpha = 1f,
                ),
                outline = p.primary.copy(alpha = 0.65f),
                outlineVariant = p.primary.copy(alpha = 0.35f),
            )
        } else {
            val lightBg = when (style) {
                LiveAnimeStyle.MATRIX -> Color(0xFFECFDF5)
                LiveAnimeStyle.PARTICLES -> Color(0xFFF5EEFF)
                LiveAnimeStyle.GRID -> Color(0xFFEBF5FF)
            }
            val lightPrimary = when (style) {
                LiveAnimeStyle.MATRIX -> Color(0xFF007A43)
                LiveAnimeStyle.PARTICLES -> Color(0xFF7B2FD0)
                LiveAnimeStyle.GRID -> Color(0xFF006D91)
            }
            base.copy(
                primary = lightPrimary,
                onPrimary = Color.White,
                primaryContainer = p.opaqueSheetLight,
                onPrimaryContainer = lightPrimary,
                secondary = p.secondary.copy(alpha = 1f),
                background = lightBg,
                onBackground = Color(0xFF0B1424),
                surface = lightBg,
                onSurface = Color(0xFF0B1424),
                surfaceContainerLowest = Color.White,
                surfaceContainerLow = p.opaqueSheetLight,
                surfaceContainer = p.opaqueSheetLight,
                surfaceContainerHigh = p.opaqueSheetLight,
                surfaceContainerHighest = p.opaqueSheetLight,
                outlineVariant = lightPrimary.copy(alpha = 0.32f),
            )
        }
    }
}
