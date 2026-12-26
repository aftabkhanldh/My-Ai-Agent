package me.rerere.rikkahub.data.github

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.common.http.await
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Official GitHub OAuth Device Flow client for mobile apps without a backend secret.
 * Docs: https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/authorizing-oauth-apps#device-flow
 *
 * Security: never logs `device_code` or `access_token`.
 */
class GitHubDeviceAuthClient(
    private val okHttpClient: OkHttpClient,
) {
    suspend fun requestDeviceCode(
        clientId: String,
        scope: String = GitHubConfig.DEFAULT_OAUTH_SCOPES,
    ): Result<GitHubDeviceCode> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmedId = clientId.trim()
            require(trimmedId.isNotBlank()) {
                "GitHub OAuth Client ID is required. Configure it in Settings → GitHub or create a free GitHub OAuth App with Device Flow enabled."
            }
            val body = FormBody.Builder()
                .add("client_id", trimmedId)
                .add("scope", scope)
                .build()
            val request = Request.Builder()
                .url(DEVICE_CODE_URL)
                .addHeader("Accept", "application/json")
                .addHeader("User-Agent", "RUAK-AGENT-Android")
                .post(body)
                .build()
            okHttpClient.newCall(request).await().use { response ->
                val raw = response.body.string()
                if (!response.isSuccessful) {
                    error(parseHttpError(response.code, raw))
                }
                parseDeviceCodeResponse(raw)
            }
        }
    }

    suspend fun pollAccessToken(
        clientId: String,
        deviceCode: String,
        currentIntervalSeconds: Int,
    ): Result<GitHubOAuthPollResult> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmedId = clientId.trim()
            require(trimmedId.isNotBlank()) { "GitHub OAuth Client ID is blank." }
            require(deviceCode.isNotBlank()) { "Device code is missing." }
            val body = FormBody.Builder()
                .add("client_id", trimmedId)
                .add("device_code", deviceCode)
                .add("grant_type", DEVICE_GRANT_TYPE)
                .build()
            val request = Request.Builder()
                .url(ACCESS_TOKEN_URL)
                .addHeader("Accept", "application/json")
                .addHeader("User-Agent", "RUAK-AGENT-Android")
                .post(body)
                .build()
            okHttpClient.newCall(request).await().use { response ->
                val raw = response.body.string()
                if (!response.isSuccessful && response.code != 400) {
                    return@use GitHubOAuthPollResult.Error(
                        code = "http_${response.code}",
                        description = parseHttpError(response.code, raw),
                    )
                }
                parseTokenResponse(raw, currentIntervalSeconds)
            }
        }
    }

    companion object {
        const val DEVICE_CODE_URL = "https://github.com/login/device/code"
        const val ACCESS_TOKEN_URL = "https://github.com/login/oauth/access_token"
        const val DEVICE_GRANT_TYPE = "urn:ietf:params:oauth:grant-type:device_code"
        const val CREATE_OAUTH_APP_URL = "https://github.com/settings/applications/new"
        const val DEFAULT_VERIFICATION_URI = "https://github.com/login/device"

        private val json = Json { ignoreUnknownKeys = true }

        fun parseDeviceCodeResponse(rawJson: String): GitHubDeviceCode {
            val obj = json.parseToJsonElement(rawJson).jsonObject
            val err = obj["error"]?.jsonPrimitive?.contentOrNull
            if (!err.isNullOrBlank()) {
                val desc = obj["error_description"]?.jsonPrimitive?.contentOrNull
                error(desc?.takeIf { it.isNotBlank() } ?: "GitHub OAuth error: $err")
            }
            val deviceCode = obj["device_code"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val userCode = obj["user_code"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val verificationUri = obj["verification_uri"]?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: DEFAULT_VERIFICATION_URI
            val expiresIn = obj["expires_in"]?.jsonPrimitive?.intOrNull ?: 900
            val interval = (obj["interval"]?.jsonPrimitive?.intOrNull ?: 5).coerceAtLeast(5)
            require(deviceCode.isNotBlank() && userCode.isNotBlank()) {
                "Invalid device flow response from GitHub. Verify that Device Flow is enabled on your OAuth App."
            }
            return GitHubDeviceCode(
                deviceCode = deviceCode,
                userCode = userCode,
                verificationUri = verificationUri,
                expiresInSeconds = expiresIn,
                intervalSeconds = interval,
            )
        }

        fun parseTokenResponse(
            rawJson: String,
            currentIntervalSeconds: Int,
        ): GitHubOAuthPollResult {
            val obj = json.parseToJsonElement(rawJson).jsonObject
            val token = obj["access_token"]?.jsonPrimitive?.contentOrNull
            if (!token.isNullOrBlank()) {
                val scope = obj["scope"]?.jsonPrimitive?.contentOrNull.orEmpty()
                return GitHubOAuthPollResult.Success(accessToken = token, scope = scope)
            }
            val err = obj["error"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val desc = obj["error_description"]?.jsonPrimitive?.contentOrNull.orEmpty()
            return when (err) {
                "authorization_pending" -> GitHubOAuthPollResult.Pending
                "slow_down" -> {
                    val serverInterval = obj["interval"]?.jsonPrimitive?.intOrNull
                    val next = serverInterval?.coerceAtLeast(currentIntervalSeconds + 5)
                        ?: (currentIntervalSeconds + 5)
                    GitHubOAuthPollResult.SlowDown(nextIntervalSeconds = next)
                }
                "expired_token" -> GitHubOAuthPollResult.Error(
                    code = err,
                    description = desc.ifBlank { "Device code expired. Tap Sign in with GitHub to get a new code." },
                )
                "access_denied" -> GitHubOAuthPollResult.Error(
                    code = err,
                    description = desc.ifBlank { "Authorization was cancelled on GitHub." },
                )
                "incorrect_client_credentials", "unauthorized_client" -> GitHubOAuthPollResult.Error(
                    code = err,
                    description = desc.ifBlank { "Invalid Client ID or Device Flow is disabled on this GitHub OAuth App." },
                )
                else -> GitHubOAuthPollResult.Error(
                    code = err.ifBlank { "unknown_error" },
                    description = desc.ifBlank { "Unexpected response while waiting for GitHub authorization." },
                )
            }
        }

        private fun parseHttpError(statusCode: Int, rawBody: String): String {
            val desc = runCatching {
                val obj = json.parseToJsonElement(rawBody).jsonObject
                obj["error_description"]?.jsonPrimitive?.contentOrNull
                    ?: obj["message"]?.jsonPrimitive?.contentOrNull
                    ?: obj["error"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()
            val hint = when (statusCode) {
                404 -> "Check your GitHub OAuth Client ID and make sure Device Flow is enabled."
                401, 403 -> "Verify your GitHub OAuth App settings and Client ID."
                else -> ""
            }
            return listOfNotNull(
                desc?.takeIf { it.isNotBlank() },
                hint.takeIf { it.isNotBlank() },
            ).joinToString(" — ").ifBlank { "GitHub OAuth HTTP $statusCode" }
        }
    }
}
