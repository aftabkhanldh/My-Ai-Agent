package me.rerere.rikkahub.voice

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class VoiceSettingsSnapshot(
    val inputLocale: String = "en-IN",
    val voiceBargeIn: Boolean = false,
)

/** Set from RikkaHubApp.onCreate so LiveSessionService reuses the app's single ChatService loop. */
object VoiceAgentProvider {
    @Volatile
    var agent: VoiceAgent? = null

    @Volatile
    var settingsProvider: () -> VoiceSettingsSnapshot = { VoiceSettingsSnapshot() }

    private val _activeEngine = MutableStateFlow<LiveVoiceEngine?>(null)
    val activeEngine: StateFlow<LiveVoiceEngine?> = _activeEngine.asStateFlow()

    internal fun setEngine(engine: LiveVoiceEngine?) {
        _activeEngine.value = engine
    }
}

class LiveSessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) {
            stopSelf()
            return START_NOT_STICKY
        }
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel("ruak_live", "Live Mode", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val end = PendingIntent.getService(
            this,
            3,
            Intent(this, LiveSessionService::class.java).setAction(ACTION_END),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, "ruak_live")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("RUAK Live Mode")
            .setContentText("Listening. Microphone is in use.")
            .addAction(0, "End Live", end)
            .setOngoing(true)
            .build()
        val agent = VoiceAgentProvider.agent
        val started = runCatching {
            ServiceCompat.startForeground(
                this,
                4102,
                notification,
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
            )
        }.isSuccess
        if (!started || agent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (engine == null) {
            val cfg = VoiceAgentProvider.settingsProvider()
            engine = LiveVoiceEngine(
                context = applicationContext,
                scope = scope,
                agent = agent,
                inputLocale = cfg.inputLocale,
                voiceBargeIn = cfg.voiceBargeIn,
            ).also {
                VoiceAgentProvider.setEngine(it)
                it.start()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        engine?.stop()
        engine = null
        VoiceAgentProvider.setEngine(null)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_END = "ruak.live.END"

        @Volatile
        var engine: LiveVoiceEngine? = null
            private set

        fun start(context: Context) = runCatching {
            ContextCompat.startForegroundService(context, Intent(context, LiveSessionService::class.java))
        }.isSuccess

        fun end(context: Context) {
            context.stopService(Intent(context, LiveSessionService::class.java))
        }
    }
}

class LiveTrampolineActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Grant Microphone in Permissions & Agent Access first.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onPostResume() {
        super.onPostResume()
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            if (LiveSessionService.engine != null) LiveSessionService.end(this) else LiveSessionService.start(this)
        }
        window.decorView.postDelayed({ finish() }, 300)
    }
}

/**
 * Pure lightweight Jetpack Compose Canvas 3D-style Neural Energy Orb.
 * Zero WebView, zero heavy 3D engine — smooth on 2 GB RAM / armeabi-v7a devices.
 */
