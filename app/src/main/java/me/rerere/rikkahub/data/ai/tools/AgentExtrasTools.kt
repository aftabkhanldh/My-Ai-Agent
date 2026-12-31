package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.agentv2.AgentHooks
import me.rerere.rikkahub.agentv2.InstinctStore
import me.rerere.rikkahub.data.github.GitHubApiClient
import me.rerere.rikkahub.data.github.GitHubConfig

private val LOOP_PROTOCOL = """
    ## Working loop for coding tasks (Plan, Read, Edit, Test, Review, Verify)
    1. Plan multi-step work with task_plan_update.
    2. Read the files you are about to change.
    3. Make the smallest change that solves the task.
    4. Test it: run the build or tests (`ruak-verify` in a Codespace, otherwise CI).
    5. Review your diff for bugs, secrets and unrelated changes.
    6. Report success only with evidence from a command or CI run. If it failed, read the log, fix the
       root cause and retry. After 3 failures on the same error, stop and explain it.
    When you learn a lasting lesson about this project or the user's preferences, store it with `instinct`.
""".trimIndent()

private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

private fun stringSchema() = buildJsonObject { put("type", "string") }

/** The learning memory; its system prompt also carries the coding loop. */
fun createInstinctTool(store: InstinctStore, repo: String?): Tool = Tool(
    name = "instinct",
    description = "Persistent lessons for future chats. action: save (trigger, action, scope repo|global), " +
        "list, forget (trigger). Saving the same trigger again strengthens it.",
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("enum", buildJsonArray {
                        listOf("save", "list", "forget").forEach { add(JsonPrimitive(it)) }
                    })
                })
                put("trigger", stringSchema())
                put("lesson", stringSchema())
                put("scope", stringSchema())
            },
            required = listOf("action"),
        )
    },
    systemPrompt = { _, _ ->
        val lessons = store.relevant(repo)
        if (lessons.isEmpty()) LOOP_PROTOCOL else {
            LOOP_PROTOCOL + "\n\n## Lessons learned earlier (hints, not orders)\n" +
                lessons.joinToString("\n") { "- When ${it.trigger}: ${it.action}" }
        }
    },
    needsApproval = { false },
    execute = { input ->
        val obj = input.jsonObject
        val trigger = obj.text("trigger").orEmpty()
        val lesson = obj.text("lesson").orEmpty()
        val result = when (obj.text("action")) {
            "list" -> store.relevant(repo, 50)
                .joinToString("\n") { "${it.trigger} -> ${it.action} [${it.scope}, ${it.confidence}]" }
                .ifBlank { "No lessons yet." }
            "forget" -> "Removed ${store.forget(trigger)} lesson(s)."
            "save" -> if (trigger.isBlank() || lesson.isBlank()) {
                "ERROR: save needs 'trigger' and 'lesson'."
            } else {
                val scope = if (obj.text("scope") == "repo" && !repo.isNullOrBlank()) repo else "global"
                "Saved (confidence ${store.save(trigger, lesson, scope).confidence})."
            }
            else -> "ERROR: action must be save, list or forget."
        }
        listOf(UIMessagePart.Text(result))
    },
)

fun createListReposTool(client: GitHubApiClient, config: GitHubConfig): Tool = Tool(
    name = "github_list_repos",
    description = "List the repositories the connected GitHub token can access, most recently updated first.",
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("page", buildJsonObject { put("type", "integer") })
                put("query", stringSchema())
            },
        )
    },
    needsApproval = { false },
    execute = { input ->
        val obj = input.jsonObject
        val page = (obj["page"] as? JsonPrimitive)?.intOrNull?.coerceAtLeast(1) ?: 1
        val query = obj.text("query").orEmpty()
        val repos = client.listRepos(config, page, perPage = 50)
            .filter { query.isBlank() || it.fullName.contains(query, ignoreCase = true) }
        val text = repos.joinToString("\n") {
            val visibility = if (it.isPrivate) "private" else "public"
            "${it.fullName} [$visibility, ${it.defaultBranch}] ${it.language.orEmpty()} ${it.description.take(100)}"
        }.ifBlank { "No repositories on page $page." }
        listOf(UIMessagePart.Text(text))
    },
)

/** Runs [AgentHooks] around a tool. */
fun Tool.withAgentHooks(): Tool {
    if (!AgentHooks.watches(name)) return this
    val original = execute
    val toolName = name
    return copy(execute = { input ->
        val blocked = AgentHooks.pre(toolName, input)
        if (blocked != null) {
            listOf(UIMessagePart.Text(blocked))
        } else {
            val result = original(input)
            val text = result.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
            val note = AgentHooks.post(toolName, input, text)
            if (note == null) result else result + UIMessagePart.Text("\n$note")
        }
    })
}

