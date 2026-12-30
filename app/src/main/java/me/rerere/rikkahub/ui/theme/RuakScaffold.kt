package me.rerere.rikkahub.ui.theme

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.FabPosition
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/**
 * Shared scaffold wrapper for RUAK AGENT.
 * When Live Anime Engine is ON, the container becomes transparent so the live Canvas
 * background shines through every screen; when OFF, the exact original color is preserved.
 */
@Composable
fun RuakScaffold(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    floatingActionButtonPosition: FabPosition = FabPosition.End,
    containerColor: Color = CustomColors.topBarColors.containerColor,
    contentColor: Color = contentColorFor(MaterialTheme.colorScheme.background),
    contentWindowInsets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
    content: @Composable (PaddingValues) -> Unit,
) {
    val effectiveContainerColor = if (LocalLiveAnimeEnabled.current) Color.Transparent else containerColor
    Scaffold(
        modifier = modifier,
        topBar = topBar,
        bottomBar = bottomBar,
        snackbarHost = snackbarHost,
        floatingActionButton = floatingActionButton,
        floatingActionButtonPosition = floatingActionButtonPosition,
        containerColor = effectiveContainerColor,
        contentColor = contentColor,
        contentWindowInsets = contentWindowInsets,
        content = content,
    )
}

@Composable
fun ruakGlassSurfaceColor(alphaOverride: Float? = null): Color {
    val config = LocalLiveAnimeConfig.current
    val dark = LocalDarkMode.current
    val p = LiveAnimePolicy.paletteFor(config.style)
    val base = if (dark) p.glassDark else p.glassLight
    return if (alphaOverride != null) base.copy(alpha = alphaOverride) else base
}
