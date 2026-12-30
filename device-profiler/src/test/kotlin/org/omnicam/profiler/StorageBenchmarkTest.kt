package org.omnicam.profiler

import org.junit.Assert.assertEquals
import org.junit.Test

class StorageBenchmarkTest {

    @Test
    fun `32 MiB written in 200 ms measures 160 MiB per second`() {
        val bytes = 32L * 1024 * 1024
        assertEquals(160.0, writeSpeedMBps(bytes, 200_000_000L), 0.001)
    }

    @Test
    fun `throughput scales inversely with elapsed time`() {
        val bytes = 32L * 1024 * 1024
        assertEquals(320.0, writeSpeedMBps(bytes, 100_000_000L), 0.001)
        assertEquals(80.0, writeSpeedMBps(bytes, 400_000_000L), 0.001)
    }

    @Test
    fun `zero or negative inputs yield zero`() {
        assertEquals(0.0, writeSpeedMBps(0L, 1_000L), 0.001)
        assertEquals(0.0, writeSpeedMBps(1024L, 0L), 0.001)
        assertEquals(0.0, writeSpeedMBps(-1L, -1L), 0.001)
    }
}
