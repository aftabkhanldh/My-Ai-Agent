package me.rerere.rikkahub.ui.theme

import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay
import kotlin.math.sin
import kotlin.random.Random

private val NeonCyan = Color(0xFF00E5FF)
private val NeonEmerald = Color(0xFF00FFA3)
private val NeonViolet = Color(0xFFA855F7)
private val NeonMagenta = Color(0xFFFF4D94)
private val DarkBgBase = Color(0xFF060A13)
private val DarkScrim = Color(0x99060A13)

@Composable
fun rememberLiveAnimeCanAnimate(config: LiveAnimeRuntimeConfig): Boolean {
    val context = LocalContext.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val isResumed = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val powerSave = remember(context, isResumed) { isPowerSaveEnabled(context) }
    val animatorScale = remember(context, isResumed) { readAnimatorDurationScale(context) }
    return LiveAnimePolicy.shouldAnimate(
        enabled = config.enabled,
        isResumed = isResumed,
        isPowerSaveMode = powerSave,
        animatorDurationScale = animatorScale,
    )
}

private fun isPowerSaveEnabled(context: Context): Boolean = runCatching {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    pm?.isPowerSaveMode == true
}.getOrDefault(false)

private fun readAnimatorDurationScale(context: Context): Float = runCatching {
    Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    )
}.getOrDefault(1f)

/**
 * Lightweight procedural Canvas background (original art only, zero video/heavy deps).
 * Pre-allocates all float buffers via `remember(quality)` so zero heap allocations occur per frame.
 * Caps Low & Medium quality at 30 FPS (33 ms frame step), pauses off-screen/background, and
 * honors battery saver and reduced motion settings.
 */
