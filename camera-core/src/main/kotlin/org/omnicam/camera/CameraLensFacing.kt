package org.omnicam.camera

import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalLensFacing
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
@OptIn(ExperimentalLensFacing::class)
fun CameraLensFacing.toCameraSelector(): CameraSelector = when (this) {
    CameraLensFacing.BACK -> CameraSelector.DEFAULT_BACK_CAMERA
    CameraLensFacing.FRONT -> CameraSelector.DEFAULT_FRONT_CAMERA
    CameraLensFacing.EXTERNAL ->
        CameraSelector.Builder().requireLensFacing(CameraSelector.LENS_FACING_EXTERNAL).build()
}

/**
 * Maps a CameraX `CameraSelector.LENS_FACING_*` constant to the domain enum. Unknown values
 * fall back to [CameraLensFacing.BACK] (the conservative default); the M2 profiler logs the
 * raw constant when this happens so unsupported hardware stays diagnosable.
 */
@OptIn(ExperimentalLensFacing::class)
fun lensFacingFromCameraX(value: Int): CameraLensFacing = when (value) {
    CameraSelector.LENS_FACING_BACK -> CameraLensFacing.BACK
    CameraSelector.LENS_FACING_FRONT -> CameraLensFacing.FRONT
    CameraSelector.LENS_FACING_EXTERNAL -> CameraLensFacing.EXTERNAL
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
