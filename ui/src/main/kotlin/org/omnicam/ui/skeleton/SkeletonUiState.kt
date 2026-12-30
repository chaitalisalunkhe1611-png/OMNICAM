package org.omnicam.ui.skeleton

import org.omnicam.profiler.DeviceProfileBuildPhase
import org.omnicam.profiler.model.DeviceEnvironment
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.ui.flavor.FlavorInfo

/** Top-level destinations (DESIGN.md section 6 navigation graph, M5 slice). */
enum class AppScreen {
    SCANNING,
    HOME,
    DIAGNOSTICS,
    CAMERA,
}

data class SkeletonUiState(
    val flavor: FlavorInfo,
    val environment: DeviceEnvironment? = null,
    val cameraPermissionGranted: Boolean = false,
    val isLoadingEnvironment: Boolean = false,
    /** Result of the hardware audit / cached profile; null until available. */
    val profile: DeviceProfile? = null,
    val isProfiling: Boolean = false,
    val profileError: String? = null,
    /** Current profile-build stage, mirrored from the repository for the scanning UI. */
    val buildPhase: DeviceProfileBuildPhase = DeviceProfileBuildPhase.IDLE,
    /** Active destination; starts at SCANNING until the cache check resolves. */
    val screen: AppScreen = AppScreen.SCANNING,
    /** False until the cold-start cache check finished (avoids a wrong first frame). */
    val startResolved: Boolean = false,
    /** Set by "Re-Benchmark Device"; consumed by the next scanning load. */
    val pendingForceRefresh: Boolean = false,
)
