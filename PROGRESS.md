# PROGRESS.md — RUAK AGENT

Last updated: 2026-12-26 (branch `feat/ruak-agent-32bit-cloud`)

## Completed
### TASK 1 — 32-bit (`armeabi-v7a`) Support
- Added `armeabi-v7a` to `ndk.abiFilters` and `splits.abi.include` in `app/build.gradle.kts`.
- Compiled official `wangfenjin/simple` `v0.7.1` for `armeabi-v7a` (NDK `28.2.13676358`, `c++_static`, `SIMPLE_WITH_JIEBA=OFF`) and placed stripped binary at `app/src/main/jniLibs/armeabi-v7a/libsimple.so` (1.3 MB, ELF 32-bit ARM EABI5). Added `scripts/build-libsimple-armv7.sh` and `docs/licenses/wangfenjin-simple-LICENSE.txt`.
- Verified all native AAR deps include `armeabi-v7a` (`quickjs-kt-android`, `camera-core`, `datastore-core-android`, `sqlite-android` `libsqlite3x.so`, `graphics-path`; `:workspace` & `:terminal` build via CMake).
- Added safe runtime FTS5 fallback in `SQLiteConfiguration.kt` and `MessageFtsManager.kt` (`unicode61` + `snippet()` + `buildUnicode61MatchQuery` if `simple` unavailable).
- Created `DeviceAbi.kt` and hid 64-bit-only local PRoot Linux workspaces on 32-bit devices while keeping SSH (`WorkspacePage`, `WorkspaceDetailPage`, `WorkspaceTerminalSessionManager`, `WorkspaceSelectSheet`, `AssistantBasicPage`).
- Fixed `UpdateChecker.kt` & `UpdateCard.kt` to prioritize device-matching ABI APK, warn on incompatible ABI, and properly order `-build.N` tags above bare core and prereleases (`-rc.1`).
- Updated `.github/workflows/ci.yml` and `.github/workflows/build-apk.yml` to run strict `scripts/verify-armv7-apk.sh` (verifies `lib/armeabi-v7a/` exists, core 5 `.so` present, valid ELF32 `EM_ARM` headers, and full parity with every `.so` in `arm64-v8a`/`x86_64`/`universal` APKs) plus parallel `web-app-check` job running `scripts/test-web-app.mjs` (syntax, asset, markdown `$`, and `360x780` headless Chrome test with 0 console errors).
- Verified first full green Android CI run `51915952556` (`app-github-armeabi-v7a-debug.apk` 59 MB, all 11 native libs present).
- Added `app/src/test/java/me/rerere/rikkahub/utils/RuakAgentCoreTest.kt`.

### TASK 2 — Branding & Icons
- Resized exact uploaded logo/banner assets via Pillow (logo never redrawn):
  - `ic_launcher.png` (legacy, from `ruak-icon-1024.png`)
  - `ic_launcher_foreground.png` (from `ruak-icon-foreground.png`, safe zone preserved)
  - `ic_launcher_background.png` (`#0b0d19`)
  - `ic_launcher_monochrome.png` & `ic_stat_rikkahub.png` (white alpha silhouette)
  - `web-app/assets/{icon-512.png,icon-192.png,apple-touch-icon.png,favicon-32.png,favicon.ico,ruak-banner.png}`
  - `docs/assets/ruak-banner.png`
- Created `RuakTheme.kt` (`#0b0d19` obsidian dark, `#94A8FF` primary, `#E2CCA0` champagne accent), set default dark mode & `dynamicColor = false`.
- Rebranded Android, OAuth, GitHub, and Web app strings to `RUAK AGENT` while keeping `applicationId = "com.aftabkhanldh.aicoder"` and RikkaHub license attribution.

### TASK 3 — Bottom Navigation & Dark UI
- Added `RuakBottomBar.kt`: **Chat**, **GitHub**, **Agents**, **Settings** with MD3 Expressive animated indicator.
- Added `GitHubHubPage.kt` and `AgentsPage.kt` (3 sections: **Antigravity**, **Claude Code**, **Codex**).
- Wired `Screen.GitHubHub`, `Screen.Agents`, and `RuakBottomBar` in `RouteActivity.kt` (auto-hides on IME / detail screens).

