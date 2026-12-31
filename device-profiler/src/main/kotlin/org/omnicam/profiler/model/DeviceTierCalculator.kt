package org.omnicam.profiler.model

/** Capability rank used to find a device's strongest camera. EXTERNAL ranks with LIMITED. */
val HardwareLevel.tierRank: Int
    get() = when (this) {
        HardwareLevel.LEGACY -> 0
        HardwareLevel.LIMITED -> 1
        HardwareLevel.EXTERNAL -> 1
        HardwareLevel.FULL -> 2
        HardwareLevel.LEVEL_3 -> 3
    }

/**
 * Assigns the device tier (0 Entry … 3 Flagship) from DESIGN.md section 4.
 *
 * Rules, applied in order:
 * 1. **Tier 0** when no camera was audited, the strongest built-in camera is
 *    `LEGACY`, the device is low-RAM, total usable RAM is ≤ 3600 MB, or a
 *    measured storage write speed is below 90 MB/s.
 * 2. **Tier 3** when the strongest camera is `LEVEL_3` + RAW (or the media
 *    performance class is ≥ 34), usable RAM is ≥ 6900 MB, and measured
 *    storage (when known) exceeds 350 MB/s.
 * 3. **Tier 2** when the strongest camera is `FULL`/`LEVEL_3` + RAW, usable
 *    RAM is ≥ 5120 MB, and measured storage (when known) exceeds 140 MB/s.
 * 4. **Tier 1** otherwise.
 *
 * [storageWriteMBps] is null during the M2 hardware audit (the storage probe
 * lands in M3); an unknown value never lowers the tier by itself, so the M2
 * tier is provisional and is recomputed with the real measurement in M3.
 * Non-positive or NaN measurements are treated as unknown (the probe's
 * `0.0` "not measured" sentinel must never force Tier 0).
 *
 * ## Physical vs usable RAM calibration (device-agnostic)
 *
 * `ActivityManager.MemoryInfo.totalMem` reports *kernel-usable* RAM, which
 * is typically 10–15% below the advertised physical RAM (the kernel reserves
 * memory for the GPU, display, camera and other carve-outs). Real-world
 * usable values are roughly: 4 GB phone → ~3600 MB, 6 GB → ~5200–5600 MB,
 * 8 GB → ~7000–7400 MB, 12 GB → ~10500–11500 MB. Comparing usable RAM
 * against physical-RAM thresholds (8192/6144/4096) therefore made Tier 3
 * unreachable on genuine 8 GB phones and penalized genuine 6 GB phones.
 * The thresholds below are calibrated to usable RAM so every physical
 * class maps to its intended tier on any OEM's HAL.
 *
 * ## fsync storage calibration (device-agnostic)
 *
 * [org.omnicam.profiler.AndroidStorageBenchmark] measures 32 MiB *through*
 * `channel.force(true)` (full synchronous data+metadata flush), so the
 * number is the flash's honest sustained write speed, not page-cache
 * speed. Real mid-range UFS storage legitimately measures ~150–220 MB/s
 * through fsync; only flagship UFS 3.x/4.x parts exceed ~350 MB/s. The
 * previous 250/800 MB/s thresholds misclassified capable LEVEL_3 + RAW
 * devices as Tier 1 (Budget). The thresholds below match realistic
 * Android flash performance across eMMC/UFS generations.
 */
object DeviceTierCalculator {

    // Usable-RAM thresholds (see physical-vs-usable rationale above).
    private const val TIER0_MAX_RAM_MB = 3600
    private const val TIER2_MIN_RAM_MB = 5120
    private const val TIER3_MIN_RAM_MB = 6900
    private const val TIER3_MIN_MEDIA_PERFORMANCE_CLASS = 34

    // fsync-throughput thresholds (see fsync calibration above).
    private const val TIER0_MAX_STORAGE_MBPS = 90.0
    private const val TIER2_MIN_STORAGE_MBPS = 140.0
    private const val TIER3_MIN_STORAGE_MBPS = 350.0

    fun compute(
        cameras: List<CameraSensorProfile>,
        totalRamMb: Int,
        isLowRamDevice: Boolean,
        mediaPerformanceClass: Int,
        storageWriteMBps: Double?,
    ): Int {
        // Sanitize the storage measurement: 0.0/negative/NaN means "probe
        // failed or not run yet" (BenchmarkResults default), never "the
        // flash is infinitely slow". Unknown storage never lowers the tier.
        val measuredStorageMBps = storageWriteMBps?.takeIf { it > 0.0 && !it.isNaN() }
        if (cameras.isEmpty()) return 0

        // External (e.g. USB) cameras never raise the tier above their built-in peers.
        val builtIn = cameras.filter { it.facing != LensFacing.EXTERNAL }.ifEmpty { cameras }
        val strongest = builtIn.maxWithOrNull(
            compareBy<CameraSensorProfile> { it.hardwareLevel.tierRank }
                .thenBy { it.supportsRaw }
        ) ?: return 0
        val bestRank = strongest.hardwareLevel.tierRank

        if (
            bestRank == HardwareLevel.LEGACY.tierRank ||
            isLowRamDevice ||
            totalRamMb <= TIER0_MAX_RAM_MB ||
            (measuredStorageMBps != null && measuredStorageMBps < TIER0_MAX_STORAGE_MBPS)
        ) {
            return 0
        }

        val flagshipHal = (bestRank >= HardwareLevel.LEVEL_3.tierRank && strongest.supportsRaw) ||
            mediaPerformanceClass >= TIER3_MIN_MEDIA_PERFORMANCE_CLASS
        if (
            flagshipHal &&
            totalRamMb >= TIER3_MIN_RAM_MB &&
            (measuredStorageMBps == null || measuredStorageMBps >= TIER3_MIN_STORAGE_MBPS)
        ) {
            return 3
        }

        val strongHal = bestRank >= HardwareLevel.FULL.tierRank && strongest.supportsRaw
        if (
            strongHal &&
            totalRamMb >= TIER2_MIN_RAM_MB &&
            (measuredStorageMBps == null || measuredStorageMBps >= TIER2_MIN_STORAGE_MBPS)
        ) {
            return 2
        }

        return 1
    }
}
