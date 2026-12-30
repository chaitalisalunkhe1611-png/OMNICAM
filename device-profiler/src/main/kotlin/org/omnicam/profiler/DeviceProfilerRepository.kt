package org.omnicam.profiler

import kotlinx.coroutines.flow.StateFlow
import org.omnicam.profiler.model.DeviceProfile

/**
 * Stages of a profile build, surfaced to the scanning UI (DESIGN.md section 6)
 * so the step label always reflects the real work in progress.
 */
enum class DeviceProfileBuildPhase {
    IDLE,
    READING_SENSORS,
    TESTING_STORAGE,
    BUILDING_PROFILE,
    DONE,
}

/**
 * Single source of truth for the [DeviceProfile] (DESIGN.md section 2).
 * Loads the cached profile when it is still valid; otherwise runs the
 * hardware audit plus the storage benchmark, merges the results (including
 * the final tier assignment) and persists the merged profile atomically.
 */
interface DeviceProfilerRepository {

    /** Latest known profile; null until the first load completes. */
    val profileFlow: StateFlow<DeviceProfile?>

    /** Current build stage for the scanning UI; [DeviceProfileBuildPhase.DONE] after a load. */
    val buildPhaseFlow: StateFlow<DeviceProfileBuildPhase>

    /**
     * Returns the cached profile when one exists and is still valid
     * (fingerprint / schema / camera-count checks), without auditing.
     * Used at cold start to skip the scanning screen on later launches.
     */
    suspend fun cachedProfileIfValid(): DeviceProfile?

    /**
     * Returns a valid profile, re-auditing only when the cache is missing,
     * stale (fingerprint / schema / camera-count changed) or [forceRefresh]
     * is set. Never throws for cache or benchmark failures.
     */
    suspend fun loadProfile(forceRefresh: Boolean = false): DeviceProfile

    /** Manual "Re-Benchmark Device": always re-audits. */
    suspend fun refresh(): DeviceProfile
}
