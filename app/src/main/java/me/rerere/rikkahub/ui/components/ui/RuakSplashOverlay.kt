package me.rerere.rikkahub.ui.components.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.R

private val SplashBgColor = Color(0xFF090C11)
private val SplashCyan = Color(0xFF67E4E9)
private val SplashGold = Color(0xFFFFBE4A)

/**
 * Branded obsidian-dark cold-start splash overlay featuring the user-provided RUAK AGENT splash
 * artwork and a smooth indeterminate cyan-to-gold loading bar positioned cleanly in the lower
 * breathing space between the tagline and footer credit.
 */
@Composable
fun RuakSplashOverlay(
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "ruak_splash_loading")
    val progress by transition.animateFloat(
        initialValue = -0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ruak_splash_bar_offset",
    )
    val glowPulse by transition.animateFloat(
        initialValue = 0.72f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "ruak_splash_glow",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(SplashBgColor),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.ruak_splash_art),
            contentDescription = "RUAK AGENT",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )

        // Thin 4dp indeterminate cyan -> gold loading bar positioned cleanly above footer text
        BoxWithConstraints(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 104.dp)
                .fillMaxWidth(0.56f)
                .height(4.dp)
                .clip(RoundedCornerShape(50))
                .background(Color(0xFF1A2230)),
        ) {
            val barWidth = maxWidth * 0.40f
            val xOffset = maxWidth * progress
            Box(
                modifier = Modifier
                    .offset(x = xOffset)
                    .width(barWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(50))
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                SplashCyan.copy(alpha = 0.15f),
                                SplashCyan.copy(alpha = glowPulse),
                                SplashGold.copy(alpha = glowPulse),
                                SplashGold.copy(alpha = 0.15f),
                            )
                        )
                    ),
            )
        }
    }
}
