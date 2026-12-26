<p align="center">
  <img src="./docs/assets/ruak-banner.png" alt="RUAK AGENT banner" width="100%">
</p>

# RUAK AGENT

A native Android (Kotlin + Jetpack Compose, Material 3 Expressive) personal AI coding lab built from a RikkaHub fork, with **first-class 32-bit (`armeabi-v7a`) Android support**, **GitHub Codespaces Cloud Agents**, and a standalone zero-build **Vercel-ready Web App** in [`web-app/`](./web-app/).

- **App Name:** `RUAK AGENT`
- **Application ID:** `com.aftabkhanldh.aicoder` (kept stable so updates install cleanly over previous builds)
- **Theme:** Obsidian Dark (`#0b0d19` background, `#94A8FF` primary, `#E2CCA0` champagne accent)

## Navigation
Bottom navigation bar with smooth MD3 Expressive animations:
1. **Chat** — Streaming conversations, branching/edit/regenerate history, attachments, real token/cost tracking
2. **GitHub** — Account status, repo/branch picker, Actions runs & failure logs, quick jump into Coding Chat
3. **Agents** — Cloud Agents running inside **GitHub Codespaces** across three sections:
   - **Antigravity (`agy`)** — Official remote Google sign-in flow opened in Chrome Custom Tab
   - **Claude Code** — Amazon Bedrock API key (`AWS_BEARER_TOKEN_BEDROCK` from Codespaces secrets)
   - **Codex CLI** — Built-in `amazon-bedrock-runtime` provider with supported OpenAI models (`web_search = "disabled"`)
4. **Settings** — Providers (including AWS Bedrock), models, MCP, API connectors, SSH workspaces, theme, backups, updater

## 32-Bit Android (`armeabi-v7a`) Support
- `armeabi-v7a` is enabled in both `ndk.abiFilters` and `splits.abi` (`app/build.gradle.kts`).
- `libsimple.so` is compiled from official `wangfenjin/simple` `v0.7.1` source via [`scripts/build-libsimple-armv7.sh`](./scripts/build-libsimple-armv7.sh) and bundled at `app/src/main/jniLibs/armeabi-v7a/libsimple.so`.
- Safe FTS5 fallback: if `libsimple.so` is ever unavailable at runtime, `MessageFtsManager` automatically switches/rebuilds to SQLite's built-in `unicode61` tokenizer and `snippet()` instead of crashing.
- Every native AAR dependency (`libsqlite3x.so`, `libquickjs.so`, `camera-core`, `datastore-core`, `graphics-path`, `:workspace`, `:terminal`) ships `armeabi-v7a`.
- PRoot local Linux workspaces are 64-bit only and automatically hidden on 32-bit devices; **SSH workspaces stay available**.
- CI and Release workflows run `unzip -l` checks verifying all 5 required `.so` files exist inside `lib/armeabi-v7a/` of the APK.
- In-app updater (`UpdateChecker` + `DeviceAbi`) highlights and prioritizes the APK matching the phone's CPU ABI and warns on incompatible ABIs.

## Cloud Agents & Codespaces Connectivity
GitHub Codespaces does **not** expose plain TCP port 22 directly (it tunnels SSH through Dev Tunnels WebSocket/MsgPack), so raw JSch cannot connect directly to a Codespace. Instead:
- The repo includes [`.devcontainer/`](./.devcontainer/) (`devcontainer.json`, `setup.sh`, `start-terminal.sh`) which installs `tmux`, `ttyd`, `agy`, Claude Code, and Codex CLI (`@openai/codex@latest`).
- `ttyd` binds **only to `127.0.0.1:7681`** inside the Codespace, and port `7681` is forwarded as **private** (`visibility: "private"`).
- The Android app creates/starts/stops/deletes Codespaces via GitHub REST API and opens the private terminal or Codespace Web URL in a **Chrome Custom Tab** protected by your GitHub session cookie.
- For a raw native terminal (`SshTerminalTransport`), use **Settings → Workspaces → Add SSH Server** with your own SSH host.
- **No secrets in code, logs, or repo:** Bedrock keys live only in your personal GitHub **Codespaces Secrets**.

## Standalone Web App (`web-app/` — Vercel Ready)
Pure `index.html`, `styles.css`, `manifest.webmanifest`, and vanilla ES-module `app.js` with zero build step.
- Deploy on Vercel with **Root Directory** set to `web-app` and Framework Preset `Other`.
- Fixes `$`-replacement corruption in markdown code blocks and `github_stage_edit`, mobile composer placeholder clipping, streaming scroll/DOM thrash, Gemini attachments, strict JSON header validation, safe token verification, and PR button listeners.
- Honestly documents what runs on Web vs Android (does not fake Cloud Agents, Bedrock SigV4, PRoot, or SSH on static web).
- See [`web-app/README.md`](./web-app/README.md).

> **Note:** The repository's existing `web/` folder is an active Android Gradle library module (`:web`) built from `web-ui/`. The static Vercel app intentionally lives in `web-app/`.

## GitHub Actions Builds & Signing From Your Phone
- **`.github/workflows/ci.yml`** — Runs unit tests, validates `web-app/` JS & assets, builds `githubDebug` APKs, and verifies `lib/armeabi-v7a/*.so` contents on every push/PR.
- **`.github/workflows/build-apk.yml`** — Manual (`workflow_dispatch`) release builder publishing signed `ruak-agent-<tag>-armeabi-v7a.apk`, `arm64-v8a`, and `universal` APKs to **GitHub Releases**.
- **Phone signing guide:** See [`docs/SIGNING_FROM_PHONE.md`](./docs/SIGNING_FROM_PHONE.md) to safely generate your keystore in Termux and add the 4 GitHub Secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`).

## Security & Licenses
- Zero Firebase / zero telemetry; `android:allowBackup="false"`; Android Keystore encryption (`SecretCipher`); `SensitiveDataRedactor` strips secrets from logs, backups, and Actions logs.
- Forked from **RikkaHub** — original license preserved in [`LICENSE`](./LICENSE).
- `libsimple.so` built from `wangfenjin/simple` `v0.7.1` — license preserved in [`docs/licenses/wangfenjin-simple-LICENSE.txt`](./docs/licenses/wangfenjin-simple-LICENSE.txt).
