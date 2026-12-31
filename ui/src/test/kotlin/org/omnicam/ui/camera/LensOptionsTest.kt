package org.omnicam.ui.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.omnicam.camera.CameraLensFacing
import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.profiler.model.HardwareLevel
import org.omnicam.profiler.model.LensFacing
import org.omnicam.profiler.model.LensLabel
import org.omnicam.profiler.model.SystemInfo

class LensOptionsTest {

    private fun camera(
        id: String,
        facing: LensFacing = LensFacing.BACK,
        label: LensLabel = LensLabel.WIDE,
        focal: Double = 24.0,
        isLogical: Boolean = false,
    ) = CameraSensorProfile(
        id = id,
        isLogical = isLogical,
        facing = facing,
        hardwareLevel = HardwareLevel.LEVEL_3,
        focalLength35mmEq = focal,
        lensLabel = label,
    )

    private fun profile(cameras: List<CameraSensorProfile>) = DeviceProfile(
        buildFingerprint = "google/tegu/tegu:17/XYZ/123:user/release-keys",
        profiledAtEpochMs = 1_700_000_000_000L,
        deviceTier = 3,
        system = SystemInfo(
            apiLevel = 36,
            mediaPerformanceClass = 35,
            totalRamMb = 12288,
            isLowRamDevice = false,
        ),
        cameras = cameras,
    )

    private fun tripleBackProfile() = profile(
        listOf(
            camera(id = "0", label = LensLabel.UW, focal = 13.0),
            camera(id = "1", label = LensLabel.WIDE, focal = 24.0),
            camera(id = "2", label = LensLabel.TELE, focal = 72.0),
            camera(id = "5", facing = LensFacing.FRONT, label = LensLabel.FRONT, focal = 25.0),
        ),
    )

    @Test
    fun tripleBack_yieldsThreeSortedPillsWithWideAsMain() {
        val options = lensOptionsFor(tripleBackProfile(), CameraLensFacing.BACK)

        assertEquals(listOf("0", "1", "2"), options.map { it.cameraId })
        assertEquals(listOf("0.5x", "1x", "3x"), options.map { it.pillLabel })
        assertEquals("1", options.mainOrFirst()?.cameraId)
        assertTrue(options.first { it.isMain }.zoomRatio == 1.0f)
        assertTrue(kotlin.math.abs(options[0].zoomRatio - (13.0 / 24.0).toFloat()) < 0.001f)
        assertTrue(kotlin.math.abs(options[2].zoomRatio - 3.0f) < 0.001f)
    }

    @Test
    fun frontFacing_yieldsSingleFrontPill() {
        val options = lensOptionsFor(tripleBackProfile(), CameraLensFacing.FRONT)

        assertEquals(1, options.size)
        assertEquals("5", options[0].cameraId)
        assertEquals("1x", options[0].pillLabel)
        assertTrue(options[0].isMain)
    }

    @Test
    fun logicalDuplicate_losesToPhysicalEntryForSameLabel() {
        val p = profile(
            listOf(
                camera(id = "0", label = LensLabel.WIDE, focal = 24.0, isLogical = true),
                camera(id = "1", label = LensLabel.WIDE, focal = 24.0),
                camera(id = "2", label = LensLabel.TELE, focal = 72.0),
            ),
        )

        val options = lensOptionsFor(p, CameraLensFacing.BACK)

        assertEquals(listOf("1", "2"), options.map { it.cameraId })
    }

    @Test
    fun noWideLabel_mainIsFocalClosestTo24mm() {
        val p = profile(
            listOf(
                camera(id = "0", label = LensLabel.UW, focal = 14.0),
                camera(id = "2", label = LensLabel.TELE, focal = 85.0),
            ),
        )

        val options = lensOptionsFor(p, CameraLensFacing.BACK)
        val main = options.mainOrFirst()

        assertEquals("0", main?.cameraId)
        assertEquals("1x", main?.pillLabel)
        // 85 / 14 = 6.07 -> "6.1x" caption (outside the near-integer band).
        assertEquals("6.1x", options[1].pillLabel)
    }

    @Test
    fun unknownFocalLength_excludedFromPills() {
        val p = profile(
            listOf(
                camera(id = "1", label = LensLabel.WIDE, focal = 24.0),
                camera(id = "2", label = LensLabel.TELE, focal = 0.0),
            ),
        )

        val options = lensOptionsFor(p, CameraLensFacing.BACK)

        assertEquals(listOf("1"), options.map { it.cameraId })
    }

    @Test
    fun duplicatePillLabels_macroLosesToUltrawide() {
        val p = profile(
            listOf(
                camera(id = "0", label = LensLabel.UW, focal = 13.0),
                camera(id = "1", label = LensLabel.WIDE, focal = 24.0),
                camera(id = "3", label = LensLabel.MACRO, focal = 13.0),
            ),
        )

        val options = lensOptionsFor(p, CameraLensFacing.BACK)

        assertEquals(listOf("0", "1"), options.map { it.cameraId })
        assertEquals(listOf("0.5x", "1x"), options.map { it.pillLabel })
    }

    @Test
    fun nullProfile_yieldsNoOptions() {
        assertEquals(emptyList<CameraLensOption>(), lensOptionsFor(null, CameraLensFacing.BACK))
    }

    @Test
    fun pillLabelFormatting_roundsNearIntegersAndKeepsDecimals() {
        assertEquals("1x", pillLabelFor(1.0f))
        assertEquals("3x", pillLabelFor(3.0f))
        assertEquals("0.6x", pillLabelFor(0.6f))
        assertEquals("2.5x", pillLabelFor(2.5f))
        assertEquals("0.5x", pillLabelFor(0.54f))
        assertEquals("2x", pillLabelFor(1.97f))
    }
}
