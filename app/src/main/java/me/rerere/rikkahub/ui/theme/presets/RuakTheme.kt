package me.rerere.rikkahub.ui.theme.presets

import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import me.rerere.rikkahub.ui.theme.PresetTheme

/**
 * Signature RUAK AGENT theme aligned with the obsidian logo (#0b0d19),
 * indigo/periwinkle metallic accents, and warm champagne highlight.
 */
val RuakThemePreset by lazy {
    PresetTheme(
        id = "ruak",
        name = {
            Text("RUAK Midnight")
        },
        standardLight = lightScheme,
        standardDark = darkScheme,
    )
}

private val lightScheme = lightColorScheme(
    primary = Color(0xFF3E4EB8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDFE3FF),
    onPrimaryContainer = Color(0xFF0A175C),
    secondary = Color(0xFF5A5F7D),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDFE2F8),
    onSecondaryContainer = Color(0xFF171C36),
    tertiary = Color(0xFF7B6540),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFCE6BE),
    onTertiaryContainer = Color(0xFF2B1D04),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    background = Color(0xFFF6F7FC),
    onBackground = Color(0xFF121521),
    surface = Color(0xFFF6F7FC),
    onSurface = Color(0xFF121521),
    surfaceVariant = Color(0xFFE1E4F0),
    onSurfaceVariant = Color(0xFF454A60),
    outline = Color(0xFF757B94),
    outlineVariant = Color(0xFFC5C9DB),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFF252A3C),
    inverseOnSurface = Color(0xFFEEF0FA),
    inversePrimary = Color(0xFF9BAEFF),
    surfaceDim = Color(0xFFD6DAE8),
    surfaceBright = Color(0xFFF6F7FC),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF0F2FA),
    surfaceContainer = Color(0xFFE9ECF6),
    surfaceContainerHigh = Color(0xFFE3E7F2),
    surfaceContainerHighest = Color(0xFFDCE0EC),
)

private val darkScheme = darkColorScheme(
    primary = Color(0xFF94A8FF),
    onPrimary = Color(0xFF0E1B5E),
    primaryContainer = Color(0xFF233074),
    onPrimaryContainer = Color(0xFFDFE4FF),
    secondary = Color(0xFFC1C7E6),
    onSecondary = Color(0xFF282E49),
    secondaryContainer = Color(0xFF232840),
    onSecondaryContainer = Color(0xFFDDE2FA),
    tertiary = Color(0xFFE2CCA0),
    onTertiary = Color(0xFF3E2E10),
    tertiaryContainer = Color(0xFF3A3022),
    onTertiaryContainer = Color(0xFFF8E6C2),
    error = Color(0xFFFF8F8A),
    onError = Color(0xFF5F0A0A),
    errorContainer = Color(0xFF6B181A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0B0D19),
    onBackground = Color(0xFFEEF0FA),
    surface = Color(0xFF0B0D19),
    onSurface = Color(0xFFEEF0FA),
    surfaceVariant = Color(0xFF23273B),
    onSurfaceVariant = Color(0xFFA7AFC9),
    outline = Color(0xFF636B88),
    outlineVariant = Color(0xFF262C44),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFFEEF0FA),
    inverseOnSurface = Color(0xFF1A1E30),
    inversePrimary = Color(0xFF3E4EB8),
    surfaceDim = Color(0xFF0B0D19),
    surfaceBright = Color(0xFF2A304A),
    surfaceContainerLowest = Color(0xFF070811),
    surfaceContainerLow = Color(0xFF101324),
    surfaceContainer = Color(0xFF14182B),
    surfaceContainerHigh = Color(0xFF1B2038),
    surfaceContainerHighest = Color(0xFF242A47),
)
