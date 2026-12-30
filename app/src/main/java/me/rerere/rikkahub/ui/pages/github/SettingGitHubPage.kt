package me.rerere.rikkahub.ui.pages.github

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import me.rerere.rikkahub.ui.theme.RuakScaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.hugeicons.stroke.CheckList
import me.rerere.hugeicons.stroke.Copy01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Earth
import me.rerere.hugeicons.stroke.Github
import me.rerere.hugeicons.stroke.Key01
import me.rerere.hugeicons.stroke.Link01
import me.rerere.hugeicons.stroke.Login03
import me.rerere.hugeicons.stroke.Tick02
import me.rerere.hugeicons.stroke.View
import me.rerere.hugeicons.stroke.ViewOff
import me.rerere.rikkahub.BuildConfig
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.github.GitHubApiClient
import me.rerere.rikkahub.data.github.GitHubConfig
import me.rerere.rikkahub.data.github.GitHubDeviceAuthClient
import me.rerere.rikkahub.data.github.GitHubDeviceCode
import me.rerere.rikkahub.data.github.GitHubOAuthPollResult
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.openUrl
import me.rerere.rikkahub.utils.plus
import me.rerere.rikkahub.utils.writeClipboardText
import me.rerere.ui.toast.ToastType
import org.koin.compose.koinInject

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingGitHubPage() {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val settingsStore: SettingsStore = koinInject()
    val gitHubClient: GitHubApiClient = koinInject()
    val deviceAuthClient: GitHubDeviceAuthClient = koinInject()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val config = settings.gitHubConfig
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    val context = LocalContext.current

    val initialClientId = config.oauthClientId.ifBlank { BuildConfig.GITHUB_OAUTH_CLIENT_ID }
    var clientIdInput by remember(config.oauthClientId) { mutableStateOf(initialClientId) }
    var deviceCodeState by remember { mutableStateOf<GitHubDeviceCode?>(null) }
    var oauthStatusText by remember { mutableStateOf<String?>(null) }
    var oauthBusy by remember { mutableStateOf(false) }
    var oauthError by remember { mutableStateOf<String?>(null) }
    var pollJob by remember { mutableStateOf<Job?>(null) }

    var showPatSection by remember { mutableStateOf(false) }
    var tokenInput by remember(config.accessToken) { mutableStateOf(config.accessToken) }
    var apiBaseUrlInput by remember(config.apiBaseUrl) { mutableStateOf(config.apiBaseUrl) }
    var showToken by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var patErrorMessage by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            pollJob?.cancel()
        }
    }

    fun startOAuthDeviceFlow() {
        val cleanClientId = clientIdInput.trim().ifBlank { BuildConfig.GITHUB_OAUTH_CLIENT_ID.trim() }
        if (cleanClientId.isBlank()) {
            oauthError = "Enter your GitHub OAuth Client ID first (tap 'Create OAuth App' below — takes 30 seconds)."
            return
        }
        pollJob?.cancel()
        oauthBusy = true
        oauthError = null
        oauthStatusText = "Requesting device code from GitHub…"
        val cleanBase = apiBaseUrlInput.trim().ifEmpty { GitHubConfig.DEFAULT_GITHUB_API_BASE_URL }

        pollJob = scope.launch {
            try {
                // Save Client ID immediately so the user doesn't have to re-type it later.
                settingsStore.update { current ->
                    current.copy(gitHubConfig = current.gitHubConfig.copy(oauthClientId = cleanClientId))
                }
                val code = deviceAuthClient.requestDeviceCode(cleanClientId).getOrElse { err ->
                    oauthError = err.message ?: "Could not start GitHub Device Flow."
                    oauthStatusText = null
                    oauthBusy = false
                    return@launch
                }
                deviceCodeState = code
                context.writeClipboardText(code.userCode)
                toaster.show("Code ${code.userCode} copied! Paste it on GitHub.", type = ToastType.Success)
                context.openUrl(code.verificationUri)

                var intervalSec = code.intervalSeconds.coerceAtLeast(5)
                val deadlineMs = System.currentTimeMillis() + (code.expiresInSeconds * 1000L)
                oauthStatusText = "Waiting for authorization in browser…"

                while (System.currentTimeMillis() < deadlineMs) {
                    delay(intervalSec * 1000L)
                    val poll = deviceAuthClient.pollAccessToken(
                        clientId = cleanClientId,
                        deviceCode = code.deviceCode,
                        currentIntervalSeconds = intervalSec,
                    ).getOrElse { err ->
                        oauthError = err.message ?: "Network error while waiting for GitHub."
                        oauthStatusText = null
                        oauthBusy = false
                        deviceCodeState = null
                        return@launch
                    }

                    when (poll) {
                        GitHubOAuthPollResult.Pending -> {
                            oauthStatusText = "Waiting for you to authorize ${code.userCode}…"
                        }
                        is GitHubOAuthPollResult.SlowDown -> {
                            intervalSec = poll.nextIntervalSeconds.coerceAtLeast(intervalSec + 5)
                            oauthStatusText = "Waiting for authorization (checking every ${intervalSec}s)…"
                        }
                        is GitHubOAuthPollResult.Error -> {
                            oauthError = poll.description
                            oauthStatusText = null
                            oauthBusy = false
                            deviceCodeState = null
                            return@launch
                        }
                        is GitHubOAuthPollResult.Success -> {
                            oauthStatusText = "Authorized! Loading your GitHub profile…"
                            val user = runCatching {
                                gitHubClient.verifyToken(poll.accessToken, cleanBase)
                            }.getOrElse { err ->
                                oauthError = formatGitHubAuthError(err)
                                oauthStatusText = null
                                oauthBusy = false
                                deviceCodeState = null
                                return@launch
                            }
                            val parsedScopes = user.scopes.ifEmpty {
                                poll.scope.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }
                            }
                            settingsStore.update { current ->
                                current.copy(
                                    gitHubConfig = current.gitHubConfig.copy(
                                        accessToken = poll.accessToken,
                                        apiBaseUrl = cleanBase,
                                        login = user.login,
                                        displayName = user.name,
                                        avatarUrl = user.avatarUrl,
                                        scopes = parsedScopes,
                                        oauthClientId = cleanClientId,
                                        authMethod = GitHubConfig.AUTH_METHOD_OAUTH,
                                    )
                                )
                            }
                            deviceCodeState = null
                            oauthStatusText = null
                            oauthBusy = false
                            toaster.show("Signed in as @${user.login}", type = ToastType.Success)
                            return@launch
                        }
                    }
                }
                oauthError = "Device code expired. Tap Sign in with GitHub to try again."
                oauthStatusText = null
                deviceCodeState = null
                oauthBusy = false
            } catch (e: CancellationException) {
                throw e
            }
        }
    }

    RuakScaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("GitHub Integration") },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item("pat_recommendation") {
                CardGroup(title = { Text("Recommended Token Security") }) {
                    formItem {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "Use a Fine-Grained PAT limited to chosen repos",
                                style = MaterialTheme.typography.titleSmallEmphasized,
                            )
                            Text(
                                "Restrict access to only active projects (e.g. AR11, My-Ai-Agent) with minimum permissions:\n" +
                                    "• Contents: Read and write\n" +
                                    "• Pull requests: Read and write\n" +
                                    "• Actions: Read and write\n" +
                                    "• Issues: Read and write\n" +
                                    "• Workflows: Read and write (only if editing .github/workflows/*)\n" +
                                    "• Metadata: Read-only",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            item("status") {
                val containerColor = if (config.isConnected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                }
                val contentColor = if (config.isConnected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                CardGroup(title = { Text("Account Status") }) {
                    formItem {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            if (config.isConnected && config.avatarUrl.isNotBlank()) {
                                AsyncImage(
                                    model = config.avatarUrl,
                                    contentDescription = config.login,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape),
                                )
                            } else {
                                CardGroupIcon(
                                    HugeIcons.Github,
                                    containerColor = containerColor,
                                    contentColor = contentColor,
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = if (config.isConnected) {
                                            config.displayName.ifBlank { config.login }
                                        } else {
                                            "Not connected"
                                        },
                                        style = MaterialTheme.typography.titleMediumEmphasized,
                                    )
                                    if (config.isConnected) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                            shape = RoundedCornerShape(50),
                                        ) {
                                            Text(
                                                text = "Connected",
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = if (config.isConnected) {
                                        val mode = if (config.authMethod == GitHubConfig.AUTH_METHOD_OAUTH) "OAuth" else "PAT"
                                        "@${config.login} · $mode · Encrypted in Keystore"
                                    } else {
                                        "Sign in once with GitHub OAuth Device Flow to edit repos, run Actions, and launch Codespaces."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (config.isConnected) {
                                IconButton(
                                    onClick = {
                                        pollJob?.cancel()
                                        oauthBusy = false
                                        deviceCodeState = null
                                        oauthStatusText = null
                                        scope.launch {
                                            settingsStore.update { current ->
                                                current.copy(
                                                    gitHubConfig = GitHubConfig(
                                                        oauthClientId = current.gitHubConfig.oauthClientId,
                                                        apiBaseUrl = current.gitHubConfig.apiBaseUrl,
                                                    )
                                                )
                                            }
                                            tokenInput = ""
                                            toaster.show("Signed out of GitHub", type = ToastType.Info)
                                        }
                                    }
                                ) {
                                    Icon(
                                        HugeIcons.Delete01,
                                        contentDescription = "Sign out",
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                        if (config.isConnected && config.scopes.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(top = 10.dp),
                            ) {
                                config.scopes.forEach { scopeName ->
                                    SuggestionChip(
                                        onClick = {},
                                        enabled = false,
                                        label = { Text(scopeName, style = MaterialTheme.typography.labelSmall) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item("oauth_device_flow") {
                CardGroup(title = { Text("One-Tap Sign In (OAuth Device Flow)") }) {
                    formItem {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = "Primary login — scopes: repo, codespace, workflow, read:user. Session stays encrypted in Android Keystore across app restarts.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = clientIdInput,
                                onValueChange = {
                                    clientIdInput = it
                                    oauthError = null
                                },
                                label = { Text("GitHub OAuth Client ID") },
                                placeholder = { Text("Ov23li...") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                leadingIcon = { Icon(HugeIcons.Github, contentDescription = null) },
                                supportingText = {
                                    Text(
                                        if (BuildConfig.GITHUB_OAUTH_CLIENT_ID.isNotBlank()) {
                                            "Pre-configured via build secret. You can override it here."
                                        } else {
                                            "Tap 'Create OAuth App' below, enable 'Device Flow', and paste the Client ID once."
                                        }
                                    )
                                },
                            )

                            val activeCode = deviceCodeState
                            if (activeCode != null) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    shape = MaterialTheme.shapes.large,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Text(
                                            text = "Enter this code on GitHub",
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                        Text(
                                            text = activeCode.userCode,
                                            style = MaterialTheme.typography.headlineMedium.copy(
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                letterSpacing = androidx.compose.ui.unit.TextUnit(2f, androidx.compose.ui.unit.TextUnitType.Sp),
                                            ),
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            FilledTonalButton(
                                                onClick = {
                                                    context.writeClipboardText(activeCode.userCode)
                                                    toaster.show("Copied ${activeCode.userCode}", type = ToastType.Success)
                                                },
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Icon(HugeIcons.Copy01, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("Copy Code")
                                            }
                                            Button(
                                                onClick = { context.openUrl(activeCode.verificationUri) },
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Icon(HugeIcons.Earth, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("Open GitHub")
                                            }
                                        }
                                    }
                                }
                            }

                            oauthStatusText?.let { status ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Text(
                                        status,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            oauthError?.let { err ->
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                    shape = MaterialTheme.shapes.medium,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(HugeIcons.Alert01, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Text(err, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = { startOAuthDeviceFlow() },
                                    enabled = !oauthBusy,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(HugeIcons.Login03, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                                    Text(if (config.isConnected) "Re-authorize GitHub" else "Sign in with GitHub")
                                }
                                if (oauthBusy) {
                                    OutlinedButton(
                                        onClick = {
                                            pollJob?.cancel()
                                            oauthBusy = false
                                            oauthStatusText = null
                                            deviceCodeState = null
                                        }
                                    ) {
                                        Text("Cancel")
                                    }
                                }
                            }

                            FilledTonalButton(
                                onClick = { context.openUrl(GitHubDeviceAuthClient.CREATE_OAUTH_APP_URL) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(HugeIcons.Github, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                                Text("Create OAuth App (1-Tap)")
                            }
                        }
                    }
                }
            }

            item("pat_fallback") {
                val containerColor = MaterialTheme.colorScheme.tertiaryContainer
                val contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                CardGroup(title = { Text("Fallback Login") }) {
                    item(
                        onClick = { showPatSection = !showPatSection },
                        leadingContent = {
                            CardGroupIcon(HugeIcons.Key01, containerColor = containerColor, contentColor = contentColor)
                        },
                        headlineContent = { Text("Or sign in with Personal Access Token (PAT)") },
                        supportingContent = { Text(if (showPatSection) "Tap to collapse" else "Expand to paste a classic or fine-grained token") },
                    )
                    formItem {
                        androidx.compose.animation.AnimatedVisibility(visible = showPatSection) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.padding(top = 4.dp),
                            ) {
                                OutlinedTextField(
                                    value = tokenInput,
                                    onValueChange = {
                                        tokenInput = it
                                        patErrorMessage = null
                                    },
                                    label = { Text("GitHub Token (PAT)") },
                                    placeholder = { Text("github_pat_... or ghp_...") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                    visualTransformation = if (showToken) {
                                        VisualTransformation.None
                                    } else {
                                        PasswordVisualTransformation()
                                    },
                                    leadingIcon = { Icon(HugeIcons.Key01, contentDescription = null) },
                                    trailingIcon = {
                                        IconButton(onClick = { showToken = !showToken }) {
                                            Icon(
                                                if (showToken) HugeIcons.ViewOff else HugeIcons.View,
                                                contentDescription = if (showToken) "Hide token" else "Show token",
                                            )
                                        }
                                    },
                                    supportingText = {
                                        Text("Stored encrypted with Android Keystore. Stripped from backups & logs.")
                                    },
                                )
                                OutlinedTextField(
                                    value = apiBaseUrlInput,
                                    onValueChange = {
                                        apiBaseUrlInput = it
                                        patErrorMessage = null
                                    },
                                    label = { Text("GitHub API Base URL") },
                                    placeholder = { Text(GitHubConfig.DEFAULT_GITHUB_API_BASE_URL) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                    leadingIcon = { Icon(HugeIcons.Link01, contentDescription = null) },
                                )
                                patErrorMessage?.let { err ->
                                    Surface(
                                        color = MaterialTheme.colorScheme.errorContainer,
                                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                        shape = MaterialTheme.shapes.medium,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(HugeIcons.Alert01, contentDescription = null, modifier = Modifier.size(18.dp))
                                            androidx.compose.foundation.text.selection.SelectionContainer {
                                                Text(err, style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Button(
                                        onClick = {
                                            val cleanToken = GitHubApiClient.sanitizeToken(tokenInput)
                                            val cleanBase = runCatching {
                                                GitHubApiClient.normalizeApiBaseUrl(apiBaseUrlInput)
                                            }.getOrElse { err ->
                                                patErrorMessage = formatGitHubAuthError(err)
                                                return@Button
                                            }
                                            if (cleanToken.isEmpty()) {
                                                patErrorMessage = "Please enter a GitHub Personal Access Token."
                                                return@Button
                                            }
                                            verifying = true
                                            patErrorMessage = null
                                            scope.launch {
                                                runCatching {
                                                    gitHubClient.verifyToken(cleanToken, cleanBase)
                                                }.onSuccess { user ->
                                                    settingsStore.update { current ->
                                                        current.copy(
                                                            gitHubConfig = current.gitHubConfig.copy(
                                                                accessToken = cleanToken,
                                                                apiBaseUrl = cleanBase,
                                                                login = user.login,
                                                                displayName = user.name,
                                                                avatarUrl = user.avatarUrl,
                                                                scopes = user.scopes,
                                                                authMethod = GitHubConfig.AUTH_METHOD_PAT,
                                                            )
                                                        )
                                                    }
                                                    toaster.show("Connected as @${user.login}", type = ToastType.Success)
                                                }.onFailure { err ->
                                                    patErrorMessage = formatGitHubAuthError(err)
                                                    toaster.show("GitHub verification failed", type = ToastType.Error)
                                                }
                                                verifying = false
                                            }
                                        },
                                        enabled = !verifying,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        if (verifying) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                                color = MaterialTheme.colorScheme.onPrimary,
                                            )
                                        } else {
                                            Text("Verify & Save PAT")
                                        }
                                    }
                                    TextButton(
                                        onClick = { context.openUrl("https://github.com/settings/tokens/new?scopes=repo,codespace,workflow,read:user") },
                                    ) {
                                        Text("Create PAT")
                                    }
                                }
                                Text(
                                    "Recommended classic PAT scopes: repo, codespace, workflow, read:user. Fine-grained: Contents R/W, Pull requests R/W, Actions R/W, Codespaces R/W.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            item("safety") {
                val containerColor = MaterialTheme.colorScheme.secondaryContainer
                val contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                CardGroup(title = { Text("Safety Guarantees") }) {
                    item(
                        leadingContent = {
                            CardGroupIcon(HugeIcons.Tick02, containerColor = containerColor, contentColor = contentColor)
                        },
                        headlineContent = { Text("No direct push to main / master") },
                        supportingContent = {
                            Text("Commits to main, master, trunk, the repo's default branch, or protected branches are hard-blocked even if Auto-Commit is enabled.")
                        },
                    )
                    item(
                        leadingContent = {
                            CardGroupIcon(HugeIcons.Tick02, containerColor = containerColor, contentColor = contentColor)
                        },
                        headlineContent = { Text("Safe Diff default + optional Auto-Commit") },
                        supportingContent = {
                            Text("By default you inspect and approve diffs before committing. Toggle Auto-Commit ON for fast iteration on feature branches.")
                        },
                    )
                    item(
                        leadingContent = {
                            CardGroupIcon(HugeIcons.Tick02, containerColor = containerColor, contentColor = contentColor)
                        },
                        headlineContent = { Text("Automatic secret scanning") },
                        supportingContent = {
                            Text("Staged changes are scanned for tokens, API keys, and private keys before every commit.")
                        },
                    )
                }
            }
        }
    }
}

private fun formatGitHubAuthError(err: Throwable): String {
    val raw = when (err) {
        is me.rerere.rikkahub.data.github.GitHubApiException -> err.message ?: "HTTP ${err.statusCode}"
        else -> {
            val detail = err.message?.takeIf { it.isNotBlank() } ?: "Unknown error"
            "${err::class.java.simpleName}: $detail"
        }
    }
    return me.rerere.common.security.SensitiveDataRedactor.redactText(raw) ?: raw
}
