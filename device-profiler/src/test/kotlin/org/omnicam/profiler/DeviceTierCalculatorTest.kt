package org.omnicam.profiler

import org.junit.Assert.assertEquals
import org.junit.Test
import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceTierCalculator
import org.omnicam.profiler.model.HardwareLevel
import org.omnicam.profiler.model.LensFacing
import org.omnicam.profiler.model.LensLabel

class DeviceTierCalculatorTest {

    private fun camera(
        level: HardwareLevel,
        raw: Boolean,
        facing: LensFacing = LensFacing.BACK,
    ) = CameraSensorProfile(
        id = "0",
        facing = facing,
        hardwareLevel = level,
        focalLength35mmEq = 24.0,
        lensLabel = LensLabel.WIDE,
        supportsRaw = raw,
    )

    private fun tier(
        cameras: List<CameraSensorProfile>,
        totalRamMb: Int = 8192,
        isLowRamDevice: Boolean = false,
        mediaPerformanceClass: Int = 0,
        storageWriteMBps: Double? = null,
    ): Int = DeviceTierCalculator.compute(
        cameras = cameras,
        totalRamMb = totalRamMb,
        isLowRamDevice = isLowRamDevice,
        mediaPerformanceClass = mediaPerformanceClass,
        storageWriteMBps = storageWriteMBps,
    )

    @Test
    fun `no cameras is tier 0`() {
        assertEquals(0, tier(emptyList()))
    }

    @Test
    fun `legacy HAL is always tier 0`() {
        assertEquals(
            0,
            tier(listOf(camera(HardwareLevel.LEGACY, raw = false)), totalRamMb = 12288),
        )
    }

    @Test
    fun `low ram device is tier 0 even with a strong HAL`() {
        assertEquals(
            0,
            tier(listOf(camera(HardwareLevel.LEVEL_3, raw = true)), isLowRamDevice = true),
        )
    }

    @Test
    fun `four gigabytes or less is tier 0`() {
        assertEquals(
            0,
            tier(listOf(camera(HardwareLevel.FULL, raw = true)), totalRamMb = 4096),
        )
    }

    @Test
    fun `limited without raw is tier 1`() {
        assertEquals(
            1,
            tier(listOf(camera(HardwareLevel.LIMITED, raw = false)), totalRamMb = 6144),
        )
    }

    @Test
    fun `full without raw stays tier 1`() {
        assertEquals(
            1,
            tier(listOf(camera(HardwareLevel.FULL, raw = false)), totalRamMb = 8192),
        )
    }

    @Test
    fun `full with raw and 8gb is tier 2`() {
        assertEquals(
            2,
            tier(listOf(camera(HardwareLevel.FULL, raw = true)), totalRamMb = 8192),
        )
    }

    @Test
    fun `level 3 with raw but only 6gb is tier 2`() {
        assertEquals(
            2,
            tier(listOf(camera(HardwareLevel.LEVEL_3, raw = true)), totalRamMb = 6144),
        )
    }

    @Test
    fun `level 3 with raw and 12gb is tier 3`() {
        assertEquals(
            3,
            tier(
                listOf(camera(HardwareLevel.LEVEL_3, raw = true)),
                totalRamMb = 12288,
                mediaPerformanceClass = 35,
            ),
        )
    }

    @Test
    fun `media performance class 34 qualifies for tier 3`() {
        assertEquals(
            3,
            tier(
                listOf(camera(HardwareLevel.LIMITED, raw = false)),
                totalRamMb = 8192,
                mediaPerformanceClass = 34,
            ),
        )
    }

    @Test
    fun `very slow measured storage forces tier 0`() {
        assertEquals(
            0,
            tier(
                listOf(camera(HardwareLevel.LEVEL_3, raw = true)),
                totalRamMb = 12288,
                storageWriteMBps = 100.0,
            ),
        )
    }

    @Test
    fun `mid measured storage caps flagship at tier 2`() {
        assertEquals(
            2,
            tier(
                listOf(camera(HardwareLevel.LEVEL_3, raw = true)),
                totalRamMb = 12288,
                storageWriteMBps = 500.0,
            ),
        )
    }

    @Test
    fun `slow measured storage caps mid-range at tier 1`() {
        assertEquals(
            1,
            tier(
                listOf(camera(HardwareLevel.FULL, raw = true)),
                totalRamMb = 8192,
                storageWriteMBps = 200.0,
            ),
        )
    }

    @Test
    fun `unknown storage never lowers the tier`() {
        // M2 audits without the M3 storage probe: the tier must not drop to 0.
        assertEquals(
            3,
            tier(
                listOf(camera(HardwareLevel.LEVEL_3, raw = true)),
                totalRamMb = 12288,
                storageWriteMBps = null,
            ),
        )
    }

    @Test
    fun `front camera label does not affect tier`() {
        assertEquals(
            2,
            tier(
                listOf(
                    camera(HardwareLevel.FULL, raw = true),
                    camera(HardwareLevel.LEGACY, raw = false, facing = LensFacing.FRONT),
                ),
                totalRamMb = 8192,
            ),
        )
    }
}
