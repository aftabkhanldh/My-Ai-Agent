// Fetches https://models.dev/api.json and writes a slim snapshot (capabilities, context window, and real pricing)
// into app assets. Keep in sync with ai module ModelsDevCatalog.
// Usage: bun tools/models-dev/update.ts

const OUTPUT = `${import.meta.dir}/../../app/src/main/assets/models_dev.json`;
const USED_MODALITIES = new Set(["text", "image"]);

type Cost = {
  input?: number | null;
  output?: number | null;
  cache_read?: number | null;
  cache_write?: number | null;
};

type Model = {
  modalities?: { input?: string[]; output?: string[] };
  tool_call?: boolean | null;
  reasoning?: boolean | null;
  limit?: { context?: number | null };
  cost?: Cost | null;
  canonical_model_id?: string | null;
};

function sanitizeCost(cost?: Cost | null): Record<string, number> | undefined {
  if (!cost) return undefined;
  if (typeof cost.input !== "number" || !Number.isFinite(cost.input) || cost.input < 0) return undefined;
  if (typeof cost.output !== "number" || !Number.isFinite(cost.output) || cost.output < 0) return undefined;
  const out: Record<string, number> = {
    input: cost.input,
    output: cost.output,
  };
  if (typeof cost.cache_read === "number" && Number.isFinite(cost.cache_read) && cost.cache_read >= 0) {
    out.cache_read = cost.cache_read;
  }
  if (typeof cost.cache_write === "number" && Number.isFinite(cost.cache_write) && cost.cache_write >= 0) {
    out.cache_write = cost.cache_write;
  }
  return out;
}

const response = await fetch("https://models.dev/api.json");
if (!response.ok) throw new Error(`models.dev responded ${response.status}`);
const api = (await response.json()) as Record<string, { models?: Record<string, Model> }>;

const slim: Record<string, { models: Record<string, unknown> }> = {};
let count = 0;
let pricedCount = 0;
for (const [providerId, provider] of Object.entries(api)) {
  const models: Record<string, unknown> = {};
  for (const [modelId, model] of Object.entries(provider.models ?? {})) {
    const cost = sanitizeCost(model.cost);
    if (cost) pricedCount += 1;
    models[modelId] = {
      modalities: {
        input: (model.modalities?.input ?? ["text"]).filter((it) => USED_MODALITIES.has(it)),
        output: (model.modalities?.output ?? ["text"]).filter((it) => USED_MODALITIES.has(it)),
      },
      ...(model.tool_call ? { tool_call: true } : {}),
      ...(model.reasoning ? { reasoning: true } : {}),
      ...(model.limit?.context ? { limit: { context: model.limit.context } } : {}),
      ...(cost ? { cost } : {}),
      ...(model.canonical_model_id ? { canonical_model_id: model.canonical_model_id } : {}),
    };
    count += 1;
  }
  slim[providerId] = { models };
}

const bytes = await Bun.write(OUTPUT, JSON.stringify(slim));
console.log(`${Object.keys(slim).length} providers, ${count} models (${pricedCount} priced), ${bytes} bytes -> ${OUTPUT}`);
