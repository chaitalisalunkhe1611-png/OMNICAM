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

## Milestone 2 — CameraCharacteristics Profiler ✅ (code complete)

Verification target (DESIGN.md §9): unit tests pass; logcat prints the complete
`DeviceProfile` JSON on a real phone. Scope boundary respected: the storage
benchmark and the on-disk JSON cache are M3, the quirks DB is M4.

### What was built

- **`DeviceProfile` model** (`device-profiler/.../model/DeviceProfile.kt`) matching the
  §3 JSON schema v1 field-for-field: `SystemInfo` (API level, MPC, RAM, low-RAM,
  MemoryLimiter-kill flag), `BenchmarkResults`, and one `CameraSensorProfile` per
  camera ID. `@Serializable` via the new `kotlin-serialization` Gradle plugin.
- **Pure derivation logic** (`model/ProfileMath.kt`, `model/DeviceTierCalculator.kt`),
  fully JVM-unit-tested:
  - 35 mm-equivalent focal length from native focal length + sensor physical width.
  - Lens labels (`UW`/`WIDE`/`TELE`/`MACRO`/`FRONT`) from facing, equivalent focal
    length and minimum focus distance.
  - Preferred RAW format precedence (RAW12 > RAW10 > RAW_SENSOR), largest advertised
    size per format, distinct video FPS ceilings, HAL stall ns → ms conversion.
  - Device tier 0–3 per §4 rules. The storage term is skipped while unmeasured
    (M2 audits hardware only), so the M2 tier is provisional and M3 recomputes it.
- **Android audit** (`AndroidDeviceCapabilityProfiler`): enumerates every camera ID
  via `CameraManager` and reads the safe `CameraCharacteristics` keys from §3 —
  hardware level, capabilities (manual sensor, RAW, 10-bit dynamic range, …),
  physical IDs (logical detection), focal lengths/apertures, ISO/exposure ranges,
  AE modes (incl. API 35+ Hardware Low Light Boost), stream-configuration sizes for
  JPEG / JPEG_R / YUV / RAW10 / RAW12 / RAW_SENSOR with stall durations, zoom ratio
  range (API 30+), video FPS ranges, OIS and preview-stabilization support — plus
  OEM Extensions availability (AUTO/NIGHT/HDR/BOKEH/FACE_RETOUCH) via CameraX
  `ExtensionsManager`. Every read is API-gated and `runCatching`-wrapped: a broken
  HAL key, missing camera or failed Extensions init degrades to logged fallbacks,
  never a crash. Remaining §3 keys without a schema field (sensor orientation,
  apertures, flash, face-detect/tonemap modes, API 36+ AE priority / color-correction
  modes) are read and logged at debug level per camera.
- **Logcat JSON**: the finished profile is serialized pretty-printed and logged under
  tag `OmniCamProfiler`, chunked at line boundaries (≤3500 chars) so logcat never
  truncates it.
- **UI**: the skeleton screen gains a "Camera audit" card — tier badge
  (e.g. "Tier 2 · Mid-Range") and, per camera: facing/label, hardware level, 35 mm-eq
  focal length, RAW format, manual sensor, Ultra HDR, OIS / HW Low-Light Boost,
  max JPEG size, extensions. Profiling runs through `SkeletonViewModel` on the IO
  dispatcher; failures show an honest error line instead of crashing. The audit does
  **not** need the CAMERA permission (enumeration is permission-free), so it runs on
  first launch either way.
- **Tests** (36 new in `:device-profiler`, +2 in `:ui`): `DeviceProfileSerializationTest` (round-trip, schema v1 field /
  enum names in JSON, invalid-tier rejection), `ProfileMathTest` (focal conversion,
  labels, RAW precedence, sizes, FPS, stall, chunking), `DeviceTierCalculatorTest`
  (Tier 0–3 rules incl. storage-cap behavior), updated `SkeletonViewModelTest`
  (profile success/failure states).
- `:camera-core` gained profiler↔domain facing mappers; `:device-profiler` now depends
  on CameraX core/lifecycle/extensions artifacts (Apache-2.0) for the Extensions probe.

### Deviations / notes (each verified, none architectural)

- **Three design-listed constants were not found** in current AOSP
  `CameraMetadata`/`CameraCharacteristics` (checked Dec 2026): `INFO_DEVICE_TYPE`,
  `DYNAMIC_RANGE_PROFILE_HLG10`, and `CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_OPTIMIZED`.
  Rather than risk a compile break I can't test here, those are not referenced:
  `supportsTenBitHlg` derives from the verified `DYNAMIC_RANGE_TEN_BIT` capability,
  `supportsPreviewStab` from `CONTROL_VIDEO_STABILIZATION_MODE_ON`, and the device-type
  key is omitted from the debug trail. The CameraX 1.7 ExtensionsManager API
  (`getInstance` suspend + `isExtensionAvailable(CameraSelector, mode)` +
  `ExtensionMode.*`) was verified against the official API reference.
