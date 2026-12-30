package me.rerere.rikkahub.data.files

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import java.util.zip.ZipInputStream

object UniversalFileReader {
    private const val TAG = "UniversalFileReader"

    private val TEXT_EXTENSIONS = setOf(
        "txt", "md", "json", "csv", "xml", "log",
        "kt", "kts", "java", "py", "js", "ts",
        "gradle", "yml", "yaml", "toml", "sh",
        "html", "css", "sql", "properties", "ini",
        "c", "cpp", "h"
    )

    private const val MAX_PDF_BYTES = 12_000_000L
    private const val MAX_PDF_STREAM_BYTES = 5_000_000L
    private const val MAX_ZIP_ENTRIES = 200
    private const val MAX_ZIP_ENTRY_BYTES = 2_000_000L
    private const val MAX_ZIP_TOTAL_BYTES = 20_000_000L
    private const val MAX_ZIP_PREVIEW_CHARS = 2000

    data class FileReadResult(
        val fileName: String,
        val format: String,
        val content: String,
        val truncated: Boolean,
        val pageCount: Int? = null,
        val warning: String? = null
    )

    suspend fun readForAgent(
        context: Context,
        uri: Uri,
        fileName: String,
        maxChars: Int = 32_000
    ): FileReadResult = withContext(Dispatchers.IO) {
        val ext = fileName.substringAfterLast('.', "").lowercase().trim()
        val format = if (ext.isEmpty()) "unknown" else ext
        val safeMax = maxChars.coerceAtLeast(1)
        when {
            ext in TEXT_EXTENSIONS -> readTextFile(context, uri, fileName, format, safeMax)
            ext == "docx" -> readDocxFile(context, uri, fileName, format, safeMax)
            ext == "zip" -> readZipFile(context, uri, fileName, format, safeMax)
            ext == "pdf" -> readPdfFile(context, uri, fileName, format, safeMax)
            else -> FileReadResult(
                fileName = fileName,
                format = format,
                content = "",
                truncated = false,
                warning = "Unsupported file type '.$format'. Supported: text/code, docx, zip, pdf."
            )
        }
    }

