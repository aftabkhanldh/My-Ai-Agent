package me.rerere.rikkahub.ui.theme

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private val MATRIX_GLYPHS = "01アイウエオカキクケコサシスセソRUAK<>{}[]/*+=#$%".toCharArray()

@Composable
fun rememberLiveAnimePauseReason(config: LiveAnimeRuntimeConfig): LiveAnimePauseReason {
    val context = LocalContext.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val isResumed = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val powerSave = remember(context, isResumed) { isPowerSaveEnabled(context) }
    val animatorScale = remember(context, isResumed) { readAnimatorDurationScale(context) }
    return LiveAnimePolicy.pauseReason(
        enabled = config.enabled,
        isResumed = isResumed,
        isPowerSaveMode = powerSave,
        animatorDurationScale = animatorScale,
    )
}

@Composable
fun rememberLiveAnimeCanAnimate(config: LiveAnimeRuntimeConfig): Boolean =
    rememberLiveAnimePauseReason(config) == LiveAnimePauseReason.ACTIVE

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
 * Full-screen procedural Canvas background with 3 unmistakably distinct modes:
 * 1. MATRIX: real falling code glyphs (pre-allocated CharArray + Paint, zero per-frame text layout).
 * 2. PARTICLES: large glowing multi-depth floating bubbles (14–48 dp feel) + soft pulse + energy links.
 * 3. GRID: full-screen moving perspective grid (both top & bottom halves filled), scan beam, and data pulses.
 *
 * Pre-allocates all arrays and Paint objects outside Canvas draw lambda; capped at 30 FPS.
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
    val palette = LiveAnimePolicy.paletteFor(style)

    // Pre-allocated Matrix state & Paint (zero per-frame text layout or String allocation).
    val colCount = quality.columnCount
    val trailLen = 14
    val colY = remember(colCount) {
        val rng = Random(42)
        FloatArray(colCount) { rng.nextFloat() * 1.2f - 0.1f }
    }
    val colSpeed = remember(colCount) {
        val rng = Random(99)
        FloatArray(colCount) { 0.011f + rng.nextFloat() * 0.018f }
    }
    val colGlyphIdx = remember(colCount) {
        val rng = Random(123)
        IntArray(colCount * trailLen) { rng.nextInt(MATRIX_GLYPHS.size) }
    }
    val glyphPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
    }

    // Pre-allocated Neon Bubble state (3 depth layers: far/mid/near).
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
        FloatArray(pCount) { (rng.nextFloat() - 0.5f) * 0.0045f }
    }
    val pVy = remember(pCount) {
        val rng = Random(37)
        FloatArray(pCount) { -0.0018f - rng.nextFloat() * 0.0042f }
    }
    val pDepth = remember(pCount) {
        val rng = Random(47)
        FloatArray(pCount) { 0.35f + rng.nextFloat() * 0.95f }
    }
    val pBaseRadius = remember(pCount) {
        val rng = Random(53)
        FloatArray(pCount) { 26f + rng.nextFloat() * 68f }
    }
    val pPhase = remember(pCount) {
        val rng = Random(71)
        FloatArray(pCount) { rng.nextFloat() * 2f * PI.toFloat() }
    }

    // Pre-allocated Grid Scan data pulse positions.
    val pulseCount = 10
    val pulsePos = remember {
        val rng = Random(202)
        FloatArray(pulseCount) { rng.nextFloat() }
    }
    val pulseCol = remember(colCount) {
        val rng = Random(303)
        IntArray(pulseCount) { rng.nextInt(colCount.coerceAtLeast(10)) }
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
                        if (next > 1.32f) {
                            next = -0.06f
                        }
                        colY[i] = next
                        // Rotate head character smoothly every few frames (integer math only).
                        if ((tick + i) % 3L == 0L) {
                            val base = i * trailLen
                            colGlyphIdx[base] = (colGlyphIdx[base] + 1) % MATRIX_GLYPHS.size
                        }
                    }
                }
                LiveAnimeStyle.PARTICLES -> {
                    for (i in 0 until pCount) {
                        val d = pDepth[i]
                        var nx = pX[i] + pVx[i] * d
                        var ny = pY[i] + pVy[i] * d
                        if (nx < -0.12f) nx = 1.12f else if (nx > 1.12f) nx = -0.12f
                        if (ny < -0.14f) ny = 1.14f
                        pX[i] = nx
                        pY[i] = ny
                    }
                }
                LiveAnimeStyle.GRID -> {
                    for (i in 0 until pulseCount) {
                        var np = pulsePos[i] + 0.022f + (i % 3) * 0.006f
                        if (np > 1.05f) np = 0f
                        pulsePos[i] = np
                    }
                }
            }
            tick++
            delay(intervalMs)
        }
    }

    val baseBg = if (darkTheme) palette.baseBg else when (style) {
        LiveAnimeStyle.MATRIX -> Color(0xFFE6FFF2)
        LiveAnimeStyle.PARTICLES -> Color(0xFFF3EBFF)
        LiveAnimeStyle.GRID -> Color(0xFFE6F4FF)
    }
    val scrim = if (darkTheme) palette.scrimDark else palette.scrimLight
    val headArgb = if (darkTheme) Color(0xFFE8FFF4).toArgb() else Color(0xFF004D29).toArgb()
    val primaryArgb = palette.primary.toArgb()
    val tertiaryArgb = palette.tertiary.toArgb()

    Canvas(modifier = modifier.background(baseBg)) {
        val frame = tick
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        when (style) {
            LiveAnimeStyle.MATRIX -> {
                val stepX = w / colCount
                val glyphSize = (stepX * 0.86f).coerceIn(18f, 36f)
                val stepY = glyphSize * 1.18f
                glyphPaint.textSize = glyphSize
                drawIntoCanvas { canvas ->
                    val nc = canvas.nativeCanvas
                    for (i in 0 until colCount) {
                        val x = i * stepX + stepX * 0.5f
                        val headY = colY[i] * h
                        val baseIdx = i * trailLen
                        for (s in 0 until trailLen) {
                            val y = headY - s * stepY
                            if (y < -stepY || y > h + stepY) continue
                            val fade = 1f - (s.toFloat() / trailLen)
                            val alpha = if (s == 0) {
                                if (darkTheme) 0.96f else 0.72f
                            } else {
                                (fade * fade * if (darkTheme) 0.78f else 0.45f)
                            }
                            glyphPaint.color = when {
                                s == 0 -> headArgb
                                i % 3 == 0 -> tertiaryArgb
                                else -> primaryArgb
                            }
                            glyphPaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
                            val chIdx = colGlyphIdx[baseIdx + s]
                            nc.drawText(MATRIX_GLYPHS, chIdx, 1, x, y, glyphPaint)
                        }
                    }
                }
            }

            LiveAnimeStyle.PARTICLES -> {
                val maxDistSq = (w * 0.34f) * (w * 0.34f)
                val t = frame * 0.045f
                // Soft ambient corner clouds so the whole indigo canvas feels alive.
                drawCircle(
                    color = palette.primary.copy(alpha = if (darkTheme) 0.14f else 0.10f),
                    radius = w * 0.58f,
                    center = Offset(w * (0.24f + 0.08f * sin(t * 0.35f)), h * 0.25f),
                )
                drawCircle(
                    color = palette.secondary.copy(alpha = if (darkTheme) 0.13f else 0.09f),
                    radius = w * 0.52f,
                    center = Offset(w * (0.78f + 0.07f * cos(t * 0.3f)), h * 0.72f),
                )
                for (i in 0 until pCount) {
                    val xi = pX[i] * w
                    val yi = pY[i] * h
                    val pulse = 0.88f + 0.16f * sin(t + pPhase[i])
                    val r = pBaseRadius[i] * pDepth[i] * pulse
                    val col = when (i % 3) {
                        0 -> palette.primary
                        1 -> palette.secondary
                        else -> palette.tertiary
                    }
                    // Multi-ring soft glowing bubble (zero Brush allocations per frame).
                    drawCircle(
                        color = col.copy(alpha = if (darkTheme) 0.12f else 0.08f),
                        radius = r * 1.45f,
                        center = Offset(xi, yi),
                    )
                    drawCircle(
                        color = col.copy(alpha = if (darkTheme) 0.24f else 0.15f),
                        radius = r,
                        center = Offset(xi, yi),
                    )
                    drawCircle(
                        color = col.copy(alpha = if (darkTheme) 0.42f else 0.24f),
                        radius = r,
                        center = Offset(xi, yi),
                        style = Stroke(width = 2.2f),
                    )
                    // Specular bubble highlight dot.
                    drawCircle(
                        color = Color.White.copy(alpha = if (darkTheme) 0.42f else 0.30f),
                        radius = r * 0.22f,
                        center = Offset(xi - r * 0.32f, yi - r * 0.32f),
                    )
                    val lim = minOf(pCount, i + 5)
                    for (j in i + 1 until lim) {
                        val xj = pX[j] * w
                        val yj = pY[j] * h
                        val dx = xi - xj
                        val dy = yi - yj
                        val distSq = dx * dx + dy * dy
                        if (distSq < maxDistSq) {
                            val alpha = (1f - distSq / maxDistSq) * if (darkTheme) 0.36f else 0.20f
                            drawLine(
                                color = palette.tertiary.copy(alpha = alpha),
                                start = Offset(xi, yi),
                                end = Offset(xj, yj),
                                strokeWidth = 2f,
                            )
                        }
                    }
                }
            }

            LiveAnimeStyle.GRID -> {
                val phase = (frame * 0.022f) % 1f
                val horizonY = h * 0.48f
                val vLines = colCount.coerceAtLeast(12)
                val cx = w * 0.5f
                val lineAlpha = if (darkTheme) 0.34f else 0.18f

                // Ambient horizon glow filling the center band.
                drawRect(
                    color = palette.secondary.copy(alpha = if (darkTheme) 0.16f else 0.09f),
                    topLeft = Offset(0f, horizonY - h * 0.08f),
                    size = Size(w, h * 0.16f),
                )

                // FULL-SCREEN dual perspective grid: both upper ceiling grid AND lower floor grid!
                for (i in 0..vLines) {
                    val t = i.toFloat() / vLines
                    val outerX = -w * 0.45f + t * w * 1.9f
                    val innerX = cx + (outerX - cx) * 0.10f
                    // Upper ceiling perspective lines (no empty top third!)
                    drawLine(
                        color = palette.secondary.copy(alpha = lineAlpha * 0.78f),
                        start = Offset(outerX, 0f),
                        end = Offset(innerX, horizonY),
                        strokeWidth = 1.5f,
                    )
                    // Lower floor perspective lines
                    drawLine(
                        color = palette.primary.copy(alpha = lineAlpha),
                        start = Offset(innerX, horizonY),
                        end = Offset(outerX, h),
                        strokeWidth = 1.7f,
                    )
                }

                val hLines = 11
                for (i in 0 until hLines) {
                    val raw = (i + phase) / hLines
                    val eased = raw * raw
                    // Upper ceiling horizontal lines
                    val topY = horizonY - eased * horizonY
                    drawLine(
                        color = palette.secondary.copy(alpha = lineAlpha * (0.25f + eased * 0.85f)),
                        start = Offset(0f, topY),
                        end = Offset(w, topY),
                        strokeWidth = 1.1f + eased * 1.3f,
                    )
                    // Lower floor horizontal lines
                    val botY = horizonY + eased * (h - horizonY)
                    drawLine(
                        color = palette.primary.copy(alpha = lineAlpha * (0.28f + eased * 0.9f)),
                        start = Offset(0f, botY),
                        end = Offset(w, botY),
                        strokeWidth = 1.2f + eased * 1.6f,
                    )
                }

                // Bright horizon bar.
                drawLine(
                    color = palette.tertiary.copy(alpha = if (darkTheme) 0.55f else 0.30f),
                    start = Offset(0f, horizonY),
                    end = Offset(w, horizonY),
                    strokeWidth = 2.6f,
                )

                // Data pulses racing along perspective grid lines.
                for (p in 0 until pulseCount) {
                    val colIdx = pulseCol[p] % (vLines + 1)
                    val t = colIdx.toFloat() / vLines
                    val outerX = -w * 0.45f + t * w * 1.9f
                    val innerX = cx + (outerX - cx) * 0.10f
                    val k = pulsePos[p]
                    val eased = k * k
                    val px = innerX + (outerX - innerX) * eased
                    val py = if (p % 2 == 0) {
                        horizonY + (h - horizonY) * eased
                    } else {
                        horizonY - horizonY * eased
                    }
                    val pColor = if (p % 3 == 0) palette.tertiary else palette.primary
                    drawCircle(
                        color = pColor.copy(alpha = if (darkTheme) 0.38f else 0.22f),
                        radius = 12f + eased * 12f,
                        center = Offset(px, py),
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = if (darkTheme) 0.85f else 0.50f),
                        radius = 3.5f + eased * 3.5f,
                        center = Offset(px, py),
                    )
                }

                // Sweeping full-width radar scan beam.
                val scanY = ((frame * 0.011f) % 1f) * h
                drawRect(
                    color = palette.primary.copy(alpha = if (darkTheme) 0.16f else 0.09f),
                    topLeft = Offset(0f, scanY - 26f),
                    size = Size(w, 52f),
                )
                drawLine(
                    color = palette.primary.copy(alpha = if (darkTheme) 0.82f else 0.44f),
                    start = Offset(0f, scanY),
                    end = Offset(w, scanY),
                    strokeWidth = 3f,
                )
            }
        }

        // Light scrim so the live engine is clearly visible across the full screen while text stays sharp.
        drawRect(color = scrim)
    }
}

