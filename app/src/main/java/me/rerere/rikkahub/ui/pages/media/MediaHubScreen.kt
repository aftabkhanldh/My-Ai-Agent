package me.rerere.rikkahub.ui.pages.media

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.BuildConfig
import me.rerere.rikkahub.data.media.GeneratedAsset
import me.rerere.rikkahub.data.media.MediaAssetStore
import me.rerere.rikkahub.data.media.MediaProviderConfig
import me.rerere.rikkahub.data.media.MediaProviderEngine
import me.rerere.rikkahub.data.media.MediaProviderStore
import me.rerere.rikkahub.data.media.MediaProviderType
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException

@Composable
fun MediaHubScreen(okHttpClient: OkHttpClient, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember(context) { MediaProviderStore.getInstance(context) }
    val providers by store.providers.collectAsState()
    val activeProviderId by store.activeProviderId.collectAsState()
    val scope = rememberCoroutineScope()

    var selectedTab by remember { mutableIntStateOf(0) }
    var assets by remember { mutableStateOf<List<GeneratedAsset>>(emptyList()) }
    var assetsVersion by remember { mutableIntStateOf(0) }
    var previewAsset by remember { mutableStateOf<GeneratedAsset?>(null) }
    var assetMessage by remember { mutableStateOf<String?>(null) }
    var assetBusy by remember { mutableStateOf(false) }

    var editorConfig by remember { mutableStateOf<MediaProviderConfig?>(null) }
    var editorOriginalId by remember { mutableStateOf<String?>(null) }
    var testPrompt by remember { mutableStateOf("A calm mountain lake at sunrise") }
    var testRunning by remember { mutableStateOf(false) }
    var testMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(selectedTab, assetsVersion) {
        if (selectedTab == 1) {
            assets = withContext(Dispatchers.IO) { MediaAssetStore.listAssets(context) }
        }
    }

    fun openAddProvider() {
        editorOriginalId = null
        editorConfig = MediaProviderConfig.forType(MediaProviderType.OPENAI_IMAGES)
    }

    fun openEditProvider(provider: MediaProviderConfig) {
        editorOriginalId = provider.id
        editorConfig = provider
    }

    fun generateTest(provider: MediaProviderConfig) {
        if (testRunning) return
        scope.launch {
            testRunning = true
            testMessage = "Generating with ${provider.name}..."
            try {
                val asset = MediaProviderEngine(okHttpClient).generateImage(
                    context = context,
                    config = provider,
                    prompt = testPrompt,
                )
                testMessage = "Saved ${asset.fileName} at ${asset.filePath}"
                assetsVersion++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                testMessage = e.message?.take(700) ?: e.javaClass.simpleName
            } finally {
                testRunning = false
            }
        }
    }

    Column(modifier.fillMaxSize().padding(16.dp)) {
        Text("Media Hub", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        TabRow(selectedTabIndex = selectedTab) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("Providers") },
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("Asset Storage") },
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (selectedTab == 0) {
                ProvidersTab(
                    modifier = Modifier.fillMaxSize(),
                    providers = providers,
                    activeProviderId = activeProviderId,
                    testPrompt = testPrompt,
                    onTestPromptChange = { testPrompt = it },
                    testRunning = testRunning,
                    testMessage = testMessage,
                    onAddProvider = ::openAddProvider,
                    onEditProvider = ::openEditProvider,
                    onDeleteProvider = { store.deleteProvider(it) },
                    onSetActive = { store.setActive(it) },
                    onGenerateTest = ::generateTest,
                )
            } else {
                AssetStorageTab(
                    modifier = Modifier.fillMaxSize(),
                    assets = assets,
                    message = assetMessage,
                    onReload = { assetsVersion++ },
                    onPreview = {
                        previewAsset = it
                        assetMessage = null
                    },
                )
            }
        }
    }

    editorConfig?.let { initialConfig ->
        ProviderEditorDialog(
            initialConfig = initialConfig,
            isEditing = editorOriginalId != null,
            onDismiss = { editorConfig = null },
            onSave = { config ->
                if (editorOriginalId == null) {
                    store.addProvider(config)
                } else {
                    store.updateProvider(config)
                }
                editorConfig = null
            },
        )
    }

    previewAsset?.let { asset ->
        AssetPreviewDialog(
            asset = asset,
            message = assetMessage,
            busy = assetBusy,
            onDismiss = { previewAsset = null },
            onSave = save@{ selected ->
                if (assetBusy) return@save
                scope.launch {
                    assetBusy = true
                    try {
                        val destination = withContext(Dispatchers.IO) {
                            MediaAssetStore.exportAssetToDownloads(context, selected)
                        }
                        assetMessage = "Saved to $destination"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        assetMessage = "Could not save: ${e.message?.take(500) ?: e.javaClass.simpleName}"
                    } finally {
                        assetBusy = false
                    }
                }
            },
            onShare = { selected ->
                try {
                    shareAsset(context, selected)
                    assetMessage = "Share sheet opened."
                } catch (e: Exception) {
                    assetMessage = "Could not share: ${e.message?.take(500) ?: e.javaClass.simpleName}"
                }
            },
            onDelete = delete@{ selected ->
                if (assetBusy) return@delete
                scope.launch {
                    assetBusy = true
                    try {
                        val deleted = withContext(Dispatchers.IO) {
                            MediaAssetStore.deleteAsset(context, selected)
                        }
                        if (deleted) {
                            previewAsset = null
                            assetMessage = "Deleted ${selected.fileName}"
                            assetsVersion++
                        } else {
                            assetMessage = "Could not delete ${selected.fileName}"
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        assetMessage = "Could not delete: ${e.message?.take(500) ?: e.javaClass.simpleName}"
                    } finally {
                        assetBusy = false
                    }
                }
            },
        )
    }
}