    private fun readTextFile(
        context: Context,
        uri: Uri,
        fileName: String,
        format: String,
        maxChars: Int
    ): FileReadResult {
        return try {
            val input = context.contentResolver.openInputStream(uri)
                ?: return FileReadResult(fileName, format, "", false, warning = "Could not open input stream for $fileName")
            input.use { raw ->
                BufferedReader(InputStreamReader(BufferedInputStream(raw), Charsets.UTF_8)).use { reader ->
                    val sb = StringBuilder(minOf(maxChars, 8192))
                    val buf = CharArray(8192)
                    var truncated = false
                    while (true) {
                        val n = reader.read(buf)
                        if (n == -1) break
                        if (sb.length + n <= maxChars) {
                            sb.append(buf, 0, n)
                        } else {
                            val remaining = maxChars - sb.length
                            if (remaining > 0) sb.append(buf, 0, remaining)
                            truncated = true
                            break
                        }
                    }
                    var content = sb.toString()
                    if (content.startsWith("\uFEFF")) content = content.substring(1)
                    FileReadResult(fileName, format, content, truncated)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "readTextFile failed for $fileName", e)
            FileReadResult(fileName, format, "", false, warning = "Failed to read text file: ${e.message}")
        }
    }

    private fun readDocxFile(
        context: Context,
        uri: Uri,
        fileName: String,
        format: String,
        maxChars: Int
    ): FileReadResult {
        return try {
            val input = context.contentResolver.openInputStream(uri)
                ?: return FileReadResult(fileName, format, "", false, warning = "Could not open input stream for $fileName")
            input.use { raw ->
                ZipInputStream(BufferedInputStream(raw)).use { zis ->
                    var entry = zis.nextEntry
                    var found = false
                    var truncated = false
                    val output = StringBuilder()
                    while (entry != null) {
                        if (entry.name == "word/document.xml") {
                            found = true
                            val (text, trunc) = parseDocxDocumentXml(zis, maxChars)
                            output.append(text)
                            truncated = trunc
                            break
                        }
                        entry = zis.nextEntry
                    }
                    if (!found) {
                        return FileReadResult(fileName, format, "", false, warning = "word/document.xml not found in docx archive.")
                    }
                    FileReadResult(fileName, format, output.toString().trim(), truncated)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "readDocxFile failed for $fileName", e)
            FileReadResult(fileName, format, "", false, warning = "Failed to read docx: ${e.message}")
        }
    }

    private fun parseDocxDocumentXml(input: InputStream, maxChars: Int): Pair<String, Boolean> {
        val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }
        val parser = factory.newPullParser()
        parser.setInput(input, "UTF-8")
        val output = StringBuilder()
        var truncated = false
        fun appendOutput(s: String) {
            if (truncated) return
            if (output.length + s.length <= maxChars) {
                output.append(s)
            } else {
                val remaining = maxChars - output.length
                if (remaining > 0) output.append(s.take(remaining))
                truncated = true
            }
        }
        var currentParagraph = StringBuilder()
        var currentCell = StringBuilder()
        var currentRow = mutableListOf<String>()
        var inCell = false
        var instrDepth = 0
        var event = parser.next()
        while (event != XmlPullParser.END_DOCUMENT && !truncated) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val name = parser.name.substringAfterLast(':')
                    when (name) {
                        "instrText" -> instrDepth++
                        "p" -> {
                            if (!inCell) currentParagraph = StringBuilder()
                            else if (currentCell.isNotEmpty()) currentCell.append(' ')
                        }
                        "tc" -> {
                            inCell = true
                            currentCell = StringBuilder()
                        }
                        "tr" -> currentRow = mutableListOf()
                        "tab" -> if (inCell) currentCell.append('\t') else currentParagraph.append('\t')
                        "br" -> if (inCell) currentCell.append('\n') else currentParagraph.append('\n')
                    }
                }
                XmlPullParser.TEXT -> {
                    if (instrDepth == 0) {
                        val text = parser.text
                        if (text.isNotEmpty()) {
                            if (inCell) currentCell.append(text) else currentParagraph.append(text)
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val name = parser.name.substringAfterLast(':')
                    when (name) {
                        "instrText" -> if (instrDepth > 0) instrDepth--
                        "p" -> {
                            if (!inCell) {
                                appendOutput(currentParagraph.toString() + "\n")
                                currentParagraph = StringBuilder()
                            }
                        }
                        "tc" -> {
                            currentRow.add(currentCell.toString().trim())
                            inCell = false
                        }
                        "tr" -> appendOutput(currentRow.joinToString(" | ") + "\n")
                    }
                }
            }
            event = parser.next()
        }
        return Pair(output.toString(), truncated)
    }