/** Optional glowing animated border modifier using active mode's palette. */
fun Modifier.liveAnimeBorder(
    enabled: Boolean,
    animated: Boolean,
    shape: Shape = RoundedCornerShape(16.dp),
): Modifier = if (!enabled) this else composed {
    val config = LocalLiveAnimeConfig.current
    val palette = LiveAnimePolicy.paletteFor(config.style)
    if (!animated) {
        this.border(1.dp, palette.primary.copy(alpha = 0.52f), shape)
    } else {
        val transition = rememberInfiniteTransition(label = "anime_border")
        val shift by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2600, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "anime_border_shift",
        )
        val startColor = Color(
            red = palette.primary.red + (palette.secondary.red - palette.primary.red) * shift,
            green = palette.primary.green + (palette.secondary.green - palette.primary.green) * shift,
            blue = palette.primary.blue + (palette.secondary.blue - palette.primary.blue) * shift,
            alpha = 0.72f,
        )
        val endColor = Color(
            red = palette.secondary.red + (palette.tertiary.red - palette.secondary.red) * shift,
            green = palette.secondary.green + (palette.tertiary.green - palette.secondary.green) * shift,
            blue = palette.secondary.blue + (palette.tertiary.blue - palette.secondary.blue) * shift,
            alpha = 0.62f,
        )
        this.border(
            width = 1.dp,
            brush = Brush.linearGradient(listOf(startColor, endColor)),
            shape = shape,
        )
    }
}

