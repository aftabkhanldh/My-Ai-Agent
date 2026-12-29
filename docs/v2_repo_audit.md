# RUAK AGENT V2 — Phase 0 Repository Audit

Branch: `feat/ruak-agent-v2-upgrade` (branched from `master` at `c10374e`)  
Note: Open PRs #5–#14 (`upgrade/p1-*`..`upgrade/p10-ui-fix`) exist on GitHub and are NOT merged into `master`; this upgrade pack branch is built cleanly on top of `master` without altering those PRs.

## 1. Module & Package Layout

Modules in `settings.gradle.kts`:
`:app`, `:ai`, `:search`, `:speech`, `:common`, `:document`, `:web`, `:material3`, `:ui`, `:workspace`, `:terminal`, `:app:baselineprofile`, `:mediagen`, `:oauth`.

- Primary namespace: `me.rerere.rikkahub`
- **`applicationId`**: `com.aftabkhanldh.aicoder` (unchanged; `debug` buildType appends `.debug`)
- **`minSdk`**: `26` | **`compileSdk`**: `37` (`minorApiLevel = 2`) | **`targetSdk`**: `37`
- **`versionCode` / `versionName`**: currently `1` / `"0.1.0"` (will bump to `2` / `"0.2.0"` for upgrade)
- **Product flavors** (`distribution` dimension): `github` (default, `IS_PLAY_STORE = false`), `play` (`IS_PLAY_STORE = true`)
- **ABI Filters & Splits** (`app/build.gradle.kts`):
  - `ndk.abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86_64")`
  - `splits.abi`: enabled for APK tasks, includes `armeabi-v7a`, `arm64-v8a`, `x86_64`, `isUniversalApk = true`
  - `packaging.jniLibs.useLegacyPackaging = true`
- Existing native `.so` verification script: `scripts/verify-armv7-apk.sh` (ensures `libsimple.so`, `libsqlite3x.so`, `libquickjs.so`, `libtermux.so`, `libworkspace.so` parity in `lib/armeabi-v7a/`).
- No new `.so` libraries will be added.
- Note on `AndroidManifest.xml`: `android:largeHeap="true"` and `android:allowBackup="false"` already exist on `master`; both remain untouched per non-destructive upgrade rules (`allowBackup` and existing file paths must not change).

## 2. Signing Configuration (Names Only — No Secrets)

- Location: `app/build.gradle.kts` (`signingConfigs.create("release")`)
- Reads `local.properties` keys: `storeFile`, `storePassword`, `keyAlias`, `keyPassword`
- Release build type uses `signingConfigs.getByName("release")` with `optimization.enable = true`.
- CI / Release workflow: `.github/workflows/build-apk.yml` (`workflow_dispatch`), reads GitHub repository secrets:
  - `KEYSTORE_BASE64`
  - `KEYSTORE_PASSWORD`
  - `KEY_ALIAS`
  - `KEY_PASSWORD`
  (All 4 secrets exist in `aftabkhanldh/My-Ai-Agent` repository settings; none are stored locally on this VM.)
- `SecretCipher` (`app/src/main/java/me/rerere/rikkahub/utils/SecretCipher.kt`) uses Android Keystore alias `ai_coder_secret_cipher` (untouched).
- New `PairingKeys` will use a separate alias `ruak_bridge_pairing`.

## 3. Room Database

