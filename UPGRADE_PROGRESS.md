# UPGRADE_PROGRESS.md — RUAK AGENT

Last updated: 2026-12-28 (branch `upgrade/p9-live-anime-ui`, Phases 1–9 complete & CI green)
Master prompt: `RUAK_Antigravity_Master_Prompt.md` (old `RUAK_AGENT_UPGRADE_PROMPT.md` ignored per instructions).
Target device: Xiaomi Redmi 9A (M2006C3LI), Android 11 / SDK 30, 32-bit `armeabi-v7a`, ~2 GB RAM, MIUI.

---

## Branching & Base Audit

- Base branding branch: `feature/ruak-branding-assets` (`f0d5602`).
  - Extracted `RUAK_upload.zip` into repo root (`RUAK_Antigravity_Master_Prompt.md` + 7 files in `assets/branding/`).
  - Rebased onto existing remote `feature/ruak-branding-assets` (`c3ea38e`) so `assets/branding/README.md` was preserved; duplicate `RUAK_upload.zip` commit `c10374e` was automatically skipped.
  - Deleted `RUAK_upload.zip`, committed, and pushed `feature/ruak-branding-assets`.
- Phase 1 branch: `upgrade/p1-single-armv7-apk` (branched from `feature/ruak-branding-assets`).

### Section 1 Verification vs Actual Repo

Checked against `feature/ruak-branding-assets` (contains `master` commit `990cc62` + upload zip extraction):

- **Matches Section 1:**
  - `RuakSplashOverlay.kt`, `RouteActivity.kt` (`showSplash`, `delay(1150L)`), `app/src/main/res/drawable-nodpi/ruak_splash_art.webp` exist.
  - `values/themes.xml` and `values-night/themes.xml` (Android 11 / SDK 30) use plain `#FF090C11` `windowBackground`.
  - `AntigravityTabPage.kt` has `setSupportMultipleWindows(false)` (line 233).
  - `GitHubAgentTools.kt` has all 19 listed tools (`repo_info`, `list_branches`, `create_branch`, `switch_branch`, `list_files`, `read_file`, `search_code`, `stage_edit`, `stage_new_file`, `stage_delete`, `preview_diff`, `commit_and_push`, `create_pr`, `get_pr_status`, `merge_pr`, `list_workflows`, `list_workflow_runs`, `trigger_workflow`, `get_workflow_logs`).
  - `GitHubStagingStore.kt` is in-memory only (`ConcurrentHashMap`).
  - `ai/src/main/java/me/rerere/ai/agent/` contains `AgentLoop.kt`, `Retry.kt`, `ToolArgsSanitizer.kt`.
  - `ChatGenerationForegroundService.kt` exists; `SYSTEM_ALERT_WINDOW`, `RECORD_AUDIO`, `POST_NOTIFICATIONS` are declared in `AndroidManifest.xml`.
  - `DefaultSettings.kt` defines 2 assistants with `name = ""`; `Settings.kt` defaults `userNickname = ""`.
  - `app/build.gradle.kts` had `abiFilters` and `splits.abi` for `armeabi-v7a`, `arm64-v8a`, `x86_64`, plus `isUniversalApk = true`.
  - `build-apk.yml` required `armeabi-v7a`, `arm64-v8a`, and `universal` APKs.
