package org.omnicam.settings

import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.profiler.model.OemExtension
import org.omnicam.settings.model.CaptureEngine
import org.omnicam.settings.model.CaptureMode
import org.omnicam.settings.model.CapturePlan
import org.omnicam.settings.model.ExtensionMode
import org.omnicam.settings.model.MemoryState
import org.omnicam.settings.model.OutputFormat
import org.omnicam.settings.model.SceneContext
import org.omnicam.settings.model.ThermalState
import org.omnicam.settings.model.VideoCodec

/**
 * Deterministic, pure-Kotlin decision engine (DESIGN.md section 4): maps
 * `(DeviceProfile, SceneContext, ThermalState, MemoryState)` to an executable
 * [CapturePlan]. No Android dependencies — 100% JVM-unit-testable.
 *
 * Photo behavior follows the section 4 pseudocode verbatim, including the
 * (MVP-inert) Vulkan burst branch: it activates only when a profile reports
 * `benchmarks.useVulkanCompute`, which stays false until the v2 profiler.
 * Video planning follows the section 4 decision matrix; resolutions are
 * tier ceilings clamped by the profile's advertised maximums.
 */
object SettingsEngine {

    private const val LOW_LIGHT_LUX = 10f
    private const val VERY_LOW_LIGHT_LUX = 5f
    private const val HEADROOM_CRITICAL = 1.0f
    private const val HEADROOM_HIGH = 0.95f
    private const val HEADROOM_BURST_LIMIT = 0.85f
    /**
     * Video-tier floor consistent with the fsync calibration in
     * [org.omnicam.profiler.DeviceTierCalculator] (Tier 0 < 90 MB/s):
     * a measured storage speed below 90 MB/s forces entry-level video as
     * defense in depth. An unmeasured `0.0` probe does not penalize.
     */
    private const val STORAGE_TIER0_MAX_MBPS = 90.0

    private const val RES_1080P = "1920x1080"
    private const val RES_4K = "3840x2160"

    fun computeCapturePlan(
        profile: DeviceProfile,
        camera: CameraSensorProfile,
        scene: SceneContext,
        thermal: ThermalState,
        memory: MemoryState,
        mode: CaptureMode,
    ): CapturePlan {
        // 1. Apply thermal & memory downgrades first (safety-first).
        var effectiveTier = profile.deviceTier
        if (thermal.headroom > HEADROOM_CRITICAL || memory.isOverBudget) {
            effectiveTier = 0
        } else if (thermal.headroom > HEADROOM_HIGH) {
            effectiveTier = minOf(effectiveTier, 1)
        }

        if (mode == CaptureMode.VIDEO) {
            return computeVideoPlan(
                effectiveTier = effectiveTier,
                camera = camera,
                storageWriteMBps = profile.benchmarks.storageWriteMBps,
                thermal = thermal,
                scene = scene,
            )
        }

        // 2. Photo pipeline selection.
        val useExtension = when {
            effectiveTier <= 1 && scene.lux < LOW_LIGHT_LUX &&
                OemExtension.NIGHT in camera.extensions -> ExtensionMode.NIGHT
            effectiveTier <= 1 && scene.isBacklit &&
                OemExtension.HDR in camera.extensions -> ExtensionMode.HDR
            scene.hasFaces && scene.isPortraitRequested &&
                OemExtension.BOKEH in camera.extensions -> ExtensionMode.BOKEH
            else -> ExtensionMode.NONE
        }

        val useVulkanRawBurst = effectiveTier >= 2 &&
            camera.supportsRaw &&
            profile.benchmarks.useVulkanCompute &&
            useExtension == ExtensionMode.NONE &&
            mode != CaptureMode.PRO_PHOTO

        val frameCount = when {
            !useVulkanRawBurst -> 1
            thermal.headroom > HEADROOM_BURST_LIMIT -> 5
            scene.lux < VERY_LOW_LIGHT_LUX -> if (effectiveTier == 3) 12 else 8
            else -> if (effectiveTier == 3) 8 else 6
        }

        val outputFormat = when {
            mode == CaptureMode.PRO_PHOTO && camera.supportsRaw -> OutputFormat.RAW_PLUS_JPEG
            camera.supportsUltraHdr && effectiveTier >= 2 -> OutputFormat.JPEG_ULTRA_HDR
            else -> OutputFormat.JPEG
        }

        return CapturePlan(
            engine = if (useVulkanRawBurst) {
                CaptureEngine.DIRECT_CAMERA2_VULKAN
            } else {
                CaptureEngine.CAMERAX
            },
            extensionMode = useExtension,
            resolution = camera.maxJpegResolution,
            outputFormat = outputFormat,
            burstFrameCount = frameCount,
            capIsoAtAnalogMax = scene.lux < VERY_LOW_LIGHT_LUX && useVulkanRawBurst,
            // Mandatory CameraX rule: no ImageAnalysis while an extension runs.
            disableImageAnalysis = useExtension != ExtensionMode.NONE,
        )
    }

