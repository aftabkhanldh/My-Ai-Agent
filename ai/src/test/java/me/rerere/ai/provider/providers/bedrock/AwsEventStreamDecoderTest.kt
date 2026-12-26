package me.rerere.ai.provider.providers.bedrock

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.FilterInputStream

class AwsEventStreamDecoderTest {
    @Test
    fun `decodes multiple event frames across single byte reads`() {
        val frame1 = AwsEventStreamDecoder.encodeFrame(
            headers = mapOf(":message-type" to "event", ":event-type" to "contentBlockDelta"),
            payload = """{"contentBlockIndex":0,"delta":{"text":"Hello "}}""".toByteArray(Charsets.UTF_8),
        )
        val frame2 = AwsEventStreamDecoder.encodeFrame(
            headers = mapOf(":message-type" to "event", ":event-type" to "metadata"),
            payload = """{"usage":{"inputTokens":12,"outputTokens":5}}""".toByteArray(Charsets.UTF_8),
        )
        val combined = frame1 + frame2
        // Force 1-byte chunk reads to verify streaming boundary handling
        val tinyStream = object : FilterInputStream(ByteArrayInputStream(combined)) {
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                super.read(b, off, minOf(len, 1))
        }

        val frames = mutableListOf<AwsEventStreamDecoder.EventFrame>()
        AwsEventStreamDecoder.readFrames(tinyStream) { frames += it }

        assertEquals(2, frames.size)
        assertEquals("contentBlockDelta", frames[0].eventType)
        assertEquals("metadata", frames[1].eventType)
        assertEquals("""{"contentBlockIndex":0,"delta":{"text":"Hello "}}""", frames[0].payloadText())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects corrupted frame CRC`() {
        val frame = AwsEventStreamDecoder.encodeFrame(
            headers = mapOf(":message-type" to "event", ":event-type" to "messageStop"),
            payload = """{"stopReason":"end_turn"}""".toByteArray(Charsets.UTF_8),
        )
        frame[frame.lastIndex] = (frame[frame.lastIndex].toInt() xor 0xFF).toByte()
        AwsEventStreamDecoder.readFrames(ByteArrayInputStream(frame)) {}
    }
}
