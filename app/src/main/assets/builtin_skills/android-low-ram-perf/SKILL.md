---
name: android-low-ram-perf
description: >-
  Optimize Android code for 32-bit devices with 2GB RAM using bounded decoding, bitmap cleanup, WebView cleanup, coroutine cancellation, and streaming I/O.
  Use for memory pressure, OOM prevention, responsive lists, and lifecycle-safe performance work.
tags: [android, memory, performance]
---

# Android Low-RAM Performance

Treat memory as a constrained resource. Optimize the whole lifecycle: allocation, decoding, background work, UI composition, and cleanup.

## Bitmap and image loading

- Decode bounds first with `BitmapFactory.Options.inJustDecodeBounds`.
- Calculate `inSampleSize` from the requested display size instead of loading a full-resolution image into a list.
- Use an appropriate config such as `RGB_565` when alpha is not required, while preserving quality requirements.
- Keep only the current thumbnail or preview bitmap in memory. Release obsolete bitmaps when their composable or screen leaves.
- Recycle bitmaps safely in `finally` or a disposal callback after checking `isRecycled`; never recycle a bitmap still used by a visible `Image`.
- Avoid catching OOM as a normal control-flow strategy. Reduce allocation first and report a useful failure if decoding is still impossible.

## Streaming and bounded data

- Read network responses, ZIP entries, and large files through bounded buffers with explicit byte limits.
- Do not call unbounded `readBytes()`, `readText()`, or `toByteArray()` on attacker-controlled or very large input.
- Process lists incrementally and cap the number of retained items. Use pagination or lazy composition for long lists.
- Avoid holding full response bodies, metadata sidecars, and decoded images simultaneously.

## Coroutines and lifecycle

- Run disk and network work on `Dispatchers.IO`; keep Compose state updates on the main context.
- Tie work to a view model, screen, or other lifecycle owner and cancel it when that owner is no longer needed.
- Use `withContext` for bounded units of work and propagate `CancellationException` instead of swallowing it.
- Do not launch an unbounded number of parallel requests. Limit concurrency and queue work when memory is tight.
- Cancel image decodes and background imports when their screen closes; clean up partially created bitmaps or temporary files.

## WebView and other heavy components

- Destroy WebViews when their host is destroyed, after removing them from the view hierarchy where required.
- Stop loading, clear listeners, remove callbacks, and release resources according to the WebView lifecycle.
- Avoid keeping multiple WebViews alive in a navigation stack when only one is visible.
- Pause or destroy unused media players, camera sessions, and location listeners as well.

## Practical review checklist

- [ ] Bounds and sample size are calculated before full image decode.
- [ ] No list retains full-resolution bitmaps.
- [ ] Bitmap and stream cleanup runs on success, failure, and cancellation.
- [ ] Large input has explicit size and entry limits.
- [ ] Background work is lifecycle-bound and cancellation is propagated.
- [ ] WebView and other heavy resources are released with their host.
- [ ] Performance claims are supported by a feasible memory or runtime check.

## Verification

- Run the relevant unit tests and a device or emulator smoke test when available.
- Exercise rotation, backgrounding, rapid screen changes, and a large-image import.
- Watch logcat for OOM, leaked WebView, or uncancelled work indicators where tooling permits.
- Report the device class, test conditions, and any performance check that could not be run.
