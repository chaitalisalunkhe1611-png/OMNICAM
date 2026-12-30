# OmniCam — System Design & Architecture (`DESIGN.md`)

**Target Platform:** Android (`minSdk = 24`, `compileSdk = 37`, `targetSdk = 36/37`)  
**License:** Apache-2.0 (Dual Gradle Flavors: `foss` for F-Droid/GitHub, `play` for Google Play)  
**Core Philosophy:** Reliability on $90 eMMC/LEGACY phones first; automatic hardware-adaptive upgrades for mid-range and flagship devices without XML hunting or manual tuning.

---

## 1. Product Scope: MVP vs. v2 vs. Future

To ensure a **single beginner developer using AI coding tools** can build, test, and ship OmniCam without getting trapped in C++/Vulkan NDK debugging on day one, **MVP is strictly Kotlin + Jetpack Compose + CameraX 1.7.0** (with `Camera2Interop V2` for Pro controls). Native C++/Vulkan computational photography is deferred to **v2**.

### Scope Matrix

| Feature Area | MVP (v1.0 — Beginner-Buildable) | v2.0 (Computational Engine) | Future (v3.0+ — Cinema & AI) |
| :--- | :--- | :--- | :--- |
| **Camera Engine** | **CameraX 1.7.0** (`SessionConfig`, `FeatureGroup`, `ExtensionSessionConfig`, `Camera2Interop V2`) | **Dual Engine**: CameraX 1.7 + Direct Camera2 ZSL RAW10/RAW12 ring buffer | Simultaneous multi-physical-sensor streaming |
| **Device Profiler** | Full `CameraCharacteristics` audit + 2 fast Kotlin probes (Storage write speed + Memory/MPC) + cached JSON | Full 5-probe suite (+ Vulkan GPU ms/MP, NEON CPU ms/MP, LiteRT delegate race, RAW burst FPS) | Opt-in crash-safe "Deep Lens Discovery" (hidden IDs `0..64`) + community vendor-tag JSON profiles |
| **Photo Capture** | Auto JPEG, Ultra HDR (`JPEG_R` where supported), OEM Extensions (`AUTO`, `NIGHT`, `HDR`, `BOKEH`), single-shot RAW/DNG (CameraX) | Vulkan Compute HDR+ (online streaming RAW10/RAW12), Motion-Metered Night Sight, clean-room RCD + Sigmoid ISP, `libultrahdr` | Handheld 2x MFSR (`LK-Reloaded` Vulkan), 50 MP unbinned bursts (≥12 GB RAM), optional tiny LiteRT high-ISO denoiser |
| **Video Capture** | 1080p30/60 & 4K30/60 via CameraX `Recorder` (OS `MediaCodec` H.264/HEVC), Preview Stabilization, 10-bit HLG10 via Feature Groups | Hardware Low Light Boost AE Mode (API 35+), Flat/Log tone-curve YUV video (`TONEMAP_MODE_CONTRAST_CURVE`) | 4:3 Open Gate, APV 4:2:2 10-bit (API 36+), Gyroflow IMU sidecars, ~50% lossless compressed RAW / GPU DirectLog |
| **Pro Mode** | Manual ISO, Shutter Speed, Focus Distance, White Balance (via `Camera2Interop V2`), EV slider — auto-hidden on `LEGACY` | Android 16 Hybrid AE (ISO/Shutter Priority) + precise Kelvin CCT & Tint (API 36+), live histogram/zebras | Focus peaking, false color, custom 3D LUTs on viewfinder |
| **On-Device ML** | None in MVP (zero-CPU HAL Face Detection only; rules-based Settings Engine) | LiteRT 2.5 `CompiledModel` INT8 Scene Classifier (2–5 Hz) | Live `SelfieSegmenter` GPU blur (with 3-frame smoothing) + `MODNet` still portrait fallback |
| **Thermal / Memory** | ADPF `getThermalHeadroom()` polling (10 s) + `ThermalStatusListener` + Android 17 `MemoryLimiter` exit check | Android 17 QPR2 `MemoryBudgetManager` listener + `PerformanceHintManager` session | Dynamic background processing queue throttling |

### Hard Platform Limits (Flagged as Impossible for Third-Party Apps)
OmniCam **will not** attempt the following, and will display honest explanations in the Diagnostic Inspector:
1. **No Rootless Access to Blocked Aux Lenses:** Lenses tagged `SYSTEM_CAMERA` or blocked by OEM package allowlists (`vendor.camera.aux.packagelist` / `fwk_config.json`) cannot be unlocked without root. Package-name spoofing is banned on Play Store and breaks side-by-side installs.
2. **No Unbinned 50–200 MP RAW When Unexposed:** If the OEM omits `SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION` and `REMOSAIC_REPROCESSING`, Camera2 is locked to binned 12–12.5 MP RAW.
3. **No Locked Dual Conversion Gain (DCG):** Third-party apps cannot enable sensor DCG unless the OEM exposes it by default (e.g., Pixel 10 Pro `RAW12`) or via unprivileged vendor keys.
4. **No OEM Extensions on Video or Concurrent `ImageAnalysis`:** CameraX/Camera2 Extensions (including Android 17 Vendor-Defined Extensions) strictly exclude `VideoCapture` and disable `ImageAnalysis`.
5. **No Manual Exposure or RAW on `LEGACY` Sensors:** `LEGACY` HALs override `CONTROL_AE_MODE_OFF` back to `ON` and emit no RAW buffers.
6. **No Matching Fixed-Function OEM ISP Power Efficiency:** Custom GPU/NPU pipelines draw more watts than stock ISP silicon; thermal step-downs are mandatory.
7. **No Camera1, RenderScript, OpenCL, or Bundled FFmpeg Encoders:** Camera1 is being disabled in Android 18; RenderScript is deprecated/crashing; OpenCL is absent from NDK and unstable on Mali; bundled `libx264`/`libx265` cause APK bloat, GPL conflicts, and codec patent liability.

---

## 2. Architecture