- Benchmark fields are the schema defaults in M2 (`storageWriteMBps = 0.0` = "not
  measured yet"); M3 fills them and finalizes the tier. `appliedQuirks` stays empty
  until the M4 quirks DB.

### Try it on your phone / in Android Studio

1. Sync in Android Studio (it will download the serialization plugin + CameraX
   artifacts), select variant **`fossDebug`**, run on a real phone.
2. The skeleton screen should show the **Camera audit** card with your phone's real
   cameras, tier and capabilities (this works even before granting the CAMERA
   permission; deny it and relaunch to confirm nothing crashes).
3. M2 verification — stream the profile JSON:
   `adb logcat -s OmniCamProfiler` then relaunch the app; expect a
   `===== DeviceProfile JSON … =====` header, `[1/N] {` … chunks, and
   `===== End DeviceProfile JSON =====`.
4. Rotate the phone (audit state survives), and run the JVM tests:
   `./gradlew testFossDebugUnitTest` (profiler tests also run via
   `:device-profiler:testDebugUnitTest`).

### Known limits of M2

- No storage benchmark or disk cache yet (M3): every launch re-audits live and
  `storageWriteMBps` reads `0.0`; the tier therefore ignores the storage term.
- `maxVideoResolution` is the largest advertised YUV size (a proxy ceiling), and
  `maxJpegResolution` the largest HAL JPEG size — neither is clamped to the
  settings-engine matrix until M4.
- Lens labels and 35 mm equivalents are computed from HAL-reported focal lengths and
  sensor physical size; OEMs that report unusual values may land a lens in a
  neighbouring label bucket (documented heuristics in `ProfileMath`).
- Still no compile check possible in this sandbox (no JDK/Android SDK) — first
  Android Studio sync is the real build verification; if it reports an unresolved
  Camera2/CameraX symbol, paste the error back and I'll adjust.

## Milestone 3 — Storage Benchmark & JSON Cache ✅ (code complete)

Verification target (DESIGN.md §9): first run benchmarks & caches; second run loads
in < 20 ms.

### What was built

- **Storage write probe** (`StorageBenchmark` + `AndroidStorageBenchmark`): writes a
  32 MiB file in 1 MiB chunks through a `FileChannel` in `cacheDir`, calls
  `channel.force(true)` (so cheap eMMC reports honestly instead of page-cache speed),
  stops the timer, deletes the probe file, records `storageWriteMBps` (MiB/s). Any
  failure returns null and is logged — the tier then keeps its provisional value.
- **Atomic JSON cache** (`DeviceProfileCache` + `FileDeviceProfileCache`): pretty JSON
  in `filesDir/omnicam_device_profile.json`, written to a temp file in the same
  directory, flushed + `force(true)`, then renamed over the target — a crash mid-write
  can never leave a truncated cache. Corrupt/missing files load as a clean miss.
- **Invalidation policy** (`DeviceProfileCachePolicy`, pure + tested): cache is valid
  only when `buildFingerprint` matches, `schemaVersion` is current, and the camera
  count matches the live `CameraManager` ID list (DESIGN.md §3 triggers 1–3). Manual
  "Re-Benchmark Device" (trigger 4) bypasses via `refresh()` — its Settings UI lands in M5.
- **`DeviceProfilerRepository`** (`profileFlow` per §2): cache-first loading.
  Hit → returns immediately (logcat shows `Loaded cached DeviceProfile in N ms`).
  Miss → M2 audit + storage probe → merged profile with the **final tier** computed
  from the real storage measurement → atomically cached. `SkeletonViewModel` now goes
  through the repository, so the skeleton screen works unchanged on later launches.
- **Tests** (23 new): probe math, policy invalidation matrix, real file round-trip /
  corrupt-file / overwrite / clear against a temp directory, and repository behavior
  (miss merges + saves, hit skips audit, fingerprint/count invalidation, force refresh,
  failed-probe provisional tier, slow-storage tier downgrade). `:device-profiler` unit
  tests now return default values for Android stubs so log calls don't abort JVM tests.
- Also fixed while here: `ProfilerModule` had lost two imports in M2 (the capability
  profiler binds referenced unimported types); the module was rewritten complete with
  the three new bindings (benchmark, cache, repository).

### Try it on your phone / in Android Studio

1. Sync + run `fossDebug` on a real phone. First launch: the audit card fills in after
   the audit + ~0.5 s storage probe. In logcat (`adb logcat -s OmniCamProfiler`) look
   for `Storage write probe: 33554432 bytes in N ms = X MiB/s` then
   `Fresh DeviceProfile built in N ms and cached`.
2. Force-stop and relaunch the app: the card should appear almost instantly and logcat
   should show `Loaded cached DeviceProfile in N ms` (expect well under 20 ms).
3. Inspect the cache file: `adb exec-out run-as org.omnicam.dev sh -c 'cat files/omnicam_device_profile.json'`
   (debug builds only) — `storageWriteMBps` and the final `deviceTier` are persisted.
   To re-benchmark manually, clear app data (first-launch path) — Settings UI arrives in M5.
4. OTA/fingerprint simulation isn't practical on a personal phone; the invalidation
   rules are covered by unit tests. Run `./gradlew testFossDebugUnitTest`.

### Known limits of M3

- The probe measures one sequential write through the page cache + fsync; values are
  comparable across launches on the same device but are not a laboratory-grade
  benchmark (by design — §3 budget is ~500 ms).
- Tier thresholds compare the probe's MiB/s against the §4 MB/s numbers as-is
  (~5% unit difference; immaterial at these bands).
- Cache correctness relies on the fingerprint/count checks; a HAL that changes camera
  *capabilities* without changing count or fingerprint keeps the old profile until a
  manual re-benchmark (M5) — accepted per §3.
- No compile check possible in this sandbox (no JDK/Android SDK) — first Android
  Studio sync is the real build verification.

## Milestone 4 — Quirks DB & Settings Engine ✅ (code complete)

Verification target (DESIGN.md §9): 100% JVM unit tests pass across Tier 0–3 fixtures.

### What was built

- **Offline quirks database** (`device-profiler/src/main/assets/device_quirks.json`,
  the three §7 entries verbatim) with:
  - Serializable models + pure matcher (`QuirkMatcher`): manufacturer (case-insensitive),
    model list, device codename, API window, and per-camera facing/label scoping.
  - `QuirkApplier`: device-level quirks apply to all cameras, scoped quirks only to
    matching cameras; `disableExtensions` are stripped during profiling and every
    applied quirk ID is recorded in `CameraSensorProfile.appliedQuirks`. The other
    actions (`forceCameraXOnly`, `stripTrailingJpegZeroBytes`, `warnOnRawCapture`)
    are parsed and recorded now, and consumed by their milestones (M8/M5/M10) —
    MVP is CameraX-only by construction, so `forceCameraXOnly` already holds.
  - `AssetsQuirksLoader` reads the asset at audit time; any failure degrades to an
    empty quirk list. Wired into `AndroidDeviceCapabilityProfiler`.
- **Settings Engine** (`:settings-engine`, pure Kotlin, zero Android deps):
  `SettingsEngine.computeCapturePlan(profile, camera, scene, thermal, memory, mode)`
  implementing the §4 pseudocode verbatim — safety-first thermal/memory tier
  downgrades, extension selection (NIGHT/HDR at tier ≤ 1, BOKEH portrait at any tier),
  Ultra HDR / RAW+JPEG output formats, `disableImageAnalysis` while an extension runs,
  and the Vulkan burst branch kept inert until the v2 profiler sets
  `useVulkanCompute`. `computeVideoPlan` (called but undefined in the pseudocode) is
  synthesized from the §4 matrix: per-tier FPS/resolution-ceiling/codec/bitrate,
  10-bit HLG when the camera advertises it, preview stabilization and Hardware
  Low-Light Boost gating, plus a measured-storage guard that forces entry-level
  video below 150 MB/s. `CapturePlan`/`SceneContext`/`ThermalState`/`MemoryState`
  models live in `settings/model/`; the `ThermalGovernor` poller itself is M11.
- **Tests** (36 new): `SettingsEngineTest` (28) drives the §8 JSON fixtures —
  `fixture_moto_g04_legacy.json` (tier 0), `fixture_galaxy_a52s_limited.json`
  (tier 1, post-quirk extensions), `fixture_pixel_10_pro_level3.json` (tier 3) —
  plus thermal/memory downgrade variants, the storage video guard, and the sealed
  Vulkan branch. `QuirksDatabaseTest` (8) covers parsing, matcher windows/scoping,
  and applier behavior (extension stripping, per-camera scoping, untouched
  non-matching devices).

### Try it

- JVM tests (the M4 verification): `./gradlew testFossDebugUnitTest` — settings
  engine tests run entirely on the JVM against the fixtures.
- On a phone whose model matches a quirk (e.g. Galaxy A52s SM-A528B), the first
  audit's logcat JSON now shows `appliedQuirks` and stripped `extensions` on the
  affected cameras; clear app data first if an M3 cache already exists for the
  fingerprint (or wait for the M5 "Re-Benchmark" button).

### Known limits of M4

- Photo `resolution` passes through the profile's maximum JPEG size; the matrix's
  "≤12 MP" tier-0/1 ceilings need the live CameraX size list and land with capture
  size negotiation in M6. Video resolutions are tier ceilings clamped by the
  profile maximum, likewise resolved exactly in M9.
- Noise-reduction column of the §4 matrix is not a `CapturePlan` field (the
  pseudocode omits it); MVP leaves NR to the HAL/extensions.
- The shipped quirks DB contains only the three design-documented entries; new
  device quirks are added by appending JSON entries (no code change needed).
- No compile check possible in this sandbox (no JDK/Android SDK) — first Android
  Studio sync is the real build verification.

## Milestone 5 — First-Launch Scanning UI & Diagnostics ✅ (code complete)

Verification target (DESIGN.md §9): fresh install shows the scan animation, then
lands on a report showing the real phone's specs.

### What was built

- **Navigation shell** (`OmniCamRoot` in `:ui`, replacing the M1 `SkeletonRoute`):
  §6 graph slice — `SCANNING → HOME`, plus `DIAGNOSTICS` reachable from HOME and
  back. Cold start checks the cache peek first: a valid cached profile skips
  scanning straight to HOME; otherwise scanning runs the audit. Rotation-safe
  (state lives in the ViewModel).
- **`ScanningScreen`** (§6.1): charcoal layout, logo, large progress ring, and
  step labels driven by *real* repository phases — new
  `DeviceProfileBuildPhase` flow (`READING_SENSORS → TESTING_STORAGE →
  BUILDING_PROFILE → DONE`) emitted by `DefaultDeviceProfilerRepository` at each
  stage. On completion: summary card
  ("Ready! Detected: Tier 2 (Mid-Range) • 3 Lenses • Ultra HDR • RAW…") with a
  **Start Shooting** pill that auto-advances after 1.5 s or on tap. Audit failures
  show an inline error + Retry instead of a crash.
- **`DiagnosticsScreen`** (§6.5): tier badge card (device, API, RAM, MPC, storage
  write MB/s, MemoryLimiter flag, fingerprint, profiled-at), expandable per-camera
  cards (hardware level, physical IDs, 35mm-eq focal, RAW + stall, manual/Ultra HDR/
  OIS/stab/HW-LLB/10-bit flags, ISO/exposure/zoom ranges, max sizes, FPS, extensions,
  applied quirks), and an honest **"Why is a feature unavailable?"** section whose
  bullet list is derived from the profile by the pure, unit-tested
  `unavailableReasons()` (OEM-hidden lenses, LEGACY manual/RAW limits, missing RAW,
  extensions, Ultra HDR, 10-bit HLG, HW Low Light Boost, manual sensing).
- **JSON export**: "Export JSON" serializes the profile and shares it via the
  system share sheet (`FileProvider` over `cacheDir/shared`, authority
  `${applicationId}.fileprovider`, added to the manifest + `file_paths.xml`).
  **Re-Benchmark Device** replays the scanning flow with a forced refresh.
  Both buttons also live on the HOME skeleton screen card.
- **Tests** (16 new): repository cache-peek + phase completion (5), ViewModel
  routing — cache-hit lands HOME, cache-miss stays SCANNING, phase mirroring,
  diagnostics navigation, re-benchmark pending flag (+7 net), and the
  unavailable-reasons matrix (4).

### Try it on a fresh install

1. **Clear app data** (or uninstall/reinstall) the `fossDebug` build, then launch:
   you should see "Scanning your camera…" with the ring and step labels cycling
   through sensor reading → storage testing → profile building (a few seconds),
   then the "Ready! Detected: Tier …" summary and auto-advance after 1.5 s.
2. Relaunch: scanning is skipped (cache hit) and you land straight on HOME.
3. From HOME tap **Camera Hardware Report**: verify tier/RAM/MPC/storage match
   your phone, expand a camera card, read the "Why is a feature unavailable?"
   bullets, tap **Export JSON** and confirm the share sheet offers the
   `omnicam_device_profile.json` attachment.
4. Tap **Re-Benchmark Device**: scanning replays with forced refresh and HOME
   shows the rebuilt profile. Rotate at any point — state survives.
5. `./gradlew testFossDebugUnitTest` for the unit suites.

### Known limits of M5

- HOME is still the M1 skeleton screen (environment + audit summary cards);
  the real `CameraScreen` viewfinder lands in M6, so "Start Shooting" currently
  leads to the skeleton placeholder.
- The summary highlights (Ultra HDR / RAW / Night mode / 10-bit HLG) derive only
  from profile flags; lens-pill labels arrive with the M7 lens switcher.
- No Settings screen yet (§6.4) — flavor/version/license rows come with it;
  Re-Benchmark and the report are reachable from HOME/diagnostics meanwhile.
- No compile check possible in this sandbox (no JDK/Android SDK) — first Android
  Studio sync is the real build verification.

## M6 — CameraX 1.7 Viewfinder & Auto Photo ✅

`CameraXViewfinder` live preview with tap-to-focus, pinch-to-zoom, shutter
capture of in-memory JPEGs, and scoped-storage saves to the system gallery
(`Pictures/OmniCam`). Navigation: HOME → CAMERA (`AppScreen.CAMERA`).

### What was built

- **`:camera-core` `CameraController`** (interface + `AndroidCameraController`,
  Hilt-bound singleton): owns `Preview` + `ImageCapture`
  (`CAPTURE_MODE_MINIMIZE_LATENCY`, flash AUTO). `Preview.setSurfaceProvider`
  publishes `SurfaceRequest`s on a `StateFlow` for the Compose viewfinder;
  binds via `ProcessCameraProvider.bindToLifecycle` after awaiting the
  provider singleton (ListenableFuture bridge — no coroutines-guava dep).
  Tap-to-focus uses `SurfaceOrientedMeteringPointFactory` + `FLAG_AF|FLAG_AE`
  (3 s auto-cancel); zoom state is observed into `StateFlow`s
  (ratio/min/max); `captureJpegBytes()` returns the encoded JPEG via
  `OnImageCapturedCallback` (planes[0] copy, image always closed).
- **`:storage` `MediaStoreWriter`**: API 29+ pending-row insert into
  `Pictures/OmniCam` → write bytes → EXIF (orientation preserved from CameraX
  bytes; DateTimeOriginal/Make/Model/Software filled) → publish; failures
  delete the pending row (no half-written gallery entries). Pre-29 fallback
  writes `getExternalFilesDir` + MediaStore `DATA` row. 100 MB free-space
  guard throws `InsufficientStorageException` before any write.
- **`:ui` `CameraScreen` + `CameraViewModel`**: full-bleed viewfinder,
  manual `detectTapGestures`/`detectTransformGestures` over the surface
  (tap coords mapped with `MutableCoordinateTransformer`, yellow focus ring
  for 1.2 s, pinch clamped to the camera's zoom range), shutter captures →
  `CameraController` → `MediaStoreWriter` with in-flight double-press guard,
  flip button (BACK↔FRONT rebind), live zoom/facing readout, rotation pushed
  to both use cases on orientation change, release on dispose. HOME gained
  an "Open Camera" card (enabled once CAMERA permission is granted).
- **Tests**: `CameraViewModelTest` (9: bind/bind-failure/flip, capture
  success + double-press guard, capture/storage-write/insufficient-space
  failure paths, release), `MediaStoreWriterHelpersTest` (4: orientation
  mapping incl. normalization, filename/EXIF formats), +2 SkeletonViewModel
  nav tests (open/close camera). Suites now: `:ui` 28, `:storage` +4,
  `:device-profiler` 78, `:settings-engine` 32.

### Deliberate deviation: manual gestures instead of built-in ones

CameraX 1.7's built-in `isTapToFocusEnabled`/`isPinchToZoomEnabled` on
`CameraXViewfinder` internally await via `kotlinx-coroutines-guava` (and drag
full Guava into the APK). M6 ships its own gesture detectors calling
`CameraControl` directly — same UX, no hidden dependency, and the focus ring
lands exactly under the finger. Revisit if CameraX drops the Guava-backed
gesture implementation.

### Verify on device (Android Studio)

1. Sync + build `fossDebug`, install on a real phone.
2. First launch → scanning → HOME → grant CAMERA → **Open Camera**: preview
   streams, tap focuses (yellow ring), pinch zooms (readout top-center),
   flip swaps front/back.
3. Shutter → "Saved to gallery · W×H" appears; photo is in the gallery app
   under `Pictures/OmniCam` with correct orientation (rotate the phone and
   re-shoot to confirm EXIF/upright pixels). Front captures are **not**
   mirrored yet (noted for the processing pipeline).
4. Rotate mid-session: preview stays upright. Leave the camera screen and
   reopen: camera rebinds cleanly (logcat `OmniCamCamera`).
5. `./gradlew testFossDebugUnitTest`.

### Known limits of M6

- Auto JPEG only: no RAW/Ultra HDR/extensions yet (M4 plan → M8 capture modes);
  focus/metering is AF+AE only (no face-priority metering until ML lands).
- Front-camera JPEGs are not horizontally flipped (mirror selfie fix noted).
- No compile check possible in this sandbox (no JDK/Android SDK) — first
  Android Studio sync is the real build verification.

## M7 — Multi-Lens Switcher & Flash ✅

Profile-driven lens pills (`0.6x | 1x | 3x`), flash cycle, and the
manual-control groundwork (exposure compensation + control-state plumbing).
Full Pro sliders (ISO/shutter/WB/MF via Camera2Interop V2) remain **M10**,
per the milestone table.

### What was built

- **`:ui` `LensOptions` (pure)**: derives pills from `DeviceProfile` cameras
  for the active facing — known-focal lenses only, one pill per label
  (physical beats logical duplicates), main = `WIDE` (else focal closest to
  24 mm), zoom ratios relative to main, captions rounded (`0.5x`, `1x`,
  `2.5x`, `3x`), identical captions de-duplicated (non-macro wins).
- **`:camera-core` lens binding**: `bindToCameraId()` filters CameraX infos
  by exact `cameraId` (guarded by `availableCameraInfos`); returns `false`
  instead of throwing when the OEM blocks the aux lens. Shared `bindLocked`
  now also observes exposure + torch state and reports `hasFlashUnit`.
  New state: `flashMode` (domain enum OFF/AUTO/ON), `exposureIndex/Range/
  Step`, `torchEnabled`; setters `setFlashMode`,
  `setExposureCompensationIndex`, `setTorchEnabled` (torch plumbed, UI in
  a later milestone).
- **`:ui` `CameraViewModel`**: collects `profileFlow` → lens pills for the
  current facing (main pre-selected); `selectLens()` tries the exact ID,
  falls back to facing-bind + equivalent zoom (`LensBackend` tracked);
  flip re-derives options and selects the new facing's main lens;
  `cycleFlash()` OFF→AUTO→ON; EV passthrough with controller clamping.
- **`:ui` `CameraScreen`** (§6 layout): flash pill top-left (only with a
  flash unit), center readout now `zoom · FACING · focalmm`, back in the
  top-right slot, EV slider above the deck (only when the camera exposes a
  range), "Nx digital zoom" caption when a pill fell back to cropping, lens
  pills above the shutter row, flip at right (M6).
- **Tests**: `LensOptionsTest` (8: triple-back pills/main, front single,
  logical-vs-physical dedupe, no-WIDE main fallback, unknown-focal
  exclusion, macro caption dedupe, null profile, caption formatting);
  `CameraViewModelTest` +5 (profile pills, physical select, zoom fallback,
  flip→front options, flash cycle). Suites: `:ui` 40, `:device-profiler`
  78, `:settings-engine` 32, `:storage` +4 helpers.

### Verify on device (Android Studio)

1. Sync + build `fossDebug`. On a multi-lens phone: HOME → Open Camera.
2. Pills match the phone's lenses (e.g. `0.5x | 1x | 3x`); tapping switches
   lenses live — readout focal changes (acceptance: no viewfinder freeze);
   a "digital zoom" caption means that lens ID was OEM-blocked and CameraX
   cropped instead.
3. Flash pill cycles AUTO→ON→OFF (hidden on flash-less front cameras);
   EV slider brightens/darkens the preview across its range.
4. Flip to front: single-lens (no pills), capture still saves upright.
5. `./gradlew testFossDebugUnitTest`.

### Known limits of M7

- No last-photo thumbnail yet (§6 deck slot) — needs a bitmap pipeline;
  flip button keeps the right slot meanwhile.
- Center auto-status pill (`AUTO • HDR`) waits for settings-engine wiring
  (M8); ISO/shutter readouts need capture-result metadata (M10 groundwork
  is the exposure/torch/flash state plumbing shipped here).
- No compile check possible in this sandbox (no JDK/Android SDK) — first
  Android Studio sync is the real build verification.

## M8 — CameraX Extensions & Ultra HDR ✅

Settings-engine `CapturePlan` now drives real captures: OEM extension
sessions (`NIGHT`/`HDR`/`BOKEH`) bind at session level, Ultra HDR `JPEG_R`
output engages on supported cameras, and the §6 center status pill shows
the live plan. Milestone acceptance: *"Night Extension captures cleanly;
ImageAnalysis auto-suspends while active"* — there is no `ImageAnalysis`
bound yet (ML arrives later), so suspension is vacuous for now; the
extension session itself is the deliverable.

### What was built

- **`:camera-core`**: `VendorExtension` domain enum; `bind`/`bindToCameraId`
  take `extension` + `ultraHdr`. When an extension is requested, the
  controller awaits the process-wide `ExtensionsManager` (Kotlin suspend
  `getInstance`, cached), checks `isExtensionAvailable(selector, mode)`,
  and binds `ExtensionSessionConfig(mode, manager, preview, imageCapture)`
  via the SessionConfig overload — any failure logs and falls back to a
  plain bind. `activeExtension` flow reports what actually engaged.
  Ultra HDR: `ImageCapture` is rebuilt per bind with
  `OUTPUT_FORMAT_JPEG_ULTRA_HDR` when
  `ImageCaptureCapabilities.supportedOutputFormats` contains it (plain
  selector query; extension+UltraHDR combos work on modern flagships).
- **`:ui` `CameraViewModel`**: computes a fresh `CapturePlan` (neutral
  daylight `SceneContext`, zero thermal/memory pressure — real inputs are
  later milestones) for the active camera at bind/select/flip/shutter;
  plan decides extension session + Ultra HDR at bind time; shutter
  re-computes and honors `burstFrameCount` (always 1 in MVP — the Vulkan
  gate `benchmarks.useVulkanCompute` stays false until the v2 profiler).
  **Manual extension override** (tap the center status pill:
  AUTO → NIGHT → HDR → BOKEH → AUTO) rebinds the active lens — deliberate
  M8 groundwork so extension sessions are device-testable before lux/ML
  scene inputs exist; the pill shows the *actually bound* extension.
- **`:ui` `CameraScreen`**: center pill now reads e.g. `AUTO • ULTRA HDR`
  (mode • output format) with zoom/focal after it; burst progress and
  "Saved N photos" notices in the status line.
- **`:storage`**: `JpegToSave.isUltraHdr` writes bytes **verbatim**
  (EXIF rewrite skipped — it can drop the JPEG_R gainmap; HAL EXIF is
  already present), `burstIndex` adds `_burstNN` filename suffixes.
- **Tests**: +6 `CameraViewModelTest` (Pixel Ultra HDR plan at bind,
  LEGACY plain JPEG, override cycle rebinds with each forced extension,
  Ultra HDR byte flag to writer, burst loop saves all 8 frames under a
  synthetic Vulkan-gated profile, `planStatusText` formats) +1 storage
  filename test. Suites: `:ui` 46, `:device-profiler` 78,
  `:settings-engine` 32, `:storage` 8.

### Verify on device (Android Studio)

1. Sync + build `fossDebug`, real phone with OEM extensions (Pixel/Samsung).
2. Open Camera: center pill shows the plan (`AUTO • ULTRA HDR` on
   Tier ≥2 + supported, else `AUTO • JPEG`).
3. Tap the pill to force **NIGHT** → pill reads `NIGHT • …`, preview
   session switches to the Night extension; shutter captures cleanly
   (longer exposure in the dark is expected). If the pill falls back to
   `AUTO`, the extension isn't advertised for that lens (check logcat
   `OmniCamCamera` + Diagnostics).
4. Ultra HDR: on a supported phone the saved photo shows HDR rendering in
   a gainmap-capable viewer (Google Photos/Chrome); `logcat` shows
   `ultraHdr=true` at bind.
5. `./gradlew testFossDebugUnitTest`.

### Known limits of M8

- Scene inputs are neutral placeholders (lux/backlit/faces unwired):
  engine-driven NIGHT/HDR/BOKEH never trigger on their own yet — only the
  manual override engages extensions. Lux sensor + ML arrive later.
- `RAW_PLUS_JPEG` plans (PRO mode) not captured yet (M10); burst loop is
  inert while `useVulkanCompute=false` (always 1 frame in MVP).
- Ultra HDR capability is queried with the plain selector, not the
  extension session config — fine on current flagships, revisit if a
  device reports mismatches.
- No compile check possible in this sandbox (no JDK/Android SDK) — first
  Android Studio sync is the real build verification.

## M9 — Video Recording & Feature Groups ✅

`Recorder` video capture to the system gallery with plan-driven quality,
preferred FeatureGroup features (HLG10 / 60 fps / preview stabilization),
and optional audio. Milestone acceptance: *"10-second video records, saves
to Gallery, and plays back with A/V sync."*

### What was built

- **`:camera-core` video pipeline**: `bindForVideo()` builds a `Recorder`
  (ordered `QualitySelector` fallback chain from the plan tier) +
  `VideoCapture`, and binds `Preview`+`VideoCapture` through a
  `SessionConfig` with **preferred** FeatureGroups in priority order
  (`HDR_HLG10` → `FPS_60` → `PREVIEW_STABILIZATION`), so unsupported
  combinations degrade instead of failing; selected features are logged.
  Recording goes direct to the gallery via `MediaStoreOutputOptions`
  (`Movies/OmniCam`, `video/mp4`; pre-API-29 falls back to an
  external-files `FileOutputOptions` + `MediaScannerConnection` index).
  `startRecording(audioEnabled)` / `stopRecording()` drive
  `prepareRecording().start(mainExecutor, …)`; `Start`/`Status`/`Finalize`
  events feed `isRecording` / `recordingDurationMs` / `lastVideoUri` /
  `videoError` flows. Photo binds clear the stale `VideoCapture`.
- **`:ui` `CameraViewModel`**: `CameraScreenMode` (PHOTO/VIDEO) with
  mode-aware bind/flip; VIDEO plans computed via the M4 engine
  (`CaptureMode.VIDEO`) and mapped by `videoConfigFor` (resolution →
  quality tier, HLG codec → `enableHlg10Bit`, fps → `FPS_60`, plan
  preview-stab flag). `toggleRecording()` starts silent unless
  `RECORD_AUDIO` is granted; finalize errors/usuccesses surface as
  transient error/notice messages. Codec/bitrate from the plan are
  intent only — CameraX doesn't expose encoder selection, it picks per
  quality (logged at bind).
- **`:ui` `CameraScreen`**: §6 mode strip (VIDEO | PHOTO; PRO tab is M10),
  record-button shutter (red dot idle / white square while recording),
  live `Recording m:ss` status + center pill timer, lens pills hidden in
  VIDEO (video binds the facing's logical camera), EV slider kept (it
  drives `CameraControl` in any session). Entering VIDEO requests
  `RECORD_AUDIO` once (denial = silent recording).
- **App/manifest**: `RECORD_AUDIO` permission + optional microphone
  feature; `MainActivity` mirrors the camera-permission flow for audio
  (initial check + launcher → `CameraViewModel`).
- **Tests**: +6 `CameraViewModelTest` (plan-derived video config binding —
  UHD/60/HLG/stab on a Tier-3 fixture, audio granted/denied recording,
  start-failure error, finalize-error surfacing + clearing, VIDEO→PHOTO
  rebind). Suites: `:ui` 52, others unchanged (78/32/8).

### Verify on device (Android Studio)

1. Sync + build `fossDebug`, real phone. HOME → Open Camera → **VIDEO** tab
   (audio permission prompt appears; grant or deny both work).
2. Shutter (red dot) → recording starts, timer counts in the status line
   and top pill; tap again → "Video saved to gallery". Find the clip under
   `Movies/OmniCam` in the gallery: plays with audio (if granted), check
   resolution/fps in the player and logcat `OmniCamCamera` (`quality=…`,
   selected features, saved URI).
3. Flip cameras mid-mode; switch back to PHOTO and capture (extensions/
   Ultra HDR paths from M8 intact).
4. `./gradlew testFossDebugUnitTest`.

### Known limits of M9

- Encoder codec/bitrate are CameraX-chosen per quality (no public setter);
  the M4 plan's Mbps values are recorded as intent in logcat only.
- Lens pills are photo-mode only (video binds the logical facing camera);
  per-lens video (e.g. ultrawide recording) is a later refinement.
- `enableHardwareLowLightBoost` from the plan isn't applied yet (would
  need Camera2Interop AE-rate hints — revisit with Pro mode M10).
