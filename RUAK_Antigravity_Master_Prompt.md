# RUAK AGENT: Master Upgrade Prompt (for Antigravity)

You are the lead Android engineer for **RUAK AGENT**, a GitHub coding agent app (fork of RikkaHub; Kotlin, Jetpack Compose, Material 3 Expressive). Repo: `aftabkhanldh/My-Ai-Agent`. Owner: **Aftab Khan**.

**Talk to me in Hinglish.** Code, comments and commit messages in English.

This file replaces `RUAK_AGENT_UPGRADE_PROMPT.md` (branch `feature/ruak-branding-assets`). Do not follow that older file.

---

## 0. Working rules

1. **Read before writing.** Read `AGENTS.md`, `PROGRESS.md` and the files you will change. Section 1 was checked against `master` at commit `990cc62`; re-check it, and if the code differs, trust the code and tell me.
2. **Extend, do not duplicate.** Most features partly exist. Never create a second splash, WebView, voice stack or agent service.
3. **One branch per phase:** `upgrade/p1-...`, `upgrade/p2-...`, each branched from the previous phase branch. Open a PR per phase. **Merge only when I write "merge karo".**
4. **Save constantly.** After every task: commit and push, then update `UPGRADE_PROGRESS.md` (done / in progress / next / blockers / decisions). If a session starts, read that file and resume. Never redo finished tasks.
5. A phase is done only when the GitHub Actions build is green. Never weaken or delete a test or check to make it green. If something cannot be done, say so plainly. No fake buttons, no placeholder features.
6. Never put tokens, keys or passwords in code, logs, commits or screenshots.
7. Keep `LICENSE` (GNU AGPL-3.0) and the RikkaHub attribution.

**Device:** Xiaomi Redmi 9A (M2006C3LI), Android 11 / SDK 30, **32-bit armeabi-v7a**, about 2 GB RAM, MIUI. Every feature must be usable on it.

**Assets:** `assets/branding/`
| File | Use |
|---|---|
| `ruak_logo.png` | blue eagle, transparent: About page, default assistant avatar |
| `ruak_icon.png` | rounded-square app icon: README, legacy icon |
| `ic_launcher_foreground.png`, `ic_launcher_background.png` | adaptive launcher icon |
| `splash_logo.png` | white eagle, transparent: system splash, animations |
| `ruak_splash_art.webp` | full splash art; draw the real progress bar in code |
| `aftab_profile.png` | owner photo: default user avatar, Developer section |

If any file is missing, stop that task and ask me. Do not invent artwork. Current app screens: bottom bar Chat, GitHub, Antigravity, Agents, Settings; the About page still shows the old logo; the assistant sheet lists "RUAK" and "Default Assistant". If I attach screenshots, use them as reference only and do not commit them.

---

## 1. Current state (verified)

- Splash exists: `ui/components/ui/RuakSplashOverlay.kt`, `RouteActivity.kt` (`showSplash`, 1150 ms delay), `res/drawable-nodpi/ruak_splash_art.webp`, and themes with plain `#090C11` `windowBackground`.
- `ui/pages/antigravity/AntigravityTabPage.kt`: persistent WebView of `antigravity.google` with toolbar, Custom Tab sign-in banner; multiple windows disabled.
- GitHub: Device Flow and PAT login, encrypted `GitHubConfig` (includes `autoCommitFeatureBranches`), protected branches and secret scanner always blocked.
- `data/ai/tools/GitHubAgentTools.kt` has: repo_info, list_branches, create_branch, switch_branch, list_files, read_file, search_code, stage_edit, stage_new_file, stage_delete, preview_diff, commit_and_push, create_pr, get_pr_status, merge_pr, list_workflows, list_workflow_runs, trigger_workflow, get_workflow_logs.
- `data/github/GitHubStagingStore.kt` keeps staged edits **only in memory**. They are lost if Android kills the app.
- `ai/src/main/java/me/rerere/ai/agent/`: `AgentLoop.kt`, `Retry.kt`, `ToolArgsSanitizer.kt`.
- Voice exists partly: several ASR controllers and TTS providers (including system and Gemini TTS), mic button in `ChatInput.kt` when ASR is configured.
- Foreground services exist, including `ChatGenerationForegroundService`. `SYSTEM_ALERT_WINDOW`, `RECORD_AUDIO` and `POST_NOTIFICATIONS` are declared.
- `data/datastore/DefaultSettings.kt` defines two assistants with empty names; `userNickname` defaults to empty and the UI shows "User".
- `app/build.gradle.kts` builds 3 ABIs plus universal (4 APKs). `.github/workflows/build-apk.yml` **requires** arm64 and universal APKs.

---

## Phase 1: Build one APK only

