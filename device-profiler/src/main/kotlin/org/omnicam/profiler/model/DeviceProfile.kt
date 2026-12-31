package org.omnicam.profiler.model

import kotlinx.serialization.Serializable

/**
 * Serializable device profile model — fields mirror the `DeviceProfile` JSON
 * schema (v1) in DESIGN.md section 3 exactly, so the logcat JSON, the M3
 * on-disk cache and the M5 diagnostics export all share one definition.
 *
 * Enum entry names are part of the persisted schema; do not rename them
 * without bumping [DeviceProfile.CURRENT_SCHEMA_VERSION].
 */
@Serializable
enum class LensFacing {
    BACK,
    FRONT,
    EXTERNAL,
}

@Serializable
enum class HardwareLevel {
    LEGACY,
    LIMITED,
    FULL,
    LEVEL_3,
    EXTERNAL,
}

@Serializable
enum class LensLabel {
    UW,
    WIDE,
    TELE,
    MACRO,
    FRONT,
}

@Serializable
enum class RawFormat {
    NONE,
    RAW10,
    RAW12,
    RAW_SENSOR,
}

@Serializable
enum class OemExtension {
    AUTO,
    NIGHT,
    HDR,
    BOKEH,
    FACE_RETOUCH,
}

@Serializable
enum class MlDelegate {
    NONE,
    CPU,
    GPU,
    NPU,
}

@Serializable
data class SystemInfo(
    val apiLevel: Int,
    val mediaPerformanceClass: Int,
    val totalRamMb: Int,
    val isLowRamDevice: Boolean,
    /** True when a past process exit was caused by Android's MemoryLimiter (DESIGN.md §3 item 5). */
    val hadMemoryLimiterKill: Boolean = false,
)

@Serializable
data class BenchmarkResults(
    /**
     * Sequential storage write speed in MB/s. Measured by the M3 storage probe;
     * `0.0` means "not measured yet" (M2 audits hardware only).
     */
    val storageWriteMBps: Double = 0.0,
    val useVulkanCompute: Boolean = false,
    val gpuMsPerMegapixel: Double? = null,
    val cpuMsPerMegapixel: Double? = null,
    val bestMlDelegate: MlDelegate = MlDelegate.NONE,
)

@Serializable
data class CameraSensorProfile(
    val id: String,
    /** True when this ID fronts multiple physical sensors (multi-camera logical device). */
    val isLogical: Boolean = false,
    val physicalIds: List<String> = emptyList(),
    val facing: LensFacing,
    val hardwareLevel: HardwareLevel,
    /** 35 mm-equivalent focal length; `0.0` when the HAL reports no focal length. */
    val focalLength35mmEq: Double,
    val lensLabel: LensLabel,
    val supportsManualSensor: Boolean = false,
    val supportsRaw: Boolean = false,
    val preferredRawFormat: RawFormat = RawFormat.NONE,
    /** HAL stall duration for the preferred RAW format; `0` when unknown or not applicable. */
    val rawStallDurationMs: Int = 0,
    val supportsUltraHdr: Boolean = false,
    val supportsTenBitHlg: Boolean = false,
    val supportsOis: Boolean = false,
    val supportsPreviewStab: Boolean = false,
    /** Hardware Low Light Boost AE mode (`CONTROL_AE_MODE_ON_LOW_LIGHT_BOOST_BRIGHTNESS_PRIORITY`). */
    val supportsHardwareLlb: Boolean = false,
    /** `[minIso, maxIso]`; `[0, 0]` when the HAL reports no sensitivity range. */
    val isoRange: List<Int> = listOf(0, 0),
    val maxAnalogIso: Int = 0,
    /** `[minNs, maxNs]` exposure time range; `[0, 0]` when unreported. */
    val exposureRangeNs: List<Long> = listOf(0L, 0L),
    /** Minimum focus distance in diopters; `0.0` for fixed-focus lenses. */
    val minFocusDistanceDiopters: Double = 0.0,
    /** `[minZoom, maxZoom]`; `[1.0, 1.0]` when the HAL reports no zoom range. */
    val zoomRatioRange: List<Double> = listOf(1.0, 1.0),
    /** Largest advertised JPEG output size as `"WxH"`, or null when no JPEG sizes exist. */
    val maxJpegResolution: String? = null,
    /**
     * Largest advertised video encoder size as `"WxH"` (MediaRecorder /
     * EncoderProfiles / CamcorderProfile), falling back to the largest
     * YUV_420_888 size only when no encoder size exists. Used as the
     * video ceiling for settings-engine planning.
     */
    val maxVideoResolution: String? = null,
    val supportedVideoFps: List<Int> = emptyList(),
    val extensions: List<OemExtension> = emptyList(),
    /** Quirk IDs applied by the M4 quirks database; empty until M4. */
    val appliedQuirks: List<String> = emptyList(),
)

@Serializable
data class DeviceProfile(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val buildFingerprint: String,
    val profiledAtEpochMs: Long,
    /** 0 (Entry) … 3 (Flagship), see DESIGN.md section 4 tier rules. */
    val deviceTier: Int,
    val system: SystemInfo,
    val benchmarks: BenchmarkResults = BenchmarkResults(),
    val cameras: List<CameraSensorProfile> = emptyList(),
) {
    init {
        require(deviceTier in 0..3) { "deviceTier must be 0..3, was $deviceTier" }
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}
