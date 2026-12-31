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
        // Default is a realistic *usable* RAM value for a physical 8 GB phone.
        totalRamMb: Int = 7100,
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
    fun `three and a half gigabytes of usable RAM or less is tier 0`() {
        assertEquals(
            0,
            tier(listOf(camera(HardwareLevel.FULL, raw = true)), totalRamMb = 3600),
        )
    }

    @Test
    fun `usable RAM just below the tier-0 ceiling is tier 0`() {
        // 3600 MB is the ceiling: 3599 MB must still be Entry.
        assertEquals(
            0,
            tier(listOf(camera(HardwareLevel.FULL, raw = true)), totalRamMb = 3599),
        )
    }

    @Test
    fun `tier-0 RAM boundary: 3600 MB is Entry, 3601 MB is Budget`() {
        // 3600 MB exactly hits the ceiling -> Entry.
        assertEquals(
            0,
            tier(listOf(camera(HardwareLevel.FULL, raw = true)), totalRamMb = 3600),
        )
        // 3601 MB clears the ceiling but is below the Tier-2 cutoff (5120 MB)
        // -> Budget (Tier 1), not Tier 2.
        assertEquals(
            1,
            tier(listOf(camera(HardwareLevel.FULL, raw = true)), totalRamMb = 3601),
        )
    }



    @Test
    fun `tier-2 RAM boundary is calibrated for usable RAM`() {
        // 5119 MB usable is below the Tier-2 cutoff -> Tier 1.
        assertEquals(
            1,
            tier(listOf(camera(HardwareLevel.FULL, raw = true)), totalRamMb = 5119),
        )
        // 5120 MB usable is the exact cutoff -> Tier 2.
        assertEquals(
            2,
            tier(listOf(camera(HardwareLevel.FULL, raw = true)), totalRamMb = 5120),
        )
    }

    @Test
    fun `tier-3 RAM boundary is calibrated for usable RAM`() {
        // 6899 MB usable is below the Tier-3 cutoff -> Tier 2.
        assertEquals(
            2,
            tier(listOf(camera(HardwareLevel.LEVEL_3, raw = true)), totalRamMb = 6899),
        )
        // 6900 MB usable is the exact cutoff -> Tier 3.
        assertEquals(
            3,
            tier(listOf(camera(HardwareLevel.LEVEL_3, raw = true)), totalRamMb = 6900),
        )
    }

    @Test
    fun `real 8gb phone usable RAM reaches tier 3`() {
        // A physical 8 GB phone reports ~7000-7400 MB usable; with a fast
        // probe it must reach Tier 3, not stall at Tier 2.
        assertEquals(
            3,
            tier(
                listOf(camera(HardwareLevel.LEVEL_3, raw = true)),
                totalRamMb = 7200,
                storageWriteMBps = 900.0,
            ),
        )
    }

    @Test
    fun `limited without raw is tier 1`() {
        assertEquals(
            1,
            tier(listOf(camera(HardwareLevel.LIMITED, raw = false)), totalRamMb = 5500),
        )
    }

    @Test
    fun `full without raw stays tier 1`() {
        assertEquals(
            1,
            tier(listOf(camera(HardwareLevel.FULL, raw = false)), totalRamMb = 7100),
        )
    }

    @Test
    fun `full with raw and 8gb is tier 2`() {
        assertEquals(
            2,
            tier(listOf(camera(HardwareLevel.FULL, raw = true)), totalRamMb = 7100),
        )
    }

    @Test
    fun `level 3 with raw but only 6gb is tier 2`() {
        assertEquals(
            2,
            tier(listOf(camera(HardwareLevel.LEVEL_3, raw = true)), totalRamMb = 5500),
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
                totalRamMb = 7100,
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
                storageWriteMBps = 89.0,
            ),
        )
    }

    @Test
    fun `fsync storage just below the tier-0 ceiling is tier 0`() {
        assertEquals(
            0,
            tier(
                listOf(camera(HardwareLevel.LEVEL_3, raw = true)),
                totalRamMb = 12288,
                storageWriteMBps = 89.9,
            ),
        )
    }

    @Test
    fun `fsync storage at the tier-0 ceiling is tier 1`() {
        // 90 MB/s is the exact cutoff: not < 90, so not Tier 0; but
        // below the Tier-2 cutoff (140 MB/s), so Tier 1.
        assertEquals(
            1,
            tier(
                listOf(camera(HardwareLevel.LEVEL_3, raw = true)),
                totalRamMb = 12288,
                storageWriteMBps = 90.0,
            ),
        )
    }

    @Test
    fun `mid-range fsync storage caps flagship at tier 2`() {
        // 200 MB/s is a typical mid-range UFS fsync number.
        assertEquals(
            2,
            tier(
                listOf(camera(HardwareLevel.LEVEL_3, raw = true)),
                totalRamMb = 12288,
                storageWriteMBps = 200.0,
            ),
        )
    }

    @Test
    fun `tier-2 storage boundary is calibrated for fsync`() {
        assertEquals(
            1,
            tier(
                listOf(camera(HardwareLevel.FULL, raw = true)),
                totalRamMb = 7100,
                storageWriteMBps = 139.9,
            ),
        )
        assertEquals(
            2,
            tier(
                listOf(camera(HardwareLevel.FULL, raw = true)),
                totalRamMb = 7100,
                storageWriteMBps = 140.0,
            ),
        )
    }

    @Test
    fun `tier-3 storage boundary is calibrated for fsync`() {
        assertEquals(
            2,
            tier(
                listOf(camera(HardwareLevel.LEVEL_3, raw = true)),
                totalRamMb = 12288,
                storageWriteMBps = 349.9,
            ),
        )
        assertEquals(
            3,
            tier(
                listOf(camera(HardwareLevel.LEVEL_3, raw = true)),
                totalRamMb = 12288,
                storageWriteMBps = 350.0,
            ),
        )
    }

    @Test
    fun `capable level3 raw device with mid-range fsync is not budget`() {
        // The exact regression: LEVEL_3 + RAW on a capable device whose
        // fsync probe reads ~180 MB/s must not be demoted to Tier 1.
        assertEquals(
            2,
            tier(
                listOf(camera(HardwareLevel.LEVEL_3, raw = true)),
                totalRamMb = 8192,
                storageWriteMBps = 180.0,
            ),
        )
    }

    @Test
    fun `zero storage sentinel never lowers the tier`() {
        // The benchmark's "not measured" default is 0.0; it must behave as
        // unknown, not as an infinitely slow disk.
        assertEquals(
            3,
            tier(
                listOf(camera(HardwareLevel.LEVEL_3, raw = true)),
                totalRamMb = 12288,
                storageWriteMBps = 0.0,
            ),
        )
    }

    @Test
    fun `negative or NaN storage sentinel never lowers the tier`() {
        assertEquals(
            3,
            tier(
                listOf(camera(HardwareLevel.LEVEL_3, raw = true)),
                totalRamMb = 12288,
                storageWriteMBps = -1.0,
            ),
        )
        assertEquals(
            3,
            tier(
                listOf(camera(HardwareLevel.LEVEL_3, raw = true)),
                totalRamMb = 12288,
                storageWriteMBps = Double.NaN,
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
                totalRamMb = 7100,
            ),
        )
    }
}