    private fun readZipFile(
        context: Context,
        uri: Uri,
        fileName: String,
        format: String,
        maxChars: Int
    ): FileReadResult {
        return try {
            val input = context.contentResolver.openInputStream(uri)
                ?: return FileReadResult(fileName, format, "", false, warning = "Could not open input stream for $fileName")
            input.use { raw ->
                ZipInputStream(BufferedInputStream(raw)).use { zis ->
                    val output = StringBuilder()
                    var truncated = false
                    fun appendOutput(s: String) {
                        if (truncated) return
                        if (output.length + s.length <= maxChars) {
                            output.append(s)
                        } else {
                            val remaining = maxChars - output.length
                            if (remaining > 0) output.append(s.take(remaining))
                            truncated = true
                        }
                    }
                    var entryCount = 0
                    var rejected = 0
                    var oversized = 0
                    var binaryEntries = 0
                    var totalBytes = 0L
                    var entry = zis.nextEntry
                    while (entry != null) {
                        entryCount++
                        if (entryCount > MAX_ZIP_ENTRIES) {
                            appendOutput("... (entry limit $MAX_ZIP_ENTRIES reached)\n")
                            truncated = true
                            break
                        }
                        val name = entry.name
                        if (isZipSlip(name)) {
                            rejected++
                            appendOutput("REJECTED (zip-slip): $name\n")
                            zis.closeEntry()
                            entry = zis.nextEntry
                            continue
                        }
                        if (name.endsWith("/")) {
                            appendOutput("DIR  $name\n")
                            entry = zis.nextEntry
                            continue
                        }
                        val isText = isTextExtension(name.substringAfterLast('.', "").lowercase())
                        if (!isText) {
                            binaryEntries++
                            var binarySize = 0L
                            var totalExceeded = false
                            val binaryBuffer = ByteArray(8192)
                            // Binary assets are metadata-only for the agent: never retain their bytes.
                            while (true) {
                                val n = zis.read(binaryBuffer)
                                if (n == -1) break
                                binarySize += n
                                totalBytes += n
                                if (totalBytes > MAX_ZIP_TOTAL_BYTES) {
                                    totalExceeded = true
                                    break
                                }
                            }
                            if (totalExceeded) {
                                appendOutput("ABORTED: total uncompressed size exceeds $MAX_ZIP_TOTAL_BYTES bytes\n")
                                truncated = true
                                break
                            }
                            val largeNote = if (binarySize > MAX_ZIP_ENTRY_BYTES) " (large; not buffered)" else ""
                            appendOutput("BINARY $name ($binarySize bytes$largeNote)\n")
                            entry = zis.nextEntry
                            continue
                        }
                        val entryBytes = ByteArrayOutputStream()
                        var entrySize = 0L
                        var exceededEntry = false
                        var exceededTotal = false
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = zis.read(buf)
                            if (n == -1) break
                            entrySize += n
                            totalBytes += n
                            if (entrySize > MAX_ZIP_ENTRY_BYTES) {
                                exceededEntry = true
                                break
                            }
                            if (totalBytes > MAX_ZIP_TOTAL_BYTES) {
                                exceededTotal = true
                                break
                            }
                            entryBytes.write(buf, 0, n)
                        }
                        if (exceededEntry) {
                            oversized++
                            appendOutput("OVERSIZED $name (${entrySize}+ bytes, limit $MAX_ZIP_ENTRY_BYTES)\n")
                            zis.closeEntry()
                            truncated = true
                            break
                        }
                        if (exceededTotal) {
                            appendOutput("ABORTED: total uncompressed size exceeds $MAX_ZIP_TOTAL_BYTES bytes\n")
                            truncated = true
                            break
                        }
                        val size = entrySize
                        // Only text/code entries reach buffering here; binary entries returned above.
                        val preview = String(entryBytes.toByteArray(), Charsets.UTF_8).take(MAX_ZIP_PREVIEW_CHARS)
                        appendOutput("FILE $name ($size bytes)\n--- preview ---\n$preview\n--- end ---\n")
                        if (truncated) break
                        entry = zis.nextEntry
                    }
                    appendOutput("Summary: $entryCount entries, $rejected rejected, $oversized oversized, $binaryEntries binary skipped.\n")
                    val warning = when {
                        rejected > 0 && oversized > 0 -> "Rejected $rejected zip-slip entries and $oversized oversized entries."
                        rejected > 0 -> "Rejected $rejected zip-slip entries."
                        oversized > 0 -> "Stopped at oversized entry to prevent zip bomb."
                        else -> null
                    }
                    FileReadResult(fileName, format, output.toString().trim(), truncated, warning = warning)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "readZipFile failed for $fileName", e)
            FileReadResult(fileName, format, "", false, warning = "Failed to read zip: ${e.message}")
        }
    }

    private fun isZipSlip(name: String): Boolean {
        if (name.startsWith("/") || name.startsWith("\\")) return true
        if (name.contains(":")) return true
        val parts = name.split('/', '\\')
        return parts.any { it == ".." }
    }

    private fun isTextExtension(ext: String): Boolean = ext in TEXT_EXTENSIONS