    /**
     * Video rows of the section 4 decision matrix. A measured storage speed
     * below 150 MB/s forces entry-level video (defense in depth — a tiered
     * profile normally already accounts for it); an unmeasured `0.0` (probe
     * failed) does not penalize. Thermal step-downs arrive via [effectiveTier].
     */
    private fun computeVideoPlan(
        effectiveTier: Int,
        camera: CameraSensorProfile,
        storageWriteMBps: Double,
        thermal: ThermalState,
        scene: SceneContext,
    ): CapturePlan {
        val tier = if (storageWriteMBps > 0.0 && storageWriteMBps < STORAGE_TIER0_MAX_MBPS) {
            0
        } else {
            effectiveTier
        }
        val lowLight = scene.lux < LOW_LIGHT_LUX
        val supports60Fps = 60 in camera.supportedVideoFps
        val tenBitCodec = if (camera.supportsTenBitHlg) {
            VideoCodec.HEVC_10BIT_HLG
        } else {
            VideoCodec.HEVC
        }

        data class VideoSpec(
            val fps: Int,
            val codec: VideoCodec,
            val bitrateMbps: Int,
            val ceiling: String,
            val previewStab: Boolean,
            val hardwareLlb: Boolean,
        )

        val spec = when (tier) {
            0 -> VideoSpec(
                fps = 30,
                codec = VideoCodec.H264,
                bitrateMbps = 16,
                ceiling = RES_1080P,
                previewStab = false,
                hardwareLlb = false,
            )
            1 -> if (lowLight) {
                VideoSpec(30, VideoCodec.HEVC, 20, RES_1080P, false, false)
            } else if (parseArea(camera.maxVideoResolution) >= parseArea(RES_4K)) {
                VideoSpec(30, VideoCodec.HEVC, 35, RES_4K, false, false)
            } else {
                VideoSpec(
                    fps = if (supports60Fps) 60 else 30,
                    codec = VideoCodec.HEVC,
                    bitrateMbps = 35,
                    ceiling = RES_1080P,
                    previewStab = false,
                    hardwareLlb = false,
                )
            }
            2 -> if (lowLight) {
                VideoSpec(
                    fps = 30,
                    codec = VideoCodec.HEVC,
                    bitrateMbps = 45,
                    ceiling = RES_4K,
                    previewStab = false,
                    hardwareLlb = camera.supportsHardwareLlb,
                )
            } else {
                VideoSpec(
                    fps = if (supports60Fps) 60 else 30,
                    codec = tenBitCodec,
                    bitrateMbps = 60,
                    ceiling = RES_4K,
                    previewStab = camera.supportsPreviewStab,
                    hardwareLlb = false,
                )
            }
            else -> if (lowLight) {
                VideoSpec(
                    fps = 30,
                    codec = VideoCodec.HEVC,
                    bitrateMbps = 60,
                    ceiling = RES_4K,
                    previewStab = false,
                    hardwareLlb = camera.supportsHardwareLlb,
                )
            } else {
                VideoSpec(
                    fps = if (supports60Fps) 60 else 30,
                    codec = tenBitCodec,
                    bitrateMbps = 90,
                    ceiling = RES_4K,
                    previewStab = camera.supportsPreviewStab,
                    hardwareLlb = false,
                )
            }
        }

        return CapturePlan(
            engine = CaptureEngine.CAMERAX,
            extensionMode = ExtensionMode.NONE,
            resolution = clampToCeiling(camera.maxVideoResolution, spec.ceiling),
            outputFormat = OutputFormat.JPEG,
            burstFrameCount = 1,
            capIsoAtAnalogMax = false,
            disableImageAnalysis = false,
            videoFps = spec.fps,
            videoCodec = spec.codec,
            videoBitrateMbps = spec.bitrateMbps,
            enablePreviewStabilization = spec.previewStab,
            enableHardwareLowLightBoost = spec.hardwareLlb,
        )
    }

    /** Pixel area of a `"WxH"` resolution string; 0 when unparseable. */
    private fun parseArea(resolution: String?): Long {
        if (resolution == null) return 0L
        val parts = resolution.split("x")
        if (parts.size != 2) return 0L
        val width = parts[0].trim().toIntOrNull() ?: return 0L
        val height = parts[1].trim().toIntOrNull() ?: return 0L
        return width.toLong() * height.toLong()
    }

    private fun clampToCeiling(advertisedMax: String?, ceiling: String): String {
        if (advertisedMax == null) return ceiling
        return if (parseArea(advertisedMax) > parseArea(ceiling)) ceiling else advertisedMax
    }
}
