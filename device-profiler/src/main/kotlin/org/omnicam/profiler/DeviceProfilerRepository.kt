package org.omnicam.profiler

import kotlinx.coroutines.flow.StateFlow
import org.omnicam.profiler.model.DeviceProfile

/**
 * Single source of truth for the [DeviceProfile] (DESIGN.md section 2).
 * Loads the cached profile when it is still valid; otherwise runs the
 * hardware audit plus the storage benchmark, merges the results (including
 * the final tier assignment) and persists the merged profile atomically.
 */
interface DeviceProfilerRepository {

    /** Latest known profile; null until the first load completes. */
    val profileFlow: StateFlow<DeviceProfile?>

    /**
     * Returns a valid profile, re-auditing only when the cache is missing,
     * stale (fingerprint / schema / camera-count changed) or [forceRefresh]
     * is set. Never throws for cache or benchmark failures.
     */
    suspend fun loadProfile(forceRefresh: Boolean = false): DeviceProfile

    /** Manual "Re-Benchmark Device" (Settings, M5): always re-audits. */
    suspend fun refresh(): DeviceProfile
}
