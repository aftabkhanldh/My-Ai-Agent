package me.rerere.rikkahub.ui.pages.antigravity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BrowserModelsTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `resolveBrowserInput handles urls domains localhost queries and blocks dangerous schemes`() {
        assertEquals(ANTIGRAVITY_HOME_URL, BrowserHelpers.resolveBrowserInput("  "))
        assertEquals("https://github.com/aftabkhanldh", BrowserHelpers.resolveBrowserInput("https://github.com/aftabkhanldh"))
        assertEquals("https://github.com", BrowserHelpers.resolveBrowserInput("github.com"))
        assertEquals("http://localhost:3000/test", BrowserHelpers.resolveBrowserInput("localhost:3000/test"))
        assertTrue(BrowserHelpers.resolveBrowserInput("godot 4 gdscript").startsWith("https://www.google.com/search?q=godot"))

        // Dangerous schemes downgraded to Google search instead of navigating
        assertTrue(BrowserHelpers.resolveBrowserInput("javascript:alert(1)").startsWith("https://www.google.com/search?q="))
        assertTrue(BrowserHelpers.resolveBrowserInput("file:///etc/passwd").startsWith("https://www.google.com/search?q="))
        assertFalse(BrowserHelpers.isAllowedWebScheme("javascript:alert(1)"))
        assertFalse(BrowserHelpers.isAllowedWebScheme("file:///sdcard/a.html"))
        assertTrue(BrowserHelpers.isAllowedWebScheme("https://antigravity.google"))
    }

    @Test
    fun `isGoogleSignInUrl detects oauth hosts cleanly`() {
        assertTrue(BrowserHelpers.isGoogleSignInUrl("https://accounts.google.com/v3/signin/identifier"))
        assertTrue(BrowserHelpers.isGoogleSignInUrl("https://example.com/o/oauth2/auth"))
        assertFalse(BrowserHelpers.isGoogleSignInUrl("https://antigravity.google/"))
    }

    @Test
    fun `desktop user agent keeps real chromium version without spoofing browser`() {
        val androidUa = "Mozilla/5.0 (Linux; Android 11; M2006C3LI) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
        assertEquals(androidUa, BrowserHelpers.computeUserAgent(androidUa, desktopSite = false))
        val desktopUa = BrowserHelpers.computeUserAgent(androidUa, desktopSite = true)
        assertFalse(desktopUa.contains("Mobile"))
        assertTrue(desktopUa.contains("Chrome/120.0.0.0"))
    }

    @Test
    fun `browser history store persists bounded entries deduplicates and clears`() {
        val file = tempFolder.newFile("history.json")
        val store = BrowserHistoryStore(file)
        for (i in 1..60) {
            store.record("https://example.com/$i", "Page $i", visitedAtEpochMs = i.toLong())
        }
        assertEquals(MAX_BROWSER_HISTORY, store.list().size)
        assertEquals("https://example.com/60", store.list().first().url)

        store.record("https://example.com/15", "Page 15 Updated", visitedAtEpochMs = 999L)
        assertEquals("https://example.com/15", store.list().first().url)
        assertEquals(MAX_BROWSER_HISTORY, store.list().size)

        // Reloads from disk
        val reloaded = BrowserHistoryStore(file)
        assertEquals("Page 15 Updated", reloaded.list().first().title)

        // Ignores file:// entries
        reloaded.record("file:///secret.txt", "Bad")
        assertFalse(reloaded.list().any { it.url.startsWith("file:") })

        reloaded.clear()
        assertTrue(reloaded.list().isEmpty())
    }
}
