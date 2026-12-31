package org.omnicam.settings

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.omnicam.profiler.model.BenchmarkResults
import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.profiler.model.LensFacing
import org.omnicam.profiler.model.OemExtension
import org.omnicam.settings.SettingsEngine.computeCapturePlan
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
 * Rule-matrix tests over the DESIGN.md section 8 fixtures
 * (Moto G04 LEGACY tier 0, Galaxy A52s LIMITED tier 1, Pixel LEVEL_3 tier 3),
 * plus targeted variants for thermal/memory downgrades and the (v2) Vulkan
 * burst branch, which the pseudocode keeps inert while `useVulkanCompute`
 * is false.
 */
class SettingsEngineTest {

    private val fixtureJson = Json { ignoreUnknownKeys = true }

    private fun loadFixture(name: String): DeviceProfile {
        val stream = javaClass.getResourceAsStream("/fixtures/$name")
            ?: error("missing test fixture: $name")
        val text = stream.bufferedReader().use { it.readText() }
        return fixtureJson.decodeFromString<DeviceProfile>(text)
    }

    private val motoLegacy = loadFixture("fixture_moto_g04_legacy.json")
    private val galaxyLimited = loadFixture("fixture_galaxy_a52s_limited.json")
    private val pixelLevel3 = loadFixture("fixture_pixel_10_pro_level3.json")

    private fun backCamera(profile: DeviceProfile): CameraSensorProfile =
        profile.cameras.first { it.facing == LensFacing.BACK }

    private fun plan(
        profile: DeviceProfile,
        camera: CameraSensorProfile = backCamera(profile),
        scene: SceneContext = SceneContext(lux = 500f),
        thermal: ThermalState = ThermalState(headroom = 0.5f),
        memory: MemoryState = MemoryState(availableMemoryMb = 2000),
        mode: CaptureMode = CaptureMode.AUTO_PHOTO,
    ): CapturePlan = computeCapturePlan(
        profile = profile,
        camera = camera,
        scene = scene,
        thermal = thermal,
        memory = memory,
        mode = mode,
    )

    // ---- Tier 0: Moto G04 LEGACY -------------------------------------------

    @Test
    fun `legacy daylight is a plain single JPEG`() {
        val result = plan(motoLegacy)
        assertEquals(CaptureEngine.CAMERAX, result.engine)
        assertEquals(ExtensionMode.NONE, result.extensionMode)
        assertEquals(OutputFormat.JPEG, result.outputFormat)
        assertEquals(1, result.burstFrameCount)
        assertEquals("4624x3472", result.resolution)
        assertFalse(result.disableImageAnalysis)
    }

    @Test
    fun `legacy low light never engages extensions or raw`() {
        val result = plan(
            motoLegacy,
            scene = SceneContext(lux = 3f),
            mode = CaptureMode.PRO_PHOTO,
        )
        assertEquals(ExtensionMode.NONE, result.extensionMode)
        assertEquals(OutputFormat.JPEG, result.outputFormat)
        assertEquals(1, result.burstFrameCount)
        assertFalse(result.capIsoAtAnalogMax)
    }

    @Test
    fun `legacy video is 1080p30 h264 16mbps`() {
        val result = plan(motoLegacy, mode = CaptureMode.VIDEO)
        assertEquals("1920x1080", result.resolution)
        assertEquals(30, result.videoFps)
        assertEquals(VideoCodec.H264, result.videoCodec)
        assertEquals(16, result.videoBitrateMbps)
        assertFalse(result.enablePreviewStabilization)
        assertFalse(result.enableHardwareLowLightBoost)
    }

    // ---- Tier 1: Galaxy A52s LIMITED ----------------------------------------

    @Test
    fun `limited low light without night extension falls back to jpeg`() {
        // Fixture is post-quirk: HDR/BOKEH stripped; NIGHT never advertised.
        val result = plan(galaxyLimited, scene = SceneContext(lux = 5f))
        assertEquals(ExtensionMode.NONE, result.extensionMode)
        assertEquals(OutputFormat.JPEG, result.outputFormat)
        assertFalse(result.disableImageAnalysis)
    }

    @Test
    fun `limited low light uses night extension when advertised`() {
        val camera = backCamera(galaxyLimited).copy(
            extensions = listOf(OemExtension.AUTO, OemExtension.NIGHT),
        )
        val result = plan(galaxyLimited, camera = camera, scene = SceneContext(lux = 5f))
        assertEquals(ExtensionMode.NIGHT, result.extensionMode)
        assertTrue(result.disableImageAnalysis)
        assertEquals(OutputFormat.JPEG, result.outputFormat)
    }

