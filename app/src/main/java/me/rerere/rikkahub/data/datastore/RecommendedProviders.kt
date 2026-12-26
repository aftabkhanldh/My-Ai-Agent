package me.rerere.rikkahub.data.datastore

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderSetting
import kotlin.uuid.Uuid

val RECOMMENDED_PROVIDERS: List<ProviderSetting> = listOf(
    ProviderSetting.OpenAI(
        id = Uuid.parse("0f4f5c1a-7e3e-4b3b-9c2a-1e8b3d7f2a10"),
        name = "xKiro",
        baseUrl = "https://api.xkiro.com/v1",
        apiKey = "",
        enabled = true,
        models = listOf(
            Model(
                id = Uuid.parse("0f4f5c1a-7e3e-4b3b-9c2a-1e8b3d7f2b01"),
                modelId = "qwen/qwen3.8-max:free",
                displayName = "Qwen 3.8 Max (Free)",
                abilities = listOf(ModelAbility.TOOL, ModelAbility.REASONING),
                contextLength = 262_144,
            ),
            Model(
                id = Uuid.parse("0f4f5c1a-7e3e-4b3b-9c2a-1e8b3d7f2b02"),
                modelId = "qwen/qwen3.8-omni-flash:free",
                displayName = "Qwen 3.8 Omni Flash (Free)",
                inputModalities = listOf(Modality.TEXT, Modality.IMAGE),
                abilities = listOf(ModelAbility.TOOL),
                contextLength = 262_144,
            ),
        ),
        description = {
            FullDescription(
                text = "1-tap preset for xKiro OpenAI-compatible gateway with Qwen 3.8 Max & Omni Flash preloaded. Paste your xKiro API key to start coding.",
                DescriptionLink(prefix = "API URL: ", text = "https://api.xkiro.com/v1", url = "https://api.xkiro.com"),
            )
        },
        shortDescription = { ShortDescription("xKiro · Qwen 3.8 Max & Omni Flash (free)") },
    ),
    ProviderSetting.OpenAI(
        id = Uuid.parse("0f4f5c1a-7e3e-4b3b-9c2a-1e8b3d7f2a11"),
        name = "FreeModel",
        baseUrl = "https://api.freemodel.dev/v1",
        apiKey = "",
        enabled = true,
        models = listOf(
            Model(
                id = Uuid.parse("0f4f5c1a-7e3e-4b3b-9c2a-1e8b3d7f2b03"),
                modelId = "GPT-6.2 Astra",
                displayName = "GPT-6.2 Astra",
                abilities = listOf(ModelAbility.TOOL, ModelAbility.REASONING),
                contextLength = 200_000,
            ),
        ),
        description = {
            FullDescription(
                text = "Editable OpenAI-compatible preset preloaded with GPT-6.2 Astra. Update the Base URL and API key to match your FreeModel endpoint.",
            )
        },
        shortDescription = { ShortDescription("FreeModel · Editable Base URL + GPT-6.2 Astra") },
    ),
    ProviderSetting.Bedrock(
        id = Uuid.parse("0f4f5c1a-7e3e-4b3b-9c2a-1e8b3d7f2a12"),
        name = "AWS Bedrock",
        region = "us-east-1",
        useBearerToken = true,
        apiKey = "",
        enabled = true,
        description = {
            FullDescription(
                text = "Amazon Bedrock Runtime ready for Bearer token (Bedrock API key) or IAM SigV4 credentials later.",
            )
        },
        shortDescription = { ShortDescription("Amazon Bedrock (Bearer token / SigV4)") },
    ),
    ProviderSetting.Claude(
        id = Uuid.parse("0f4f5c1a-7e3e-4b3b-9c2a-1e8b3d7f2a13"),
        name = "Custom Anthropic Compatible",
        baseUrl = "https://api.xkiro.com/v1",
        apiKey = "",
        enabled = true,
        description = {
            FullDescription(
                text = "Connect any Anthropic Messages-compatible endpoint or gateway.",
            )
        },
        shortDescription = { ShortDescription("Custom Anthropic-compatible endpoint") },
    ),
    ProviderSetting.OpenAI(
        id = Uuid.parse("0f4f5c1a-7e3e-4b3b-9c2a-1e8b3d7f2a01"),
        name = "Groq",
        baseUrl = "https://api.groq.com/openai/v1",
        apiKey = "",
        enabled = true,
        description = {
            FullDescription(
                text = "Fast OpenAI-compatible inference API.",
                DescriptionLink(prefix = "Docs: ", text = "https://console.groq.com", url = "https://console.groq.com"),
            )
        },
        shortDescription = { ShortDescription("Fast OpenAI-compatible inference") },
    ),
    ProviderSetting.OpenAI(
        id = Uuid.parse("0f4f5c1a-7e3e-4b3b-9c2a-1e8b3d7f2a02"),
        name = "Mistral AI",
        baseUrl = "https://api.mistral.ai/v1",
        apiKey = "",
        enabled = true,
        description = {
            FullDescription(
                text = "Mistral and Codestral models via OpenAI-compatible API.",
                DescriptionLink(prefix = "Console: ", text = "https://console.mistral.ai", url = "https://console.mistral.ai"),
            )
        },
        shortDescription = { ShortDescription("Mistral & Codestral models") },
    ),
    ProviderSetting.OpenAI(
        id = Uuid.parse("0f4f5c1a-7e3e-4b3b-9c2a-1e8b3d7f2a03"),
        name = "Together AI",
        baseUrl = "https://api.together.xyz/v1",
        apiKey = "",
        enabled = true,
        description = {
            FullDescription(
                text = "Open-weights models hosted on an OpenAI-compatible endpoint.",
                DescriptionLink(prefix = "Website: ", text = "https://api.together.ai", url = "https://api.together.ai"),
            )
        },
        shortDescription = { ShortDescription("Open-weights model hosting") },
    ),
    ProviderSetting.OpenAI(
        id = Uuid.parse("0f4f5c1a-7e3e-4b3b-9c2a-1e8b3d7f2a04"),
        name = "Fireworks AI",
        baseUrl = "https://api.fireworks.ai/inference/v1",
        apiKey = "",
        enabled = true,
        description = {
            FullDescription(
                text = "Low-latency OpenAI-compatible API for coding and general models.",
                DescriptionLink(prefix = "Website: ", text = "https://fireworks.ai", url = "https://fireworks.ai"),
            )
        },
        shortDescription = { ShortDescription("Low-latency open model API") },
    ),
    ProviderSetting.OpenAI(
        id = Uuid.parse("0f4f5c1a-7e3e-4b3b-9c2a-1e8b3d7f2a05"),
        name = "Ollama (Local)",
        baseUrl = "http://localhost:11434/v1",
        apiKey = "",
        enabled = true,
        description = {
            FullDescription(
                text = "Connect to a local or LAN Ollama server using its OpenAI-compatible endpoint.",
            )
        },
        shortDescription = { ShortDescription("Local Ollama server (no key needed)") },
    ),
)

private data class DescriptionLink(
    val prefix: String = "",
    val text: String,
    val url: String,
)

@Composable
private fun FullDescription(text: String, vararg links: DescriptionLink) {
    val linkColor = MaterialTheme.colorScheme.primary
    Text(
        text = buildAnnotatedString {
            append(text)
            links.forEach { link ->
                appendLine()
                append(link.prefix)
                withLink(LinkAnnotation.Url(link.url)) {
                    withStyle(SpanStyle(linkColor)) {
                        append(link.text)
                    }
                }
            }
        }
    )
}

@Composable
private fun ShortDescription(text: String) {
    Text(
        text = text,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}
