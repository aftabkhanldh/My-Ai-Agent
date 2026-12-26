package me.rerere.ai.provider.providers.bedrock

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/**
 * Decodes AWS binary Event Stream frames returned by Bedrock ConverseStream (`application/vnd.amazon.eventstream`).
 *
 * Frame layout:
 * - totalLength (4B uint32 BE)
 * - headersLength (4B uint32 BE)
 * - preludeCRC (4B uint32 BE over first 8 bytes)
 * - headers (headersLength bytes)
 * - payload (totalLength - headersLength - 16 bytes)
 * - messageCRC (4B uint32 BE over entire frame except final 4 bytes)
 */
internal object AwsEventStreamDecoder {
    private const val PRELUDE_BYTES = 12
    private const val TRAILER_BYTES = 4
    private const val MIN_MESSAGE_BYTES = PRELUDE_BYTES + TRAILER_BYTES
    private const val MAX_MESSAGE_BYTES = 16 * 1024 * 1024 // 16 MB safety limit

    data class EventFrame(
        val headers: Map<String, String>,
        val payload: ByteArray,
    ) {
        val messageType: String? get() = headers[":message-type"]
        val eventType: String? get() = headers[":event-type"]
        val exceptionType: String? get() = headers[":exception-type"]
        val errorCode: String? get() = headers[":error-code"]
        fun payloadText(): String = payload.toString(Charsets.UTF_8)
    }

    fun readFrames(input: InputStream, onFrame: (EventFrame) -> Unit) {
        val prelude = ByteArray(PRELUDE_BYTES)
        while (true) {
            val read = readFullyOrEof(input, prelude)
            if (!read) return

            val buf = ByteBuffer.wrap(prelude).order(ByteOrder.BIG_ENDIAN)
            val totalLength = buf.int.toLong() and 0xFFFFFFFFL
            val headersLength = buf.int.toLong() and 0xFFFFFFFFL
            val expectedPreludeCrc = buf.int.toLong() and 0xFFFFFFFFL

            require(totalLength in MIN_MESSAGE_BYTES..MAX_MESSAGE_BYTES) {
                "Invalid AWS event stream frame length: $totalLength"
            }
            require(headersLength <= totalLength - MIN_MESSAGE_BYTES) {
                "Invalid AWS event stream headers length: $headersLength"
            }

            val actualPreludeCrc = crc32(prelude, 0, 8)
            require(actualPreludeCrc == expectedPreludeCrc) {
                "AWS event stream prelude CRC mismatch"
            }

            val remaining = (totalLength - PRELUDE_BYTES).toInt()
            val bodyAndTrailer = ByteArray(remaining)
            readFullyStrict(input, bodyAndTrailer)

            val expectedMessageCrc =
                ByteBuffer.wrap(bodyAndTrailer, remaining - TRAILER_BYTES, TRAILER_BYTES)
                    .order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFFFFFFL
            val crc = CRC32()
            crc.update(prelude, 0, PRELUDE_BYTES)
            crc.update(bodyAndTrailer, 0, remaining - TRAILER_BYTES)
            require(crc.value == expectedMessageCrc) {
                "AWS event stream message CRC mismatch"
            }

            val hLen = headersLength.toInt()
            val headers = parseHeaders(bodyAndTrailer, 0, hLen)
            val payloadLength = remaining - hLen - TRAILER_BYTES
            val payload = bodyAndTrailer.copyOfRange(hLen, hLen + payloadLength)
            onFrame(EventFrame(headers, payload))
        }
    }

    /** Encodes a frame (used by unit tests to verify CRC and split-chunk framing). */
    internal fun encodeFrame(headers: Map<String, String>, payload: ByteArray): ByteArray {
        val headersOut = ByteArrayOutputStream()
        headers.forEach { (name, value) ->
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            val valBytes = value.toByteArray(Charsets.UTF_8)
            headersOut.write(nameBytes.size)
            headersOut.write(nameBytes)
            headersOut.write(7) // type = string
            headersOut.write((valBytes.size ushr 8) and 0xFF)
            headersOut.write(valBytes.size and 0xFF)
            headersOut.write(valBytes)
        }
        val headerBytes = headersOut.toByteArray()
        val totalLength = PRELUDE_BYTES + headerBytes.size + payload.size + TRAILER_BYTES
        val out = ByteBuffer.allocate(totalLength).order(ByteOrder.BIG_ENDIAN)
        out.putInt(totalLength)
        out.putInt(headerBytes.size)
        val preludeBytes = out.array()
        out.putInt(crc32(preludeBytes, 0, 8).toInt())
        out.put(headerBytes)
        out.put(payload)
        val messageCrc = crc32(out.array(), 0, totalLength - TRAILER_BYTES)
        out.putInt(messageCrc.toInt())
        return out.array()
    }

    private fun parseHeaders(data: ByteArray, offset: Int, length: Int): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        var pos = offset
        val end = offset + length
        while (pos < end) {
            val nameLen = data[pos++].toInt() and 0xFF
            require(pos + nameLen <= end) { "Truncated event stream header name" }
            val name = data.copyOfRange(pos, pos + nameLen).toString(Charsets.UTF_8)
            pos += nameLen
            require(pos < end) { "Truncated event stream header type" }
            val type = data[pos++].toInt() and 0xFF
            when (type) {
                0, 1 -> headers[name] = (type == 0).toString() // bool true/false
                2 -> pos += 1 // byte
                3 -> pos += 2 // short
                4 -> pos += 4 // int
                5, 8 -> pos += 8 // long / timestamp
                6 -> { // byte array
                    val len = readUInt16(data, pos)
                    pos += 2 + len
                }
                7 -> { // string
                    val len = readUInt16(data, pos)
                    pos += 2
                    require(pos + len <= end) { "Truncated event stream header string" }
                    headers[name] = data.copyOfRange(pos, pos + len).toString(Charsets.UTF_8)
                    pos += len
                }
                9 -> pos += 16 // UUID
                else -> error("Unknown AWS event stream header type: $type")
            }
        }
        return headers
    }

    private fun readUInt16(data: ByteArray, pos: Int): Int {
        require(pos + 2 <= data.size) { "Truncated uint16 header length" }
        return ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
    }

    private fun readFullyOrEof(input: InputStream, target: ByteArray): Boolean {
        var offset = 0
        while (offset < target.size) {
            val read = input.read(target, offset, target.size - offset)
            if (read == -1) {
                if (offset == 0) return false
                throw EOFException("Unexpected end of AWS event stream after $offset bytes")
            }
            offset += read
        }
        return true
    }

    private fun readFullyStrict(input: InputStream, target: ByteArray) {
        if (!readFullyOrEof(input, target)) {
            throw EOFException("Unexpected end of AWS event stream")
        }
    }

    private fun crc32(bytes: ByteArray, offset: Int, length: Int): Long {
        val crc = CRC32()
        crc.update(bytes, offset, length)
        return crc.value
    }
}
