package org.omnicam.settings

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.profiler.model.LensFacing
import org.omnicam.settings.SettingsEngine.computeCapturePlan
import org.omnicam.settings.model.CaptureMode
import org.omnicam.settings.model.CapturePlan
import org.omnicam.settings.model.ExtensionMode
import org.omnicam.settings.model.MemoryState
import org.omnicam.settings.model.OutputFormat
import org.omnicam.settings.model.SceneContext
import org.omnicam.settings.model.ThermalState
import org.omnicam.settings.model.VideoCodec

/**
 * Tier 0–3 fixture smoke matrix (M12): the settings-engine equivalent of
 * the Firebase Test Lab smoke suite — every DESIGN.md section 8 fixture
 * (Moto G04 LEGACY tier 0, Galaxy A52s LIMITED tier 1, Pixel LEVEL_3
 * tier 3) is driven through all capture modes under nominal, hot
 * (headroom 1.05), and memory-over-budget conditions, asserting the
 * safety invariants from section 4 (e.g. LEGACY never yields RAW/PRO
 * output; stress always lands on the tier-0 plan).
 */
class TierSmokeTest {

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

    private val fixtures = listOf(motoLegacy, galaxyLimited, pixelLevel3)

    private fun backCamera(profile: DeviceProfile): CameraSensorProfile =
        profile.cameras.first { it.facing == LensFacing.BACK }

    private fun plan(
        profile: DeviceProfile,
        mode: CaptureMode,
        thermal: ThermalState = NOMINAL_THERMAL,
        memory: MemoryState = NOMINAL_MEMORY,
    ): CapturePlan = computeCapturePlan(
        profile = profile,
        camera = backCamera(profile),
        scene = SceneContext(lux = 500f),
        thermal = thermal,
        memory = memory,
        mode = mode,
    )

    // ---- Nominal tier specs ----

    @Test
    fun motoLegacy_tier0Formats() {
        val auto = plan(motoLegacy, CaptureMode.AUTO_PHOTO)
        assertEquals(OutputFormat.JPEG, auto.outputFormat)
        assertEquals(ExtensionMode.NONE, auto.extensionMode)
        assertEquals(1, auto.burstFrameCount)

        // LEGACY must never produce RAW output, even when PRO is requested.
        val pro = plan(motoLegacy, CaptureMode.PRO_PHOTO)
        assertEquals(OutputFormat.JPEG, pro.outputFormat)

        val video = plan(motoLegacy, CaptureMode.VIDEO)
        assertEquals("1920x1080", video.resolution)
        assertEquals(30, video.videoFps)
        assertEquals(VideoCodec.H264, video.videoCodec)
        assertEquals(16, video.videoBitrateMbps)
        assertFalse(video.enablePreviewStabilization)
    }

    @Test
    fun galaxyLimited_tier1Formats() {
        val auto = plan(galaxyLimited, CaptureMode.AUTO_PHOTO)
        assertEquals(OutputFormat.JPEG, auto.outputFormat)
        assertEquals(ExtensionMode.NONE, auto.extensionMode)
        assertEquals(1, auto.burstFrameCount)

        val pro = plan(galaxyLimited, CaptureMode.PRO_PHOTO)
        assertEquals(OutputFormat.JPEG, pro.outputFormat)

        val video = plan(galaxyLimited, CaptureMode.VIDEO)
        assertEquals("3840x2160", video.resolution)
        assertEquals(30, video.videoFps)
        assertEquals(VideoCodec.HEVC, video.videoCodec)
        assertEquals(35, video.videoBitrateMbps)
    }

