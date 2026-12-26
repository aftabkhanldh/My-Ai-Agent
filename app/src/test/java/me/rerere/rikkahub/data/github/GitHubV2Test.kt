package me.rerere.rikkahub.data.github

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubV2Test {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun parseDeviceCodeResponseSuccess() {
        val raw = """
            {
              "device_code": "dc_test_value_123",
              "user_code": "WDJB-MJHT",
              "verification_uri": "https://github.com/login/device",
              "expires_in": 900,
              "interval": 5
            }
        """.trimIndent()
        val parsed = GitHubDeviceAuthClient.parseDeviceCodeResponse(raw)
        assertEquals("dc_test_value_123", parsed.deviceCode)
        assertEquals("WDJB-MJHT", parsed.userCode)
        assertEquals("https://github.com/login/device", parsed.verificationUri)
        assertEquals(900, parsed.expiresInSeconds)
        assertEquals(5, parsed.intervalSeconds)
    }

    @Test
    fun parseTokenResponseHandlesPendingSlowDownSuccessAndErrors() {
        val pending = GitHubDeviceAuthClient.parseTokenResponse("""{"error":"authorization_pending"}""", 5)
        assertTrue(pending is GitHubOAuthPollResult.Pending)

        val slowDown = GitHubDeviceAuthClient.parseTokenResponse("""{"error":"slow_down"}""", 5)
        assertTrue(slowDown is GitHubOAuthPollResult.SlowDown)
        assertEquals(10, (slowDown as GitHubOAuthPollResult.SlowDown).nextIntervalSeconds)

        val slowDownWithInterval = GitHubDeviceAuthClient.parseTokenResponse("""{"error":"slow_down","interval":20}""", 5)
        assertEquals(20, (slowDownWithInterval as GitHubOAuthPollResult.SlowDown).nextIntervalSeconds)

        val success = GitHubDeviceAuthClient.parseTokenResponse(
            """{"access_token":"gho_sample","token_type":"bearer","scope":"repo,codespace,workflow,read:user"}""",
            5,
        )
        assertTrue(success is GitHubOAuthPollResult.Success)
        assertEquals("gho_sample", (success as GitHubOAuthPollResult.Success).accessToken)

        val expired = GitHubDeviceAuthClient.parseTokenResponse("""{"error":"expired_token"}""", 5)
        assertTrue(expired is GitHubOAuthPollResult.Error)
        assertEquals("expired_token", (expired as GitHubOAuthPollResult.Error).code)

        val denied = GitHubDeviceAuthClient.parseTokenResponse("""{"error":"access_denied"}""", 5)
        assertTrue(denied is GitHubOAuthPollResult.Error)
        assertEquals("access_denied", (denied as GitHubOAuthPollResult.Error).code)
    }

    @Test
    fun gitHubConfigBackwardCompatibleSerializationAndHelpers() {
        // Older saved config without new v2 fields must still decode cleanly.
        val legacyJson = """{"accessToken":"tok","login":"aftabkhanldh","displayName":"Aftab"}"""
        val decoded = json.decodeFromString<GitHubConfig>(legacyJson)
        assertTrue(decoded.isConnected)
        assertEquals(GitHubConfig.AUTH_METHOD_PAT, decoded.authMethod)
        assertEquals("", decoded.activeRepo)
        assertNull(decoded.activeRepoRef)
        assertFalse(decoded.autoCommitFeatureBranches)

        val updated = decoded.copy(
            authMethod = GitHubConfig.AUTH_METHOD_OAUTH,
            oauthClientId = "Ov23liTest",
            activeRepo = "aftabkhanldh/AR11",
            activeBranch = "feat/level-1",
            activeBaseBranch = "main",
            autoCommitFeatureBranches = true,
        )
        val roundTrip = json.decodeFromString<GitHubConfig>(json.encodeToString(updated))
        assertEquals("aftabkhanldh/AR11", roundTrip.activeRepo)
        assertNotNull(roundTrip.activeRepoRef)
        assertEquals("AR11", roundTrip.activeRepoRef?.repo)
        assertTrue(roundTrip.autoCommitFeatureBranches)
    }

    @Test
    fun branchGuardProtectsDefaultAndMainEvenWhenAutoCommitRequested() {
        assertTrue(
            GitHubBranchGuard.checkCommitAllowed("main", "main") is GitHubBranchGuard.CheckResult.Blocked
        )
        assertTrue(
            GitHubBranchGuard.checkCommitAllowed("master", "main") is GitHubBranchGuard.CheckResult.Blocked
        )
        assertTrue(
            GitHubBranchGuard.checkCommitAllowed("feat/ui-polish", "main") is GitHubBranchGuard.CheckResult.Allowed
        )
    }
}