OmniCam uses **Clean Architecture + MVVM** organized into 7 Gradle feature/core modules, wired with **Hilt** for dependency injection and **Kotlin Coroutines / `StateFlow` / `SharedFlow`** for reactive, lifecycle-safe state management.

### Module Dependency Graph

```text
                    ┌──────────┐
                    │   :app   │  (DI graph root, Flavors: foss / play)
                    └────┬─────┘
                         │
                    ┌────▼─────┐
                    │   :ui    │  (Jetpack Compose, ViewModels, CameraXViewfinder)
                    └────┬─────┘
       ┌─────────────────┼─────────────────┐
       ▼                 ▼                 ▼
┌─────────────┐  ┌───────────────┐  ┌──────────────┐
│:camera-core │  │:settings-     │  │   :storage   │
│(CameraX 1.7 │  │ engine        │  │ (MediaStore, │
│ + Interop)  │  │(Rules + ADPF) │  │  EXIF, DNG)  │
└──────┬──────┘  └───────┬───────┘  └──────────────┘
       │                 │
       ├────────┬────────┴────────┐
       ▼        ▼                 ▼
┌─────────────┐ ┌──────────────┐ ┌─────────────────────┐
│:device-     │ │     :ml      │ │:processing-pipeline │
│ profiler    │ │(LiteRT 2.5   │ │(MVP: YUV/JPEG/DNG;  │
│(Probes +    │ │ stub in MVP) │ │ v2: Vulkan/NEON)    │
│ JSON Cache) │ │              │ │                     │
└─────────────┘ └──────────────┘ └─────────────────────┘
```

### Module Responsibilities

| Module | Layer | Responsibilities |
| :--- | :--- | :--- |
| `:app` | Application | Hilt `@HiltAndroidApp`, `foss` vs. `play` flavor bindings, crash-sentinel initialization. |
| `:device-profiler` | Data / Domain | Reads `CameraCharacteristics`, runs first-launch micro-benchmarks, loads/merges `device_quirks.json`, caches `DeviceProfile` in DataStore/JSON. |
| `:settings-engine` | Domain | Pure Kotlin rule engine mapping `(DeviceProfile, SceneContext, ThermalState, MemoryState)` → `CapturePlan`. Zero Android UI dependencies (100% unit-testable). |
| `:camera-core` | Data / Platform | Manages CameraX 1.7 `ProcessCameraProvider`, `SessionConfig`, `FeatureGroup`, `ExtensionSessionConfig`, `Camera2Interop V2` manual controls, and (in v2) Direct Camera2 engine switching. |
| `:processing-pipeline` | Domain / Native | MVP: Post-capture JPEG/Ultra HDR/DNG handoff + lightweight YUV fallback. v2: C++20/NDK + Vulkan Compute HDR+/Night/ISP + ARM64 NEON fallback. |
| `:ml` | Data / Domain | MVP: Interface + `NoOpSceneClassifier` + HAL face-rect parser. v2: LiteRT 2.5 `CompiledModel` wrapper with `reject_partial_compilation`. |
| `:storage` | Data | Scoped Storage (`MediaStore`) writer for JPEG, `JPEG_R`, HEIF, DNG, MP4; atomic writes; EXIF/GPS tagging; free-space guard. |
| `:ui` | Presentation | Jetpack Compose screens, `CameraViewModel`, `OnboardingViewModel`, `DiagnosticsViewModel`, `CameraXViewfinder` integration. |

### Reactive Data Flow (MVVM + Flow)
- **Single Source of Truth:** `CameraViewModel` exposes `val uiState: StateFlow<CameraUiState>` combined from:
  - `DeviceProfilerRepository.profileFlow` (`StateFlow<DeviceProfile?>`)
  - `ThermalGovernor.thermalStateFlow` (`StateFlow<ThermalState>`)
  - `CameraController.meterFlow` (`StateFlow<LiveMeteringState>` — lux/EV, AF state, faces)
  - `UserIntent` (Auto/Pro toggle, lens selection, manual sliders)
- **One-Shot Events:** `SharedFlow<CameraEvent>` for shutter flash animation, toast warnings ("Thermal limit: stepping down to 4K30"), and error banners.
- **Concurrency:**
  - `Dispatchers.Main.immediate`: UI state & CameraX lifecycle binding.
  - `Dispatchers.IO`: Storage benchmark, `MediaStore` writes, JSON cache I/O.
  - `Dispatchers.Default`: Settings Engine evaluation, YUV/ML processing.
  - Dedicated single-thread `Executor`: CameraX `ImageCapture` / `ImageAnalysis` callbacks.

---

## 3. Device Profiler Design

The Device Profiler runs once on first launch (and re-runs automatically **only** if `Build.FINGERPRINT` or the camera ID count changes, or manually via Settings → "Re-Benchmark Device").

### Exact Capabilities Read Per Camera ID
Every lookup is API-gated (`Build.VERSION.SDK_INT`), null-safe, and cross-checked against `CameraCharacteristics.getKeys()`:

