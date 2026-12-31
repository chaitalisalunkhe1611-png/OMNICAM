package org.omnicam.camera

import androidx.camera.core.CameraSelector
import androidx.camera.core.LensFacing
import org.omnicam.profiler.model.LensFacing as ProfileLensFacing

/**
 * Domain lens-facing classification, decoupled from CameraX types so upper layers
 * (settings, UI) never import CameraX. Mapped to a [CameraSelector] only inside
 * :camera-core when binding use cases (M2).
 */
enum class CameraLensFacing {
    BACK,
    FRONT,
    EXTERNAL,
}

/** Converts this domain value into a CameraX [CameraSelector] for use-case binding. */
fun CameraLensFacing.toCameraSelector(): CameraSelector = when (this) {
    CameraLensFacing.BACK -> CameraSelector.DEFAULT_BACK_CAMERA
    CameraLensFacing.FRONT -> CameraSelector.DEFAULT_FRONT_CAMERA
    CameraLensFacing.EXTERNAL ->
        CameraSelector.Builder().requireLensFacing(LensFacing.EXTERNAL).build()
}

/**
 * Maps a CameraX [LensFacing] constant to the domain enum. Unknown values fall back
 * to [CameraLensFacing.BACK] (the conservative default); the M2 profiler logs the
 * raw constant when this happens so unsupported hardware stays diagnosable.
 */
fun lensFacingFromCameraX(value: Int): CameraLensFacing = when (value) {
    LensFacing.BACK -> CameraLensFacing.BACK
    LensFacing.FRONT -> CameraLensFacing.FRONT
    LensFacing.EXTERNAL -> CameraLensFacing.EXTERNAL
    else -> CameraLensFacing.BACK
}

/** Maps the persisted profiler facing (M2) onto the camera-core domain enum. */
fun ProfileLensFacing.toCameraLensFacing(): CameraLensFacing = when (this) {
    ProfileLensFacing.BACK -> CameraLensFacing.BACK
    ProfileLensFacing.FRONT -> CameraLensFacing.FRONT
    ProfileLensFacing.EXTERNAL -> CameraLensFacing.EXTERNAL
}

/** Maps the camera-core domain enum back onto the persisted profiler facing. */
fun CameraLensFacing.toProfileLensFacing(): ProfileLensFacing = when (this) {
    CameraLensFacing.BACK -> ProfileLensFacing.BACK
    CameraLensFacing.FRONT -> ProfileLensFacing.FRONT
    CameraLensFacing.EXTERNAL -> ProfileLensFacing.EXTERNAL
}