    @Test
    fun pixelLevel3_tier3Formats() {
        val auto = plan(pixelLevel3, CaptureMode.AUTO_PHOTO)
        assertEquals(OutputFormat.JPEG_ULTRA_HDR, auto.outputFormat)
        assertEquals(1, auto.burstFrameCount)

        val pro = plan(pixelLevel3, CaptureMode.PRO_PHOTO)
        assertEquals(OutputFormat.RAW_PLUS_JPEG, pro.outputFormat)
        assertEquals(1, pro.burstFrameCount)

        val video = plan(pixelLevel3, CaptureMode.VIDEO)
        assertEquals("3840x2160", video.resolution)
        assertEquals(60, video.videoFps)
        assertEquals(VideoCodec.HEVC_10BIT_HLG, video.videoCodec)
        assertEquals(90, video.videoBitrateMbps)
        assertTrue(video.enablePreviewStabilization)
    }

    // ---- Stress conditions always land on the tier-0 plan ----

    @Test
    fun stressConditions_pixelStepsDownToTier0ButProKeepsRaw() {
        for (stressThermal in listOf(HOT_THERMAL)) {
            val auto = plan(pixelLevel3, CaptureMode.AUTO_PHOTO, thermal = stressThermal)
            assertEquals(OutputFormat.JPEG, auto.outputFormat)

            val video = plan(pixelLevel3, CaptureMode.VIDEO, thermal = stressThermal)
            assertEquals("1920x1080", video.resolution)
            assertEquals(30, video.videoFps)
            assertEquals(VideoCodec.H264, video.videoCodec)
            assertEquals(16, video.videoBitrateMbps)

            // Manual PRO output is intentionally not thermally gated.
            val pro = plan(pixelLevel3, CaptureMode.PRO_PHOTO, thermal = stressThermal)
            assertEquals(OutputFormat.RAW_PLUS_JPEG, pro.outputFormat)
        }

        val memAuto = plan(pixelLevel3, CaptureMode.AUTO_PHOTO, memory = OVER_MEMORY)
        assertEquals(OutputFormat.JPEG, memAuto.outputFormat)
        val memVideo = plan(pixelLevel3, CaptureMode.VIDEO, memory = OVER_MEMORY)
        assertEquals("1920x1080", memVideo.resolution)
        assertEquals(VideoCodec.H264, memVideo.videoCodec)
    }

    @Test
    fun stressConditions_galaxyVideoDropsTo1080pH264() {
        val video = plan(galaxyLimited, CaptureMode.VIDEO, thermal = HOT_THERMAL)
        assertEquals("1920x1080", video.resolution)
        assertEquals(VideoCodec.H264, video.videoCodec)
        assertEquals(30, video.videoFps)
    }

    // ---- Full-matrix invariants (no mode/condition may throw or go invalid) ----

    @Test
    fun smokeMatrix_allFixturesModesAndConditionsProduceValidPlans() {
        val thermals = listOf(NOMINAL_THERMAL, HOT_THERMAL)
        val memories = listOf(NOMINAL_MEMORY, OVER_MEMORY)
        for (profile in fixtures) {
            for (mode in CaptureMode.entries) {
                for (thermal in thermals) {
                    for (memory in memories) {
                        val result = plan(profile, mode, thermal, memory)
                        assertNotNull("plan for $mode", result)
                        assertTrue(
                            "burst >= 1 for tier=${profile.deviceTier} mode=$mode",
                            result.burstFrameCount >= 1,
                        )
                        if (mode == CaptureMode.VIDEO) {
                            assertTrue("video fps sane", result.videoFps == 30 || result.videoFps == 60)
                            assertTrue("video bitrate positive", result.videoBitrateMbps > 0)
                            assertTrue("video resolution set", !result.resolution.isNullOrBlank())
                        }
                        if (profile.deviceTier == 0) {
                            assertTrue(
                                "tier0 never RAW",
                                result.outputFormat != OutputFormat.RAW_PLUS_JPEG,
                            )
                        }
                    }
                }
            }
        }
    }

    private companion object {
        val NOMINAL_THERMAL = ThermalState(headroom = 0.5f)
        val HOT_THERMAL = ThermalState(headroom = 1.05f, status = 4)
        val NOMINAL_MEMORY = MemoryState(availableMemoryMb = 2000)
        val OVER_MEMORY = MemoryState(availableMemoryMb = 0, isOverBudget = true)
    }
}