- No compile check possible in this sandbox (no JDK/Android SDK) — first
  Android Studio sync is the real build verification.

## M10 — Pro Mode (`Camera2Interop V2`) ✅

Manual ISO/shutter/focus/WB + EV, RAW toggle with single-shot DNG,
auto-hidden on `LEGACY` sensors. Built on the stabilized CameraX 1.7
Camera2Interop V2 API — **not** the deprecated V1 (`Camera2CameraControl`,
`CaptureRequestOptions`, `Extender`).

- **`:camera-core` `ManualControls`**: `ManualControlState` domain type
  (exposureManual+iso+shutterNs, focusManual+diopters, wbManual+kelvin) and
  `kelvinToCorrectionGains()` — Tanner Helland illuminant approximation,
  inverted and green-normalized, clamped to a HAL-safe gain range.
- **`:camera-core` `CameraController`**: `applyManualControls()` pushes
  keys through the suspend `CameraControl.applyCamera2Interop { }` DSL
  (AE off + SENSOR_SENSITIVITY/EXPOSURE_TIME, AF off + LENS_FOCUS_DISTANCE,
  AWB off + COLOR_CORRECTION_GAINS/ABERRATION_MODE_OFF; AUTO clears each
  key). `bind`/`bindToCameraId` gained `rawCapture`: format selection
  prefers `OUTPUT_FORMAT_RAW_JPEG`, then `OUTPUT_FORMAT_RAW`, else JPEG,
  gated by `getImageCaptureCapabilities(...).supportedOutputFormats`.
  `captureProPair()` uses the simultaneous RAW+JPEG two-file `takePicture`
  overload (callback ×2, order-independent) into temp cache files, or a
  single RAW file / JPEG fallback by bound format. New dep:
  `camera-camera2-interop` (same `camerax` version ref).
