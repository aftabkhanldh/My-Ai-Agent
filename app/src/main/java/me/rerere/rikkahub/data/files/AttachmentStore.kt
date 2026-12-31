package me.rerere.rikkahub.data.files

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.agentv2.ArchiveInspector
import me.rerere.rikkahub.agentv2.AttachmentKind
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class RuakAttachment(
    val id: String,
    val name: String,
    val kind: AttachmentKind,
    val size: Long,
    val file: File,
    /** Text injected into the prompt. Binary bytes never go to the model. */
    val promptText: String?,
)

/**
 * Memory-safe attachment store for 2 GB RAM armeabi-v7a phones.
 * Uses fixed 16 KB copy buffers and streaming archive manifests (8 KB buffer).
 * Never calls readBytes() on user files.
 */
class AttachmentStore(private val context: Context) {
    private val dir get() = File(context.filesDir, "attachments").apply { mkdirs() }

    suspend fun import(uri: Uri): Result<RuakAttachment> = withContext(Dispatchers.IO) {
        runCatching {
            var name = "file"
            var declared = -1L
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }
                        ?.let { name = c.getString(it) ?: name }
                    c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }
                        ?.let { declared = c.getLong(it) }
                }
            }
            name = name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._ -]"), "_").takeLast(120)
            val kind = ArchiveInspector.classify(name, context.contentResolver.getType(uri))
            require(kind != AttachmentKind.UNSUPPORTED) { "Unsupported file type: $name" }
            require(declared <= MAX_BYTES) { "File is larger than 100 MB" }

            val id = UUID.randomUUID().toString().take(8)
            val target = File(dir, "$id-$name")
            var total = 0L
            try {
                context.contentResolver.openInputStream(uri)!!.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            require(total <= MAX_BYTES) { "File is larger than 100 MB" }
                            output.write(buffer, 0, n)
                        }
                    }
                }
                val prompt = buildPromptForFile(id, name, kind, target, total)
                    ?: run {
                        val lower = name.lowercase()
                        if (lower.endsWith(".pdf") || lower.endsWith(".docx")) {
                            val res = UniversalFileReader.readForAgent(context, Uri.fromFile(target), name)
                            if (res.content.isNotBlank()) {
                                val more = if (res.truncated) "\n[truncated; upload to Codespace to read the rest]" else ""
                                "[Attachment $id: $name]\n${res.content}$more"
                            } else null
                        } else null
                    }
                RuakAttachment(id, name, kind, total, target, prompt)
            } catch (e: Throwable) {
                target.delete()
                throw e
            }
        }
    }

    fun buildPromptForFile(id: String, name: String, kind: AttachmentKind, target: File, total: Long): String? =
        when (kind) {
            AttachmentKind.TEXT -> target.bufferedReader().use { reader ->
                val chars = CharArray(MAX_INLINE_CHARS)
                var read = 0
                while (read < chars.size) {
                    val n = reader.read(chars, read, chars.size - read)
                    if (n < 0) break
                    read += n
                }
                val more = if (total > read) "\n[truncated; upload to Codespace to read the rest]" else ""
                "[Attachment $id: $name]\n${String(chars, 0, read)}$more"
            }
            AttachmentKind.ZIP -> ArchiveInspector.inspectZip(target.inputStream())
                .toPrompt("$name (attachment_id=$id)")
            AttachmentKind.TAR_GZ -> ArchiveInspector.inspectTarGz(target.inputStream())
                .toPrompt("$name (attachment_id=$id)")
            else -> null
        }

    fun find(id: String): File? = dir.listFiles()?.firstOrNull { it.name.startsWith("$id-") }

    /** Finds an imported attachment file by exact id prefix or fallback uploaded file path. */
    fun findOrResolve(idOrPath: String): File? {
        find(idOrPath)?.let { return it }
        val direct = File(idOrPath)
        return if (direct.exists() && direct.isFile &&
            (direct.canonicalPath.startsWith(context.filesDir.canonicalPath))
        ) direct else null
    }

    /** Downscales an image file so its longest edge is <= [maxSidePx] (saves RAM before base64). */
    fun downscaleImage(source: File, maxSidePx: Int = 1280): File {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.absolutePath, bounds)
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        if (longest <= maxSidePx || bounds.outWidth <= 0 || bounds.outHeight <= 0) return source
        var sample = 1
        while (longest / sample > maxSidePx) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeFile(source.absolutePath, opts) ?: return source
        val out = File(context.cacheDir, "scaled_${source.nameWithoutExtension}.jpg")
        FileOutputStream(out).use { fos ->
            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, fos)
        }
        bmp.recycle()
        return out
    }

    companion object {
        const val MAX_BYTES = 100L * 1024 * 1024
        const val MAX_INLINE_CHARS = 12_000
    }
}
