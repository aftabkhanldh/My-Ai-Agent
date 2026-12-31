package me.rerere.rikkahub.data.ai.tools

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.media.MediaProviderEngine
import me.rerere.rikkahub.data.media.MediaProviderStore
import okhttp3.OkHttpClient

fun createGenerateImageTool(context: Context, okHttpClient: OkHttpClient): Tool {
    val appContext = context.applicationContext
    val store = MediaProviderStore.getInstance(appContext)
    val engine = MediaProviderEngine(okHttpClient)
    return Tool(
        name = "generate_image",
        description = """
            Generate an image from a text prompt using the configured image provider.
            Use this only when the user explicitly asks for image generation.
            The optional size uses WIDTHxHEIGHT, for example 1024x1024.
            The optional provider_id selects a provider from Media Hub; otherwise the active provider is used.
            Return the saved asset path, filename, provider, model, and size to the user.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("prompt", buildJsonObject {
                        put("type", "string")
                        put("description", "Text description of the image to generate.")
                    })
                    put("size", buildJsonObject {
                        put("type", "string")
                        put("description", "Optional image size in WIDTHxHEIGHT format.")
                    })
                    put("provider_id", buildJsonObject {
                        put("type", "string")
                        put("description", "Optional configured MediaProviderConfig id.")
                    })
                },
                required = listOf("prompt"),
            )
        },
        execute = { args ->
            val payload = try {
                val params = args.jsonObject
                val prompt = (params["prompt"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (prompt.isEmpty()) {
                    buildJsonObject {
                        put("status", "error")
                        put("message", "prompt is required.")
                    }
                } else {
                    val size = (params["size"] as? JsonPrimitive)?.contentOrNull
                        ?.trim()?.takeIf { it.isNotEmpty() }
                    val providerId = (params["provider_id"] as? JsonPrimitive)?.contentOrNull
                        ?.trim()?.takeIf { it.isNotEmpty() }
                    val config = if (providerId != null) {
                        store.providerById(providerId)
                    } else {
                        store.activeProvider()
                    }
                    if (config == null) {
                        val message = if (providerId != null) {
                            "Provider '$providerId' was not found. Configure it in Media Hub or choose another provider_id."
                        } else {
                            "No active image provider is configured. Open Media Hub, add a provider, and set it active."
                        }
                        buildJsonObject {
                            put("status", "error")
                            put("message", message)
                        }
                    } else {
                        val asset = engine.generateImage(appContext, config, prompt, size)
                        buildJsonObject {
                            put("status", "success")
                            put("message", "Image generated and saved.")
                            put("asset_id", asset.id)
                            put("file_name", asset.fileName)
                            put("file_path", asset.filePath)
                            put("provider", asset.providerName)
                            put("model", asset.model)
                            put("size", asset.size)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                buildJsonObject {
                    put("status", "error")
                    put("message", e.message?.take(1000) ?: e.javaClass.simpleName)
                }
            }
            listOf(UIMessagePart.Text(payload.toString()))
        },
    )
}
