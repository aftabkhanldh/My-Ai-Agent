package me.rerere.rikkahub.agentv2

import java.io.BufferedInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

enum class AttachmentKind { TEXT, IMAGE, ZIP, TAR_GZ, UNSUPPORTED }

data class ArchiveEntry(val name: String, val size: Long, val directory: Boolean, val unsafe: Boolean)

data class ArchiveManifest(
    val entries: List<ArchiveEntry>,
    val totalEntries: Int,
    val totalBytes: Long,
    val truncated: Boolean,
) {
    /** Compact text given to the model instead of the archive bytes. */
    fun toPrompt(fileName: String, maxLines: Int = 120): String = buildString {
        append("[Attached archive $fileName: $totalEntries entries, ${totalBytes / 1024} KB uncompressed]\n")
        entries.filter { !it.directory }.take(maxLines).forEach { append("${it.name} (${it.size} b)${if (it.unsafe) " UNSAFE" else ""}\n") }
        if (totalEntries > maxLines || truncated) append("...more entries not listed\n")
    }
}

/** Streaming inspection with a fixed 8 KB buffer: a 300 MB zip costs the same RAM as a 3 KB one. */
object ArchiveInspector {
    private val TEXT_EXT = setOf("txt", "md", "json", "yaml", "yml", "gd", "gdshader", "tscn", "tres", "godot", "cfg",
        "kt", "kts", "java", "xml", "gradle", "properties", "toml", "py", "sh", "csv", "tsv", "js", "ts", "tsx",
        "jsx", "html", "css", "c", "cpp", "h", "rs", "go", "sql", "log", "ini")
    private val IMAGE_EXT = setOf("png", "jpg", "jpeg", "webp", "gif")

    /** MIME types from Android pickers are unreliable (.gd, .kt), so decide by extension first. */
    fun classify(fileName: String, mime: String?): AttachmentKind {
        val lower = fileName.lowercase()
        val ext = lower.substringAfterLast('.', "")
        return when {
            lower.endsWith(".zip") -> AttachmentKind.ZIP
            lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> AttachmentKind.TAR_GZ
            ext in IMAGE_EXT -> AttachmentKind.IMAGE
            ext in TEXT_EXT -> AttachmentKind.TEXT
            mime?.startsWith("text/") == true -> AttachmentKind.TEXT
            mime?.startsWith("image/") == true -> AttachmentKind.IMAGE
            mime == "application/zip" -> AttachmentKind.ZIP
            else -> AttachmentKind.UNSUPPORTED
        }
    }

    fun isUnsafeName(name: String): Boolean {
        val n = name.replace('\\', '/')
        return n.startsWith("/") || Regex("^[A-Za-z]:").containsMatchIn(n) || n.split('/').any { it == ".." }
    }

    private const val MAX_LISTED = 2_000
    private const val MAX_SCANNED = 20_000
    private const val MAX_TOTAL_BYTES = 512L * 1024 * 1024

    fun inspectZip(input: InputStream): ArchiveManifest {
        val list = ArrayList<ArchiveEntry>()
        var count = 0
        var total = 0L
        var truncated = false
        val buffer = ByteArray(8192)
        ZipInputStream(BufferedInputStream(input, 8192)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                var size = 0L
                // ZipInputStream often reports size -1, so count the real bytes (bounded: zip bombs).
                while (true) {
                    val read = zip.read(buffer)
                    if (read < 0) break
                    size += read
                    if (total + size > MAX_TOTAL_BYTES) { truncated = true; break }
                }
                count++
                total += size
                if (list.size < MAX_LISTED) list += ArchiveEntry(entry.name, size, entry.isDirectory, isUnsafeName(entry.name))
                if (truncated || count >= MAX_SCANNED) { truncated = true; break }
            }
        }
        return ArchiveManifest(list, count, total, truncated || count > list.size)
    }

    /** USTAR/GNU tar.gz listing without any third-party library. */
    fun inspectTarGz(input: InputStream): ArchiveManifest {
        val list = ArrayList<ArchiveEntry>()
        var count = 0
        var total = 0L
        var truncated = false
        var longName: String? = null
        GZIPInputStream(BufferedInputStream(input, 8192)).use { gz ->
            val header = ByteArray(512)
            val buffer = ByteArray(8192)
            fun readFully(target: ByteArray, length: Int): Boolean {
                var off = 0
                while (off < length) {
                    val n = gz.read(target, off, length - off)
                    if (n < 0) return false
                    off += n
                }
                return true
            }
            fun field(off: Int, len: Int): String {
                var end = off
                while (end < off + len && header[end] != 0.toByte()) end++
                return String(header, off, end - off, Charsets.UTF_8)
            }
            while (readFully(header, 512)) {
                if (header.all { it == 0.toByte() }) break
                val size = field(124, 12).trim().toLongOrNull(8) ?: break
                val type = header[156].toInt().toChar()
                val prefix = field(345, 155)
                var name = field(0, 100).let { if (prefix.isNotEmpty() && field(257, 5) == "ustar") "$prefix/$it" else it }
                var remaining = (size + 511) / 512 * 512
                val meta = if (type == 'L' && size < 4096) java.io.ByteArrayOutputStream() else null
                while (remaining > 0) {
                    val chunk = minOf(remaining, buffer.size.toLong()).toInt()
                    if (!readFully(buffer, chunk)) { truncated = true; remaining = 0; break }
                    meta?.write(buffer, 0, chunk)
                    remaining -= chunk
                }
                if (meta != null) { longName = meta.toByteArray().toString(Charsets.UTF_8).trimEnd('\u0000'); continue }
                if (type == 'x' || type == 'g') continue
                name = longName ?: name
                longName = null
                count++
                total += size
                if (list.size < MAX_LISTED) list += ArchiveEntry(name, size, type == '5', isUnsafeName(name))
                if (total > MAX_TOTAL_BYTES || count >= MAX_SCANNED) { truncated = true; break }
            }
        }
        return ArchiveManifest(list, count, total, truncated || count > list.size)
    }
}
