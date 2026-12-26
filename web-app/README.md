# RUAK AGENT — Standalone Web App (Vercel Ready)

Pure `index.html`, `styles.css`, `manifest.webmanifest`, and vanilla ES-module `app.js` — zero build step required.

## Why `web-app/` instead of `web/`?
In this repository, `web/` is already an active Gradle Android library module (`:web` in `settings.gradle.kts`) whose build script wipes and regenerates `web/src/main/resources/static/` from `web-ui/`. Keeping the standalone static Vercel app in `web-app/` preserves the Android APK build completely untouched.

## Deploy to Vercel
1. Open Vercel → **Add New Project** → import `aftabkhanldh/My-Ai-Agent`.
2. Set **Root Directory** to `web-app`.
3. Set **Framework Preset** to `Other` (leave Build Command and Output Directory blank).
4. Click **Deploy**.

## What Works in the Browser
- Streaming AI chat with history persisted in `IndexedDB` (create, switch, delete)
- File & image attachments with previews (sent to OpenAI-compatible, Anthropic, and Gemini models)
- Providers: OpenAI-compatible (custom base URL + headers), Anthropic, Gemini
- Model picker, reasoning effort hint, temperature, system prompt, markdown rendering with safe `$` code blocks and one-tap code copy
- Real token counts & estimated USD cost from live `models.dev/api.json` (or custom USD/1M rates; shows `Price not set` when unknown, never fake `$0.00`)
- GitHub PAT connection, repo & branch selector, create feature branch
- Safe GitHub Agent mode (OpenAI-compatible providers on web): browse files, read, search, stage edits/new files, unified diff preview, secret scanning, hard block on `main`/`master`/default branch, approval-gated atomic commit & Pull Request creation
- GitHub Actions workflow runs list & links to full logs on GitHub
- Custom REST API connector tester (for CORS-enabled APIs) with strict JSON header validation
- Dark (`#0b0d19` obsidian) / Light theme with smooth transitions, mobile & desktop responsive layout
- Secret-stripped chat JSON export (`ruak-agent-web-chats.json`)

## What Cannot Run Directly in a Static Browser
- **Cloud Agents (Codespaces, `agy`, Claude Code, Codex CLI):** Available in the **RUAK AGENT Android app** (with private forwarded terminal ports opened in Chrome Custom Tab). Not faked on web.
- **Hardware Keystore encryption:** Browser storage (`IndexedDB` / `localStorage`) is NOT equivalent to Android Keystore. Use fine-grained, low-privilege tokens only on trusted devices.
- **AWS Bedrock direct SigV4 calls:** Browsers block required signing/CORS headers without a server-side proxy. Use the native Android app for Bedrock.
- **CORS-restricted third-party APIs / MCP / Actions ZIP logs:** Endpoints without `Access-Control-Allow-Origin` headers cannot be fetched directly from static JS (open run logs in GitHub directly or use the Android app).
- **Local PRoot Linux workspace, SSH terminal & phone tools:** Only available in the Android app (PRoot is 64-bit Android only; SSH works on 32-bit and 64-bit Android).
- **Background generation:** Closing the browser tab stops active streaming requests.
- **Automatic phone ↔ web sync:** Chats live locally per device (Android Room DB vs browser IndexedDB). Export JSON manually if needed.
