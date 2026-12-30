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
 *    `LEGACY`, the device is low-RAM, total RAM is ≤ 4 GB, or a measured storage
 *    write speed is below 150 MB/s.
 * 2. **Tier 3** when the strongest camera is `LEVEL_3` + RAW (or the media
 *    performance class is ≥ 34), RAM is ≥ 8 GB, and measured storage (when
 *    known) exceeds 800 MB/s.
 * 3. **Tier 2** when the strongest camera is `FULL`/`LEVEL_3` + RAW, RAM is
 *    ≥ 6 GB, and measured storage (when known) exceeds 250 MB/s.
 * 4. **Tier 1** otherwise.
 *
 * [storageWriteMBps] is null during the M2 hardware audit (the storage probe
 * lands in M3); an unknown value never lowers the tier by itself, so the M2
 * tier is provisional and is recomputed with the real measurement in M3.
 */
object DeviceTierCalculator {

    private const val TIER0_MAX_RAM_MB = 4096
    private const val TIER2_MIN_RAM_MB = 6144
    private const val TIER3_MIN_RAM_MB = 8192
    private const val TIER3_MIN_MEDIA_PERFORMANCE_CLASS = 34
    private const val TIER0_MAX_STORAGE_MBPS = 150.0
    private const val TIER2_MIN_STORAGE_MBPS = 250.0
    private const val TIER3_MIN_STORAGE_MBPS = 800.0

    fun compute(
        cameras: List<CameraSensorProfile>,
        totalRamMb: Int,
        isLowRamDevice: Boolean,
        mediaPerformanceClass: Int,
        storageWriteMBps: Double?,
    ): Int {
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
            (storageWriteMBps != null && storageWriteMBps < TIER0_MAX_STORAGE_MBPS)
        ) {
            return 0
        }

        val flagshipHal = (bestRank >= HardwareLevel.LEVEL_3.tierRank && strongest.supportsRaw) ||
            mediaPerformanceClass >= TIER3_MIN_MEDIA_PERFORMANCE_CLASS
        if (
            flagshipHal &&
            totalRamMb >= TIER3_MIN_RAM_MB &&
            (storageWriteMBps == null || storageWriteMBps > TIER3_MIN_STORAGE_MBPS)
        ) {
            return 3
        }

        val strongHal = bestRank >= HardwareLevel.FULL.tierRank && strongest.supportsRaw
        if (
            strongHal &&
            totalRamMb >= TIER2_MIN_RAM_MB &&
            (storageWriteMBps == null || storageWriteMBps > TIER2_MIN_STORAGE_MBPS)
        ) {
            return 2
        }

        return 1
    }
}
