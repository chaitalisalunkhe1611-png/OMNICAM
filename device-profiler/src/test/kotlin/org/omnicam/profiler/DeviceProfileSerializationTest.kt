package org.omnicam.profiler

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.omnicam.profiler.model.BenchmarkResults
import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.profiler.model.HardwareLevel
import org.omnicam.profiler.model.LensFacing
import org.omnicam.profiler.model.LensLabel
import org.omnicam.profiler.model.MlDelegate
import org.omnicam.profiler.model.OemExtension
import org.omnicam.profiler.model.RawFormat
import org.omnicam.profiler.model.SystemInfo

class DeviceProfileSerializationTest {

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private fun sampleProfile() = DeviceProfile(
        buildFingerprint = "google/tegu/tegu:17/XYZ/123:user/release-keys",
        profiledAtEpochMs = 1_700_000_000_000L,
        deviceTier = 3,
        system = SystemInfo(
            apiLevel = 36,
            mediaPerformanceClass = 35,
            totalRamMb = 12288,
            isLowRamDevice = false,
            hadMemoryLimiterKill = false,
        ),
        benchmarks = BenchmarkResults(
            storageWriteMBps = 850.5,
            useVulkanCompute = false,
            bestMlDelegate = MlDelegate.NONE,
        ),
        cameras = listOf(
            CameraSensorProfile(
                id = "0",
                isLogical = true,
                physicalIds = listOf("0", "2"),
                facing = LensFacing.BACK,
                hardwareLevel = HardwareLevel.LEVEL_3,
                focalLength35mmEq = 24.0,
                lensLabel = LensLabel.WIDE,
                supportsManualSensor = true,
                supportsRaw = true,
                preferredRawFormat = RawFormat.RAW10,
                rawStallDurationMs = 66,
                supportsUltraHdr = true,
                supportsTenBitHlg = true,
                supportsOis = true,
                supportsHardwareLlb = true,
                isoRange = listOf(50, 12800),
                maxAnalogIso = 6400,
                exposureRangeNs = listOf(100_000L, 1_000_000_000L),
                minFocusDistanceDiopters = 0.1,
                zoomRatioRange = listOf(1.0, 8.0),
                maxJpegResolution = "4080x3060",
                maxVideoResolution = "3840x2160",
                supportedVideoFps = listOf(24, 30, 60),
                extensions = listOf(OemExtension.AUTO, OemExtension.NIGHT, OemExtension.HDR),
            ),
            CameraSensorProfile(
                id = "1",
                facing = LensFacing.FRONT,
                hardwareLevel = HardwareLevel.FULL,
                focalLength35mmEq = 24.0,
                lensLabel = LensLabel.FRONT,
            ),
        ),
    )

    @Test
    fun `round trip preserves the profile`() {
        val profile = sampleProfile()
        val encoded = json.encodeToString(profile)
        val decoded = json.decodeFromString<DeviceProfile>(encoded)
        assertEquals(profile, decoded)
    }

    @Test
    fun `json uses schema v1 field and enum names`() {
        val encoded = json.encodeToString(sampleProfile())
        assertTrue(encoded.contains("\"schemaVersion\": 1"))
        assertTrue(encoded.contains("\"buildFingerprint\": \"google/tegu"))
        assertTrue(encoded.contains("\"deviceTier\": 3"))
        assertTrue(encoded.contains("\"facing\": \"BACK\""))
        assertTrue(encoded.contains("\"hardwareLevel\": \"LEVEL_3\""))
        assertTrue(encoded.contains("\"lensLabel\": \"WIDE\""))
        assertTrue(encoded.contains("\"preferredRawFormat\": \"RAW10\""))
        assertTrue(encoded.contains("\"storageWriteMBps\": 850.5"))
        assertTrue(encoded.contains("\"NIGHT\""))
    }

    @Test
    fun `default benchmarks encode explicit unmeasured storage`() {
        val encoded = json.encodeToString(BenchmarkResults())
        assertTrue(encoded.contains("\"storageWriteMBps\": 0.0"))
        assertTrue(encoded.contains("\"bestMlDelegate\": \"NONE\""))
    }

    @Test
    fun `tier outside 0 to 3 is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            sampleProfile().copy(deviceTier = 4)
        }
    }
}
