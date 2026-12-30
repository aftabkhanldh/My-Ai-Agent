package me.rerere.rikkahub.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.CHAT_LIVE_UPDATE_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.R
import me.rerere.rikkahub.conversationIntent
import me.rerere.rikkahub.data.agent.AgentRunStore
import me.rerere.rikkahub.data.agent.AgentStatusResponder
import me.rerere.rikkahub.utils.NotificationUtil
import org.koin.android.ext.android.inject
import kotlin.uuid.Uuid

private const val TAG = "ChatGenerationFgs"
private const val WAKE_LOCK_TAG = "RuakAgent:GenerationWakeLock"
private const val WAKE_LOCK_TIMEOUT_MS = 30L * 60L * 1000L
private const val WAKE_LOCK_REFRESH_INTERVAL_MS = 20L * 60L * 1000L
private const val TICK_INTERVAL_MS = 10_000L

/**
 * Keeps the app process in the foreground while one or more chat generations are active.
 *
 * Generation itself remains owned by [ChatService]. This service provides the Android
 * foreground-service lifetime, a bounded partial wake lock while active, and a live ongoing
 * notification with repo, step, tool, elapsed time, and Stop action.
 */
class ChatGenerationForegroundService : Service() {
    companion object {
        private const val ACTION_ACQUIRE = "me.rerere.rikkahub.action.CHAT_GENERATION_ACQUIRE"
        private const val ACTION_RELEASE = "me.rerere.rikkahub.action.CHAT_GENERATION_RELEASE"
        private const val ACTION_STOP = "me.rerere.rikkahub.action.CHAT_GENERATION_STOP"
        private const val EXTRA_GENERATION_ID = "generation_id"
        private const val EXTRA_CONVERSATION_ID = "conversation_id"
        private const val EXTRA_ACTIVITY = "activity"

        const val NOTIFICATION_ID = 2002
        private const val STOP_REQUEST_CODE = NOTIFICATION_ID + 1

        fun acquire(
            context: Context,
            generationId: Uuid,
            conversationId: Uuid,
            activity: SessionActivity = SessionActivity.Generating,
        ): Boolean {
            val intent = Intent(context, ChatGenerationForegroundService::class.java).apply {
                action = ACTION_ACQUIRE
                putExtra(EXTRA_GENERATION_ID, generationId.toString())
                putExtra(EXTRA_CONVERSATION_ID, conversationId.toString())
                putExtra(EXTRA_ACTIVITY, activity.name)
            }
            return runCatching {
                ContextCompat.startForegroundService(context, intent)
                true
            }.onFailure {
                Log.e(TAG, "Unable to start chat generation foreground service", it)
            }.getOrDefault(false)
        }

        fun release(context: Context, generationId: Uuid) {
            val intent = Intent(context, ChatGenerationForegroundService::class.java).apply {
                action = ACTION_RELEASE
                putExtra(EXTRA_GENERATION_ID, generationId.toString())
            }
            runCatching {
                context.startService(intent)
            }.onFailure {
                Log.e(TAG, "Unable to release chat generation foreground service", it)
            }
        }

        fun createStopPendingIntent(context: Context, conversationId: String): PendingIntent {
            val intent = Intent(context, ChatGenerationForegroundService::class.java).apply {
                action = ACTION_STOP
                putExtra(EXTRA_CONVERSATION_ID, conversationId)
            }
            return PendingIntent.getService(
                context,
                STOP_REQUEST_CODE + (conversationId.hashCode() and 0x0FFF),
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
    }

    private data class ActiveGeneration(
        val conversationId: String,
        val activity: SessionActivity,
        val startedAtEpochMs: Long,
    )

    private val activeGenerations = linkedMapOf<String, ActiveGeneration>()
    private var isForeground = false
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var tickerJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wakeLockAcquiredAtMs: Long = 0L

    private val appScope: AppScope by inject()
    private val chatService: ChatService by inject()
    private val agentRunStore: AgentRunStore by inject()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_ACQUIRE -> acquire(intent, startId)
            ACTION_RELEASE -> release(intent, startId)
            ACTION_STOP -> handleStop(intent, startId)
            else -> stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopTicker()
        serviceScope.cancel()
        activeGenerations.clear()
        releaseWakeLock()
        if (isForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForeground = false
        }
        super.onDestroy()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.e(TAG, "Foreground service timed out (type=$fgsType)")
        activeGenerations.values
            .mapNotNull { runCatching { Uuid.parse(it.conversationId) }.getOrNull() }
            .distinct()
            .forEach { conversationId ->
                appScope.launch {
                    chatService.stopGeneration(conversationId)
                }
            }
        // Android only allows a few seconds after onTimeout before raising RemoteServiceException.
        stopService()
    }

    private fun acquire(intent: Intent, startId: Int) {
        val generationId = intent.getStringExtra(EXTRA_GENERATION_ID) ?: return stopSelf(startId)
        val conversationId = intent.getStringExtra(EXTRA_CONVERSATION_ID) ?: return stopSelf(startId)
        val activity = SessionActivity.entries.find { it.name == intent.getStringExtra(EXTRA_ACTIVITY) }
            ?: SessionActivity.Generating
        val startedAt = agentRunStore.get(conversationId)?.startedAtEpochMs?.takeIf { it > 0L }
            ?: System.currentTimeMillis()
        val generation = ActiveGeneration(conversationId, activity, startedAt)
        activeGenerations[generationId] = generation
        acquireWakeLock(forceRefresh = false)
        updateForegroundNotification(generation)
        ensureTickerRunning()
    }

    private fun release(intent: Intent, startId: Int) {
        intent.getStringExtra(EXTRA_GENERATION_ID)?.let(activeGenerations::remove)
        if (activeGenerations.isEmpty()) {
            stopTicker()
            releaseWakeLock()
            // Only stop if no newer start request is queued. A pending ACQUIRE came from
            // startForegroundService(), and stopping before it calls startForeground() crashes
            // with ForegroundServiceDidNotStartInTimeException. onDestroy() removes the notification.
            stopSelf(startId)
        } else {
            updateForegroundNotification(activeGenerations.values.last())
        }
    }

    private fun handleStop(intent: Intent, startId: Int) {
        val rawId = intent.getStringExtra(EXTRA_CONVERSATION_ID)
        val uuid = rawId?.let { runCatching { Uuid.parse(it) }.getOrNull() }
        if (uuid != null) {
            appScope.launch {
                chatService.stopGeneration(uuid)
            }
        }
        if (activeGenerations.isEmpty()) {
            stopTicker()
            releaseWakeLock()
            stopSelf(startId)
        }
    }

    private fun ensureTickerRunning() {
        if (tickerJob?.isActive == true) return
        tickerJob = serviceScope.launch {
            while (isActive && activeGenerations.isNotEmpty()) {
                delay(TICK_INTERVAL_MS)
                val latest = activeGenerations.values.lastOrNull() ?: break
                if (System.currentTimeMillis() - wakeLockAcquiredAtMs >= WAKE_LOCK_REFRESH_INTERVAL_MS) {
                    acquireWakeLock(forceRefresh = true)
                }
                refreshNotificationOnly(latest)
            }
        }
    }

    private fun stopTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock(forceRefresh: Boolean) {
        runCatching {
            val pm = getSystemService(PowerManager::class.java) ?: return
            val lock = wakeLock ?: pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                setReferenceCounted(false)
            }.also { wakeLock = it }
            if (forceRefresh && lock.isHeld) {
                lock.release()
            }
            if (!lock.isHeld) {
                lock.acquire(WAKE_LOCK_TIMEOUT_MS)
                wakeLockAcquiredAtMs = System.currentTimeMillis()
            }
        }.onFailure {
            Log.w(TAG, "Unable to acquire partial wake lock", it)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            wakeLock?.takeIf { it.isHeld }?.release()
        }.onFailure {
            Log.w(TAG, "Unable to release partial wake lock", it)
        }
        wakeLockAcquiredAtMs = 0L
    }

