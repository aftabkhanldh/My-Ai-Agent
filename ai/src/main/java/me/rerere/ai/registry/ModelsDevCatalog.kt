package me.rerere.ai.registry

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.ModelAbility
import java.io.InputStream
import java.io.OutputStream

/** Token pricing in USD per 1,000,000 tokens. */
@Serializable
data class ModelPricing(
    val input: Double,
    val output: Double,
    @SerialName("cache_read")
    val cacheRead: Double? = null,
    @SerialName("cache_write")
    val cacheWrite: Double? = null,
)

class ModelInfo(
    val inputModalities: Set<Modality>,
    val outputModalities: Set<Modality>,
    val abilities: Set<ModelAbility>,
    val contextLength: Int?,
    val pricing: ModelPricing? = null,
)

/**
 * Model capability, context window, and real pricing catalog sourced from models.dev (https://models.dev/api.json).
 */
class ModelsDevCatalog private constructor(
    private val providers: Map<String, ModelsDevProvider>,
) {
    private val index: Map<String, ModelInfo> = buildIndex(providers)
    private val providerIndex: Map<String, Map<String, ModelPricing>> = buildProviderPricingIndex(providers)

    val size: Int get() = index.size

    fun find(modelId: String): ModelInfo? {
        val id = modelId.trim().lowercase()
        if (id.isEmpty()) return null
        val name = id.substringAfterLast('/')
        return index[id]
            ?: index[id.substringBefore(':')]
            ?: index[name]
            ?: index[name.substringBefore(':')]
    }

    fun findPricing(modelId: String, providerHint: String? = null): ModelPricing? {
        val id = modelId.trim().lowercase()
        if (id.isEmpty()) return null
        val name = id.substringAfterLast('/')
        val hint = providerHint?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (hint != null) {
            val map = providerIndex[hint]
            if (map != null) {
                val exact = map[id]
                    ?: map[id.substringBefore(':')]
                    ?: map[name]
                    ?: map[name.substringBefore(':')]
                if (exact != null) return exact
            }
        }
        return find(modelId)?.pricing
    }

    @OptIn(ExperimentalSerializationApi::class)
    fun encodeTo(output: OutputStream) {
        json.encodeToStream(providers, output)
    }

    companion object {
        @OptIn(ExperimentalSerializationApi::class)
        fun decode(input: InputStream): ModelsDevCatalog {
            val providers = json.decodeFromStream<Map<String, ModelsDevProvider>>(input)
            return ModelsDevCatalog(providers.mapValues { (_, provider) -> provider.slim() })
        }
    }
}

private val json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
}

@Serializable
private data class ModelsDevProvider(
    val models: Map<String, ModelsDevModel> = emptyMap(),
) {
    fun slim() = copy(models = models.mapValues { (_, model) -> model.slim() })
}

@Serializable
private data class ModelsDevModel(
    val modalities: ModelsDevModalities = ModelsDevModalities(),
    @SerialName("tool_call")
    val toolCall: Boolean = false,
    val reasoning: Boolean = false,
    val limit: ModelsDevLimit? = null,
    val cost: ModelPricing? = null,
    @SerialName("canonical_model_id")
    val canonicalModelId: String? = null,
) {
    fun slim() = copy(
        modalities = ModelsDevModalities(
            input = modalities.input.filter { it in USED_MODALITIES },
            output = modalities.output.filter { it in USED_MODALITIES },
        ),
        limit = limit?.takeIf { it.context != null },
        cost = cost?.sanitized(),
    )
}

private fun ModelPricing.sanitized(): ModelPricing? {
    if (!input.isFinite() || input < 0.0) return null
    if (!output.isFinite() || output < 0.0) return null
    return ModelPricing(
        input = input,
        output = output,
        cacheRead = cacheRead?.takeIf { it.isFinite() && it >= 0.0 },
        cacheWrite = cacheWrite?.takeIf { it.isFinite() && it >= 0.0 },
    )
}