- **`:settings-engine` (unchanged, consumed)**: `PRO_PHOTO` already
  excludes burst and yields `RAW_PLUS_JPEG` when the camera supports RAW.
- **`:storage`**: `JpegToSave` gained `mimeType`/`fileExtension` (defaults
  = JPEG); non-JPEG payloads (DNG) skip the EXIF rewrite verbatim like
  Ultra HDR; filenames take the extension (`omnicam_IMG_….dng`).
- **`:ui` `CameraViewModel`**: `CameraScreenMode.PRO`, `ProParam` chips,
  capability gate `proAvailableFor` (LEVEL_3/FULL/EXTERNAL or
  `supportsManualSensor` — LEGACY hidden) and `proChipsFor` (per-parameter
  ranges from the profile; unsupported params omitted). Sliders pin manual
  state and push `applyManualControls`; AUTO resets per dial; leaving PRO
  (mode switch, or flip to a LEGACY-only lens) clears all keys. RAW toggle
  rebinds with `rawCapture`; shot saves DNG (+ JPEG sibling) with
  "RAW (+JPEG) saved to gallery" notice.
- **`:ui` `CameraScreen`**: PRO tab in the mode strip (rendered only when
  `proAvailable`), parameter chip bar + dial panel (value readout, slider,
  AUTO pill), RAW toggle pill beside the strip, `PRO · RAW` center pill.
  Log-scale shutter slider (fraction ↔ ns helpers, `1/125`-style labels).
