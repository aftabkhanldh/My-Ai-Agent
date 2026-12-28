package me.rerere.rikkahub.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceHelpersTest {

    @Test
    fun `stripForSpeech removes fenced code blocks inline code diffs and urls while keeping prose`() {
        val raw = """
            Fix ready hai! Check [PR #11](https://github.com/aftabkhanldh/My-Ai-Agent/pull/11) and `RouteActivity.kt`.
            ```kotlin
            fun secret() = "do_not_read_me"
            ```
            diff --git a/App.kt b/App.kt
            --- a/App.kt
            +++ b/App.kt
            @@ -1,2 +1,2 @@
            -oldLine()
            +newLine()
            
            More details at https://example.com/logs now.
        """.trimIndent()

        val spoken = SpeechTextSanitizer.stripForSpeech(raw)

        assertTrue(spoken.contains("Fix ready hai!"))
        assertTrue(spoken.contains("PR #11"))
        assertTrue(spoken.contains("More details at"))
        assertFalse(spoken.contains("do_not_read_me"))
        assertFalse(spoken.contains("RouteActivity.kt"))
        assertFalse(spoken.contains("oldLine"))
        assertFalse(spoken.contains("newLine"))
        assertFalse(spoken.contains("https://"))
        assertFalse(spoken.contains("diff --git"))
    }

    @Test
    fun `voice command parser recognizes status stop and resume in Hinglish and English`() {
        assertEquals(VoiceCommand.Status, VoiceCommandParser.parse("status batao"))
        assertEquals(VoiceCommand.Status, VoiceCommandParser.parse("Kahan tak pahuncha?"))
        assertEquals(VoiceCommand.Stop, VoiceCommandParser.parse("roko"))
        assertEquals(VoiceCommand.Stop, VoiceCommandParser.parse("stop!"))
        assertEquals(VoiceCommand.Resume, VoiceCommandParser.parse("resume karo"))
        assertEquals(VoiceCommand.Resume, VoiceCommandParser.parse("phir se shuru"))
        assertEquals(VoiceCommand.None, VoiceCommandParser.parse("write a kotlin unit test for the parser"))
    }

    @Test
    fun `voice commands NEVER approve merge or confirm protected actions`() {
        val forbidden = listOf(
            "approve",
            "approve karo",
            "merge",
            "merge karo",
            "yes",
            "ha",
            "haan",
            "ok confirm",
            "allow",
            "delete branch",
            "force push",
            "release publish",
            "yes stop",
            "ok resume",
        )
        for (phrase in forbidden) {
            assertEquals("Expected None for '$phrase'", VoiceCommand.None, VoiceCommandParser.parse(phrase))
        }
    }

    @Test
    fun `locale selector prioritizes Indian English then Hindi India`() {
        assertEquals("en-IN", VoiceLocaleSelector.pickBestTag(setOf("en-US", "hi-IN", "en-IN")))
        assertEquals("hi-IN", VoiceLocaleSelector.pickBestTag(setOf("en-US", "hi-IN"), preferredTag = "hi-IN"))
        assertEquals("en-US", VoiceLocaleSelector.pickBestTag(setOf("fr-FR", "en-US")))
        assertNull(VoiceLocaleSelector.pickBestTag(emptySet()))
        assertTrue(VoiceLocaleSelector.hasIndianVoice(setOf("hi_IN")))
        assertFalse(VoiceLocaleSelector.hasIndianVoice(setOf("en-US", "ja-JP")))
    }
}