### TASK 4 — Cloud Agents in GitHub Codespaces
- Added `.devcontainer/{devcontainer.json,setup.sh,start-terminal.sh,README.md}`:
  - Private forwarded port `7681` only (`ttyd` bound strictly to `127.0.0.1:7681` over persistent `tmux`).
  - Installs `agy`, Claude Code (`CLAUDE_CODE_USE_BEDROCK=1`), and Codex CLI (`@openai/codex@latest`, `~/.codex/config.toml` with `model_provider = "amazon-bedrock-runtime"` and `web_search = "disabled"`).
  - Recommended secrets only; no keys in code/repo/logs.
- Added `CodespacesModels.kt` & `CodespacesApiClient.kt` (list/create/start/stop/delete/machines) registered in `DataSourceModule.kt`.
- Documented why raw JSch cannot SSH directly into Codespaces (no plain TCP port 22; Dev Tunnels relay) and opened private terminal / OAuth / web URLs via Chrome Custom Tab while keeping native SSH terminal for user's own SSH server.

### TASK 5 — Bug Fixes & `web-app/`
- Android:
  - `BedrockProvider.kt`: switched `streamText` to `channelFlow` for live streaming chunks.
  - `GitHubAgentTools.kt`: fixed `start_line > lines.size` crash, clarified default-branch code search, skipped redundant job fetch, guarded JSON primitive casts.
  - `ApiConnectorClient.kt`: bounded stream read to `MAX_RESPONSE_BYTES`.
  - `GitHubApiClient.kt`: paginated `listBranches`, fixed `readFile` empty check before base64 decode, fixed `readBoundedBytes`, balanced `extractZipLogs` across all sections so earlier failing jobs aren't dropped.
  - `GitHubRepoBranchSheet.kt`: paginated `listRepos`, cleared stale branches & guarded async race, fixed `"New branch from ..."` label.
  - `SettingMcpPage.kt`: `runCatching` + toast on Disconnect OAuth.
  - `ChatPage.kt`: `onSendErrorToAgent` appends instead of overwriting draft.
  - `SettingApiConnectorsPage.kt`: `runCatching`, duplicate tool slug guard, clear unused auth secrets, exposed `customHeaders` & `timeoutSeconds`.
  - `SettingPage.kt`: removed dead imports/unused variable.
- Web App (`web-app/`):
  - Fixed `$`-replacement corruption in `renderMarkdown()` AND `github_stage_edit` (`() => ...`).
  - Added unique block sentinels, unclosed streaming fence handling, safe `https://` links, lists, blockquotes, and one-tap code copy.
  - Shortened mobile input placeholder (`"Message RUAK AGENT…"`) and responsive CSS so it never clips on phones.
  - Throttled streaming renders with `requestAnimationFrame`, preserved `<details>` reasoning open state, sticky bottom scroll.
  - Added Gemini image/text attachments and thought parsing.
  - Added strict JSON header validation, safe `ghVerifyBtn` (`tokenOverride`), `openGitHubModal` error handling, `loadGhBranchesUI` race guard, `exportDataBtn` `revokeObjectURL` (`ruak-agent-web-chats.json`), and fixed `approveCommitBtn` listener loss when appending PR link.
  - Aligned theme to `#0b0d19` obsidian dark, wired `manifest.webmanifest`, favicons, logo, and `ruak-banner.png`. Honest about Web vs Android capabilities (no fake agent features).

### TASK 6 — Docs & Phone Signing Guide
- Created `docs/SIGNING_FROM_PHONE.md` (Termux keystore + base64 + 4 GitHub Secrets).
- Updated `README.md` and `web-app/README.md`.

## Remaining / User Actions
- Merge PR after GitHub Actions CI passes (and review).
- On phone: follow `docs/SIGNING_FROM_PHONE.md` to create `ruak-release.jks` and add `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` secrets, then run **Build & Release Signed APK**.
- Configure Vercel project with Root Directory `web-app` (optional, for web access).
- On-device verification: install `ruak-agent-*-armeabi-v7a.apk` on 32-bit Android phone, verify launch, chat search, SSH workspace, GitHub connect, Codespaces create/start/private terminal, Bedrock, and live OAuth flows (not testable inside this headless Linux sandbox).
