package me.rerere.rikkahub.data.ai.transformers

import androidx.core.net.toFile
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.document.DocxParser
import me.rerere.document.EpubParser
import me.rerere.document.PdfParser
import me.rerere.document.PptxParser
import java.io.File

object DocumentAsPromptTransformer : InputMessageTransformer {
    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        return withContext(Dispatchers.IO) {
            messages.map { message ->
                message.copy(
                    parts = message.parts.toMutableList().apply {
                        val documents = filterIsInstance<UIMessagePart.Document>()
                        if (documents.isNotEmpty()) {
                            documents.forEach { document ->
                                val content = readDocumentContent(ctx, document)
                                val path = resolveWorkspacePath(document)
                                val pathAttr = path?.let { " path=\"$it\"" } ?: ""
                                val prompt = """
                                  <UploadFile name="${document.fileName}"$pathAttr>
                                  ```
                                  $content
                                  ```
                                  </UploadFile>
                                  """.trimMargin()
                                add(0, UIMessagePart.Text(prompt))
                            }
                        }
                    }
                )
            }
        }
    }

    private fun parsePdfAsText(file: File): String {
        return PdfParser.parserPdf(file)
    }

    private fun parseDocxAsText(file: File): String {
        return DocxParser.parse(file)
    }

    private fun parsePptxAsText(file: File): String {
        return PptxParser.parse(file)
    }

    private fun parseEpubAsText(file: File): String {
        return EpubParser.parse(file)
    }

    // 上传文件保存在 filesDir/upload 下, 该目录通过 proot 挂载到 workspace 的 /upload
    // 返回文件在 workspace 内的绝对路径, 便于 AI 用 workspace 工具直接读取原始文件
    private fun resolveWorkspacePath(document: UIMessagePart.Document): String? {
        val file = runCatching { document.url.toUri().toFile() }.getOrNull() ?: return null
        if (file.parentFile?.name != "upload") return null
        return "/upload/${file.name}"
    }

    private suspend fun readDocumentContent(
        ctx: TransformerContext,
        document: UIMessagePart.Document,
    ): String {
        val uri = runCatching { document.url.toUri() }.getOrNull()
            ?: return "[ERROR, invalid file uri: ${document.fileName}]"
        val file = runCatching { uri.toFile() }.getOrNull()
        val lower = document.fileName.lowercase()
        if (file != null && (!file.exists() || !file.isFile)) {
            return "[ERROR, file not found: ${document.fileName}]"
        }
        return runCatching {
            when {
                lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> {
                    val target = file ?: return "[ERROR, file not found: ${document.fileName}]"
                    me.rerere.rikkahub.agentv2.ArchiveInspector.inspectTarGz(target.inputStream())
                        .toPrompt("${document.fileName} (path=${target.name})")
                }
                document.mime == "application/vnd.openxmlformats-officedocument.presentationml.presentation" && file != null ->
                    parsePptxAsText(file)
                document.mime == "application/epub+zip" && file != null ->
                    parseEpubAsText(file)
                else -> {
                    val readResult = me.rerere.rikkahub.data.files.UniversalFileReader.readForAgent(
                        context = ctx.context,
                        uri = uri,
                        fileName = document.fileName,
                        maxChars = 32_000,
                    )
                    when {
                        readResult.content.isNotBlank() -> buildString {
                            append(readResult.content)
                            if (readResult.truncated) append("\n[truncated]")
                            readResult.warning?.let { append("\n[note: $it]") }
                        }
                        file != null && lower.endsWith(".zip") ->
                            me.rerere.rikkahub.agentv2.ArchiveInspector.inspectZip(file.inputStream())
                                .toPrompt("${document.fileName} (path=${file.name})")
                        file != null && document.mime == "application/pdf" -> parsePdfAsText(file)
                        file != null && document.mime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" ->
                            parseDocxAsText(file)
                        file != null && readResult.warning?.startsWith("Unsupported") == true ->
                            readTextBounded(file, 12_000)
                        !readResult.warning.isNullOrBlank() -> "[${readResult.warning}]"
                        else -> ""
                    }
                }
            }
        }.getOrElse {
            "[ERROR, failed to read file: ${document.fileName}]"
        }
    }

    private fun readTextBounded(file: File, maxChars: Int): String =
        file.bufferedReader().use { reader ->
            val buf = CharArray(maxChars)
            var total = 0
            while (total < maxChars) {
                val n = reader.read(buf, total, maxChars - total)
                if (n < 0) break
                total += n
            }
            val text = String(buf, 0, total)
            if (file.length() > total) "$text\n[truncated; upload to Codespace to read the rest]" else text
        }
}
