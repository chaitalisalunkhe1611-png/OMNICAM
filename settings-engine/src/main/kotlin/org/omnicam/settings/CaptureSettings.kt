package org.omnicam.settings

/** How the flash should behave for a still capture. */
enum class FlashMode {
    OFF,
    ON,
    AUTO,
}

/**
 * User-facing still-photo settings. M3's decision engine turns these plus the
 * device profile into concrete CameraX capture configuration.
 */
data class CaptureSettings(
    val hdrEnabled: Boolean = false,
    val nightSightEnabled: Boolean = false,
    val flashMode: FlashMode = FlashMode.OFF,
) {
    /**
     * Returns a consistent copy: Night Sight captures a burst of frames in low
     * light, so a flash burst would defeat the exposure merge — flash is forced
     * off whenever Night Sight is on.
     */
    fun normalized(): CaptureSettings =
        if (nightSightEnabled && flashMode != FlashMode.OFF) {
            copy(flashMode = FlashMode.OFF)
        } else {
            this
        }
}
