# OmniCam — Progress

## Milestone 1 — Project Skeleton & Flavors ✅ (code complete)

Verification target (DESIGN.md §9): `./gradlew assembleFossDebug` builds cleanly and the
app launches to a placeholder screen. This sandbox has no JDK/Android SDK and outbound
network is restricted to a few hosts (Google Maven / Gradle distribution hosts are not
reachable from here), so the build itself must be run in Android Studio — see
"Build it yourself" below.

### What was built

- **7-module Gradle project** (`settings.gradle.kts`, version catalog
  `gradle/libs.versions.toml`, Gradle wrapper 9.7.1):
  `:app → :ui → (:camera-core, :settings-engine, :storage)`, with
  `:camera-core → (:device-profiler, :processing-pipeline, :ml)` and
  `:settings-engine → (:device-profiler, :ml)`, exactly as in DESIGN.md §2/§10.
- **Flavors**: `foss` and `play` product flavors in `:app`. The `foss` flavor declares
  `tools:node="remove"` on the INTERNET permission in its manifest overlay, so the FOSS
  build can never request network access even if a transitive library tried to add it
  (RESEARCH.md §7 guardrail 1; F-Droid NonFreeDep rule). Each flavor provides a distinct
  `FlavorInfo` via its own Hilt module (`app/src/foss/.../FlavorModule.kt`,
  `app/src/play/.../FlavorModule.kt`), driven by `BuildConfig.ALLOW_GMS`.
- **Dark charcoal Compose theme** (`ui/.../theme/Theme.kt`, Material 3, fixed palette —
  no dynamic color, so the foss flavor stays GMS-free per DESIGN.md §6).
- **Landing/skeleton screen** that proves the wiring end-to-end (DESIGN.md §9 M1):
  shows the active build flavor, live device facts (manufacturer/model, API level, RAM,
  low-RAM flag, media performance class, camera hardware detection), and a working
  runtime CAMERA permission flow. Permission denial, missing camera hardware, and
  rotation all degrade gracefully — no crash path.
- **Device environment reader** (`:device-profiler`): null-safe, API-gated reads behind
  the `DeviceEnvironmentProvider` interface with a pure, unit-tested mapper
  (`DeviceEnvironmentFactory`). MediaPerformanceClass is only read on API 35+.
- **Crash sentinel** (`app/.../CrashSentinel.kt`, DESIGN.md §7.3): synchronous
  `commit()` probe markers; `OmniCamApp` logs a pending probe left over from a previous
  crashed launch (full blacklist logic lands in M11).
- **Foundational domain types** for the modules whose features arrive later:
  `CameraLensFacing` (+ CameraX mapping) in `:camera-core`, `CaptureSettings`/`FlashMode`
  in `:settings-engine`, `SavedPhoto` in `:storage`, `PipelineStage` in
  `:processing-pipeline`, `DetectedScene` in `:ml`.
- **Unit tests** (JUnit 4 / Turbine / coroutines-test):
  - `DeviceEnvironmentFactoryTest` — MB conversion, MPC API gating/clamping, fallbacks.
  - `SkeletonViewModelTest` — environment loading success/failure, permission state flow.
  - `CaptureSettingsTest` — Night Sight / flash normalization rules.
  - `SavedPhotoTest` — megapixel math and record validation.
- `LICENSE` (Apache-2.0), `.gitignore`, and `DESIGN.md` / `RESEARCH.md` alias files
  pointing at the original design document and research PDF in the repo root.

### Version deviations from DESIGN.md §10 (necessary, not architectural)

