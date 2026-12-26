/* RUAK AGENT — Standalone Web App (Zero Build Step, Vercel Ready)
 * All chats/settings stay locally in IndexedDB/localStorage.
 * No backend server, no fake data, no dummy buttons.
 */

const DB_NAME = "ai_coder_web_db";
const DB_VERSION = 1;
const SETTINGS_KEY = "ai_coder_settings_v1";
const PRICING_CACHE_KEY = "ai_coder_models_dev_cache_v1";
const THEME_KEY = "ai_coder_theme";
const PROTECTED_BRANCHES = new Set(["main", "master", "trunk"]);
const SECRET_RULES = [
  { name: "GitHub Token", re: /\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{20,}\b/ },
  { name: "GitHub Fine-Grained PAT", re: /\bgithub_pat_[A-Za-z0-9_]{22,}\b/ },
  { name: "OpenAI/Anthropic Key", re: /\bsk-(?:proj-|ant-|live-|test-)?[A-Za-z0-9_-]{20,}\b/ },
  { name: "AWS Access Key", re: /\b(?:AKIA|ASIA)[0-9A-Z]{16}\b/ },
  { name: "Google API Key", re: /\bAIza[0-9A-Za-z_-]{35}\b/ },
  { name: "Private Key", re: /-----BEGIN (?:RSA |EC |DSA |OPENSSH |PGP )?PRIVATE KEY-----/ },
];

const state = {
  db: null,
  conversations: [],
  activeChatId: null,
  settings: loadSettings(),
  pricingMap: loadCachedPricing(),
  attachments: [],
  stagedByChat: new Map(), // chatId -> Map<path, change>
  reposCache: [],
  abortController: null,
  renderRaf: null,
  openReasoningIds: new Set(),
  branchLoadSeq: 0,
};

function defaultSettings() {
  return {
    providers: [],
    activeProviderId: "",
    modelId: "",
    reasoningEffort: "auto",
    temperature: 0.2,
    maxTokens: 4096,
    customInputCost: "",
    customOutputCost: "",
    systemPrompt:
      "You are a careful, senior coding assistant. When GitHub tools are attached, inspect files first, stage edits locally, show clear diffs, never push directly to main/master, and always wait for user approval before committing or opening a PR.",
    github: {
      token: "",
      login: "",
      name: "",
      apiBaseUrl: "https://api.github.com",
    },
  };
}

function loadSettings() {
  try {
    const raw = localStorage.getItem(SETTINGS_KEY);
    if (!raw) return defaultSettings();
    const parsed = JSON.parse(raw);
    return {
      ...defaultSettings(),
      ...parsed,
      github: { ...defaultSettings().github, ...(parsed.github || {}) },
    };
  } catch {
    return defaultSettings();
  }
}

function saveSettings() {
  localStorage.setItem(SETTINGS_KEY, JSON.stringify(state.settings));
  updateSidebarFooter();
}

function loadCachedPricing() {
  try {
    const raw = localStorage.getItem(PRICING_CACHE_KEY);
    if (!raw) return {};
    const parsed = JSON.parse(raw);
    return parsed?.models || {};
  } catch {
    return {};
  }
}

async function fetchModelsDevPricing(force = false) {
  try {
    const raw = localStorage.getItem(PRICING_CACHE_KEY);
    if (!force && raw) {
      const parsed = JSON.parse(raw);
      if (parsed.fetchedAt && Date.now() - parsed.fetchedAt < 24 * 60 * 60 * 1000) {
        state.pricingMap = parsed.models || {};
        return;
      }
    }
    const resp = await fetch("https://models.dev/api.json");
    if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
    const data = await resp.json();
    const models = {};
    for (const [providerId, provider] of Object.entries(data)) {
      if (!provider || typeof provider !== "object" || !provider.models) continue;
      for (const [mId, meta] of Object.entries(provider.models)) {
        const c = meta?.cost;
        if (c && typeof c.input === "number" && typeof c.output === "number") {
          models[`${providerId}/${mId}`] = {
            input: c.input,
            output: c.output,
            cacheRead: typeof c.cache_read === "number" ? c.cache_read : null,
            source: `models.dev (${providerId})`,
          };
          if (!models[mId]) {
            models[mId] = {
              input: c.input,
              output: c.output,
              cacheRead: typeof c.cache_read === "number" ? c.cache_read : null,
              source: `models.dev (${providerId})`,
            };
          }
        }
      }
    }
    state.pricingMap = models;
    localStorage.setItem(PRICING_CACHE_KEY, JSON.stringify({ fetchedAt: Date.now(), models }));
    if (force) toast(`Refreshed pricing for ${Object.keys(models).length} models.`);
  } catch (err) {
    if (force) toast(`Pricing refresh failed (CORS or offline): ${err.message}`);
  }
}

function getPricingForModel(modelId, providerType) {
  const customIn = parseFloat(state.settings.customInputCost);
  const customOut = parseFloat(state.settings.customOutputCost);
  if (!Number.isNaN(customIn) && !Number.isNaN(customOut) && modelId === state.settings.modelId) {
    return { input: customIn, output: customOut, cacheRead: null, source: "custom" };
  }
  if (!modelId) return null;
  const hint =
    providerType === "anthropic" ? "anthropic" : providerType === "gemini" ? "google" : "openai";
  return state.pricingMap[`${hint}/${modelId}`] || state.pricingMap[modelId] || null;
}

function estimateCost(usage, modelId, providerType) {
  if (!usage) return null;
  const price = getPricingForModel(modelId, providerType);
  if (!price) return null;
  const promptTok = usage.promptTokens || 0;
  const completionTok = usage.completionTokens || 0;
  const usd = (promptTok / 1e6) * price.input + (completionTok / 1e6) * price.output;
  return { usd, source: price.source, rate: price };
}

function formatUsd(usd) {
  if (usd == null || Number.isNaN(usd)) return "—";
  if (usd < 0.0001 && usd > 0) return "<$0.0001";
  if (usd < 0.01) return `$${usd.toFixed(4)}`;
  return `$${usd.toFixed(3)}`;
}

function formatTokens(n) {
  if (n >= 1e6) return `${(n / 1e6).toFixed(2)}M`;
  if (n >= 1e3) return `${(n / 1e3).toFixed(1)}K`;
  return String(n || 0);
}