1. **Identity & Tier:** `LENS_FACING`, `INFO_SUPPORTED_HARDWARE_LEVEL`, `INFO_DEVICE_TYPE` (API 37), `REQUEST_AVAILABLE_CAPABILITIES` (`RAW`, `MANUAL_SENSOR`, `MANUAL_POST_PROCESSING`, `BURST_CAPTURE`, `YUV_REPROCESSING`, `LOGICAL_MULTI_CAMERA`, `DYNAMIC_RANGE_TEN_BIT`, `ULTRA_HIGH_RESOLUTION_SENSOR`, `REMOSAIC_REPROCESSING`, `STREAM_USE_CASE`, `SYSTEM_CAMERA`), `getPhysicalCameraIds()` (API 28).
2. **Optics & Geometry:** `SENSOR_INFO_PHYSICAL_SIZE`, `SENSOR_INFO_PIXEL_ARRAY_SIZE`, `SENSOR_INFO_ACTIVE_ARRAY_SIZE`, `SENSOR_ORIENTATION`, `LENS_INFO_AVAILABLE_FOCAL_LENGTHS`, `LENS_INFO_AVAILABLE_APERTURES`, `LENS_INFO_MINIMUM_FOCUS_DISTANCE`, `LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION`.
3. **Exposure, WB & Stabilization:** `SENSOR_INFO_SENSITIVITY_RANGE`, `SENSOR_MAX_ANALOG_SENSITIVITY`, `SENSOR_INFO_EXPOSURE_TIME_RANGE`, `CONTROL_AE_COMPENSATION_RANGE`, `CONTROL_AE_COMPENSATION_STEP`, `CONTROL_AE_AVAILABLE_MODES` (incl. `ON_LOW_LIGHT_BOOST_BRIGHTNESS_PRIORITY` on API 35), `CONTROL_AE_AVAILABLE_PRIORITY_MODES` (API 36), `COLOR_CORRECTION_AVAILABLE_MODES` (API 36), `CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES`, `STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES`.
4. **Streams & Formats:** `SCALER_STREAM_CONFIGURATION_MAP` (output sizes, `getOutputMinFrameDuration()`, `getOutputStallDuration()` for `JPEG`, `JPEG_R`, `HEIC`, `YUV_420_888`, `RAW10`, `RAW12`, `RAW_SENSOR`), `CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES`, `CONTROL_ZOOM_RATIO_RANGE` (API 30), `REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES` (API 33), `TONEMAP_AVAILABLE_TONE_MAP_MODES`, `NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES`, `EDGE_AVAILABLE_EDGE_MODES`, `FLASH_INFO_AVAILABLE`.
5. **Extensions & OS Priors:** `ExtensionsManager.isExtensionAvailable()` for `AUTO`, `NIGHT`, `HDR`, `BOKEH`, `FACE_RETOUCH`; `DevicePerformance.mediaPerformanceClass`; `ActivityManager.getMemoryInfo()` (`totalMem`, `availMem`, `isLowRamDevice`); `ApplicationExitInfo` check for `"MemoryLimiter:AnonSwap"` (API 37+).

### First-Launch Benchmark Suite (< 2.5 Seconds Total)

| # | Probe | Target Time | MVP or v2 | What It Measures |
| :--- | :--- | :--- | :--- | :--- |
| 1 | **OS & CameraCharacteristics Audit** | ~150 ms | **MVP** | Enumerates logical + physical IDs, Extensions availability, RAM, MPC. |
| 2 | **Sequential Storage Write Probe** | ~500 ms | **MVP** | Writes 32 MiB unbuffered file via `FileChannel.force(true)` in `cacheDir` and deletes it; records `storageWriteMBps`. |
| 3 | **ISP & RAW Burst Probe** | ~400 ms | **v2** | Silent 5-frame `RAW10`/`RAW12` burst to measure real FPS vs. advertised stall duration. |
| 4 | **Vulkan GPU Compute Probe** | ~300 ms | **v2** | 1 warm-up + 5 timed SPIR-V dispatches (unpack + 3×3 demosaic + 5×5 bilateral on 2048×1536) timed across `vkWaitForFences()`. Sets `useVulkanCompute = false` on failure. |
| 5 | **CPU NEON & LiteRT Delegate Race** | ~650 ms | **v2** | Multi-threaded NEON tile-align/FFT (`cpuMsPerMegapixel`) + LiteRT 2.5 race (NPU w/ `reject_partial_compilation` vs. GPU vs. CPU). |

### `DeviceProfile` JSON Schema (v1)

```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "title": "DeviceProfile",
  "type": "object",
  "required": ["schemaVersion", "buildFingerprint", "deviceTier", "system", "benchmarks", "cameras"],
  "properties": {
    "schemaVersion": { "type": "integer", "const": 1 },
    "buildFingerprint": { "type": "string" },
    "profiledAtEpochMs": { "type": "integer" },
    "deviceTier": { "type": "integer", "minimum": 0, "maximum": 3 },
    "system": {
      "type": "object",
      "properties": {
        "apiLevel": { "type": "integer" },
        "mediaPerformanceClass": { "type": "integer" },
        "totalRamMb": { "type": "integer" },
        "isLowRamDevice": { "type": "boolean" },
        "hadMemoryLimiterKill": { "type": "boolean" }
      }
    },
    "benchmarks": {
      "type": "object",
      "properties": {
        "storageWriteMBps": { "type": "number" },
        "useVulkanCompute": { "type": "boolean" },
        "gpuMsPerMegapixel": { "type": ["number", "null"] },
        "cpuMsPerMegapixel": { "type": ["number", "null"] },
        "bestMlDelegate": { "enum": ["NONE", "CPU", "GPU", "NPU"] }
      }
    },
    "cameras": {
      "type": "array",
      "items": {
        "type": "object",
        "required": ["id", "facing", "hardwareLevel", "focalLength35mmEq"],
        "properties": {
          "id": { "type": "string" },
          "isLogical": { "type": "boolean" },
          "physicalIds": { "type": "array", "items": { "type": "string" } },
          "facing": { "enum": ["BACK", "FRONT", "EXTERNAL"] },
          "hardwareLevel": { "enum": ["LEGACY", "LIMITED", "FULL", "LEVEL_3", "EXTERNAL"] },
          "focalLength35mmEq": { "type": "number" },
          "lensLabel": { "enum": ["UW", "WIDE", "TELE", "MACRO", "FRONT"] },
          "supportsManualSensor": { "type": "boolean" },
          "supportsRaw": { "type": "boolean" },
          "preferredRawFormat": { "enum": ["NONE", "RAW10", "RAW12", "RAW_SENSOR"] },
          "rawStallDurationMs": { "type": "integer" },
          "supportsUltraHdr": { "type": "boolean" },
          "supportsTenBitHlg": { "type": "boolean" },
          "supportsOis": { "type": "boolean" },
          "supportsPreviewStab": { "type": "boolean" },
          "supportsHardwareLlb": { "type": "boolean" },
          "isoRange": { "type": "array", "items": { "type": "integer" }, "minItems": 2, "maxItems": 2 },
          "maxAnalogIso": { "type": "integer" },
          "exposureRangeNs": { "type": "array", "items": { "type": "integer" }, "minItems": 2, "maxItems": 2 },
          "minFocusDistanceDiopters": { "type": "number" },
          "zoomRatioRange": { "type": "array", "items": { "type": "number" }, "minItems": 2, "maxItems": 2 },
          "maxJpegResolution": { "type": "string" },
          "maxVideoResolution": { "type": "string" },
          "supportedVideoFps": { "type": "array", "items": { "type": "integer" } },
          "extensions": { "type": "array", "items": { "enum": ["AUTO", "NIGHT", "HDR", "BOKEH", "FACE_RETOUCH"] } },
          "appliedQuirks": { "type": "array", "items": { "type": "string" } }
        }
      }
    }
  }
}
```