- Class: `app/src/main/java/me/rerere/rikkahub/data/db/AppDatabase.kt`
- Factory: `app/src/main/java/me/rerere/rikkahub/data/db/AppDatabaseFactory.kt` (WAL mode, no `fallbackToDestructiveMigration` in app code — only referenced in generated baseline profile text)
- Current **version**: `36` (with `AutoMigration(from = 35, to = 36)`)
- Schema export: `ksp { arg("room.schemaLocation", "$projectDir/schemas") }`; committed JSON files up to `35.json`.
- **Entities & real table names** (from `35.json`):
  1. `ConversationEntity` -> `ConversationEntity`
  2. `MemoryFileEntity` -> `memory_file`
  3. `MemoryConsolidationEntity` -> `memory_consolidation`
  4. `GenMediaEntity` -> `GenMediaEntity`
  5. `MessageNodeEntity` -> `message_node` (columns: `id`, `conversation_id`, `node_index`, `messages` JSON `List<UIMessage>`, `select_index`)
  6. `ManagedFileEntity` -> `managed_files`
  7. `FavoriteEntity` -> `favorites`
  8. `WorkspaceEntity` -> `workspaces`
  9. `FolderEntity` -> `conversation_folder`
  10. `MediaCreationSessionEntity` -> `media_creation_session`
  11. `MediaCreationNodeEntity` -> `media_creation_node`
  12. `MediaCreationRecordEntity` -> `media_creation_record`
  13. `TranslationHistoryEntity` -> `translation_history`
  14. `UsageRecordEntity` -> `usage_record`
- Existing manual migrations: `6_7`, `11_12`, `13_14`, `14_15`, `15_16`, `27_28`, `30_31`, `32_33`, `34_35` plus auto-migrations `1..36`.
- **V2 DB Migration (`Migration_36_37`)**: strictly additive!
  - `ALTER TABLE message_node ADD COLUMN modelId TEXT DEFAULT NULL`
  - `ALTER TABLE message_node ADD COLUMN isFallback INTEGER NOT NULL DEFAULT 0`
  - `ALTER TABLE message_node ADD COLUMN collapsedSummary TEXT DEFAULT NULL`
  - `CREATE TABLE IF NOT EXISTS scratchpad (sessionId TEXT NOT NULL, key TEXT NOT NULL, content TEXT NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(sessionId, key))`
  - `CREATE TABLE IF NOT EXISTS state_blocks (sessionId TEXT NOT NULL, upToTurn INTEGER NOT NULL, content TEXT NOT NULL, createdAt INTEGER NOT NULL, PRIMARY KEY(sessionId, upToTurn))`
  - Plus backward-compatible defaulted fields on `UIMessage` (`actualModelId: String? = null`, `isFallback: Boolean = false`, `collapsedSummary: String? = null`).

## 4. DataStore / SharedPreferences Keys for Secrets

- File: `settings` PreferencesDataStore (`app/src/main/java/me/rerere/rikkahub/data/datastore/PreferencesStore.kt`, mapped in `SettingsFields.kt`).
- Encrypted secret-bearing keys (via `SecretCipher` AES-256-GCM, prefix `v1:`):
  - `providers` (API keys, OAuth tokens, headers)
  - `github_config` (PAT / OAuth `accessToken`, `oauthClientId`, active repo/branch)
  - `api_connectors` (keys, passwords, headers)
  - `network_setting` (proxy credentials)
  - `search_services`
  - `mcp_servers`
  - `webdav_config`
  - `s3_config`, `upload_s3_config`
  - `media_generation_providers`, `tts_providers`, `asr_providers`
  - `web_server_access_password`
- `BackupManager.SECRET_JSON_KEYS` strips `apiKey`, `accessToken`, etc. on export.
- Note: `SettingsFieldsTest` strictly verifies `SETTINGS_FIELDS` matches all `Settings` properties and `STORED_KEYS`. All V2 settings (`max_steps`, `max_read_streak`, `max_tokens_turn`, `max_cost_turn`, `compact_threshold`, `fallback_policy`, `model_prices`, `bridge_url_override`, `voice_input_locale`, `voice_barge_in`, `sensitive_packages`) will be strictly **additive**.

## 5. Key Architecture File Paths

