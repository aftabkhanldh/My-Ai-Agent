# UPGRADE_PROGRESS.md — RUAK AGENT

Last updated: 2026-12-27 (branch `upgrade/p1-single-armv7-apk`)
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

- [~] **Phase 1:** Single `armeabi-v7a` APK only, strict verifier & CI/release workflows, run CI on `upgrade/**`, stable signing hook for both release & debug builds, bump `versionCode` to `2` (`upgrade/p1-single-armv7-apk`).
- [ ] **Phase 2:** Never lose work — persist staged edits + conflict detection, `ruak-wip/<conversation>` checkpoint commits, persist agent run with Resume & idempotency, diagnose & normalize malformed tool calls + retry + tests, friendly provider error recovery + context compaction + fallback models, usage/cost meter with 80%/90% warnings.
- [ ] **Phase 3:** Agent tools & autonomy — audit existing tools, add missing GitHub/workflow/issue/release/plan/checkpoint tools, Godot AR11 headless import workflow template, Ask/Auto approval mode with always-confirm protected actions, PAT permission guidance & prompt-injection hardening.
- [ ] **Phase 4:** Background & floating progress — extend `ChatGenerationForegroundService` + partial wake lock + notifications, optional `SYSTEM_ALERT_WINDOW` floating status bubble with Q&A from saved run state, permission screen incl. MIUI Autostart fallback (no Accessibility required).
- [ ] **Phase 5:** Startup — measure cold start, SDK 30 first-frame branded `windowBackground`, move heavy init off main thread/first frame, ~3 s branded cold-start splash with real progress bar & percent (warm start immediate).
- [ ] **Phase 6:** Antigravity tab & in-app browser — diagnose blank WebView, fix popups/file chooser/downloads/desktop toggle/PTR/error+retry/memory release, add safe normal browser (max 3 tabs, history, clear data), honest Google OAuth messaging + open official app/Play Store.
- [ ] **Phase 7:** Branding, defaults, Developer section — single `RUAK AGENT` default assistant with `ruak_logo.png` + safe migration, default user `Aftab Khan` with `aftab_profile.png`, About/launcher/notification icons (single-color silhouette), Developer page with animated photo frame & links.
- [ ] **Phase 8:** Voice — zero-setup Android `SpeechRecognizer` (hi-IN/en-IN/Hinglish) fallback, system TTS (`en-IN`/`hi-IN`) + cloud TTS skipping code/diffs/links, hands-free mode with barge-in & voice commands (never approves protected actions).
- [ ] **Phase 9:** Live Anime UI engine (optional, default OFF) — Compose Canvas live backgrounds, neon translucent theme/animations, original art only, Low/Med/High quality caps, pause/battery-saver/reduced-motion aware, zero per-frame allocations.

---

## Done

- Extracted `RUAK_upload.zip` into repo root, deleted zip, committed and pushed `feature/ruak-branding-assets` (`f0d5602`).
- Completed repository audit and Section 1 verification.
- Created `upgrade/p1-single-armv7-apk` branch.
- **Phase 1 code & workflow updates:**
  - `app/build.gradle.kts`: restricted `ndk.abiFilters` and `splits.abi` to `armeabi-v7a` only with `isUniversalApk = false`, bumped `versionCode` to `2`, closed `local.properties` stream safely with blank checks, and reused the configured `release` signing config for `debug` builds when present.
  - `scripts/verify-armv7-apk.sh`: tightened to fail unless **exactly 1** `armeabi-v7a` APK exists (rejects `arm64-v8a`, `x86_64`, `x86`, `universal`, >1 APK, extra `lib/<abi>/` directories), verifies ELF32 `EM_ARM` headers, and requires `libsimple.so`, `libsqlite3x.so`, `libquickjs.so`, `libtermux.so`, and `libworkspace.so`. Passed 8/8 unit tests (valid, empty, >1 APK, universal, extra ABI, missing `.so`, wrong ELF, `dist` with `mapping.txt`).
  - `.github/workflows/ci.yml`: triggers on `push` to `master`, `main`, and `upgrade/**` (plus `pull_request` and `workflow_dispatch`); optionally configures the permanent keystore for debug APKs when all 4 secrets exist (fails on partial config, warns on none), runs strict verifier, uploads `debug-apk-armeabi-v7a` artifact (14-day retention), and always cleans up signing files.
  - `.github/workflows/build-apk.yml`: stages/verifies/releases only the single `armeabi-v7a` APK, sets `chmod 600` on signing files, uploads `release-apk-armeabi-v7a` workflow artifact, and updates release notes with `versionCode` and Data Backup reminder.
  - `docs/SIGNING_FROM_PHONE.md`: updated Step 6 for single `armeabi-v7a` APK, debug keystore reuse, and Data Backup reminder.
  - Both workflow YAMLs validated cleanly.
  - Fixed AGP `checkSplitsConflicts` CI failure (`'armeabi-v7a' in ndk abiFilters cannot be present when splits abi filters are set`): applied `ndk.abiFilters` only for `bundle*` tasks and `splits.abi` (`include("armeabi-v7a")`, `isUniversalApk = false`) only for APK tasks.
