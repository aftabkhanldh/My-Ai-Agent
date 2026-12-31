package me.rerere.rikkahub.data.ai.tools

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private const val EXPORT_DIR = "RUAK"

private data class SavedExport(
    val location: String,
    val contentUri: String? = null,
    val filePath: String? = null,
)

/** Saves text files, PDF documents, or a zip of text files into Downloads/RUAK. */
fun createExportFileTool(context: Context): Tool = Tool(
    name = "export_file",
    description = "Save a downloadable file to the phone. Give filename plus either 'content' (text file or .pdf) " +
        "or 'files' (array of {path, content}) to build a .zip. Supports text formats, .pdf, and .zip; cannot make DOCX.",
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("filename", buildJsonObject { put("type", "string") })
                put("content", buildJsonObject { put("type", "string") })
                put("files", buildJsonObject {
                    put("type", "array")
                    put("items", buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject {
                            put("path", buildJsonObject { put("type", "string") })
                            put("content", buildJsonObject { put("type", "string") })
                        })
                    })
                })
            },
            required = listOf("filename"),
        )
    },
    execute = { input ->
        val obj = input.jsonObject
        val name = safeExportName(obj.text("filename").orEmpty())
        val content = obj.text("content")
        val entries = (obj["files"] as? JsonArray).orEmpty().mapNotNull { element ->
            val entry = element as? JsonObject ?: return@mapNotNull null
            val path = safeZipPath(entry.text("path").orEmpty()) ?: return@mapNotNull null
            path to entry.text("content").orEmpty()
        }.distinctBy { it.first }
        val extension = name.substringAfterLast('.', "").lowercase()
        val message = when {
            extension == "docx" -> "ERROR: DOCX export is not supported."
            extension == "zip" && entries.isEmpty() -> "ERROR: a .zip needs a non-empty 'files' array."
            extension != "zip" && content == null -> "ERROR: 'content' is required."
            else -> withContext(Dispatchers.IO) {
                val saved = writeToDownloads(context, name) { out ->
                    when (extension) {
                        "zip" -> ZipOutputStream(out).use { zip ->
                            entries.forEach { (path, text) ->
                                zip.putNextEntry(ZipEntry(path))
                                zip.write(text.toByteArray())
                                zip.closeEntry()
                            }
                        }
                        "pdf" -> writeTextAsPdf(
                            title = name.substringBeforeLast('.').ifBlank { name },
                            text = content.orEmpty(),
                            out = out,
                        )
                        else -> out.write(content.orEmpty().toByteArray())
                    }
                }
                buildJsonObject {
                    put("status", "success")
                    put("file_name", saved.location.substringAfterLast('/').ifBlank { name })
                    put("saved_location", saved.location)
                    saved.contentUri?.let { put("content_uri", it) }
                    saved.filePath?.let { put("file_path", it) }
                    put("message", "Saved: ${saved.location}")
                }.toString()
            }
        }
        listOf(UIMessagePart.Text(message))
    },
)

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

internal fun safeExportName(raw: String): String =
    raw.substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("[\\x00-\\x1f:*?\"<>|]"), "_")
        .trim()
        .takeLast(120)
        .trimStart('.')
        .ifBlank { "ruak_export.txt" }

internal fun safeZipPath(raw: String): String? {
    val parts = raw.replace('\\', '/').split('/').filter { it.isNotBlank() && it != "." }
    if (parts.isEmpty() || parts.any { it == ".." }) return null
    return parts.joinToString("/")
}

private fun writeToDownloads(context: Context, name: String, write: (OutputStream) -> Unit): SavedExport {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(
                MediaStore.Downloads.MIME_TYPE,
                if (name.endsWith(".pdf", ignoreCase = true)) {
                    "application/pdf"
                } else {
                    MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
                        ?: "application/octet-stream"
                },
            )
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$EXPORT_DIR")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Could not create a file in Downloads")
        try {
            resolver.openOutputStream(uri)?.use(write) ?: error("Could not open the download file")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        val actualName = runCatching {
            resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: name
        return SavedExport(
            location = "Downloads/$EXPORT_DIR/$actualName",
            contentUri = uri.toString(),
        )
    }
    // Android 8/9: app-specific storage needs no storage permission.
    val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), EXPORT_DIR).apply { mkdirs() }
    val file = File(dir, name).let { first ->
        if (!first.exists()) first else File(dir, "${System.currentTimeMillis()}_$name")
    }
    try {
        file.outputStream().use(write)
    } catch (t: Throwable) {
        runCatching { file.delete() }
        throw t
    }
    return SavedExport(
        location = file.absolutePath,
        filePath = file.absolutePath,
    )
}
