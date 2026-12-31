package org.omnicam.profiler

/**
 * Sequential storage write probe (DESIGN.md section 3, benchmark #2).
 * Returns the measured throughput in MiB/s, or null when the probe could not
 * run (no writable directory, IO error) — never an exception.
 */
interface StorageBenchmark {
    suspend fun measureWriteSpeedMBps(): Double?
}

/** Pure throughput math: MiB/s from bytes written and elapsed nanoseconds. */
internal fun writeSpeedMBps(bytesWritten: Long, elapsedNs: Long): Double {
    if (bytesWritten <= 0L || elapsedNs <= 0L) return 0.0
    val seconds = elapsedNs / 1_000_000_000.0
    return (bytesWritten / (1024.0 * 1024.0)) / seconds
}