@Composable
fun LiveHud(engine: LiveVoiceEngine, onSwitchToText: () -> Unit, onEnd: () -> Unit) {
    val ui by engine.ui.collectAsState()
    val effectivePaused = ui.state == LiveState.PAUSED || ui.state == LiveState.OFF || ui.muted

    val targetPrimary = when {
        ui.state == LiveState.LISTENING && !ui.muted -> Color(0xFF00E5FF) // Cyan energy
        ui.state == LiveState.THINKING -> Color(0xFF9C6BFF) // Violet swirl
        ui.state == LiveState.SPEAKING -> Color(0xFFF6B73C) // Warm gold plasma
        else -> Color(0xFF9A7B3B) // Calm obsidian-gold
    }
    val targetSecondary = when {
        ui.state == LiveState.LISTENING && !ui.muted -> Color(0xFF10E89F) // Emerald pulse
        ui.state == LiveState.THINKING -> Color(0xFFF2B644) // Gold counter-orbit
        ui.state == LiveState.SPEAKING -> Color(0xFF33D4FF) // Cyan plasma wave
        else -> Color(0xFF4B3D24) // Dim gold shadow
    }
    val targetCore = when {
        ui.state == LiveState.LISTENING && !ui.muted -> Color(0xFFD6FFFF)
        ui.state == LiveState.THINKING -> Color(0xFFEDE0FF)
        ui.state == LiveState.SPEAKING -> Color(0xFFFFF3C8)
        else -> Color(0xFF6B5936)
    }

    val primary by animateColorAsState(targetPrimary, tween(450), label = "orbPrimary")
    val secondary by animateColorAsState(targetSecondary, tween(450), label = "orbSecondary")
    val coreHighlight by animateColorAsState(targetCore, tween(450), label = "orbCore")
    val smoothedLevel by animateFloatAsState(
        targetValue = if (ui.state == LiveState.LISTENING && !ui.muted) ui.level.coerceIn(0f, 1f) else 0f,
        animationSpec = tween(110),
        label = "micLevel",
    )

    val transition = rememberInfiniteTransition(label = "neuralOrb")
    val orbitDeg by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orbitDeg",
    )
    val breathe by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "breathe",
    )

    val speedMul = when (ui.state) {
        LiveState.THINKING -> 2.4f
        LiveState.SPEAKING -> 1.55f
        LiveState.LISTENING -> if (ui.muted) 0.35f else 1.0f + smoothedLevel * 0.6f
        else -> 0.32f
    }
    val angle = (orbitDeg * speedMul) % 360f
    val speechWave = if (ui.state == LiveState.SPEAKING) (0.35f + 0.5f * sin(orbitDeg * (PI / 45.0)).toFloat().let { kotlin.math.abs(it) }) else 0f
    val energy = when {
        ui.state == LiveState.LISTENING && !ui.muted -> (0.18f + smoothedLevel * 0.82f)
        ui.state == LiveState.SPEAKING -> speechWave
        ui.state == LiveState.THINKING -> 0.45f + 0.18f * breathe
        else -> 0.08f + 0.08f * breathe
    }

    val stateLabel = when {
        ui.muted && ui.state == LiveState.PAUSED -> "MUTED"
        ui.state == LiveState.LISTENING -> "LISTENING"
        ui.state == LiveState.THINKING -> "THINKING"
        ui.state == LiveState.SPEAKING -> "SPEAKING"
        ui.state == LiveState.PAUSED -> "PAUSED"
        else -> "OFF"
    }
    val gold = Color(0xFFE5AE36)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF0E1320), Color(0xFF06080E), Color(0xFF030408)),
                )
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top subtle status header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color(0x33141A29),
                    modifier = Modifier.border(1.dp, gold.copy(alpha = 0.25f), RoundedCornerShape(50)),
                ) {
                    Text(
                        text = "RUAK LIVE",
                        color = gold.copy(alpha = 0.9f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.6.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color(0x33141A29),
                    modifier = Modifier.border(1.dp, primary.copy(alpha = 0.35f), RoundedCornerShape(50)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(primary)
                        )
                        Text(
                            text = stateLabel,
                            color = primary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.2.sp,
                        )
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            // 3D-Look Animated Neural Energy Orb (tap to interrupt / resume)
            val interactionSource = remember { MutableInteractionSource() }
            Canvas(
                modifier = Modifier
                    .size(260.dp)
                    .clickable(interactionSource = interactionSource, indication = null) {
                        if (ui.state == LiveState.PAUSED || ui.state == LiveState.SPEAKING || ui.state == LiveState.THINKING) {
                            engine.interrupt()
                        }
                    }
            ) {
                drawNeuralEnergyOrb(
                    primary = primary,
                    secondary = secondary,
                    coreHighlight = coreHighlight,
                    angleDeg = angle,
                    breathe = breathe,
                    energy = energy,
                    isPaused = effectivePaused,
                    isThinking = ui.state == LiveState.THINKING,
                    isSpeaking = ui.state == LiveState.SPEAKING,
                )
            }

            Spacer(Modifier.height(14.dp))

            Text(
                text = when {
                    ui.error != null -> "Attention"
                    ui.state == LiveState.PAUSED && ui.muted -> "Microphone muted"
                    ui.state == LiveState.PAUSED -> "Tap the orb or Resume"
                    ui.state == LiveState.LISTENING -> "Listening in Hinglish / English…"
                    ui.state == LiveState.THINKING -> "Thinking & checking tools…"
                    ui.state == LiveState.SPEAKING -> "Speaking · tap orb to interrupt"
                    else -> "Ready"
                },
                color = if (ui.error != null) Color(0xFFFF8F8F) else Color(0xFFB8C0D0),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )

            Spacer(Modifier.height(10.dp))

            val messageText = ui.error ?: ui.partial
            if (messageText.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (ui.error != null) Color(0x333B161A) else Color(0x26141A29),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            if (ui.error != null) Color(0x66FF6B6B) else primary.copy(alpha = 0.22f),
                            RoundedCornerShape(18.dp),
                        ),
                ) {
                    SelectionContainer {
                        Text(
                            text = messageText,
                            color = if (ui.error != null) Color(0xFFFFB4B4) else Color(0xFFE8ECF5),
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            textAlign = TextAlign.Center,
                            maxLines = 4,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            // Glassmorphic bottom control pill (fits comfortably on 360dp narrow phones)
            Surface(
                shape = RoundedCornerShape(32.dp),
                color = Color(0xCC121723),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        width = 1.dp,
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                primary.copy(alpha = 0.35f),
                                gold.copy(alpha = 0.25f),
                                secondary.copy(alpha = 0.30f),
                            )
                        ),
                        shape = RoundedCornerShape(32.dp),
                    ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OrbPillButton(
                        label = if (ui.muted) "Unmute" else "Mute",
                        accent = if (ui.muted) Color(0xFFFFB74D) else gold,
                        filled = ui.muted,
                        onClick = { engine.toggleMute() },
                    )
                    OrbPillButton(
                        label = if (ui.state == LiveState.PAUSED) "Resume" else "Pause",
                        accent = if (ui.state == LiveState.PAUSED) Color(0xFF10E89F) else primary,
                        filled = ui.state == LiveState.PAUSED,
                        onClick = { if (ui.state == LiveState.PAUSED) engine.interrupt() else engine.pause() },
                    )
                    OrbPillButton(
                        label = "Text",
                        accent = Color(0xFFD6DCE8),
                        filled = false,
                        onClick = onSwitchToText,
                    )
                    OrbPillButton(
                        label = "End Live",
                        accent = Color(0xFFFF6B6B),
                        filled = true,
                        onClick = onEnd,
                    )
                }
            }
        }
    }
}

