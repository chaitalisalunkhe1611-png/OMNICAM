package org.omnicam.ui.skeleton

import org.omnicam.profiler.model.DeviceEnvironment
import org.omnicam.ui.flavor.FlavorInfo

data class SkeletonUiState(
    val flavor: FlavorInfo,
    val environment: DeviceEnvironment? = null,
    val cameraPermissionGranted: Boolean = false,
    val isLoadingEnvironment: Boolean = false,
)
