package me.rerere.common.security

import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object SensitiveDataRedactor {
    private const val MASK = "[REDACTED]"

    private val exactSensitiveHeaders = setOf(
        "authorization",
        "proxy-authorization",
        "x-api-key",
        "api-key",
        "x-goog-api-key",
        "x-amz-security-token",
        "x-amz-signature",
        "x-amz-credential",
        "x-auth-token",
        "chatgpt-account-id",
        "cookie",
        "set-cookie",
        "private-token",
    )

    private val headerKeywordSubstrings = listOf(
        "auth",
        "token",
        "secret",
        "password",
        "api-key",
        "apikey",
        "cookie",
        "credential",
        "signature",
    )

    private val sensitiveQueryParams = setOf(
        "key",
        "api_key",
        "apikey",
        "token",
        "access_token",
        "refresh_token",
        "client_secret",
        "secret",
        "password",
        "signature",
        "x-amz-signature",
        "x-amz-credential",
        "x-amz-security-token",
    )

    private val jsonSecretFieldRegex = Regex(
        pattern = """(?i)("(?:api[_-]?key|access[_-]?token|refresh[_-]?token|id[_-]?token|client[_-]?secret|secret[_-]?access[_-]?key|session[_-]?token|private[_-]?key|password|secret|authorization|x-api-key)"\s*:\s*")([^"\\]*(?:\\.[^"\\]*)*)(")""",
    )

    private val tokenPatterns = listOf(
        Regex("""(?i)(Bearer\s+)[A-Za-z0-9._\-+/=]+"""),
        Regex("""\b(sk-[A-Za-z0-9_\-]{10,})\b"""),
        Regex("""\b(gh[pousr]_[A-Za-z0-9_]{20,})\b"""),
        Regex("""\b(github_pat_[A-Za-z0-9_]{20,})\b"""),
        Regex("""\b(AIza[0-9A-Za-z_\-]{20,})\b"""),
        Regex("""\b(AKIA[0-9A-Z]{16})\b"""),
        Regex("""\b(ASIA[0-9A-Z]{16})\b"""),
    )

    fun isSensitiveHeader(name: String): Boolean {
        val lower = name.lowercase()
        return lower in exactSensitiveHeaders || headerKeywordSubstrings.any { it in lower }
    }

    fun sensitiveHeaderNames(headers: Headers): Set<String> {
        return headers.names().filterTo(mutableSetOf()) { isSensitiveHeader(it) }
    }

    fun redactHeaders(headers: Headers): Map<String, String> {
        return headers.names().associateWith { name ->
            if (isSensitiveHeader(name)) MASK else (headers.get(name) ?: "")
        }
    }

    fun redactHeaderPairs(headers: List<Pair<String, String>>): List<Pair<String, String>> {
        return headers.map { (name, value) ->
            if (isSensitiveHeader(name)) name to MASK else name to value
        }
    }

    fun redactUrl(rawUrl: String): String {
        val url = rawUrl.toHttpUrlOrNull() ?: return redactText(rawUrl) ?: rawUrl
        if (url.querySize == 0) return rawUrl
        var modified = false
        val builder = url.newBuilder()
        for (name in url.queryParameterNames) {
            if (name.lowercase() in sensitiveQueryParams) {
                builder.setQueryParameter(name, MASK)
                modified = true
            }
        }
        return if (modified) builder.build().toString() else rawUrl
    }

    fun redactText(text: String?): String? {
        if (text.isNullOrEmpty()) return text
        var result = jsonSecretFieldRegex.replace(text) { match ->
            "${match.groupValues[1]}$MASK${match.groupValues[3]}"
        }
        tokenPatterns.forEachIndexed { index, regex ->
            result = if (index == 0) {
                regex.replace(result) { match -> "${match.groupValues[1]}$MASK" }
            } else {
                regex.replace(result, MASK)
            }
        }
        return result
    }
}
