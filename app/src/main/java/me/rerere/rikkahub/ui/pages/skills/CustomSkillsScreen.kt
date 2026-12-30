package me.rerere.rikkahub.ui.pages.skills

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.skills.AgentSkillEntry
import me.rerere.rikkahub.data.skills.CustomSkillStore

@Composable
fun CustomSkillsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember(context) { CustomSkillStore.getInstance(context) }
    val skills by store.skills.collectAsState()
    val scope = rememberCoroutineScope()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var filterIndex by rememberSaveable { mutableIntStateOf(0) }
    var showEditor by remember { mutableStateOf(false) }
    var editorSkill by remember { mutableStateOf<AgentSkillEntry?>(null) }
    var previewSkill by remember { mutableStateOf<AgentSkillEntry?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var pasteName by rememberSaveable { mutableStateOf("") }
    var pasteMarkdown by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(Unit) {
        try {
            withContext(Dispatchers.IO) { store.reload(context) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            statusMessage = e.message?.take(500) ?: e.javaClass.simpleName
        }
    }

    val filterOptions = listOf("All", "Enabled", "Built-in", "Custom")
    val filteredSkills = remember(skills, searchQuery, filterIndex) {
        skills.filter { skill ->
            val matchesSearch = searchQuery.isBlank() ||
                skill.name.contains(searchQuery, ignoreCase = true) ||
                skill.description.contains(searchQuery, ignoreCase = true) ||
                skill.tags.any { it.contains(searchQuery, ignoreCase = true) }
            val matchesFilter = when (filterIndex) {
                1 -> skill.enabled
                2 -> skill.builtIn
                3 -> !skill.builtIn
                else -> true
            }
            matchesSearch && matchesFilter
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            try {
                val imported = withContext(Dispatchers.IO) {
                    store.importFromUri(context, uri)
                }
                statusMessage = "Imported ${imported.size} skill(s): ${imported.joinToString { it.name }}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                statusMessage = "Import failed: ${e.message?.take(500) ?: e.javaClass.simpleName}"
            } finally {
                busy = false
            }
        }
    }

    fun saveSkill(draft: AgentSkillEntry) {
        scope.launch {
            busy = true
            try {
                val saved = withContext(Dispatchers.IO) {
                    store.saveCustomSkill(context, draft)
                }
                showEditor = false
                editorSkill = null
                statusMessage = "Saved ${saved.name}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                statusMessage = "Could not save: ${e.message?.take(500) ?: e.javaClass.simpleName}"
            } finally {
                busy = false
            }
        }
    }

    Column(modifier.fillMaxSize().padding(16.dp)) {
        Text("Custom Agent Skills", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        TabRow(selectedTabIndex = selectedTab) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("Library") },
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("Paste Import") },
            )
        }
        Spacer(Modifier.height(8.dp))
        if (selectedTab == 0) {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Search skills") },
                        singleLine = true,
                    )
                    LazyRow(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(count = filterOptions.size) { index ->
                            FilterChip(
                                selected = filterIndex == index,
                                onClick = { filterIndex = index },
                                label = { Text(filterOptions[index]) },
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                editorSkill = null
                                showEditor = true
                            },
                            enabled = !busy,
                        ) {
                            Text("+ Create Skill")
                        }
                        OutlinedButton(
                            onClick = {
                                importLauncher.launch(
                                    arrayOf(
                                        "text/markdown",
                                        "text/plain",
                                        "application/zip",
                                        "application/x-zip-compressed",
                                        "application/octet-stream",
                                    )
                                )
                            },
                            enabled = !busy,
                        ) {
                            Text("Import SKILL.md / ZIP")
                        }
                    }
                    if (busy) {
                        Text("Working...", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (filteredSkills.isEmpty()) {
                    item {
                        Text(
                            "No skills match this view. Create one, import a file, or paste Markdown.",
                            modifier = Modifier.padding(vertical = 24.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                items(filteredSkills, key = { it.id }) { skill ->
                    SkillCard(
                        skill = skill,
                        busy = busy,
                        onToggle = { enabled ->
                            scope.launch {
                                busy = true
                                try {
                                    withContext(Dispatchers.IO) {
                                        store.setEnabled(context, skill.id, enabled)
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    statusMessage = e.message?.take(500) ?: e.javaClass.simpleName
                                } finally {
                                    busy = false
                                }
                            }
                        },
                        onPreview = { previewSkill = skill },
                        onEdit = {
                            editorSkill = if (skill.builtIn) {
                                skill.copy(id = "", builtIn = false)
                            } else {
                                skill
                            }
                            showEditor = true
                        },
                        onDelete = {
                            scope.launch {
                                busy = true
                                try {
                                    val deleted = withContext(Dispatchers.IO) {
                                        store.deleteCustomSkill(context, skill.id)
                                    }
                                    statusMessage = if (deleted) "Deleted ${skill.name}" else "Could not delete ${skill.name}"
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    statusMessage = e.message?.take(500) ?: e.javaClass.simpleName
                                } finally {
                                    busy = false
                                }
                            }
                        },
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Paste a complete SKILL.md document, or plain Markdown with a fallback name.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = pasteName,
                    onValueChange = { pasteName = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Fallback name") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = pasteMarkdown,
                    onValueChange = { pasteMarkdown = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 260.dp),
                    label = { Text("Markdown instructions") },
                    maxLines = 18,
                )
                Button(
                    onClick = {
                        if (pasteMarkdown.isBlank()) {
                            statusMessage = "Paste some Markdown first."
                            return@Button
                        }
                        scope.launch {
                            busy = true
                            try {
                                val imported = withContext(Dispatchers.IO) {
                                    store.importFromMarkdown(
                                        context,
                                        pasteMarkdown,
                                        pasteName.ifBlank { "pasted-skill" },
                                    )
                                }
                                pasteMarkdown = ""
                                statusMessage = "Imported ${imported.name}"
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                statusMessage = "Import failed: ${e.message?.take(500) ?: e.javaClass.simpleName}"
                            } finally {
                                busy = false
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (busy) "Importing..." else "Import Pasted Skill")
                }
            }
        }
        statusMessage?.let {
            Text(
                it,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    if (showEditor) {
        SkillEditorDialog(
            initial = editorSkill,
            busy = busy,
            onDismiss = {
                if (!busy) {
                    showEditor = false
                    editorSkill = null
                }
            },
            onSave = { draft -> saveSkill(draft) },
        )
    }

    previewSkill?.let { skill ->
        SkillPreviewDialog(
            skill = skill,
            onDismiss = { previewSkill = null },
        )
    }
}

@Composable
private fun SkillCard(
    skill: AgentSkillEntry,
    busy: Boolean,
    onToggle: (Boolean) -> Unit,
    onPreview: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(skill.name, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.padding(horizontal = 6.dp))
                        Surface(
                            color = if (skill.builtIn) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.primaryContainer
                            },
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Text(
                                if (skill.builtIn) "Built-in" else "Custom",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                    Text(
                        skill.description,
                        modifier = Modifier.padding(top = 4.dp),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(
                    checked = skill.enabled,
                    onCheckedChange = onToggle,
                    enabled = !busy,
                )
            }
            if (skill.tags.isNotEmpty()) {
                Text(
                    skill.tags.joinToString(" · ") { "#${it}" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onPreview, enabled = !busy) { Text("Preview") }
                TextButton(onClick = onEdit, enabled = !busy) { Text("Edit") }
                if (!skill.builtIn) {
                    TextButton(onClick = onDelete, enabled = !busy) { Text("Delete") }
                }
            }
        }
    }
}

@Composable
private fun SkillEditorDialog(
    initial: AgentSkillEntry?,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (AgentSkillEntry) -> Unit,
) {
    val key = initial?.id ?: "new-skill"
    var name by remember(key) { mutableStateOf(initial?.name.orEmpty()) }
    var description by remember(key) { mutableStateOf(initial?.description.orEmpty()) }
    var tags by remember(key) { mutableStateOf(initial?.tags?.joinToString(", ").orEmpty()) }
    var content by remember(key) { mutableStateOf(initial?.content.orEmpty()) }
    var error by remember(key) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Create Skill" else "Edit Skill") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Name") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Description") },
                    maxLines = 3,
                )
                OutlinedTextField(
                    value = tags,
                    onValueChange = { tags = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Tags (comma separated)") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp),
                    label = { Text("Full Markdown instructions") },
                    maxLines = 14,
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanName = name.trim()
                    val cleanDescription = description.trim()
                    if (cleanName.isEmpty()) {
                        error = "Name is required."
                    } else if (cleanDescription.isEmpty()) {
                        error = "Description is required."
                    } else {
                        val base = initial ?: AgentSkillEntry(
                            id = "",
                            name = cleanName,
                            description = cleanDescription,
                            content = content,
                        )
                        onSave(
                            base.copy(
                                name = cleanName,
                                description = cleanDescription,
                                content = content,
                                tags = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() },
                                builtIn = false,
                            )
                        )
                    }
                },
                enabled = !busy,
            ) {
                Text(if (busy) "Saving..." else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") }
        },
    )
}

@Composable
private fun SkillPreviewDialog(
    skill: AgentSkillEntry,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(skill.name) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(skill.description, style = MaterialTheme.typography.bodyMedium)
                if (skill.tags.isNotEmpty()) {
                    Text(skill.tags.joinToString(", "), style = MaterialTheme.typography.labelSmall)
                }
                Text(
                    skill.content,
                    modifier = Modifier.fillMaxWidth(),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