- **Agent loop**: `ai/src/main/java/me/rerere/ai/agent/Agent.kt`, `AgentLoop.kt`, `ToolArgsSanitizer.kt`, `Retry.kt`
- **Chat orchestration**: `app/src/main/java/me/rerere/rikkahub/service/ChatService.kt`, `app/src/main/java/me/rerere/rikkahub/data/ai/ChatRequestFactory.kt`
- **Provider clients**: `ai/src/main/java/me/rerere/ai/provider/providers/openai/ChatCompletionsAPI.kt`, `ChatCompletionsStreamDecoder.kt`, `ResponseAPI.kt`, `claude/ClaudeProvider.kt`, `google/GoogleProvider.kt`, `bedrock/BedrockProvider.kt`
- **Tool registry & factories**: `app/src/main/java/me/rerere/rikkahub/data/ai/tools/ChatToolFactory.kt`, `GitHubAgentTools.kt`, `app/src/main/java/me/rerere/rikkahub/data/github/GitHubApiClient.kt`, `GitHubStagingStore.kt`, `CodespacesApiClient.kt`
- **Attachment handling**: `app/src/main/java/me/rerere/rikkahub/ui/components/ai/ChatAttachmentPicker.kt`, `AttachmentChips.kt`, `app/src/main/java/me/rerere/rikkahub/utils/ChatUtil.kt`, `app/src/main/java/me/rerere/rikkahub/data/files/FilesManager.kt`, `app/src/main/java/me/rerere/rikkahub/data/ai/transformers/DocumentAsPromptTransformer.kt`
- **Chat header & message badges**: `app/src/main/java/me/rerere/rikkahub/ui/pages/chat/ChatPage.kt` (`TopBar`, `ActiveRepoPillBar`), `app/src/main/java/me/rerere/rikkahub/ui/components/message/ChatMessageAvatar.kt`
- **Existing voice / floating / phone control**: `app/src/main/java/me/rerere/rikkahub/ui/pages/chat/VoiceMode.kt`, `VoiceSessionController.kt`, `ui/floating/ChatFloatingWindows.kt`, `phoneuse/PhoneController.kt`
- **Agents tab & bottom nav**: `app/src/main/java/me/rerere/rikkahub/ui/pages/agents/AgentsPage.kt`, `ui/components/nav/RuakBottomBar.kt`, `RouteActivity.kt`

## 6. Places Opening Chrome, Custom Tab, or WebView

- `app/src/main/java/me/rerere/rikkahub/utils/ContextUtil.kt:126` (`Context.openUrl`)
- `app/src/main/java/me/rerere/rikkahub/ui/pages/agents/AgentsPage.kt`: lines 305, 320, 333, 458, 463, 543 (opens Codespaces `webUrl`, secrets page, auth URL in browser — **Phase C replaces Codespace & agent launching with native bridge/terminal/in-app panel**)
- `app/src/main/java/me/rerere/rikkahub/ui/pages/github/GitHubCodespaceQuickSheet.kt`: lines 300, 320, 330, 404 (opens Codespace `webUrl` / terminal URL in browser — **Phase C replaces with native connect/terminal**)
- `app/src/main/java/me/rerere/rikkahub/ui/pages/antigravity/AntigravityTabPage.kt`: `android.webkit.WebView` (lines 9–10, 71, 172, 205, 279) — **Phase C keeps native CLI Agents/Terminal flow as primary without browser/WebView for Codespace/agents**
- `app/src/main/java/me/rerere/rikkahub/ui/pages/github/SettingGitHubPage.kt`: lines 150, 439, 511, 652 (OAuth Device Flow / PAT creation — legitimate 1-time auth)
- `app/src/main/java/me/rerere/rikkahub/ui/pages/github/GitHubHubPage.kt:335`, `GitHubDiffCommitSheet.kt:159,182`, `GitHubActionsSheet.kt:260` (external view links)
- `app/src/main/java/me/rerere/rikkahub/ui/pages/webview/WebViewPage.kt`, `HighlightCodeBlock.kt`, `Mermaid.kt`, `WorkspaceFileEditorPage.kt` (existing rich-text/mermaid/editor `me.rerere.ui.webview.WebView` — left untouched per rule 6)
- `app/src/main/java/me/rerere/rikkahub/ui/pages/setting/SettingAboutPage.kt:208,214,220`, `SettingPage.kt:340`, `QuickStartDeepSeekTab.kt:90,157` (external docs/links)
- `app/src/main/java/me/rerere/rikkahub/ui/pages/extensions/workspace/WorkspaceTerminalSession.kt:171`, `WorkspaceDetailPage.kt:299`, `VideoPlayerDialog.kt:110`

