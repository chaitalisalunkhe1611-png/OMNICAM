package org.omnicam.ui.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.profiler.model.HardwareLevel
import org.omnicam.profiler.model.LensFacing
import org.omnicam.profiler.model.LensLabel
import org.omnicam.profiler.model.OemExtension
import org.omnicam.profiler.model.SystemInfo

class DiagnosticsReasonsTest {

    private fun camera(
        level: HardwareLevel = HardwareLevel.FULL,
        facing: LensFacing = LensFacing.BACK,
        raw: Boolean = true,
        manual: Boolean = true,
        ultraHdr: Boolean = true,
        tenBit: Boolean = true,
        llb: Boolean = true,
        extensions: List<OemExtension> = listOf(OemExtension.AUTO),
    ) = CameraSensorProfile(
        id = "0",
        facing = facing,
        hardwareLevel = level,
        focalLength35mmEq = 24.0,
        lensLabel = if (facing == LensFacing.FRONT) LensLabel.FRONT else LensLabel.WIDE,
        supportsManualSensor = manual,
        supportsRaw = raw,
        supportsUltraHdr = ultraHdr,
        supportsTenBitHlg = tenBit,
        supportsHardwareLlb = llb,
        extensions = extensions,
    )

    private fun profile(cameras: List<CameraSensorProfile>) = DeviceProfile(
        buildFingerprint = "test/device/build",
        profiledAtEpochMs = 1_700_000_000_000L,
        deviceTier = 1,
        system = SystemInfo(
            apiLevel = 34,
            mediaPerformanceClass = 0,
            totalRamMb = 4096,
            isLowRamDevice = false,
        ),
        cameras = cameras,
    )

    @Test
    fun `flagship profile only gets the generic oem-hidden-lens reason`() {
        val reasons = unavailableReasons(profile(listOf(camera())))
        assertEquals(1, reasons.size)
        assertTrue(reasons[0].contains("hidden by OEM firmware"))
    }

    @Test
    fun `legacy profile explains legacy raw and manual limits`() {
        val reasons = unavailableReasons(
            profile(
                listOf(
                    camera(
                        level = HardwareLevel.LEGACY,
                        raw = false,
                        manual = false,
                        ultraHdr = false,
                        tenBit = false,
                        llb = false,
                        extensions = emptyList(),
                    ),
                ),
            ),
        )
        assertTrue(reasons.any { it.contains("LEGACY cameras ignore manual") })
        assertTrue(reasons.any { it.contains("No camera on this device advertises RAW") })
        assertTrue(reasons.any { it.contains("Manual ISO/shutter/focus") })
        assertTrue(reasons.any { it.contains("not offered on this device") })
    }

    @Test
    fun `limited profile without extras lists each missing capability`() {
        val reasons = unavailableReasons(
            profile(
                listOf(
                    camera(
                        level = HardwareLevel.LIMITED,
                        raw = false,
                        manual = false,
                        ultraHdr = false,
                        tenBit = false,
                        llb = false,
                        extensions = emptyList(),
                    ),
                ),
            ),
        )
        assertTrue(reasons.any { it.contains("Ultra HDR (JPEG_R)") })
        assertTrue(reasons.any { it.contains("10-bit HLG video") })
        assertTrue(reasons.any { it.contains("Hardware Low Light Boost") })
        assertTrue(reasons.none { it.contains("LEGACY cameras") })
    }

    @Test
    fun `front-only limitations do not blame the rear cameras`() {
        // Rear camera supports everything; the weak front camera must not add
        // rear-capability reasons.
        val reasons = unavailableReasons(
            profile(
                listOf(
                    camera(facing = LensFacing.BACK),
                    camera(
                        facing = LensFacing.FRONT,
                        raw = false,
                        manual = false,
                        ultraHdr = false,
                        tenBit = false,
                        llb = false,
                        extensions = emptyList(),
                    ),
                ),
            ),
        )
        assertEquals(1, reasons.size)
    }
}