I kept the design's architecture, modules, flavors and SDK levels, but three version
numbers in the design's `libs.versions.toml` sketch no longer resolve together as of
Dec 2026, so I aligned them to the current compatible set (verified against the official
AGP release notes, the KSP repository, and NowInAndroid's `libs.versions.toml`):

| Item | DESIGN.md §10 | Used | Why |
|---|---|---|---|
| Kotlin (KGP) | 2.1.20 | **2.3.0** | AGP 9.2.0 requires KGP ≥ 2.2.10 and defaults to it; 2.1.20 is rejected by AGP 9.2. |
| Hilt | 2.55 | **2.59** | Hilt 2.55 needs KSP1-era symbol processing tied to Kotlin 2.0/2.1; current Hilt requires AGP 9 / Gradle 9.1+ and KSP2. |
| KSP | — | **2.3.4** (added) | Kotlin 2.2+ removed KSP1; KSP2 standalone versions are the supported pairing for Hilt codegen. |
| Compose BOM | 2026.10.00 | **2026.12.00** | Latest stable BOM (Dec 2026); same line, newer stable. |
| AGP / Gradle | 9.2.0 / — | **9.2.0 / 9.7.1 wrapper** | Unchanged AGP; wrapper pinned to a current Gradle ≥ 9.4.1 as AGP 9.2 requires. |

Everything else follows the design: `minSdk 24`, `compileSdk 37`, `targetSdk 37`,
CameraX `1.7.0` (declared in the catalog and bound in `:camera-core`), coroutines
`1.10.1`, serialization `1.8.0`, core-performance `1.0.0`, exifinterface `1.4.0`,
navigation-compose `2.9.0`, lifecycle `2.10.0`, JUnit `4.13.2`, Turbine `1.2.0`.
All dependencies are Apache-2.0 / BSD / otherwise free & open-source.

### Build it yourself (Android Studio — beginner steps)

1. Open Android Studio → **Open** → select this `OMNICAM` folder. Let Gradle sync finish
   (the first sync downloads the Gradle 9.7.1 distribution and all dependencies — this
   needs internet and a few minutes).
2. If prompted to install SDK components, accept everything. Via **Settings → Languages &
   Frameworks → Android SDK** make sure the **Android 17 (API 37)** platform and its
   Build-Tools are installed (the project targets `compileSdk 37`).
3. Use the bundled JDK: **Settings → Build, Execution, Deployment → Build Tools → Gradle →
   Gradle JDK** set to the Studio-bundled JDK 17 (default is fine).
4. In the **Build Variants** tool window (bottom-left), set the `app` module variant to
   **`fossDebug`**.
5. Connect a phone with USB debugging on (or start an emulator with a camera), then press
   **Run ▶**. The app should open on the M1 skeleton screen showing flavor **FOSS**.
6. To verify the F-Droid guardrail: build the APK (**Build → Build APK(s)**), open it in
   **Analyze → APK**, and check the manifest — `foss` must list CAMERA but **not**
   INTERNET. Switching the variant to `playDebug` should show "Build flavor: Play".
7. Unit tests: right-click a test class (e.g. `DeviceEnvironmentFactoryTest`) → **Run**, or
   run `./gradlew testFossDebugUnitTest` from the Terminal tool window.

### Try it on a real phone

- Install/run the `fossDebug` build as above. On first launch you should see the device
  facts card fill in (model, API level, RAM) and a **Grant camera access** button.
- Tap the button and allow the permission → the card switches to "Granted… Ready for M2".
- Deny the permission and relaunch → the button stays available, nothing crashes.
- Rotate the phone → state survives (ViewModel-backed), screen re-renders.
- Advanced check: `adb shell dumpsys package org.omnicam | grep -i permission` should
  show `android.permission.CAMERA` and no `INTERNET` for the foss build.

### Known limits of M1

- No camera capture/preview yet — that's M2 (hardware profiler) onward. The permission
  is requested and tracked, but no preview is shown.
- The sandbox could not compile the project (no JDK/Android SDK here and Google Maven is
  unreachable from it), so the first Android Studio sync is the real compile check. If
  sync reports a version conflict, paste the error back and I'll adjust the catalog.
- `:camera-core`, `:ml`, `:processing-pipeline` currently contain only their foundational
  domain types; feature code lands in their milestones (M2, M7, M9).
- The crash sentinel only detects/logs a dangling probe in M1; blacklisting behavior is M11.

### Next

M2 — Hardware Profiler Foundation (CameraX + Camera2 interop enumeration, cached
`DeviceProfile`).