## 7. Root Causes of the 8 Bugs (File & Line)

1. **Bug 1 — Archive & file attachments**:
   - `app/src/main/java/me/rerere/rikkahub/utils/ChatUtil.kt:37-65`: `ALLOWED_FILE_EXTENSIONS` rejects `.zip`, `.tar.gz`, `.tgz`, `.gd`, `.gdshader`, `.tscn`, `.tres`, `.godot`, `.cfg`.
   - `app/src/main/java/me/rerere/rikkahub/data/ai/transformers/DocumentAsPromptTransformer.kt:82`: calls `file.readText()` directly with no streaming/manifest/size cap, causing OOM on large files or binary garbage on archives.
   - `app/src/main/java/me/rerere/rikkahub/ui/components/ai/AttachmentChips.kt:191-200`: document chips have no "Upload to Repo" / "Upload to Codespace" actions.
2. **Bug 2 — Real shell / Codespace execution**:
   - `app/src/main/java/me/rerere/rikkahub/ui/pages/agents/AgentsPage.kt:458,463,543` and `GitHubCodespaceQuickSheet.kt:300,320,330,404`: Codespaces and CLI agents open `webUrl` in Chrome instead of a native bridge/terminal.
   - No `PairingKeys`, beacon discovery, `BridgeClient`, `ruak_bridge.py` assets, or `shell_exec`/`fs_*`/`zip_*`/`terminal_*` tools exist in `ChatToolFactory.kt`.
3. **Bug 3 — Incomplete tool suite**:
   - `app/src/main/java/me/rerere/rikkahub/data/ai/tools/GitHubAgentTools.kt:59-827`: missing `github_get_repo_tree` (truncated flag + `path_prefix`), `github_read_file_range` (`N|line` raw media), `github_list_tags`, `github_create_tag`, `github_list_releases`, `github_list_commits`, `github_get_commit_diff`, `github_delete_branch`, `github_merge_branch`, `github_patch_file` (with 409 retry), `github_batch_commit` (with 422 non-FF retry), `github_delete_file`, `github_upload_binary_or_zip`, `github_get_workflow_run_logs`, `load_tool_group`, `task_plan_update`, `scratchpad_save`, `scratchpad_read`. All enabled tools are sent on every request (~large token overhead) instead of grouped loading (`core` + `github_read`).
4. **Bug 4 — Repair-first tool JSON parser**:
   - `ai/src/main/java/me/rerere/ai/agent/ToolArgsSanitizer.kt:168-170`: turns non-JSON stringified arrays (e.g. broken or multi-line strings) into 1-element string array instead of schema-aware repair / `splitLines` / strict `SCHEMA_ERROR`. Lacks bare keys, Python `True/False/None`, raw newlines/tabs in strings, invalid backslash escapes, aliases (`file_path -> path`, `command -> cmd`), enum case normalization, and unknown-key dropping.
   - `ai/src/main/java/me/rerere/ai/agent/AgentLoop.kt:71,229-245`: allows only 1 malformed retry instead of 2 per tool (`SchemaRetryTracker`) and emits multi-line JSON instead of concise 1-line `SCHEMA_ERROR`.
   - `ai/src/main/java/me/rerere/ai/provider/providers/openai/ChatCompletionsStreamDecoder.kt:78`: `finishReason` is captured but `length`-truncated tool calls are not explicitly blocked/retried with raised `max_tokens`.
5. **Bug 5 — Provider sanitizer & fallback extractor**:
   - No `<value#...>` / `</value#...>` stripping or edge-only content tag stripping exists in `ToolArgsSanitizer.kt` or `AgentLoop.kt`.
   - No fallback XML/tag/JSON tool-call extraction (`<tool_call>`, `<function=...>`, `<arg_key>/<arg_value>`, `<invoke>`) exists when native `tool_calls` are empty.
   - Streaming UI renders raw `<tool_call` / `<function=` / `<invoke` markup instead of masking tail with "Preparing tool...".
