# 🚀 RUAK AGENT - COMPLETE UPGRADATION MASTER PROMPT

## ⚠️ IMPORTANT: BRAND ASSETS LOCATION
**Assets यहाँ से लेना है:**
📁 `assets/branding/` folder (इस repository में)

Required files:
- ✅ `ruak_logo.png` (App logo for About section)
- ✅ `ruak_icon.png` (Launcher icon)
- ✅ `splash_logo.png` (Splash screen)
- ✅ `aftab_profile.png` (Developer photo - circular)

**इन files को use करना है respective places पर!**

---

## 🎯 CRITICAL: APK BUILD INSTRUCTION

### **⚠️ DEVICE-SPECIFIC BUILD:**
```
Device: Redmi 9A (32-bit ARM)
Architecture: armeabi-v7a

BUILD ONLY ONE APK (Not 4 variants):
- universal.apk ❌ (बड़ा है)
- arm64-v8a.apk ❌ (64-bit, तेरे device पे चलेगा मगर unnecessary)
- armeabi-v7a.apk ✅ (32-bit - Redmi 9A के लिए)
- x86.apk ❌ (Emulator के लिए)

INSTRUCTION:
Build केवल "armeabi-v7a" (32-bit) APK 
जो तेरे Redmi 9A पे सही से चले
Actions workflow में सिर्फ 32-bit build enable रखना
```

---

## 📋 TASK BREAKDOWN (PRIORITY ORDER)

### ✅ **TASK 1: Splash Screen Fix** 🔴 CRITICAL
**Problem:** Black screen for 3-4 minutes, then splash shows for 1 second

**Solution:**
```kotlin
// Use AndroidX SplashScreen API
// Create proper splash with smooth transition

Implementation:
1. Create SplashActivity.kt OR use MainActivity's splash screen API
2. Use assets/branding/splash_logo.png as splash icon
3. Set window background to avoid black screen
4. Show splash for 3-4 seconds with animation
5. Smooth transition to main app

Files to Create/Modify:
- Create: SplashActivity.kt (if needed)
- Modify: AndroidManifest.xml (launcher activity)
- Modify: res/values/styles.xml (splash theme)
- Add: res/drawable/splash_logo.xml (use provided asset)
- Add: res/values/colors.xml (splash_bg color)

Key Points:
- NO BLACK SCREEN at startup
- Immediate splash display
- Use provided splash_logo.png
- Animation: scale/pulse effect
- Duration: 3000-4000ms
```

---

### ✅ **TASK 2: Anti-Gravity Built-in Browser** 🔴 CRITICAL
**Problem:** "Open Web App" click करने से सिर्फ Google profile icon दिखता है, screen blank

**Solution:**
```kotlin
// Replace Chrome Custom Tab with proper WebView

Implementation:
1. Create AntiGravityWebView.kt component
2. Full WebView configuration:
   - javaScriptEnabled = true
   - domStorageEnabled = true
   - databaseEnabled = true
   - loadsImagesAutomatically = true
   - mixedContentMode = MIXED_CONTENT_ALWAYS_ALLOW
   - builtInZoomControls = true
   - displayZoomControls = false
   - allowFileAccess = true
   - userAgentString = "Chrome-like full UA"

3. WebViewClient setup:
   - Proper page loading callbacks
   - Progress bar indicator
   - Error handling with retry
   - SSL certificate handling
   - Cookie sync

4. UI Features:
   - URL bar with refresh/stop button
   - Back/Forward navigation
   - Share URL option
   - Open in external browser (optional)

Files to Create/Modify:
- Create: app/src/main/java/me/rerere/rikkahub/ui/components/AntiGravityWebView.kt
- Create: res/layout/webview_antigravity.xml (if needed)
- Modify: IndexPage.kt (Anti-Gravity section)
- Modify: AndroidManifest.xml (permissions if needed)

Key Points:
- Full website rendering (Google, GitHub, etc.)
- No external browser/Chrome tab
- Built-in to app
- All features work (login, cookies, JS)
```

