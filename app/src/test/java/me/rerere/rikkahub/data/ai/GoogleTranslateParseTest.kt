package me.rerere.rikkahub.data.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class GoogleTranslateParseTest {
    @Test
    fun `joins translated segments`() {
        val body = """[[["नमस्ते। ","Hello. "],["आप कैसे हैं?","How are you?"]],null,"en"]"""
        assertEquals("नमस्ते। आप कैसे हैं?", parseGoogleTranslation(body))
    }
}
