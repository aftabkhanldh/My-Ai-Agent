package me.rerere.rikkahub.data.skills

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.util.Locale
import java.util.zip.ZipInputStream

/** A reusable skill with its Markdown instructions stored separately from its frontmatter. */
data class AgentSkillEntry(
    val id: String,
    val name: String,
    val description: String,
    val content: String,
    val enabled: Boolean = true,
    val builtIn: Boolean = false,
    val tags: List<String> = emptyList(),
)

/** Serializes an entry back to a portable SKILL.md document. */
fun AgentSkillEntry.toSkillMarkdown(): String = CustomSkillMarkdown.serialize(this)

/** Parses and serializes the small, portable SKILL.md representation used by this store. */
object CustomSkillMarkdown {
    private const val DEFAULT_NAME = "custom-skill"
    private const val DEFAULT_DESCRIPTION = "Imported custom agent skill."
    private const val MAX_MARKDOWN_CHARS = 1_000_000
    private val frontmatterEnd = Regex("(?m)^---[ \\t]*\\r?$")

    fun parse(
        rawMarkdown: String,
        fallbackName: String = DEFAULT_NAME,
        fallbackDescription: String = DEFAULT_DESCRIPTION,
        id: String = "",
        builtIn: Boolean = false,
    ): AgentSkillEntry {
        require(rawMarkdown.length <= MAX_MARKDOWN_CHARS) { "SKILL.md is too large" }
        val raw = rawMarkdown.removePrefix("\uFEFF")
        val cleanFallbackName = fallbackName.trim()
            .removeSuffix(".md")
            .removeSuffix(".txt")
            .ifBlank { DEFAULT_NAME }
        if (!raw.startsWith("---")) {
            return AgentSkillEntry(
                id = id.ifBlank { safeSkillId(cleanFallbackName) },
                name = cleanFallbackName,
                description = fallbackDescription.ifBlank { DEFAULT_DESCRIPTION },
                content = raw.trim(),
                builtIn = builtIn,
            )
        }
        require(hasFrontmatterEnd(raw)) { "SKILL.md frontmatter is not closed" }
        val frontmatter = SkillFrontmatterParser.parse(raw)
        require(frontmatter.toMap().isNotEmpty()) { "Invalid SKILL.md frontmatter" }
        val name = frontmatter["name"]?.trim()?.takeIf { it.isNotEmpty() } ?: cleanFallbackName
        val description = frontmatter["description"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackDescription.ifBlank { DEFAULT_DESCRIPTION }
        val tags = frontmatter.getList("tags").ifEmpty {
            frontmatter["tags"].orEmpty()
                .split(',')
                .map { it.trim().removeSurrounding("\"").removeSurrounding("'") }
                .filter { it.isNotEmpty() }
        }
        return AgentSkillEntry(
            id = id.ifBlank { safeSkillId(name) },
            name = name,
            description = description,
            content = SkillFrontmatterParser.extractBody(raw).trim(),
            builtIn = builtIn,
            tags = tags.distinct(),
        )
    }

    fun serialize(entry: AgentSkillEntry): String {
        require(entry.name.isNotBlank()) { "Skill name is required" }
        require(entry.description.isNotBlank()) { "Skill description is required" }
        val values = linkedMapOf<String, Any?>(
            "name" to entry.name.trim(),
            "description" to entry.description.trim(),
        )
        val tags = entry.tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (tags.isNotEmpty()) values["tags"] = tags
        return SkillFrontmatterParser.compose(values, entry.content)
    }

    private fun hasFrontmatterEnd(raw: String): Boolean {
        val firstNewline = raw.indexOf('\n')
        if (firstNewline < 0) return false
        return frontmatterEnd.containsMatchIn(raw.substring(firstNewline + 1))
    }
}

fun parseSkillMarkdown(
    rawMarkdown: String,
    fallbackName: String = "custom-skill",
): AgentSkillEntry = CustomSkillMarkdown.parse(rawMarkdown, fallbackName)

/**
 * A lightweight, self-contained skill library. Built-in assets are never written to;
 * custom entries are stored as bounded Markdown files and toggles live in preferences.
 * File and ZIP methods are synchronous so callers can invoke them on Dispatchers.IO.
 */
class CustomSkillStore private constructor(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val _skills = MutableStateFlow<List<AgentSkillEntry>>(emptyList())

    val skills: StateFlow<List<AgentSkillEntry>> = _skills.asStateFlow()
    val entries: StateFlow<List<AgentSkillEntry>> get() = skills

    init {
        reload(appContext)
    }

    @Synchronized
    fun reload(context: Context): List<AgentSkillEntry> {
        val currentContext = context.applicationContext ?: context
        val loaded = mutableListOf<AgentSkillEntry>()
        loaded.addAll(readBuiltInSkills(currentContext))
        loaded.addAll(readCustomSkills(currentContext))
        val unique = loaded.distinctBy { it.id }
            .map { applyEnabledPreference(it) }
            .sortedWith(compareBy({ it.name.lowercase(Locale.ROOT) }, { it.id }))
        _skills.value = unique
        return unique
    }

    @Synchronized
    fun saveCustomSkill(context: Context, entry: AgentSkillEntry): AgentSkillEntry {
        require(!entry.builtIn) { "Built-in skills are read-only" }
        val currentContext = context.applicationContext ?: context
        val name = entry.name.trim()
        val description = entry.description.trim()
        require(name.isNotEmpty()) { "Skill name is required" }
        require(description.isNotEmpty()) { "Skill description is required" }
        val body = extractBodyIfDocument(entry.content, name)
        val hasExplicitId = entry.id.isNotBlank()
        val requestedId = entry.id.trim().ifBlank { safeSkillId(name) }
        val safeId = safeSkillId(requestedId)
        val directory = customDirectory(currentContext)
        val target = File(directory, "$safeId.md")
        val alreadyCustom = target.isFile || _skills.value.any { !it.builtIn && it.id == safeId }
        val id = if (hasExplicitId && alreadyCustom) safeId else uniqueCustomId(directory, safeId)
        val saved = AgentSkillEntry(
            id = id,
            name = name,
            description = description,
            content = body,
            enabled = entry.enabled,
            builtIn = false,
            tags = entry.tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        )
        val markdown = saved.toSkillMarkdown()
        require(markdown.toByteArray(Charsets.UTF_8).size <= MAX_SKILL_BYTES) { "SKILL.md is too large" }
        writeAtomically(File(directory, "$id.md"), markdown)
        preferences.edit().putBoolean(enabledKey(id), saved.enabled).apply()
        reload(currentContext)
        return _skills.value.first { it.id == id }
    }

    @Synchronized
    fun saveCustomSkill(
        context: Context,
        name: String,
        description: String,
        content: String,
        tags: List<String> = emptyList(),
        id: String = "",
        enabled: Boolean = true,
    ): AgentSkillEntry = saveCustomSkill(
        context,
        AgentSkillEntry(
            id = id,
            name = name,
            description = description,
            content = content,
            enabled = enabled,
            tags = tags,
        ),
    )

    @Synchronized
    fun importFromMarkdown(
        context: Context,
        rawMarkdown: String,
        fallbackName: String,
    ): AgentSkillEntry {
        val parsed = CustomSkillMarkdown.parse(rawMarkdown, fallbackName)
        return saveCustomSkill(context, parsed.copy(id = "", builtIn = false, enabled = true))
    }

    @Synchronized
    fun importFromUri(context: Context, uri: Uri): List<AgentSkillEntry> {
        val currentContext = context.applicationContext ?: context
        val displayName = queryDisplayName(currentContext, uri)
        val fallbackName = displayName.substringBeforeLast('.', displayName)
            .trim()
            .ifBlank { "imported-skill" }
        val input = currentContext.contentResolver.openInputStream(uri)
            ?: throw IOException("Could not open $uri")
        val pending = input.use { stream ->
            val pushback = PushbackInputStream(stream, 4)
            val header = ByteArray(4)
            var count = 0
            while (count < header.size) {
                val read = pushback.read(header, count, header.size - count)
                if (read < 0) break
                if (read == 0) continue
                count += read
            }
            if (count > 0) pushback.unread(header, 0, count)
            val isZip = displayName.lowercase(Locale.ROOT).endsWith(".zip") ||
                (count >= 2 && header[0] == 0x50.toByte() && header[1] == 0x4B.toByte())
            if (isZip) {
                readZipSkills(pushback)
            } else {
                val raw = readCappedText(pushback, MAX_SKILL_BYTES)
                listOf(PendingSkill(raw, fallbackName))
            }
        }
        val parsed = pending.map { item ->
            CustomSkillMarkdown.parse(item.rawMarkdown, item.fallbackName)
                .copy(id = "", builtIn = false, enabled = true)
        }
        require(parsed.isNotEmpty()) { "No SKILL.md files found in the selected file" }
        return parsed.map { saveCustomSkill(currentContext, it) }
    }

    @Synchronized
    fun setEnabled(context: Context, id: String, enabled: Boolean) {
        if (_skills.value.none { it.id == id }) return
        preferences.edit().putBoolean(enabledKey(id), enabled).apply()
        _skills.value = _skills.value.map { skill ->
            if (skill.id == id) skill.copy(enabled = enabled) else skill
        }
    }

    @Synchronized
    fun deleteCustomSkill(context: Context, id: String): Boolean {
        val skill = _skills.value.firstOrNull { it.id == id } ?: return false
        if (skill.builtIn || safeSkillId(id) != id) return false
        val currentContext = context.applicationContext ?: context
        val directory = customDirectory(currentContext).canonicalFile
        val target = File(directory, "$id.md").canonicalFile
        if (target.parentFile != directory || !target.isFile) return false
        if (!target.delete()) return false
        preferences.edit().remove(enabledKey(id)).apply()
        _skills.value = _skills.value.filterNot { it.id == id }
        return true
    }

    /** Builds a bounded, XML-safe prompt containing only enabled skills. */
    fun buildActiveSkillsPrompt(maxChars: Int = 12_000): String {
        require(maxChars > 0) { "maxChars must be greater than zero" }
        val enabled = _skills.value.filter { it.enabled }
            .sortedWith(compareBy({ it.name.lowercase(Locale.ROOT) }, { it.id }))
        if (enabled.isEmpty()) return ""
        val header = "<agent_skills>\n"
        val footer = "</agent_skills>\n"
        if (maxChars <= header.length + footer.length) return header.take(maxChars)
        val output = StringBuilder(header)
        for (skill in enabled) {
            val prefix = buildString {
                append("<skill id=\"").append(escapeXml(skill.id)).append("\">\n")
                append("<name>").append(escapeXml(skill.name)).append("</name>\n")
                append("<description>").append(escapeXml(skill.description)).append("</description>\n")
                append("<instructions>\n")
            }
            val suffix = "\n</instructions>\n</skill>\n"
            val remaining = maxChars - footer.length - output.length
            if (remaining < prefix.length + suffix.length + 1) continue
            val bodyBudget = remaining - prefix.length - suffix.length
            val escapedFull = escapeXml(skill.content)
            val bodyToAdd = if (escapedFull.length <= bodyBudget) {
                escapedFull
            } else if (bodyBudget <= 3) {
                continue
            } else {
                var end = minOf(skill.content.length, bodyBudget - 3)
                var candidate = escapeXml(skill.content.take(end))
                while (end > 0 && candidate.length + 3 > bodyBudget) {
                    end = (end * 3) / 4
                    candidate = escapeXml(skill.content.take(end))
                }
                if (candidate.isEmpty()) continue
                "$candidate..."
            }
            output.append(prefix).append(bodyToAdd).append(suffix)
        }
        if (output.length + footer.length <= maxChars) output.append(footer)
        return output.toString().take(maxChars)
    }

    private fun readBuiltInSkills(context: Context): List<AgentSkillEntry> {
        val root = "builtin_skills"
        val children = context.assets.list(root).orEmpty().sorted()
        val result = mutableListOf<AgentSkillEntry>()
        for (child in children) {
            val path = "$root/$child/SKILL.md"
            val raw = try {
                context.assets.open(path).use { readCappedText(it, MAX_SKILL_BYTES) }
            } catch (_: FileNotFoundException) {
                continue
            } catch (_: IOException) {
                continue
            }
            try {
                result += CustomSkillMarkdown.parse(
                    raw,
                    fallbackName = child,
                    id = "builtin:$child",
                    builtIn = true,
                )
            } catch (_: IllegalArgumentException) {
                // A malformed optional asset must not make the whole library unavailable.
            }
        }
        return result
    }

    private fun readCustomSkills(context: Context): List<AgentSkillEntry> {
        val directory = customDirectory(context)
        val files = directory.listFiles { file ->
            file.isFile && file.extension.equals("md", ignoreCase = true)
        }?.sortedBy { it.name } ?: return emptyList()
        val result = mutableListOf<AgentSkillEntry>()
        var totalBytes = 0
        for (file in files.take(MAX_CUSTOM_SKILLS)) {
            val id = file.nameWithoutExtension
            if (safeSkillId(id) != id) continue
            try {
                val bytes = file.inputStream().buffered().use { readCappedBytes(it, MAX_SKILL_BYTES) }
                if (totalBytes + bytes.size > MAX_CUSTOM_TOTAL_BYTES) break
                totalBytes += bytes.size
                val raw = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
                result += CustomSkillMarkdown.parse(raw, fallbackName = id, id = id)
            } catch (_: Exception) {
                // Ignore an unreadable or malformed custom file while keeping other skills usable.
            }
        }
        return result
    }

    private fun applyEnabledPreference(skill: AgentSkillEntry): AgentSkillEntry {
        val key = enabledKey(skill.id)
        return if (preferences.contains(key)) {
            skill.copy(enabled = preferences.getBoolean(key, skill.enabled))
        } else {
            skill
        }
    }

    private fun uniqueCustomId(directory: File, desired: String): String {
        var candidate = desired
        var suffix = 2
        while (File(directory, "$candidate.md").exists() ||
            _skills.value.any { !it.builtIn && it.id == candidate }
        ) {
            candidate = "$desired-${suffix++}"
        }
        return candidate
    }

    private fun customDirectory(context: Context): File {
        return File(context.filesDir, CUSTOM_DIRECTORY_NAME).apply {
            if (!exists() && !mkdirs()) throw IOException("Could not create custom_skills directory")
        }
    }

    private fun writeAtomically(target: File, value: String) {
        val directory = target.parentFile ?: throw IOException("Missing skill directory")
        if (!directory.exists() && !directory.mkdirs()) throw IOException("Could not create skill directory")
        val temporary = File(directory, ".${target.name}.tmp")
        try {
            temporary.outputStream().buffered().use {
                it.write(value.toByteArray(Charsets.UTF_8))
            }
            if (target.exists() && !target.delete()) throw IOException("Could not replace skill")
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                temporary.delete()
            }
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    private fun extractBodyIfDocument(content: String, fallbackName: String): String {
        val trimmed = content.trim()
        if (!trimmed.startsWith("---")) return content
        return try {
            CustomSkillMarkdown.parse(trimmed, fallbackName).content
        } catch (_: IllegalArgumentException) {
            content
        }
    }

    private fun readZipSkills(input: InputStream): List<PendingSkill> {
        val result = mutableListOf<PendingSkill>()
        ZipInputStream(input.buffered()).use { zip ->
            var entryCount = 0
            var totalBytes = 0
            while (true) {
                val entry = zip.nextEntry ?: break
                entryCount++
                if (entryCount > MAX_ZIP_ENTRIES) throw IOException("ZIP contains too many entries")
                if (!isSafeZipEntry(entry.name)) throw IOException("Unsafe ZIP entry: ${entry.name}")
                val normalizedName = entry.name.replace('\\', '/')
                if (!entry.isDirectory && normalizedName.substringAfterLast('/') == "SKILL.md") {
                    val bytes = readCappedBytes(zip, MAX_SKILL_BYTES)
                    totalBytes += bytes.size
                    if (totalBytes > MAX_ZIP_TOTAL_BYTES) throw IOException("ZIP is too large")
                    val folder = normalizedName.substringBeforeLast('/', "")
                        .substringAfterLast('/')
                        .ifBlank { "imported-skill" }
                    result += PendingSkill(
                        rawMarkdown = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF"),
                        fallbackName = folder,
                    )
                }
                zip.closeEntry()
            }
        }
        if (result.isEmpty()) throw IOException("No SKILL.md files found in ZIP")
        return result
    }

    private fun isSafeZipEntry(name: String): Boolean {
        if (name.isBlank() || name.contains('\u0000')) return false
        if (name.startsWith('/') || name.startsWith('\\')) return false
        val normalized = name.replace('\\', '/')
        if (normalized.substringBefore('/').endsWith(':')) return false
        return normalized.split('/').none { it == ".." }
    }

    private fun readCappedText(input: InputStream, maxBytes: Int): String {
        return readCappedBytes(input, maxBytes).toString(Charsets.UTF_8).removePrefix("\uFEFF")
    }

    private fun readCappedBytes(input: InputStream, maxBytes: Int): ByteArray {
        val output = ByteArrayOutputStream(minOf(maxBytes, 8192))
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count == 0) continue
            if (total + count > maxBytes) throw IOException("File exceeds $maxBytes bytes")
            output.write(buffer, 0, count)
            total += count
        }
        return output.toByteArray()
    }