/**
 * Interactive ON-mode press feedback observing [interactionSource] without stealing clicks:
 * - Scales down gently on press (0.97f).
 * - Radial glow burst expanding from the exact touch point.
 * - Bright border runner sweeping across the outline.
 * Returns `this` unchanged when Live Anime Engine is OFF.
 */
fun Modifier.ruakPressGlow(
    interactionSource: MutableInteractionSource,
    enabled: Boolean,
    cornerRadiusDp: Float = 20f,
): Modifier = if (!enabled) this else composed {
    val config = LocalLiveAnimeConfig.current
    val palette = LiveAnimePolicy.paletteFor(config.style)
    var touchOffset by remember { mutableStateOf(Offset.Zero) }
    val scale = remember { Animatable(1f) }
    val glowProgress = remember { Animatable(0f) }

    LaunchedEffect(interactionSource) {
        interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> {
                    touchOffset = interaction.pressPosition
                    launch { scale.animateTo(0.968f, tween(90)) }
                    launch {
                        glowProgress.snapTo(0.08f)
                        glowProgress.animateTo(1f, tween(340))
                    }
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    launch { scale.animateTo(1f, tween(160)) }
                    launch { glowProgress.animateTo(0f, tween(280)) }
                }
            }
        }
    }

    this
        .graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        }
        .drawWithContent {
            drawContent()
            val g = glowProgress.value
            if (g > 0.01f) {
                val center = if (touchOffset == Offset.Zero) {
                    Offset(size.width * 0.5f, size.height * 0.5f)
                } else {
                    touchOffset
                }
                val maxR = maxOf(size.width, size.height) * 0.72f
                drawCircle(
                    color = palette.primary.copy(alpha = (1f - g * 0.65f) * 0.28f),
                    radius = maxR * g.coerceAtLeast(0.15f),
                    center = center,
                )
                drawRoundRect(
                    color = palette.secondary.copy(alpha = (1f - g * 0.5f) * 0.75f),
                    cornerRadius = CornerRadius(cornerRadiusDp.dp.toPx()),
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
        }
}

/** Logo-powered "thinking" indicator shown during generation when Live Anime Engine is ON. */
@Composable
fun LiveAnimeThinkingPulse(modifier: Modifier = Modifier) {
    val config = LocalLiveAnimeConfig.current
    val palette = LiveAnimePolicy.paletteFor(config.style)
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
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(if (LocalDarkMode.current) palette.glassDark else palette.glassLight)
            .border(1.dp, palette.primary.copy(alpha = 0.52f), RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier.size(22.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                drawArc(
                    color = palette.primary,
                    startAngle = phase * 360f,
                    sweepAngle = 210f,
                    useCenter = false,
                    style = Stroke(width = 2.2f),
                )
            }
            Image(
                painter = painterResource(R.drawable.ruak_splash_mark),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(16.dp)
                    .clip(RoundedCornerShape(4.dp)),
            )
        }
        Text(
            text = "Thinking…",
            color = palette.primary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(0.32f)
                .height(3.dp)
                .clip(RoundedCornerShape(50))
                .background(palette.primary.copy(alpha = 0.18f))
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val barW = size.width * 0.45f
                val left = (size.width + barW) * phase - barW
                val clippedLeft = left.coerceAtLeast(0f)
                val clippedW = (left + barW).coerceAtMost(size.width) - clippedLeft
                if (clippedW > 0f) {
                    drawRect(
                        color = palette.primary,
                        topLeft = Offset(clippedLeft, 0f),
                        size = Size(clippedW, size.height),
                    )
                }
            }
        }
    }
}

