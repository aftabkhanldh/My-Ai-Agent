package me.rerere.rikkahub.ui.pages.agents

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.delay

/**
 * Full-screen, in-app browser meant only for one-time OAuth / CLI sign-in pages.
 *
 * Code capture:
 * - When [onAuthCodeCaptured] is set, a redirect carrying `code=` to the sign-in URL's
 *   redirect_uri, a loopback host or a custom scheme is intercepted and never loaded.
 * - When it is null, nothing is intercepted, so a CLI that runs its own localhost
 *   callback server still receives the request. Loading a plain http loopback URL
 *   requires cleartext to be allowed for localhost / 127.0.0.1 in the network security config.
 *
 * Only the code is delivered. If the initial URL has a `state` parameter, the redirect
 * must carry the same value. PKCE and token exchange belong to the caller, which
 * should also dismiss the dialog from [onAuthCodeCaptured].
 */
@Composable
fun InAppAuthWebViewDialog(
    url: String,
    onDismiss: () -> Unit,
    onAuthCodeCaptured: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val currentOnCode by rememberUpdatedState(onAuthCodeCaptured)

    var webView by remember { mutableStateOf<WebView?>(null) }
    var generation by remember(url) { mutableIntStateOf(0) }
    var progress by remember(url) { mutableIntStateOf(0) }
    var currentUrl by remember(url) { mutableStateOf(url) }
    var errorMessage by remember(url) { mutableStateOf<String?>(null) }
    var rendererGone by remember(url) { mutableStateOf(false) }
    var captured by remember(url) { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    Dialog(
        onDismissRequest = {
            val view = webView
            if (!captured && !rendererGone && view != null && view.canGoBack()) {
                view.goBack()
            } else {
                onDismiss()
            }
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
        ),
    ) {
        val dialogView = LocalView.current
        SideEffect {
            @Suppress("DEPRECATION")
            (dialogView.parent as? DialogWindowProvider)?.window
                ?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }

        Surface(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding(),
            ) {
                val shown = Uri.parse(currentUrl)
                val secure = shown.scheme.equals("https", ignoreCase = true)

                Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
                    Text(text = "Sign in", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = (if (secure) "" else "Not secure: ") + (shown.host ?: currentUrl),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (secure) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        enabled = !captured,
                        onClick = {
                            errorMessage = null
                            if (rendererGone) {
                                rendererGone = false
                                currentUrl = url
                                generation++
                            } else {
                                webView?.reload()
                            }
                        },
                    ) { Text("Reload") }
                    TextButton(
                        onClick = {
                            val clipboard =
                                context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            copied = runCatching {
                                checkNotNull(clipboard)
                                    .setPrimaryClip(ClipData.newPlainText("Sign-in URL", currentUrl))
                            }.isSuccess
                        },
                    ) { Text(if (copied) "Copied" else "Copy URL") }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp),
                ) {
                    if (!captured && !rendererGone && progress in 0..99) {
                        LinearProgressIndicator(
                            progress = { progress / 100f },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    if (!rendererGone) {
                        key(url, generation) {
                            AuthWebView(
                                startUrl = url,
                                interceptEnabled = { currentOnCode != null },
                                onReady = { webView = it },
                                onReleased = { released -> if (webView === released) webView = null },
                                onProgress = { progress = it },
                                onUrl = {
                                    currentUrl = it
                                    errorMessage = null
                                },
                                onError = { errorMessage = it },
                                onCode = { code ->
                                    if (!captured) {
                                        captured = true
                                        errorMessage = null
                                        currentOnCode?.invoke(code)
                                    }
                                },
                                onRendererGone = { rendererGone = true },
                            )
                        }
                    }

                    val overlay = when {
                        captured -> "Sign-in code received. You can close this window."
                        rendererGone -> "The page was stopped to free memory. Tap Reload to try again."
                        else -> errorMessage
                    }
                    if (overlay != null) {
                        Surface(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier.padding(24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(text = overlay, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun AuthWebView(
    startUrl: String,
    interceptEnabled: () -> Boolean,
    onReady: (WebView) -> Unit,
    onReleased: (WebView) -> Unit,
    onProgress: (Int) -> Unit,
    onUrl: (String) -> Unit,
    onError: (String) -> Unit,
    onCode: (String) -> Unit,
    onRendererGone: () -> Unit,
) {
    val context = LocalContext.current
    val rendererDead = remember { booleanArrayOf(false) }

    val webView = remember {
        // WebView creation throws if the system WebView is missing or being updated.
        runCatching { WebView(context) }.getOrNull()?.apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            isFocusable = true
            isFocusableInTouchMode = true

            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.userAgentString = WebSettings.getDefaultUserAgent(context)
                .replace("; wv", "")
                .replace(Regex("Version/\\d+(\\.\\d+)*\\s"), "")

            val cookies = CookieManager.getInstance()
            cookies.setAcceptCookie(true)
            cookies.setAcceptThirdPartyCookies(this, true)

            val start = Uri.parse(startUrl)
            val redirect = start.queryValue("redirect_uri")?.let(Uri::parse)
            val expectedState = start.queryValue("state")

            /** Returns true when the URL was consumed here and must not be loaded. */
            fun intercept(candidate: String): Boolean {
                if (candidate == startUrl || !interceptEnabled()) return false
                val uri = Uri.parse(candidate)
                if (!isOAuthCallback(uri, redirect)) return false
                if (expectedState != null && uri.queryValue("state") != expectedState) return false

                val code = uri.queryValue("code")
                if (!code.isNullOrBlank()) {
                    onCode(code)
                    return true
                }
                val error = uri.queryValue("error") ?: return false
                onError("Sign-in failed: $error")
                return true
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                    val target = request.url
                    val isWeb = target.scheme.equals("http", true) || target.scheme.equals("https", true)
                    if (request.isForMainFrame && intercept(target.toString())) return true
                    // Non-web schemes (intent:, market:, etc.) are swallowed so no external app opens.
                    return !isWeb
                }

                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    // Fallback for redirects that skip shouldOverrideUrlLoading (e.g. after a POST).
                    if (intercept(url)) {
                        view.stopLoading()
                    } else {
                        onUrl(url)
                    }
                }

                override fun onPageFinished(view: WebView, url: String) {
                    onProgress(100)
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError,
                ) {
                    if (request.isForMainFrame) {
                        onError("Page could not be loaded: ${error.description}")
                    }
                }

                override fun onRenderProcessGone(
                    view: WebView,
                    detail: RenderProcessGoneDetail,
                ): Boolean {
                    rendererDead[0] = true
                    onRendererGone()
                    return true
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) {
                    onProgress(newProgress)
                }
            }
            loadUrl(startUrl)
        }
    }

    if (webView == null) {
        LaunchedEffect(Unit) {
            onProgress(100)
            onError("Android System WebView is unavailable. Update or enable it, then try again.")
        }
        return
    }

    DisposableEffect(webView) {
        onReady(webView)
        onDispose {
            onReleased(webView)
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.webChromeClient = null
            webView.webViewClient = WebViewClient()
            // A WebView with a dead renderer may only be detached and destroyed.
            if (!rendererDead[0]) {
                webView.stopLoading()
                webView.loadUrl("about:blank")
                webView.clearHistory()
                webView.removeAllViews()
                CookieManager.getInstance().flush()
            }
            webView.destroy()
        }
    }

    AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
}

private fun Uri.queryValue(name: String): String? =
    if (isHierarchical) getQueryParameter(name) else null

private fun isOAuthCallback(uri: Uri, redirect: Uri?): Boolean {
    if (!uri.isHierarchical) return false
    val scheme = uri.scheme?.lowercase() ?: return false
    val matchesRedirect = redirect != null &&
        scheme.equals(redirect.scheme, ignoreCase = true) &&
        uri.authority.equals(redirect.authority, ignoreCase = true) &&
        uri.path.orEmpty().trimEnd('/') == redirect.path.orEmpty().trimEnd('/')
    if (matchesRedirect) return true

    if (scheme != "http" && scheme != "https") return uri.queryValue("code") != null
    val host = uri.host?.lowercase()
    if (host == "localhost" || host == "127.0.0.1" || host == "[::1]" || host == "::1") return true

    val path = uri.path.orEmpty().lowercase()
    return redirect == null && (path.contains("callback") || path.contains("oauth2redirect"))
}