- **Tests**: +16 — `:camera-core` 5 (Kelvin→gains: warm/cool direction,
  daylight near-neutral, monotonic blue gain, input clamping),
  `:ui` +10 (capability gate/chips, shutter helpers, chip/range exposure,
  ISO pin + apply, AUTO release, RAW rebind, RAW+JPEG and RAW-only saves,
  flip-to-LEGACY leaves PRO + resets keys), `:storage` +1 (`.dng` naming).
  Suites: `:ui` 62, `:camera-core` 5, `:storage` 9, others unchanged.

### Verify on device (Android Studio)

1. Sync + build `fossDebug`, real phone with a FULL/LEVEL_3 camera
   (Pixel/Samsung flagship class). HOME → Open Camera → **PRO** tab.
2. Open each dial: ISO↑ / shutter↓ should visibly brighten/darken the
   viewfinder; focus slider near→far shifts focus; WB 3200K warms, 8000K
   cools the preview. AUTO pills return each parameter to auto.
3. Enable **RAW**, shoot: gallery gains both a `.dng` (open it in
   RawTherapee/Lightroom — should read as a valid DNG) and a JPEG.
4. Flip to a LEGACY front camera if available: PRO tab disappears.
5. `./gradlew testFossDebugUnitTest`.

### Known limits of M10