6. **Bug 6 — Read-loop & infinite-step breaker**:
   - `ai/src/main/java/me/rerere/ai/agent/Agent.kt:25`: `maxSteps = 256` default — allows runaway 40+ read loops and unbounded token/cost burn.
   - No `LoopGuard` exists to cache duplicate reads (and covered line ranges), cap read-only streak at 6, detect shell read-only commands (`cat/grep/ls/git log`), block 3x identical non-read calls, or pause on step/token/cost ceilings with "Continue (+8 steps)".
7. **Bug 7 — Context hygiene**:
   - `app/src/main/java/me/rerere/rikkahub/data/ai/ChatRequestFactory.kt:302`: uses message-count truncation (`limitContext`), not tool output head/tail capping (7K), intra-turn age collapsing (last 6 results / 4 turns + large write args), or token-threshold `StateBlock` compaction (35K / manual Compact button) persisted in `state_blocks` + scratchpad key listing.
   - `app/src/main/java/me/rerere/rikkahub/data/ai/tools/ChatToolFactory.kt:26`: `MAX_TOOL_OUTPUT_CHARS = 32 * 1024`, only active when PRoot rootfs is ready — GitHub tool outputs go uncapped.
8. **Bug 8 — Honest fallback UI & budget guard**:
   - `app/src/main/java/me/rerere/rikkahub/service/ChatService.kt:757-761,791-825`: no `FallbackController`, no `ModelUiState`, no quota/rate-limit/server/network classification, no ASK dialog, no tight-limit fallback cap (6 steps / 50K tokens), no amber non-dismissable banner with `Stop` & `Switch model`, and `UIMessage` / `ChatMessageAvatar` do not show `response.model` / `isFallback` truth badge.

## 8. Baseline Build & Test Status

- `python3 bridge/test_bridge.py`: **15/15 PASS** (verified in 3.69s).
- `android/core`: pack states 36/36 JUnit tests pass with Kotlin 2.0.21; will be copied and executed in `:app:testGithubDebugUnitTest`.
- Android SDK `platforms;android-37.2` installed on VM (`compileSdk 37 minorApiLevel 2`).
- Note: `./gradlew` baseline check encountered `org.gradle.kotlin.kotlin-dsl:6.6.4` resolution issue in `build-logic` under Gradle 9.6.0 (investigating separately before running Phase A tests).

## 9. File-by-File Plan

- **Phase A (Reliability & Cost Protection)**:
  - `app/src/main/assets/02_COMPLETE_TOOL_SCHEMAS.json`
  - `app/src/main/java/me/rerere/rikkahub/agentv2/*.kt` (9 pure-Kotlin core files from `android/core/src/`, adapted package `me.rerere.rikkahub.agentv2`)
  - `app/src/test/java/me/rerere/rikkahub/agentv2/CoreTest.kt` & `RegistryTest.kt`
  - `ai/src/main/java/me/rerere/ai/ui/Message.kt` (additive `actualModelId`, `isFallback`, `collapsedSummary`)
  - `app/src/main/java/me/rerere/rikkahub/data/db/entity/MessageNodeEntity.kt`, `ScratchpadEntity.kt`, `StateBlockEntity.kt`, `dao/AgentStateDAO.kt`, `migrations/Migration_36_37.kt`, `AppDatabase.kt` (v37), `AppDatabaseFactory.kt`
  - `app/src/main/java/me/rerere/rikkahub/data/datastore/Settings.kt`, `PreferencesStore.kt`, `SettingsFields.kt`, `SettingsNormalization.kt`, `SettingsFieldsTest.kt`
  - `app/src/main/java/me/rerere/rikkahub/data/ai/AgentRuntimeCoordinator.kt` (wraps Provider/Tools with `ToolRegistryLoader`, `ToolArgsRepair`, `SchemaRetryTracker`, `ProviderSanitizer`, `LoopGuard`, `ContextHygiene`, `FallbackController`, `ModelUiState`, `finish_reason=length` guard)
  - `app/src/main/java/me/rerere/rikkahub/data/ai/ChatRequestFactory.kt`, `service/ChatService.kt`, `ui/pages/chat/ChatVM.kt`, `ChatPage.kt`, `ChatMessageAvatar.kt` (fallback banner, Continue +8, Compact, actual-model header/badge, tool-prep streaming mask)
  - `app/src/main/java/me/rerere/rikkahub/ui/pages/setting/SettingAgentGuardPage.kt` + route in `RouteActivity.kt` + row in `SettingPage.kt`
  - `app/src/test/java/me/rerere/rikkahub/data/db/migrations/Migration_36_37_Test.kt`
