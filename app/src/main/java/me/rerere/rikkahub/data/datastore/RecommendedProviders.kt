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
import me.rerere.ai.provider.ProviderSetting
import kotlin.uuid.Uuid

val RECOMMENDED_PROVIDERS: List<ProviderSetting> = listOf(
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