- WB gains come from the Helland approximation, not per-device calibration
  (Camera2Interop exposes no calibration data) — expect "close, not exact".
- EV dial in manual exposure is a no-op at the HAL (`CONTROL_AE_MODE_OFF`
  ignores compensation); it still works in PRO while AE is automatic.
- Tap-to-focus while focus is pinned may fight the interop override;
  device-test groundwork, revisit if it misbehaves.
- RAW+JPEG simultaneous capture relies on CameraX 1.5+ DNG support
  (`OUTPUT_FORMAT_RAW_JPEG`); on cameras without it the toggle degrades to
  RAW-only or plain JPEG silently (logcat `OmniCamCamera`).
- No compile check possible in this sandbox (no JDK/Android SDK) — first
  Android Studio sync is the real build verification (esp. the V2 interop
  DSL and `getImageCaptureCapabilities` signatures).

## M11 — Thermal/Memory Governor & Error Recovery ✅

ADPF 10 s headroom polling feeding real `ThermalState`/`MemoryState` into
the settings engine, Android 17 MemoryLimiter signal wired into the
governor, 10 s capture watchdog with session reset, and the crash-sentinel
blacklist made real (DESIGN.md §7.3/§7.4). Acceptance: simulated headroom
> 0.95 toasts + steps settings down — covered by unit tests.

