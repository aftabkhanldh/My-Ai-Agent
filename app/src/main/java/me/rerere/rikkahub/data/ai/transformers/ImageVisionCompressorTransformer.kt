package me.rerere.rikkahub.data.ai.transformers

import android.net.Uri
import android.util.Log
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.files.SafeImageCompressor
import java.io.File

private const val VISION_TAG = "ImageVisionCompressor"
private const val CACHE_DIR_NAME = "vision_compressed"

/**
 * Downscales local image attachments via [SafeImageCompressor.compressForVision] before
 * providers base64-encode them, preventing OOM on 32-bit / 2 GB RAM devices.
 * Original message URIs stay untouched in the database and UI.
 */
object ImageVisionCompressorTransformer : InputMessageTransformer {
    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> = withContext(Dispatchers.IO) {
        val cacheDir = File(ctx.context.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
        messages.map { message ->
            if (message.parts.none { it is UIMessagePart.Image }) {
                message
            } else {
                message.copy(
                    parts = message.parts.map { part ->
                        if (part !is UIMessagePart.Image) return@map part
                        val uri = runCatching { part.url.toUri() }.getOrNull() ?: return@map part
                        val scheme = uri.scheme?.lowercase()
                        if (scheme != "file" && scheme != "content") return@map part
                        val lower = part.url.lowercase()
                        if (lower.endsWith(".gif")) return@map part

                        val sourceFile = if (scheme == "file") uri.path?.let(::File) else null
                        if (sourceFile != null && !sourceFile.exists()) return@map part

                        val key = if (sourceFile != null) {
                            "${sourceFile.absolutePath}_${sourceFile.lastModified()}_${sourceFile.length()}".hashCode()
                        } else {
                            part.url.hashCode()
                        }
                        val cached = File(cacheDir, "v_${key.toUInt()}.jpg")
                        if (cached.exists() && cached.length() > 0L) {
                            return@map part.copy(url = Uri.fromFile(cached).toString())
                        }

                        runCatching {
                            val compressed = SafeImageCompressor.compressForVision(
                                context = ctx.context,
                                uri = uri,
                            )
                            val tmp = File(cacheDir, "${cached.name}.tmp")
                            tmp.writeBytes(compressed.bytes)
                            if (!tmp.renameTo(cached)) {
                                cached.writeBytes(compressed.bytes)
                                tmp.delete()
                            }
                            part.copy(url = Uri.fromFile(cached).toString())
                        }.onFailure { err ->
                            Log.w(VISION_TAG, "Skipping vision compression for ${part.url}: ${err.message}")
                        }.getOrDefault(part)
                    }
                )
            }
        }
    }
}
