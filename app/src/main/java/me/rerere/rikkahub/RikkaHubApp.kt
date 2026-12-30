package me.rerere.rikkahub

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.runtime.Composer
import androidx.compose.runtime.tooling.ComposeStackTraceMode
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.rerere.common.android.appTempFolder
import me.rerere.rikkahub.data.ai.MemoryConsolidationScheduler
import me.rerere.rikkahub.data.datastore.DEFAULT_ASSISTANT_ID
import me.rerere.rikkahub.data.datastore.LEGACY_BLANK_ASSISTANT_ID
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.dao.ConversationDAO
import me.rerere.rikkahub.data.files.ChatDraftStore
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.remote.ModelsDevUpdater
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.skills.SkillManager
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.sync.BackupManager
import me.rerere.rikkahub.data.sync.RestoreFailedException
import me.rerere.rikkahub.di.appModule
import me.rerere.rikkahub.di.dataSourceModule
import me.rerere.rikkahub.di.repositoryModule
import me.rerere.rikkahub.di.viewModelModule
import me.rerere.rikkahub.service.MediaCreationService
import me.rerere.rikkahub.service.WebServerService
import me.rerere.rikkahub.startup.StartupCoordinator
import me.rerere.rikkahub.startup.StartupProgressCalculator
import me.rerere.rikkahub.startup.StartupStage
import me.rerere.rikkahub.utils.CrashHandler
import me.rerere.rikkahub.utils.DatabaseUtil
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.workspace.WorkspaceManager
import org.koin.android.ext.android.get
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.androidx.workmanager.koin.workManagerFactory
import org.koin.core.context.startKoin
import java.io.File

private const val TAG = "RikkaHubApp"

const val CHAT_COMPLETED_NOTIFICATION_CHANNEL_ID = "chat_completed"
const val CHAT_LIVE_UPDATE_NOTIFICATION_CHANNEL_ID = "chat_live_update"
const val WEB_SERVER_NOTIFICATION_CHANNEL_ID = "web_server"
const val MEDIA_CREATION_NOTIFICATION_CHANNEL_ID = "media_creation"
const val MEMORY_DREAM_NOTIFICATION_CHANNEL_ID = "memory_dream"