@Composable
private fun OrbPillButton(
    label: String,
    accent: Color,
    filled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(24.dp))
            .background(if (filled) accent.copy(alpha = 0.20f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = accent,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

private fun DrawScope.drawNeuralEnergyOrb(
    primary: Color,
    secondary: Color,
    coreHighlight: Color,
    angleDeg: Float,
    breathe: Float,
    energy: Float,
    isPaused: Boolean,
    isThinking: Boolean,
    isSpeaking: Boolean,
) {
    val cx = size.width / 2f
    val cy = size.height / 2f
    val center = Offset(cx, cy)
    val baseRadius = size.minDimension * 0.27f
    val sphereR = baseRadius * (0.94f + 0.06f * breathe + 0.14f * energy)
    val auraAlpha = if (isPaused) 0.22f else (0.34f + 0.26f * energy)

    // 1. Ambient outer aura
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                primary.copy(alpha = auraAlpha * 0.8f),
                secondary.copy(alpha = auraAlpha * 0.35f),
                Color.Transparent,
            ),
            center = center,
            radius = sphereR * 2.1f,
        ),
        radius = sphereR * 2.1f,
        center = center,
    )

    // 2. Back halves of 3 tilted 3D orbital rings (drawn behind sphere for occlusion depth)
    drawOrbitalRing(
        center = center,
        ringRadius = sphereR * 1.48f,
        tiltY = 0.36f,
        rotationDeg = -22f + angleDeg * 0.35f,
        color = primary.copy(alpha = if (isPaused) 0.22f else 0.48f),
        strokePx = (if (isThinking) 3.2f else 2.2f).dp.toPx(),
        frontHalf = false,
    )
    drawOrbitalRing(
        center = center,
        ringRadius = sphereR * 1.62f,
        tiltY = 0.28f,
        rotationDeg = 38f - angleDeg * 0.55f,
        color = secondary.copy(alpha = if (isPaused) 0.16f else 0.42f),
        strokePx = 1.8.dp.toPx(),
        frontHalf = false,
    )
    if (isThinking || isSpeaking) {
        drawOrbitalRing(
            center = center,
            ringRadius = sphereR * 1.32f,
            tiltY = 0.44f,
            rotationDeg = 95f + angleDeg * 0.9f,
            color = coreHighlight.copy(alpha = 0.38f),
            strokePx = 1.5.dp.toPx(),
            frontHalf = false,
        )
    }

    // 3. Subtle pulsing wave ring around the sphere
    val waveRadius = sphereR * (1.14f + 0.08f * energy)
    val waveSweep = if (isPaused) 140f else (180f + 160f * energy)
    drawArc(
        color = primary.copy(alpha = if (isPaused) 0.14f else 0.32f + 0.28f * energy),
        startAngle = -90f + angleDeg,
        sweepAngle = waveSweep,
        useCenter = false,
        topLeft = Offset(cx - waveRadius, cy - waveRadius),
        size = Size(waveRadius * 2f, waveRadius * 2f),
        style = Stroke(width = (1.5f + 2.0f * energy).dp.toPx(), cap = StrokeCap.Round),
    )

    // 4. Deep 3D-shaded radial sphere body
    val lightCenter = Offset(cx - sphereR * 0.32f, cy - sphereR * 0.34f)
    drawCircle(
        brush = Brush.radialGradient(
            colorStops = arrayOf(
                0.00f to coreHighlight.copy(alpha = if (isPaused) 0.55f else 0.96f),
                0.28f to primary.copy(alpha = if (isPaused) 0.52f else 0.92f),
                0.68f to secondary.copy(alpha = if (isPaused) 0.35f else 0.68f),
                0.92f to Color(0xFF0A0D16),
                1.00f to Color(0xFF030407),
            ),
            center = lightCenter,
            radius = sphereR * 1.42f,
        ),
        radius = sphereR,
        center = center,
    )

    // Inner glowing energy core pulse
    val coreR = sphereR * (0.42f + 0.16f * energy)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                coreHighlight.copy(alpha = if (isPaused) 0.20f else 0.65f + 0.2f * energy),
                primary.copy(alpha = if (isPaused) 0.08f else 0.25f),
                Color.Transparent,
            ),
            center = Offset(cx + cos(angleDeg * PI / 180.0).toFloat() * sphereR * 0.12f, cy + sin(angleDeg * PI / 180.0).toFloat() * sphereR * 0.10f),
            radius = coreR * 1.5f,
        ),
        radius = coreR * 1.5f,
        center = center,
    )

    // Crisp Fresnel rim light
    drawCircle(
        brush = Brush.sweepGradient(
            colors = listOf(
                primary.copy(alpha = if (isPaused) 0.28f else 0.72f),
                secondary.copy(alpha = if (isPaused) 0.18f else 0.48f),
                coreHighlight.copy(alpha = if (isPaused) 0.15f else 0.62f),
                primary.copy(alpha = if (isPaused) 0.28f else 0.72f),
            ),
            center = center,
        ),
        radius = sphereR - 1.dp.toPx(),
        center = center,
        style = Stroke(width = 1.6.dp.toPx()),
    )

    // 5. Glassy specular highlight glint (upper-left)
    val glintCenter = Offset(cx - sphereR * 0.34f, cy - sphereR * 0.36f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White.copy(alpha = if (isPaused) 0.35f else 0.78f),
                Color.White.copy(alpha = 0.0f),
            ),
            center = glintCenter,
            radius = sphereR * 0.38f,
        ),
        radius = sphereR * 0.38f,
        center = glintCenter,
    )

    // 6. Front halves of tilted 3D orbital rings (in front of sphere)
    drawOrbitalRing(
        center = center,
        ringRadius = sphereR * 1.48f,
        tiltY = 0.36f,
        rotationDeg = -22f + angleDeg * 0.35f,
        color = primary.copy(alpha = if (isPaused) 0.38f else 0.90f),
        strokePx = (if (isThinking) 3.4f else 2.4f).dp.toPx(),
        frontHalf = true,
    )
    drawOrbitalRing(
        center = center,
        ringRadius = sphereR * 1.62f,
        tiltY = 0.28f,
        rotationDeg = 38f - angleDeg * 0.55f,
        color = secondary.copy(alpha = if (isPaused) 0.28f else 0.80f),
        strokePx = 2.0.dp.toPx(),
        frontHalf = true,
    )
    if (isThinking || isSpeaking) {
        drawOrbitalRing(
            center = center,
            ringRadius = sphereR * 1.32f,
            tiltY = 0.44f,
            rotationDeg = 95f + angleDeg * 0.9f,
            color = coreHighlight.copy(alpha = 0.72f),
            strokePx = 1.6.dp.toPx(),
            frontHalf = true,
        )
    }

    // 7. Subtle orbiting energy particles (8 nodes, zero heap allocation)
    val count = if (isPaused) 5 else 8
    for (i in 0 until count) {
        val phaseRad = ((angleDeg * (if (i % 2 == 0) 1f else -1.25f)) + i * (360f / count)) * (PI / 180.0)
        val orbitR = sphereR * (1.28f + (i % 3) * 0.19f)
        val tiltRad = (if (i % 2 == 0) -0.35 else 0.42)
        val px = cx + (cos(phaseRad) * orbitR).toFloat()
        val py = cy + (sin(phaseRad) * orbitR * 0.45 + cos(phaseRad) * orbitR * tiltRad).toFloat()
        val depth = (sin(phaseRad).toFloat() + 1f) * 0.5f // 0 = back, 1 = front
        val dotR = (1.6f + depth * 2.4f + energy * 1.1f).dp.toPx()
        val pColor = if (i % 2 == 0) primary else secondary
        drawCircle(
            color = pColor.copy(alpha = (if (isPaused) 0.16f else 0.30f) + depth * 0.55f),
            radius = dotR * 1.8f,
            center = Offset(px, py),
        )
        drawCircle(
            color = coreHighlight.copy(alpha = (if (isPaused) 0.25f else 0.45f) + depth * 0.5f),
            radius = dotR * 0.75f,
            center = Offset(px, py),
        )
    }
}

private fun DrawScope.drawOrbitalRing(
    center: Offset,
    ringRadius: Float,
    tiltY: Float,
    rotationDeg: Float,
    color: Color,
    strokePx: Float,
    frontHalf: Boolean,
) {
    rotate(degrees = rotationDeg, pivot = center) {
        scale(scaleX = 1f, scaleY = tiltY, pivot = center) {
            drawArc(
                color = color,
                startAngle = if (frontHalf) 0f else 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(center.x - ringRadius, center.y - ringRadius),
                size = Size(ringRadius * 2f, ringRadius * 2f),
                style = Stroke(width = strokePx / tiltY.coerceAtLeast(0.25f) * 0.55f, cap = StrokeCap.Round),
            )
        }
    }
}