    private fun queryDisplayName(context: Context, uri: Uri): String {
        var cursor: Cursor? = null
        val displayName = try {
            cursor = context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )
            val currentCursor = cursor
            if (currentCursor?.moveToFirst() == true) {
                val index = currentCursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) currentCursor.getString(index) else null
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            cursor?.close()
        }
        return displayName?.trim().orEmpty().ifBlank { uri.lastPathSegment.orEmpty() }
    }

    private fun enabledKey(id: String): String = "enabled:$id"

    private data class PendingSkill(val rawMarkdown: String, val fallbackName: String)

    companion object {
        private const val PREFERENCES_NAME = "custom_agent_skill_store"
        private const val CUSTOM_DIRECTORY_NAME = "custom_skills"
        private const val MAX_SKILL_BYTES = 1_000_000
        private const val MAX_CUSTOM_SKILLS = 100
        private const val MAX_CUSTOM_TOTAL_BYTES = 8_000_000
        private const val MAX_ZIP_ENTRIES = 100
        private const val MAX_ZIP_TOTAL_BYTES = 8_000_000

        @Volatile
        private var instance: CustomSkillStore? = null

        @JvmStatic
        fun getInstance(context: Context): CustomSkillStore {
            return instance ?: synchronized(this) {
                instance ?: CustomSkillStore(context.applicationContext ?: context).also { instance = it }
            }
        }
    }
}

private fun safeSkillId(value: String): String {
    val normalized = value.trim().lowercase(Locale.ROOT)
        .replace(Regex("[^a-z0-9_-]+"), "-")
        .trim('-', '_')
        .take(64)
    return normalized.ifEmpty { "skill" }
}

private fun escapeXml(value: String): String = buildString(value.length) {
    for (character in value) {
        when (character) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> append(character)
        }
    }
}