@Composable
fun LiveAnimeBackground(
    config: LiveAnimeRuntimeConfig,
    darkTheme: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!config.enabled) return
    val canAnimate = rememberLiveAnimeCanAnimate(config)
    val quality = config.quality
    val style = config.style

    // Pre-allocated state arrays for Matrix rain (zero per-frame allocations).
    val colCount = quality.columnCount
    val colY = remember(colCount) {
        val rng = Random(42)
        FloatArray(colCount) { rng.nextFloat() }
    }
    val colSpeed = remember(colCount) {
        val rng = Random(99)
        FloatArray(colCount) { 0.008f + rng.nextFloat() * 0.014f }
    }
    val colTrail = remember(colCount) {
        val rng = Random(7)
        FloatArray(colCount) { 0.14f + rng.nextFloat() * 0.22f }
    }

    // Pre-allocated state arrays for Neon particles.
    val pCount = quality.particleCount
    val pX = remember(pCount) {
        val rng = Random(13)
        FloatArray(pCount) { rng.nextFloat() }
    }
    val pY = remember(pCount) {
        val rng = Random(29)
        FloatArray(pCount) { rng.nextFloat() }
    }
    val pVx = remember(pCount) {
        val rng = Random(31)
        FloatArray(pCount) { (rng.nextFloat() - 0.5f) * 0.0055f }
    }
    val pVy = remember(pCount) {
        val rng = Random(37)
        FloatArray(pCount) { -0.0015f - rng.nextFloat() * 0.0045f }
    }
    val pRadius = remember(pCount) {
        val rng = Random(53)
        FloatArray(pCount) { 2f + rng.nextFloat() * 3.5f }
    }

    var tick by remember { mutableLongStateOf(0L) }
    val intervalMs = LiveAnimePolicy.frameIntervalMs(quality)

    LaunchedEffect(canAnimate, style, intervalMs) {
        if (!canAnimate) return@LaunchedEffect
        while (true) {
            when (style) {
                LiveAnimeStyle.MATRIX -> {
                    for (i in 0 until colCount) {
                        var next = colY[i] + colSpeed[i]
                        if (next - colTrail[i] > 1.05f) {
                            next = -0.05f
                        }
                        colY[i] = next
                    }
                }
                LiveAnimeStyle.PARTICLES -> {
                    for (i in 0 until pCount) {
                        var nx = pX[i] + pVx[i]
                        var ny = pY[i] + pVy[i]
                        if (nx < 0f) nx += 1f else if (nx > 1f) nx -= 1f
                        if (ny < -0.05f) ny = 1.05f
                        pX[i] = nx
                        pY[i] = ny
                    }
                }
                LiveAnimeStyle.GRID -> Unit
            }
            tick++
            delay(intervalMs)
        }
    }

    val baseBg = if (darkTheme) DarkBgBase else Color(0xFFF1F7FF)
    val scrim = if (darkTheme) DarkScrim else Color(0x99F1F7FF)
    val primaryAccent = if (darkTheme) NeonCyan else Color(0xFF007B99)
    val secondaryAccent = if (darkTheme) NeonViolet else Color(0xFF7B2FD0)
    val tertiaryAccent = if (darkTheme) NeonEmerald else Color(0xFF008F63)
    val lineColor = if (darkTheme) NeonCyan else Color(0xFF006A85)

    Canvas(modifier = modifier.background(baseBg)) {
        // Reading tick invalidates draw phase only (zero recomposition of chat content).
        val frame = tick
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        when (style) {
            LiveAnimeStyle.MATRIX -> {
                val stepX = w / colCount
                val segCount = 6
                val segW = (stepX * 0.22f).coerceIn(2f, 6f)
                for (i in 0 until colCount) {
                    val x = i * stepX + stepX * 0.5f
                    val headY = colY[i] * h
                    val trailH = colTrail[i] * h
                    val segH = trailH / segCount
                    val accent = if (i % 3 == 0) tertiaryAccent else primaryAccent
                    for (s in 0 until segCount) {
                        val y = headY - (s + 1) * segH
                        if (y + segH < 0f || y > h) continue
                        val fade = (1f - s.toFloat() / segCount)
                        val alpha = fade * fade * if (darkTheme) 0.52f else 0.28f
                        drawRect(
                            color = accent.copy(alpha = alpha),
                            topLeft = Offset(x - segW * 0.5f, y),
                            size = Size(segW, segH * 0.72f),
                        )
                    }
                    if (headY in -10f..(h + 10f)) {
                        drawCircle(
                            color = Color.White.copy(alpha = if (darkTheme) 0.65f else 0.35f),
                            radius = segW * 0.9f,
                            center = Offset(x, headY),
                        )
                    }
                }
            }

            LiveAnimeStyle.PARTICLES -> {
                val maxDistSq = (w * 0.24f) * (w * 0.24f)
                for (i in 0 until pCount) {
                    val xi = pX[i] * w
                    val yi = pY[i] * h
                    val col = when (i % 3) {
                        0 -> primaryAccent
                        1 -> secondaryAccent
                        else -> if (darkTheme) NeonMagenta else tertiaryAccent
                    }
                    drawCircle(
                        color = col.copy(alpha = if (darkTheme) 0.24f else 0.14f),
                        radius = pRadius[i] * 3.4f,
                        center = Offset(xi, yi),
                    )
                    drawCircle(
                        color = col.copy(alpha = if (darkTheme) 0.68f else 0.36f),
                        radius = pRadius[i],
                        center = Offset(xi, yi),
                    )
                    if (i < pCount - 1) {
                        val lim = if (quality == LiveAnimeQuality.LOW) i + 3 else minOf(pCount, i + 5)
                        for (j in i + 1 until lim) {
                            val xj = pX[j] * w
                            val yj = pY[j] * h
                            val dx = xi - xj
                            val dy = yi - yj
                            val distSq = dx * dx + dy * dy
                            if (distSq < maxDistSq) {
                                val alpha = (1f - distSq / maxDistSq) * if (darkTheme) 0.28f else 0.14f
                                drawLine(
                                    color = lineColor.copy(alpha = alpha),
                                    start = Offset(xi, yi),
                                    end = Offset(xj, yj),
                                    strokeWidth = 1.2f,
                                )
                            }
                        }
                    }
                }
            }

            LiveAnimeStyle.GRID -> {
                val phase = ((frame * 0.014f) % 1f)
                val horizonY = h * 0.36f
                val vLines = colCount.coerceAtLeast(10)
                val cx = w * 0.5f
                val lineAlpha = if (darkTheme) 0.24f else 0.13f
                for (i in 0..vLines) {
                    val t = i.toFloat() / vLines
                    val bottomX = -w * 0.25f + t * w * 1.5f
                    val topX = cx + (bottomX - cx) * 0.16f
                    drawLine(
                        color = primaryAccent.copy(alpha = lineAlpha),
                        start = Offset(topX, horizonY),
                        end = Offset(bottomX, h),
                        strokeWidth = 1.2f,
                    )
                }
                val hLines = 12
                for (i in 0 until hLines) {
                    val raw = (i + phase) / hLines
                    val eased = raw * raw
                    val y = horizonY + eased * (h - horizonY)
                    drawLine(
                        color = secondaryAccent.copy(alpha = lineAlpha * (0.4f + eased * 0.9f)),
                        start = Offset(0f, y),
                        end = Offset(w, y),
                        strokeWidth = 1.2f + eased,
                    )
                }
                // Radar scan beam
                val scanY = ((frame * 0.008f) % 1f) * h
                drawRect(
                    color = primaryAccent.copy(alpha = if (darkTheme) 0.14f else 0.08f),
                    topLeft = Offset(0f, scanY - 18f),
                    size = Size(w, 36f),
                )
                drawLine(
                    color = primaryAccent.copy(alpha = if (darkTheme) 0.55f else 0.28f),
                    start = Offset(0f, scanY),
                    end = Offset(w, scanY),
                    strokeWidth = 2f,
                )
                // Soft ambient horizon glow
                val pulse = 0.2f + 0.12f * sin(frame * 0.06f).toFloat()
                drawRect(
                    color = secondaryAccent.copy(alpha = pulse * if (darkTheme) 0.6f else 0.3f),
                    topLeft = Offset(0f, horizonY - 2f),
                    size = Size(w, 4f),
                )
            }
        }

        // Subtle readability scrim so chat, code blocks, and UI chrome always maintain crisp contrast.
        drawRect(color = scrim)
    }
}