- **Phase 1 GitHub Actions CI GREEN (PR #5: `https://github.com/aftabkhanldh/My-Ai-Agent/pull/5`, commit `b27d891`):**
  - `push` run `52115031826`: **SUCCESS** (8m05s; `web-app-check` 30s, `check` 7m56s).
  - `pull_request` run `52115038337`: **SUCCESS** (6m48s).
  - Single APK verified: `app-github-armeabi-v7a-debug.apk` (**58.54 MB**), **11 valid ELF32 ARM (`EM_ARM`) libraries**, **no other ABIs**, all 5 required core libs present (`libsimple.so`, `libsqlite3x.so`, `libquickjs.so`, `libtermux.so`, `libworkspace.so`).
  - Uploaded artifact: `debug-apk-armeabi-v7a` (id `17977679789`, 59,392,937 bytes zipped, 14-day retention) at `https://github.com/aftabkhanldh/My-Ai-Agent/actions/runs/52115031826`.
  - CI emitted expected warning that signing secrets are not yet configured (ephemeral runner debug keystore used until secrets are added).

## In Progress

- None — Phase 1 complete and awaiting user review (`merge karo` to merge PR #5; device-side checks `NOT TESTED`).

## Next

- Start Phase 2 (`upgrade/p2-never-lose-work`) branched from `upgrade/p1-single-armv7-apk` once user confirms.
- User optional setup: configure the 4 signing secrets on GitHub (`docs/SIGNING_FROM_PHONE.md`) so future CI debug & release builds install cleanly in place.

## Blockers / Notes

- **Signing secrets not yet configured in GitHub:** `gh secret list` is empty. Until Aftab adds `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD`, CI debug builds use the runner's ephemeral debug keystore (so future CI debug builds won't install over the current one without uninstalling once). Remind Aftab to run **Data Backup** before any reinstall or switch between `com.aftabkhanldh.aicoder.debug` and release `com.aftabkhanldh.aicoder`.
- **Device testing:** Cannot test on physical Xiaomi Redmi 9A from VM; device checks will be marked `NOT TESTED` with a Hinglish test checklist.

## Decisions

- **Keep `app/src/main/jniLibs/{arm64-v8a,x86_64}` on disk** for now to avoid unnecessary deletions; `abiFilters` + `splits` strictly prevent them from being packaged into APKs.
- **Branch `upgrade/p1-single-armv7-apk` from `feature/ruak-branding-assets`** so Phase 1 has the extracted assets and master prompt; open PR against `feature/ruak-branding-assets` so the diff contains only Phase 1 changes.
- **Keep `build-apk.yml` on `workflow_dispatch`** (requires secrets + cuts a release), while adding `upgrade/**` to `ci.yml` push triggers and adding `actions/upload-artifact@v4` to both workflows so the APK is downloadable from any run.
- **Keep `versionName = "0.1.0"` and bump `versionCode` from `1` to `2`** for Phase 1.
- **Share permanent keystore with `debug` buildType when `local.properties` provides it** (only in CI when all 4 secrets are set, cleaned up in `if: always()`), never failing fork PRs or secret-less repos.