    private fun readPdfFile(
        context: Context,
        uri: Uri,
        fileName: String,
        format: String,
        maxChars: Int
    ): FileReadResult {
        var pageCount: Int? = null
        var truncated = false
        val warnings = mutableListOf<String>()
        return try {
            pageCount = getPageCountViaRenderer(context, uri)
            val input = context.contentResolver.openInputStream(uri)
                ?: return FileReadResult(fileName, format, "", false, pageCount = pageCount, warning = "Could not open input stream for $fileName")
            val pdfBytes: ByteArray = input.use { raw ->
                val baos = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0L
                var exceeded = false
                while (true) {
                    val n = raw.read(buf)
                    if (n == -1) break
                    total += n
                    if (total > MAX_PDF_BYTES) {
                        exceeded = true
                        break
                    }
                    baos.write(buf, 0, n)
                }
                if (exceeded) {
                    truncated = true
                    warnings.add("PDF larger than $MAX_PDF_BYTES bytes; only first part was parsed.")
                }
                baos.toByteArray()
            }
            if (pageCount == null) pageCount = countPagesFallback(pdfBytes)
            val rawText = String(pdfBytes, Charsets.ISO_8859_1)
            if (rawText.contains("/Encrypt")) {
                warnings.add("PDF appears encrypted; text extraction may be incomplete.")
            }
            val streams = extractPdfStreams(pdfBytes)
            if (streams.isEmpty()) warnings.add("No extractable streams found in PDF.")
            val cmap = parseToUnicodeMaps(streams)
            var content = extractTextFromPdfStreams(streams, cmap)
            if (content.length > maxChars) {
                content = content.substring(0, maxChars)
                truncated = true
            }
            content = content.trim().replace(Regex("\n{3,}"), "\n\n")
            if (content.isBlank() || content.length < 20) {
                warnings.add("PDF appears to be scanned/image-only or contains no extractable text (pages=${pageCount ?: "?"}). OCR is not available in this lightweight extractor.")
            }
            val warning = warnings.distinct().joinToString(" ").ifEmpty { null }
            FileReadResult(fileName, format, content, truncated, pageCount = pageCount, warning = warning)
        } catch (e: Exception) {
            Log.w(TAG, "readPdfFile failed for $fileName", e)
            FileReadResult(fileName, format, "", false, pageCount = pageCount, warning = "Failed to extract PDF text: ${e.message}")
        }
    }