/** Optional glowing animated border modifier used on selected chrome when Live Anime Engine is ON. */
fun Modifier.liveAnimeBorder(
    enabled: Boolean,
    animated: Boolean,
    shape: Shape = RoundedCornerShape(16.dp),
): Modifier = if (!enabled) this else composed {
    if (!animated) {
        this.border(1.dp, NeonCyan.copy(alpha = 0.48f), shape)
    } else {
        val transition = rememberInfiniteTransition(label = "anime_border")
        val shift by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2800, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "anime_border_shift",
        )
        val startColor = Color(
            red = NeonCyan.red + (NeonViolet.red - NeonCyan.red) * shift,
            green = NeonCyan.green + (NeonViolet.green - NeonCyan.green) * shift,
            blue = NeonCyan.blue + (NeonViolet.blue - NeonCyan.blue) * shift,
            alpha = 0.62f,
        )
        val endColor = Color(
            red = NeonViolet.red + (NeonMagenta.red - NeonViolet.red) * shift,
            green = NeonViolet.green + (NeonMagenta.green - NeonViolet.green) * shift,
            blue = NeonViolet.blue + (NeonMagenta.blue - NeonViolet.blue) * shift,
            alpha = 0.55f,
        )
        this.border(
            width = 1.dp,
            brush = Brush.linearGradient(listOf(startColor, endColor)),
            shape = shape,
        )
    }
}

/** Compact neon "thinking" sweep bar shown during generation only when Live Anime Engine is ON. */
@Composable
fun LiveAnimeThinkingPulse(modifier: Modifier = Modifier) {
    val config = LocalLiveAnimeConfig.current
    val canAnimate = rememberLiveAnimeCanAnimate(config)
    val phase = if (canAnimate) {
        val transition = rememberInfiniteTransition(label = "anime_thinking")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "anime_thinking_phase",
        ).value
    } else {
        0.5f
    }
    Box(
        modifier = modifier
            .fillMaxWidth(0.56f)
            .height(4.dp)
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val barW = size.width * 0.42f
            val left = (size.width + barW) * phase - barW
            drawRect(
                color = NeonCyan,
                topLeft = Offset(left.coerceAtLeast(0f), 0f),
                size = Size(barW.coerceAtMost(size.width - left.coerceAtLeast(0f)).coerceAtLeast(0f), size.height),
            )
            drawRect(
                color = NeonViolet.copy(alpha = 0.7f),
                topLeft = Offset((left + barW * 0.5f).coerceAtLeast(0f), 0f),
                size = Size((barW * 0.4f).coerceAtMost(size.width).coerceAtLeast(0f), size.height),
            )
        }
    }
}
