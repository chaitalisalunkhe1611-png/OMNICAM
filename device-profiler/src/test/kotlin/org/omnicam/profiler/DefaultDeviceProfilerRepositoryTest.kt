package org.omnicam.profiler

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.omnicam.profiler.model.BenchmarkResults
import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceEnvironment
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.profiler.model.HardwareLevel
import org.omnicam.profiler.model.LensFacing
import org.omnicam.profiler.model.LensLabel
import org.omnicam.profiler.model.SystemInfo

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultDeviceProfilerRepositoryTest {

    private class FakeProfiler(
        private val result: DeviceProfile,
    ) : DeviceCapabilityProfiler {
        var calls = 0

        override suspend fun profile(): DeviceProfile {
            calls++
            return result
        }
    }

    private class FakeCache(
        var stored: DeviceProfile? = null,
    ) : DeviceProfileCache {
        var saves = 0

        override fun load(): DeviceProfile? = stored

        override fun save(profile: DeviceProfile): Boolean {
            stored = profile
            saves++
            return true
        }

        override fun clear() {
            stored = null
        }
    }

    private class FakeBenchmark(
        var result: Double?,
    ) : StorageBenchmark {
        var calls = 0

        override suspend fun measureWriteSpeedMBps(): Double? {
            calls++
            return result
        }
    }

    private class FakeEnvironmentProvider(
        private val fingerprint: String,
    ) : DeviceEnvironmentProvider {
        override fun read(): DeviceEnvironment = DeviceEnvironment(
            fingerprint = fingerprint,
            manufacturer = "Google",
            model = "Pixel 9",
            device = "tegu",
            apiLevel = 36,
            totalRamMb = 12288,
            mediaPerformanceClass = 35,
            isLowRamDevice = false,
            hasCameraHardware = true,
        )
    }

    /** Flagship-shaped audit: LEVEL_3 + RAW, 12 GB RAM — tier 3 unless storage says otherwise. */
    private fun auditedProfile(
        fingerprint: String = "fp-A",
        tier: Int = 1,
    ) = DeviceProfile(
        buildFingerprint = fingerprint,
        profiledAtEpochMs = 1_700_000_000_000L,
        deviceTier = tier,
        system = SystemInfo(
            apiLevel = 36,
            mediaPerformanceClass = 35,
            totalRamMb = 12288,
            isLowRamDevice = false,
        ),
        benchmarks = BenchmarkResults(),
        cameras = listOf(
            CameraSensorProfile(
                id = "0",
                facing = LensFacing.BACK,
                hardwareLevel = HardwareLevel.LEVEL_3,
                focalLength35mmEq = 24.0,
                lensLabel = LensLabel.WIDE,
                supportsRaw = true,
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

    private fun repository(
        profiler: FakeProfiler,
        cache: FakeCache,
        benchmark: FakeBenchmark,
        fingerprint: String = "fp-A",
        cameraCount: Int? = 2,
    ) = DefaultDeviceProfilerRepository(
        profiler = profiler,
        cache = cache,
        storageBenchmark = benchmark,
        environmentProvider = FakeEnvironmentProvider(fingerprint),
        currentCameraCountProvider = { cameraCount },
    )

    @Test
    fun `cache miss audits benchmarks merges and saves`() = runTest {
        val profiler = FakeProfiler(auditedProfile(tier = 1))
        val cache = FakeCache()
        val benchmark = FakeBenchmark(900.0)
        val repository = repository(profiler, cache, benchmark)

        val result = repository.loadProfile()

        assertEquals(1, profiler.calls)
        assertEquals(1, benchmark.calls)
        assertEquals(900.0, result.benchmarks.storageWriteMBps, 0.001)
        // Provisional tier 1 is recomputed with the real storage measurement.
        assertEquals(3, result.deviceTier)
        assertEquals(result, cache.stored)
        assertEquals(1, cache.saves)
        assertEquals(result, repository.profileFlow.value)
    }

    @Test
    fun `valid cache hit skips audit and benchmark`() = runTest {
        val cached = auditedProfile(tier = 3)
        val profiler = FakeProfiler(auditedProfile())
        val cache = FakeCache(stored = cached)
        val benchmark = FakeBenchmark(900.0)
        val repository = repository(profiler, cache, benchmark)

        val result = repository.loadProfile()

        assertEquals(cached, result)
        assertEquals(0, profiler.calls)
        assertEquals(0, benchmark.calls)
        assertEquals(0, cache.saves)
        assertEquals(cached, repository.profileFlow.value)
    }

    @Test
    fun `fingerprint change re-audits`() = runTest {
        val profiler = FakeProfiler(auditedProfile(fingerprint = "fp-B"))
        val cache = FakeCache(stored = auditedProfile(fingerprint = "fp-A"))
        val repository = repository(
            profiler,
            cache,
            FakeBenchmark(900.0),
            fingerprint = "fp-B",
        )

        repository.loadProfile()

        assertEquals(1, profiler.calls)
    }

    @Test
    fun `camera count change re-audits`() = runTest {
        val profiler = FakeProfiler(auditedProfile())
        val cache = FakeCache(stored = auditedProfile())
        val repository = repository(
            profiler,
            cache,
            FakeBenchmark(900.0),
            cameraCount = 3,
        )

        repository.loadProfile()

        assertEquals(1, profiler.calls)
    }

    @Test
    fun `force refresh re-audits even with a valid cache`() = runTest {
        val profiler = FakeProfiler(auditedProfile())
        val cache = FakeCache(stored = auditedProfile(tier = 3))
        val repository = repository(profiler, cache, FakeBenchmark(900.0))

        repository.loadProfile(forceRefresh = true)

        assertEquals(1, profiler.calls)
    }

    @Test
    fun `refresh always re-audits`() = runTest {
        val profiler = FakeProfiler(auditedProfile())
        val cache = FakeCache(stored = auditedProfile(tier = 3))
        val repository = repository(profiler, cache, FakeBenchmark(900.0))

        repository.refresh()

        assertEquals(1, profiler.calls)
    }

    @Test
    fun `failed benchmark keeps zero storage and provisional tier`() = runTest {
        val profiler = FakeProfiler(auditedProfile(tier = 1))
        val cache = FakeCache()
        val benchmark = FakeBenchmark(null)
        val repository = repository(profiler, cache, benchmark)

        val result = repository.loadProfile()

        assertEquals(0.0, result.benchmarks.storageWriteMBps, 0.001)
        // Unknown storage must not drag a flagship-shaped audit down to tier 0.
        assertEquals(3, result.deviceTier)
        assertEquals(result, cache.stored)
    }

    @Test
    fun `slow measured storage recomputes tier down`() = runTest {
        // Storage below 90 MB/s (the fsync-calibrated tier-0 floor)
        // drags a flagship-shaped audit down to tier 0.
        // VERIFICATION: CI runs testFossDebugUnitTest; this test must pass
        // with the 90.0 MB/s threshold (STORAGE_TIER0_MAX_MBPS).
        val profiler = FakeProfiler(auditedProfile(tier = 3))
        val cache = FakeCache()
        val benchmark = FakeBenchmark(80.0)
        val repository = repository(profiler, cache, benchmark)

        val result = repository.loadProfile()

        assertEquals(80.0, result.benchmarks.storageWriteMBps, 0.001)
        assertEquals(0, result.deviceTier)
    }

    @Test
    fun `profile flow starts empty`() {
        val repository = repository(
            FakeProfiler(auditedProfile()),
            FakeCache(),
            FakeBenchmark(900.0),
        )
        assertNull(repository.profileFlow.value)
    }

    @Test
    fun `cachedProfileIfValid returns the cached profile`() = runTest {
        val cached = auditedProfile(tier = 3)
        val profiler = FakeProfiler(auditedProfile())
        val repository = repository(profiler, FakeCache(stored = cached), FakeBenchmark(900.0))

        assertEquals(cached, repository.cachedProfileIfValid())
        assertEquals(0, profiler.calls)
    }

    @Test
    fun `cachedProfileIfValid rejects a stale fingerprint`() = runTest {
        val repository = repository(
            FakeProfiler(auditedProfile(fingerprint = "fp-B")),
            FakeCache(stored = auditedProfile(fingerprint = "fp-A")),
            FakeBenchmark(900.0),
            fingerprint = "fp-B",
        )

        assertNull(repository.cachedProfileIfValid())
    }

    @Test
    fun `cachedProfileIfValid returns null without a cache`() = runTest {
        val repository = repository(
            FakeProfiler(auditedProfile()),
            FakeCache(),
            FakeBenchmark(900.0),
        )

        assertNull(repository.cachedProfileIfValid())
    }

    @Test
    fun `build phase reaches DONE after a fresh load`() = runTest {
        val repository = repository(
            FakeProfiler(auditedProfile()),
            FakeCache(),
            FakeBenchmark(900.0),
        )

        repository.loadProfile()

        assertEquals(DeviceProfileBuildPhase.DONE, repository.buildPhaseFlow.value)
    }

    @Test
    fun `build phase reaches DONE after a cache hit`() = runTest {
        val repository = repository(
            FakeProfiler(auditedProfile()),
            FakeCache(stored = auditedProfile(tier = 3)),
            FakeBenchmark(900.0),
        )

        repository.loadProfile()

        assertEquals(DeviceProfileBuildPhase.DONE, repository.buildPhaseFlow.value)
    }
}

