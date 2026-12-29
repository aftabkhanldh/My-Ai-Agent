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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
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

/** One static ring plus a level arc. Redraws only when state changes: no infinite animation. */
@Composable
fun LiveHud(engine: LiveVoiceEngine, onSwitchToText: () -> Unit, onEnd: () -> Unit) {
    val ui by engine.ui.collectAsState()
    val gold = Color(0xFFE0A526)
    val tint = when (ui.state) {
        LiveState.LISTENING -> gold
        LiveState.THINKING -> Color(0xFF5AA9E6)
        LiveState.SPEAKING -> Color(0xFF7BD88F)
        else -> Color.Gray
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0B0F))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Canvas(
            Modifier
                .size(180.dp)
                .clickable {
                    if (ui.state == LiveState.PAUSED || ui.state == LiveState.SPEAKING || ui.state == LiveState.THINKING) {
                        engine.interrupt()
                    }
                }
        ) {
            drawCircle(tint.copy(alpha = 0.25f), style = Stroke(6.dp.toPx()))
            val sweep = if (ui.state == LiveState.LISTENING) 30f + 330f * ui.level else 360f
            drawArc(tint, -90f, sweep, useCenter = false, style = Stroke(6.dp.toPx()))
            drawCircle(tint, radius = size.minDimension * (0.12f + 0.08f * ui.level))
        }
        Spacer(Modifier.height(20.dp))
        Text(ui.state.name, color = tint)
        Text(ui.error ?: ui.partial, color = Color.LightGray, textAlign = TextAlign.Center, maxLines = 4)
        Spacer(Modifier.height(32.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { engine.toggleMute() }) { Text(if (ui.muted) "Unmute" else "Mute Mic", color = gold) }
            TextButton(onClick = { if (ui.state == LiveState.PAUSED) engine.interrupt() else engine.pause() }) {
                Text(if (ui.state == LiveState.PAUSED) "Resume" else "Pause", color = gold)
            }
            TextButton(onClick = onSwitchToText) { Text("Text", color = gold) }
            TextButton(onClick = onEnd) { Text("End Live", color = Color(0xFFFF6B6B)) }
        }
    }
}