### Caching Strategy
- Stored as serialized JSON (`kotlinx.serialization`) in `context.filesDir/omnicam_device_profile.json` via atomic write (`write temp → fsync → rename`).
- **Invalidation Triggers:**
  1. `cached.buildFingerprint != Build.FINGERPRINT` (OS/OTA update detected).
  2. `cached.schemaVersion != CURRENT_SCHEMA_VERSION` (app update).
  3. `cached.cameras.size != currentCameraIdList.size` (e.g., USB camera or OEM config change).
  4. User taps **"Re-Benchmark Device"** in Settings.

---

## 4. Settings Engine

The Settings Engine is a deterministic, pure-Kotlin decision module that maps `DeviceProfile` + `SceneContext` + `ThermalState` + `MemoryState` into an executable `CapturePlan`.

### Device Tier Assignment Rules
- **Tier 0 (Entry / Legacy):** `LEGACY` HAL **OR** `totalRamMb <= 4096` (`isLowRamDevice`) **OR** `storageWriteMBps < 150`
- **Tier 1 (Budget):** `LIMITED` (or `FULL` without RAW), 4–6 GB RAM, `storageWriteMBps` 150–300 MB/s
- **Tier 2 (Mid-Range):** `FULL`/`LEVEL_3` + RAW, 6–8 GB RAM, `storageWriteMBps > 250` MB/s, Vulkan `< 15 ms/MP` (v2)
- **Tier 3 (Flagship):** `LEVEL_3` + RAW (or `MPC >= 34`), ≥8–12 GB RAM, `storageWriteMBps > 800` MB/s, Vulkan `< 6 ms/MP` (v2)

### Rule-Based Decision Matrix (Photo & Video)

| Tier | Light Level / Scene | Resolution | HDR Mode | Noise Reduction (NR) | Frame Count | Video FPS / Res | Video Codec & Bitrate |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **Tier 0** | Daylight / Normal | Max 4:3 (≤12 MP) | Off (HAL Auto) | HAL Default | 1 | 1080p @ 30 fps | H.264, 16 Mbps |
| **Tier 0** | Low Light (<10 lux) | Max 4:3 (≤12 MP) | Off | HAL High Quality | 1 (or 3-frame YUV if `availMem > 800 MB`) | 1080p @ 30 fps | H.264, 16 Mbps |
| **Tier 1** | Daylight / Backlit | Max 4:3 (≤12 MP) | OEM `HDR` Ext (if avail) | HAL Fast | 1 (OEM Ext) | 1080p60 or 4K30 | HEVC, 25–45 Mbps |
| **Tier 1** | Low Light (<10 lux) | Max 4:3 (≤12 MP) | OEM `NIGHT` Ext | OEM Ext or 4f YUV | 1 (Ext) / 4 (YUV) | 1080p @ 30 fps | HEVC, 20 Mbps |
| **Tier 2** | Daylight / Backlit | Native Binned (12–12.5 MP) | Ultra HDR (`JPEG_R`) or v2 Vulkan HDR+ | Minimal HAL / v2 Temporal | 1 (MVP) / 6–8 RAW10 (v2) | 4K30/60 + Prev Stab | HEVC 10-bit HLG (if FeatureGroup), 50–70 Mbps |
| **Tier 2** | Low Light (<5 lux) | Native Binned | OEM `NIGHT` (MVP) / v2 Night Sight | v2 Motion-Metered | 1 (MVP) / ≤10 RAW10 (v2) | 4K30 + HW LLB (API 35+) | HEVC, 45 Mbps |
| **Tier 3** | Daylight / Backlit | Native Binned (12–12.5 MP) | Ultra HDR (`JPEG_R`) + v2 Vulkan HDR+ | v2 Frequency-Domain | 1 (MVP) / 8–12 RAW10/12 (v2) | 4K60 HLG10 + Stab | HEVC 10-bit, 80–100 Mbps |
| **Tier 3** | Low Light (<2 lux) | Native Binned | v2 Night Sight (or OEM `NIGHT`) | v2 Motion-Metered (cap ISO ≤ `maxAnalogIso`) | 1 (MVP) / ≤15 RAW10/12 (v2) | 4K30 + HW LLB | HEVC 10-bit, 60 Mbps |

### Decision Engine Pseudocode

