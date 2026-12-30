package me.rerere.rikkahub.ui.components.ai

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentUris
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/*
 * The FileProvider fallback (needed mainly on API 26-28) requires this in the app.
 * FileProvider ships in androidx.core, which Compose UI already depends on.
 * If the app already declares a provider with this authority, only add the path entry.
 *
 * AndroidManifest.xml, inside <application>:
 *   <provider
 *       android:name="androidx.core.content.FileProvider"
 *       android:authorities="${applicationId}.fileprovider"
 *       android:exported="false"
 *       android:grantUriPermissions="true">
 *       <meta-data
 *           android:name="android.support.FILE_PROVIDER_PATHS"
 *           android:resource="@xml/file_paths" />
 *   </provider>
 *
 * res/xml/file_paths.xml, inside <paths>:
 *   <external-path name="ruak_downloads" path="Download/RUAK/" />
 */

private const val EXPORT_FOLDER = "RUAK"

private enum class FileAction { OPEN, SHARE }

@Composable
fun ExportDownloadCard(
    fileName: String,
    savedLocation: String,
    contentUri: Uri? = null,
    filePath: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember(fileName, contentUri, filePath) { mutableStateOf(false) }
    var status by remember(fileName, contentUri, filePath) { mutableStateOf<String?>(null) }

    val extension = fileName.substringAfterLast('.', "").lowercase()

    fun run(action: FileAction) {
        if (busy) return
        busy = true
        status = null
        scope.launch {
            try {
                val uri = withContext(Dispatchers.IO) {
                    resolveUri(context.applicationContext, fileName, contentUri, filePath)
                }
                if (uri == null) {
                    status = "File not found. It may have been moved or deleted."
                } else {
                    launchFile(context, uri, fileName, mimeTypeFor(extension), action)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ActivityNotFoundException) {
                status = if (action == FileAction.OPEN) {
                    "No app can open this file type. Try Share."
                } else {
                    "No app is available to share this file."
                }
            } catch (e: SecurityException) {
                status = "Permission denied for this file."
            } catch (e: Exception) {
                status = "Could not access this file."
            } finally {
                busy = false
            }
        }
    }

    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    modifier = Modifier.size(44.dp),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        text = extension.take(4).uppercase().ifEmpty { "FILE" },
                        modifier = Modifier.wrapContentSize(Alignment.Center),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = fileName,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = savedLocation,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                OutlinedButton(enabled = !busy, onClick = { run(FileAction.SHARE) }) {
                    Text("Share")
                }
                Button(enabled = !busy, onClick = { run(FileAction.OPEN) }) {
                    Text("Open")
                }
            }
            status?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/** Tries the given URI, then MediaStore, then FileProvider. Call off the main thread. */
private fun resolveUri(
    context: Context,
    fileName: String,
    contentUri: Uri?,
    filePath: String?,
): Uri? {
    if (contentUri?.scheme == "content" && isReadable(context, contentUri)) return contentUri

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val found = runCatching { findInDownloads(context, fileName) }.getOrNull()
        if (found != null && isReadable(context, found)) return found
    }

    @Suppress("DEPRECATION")
    val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    val candidates = listOfNotNull(
        filePath?.let(::File),
        contentUri?.takeIf { it.scheme == "file" }?.path?.let(::File),
        File(File(downloads, EXPORT_FOLDER), File(fileName).name),
    )
    val file = candidates.firstOrNull { it.isFile && it.canRead() } ?: return null

    // Throws IllegalArgumentException if the provider paths do not cover this file.
    return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}

private fun isReadable(context: Context, uri: Uri): Boolean = runCatching {
    context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
}.getOrDefault(false)

/** Newest match by display name inside Download/RUAK. */
@RequiresApi(Build.VERSION_CODES.Q)
private fun findInDownloads(context: Context, fileName: String): Uri? {
    val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
    val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND " +
        "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
    val arguments = arrayOf(fileName, "${Environment.DIRECTORY_DOWNLOADS}/$EXPORT_FOLDER/%")

    return context.contentResolver.query(
        collection,
        arrayOf(MediaStore.MediaColumns._ID),
        selection,
        arguments,
        "${MediaStore.MediaColumns.DATE_ADDED} DESC",
    )?.use { cursor ->
        if (cursor.moveToFirst()) ContentUris.withAppendedId(collection, cursor.getLong(0)) else null
    }
}

private fun mimeTypeFor(extension: String): String = when (extension) {
    "pdf" -> "application/pdf"
    "zip" -> "application/zip"
    "json" -> "application/json"
    "csv" -> "text/csv"
    // Most viewers register only text/plain for markdown and source code.
    "txt", "md", "log", "kt", "kts", "java", "py", "js", "ts", "tsx", "jsx", "c", "h", "cpp",
    "hpp", "cs", "go", "rs", "rb", "php", "swift", "sh", "sql", "xml", "yaml", "yml", "toml",
    "gradle", "properties", "ini", "css", "scss" -> "text/plain"
    else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        ?: "application/octet-stream"
}

private fun launchFile(
    context: Context,
    uri: Uri,
    fileName: String,
    mimeType: String,
    action: FileAction,
) {
    val intent = when (action) {
        FileAction.OPEN -> Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeType)
        FileAction.SHARE -> Intent(Intent.ACTION_SEND)
            .setType(mimeType)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, fileName)
    }
    intent.clipData = ClipData.newRawUri(fileName, uri)
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    val target = if (action == FileAction.SHARE) {
        Intent.createChooser(intent, "Share $fileName")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } else {
        intent
    }
    if (!context.hasActivity()) target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(target)
}

private tailrec fun Context.hasActivity(): Boolean = when (this) {
    is Activity -> true
    is ContextWrapper -> baseContext.hasActivity()
    else -> false
}
