package me.rerere.rikkahub.ui.components.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import me.rerere.rikkahub.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

private val SplashBgColor = Color(0xFF040918)
private val SplashBlue = Color(0xFF4C8DFF)
private val SplashCyan = Color(0xFF5CE1FF)
private val SplashViolet = Color(0xFFB14EFF)
private val SplashTrackColor = Color(0xFF1A223A)
private val SplashMutedText = Color(0xFFB7C4DC)
private const val DESIGN_W = 720f
private const val DESIGN_H = 1280f
private const val MARK_DESIGN_SIZE = 573f
private const val MARK_OFFSET_Y_DESIGN = -40f
private const val PROGRESS_Y_DESIGN = 1095f
private const val SPLASH_FRAME_MS = 33L
private const val PARTICLE_COUNT = 22
private val TITLE_LETTERS = listOf("R", "U", "A", "K")

/**
 * Animated v2 RUAK AGENT cold-start splash matching `ruak_splash_art.webp` geometry:
 * - Centered 720x1280 design box so there is zero jump from the first-frame windowBackground.
 * - Solid `#040918` edge blend, drifting blue/violet glows, rising spark particles.
 * - Breathing logo tile (`ruak_splash_mark`, 573/720 width, centered 40 design px above center)
 *   with pulsing halo and diagonal light sweep every 1.5 s.
 * - Letter-by-letter "RUAK", "CODING AGENT™", real progress bar at design y=1095 with glowing head,
 *   and footer credits. Pre-allocated arrays; 30 FPS step; zero per-frame allocations.
 */
