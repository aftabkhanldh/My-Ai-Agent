package me.rerere.rikkahub.ui.pages.antigravity

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Earth
import me.rerere.hugeicons.stroke.Home01
import me.rerere.hugeicons.stroke.Login03
import me.rerere.hugeicons.stroke.Refresh01
import me.rerere.hugeicons.stroke.Rocket01
import me.rerere.rikkahub.utils.openUrl

const val ANTIGRAVITY_HOME_URL = "https://antigravity.google"

/**
 * Persistent in-app WebView pane for the Antigravity bottom navigation tab.
 * Mounted once opened inside RouteActivity so switching tabs preserves DOM state, scroll position,
 * and cookies without destroying/recreating the WebView.
 *
 * Security / Google OAuth note: Never spoofs User-Agent to bypass Google's embedded WebView OAuth
 * restriction (`disallowed_useragent`). When Google Sign-In is opened, offers a 1-tap Chrome Custom
 * Tab inside RUAK's task.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AntigravityPersistentTabHost(
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var currentUrl by remember { mutableStateOf(ANTIGRAVITY_HOME_URL) }
    var pageTitle by remember { mutableStateOf("Antigravity") }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    var showGoogleSignInNotice by remember { mutableStateOf(false) }

    LaunchedEffect(visible, webViewRef) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (visible) wv.onResume() else wv.onPause()
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webViewRef?.stopLoading()
                webViewRef?.destroy()
            }
            webViewRef = null
        }
    }

    BackHandler(enabled = visible && canGoBack) {
        webViewRef?.goBack()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .zIndex(if (visible) 1f else -1f)
            .graphicsLayer { alpha = if (visible) 1f else 0f }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.statusBarsPadding()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            HugeIcons.Rocket01,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = pageTitle.ifBlank { "Antigravity" },
                                style = MaterialTheme.typography.titleSmallEmphasized,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = currentUrl,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = { webViewRef?.goBack() },
                            enabled = canGoBack,
                        ) {
                            Icon(HugeIcons.ArrowLeft01, contentDescription = "Back", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { webViewRef?.goForward() },
                            enabled = canGoForward,
                        ) {
                            Icon(HugeIcons.ArrowRight01, contentDescription = "Forward", modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { webViewRef?.reload() }) {
                            Icon(HugeIcons.Refresh01, contentDescription = "Reload", modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = {
                            showGoogleSignInNotice = false
                            webViewRef?.loadUrl(ANTIGRAVITY_HOME_URL)
                        }) {
                            Icon(HugeIcons.Home01, contentDescription = "Antigravity Home", modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { context.openUrl(currentUrl.ifBlank { ANTIGRAVITY_HOME_URL }) }) {
                            Icon(HugeIcons.Earth, contentDescription = "Open in Custom Tab", modifier = Modifier.size(18.dp))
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

            if (showGoogleSignInNotice) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Google sign-in blocks embedded WebViews. Continue inside Chrome Custom Tab.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        Button(onClick = { context.openUrl(currentUrl.ifBlank { ANTIGRAVITY_HOME_URL }) }) {
                            Icon(HugeIcons.Login03, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Sign In")
                        }
                    }
                }
            }

            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        val wv = this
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
                            setSupportMultipleWindows(false)
                            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            cacheMode = WebSettings.LOAD_DEFAULT
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                                isLoading = newProgress < 100
                            }

                            override fun onReceivedTitle(view: WebView?, title: String?) {
                                if (!title.isNullOrBlank()) pageTitle = title
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                if (!url.isNullOrBlank()) {
                                    currentUrl = url
                                    showGoogleSignInNotice = url.contains("accounts.google.com", ignoreCase = true)
                                }
                                isLoading = true
                                canGoBack = view?.canGoBack() == true
                                canGoForward = view?.canGoForward() == true
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                if (!url.isNullOrBlank()) {
                                    currentUrl = url
                                    showGoogleSignInNotice = url.contains("accounts.google.com", ignoreCase = true)
                                }
                                isLoading = false
                                canGoBack = view?.canGoBack() == true
                                canGoForward = view?.canGoForward() == true
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): Boolean {
                                val target = request?.url?.toString().orEmpty()
                                if (target.startsWith("http://") || target.startsWith("https://")) {
                                    if (target.contains("accounts.google.com", ignoreCase = true)) {
                                        showGoogleSignInNotice = true
                                    }
                                    return false
                                }
                                runCatching { context.openUrl(target) }
                                return true
                            }
                        }
                        webViewRef = this
                        loadUrl(ANTIGRAVITY_HOME_URL)
                    }
                },
            )
        }
    }
}