@Serializable
private data class ModelsDevModalities(
    val input: List<String> = listOf("text"),
    val output: List<String> = listOf("text"),
)

@Serializable
private data class ModelsDevLimit(
    val context: Int? = null,
)

private val USED_MODALITIES = setOf("text", "image")

private fun median(values: List<Double>): Double? {
    if (values.isEmpty()) return null
    val sorted = values.sorted()
    val mid = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2.0
}

private class Votes {
    var total = 0
    var imageInput = 0
    var imageOutput = 0
    var tool = 0
    var reasoning = 0
    val contexts = HashMap<Int, Int>()
    val inputPrices = mutableListOf<Double>()
    val outputPrices = mutableListOf<Double>()
    val cacheReadPrices = mutableListOf<Double>()
    val cacheWritePrices = mutableListOf<Double>()

    fun add(model: ModelsDevModel) {
        total += 1
        if ("image" in model.modalities.input) imageInput += 1
        if ("image" in model.modalities.output) imageOutput += 1
        if (model.toolCall) tool += 1
        if (model.reasoning) reasoning += 1
        model.limit?.context?.takeIf { it > 0 }?.let { contexts.merge(it, 1, Int::plus) }
        model.cost?.sanitized()?.let { pricing ->
            inputPrices += pricing.input
            outputPrices += pricing.output
            pricing.cacheRead?.let { cacheReadPrices += it }
            pricing.cacheWrite?.let { cacheWritePrices += it }
        }
    }

    private fun majority(count: Int) = count * 2 >= total

    fun toModelInfo(): ModelInfo {
        val input = median(inputPrices)
        val output = median(outputPrices)
        val pricing = if (input != null && output != null) {
            ModelPricing(
                input = input,
                output = output,
                cacheRead = median(cacheReadPrices),
                cacheWrite = median(cacheWritePrices),
            )
        } else {
            null
        }
        return ModelInfo(
            inputModalities = if (majority(imageInput)) setOf(Modality.TEXT, Modality.IMAGE) else setOf(Modality.TEXT),
            outputModalities = if (majority(imageOutput)) setOf(Modality.TEXT, Modality.IMAGE) else setOf(Modality.TEXT),
            abilities = buildSet {
                if (majority(tool)) add(ModelAbility.TOOL)
                if (majority(reasoning)) add(ModelAbility.REASONING)
            },
            contextLength = contexts.maxWithOrNull(compareBy({ it.value }, { it.key }))?.key,
            pricing = pricing,
        )
    }
}

private fun buildProviderPricingIndex(
    providers: Map<String, ModelsDevProvider>,
): Map<String, Map<String, ModelPricing>> {
    val result = HashMap<String, Map<String, ModelPricing>>()
    for ((providerKey, provider) in providers) {
        val map = HashMap<String, ModelPricing>()
        for ((id, model) in provider.models) {
            val pricing = model.cost?.sanitized() ?: continue
            val lower = id.lowercase()
            map[lower] = pricing
            map.putIfAbsent(lower.substringAfterLast('/'), pricing)
            model.canonicalModelId?.lowercase()?.let {
                map.putIfAbsent(it, pricing)
                map.putIfAbsent(it.substringAfterLast('/'), pricing)
            }
        }
        if (map.isNotEmpty()) {
            result[providerKey.lowercase()] = map
        }
    }
    return result
}

private fun buildIndex(providers: Map<String, ModelsDevProvider>): Map<String, ModelInfo> {
    val votes = HashMap<String, Votes>()
    for (provider in providers.values) {
        for ((id, model) in provider.models) {
            val keys = buildSet {
                val lower = id.lowercase()
                add(lower)
                add(lower.substringAfterLast('/'))
                model.canonicalModelId?.lowercase()?.let {
                    add(it)
                    add(it.substringAfterLast('/'))
                }
            }
            for (key in keys) {
                if (key.isNotEmpty()) votes.getOrPut(key, ::Votes).add(model)
            }
        }
    }
    return votes.mapValues { (_, it) -> it.toModelInfo() }
}