class RikkaHubApp : Application() {
    override fun onCreate() {
        super.onCreate()
        StartupCoordinator.markAppCreateStart()
        // Only block startup with runBlocking when a restore is actually staged; avoids thread hop on normal launches.
        if (BackupManager.hasPendingRestore(this)) {
            try {
                val restored = runBlocking(Dispatchers.IO) {
                    BackupManager.applyPendingRestore(this@RikkaHubApp, JsonInstant)
                }
                if (restored) {
                    Toast.makeText(this, R.string.backup_page_restore_success, Toast.LENGTH_LONG).show()
                }
            } catch (e: RestoreFailedException) {
                Log.e(TAG, "Backup restore rolled back", e)
                Toast.makeText(this, "Backup restore failed; existing data was preserved. Please re-import the backup.", Toast.LENGTH_LONG).show()
            }
        }
        startKoin {
            androidLogger()
            androidContext(this@RikkaHubApp)
            workManagerFactory()
            modules(appModule, viewModelModule, dataSourceModule, repositoryModule)
        }
        this.createNotificationChannel()

        // set cursor window size to 32MB
        DatabaseUtil.setCursorWindowSize(32 * 1024 * 1024)

        // install crash handler
        CrashHandler.install(this)

        // Register lightweight lifecycle observer immediately on main thread (no disk/network).
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) get<MemoryConsolidationScheduler>().onAppHidden()
            }
        )

        // Wire RUAK V2 overlay, accessibility blocklist, and live voice hooks (no disk/network)
        initRuakV2Hooks()

        StartupCoordinator.completeStage(StartupStage.CORE_SERVICES)
        StartupCoordinator.markAppCreateDone()

        // Warm critical startup dependencies off the main thread so the splash reports real progress.
        warmCriticalStateOnIo()

        // Defer non-critical disk, DB cleanup, and network work until after the cold-start frame/splash settles.
        scheduleDeferredStartupTasks()
    }

    private fun warmCriticalStateOnIo() {
        val scope = get<AppScope>()
        scope.launch(Dispatchers.IO) {
            runCatching {
                get<SettingsStore>().awaitLoaded()
            }.onFailure {
                Log.e(TAG, "Settings warmup failed", it)
            }
            StartupCoordinator.completeStage(StartupStage.SETTINGS)
        }
        scope.launch(Dispatchers.IO) {
            runCatching {
                // Triggers Room open / any pending migration immediately on IO while splash shows real status.
                get<AppDatabase>().openHelper.readableDatabase
            }.onFailure {
                Log.e(TAG, "Database warmup failed", it)
            }
            StartupCoordinator.completeStage(StartupStage.DATABASE)
        }
    }

    private fun scheduleDeferredStartupTasks() {
        get<AppScope>().launch(Dispatchers.IO) {
            delay(StartupProgressCalculator.COLD_SPLASH_TARGET_MS + 200L)
            cleanupStaleBackupDirs()
            deleteTempFiles()
            cleanupToolOutputs()
            cleanupWorkspaceTempDirs()
            checkWorkspaceIntegrity()
            syncManagedFiles()
            pruneChatDrafts()
            migrateLegacyAssistantConversations()
            extractBuiltinSkills()
            updateModelsDev()
            startWebServerIfEnabled()
            resumeMediaCreations()
            resumeMemoryConsolidation()
            incrementLaunchCount()
        }
    }

    private fun migrateLegacyAssistantConversations() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                val settings = get<SettingsStore>().awaitLoaded()
                if (settings.assistants.none { it.id == LEGACY_BLANK_ASSISTANT_ID }) {
                    val targetId = if (settings.assistants.any { it.id == DEFAULT_ASSISTANT_ID }) {
                        DEFAULT_ASSISTANT_ID
                    } else {
                        settings.assistants.firstOrNull()?.id ?: DEFAULT_ASSISTANT_ID
                    }
                    get<ConversationDAO>().reassignAssistant(
                        fromAssistantId = LEGACY_BLANK_ASSISTANT_ID.toString(),
                        toAssistantId = targetId.toString(),
                    )
                }
            }.onFailure {
                Log.w(TAG, "migrateLegacyAssistantConversations failed", it)
            }
        }
    }

    private fun cleanupStaleBackupDirs() {
        runCatching {
            val root = File(noBackupFilesDir, "backup-restore")
            root.listFiles()?.filter {
                it.name.startsWith("completed-") || it.name.startsWith("preparing-")
            }?.forEach { it.deleteRecursively() }
        }.onFailure {
            Log.w(TAG, "cleanupStaleBackupDirs failed", it)
        }
    }

    private fun initRuakV2Hooks() {
        val settingsStore = get<SettingsStore>()
        val chatService = get<me.rerere.rikkahub.service.ChatService>()
        val appScope = get<AppScope>()

        me.rerere.rikkahub.overlay.RuakAccessibilityService.sensitivePackagesProvider = {
            settingsStore.settingsFlow.value.agentV2Config.sensitivePackages
        }
        me.rerere.rikkahub.voice.VoiceAgentProvider.settingsProvider = {
            val v2 = settingsStore.settingsFlow.value.agentV2Config
            me.rerere.rikkahub.voice.VoiceSettingsSnapshot(
                inputLocale = v2.voiceInputLocale.ifBlank { "en-IN" },
                voiceBargeIn = v2.voiceBargeIn,
            )
        }
        val activeVoiceConvId = kotlin.uuid.Uuid.random()
        me.rerere.rikkahub.overlay.OverlayHostProvider.host = object : me.rerere.rikkahub.overlay.OverlayHost {
            override fun statusLine(): String {
                val s = settingsStore.settingsFlow.value
                val repo = s.gitHubConfig.activeRepo.ifBlank { "No repo" }
                val br = s.gitHubConfig.activeBranch.ifBlank { s.gitHubConfig.activeBaseBranch.ifBlank { "main" } }
                val bridge = if (get<me.rerere.rikkahub.codespace.BridgeSessionManager>().state.value.connected) "live" else "offline"
                return "$repo · $br · $bridge"
            }

            override fun send(text: String) {
                appScope.launch {
                    val target = chatService.getOrCreateLatestConversationId()
                    chatService.sendMessage(target, listOf(me.rerere.ai.ui.UIMessagePart.Text(text)))
                }
            }

            override fun sendWithScreenContext(text: String) {
                val screen = me.rerere.rikkahub.overlay.RuakAccessibilityService.get()?.describeScreen()
                    ?: "ERROR: Accessibility service is disabled."
                val payload = "${me.rerere.rikkahub.data.ai.tools.UNTRUSTED_SCREEN_PREFIX}\n$screen\n\nUser request: $text"
                send(payload)
            }

            override fun startDictation() {
                openApp()
            }

            override fun toggleLive() {
                runCatching {
                    val intent = Intent(this@RikkaHubApp, me.rerere.rikkahub.voice.LiveTrampolineActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                }
            }

            override fun openApp() {
                runCatching {
                    val intent = Intent(this@RikkaHubApp, RouteActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    startActivity(intent)
                }
            }
        }
        me.rerere.rikkahub.voice.VoiceAgentProvider.agent = me.rerere.rikkahub.voice.VoiceAgent { userText ->
            kotlinx.coroutines.flow.callbackFlow {
                val convId = activeVoiceConvId
                chatService.initializeConversation(convId)
                var seenLen = 0
                val seenTools = mutableSetOf<String>()
                var confirmationNotified = false
                chatService.sendMessage(convId, listOf(me.rerere.ai.ui.UIMessagePart.Text(userText)))
                val job = launch {
                    chatService.getConversationFlow(convId).collect { conv ->
                        val last = conv.currentMessages.lastOrNull() ?: return@collect
                        if (last.role != me.rerere.ai.core.MessageRole.ASSISTANT) return@collect
                        val text = last.toText()
                        if (text.length > seenLen) {
                            trySend(me.rerere.rikkahub.voice.VoiceAgentEvent.TextDelta(text.substring(seenLen)))
                            seenLen = text.length
                        }
                        last.getTools().forEach { tool ->
                            if (seenTools.add("start:${tool.toolCallId}")) {
                                trySend(me.rerere.rikkahub.voice.VoiceAgentEvent.ToolStarted(tool.toolName))
                            }
                            if (tool.isPending && !confirmationNotified) {
                                confirmationNotified = true
                                trySend(me.rerere.rikkahub.voice.VoiceAgentEvent.NeedsConfirmation)
                            }
                            if (tool.isExecuted && seenTools.add("done:${tool.toolCallId}")) {
                                val ok = !tool.output.toString().contains("ERROR", ignoreCase = true)
                                trySend(me.rerere.rikkahub.voice.VoiceAgentEvent.ToolFinished(tool.toolName, ok))
                            }
                        }
                    }
                }
                val doneJob = launch {
                    kotlinx.coroutines.delay(600)
                    chatService.getGenerationJobStateFlow(convId).collect { gJob ->
                        if (gJob == null) {
                            trySend(me.rerere.rikkahub.voice.VoiceAgentEvent.Done)
                            close()
                        }
                    }
                }
                awaitClose {
                    job.cancel()
                    doneJob.cancel()
                }
            }
        }
    }

    private fun resumeMediaCreations() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<MediaCreationService>().resumePending()
            }.onFailure {
                Log.e(TAG, "resumeMediaCreations failed", it)
            }
        }
    }

    private fun resumeMemoryConsolidation() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<MemoryConsolidationScheduler>().resumePending()
            }.onFailure {
                Log.e(TAG, "resumeMemoryConsolidation failed", it)
            }
        }
    }

    private fun incrementLaunchCount() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                val count = get<SettingsStore>().incrementLaunchCount()
                Log.i(TAG, "incrementLaunchCount: $count")
            }.onFailure {
                Log.e(TAG, "incrementLaunchCount failed", it)
            }
        }
    }

    private fun cleanupWorkspaceTempDirs() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<WorkspaceManager>().cleanupAllTempDirs()
            }.onFailure {
                Log.e(TAG, "cleanupWorkspaceTempDirs failed", it)
            }
        }
    }

    private fun checkWorkspaceIntegrity() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<WorkspaceRepository>().checkIntegrity()
            }.onFailure {
                Log.e(TAG, "checkWorkspaceIntegrity failed", it)
            }
        }
    }

    private fun deleteTempFiles() {
        get<AppScope>().launch(Dispatchers.IO) {
            val dir = appTempFolder
            if (dir.exists()) {
                dir.deleteRecursively()
            }
        }
    }

    private fun cleanupToolOutputs() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                val dir = File(filesDir, FileFolders.TOOL_OUTPUTS)
                if (dir.exists()) {
                    dir.deleteRecursively()
                }
            }
        }
    }

    private fun pruneChatDrafts() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                val conversationRepo = get<ConversationRepository>()
                get<ChatDraftStore>().pruneUnsaved { conversationRepo.existsConversationById(it) }
            }.onFailure {
                Log.e(TAG, "pruneChatDrafts failed", it)
            }
        }
    }

    private fun extractBuiltinSkills() {
        get<AppScope>().launch(Dispatchers.IO) {
            get<SkillManager>().ensureBuiltinSkillsExtracted()
        }
    }

    private fun updateModelsDev() {
        get<AppScope>().launch(Dispatchers.IO) {
            get<ModelsDevUpdater>().start()
        }
    }

    private fun syncManagedFiles() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<FilesManager>().syncFolder()
            }.onFailure {
                Log.e(TAG, "syncManagedFiles failed", it)
            }
        }
    }

    private fun startWebServerIfEnabled() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                delay(500)
                val settings = get<SettingsStore>().awaitLoaded()
                if (settings.webServerEnabled) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            this@RikkaHubApp,
                            android.Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        Log.w(TAG, "startWebServerIfEnabled: notification permission not granted, skipping")
                        return@launch
                    }
                    if (Build.VERSION.SDK_INT >= 37 &&
                        !settings.webServerLocalhostOnly &&
                        ContextCompat.checkSelfPermission(
                            this@RikkaHubApp,
                            android.Manifest.permission.ACCESS_LOCAL_NETWORK
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        Log.w(TAG, "startWebServerIfEnabled: local network permission not granted, skipping")
                        return@launch
                    }
                    val intent = Intent(this@RikkaHubApp, WebServerService::class.java).apply {
                        action = WebServerService.ACTION_START
                        putExtra(WebServerService.EXTRA_PORT, settings.webServerPort)
                        putExtra(WebServerService.EXTRA_LOCALHOST_ONLY, settings.webServerLocalhostOnly)
                    }
                    startForegroundService(intent)
                }
            }.onFailure {
                Log.e(TAG, "startWebServerIfEnabled failed", it)
            }
        }
    }

    private fun createNotificationChannel() {
        val notificationManager = NotificationManagerCompat.from(this)
        val chatCompletedChannel = NotificationChannelCompat
            .Builder(
                CHAT_COMPLETED_NOTIFICATION_CHANNEL_ID,
                NotificationManagerCompat.IMPORTANCE_HIGH
            )
            .setName(getString(R.string.notification_channel_chat_completed))
            .setVibrationEnabled(true)
            .build()
        notificationManager.createNotificationChannel(chatCompletedChannel)

        val chatLiveUpdateChannel = NotificationChannelCompat
            .Builder(
                CHAT_LIVE_UPDATE_NOTIFICATION_CHANNEL_ID,
                NotificationManagerCompat.IMPORTANCE_LOW
            )
            .setName(getString(R.string.notification_channel_chat_live_update))
            .setVibrationEnabled(false)
            .build()
        notificationManager.createNotificationChannel(chatLiveUpdateChannel)

        val webServerChannel = NotificationChannelCompat
            .Builder(WEB_SERVER_NOTIFICATION_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
            .setName(getString(R.string.notification_channel_web_server))
            .setVibrationEnabled(false)
            .setShowBadge(false)
            .build()
        notificationManager.createNotificationChannel(webServerChannel)

        val mediaCreationChannel = NotificationChannelCompat
            .Builder(MEDIA_CREATION_NOTIFICATION_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
            .setName(getString(R.string.media_creation_title))
            .build()
        notificationManager.createNotificationChannel(mediaCreationChannel)

        val memoryDreamChannel = NotificationChannelCompat
            .Builder(MEMORY_DREAM_NOTIFICATION_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
            .setName(getString(R.string.memory_dream_title))
            .setVibrationEnabled(false)
            .setShowBadge(false)
            .build()
        notificationManager.createNotificationChannel(memoryDreamChannel)
    }

    override fun onTerminate() {
        super.onTerminate()
        get<AppScope>().cancel()
        stopService(Intent(this, WebServerService::class.java))
    }
}

class AppScope : CoroutineScope by CoroutineScope(
    SupervisorJob() +
        Dispatchers.Main +
        CoroutineName("AppScope") +
        CoroutineExceptionHandler { _, e ->
            Log.e(TAG, "AppScope exception", e)
        }
)