/* ---------- IndexedDB ---------- */
function openDb() {
  return new Promise((resolve, reject) => {
    const req = indexedDB.open(DB_NAME, DB_VERSION);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains("conversations")) {
        db.createObjectStore("conversations", { keyPath: "id" });
      }
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
}

async function dbGetAllConversations() {
  return new Promise((resolve, reject) => {
    const tx = state.db.transaction("conversations", "readonly");
    const req = tx.objectStore("conversations").getAll();
    req.onsuccess = () =>
      resolve((req.result || []).sort((a, b) => (b.updatedAt || 0) - (a.updatedAt || 0)));
    req.onerror = () => reject(req.error);
  });
}

async function dbSaveConversation(conv) {
  conv.updatedAt = Date.now();
  return new Promise((resolve, reject) => {
    const tx = state.db.transaction("conversations", "readwrite");
    tx.objectStore("conversations").put(conv);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
  });
}

async function dbDeleteConversation(id) {
  return new Promise((resolve, reject) => {
    const tx = state.db.transaction("conversations", "readwrite");
    tx.objectStore("conversations").delete(id);
    tx.oncomplete = () => resolve();
    tx.onerror = () => reject(tx.error);
  });
}

/* ---------- Helpers ---------- */
const $ = (id) => document.getElementById(id);

function uid() {
  return crypto.randomUUID ? crypto.randomUUID() : `id-${Date.now()}-${Math.random().toString(16).slice(2)}`;
}

function esc(str) {
  return String(str ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

function formatInlineMarkdown(text) {
  const inlineCodes = [];
  const sentinel = `\u0000IC${Math.random().toString(36).slice(2, 8)}_`;
  let out = text.replace(/`([^`\n]+)`/g, (_, code) => {
    const idx = inlineCodes.length;
    inlineCodes.push(`<code>${code}</code>`);
    return `${sentinel}${idx}\u0000`;
  });
  out = out
    .replace(/\[([^\]]+)\]\((https?:\/\/[^\s)]+)\)/g, (_, label, url) => `<a href="${url}" target="_blank" rel="noopener noreferrer">${label}</a>`)
    .replace(/\*\*([^*]+)\*\*/g, "<strong>$1</strong>")
    .replace(/(^|[^*\w])\*([^*\n]+)\*(?!\*)/g, "$1<em>$2</em>");
  inlineCodes.forEach((html, idx) => {
    out = out.replace(`${sentinel}${idx}\u0000`, () => html);
  });
  return out;
}

function renderMarkdown(md) {
  const escaped = esc(md || "").replace(/\r\n/g, "\n");
  const blocks = [];
  const sentinel = `\u0000CB${Math.random().toString(36).slice(2, 8)}_`;

  const makeCodeBlock = (rawLang, code) => {
    const lang = /^[\w-]+$/.test(rawLang || "") ? rawLang : "text";
    const idx = blocks.length;
    const body = code.replace(/\n$/, "");
    blocks.push(
      `<div class="code-block-wrap"><div class="code-block-head"><span>${esc(lang)}</span><button type="button" class="copy-code-btn">Copy</button></div><pre><code class="lang-${esc(lang)}">${body}</code></pre></div>`
    );
    return `\n${sentinel}${idx}\u0000\n`;
  };

  let withPlaceholders = escaped.replace(/```([\w-]*)\n([\s\S]*?)```/g, (_, lang, code) =>
    makeCodeBlock(lang, code)
  );
  // Handle an unclosed trailing code fence smoothly while streaming.
  withPlaceholders = withPlaceholders.replace(/```([\w-]*)\n([\s\S]*)$/, (_, lang, code) =>
    makeCodeBlock(lang, code)
  );

  const lines = withPlaceholders.split("\n");
  const out = [];
  let inList = false;
  let paraLines = [];

  const flushPara = () => {
    if (!paraLines.length) return;
    out.push(`<p>${paraLines.map((l) => formatInlineMarkdown(l)).join("<br>")}</p>`);
    paraLines = [];
  };
  const closeList = () => {
    if (!inList) return;
    out.push("</ul>");
    inList = false;
  };

  const blockLineRe = new RegExp(`^${sentinel}(\\d+)\\u0000$`);
  for (const line of lines) {
    const trimmed = line.trim();
    const blockMatch = trimmed.match(blockLineRe);
    if (blockMatch) {
      flushPara();
      closeList();
      out.push(blocks[Number(blockMatch[1])]);
      continue;
    }
    if (!trimmed) {
      flushPara();
      closeList();
      continue;
    }
    const h3 = line.match(/^### (.+)$/);
    const h2 = line.match(/^## (.+)$/);
    const h1 = line.match(/^# (.+)$/);
    const bq = line.match(/^&gt; ?(.*)$/);
    const li = line.match(/^[-*] (.+)$/);
    if (h3 || h2 || h1) {
      flushPara();
      closeList();
      const tag = h3 ? "h4" : h2 ? "h3" : "h2";
      out.push(`<${tag}>${formatInlineMarkdown((h3 || h2 || h1)[1])}</${tag}>`);
    } else if (bq) {
      flushPara();
      closeList();
      out.push(`<blockquote>${formatInlineMarkdown(bq[1])}</blockquote>`);
    } else if (li) {
      flushPara();
      if (!inList) {
        out.push("<ul>");
        inList = true;
      }
      out.push(`<li>${formatInlineMarkdown(li[1])}</li>`);
    } else {
      closeList();
      paraLines.push(line);
    }
  }
  flushPara();
  closeList();
  return out.join("");
}

let toastTimer;
function toast(msg) {
  const el = $("toast");
  el.textContent = msg;
  el.classList.add("show");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => el.classList.remove("show"), 3200);
}

function getActiveChat() {
  return state.conversations.find((c) => c.id === state.activeChatId) || null;
}

function getActiveProvider() {
  return (
    state.settings.providers.find((p) => p.id === state.settings.activeProviderId) ||
    state.settings.providers[0] ||
    null
  );
}

function isProtectedBranch(branch, defaultBranch) {
  const b = (branch || "").trim().toLowerCase();
  if (!b) return true;
  if (PROTECTED_BRANCHES.has(b)) return true;
  if (defaultBranch && b === defaultBranch.trim().toLowerCase()) return true;
  return false;
}

function scanSecrets(changes) {
  const findings = [];
  for (const ch of changes) {
    if (ch.type === "delete") continue;
    const lines = (ch.newContent || "").split("\n");
    lines.forEach((line, idx) => {
      for (const rule of SECRET_RULES) {
        if (rule.re.test(line)) {
          findings.push(`${ch.path}:${idx + 1} (${rule.name})`);
        }
      }
    });
  }
  return findings;
}

function computeSimpleDiff(oldText, newText, path) {
  const a = (oldText || "").split("\n");
  const b = (newText || "").split("\n");
  // Simple LCS-lite line diff for clear browser previews without external deps
  const maxLen = Math.max(a.length, b.length);
  const out = [`--- a/${path}`, `+++ b/${path}`];
  let adds = 0;
  let dels = 0;
  let i = 0;
  let j = 0;
  while (i < a.length || j < b.length) {
    if (i < a.length && j < b.length && a[i] === b[j]) {
      out.push(` ${a[i]}`);
      i++;
      j++;
    } else if (j < b.length && (i >= a.length || a.slice(i, i + 4).indexOf(b[j]) === -1)) {
      out.push(`+${b[j]}`);
      adds++;
      j++;
    } else if (i < a.length) {
      out.push(`-${a[i]}`);
      dels++;
      i++;
    } else if (maxLen === 0) {
      break;
    }
  }
  return { diff: out.join("\n"), additions: adds, deletions: dels };
}

function renderDiffHtml(diff) {
  return diff
    .split("\n")
    .map((line) => {
      const cls =
        line.startsWith("+") && !line.startsWith("+++")
          ? "diff-add"
          : line.startsWith("-") && !line.startsWith("---")
            ? "diff-del"
            : line.startsWith("@@")
              ? "diff-hunk"
              : "";
      return `<div class="diff-line ${cls}">${esc(line || " ")}</div>`;
    })
    .join("");
}

function getStagedMap(chatId) {
  if (!state.stagedByChat.has(chatId)) state.stagedByChat.set(chatId, new Map());
  return state.stagedByChat.get(chatId);
}

/* ---------- GitHub API ---------- */
async function ghFetch(path, options = {}, tokenOverride = null) {
  const token = (tokenOverride ?? state.settings.github.token)?.trim();
  const base = (state.settings.github.apiBaseUrl || "https://api.github.com").trim().replace(/\/+$/, "");
  if (!token) throw new Error("GitHub token not configured.");
  const resp = await fetch(`${base}${path}`, {
    ...options,
    headers: {
      Accept: options.accept || "application/vnd.github+json",
      Authorization: `Bearer ${token}`,
      "X-GitHub-Api-Version": "2022-11-28",
      ...(options.body ? { "Content-Type": "application/json" } : {}),
      ...(options.headers || {}),
    },
  });
  const text = await resp.text();
  if (!resp.ok) {
    let msg = text;
    try {
      msg = JSON.parse(text).message || text;
    } catch {}
    throw new Error(`GitHub HTTP ${resp.status}: ${msg}`);
  }
  return text ? JSON.parse(text) : null;
}

function decodeBase64Utf8(b64) {
  const clean = (b64 || "").replace(/\s/g, "");
  const bin = atob(clean);
  const bytes = Uint8Array.from(bin, (c) => c.charCodeAt(0));
  return new TextDecoder().decode(bytes);
}

function encodePath(path) {
  return path
    .replace(/^\/+/, "")
    .split("/")
    .map((s) => encodeURIComponent(s))
    .join("/");
}

async function ghCommitAtomic(repo, branch, defaultBranch, message, changes) {
  if (!changes.length) throw new Error("No staged changes to commit.");
  if (isProtectedBranch(branch, defaultBranch)) {
    throw new Error(`Direct commits to '${branch}' are blocked. Create a feature branch first.`);
  }
  const secrets = scanSecrets(changes);
  if (secrets.length) {
    throw new Error(`Commit blocked by secret scanner: ${secrets.join(", ")}`);
  }
  const [owner, name] = repo.split("/");
  const ref = await ghFetch(`/repos/${owner}/${name}/git/ref/heads/${encodePath(branch)}`);
  const parentSha = ref.object.sha;
  const commitObj = await ghFetch(`/repos/${owner}/${name}/git/commits/${parentSha}`);
  const baseTreeSha = commitObj.tree.sha;

  const tree = [];
  for (const ch of changes) {
    if (ch.type === "delete") {
      tree.push({ path: ch.path, mode: "100644", type: "blob", sha: null });
    } else {
      const blob = await ghFetch(`/repos/${owner}/${name}/git/blobs`, {
        method: "POST",
        body: JSON.stringify({ content: ch.newContent, encoding: "utf-8" }),
      });
      tree.push({ path: ch.path, mode: "100644", type: "blob", sha: blob.sha });
    }
  }
  const newTree = await ghFetch(`/repos/${owner}/${name}/git/trees`, {
    method: "POST",
    body: JSON.stringify({ base_tree: baseTreeSha, tree }),
  });
  const newCommit = await ghFetch(`/repos/${owner}/${name}/git/commits`, {
    method: "POST",
    body: JSON.stringify({ message, tree: newTree.sha, parents: [parentSha] }),
  });
  await ghFetch(`/repos/${owner}/${name}/git/refs/heads/${encodePath(branch)}`, {
    method: "PATCH",
    body: JSON.stringify({ sha: newCommit.sha, force: false }),
  });
  return newCommit;
}

/* ---------- GitHub Agent Tools ---------- */
function getGitHubToolDefs() {
  return [
    {
      name: "github_list_files",
      description: "List directory entries in the attached GitHub repo.",
      parameters: {
        type: "object",
        properties: { path: { type: "string", description: "Folder path (empty for root)" } },
      },
    },
    {
      name: "github_read_file",
      description: "Read a UTF-8 file from the attached GitHub repo (or staged local version).",
      parameters: {
        type: "object",
        properties: { path: { type: "string" } },
        required: ["path"],
      },
    },
    {
      name: "github_search_code",
      description: "Search code in the attached GitHub repo.",
      parameters: {
        type: "object",
        properties: { query: { type: "string" } },
        required: ["query"],
      },
    },
    {
      name: "github_stage_edit",
      description: "Stage a text edit locally without committing. User inspects diff before approving commit.",
      parameters: {
        type: "object",
        properties: {
          path: { type: "string" },
          old_text: { type: "string" },
          new_text: { type: "string" },
        },
        required: ["path", "old_text", "new_text"],
      },
    },
    {
      name: "github_stage_new_file",
      description: "Stage creating a new file locally without committing.",
      parameters: {
        type: "object",
        properties: { path: { type: "string" }, content: { type: "string" } },
        required: ["path", "content"],
      },
    },
    {
      name: "github_list_workflow_runs",
      description: "List recent GitHub Actions workflow runs and status.",
      parameters: { type: "object", properties: {} },
    },
  ];
}

async function runGitHubTool(chat, toolName, args) {
  const [owner, name] = chat.githubRepo.split("/");
  const branch = chat.githubBranch || chat.githubBaseBranch || "main";
  const staged = getStagedMap(chat.id);

  if (toolName === "github_list_files") {
    const p = (args.path || "").trim().replace(/^\/+|\/+$/g, "");
    const data = await ghFetch(
      `/repos/${owner}/${name}/contents${p ? "/" + encodePath(p) : ""}?ref=${encodeURIComponent(branch)}`
    );
    const items = Array.isArray(data) ? data : [data];
    return JSON.stringify(items.map((x) => ({ name: x.name, path: x.path, type: x.type, size: x.size })));
  }
  if (toolName === "github_read_file") {
    const p = (args.path || "").replace(/^\/+/, "");
    if (staged.has(p)) {
      return JSON.stringify({ path: p, source: "staged", content: staged.get(p).newContent });
    }
    const data = await ghFetch(
      `/repos/${owner}/${name}/contents/${encodePath(p)}?ref=${encodeURIComponent(branch)}`
    );
    return JSON.stringify({
      path: p,
      source: branch,
      sha: data.sha,
      content: decodeBase64Utf8(data.content),
    });
  }
  if (toolName === "github_search_code") {
    const q = `${args.query} repo:${chat.githubRepo}`;
    const data = await ghFetch(`/search/code?q=${encodeURIComponent(q)}&per_page=15`);
    return JSON.stringify((data.items || []).map((i) => ({ path: i.path, url: i.html_url })));
  }
  if (toolName === "github_stage_edit") {
    const p = (args.path || "").replace(/^\/+/, "");
    let baseText = "";
    let baseSha = null;
    if (staged.has(p)) {
      baseText = staged.get(p).newContent;
      baseSha = staged.get(p).baseSha;
    } else {
      const f = await ghFetch(
        `/repos/${owner}/${name}/contents/${encodePath(p)}?ref=${encodeURIComponent(branch)}`
      );
      baseText = decodeBase64Utf8(f.content);
      baseSha = f.sha;
    }
    if (!baseText.includes(args.old_text)) {
      return JSON.stringify({ error: `old_text not found in ${p}` });
    }
    const newText = baseText.replace(args.old_text, () => args.new_text);
    const orig = staged.has(p) ? staged.get(p).originalContent : baseText;
    const d = computeSimpleDiff(orig, newText, p);
    staged.set(p, {
      path: p,
      type: staged.get(p)?.type === "create" ? "create" : "edit",
      originalContent: orig,
      newContent: newText,
      baseSha,
      ...d,
    });
    updateRepoStrip();
    return JSON.stringify({ status: "staged", path: p, additions: d.additions, deletions: d.deletions });
  }
  if (toolName === "github_stage_new_file") {
    const p = (args.path || "").replace(/^\/+/, "");
    const d = computeSimpleDiff("", args.content, p);
    staged.set(p, {
      path: p,
      type: "create",
      originalContent: "",
      newContent: args.content,
      baseSha: null,
      ...d,
    });
    updateRepoStrip();
    return JSON.stringify({ status: "staged_create", path: p, additions: d.additions });
  }
  if (toolName === "github_list_workflow_runs") {
    const data = await ghFetch(`/repos/${owner}/${name}/actions/runs?per_page=10`);
    return JSON.stringify(
      (data.workflow_runs || []).map((r) => ({
        id: r.id,
        name: r.name,
        run_number: r.run_number,
        branch: r.head_branch,
        status: r.status,
        conclusion: r.conclusion,
        url: r.html_url,
      }))
    );
  }
  return JSON.stringify({ error: `Unknown tool: ${toolName}` });
}

/* ---------- Provider Streaming ---------- */
function parseHeadersJson(raw, strict = false) {
  if (!raw || !raw.trim()) return {};
  let parsed;
  try {
    parsed = JSON.parse(raw);
  } catch (err) {
    if (strict) throw new Error(`Invalid Headers JSON: ${err.message}`);
    return {};
  }
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
    if (strict) throw new Error('Headers JSON must be a JSON object, e.g. {"X-Key":"value"}');
    return {};
  }
  return parsed;
}

async function streamChatTurn(provider, chat, assistantMsg, onUpdate, signal) {
  const model = state.settings.modelId;
  const sysPrompt = buildSystemPrompt(chat);
  const customHeaders = parseHeadersJson(provider.customHeaders, true);
  const useTools = Boolean(chat.githubRepo && chat.agentMode && state.settings.github.token);

  if (provider.type === "openai") {
    return await streamOpenAI(provider, model, sysPrompt, chat, assistantMsg, customHeaders, useTools, onUpdate, signal);
  }
  if (provider.type === "anthropic") {
    return await streamAnthropic(provider, model, sysPrompt, chat, assistantMsg, customHeaders, onUpdate, signal);
  }
  if (provider.type === "gemini") {
    return await streamGemini(provider, model, sysPrompt, chat, assistantMsg, customHeaders, onUpdate, signal);
  }
  throw new Error(`Unsupported provider type: ${provider.type}`);
}

function buildSystemPrompt(chat) {
  const base = state.settings.systemPrompt || "";
  if (!chat.githubRepo) return base;
  return `${base}\n\nAttached GitHub Repo: ${chat.githubRepo}\nActive Branch: ${chat.githubBranch}\nDefault Branch: ${chat.githubBaseBranch}\nDirect commits to main/master/default are blocked. Always stage changes locally and tell the user to inspect Diff Preview and approve before committing.`;
}

async function streamOpenAI(provider, model, sysPrompt, chat, assistantMsg, customHeaders, useTools, onUpdate, signal) {
  const url = `${provider.baseUrl.replace(/\/+$/, "")}/chat/completions`;
  const msgs = [{ role: "system", content: sysPrompt }];
  for (const m of chat.messages) {
    if (m === assistantMsg) continue;
    if (m.role === "user") {
      if (m.attachments?.length) {
        const parts = [{ type: "text", text: m.content }];
        for (const a of m.attachments) {
          if (a.type.startsWith("image/")) {
            parts.push({ type: "image_url", image_url: { url: a.dataUrl } });
          } else {
            parts.push({ type: "text", text: `\n[Attached file: ${a.name}]\n${a.text || "(binary attachment)"}` });
          }
        }
        msgs.push({ role: "user", content: parts });
      } else {
        msgs.push({ role: "user", content: m.content });
      }
    } else if (m.role === "assistant" && m.content) {
      msgs.push({ role: "assistant", content: m.content });
    }
  }

  for (let step = 0; step < 6; step++) {
    const body = {
      model,
      messages: msgs,
      stream: true,
      stream_options: { include_usage: true },
      temperature: Number(state.settings.temperature),
      max_tokens: Number(state.settings.maxTokens),
    };
    if (state.settings.reasoningEffort !== "auto") {
      body.reasoning_effort = state.settings.reasoningEffort;
    }
    if (useTools) {
      body.tools = getGitHubToolDefs().map((t) => ({ type: "function", function: t }));
    }

    const resp = await fetch(url, {
      method: "POST",
      signal,
      headers: {
        "Content-Type": "application/json",
        ...(provider.apiKey ? { Authorization: `Bearer ${provider.apiKey}` } : {}),
        ...customHeaders,
      },
      body: JSON.stringify(body),
    });
    if (!resp.ok) {
      throw new Error(`OpenAI-compatible HTTP ${resp.status}: ${await resp.text()}`);
    }

    const toolCalls = new Map();
    const reader = resp.body.getReader();
    const decoder = new TextDecoder();
    let buffer = "";
    while (true) {
      const { value, done } = await reader.read();
      if (done) {
        buffer += decoder.decode();
        if (!buffer.trim()) break;
        buffer += "\n";
      } else {
        buffer += decoder.decode(value, { stream: true });
      }
      const lines = buffer.split("\n");
      buffer = lines.pop() || "";
      for (const line of lines) {
        const trimmed = line.trim();
        if (!trimmed.startsWith("data:")) continue;
        const payload = trimmed.slice(5).trim();
        if (payload === "[DONE]") continue;
        let json;
        try {
          json = JSON.parse(payload);
        } catch {
          continue;
        }
        if (json.usage) {
          assistantMsg.usage = {
            promptTokens: json.usage.prompt_tokens || 0,
            completionTokens: json.usage.completion_tokens || 0,
          };
        }
        const delta = json.choices?.[0]?.delta;
        if (!delta) continue;
        if (delta.reasoning_content) {
          assistantMsg.reasoning = (assistantMsg.reasoning || "") + delta.reasoning_content;
        }
        if (delta.content) {
          assistantMsg.content += delta.content;
        }
        if (delta.tool_calls) {
          for (const tc of delta.tool_calls) {
            const cur = toolCalls.get(tc.index) || { id: tc.id || uid(), name: "", arguments: "" };
            if (tc.id) cur.id = tc.id;
            if (tc.function?.name) cur.name += tc.function.name;
            if (tc.function?.arguments) cur.arguments += tc.function.arguments;
            toolCalls.set(tc.index, cur);
          }
        }
        onUpdate();
      }
      if (done) break;
    }

    if (!toolCalls.size) break;
    const callsArr = [...toolCalls.values()];
    msgs.push({
      role: "assistant",
      content: null,
      tool_calls: callsArr.map((tc) => ({
        id: tc.id,
        type: "function",
        function: { name: tc.name, arguments: tc.arguments },
      })),
    });
    assistantMsg.toolLogs = assistantMsg.toolLogs || [];
    for (const tc of callsArr) {
      let parsedArgs = {};
      try {
        parsedArgs = JSON.parse(tc.arguments || "{}");
      } catch {}
      const resultStr = await runGitHubTool(chat, tc.name, parsedArgs);
      assistantMsg.toolLogs.push({ name: tc.name, args: parsedArgs, result: resultStr.slice(0, 400) });
      msgs.push({ role: "tool", tool_call_id: tc.id, content: resultStr });
      onUpdate();
    }
  }
}

async function streamAnthropic(provider, model, sysPrompt, chat, assistantMsg, customHeaders, onUpdate, signal) {
  const url = `${provider.baseUrl.replace(/\/+$/, "")}/messages`;
  const messages = chat.messages
    .filter((m) => m !== assistantMsg && (m.role === "user" || m.role === "assistant"))
    .map((m) => {
      if (m.role === "user" && m.attachments?.length) {
        const blocks = [];
        for (const a of m.attachments) {
          if (a.type.startsWith("image/")) {
            const [, b64] = a.dataUrl.split(",");
            blocks.push({ type: "image", source: { type: "base64", media_type: a.type, data: b64 } });
          } else {
            blocks.push({ type: "text", text: `[File: ${a.name}]\n${a.text || ""}` });
          }
        }
        blocks.push({ type: "text", text: m.content });
        return { role: "user", content: blocks };
      }
      return { role: m.role, content: m.content };
    });
  const resp = await fetch(url, {
    method: "POST",
    signal,
    headers: {
      "Content-Type": "application/json",
      "x-api-key": provider.apiKey,
      "anthropic-version": "2023-06-01",
      "anthropic-dangerous-direct-browser-access": "true",
      ...customHeaders,
    },
    body: JSON.stringify({
      model,
      system: sysPrompt,
      messages,
      stream: true,
      max_tokens: Number(state.settings.maxTokens),
      temperature: Number(state.settings.temperature),
    }),
  });
  if (!resp.ok) throw new Error(`Anthropic HTTP ${resp.status}: ${await resp.text()}`);
  const reader = resp.body.getReader();
  const decoder = new TextDecoder();
  let buf = "";
  let inTok = 0;
  let outTok = 0;
  while (true) {
    const { value, done } = await reader.read();
    if (done) break;
    buf += decoder.decode(value, { stream: true });
    const lines = buf.split("\n");
    buf = lines.pop() || "";
    for (const line of lines) {
      if (!line.trim().startsWith("data:")) continue;
      let j;
      try {
        j = JSON.parse(line.trim().slice(5).trim());
      } catch {
        continue;
      }
      if (j.type === "message_start" && j.message?.usage) inTok = j.message.usage.input_tokens || 0;
      if (j.type === "message_delta" && j.usage) outTok = j.usage.output_tokens || outTok;
      if (j.type === "content_block_delta" && j.delta?.text) assistantMsg.content += j.delta.text;
      if (j.type === "content_block_delta" && j.delta?.thinking) {
        assistantMsg.reasoning = (assistantMsg.reasoning || "") + j.delta.thinking;
      }
      assistantMsg.usage = { promptTokens: inTok, completionTokens: outTok };
      onUpdate();
    }
  }
}

async function streamGemini(provider, model, sysPrompt, chat, assistantMsg, customHeaders, onUpdate, signal) {
  const base = provider.baseUrl.replace(/\/+$/, "");
  const url = `${base}/models/${encodeURIComponent(model)}:streamGenerateContent?alt=sse&key=${encodeURIComponent(provider.apiKey)}`;
  const contents = chat.messages
    .filter((m) => m !== assistantMsg && (m.role === "user" || m.role === "assistant"))
    .map((m) => {
      const parts = [];
      if (m.role === "user" && m.attachments?.length) {
        for (const a of m.attachments) {
          if (a.type.startsWith("image/") && a.dataUrl) {
            const [, b64] = a.dataUrl.split(",");
            if (b64) parts.push({ inlineData: { mimeType: a.type, data: b64 } });
          } else {
            parts.push({ text: `[Attached file: ${a.name}]\n${a.text || "(binary attachment)"}` });
          }
        }
      }
      parts.push({ text: m.content || "" });
      return {
        role: m.role === "assistant" ? "model" : "user",
        parts,
      };
    });
  const resp = await fetch(url, {
    method: "POST",
    signal,
    headers: { "Content-Type": "application/json", ...customHeaders },
    body: JSON.stringify({
      systemInstruction: { parts: [{ text: sysPrompt }] },
      contents,
      generationConfig: {
        temperature: Number(state.settings.temperature),
        maxOutputTokens: Number(state.settings.maxTokens),
      },
    }),
  });
  if (!resp.ok) throw new Error(`Gemini HTTP ${resp.status}: ${await resp.text()}`);
  const reader = resp.body.getReader();
  const decoder = new TextDecoder();
  let buf = "";
  while (true) {
    const { value, done } = await reader.read();
    if (done) break;
    buf += decoder.decode(value, { stream: true });
    const lines = buf.split("\n");
    buf = lines.pop() || "";
    for (const line of lines) {
      if (!line.trim().startsWith("data:")) continue;
      let j;
      try {
        j = JSON.parse(line.trim().slice(5).trim());
      } catch {
        continue;
      }
      for (const part of j.candidates?.[0]?.content?.parts || []) {
        if (!part.text) continue;
        if (part.thought) {
          assistantMsg.reasoning = (assistantMsg.reasoning || "") + part.text;
        } else {
          assistantMsg.content += part.text;
        }
      }
      if (j.usageMetadata) {
        assistantMsg.usage = {
          promptTokens: j.usageMetadata.promptTokenCount || 0,
          completionTokens: j.usageMetadata.candidatesTokenCount || 0,
        };
      }
      onUpdate();
    }
  }
}

/* ---------- UI Rendering ---------- */
function updateSidebarFooter() {
  $("sidebarGhLabel").textContent = state.settings.github.login
    ? `GitHub: @${state.settings.github.login}`
    : "Connect GitHub";
}

function renderChatList() {
  const list = $("chatList");
  list.innerHTML = "";
  if (!state.conversations.length) {
    list.innerHTML = `<div class="muted" style="padding:10px 6px;">No conversations yet</div>`;
    return;
  }
  for (const c of state.conversations) {
    const btn = document.createElement("div");
    btn.className = `chat-item ${c.id === state.activeChatId ? "active" : ""}`;
    btn.innerHTML = `<span class="chat-item-title">${esc(c.title || "New Chat")}</span><button class="chat-del-btn" title="Delete">✕</button>`;
    btn.querySelector(".chat-item-title").onclick = () => selectChat(c.id);
    btn.querySelector(".chat-del-btn").onclick = async (e) => {
      e.stopPropagation();
      await dbDeleteConversation(c.id);
      state.conversations = state.conversations.filter((x) => x.id !== c.id);
      if (state.activeChatId === c.id) {
        state.activeChatId = state.conversations[0]?.id || null;
      }
      renderChatList();
      renderActiveChat();
    };
    list.appendChild(btn);
  }
}

function updateRepoStrip() {
  const chat = getActiveChat();
  const strip = $("repoStrip");
  const diffBtn = $("diffBadgeBtn");
  const actionsBtn = $("actionsBtn");
  if (!chat?.githubRepo) {
    strip.classList.add("hidden");
    diffBtn.classList.add("hidden");
    actionsBtn.classList.add("hidden");
    return;
  }
  strip.classList.remove("hidden");
  actionsBtn.classList.remove("hidden");
  $("repoChipText").textContent = `${chat.githubRepo} · ${chat.githubBranch || "main"}`;
  const prot = isProtectedBranch(chat.githubBranch, chat.githubBaseBranch);
  $("protectionChip").classList.toggle("hidden", !prot);
  $("agentModeToggle").checked = Boolean(chat.agentMode);
  const count = getStagedMap(chat.id).size;
  diffBtn.classList.toggle("hidden", count === 0);
  $("diffCount").textContent = String(count);
}

function scheduleRenderActiveChat() {
  if (state.renderRaf != null) return;
  state.renderRaf = requestAnimationFrame(() => {
    state.renderRaf = null;
    renderActiveChat();
  });
}

function renderActiveChat() {
  const chat = getActiveChat();
  const provider = getActiveProvider();
  $("chatTitle").textContent = chat?.title || "New Chat";
  $("chatSubtitle").textContent = provider
    ? `${provider.name} · ${state.settings.modelId || "no model set"}`
    : "Configure a provider in Settings to start";
  $("modelPillBtn").textContent = state.settings.modelId
    ? state.settings.modelId.split("/").pop().slice(0, 18)
    : "Model";
  updateRepoStrip();

  const container = $("messages");
  const shouldAutoScroll =
    container.scrollHeight - container.scrollTop - container.clientHeight < 120;
  if (!chat || !chat.messages.length) {
    container.innerHTML = "";
    const empty = createEmptyStateNode();
    container.appendChild(empty);
    $("chatCostBadge").textContent = "0 tok";
    return;
  }

  let totalTok = 0;
  let totalUsd = 0;
  let pricedCount = 0;

  container.innerHTML = "";
  for (const m of chat.messages) {
    const el = document.createElement("div");
    el.className = `msg ${m.role}`;
    const bubble = document.createElement("div");
    bubble.className = "msg-bubble";
    if (m.reasoning) {
      const det = document.createElement("details");
      det.className = "reasoning-box";
      det.open = state.openReasoningIds.has(m.id);
      det.innerHTML = `<summary>Reasoning</summary><div>${renderMarkdown(m.reasoning)}</div>`;
      det.ontoggle = () => {
        if (det.open) state.openReasoningIds.add(m.id);
        else state.openReasoningIds.delete(m.id);
      };
      bubble.appendChild(det);
    }
    if (m.toolLogs?.length) {
      for (const tl of m.toolLogs) {
        const card = document.createElement("div");
        card.className = "tool-card";
        card.innerHTML = `<div class="tool-card-head"><span>Tool: ${esc(tl.name)}</span></div><div class="muted">${esc(tl.result)}</div>`;
        bubble.appendChild(card);
      }
    }
    const contentWrap = document.createElement("div");
    contentWrap.innerHTML =
      m.role === "user"
        ? `<p>${esc(m.content).replace(/\n/g, "<br>")}</p>`
        : renderMarkdown(m.content || (m.streaming ? "…" : ""));
    bubble.appendChild(contentWrap);
    if (m.attachments?.length) {
      const attWrap = document.createElement("div");
      attWrap.className = "msg-attachments";
      for (const a of m.attachments) {
        if (a.type?.startsWith("image/") && a.dataUrl) {
          const img = document.createElement("img");
          img.className = "msg-att-img";
          img.src = a.dataUrl;
          img.alt = a.name || "attachment";
          attWrap.appendChild(img);
        } else {
          const chip = document.createElement("span");
          chip.className = "att-chip";
          chip.textContent = a.name || "file";
          attWrap.appendChild(chip);
        }
      }
      bubble.appendChild(attWrap);
    }
    el.appendChild(bubble);

    const meta = document.createElement("div");
    meta.className = "msg-meta";
    if (m.usage) {
      const toks = (m.usage.promptTokens || 0) + (m.usage.completionTokens || 0);
      totalTok += toks;
      const est = estimateCost(m.usage, m.modelId, m.providerType);
      if (est) {
        totalUsd += est.usd;
        pricedCount++;
        meta.innerHTML += `<span>${formatTokens(toks)} tok · ${formatUsd(est.usd)}</span>`;
      } else {
        meta.innerHTML += `<span>${formatTokens(toks)} tok · Price not set</span>`;
      }
    }
    const copyBtn = document.createElement("button");
    copyBtn.textContent = "Copy";
    copyBtn.onclick = async () => {
      try {
        await navigator.clipboard.writeText(m.content || "");
        toast("Copied");
      } catch {
        toast("Copy blocked by browser");
      }
    };
    meta.appendChild(copyBtn);
    el.appendChild(meta);
    container.appendChild(el);
  }
  if (shouldAutoScroll || !chat.messages.some((m) => m.streaming)) {
    container.scrollTop = container.scrollHeight;
  }
  $("chatCostBadge").textContent = pricedCount > 0
    ? `${formatTokens(totalTok)} tok · ${formatUsd(totalUsd)}`
    : `${formatTokens(totalTok)} tok`;
}

function createEmptyStateNode() {
  const wrap = document.createElement("div");
  wrap.className = "empty-state";
  wrap.innerHTML = `
    <div class="banner-frame">
      <img class="hero-banner" src="./assets/ruak-banner.png" alt="RUAK AGENT banner">
    </div>
    <div class="empty-badge">RUAK AGENT Web</div>
    <h2>Build, inspect diffs, and fix CI from anywhere.</h2>
    <p>Bring your own OpenAI-compatible, Anthropic, or Gemini API key and GitHub PAT. Runs directly in your browser — no backend server, no fake data. Cloud Agents (Codespaces, agy, Claude Code, Codex) and Bedrock run in the Android app.</p>
    <div class="quick-grid">
      <button class="quick-card" id="dynQuickSetup"><strong>1. Configure Provider</strong><span>Add API key, base URL, headers &amp; model</span></button>
      <button class="quick-card" id="dynQuickGh"><strong>2. Connect GitHub</strong><span>Attach repo, feature branch &amp; Actions</span></button>
      <button class="quick-card" id="dynQuickLimits"><strong>Web vs Android</strong><span>See real browser limits honestly</span></button>
    </div>`;
  wrap.querySelector("#dynQuickSetup").onclick = () => openSettings("providersTab");
  wrap.querySelector("#dynQuickGh").onclick = () => openModal("githubModal");
  wrap.querySelector("#dynQuickLimits").onclick = () => openSettings("limitsTab");
  return wrap;
}

async function createNewChat() {
  const chat = {
    id: uid(),
    title: "New Chat",
    messages: [],
    updatedAt: Date.now(),
    githubRepo: null,
    githubBranch: null,
    githubBaseBranch: null,
    agentMode: false,
  };
  state.conversations.unshift(chat);
  state.activeChatId = chat.id;
  await dbSaveConversation(chat);
  renderChatList();
  renderActiveChat();
  closeSidebarMobile();
}

function selectChat(id) {
  state.activeChatId = id;
  renderChatList();
  renderActiveChat();
  closeSidebarMobile();
}

async function sendMessage() {
  const input = $("promptInput");
  const text = input.value.trim();
  if (!text && !state.attachments.length) return;
  const provider = getActiveProvider();
  if (!provider || !state.settings.modelId) {
    toast("Add a provider and model ID in Settings first.");
    openSettings("providersTab");
    return;
  }

  let chat = getActiveChat();
  if (!chat) {
    await createNewChat();
    chat = getActiveChat();
  }
  if (!chat.messages.length) {
    chat.title = text.slice(0, 40) || "New Chat";
  }
  const userMsg = {
    id: uid(),
    role: "user",
    content: text,
    attachments: [...state.attachments],
  };
  const assistantMsg = {
    id: uid(),
    role: "assistant",
    content: "",
    reasoning: "",
    streaming: true,
    modelId: state.settings.modelId,
    providerId: provider.id,
    providerType: provider.type,
    usage: null,
  };
  chat.messages.push(userMsg, assistantMsg);
  input.value = "";
  input.style.height = "auto";
  state.attachments = [];
  renderAttachments();
  renderChatList();
  renderActiveChat();

  $("stopBtn").classList.remove("hidden");
  $("sendBtn").classList.add("hidden");
  state.abortController = new AbortController();

  try {
    await streamChatTurn(
      provider,
      chat,
      assistantMsg,
      () => scheduleRenderActiveChat(),
      state.abortController.signal
    );
  } catch (err) {
    if (err.name !== "AbortError") {
      assistantMsg.content += `\n\n> **Error:** ${err.message}`;
      toast(err.message);
    }
  } finally {
    assistantMsg.streaming = false;
    state.abortController = null;
    $("stopBtn").classList.add("hidden");
    $("sendBtn").classList.remove("hidden");
    await dbSaveConversation(chat);
    renderActiveChat();
  }
}

function renderAttachments() {
  const bar = $("attachmentsBar");
  if (!state.attachments.length) {
    bar.classList.add("hidden");
    bar.innerHTML = "";
    return;
  }
  bar.classList.remove("hidden");
  bar.innerHTML = "";
  state.attachments.forEach((a, idx) => {
    const chip = document.createElement("span");
    chip.className = "att-chip";
    if (a.type?.startsWith("image/") && a.dataUrl) {
      const thumb = document.createElement("img");
      thumb.className = "att-thumb";
      thumb.src = a.dataUrl;
      thumb.alt = a.name;
      chip.appendChild(thumb);
    }
    const label = document.createElement("span");
    label.textContent = a.name;
    const rm = document.createElement("button");
    rm.setAttribute("aria-label", "Remove");
    rm.textContent = "✕";
    chip.append(label, rm);
    rm.onclick = () => {
      state.attachments.splice(idx, 1);
      renderAttachments();
    };
    bar.appendChild(chip);
  });
}

/* ---------- Providers Settings ---------- */
function renderProvidersList() {
  const list = $("providerList");
  list.innerHTML = "";
  if (!state.settings.providers.length) {
    list.innerHTML = `<div class="muted">No providers configured yet. Click "+ Add Provider" above.</div>`;
  }
  for (const p of state.settings.providers) {
    const card = document.createElement("div");
    card.className = "item-card";
    card.innerHTML = `
      <div class="form-row">
        <div class="form-group flex-1"><label>Name</label><input type="text" data-k="name" value="${esc(p.name)}"></div>
        <div class="form-group"><label>Type</label>
          <select data-k="type">
            <option value="openai" ${p.type === "openai" ? "selected" : ""}>OpenAI-compatible</option>
            <option value="anthropic" ${p.type === "anthropic" ? "selected" : ""}>Anthropic</option>
            <option value="gemini" ${p.type === "gemini" ? "selected" : ""}>Gemini</option>
          </select>
        </div>
      </div>
      <div class="form-group"><label>Base URL</label><input type="url" data-k="baseUrl" value="${esc(p.baseUrl)}"></div>
      <div class="form-group"><label>API Key</label><input type="password" data-k="apiKey" value="${esc(p.apiKey)}" placeholder="sk-..."></div>
      <div class="form-group"><label>Custom Headers JSON (optional)</label><input type="text" data-k="customHeaders" value="${esc(p.customHeaders || "")}" placeholder='{"X-Custom":"value"}'></div>
      <div class="form-row">
        <button class="tonal-btn flex-1" data-act="use">${state.settings.activeProviderId === p.id ? "✓ Active" : "Set Active"}</button>
        <button class="danger-btn" data-act="del">Remove</button>
      </div>`;
    card.querySelectorAll("input,select").forEach((inp) => {
      inp.onchange = () => {
        if (inp.dataset.k === "customHeaders" && inp.value.trim()) {
          try {
            parseHeadersJson(inp.value, true);
          } catch (err) {
            toast(err.message);
            return;
          }
        }
        p[inp.dataset.k] = inp.value;
        if (inp.dataset.k === "type") {
          const defUrl =
            p.type === "anthropic"
              ? "https://api.anthropic.com/v1"
              : p.type === "gemini"
                ? "https://generativelanguage.googleapis.com/v1beta"
                : "https://api.openai.com/v1";
          p.baseUrl = defUrl;
          card.querySelector('[data-k="baseUrl"]').value = defUrl;
        }
        saveSettings();
        syncProviderDropdown();
      };
    });
    card.querySelector('[data-act="use"]').onclick = () => {
      state.settings.activeProviderId = p.id;
      saveSettings();
      renderProvidersList();
      syncProviderDropdown();
      renderActiveChat();
    };
    card.querySelector('[data-act="del"]').onclick = () => {
      state.settings.providers = state.settings.providers.filter((x) => x.id !== p.id);
      if (state.settings.activeProviderId === p.id) {
        state.settings.activeProviderId = state.settings.providers[0]?.id || "";
      }
      saveSettings();
      renderProvidersList();
      syncProviderDropdown();
      renderActiveChat();
    };
    list.appendChild(card);
  }
}

function syncProviderDropdown() {
  const sel = $("activeProviderSelect");
  sel.innerHTML = "";
  for (const p of state.settings.providers) {
    const opt = document.createElement("option");
    opt.value = p.id;
    opt.textContent = `${p.name} (${p.type})`;
    opt.selected = p.id === state.settings.activeProviderId;
    sel.appendChild(opt);
  }
}

/* ---------- Modals ---------- */
function openModal(id) {
  $(id).showModal();
}

function openSettings(tabId = "providersTab") {
  renderProvidersList();
  syncProviderDropdown();
  $("activeModelInput").value = state.settings.modelId || "";
  $("reasoningEffortSelect").value = state.settings.reasoningEffort || "auto";
  $("temperatureInput").value = state.settings.temperature;
  $("tempVal").textContent = String(state.settings.temperature);
  $("maxTokensInput").value = state.settings.maxTokens;
  $("customInCost").value = state.settings.customInputCost;
  $("customOutCost").value = state.settings.customOutputCost;
  $("systemPromptInput").value = state.settings.systemPrompt;
  activateTab(tabId);
  openModal("settingsModal");
}

function activateTab(tabId) {
  document.querySelectorAll("#settingsModal .tab").forEach((t) => {
    t.classList.toggle("active", t.dataset.tab === tabId);
  });
  document.querySelectorAll("#settingsModal .tab-panel").forEach((p) => {
    p.classList.toggle("active", p.id === tabId);
  });
}

async function openDiffModal() {
  const chat = getActiveChat();
  if (!chat?.githubRepo) return;
  const changes = [...getStagedMap(chat.id).values()];
  const guardBlocked = isProtectedBranch(chat.githubBranch, chat.githubBaseBranch);
  const secrets = scanSecrets(changes);

  const guardBanner = $("diffGuardBanner");
  guardBanner.classList.toggle("hidden", !guardBlocked);
  if (guardBlocked) {
    guardBanner.textContent = `Direct commits to '${chat.githubBranch}' are blocked. Create a feature branch in GitHub Connection first.`;
  }
  const secretBanner = $("diffSecretBanner");
  secretBanner.classList.toggle("hidden", !secrets.length);
  if (secrets.length) {
    secretBanner.textContent = `Commit blocked by secret scanner: ${secrets.join(", ")}`;
  }

  const list = $("diffList");
  list.innerHTML = "";
  if (!changes.length) {
    list.innerHTML = `<div class="muted">No staged changes yet.</div>`;
  } else {
    for (const ch of changes) {
      const el = document.createElement("div");
      el.className = "item-card";
      el.innerHTML = `
        <div class="section-row">
          <strong style="font-family:var(--font-mono);font-size:0.82rem;">[${ch.type.toUpperCase()}] ${esc(ch.path)}</strong>
          <span><span class="add-stat">+${ch.additions}</span> <span class="del-stat">-${ch.deletions}</span> <button class="link-btn" data-discard="${esc(ch.path)}">Discard</button></span>
        </div>
        <div class="diff-view">${renderDiffHtml(ch.diff)}</div>`;
      el.querySelector("[data-discard]").onclick = () => {
        getStagedMap(chat.id).delete(ch.path);
        updateRepoStrip();
        openDiffModal();
      };
      list.appendChild(el);
    }
  }
  $("commitResultBox").classList.add("hidden");
  $("approveCommitBtn").disabled = !changes.length || guardBlocked || secrets.length > 0;
  openModal("diffModal");
}

async function openActionsModal() {
  const chat = getActiveChat();
  if (!chat?.githubRepo) return;
  $("actionsRepoLabel").textContent = chat.githubRepo;
  const list = $("runsList");
  list.innerHTML = `<div class="muted">Loading workflow runs…</div>`;
  openModal("actionsModal");
  try {
    const [owner, name] = chat.githubRepo.split("/");
    const data = await ghFetch(`/repos/${owner}/${name}/actions/runs?per_page=15`);
    const runs = data.workflow_runs || [];
    if (!runs.length) {
      list.innerHTML = `<div class="muted">No workflow runs found.</div>`;
      return;
    }
    list.innerHTML = runs
      .map(
        (r) => `
      <div class="item-card">
        <div class="section-row">
          <strong>${esc(r.name)} #${r.run_number}</strong>
          <span class="pill-btn">${esc(r.conclusion || r.status)}</span>
        </div>
        <div class="muted">${esc(r.head_branch)} · ${esc((r.head_sha || "").slice(0, 7))}</div>
        <div class="form-row">
          <a class="link-btn" href="${esc(r.html_url)}" target="_blank" rel="noopener">Open Run &amp; Logs on GitHub ↗</a>
        </div>
      </div>`
      )
      .join("");
  } catch (err) {
    list.innerHTML = `<div class="error-box">${esc(err.message)}</div>`;
  }
}

function openUsageModal() {
  let totalTok = 0;
  let totalUsd = 0;
  let pricedMsgs = 0;
  let usageMsgs = 0;
  const byProvider = new Map();
  for (const c of state.conversations) {
    for (const m of c.messages) {
      if (!m.usage) continue;
      usageMsgs++;
      const t = (m.usage.promptTokens || 0) + (m.usage.completionTokens || 0);
      totalTok += t;
      const est = estimateCost(m.usage, m.modelId, m.providerType);
      const pName =
        state.settings.providers.find((p) => p.id === m.providerId)?.name || m.providerType || "unknown";
      const cur = byProvider.get(pName) || { tokens: 0, usd: 0, priced: 0 };
      cur.tokens += t;
      if (est) {
        totalUsd += est.usd;
        cur.usd += est.usd;
        pricedMsgs++;
        cur.priced++;
      }
      byProvider.set(pName, cur);
    }
  }
  const rows = [...byProvider.entries()]
    .map(
      ([name, s]) =>
        `<div class="item-card"><div class="section-row"><strong>${esc(name)}</strong><span>${formatTokens(s.tokens)} tok · ${s.priced ? formatUsd(s.usd) : "Price not set"}</span></div></div>`
    )
    .join("");
  $("usageBody").innerHTML = `
    <div class="stat-grid">
      <div class="stat-card"><div class="stat-label">Total Tokens</div><div class="stat-value">${formatTokens(totalTok)}</div></div>
      <div class="stat-card"><div class="stat-label">Estimated Cost</div><div class="stat-value">${pricedMsgs ? formatUsd(totalUsd) : "—"}</div></div>
      <div class="stat-card"><div class="stat-label">Priced Messages</div><div class="stat-value">${pricedMsgs}/${usageMsgs}</div></div>
    </div>
    <div class="card-stack">${rows || '<div class="muted">No usage recorded yet.</div>'}</div>`;
  openModal("usageModal");
}

function closeSidebarMobile() {
  $("sidebar").classList.remove("open");
  $("sidebarScrim").classList.remove("open");
}

/* ---------- Events ---------- */
function bindEvents() {
  $("menuBtn").onclick = () => {
    $("sidebar").classList.toggle("open");
    $("sidebarScrim").classList.toggle("open");
  };
  $("closeSidebarBtn").onclick = closeSidebarMobile;
  $("sidebarScrim").onclick = closeSidebarMobile;
  $("newChatBtn").onclick = createNewChat;
  $("openSettingsBtn").onclick = () => { closeSidebarMobile(); openSettings("providersTab"); };
  $("modelPillBtn").onclick = () => openSettings("modelTab");
  $("openUsageBtn").onclick = () => { closeSidebarMobile(); openUsageModal(); };
  $("openGitHubBtn").onclick = () => { closeSidebarMobile(); openGitHubModal(); };
  $("changeRepoBtn").onclick = () => openGitHubModal();
  $("diffBadgeBtn").onclick = openDiffModal;
  $("actionsBtn").onclick = openActionsModal;
  $("refreshRunsBtn").onclick = openActionsModal;
  $("themeToggleBtn").onclick = () => {
    const next = document.documentElement.dataset.theme === "dark" ? "light" : "dark";
    document.documentElement.dataset.theme = next;
    localStorage.setItem(THEME_KEY, next);
  };

  $("agentModeToggle").onchange = async (e) => {
    const chat = getActiveChat();
    if (!chat) return;
    chat.agentMode = e.target.checked;
    const provider = getActiveProvider();
    if (chat.agentMode && provider && provider.type !== "openai") {
      toast("GitHub tool calling on web currently supports OpenAI-compatible providers only.");
    }
    await dbSaveConversation(chat);
  };

  $("messages").addEventListener("click", async (e) => {
    const btn = e.target.closest(".copy-code-btn");
    if (!btn) return;
    const code = btn.closest(".code-block-wrap")?.querySelector("code")?.textContent || "";
    try {
      await navigator.clipboard.writeText(code);
      btn.textContent = "Copied";
      setTimeout(() => { btn.textContent = "Copy"; }, 1400);
    } catch {
      toast("Copy blocked by browser");
    }
  });

  document.querySelectorAll("dialog.modal").forEach((dlg) => {
    dlg.addEventListener("click", (e) => {
      if (e.target === dlg) dlg.close();
    });
  });

  document.querySelectorAll("[data-close]").forEach((btn) => {
    btn.onclick = () => $(btn.dataset.close).close();
  });
  document.querySelectorAll("#settingsModal .tab").forEach((t) => {
    t.onclick = () => activateTab(t.dataset.tab);
  });

  $("addProviderBtn").onclick = () => {
    const p = {
      id: uid(),
      name: "OpenAI-Compatible",
      type: "openai",
      baseUrl: "https://api.openai.com/v1",
      apiKey: "",
      customHeaders: "",
    };
    state.settings.providers.push(p);
    if (!state.settings.activeProviderId) state.settings.activeProviderId = p.id;
    saveSettings();
    renderProvidersList();
    syncProviderDropdown();
  };

  $("temperatureInput").oninput = (e) => {
    $("tempVal").textContent = e.target.value;
  };
  $("saveModelPrefsBtn").onclick = () => {
    state.settings.activeProviderId = $("activeProviderSelect").value;
    state.settings.modelId = $("activeModelInput").value.trim();
    state.settings.reasoningEffort = $("reasoningEffortSelect").value;
    state.settings.temperature = Number($("temperatureInput").value);
    state.settings.maxTokens = Number($("maxTokensInput").value) || 4096;
    state.settings.customInputCost = $("customInCost").value.trim();
    state.settings.customOutputCost = $("customOutCost").value.trim();
    state.settings.systemPrompt = $("systemPromptInput").value;
    saveSettings();
    renderActiveChat();
    $("settingsModal").close();
    toast("Model settings saved");
  };

  $("sendBtn").onclick = sendMessage;
  $("stopBtn").onclick = () => state.abortController?.abort();
  $("promptInput").addEventListener("keydown", (e) => {
    if (e.key === "Enter" && !e.shiftKey) {
      e.preventDefault();
      sendMessage();
    }
  });
  $("promptInput").addEventListener("input", (e) => {
    e.target.style.height = "auto";
    e.target.style.height = `${Math.min(e.target.scrollHeight, 180)}px`;
  });

  $("fileInput").onchange = async (e) => {
    for (const file of e.target.files || []) {
      if (file.type.startsWith("image/")) {
        const dataUrl = await new Promise((res) => {
          const r = new FileReader();
          r.onload = () => res(r.result);
          r.readAsDataURL(file);
        });
        state.attachments.push({ name: file.name, type: file.type, dataUrl });
      } else {
        const text = await file.text();
        state.attachments.push({ name: file.name, type: file.type || "text/plain", text: text.slice(0, 50000) });
      }
    }
    e.target.value = "";
    renderAttachments();
  };

  $("restTestBtn").onclick = async () => {
    const box = $("restResponseBox");
    box.classList.remove("hidden");
    box.textContent = "Sending request…";
    try {
      const method = $("restMethod").value;
      const headers = parseHeadersJson($("restHeaders").value, true);
      const opts = { method, headers };
      if (["POST", "PUT", "PATCH"].includes(method) && $("restBody").value.trim()) {
        opts.body = $("restBody").value;
        opts.headers["Content-Type"] = opts.headers["Content-Type"] || "application/json";
      }
      const resp = await fetch($("restUrl").value.trim(), opts);
      const body = await resp.text();
      box.textContent = `HTTP ${resp.status}\n\n${body.slice(0, 4000)}`;
    } catch (err) {
      box.textContent = `Request failed (check CORS or URL): ${err.message}`;
    }
  };

  $("exportDataBtn").onclick = () => {
    const payload = {
      exportedAt: new Date().toISOString(),
      conversations: state.conversations,
      note: "API keys and GitHub tokens are intentionally excluded.",
    };
    const blob = new Blob([JSON.stringify(payload, null, 2)], { type: "application/json" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = "ruak-agent-web-chats.json";
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  };
  $("refreshPricingBtn").onclick = () => fetchModelsDevPricing(true);

  $("ghVerifyBtn").onclick = async () => {
    const token = $("ghTokenInput").value.trim();
    if (!token) return toast("Enter a GitHub PAT first.");
    try {
      const user = await ghFetch("/user", {}, token);
      state.settings.github.token = token;
      state.settings.github.login = user.login;
      state.settings.github.name = user.name || user.login;
      saveSettings();
      await loadGhReposUI();
      toast(`Connected as @${user.login}`);
    } catch (err) {
      toast(err.message);
    }
  };

  $("ghDisconnectBtn").onclick = () => {
    state.settings.github = defaultSettings().github;
    saveSettings();
    $("ghTokenInput").value = "";
    $("ghAccountBox").classList.add("hidden");
    $("ghRepoSection").classList.add("hidden");
    toast("GitHub disconnected");
  };

  $("ghRepoSelect").onchange = () => loadGhBranchesUI($("ghRepoSelect").value);
  $("ghCreateBranchBtn").onclick = async () => {
    const repo = $("ghRepoSelect").value;
    const base = $("ghBranchSelect").value || "main";
    const name = $("ghNewBranchInput").value.trim();
    if (!repo || !name) return toast("Enter a new branch name.");
    try {
      const [owner, r] = repo.split("/");
      const ref = await ghFetch(`/repos/${owner}/${r}/git/ref/heads/${encodePath(base)}`);
      await ghFetch(`/repos/${owner}/${r}/git/refs`, {
        method: "POST",
        body: JSON.stringify({ ref: `refs/heads/${name}`, sha: ref.object.sha }),
      });
      await loadGhBranchesUI(repo, name);
      toast(`Created branch ${name}`);
    } catch (err) {
      toast(err.message);
    }
  };

  $("ghAttachBtn").onclick = async () => {
    let chat = getActiveChat();
    if (!chat) {
      await createNewChat();
      chat = getActiveChat();
    }
    const repoObj = state.reposCache.find((r) => r.full_name === $("ghRepoSelect").value);
    chat.githubRepo = $("ghRepoSelect").value;
    chat.githubBranch = $("ghBranchSelect").value;
    chat.githubBaseBranch = repoObj?.default_branch || "main";
    chat.agentMode = true;
    await dbSaveConversation(chat);
    updateRepoStrip();
    $("githubModal").close();
    toast(`Attached ${chat.githubRepo}@${chat.githubBranch}`);
  };

  $("discardAllDiffsBtn").onclick = () => {
    const chat = getActiveChat();
    if (chat) getStagedMap(chat.id).clear();
    updateRepoStrip();
    openDiffModal();
  };

  $("approveCommitBtn").onclick = async () => {
    const chat = getActiveChat();
    const msg = $("commitMsgInput").value.trim();
    if (!chat?.githubRepo || !msg) return toast("Enter a commit message.");
    const staged = getStagedMap(chat.id);
    try {
      const commit = await ghCommitAtomic(
        chat.githubRepo,
        chat.githubBranch,
        chat.githubBaseBranch,
        msg,
        [...staged.values()]
      );
      staged.clear();
      updateRepoStrip();
      const box = $("commitResultBox");
      box.classList.remove("hidden");
      box.innerHTML = `
        <div>Committed <strong>${esc(commit.sha.slice(0, 8))}</strong> to <code>${esc(chat.githubBranch)}</code>. <a class="link-btn" href="${esc(commit.html_url)}" target="_blank" rel="noopener">View commit ↗</a></div>
        <div class="form-row" style="margin-top:8px;">
          <input id="dynPrTitle" class="flex-1" type="text" value="${esc(msg)}" placeholder="Pull request title">
          <button class="primary-btn" id="dynCreatePrBtn">Create PR → ${esc(chat.githubBaseBranch || "main")}</button>
        </div>`;
      box.querySelector("#dynCreatePrBtn").onclick = async () => {
        const prBtn = box.querySelector("#dynCreatePrBtn");
        prBtn.disabled = true;
        const prTitle = box.querySelector("#dynPrTitle").value.trim() || msg;
        try {
          const [owner, name] = chat.githubRepo.split("/");
          const pr = await ghFetch(`/repos/${owner}/${name}/pulls`, {
            method: "POST",
            body: JSON.stringify({
              title: prTitle,
              body: `Created from RUAK AGENT Web (${commit.sha.slice(0, 8)}).`,
              head: chat.githubBranch,
              base: chat.githubBaseBranch || "main",
            }),
          });
          const prBtn = box.querySelector("#dynCreatePrBtn");
          if (prBtn) prBtn.disabled = true;
          const note = document.createElement("div");
          note.style.marginTop = "8px";
          note.innerHTML = `Opened <strong>PR #${pr.number}</strong>. <a class="link-btn" href="${esc(pr.html_url)}" target="_blank" rel="noopener noreferrer">Open PR on GitHub ↗</a>`;
          box.appendChild(note);
          toast(`Opened PR #${pr.number}`);
        } catch (err) {
          const prBtn = box.querySelector("#dynCreatePrBtn");
          if (prBtn) prBtn.disabled = false;
          toast(err.message);
        }
      };
      $("approveCommitBtn").disabled = true;
      toast("Committed to GitHub!");
    } catch (err) {
      toast(err.message);
    }
  };
}

async function openGitHubModal() {
  $("ghTokenInput").value = state.settings.github.token || "";
  openModal("githubModal");
  if (state.settings.github.token && state.settings.github.login) {
    try {
      await loadGhReposUI();
    } catch (err) {
      const box = $("ghAccountBox");
      box.classList.remove("hidden");
      box.textContent = `Could not load repos: ${err.message}`;
      toast(err.message);
    }
  }
}

async function loadGhReposUI() {
  const box = $("ghAccountBox");
  box.classList.remove("hidden");
  box.textContent = `Connected as @${state.settings.github.login}`;
  $("ghRepoSection").classList.remove("hidden");
  const repos = await ghFetch("/user/repos?affiliation=owner,collaborator,organization_member&sort=updated&per_page=100");
  state.reposCache = repos;
  const sel = $("ghRepoSelect");
  sel.innerHTML = repos.map((r) => `<option value="${esc(r.full_name)}">${esc(r.full_name)} (${r.private ? "private" : "public"})</option>`).join("");
  const chat = getActiveChat();
  if (chat?.githubRepo && repos.some((r) => r.full_name === chat.githubRepo)) {
    sel.value = chat.githubRepo;
  }
  if (sel.value) await loadGhBranchesUI(sel.value, chat?.githubBranch);
}

async function loadGhBranchesUI(repoFullName, preferredBranch) {
  const seq = ++state.branchLoadSeq;
  const sel = $("ghBranchSelect");
  sel.innerHTML = `<option value="">Loading branches…</option>`;
  const [owner, name] = repoFullName.split("/");
  try {
    const branches = await ghFetch(`/repos/${owner}/${name}/branches?per_page=100`);
    if (seq !== state.branchLoadSeq) return;
    sel.innerHTML = branches.map((b) => `<option value="${esc(b.name)}">${esc(b.name)}</option>`).join("");
    if (preferredBranch && branches.some((b) => b.name === preferredBranch)) {
      sel.value = preferredBranch;
    }
  } catch (err) {
    if (seq !== state.branchLoadSeq) return;
    sel.innerHTML = "";
    toast(`Failed to load branches: ${err.message}`);
  }
}

/* ---------- Init ---------- */
async function init() {
  const savedTheme = localStorage.getItem(THEME_KEY) || "dark";
  document.documentElement.dataset.theme = savedTheme;
  state.db = await openDb();
  state.conversations = await dbGetAllConversations();
  state.activeChatId = state.conversations[0]?.id || null;
  updateSidebarFooter();
  bindEvents();
  renderChatList();
  renderActiveChat();
  fetchModelsDevPricing(false);
}

init();
