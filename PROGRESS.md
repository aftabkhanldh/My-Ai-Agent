# PROGRESS.md — RUAK AGENT

Last updated: 2026-12-26 (branch `feat/ruak-v2-oauth-workspace-agents`)

## Completed
### V2 Production Upgrade — OAuth Device Flow, Active Workspace, Tool Resilience, Smart Launchers & Polish
- **One-Tap GitHub OAuth Device Flow + Persistent Session:**
  - Added `GitHubDeviceAuthClient.kt` (official `github.com/login/device/code` & `oauth/access_token` polling with `authorization_pending`, `slow_down` +5s backoff, `expired_token`, `access_denied`, zero secret logging) registered in `DataSourceModule.kt`.
  - Added `BuildConfig.GITHUB_OAUTH_CLIENT_ID` in `app/build.gradle.kts` (from `local.properties` or `GITHUB_OAUTH_CLIENT_ID` env/Actions secret) and forwarded it in `.github/workflows/ci.yml` and `.github/workflows/build-apk.yml`.
  - Extended encrypted `GitHubConfig` (`oauthClientId`, `authMethod`, `activeRepo`, `activeBranch`, `activeBaseBranch`, `autoCommitFeatureBranches`) with zero new DataStore keys (100% backward compatible).
  - Upgraded `SettingGitHubPage.kt` with primary OAuth Device Flow (auto-copies user code, opens `github.com/login/device` in Chrome Custom Tab, editable Client ID + 1-tap "Create OAuth App" link) and tucked manual PAT cleanly under collapsible fallback section.
- **Project Workspace Flow (`+ New Project` / `Select Repo` → Global Binding → Auto-Work):**
  - Added `createRepository`, `listWorkflows`, `dispatchWorkflow`, `rerunFailedJobs`, and 2GB RAM file-size guards (`MAX_BLOB_FETCH_BYTES = 2MB`, `MAX_TEXT_FILE_BYTES = 512KB`) to `GitHubApiClient.kt`.
  - Created `GitHubNewRepoSheet.kt` (private/public, README init, `.gitignore` template picker, auto-binds Active Workspace).
  - Upgraded `GitHubHubPage.kt` with Connected badge, `+ New Project`, `Select Repo`, global Active Workspace card, feature-branch Auto-Commit switch, and `Open in Codespace`.
  - Upgraded `GitHubRepoBranchSheet.kt` with last-updated dates, active highlight, and `+ New Project` shortcut.
  - Upgraded `ChatPage.kt` with compact `ActiveRepoPillBar` (`repo (branch)`, staged diff badge, tap-to-switch menu for Repo / New Project / Codespace / Diff / Actions / Auto-Commit) and `ChatRequestFactory.kt` auto-inheriting global Active Repo across chats.
  - Added `github_list_workflows` and `github_trigger_workflow` tools + feature-branch Auto-Commit option in `GitHubAgentTools.kt` (protected branches & secret scanner ALWAYS stay hard-blocked).
- **Tool-Calling Resilience:**
  - Created `ai/src/main/java/me/rerere/ai/agent/ToolArgsSanitizer.kt` (markdown fence stripping, balanced object extraction, trailing commas, double-encoded JSON unwrapping, `string -> array/object/bool/int/number` coercion, required field validation).
  - Wired into `AgentLoop.kt` (`requestApprovals` + `runTool`) with structured schema-correction feedback allowing 1 automatic retry per consecutive malformed call.
- **Direct "Open in Codespace" Escape Hatch:**
  - Added `CodespacesApiClient.listCodespacesForRepo` and reusable `GitHubCodespaceQuickSheet.kt` (shared by `GitHubHubPage`, `ChatPage` Active Repo Pill, and `AgentsPage`), auto-checking `.devcontainer/devcontainer.json` existence so repos without one (e.g. `AR11`) launch cleanly on GitHub's default 2-core container instead of 422.
- **Agents Tab & Provider Presets:**
  - Added 1-tap `xKiro` (`https://api.xkiro.com/v1`, `qwen/qwen3.8-max:free` & `qwen/qwen3.8-omni-flash:free`), `FreeModel` (`GPT-6.2 Astra`), `AWS Bedrock`, and `Custom Anthropic Compatible` presets to `RecommendedProviders.kt`.
  - Upgraded `AgentsPage.kt` with Custom API (Default) vs AWS Bedrock switcher on Claude Code (`xKiro`/`Custom`) & Codex (`xKiro`/`FreeModel`/`Custom`), dynamic secrets/config preview with 1-tap Copy, and top `Open Codespace` banner.
  - Upgraded `.devcontainer/setup.sh` and `.devcontainer/devcontainer.json` with smart `ruak-claude` and `ruak-codex` launchers (`--custom` / `--bedrock` + auto-detect + TOML validation + zero secret echoing) and `ruak-agy` launcher.
- **Update Banner 404 Fix:**
  - Fixed `UpdateChecker.kt` (returns silent up-to-date `UpdateInfo` on HTTP 404 / blank tag, rethrows `CancellationException`) and `UpdateCard.kt` (never shows red error card for missing releases).
- **Tests Added:**
  - `ai/src/test/java/me/rerere/ai/agent/ToolArgsSanitizerTest.kt`
  - `app/src/test/java/me/rerere/rikkahub/data/github/GitHubV2Test.kt`
  - Dry-run launcher verification (`bash -n`, `--custom`, `--bedrock`, unset checks, no secret leaks, TOML injection guard, `ruak-agy`, JSON validity).

### Earlier Milestones (Merged on `master` at `21d7471`)
- PR #1 (`fe91236`): 32-bit `armeabi-v7a` + `libsimple.so` + FTS5 fallback + PRoot hide + RUAK AGENT branding + bottom nav + Codespaces + web-app `$` & mobile fixes + strict `verify-armv7-apk.sh` & `test-web-app.mjs` CI.
- PR #2 (`21d7471`): Removed remaining rabbit icons/SVG across Android & web-ui, updated all 9 `strings.xml` locales (preserved RikkaHub license notice).

## Remaining / User Actions
- Wait for PR #3 CI to pass 100% green, merge into `master`, and download `app-github-armeabi-v7a-debug.apk` from GitHub Actions `debug-apk` artifact.
- Optional 1-time setup: create a GitHub OAuth App (enable Device Flow) and paste its Client ID in `Settings → GitHub` (or save as `GITHUB_OAUTH_CLIENT_ID` secret); add `xKiro` API key in `Settings → Providers` and GitHub Codespaces Secrets (`XKIRO_API_KEY`).
- For Vercel web deploy: set project Root Directory to `web-app` (not `web-ui`).
- For signed releases: follow `docs/SIGNING_FROM_PHONE.md` to add keystore secrets and run **Build & Release Signed APK**.
- On-device verification (Xiaomi M2006C3LI / Android 11 / 32-bit / 2GB RAM): test OAuth Device Flow, selecting `AR11`, prompt-to-code diff/commit, `Open in Codespace`, and xKiro/Codex/Claude launchers.

