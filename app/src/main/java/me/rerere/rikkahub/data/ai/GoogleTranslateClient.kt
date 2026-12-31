package me.rerere.rikkahub.data.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import me.rerere.common.http.await
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale

private const val ENDPOINT = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&dt=t"
private const val MAX_CHARS = 4500

/**
 * Keyless Google Translate web endpoint. It is unofficial and may be rate limited,
 * so callers must keep a fallback.
 */
class GoogleTranslateClient(private val client: OkHttpClient) {
    /** Returns null when this language is better handled by the model (e.g. Hinglish). */
    fun targetCode(locale: Locale): String? = when {
        locale.script == "Latn" && locale.language == "hi" -> null
        locale.language == "zh" -> if (locale.country == "TW") "zh-TW" else "zh-CN"
        else -> locale.language.takeIf { it.isNotBlank() }
    }

    suspend fun translate(text: String, target: String): String {
        // Long inputs go to the fallback model rather than being split mid-sentence.
        require(text.length <= MAX_CHARS) { "Text too long for Google Translate" }
        val request = Request.Builder()
            .url("$ENDPOINT&tl=$target")
            .post(FormBody.Builder().add("q", text).build())
            .build()
        return client.newCall(request).await().use { response ->
            check(response.isSuccessful) { "Google Translate HTTP ${response.code}" }
            parseGoogleTranslation(response.body.string())
        }
    }
}

internal fun parseGoogleTranslation(body: String): String {
    val root = Json.parseToJsonElement(body) as JsonArray
    val segments = root.first() as JsonArray
    return segments.joinToString("") { segment ->
        ((segment as JsonArray).firstOrNull() as? JsonPrimitive)?.contentOrNull.orEmpty()
    }.also { check(it.isNotBlank()) { "Empty translation" } }
}