---

### ✅ **TASK 3: Default Assistant Fix** 🟡 HIGH
**Problem:** "Default Assistant" dummy placeholder showing

**Solution:**
```kotlin
// Replace dummy with RUAK AGENT

Implementation:
1. Default assistant name: "RUAK AGENT" (NOT "Default Assistant")
2. Use assets/branding/ruak_logo.png as assistant logo
3. Pre-select RUAK when app first opens
4. Remove any placeholder/dummy assistants

Code Changes:
- Settings/Assistant configuration
- Default preferences initialization
- Logo resource update

Files to Modify:
- AssistantSettingsScreen.kt (or similar)
- Default configuration files
- Use: assets/branding/ruak_logo.png for logo
```

---

### ✅ **TASK 4: Default Profile Name & Image** 🟡 HIGH
**Solution:**
```kotlin
// Set default user profile

Implementation:
1. Default name: "Aftab Khan" (NOT "User")
2. Default image: assets/branding/aftab_profile.png
3. Initialize on first launch

Preferences:
val userName = "Aftab Khan"
val userImage = R.drawable.aftab_profile

Files to Modify:
- ProfileScreen.kt or UserProfile.kt
- UserPreferences data class
- Add: res/drawable/aftab_profile.png (from assets)
```

---

### ✅ **TASK 5: Developer Section in About** 🟢 MEDIUM
**Location:** Settings → About section

**Add new "Developer" category card:**
```kotlin
// Add Developer Info Card

UI Layout:
┌─────────────────────────────────┐
│     ┌───────────┐               │
│     │ PROFILE   │  Aftab Khan  │
│     │  (circle) │  Full Stack  │
│     │           │  Developer   │
│     └───────────┘               │
│                                 │
│  📸 Instagram: @aftab.khan.in  │
│  🐙 GitHub: @aftabkhanldh       │
│  🌐 Portfolio: the-aftab-archive │
│  💼 Hire Me: aftab-portfolio    │
└─────────────────────────────────┘

Clickable Links:
- https://instagram.com/aftab.khan.in
- https://github.com/aftabkhanldh
- https://the-aftab-archive.vercel.app
- https://aftab-portfolio-eta.vercel.app

Files to Modify:
- SettingsScreen.kt or AboutScreen.kt
- Create DeveloperSection.kt component
- Use: assets/branding/aftab_profile.png (circular)

Key Points:
- Circular profile image with border
- All links clickable (open in browser)
- Consistent Material 3 design
```

---