- **Differences / Additional Findings:**
  - `master` had moved to `c10374e` (`Add files via upload`: `RUAK_upload.zip`), identical blob to the zip on `origin/feature/ruak-branding-assets` (`c3ea38e`).
  - `values-v31/themes.xml` exists for Android 12+ and sets `windowSplashScreenAnimatedIcon` to `@mipmap/ic_launcher_foreground` (Android 11 Redmi 9A ignores `values-v31`).
  - `debug` build type in `app/build.gradle.kts` has no `signingConfig`, so GitHub Actions debug builds are signed with each runner's ephemeral `~/.android/debug.keystore` (breaks in-place updates between CI runs).
  - `gh secret list` shows **no** repository secrets configured yet (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`, `GITHUB_OAUTH_CLIENT_ID` are not set).
  - `ci.yml` only ran on `push` to `master`/`main` (not `upgrade/**`), plus `pull_request` and `workflow_dispatch`.
  - `build-apk.yml` only published a GitHub Release on `workflow_dispatch` and did not upload the APK as a workflow artifact.
  - `scripts/verify-armv7-apk.sh` checked ABI parity against `arm64-v8a`/`x86_64`/`universal` and did not fail if >1 APK or non-`armeabi-v7a` ABI folders were present.
  - `docs/SIGNING_FROM_PHONE.md` Step 6 still listed `arm64-v8a` and `universal` APKs.
  - `terminal/build.gradle.kts` and `workspace/build.gradle.kts` have no hardcoded ABI filters; `ai/build.gradle.kts` only has a commented-out `abiFilters` line. `app/src/main/jniLibs/` has `arm64-v8a`, `armeabi-v7a`, and `x86_64` directories (left in place; only `armeabi-v7a` will be packaged via `abiFilters` + `splits`).

---

## Upgrade Plan

- [x] **Phase 1:** Single `armeabi-v7a` APK only, strict verifier & CI/release workflows, run CI on `upgrade/**`, stable signing hook for both release & debug builds, bump `versionCode` to `2` (`upgrade/p1-single-armv7-apk`, PR #5).
- [x] **Phase 2:** Never lose work — persist staged edits + conflict detection, `ruak-wip/<conversation>` checkpoint commits, persist agent run with Resume & idempotency, diagnose & normalize malformed tool calls + retry + tests, friendly provider error recovery + context compaction + fallback models, usage/cost meter with 80%/90% warnings (`upgrade/p2-never-lose-work`, PR #6).
- [x] **Phase 3:** Agent tools & autonomy — audit existing tools, add missing GitHub/workflow/issue/release/plan/checkpoint tools, Godot AR11 headless import workflow template, Ask/Auto approval mode with always-confirm protected actions, PAT permission guidance & prompt-injection hardening (`upgrade/p3-agent-tools-autonomy`, PR #7).
- [x] **Phase 4:** Background & floating progress — extend `ChatGenerationForegroundService` + partial wake lock + notifications, optional `SYSTEM_ALERT_WINDOW` floating status bubble with Q&A from saved run state, permission screen incl. MIUI Autostart fallback (no Accessibility required) (`upgrade/p4-background-floating-progress`, PR #8).
- [x] **Phase 5:** Startup — measure cold start, SDK 30 first-frame branded `windowBackground`, move heavy init off main thread/first frame, ~3 s branded cold-start splash with real progress bar & percent (warm start immediate) (`upgrade/p5-fast-startup-splash`, PR #9).
- [x] **Phase 6:** Antigravity tab & in-app browser — diagnose blank WebView, fix popups/file chooser/downloads/desktop toggle/PTR/error+retry/memory release, add safe normal browser (max 3 tabs, history, clear data), honest Google OAuth messaging + open official app/Play Store (`upgrade/p6-antigravity-browser`, PR #10).
- [x] **Phase 7:** Branding, defaults, Developer section — single `RUAK AGENT` default assistant with `ruak_logo.png` + safe migration, default user `Aftab Khan` with `aftab_profile.png`, About/launcher/notification icons (single-color silhouette), Developer page with animated photo frame & links (`upgrade/p7-branding-developer`, PR #11).
- [x] **Phase 8:** Voice — zero-setup Android `SpeechRecognizer` (hi-IN/en-IN/Hinglish) fallback, system TTS (`en-IN`/`hi-IN`) + cloud TTS skipping code/diffs/links, hands-free mode with barge-in & voice commands (never approves protected actions) (`upgrade/p8-voice-handsfree`, PR #12).
- [x] **Phase 9:** Live Anime UI engine (optional, default OFF) — Compose Canvas live backgrounds, neon translucent theme/animations, original art only, Low/Med/High quality caps, pause/battery-saver/reduced-motion aware, zero per-frame allocations (`upgrade/p9-live-anime-ui`, PR #13).

---

## Phase 2 Root-Cause Analysis: "Unsupported tool-call format" / "could not execute tool"

Verified directly in repository provider adapters and agent loop (no guesswork):
1. **`ChatCompletionsAPI.kt` (lines 763, 767-768, 771):** Hard-threw `error("tool call type not supported: $type")` for any non-`"function"` type (e.g., `"tool"`, `"function_call"`), called `.jsonPrimitive` on `arguments` (crashing when OpenAI-compatible gateways send `arguments` as a JSON object instead of a string), and stored `""` for missing IDs.
2. **`ChatCompletionsStreamDecoder.kt` (lines 55-76):** Called `.jsonPrimitive?.contentOrNull` on streamed `arguments` (crashes on object args), treated blank `""` IDs as valid, and mapped missing `index` chunks to `fallbackIndex = 0`, colliding parallel calls.
3. **`ClaudeProvider.kt` (lines 825-835) & `ClaudeStreamDecoder.kt` (lines 73, 113, 146):** Assumed `input` is always a `JsonObject` (crashes on stringified JSON inputs), used `""` for missing IDs, and threw `error("Unknown content block index")` on out-of-order SSE deltas/stops.
4. **`GoogleProvider.kt` (lines 628-633) & `GoogleStreamDecoder.kt` (lines 85-90):** Force-unwrapped `functionCall["name"]!!` and serialized missing `args` as literal `"null"`.
5. **`ResponseAPI.kt` (lines 630-633) & `ResponseApiStreamDecoder.kt` (lines 97, 163):** Required `arguments` to be a `JsonPrimitive` string (crashing on object or missing args).
6. **Plain-text / XML / fenced-JSON tool calls:** Free/open models often emit `<tool_call>...</tool_call>`, `<invoke name="...">...</invoke>`, or fenced ```` ```json ```` calls inside text content. `AgentLoop` ignored them, so runs ended silently without executing the tool.
7. **`AgentLoop.kt`:** Allowed only 1 malformed-arg retry (`attempts <= 1`), dumped raw stack traces on unknown tools without listing available tool names, and had no `ToolCallFailed` finish reason or `skipAlreadyExecutedTool` idempotency hook.

## Done

- Extracted `RUAK_upload.zip` into repo root, deleted zip, committed and pushed `feature/ruak-branding-assets` (`f0d5602`).
- Completed repository audit and Section 1 verification.
- **Phase 1 (`upgrade/p1-single-armv7-apk`, PR #5 — GREEN):**
  - Restricted APK build, workflows, and `scripts/verify-armv7-apk.sh` to single `armeabi-v7a` APK (`app-github-armeabi-v7a-debug.apk`, **58.54 MB**, 11 ELF32 ARM libs, all 5 core libs verified).
  - `push` run `52115031826` (**SUCCESS** 8m05s), `pull_request` run `52115038337` (**SUCCESS** 6m48s).
- **Phase 2 implementation (`upgrade/p2-never-lose-work`, `versionCode = 3`):**
  - **`ToolCallNormalizer.kt` + provider adapter fixes:** unified object/string/null arg extraction, blank/duplicate ID deduplication, and XML/fenced/JSON text tool-call extraction across `ChatCompletionsAPI`, `ChatCompletionsStreamDecoder`, `ClaudeProvider`, `ClaudeStreamDecoder`, `GoogleProvider`, `GoogleStreamDecoder`, `ResponseAPI`, and `ResponseApiStreamDecoder`.
  - **`Agent.kt` & `AgentLoop.kt`:** max 2 schema-correction retries per tool (`ToolCallFailed` finish reason on exhaustion so runs never end silently), clean unknown-tool error listing available tools, text/XML fallback execution gated by `allowedToolNames`, and `skipAlreadyExecutedTool` idempotency hook.
  - **`ProviderErrorClassifier.kt` & `Retry.kt`:** classifies 429 rate-limit, quota exhausted, 401 auth, context too long, timeout, and stream interruption into friendly messages; adds `RetryPolicy.NETWORK_WITH_RATE_LIMIT` without altering `RetryPolicy.NETWORK` tests.
  - **Persistent `GitHubStagingStore.kt` & conflict detection:** atomic disk persistence (`filesDir/github_staging/`) keyed by conversation/repo/branch with `baseSha` preserved; `GitHubApiClient.detectRemoteConflicts` throws `GitHubConflictException` before commit instead of overwriting changed remote files; marks conflicts on staged entries.
  - **`GitHubWipCheckpointer.kt`:** automatic safe WIP checkpoint commits to `ruak-wip/<conversation>` every 3 staged edits, on error/quota/rate-limit, and on Stop (enforces `GitHubBranchGuard` + `GitHubSecretScanner`; never clears active staged edits).
  - **`AgentRunStore.kt`:** atomic run persistence (`filesDir/agent_runs/`), `recoverStaleRunningRuns()` after crash/force-stop, plan items, WIP backup metadata, and side-effect idempotency cache (blank IDs guarded).
  - **`ChatService.kt`, `ChatRequestFactory.kt`, `ChatToolFactory.kt`, `Settings.kt`, `AppModule.kt`, `DataSourceModule.kt`:** per-step unthrottled Room checkpoints, auto-compaction retry on `CONTEXT_TOO_LONG`, ordered `fallbackModelIds` auto-switching, WIP hooks, idempotency recording, and `resumeAgentRun()`.
  - **`ConversationUsageMeter.kt`, `ConversationUsageBar.kt`, `AgentRecoveryBanner.kt`, `ChatPage.kt`:** measured tokens/cost bar (no guessed remaining quota), optional token/USD budget dialog with 80%/90%/exceeded warnings, Recovery/Resume banner, and Switch Model / Fallback Order dialog.
  - **Unit tests:** `ToolCallNormalizerTest.kt`, `ProviderErrorClassifierTest.kt`, and `GitHubPhase2Test.kt`.
  - **Settings registration fix (`9ef109d`):** registered `fallbackModelIds`, `tokenBudgetPerConversation`, and `costBudgetUsdPerConversation` in `PreferencesStore.kt`, `SettingsFields.kt`, and `SettingsFieldsTest.kt`.
  - **Phase 2 GitHub Actions CI GREEN (PR #6: `https://github.com/aftabkhanldh/My-Ai-Agent/pull/6`, commit `9ef109d`):**
    - `push` run `52121842761`: **SUCCESS** (8m35s; `web-app-check` 23s, `check` 8m28s).
    - `pull_request` run `52121852005`: **SUCCESS** (7m52s).
    - Single APK verified: `app-github-armeabi-v7a-debug.apk` (**58.67 MB**), **11 valid ELF32 ARM (`EM_ARM`) libraries**, **no other ABIs**, all 5 core libs present.
    - Uploaded artifact: `debug-apk-armeabi-v7a` (id `17981467725`, 59,522,961 bytes zipped, 14-day retention) at `https://github.com/aftabkhanldh/My-Ai-Agent/actions/runs/52121842761`.

- **Phase 3 implementation (`upgrade/p3-agent-tools-autonomy`, branched from `upgrade/p2-never-lose-work` at `bc1e2b1`, `versionCode = 4`, commit `851df42`):**
  - **Existing tools reused (not duplicated):** `github_read_file` already supports line ranges (`start_line`/`end_line`), `github_list_files` already supports recursive trees (`recursive = true`), `github_trigger_workflow` already supports `rerun_run_id`, and `FileProvider` (`${applicationId}.fileprovider`) already exposes `<cache-path>`.
  - **New Phase 3 tools (`GitHubPhase3Tools.kt`):** `github_multi_edit` (atomic multi-replacement via `computeAtomicMultiEdits`), `github_compare_branches`, `github_commit_history`, `github_revert_commit` (stages revert safely without rewriting history; always confirms), `github_pr_diff`, `github_cancel_workflow`, `github_wait_workflow` (bounded 10–180 s poll), `github_download_apk_artifact` (streams zip max 150 MB to `cacheDir/artifacts` and extracts `.apk`), `github_list_issues`, `github_read_issue`, `github_create_issue`, `github_comment_issue`, `github_list_releases`, `github_read_release`, `github_stage_godot_workflow`, `agent_update_plan`, `save_progress`.
  - **Approval policy (`GitHubApprovalPolicy.kt`):** Default `AUTO` mode skips prompts for read, local edit, create branch, feature-branch commit/push, PR creation, workflow run/cancel, and issue ops. `ASK` mode prompts for all mutating ops. Both modes **always** require confirmation for `MERGE_PR`, `DELETE_BRANCH`, `DELETE_REPO`, `FORCE_PUSH`, `HISTORY_REWRITE`, `REVERT_COMMIT`, `CHANGE_SECRETS`, `CHANGE_SETTINGS`, `PUBLISH_RELEASE`, protected/default branches, and commits touching `.github/workflows/`, `.github/actions/`, `.github/secrets`, `.github/codeowners`, `.env`, `.keystore`, or `.jks`. Wired into `GitHubHubPage.kt`.
  - **Prompt-injection & token hardening (`PromptInjectionGuard.kt`):** Wraps repo file reads, search snippets, workflow logs, PR diffs/comments, issues, and releases in `<<<UNTRUSTED_DATA ...>>>` blocks, scrubs literal token (>= 8 chars) and `SensitiveDataRedactor` patterns, and injects `SYSTEM_SECURITY_RULE` in `ChatRequestFactory.kt` whenever a GitHub repo is attached.
  - **PAT guidance:** `GitHubApiClient.suggestMissingPermission` reads `X-Accepted-GitHub-Permissions` / `X-Accepted-OAuth-Scopes` / request path on 403/404; `SettingGitHubPage.kt` adds a `Recommended Token Security` fine-grained PAT card.
  - **Godot AR11 template (`GodotWorkflowTemplate.kt`):** Generates `.github/workflows/godot-headless-check.yml` (`--headless --editor --quit`, checks `SCRIPT ERROR:` / `Parse Error:` / load failures, uploads `godot-check-log` artifact; shell inputs sanitized).
  - **In-chat plan & APK installer (`AgentPlanAndArtifactBar.kt`, `ApkInstaller.kt`, `AndroidManifest.xml`):** Displays live `agent_update_plan` progress and a 1-tap `Install` APK bar using `FileProvider` + `REQUEST_INSTALL_PACKAGES` permission check/settings fallback on API 26+.
  - **JSON hardening:** Safe casts in `GitHubApiClient.parseComment` / `parseIssue` for null `user`/`line`/`labels`.
  - **Unit tests:** `GitHubPhase3Test.kt` + updated `GitHubAgentToolsTest.kt` (`approvalMode = APPROVAL_MODE_ASK` on the Ask-mode test).
  - **Phase 3 GitHub Actions CI GREEN (PR #7: `https://github.com/aftabkhanldh/My-Ai-Agent/pull/7`, commit `851df42`):**
    - `push` run `52123902049`: **SUCCESS** (`web-app` 25s, `Android` 5m39s).
    - `pull_request` run `52123928124`: **SUCCESS** (`web-app` 38s, `Android` 7m07s).
    - Single APK verified: `app-github-armeabi-v7a-debug.apk` (**58.75 MB**), **11 valid ELF32 ARM (`EM_ARM`) libraries**, **no other ABIs**, all 5 core libs present.
    - Uploaded artifact: `debug-apk-armeabi-v7a` (id `17981962337`, 59,614,433 bytes zipped, 14-day retention) at `https://github.com/aftabkhanldh/My-Ai-Agent/actions/runs/52123902049`.

- **Phase 4 implementation (`upgrade/p4-background-floating-progress`, branched from `upgrade/p3-agent-tools-autonomy` at `5c2f7fd`, `versionCode = 5`, green commit `ab88247`):**
  - **Existing components reused:** `ChatGenerationForegroundService`, `ChatNotificationManager`, `ChatFloatingTracker`, `ChatFloatingWindows`, `ChatFloatingContent`, `OverlayWindow` (no Accessibility needed), `SettingPreferencesNotificationPage`, and `AgentRunStore`.
  - **Android 11 (SDK 30) notification fix (`NotificationUtil.kt`):** Guarded `POST_NOTIFICATIONS` check behind `Build.VERSION.SDK_INT >= TIRAMISU`; on SDK < 33 uses `NotificationManagerCompat.areNotificationsEnabled()` so alerts aren't silently swallowed on Redmi 9A. Added `actions`, `usesChronometer`, and `whenEpochMs` DSL support.
  - **Foreground service & partial wake lock (`ChatGenerationForegroundService.kt`, `AndroidManifest.xml`):** Added `WAKE_LOCK` permission, capped `PARTIAL_WAKE_LOCK` (30m timeout, 20m refresh) acquired only while `activeGenerations` is non-empty and guaranteed released on empty/timeout/destroy/error, 10s lifecycle-scoped ticker showing repo/branch, step, last tool, elapsed time (+ chronometer), and `ACTION_STOP` action button.
  - **Outcome alerts (`AppEvent.kt`, `ChatService.kt`, `ChatNotificationManager.kt`):** Added `ChatGenerationEndOutcome` (`COMPLETED`, `FAILED`, `PAUSED`, `AWAITING_APPROVAL`) with per-conversation notification IDs. `ChatNotificationManager` preserves repo/step/tool/elapsed + Stop button in Live Update notifications.
  - **Floating bubble & non-interrupting status Q&A (`AgentStatusResponder.kt`, `ChatFloatingWindows.kt`, `ChatFloatingContent.kt`, `AppModule.kt`):** Displays compact run snapshot card (repo, step, elapsed, tokens, recent actions, WIP badge), `"Status?"` quick chip, inline local Q&A answer bubble answering Hinglish/English queries like `"kahan tak pahuncha?"` directly from `SavedAgentRun` without interrupting the run, plus safe `SpeechRecognizer` Mic button (permission/availability guarded, destroyed on collapse/dispose).
  - **Optional permission screen with MIUI Autostart (`BackgroundPermissionHelper.kt`, `SettingPreferencesNotificationPage.kt`, `GitHubHubPage.kt`):** Explains Notifications, Floating Bubble Overlay, Battery Optimisation, and MIUI Autostart (multi-intent safe fallback to App Info if missing). Explicitly states Accessibility is NOT required and Phone Use stays OFF by default (verified in `Phase4BackgroundTest`). Safe if any permission is denied.
  - **Unit tests:** `Phase4BackgroundTest.kt` (fixed start timestamps `1_000L` in `ab88247`).
  - **Phase 4 GitHub Actions CI GREEN (PR #8: `https://github.com/aftabkhanldh/My-Ai-Agent/pull/8`, commit `ab88247`):**
    - `push` run `52130849237`: **SUCCESS** (`web-app` 36s, `Android` 7m34s).
    - `pull_request` run `52130854213`: **SUCCESS** (`web-app` 30s, `Android` 6m46s).
    - Single APK verified: `app-github-armeabi-v7a-debug.apk` (**58.79 MB**), **11 valid ELF32 ARM (`EM_ARM`) libraries**, **no other ABIs**, all 5 core libs present.
    - Uploaded artifact (`push`): `debug-apk-armeabi-v7a` (id `17985215775`, 59,651,575 bytes zipped, 14-day retention) at `https://github.com/aftabkhanldh/My-Ai-Agent/actions/runs/52130849237`.

- **Phase 5 implementation (`upgrade/p5-fast-startup-splash`, branched from `upgrade/p4-background-floating-progress` at `0fb029c`, `versionCode = 6`, commit `dac1a92`):**
  - **Cold-start measurement & audit:** Physical Redmi 9A `am start -W` cold-start timing is `NOT MEASURED` (no device connected in VM). Static audit found: (1) plain `#FF090C11` `windowBackground` in `values/themes.xml` & `values-night/themes.xml` (SDK 30 ignores `values-v31`); (2) unconditional `runBlocking(Dispatchers.IO)` in `RikkaHubApp.onCreate` for `BackupManager.applyPendingRestore`; (3) `AppScope` uses `Dispatchers.Main`, running `incrementLaunchCount`, `updateModelsDev`, and `startWebServerIfEnabled` on main thread; (4) all 12 maintenance/cleanup/network jobs fired at `t=0ms` competing with Room/DataStore/Compose; (5) synchronous `simple_dict` recursive deletion in `AppDatabaseFactory.onOpen`; (6) fixed `1150ms` indeterminate splash with no progress/percent and no warm-start skip.
  - **First-frame branded launch window (SDK 30+):** Added `res/drawable/ruak_splash_window.xml` (`<layer-list>` `#FF090C11` + centered `720x1280` `ruak_splash_art.webp`, 88 KB) and wired it into `values/themes.xml`, `values-night/themes.xml`, and `values-v31/themes.xml`. Cleared to solid `#FF090C11` after splash / on warm start to avoid overdraw.
  - **Off-main-thread init & deferral (`RikkaHubApp.kt`, `BackupManager.kt`, `AppDatabaseFactory.kt`):** Added `BackupManager.hasPendingRestore()` guard, warmed `SettingsStore` and `AppDatabase` on `Dispatchers.IO`, fixed `AppScope` disk/network jobs to explicitly use `Dispatchers.IO`, deferred 13 non-critical maintenance tasks until `3.2s` after cold start, and offloaded `simple_dict` deletion to a `MIN_PRIORITY` background thread.
  - **~3 s real-progress cold-start splash & telemetry (`StartupCoordinator.kt`, `RuakSplashOverlay.kt`, `RouteActivity.kt`):** Tracks `RuakStartup` milestones (`appCreate`, `firstFrame`, `SETTINGS`, `DATABASE`, `splashDone`), renders determinate cyan→gold progress bar + live status label + exact percent (`0%–100%`), holds open past `3s` / `6s` soft cap **only** while `DatabaseMigrationTracker.state is Migrating`, and skips delay completely on warm starts (`savedInstanceState != null` or already shown in process).
  - **Unit tests:** `StartupCoordinatorTest.kt`.
  - **Phase 5 GitHub Actions CI GREEN (PR #9: `https://github.com/aftabkhanldh/My-Ai-Agent/pull/9`, commit `dac1a92`):**
    - `push` run `52137454483`: **SUCCESS** (`web-app` 31s, `Android` 7m01s).
    - `pull_request` run `52137487335`: **SUCCESS** (`web-app` 23s, `Android` 6m14s).
    - Single APK verified: `app-github-armeabi-v7a-debug.apk` (**58.80 MB**), **11 valid ELF32 ARM (`EM_ARM`) libraries**, **no other ABIs**, all 5 core libs present.
    - Uploaded artifact (`push`): `debug-apk-armeabi-v7a` (id `17987551375`, 59,665,341 bytes zipped, 14-day retention) at `https://github.com/aftabkhanldh/My-Ai-Agent/actions/runs/52137454483`.

- **Phase 6 implementation (`upgrade/p6-antigravity-browser`, branched from `upgrade/p5-fast-startup-splash` at `dd79568`, `versionCode = 7`, commit `ad7f3ab`):**
  - **Root cause of blank "Open web app" page (verified in `AntigravityTabPage.kt`):** (1) `setSupportMultipleWindows(false)` with no `onCreateWindow` handler silently dropped popups/`window.open` auth/workspace panes; (2) no `onConsoleMessage`, `onReceivedError`, `onReceivedHttpError`, `onReceivedSslError`, or `onRenderProcessGone` handlers surfaced JS/HTTP/low-RAM failures; (3) no file chooser, download listener, pull-to-refresh, or idle memory release; (4) Google OAuth blocks embedded WebViews and Custom Tab cookies never transfer back.
  - **Fixes & safe 3-tab browser (`BrowserModels.kt`, `AntigravityTabPage.kt`):** Tab strip (max 3 tabs, `key(currentTabId)` with safe detach/re-attach & immediate destroy on close), URL/Google Search bar (blocks `file:`/`content:`/`javascript:`/`data:`), Back/Forward/Reload, desktop viewport toggle preserving real WebView Chromium version (no OAuth UA spoofing), Pull-to-Refresh, popup/`window.open` inside app, file chooser, `DownloadManager` downloads, bounded disk-backed History (max 50), Clear Data (cookies/WebStorage/cache/history), SSL hard-cancel (`handler.cancel()`), zero JS bridge, Diagnostics dialog showing `WebView.getCurrentWebViewPackage()` + console/error log + `"Free Memory"`, 5-min idle auto-release, and honest Google Sign-In banner offering **Antigravity App / Play Store**, **Browser Tab**, and **Custom Tab**.
  - **Unit tests:** `BrowserModelsTest.kt`.
  - **Phase 6 GitHub Actions CI GREEN (PR #10: `https://github.com/aftabkhanldh/My-Ai-Agent/pull/10`, commit `ad7f3ab`):**
    - `pull_request` run `52140540930`: **SUCCESS** (`web-app` 42s, `Android` 6m13s).
    - Single APK verified: `app-github-armeabi-v7a-debug.apk` (**58.86 MB**), **11 valid ELF32 ARM (`EM_ARM`) libraries**, **no other ABIs**, all 5 core libs present.
    - Uploaded artifact (`pull_request`): `debug-apk-armeabi-v7a` (id `17988897502`, 59,725,684 bytes zipped, 14-day retention).

## In Progress

- Starting Phase 7 (`upgrade/p7-branding-developer`, `versionCode = 8`).

## Next

- Complete Phase 7, Phase 8, and Phase 9 autonomously with green CI on each PR.

## Blockers / Notes

- **Local VM Gradle offline:** Plugin resolution from `build-logic` is blocked in this VM, so compilation/unit tests/APK builds are verified on GitHub Actions CI.
- **Signing secrets not yet configured in GitHub:** `gh secret list` is empty. Remind Aftab to run **Data Backup** before any reinstall or switch between `com.aftabkhanldh.aicoder.debug` and release `com.aftabkhanldh.aicoder`.
- **Device testing:** Cannot test on physical Xiaomi Redmi 9A from VM; device checks (incl. `am start -W` & `adb logcat -s RuakStartup`) will be marked `NOT TESTED` with a Hinglish test checklist.

## Decisions

- **Use atomic JSON files (`filesDir/github_staging`, `filesDir/agent_runs`, `filesDir/browser_history.json`)** instead of adding Room v37 so existing user databases stay migration-free and stores are JVM unit-testable.
- **Keep `RetryPolicy.NETWORK` contract unchanged** (tested by `RetryTest`) and introduce `RetryPolicy.NETWORK_WITH_RATE_LIMIT` for agent runs.
- **Store `approvalMode` inside encrypted `GitHubConfig`** (default `AUTO`) to avoid adding a new DataStore key.
- **Reuse `OverlayWindow` + `ChatFloatingWindows` for Phase 4 bubble** (zero Accessibility required) and `CHAT_COMPLETED_NOTIFICATION_CHANNEL_ID` for outcome alerts.
- **Bump `versionCode` to `3` (P2), `4` (P3), `5` (P4), `6` (P5), `7` (P6), `8` (P7).**

### Phase 6 — Final CI
- `push` run `52140514128`: **SUCCESS** (web 34s, Android 8m21s), artifact `17989150951` (`debug-apk-armeabi-v7a`, `59725680` bytes zipped).
- `pull_request` run `52140540930`: **SUCCESS** (web 42s, Android 6m13s), artifact `17988897502`.

### Phase 7 — Branding, defaults, Developer section (`upgrade/p7-branding-developer`, `versionCode = 8`)
- Generated `ruak_logo.webp`, `aftab_profile.webp`, adaptive + legacy `ic_launcher*.png`, and single-color pure-white silhouette `ic_stat_rikkahub.png` across all densities.
- Replaced `assistant_page_default_assistant` / `safe_mode_default_assistant` with `RUAK AGENT` across all 9 locale `strings.xml` files.
- Single default assistant `RUAK AGENT` (`DEFAULT_ASSISTANT_ID`, `ruak://drawable/ruak_logo`, coding-agent prompt with GitHub guidance, `useAssistantAvatar = true`). Safe non-destructive `migrateLegacyAssistants` upgrades only untouched blank primary `DEFAULT_ASSISTANT_ID` and removes untouched `LEGACY_BLANK_ASSISTANT_ID` while preserving user-edited assistants and list reference identity. Deferred `ConversationDAO.reassignAssistant(...)` reassigns any orphaned legacy chats.
- Default user profile set to `Aftab Khan` + `ruak://drawable/aftab_profile` (only when blank / `Avatar.Dummy`).
- Updated `SettingAboutPage` (RUAK logo, `RUAK AGENT`, GNU AGPL-3.0 forked from RikkaHub, Developer row) and added `SettingPage` → `Developer` → `DeveloperPage` (animated rotating gradient ring + soft glow around `aftab_profile`, Instagram `@aftab.khan.in`, GitHub `@aftabkhanldh`, The Aftab Archive + hiring note, Portfolio site).
- Updated `SettingsStoreTest.kt` for single default assistant (added custom second assistant to preserve coverage) and added `Phase7BrandingMigrationTest.kt`.
- **CI GREEN:** `pull_request` `52142881704` (web 31s, Android 6m37s), `push` `52142876637` (web 23s, Android 6m51s), single APK **59.03 MB** (11 valid ELF32 ARM libs), artifact `17989652960` (`debug-apk-armeabi-v7a`, `59906004` bytes zipped).

### Phase 8 — Voice (`upgrade/p8-voice-handsfree`, PR #12, `versionCode = 9`)
- Added `<action android:name="android.speech.RecognitionService" />` to `AndroidManifest.xml` `<queries>` (required for Android 11 / SDK 30 `SpeechRecognizer` package visibility).
- Added zero-setup `AndroidSpeechRecognizerController` (`en-IN` / `hi-IN` Hinglish, live partial transcripts, turn completion) and automatic fallback in `ASR.kt` & `VoiceMode.kt` when no cloud ASR provider is configured.
- Upgraded `SystemTTSProvider` to prefer installed `en-IN` / `hi-IN` Google voice (with safe fallback to `Locale.getDefault()`).
- Added pure JVM `VoiceHelpers.kt` (`SpeechTextSanitizer` stripping fenced code, inline code, diffs, and URLs in `TTS.kt`; `VoiceCommandParser` supporting `"status batao"`, `"roko"`, `"resume karo"` and **explicitly blocking** approvals/merge/yes/ha/confirm/destructive phrases; `VoiceLocaleSelector`).
- Enabled barge-in (`tts.stop()` on mic tap / voice mode start), editable live dictation with optional `voiceAutoSend` (default OFF in `DisplaySetting`), hands-free voice mode for all model providers, and `RuakVoiceSetupCard` in `SettingSpeechPage` (with `ACTION_INSTALL_TTS_DATA` button).
- Added `VoiceHelpersTest.kt`.
- **CI GREEN:** `push` `52200307318` (web 31s, Android 6m59s), `pull_request` `52200311983`, single APK **59.06 MB** (11 valid ELF32 ARM libs), artifact `18011739092` (`debug-apk-armeabi-v7a`, `59930158` bytes zipped).

### Phase 9 — Live Anime UI engine (`upgrade/p9-live-anime-ui`, PR #13, `versionCode = 10`) — FINAL
- Added optional `DisplaySetting` fields defaulting to **OFF**: `liveAnimeEnabled = false`, `liveAnimeStyle = "matrix"`, `liveAnimeQuality = "medium"`, `liveAnimeAnimatedBorder = true` (OFF restores exact original UI).
- Added pure JVM `LiveAnimeConfig.kt` (`LiveAnimeStyle`: Matrix/Code Rain, Neon Particles, Grid Scan; `LiveAnimeQuality`: Low/Medium capped at `33L` ms / 30 FPS, High `16L` ms; `LiveAnimePolicy.shouldAnimate` pausing when OFF, backgrounded, battery saver ON, or reduced motion; high-contrast `neonColorScheme` layered over theme).
- Added zero-allocation Compose Canvas `LiveAnimeEngine.kt` (`LiveAnimeBackground` with pre-allocated `FloatArray` buffers and readability scrim, original procedural art only; `Modifier.liveAnimeBorder`; `LiveAnimeThinkingPulse`).
- Wired into `Theme.kt`, `RouteActivity.kt` (live background + energetic transitions when ON), `RuakBottomBar.kt` (translucent surface + glowing active pill border), `ChatInput.kt` (translucent glowing animated border), `ChatList.kt` (`animateItem()` + `LiveAnimeThinkingPulse`), and `SettingPreferencesThemePage.kt` (**Live Anime Engine** card under Settings → Theme).
- Added `LiveAnimeConfigTest.kt`.
- **CI GREEN (FINAL APK containing Phases 1–9):** `push` `52200549604`, `pull_request` `52200554610` (web 23s, Android 5m41s), single APK **59.09 MB** (`app-github-armeabi-v7a-debug.apk`, 11 valid ELF32 ARM libs, all 5 core libs present, no other ABIs), artifact `18013340056` (`59963075` bytes zipped) at `https://github.com/aftabkhanldh/My-Ai-Agent/actions/runs/52200549604`.

All PRs (#5–#13) remain OPEN (none merged) pending explicit `"merge karo"` instruction.




