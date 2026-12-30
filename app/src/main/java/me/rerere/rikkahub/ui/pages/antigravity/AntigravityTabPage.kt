package me.rerere.rikkahub.ui.pages.antigravity

import android.annotation.SuppressLint
import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Environment
import android.os.Message
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Clock01
import me.rerere.hugeicons.stroke.Delete02
import me.rerere.hugeicons.stroke.Earth
import me.rerere.hugeicons.stroke.Home01
import me.rerere.hugeicons.stroke.Login03
import me.rerere.hugeicons.stroke.Refresh01
import me.rerere.hugeicons.stroke.Rocket01
import me.rerere.hugeicons.stroke.SmartPhone01
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.utils.openUrl
import me.rerere.ui.toast.ToastType
import java.io.File
import java.util.UUID

private const val IDLE_MEMORY_FREE_DELAY_MS = 5L * 60L * 1000L

/**
 * Persistent Antigravity tab + safe normal in-app browser (max 3 tabs, Google Search URL bar,
 * history, clear data, pull-to-refresh, popup/window.open support, file chooser, downloads,
 * desktop-site toggle, error/Retry page, SSL hard-fail, diagnostics, and automatic memory release).
 *
 * Security & Google OAuth honesty:
 * - Never ignores SSL errors (`handler.cancel()` always).
 * - Disables file/content access and exposes ZERO `@JavascriptInterface` bridges.
 * - Never spoofs User-Agent to bypass Google's `disallowed_useragent` block on embedded WebViews.
 * - Explains clearly that Custom Tab cookies do NOT reach embedded WebViews, and offers
 *   **Open Antigravity app / Play Store** and **Open in Browser tab**.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AntigravityPersistentTabHost(
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val toaster = LocalToaster.current

    val historyStore = remember {
        BrowserHistoryStore(File(context.filesDir, "browser_history.json"))
    }
    var historyItems by remember { mutableStateOf(historyStore.list()) }

    val tabs = remember {
        mutableStateListOf(
            BrowserTabState(
                id = "antigravity-main",
                title = "Antigravity",
                url = ANTIGRAVITY_HOME_URL,
                isAntigravityTab = true,
            )
        )
    }
    var activeTabIndex by remember { mutableIntStateOf(0) }
    val webViews = remember { mutableStateMapOf<String, WebView>() }
    val defaultUserAgents = remember { mutableStateMapOf<String, String>() }

    val activeTab = tabs.getOrNull(activeTabIndex) ?: tabs.first()
    val activeWebView = webViews[activeTab.id]

    var urlInput by remember(activeTab.id) { mutableStateOf(activeTab.url) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var desktopSite by remember { mutableStateOf(false) }
    var showGoogleSignInNotice by remember { mutableStateOf(false) }
    var pageError by remember { mutableStateOf<String?>(null) }
    var memoryFreed by remember { mutableStateOf(false) }

    var showHistoryDialog by remember { mutableStateOf(false) }
    var showDiagnosticsDialog by remember { mutableStateOf(false) }
    val consoleLogs = remember { mutableStateListOf<String>() }

    val webViewVersion = remember {
        runCatching {
            val pkg = WebView.getCurrentWebViewPackage()
            if (pkg != null) "${pkg.packageName} ${pkg.versionName}" else "Unknown WebView package"
        }.getOrDefault("Unavailable")
    }

    var fileChooserCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val fileChooserLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val uris = if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            when {
                data?.clipData != null -> (0 until data.clipData!!.itemCount).map {
                    data.clipData!!.getItemAt(it).uri
                }.toTypedArray()
                data?.data != null -> arrayOf(data.data!!)
                else -> WebChromeClient.FileChooserParams.parseResult(result.resultCode, data)
            }
        } else {
            null
        }
        fileChooserCallback?.onReceiveValue(uris)
        fileChooserCallback = null
    }

    fun destroyWebView(tabId: String) {
        val wv = webViews.remove(tabId) ?: return
        defaultUserAgents.remove(tabId)
        runCatching {
            wv.stopLoading()
            wv.loadUrl("about:blank")
            wv.clearHistory()
            wv.destroy()
        }
    }

    fun destroyAllWebViews() {
        webViews.keys.toList().forEach { destroyWebView(it) }
    }

    fun addLog(entry: String) {
        consoleLogs.add(0, entry.take(220))
        while (consoleLogs.size > 30) {
            consoleLogs.removeAt(consoleLogs.lastIndex)
        }
    }

    fun updateTab(tabId: String, title: String? = null, url: String? = null) {
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx >= 0) {
            val cur = tabs[idx]
            tabs[idx] = cur.copy(
                title = title?.takeIf { it.isNotBlank() } ?: cur.title,
                url = url?.takeIf { it.isNotBlank() } ?: cur.url,
            )
            if (idx == activeTabIndex && url != null) {
                urlInput = url
            }
        }
    }

    fun openNewTab(targetUrl: String, isAntigravity: Boolean = false) {
        if (tabs.size >= MAX_BROWSER_TABS) {
            // Reuse last non-Antigravity tab or active tab to stay within 3-tab RAM cap for Redmi 9A
            val replaceIdx = activeTabIndex.coerceIn(0, tabs.lastIndex)
            val id = tabs[replaceIdx].id
            updateTab(id, title = "Loading…", url = targetUrl)
            webViews[id]?.loadUrl(targetUrl)
            toaster.show("Max $MAX_BROWSER_TABS tabs open — loaded in current tab.", type = ToastType.Info)
            return
        }
        val newTab = BrowserTabState(
            id = "tab-${UUID.randomUUID()}",
            title = if (isAntigravity) "Antigravity" else "New tab",
            url = targetUrl,
            isAntigravityTab = isAntigravity,
        )
        tabs.add(newTab)
        activeTabIndex = tabs.lastIndex
        urlInput = targetUrl
        pageError = null
        showGoogleSignInNotice = BrowserHelpers.isGoogleSignInUrl(targetUrl)
    }

    fun closeTab(index: Int) {
        if (tabs.size <= 1) {
            // Always keep tab 1 alive as Antigravity Home
            val only = tabs[0]
            updateTab(only.id, title = "Antigravity", url = ANTIGRAVITY_HOME_URL)
            webViews[only.id]?.loadUrl(ANTIGRAVITY_HOME_URL)
            return
        }
        val removed = tabs.removeAt(index)
        destroyWebView(removed.id)
        activeTabIndex = activeTabIndex.coerceAtMost(tabs.lastIndex)
        pageError = null
    }

    fun clearBrowserData() {
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
            webViews.values.forEach { wv ->
                wv.clearCache(true)
                wv.clearHistory()
                wv.clearFormData()
            }
            historyStore.clear()
            historyItems = emptyList()
            consoleLogs.clear()
            showGoogleSignInNotice = false
            toaster.show("Browser cookies, cache, storage & history cleared.", type = ToastType.Success)
        }.onFailure {
            toaster.show("Failed to clear browser data: ${it.message}", type = ToastType.Error)
        }
    }

    fun syncNavState(wv: WebView?) {
        canGoBack = wv?.canGoBack() == true
        canGoForward = wv?.canGoForward() == true
    }

    // Pause inactive WebViews and free memory after 5 minutes away from tab (2 GB RAM protection)
    LaunchedEffect(visible, activeTab.id) {
        webViews.forEach { (id, wv) ->
            if (visible && id == activeTab.id) wv.onResume() else wv.onPause()
        }
        if (visible) {
            memoryFreed = false
            syncNavState(activeWebView)
            urlInput = activeTab.url
            showGoogleSignInNotice = BrowserHelpers.isGoogleSignInUrl(activeTab.url)
        } else {
            delay(IDLE_MEMORY_FREE_DELAY_MS)
            destroyAllWebViews()
            memoryFreed = true
        }
    }

    LaunchedEffect(desktopSite, webViews.size) {
        webViews.forEach { (id, wv) ->
            val baseUa = defaultUserAgents[id] ?: wv.settings.userAgentString
            wv.settings.userAgentString = BrowserHelpers.computeUserAgent(baseUa, desktopSite)
            wv.settings.useWideViewPort = true
            wv.settings.loadWithOverviewMode = true
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            fileChooserCallback?.onReceiveValue(null)
            fileChooserCallback = null
            destroyAllWebViews()
        }
    }

    BackHandler(enabled = visible && canGoBack) {
        activeWebView?.goBack()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .zIndex(if (visible) 1f else -1f)
            .graphicsLayer { alpha = if (visible) 1f else 0f },
    ) {
        val liveAnimeOn = me.rerere.rikkahub.ui.theme.LocalLiveAnimeEnabled.current
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(if (liveAnimeOn) androidx.compose.ui.graphics.Color.Transparent else MaterialTheme.colorScheme.background),
        ) {
            Surface(
                color = if (liveAnimeOn) me.rerere.rikkahub.ui.theme.ruakGlassSurfaceColor(0.58f) else MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = if (liveAnimeOn) 0.dp else 1.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.statusBarsPadding()) {
                    // Tab Strip (max 3 tabs)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        tabs.forEachIndexed { idx, tab ->
                            val selected = idx == activeTabIndex
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.clickable {
                                    activeTabIndex = idx
                                    pageError = null
                                    urlInput = tab.url
                                    syncNavState(webViews[tab.id])
                                },
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        if (tab.isAntigravityTab) HugeIcons.Rocket01 else HugeIcons.Earth,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = tab.title.take(18),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (tabs.size > 1) {
                                        Icon(
                                            HugeIcons.Cancel01,
                                            contentDescription = "Close tab",
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { closeTab(idx) }
                                                .padding(2.dp),
                                        )
                                    }
                                }
                            }
                        }
                        if (tabs.size < MAX_BROWSER_TABS) {
                            IconButton(
                                onClick = { openNewTab("https://www.google.com") },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(HugeIcons.Add01, contentDescription = "New browser tab", modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    // URL / Google Search bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = { urlInput = it },
                            singleLine = true,
                            placeholder = { Text("Search Google or enter URL", style = MaterialTheme.typography.bodySmall) },
                            textStyle = MaterialTheme.typography.bodySmall,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 42.dp),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = {
                                val resolved = BrowserHelpers.resolveBrowserInput(urlInput)
                                urlInput = resolved
                                pageError = null
                                memoryFreed = false
                                showGoogleSignInNotice = BrowserHelpers.isGoogleSignInUrl(resolved)
                                updateTab(activeTab.id, url = resolved)
                                activeWebView?.loadUrl(resolved)
                                focusManager.clearFocus()
                            }),
                        )
                    }

                    // Compact navigation & tools row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { activeWebView?.goBack() }, enabled = canGoBack) {
                                Icon(HugeIcons.ArrowLeft01, contentDescription = "Back", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { activeWebView?.goForward() }, enabled = canGoForward) {
                                Icon(HugeIcons.ArrowRight01, contentDescription = "Forward", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = {
                                pageError = null
                                memoryFreed = false
                                activeWebView?.reload()
                            }) {
                                Icon(HugeIcons.Refresh01, contentDescription = "Reload", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = {
                                pageError = null
                                memoryFreed = false
                                showGoogleSignInNotice = false
                                updateTab(activeTab.id, title = "Antigravity", url = ANTIGRAVITY_HOME_URL)
                                activeWebView?.loadUrl(ANTIGRAVITY_HOME_URL)
                            }) {
                                Icon(HugeIcons.Home01, contentDescription = "Antigravity Home", modifier = Modifier.size(18.dp))
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(
                                onClick = {
                                    desktopSite = !desktopSite
                                    activeWebView?.reload()
                                    toaster.show(
                                        if (desktopSite) "Desktop viewport ON" else "Mobile viewport ON",
                                        type = ToastType.Info,
                                    )
                                },
                            ) {
                                Icon(HugeIcons.SmartPhone01, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(2.dp))
                                Text(if (desktopSite) "PC" else "Mob", style = MaterialTheme.typography.labelSmall)
                            }
                            IconButton(onClick = {
                                historyItems = historyStore.list()
                                showHistoryDialog = true
                            }) {
                                Icon(HugeIcons.Clock01, contentDescription = "History", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { showDiagnosticsDialog = true }) {
                                Icon(HugeIcons.Rocket01, contentDescription = "Diagnostics", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { clearBrowserData() }) {
                                Icon(HugeIcons.Delete02, contentDescription = "Clear data", modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    if (isLoading && progress in 1..99) {
                        LinearProgressIndicator(
                            progress = { progress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                        )
                    }
                }
            }

            // Honest Google Sign-In banner
            if (showGoogleSignInNotice) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Google blocks OAuth sign-in inside embedded WebViews (and Custom Tab cookies do NOT transfer back into this WebView). For full sign-in, open the official Antigravity app or an external browser.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                if (!BrowserHelpers.openAntigravityAppOrPlayStore(context)) {
                                    toaster.show("Could not open Play Store.", type = ToastType.Error)
                                }
                            }) {
                                Icon(HugeIcons.Login03, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Antigravity App", style = MaterialTheme.typography.labelSmall)
                            }
                            FilledTonalButton(onClick = {
                                openNewTab(activeTab.url.ifBlank { ANTIGRAVITY_HOME_URL })
                            }) {
                                Text("Browser Tab", style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedButton(onClick = { context.openUrl(activeTab.url.ifBlank { ANTIGRAVITY_HOME_URL }) }) {
                                Text("Custom Tab", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }

            // Content area: freed state, error page with Retry, or PullToRefresh WebView
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                when {
                    memoryFreed -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("WebView paused to save RAM", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = { memoryFreed = false }) { Text("Reload Page") }
                        }
                    }
                    pageError != null -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("Page could not load", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                pageError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(14.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(onClick = {
                                    pageError = null
                                    activeWebView?.reload() ?: updateTab(activeTab.id, url = activeTab.url)
                                }) {
                                    Text("Retry")
                                }
                                OutlinedButton(onClick = { showDiagnosticsDialog = true }) {
                                    Text("Diagnostics")
                                }
                            }
                        }
                    }
                    else -> {
                        PullToRefreshBox(
                            isRefreshing = isRefreshing,
                            onRefresh = {
                                isRefreshing = true
                                pageError = null
                                activeWebView?.reload()
                            },
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            val currentTabId = activeTab.id
                            val currentInitialUrl = activeTab.url
                            androidx.compose.runtime.key(currentTabId) {
                                AndroidView(
                                    modifier = Modifier.fillMaxSize(),
                                    factory = { ctx ->
                                        val existing = webViews[currentTabId]
                                        if (existing != null) {
                                            (existing.parent as? android.view.ViewGroup)?.removeView(existing)
                                            existing
                                        } else {
                                            createSafeWebView(
                                                context = ctx,
                                                tabId = currentTabId,
                                                initialUrl = currentInitialUrl,
                                                desktopSite = desktopSite,
                                                onDefaultUa = { ua -> defaultUserAgents[currentTabId] = ua },
                                                onProgress = { p ->
                                                    progress = p
                                                    isLoading = p < 100
                                                    if (p >= 100) isRefreshing = false
                                                },
                                                onTitle = { t -> updateTab(currentTabId, title = t) },
                                                onPageEvent = { url, loading ->
                                                    updateTab(currentTabId, url = url)
                                                    isLoading = loading
                                                    if (!loading) {
                                                        isRefreshing = false
                                                        val tabTitle = tabs.firstOrNull { it.id == currentTabId }?.title ?: url
                                                        historyStore.record(url, tabTitle)
                                                        historyItems = historyStore.list()
                                                    }
                                                    showGoogleSignInNotice = BrowserHelpers.isGoogleSignInUrl(url)
                                                    syncNavState(webViews[currentTabId])
                                                },
                                                onError = { msg ->
                                                    pageError = msg
                                                    isRefreshing = false
                                                    isLoading = false
                                                    addLog("ERR: $msg")
                                                },
                                                onConsole = { msg -> addLog(msg) },
                                                onOpenPopup = { popupUrl -> openNewTab(popupUrl) },
                                                onShowFileChooser = { cb, params ->
                                                    fileChooserCallback?.onReceiveValue(null)
                                                    fileChooserCallback = cb
                                                    runCatching {
                                                        fileChooserLauncher.launch(params.createIntent())
                                                        true
                                                    }.getOrElse {
                                                        fileChooserCallback = null
                                                        false
                                                    }
                                                },
                                                onDownload = { url, userAgent, contentDisposition, mimeType ->
                                                    enqueueBrowserDownload(context, url, userAgent, contentDisposition, mimeType) {
                                                        toaster.show(it, type = ToastType.Info)
                                                    }
                                                },
                                                onRenderCrash = {
                                                    destroyWebView(currentTabId)
                                                    pageError = "WebView renderer stopped (low memory). Tap Retry to reopen."
                                                    addLog("CRASH: Render process gone")
                                                },
                                            ).also { webViews[currentTabId] = it }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showHistoryDialog) {
        AlertDialog(
            onDismissRequest = { showHistoryDialog = false },
            title = { Text("Browser History (${historyItems.size})") },
            text = {
                if (historyItems.isEmpty()) {
                    Text("No history yet.", style = MaterialTheme.typography.bodySmall)
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                        items(historyItems) { entry ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showHistoryDialog = false
                                        pageError = null
                                        updateTab(activeTab.id, title = entry.title, url = entry.url)
                                        activeWebView?.loadUrl(entry.url)
                                    }
                                    .padding(vertical = 8.dp),
                            ) {
                                Text(entry.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(entry.url, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showHistoryDialog = false }) { Text("Close") }
            },
            dismissButton = {
                TextButton(onClick = {
                    historyStore.clear()
                    historyItems = emptyList()
                }) { Text("Clear") }
            },
        )
    }

    if (showDiagnosticsDialog) {
        AlertDialog(
            onDismissRequest = { showDiagnosticsDialog = false },
            title = { Text("WebView Diagnostics") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("WebView: $webViewVersion", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Why 'Open web app' previously showed only the profile icon & blank page:\n" +
                            "• setSupportMultipleWindows was false with no onCreateWindow popup handler.\n" +
                            "• No console/HTTP/SSL/crash handlers surfaced JS or low-memory errors.\n" +
                            "• Google OAuth blocks embedded WebViews, and Custom Tab cookies never transfer back.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "Security defaults: SSL errors hard-cancelled, file/content access OFF, no JS bridge, real WebView UA kept.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (consoleLogs.isNotEmpty()) {
                        Text("Recent Console / Error Log:", style = MaterialTheme.typography.labelMedium)
                        consoleLogs.take(12).forEach { line ->
                            Text(line, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                        }
                    } else {
                        Text("No console errors recorded in this session.", style = MaterialTheme.typography.labelSmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDiagnosticsDialog = false }) { Text("Close") }
            },
            dismissButton = {
                TextButton(onClick = {
                    destroyAllWebViews()
                    memoryFreed = true
                    showDiagnosticsDialog = false
                    toaster.show("Freed WebView memory.", type = ToastType.Info)
                }) { Text("Free Memory") }
            },
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun createSafeWebView(
    context: Context,
    tabId: String,
    initialUrl: String,
    desktopSite: Boolean,
    onDefaultUa: (String) -> Unit,
    onProgress: (Int) -> Unit,
    onTitle: (String) -> Unit,
    onPageEvent: (String, Boolean) -> Unit,
    onError: (String) -> Unit,
    onConsole: (String) -> Unit,
    onOpenPopup: (String) -> Unit,
    onShowFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams) -> Boolean,
    onDownload: (String, String, String, String) -> Unit,
    onRenderCrash: () -> Unit,
): WebView = WebView(context).apply {
    val wv = this
    tag = tabId
    setBackgroundColor(android.graphics.Color.parseColor("#090C11"))
    CookieManager.getInstance().apply {
        setAcceptCookie(true)
        setAcceptThirdPartyCookies(wv, true)
    }
    settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        useWideViewPort = true
        loadWithOverviewMode = true
        builtInZoomControls = true
        displayZoomControls = false
        // Support popup / window.open inside app
        setSupportMultipleWindows(true)
        javaScriptCanOpenWindowsAutomatically = true
        // Hardened defaults: NO file/content access, NO mixed content, NO JS bridge
        allowFileAccess = false
        allowContentAccess = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        cacheMode = WebSettings.LOAD_DEFAULT
        val rawUa = userAgentString.orEmpty()
        onDefaultUa(rawUa)
        userAgentString = BrowserHelpers.computeUserAgent(rawUa, desktopSite)
    }
    setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
        onDownload(url, userAgent, contentDisposition, mimetype)
    }
    webChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            onProgress(newProgress)
        }

        override fun onReceivedTitle(view: WebView?, title: String?) {
            if (!title.isNullOrBlank()) onTitle(title)
        }

        override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
            if (consoleMessage != null && consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                onConsole("JS:${consoleMessage.lineNumber()} ${consoleMessage.message()}")
            }
            return true
        }

        override fun onShowFileChooser(
            webView: WebView?,
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: FileChooserParams,
        ): Boolean = onShowFileChooser(filePathCallback, fileChooserParams)

        override fun onCreateWindow(
            view: WebView?,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message?,
        ): Boolean {
            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
            val popup = WebView(context)
            popup.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                    val target = req?.url?.toString().orEmpty()
                    if (BrowserHelpers.isAllowedWebScheme(target)) {
                        onOpenPopup(target)
                    } else if (target.isNotBlank()) {
                        runCatching { context.openUrl(target) }
                    }
                    runCatching { v?.destroy() }
                    return true
                }
            }
            transport.webView = popup
            resultMsg.sendToTarget()
            return true
        }
    }
    webViewClient = object : WebViewClient() {
        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            if (!url.isNullOrBlank()) onPageEvent(url, true)
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            if (!url.isNullOrBlank()) onPageEvent(url, false)
        }

        override fun onReceivedError(
            view: WebView?,
            request: WebResourceRequest?,
            error: WebResourceError?,
        ) {
            if (request?.isForMainFrame == true) {
                onError(error?.description?.toString() ?: "Network error loading page.")
            }
        }

        override fun onReceivedHttpError(
            view: WebView?,
            request: WebResourceRequest?,
            errorResponse: WebResourceResponse?,
        ) {
            if (request?.isForMainFrame == true && (errorResponse?.statusCode ?: 0) >= 400) {
                onConsole("HTTP ${errorResponse?.statusCode} ${request.url}")
            }
        }

        override fun onReceivedSslError(
            view: WebView?,
            handler: SslErrorHandler?,
            error: SslError?,
        ) {
            // Security invariant: NEVER ignore SSL errors.
            handler?.cancel()
            onError("SSL certificate error (${error?.primaryError ?: -1}). Connection blocked for your safety.")
        }

        override fun onRenderProcessGone(
            view: WebView?,
            detail: RenderProcessGoneDetail?,
        ): Boolean {
            onRenderCrash()
            return true
        }

        override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?,
        ): Boolean {
            val target = request?.url?.toString().orEmpty()
            if (BrowserHelpers.isAllowedWebScheme(target)) {
                return false
            }
            runCatching { context.openUrl(target) }
            return true
        }
    }
    loadUrl(initialUrl)
}

private fun enqueueBrowserDownload(
    context: Context,
    url: String,
    userAgent: String,
    contentDisposition: String,
    mimeType: String,
    onMessage: (String) -> Unit,
) {
    if (!BrowserHelpers.isAllowedWebScheme(url)) {
        runCatching { context.openUrl(url) }
        return
    }
    runCatching {
        val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
        val req = DownloadManager.Request(Uri.parse(url)).apply {
            setTitle(fileName)
            setMimeType(mimeType)
            addRequestHeader("User-Agent", userAgent)
            CookieManager.getInstance().getCookie(url)?.let { addRequestHeader("Cookie", it) }
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
        }
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        dm.enqueue(req)
        onMessage("Downloading $fileName…")
    }.onFailure {
        runCatching { context.openUrl(url) }
        onMessage("Opened download externally.")
    }
}