```kotlin
fun computeCapturePlan(
    profile: DeviceProfile,
    camera: CameraSensorProfile,
    scene: SceneContext,      // lux, isBacklit, hasFaces, motionLevel
    thermal: ThermalState,    // headroom (0.0..1.5), status
    memory: MemoryState,      // availMemMb, isOverBudget
    mode: CaptureMode         // AUTO_PHOTO, PRO_PHOTO, VIDEO
): CapturePlan {
    // 1. Apply Thermal & Memory Downgrades First (Safety-First)
    var effectiveTier = profile.deviceTier
    if (thermal.headroom > 1.0f || memory.isOverBudget) effectiveTier = 0
    else if (thermal.headroom > 0.95f) effectiveTier = minOf(effectiveTier, 1)

    if (mode == CaptureMode.VIDEO) {
        return computeVideoPlan(effectiveTier, camera, profile.benchmarks.storageWriteMBps, thermal)
    }

    // 2. Photo Pipeline Selection
    val useExtension = when {
        effectiveTier <= 1 && scene.lux < 10f && "NIGHT" in camera.extensions -> ExtensionMode.NIGHT
        effectiveTier <= 1 && scene.isBacklit && "HDR" in camera.extensions -> ExtensionMode.HDR
        scene.hasFaces && scene.isPortraitRequested && "BOKEH" in camera.extensions -> ExtensionMode.BOKEH
        else -> ExtensionMode.NONE
    }

    val useVulkanRawBurst = (effectiveTier >= 2) &&
        camera.supportsRaw &&
        profile.benchmarks.useVulkanCompute &&
        useExtension == ExtensionMode.NONE &&
        mode != CaptureMode.PRO_SINGLE_SHOT

    val frameCount = when {
        !useVulkanRawBurst -> 1
        thermal.headroom > 0.85f -> 5
        scene.lux < 5f -> if (effectiveTier == 3) 12 else 8
        else -> if (effectiveTier == 3) 8 else 6
    }

    val outputFormat = when {
        mode == CaptureMode.PRO_PHOTO && camera.supportsRaw -> OutputFormat.RAW_PLUS_JPEG
        camera.supportsUltraHdr && effectiveTier >= 2 -> OutputFormat.JPEG_ULTRA_HDR
        else -> OutputFormat.JPEG
    }

    return CapturePlan(
        engine = if (useVulkanRawBurst) Engine.DIRECT_CAMERA2_VULKAN else Engine.CAMERAX,
        extensionMode = useExtension,
        resolution = camera.maxJpegResolution,
        outputFormat = outputFormat,
        burstFrameCount = frameCount,
        capIsoAtAnalogMax = (scene.lux < 5f && useVulkanRawBurst),
        disableImageAnalysis = (useExtension != ExtensionMode.NONE) // Mandatory CameraX rule
    )
}
```

### Where On-Device ML Improves on the Rules (v2+)
- **Scene Classification (`MobileNetV3-Small INT8`, 2–5 Hz):** Pure lux/AE rules cannot distinguish a *backlit portrait* from a *bright snow landscape* or *document/text*. ML adds semantic tags (`BACKLIT`, `TEXT`, `SKY`, `MACRO`, `FOOD`) to trigger HDR, disable heavy sharpening on faces, or prompt Macro lens switching.
- **Portrait Matting (`SelfieSegmenter` 244 KB FP16 + `MODNet`):** Provides universal portrait bokeh on devices lacking OEM `ExtensionMode.BOKEH`.
- **Constraint:** Whenever an OEM Extension is active, `ImageAnalysis` is suspended per platform rules, so ML automatically pauses.

---

## 5. Image Pipeline

OmniCam uses a **tiered fallback pipeline** so every device produces a clean, uncorrupted image without OOM crashes.

```text
                       ┌──────────────────────┐
                       │   Capture Trigger    │
                       └──────────┬───────────┘
                                  │
         ┌────────────────────────┼────────────────────────┐
         ▼                        ▼                        ▼
┌─────────────────┐      ┌─────────────────┐      ┌─────────────────┐
│ Tier 0 / LEGACY │      │ Tier 1 / LIMITED│      │ Tier 2-3 (v2)   │
│ (CameraX Only)  │      │ (CameraX + Ext) │      │ (Direct Camera2 │
│                 │      │                 │      │  + Vulkan RAW)  │
└────────┬────────┘      └────────┬────────┘      └────────┬────────┘
         │                        │                        │
         ▼                        ▼                        ▼
  Single-Shot JPEG         OEM Extension            ZSL RAW10/RAW12
  (HAL ISP)                (NIGHT/HDR/AUTO)         Online Streaming
         │                 OR Single JPEG           (1. Lock Base Frame
         │                        │                  2. Tile Align
         │                        │                  3. Fourier Merge
         │                        │                  4. Image.close())
         │                        │                        │
         │                        │                        ▼
         │                        │                 Vulkan Software ISP
         │                        │                 (Linearize → RCD →
         │                        │                  WB/Matrix → Sigmoid
         │                        │                  + Exposure Fusion)
         │                        │                        │
         └────────────────────────┼────────────────────────┘
                                  ▼
                       ┌──────────────────────┐
                       │   Encode & Save      │
                       │ JPEG / JPEG_R (Ultra │
                       │ HDR) / HEIF / DNG    │
                       │ → MediaStore + EXIF  │
                       └──────────────────────┘
```

### Key Pipeline Guarantees
1. **Online Streaming Accumulation (v2):** Never batch-buffer unpacked 16-bit RAW frames. Always prefer packed `RAW10`/`RAW12` (saves 37.5% RAM), unpack inline inside the Vulkan compute shader, accumulate into a single running buffer, and immediately call `Image.close()`. Peak working memory for 12.5 MP stays **~173 MiB** regardless of burst length, preventing Android 17 `MemoryLimiter:AnonSwap` kills.
2. **Stall-Duration Interleaving:** If `getOutputStallDuration(RAW) > 0 ms`, interleave `(RAW + Preview), Preview, Preview...` so the viewfinder never freezes.
3. **Output Encoding:**
   - **JPEG:** OS `ImageCapture` (MVP) or `libjpeg-turbo` (v2).
   - **Ultra HDR (`JPEG_R`):** CameraX `OUTPUT_FORMAT_JPEG_R` (MVP) or `google/libultrahdr` (v2).
   - **HEIF:** Enabled only if `SCALER_STREAM_CONFIGURATION_MAP` advertises `HEIC` and not excluded by quirks.
   - **DNG:** CameraX `OUTPUT_FORMAT_RAW` / `DngCreator` (MVP) or custom lightweight TIFF-EP writer for merged linear DNGs (v2; zero LibRaw/RawSpeed).

---

## 6. UI/UX Specification