- **Phase B (Attachments & Complete GitHub Tools)**:
  - `app/src/main/java/me/rerere/rikkahub/data/files/AttachmentStore.kt`
  - `app/src/main/java/me/rerere/rikkahub/utils/ChatUtil.kt`, `data/ai/transformers/DocumentAsPromptTransformer.kt`, `ui/components/ai/AttachmentChips.kt`, `ChatAttachmentPicker.kt`
  - `app/src/main/java/me/rerere/rikkahub/data/github/GitHubApiClient.kt` (tree truncated+prefix, read range raw, tags, create tag, releases, commits, commit diff, delete branch w/ default/protected refusal, merge branch 201/204/409, patch file w/ 409 retry, batch commit w/ delete + 422 retry, delete file, streaming base64 upload <=40MB + release asset, workflow run logs, rate-limit readable errors)
  - `app/src/main/java/me/rerere/rikkahub/data/ai/tools/GitHubAgentTools.kt`, `RuakToolRegistry.kt` (`load_tool_group`, `task_plan_update`, `scratchpad_save`, `scratchpad_read`, grouped loading, confirm levels)
  - `app/src/test/java/me/rerere/rikkahub/data/github/GitHubV2ExecutorTest.kt` (HTTP loopback/MockWebServer tests)
- **Phase C (Native Codespace & CLI Agents)**:
  - `app/src/main/assets/bridge/ruak_bridge.py`, `setup_ruak_bridge.sh` (unchanged)
  - `app/src/main/java/me/rerere/rikkahub/codespace/CodespaceConnect.kt`, `BridgeSessionManager.kt`, `CodespaceSetupService.kt`, `NativeTerminal.kt`, `CodespacePanelPage.kt`
  - `app/src/main/java/me/rerere/rikkahub/data/ai/tools/CodespaceTools.kt` (`codespace_list`, `codespace_control`, `shell_exec`, `fs_*`, `zip_*`, `terminal_*`, `codespace_upload_attachment`)
  - Update `AgentsPage.kt` and `GitHubCodespaceQuickSheet.kt` to use native bridge/terminal (no browser launch for Codespace/agents)
  - Instrumented test `app/src/androidTest/java/me/rerere/rikkahub/codespace/PairingKeysTest.kt`
- **Phase D (Permissions Center, Floating Overlay, Accessibility, Live Voice Mode)**:
  - `app/src/main/res/xml/ruak_accessibility.xml`, `app/src/main/res/values/strings.xml`, `app/src/main/AndroidManifest.xml` (merged additively)
  - `app/src/main/java/me/rerere/rikkahub/permissions/PermissionsCenter.kt`
  - `app/src/main/java/me/rerere/rikkahub/overlay/FloatingAgentOverlay.kt`, `RuakAccessibilityService.kt`
  - `app/src/main/java/me/rerere/rikkahub/voice/LiveVoiceEngine.kt`, `LiveSessionAndHud.kt`
  - Wire `OverlayHostProvider.host` and `VoiceAgentProvider.agent` in `RikkaHubApp.kt`; add `device_get_screen` / `device_action` tool group with confirmation + sensitive-package block + untrusted-screen escalation; add Settings entry & Home status pill & Live Mode toolbar button (barge-in default: Tap).
