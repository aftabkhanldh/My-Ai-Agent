# AI Coder (Personal AI Coding App & Web Studio)

A native Android (Kotlin + Jetpack Compose, Material 3 Expressive) personal AI coding app forked from RikkaHub, paired with a standalone zero-build **Vercel-ready Web App** in [`web-app/`](./web-app/).

> **Final app name & icon pending:** Currently uses temporary branding `AI Coder` with stable `applicationId = "com.aftabkhanldh.aicoder"` so future updates install cleanly over earlier builds.

## What's Included

### Android App (`app/`, `ai/`, `common/`, `search/`, `speech/`, etc.)
- **Chat & Attachments:** Streaming responses, branching/edit/regenerate history (local Room DB), file/image/audio upload.
- **Multi-Provider AI:** OpenAI-compatible, Anthropic Claude, Google Gemini, **AWS Bedrock** (Converse + ConverseStream, IAM SigV4 & Bearer API key, region, optional custom endpoint, thinking budget, prompt caching), custom base URLs & headers.
- **Controls:** Model picker, reasoning effort, temperature, system prompt (global & per-chat).
- **Real Token & Cost Tracking:** Live `models.dev` pricing (330 providers, 10k+ models) + custom per-model USD/1M overrides. Tracks per-message, per-chat, and per-provider totals. Unknown models honestly show `Price not set` / `—` (never fake `$0.00`).
- **GitHub Integration & Safe Coding Agent:**
  - Encrypted PAT (Android Keystore) with live verification & scope display.
  - Repo & branch picker + feature branch creation.
  - Coding Agent tools: repo info, branches, create branch, list/read/search files, stage edits/new/delete locally, unified diff preview (`DiffView`).
  - **Safety hard-blocks:** Direct commits to `main`/`master`/`trunk`/default/protected branches are hard-blocked; staged edits are scanned for secrets before commit; commit, PR, and branch creation **always require explicit user approval**.
  - **GitHub Actions Viewer:** Browse workflow runs, inspect jobs/failed steps, view redacted failure logs, and send failures straight to the AI agent to fix.
- **MCP & Third-Party REST API Connectors:**
  - Streamable HTTP & SSE MCP servers using the shared proxy-aware, log-redacted `OkHttpClient` + OAuth Disconnect control.
  - Custom REST API connectors (`Settings → API Connectors`) with Bearer/Header/Basic auth, `{param}` path templating, JSON Schema parameters, per-tool approval toggle, and live redacted Test Request.
- **Security & Zero Firebase:**
  - Firebase & `google-services.json` completely removed (no telemetry).
  - Secrets encrypted at rest via Android Keystore (`SecretCipher`).
  - `SensitiveDataRedactor` strips secrets from debug logs, backups (`BackupManager`), and Actions logs.
  - `android:allowBackup="false"`.

### Standalone Web App (`web-app/` — Vercel Ready)
Pure `index.html`, `styles.css`, and vanilla ES-module `app.js` with zero build step. Deploy on Vercel by setting **Root Directory** to `web-app`. See [`web-app/README.md`](./web-app/README.md) for the exact list of what works in the browser vs Android-only capabilities (hardware Keystore, direct AWS Bedrock SigV4, CORS-blocked APIs/Actions ZIP logs, PRoot/SSH/phone tools, background streaming).

> **Note:** The repository's existing `web/` folder is an active Android Gradle library module (`:web`) built from `web-ui/`. The static Vercel app intentionally lives in `web-app/` so Android builds stay completely clean.

## GitHub Actions Builds
- **`.github/workflows/ci.yml`** — Runs unit tests across all modules + builds `githubDebug` APK on every push/PR and uploads it as an artifact.
- **`.github/workflows/build-apk.yml`** — Manual (`workflow_dispatch`) Run button that verifies signing secrets, runs tests, builds signed `arm64-v8a` & `universal` APKs (`assembleGithubRelease`), and publishes them to **GitHub Releases**.

### Required GitHub Repository Secrets (for signed APK updates)
Add these under **Settings → Secrets and variables → Actions**:
- `KEYSTORE_BASE64`
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`