Built 100% in **Jetpack Compose** using `CameraXViewfinder` (with built-in pinch-to-zoom, tap-to-focus, and screen flash). Supports Android 17 mandatory resizability and foldables.

### Navigation Graph
```text
[First Launch?] ──Yes──▶ ScanningScreen ──Done──▶ CameraScreen (Auto)
      │                                                 │
      No ───────────────────────────────────────────────┘
                                                        ├──▶ Mode Toggle: Auto ↔ Pro ↔ Video
                                                        ├──▶ SettingsScreen
                                                        │       └──▶ DiagnosticsScreen
                                                        └──▶ System Gallery (via Intent)
```

### Screen-by-Screen Mockup Specification

#### 1. `ScanningScreen` (First-Launch Onboarding)
- **Layout:** Full-screen dark charcoal (`#121212`) centered column.
- **Top:** OmniCam vector logo + title `"Scanning your camera…"`
- **Middle:** Circular animated progress ring with live step label:
  - Step 1: `"Reading sensor capabilities…"`
  - Step 2: `"Testing storage speed…"`
  - Step 3: `"Building your optimal profile…"`
- **Bottom:** Once complete (<2.5 s), shows a compact summary card: `"Ready! Detected: Tier 2 (Mid-Range) • 3 Lenses • Ultra HDR"` and a primary pill button `"Start Shooting"` (auto-advances after 1.5 s or on tap).

#### 2. `CameraScreen — Auto Mode` (Default: One Tap, Zero Settings)
- **Background:** Edge-to-edge `CameraXViewfinder` (4:3 for photo, 16:9 for video).
- **Top Bar (Translucent overlay, 48dp height):**
  - Left: Flash cycle icon (`Auto / On / Off`).
  - Center: Active auto-status pill (e.g., `AUTO • HDR` or `NIGHT` — read-only, non-intrusive).
  - Right: Settings gear icon.
- **Above Bottom Controls:**
  - Floating lens switcher pills (`0.6x` | `1x` | `3x`) — dynamically populated **only** with verified lenses from `DeviceProfile`.
- **Bottom Control Deck (Black scrim, 140dp height):**
  - Mode strip: `VIDEO` | **`PHOTO`** | `PRO` (hide `PRO` tab if `LEGACY` sensor).
  - Main row:
    - Left: 48dp circular thumbnail of last captured photo (opens system gallery).
    - Center: 72dp white circular shutter button (animates to red square in Video mode).
    - Right: 48dp camera flip button (Back ↔ Front).

#### 3. `CameraScreen — Pro Mode` (Only on `FULL`/`LEVEL_3` or `MANUAL_SENSOR`)
- Same viewfinder and bottom deck as Auto Mode, plus:
- **Horizontal Parameter Bar** directly above the lens pills:
  - 5 selectable chips: `ISO` | `S` (Shutter) | `EV` | `MF` (Focus) | `WB` (White Balance) + `RAW` toggle pill.
  - Tapping a chip opens a **horizontal tick-mark dial slider** directly above the chips, with an `AUTO` reset button on the left.
  - Any parameter unsupported by the active sensor (e.g., `MF` on a fixed-focus lens) is omitted cleanly.

#### 4. `SettingsScreen`
- Clean Material 3 grouped list:
  - **Capture:** Format (`JPEG` / `Ultra HDR` / `HEIF`), Grid Overlay (`Off` / `3x3`), Shutter Sound, Save Location (GPS toggle).
  - **Hardware & Diagnostics:** View `"Camera Hardware Report"` (opens `DiagnosticsScreen`), `"Re-Benchmark Device"` button.
  - **About:** App version, Apache-2.0 License, Build Flavor (`FOSS` / `Play`).

#### 5. `DiagnosticsScreen` (Hardware Inspector)
- Read-only transparency screen showing the exact `DeviceProfile`:
  - Assigned Tier badge (`Tier 0–3`), RAM, MPC, Storage Write MB/s.
  - Expandable card per camera ID (Hardware Level, Focal Length, RAW support, Extensions).
  - **Honest "Why is a feature unavailable?" section:** Explicitly explains OEM blocks (e.g., *"Telephoto lens hidden by OEM firmware — cannot be accessed without root"*).
  - `"Export JSON"` button (shares `DeviceProfile` via Android ShareSheet for bug reports).

---

## 7. Error Handling & Device-Quirks Database

### Multi-Layer Error Handling Strategy
1. **CameraX Built-in Quirk Layer:** Inherit CameraX 1.7's 150-device quirk database automatically (`JpegHalCorruptImageQuirk`, `LargeJpegImageQuirk`, `TorchIsClosedAfterImageCapturingQuirk`, `ExcludedSupportedSizesQuirk`, etc.).
2. **Session Fallback Ladder:** If a `SessionConfig` or `FeatureGroup` fails with `IllegalArgumentException` or `CameraAccessException`, catch it, log the failure, and retry with a simpler fallback (`FeatureGroup` → Standard `Preview + ImageCapture` → 1080p safe mode).
3. **Crash-Sentinel Guard:** Before running any risky operation (e.g., probing hidden camera IDs in v2 or initializing Vulkan compute), write a sentinel key (`pending_probe = "vulkan_init"`) to SharedPreferences synchronously (`commit()`). Clear it on success. On next app launch, if the sentinel is still set, permanently blacklist that feature for the current `Build.FINGERPRINT`.
4. **Watchdog Timer:** Every capture request has a 10-second coroutine `withTimeout`. If the HAL hangs without firing `onImageSaved` or `onError`, reset the camera session and notify the user.

### Offline Device-Quirks Database Format (`assets/device_quirks.json`)
Shipped inside the APK (zero internet required) and matched against `Build.MANUFACTURER`, `Build.MODEL`, `Build.DEVICE`, and `Build.VERSION.SDK_INT`:

```json
{
  "version": 1,
  "quirks": [
    {
      "id": "SAMSUNG_A52S_BROKEN_EXTENSIONS",
      "match": {
        "manufacturer": "samsung",
        "models": ["SM-A528B", "SM-A528N"],
        "minApi": 30,
        "maxApi": 37
      },
      "actions": {
        "disableExtensions": ["HDR", "BOKEH"],
        "forceCameraXOnly": true
      },
      "reason": "Native HAL crash in OEM HDR/Bokeh vendor library."
    },
    {
      "id": "VIVO_LARGE_ZERO_PADDED_JPEG",
      "match": {
        "manufacturer": "vivo",
        "models": ["V2244A", "V2245A"]
      },
      "actions": {
        "stripTrailingJpegZeroBytes": true
      },
      "reason": "HAL outputs 37 MB zero-padded JPEG buffers."
    },
    {
      "id": "SAMSUNG_S25U_TELE_RAW_STRIPE_GUARD",
      "match": {
        "manufacturer": "samsung",
        "models": ["SM-S938B", "SM-S938U"],
        "cameraFacing": "BACK",
        "lensLabel": "TELE"
      },
      "actions": {
        "warnOnRawCapture": true
      },
      "reason": "Unit/firmware-dependent purple-stripe RAW artifact reported on 3x/5x tele."
    }
  ]
}
```

---

## 8. Testing Strategy

### 1. Unit Tests (JVM — Fast, Free, Run on Every Commit)
- **`:settings-engine`:** 100% branch coverage using mocked `DeviceProfile` JSON fixtures (e.g., `fixture_moto_g04_legacy.json`, `fixture_galaxy_a52s_limited.json`, `fixture_pixel_10_pro_level3.json`). Verify that `LEGACY` never outputs `RAW` or `PRO` mode, and `thermal.headroom > 1.0` always forces Tier 0 fallback.
- **`:device-profiler`:** Test JSON serialization/deserialization, cache invalidation on `Build.FINGERPRINT` change, and quirk matching logic.
- **`:ui`:** ViewModel state-transition tests using `kotlinx-coroutines-test` and `Turbine`.

### 2. Instrumentation & Real-Device Test Matrix (Free Tools)
Use **Firebase Test Lab (Spark Plan — Free Tier: 5 physical device tests/day + 10 virtual tests/day)** combined with local physical devices and GitHub Actions CI.

| Matrix Tier | Representative Device(s) | HAL Level | OS / RAM | What to Verify |
| :--- | :--- | :--- | :--- | :--- |
| **Tier 0 (Cheap/Legacy)** | Budget Android Go / Moto G / Samsung A0x | `LEGACY` / `LIMITED` | API 26–31, 2–4 GB | Zero crashes, Pro tab hidden, 1080p30 video saves cleanly, no OOM. |
| **Tier 1 (Mid-Budget)** | Samsung Galaxy A-series / Redmi Note | `LIMITED` | API 33–34, 4–6 GB | Extensions fallback, quirk matching, storage write probe accuracy. |
| **Tier 2/3 (Flagship)** | Pixel 8/9/10 or Galaxy S23–S25 | `LEVEL_3` | API 35–37, 8–12 GB | Ultra HDR (`JPEG_R`), Pro manual sliders, 4K60 HLG10 Feature Groups, fold/resize. |

### 3. Automated Smoke Test (Espresso / Compose UI Test)
1. Fresh install → verify `ScanningScreen` completes in < 5 s and writes `omnicam_device_profile.json`.
2. Capture 3 consecutive Auto photos → verify 3 valid non-zero JPEGs in `MediaStore`.
3. Record 3-second video → verify valid MP4 with audio/video tracks.
4. Rotate device & background/foreground app → verify viewfinder recovers cleanly without black screen.

---

## 9. Milestone Plan (12 Independently Testable Milestones)

| # | Milestone | Scope | Independent Verification Test |
| :--- | :--- | :--- | :--- |
| **M1** | Project Skeleton & Flavors | Multi-module Gradle setup, Hilt, `foss`/`play` flavors, Compose theme. | `./gradlew assembleFossDebug` builds cleanly; app launches to placeholder screen. |
| **M2** | CameraCharacteristics Profiler | `:device-profiler` reads all safe Camera2 keys + RAM + MPC + Extensions. | Unit tests pass; logcat prints complete JSON on a real phone. |
| **M3** | Storage Benchmark & JSON Cache | 32 MiB `FileChannel` write probe + atomic JSON cache + fingerprint invalidation. | First run benchmarks & caches; second run loads in < 20 ms. |
| **M4** | Quirks DB & Settings Engine | `device_quirks.json` loader + pure-Kotlin `SettingsEngine` rule matrix. | 100% JVM unit test pass across Tier 0–3 fixtures. |
| **M5** | First-Launch Scanning UI & Diagnostics | `ScanningScreen` onboarding + `DiagnosticsScreen` hardware report + JSON export. | Fresh install shows scan animation → lands on report showing real phone specs. |
| **M6** | CameraX 1.7 Viewfinder & Auto Photo | `CameraXViewfinder`, tap-to-focus, pinch-to-zoom, Auto JPEG capture, `:storage` MediaStore save. | Tap shutter → JPEG appears in system Gallery with valid EXIF. |
| **M7** | Multi-Lens Switcher & Flash | Physical/logical lens pills (`0.6x`/`1x`/`3x`), Front/Back flip, Flash cycle. | Switching lenses updates focal length cleanly without freezing viewfinder. |
| **M8** | CameraX Extensions & Ultra HDR | `ExtensionSessionConfig` (`NIGHT`, `HDR`, `BOKEH`) + `JPEG_R` Ultra HDR on supported devices. | Night Extension captures cleanly; `ImageAnalysis` auto-suspends while active. |
| **M9** | Video Recording & Feature Groups | CameraX `Recorder` (H.264/HEVC), 1080p/4K, Preview Stabilization, HLG10 via Feature Groups. | 10-second video records, saves to Gallery, and plays back with A/V sync. |
| **M10** | Pro Mode (`Camera2Interop V2`) | Manual ISO, Shutter, Focus, WB sliders + single-shot RAW/DNG; auto-hidden on `LEGACY`. | Adjusting ISO/Shutter visibly changes exposure in viewfinder; DNG opens in RawTherapee. |
| **M11** | Thermal/Memory Governor & Error Recovery | ADPF `getThermalHeadroom()` (10 s poll), Android 17 `MemoryLimiter` check, 10 s capture watchdog. | Simulated thermal headroom `> 0.95` triggers UI toast and steps down settings. |
| **M12** | Hardening, F-Droid Audit & Release | Firebase Test Lab smoke tests on Tier 0–3, verify zero GMS/INTERNET in `foss` flavor, release APK. | `foss` APK passes F-Droid `fdroidserver` lint and Firebase Test Lab smoke suite. |