    @Test
    fun `limited backlit uses hdr extension when advertised`() {
        val camera = backCamera(galaxyLimited).copy(
            extensions = listOf(OemExtension.AUTO, OemExtension.HDR),
        )
        val result = plan(
            galaxyLimited,
            camera = camera,
            scene = SceneContext(lux = 800f, isBacklit = true),
        )
        assertEquals(ExtensionMode.HDR, result.extensionMode)
        assertTrue(result.disableImageAnalysis)
    }

    @Test
    fun `limited daylight video prefers 4k30 when advertised`() {
        val result = plan(galaxyLimited, mode = CaptureMode.VIDEO)
        assertEquals("3840x2160", result.resolution)
        assertEquals(30, result.videoFps)
        assertEquals(VideoCodec.HEVC, result.videoCodec)
        assertEquals(35, result.videoBitrateMbps)
    }

    @Test
    fun `limited daylight video falls back to 1080p60 without 4k`() {
        val camera = backCamera(galaxyLimited).copy(maxVideoResolution = "1920x1080")
        val result = plan(galaxyLimited, camera = camera, mode = CaptureMode.VIDEO)
        assertEquals("1920x1080", result.resolution)
        assertEquals(60, result.videoFps)
        assertEquals(VideoCodec.HEVC, result.videoCodec)
    }

    @Test
    fun `limited low light video is 1080p30 hevc 20mbps`() {
        val result = plan(
            galaxyLimited,
            scene = SceneContext(lux = 4f),
            mode = CaptureMode.VIDEO,
        )
        assertEquals("1920x1080", result.resolution)
        assertEquals(30, result.videoFps)
        assertEquals(VideoCodec.HEVC, result.videoCodec)
        assertEquals(20, result.videoBitrateMbps)
    }

    // ---- Tier 3: Pixel LEVEL_3 ----------------------------------------------

    @Test
    fun `flagship daylight uses ultra hdr jpeg`() {
        val result = plan(pixelLevel3)
        assertEquals(OutputFormat.JPEG_ULTRA_HDR, result.outputFormat)
        assertEquals(ExtensionMode.NONE, result.extensionMode)
        assertEquals(CaptureEngine.CAMERAX, result.engine)
        assertEquals(1, result.burstFrameCount)
    }

    @Test
    fun `flagship backlit does not downgrade to oem hdr extension`() {
        // Pseudocode gates NIGHT/HDR extensions to effectiveTier <= 1; tier 3
        // keeps the Ultra HDR path even when backlit.
        val result = plan(pixelLevel3, scene = SceneContext(lux = 900f, isBacklit = true))
        assertEquals(ExtensionMode.NONE, result.extensionMode)
        assertEquals(OutputFormat.JPEG_ULTRA_HDR, result.outputFormat)
    }

    @Test
    fun `flagship pro mode outputs raw plus jpeg`() {
        val result = plan(pixelLevel3, mode = CaptureMode.PRO_PHOTO)
        assertEquals(OutputFormat.RAW_PLUS_JPEG, result.outputFormat)
        assertEquals(CaptureEngine.CAMERAX, result.engine)
        assertEquals(1, result.burstFrameCount)
    }

    @Test
    fun `flagship portrait uses bokeh extension and suspends analysis`() {
        val result = plan(
            pixelLevel3,
            scene = SceneContext(lux = 300f, hasFaces = true, isPortraitRequested = true),
        )
        assertEquals(ExtensionMode.BOKEH, result.extensionMode)
        assertTrue(result.disableImageAnalysis)
    }

    @Test
    fun `portrait without faces does not engage bokeh`() {
        val result = plan(
            pixelLevel3,
            scene = SceneContext(lux = 300f, hasFaces = false, isPortraitRequested = true),
        )
        assertEquals(ExtensionMode.NONE, result.extensionMode)
    }

    @Test
    fun `flagship daylight video is 4k60 10-bit hlg with stabilization`() {
        val result = plan(pixelLevel3, mode = CaptureMode.VIDEO)
        assertEquals("3840x2160", result.resolution)
        assertEquals(60, result.videoFps)
        assertEquals(VideoCodec.HEVC_10BIT_HLG, result.videoCodec)
        assertEquals(90, result.videoBitrateMbps)
        assertTrue(result.enablePreviewStabilization)
        assertFalse(result.enableHardwareLowLightBoost)
    }

    @Test
    fun `flagship low light video is 4k30 with hardware low light boost`() {
        val result = plan(
            pixelLevel3,
            scene = SceneContext(lux = 3f),
            mode = CaptureMode.VIDEO,
        )
        assertEquals(30, result.videoFps)
        assertEquals(VideoCodec.HEVC, result.videoCodec)
        assertEquals(60, result.videoBitrateMbps)
        assertTrue(result.enableHardwareLowLightBoost)
        assertFalse(result.enablePreviewStabilization)
    }

