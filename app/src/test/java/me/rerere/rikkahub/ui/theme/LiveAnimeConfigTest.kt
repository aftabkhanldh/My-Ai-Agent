package me.rerere.rikkahub.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import me.rerere.rikkahub.data.datastore.DisplaySetting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveAnimeConfigTest {

    @Test
    fun `live anime engine defaults to OFF so existing UI is unchanged`() {
        val display = DisplaySetting()
        assertFalse(display.liveAnimeEnabled)
        assertEquals("matrix", display.liveAnimeStyle)
        assertEquals("medium", display.liveAnimeQuality)
        assertTrue(display.liveAnimeAnimatedBorder)
    }

    @Test
    fun `low and medium quality cap frame rate at 30 FPS or lower`() {
        assertTrue(LiveAnimePolicy.frameIntervalMs(LiveAnimeQuality.LOW) >= 33L)
        assertTrue(LiveAnimePolicy.frameIntervalMs(LiveAnimeQuality.MEDIUM) >= 33L)
        assertEquals(16L, LiveAnimePolicy.frameIntervalMs(LiveAnimeQuality.HIGH))
        assertTrue(LiveAnimeQuality.LOW.columnCount < LiveAnimeQuality.MEDIUM.columnCount)
        assertTrue(LiveAnimeQuality.MEDIUM.columnCount < LiveAnimeQuality.HIGH.columnCount)
        assertTrue(LiveAnimeQuality.LOW.particleCount < LiveAnimeQuality.MEDIUM.particleCount)
        assertTrue(LiveAnimeQuality.MEDIUM.particleCount < LiveAnimeQuality.HIGH.particleCount)
    }

    @Test
    fun `animation pauses when off backgrounded battery saver or reduced motion`() {
        assertTrue(
            LiveAnimePolicy.shouldAnimate(
                enabled = true,
                isResumed = true,
                isPowerSaveMode = false,
                animatorDurationScale = 1f,
            )
        )
        assertFalse(LiveAnimePolicy.shouldAnimate(false, true, false, 1f))
        assertFalse(LiveAnimePolicy.shouldAnimate(true, false, false, 1f))
        assertFalse(LiveAnimePolicy.shouldAnimate(true, true, true, 1f))
        assertFalse(LiveAnimePolicy.shouldAnimate(true, true, false, 0f))
    }

    @Test
    fun `style and quality keys parse safely with defaults`() {
        assertEquals(LiveAnimeStyle.PARTICLES, LiveAnimeStyle.fromKey("particles"))
        assertEquals(LiveAnimeStyle.GRID, LiveAnimeStyle.fromKey("GRID"))
        assertEquals(LiveAnimeStyle.MATRIX, LiveAnimeStyle.fromKey("unknown"))

        assertEquals(LiveAnimeQuality.LOW, LiveAnimeQuality.fromKey("low"))
        assertEquals(LiveAnimeQuality.HIGH, LiveAnimeQuality.fromKey("high"))
        assertEquals(LiveAnimeQuality.MEDIUM, LiveAnimeQuality.fromKey("invalid"))
    }

    @Test
    fun `neon palette layers distinct neon primary on dark and light schemes`() {
        val baseDark = darkColorScheme()
        val neonDark = LiveAnimePolicy.neonColorScheme(baseDark, dark = true)
        assertNotEquals(baseDark.primary, neonDark.primary)

        val baseLight = lightColorScheme()
        val neonLight = LiveAnimePolicy.neonColorScheme(baseLight, dark = false)
        assertNotEquals(baseLight.primary, neonLight.primary)
    }
}