    private fun updateForegroundNotification(generation: ActiveGeneration) {
        try {
            val notification = buildNotification(generation)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isForeground = true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to enter foreground", e)
            stopTicker()
            releaseWakeLock()
            activeGenerations.clear()
            stopSelf()
        }
    }

    @SuppressLint("MissingPermission")
    private fun refreshNotificationOnly(generation: ActiveGeneration) {
        if (!NotificationUtil.hasNotificationPermission(this)) return
        runCatching {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification(generation))
        }
    }

    private fun stopService() {
        stopTicker()
        releaseWakeLock()
        if (isForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForeground = false
        }
        stopSelf()
    }

    private fun buildNotification(generation: ActiveGeneration): Notification {
        val run = agentRunStore.get(generation.conversationId)
        val fallbackActivity = getString(
            when (generation.activity) {
                SessionActivity.Generating -> R.string.notification_live_update_title
                SessionActivity.Compressing -> R.string.chat_page_compressing
            }
        )
        val (title, body) = AgentStatusResponder.formatNotificationSummary(
            run = run,
            fallbackTitle = getString(R.string.app_name),
            fallbackActivity = fallbackActivity,
        )
        val startMs = run?.startedAtEpochMs?.takeIf { it > 0L } ?: generation.startedAtEpochMs
        val stopAction = NotificationCompat.Action.Builder(
            0,
            getString(R.string.stop),
            createStopPendingIntent(this, generation.conversationId),
        ).build()

        return NotificationCompat.Builder(this, CHAT_LIVE_UPDATE_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_rikkahub)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setWhen(startMs)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .addAction(stopAction)
            .setContentIntent(getConversationPendingIntent(generation.conversationId))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun getConversationPendingIntent(conversationId: String): PendingIntent {
        return PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            conversationIntent(this, conversationId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