/** Procedural neon banner used at the top of DeveloperPage. */
@Composable
fun RuakAnimatedBanner(
    modifier: Modifier = Modifier,
) {
    val canAnimate = rememberLiveAnimeCanAnimate(
        LocalLiveAnimeConfig.current.copy(enabled = true)
    )
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(canAnimate) {
        if (!canAnimate) return@LaunchedEffect
        while (true) {
            tick++
            delay(33L)
        }
    }
    val nodesX = remember {
        val rng = Random(91)
        FloatArray(16) { rng.nextFloat() }
    }
    val nodesY = remember {
        val rng = Random(92)
        FloatArray(16) { rng.nextFloat() }
    }
    Canvas(
        modifier = modifier.background(
            Brush.linearGradient(
                listOf(Color(0xFF040B20), Color(0xFF150A38), Color(0xFF041C2B))
            )
        )
    ) {
        val t = tick * 0.03f
        val w = size.width
        val h = size.height
        drawCircle(
            color = Color(0xFF4C8DFF).copy(alpha = 0.24f),
            radius = w * 0.46f,
            center = Offset(w * (0.25f + 0.09f * sin(t)), h * 0.45f),
        )
        drawCircle(
            color = Color(0xFFB14EFF).copy(alpha = 0.24f),
            radius = w * 0.42f,
            center = Offset(w * (0.78f + 0.08f * cos(t * 0.8f)), h * 0.35f),
        )
        for (i in nodesX.indices) {
            val nx = ((nodesX[i] + 0.04f * sin(t + i)) % 1f) * w
            val ny = ((nodesY[i] + 0.06f * cos(t * 0.9f + i)) % 1f) * h
            drawCircle(
                color = (if (i % 2 == 0) Color(0xFF00E5FF) else Color(0xFFB14EFF)).copy(alpha = 0.55f),
                radius = 3.5f + (i % 3) * 2.2f,
                center = Offset(nx, ny),
            )
        }
        // Horizontal laser scan line near bottom edge.
        val beamX = ((tick * 0.015f) % 1f) * w
        drawLine(
            color = Color(0xFF00E5FF).copy(alpha = 0.65f),
            start = Offset((beamX - w * 0.28f).coerceAtLeast(0f), h - 2f),
            end = Offset((beamX + w * 0.12f).coerceAtMost(w), h - 2f),
            strokeWidth = 3f,
        )
    }
}
