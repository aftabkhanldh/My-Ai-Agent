package me.rerere.rikkahub.data.files

import java.io.File

data class CodespaceUploadResult(
    val remotePath: String,
    val sizeBytes: Long,
    val isArchive: Boolean,
    val summary: String,
)

/**
 * Pluggable upload/extract hooks so Phase B attachment chips stay decoupled from
 * Phase C's native Codespace bridge client.
 */
object AttachmentUploadHooks {
    @Volatile
    var codespaceUploader: (suspend (file: File, displayName: String) -> Result<CodespaceUploadResult>)? = null

    @Volatile
    var codespaceExtractor: (suspend (remotePath: String) -> Result<String>)? = null
}