    @Test
    fun `flagship video without 10-bit falls back to hevc and 30fps`() {
        val camera = backCamera(pixelLevel3).copy(
            supportsTenBitHlg = false,
            supportedVideoFps = listOf(30),
        )
        val result = plan(pixelLevel3, camera = camera, mode = CaptureMode.VIDEO)
        assertEquals(VideoCodec.HEVC, result.videoCodec)
        assertEquals(30, result.videoFps)
    }

    // ---- Thermal / memory downgrades ----------------------------------------

    @Test
    fun `critical thermal headroom forces tier 0 photo settings`() {
        val result = plan(
            pixelLevel3,
            thermal = ThermalState(headroom = 1.05f),
        )
        assertEquals(OutputFormat.JPEG, result.outputFormat)
        assertEquals(CaptureEngine.CAMERAX, result.engine)
    }

    @Test
    fun `high thermal headroom caps tier at 1 losing ultra hdr`() {
        val result = plan(
            pixelLevel3,
            thermal = ThermalState(headroom = 0.97f),
        )
        assertEquals(OutputFormat.JPEG, result.outputFormat)
    }

    @Test
    fun `memory over budget forces tier 0`() {
        val result = plan(
            pixelLevel3,
            memory = MemoryState(availableMemoryMb = 100, isOverBudget = true),
        )
        assertEquals(OutputFormat.JPEG, result.outputFormat)
    }

    @Test
    fun `thermal tier 0 still permits night extension per pseudocode`() {
        val camera = backCamera(pixelLevel3)
        val result = plan(
            pixelLevel3,
            camera = camera,
            scene = SceneContext(lux = 4f),
            thermal = ThermalState(headroom = 1.05f),
        )
        assertEquals(ExtensionMode.NIGHT, result.extensionMode)
        assertTrue(result.disableImageAnalysis)
    }

    @Test
    fun `slow measured storage forces tier 0 video`() {
        // Storage below 90 MB/s (the fsync-calibrated tier-0 floor)
        // forces entry-level video even on a flagship profile.
        val slowProfile = pixelLevel3.copy(
            benchmarks = pixelLevel3.benchmarks.copy(storageWriteMBps = 80.0),
        )
        val result = plan(slowProfile, mode = CaptureMode.VIDEO)
        assertEquals("1920x1080", result.resolution)
        assertEquals(VideoCodec.H264, result.videoCodec)
        assertEquals(16, result.videoBitrateMbps)
    }

    // ---- Vulkan burst branch (v2-inert in MVP profiles) ----------------------

    private fun vulkanProfile(tier: Int = 3): DeviceProfile = pixelLevel3.copy(
        deviceTier = tier,
        benchmarks = BenchmarkResults(
            storageWriteMBps = 900.0,
            useVulkanCompute = true,
        ),
    )

    @Test
    fun `vulkan burst tier 3 daylight captures 8 frames`() {
        val result = plan(vulkanProfile(), scene = SceneContext(lux = 100f))
        assertEquals(CaptureEngine.DIRECT_CAMERA2_VULKAN, result.engine)
        assertEquals(8, result.burstFrameCount)
        assertFalse(result.capIsoAtAnalogMax)
    }

    @Test
    fun `vulkan burst tier 3 very low light captures 12 frames capped iso`() {
        val result = plan(vulkanProfile(), scene = SceneContext(lux = 3f))
        assertEquals(12, result.burstFrameCount)
        assertTrue(result.capIsoAtAnalogMax)
    }

    @Test
    fun `vulkan burst tier 2 daylight captures 6 frames`() {
        val result = plan(vulkanProfile(tier = 2), scene = SceneContext(lux = 100f))
        assertEquals(6, result.burstFrameCount)
    }

    @Test
    fun `vulkan burst shrinks to 5 frames under thermal pressure`() {
        val result = plan(
            vulkanProfile(),
            scene = SceneContext(lux = 100f),
            thermal = ThermalState(headroom = 0.9f),
        )
        assertEquals(5, result.burstFrameCount)
    }

    @Test
    fun `pro mode never uses the vulkan burst`() {
        val result = plan(
            vulkanProfile(),
            scene = SceneContext(lux = 3f),
            mode = CaptureMode.PRO_PHOTO,
        )
        assertEquals(CaptureEngine.CAMERAX, result.engine)
        assertEquals(1, result.burstFrameCount)
        assertEquals(OutputFormat.RAW_PLUS_JPEG, result.outputFormat)
    }

    // ---- Plan validation ------------------------------------------------------

    @Test
    fun `invalid burst frame count is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            CapturePlan(
                engine = CaptureEngine.CAMERAX,
                extensionMode = ExtensionMode.NONE,
                resolution = null,
                outputFormat = OutputFormat.JPEG,
                burstFrameCount = 0,
                capIsoAtAnalogMax = false,
                disableImageAnalysis = false,
            )
        }
    }
}
