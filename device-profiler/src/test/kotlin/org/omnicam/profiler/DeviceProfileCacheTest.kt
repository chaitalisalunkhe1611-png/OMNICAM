package org.omnicam.profiler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.profiler.model.HardwareLevel
import org.omnicam.profiler.model.LensFacing
import org.omnicam.profiler.model.LensLabel
import org.omnicam.profiler.model.SystemInfo

private fun cachedProfile(
    fingerprint: String = "fp-A",
    schemaVersion: Int = DeviceProfile.CURRENT_SCHEMA_VERSION,
    cameraCount: Int = 2,
): DeviceProfile = DeviceProfile(
    schemaVersion = schemaVersion,
    buildFingerprint = fingerprint,
    profiledAtEpochMs = 1_700_000_000_000L,
    deviceTier = 2,
    system = SystemInfo(
        apiLevel = 36,
        mediaPerformanceClass = 35,
        totalRamMb = 12288,
        isLowRamDevice = false,
    ),
    cameras = List(cameraCount) { index ->
        CameraSensorProfile(
            id = index.toString(),
            facing = LensFacing.BACK,
            hardwareLevel = HardwareLevel.FULL,
            focalLength35mmEq = 24.0,
            lensLabel = LensLabel.WIDE,
        )
    },
)

class DeviceProfileCachePolicyTest {

    @Test
    fun `matching fingerprint schema and count is valid`() {
        assertTrue(
            DeviceProfileCachePolicy.isValid(
                cached = cachedProfile(),
                currentFingerprint = "fp-A",
                currentCameraCount = 2,
            )
        )
        assertFalse(
            DeviceProfileCachePolicy.needsReprofile(
                cached = cachedProfile(),
                currentFingerprint = "fp-A",
                currentCameraCount = 2,
            )
        )
    }

    @Test
    fun `fingerprint change invalidates`() {
        assertFalse(
            DeviceProfileCachePolicy.isValid(
                cached = cachedProfile(fingerprint = "fp-A"),
                currentFingerprint = "fp-B",
                currentCameraCount = 2,
            )
        )
    }

    @Test
    fun `schema version change invalidates`() {
        assertFalse(
            DeviceProfileCachePolicy.isValid(
                cached = cachedProfile(schemaVersion = DeviceProfile.CURRENT_SCHEMA_VERSION + 1),
                currentFingerprint = "fp-A",
                currentCameraCount = 2,
            )
        )
    }

    @Test
    fun `camera count change invalidates`() {
        assertFalse(
            DeviceProfileCachePolicy.isValid(
                cached = cachedProfile(cameraCount = 2),
                currentFingerprint = "fp-A",
                currentCameraCount = 3,
            )
        )
    }

    @Test
    fun `unknown camera count skips the count check`() {
        assertTrue(
            DeviceProfileCachePolicy.isValid(
                cached = cachedProfile(cameraCount = 2),
                currentFingerprint = "fp-A",
                currentCameraCount = null,
            )
        )
    }

    @Test
    fun `empty camera list matches a camera-less device`() {
        assertTrue(
            DeviceProfileCachePolicy.isValid(
                cached = cachedProfile(cameraCount = 0),
                currentFingerprint = "fp-A",
                currentCameraCount = 0,
            )
        )
    }
}

class FileDeviceProfileCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newCache() = FileDeviceProfileCache(tempFolder.newFolder())

    @Test
    fun `save then load round trips the profile`() {
        val cache = newCache()
        val profile = cachedProfile()
        assertTrue(cache.save(profile))
        assertEquals(profile, cache.load())
    }

    @Test
    fun `missing cache file loads as null`() {
        assertNull(newCache().load())
    }

    @Test
    fun `corrupt cache file loads as null`() {
        val directory = tempFolder.newFolder()
        java.io.File(directory, "omnicam_device_profile.json").writeText("{ not json")
        assertNull(FileDeviceProfileCache(directory).load())
    }

    @Test
    fun `second save overwrites the first`() {
        val cache = newCache()
        val first = cachedProfile(fingerprint = "fp-A")
        val second = cachedProfile(fingerprint = "fp-B")
        assertTrue(cache.save(first))
        assertTrue(cache.save(second))
        assertEquals(second, cache.load())
    }

    @Test
    fun `clear removes the cached profile`() {
        val cache = newCache()
        assertTrue(cache.save(cachedProfile()))
        cache.clear()
        assertNull(cache.load())
    }
}
