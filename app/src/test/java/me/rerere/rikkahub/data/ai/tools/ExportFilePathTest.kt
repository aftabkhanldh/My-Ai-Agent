package me.rerere.rikkahub.data.ai.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExportFilePathTest {
    @Test
    fun `file name drops directories and leading dots`() {
        assertEquals("a.txt", safeExportName("../../a.txt"))
        assertEquals("env", safeExportName(".env"))
    }

    @Test
    fun `zip path rejects traversal`() {
        assertNull(safeZipPath("../evil"))
        assertEquals("src/Main.kt", safeZipPath("/src/./Main.kt"))
    }
}
