import assert from "node:assert/strict";
import { execFileSync, spawn } from "node:child_process";
import fs from "node:fs";
import http from "node:http";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(__dirname, "..");
const webDir = path.join(repoRoot, "web-app");

const MIME_TYPES = {
  ".html": "text/html; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".js": "text/javascript; charset=utf-8",
  ".mjs": "text/javascript; charset=utf-8",
  ".json": "application/json; charset=utf-8",
  ".webmanifest": "application/manifest+json; charset=utf-8",
  ".png": "image/png",
  ".ico": "image/x-icon",
  ".svg": "image/svg+xml",
  ".webp": "image/webp",
};

function runStaticAndUnitChecks() {
  const appJsPath = path.join(webDir, "app.js");
  execFileSync(process.execPath, ["--check", appJsPath], { stdio: "inherit" });

  const manifest = JSON.parse(fs.readFileSync(path.join(webDir, "manifest.webmanifest"), "utf8"));
  JSON.parse(fs.readFileSync(path.join(webDir, "vercel.json"), "utf8"));
  const html = fs.readFileSync(path.join(webDir, "index.html"), "utf8");
  const src = fs.readFileSync(appJsPath, "utf8");

  for (const icon of manifest.icons) {
    const p = path.join(webDir, icon.src.replace(/^\.\//, ""));
    assert.ok(fs.existsSync(p), `Missing manifest icon: ${icon.src}`);
  }
  for (const match of html.matchAll(/(?:src|href)="(\.\/[^"]+)"/g)) {
    const p = path.join(webDir, match[1].slice(2));
    assert.ok(fs.existsSync(p), `Missing HTML asset: ${match[1]}`);
  }

  // Test renderMarkdown & parseHeadersJson directly from source.
  const escStart = src.indexOf("function esc(");
  const escEnd = src.indexOf("\nlet toastTimer;");
  const hdrStart = src.indexOf("function parseHeadersJson(");
  const hdrEnd = src.indexOf("\nasync function streamChatTurn(");
  assert.ok(escStart >= 0 && escEnd > escStart, "Could not locate renderMarkdown slice");
  assert.ok(hdrStart >= 0 && hdrEnd > hdrStart, "Could not locate parseHeadersJson slice");

  const mod = new Function(
    `${src.slice(escStart, escEnd)}\n${src.slice(hdrStart, hdrEnd)}\nreturn { esc, renderMarkdown, parseHeadersJson };`
  )();

  const mdDollar = "Before\n```bash\necho $$ $& $' $` $1 $HOME\n```\nAfter @@BLOCK_0@@";
  const rendered = mod.renderMarkdown(mdDollar);
  assert.ok(rendered.includes("echo $$ $&amp; $' $` $1 $HOME"), `Code block '$' corrupted: ${rendered}`);
  assert.ok(rendered.includes("After @@BLOCK_0@@"), `Placeholder collided: ${rendered}`);
  assert.ok(rendered.includes("copy-code-btn"), "Missing code block copy button");

  const streaming = "```js\nconst a = '$&';\nconst b = '$1';";
  const rStream = mod.renderMarkdown(streaming);
  assert.ok(rStream.includes("const a = '$&amp;';"), `Streaming fence '$&' corrupted: ${rStream}`);
  assert.ok(rStream.includes("const b = '$1';"), `Streaming fence '$1' corrupted: ${rStream}`);

  const rich = mod.renderMarkdown("[ok](https://example.com) [bad](javascript:alert(1)) <script>alert(1)</script>");
  assert.ok(rich.includes('href="https://example.com"'), `Safe link missing: ${rich}`);
  assert.ok(!rich.includes('href="javascript:'), `Unsafe link allowed: ${rich}`);
  assert.ok(!rich.includes("<script>"), `XSS tag leaked: ${rich}`);

  assert.ok(src.includes("baseText.replace(args.old_text, () => args.new_text)"), "github_stage_edit must use replacer fn");
  assert.deepEqual(mod.parseHeadersJson('{"X-Test":"1"}', true), { "X-Test": "1" });
  assert.throws(() => mod.parseHeadersJson("{bad", true));
  console.log("Static, asset, markdown '$', and header validation checks passed.");
}

function findChromeBinary() {
  const candidates = [
    process.env.CHROME_PATH,
    "google-chrome",
    "chromium",
    "chromium-browser",
    "/usr/bin/google-chrome",
    "/usr/bin/chromium",
    "/usr/bin/chromium-browser",
  ].filter(Boolean);
  for (const bin of candidates) {
    try {
      const resolved = execFileSync("which", [bin], { encoding: "utf8", stdio: ["ignore", "pipe", "ignore"] }).trim();
      if (resolved) return resolved;
    } catch {
      if (fs.existsSync(bin)) return bin;
    }
  }
  throw new Error("Could not find Chrome/Chromium binary (set CHROME_PATH or install google-chrome/chromium).");
}

function startStaticServer() {
  return new Promise((resolve, reject) => {
    const server = http.createServer((req, res) => {
      const urlPath = (req.url || "/").split("?")[0];
      if (urlPath === "/favicon.ico") {
        const ico = path.join(webDir, "assets", "favicon.ico");
        if (fs.existsSync(ico)) {
          res.writeHead(200, { "Content-Type": "image/x-icon" });
          fs.createReadStream(ico).pipe(res);
          return;
        }
      }
      const rel = urlPath === "/" ? "index.html" : urlPath.replace(/^\/+/, "");
      const filePath = path.resolve(webDir, rel);
      if (!filePath.startsWith(webDir) || !fs.existsSync(filePath) || fs.statSync(filePath).isDirectory()) {
        res.writeHead(404);
        res.end("Not Found");
        return;
      }
      const ext = path.extname(filePath).toLowerCase();
      res.writeHead(200, { "Content-Type": MIME_TYPES[ext] || "application/octet-stream" });
      fs.createReadStream(filePath).pipe(res);
    });
    server.on("error", reject);
    server.listen(0, "127.0.0.1", () => {
      const addr = server.address();
      resolve({ server, port: addr.port });
    });
  });
}

async function waitForDevToolsEndpoint(userDataDir, proc) {
  const activePortFile = path.join(userDataDir, "DevToolsActivePort");
  const deadline = Date.now() + 15000;
  while (Date.now() < deadline) {
    if (proc.exitCode !== null) {
      throw new Error(`Chrome exited early with code ${proc.exitCode}`);
    }
    if (fs.existsSync(activePortFile)) {
      const content = fs.readFileSync(activePortFile, "utf8").trim().split(/\r?\n/);
      if (content.length >= 2) {
        const port = Number(content[0]);
        if (Number.isFinite(port) && port > 0) return port;
      }
    }
    await new Promise((r) => setTimeout(r, 100));
  }
  throw new Error("Timed out waiting for Chrome DevToolsActivePort.");
}

async function cdpSession(wsUrl) {
  const ws = new WebSocket(wsUrl);
  await new Promise((resolve, reject) => {
    ws.addEventListener("open", resolve, { once: true });
    ws.addEventListener("error", reject, { once: true });
  });

  let nextId = 1;
  const pending = new Map();
  const listeners = new Map();

  ws.addEventListener("message", (event) => {
    const msg = JSON.parse(String(event.data));
    if (msg.id && pending.has(msg.id)) {
      const { resolve, reject } = pending.get(msg.id);
      pending.delete(msg.id);
      if (msg.error) reject(new Error(`${msg.error.code}: ${msg.error.message}`));
      else resolve(msg.result);
    } else if (msg.method) {
      const list = listeners.get(msg.method) || [];
      for (const fn of list) fn(msg.params);
    }
  });

  return {
    send(method, params = {}) {
      const id = nextId++;
      return new Promise((resolve, reject) => {
        pending.set(id, { resolve, reject });
        ws.send(JSON.stringify({ id, method, params }));
      });
    },
    on(method, fn) {
      const list = listeners.get(method) || [];
      list.push(fn);
      listeners.set(method, list);
    },
    close() {
      ws.close();
    },
  };
}

async function runMobileBrowserTest() {
  const chromeBin = findChromeBinary();
  const { server, port } = await startStaticServer();
  const baseUrl = `http://127.0.0.1:${port}`;
  const userDataDir = fs.mkdtempSync(path.join(os.tmpdir(), "ruak-chrome-"));
  let proc;
  let session;

  try {
    proc = spawn(
      chromeBin,
      [
        "--headless=new",
        "--no-sandbox",
        "--disable-gpu",
        "--disable-dev-shm-usage",
        "--disable-extensions",
        "--disable-background-networking",
        "--remote-debugging-port=0",
        `--user-data-dir=${userDataDir}`,
        "about:blank",
      ],
      { stdio: ["ignore", "ignore", "pipe"] }
    );

    const debugPort = await waitForDevToolsEndpoint(userDataDir, proc);
    const listResp = await fetch(`http://127.0.0.1:${debugPort}/json/list`);
    const targets = await listResp.json();
    const pageTarget = targets.find((t) => t.type === "page") || targets[0];
    assert.ok(pageTarget?.webSocketDebuggerUrl, "No CDP page target found");

    session = await cdpSession(pageTarget.webSocketDebuggerUrl);

    const consoleErrors = [];
    const pageErrors = [];
    const failedLocalRequests = [];

    session.on("Runtime.consoleAPICalled", (p) => {
      if (p.type === "error") {
        const text = (p.args || []).map((a) => a.value ?? a.description ?? "").join(" ");
        consoleErrors.push(text);
      }
    });
    session.on("Log.entryAdded", (p) => {
      const e = p.entry;
      if (e?.level === "error") {
        // Ignore stubbed third-party calls only if explicitly external; all local errors fail strictly.
        if (e.url && !e.url.startsWith(baseUrl)) return;
        consoleErrors.push(`[${e.source}] ${e.text} (${e.url || "no-url"})`);
      }
    });
    session.on("Runtime.exceptionThrown", (p) => {
      pageErrors.push(p.exceptionDetails?.exception?.description || p.exceptionDetails?.text || "Unknown exception");
    });
    session.on("Network.responseReceived", (p) => {
      if (p.response.url.startsWith(baseUrl) && p.response.status >= 400) {
        failedLocalRequests.push(`${p.response.status} ${p.response.url}`);
      }
    });
    session.on("Network.loadingFailed", (p) => {
      if (p.type === "Fetch" || p.type === "XHR") return;
      failedLocalRequests.push(`loadingFailed (${p.type}): ${p.errorText}`);
    });
    session.on("Fetch.requestPaused", async (p) => {
      try {
        if (p.request.url.startsWith("https://models.dev/")) {
          await session.send("Fetch.fulfillRequest", {
            requestId: p.requestId,
            responseCode: 200,
            responseHeaders: [
              { name: "Content-Type", value: "application/json" },
              { name: "Access-Control-Allow-Origin", value: "*" },
            ],
            body: Buffer.from("{}").toString("base64"),
          });
        } else {
          await session.send("Fetch.continueRequest", { requestId: p.requestId });
        }
      } catch {
        // Session may already be closing.
      }
    });

    await session.send("Runtime.enable");
    await session.send("Log.enable");
    await session.send("Page.enable");
    await session.send("Network.enable");
    await session.send("Fetch.enable", {
      patterns: [{ urlPattern: "https://models.dev/*" }],
    });

    // Emulate a 360x780 32-bit Android phone viewport.
    await session.send("Emulation.setDeviceMetricsOverride", {
      width: 360,
      height: 780,
      deviceScaleFactor: 2,
      mobile: true,
    });

    const loadPromise = new Promise((resolve) => session.on("Page.loadEventFired", resolve));
    await session.send("Page.navigate", { url: `${baseUrl}/` });
    await Promise.race([
      loadPromise,
      new Promise((_, reject) => setTimeout(() => reject(new Error("Page load timed out")), 15000)),
    ]);
    // Give ES module init & image decoding a brief tick to finish.
    await new Promise((r) => setTimeout(r, 800));

    async function evalJson(expr) {
      const res = await session.send("Runtime.evaluate", {
        expression: expr,
        returnByValue: true,
        awaitPromise: true,
      });
      if (res.exceptionDetails) {
        throw new Error(`Evaluate failed: ${res.exceptionDetails.text}`);
      }
      return res.result?.value;
    }

    const report = await evalJson(`(() => {
      const imgs = [...document.querySelectorAll("img")].map(i => ({
        src: i.getAttribute("src"),
        complete: i.complete,
        naturalWidth: i.naturalWidth,
        naturalHeight: i.naturalHeight,
      }));
      const input = document.getElementById("promptInput");
      const inputRect = input.getBoundingClientRect();
      const themeBtn = document.getElementById("themeToggleBtn");
      const themeRect = themeBtn.getBoundingClientRect();
      return {
        title: document.title,
        innerWidth: window.innerWidth,
        scrollWidth: document.documentElement.scrollWidth,
        placeholder: input.placeholder,
        inputWidth: inputRect.width,
        inputRight: inputRect.right,
        themeRight: themeRect.right,
        imgs,
        hasRuakBadge: document.body.textContent.includes("RUAK AGENT Web"),
        theme: document.documentElement.dataset.theme,
      };
    })()`);

    assert.equal(report.title, "RUAK AGENT — Personal AI Coding Lab", "Unexpected page title");
    assert.ok(report.hasRuakBadge, "Missing RUAK AGENT Web badge");
    assert.equal(report.theme, "dark", "Default theme should be dark");
    assert.equal(report.placeholder, "Message RUAK AGENT…", "Unexpected mobile placeholder");
    assert.ok(report.scrollWidth <= report.innerWidth, `Horizontal overflow: ${report.scrollWidth} > ${report.innerWidth}`);
    assert.ok(report.inputWidth >= 150, `Composer input too narrow on 360px phone: ${report.inputWidth}`);
    assert.ok(report.themeRight <= report.innerWidth + 1, `Theme toggle clipped on right edge: ${report.themeRight} > ${report.innerWidth}`);
    for (const img of report.imgs) {
      assert.ok(img.complete && img.naturalWidth > 0, `Image failed to load: ${JSON.stringify(img)}`);
    }

    // Exercise sidebar drawer -> Settings modal -> all 4 tabs -> close cleanly.
    const interaction = await evalJson(`(async () => {
      const sleep = ms => new Promise(r => setTimeout(r, ms));
      document.getElementById("menuBtn").click();
      await sleep(80);
      const sidebarOpened = document.getElementById("sidebar").classList.contains("open");

      document.getElementById("openSettingsBtn").click();
      await sleep(80);
      const sidebarClosedOnSettings = !document.getElementById("sidebar").classList.contains("open");
      const modalOpened = document.getElementById("settingsModal").open;

      const tabs = ["providersTab", "modelTab", "connectorsTab", "limitsTab"];
      const tabStates = {};
      for (const t of tabs) {
        document.querySelector('[data-tab="' + t + '"]').click();
        await sleep(30);
        tabStates[t] = document.getElementById(t).classList.contains("active");
      }
      const limitsText = document.getElementById("limitsTab").textContent;
      document.querySelector('[data-close="settingsModal"]').click();
      await sleep(50);
      const modalClosed = !document.getElementById("settingsModal").open;

      document.getElementById("themeToggleBtn").click();
      const lightTheme = document.documentElement.dataset.theme;
      document.getElementById("themeToggleBtn").click();
      const backDarkTheme = document.documentElement.dataset.theme;

      return {
        sidebarOpened,
        sidebarClosedOnSettings,
        modalOpened,
        tabStates,
        hasHonestLimits: limitsText.includes("Cloud Agents") && limitsText.includes("Android app"),
        modalClosed,
        lightTheme,
        backDarkTheme,
      };
    })()`);

    assert.ok(interaction.sidebarOpened, "Mobile sidebar did not open");
    assert.ok(interaction.sidebarClosedOnSettings, "Mobile sidebar did not auto-close when opening Settings");
    assert.ok(interaction.modalOpened, "Settings modal did not open");
    assert.deepEqual(interaction.tabStates, {
      providersTab: true,
      modelTab: true,
      connectorsTab: true,
      limitsTab: true,
    });
    assert.ok(interaction.hasHonestLimits, "Limitations tab missing honest Cloud Agents note");
    assert.ok(interaction.modalClosed, "Settings modal did not close");
    assert.equal(interaction.lightTheme, "light");
    assert.equal(interaction.backDarkTheme, "dark");

    assert.deepEqual(failedLocalRequests, [], `Failed local requests: ${failedLocalRequests.join("; ")}`);
    assert.deepEqual(pageErrors, [], `Uncaught page errors: ${pageErrors.join("; ")}`);
    assert.deepEqual(consoleErrors, [], `Console errors: ${consoleErrors.join("; ")}`);

    console.log(
      `Mobile headless browser test PASSED (360x780, ${report.imgs.length} images loaded, ` +
        `inputWidth=${Math.round(report.inputWidth)}px, scrollWidth=${report.scrollWidth}/${report.innerWidth}, 0 console errors).`
    );
  } finally {
    session?.close();
    if (proc && proc.exitCode === null) {
      const exited = new Promise((resolve) => proc.once("exit", resolve));
      proc.kill("SIGTERM");
      await Promise.race([exited, new Promise((resolve) => setTimeout(resolve, 3000))]);
      if (proc.exitCode === null) proc.kill("SIGKILL");
    }
    server.close();
    try {
      fs.rmSync(userDataDir, { recursive: true, force: true, maxRetries: 3, retryDelay: 100 });
    } catch {
      // Best-effort cleanup of temp Chrome profile.
    }
  }
}

runStaticAndUnitChecks();
await runMobileBrowserTest();