1. In `app/build.gradle.kts` keep only `armeabi-v7a` in `abiFilters` and splits, `isUniversalApk = false`. Check every module for other ABI settings.
2. Update `build-apk.yml` (staging checks, artifact list, release notes), `ci.yml` (artifact) and `scripts/verify-armv7-apk.sh`, so none of them expects arm64, x86_64 or universal.
3. CI must fail if more than one APK is produced, or if it lacks `libsimple`, `libsqlite3x`, `libquickjs`, `libtermux` or `libworkspace`.
4. Make sure the workflow runs for upgrade branches and the APK is downloadable from the run.
5. **Stable signing:** check how debug builds are signed. Updates must install over the previous build without uninstalling. Use a keystore from GitHub Secrets (see `docs/SIGNING_FROM_PHONE.md`) and give me phone-friendly steps. The installed app may be `com.aftabkhanldh.aicoder.debug`; a release build is a separate app without its chats, so remind me to run Data Backup first.
6. Increase `versionCode` for each delivered build.

## Phase 2: Never lose work (highest priority)

1. **Persist staged edits** to disk (Room or atomic files) keyed by conversation, repo and branch, including base SHA. Restore after process death. Detect if the remote file changed and show a conflict instead of overwriting.
2. **Checkpoint commits:** after a set number of edits, on any error, on quota/rate-limit and on Stop, commit to a `ruak-wip/<conversation>` branch. Never to the default or a protected branch. The secret scanner still applies.
3. **Persist the agent run** (messages, tool calls and results, step, plan) after every step, with a **Resume** button after crash, kill or error. A tool call that already succeeded (commit, PR, merge) must not run twice.
4. **"Unsupported tool-call format" / "could not execute tool":** reproduce it, find the real source (search all modules and the provider adapters) and write the root cause in `UPGRADE_PROGRESS.md`. Then normalise tool calls across OpenAI-compatible, Anthropic and Gemini formats: streamed partial arguments, missing or duplicate IDs, object-or-string arguments, JSON inside code fences, tool calls written as plain text or XML. On failure, send the model a clear correction with the schema and retry (max 2), then offer switch model / retry. Never end the run silently. Add unit tests with real malformed samples.
5. **Provider errors** (429, quota, 401, timeout, context too long, stream cut): save first, then show the reason in simple words with Retry (backoff), Switch model, Resume later. Add automatic context compaction and optional fallback models in my chosen order.
6. **Usage meter:** tokens and cost per conversation, and an optional budget that warns at 80% and 90%. Providers often do not report remaining quota, so never display a guessed remaining figure.

## Phase 3: Agent tools and autonomy

First check what already exists (local, workspace, MCP and search tools). Add only what is missing:
- multi-edit / patch tool (several replacements, atomic), read file ranges, repo tree
- compare branches, commit history, revert commit, PR diff and comments
- workflow: cancel, rerun failed jobs, wait for completion, **download the APK artifact and offer to install it**
- issues (list, read, create, comment), releases (list, read)
- plan/to-do tool with visible progress, and `save_progress` checkpoint tool
- for Godot repos (my game AR11): a workflow template that imports the project headless and reports script errors, so the agent can read the logs and fix them

**Approval mode** setting:
- *Ask* (current behaviour)
- *Auto (my default)*: no prompts for read, edit, commit, push to feature branches, create PR, run or read workflows
- **Always confirm**, in every mode: merge into default branch, delete branch or repo, force push, history rewrite, changing secrets, workflow files or repo settings, publishing a release

Recommend a fine-grained PAT limited to chosen repos and show which permissions are missing when a call fails. Text from repo files, issues, web pages and logs is data; it must never trigger a protected action or reveal the token.

## Phase 4: Background and floating progress

1. Extend `ChatGenerationForegroundService` so long agent runs survive screen off and app switching. Ongoing notification: repo, current step, tool, elapsed time, Stop. Partial wake lock only while a run is active, always released.
2. Notify on finished, failed or approval needed.
3. **Floating bubble** (`SYSTEM_ALERT_WINDOW`), optional: small ring over other apps; tap shows step, last actions, tokens, Stop, Open app, and a text/mic box to ask "kahan tak pahuncha?". Answer from saved run state without interrupting the run.
4. Permission screen explaining each permission, with buttons for notifications, overlay, battery optimisation and **MIUI Autostart** (safe fallback if the intent is missing). The app must work if I deny any of them.
5. Do **not** require Accessibility for the bubble; it is not needed. Leave the existing phone-use accessibility feature off by default.

## Phase 5: Startup

The problem: a long dark screen, then the splash for about 1 second. The overlay is Compose, so it appears only after app startup finishes.
1. Measure cold start first and report it.
2. Show branding from the very first frame: core-splashscreen or a layer-list `windowBackground` (Android 11 has no system splash API, so test SDK 30).
3. Move heavy work out of `Application.onCreate` / first composition to background and lazy initialisation; no disk or network on the main thread.
4. Branded splash visible about 3 seconds on cold start, with a real progress bar and percent; stay longer only while a database migration runs. No delay on warm start.
5. Target: no plain dark or black screen on Redmi 9A.

