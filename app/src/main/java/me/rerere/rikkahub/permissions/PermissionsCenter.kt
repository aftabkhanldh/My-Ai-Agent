package me.rerere.rikkahub.permissions

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import me.rerere.rikkahub.overlay.FloatingAgentOverlayService
import me.rerere.rikkahub.overlay.RuakAccessibilityService
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus

enum class AgentPermission(val title: String, val why: String) {
    OVERLAY("Display over other apps", "Floating agent bubble on top of any app."),
    ACCESSIBILITY("Accessibility control", "Read screen text, tap, scroll, Back/Home/Lock, open apps — only when you ask."),
    MICROPHONE("Microphone", "Voice typing and Live Mode."),
    STORAGE("Files access", "Attach and save files. The system file picker works without this."),
    NOTIFICATIONS("Notifications", "Running-agent status and one-tap bubble restore."),
    BATTERY("Unrestricted battery", "Stops the OEM from killing long tasks in the background."),
}

enum class GrantState { GRANTED, MISSING, UNAVAILABLE }

object PermissionProbe {
    /** Every probe is wrapped: a broken OEM implementation must show MISSING, never crash. */
    fun state(context: Context, permission: AgentPermission): GrantState = runCatching {
        when (permission) {
            AgentPermission.OVERLAY -> when {
                Settings.canDrawOverlays(context) -> GrantState.GRANTED
                overlayBlockedByLowRam(context) -> GrantState.UNAVAILABLE
                else -> GrantState.MISSING
            }
            AgentPermission.ACCESSIBILITY -> flag(isAccessibilityEnabled(context))
            AgentPermission.MICROPHONE -> flag(granted(context, Manifest.permission.RECORD_AUDIO))
            AgentPermission.STORAGE -> flag(
                if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
                else granted(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            )
            AgentPermission.NOTIFICATIONS -> flag(NotificationManagerCompat.from(context).areNotificationsEnabled())
            AgentPermission.BATTERY -> flag(
                context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
            )
        }
    }.getOrDefault(GrantState.MISSING)

    private fun flag(ok: Boolean) = if (ok) GrantState.GRANTED else GrantState.MISSING
    private fun granted(c: Context, p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

    /** Android 10-13 refuse "Display over other apps" on low-RAM (Go) builds; 14+ allows it again. */
    fun overlayBlockedByLowRam(context: Context): Boolean = runCatching {
        Build.VERSION.SDK_INT in 29..33 &&
            context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true
    }.getOrDefault(false)

    fun isAccessibilityEnabled(context: Context): Boolean = runCatching {
        val mine = ComponentName(context, RuakAccessibilityService::class.java)
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return@runCatching false
        enabled.split(':').any { ComponentName.unflattenFromString(it) == mine }
    }.getOrDefault(false)
}

object OemSafeIntents {
    private fun packageUri(c: Context) = Uri.fromParts("package", c.packageName, null)
    fun appDetails(c: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(c))

    /** Ordered candidates: specific screen first, generic fallbacks after. */
    fun candidates(c: Context, permission: AgentPermission): List<Intent> = when (permission) {
        AgentPermission.OVERLAY -> listOf(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri(c)),
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
            appDetails(c),
        )
        AgentPermission.ACCESSIBILITY -> listOf(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), Intent(Settings.ACTION_SETTINGS))
        AgentPermission.MICROPHONE -> listOf(appDetails(c))
        AgentPermission.STORAGE -> if (Build.VERSION.SDK_INT >= 30) listOf(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri(c)),
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            appDetails(c),
        ) else listOf(appDetails(c))
        AgentPermission.NOTIFICATIONS -> listOf(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName),
            appDetails(c),
        )
        AgentPermission.BATTERY -> listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri(c)),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            appDetails(c),
        )
    }

    fun open(context: Context, intents: List<Intent>): Boolean {
        for (intent in intents) {
            val launched = runCatching {
                if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }.isSuccess
            if (launched) return true
        }
        Toast.makeText(context, "Open Settings > Apps > this app manually.", Toast.LENGTH_LONG).show()
        return false
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PermissionsCenterPage() {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var refresh by remember { mutableIntStateOf(0) }
    var showAccessibilityDisclosure by remember { mutableStateOf(false) }

    // Re-probe whenever the user returns from a Settings page.
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh++ }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    fun openSettings(p: AgentPermission) {
        OemSafeIntents.open(context, OemSafeIntents.candidates(context, p))
    }

    var asked by remember { mutableStateOf<AgentPermission?>(null) }
    val runtime = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        refresh++
        if (!ok) asked?.let { openSettings(it) }
    }

    fun request(p: AgentPermission) {
        asked = p
        runCatching {
            when {
                p == AgentPermission.ACCESSIBILITY -> showAccessibilityDisclosure = true
                p == AgentPermission.MICROPHONE -> runtime.launch(Manifest.permission.RECORD_AUDIO)
                p == AgentPermission.NOTIFICATIONS && Build.VERSION.SDK_INT >= 33 ->
                    runtime.launch(Manifest.permission.POST_NOTIFICATIONS)
                p == AgentPermission.STORAGE && Build.VERSION.SDK_INT < 30 ->
                    runtime.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                else -> openSettings(p)
            }
        }.onFailure { OemSafeIntents.open(context, listOf(OemSafeIntents.appDetails(context))) }
    }

    val states = remember(refresh) { AgentPermission.entries.map { it to PermissionProbe.state(context, it) } }
    val (grantedCount, totalCount) = remember(refresh) { accessSummary(context) }

    val liveGlass = me.rerere.rikkahub.ui.theme.LocalLiveAnimeEnabled.current
    me.rerere.rikkahub.ui.theme.RuakScaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("Permissions & Agent Access ($grantedCount/$totalCount)") },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                modifier = Modifier.statusBarsPadding(),
                windowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
                colors = if (liveGlass) TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = me.rerere.rikkahub.ui.theme.ruakGlassSurfaceColor(0.75f),
                ) else CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = padding + PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item("overlay_toggle") {
                CardGroup(title = { Text("Floating Agent Bubble") }) {
                    formItem {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    val started = FloatingAgentOverlayService.start(context)
                                    if (!started) {
                                        val acc = RuakAccessibilityService.get()
                                        if (acc != null) acc.showBubble()
                                        else Toast.makeText(context, "Grant Overlay or Accessibility first.", Toast.LENGTH_LONG).show()
                                    }
                                },
                            ) { Text("Show Bubble") }
                            OutlinedButton(
                                onClick = {
                                    context.stopService(Intent(context, FloatingAgentOverlayService::class.java))
                                    RuakAccessibilityService.get()?.hideBubble()
                                },
                            ) { Text("Hide Bubble") }
                        }
                    }
                }
            }

            if (Build.VERSION.SDK_INT >= 33) {
                item("restricted_settings") {
                    CardGroup(title = { Text("Android 13+ Restricted Settings") }) {
                        formItem {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Switch greyed out / \"Restricted setting\"?", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Sideloaded APK: open App info, tap the top-right ⋮ menu, choose \"Allow restricted settings\", then return and retry.",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                TextButton(onClick = { OemSafeIntents.open(context, listOf(OemSafeIntents.appDetails(context))) }) {
                                    Text("Open App info")
                                }
                            }
                        }
                    }
                }
            }

            item("permissions_group") {
                CardGroup(title = { Text("Device Permissions") }) {
                    states.forEach { (permission, state) ->
                        formItem {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(permission.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                    AssistChip(
                                        onClick = {},
                                        label = {
                                            Text(
                                                state.name,
                                                color = if (state == GrantState.GRANTED) Color(0xFF4CAF50) else Color(0xFFE0A526),
                                            )
                                        },
                                    )
                                }
                                Text(permission.why, style = MaterialTheme.typography.bodySmall)
                                when (state) {
                                    GrantState.UNAVAILABLE -> Text(
                                        "This Android build blocks overlays on low-RAM (Go) devices. Enable Accessibility: the bubble will use it instead.",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    GrantState.MISSING -> Button(onClick = { request(permission) }) { Text("Grant") }
                                    GrantState.GRANTED -> OutlinedButton(onClick = { openSettings(permission) }) { Text("Manage") }
                                }
                            }
                        }
                    }
                }
            }

            item("oem_notes") {
                CardGroup(title = { Text("Phone-Specific Notes") }) {
                    formItem {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "• Samsung One UI: Set Battery to Unrestricted and remove RUAK AGENT from Sleeping / Deep Sleeping apps.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                "• Banking & payment apps: Screen reading and actions are automatically blocked on sensitive apps. Customize package keywords in Settings → Agent Guard & V2.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAccessibilityDisclosure) {
        AlertDialog(
            onDismissRequest = { showAccessibilityDisclosure = false },
            title = { Text("Before you enable Accessibility") },
            text = {
                Text(
                    "RUAK will be able to read visible screen text and perform taps, scrolls, Back, Home, Lock and app launches " +
                        "when you ask. Password fields are skipped. Screen text is sent to your selected AI provider only for your request. " +
                        "You can turn it off at any time."
                )
            },
            confirmButton = {
                TextButton(onClick = { showAccessibilityDisclosure = false; openSettings(AgentPermission.ACCESSIBILITY) }) {
                    Text("I understand, continue")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAccessibilityDisclosure = false }) { Text("Cancel") }
            },
        )
    }
}

/** Home/Chat status pill: "Agent access 4/6". */
fun accessSummary(context: Context): Pair<Int, Int> =
    AgentPermission.entries.count { PermissionProbe.state(context, it) == GrantState.GRANTED } to AgentPermission.entries.size
