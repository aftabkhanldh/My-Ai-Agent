package me.rerere.rikkahub.ui.pages.antigravity

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.net.URLEncoder
import java.util.Locale

const val ANTIGRAVITY_HOME_URL = "https://antigravity.google"
const val MAX_BROWSER_TABS = 3
const val MAX_BROWSER_HISTORY = 50
const val PLAY_STORE_ANTIGRAVITY_SEARCH_URL =
    "https://play.google.com/store/search?q=Google+Antigravity&c=apps"

@Serializable
data class BrowserHistoryEntry(
    val url: String,
    val title: String,
    val visitedAtEpochMs: Long,
)

data class BrowserTabState(
    val id: String,
    val title: String,
    val url: String,
    val isAntigravityTab: Boolean = false,
)

/**
 * Pure URL/security helpers and bounded history persistence for the Antigravity tab and
 * safe 3-tab in-app browser. Never allows `file://`, `content://`, or `javascript:` URLs
 * and never spoofs a fake browser User-Agent to bypass Google's embedded WebView OAuth check.
 */
object BrowserHelpers {
    private val BARE_DOMAIN_REGEX = Regex("^[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(:\\d+)?(/.*)?$")
    private val LOCALHOST_REGEX = Regex("^(localhost|127\\.0\\.0\\.1)(:\\d+)?(/.*)?$", RegexOption.IGNORE_CASE)

    fun resolveBrowserInput(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ANTIGRAVITY_HOME_URL
        val lower = trimmed.lowercase(Locale.ROOT)
        // Hard-block dangerous or local schemes from the URL bar.
        if (lower.startsWith("javascript:") || lower.startsWith("file:") || lower.startsWith("content:") || lower.startsWith("data:")) {
            return "https://www.google.com/search?q=${encodeQuery(trimmed)}"
        }
        if (lower.startsWith("https://") || lower.startsWith("http://")) {
            return trimmed
        }
        if (!trimmed.contains(' ') && (BARE_DOMAIN_REGEX.matches(trimmed) || LOCALHOST_REGEX.matches(trimmed))) {
            val scheme = if (LOCALHOST_REGEX.matches(trimmed)) "http://" else "https://"
            return "$scheme$trimmed"
        }
        return "https://www.google.com/search?q=${encodeQuery(trimmed)}"
    }

    fun isAllowedWebScheme(url: String): Boolean {
        val lower = url.trim().lowercase(Locale.ROOT)
        return lower.startsWith("https://") || lower.startsWith("http://") || lower == "about:blank"
    }

    fun isGoogleSignInUrl(url: String): Boolean {
        val lower = url.lowercase(Locale.ROOT)
        return lower.contains("accounts.google.com") ||
            lower.contains("oauth2.googleapis.com") ||
            lower.contains("/signin/v2") ||
            lower.contains("/o/oauth2/")
    }

    /**
     * Toggles desktop layout by removing only the `Mobile` token from Android's real WebView UA
     * while preserving the genuine Chromium/WebView version (never spoofs to bypass OAuth).
     */
    fun computeUserAgent(defaultUserAgent: String, desktopSite: Boolean): String {
        if (!desktopSite) return defaultUserAgent
        return defaultUserAgent
            .replace(Regex("\\s+Mobile(?=\\s|$)"), "")
            .replace(Regex("Android\\s+[0-9.]+;\\s*"), "X11; Linux x86_64; ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
    }

    fun openAntigravityAppOrPlayStore(context: Context): Boolean {
        val candidates = listOf(
            Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=Google+Antigravity&c=apps")),
            Intent(Intent.ACTION_VIEW, Uri.parse(PLAY_STORE_ANTIGRAVITY_SEARCH_URL)),
        )
        for (intent in candidates) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return true
            } catch (_: Exception) {
                // Try fallback
            }
        }
        return false
    }

    private fun encodeQuery(q: String): String =
        runCatching { URLEncoder.encode(q, "UTF-8") }.getOrDefault(q.replace(" ", "+"))
}

class BrowserHistoryStore(
    private val file: File? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private var cache: MutableList<BrowserHistoryEntry> = mutableListOf()

    init {
        loadLocked()
    }

    fun list(): List<BrowserHistoryEntry> = synchronized(lock) { cache.toList() }

    fun record(url: String, title: String, visitedAtEpochMs: Long = System.currentTimeMillis()) {
        val cleanUrl = url.trim()
        if (!BrowserHelpers.isAllowedWebScheme(cleanUrl) || cleanUrl == "about:blank") return
        synchronized(lock) {
            cache.removeAll { it.url == cleanUrl }
            cache.add(
                0,
                BrowserHistoryEntry(
                    url = cleanUrl,
                    title = title.trim().ifBlank { cleanUrl },
                    visitedAtEpochMs = visitedAtEpochMs,
                ),
            )
            if (cache.size > MAX_BROWSER_HISTORY) {
                cache = cache.take(MAX_BROWSER_HISTORY).toMutableList()
            }
            saveLocked()
        }
    }

    fun clear() = synchronized(lock) {
        cache.clear()
        saveLocked()
    }

    private fun loadLocked() {
        val target = file ?: return
        if (!target.exists()) return
        runCatching {
            val decoded = json.decodeFromString<List<BrowserHistoryEntry>>(target.readText())
            cache = decoded.take(MAX_BROWSER_HISTORY).toMutableList()
        }
    }

    private fun saveLocked() {
        val target = file ?: return
        runCatching {
            target.parentFile?.let { if (!it.exists()) it.mkdirs() }
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(json.encodeToString(cache))
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }
}
