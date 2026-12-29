# Creating the Android Signing Keystore & GitHub Secrets From Your Phone

You do **not** need a computer. You can create a permanent signing key directly on your 32-bit Android phone using **Termux** so every future `RUAK AGENT` release installs cleanly over the previous one (keeping all chats and encrypted keys).

> **Important Security Rule:** Never commit `.keystore` / `.jks` files to GitHub, never paste passwords or base64 strings into chat, and never upload them as workflow artifacts.

## What GitHub Permissions You Need
- **Repository role:** Owner / Admin on `aftabkhanldh/My-Ai-Agent` (to open **Settings → Secrets and variables → Actions** and run `workflow_dispatch`).
- **Workflow permissions:** Already configured inside `.github/workflows/build-apk.yml` (`permissions: contents: write`).

## Step 1: Install Termux & OpenJDK
1. Install **Termux** from F-Droid or GitHub Releases (Play Store version is outdated).
2. Run:
   ```sh
   pkg update && pkg install -y openjdk-21
   ```
   *(If `openjdk-21` is unavailable on your 32-bit device, install `openjdk-17` — `keytool` works identically.)*

## Step 2: Generate Your Permanent Release Keystore
Pick a **strong password** and store it in your password manager (Bitwarden / KeePassDX / Google Password Manager).

```sh
mkdir -p ~/ruak-keys && chmod 700 ~/ruak-keys
keytool -genkeypair -v \
  -keystore ~/ruak-keys/ruak-release.jks \
  -alias ruak_release \
  -keyalg RSA -keysize 2048 -validity 10000
```
- When asked for `storepass` and `keypass`, use the **same** strong password (or remember both separately).
- Answer the name/country prompts (anything valid, e.g., `CN=RUAK AGENT, C=IN`).

## Step 3: Back Up the Keystore Safely (Do Not Skip!)
If you lose `ruak-release.jks` or its password, Android will refuse future updates over your installed APK (you would have to uninstall and lose local data).
- Copy `~/ruak-keys/ruak-release.jks` to **encrypted private storage** (e.g., encrypted KeePassDX attachment, private password manager file attachment, or an offline SD/USB backup).
- Never email it unencrypted or upload it to a public repo/drive link.

## Step 4: Copy Base64 to Clipboard (Without Printing It)
In Termux:
```sh
pkg install -y termux-api   # optional, only needed for termux-clipboard-set
base64 -w 0 ~/ruak-keys/ruak-release.jks | termux-clipboard-set
```
If `termux-api` isn't installed, write it to a temp file, open it in a local editor, select all & copy, then delete it:
```sh
base64 -w 0 ~/ruak-keys/ruak-release.jks > ~/ruak-keys/b64.txt
```
*(Delete `~/ruak-keys/b64.txt` immediately after pasting into GitHub Secrets: `shred -u ~/ruak-keys/b64.txt 2>/dev/null || rm -f ~/ruak-keys/b64.txt`.)*

## Step 5: Add the 4 GitHub Repository Secrets
On your phone browser, open:
`https://github.com/aftabkhanldh/My-Ai-Agent/settings/secrets/actions`

Click **New repository secret** for each of these exact names:

| Secret Name | Value |
|---|---|
| `KEYSTORE_BASE64` | Single-line base64 output of `ruak-release.jks` |
| `KEYSTORE_PASSWORD` | The keystore (`storepass`) password you chose |
| `KEY_ALIAS` | `ruak_release` (or whatever `-alias` you used) |
| `KEY_PASSWORD` | The key (`keypass`) password you chose |

## Step 6: Run the Signed Release Build (and Stable CI Debug Builds)
1. Open the **Actions** tab on GitHub → select **Build & Release Signed APK**.
2. Tap **Run workflow** (leave release tag blank for auto `v<version>-build.<run_number>`, or enter e.g. `v0.1.0`).
3. Wait for green check. The workflow verifies there is **exactly one** `armeabi-v7a` APK containing `libsimple.so`, `libsqlite3x.so`, `libquickjs.so`, `libtermux.so`, and `libworkspace.so`, uploads it as an Actions artifact (`release-apk-armeabi-v7a`), and publishes:
   - `ruak-agent-<tag>-armeabi-v7a.apk` ← **single 32-bit ARM APK for your Redmi 9A**
4. Once these 4 secrets are added, **Android CI Check** (`ci.yml`) also signs `debug-apk-armeabi-v7a` with the same keystore so future CI debug updates install over each other cleanly.
5. **Before switching signatures or moving from `.debug` (`com.aftabkhanldh.aicoder.debug`) to Release (`com.aftabkhanldh.aicoder`):** run **Data Backup** inside the app first, because release is a separate app without the debug app's chats.
6. Clear your phone clipboard after adding `KEYSTORE_BASE64`.

