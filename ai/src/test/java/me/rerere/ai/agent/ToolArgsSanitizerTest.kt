package me.rerere.ai.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolArgsSanitizerTest {
    private val sampleSchema = InputSchema.Obj(
        properties = buildJsonObject {
            put("paths", buildJsonObject { put("type", "array") })
            put("meta", buildJsonObject { put("type", "object") })
            put("recursive", buildJsonObject { put("type", "boolean") })
            put("limit", buildJsonObject { put("type", "integer") })
            put("ratio", buildJsonObject { put("type", "number") })
            put("message", buildJsonObject { put("type", "string") })
        },
        required = listOf("paths"),
    )

    @Test
    fun coercesStringToArrayAndPrimitiveTypes() {
        val raw = """{"paths":"README.md","recursive":"true","limit":"10","ratio":"1.5","message":42}"""
        val res = ToolArgsSanitizer.sanitize(raw, sampleSchema)
        assertTrue(res is ToolArgsSanitizer.Result.Ok)
        val ok = res as ToolArgsSanitizer.Result.Ok
        assertTrue(ok.coerced)
        val obj = ok.element.jsonObject
        val paths = obj["paths"] as JsonArray
        assertEquals(1, paths.size)
        assertEquals("README.md", paths[0].jsonPrimitive.content)
        assertEquals(JsonPrimitive(true), obj["recursive"])
        assertEquals(JsonPrimitive(10L), obj["limit"])
        assertEquals(JsonPrimitive(1.5), obj["ratio"])
        assertEquals("42", obj["message"]?.jsonPrimitive?.content)
    }

    @Test
    fun parsesFencedJsonTrailingCommaAndStringifiedJsonArrayAndObject() {
        val raw = """
            ```json
            {
              "paths": "[\"a.kt\", \"b.kt\"]",
              "meta": "{\"branch\":\"feat/test\"}",
            }
            ```
        """.trimIndent()
        val res = ToolArgsSanitizer.sanitize(raw, sampleSchema)
        assertTrue(res is ToolArgsSanitizer.Result.Ok)
        val obj = (res as ToolArgsSanitizer.Result.Ok).element.jsonObject
        val paths = obj["paths"] as JsonArray
        assertEquals(listOf("a.kt", "b.kt"), paths.map { it.jsonPrimitive.content })
        assertEquals("feat/test", obj["meta"]?.jsonObject?.get("branch")?.jsonPrimitive?.content)
    }

    @Test
    fun unwrapsDoubleEncodedJsonObjectString() {
        val raw = "\"{\\\"paths\\\":[\\\"src/Main.kt\\\"]}\""
        val res = ToolArgsSanitizer.sanitize(raw, sampleSchema)
        assertTrue(res is ToolArgsSanitizer.Result.Ok)
        val paths = (res as ToolArgsSanitizer.Result.Ok).element.jsonObject["paths"] as JsonArray
        assertEquals("src/Main.kt", paths[0].jsonPrimitive.content)
    }

    @Test
    fun extractsBalancedObjectFromNoisyModelText() {
        val raw = "Sure! Calling tool now: {\"paths\": [\"build.gradle.kts\"]} thanks."
        val res = ToolArgsSanitizer.sanitize(raw, sampleSchema)
        assertTrue(res is ToolArgsSanitizer.Result.Ok)
        val paths = (res as ToolArgsSanitizer.Result.Ok).element.jsonObject["paths"] as JsonArray
        assertEquals("build.gradle.kts", paths[0].jsonPrimitive.content)
    }

    @Test
    fun returnsStructuredErrorForMalformedJsonOrMissingRequired() {
        val broken = ToolArgsSanitizer.sanitize("{not valid json at all", sampleSchema)
        assertTrue(broken is ToolArgsSanitizer.Result.Invalid)
        assertTrue((broken as ToolArgsSanitizer.Result.Invalid).expectedSchema.contains("paths"))

        val missing = ToolArgsSanitizer.sanitize("{}", sampleSchema)
        assertTrue(missing is ToolArgsSanitizer.Result.Invalid)
        assertTrue((missing as ToolArgsSanitizer.Result.Invalid).reason.contains("paths"))
    }

    @Test
    fun handlesNoSchemaEmptyInputCleanly() {
        val res = ToolArgsSanitizer.sanitize("   ", null)
        assertTrue(res is ToolArgsSanitizer.Result.Ok)
    }
}