*(v2.0 begins at M13: Direct Camera2 ZSL RAW10 ring buffer + Vulkan Compute HDR+ shaders + LiteRT 2.5 Scene Classifier.)*

---

## 10. Folder Structure & Gradle Dependencies

### Project Folder Structure

```text
OmniCam/
├── app/
│   ├── build.gradle.kts              # foss & play productFlavors, Hilt, 16KB NDK config (v2)
│   └── src/
│       ├── main/kotlin/org/omnicam/app/OmniCamApp.kt
│       ├── foss/kotlin/org/omnicam/app/FlavorModule.kt   # No-op LLB / OSS only
│       └── play/kotlin/org/omnicam/app/FlavorModule.kt   # Optional Play Services LLB
├── camera-core/
│   └── src/main/kotlin/org/omnicam/camera/
│       ├── CameraXController.kt
│       ├── ProControlsInterop.kt
│       └── CaptureWatchdog.kt
├── device-profiler/
│   └── src/main/
│       ├── assets/device_quirks.json
│       └── kotlin/org/omnicam/profiler/
│           ├── DeviceCapabilityProfiler.kt
│           ├── StorageBenchmark.kt
│           ├── QuirksDatabase.kt
│           └── model/DeviceProfile.kt
├── settings-engine/
│   └── src/main/kotlin/org/omnicam/settings/
│       ├── SettingsEngine.kt
│       ├── ThermalGovernor.kt
│       └── model/CapturePlan.kt
├── processing-pipeline/
│   └── src/main/kotlin/org/omnicam/processing/
│       └── PostCaptureProcessor.kt   # MVP passthrough; v2 adds src/main/cpp/ (Vulkan/NEON)
├── ml/
│   └── src/main/kotlin/org/omnicam/ml/
│       └── SceneClassifier.kt        # MVP interface + NoOp; v2 adds LiteRT 2.5
├── storage/
│   └── src/main/kotlin/org/omnicam/storage/
│       └── MediaStoreWriter.kt
├── ui/
│   └── src/main/kotlin/org/omnicam/ui/
│       ├── scanning/ScanningScreen.kt
│       ├── camera/CameraScreen.kt
│       ├── camera/ProControlsBar.kt
│       ├── settings/SettingsScreen.kt
│       └── diagnostics/DiagnosticsScreen.kt
├── gradle/libs.versions.toml
└── settings.gradle.kts
```

### Gradle Dependencies (`gradle/libs.versions.toml` — 100% Free & Open-Source in `foss`)

```toml
[versions]
agp = "9.2.0"
kotlin = "2.1.20"
camerax = "1.7.0"
composeBom = "2026.10.00"
hilt = "2.55"
coroutines = "1.10.1"
serialization = "1.8.0"
corePerformance = "1.0.0"
exifinterface = "1.4.0"

[libraries]
# CameraX 1.7.0 (Apache-2.0)
androidx-camera-core = { module = "androidx.camera:camera-core", version.ref = "camerax" }
androidx-camera-camera2 = { module = "androidx.camera:camera-camera2", version.ref = "camerax" }
androidx-camera-lifecycle = { module = "androidx.camera:camera-lifecycle", version.ref = "camerax" }
androidx-camera-video = { module = "androidx.camera:camera-video", version.ref = "camerax" }
androidx-camera-extensions = { module = "androidx.camera:camera-extensions", version.ref = "camerax" }
androidx-camera-compose = { module = "androidx.camera:camera-compose", version.ref = "camerax" }

# UI & Compose (Apache-2.0)
androidx-compose-bom = { module = "androidx.compose:compose-bom", version.ref = "composeBom" }
androidx-compose-ui = { module = "androidx.compose.ui:ui" }
androidx-compose-material3 = { module = "androidx.compose.material3:material3" }
androidx-navigation-compose = { module = "androidx.navigation:navigation-compose", version = "2.9.0" }
androidx-lifecycle-runtime-compose = { module = "androidx.lifecycle:lifecycle-runtime-compose", version = "2.10.0" }

# Architecture, DI & Async (Apache-2.0)
hilt-android = { module = "com.google.dagger:hilt-android", version.ref = "hilt" }
hilt-compiler = { module = "com.google.dagger:hilt-compiler", version.ref = "hilt" }
kotlinx-coroutines-android = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-android", version.ref = "coroutines" }
kotlinx-serialization-json = { module = "org.jetbrains.kotlinx:kotlinx-serialization-json", version.ref = "serialization" }

# Hardware Telemetry & Media (Apache-2.0)
androidx-core-performance = { module = "androidx.core:core-performance", version.ref = "corePerformance" }
androidx-exifinterface = { module = "androidx.exifinterface:exifinterface", version.ref = "exifinterface" }

# Testing (Free / OSS)
junit = { module = "junit:junit", version = "4.13.2" }
kotlinx-coroutines-test = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-test", version.ref = "coroutines" }
turbine = { module = "app.cash.turbine:turbine", version = "1.2.0" }
androidx-compose-ui-test = { module = "androidx.compose.ui:ui-test-junit4" }

# Optional Play-Flavor-Only (NEVER included in foss flavor)
# play-services-cameralowlight = { module = "com.google.android.gms:play-services-cameralowlight", version = "..." }
```