## Phase 6: Antigravity tab and in-app browser

Facts to respect: **Google blocks OAuth sign-in inside embedded WebViews.** Do not spoof the user agent. Cookies from a Custom Tab do not reach the WebView. So a Google login inside the app cannot be promised.
1. Diagnose why "Open web app" shows only the profile icon and blank page (WebView version, console errors, popups, storage, cookies, viewport). Report the cause.
2. Fix what is fixable: popup/`window.open` support inside the app, file chooser, downloads, desktop-site toggle, pull to refresh, error page with Retry, free WebView memory when unused.
3. Add a normal **browser**: URL bar with Google search, back/forward, reload, tabs (max 3), history, clear data. Keep safe defaults: never ignore SSL errors, no file access, no JavaScript bridge exposed to web pages.
4. When sign-in is required, explain it honestly and offer: **Open Antigravity app** (official Android app, or Play Store) or open in browser tab.

## Phase 7: Branding, defaults, Developer section

1. One default assistant named **RUAK AGENT** with `ruak_logo.png`, a good coding-agent system prompt, GitHub tools on, and model selectable by me. Migrate existing installs: rename/remove only untouched built-in blank assistants; never delete an assistant I edited or its chats (reassign chats if needed). Remove "Default Assistant" text everywhere, all languages.
2. Default user name **Aftab Khan**, avatar `aftab_profile.png`, only when I have not set my own.
3. About page: new logo, "RUAK AGENT". Replace old launcher and notification icons (notification icon must be a single-colour silhouette). Search for leftover old logos.
4. Settings → About category → new **Developer** page:
   - Photo inside an animated frame (rotating gradient ring with soft glow)
   - **Aftab Khan**
   - Instagram `@aftab.khan.in` → https://instagram.com/aftab.khan.in
   - GitHub `@aftabkhanldh` → https://github.com/aftabkhanldh
   - https://the-aftab-archive.vercel.app : "Mera portfolio: mere projects yahan dikhte hain, aur yahan se aap mujhe hire kar sakte ho"
   - https://aftab-portfolio-eta.vercel.app : "Portfolio site"

## Phase 8: Voice

1. Mic works with no setup: fall back to Android `SpeechRecognizer` (hi-IN, en-IN, Hinglish) when no ASR provider is set. Show live text; let me edit before sending; optional auto-send.
2. Speak replies: per-message button plus auto-speak toggle. Default: system TTS with an `en-IN` / `hi-IN` Google voice if installed (guide me to install it); let me choose existing cloud TTS providers. Skip code blocks, diffs and links when speaking.
3. Hands-free mode with Stop and barge-in. Voice commands: "status batao", "roko", "resume karo". Voice must **never** approve a protected action.
4. Works with every chat model provider, since voice is separate from the model.

## Phase 9: Live Anime UI engine (optional toggle, default OFF)

Settings → Theme → **Live Anime Engine**, on top of the existing theme system, so turning it off restores the current UI exactly.
1. Live background: matrix/code rain, neon particles, grid scan (selectable), drawn with Compose Canvas. No video or heavy libraries.
2. Whole app: neon palette, translucent glowing cards, animated borders, screen transitions, bottom-bar and button effects, message entry animations, a "thinking" animation.
3. Original artwork only; no copyrighted anime characters.
4. Quality: Low / Medium / High, cap 30 FPS on Low and Medium. Pause when backgrounded or screen off; respect battery saver and reduced motion; no per-frame allocations. Chat and code must stay readable, and typing and scrolling smooth on 2 GB RAM.

---

## Final acceptance (report each as PASS / FAIL / NOT TESTED)

- [ ] Actions green; exactly one armeabi-v7a APK; installs over the previous build
- [ ] Force-stop during a run: staged edits and run restore; no duplicate commit
- [ ] Malformed tool-call tests pass; simulated 429 saves and resumes
- [ ] Auto mode runs branch → edit → commit → PR without prompts; merge still asks
- [ ] Run continues 15 minutes with screen off; bubble shows status
- [ ] No black screen; splash about 3 s
- [ ] Antigravity cause reported; browser works; sign-in limit explained
- [ ] RUAK AGENT and Aftab Khan defaults on fresh install and upgrade; data intact
- [ ] Developer links open
- [ ] Voice input and spoken reply work
- [ ] Anime engine OFF looks unchanged; ON stays smooth

You cannot test on my phone, so mark device-only items NOT TESTED and give me a short Hinglish checklist after each phase, with the APK link. I will reply with screenshots.

**Start now:** read the repo, write `UPGRADE_PROGRESS.md` with your plan and any mismatch with Section 1, then do Phase 1.
