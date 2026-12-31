package org.omnicam.ml

/**
 * Coarse scene classification consumed by the settings engine (M9). The FOSS
 * flavor derives this from on-device CameraX metadata only; the Play flavor
 * may refine it with ML Kit, but the values passed upward are identical.
 */
enum class DetectedScene {
    DAYLIGHT,
    LOW_LIGHT,
    INDOOR,
    NIGHT,
}
