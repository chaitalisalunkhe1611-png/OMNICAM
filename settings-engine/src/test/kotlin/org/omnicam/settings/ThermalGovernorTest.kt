package org.omnicam.settings

import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalGovernorTest {

    private class FakeThermalSampler(var sample: ThermalSample) : ThermalSampler {
        override fun sample(): ThermalSample = this.sample
    }

    @Test
    fun headroomForStatus_mapsStatusCodes() {
        assertEquals(0f, headroomForStatus(0), 0f)
        assertEquals(0.3f, headroomForStatus(1), 0f)
        assertEquals(0.7f, headroomForStatus(2), 0f)
        // SEVERE sits just above the engine's 0.95 step-down threshold.
        assertEquals(0.96f, headroomForStatus(3), 0f)
        // CRITICAL+ sits above the 1.0 tier-0 threshold.
        assertEquals(1.05f, headroomForStatus(4), 0f)
        assertEquals(1.05f, headroomForStatus(6), 0f)
    }

    @Test
    fun headroomFor_prefersAdpfValueAndFallsBackOnNullOrNaN() {
        assertEquals(0.5f, headroomFor(ThermalSample(0.5f, 3)), 0f)
        assertEquals(0.96f, headroomFor(ThermalSample(null, 3)), 0f)
        assertEquals(0.7f, headroomFor(ThermalSample(Float.NaN, 2)), 0f)
        assertEquals(0f, headroomFor(ThermalSample(null, 0)), 0f)
    }

    @Test
    fun governor_pollsEvery10SecondsAndStops() = runTest {
        val sampler = FakeThermalSampler(ThermalSample(0.2f, 0))
        val governor = ThermalGovernor(sampler, this)
        governor.start()
        runCurrent()
        assertEquals(0.2f, governor.thermalState.value.headroom, 0f)

        sampler.sample = ThermalSample(0.97f, 3)
        advanceTimeBy(DEFAULT_POLL_INTERVAL_MS)
        runCurrent()
        assertEquals(0.97f, governor.thermalState.value.headroom, 0f)
        assertEquals(3, governor.thermalState.value.status)

        governor.stop()
        sampler.sample = ThermalSample(0.1f, 0)
        advanceTimeBy(DEFAULT_POLL_INTERVAL_MS * 2)
        runCurrent()
        assertEquals(
            "stopped governor must not poll",
            0.97f,
            governor.thermalState.value.headroom,
            0f,
        )
    }

    @Test
    fun governor_startIsIdempotentAndUsesStatusFallback() = runTest {
        val sampler = FakeThermalSampler(ThermalSample(null, 4))
        val governor = ThermalGovernor(sampler, this)
        governor.start()
        governor.start()
        runCurrent()
        assertEquals(1.05f, governor.thermalState.value.headroom, 0f)
        governor.stop()
    }

    @Test
    fun memoryStateFor_limiterKillOrLowMemoryIsOverBudget() {
        val healthy = MemorySample(availableMemoryMb = 6000, totalMemoryMb = 12000)
        assertFalse(memoryStateFor(healthy, hadMemoryLimiterKill = false).isOverBudget)
        assertEquals(6000, memoryStateFor(healthy, hadMemoryLimiterKill = false).availableMemoryMb)
        assertTrue(memoryStateFor(healthy, hadMemoryLimiterKill = true).isOverBudget)

        val low = MemorySample(availableMemoryMb = 1000, totalMemoryMb = 12000)
        assertTrue(memoryStateFor(low, hadMemoryLimiterKill = false).isOverBudget)

        val unknown = MemorySample(availableMemoryMb = 0, totalMemoryMb = 0)
        assertFalse(memoryStateFor(unknown, hadMemoryLimiterKill = false).isOverBudget)
    }
}