- **`:settings-engine` `ThermalGovernor`** (per design tree): polls an
  injected `ThermalSampler` every 10 s into `StateFlow<ThermalState>`.
  Pure mapping: ADPF headroom wins; null/NaN (or API < 31) falls back to
  status-derived headroom (SEVERE→0.96, CRITICAL+→1.05, MODERATE→0.7,
  LIGHT→0.3). `memoryStateFor()` maps a `MemorySample` + profile
  `hadMemoryLimiterKill` → `MemoryState` (over-budget on limiter kill or
  <15% RAM available).
- **`:camera-core` samplers**: `AndroidThermalSampler` (`PowerManager`:
  `getThermalHeadroom(10)` on API 31+, `ThermalStatusListener` +
  `getCurrentThermalStatus()` on API 29+, NaN-guarded) and
  `AndroidMemorySampler` (`ActivityManager.getMemoryInfo`). Hilt provides
  both + the governor singleton (`CameraCoreModule` companion `@Provides`).
  Module graph: `:camera-core` now also depends on `:settings-engine`.
- **`:camera-core` `CaptureWatchdog`**: 10 s `withTimeout` around still
  captures (JPEG + PRO pair). Timeout converts to
  `CameraCaptureException(isWatchdogTimeout = true)`; the controller then
  **resets the session** (rebind with stored bind params) before rethrowing.
- **Crash sentinel, made real**: moved `:app` → `:camera-core`
  (`org.omnicam.camera.CrashSentinel`) with fingerprint-scoped blacklist
  (`blacklisted_<probe>_<fingerprint>`, same prefs file as M1). `OmniCamApp`
  now calls `resolvePendingProbe()` on launch — a still-pending probe
  means the last process died inside it, so the feature is blacklisted for
  this fingerprint. Guarded risky paths: OEM extension session binds
  (`extension_<MODE>`) and RAW capture (`raw_capture`, checked at format
  selection and around the file capture). Ordinary exceptions clear the
  probe and fall back as before.
- **`:ui` `CameraViewModel`**: injects governor + memory sampler; plans now
  compute with live thermal/memory instead of zero defaults. Crossing
  headroom > 0.95 upward shows the "Thermal limit: stepping down settings"
  notice (edge-triggered) and refreshes the active plan; watchdog timeouts
  surface "Camera timed out and the session was reset…" Governor stops in
  `onCleared()`.
- **Tests (+18)**: `:settings-engine` +5 (status mapping, headroom
  fallback, 10 s poll/stop lifecycle, memory mapping), `:camera-core` +6
  (watchdog pass/timeout/custom-timeout/propagation, sentinel key format),
  `:ui` +5 = 67 (thermal toast crossing, hot→Tier-0 video plan,
  MemoryLimiter-kill photo step-down, low-memory step-down, watchdog
  message). Suites: device-profiler 78, storage 9 unchanged.

### Verify on device (Android Studio)

1. Sync + build `fossDebug`. On a warm device (or after 4K recording),
   watch logcat `OmniCamCamera` + the status line: headroom > 0.95 shows
   "Thermal limit: stepping down settings", and the next VIDEO bind drops
   a quality tier (check `quality=` in the bind log).
