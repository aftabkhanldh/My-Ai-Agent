package me.rerere.rikkahub.agentv2

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * Small persistent "lessons learned" memory, after the instinct idea in affaan-m/ECC (MIT):
 * a trigger, what to do then, and a confidence that grows when the lesson repeats.
 */
data class Instinct(
    val trigger: String,
    val action: String,
    /** "global" or an owner/repo name. */
    val scope: String,
    val confidence: Float,
)

class InstinctStore(private val file: File) {
    @Synchronized
    fun all(): List<Instinct> = runCatching {
        Json.parseToJsonElement(file.readText()).jsonArray.mapNotNull { element ->
            val o = element.jsonObject
            fun text(key: String) = (o[key] as? JsonPrimitive)?.contentOrNull
            Instinct(
                trigger = text("trigger") ?: return@mapNotNull null,
                action = text("action") ?: return@mapNotNull null,
                scope = text("scope") ?: "global",
                confidence = (o["confidence"] as? JsonPrimitive)?.floatOrNull ?: START,
            )
        }
    }.getOrDefault(emptyList())

    /** Saving a known trigger again strengthens it and takes the newest action. */
    @Synchronized
    fun save(trigger: String, action: String, scope: String): Instinct {
        val cleanTrigger = clean(trigger)
        val items = all()
        val old = items.firstOrNull { it.scope == scope && it.trigger.equals(cleanTrigger, ignoreCase = true) }
        val next = Instinct(
            trigger = cleanTrigger,
            action = clean(action),
            scope = scope,
            confidence = old?.let { (it.confidence + STEP).coerceAtMost(MAX_CONFIDENCE) } ?: START,
        )
        write((items - listOfNotNull(old).toSet() + next).sortedByDescending { it.confidence }.take(CAPACITY))
        return next
    }

    @Synchronized
    fun forget(trigger: String): Int {
        val items = all()
        val kept = items.filterNot { it.trigger.equals(clean(trigger), ignoreCase = true) }
        if (kept.size != items.size) write(kept)
        return items.size - kept.size
    }

    fun relevant(repo: String?, limit: Int = 20): List<Instinct> =
        all().filter { it.scope == "global" || it.scope == repo }
            .sortedByDescending { it.confidence }
            .take(limit)

    private fun clean(text: String) = text.replace(Regex("\\s+"), " ").trim().take(MAX_CHARS)

    private fun write(items: List<Instinct>) {
        val json: List<JsonObject> = items.map {
            buildJsonObject {
                put("trigger", it.trigger)
                put("action", it.action)
                put("scope", it.scope)
                put("confidence", it.confidence)
            }
        }
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(buildJsonArray { json.forEach { add(it) } }.toString())
        if (!tmp.renameTo(file)) {
            file.writeText(tmp.readText())
            tmp.delete()
        }
    }

    companion object {
        private const val START = 0.6f
        private const val STEP = 0.1f
        private const val MAX_CONFIDENCE = 0.95f
        private const val CAPACITY = 200
        private const val MAX_CHARS = 240
    }
}
