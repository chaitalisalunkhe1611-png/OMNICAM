package org.omnicam.camera

import kotlin.math.ln
import kotlin.math.pow

/**
 * Manual (Pro) capture state pushed onto the running session via
 * Camera2Interop V2 (M10). Defaults describe "everything automatic":
 * AE/AF/AWB all on, no manual keys set.
 */
data class ManualControlState(
    /** True when ISO + shutter are pinned (AE off). */
    val exposureManual: Boolean = false,
    /** ISO sensitivity (only applied when [exposureManual]). */
    val iso: Int = 100,
    /** Exposure time in nanoseconds (only applied when [exposureManual]). */
    val shutterNs: Long = 8_000_000L,
    /** True when focus distance is pinned (AF off). */
    val focusManual: Boolean = false,
    /** Focus distance in diopters, 0 = infinity (only when [focusManual]). */
    val focusDistanceDiopters: Float = 0f,
    /** True when white-balance gains are pinned (AWB off). */
    val wbManual: Boolean = false,
    /** Assumed illuminant temperature in Kelvin (only when [wbManual]). */
    val wbKelvin: Int = 5500,
)

/**
 * Converts an assumed illuminant temperature into color-correction gains
 * `[R, G_even, G_odd, B]` (green even/odd equal, normalized to 1.0).
 *
 * The illuminant color is approximated with the well-known Tanner Helland
 * temperature→RGB model, then inverted and normalized so that neutralizing
 * a warm (low-K) light boosts blue and cuts red, and vice versa for cool
 * (high-K) light. Gains are clamped to a HAL-safe range. This is an
 * approximation — accurate device WB needs per-device calibration data,
 * which Camera2Interop does not expose.
 */
internal fun kelvinToCorrectionGains(kelvin: Int): FloatArray {
    val clamped = kelvin.coerceIn(MIN_KELVIN, MAX_KELVIN)
    val t = clamped / 100.0

    val redLight = if (t <= 66.0) {
        255.0
    } else {
        (329.698727446 * (t - 60.0).pow(-0.1332047592)).coerceIn(0.0, 255.0)
    }
    val greenLight = if (t <= 66.0) {
        (99.4708025861 * ln(t) - 161.1195681661).coerceIn(0.0, 255.0)
    } else {
        (288.1221695283 * (t - 60.0).pow(-0.0755148492)).coerceIn(0.0, 255.0)
    }
    val blueLight = when {
        t >= 66.0 -> 255.0
        t <= 19.0 -> 0.0
        else -> (138.5177312231 * ln(t - 10.0) - 305.0447927307).coerceIn(0.0, 255.0)
    }

    // Invert the illuminant and normalize on green.
    val safeGreen = greenLight.coerceAtLeast(1.0)
    val gainR = (safeGreen / redLight.coerceAtLeast(1.0)).toFloat().coerceIn(MIN_GAIN, MAX_GAIN)
    val gainB = (safeGreen / blueLight.coerceAtLeast(1.0)).toFloat().coerceIn(MIN_GAIN, MAX_GAIN)
    return floatArrayOf(gainR, 1.0f, 1.0f, gainB)
}

internal const val MIN_KELVIN = 1000
internal const val MAX_KELVIN = 25000

private const val MIN_GAIN = 0.3f
private const val MAX_GAIN = 3.0f