@Composable
private fun ProvidersTab(
    modifier: Modifier,
    providers: List<MediaProviderConfig>,
    activeProviderId: String?,
    testPrompt: String,
    onTestPromptChange: (String) -> Unit,
    testRunning: Boolean,
    testMessage: String?,
    onAddProvider: () -> Unit,
    onEditProvider: (MediaProviderConfig) -> Unit,
    onDeleteProvider: (String) -> Unit,
    onSetActive: (String) -> Unit,
    onGenerateTest: (MediaProviderConfig) -> Unit,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            OutlinedTextField(
                value = testPrompt,
                onValueChange = onTestPromptChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Test prompt") },
                maxLines = 3,
            )
            if (testRunning) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
            }
            testMessage?.let {
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = onAddProvider, modifier = Modifier.fillMaxWidth()) {
                Text("+ Add Provider")
            }
        }
        if (providers.isEmpty()) {
            item {
                Text(
                    "No image providers configured. Add OpenAI, Google Imagen, Flux/Together, OpenRouter, or Custom REST.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        items(count = providers.size) { index ->
            val provider = providers[index]
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = activeProviderId == provider.id,
                            onClick = { onSetActive(provider.id) },
                        )
                        Column(Modifier.weight(1f)) {
                            Text(provider.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${provider.type.name} · ${provider.model}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                if (provider.apiKey.isBlank()) "API key: not set" else "API key: stored encrypted",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (activeProviderId == provider.id) {
                            Text("Active", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onEditProvider(provider) }) {
                            Text("Edit")
                        }
                        TextButton(onClick = { onDeleteProvider(provider.id) }) {
                            Text("Delete")
                        }
                    }
                    Button(
                        onClick = { onGenerateTest(provider) },
                        enabled = !testRunning,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (testRunning) "Generation in progress" else "Generate Test")
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderEditorDialog(
    initialConfig: MediaProviderConfig,
    isEditing: Boolean,
    onDismiss: () -> Unit,
    onSave: (MediaProviderConfig) -> Unit,
) {
    var draft by remember(initialConfig.id) { mutableStateOf(initialConfig) }
    var apiKeyInput by remember(initialConfig.id) { mutableStateOf("") }
    var error by remember(initialConfig.id) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isEditing) "Edit Provider" else "Add Provider") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(count = MediaProviderType.entries.size) { index ->
                        val type = MediaProviderType.entries[index]
                        FilterChip(
                            selected = draft.type == type,
                            onClick = {
                                val preset = MediaProviderConfig.forType(type, id = draft.id)
                                if (draft.type != type) {
                                    apiKeyInput = ""
                                }
                                draft = draft.copy(
                                    name = preset.name,
                                    type = type,
                                    baseUrl = preset.baseUrl,
                                    model = preset.model,
                                    defaultSize = preset.defaultSize,
                                    apiKey = if (draft.type != type) "" else draft.apiKey,
                                    customBodyTemplate = preset.customBodyTemplate,
                                    customHeadersJson = preset.customHeadersJson,
                                )
                            },
                            label = { Text(type.name) },
                        )
                    }
                }
                OutlinedTextField(
                    value = draft.name,
                    onValueChange = { draft = draft.copy(name = it) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Name") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = draft.baseUrl,
                    onValueChange = { draft = draft.copy(baseUrl = it) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Base URL or custom endpoint") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = draft.model,
                    onValueChange = { draft = draft.copy(model = it) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Model") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = draft.defaultSize,
                    onValueChange = { draft = draft.copy(defaultSize = it) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Default size (WIDTHxHEIGHT)") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = apiKeyInput,
                    onValueChange = { apiKeyInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("API key (stored encrypted)") },
                    placeholder = {
                        Text(if (isEditing) "Leave blank to keep current key" else "Optional for custom endpoints")
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
                if (draft.type == MediaProviderType.CUSTOM_REST) {
                    OutlinedTextField(
                        value = draft.customBodyTemplate,
                        onValueChange = { draft = draft.copy(customBodyTemplate = it) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("JSON body template") },
                        placeholder = { Text("{{prompt}}, {{model}}, {{size}}") },
                        maxLines = 5,
                    )
                    OutlinedTextField(
                        value = draft.customHeadersJson,
                        onValueChange = { draft = draft.copy(customHeadersJson = it) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Custom headers JSON") },
                        placeholder = { Text("{\"X-Custom\":\"value\"}") },
                        maxLines = 4,
                    )
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    when {
                        draft.name.isBlank() -> error = "Name is required."
                        draft.baseUrl.isBlank() -> error = "Base URL or endpoint is required."
                        draft.model.isBlank() -> error = "Model is required."
                        else -> {
                            val key = if (apiKeyInput.isBlank()) draft.apiKey else apiKeyInput
                            try {
                                onSave(draft.copy(apiKey = key))
                            } catch (e: Exception) {
                                error = e.message?.take(500) ?: e.javaClass.simpleName
                            }
                        }
                    }
                }
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun AssetStorageTab(
    modifier: Modifier,
    assets: List<GeneratedAsset>,
    message: String?,
    onReload: () -> Unit,
    onPreview: (GeneratedAsset) -> Unit,
) {
    Column(modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Generated assets", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = onReload) { Text("Refresh") }
        }
        message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 4.dp))
        }
        if (assets.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("No generated assets yet. Use Generate Test or the generate_image tool.")
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(count = assets.size) { index ->
                    val asset = assets[index]
                    Card(modifier = Modifier.fillMaxWidth().aspectRatio(1f)) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable { onPreview(asset) },
                        ) {
                            DownsampledImage(
                                filePath = asset.filePath,
                                maxDimension = 256,
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                contentDescription = asset.fileName,
                            )
                            Text(
                                asset.fileName,
                                modifier = Modifier.padding(8.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssetPreviewDialog(
    asset: GeneratedAsset,
    message: String?,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (GeneratedAsset) -> Unit,
    onShare: (GeneratedAsset) -> Unit,
    onDelete: (GeneratedAsset) -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = {
            Text(asset.fileName, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DownsampledImage(
                    filePath = asset.filePath,
                    maxDimension = 1024,
                    modifier = Modifier.fillMaxWidth().height(360.dp),
                    contentDescription = asset.fileName,
                    contentScale = ContentScale.Fit,
                )
                Text(
                    "Provider: ${asset.providerName}\nModel: ${asset.model}\nSize: ${asset.size}\nPath: ${asset.filePath}",
                    style = MaterialTheme.typography.bodySmall,
                )
                message?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
                if (busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Button(
                    onClick = { onSave(asset) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Save to Downloads")
                }
                OutlinedButton(
                    onClick = { onShare(asset) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Share")
                }
                TextButton(
                    onClick = { onDelete(asset) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Delete")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("Close") }
        },
    )
}

@Composable
private fun DownsampledImage(
    filePath: String,
    maxDimension: Int,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val holder = remember(filePath, maxDimension) { BitmapHolder() }
    var bitmap by remember(filePath, maxDimension) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(filePath, maxDimension) { mutableStateOf(false) }

    LaunchedEffect(filePath, maxDimension) {
        failed = false
        var decoded: Bitmap? = null
        try {
            withContext(Dispatchers.IO) {
                decoded = decodeDownsampledBitmap(filePath, maxDimension)
            }
            val decodedBitmap = decoded
            if (decodedBitmap == null) {
                failed = true
            } else {
                holder.bitmap = decodedBitmap
                bitmap = decodedBitmap
            }
        } catch (e: CancellationException) {
            decoded?.let(::recycleBitmap)
            holder.bitmap?.let(::recycleBitmap)
            holder.bitmap = null
            throw e
        } catch (e: Exception) {
            decoded?.let(::recycleBitmap)
            failed = true
        } catch (e: OutOfMemoryError) {
            decoded?.let(::recycleBitmap)
            failed = true
        }
    }

    DisposableEffect(holder) {
        onDispose {
            // Release reference without eager recycle() so an in-flight RenderThread frame cannot crash.
            holder.bitmap = null
        }
    }

    val current = bitmap
    val imageBitmap = remember(current) { current?.asImageBitmap() }
    if (current != null && imageBitmap != null && !current.isRecycled) {
        Image(
            bitmap = imageBitmap,
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale,
        )
    } else if (failed) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text("Preview unavailable", style = MaterialTheme.typography.bodySmall)
        }
    } else {
        Box(modifier, contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(28.dp))
        }
    }
}

private class BitmapHolder {
    var bitmap: Bitmap? = null
}

private fun decodeDownsampledBitmap(filePath: String, maxDimension: Int): Bitmap? {
    val target = maxDimension.coerceAtLeast(64)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(filePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sampleSize = 1
    while (sampleSize < 1024 &&
        (bounds.outWidth / sampleSize > target || bounds.outHeight / sampleSize > target)
    ) {
        sampleSize *= 2
    }
    val options = BitmapFactory.Options().apply {
        inJustDecodeBounds = false
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.RGB_565
    }
    return BitmapFactory.decodeFile(filePath, options)
}

private fun recycleBitmap(bitmap: Bitmap?) {
    if (bitmap != null && !bitmap.isRecycled) {
        try {
            bitmap.recycle()
        } catch (_: Exception) {
        }
    }
}

private fun shareAsset(context: Context, asset: GeneratedAsset) {
    val source = File(asset.filePath)
    if (!source.isFile) throw IOException("Generated image no longer exists")
    val mimeType = mimeTypeFor(asset.fileName)
    // Matches AndroidManifest.xml authority "${applicationId}.fileprovider" (BuildConfig keeps suffixes).
    val authority = "${BuildConfig.APPLICATION_ID}.fileprovider"
    try {
        val uri = FileProvider.getUriForFile(
            context,
            authority,
            source,
        )
        launchImageShare(context, asset, uri, mimeType)
        return
    } catch (_: Exception) {
    }

    val exported = try {
        MediaAssetStore.exportAssetToDownloads(context, asset)
    } catch (_: Exception) {
        null
    }
    if (exported != null) {
        if (exported.startsWith("content://")) {
            try {
                launchImageShare(context, asset, Uri.parse(exported), mimeType)
                return
            } catch (_: Exception) {
            }
        } else {
            try {
                val uri = FileProvider.getUriForFile(
                    context,
                    authority,
                    File(exported),
                )
                launchImageShare(context, asset, uri, mimeType)
                return
            } catch (_: Exception) {
            }
        }
    }

    val fallback = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, asset.fileName)
        putExtra(Intent.EXTRA_TEXT, "Image file: ${asset.filePath}")
    }
    startShareChooser(context, fallback)
}

private fun launchImageShare(context: Context, asset: GeneratedAsset, uri: Uri, mimeType: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, asset.fileName)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        clipData = ClipData.newUri(context.contentResolver, asset.fileName, uri)
    }
    startShareChooser(context, intent)
}

private fun startShareChooser(context: Context, intent: Intent) {
    val chooser = Intent.createChooser(intent, "Share image")
    if (context !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(chooser)
}

private fun mimeTypeFor(fileName: String): String {
    return when (fileName.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        else -> "image/*"
    }
}
