# OmniCam

A privacy-respecting Android camera app that adapts to each device's
hardware: it profiles the camera HAL (sensor levels, RAW/Ultra HDR/video
capabilities, OEM quirks, storage speed), then a deterministic
settings engine picks the best capture plan — OEM extensions, Ultra HDR,
manual Pro controls, DNG, HDR/60fps/stabilized video — and steps down
safely under thermal or memory pressure.

**Fully offline.** The `foss` flavor requests no `INTERNET` permission,
contains no Google Play Services/Firebase code, and makes no network
calls of any kind. Photos save to `Pictures/OmniCam`, videos to
`Movies/OmniCam`. Nothing leaves the device except the diagnostics JSON
you explicitly share.

## Features

- **Device profiler** — Camera2 audit + quirks database + storage
  benchmark, tiered 0–3, with an honest "why is a feature unavailable?"
- **Auto photo** — Night/HDR/Bokeh vendor extensions, Ultra HDR,
  profile-driven lens pills (physical-ID switching with zoom fallback),
  flash cycling, EV slider, tap-to-focus/pinch-zoom.
- **Video** — Recorder with FeatureGroup sessions (10-bit HLG, 60 fps,
  preview stabilization, best-effort), direct-to-gallery recording,
  optional audio.
- **Pro mode** — Manual ISO/shutter/focus/WB (Camera2Interop), EV, and a
  RAW toggle for single-shot DNG (+JPEG). Auto-hidden on LEGACY sensors.
- **Governor & recovery** — ADPF 10 s thermal polling, MemoryLimiter
  awareness, 10 s capture watchdog with session reset, crash-sentinel
  feature blacklisting.

## Flavors

| Flavor | GMS | Network | Notes |
| --- | --- | --- | --- |
| `foss` | none | none (no INTERNET permission) | F-Droid target; reproducible, unsigned until signed by the store |
| `play` | allowed (`ALLOW_GMS`) | none today | reserved for Play distribution |

All dependencies are open source (AndroidX, CameraX, Hilt/Dagger,
Kotlinx). `dependenciesInfo` is excluded from APKs for reproducibility.

## Build

```bash
./gradlew assembleFossDebug      # debug APK
./gradlew testFossDebugUnitTest  # unit tests
./gradlew assembleFossRelease    # release (unsigned unless keystore env is set)
```

Release signing (optional): set `OMNICAM_KEYSTORE_PATH`,
`OMNICAM_KEYSTORE_PASSWORD`, `OMNICAM_KEY_ALIAS`, `OMNICAM_KEY_PASSWORD`.

Requires JDK 17 and Android SDK 37.

## Project layout

Seven Gradle modules: `:app` → `:ui` → (`:camera-core`,
`:settings-engine`, `:storage`); `:camera-core` → `:device-profiler`;
`:settings-engine` is pure-Kotlin. See `OmniCam Design Document.md` for
the full architecture and milestone history in `PROGRESS.md`.

## License

Apache License 2.0 — see `LICENSE`.