@Composable
fun RuakSplashOverlay(
    progress: Float = 0f,
    percent: Int = (progress * 100f).toInt().coerceIn(0, 100),
    statusText: String = "Starting RUAK AGENT…",
    modifier: Modifier = Modifier,
) {
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
        label = "ruak_splash_real_progress",
    )

    // Pre-allocated rising particles (zero per-frame heap allocations).
    val pX = remember {
        val rng = Random(2026)
        FloatArray(PARTICLE_COUNT) { rng.nextFloat() }
    }
    val pY = remember {
        val rng = Random(777)
        FloatArray(PARTICLE_COUNT) { rng.nextFloat() }
    }
    val pSpeed = remember {
        val rng = Random(108)
        FloatArray(PARTICLE_COUNT) { 0.004f + rng.nextFloat() * 0.009f }
    }
    val pSize = remember {
        val rng = Random(512)
        FloatArray(PARTICLE_COUNT) { 1.8f + rng.nextFloat() * 3.4f }
    }
    val sweepPath = remember { Path() }

    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            for (i in 0 until PARTICLE_COUNT) {
                var ny = pY[i] - pSpeed[i]
                if (ny < -0.04f) ny = 1.04f
                pY[i] = ny
            }
            tick++
            delay(SPLASH_FRAME_MS)
        }
    }

    val elapsedMs = tick * SPLASH_FRAME_MS
    val breathPhase = ((elapsedMs % 2800L) / 2800f) * 2f * PI.toFloat()
    val breathScale = 1.02f + 0.02f * sin(breathPhase)
    val haloAlpha = 0.24f + 0.16f * (0.5f + 0.5f * sin(breathPhase))
    // Diagonal light sweep crossing tile every 1.5 seconds.
    val sweepPhase = ((elapsedMs % 1500L) / 1500f)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(SplashBgColor),
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val availW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val availH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val boxScale = minOf(availW / DESIGN_W, availH / DESIGN_H)
        val boxW = with(density) { (DESIGN_W * boxScale).toDp() }
        val boxH = with(density) { (DESIGN_H * boxScale).toDp() }
        val markSizeDp = with(density) { (MARK_DESIGN_SIZE * boxScale).toDp() }
        val markCornerDp = with(density) { (112f * boxScale).toDp() }
        val markOffsetYPx = (MARK_OFFSET_Y_DESIGN * boxScale).roundToInt()

        // Full-screen drifting ambient glows + rising tiny spark particles.
        Canvas(modifier = Modifier.fillMaxSize()) {
            val t = elapsedMs * 0.00055f
            val w = size.width
            val h = size.height

            val blueCx = w * (0.34f + 0.10f * sin(t))
            val blueCy = h * (0.44f + 0.06f * cos(t * 0.9f))
            drawCircle(
                color = SplashBlue.copy(alpha = 0.16f),
                radius = w * 0.62f,
                center = Offset(blueCx, blueCy),
            )
            drawCircle(
                color = SplashBlue.copy(alpha = 0.10f),
                radius = w * 0.36f,
                center = Offset(blueCx, blueCy),
            )

            val violetCx = w * (0.72f + 0.10f * cos(t * 0.8f))
            val violetCy = h * (0.30f + 0.07f * sin(t * 1.1f))
            drawCircle(
                color = SplashViolet.copy(alpha = 0.16f),
                radius = w * 0.56f,
                center = Offset(violetCx, violetCy),
            )

            // Pulsing halo centered behind the logo mark.
            val haloCy = h * 0.5f + markOffsetYPx
            drawCircle(
                color = SplashCyan.copy(alpha = haloAlpha * 0.38f),
                radius = MARK_DESIGN_SIZE * boxScale * 0.68f,
                center = Offset(w * 0.5f, haloCy),
            )
            drawCircle(
                color = SplashViolet.copy(alpha = haloAlpha * 0.28f),
                radius = MARK_DESIGN_SIZE * boxScale * 0.56f,
                center = Offset(w * 0.5f, haloCy),
            )

            // Rising spark particles.
            for (i in 0 until PARTICLE_COUNT) {
                val px = pX[i] * w
                val py = pY[i] * h
                val col = if (i % 2 == 0) SplashCyan else SplashViolet
                val r = pSize[i] * boxScale
                val a = (0.18f + 0.34f * (1f - kotlin.math.abs(pY[i] - 0.5f) * 1.8f)).coerceIn(0.05f, 0.55f)
                drawCircle(
                    color = col.copy(alpha = a),
                    radius = r,
                    center = Offset(px, py),
                )
            }
        }

        // Centered 720x1280 design box guaranteeing exact alignment with ruak_splash_art.webp.
        Box(
            modifier = Modifier.size(boxW, boxH),
        ) {
            // Animated logo tile with breathing scale + diagonal light sweep.
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset { IntOffset(0, markOffsetYPx) }
                    .size(markSizeDp)
                    .graphicsLayer {
                        scaleX = breathScale
                        scaleY = breathScale
                    }
                    .clip(RoundedCornerShape(markCornerDp)),
            ) {
                Image(
                    painter = painterResource(R.drawable.ruak_splash_mark),
                    contentDescription = "RUAK AGENT",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val bandW = w * 0.28f
                    val startX = -bandW * 1.6f + (w + bandW * 3.2f) * sweepPhase
                    sweepPath.reset()
                    sweepPath.moveTo(startX, 0f)
                    sweepPath.lineTo(startX + bandW, 0f)
                    sweepPath.lineTo(startX + bandW - h * 0.42f, h)
                    sweepPath.lineTo(startX - h * 0.42f, h)
                    sweepPath.close()
                    drawPath(
                        path = sweepPath,
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.White.copy(alpha = 0.24f),
                                SplashCyan.copy(alpha = 0.14f),
                                Color.Transparent,
                            ),
                            startX = startX - h * 0.42f,
                            endX = startX + bandW,
                        ),
                    )
                }
            }

            // Title "RUAK" (letters appear one by one) + "CODING AGENT™" below tile.
            val titleTopDp = with(density) { (902f * boxScale).toDp() }
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = titleTopDp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(with(density) { (6f * boxScale).toDp() }),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(with(density) { (10f * boxScale).toDp() }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TITLE_LETTERS.forEachIndexed { idx, letter ->
                        val revealAt = 90L + idx * 140L
                        val targetAlpha = if (elapsedMs >= revealAt) 1f else 0f
                        val letterAlpha by animateFloatAsState(
                            targetValue = targetAlpha,
                            animationSpec = tween(durationMillis = 280),
                            label = "splash_letter_$idx",
                        )
                        Text(
                            text = letter,
                            color = Color.White,
                            fontSize = with(density) { (68f * boxScale).toSp() },
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = with(density) { (8f * boxScale).toSp() },
                            style = TextStyle(
                                shadow = Shadow(
                                    color = SplashCyan.copy(alpha = 0.65f),
                                    blurRadius = 22f * boxScale,
                                )
                            ),
                            modifier = Modifier
                                .alpha(letterAlpha)
                                .graphicsLayer {
                                    translationY = (1f - letterAlpha) * 16f * boxScale
                                },
                        )
                    }
                }
                val subAlpha by animateFloatAsState(
                    targetValue = if (elapsedMs >= 640L) 1f else 0f,
                    animationSpec = tween(durationMillis = 360),
                    label = "splash_subtitle",
                )
                Text(
                    text = "CODING AGENT™",
                    color = Color(0xFFB5D6FF),
                    fontSize = with(density) { (22f * boxScale).toSp() },
                    fontWeight = FontWeight.Medium,
                    letterSpacing = with(density) { (8f * boxScale).toSp() },
                    modifier = Modifier.alpha(subAlpha),
                )
            }

            // Real progress bar (blue -> violet with glowing head) at design y=1095.
            val barWidthDp = with(density) { (440f * boxScale).toDp() }
            val barHeightDp = with(density) { (10f * boxScale).toDp() }
            val barTopDp = with(density) { (PROGRESS_Y_DESIGN * boxScale).toDp() }
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = barTopDp)
                    .width(barWidthDp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(with(density) { (10f * boxScale).toDp() }),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(barHeightDp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(50))
                            .background(SplashTrackColor),
                    )
                    val p = animatedProgress.coerceAtLeast(0.03f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(p)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(50))
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(SplashBlue, SplashCyan, SplashViolet)
                                )
                            ),
                    )
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val headX = (size.width * p).coerceIn(0f, size.width)
                        val cy = size.height * 0.5f
                        drawCircle(
                            color = SplashViolet.copy(alpha = 0.50f),
                            radius = size.height * 2.1f,
                            center = Offset(headX, cy),
                        )
                        drawCircle(
                            color = Color.White,
                            radius = size.height * 0.72f,
                            center = Offset(headX, cy),
                        )
                    }
                }
                Text(
                    text = "$statusText  ${percent.coerceIn(0, 100)}%",
                    color = SplashMutedText,
                    fontSize = with(density) { (18f * boxScale).toSp() },
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Bottom attribution matching target splash preview.
            val footerTopDp = with(density) { (1168f * boxScale).toDp() }
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(y = footerTopDp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(with(density) { (6f * boxScale).toDp() }),
            ) {
                Text(
                    text = "DEVELOPED BY AFTAB KHAN™",
                    color = Color.White.copy(alpha = 0.94f),
                    fontSize = with(density) { (18f * boxScale).toSp() },
                    fontWeight = FontWeight.Bold,
                    letterSpacing = with(density) { (2.6f * boxScale).toSp() },
                    style = TextStyle(
                        shadow = Shadow(
                            color = SplashViolet.copy(alpha = 0.75f),
                            blurRadius = 16f * boxScale,
                        )
                    ),
                )
                Text(
                    text = "© 2026 AFTAB KHAN",
                    color = SplashMutedText.copy(alpha = 0.76f),
                    fontSize = with(density) { (14f * boxScale).toSp() },
                    letterSpacing = with(density) { (2.2f * boxScale).toSp() },
                )
            }
        }
    }
}
