package org.omnicam.settings.model

/** Capture mode requested by the user (DESIGN.md section 4 pseudocode). */
enum class CaptureMode {
    AUTO_PHOTO,
    PRO_PHOTO,
    VIDEO,
}

/** OEM extension to engage for a photo, or [NONE] for a plain CameraX capture. */
enum class ExtensionMode {
    NONE,
    NIGHT,
    HDR,
    BOKEH,
}

/** Capture engine selected by the plan. The Vulkan engine is v2 (MVP always CameraX). */
enum class CaptureEngine {
    CAMERAX,
    DIRECT_CAMERA2_VULKAN,
}

/** Still-photo output format. Ignored in [CaptureMode.VIDEO] plans. */
enum class OutputFormat {
    JPEG,
    JPEG_ULTRA_HDR,
    RAW_PLUS_JPEG,
}

enum class VideoCodec {
    H264,
    HEVC,
    HEVC_10BIT_HLG,
}

/**
 * Live scene estimate fed into the decision engine. [motionLevel] is reserved
 * for the v2 motion-metered pipeline; the MVP rules do not branch on it.
 */
data class SceneContext(
    val lux: Float,
    val isBacklit: Boolean = false,
    val hasFaces: Boolean = false,
    val motionLevel: Float = 0f,
    val isPortraitRequested: Boolean = false,
)

/**
 * Thermal pressure from ADPF. [headroom] follows `getThermalHeadroom()`
 * semantics (≈0.0 cool … 1.0 at the limit, values above 1.0 mean the
 * governor must step down immediately). Polling lives in M11's governor.
 */
data class ThermalState(
    val headroom: Float = 0f,
    val status: Int = 0,
)

/** Memory pressure snapshot. [availableMemoryMb] feeds future burst sizing. */
data class MemoryState(
    val availableMemoryMb: Int = Int.MAX_VALUE,
    val isOverBudget: Boolean = false,
)

/**
 * Executable capture decision produced by `SettingsEngine` (DESIGN.md section 4).
 * Photo fields follow the pseudocode return exactly; the video fields are
 * populated only for [CaptureMode.VIDEO] plans (defaults otherwise).
 *
 * [resolution] is a target `"WxH"` string: for photos the profile's maximum
 * advertised JPEG size, for video the tier ceiling clamped by the profile's
 * maximum video size. Exact size negotiation against the live CameraX size
 * list happens in the capture layer (M6/M9).
 */
data class CapturePlan(
    val engine: CaptureEngine,
    val extensionMode: ExtensionMode,
    val resolution: String?,
    val outputFormat: OutputFormat,
    val burstFrameCount: Int,
    val capIsoAtAnalogMax: Boolean,
    val disableImageAnalysis: Boolean,
    val videoFps: Int = 0,
    val videoCodec: VideoCodec? = null,
    val videoBitrateMbps: Int = 0,
    val enablePreviewStabilization: Boolean = false,
    val enableHardwareLowLightBoost: Boolean = false,
) {
    init {
        require(burstFrameCount >= 1) { "burstFrameCount must be >= 1, was $burstFrameCount" }
        require(videoFps >= 0) { "videoFps must be >= 0, was $videoFps" }
        require(videoBitrateMbps >= 0) {
            "videoBitrateMbps must be >= 0, was $videoBitrateMbps"
        }
    }
}
