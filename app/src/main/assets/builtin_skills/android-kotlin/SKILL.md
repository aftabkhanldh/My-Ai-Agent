---
name: android-kotlin
description: Build, debug or refactor Android apps in Kotlin and Jetpack Compose, including Gradle problems.
---

# android-kotlin

1. Read the Gradle files, version catalog and manifest before editing.
2. Follow the existing architecture, DI and naming.
3. Put user-visible strings in resources where the module already does.
4. Dispose resources and keep large work off the main thread; assume low-RAM devices.
5. Verify with a CI run or a Codespace build. Never claim it compiles without one.
