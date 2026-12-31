package org.omnicam.profiler

import org.omnicam.profiler.model.DeviceProfile

/**
 * Builds a fresh [DeviceProfile] by auditing Camera2 characteristics, RAM,
 * media performance class and OEM Extensions availability (M2).
 *
 * Implementations must never throw for missing hardware or platform quirks:
 * failures degrade to partial profile sections and are logged instead.
 * Call from an IO dispatcher — the audit touches Binder and CameraX init.
 */
interface DeviceCapabilityProfiler {
    suspend fun profile(): DeviceProfile
}
