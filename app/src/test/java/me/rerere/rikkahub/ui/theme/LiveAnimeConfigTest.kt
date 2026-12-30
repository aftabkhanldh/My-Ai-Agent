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
    fun `all qualities cap frame rate at 30 FPS or lower`() {
        for (q in LiveAnimeQuality.entries) {
            assertTrue("Expected >= 33ms for $q", LiveAnimePolicy.frameIntervalMs(q) >= 33L)
        }
        assertTrue(LiveAnimeQuality.LOW.columnCount < LiveAnimeQuality.MEDIUM.columnCount)
        assertTrue(LiveAnimeQuality.MEDIUM.columnCount < LiveAnimeQuality.HIGH.columnCount)
        assertTrue(LiveAnimeQuality.LOW.particleCount < LiveAnimeQuality.MEDIUM.particleCount)
        assertTrue(LiveAnimeQuality.MEDIUM.particleCount < LiveAnimeQuality.HIGH.particleCount)
    }

    @Test
    fun `pauseReason reports exact state for off background battery saver and reduced motion`() {
        assertEquals(LiveAnimePauseReason.ACTIVE, LiveAnimePolicy.pauseReason(true, true, false, 1f))
        assertEquals(LiveAnimePauseReason.OFF, LiveAnimePolicy.pauseReason(false, true, false, 1f))
        assertEquals(LiveAnimePauseReason.BACKGROUND, LiveAnimePolicy.pauseReason(true, false, false, 1f))
        assertEquals(LiveAnimePauseReason.BATTERY_SAVER, LiveAnimePolicy.pauseReason(true, true, true, 1f))
        assertEquals(LiveAnimePauseReason.REDUCED_MOTION, LiveAnimePolicy.pauseReason(true, true, false, 0f))

        assertTrue(LiveAnimePolicy.shouldAnimate(true, true, false, 1f))
        assertFalse(LiveAnimePolicy.shouldAnimate(true, true, true, 1f))
    }

    @Test
    fun `each mode uses its own distinct palette and surface containers stay 100 percent opaque`() {
        val baseDark = darkColorScheme()
        val matrix = LiveAnimePolicy.neonColorScheme(baseDark, dark = true, style = LiveAnimeStyle.MATRIX)
        val particles = LiveAnimePolicy.neonColorScheme(baseDark, dark = true, style = LiveAnimeStyle.PARTICLES)
        val grid = LiveAnimePolicy.neonColorScheme(baseDark, dark = true, style = LiveAnimeStyle.GRID)

        assertNotEquals(matrix.primary, particles.primary)
        assertNotEquals(particles.primary, grid.primary)
        assertNotEquals(matrix.primary, grid.primary)
        assertNotEquals(matrix.background, particles.background)
        assertNotEquals(particles.background, grid.background)

        // Drawer, bottom sheet, dialog, and menu surfaces MUST stay fully opaque to prevent bleed-through.
        for (scheme in listOf(matrix, particles, grid)) {
            assertEquals(1f, scheme.background.alpha, 0.001f)
            assertEquals(1f, scheme.surface.alpha, 0.001f)
            assertEquals(1f, scheme.surfaceContainerLowest.alpha, 0.001f)
            assertEquals(1f, scheme.surfaceContainerLow.alpha, 0.001f)
            assertEquals(1f, scheme.surfaceContainer.alpha, 0.001f)
            assertEquals(1f, scheme.surfaceContainerHigh.alpha, 0.001f)
            assertEquals(1f, scheme.surfaceContainerHighest.alpha, 0.001f)
        }

        val lightMatrix = LiveAnimePolicy.neonColorScheme(lightColorScheme(), dark = false, style = LiveAnimeStyle.MATRIX)
        assertEquals(1f, lightMatrix.surfaceContainerLow.alpha, 0.001f)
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
}
