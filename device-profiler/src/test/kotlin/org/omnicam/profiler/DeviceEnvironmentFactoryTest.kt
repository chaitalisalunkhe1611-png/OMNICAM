package org.omnicam.profiler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.omnicam.profiler.model.DeviceEnvironmentFactory

class DeviceEnvironmentFactoryTest {

    private fun create(
        apiLevel: Int = 36,
        totalMemBytes: Long = 512L * 1024 * 1024,
        mediaPerformanceClass: Int = 35,
        manufacturer: String = "Google",
        model: String = "Pixel 9",
    ) = DeviceEnvironmentFactory.create(
        fingerprint = "google/tegu/tegu:17/XYZ/123:user/release-keys",
        manufacturer = manufacturer,
        model = model,
        device = "tegu",
        apiLevel = apiLevel,
        totalMemBytes = totalMemBytes,
        isLowRamDevice = false,
        hasCameraHardware = true,
        mediaPerformanceClass = mediaPerformanceClass,
    )

    @Test
    fun `converts total memory bytes to megabytes`() {
        assertEquals(512, create().totalRamMb)
    }

    @Test
    fun `media performance class is reported on API 35 and above`() {
        assertEquals(35, create(apiLevel = 35).mediaPerformanceClass)
    }

    @Test
    fun `media performance class is forced to zero below API 35`() {
        assertEquals(0, create(apiLevel = 34).mediaPerformanceClass)
    }

    @Test
    fun `negative media performance class is clamped to zero`() {
        assertEquals(0, create(mediaPerformanceClass = -1).mediaPerformanceClass)
    }

    @Test
    fun `blank manufacturer and model become unknown`() {
        val env = create(manufacturer = " ", model = "")
        assertEquals("unknown", env.manufacturer)
        assertEquals("unknown", env.model)
    }

    @Test
    fun `summary contains model and API level`() {
        assertTrue(create().summary.contains("Pixel 9"))
        assertTrue(create().summary.contains("API 36"))
    }
}