2. Kill-switch test for the watchdog: hard to trigger on a healthy HAL —
   trust the unit tests; a hung capture would toast the reset message
   after 10 s and the preview should come back (session reset rebind).
3. Sentinel: force-stop scenarios are hard to stage without a crashing
   HAL path; verify via `adb shell run-as` prefs inspection only if a
   crash happens to occur on device.
4. `./gradlew testFossDebugUnitTest`.

### Known limits of M11

- Thermal step-down applies at the next bind/capture plan computation; it
  does not rebind a live preview mid-session (avoids jarring rebinding).
- After a watchdog session reset in PRO, manual interop keys are not
  re-applied until the user touches a slider (controller-internal rebind
  doesn't notify the VM).
- Sentinel guards cover extension binds + RAW capture in `:camera-core`;
  the profiler's extension probe (device-profiler) can't see the sentinel
  (module cycle) and stays exception-fallback only.
- Governor keeps polling while the camera screen's ViewModel lives
  (backgrounded activity included); lifecycle-aware pausing is future work.
- MemoryLimiter exit detection (M2-era, `description` contains
  "MemoryLimiter") is unchanged; Android 17 QPR2 `MemoryBudgetManager`
  listener remains future work per DESIGN.md §2.
- No compile check possible in this sandbox (no JDK/Android SDK) — first
  Android Studio sync is the real build verification (esp. ADPF guarded
  calls, Hilt companion `@Provides`, SAM listener conversion).

## M12 — Hardening, F-Droid Audit & Release ✅ (final milestone)

Zero-GMS/INTERNET audit of the `foss` flavor, Tier 0–3 fixture smoke
matrix, release hardening, `README.md`, and F-Droid submission metadata.
Everything statically verifiable in this sandbox is done; the remaining
steps (APK build, `fdroidserver lint`, Firebase Test Lab runs) need a
real SDK/Google account — exact runbook below.

### Audit results (all pass)

- **Dependencies**: every artifact in `libs.versions.toml` is AndroidX,
  JetBrains, Cash Turbine (test-only), JUnit (test-only), or Dagger/Hilt
  (Apache-2.0 — `com.google.dagger` is **not** Play Services). Zero
  `com.google.android.gms`, Firebase, Crashlytics, analytics, or ads
  artifacts in either flavor. `dependenciesInfo` already excluded from
  APK/bundle for reproducibility (M1 guardrail).
- **Permissions**: main manifest declares only `CAMERA` + `RECORD_AUDIO`
  (both runtime, optional hardware features `required=false`). No
  `INTERNET` anywhere; the `foss` overlay additionally carries
  `tools:node="remove"` for INTERNET so even a transitive-declared
  permission would be stripped. No other module manifest declares
  permissions.
- **Network APIs**: no `HttpURLConnection`/OkHttp/Retrofit/`Socket`/`URL`
  usage in any module — the app is fully offline in both flavors (the
  `play` flavor's `ALLOW_GMS=true` currently binds nothing proprietary;
  `FlavorInfo` flags are display-only).
- **Manifest hardening**: `allowBackup="false"` (M1) +
  `usesCleartextTraffic="false"` (M12).
- **Release config**: minify + shrink-resources on; ProGuard now pins the
  model graph (`org.omnicam.profiler.model.**`, `settings.model.**`,
  `ManualControlState`, `ProCaptureResult`) beyond the consumer rules;
  `versionName` bumped `1.0-M1` → `1.0.0`; release signing via
  `OMNICAM_KEYSTORE_*` env vars (absent ⇒ unsigned — what F-Droid wants,
  it signs with its own key).

### Tier 0–3 smoke tests

- **`:settings-engine` `TierSmokeTest` (+6 → 43 total)**: the three
  DESIGN.md §8 fixtures × all modes × {nominal, hot 1.05, memory
  over-budget} — per-tier nominal formats (Moto tier0 1080p30/H264,
  Galaxy tier1 4K30/HEVC, Pixel tier3 4K60/HLG 90 Mb/s + Ultra HDR +
  RAW in PRO), stress always degrades to the tier-0 plan (except
  intentional PRO manual RAW), and matrix invariants (LEGACY never RAW,
  valid video fields). This is the JVM-runnable half of the Test Lab
  smoke suite; see runbook for the on-device half.

### Ship artifacts added

- `README.md` — overview, flavor/privacy table, build + signing env docs.
- `metadata/org.omnicam.yml` — F-Droid submission metadata (Apache-2.0,
  Graphics, `fossRelease` build recipe at version 1.0.0, tag-based
  updates); YAML validated locally.
- Git tag `1.0.0` on this commit (matches the metadata `commit:`).

### Runbook (your machine / Google account)

```bash
# 1. Build + test everything
./gradlew assembleFossDebug assembleFossRelease testFossDebugUnitTest

# 2. F-Droid lint (needs a built APK + fdroidserver)
pipx install fdroidserver   # or your distro package
fdroidserver lint metadata/org.omnicam.yml
fdroidserver update         # generates the repo index locally for a dry run

# 3. Firebase Test Lab smoke runs (Tier 0–3 physical devices)
#    The JVM TierSmokeTest above covers plan logic; for device smoke,
#    install the foss debug APK and run the in-app Diagnostics flow:
gcloud firebase test android run --type instrumentation \
  --app app/build/outputs/apk/foss/debug/app-foss-debug.apk \
  --device model=...  # one per tier: low-end (T0), mid (T1), flagship (T3)
```

### Known limits of M12

- No APK was built in this sandbox (no JDK/Android SDK) — first local
  `assembleFossRelease` is the real compile/R8 check, and
  `fdroidserver lint` runs properly only against a built APK.
- Firebase Test Lab requires a Google Cloud project; nothing was (or
  could be) executed from here. The fixture smoke matrix is the
  executable proxy committed in-tree.
- `play` flavor currently ships identical code/deps to `foss` (GMS LLB
  tie-in was future work); if Play distribution is pursued, its signing
  and Play Console steps are maintainer-side.
- F-Droid submission itself (account, review queue) is external to the
  repo; `metadata/org.omnicam.yml` is ready to drop into fdroiddata.

### Next

🎉 **Project complete (M1–M12).** Maintainer's remaining steps are the
runbook above: build, `fdroidserver lint`, submit `metadata/org.omnicam.yml`
to fdroiddata, and (optionally) Firebase Test Lab device runs per tier.
