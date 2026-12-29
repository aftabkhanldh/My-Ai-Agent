# RUAK AGENT: UI Fix v2 (replaces any earlier RUAK_UI_FIX.md or UI fix prompt)

Base: `upgrade/p9-live-anime-ui`. If `upgrade/p10-ui-fix` already exists, continue on it; otherwise create it. Open a PR, **do not merge**. Talk to me in Hinglish.

I tested the Phase 1-9 APK on Xiaomi Redmi 9A (Android 11, 720x1600, 2 GB RAM, 32-bit). The UI failed. Do not say "done" for any screen whose code you did not change and check.

## Verified root causes
1. The old "R" splash is still shipped: `app/src/main/res/drawable-nodpi/ruak_splash_art.webp` was never replaced. Used by `ui/components/ui/RuakSplashOverlay.kt` and `res/drawable/ruak_splash_window.xml`.
2. The live effect is visible only at the edges and behind the bottom bar: `LiveAnimeBackground` is drawn once in `RouteActivity.kt`, and every `Scaffold`, top bar, Surface and chat `AssistantBackground` paints over it. `neonColorScheme` keeps `background`/`surface` opaque.

## 1. Splash and loading screen
Files in `assets/branding/`:
- `ruak_splash_art.webp` (720x1280): replace the old drawable-nodpi file with this. It is the first-frame window art. Window solid colour must be `#040918` so the edges blend.
- `splash_mark.png` (transparent logo tile): the animated logo in Compose.
- `splash_preview.png`: the target look. Reference only, do not ship it.

Compose splash (about 3 s cold start, no black frame before it):
- Layout matches the art so there is no jump: a 720x1280 design box centred on screen; logo tile width 573/720 of the box, its centre 40 design px above screen centre; "RUAK", "CODING AGENT™" below; progress bar near design y=1095; "DEVELOPED BY AFTAB KHAN™" and "© 2026 AFTAB KHAN" at the bottom.
- Motion: background glows drift, logo breathes (scale 1.00-1.04) with a pulsing halo, a diagonal light sweep crosses the tile every 1.5 s, small particles rise, title letters appear one by one.
- Real progress bar (blue to violet, glowing head) with status text and percent from the existing `StartupProgressCalculator`.
- Delete the old R artwork and search for any other old R logo (bubble, notification, About, web-ui).

## 2. Live engine: three clearly different full-screen modes
Each mode has its **own** background and colours. Do not apply one shared colour wash.
1. **Matrix:** real code rain with glyph characters, bright head, long fading trail, whole screen. Pre-build glyphs; no per-frame text layout.
2. **Neon Particles:** large glowing bubbles (today they are 2-5 px dots) in several sizes and depths, floating and pulsing, with energy links.
3. **Grid Scan:** moving perspective grid covering the whole screen (today the top third is empty), scan beam, data pulses running along lines.

Make the whole app see-through when ON: build one shared `RuakScaffold` / colour helper and migrate every Scaffold, top bar and full-screen Surface. Lighten the scrim so motion is clearly visible while text stays readable.
Screens: Chat, drawer, GitHub hub, Antigravity toolbar, Agents, Settings and all sub-pages, About, Developer, assistant pages, history, search, translator, media creation.

## 3. Touch and components (ON mode)
- Every clickable card (`ui/components/ui/CardGroup.kt` and others), button, icon button, switch, chip and the send button: on press scale down, glow burst from the touch point, light running around the border.
- Cards are translucent glass with animated borders. Bottom bar is a floating dock with a sliding indicator and icon animation. Screen and list entrance animations.
- Agent feel: while running, a HUD strip (step, tool, timer, scan line), tool calls as live terminal cards, thinking animation using the logo.
- OFF mode looks exactly as before.

## 4. Home-screen bubble (`ui/floating/ChatFloatingWindows.kt`)
Show `splash_mark.png`, crisp and not clipped, with rotating ring and pulse while working, slow breathing when idle, success/error colours.

## 5. Developer page (currently looks like a biodata)
Premium portfolio: animated banner, large framed photo, gradient name, "Creator of RUAK AGENT", primary **Hire Me** button, glass link cards. Show full addresses, never @handles:
`github.com/aftabkhanldh`, `instagram.com/aftab.khan.in`, `the-aftab-archive.vercel.app` ("Mera portfolio: mere projects yahan dikhte hain, aur yahan se aap mujhe hire kar sakte ho"), `aftab-portfolio-eta.vercel.app` ("Portfolio site"). Fix `@aftabkhanldh` on About too. Do not invent a bio or numbers. Last card must not sit under the navigation bar.

## 6. Bug
Text behind the chat drawer bleeds through the name and the "RUAK AGENT" row. Drawer, sheets, dialogs and menus stay opaque.

## Constraints and delivery
- Canvas only, no video, no per-frame allocations, 30 FPS cap, pause in background and battery saver (show that reason beside the toggle).
- Increase `versionCode`. Use the permanent signing key; if the four signing secrets are missing, set them first and give me the keystore backup privately (repo is public, never commit it).
- CI green, single armeabi-v7a APK, give the link.
- Report a table: requirement/screen → changed file → PASS or NOT TESTED. You cannot test on my phone, so say NOT TESTED honestly.
