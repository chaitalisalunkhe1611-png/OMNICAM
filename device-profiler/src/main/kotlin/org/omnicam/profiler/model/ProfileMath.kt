package org.omnicam.profiler.model

import kotlin.math.roundToInt

/**
 * Pure derivation helpers used by the hardware profiler. No Android types are
 * touched here, so every rule is covered by fast JVM unit tests.
 */
object ProfileMath {

    /** Full-frame width used for 35 mm-equivalent focal length conversion. */
    private const val FULL_FRAME_WIDTH_MM = 36.0

    /** Close-focus threshold (diopters) that marks a lens as macro-capable: 1 / 5 dpt = 20 cm. */
    const val MACRO_MIN_DIOPTERS = 5.0

    /** At/above this equivalent focal length a lens is a telephoto (2x and beyond). */
    const val TELE_MIN_EQ_MM = 40.0

    /** Below this equivalent focal length a rear lens is an ultra-wide. */
    const val UW_MAX_EQ_MM = 18.0

    /**
     * Converts a native focal length to its 35 mm equivalent:
     * `eq = focalMm * 36 / sensorWidthMm` (same horizontal field of view as full frame).
     * Returns `0.0` when no focal length was reported, and the native focal length
     * unchanged when the sensor width is unknown (best available approximation).
     * The result is rounded to one decimal so cached JSON stays stable.
     */
    fun focalLength35mmEquivalent(focalLengthMm: Double, sensorWidthMm: Double): Double {
        if (focalLengthMm <= 0.0) return 0.0
        if (sensorWidthMm <= 0.0) return focalLengthMm
        val equivalent = focalLengthMm * FULL_FRAME_WIDTH_MM / sensorWidthMm
        return (equivalent * 10).roundToInt() / 10.0
    }

    /**
     * Classifies a lens for the UI switcher pills.
     * Front lenses are always [LensLabel.FRONT]. A lens that focuses to 20 cm or
     * closer at telephoto lengths is labelled MACRO (dedicated macro lenses and
     * macro-capable telephotos); otherwise the label follows equivalent focal length.
     * An unknown focal length (`0.0`) defaults to WIDE, the most common main lens.
     */
    fun lensLabel(
        facing: LensFacing,
        focalLength35mmEq: Double,
        minFocusDistanceDiopters: Double,
    ): LensLabel {
        if (facing == LensFacing.FRONT) return LensLabel.FRONT
        if (minFocusDistanceDiopters >= MACRO_MIN_DIOPTERS && focalLength35mmEq >= TELE_MIN_EQ_MM) {
            return LensLabel.MACRO
        }
        return when {
            focalLength35mmEq > 0.0 && focalLength35mmEq < UW_MAX_EQ_MM -> LensLabel.UW
            focalLength35mmEq >= TELE_MIN_EQ_MM -> LensLabel.TELE
            else -> LensLabel.WIDE
        }
    }

    /**
     * Picks the RAW format to prefer for capture. Packed RAW12 wins over RAW10
     * (more dynamic range, still memory-efficient); the unpacked native
     * RAW_SENSOR format is the last resort (DESIGN.md §5 memory rules).
     */
    fun preferredRawFormat(available: Set<RawFormat>): RawFormat = when {
        RawFormat.RAW12 in available -> RawFormat.RAW12
        RawFormat.RAW10 in available -> RawFormat.RAW10
        RawFormat.RAW_SENSOR in available -> RawFormat.RAW_SENSOR
        else -> RawFormat.NONE
    }

    /**
     * Returns the largest `"WxH"` resolution string by pixel area; ties break to
     * the wider size. Returns null for an empty list. Sizes are `(width, height)`.
     */
    fun largestResolution(sizes: List<Pair<Int, Int>>): String? {
        val largest = sizes.maxWithOrNull(
            compareBy<Pair<Int, Int>> { it.first.toLong() * it.second.toLong() }
                .thenBy { it.first }
        ) ?: return null
        return "${largest.first}x${largest.second}"
    }

    /** Distinct, ascending frame-rate ceilings from `CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES` uppers. */
    fun distinctSortedFps(rangeUppers: List<Int>): List<Int> =
        rangeUppers.filter { it > 0 }.distinct().sorted()

    /** Converts a HAL stall duration from nanoseconds to milliseconds, clamped to a sane range. */
    fun stallDurationMs(stallNs: Long): Int = when {
        stallNs <= 0L -> 0
        stallNs >= Int.MAX_VALUE * 1_000_000L -> Int.MAX_VALUE
        else -> (stallNs / 1_000_000L).toInt()
    }

    /** Human-readable tier name used by the scanning summary and diagnostics (DESIGN.md §6). */
    fun tierLabel(tier: Int): String = when (tier) {
        0 -> "Entry"
        1 -> "Budget"
        2 -> "Mid-Range"
        3 -> "Flagship"
        else -> "Unknown"
    }
}
