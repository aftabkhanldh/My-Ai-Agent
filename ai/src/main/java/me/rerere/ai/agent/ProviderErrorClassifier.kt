package me.rerere.ai.agent

import me.rerere.ai.util.HttpException
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

enum class ProviderErrorKind {
    RATE_LIMITED,
    QUOTA_EXHAUSTED,
    AUTH_ERROR,
    CONTEXT_TOO_LONG,
    TIMEOUT,
    STREAM_INTERRUPTED,
    UNKNOWN,
}

data class ClassifiedProviderError(
    val kind: ProviderErrorKind,
    val userTitle: String,
    val userMessage: String,
    val retryable: Boolean,
    val suggestCompact: Boolean = false,
    val suggestSwitchModel: Boolean = false,
    val retryAfterMs: Long? = null,
)

/**
 * Maps raw HTTP / network / streaming exceptions to simple, user-friendly recovery guidance.
 */
object ProviderErrorClassifier {
    fun classify(error: Throwable): ClassifiedProviderError {
        val status = (error as? HttpException)?.statusCode
        val retryAfterMs = (error as? HttpException)?.retryAfter?.inWholeMilliseconds
        val raw = generateSequence(error) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" | ")
            .lowercase()

        // Check quota before generic 429 rate-limit because billing/quota errors often return HTTP 429 too.
        if (status == 402 || raw.containsAny(
                "insufficient_quota",
                "quota exceeded",
                "exceeded your current quota",
                "credit balance",
                "billing",
                "payment required",
                "out of credits",
                "daily limit reached",
            )
        ) {
            return ClassifiedProviderError(
                kind = ProviderErrorKind.QUOTA_EXHAUSTED,
                userTitle = "Quota exhausted",
                userMessage = "Your API quota or credits ran out for this model. Work is saved — switch to another model or resume later.",
                retryable = false,
                suggestSwitchModel = true,
                retryAfterMs = retryAfterMs,
            )
        }

        if (status == 429 || raw.containsAny("rate limit", "rate_limit", "too many requests")) {
            val waitHint = retryAfterMs?.let { " Retry suggested in ~${(it / 1000L).coerceAtLeast(1)}s." }.orEmpty()
            return ClassifiedProviderError(
                kind = ProviderErrorKind.RATE_LIMITED,
                userTitle = "Rate limit hit (429)",
                userMessage = "The provider is busy or throttled requests.$waitHint Work is saved — retry with backoff or switch model.",
                retryable = true,
                suggestSwitchModel = true,
                retryAfterMs = retryAfterMs,
            )
        }

        if (status == 401 || raw.containsAny(
                "invalid api key",
                "invalid_api_key",
                "unauthorized",
                "authentication failed",
                "incorrect api key",
                "api key not valid",
            )
        ) {
            return ClassifiedProviderError(
                kind = ProviderErrorKind.AUTH_ERROR,
                userTitle = "API key rejected (401)",
                userMessage = "Authentication failed for this provider. Check your API key in Settings -> Providers, or switch model.",
                retryable = false,
                suggestSwitchModel = true,
            )
        }

        if (status == 413 || raw.containsAny(
                "context_length_exceeded",
                "context length",
                "maximum context",
                "too many tokens",
                "prompt is too long",
                "input exceeds",
                "token limit",
                "max_tokens",
                "exceeds the context window",
            )
        ) {
            return ClassifiedProviderError(
                kind = ProviderErrorKind.CONTEXT_TOO_LONG,
                userTitle = "Conversation too long",
                userMessage = "This chat exceeded the model's context limit. Compact context or switch to a larger-context model, then resume.",
                retryable = false,
                suggestCompact = true,
                suggestSwitchModel = true,
            )
        }

        if (error is SocketTimeoutException || error is InterruptedIOException ||
            status == 408 || status == 504 || raw.containsAny("timed out", "timeout")
        ) {
            return ClassifiedProviderError(
                kind = ProviderErrorKind.TIMEOUT,
                userTitle = "Request timed out",
                userMessage = "The provider took too long to respond. Work is saved — tap Retry or switch to a faster model.",
                retryable = true,
                suggestSwitchModel = true,
            )
        }

        if (error is EOFException || error is ProtocolException || error is SocketException ||
            error is ConnectException || error is UnknownHostException || error is IOException ||
            status == 502 || status == 503 ||
            raw.containsAny(
                "stream closed",
                "stream failed",
                "unexpected end",
                "connection reset",
                "broken pipe",
                "unable to resolve host",
                "bad gateway",
                "service unavailable",
            )
        ) {
            return ClassifiedProviderError(
                kind = ProviderErrorKind.STREAM_INTERRUPTED,
                userTitle = "Connection interrupted",
                userMessage = "The response stream dropped before finishing. Progress is saved — tap Retry or Resume.",
                retryable = true,
                suggestSwitchModel = true,
            )
        }

        val shortMsg = error.message?.lineSequence()?.firstOrNull()?.take(200).orEmpty()
            .ifBlank { "Unexpected error while calling the model." }
        return ClassifiedProviderError(
            kind = ProviderErrorKind.UNKNOWN,
            userTitle = "Generation failed",
            userMessage = "$shortMsg Work is saved — you can retry, switch model, or resume later.",
            retryable = true,
            suggestSwitchModel = true,
        )
    }

    private fun String.containsAny(vararg terms: String): Boolean = terms.any { contains(it) }
}
