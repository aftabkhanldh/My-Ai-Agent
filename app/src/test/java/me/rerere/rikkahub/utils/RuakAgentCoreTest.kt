package me.rerere.rikkahub.utils

import me.rerere.rikkahub.data.db.fts.buildUnicode61MatchQuery
import me.rerere.rikkahub.data.github.CodespaceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuakAgentCoreTest {

    @Test
    fun `device abi picks armeabi-v7a on 32-bit phone and rejects arm64-only apk`() {
        val assets = listOf(
            "ruak-agent-0.1.0-arm64-v8a.apk",
            "ruak-agent-0.1.0-armeabi-v7a.apk",
            "ruak-agent-0.1.0-universal.apk",
        )
        val bestIdx = DeviceAbi.pickBestApkIndex(assets, supportedAbis = listOf("armeabi-v7a"))
        assertEquals(1, bestIdx)
        assertFalse(DeviceAbi.isApkCompatible(assets[0], supportedAbis = listOf("armeabi-v7a")))
        assertTrue(DeviceAbi.isApkCompatible(assets[1], supportedAbis = listOf("armeabi-v7a")))
        assertTrue(DeviceAbi.isApkCompatible(assets[2], supportedAbis = listOf("armeabi-v7a")))
    }

    @Test
    fun `device abi prefers arm64-v8a on 64-bit phone and falls back to universal`() {
        val assets = listOf(
            "ruak-agent-0.1.0-armeabi-v7a.apk",
            "ruak-agent-0.1.0-arm64-v8a.apk",
            "ruak-agent-0.1.0-universal.apk",
        )
        val bestIdx = DeviceAbi.pickBestApkIndex(assets, supportedAbis = listOf("arm64-v8a", "armeabi-v7a"))
        assertEquals(1, bestIdx)

        val x86Assets = listOf(
            "ruak-agent-0.1.0-x86_64.apk",
            "ruak-agent-0.1.0-universal.apk",
        )
        assertFalse(DeviceAbi.isApkCompatible(x86Assets[0], supportedAbis = listOf("x86")))
        assertEquals(1, DeviceAbi.pickBestApkIndex(x86Assets, supportedAbis = listOf("x86")))
        assertNull(DeviceAbi.pickBestApkIndex(listOf("notes.txt"), supportedAbis = listOf("armeabi-v7a")))
    }

    @Test
    fun `version compares ci build suffixes above bare core and prereleases`() {
        assertTrue(Version("0.1.0-alpha.1") < Version("0.1.0"))
        assertTrue(Version("0.1.0-rc.1") < Version("0.1.0"))
        assertTrue(Version("0.1.0") < Version("0.1.0-build.1"))
        assertTrue(Version("0.1.0-rc.1") < Version("0.1.0-build.1"))
        assertTrue(Version("0.1.0-build.1") < Version("0.1.0-build.2"))
        assertTrue(Version("0.1.0-build.2") < Version("0.1.0-build.10"))
        assertTrue(Version("0.1.0-build.10") < Version("0.1.1"))
        assertTrue(Version("0.1.0-build.draft") < Version("0.1.0"))
    }

    @Test
    fun `unicode61 fallback query quotes terms and escapes double quotes`() {
        assertNull(buildUnicode61MatchQuery("   "))
        assertEquals("\"hello\"* AND \"\"\"world\"\"\"* AND \"test\"*", buildUnicode61MatchQuery("hello \"world\" test"))
    }

    @Test
    fun `codespace private web terminal url requires available state`() {
        val available = CodespaceInfo(
            id = 1L,
            name = "my-cs-123",
            displayName = "My CS",
            state = "Available",
            repositoryFullName = "aftabkhanldh/My-Ai-Agent",
            branch = "master",
            machineName = "basicLinux32gb",
            machineDisplayName = "2-core",
            webUrl = "https://my-cs-123.github.dev",
            createdAt = "",
            lastUsedAt = "",
        )
        assertEquals("https://my-cs-123-7681.app.github.dev", available.privateWebTerminalUrl())
        assertEquals("https://my-cs-123-8080.app.github.dev", available.privateWebTerminalUrl(8080))
        assertNull(available.copy(state = "Shutdown").privateWebTerminalUrl())
        assertNull(available.copy(state = "Starting").privateWebTerminalUrl())
        assertNull(available.copy(name = " ").privateWebTerminalUrl())
    }
}