### ✅ **TASK 6: App About Section Logo Update** 🟢 MEDIUM
**Location:** About section (app's own about)

**Implementation:**
```kotlin
// Update app logo in About section

1. Replace existing logo with assets/branding/ruak_logo.png
2. Resize for different densities:
   - mdpi: 48x48
   - hdpi: 72x72
   - xhdpi: 96x96
   - xxhdpi: 144x144
3. Add subtle pulse animation on load
4. Keep "RUAK AGENT" text below with proper typography

Files to Modify:
- AboutScreen.kt or similar
- res/drawable/ (add ruak_logo.png variants)
- Use provided asset from assets/branding/
```

---

### ✅ **TASK 7: Anime Theme Engine** 🔵 COMPLEX (OPTIONAL)
**Location:** Settings (new toggle)

**Implementation Phases:**

#### Phase 1: Background Animation
```kotlin
// Create Matrix Rain OR Particle Effect

Option A - Matrix Rain:
class MatrixRainView.kt
- Falling characters (Japanese + Hex)
- Color: Neon cyan (#00FFAA)
- Background: Deep space blue (#0A0E1A)
- Animation: 20 FPS continuous
- Performance optimized

Option B - Particle System:
class ParticleAnimationView.kt
- 200-500 floating particles
- Physics-based movement
- Gradient colors
- Click interaction (ripple/explode)

Files to Create:
- ui/views/MatrixRainView.kt
- ui/views/ParticleAnimationView.kt
```

#### Phase 2: Global Theme
```kotlin
// Anime Colors (when enabled)
Primary: Neon Cyan (#00FFAA)
Secondary: Neon Magenta (#FF00FF)
Background: Deep Space Blue (#0A0E1A)
Accent: Neon Yellow (#FFFF00)

ThemeManager:
- Toggle ON/OFF in settings
- Apply to ALL app components
- Animated transitions
```

#### Phase 3: UI Components
```kotlin
AnimatedCard.kt:
- Border glow animation
- Gradient shimmer
- Hover scale effect

AnimatedButton.kt:
- Particle burst on click
- Glow on press
- Color shift

Settings Toggle:
🎨 Anime Theme Engine: [ON/OFF Switch]
```

Files to Create:
- ui/theme/anime/AnimeTheme.kt
- ui/theme/anime/AnimeColors.kt
- ui/components/anime/AnimatedCard.kt
- ui/components/anime/AnimatedButton.kt

---

### ✅ **TASK 8: Voice Input/Output** 🟢 MEDIUM
**Chat Screen - Add Voice Features**

#### Voice Input (Speech Recognition)
```kotlin
// VoiceInputManager.kt
class VoiceInputManager(context: Context) {
    private val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
    
    fun startListening() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, 
                     RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        recognizer.startListening(intent)
    }
}

UI: Add Mic FAB in Chat
FloatingActionButton {
    Icon(Icons.Default.Mic, "Voice Input")
    onClick = { voiceManager.startListening() }
}
```

#### Voice Output (Text-to-Speech)
```kotlin
// VoiceOutputManager.kt
class VoiceOutputManager(context: Context) {
    private val tts = TextToSpeech(context) { status ->
        if (status == SUCCESS) {
            tts.language = Locale("en", "IN")
            tts.setSpeechRate(0.9f)
            tts.setPitch(1.0f)
        }
    }
    
    fun speak(text: String) {
        tts.speak(text, QUEUE_ADD, null, null)
    }
}

// Speak response when received
if (voiceOutputEnabled) {
    voiceManager.speak(responseText)
}
```

Voice Settings:
- Voice Input: ON/OFF
- Voice Output: ON/OFF
- Language: English (India)/Hindi
- Speed: 0.5x to 2.0x
- Pitch adjustment

Files to Create:
- voice/VoiceInputManager.kt
- voice/VoiceOutputManager.kt

Files to Modify:
- ChatScreen.kt (add mic button)
- Settings (add voice section)

---

### ✅ **TASK 9: Background Service & Permissions** 🟡 HIGH
**Keep agent running in background**

#### Foreground Service
```kotlin
// AgentForegroundService.kt
class AgentForegroundService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("RUAK AGENT")
            .setContentText("Processing...")
            .setSmallIcon(R.drawable.ruak_icon)
            .setOngoing(true)
            .addAction(R.drawable.stop, "Stop", stopPendingIntent)
            .build()
        
        startForeground(NOTIFICATION_ID, notification)
        return START_STICKY
    }
}
```

#### Required Permissions
```xml
<!-- AndroidManifest.xml -->
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC" />
<uses-permission android:name="android.permission.WAKE_LOCK" />
<uses-permission android:name="android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" />
<uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW" />
<uses-permission android:name="android.permission.RECORD_AUDIO" />
<uses-permission android:name="android.permission.INTERNET" />
<uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE" />
<uses-permission android:name="android.permission.WRITE_EXTERNAL_STORAGE" />
```

Files to Create:
- services/AgentForegroundService.kt

Files to Modify:
- AndroidManifest.xml (add permissions)
- MainActivity.kt (request permissions on launch)

---

### ✅ **TASK 10: Error Handling & Data Persistence** 🟡 HIGH
**Never lose work on error/token exhaustion**

#### Auto-Save Progress
```kotlin
// ProgressSaver.kt
class ProgressSaver(context: Context) {
    fun saveProgress(
        task: String,
        completed: List<String>,
        modified: List<FileSnapshot>,
        pending: List<String>
    ) {
        // Save to Room database / SharedPreferences
    }
    
    fun restoreProgress(): ProgressState? {
        // Load last saved state
    }
}

// Call after each tool execution
agentLoop.onToolComplete { tool, result ->
    progressSaver.saveProgress(currentState)
}
```

#### Token Quota Manager
```kotlin
// TokenQuotaManager.kt
class TokenQuotaManager {
    fun monitorQuota(current: Int, limit: Int) {
        val percentage = (current.toDouble() / limit) * 100
        
        if (percentage >= 90) {
            notifyUser("Token quota almost exhausted!")
            progressSaver.saveProgress(currentState)
        }
        
        if (current >= limit) {
            handleQuotaExhaustion()
        }
    }
    
    fun handleQuotaExhaustion() {
        saveProgress()
        showOptions(
            "Switch Provider",
            "Wait for Reset",
            "Save & Exit"
        )
    }
}
```

#### Error Recovery
```kotlin
fun executeWithErrorHandling(block: () -> Result) {
    try {
        block()
    } catch (e: Exception) {
        progressSaver.saveProgress()
        showErrorDialog(
            message = e.message,
            options = [
                "Retry" to { retry() },
                "Save & Exit" to { saveAndExit() },
                "Switch Provider" to { switchProvider() }
            ]
        )
    }
}
```

Files to Create:
- persistence/ProgressSaver.kt
- persistence/TokenQuotaManager.kt

Files to Modify:
- AgentLoop.kt (integrate error handling)

---

### ✅ **TASK 11: Essential Tools Registry** 🟢 MEDIUM
**Add comprehensive tools for agent**

```kotlin
// All required tools

Git Operations:
- git_status: Check repository status
- git_commit: Commit changes
- git_push: Push to remote
- git_pull: Pull latest
- git_branch: Create/switch branches
- git_merge: Merge branches

GitHub Operations:
- github_create_pr: Create pull request
- github_list_prs: List open PRs
- github_merge_pr: Merge pull request
- github_create_issue: Create issue
- github_workflows: Check Actions status
- github_read_file: Read file from repo
- github_stage_edit: Edit file
- github_commit: Commit changes

File Operations:
- file_read: Read file content
- file_write: Write/update file
- file_delete: Delete file
- file_list: List directory
- file_search: Search code

Build & Test:
- gradle_build: Build project
- gradle_test: Run tests
- gradle_lint: Lint check

Code Analysis:
- analyze_errors: Parse build errors
- analyze_logs: Analyze logs

Tools Implementation:
- Each tool with proper error handling
- Auto-save state after execution
- GitHub PAT authentication
- Support public/private repos
```

---

## 📦 COMPLETE FILE STRUCTURE

```
app/src/main/
├── java/me/rerere/rikkahub/
│   ├── MainActivity.kt (MODIFY)
│   ├── SplashActivity.kt (NEW)
│   ├── voice/ (NEW FOLDER)
│   │   ├── VoiceInputManager.kt
│   │   └── VoiceOutputManager.kt
│   ├── ui/
│   │   ├── components/
│   │   │   ├── AntiGravityWebView.kt (NEW)
│   │   │   └── anime/ (NEW FOLDER)
│   │   │       ├── MatrixRainView.kt
│   │   │       ├── ParticleAnimationView.kt
│   │   │       ├── AnimatedCard.kt
│   │   │       └── AnimatedButton.kt
│   │   ├── pages/
│   │   │   └── settings/ (MODIFY - Developer section)
│   │   └── theme/
│   │       └─ anime/ (NEW FOLDER)
│   │           ├── AnimeTheme.kt
│   │           └── AnimeColors.kt
│   ├── services/
│   │   └── AgentForegroundService.kt (NEW)
│   └── persistence/ (NEW FOLDER)
│       ├── ProgressSaver.kt
│       └── TokenQuotaManager.kt
├── res/
│   ├── drawable/
│   │   ├── ruak_logo.png (FROM assets/branding/)
│   │   ├── ruak_icon.png (FROM assets/branding/)
│   │   ├── splash_logo.xml (NEW)
│   │   └── aftab_profile.png (FROM assets/branding/)
│   ├── mipmap-*/
│   │   └── ic_launcher.png (use ruak_icon.png)
│   └── layout/
│       └── activity_splash.xml (NEW)
└── AndroidManifest.xml (MODIFY)

assets/branding/ (SOURCE FILES)
├── ruak_logo.png ✅
├── ruak_icon.png ✅
├── splash_logo.png ✅
└── aftab_profile.png ✅
```

---

## 🚀 EXECUTION ORDER (PRIORITY)

1. **Splash Screen Fix** 🔴 (Critical - no black screen)
2. **Anti-Gravity WebView** 🔴 (Critical - main feature)
3. **Default Assistant = RUAK AGENT** 🟡 (Quick fix)
4. **Default Profile = Aftab Khan** 🟡 (Quick fix)
5. **Developer Section** 🟢 (Branding)
6. **App Logo Update** 🟢 (Branding)
7. **Voice Features** 🟢 (Enhancement)
8. **Background Service** 🟡 (Infrastructure)
9. **Error Handling** 🟡 (Reliability)
10. **Anime Theme Engine** 🔵 (Complex - optional)
11. **Tools Registry** 🟢 (Features)

---

## ✅ ACCEPTANCE CRITERIA

**App MUST:**
- ✅ Show splash immediately (NO black screen)
- ✅ Anti-Gravity loads fully in built-in WebView
- ✅ Default assistant = "RUAK AGENT" with logo
- ✅ Default profile name = "Aftab Khan"
- ✅ Developer section visible in About
- ✅ All social links clickable
- ✅ Voice input works (mic button)
- ✅ Voice output reads responses
- ✅ Background service runs
- ✅ Progress auto-saves on errors
- ✅ All permissions requested
- ✅ APK builds for armeabi-v7a (32-bit only)

**Build:**
- ✅ Single APK for Redmi 9A (32-bit)
- ✅ Actions workflow GREEN (all tests pass)
- ✅ No build errors
- ✅ All assets properly integrated

---

## 🎨 BRANDING ASSETS USAGE

**From `assets/branding/` folder:**
- `ruak_logo.png` → App logo in About screen
- `ruak_icon.png` → Launcher icon (all mipmap sizes)
- `splash_logo.png` → Splash screen centered logo
- `aftab_profile.png` → Developer section photo (circular)

**Copy to:**
- `res/drawable/` for general use
- `res/mipmap-*/` for launcher icons
- Use in layouts and composables

---

## 📝 NOTES FOR AI AGENT

1. **Branch:** Work on `feature/ruak-branding-assets`
2. **Assets:** Use provided files from assets/branding/
3. **Build:** Single APK (armeabi-v7a only)
4. **Commits:** One commit per task
5. **Testing:** Test all features
6. **UI:** Material 3 Expressive design
7. **Performance:** Optimize animations
8. **Security:** No hardcoded keys

---

## 🔧 AFTER COMPLETION

1. Ensure GitHub Actions workflow passes ✅
2. Test features on Redmi 9A device
3. Check all links in Developer section
4. Verify splash screen timing
5. Test WebView with various websites
6. Test voice input/output
7. Check background service notification

---

## 🎯 FINAL GOAL

**Build APK that:**
- Works perfectly on Redmi 9A (32-bit)
- No black screen on start
- All features functional
- Professional branding
- Actions button GREEN ✅

---

**START IMPLEMENTATION NOW!** 🚀

**Begin with TASK 1: Splash Screen Fix** 🔴
**Then TASK 2: Anti-Gravity WebView** 🔴

**Use assets from: `assets/branding/` folder**
**Build for: armeabi-v7a (32-bit) only**