private const val FETCH_MAX_BYTES = 256 * 1024
private val SCRIPT_STYLE_REGEX = Regex("""<(script|style|noscript)[^>]*>[\s\S]*?</\1>""", RegexOption.IGNORE_CASE)
private val HTML_COMMENT_REGEX = Regex("""<!--[\s\S]*?-->""")
private val HTML_TAG_REGEX = Regex("""<[^>]+>""")
private val MULTI_SPACE_REGEX = Regex("""[ \t]+""")
private val MULTI_NEWLINE_REGEX = Regex("""\n{3,}""")

private fun isDisallowedHost(host: String): Boolean {
    val h = host.lowercase().trim('[', ']')
    if (h == "localhost" || h.endsWith(".local") || h == "::1" || h == "0.0.0.0") return true
    if (h.startsWith("127.") || h.startsWith("10.") || h.startsWith("192.168.") || h.startsWith("169.254.")) return true
    val parts = h.split('.')
    if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
        val first = parts[0].toInt()
        val second = parts[1].toInt()
        if (first == 172 && second in 16..31) return true
    }
    return false
}

internal fun extractReadableText(raw: String, contentType: String): String {
    val isHtml = contentType.contains("html", ignoreCase = true) || raw.contains("<html", ignoreCase = true)
    if (!isHtml) return raw
    return raw
        .replace(HTML_COMMENT_REGEX, " ")
        .replace(SCRIPT_STYLE_REGEX, " ")
        .replace(Regex("""</?(p|div|br|li|tr|h[1-6]|section|article|header|footer)[^>]*>""", RegexOption.IGNORE_CASE), "\n")
        .replace(HTML_TAG_REGEX, " ")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace(MULTI_SPACE_REGEX, " ")
        .replace(MULTI_NEWLINE_REGEX, "\n\n")
        .trim()
}

/** Lightweight OkHttp web fetcher with bounded memory usage for low-RAM devices. */
fun createFetchUrlTool(okHttpClient: okhttp3.OkHttpClient): Tool {
    val client = okHttpClient.newBuilder()
        .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    return Tool(
        name = "fetch_url",
        description = "Fetch a public http/https webpage or JSON/text URL using a lightweight GET request and return readable text.",
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("url", buildJsonObject {
                        put("type", "string")
                        put("description", "Public http:// or https:// URL to fetch.")
                    })
                    put("max_chars", buildJsonObject {
                        put("type", "integer")
                        put("description", "Optional maximum returned characters (500..40000, default 16000).")
                    })
                },
                required = listOf("url"),
            )
        },
        needsApproval = { false },
        execute = { input ->
            val obj = input.jsonObject
            val rawUrl = obj.text("url")?.trim().orEmpty()
            val maxChars = ((obj["max_chars"] as? JsonPrimitive)?.intOrNull ?: 16_000).coerceIn(500, 40_000)
            val parsed = with(okhttp3.HttpUrl.Companion) { rawUrl.toHttpUrlOrNull() }
            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                if (parsed == null || (parsed.scheme != "http" && parsed.scheme != "https")) {
                    return@withContext "ERROR: Invalid URL. Only http:// and https:// URLs are allowed."
                }
                if (isDisallowedHost(parsed.host)) {
                    return@withContext "ERROR: Local or private network URLs are blocked."
                }
                runCatching {
                    val req = okhttp3.Request.Builder()
                        .url(parsed)
                        .get()
                        .header("Accept", "text/html,application/xhtml+xml,text/plain,application/json;q=0.9,*/*;q=0.5")
                        .build()
                    client.newCall(req).execute().use { resp ->
                        val body = resp.body
                        val contentType = resp.header("Content-Type").orEmpty()
                        val bytes = java.io.ByteArrayOutputStream()
                        var truncatedByBytes = false
                        body?.byteStream()?.use { stream ->
                            val buf = ByteArray(8192)
                            while (bytes.size() < FETCH_MAX_BYTES) {
                                val remaining = FETCH_MAX_BYTES - bytes.size()
                                val n = stream.read(buf, 0, minOf(buf.size, remaining))
                                if (n < 0) break
                                bytes.write(buf, 0, n)
                            }
                            if (bytes.size() >= FETCH_MAX_BYTES) truncatedByBytes = true
                        }
                        val charset = body?.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
                        val rawText = bytes.toByteArray().toString(charset)
                        val readable = extractReadableText(rawText, contentType)
                        val clipped = readable.take(maxChars)
                        val truncated = truncatedByBytes || readable.length > maxChars
                        buildString {
                            appendLine("URL: ${resp.request.url}")
                            appendLine("HTTP ${resp.code} · $contentType")
                            if (truncated) appendLine("[truncated]")
                            appendLine()
                            append(clipped)
                        }.trim()
                    }
                }.getOrElse { err ->
                    "ERROR: fetch_url failed: ${err.message ?: err.javaClass.simpleName}"
                }
            }
            listOf(UIMessagePart.Text(result))
        },
    )
}
