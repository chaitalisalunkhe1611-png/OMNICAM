package org.omnicam.ui.skeleton

import org.omnicam.profiler.model.DeviceEnvironment
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.ui.flavor.FlavorInfo

data class SkeletonUiState(
    val flavor: FlavorInfo,
    val environment: DeviceEnvironment? = null,
    val cameraPermissionGranted: Boolean = false,
    val isLoadingEnvironment: Boolean = false,
    /** Result of the M2 hardware audit; null until the audit finishes. */
    val profile: DeviceProfile? = null,
    val isProfiling: Boolean = false,
    val profileError: String? = null,
)