    private fun getPageCountViaRenderer(context: Context, uri: Uri): Int? {
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        return try {
            pfd = context.contentResolver.openFileDescriptor(uri, "r")
            if (pfd == null) return null
            renderer = PdfRenderer(pfd)
            renderer.pageCount
        } catch (e: Exception) {
            Log.w(TAG, "PdfRenderer page count failed", e)
            null
        } finally {
            try {
                renderer?.close()
            } catch (_: Exception) {
            }
            try {
                pfd?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun countPagesFallback(pdfBytes: ByteArray): Int? {
        val text = String(pdfBytes, Charsets.ISO_8859_1)
        val pageRegex = Regex("/Type\\s*/Page(?!s)")
        val count = pageRegex.findAll(text).count()
        if (count > 0) return count
        val countRegex = Regex("/Count\\s+(\\d+)")
        val m = countRegex.find(text)
        val c = m?.groupValues?.getOrNull(1)?.toIntOrNull()
        return c?.takeIf { it > 0 }
    }

    private fun extractPdfStreams(pdfBytes: ByteArray): List<ByteArray> {
        val result = mutableListOf<ByteArray>()
        var index = 0
        val streamKeyword = "stream".toByteArray(Charsets.ISO_8859_1)
        val endStreamKeyword = "endstream".toByteArray(Charsets.ISO_8859_1)
        while (index < pdfBytes.size) {
            val streamPos = indexOf(pdfBytes, streamKeyword, index)
            if (streamPos == -1) break
            val dictStart = maxOf(0, streamPos - 2048)
            val dictText = String(pdfBytes, dictStart, streamPos - dictStart, Charsets.ISO_8859_1)
            val hasFlate = dictText.contains("/FlateDecode") || dictText.contains("/Fl")
            val hasFilter = dictText.contains("/Filter")
            var dataStart = streamPos + streamKeyword.size
            if (dataStart < pdfBytes.size && pdfBytes[dataStart] == '\r'.code.toByte()) {
                dataStart++
                if (dataStart < pdfBytes.size && pdfBytes[dataStart] == '\n'.code.toByte()) dataStart++
            } else if (dataStart < pdfBytes.size && pdfBytes[dataStart] == '\n'.code.toByte()) {
                dataStart++
            }
            val endPos = indexOf(pdfBytes, endStreamKeyword, dataStart)
            if (endPos == -1) break
            var dataEnd = endPos
            if (dataEnd > dataStart && pdfBytes[dataEnd - 1] == '\n'.code.toByte()) dataEnd--
            if (dataEnd > dataStart && pdfBytes[dataEnd - 1] == '\r'.code.toByte()) dataEnd--
            val raw = pdfBytes.copyOfRange(dataStart, dataEnd)
            if (hasFilter && !hasFlate) {
                // Unsupported filter (DCTDecode, LZWDecode, ASCII85Decode, etc.) - skip.
            } else if (hasFlate) {
                val decoded = decompressFlate(raw)
                if (decoded != null) result.add(decoded)
            } else {
                result.add(raw)
            }
            index = endPos + endStreamKeyword.size
        }
        return result
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray, fromIndex: Int): Int {
        if (needle.isEmpty() || fromIndex >= haystack.size) return -1
        outer@ for (i in fromIndex..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun decompressFlate(data: ByteArray): ByteArray? {
        return try {
            InflaterInputStream(ByteArrayInputStream(data), Inflater()).use { input ->
                val baos = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n == -1) break
                    total += n
                    if (total > MAX_PDF_STREAM_BYTES) return null
                    baos.write(buf, 0, n)
                }
                baos.toByteArray()
            }
        } catch (e: Exception) {
            Log.w(TAG, "FlateDecode failed", e)
            null
        }
    }

    private fun parseToUnicodeMaps(streams: List<ByteArray>): Map<Int, String> {
        val map = mutableMapOf<Int, String>()
        for (stream in streams) {
            val text = String(stream, Charsets.ISO_8859_1)
            if (!text.contains("begincmap") && !text.contains("beginbfchar") && !text.contains("beginbfrange")) continue
            val bfcharRegex = Regex("<([0-9A-Fa-f]+)>\\s*<([0-9A-Fa-f]+)>")
            val bfcharBlocks = Regex("beginbfchar(.*?)endbfchar", RegexOption.DOT_MATCHES_ALL).findAll(text)
            for (block in bfcharBlocks) {
                val inner = block.groupValues[1]
                bfcharRegex.findAll(inner).forEach { m ->
                    val codeHex = m.groupValues[1]
                    val uniHex = m.groupValues[2]
                    val code = codeHex.toIntOrNull(16) ?: return@forEach
                    map[code] = decodeUtf16BeHex(uniHex)
                }
            }
            val bfrangeBlocks = Regex("beginbfrange(.*?)endbfrange", RegexOption.DOT_MATCHES_ALL).findAll(text)
            for (block in bfrangeBlocks) {
                val inner = block.groupValues[1]
                val rangeRegex = Regex("<([0-9A-Fa-f]+)>\\s*<([0-9A-Fa-f]+)>\\s*<([0-9A-Fa-f]+)>")
                rangeRegex.findAll(inner).forEach { m ->
                    val start = m.groupValues[1].toIntOrNull(16) ?: return@forEach
                    val end = m.groupValues[2].toIntOrNull(16) ?: return@forEach
                    val dstStartHex = m.groupValues[3]
                    val dstStart = decodeUtf16BeHex(dstStartHex)
                    if (dstStart.isEmpty()) return@forEach
                    val base = dstStart[0].code
                    for (code in start..end) {
                        if (code - start > 0xFFFF) break
                        map[code] = (base + (code - start)).toChar().toString()
                    }
                }
                val arrayRegex = Regex("<([0-9A-Fa-f]+)>\\s*<([0-9A-Fa-f]+)>\\s*\\[([^\\]]*)\\]")
                arrayRegex.findAll(inner).forEach { m ->
                    val start = m.groupValues[1].toIntOrNull(16) ?: return@forEach
                    val arrayPart = m.groupValues[3]
                    val dstHexes = Regex("<([0-9A-Fa-f]+)>").findAll(arrayPart).map { it.groupValues[1] }.toList()
                    dstHexes.forEachIndexed { idx, hex ->
                        map[start + idx] = decodeUtf16BeHex(hex)
                    }
                }
            }
        }
        return map
    }

    private fun decodeUtf16BeHex(hex: String): String {
        val clean = hex.trim()
        if (clean.isEmpty()) return ""
        val padded = if (clean.length % 2 == 1) "0$clean" else clean
        val bytes = ByteArray(padded.length / 2)
        for (i in bytes.indices) {
            bytes[i] = padded.substring(i * 2, i * 2 + 2).toIntOrNull(16)?.toByte() ?: 0
        }
        return try {
            String(bytes, Charsets.UTF_16BE)
        } catch (e: Exception) {
            buildString {
                for (i in bytes.indices step 2) {
                    if (i + 1 < bytes.size) {
                        val code = ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
                        append(code.toChar())
                    }
                }
            }
        }
    }

    private fun extractTextFromPdfStreams(streams: List<ByteArray>, cmap: Map<Int, String>): String {
        val out = StringBuilder()
        for (stream in streams) {
            val text = String(stream, Charsets.ISO_8859_1)
            if (!text.contains("BT")) continue
            val pageText = extractTextFromContentStream(text, cmap)
            if (pageText.isNotBlank()) {
                out.append(pageText)
                if (!pageText.endsWith("\n")) out.append("\n")
            }
        }
        return out.toString()
    }

    private fun extractTextFromContentStream(content: String, cmap: Map<Int, String>): String {
        val out = StringBuilder()
        var inText = false
        var i = 0
        val operands = mutableListOf<Any>()
        fun clearOperands() {
            operands.clear()
        }
        while (i < content.length) {
            val c = content[i]
            when {
                c == '%' -> {
                    while (i < content.length && content[i] != '\n' && content[i] != '\r') i++
                }
                c.isWhitespace() -> i++
                c == '(' -> {
                    val (bytes, next) = parseLiteralString(content, i)
                    operands.add(bytes)
                    i = next
                }
                c == '<' -> {
                    if (i + 1 < content.length && content[i + 1] == '<') {
                        i += 2
                        while (i + 1 < content.length && !(content[i] == '>' && content[i + 1] == '>')) i++
                        i += 2
                    } else {
                        val (bytes, next) = parseHexString(content, i)
                        operands.add(bytes)
                        i = next
                    }
                }
                c == '[' -> {
                    val (array, next) = parseArray(content, i)
                    operands.add(array)
                    i = next
                }
                c == ']' -> i++
                c == '/' -> {
                    i++
                    while (i < content.length && !content[i].isWhitespace() && content[i] != '(' && content[i] != ')' && content[i] != '<' && content[i] != '>' && content[i] != '[' && content[i] != ']' && content[i] != '{' && content[i] != '}' && content[i] != '/' && content[i] != '%') i++
                }
                c.isDigit() || c == '-' || c == '+' || c == '.' -> {
                    val start = i
                    if (content[i] == '-' || content[i] == '+') i++
                    while (i < content.length && (content[i].isDigit() || content[i] == '.')) i++
                    val numStr = content.substring(start, i)
                    val num = numStr.toDoubleOrNull() ?: 0.0
                    operands.add(num)
                }
                c == '\'' || c == '"' -> {
                    val op = c.toString()
                    i++
                    if (inText) {
                        when (op) {
                            "'" -> {
                                out.append("\n")
                                val bytes = operands.filterIsInstance<ByteArray>().lastOrNull()
                                if (bytes != null) out.append(decodePdfBytes(bytes, cmap))
                            }
                            "\"" -> {
                                out.append("\n")
                                val bytes = operands.filterIsInstance<ByteArray>().lastOrNull()
                                if (bytes != null) out.append(decodePdfBytes(bytes, cmap))
                            }
                        }
                    }
                    clearOperands()
                }
                else -> {
                    val start = i
                    while (i < content.length && !content[i].isWhitespace() && content[i] != '(' && content[i] != ')' && content[i] != '<' && content[i] != '>' && content[i] != '[' && content[i] != ']' && content[i] != '/' && content[i] != '%') i++
                    val op = content.substring(start, i)
                    when (op) {
                        "BT" -> inText = true
                        "ET" -> {
                            inText = false
                            out.append("\n")
                        }
                        "Tj" -> {
                            if (inText) {
                                val bytes = operands.filterIsInstance<ByteArray>().lastOrNull()
                                if (bytes != null) out.append(decodePdfBytes(bytes, cmap))
                            }
                        }
                        "TJ" -> {
                            if (inText) {
                                val arr = operands.filterIsInstance<List<Any>>().lastOrNull()
                                if (arr != null) {
                                    for (el in arr) {
                                        when (el) {
                                            is ByteArray -> out.append(decodePdfBytes(el, cmap))
                                            is Number -> if (el.toDouble() < -200) out.append(' ')
                                        }
                                    }
                                }
                            }
                        }
                        "Td", "TD" -> {
                            if (inText) {
                                val nums = operands.filterIsInstance<Number>()
                                val ty = nums.lastOrNull()?.toDouble() ?: 0.0
                                if (ty != 0.0) out.append("\n") else out.append(' ')
                            }
                        }
                        "T*" -> if (inText) out.append("\n")
                        "Tm" -> if (inText) out.append("\n")
                    }
                    clearOperands()
                }
            }
        }
        return out.toString()
    }

    private fun parseLiteralString(s: String, start: Int): Pair<ByteArray, Int> {
        val bytes = mutableListOf<Byte>()
        var i = start + 1
        var depth = 1
        while (i < s.length && depth > 0) {
            val c = s[i]
            when (c) {
                '\\' -> {
                    if (i + 1 >= s.length) {
                        i++
                        break
                    }
                    val n = s[i + 1]
                    when (n) {
                        'n' -> {
                            bytes.add('\n'.code.toByte())
                            i += 2
                        }
                        'r' -> {
                            bytes.add('\r'.code.toByte())
                            i += 2
                        }
                        't' -> {
                            bytes.add('\t'.code.toByte())
                            i += 2
                        }
                        'b' -> {
                            bytes.add('\b'.code.toByte())
                            i += 2
                        }
                        'f' -> {
                            bytes.add(12.toByte())
                            i += 2
                        }
                        '(', ')', '\\' -> {
                            bytes.add(n.code.toByte())
                            i += 2
                        }
                        '\n' -> i += 2
                        '\r' -> {
                            i += 2
                            if (i < s.length && s[i] == '\n') i++
                        }
                        in '0'..'7' -> {
                            var oct = ""
                            var j = i + 1
                            while (j < s.length && j < i + 4 && s[j] in '0'..'7') {
                                oct += s[j]
                                j++
                            }
                            val v = oct.toIntOrNull(8) ?: 0
                            bytes.add(v.toByte())
                            i = j
                        }
                        else -> {
                            bytes.add(n.code.toByte())
                            i += 2
                        }
                    }
                }
                '(' -> {
                    depth++
                    bytes.add(c.code.toByte())
                    i++
                }
                ')' -> {
                    depth--
                    if (depth > 0) bytes.add(c.code.toByte())
                    i++
                }
                else -> {
                    bytes.add(c.code.toByte())
                    i++
                }
            }
        }
        return Pair(bytes.toByteArray(), i)
    }

    private fun parseHexString(s: String, start: Int): Pair<ByteArray, Int> {
        var i = start + 1
        val hex = StringBuilder()
        while (i < s.length && s[i] != '>') {
            val c = s[i]
            if (!c.isWhitespace()) hex.append(c)
            i++
        }
        if (i < s.length) i++
        var h = hex.toString()
        if (h.length % 2 == 1) h += "0"
        val bytes = ByteArray(h.length / 2)
        for (k in bytes.indices) {
            bytes[k] = h.substring(k * 2, k * 2 + 2).toIntOrNull(16)?.toByte() ?: 0
        }
        return Pair(bytes, i)
    }

    private fun parseArray(s: String, start: Int): Pair<List<Any>, Int> {
        var i = start + 1
        val list = mutableListOf<Any>()
        while (i < s.length) {
            val c = s[i]
            when {
                c == ']' -> {
                    i++
                    break
                }
                c.isWhitespace() -> i++
                c == '%' -> {
                    while (i < s.length && s[i] != '\n') i++
                }
                c == '(' -> {
                    val (b, n) = parseLiteralString(s, i)
                    list.add(b)
                    i = n
                }
                c == '<' -> {
                    if (i + 1 < s.length && s[i + 1] == '<') {
                        i += 2
                        while (i + 1 < s.length && !(s[i] == '>' && s[i + 1] == '>')) i++
                        i += 2
                    } else {
                        val (b, n) = parseHexString(s, i)
                        list.add(b)
                        i = n
                    }
                }
                c.isDigit() || c == '-' || c == '+' || c == '.' -> {
                    val st = i
                    if (s[i] == '-' || s[i] == '+') i++
                    while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
                    list.add(s.substring(st, i).toDoubleOrNull() ?: 0.0)
                }
                else -> i++
            }
        }
        return Pair(list, i)
    }

    private fun decodePdfBytes(bytes: ByteArray, cmap: Map<Int, String>): String {
        if (bytes.isEmpty()) return ""
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return try {
                String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            } catch (e: Exception) {
                ""
            }
        }
        if (cmap.isNotEmpty()) {
            if (bytes.size % 2 == 0 && bytes.size >= 2) {
                val sb = StringBuilder()
                var allMapped = true
                for (k in 0 until bytes.size step 2) {
                    val code = ((bytes[k].toInt() and 0xFF) shl 8) or (bytes[k + 1].toInt() and 0xFF)
                    val mapped = cmap[code]
                    if (mapped != null) sb.append(mapped) else {
                        allMapped = false
                        break
                    }
                }
                if (allMapped) return sb.toString()
                var anyMapped = false
                for (k in 0 until bytes.size step 2) {
                    val code = ((bytes[k].toInt() and 0xFF) shl 8) or (bytes[k + 1].toInt() and 0xFF)
                    if (cmap.containsKey(code)) {
                        anyMapped = true
                        break
                    }
                }
                if (anyMapped) {
                    val sb2 = StringBuilder()
                    for (k in 0 until bytes.size step 2) {
                        val code = ((bytes[k].toInt() and 0xFF) shl 8) or (bytes[k + 1].toInt() and 0xFF)
                        val mapped = cmap[code]
                        if (mapped != null) {
                            sb2.append(mapped)
                        } else {
                            sb2.append(winAnsiChar(bytes[k].toInt() and 0xFF))
                            sb2.append(winAnsiChar(bytes[k + 1].toInt() and 0xFF))
                        }
                    }
                    return sb2.toString()
                }
            }
            val sb = StringBuilder()
            var anyMapped = false
            for (b in bytes) {
                val code = b.toInt() and 0xFF
                val mapped = cmap[code]
                if (mapped != null) {
                    sb.append(mapped)
                    anyMapped = true
                } else {
                    sb.append(winAnsiChar(code))
                }
            }
            if (anyMapped) return sb.toString()
        }
        if (bytes.size >= 4 && bytes.size % 2 == 0) {
            var zeroHigh = 0
            var total = 0
            for (k in 0 until bytes.size step 2) {
                total++
                if (bytes[k] == 0.toByte()) zeroHigh++
            }
            if (total > 0 && zeroHigh.toDouble() / total > 0.7) {
                return try {
                    String(bytes, Charsets.UTF_16BE)
                } catch (e: Exception) {
                    String(bytes, Charsets.ISO_8859_1)
                }
            }
        }
        return buildString {
            for (b in bytes) append(winAnsiChar(b.toInt() and 0xFF))
        }
    }

    private fun winAnsiChar(code: Int): Char {
        return when (code) {
            0x80 -> '\u20AC'
            0x82 -> '\u201A'
            0x83 -> '\u0192'
            0x84 -> '\u201E'
            0x85 -> '\u2026'
            0x86 -> '\u2020'
            0x87 -> '\u2021'
            0x88 -> '\u02C6'
            0x89 -> '\u2030'
            0x8A -> '\u0160'
            0x8B -> '\u2039'
            0x8C -> '\u0152'
            0x8E -> '\u017D'
            0x91 -> '\u2018'
            0x92 -> '\u2019'
            0x93 -> '\u201C'
            0x94 -> '\u201D'
            0x95 -> '\u2022'
            0x96 -> '\u2013'
            0x97 -> '\u2014'
            0x98 -> '\u02DC'
            0x99 -> '\u2122'
            0x9A -> '\u0161'
            0x9B -> '\u203A'
            0x9C -> '\u0153'
            0x9E -> '\u017E'
            0x9F -> '\u0178'
            else -> code.toChar()
        }
    }
}
