package org.omnicam.profiler

import org.omnicam.profiler.model.DeviceProfile

/**
 * On-disk cache for the audited [DeviceProfile] (DESIGN.md section 3, caching
 * strategy). Implementations never throw for missing/corrupt files: a cache
 * that cannot be read is simply a cache miss.
 */
interface DeviceProfileCache {
    /** Returns the cached profile, or null when absent or unreadable. */
    fun load(): DeviceProfile?

    /** Persists [profile] atomically; returns false (and logs) on failure. */
    fun save(profile: DeviceProfile): Boolean

    /** Removes any cached profile and stale temp files. */
    fun clear()
}

/**
 * Pure cache-validity rules (DESIGN.md section 3, invalidation triggers 1–3).
 * Trigger 4 (manual "Re-Benchmark Device") bypasses this policy entirely.
 */
object DeviceProfileCachePolicy {

    /**
     * A cached profile is valid only when the OS build fingerprint matches
     * (no OTA since the audit), the schema version is current, and the camera
     * count matches the live camera ID list. A null [currentCameraCount]
     * (camera service unavailable) skips the count check rather than forcing
     * a re-audit on every launch.
     */
    fun isValid(
        cached: DeviceProfile,
        currentFingerprint: String,
        currentCameraCount: Int?,
    ): Boolean {
        if (cached.buildFingerprint != currentFingerprint) return false
        if (cached.schemaVersion != DeviceProfile.CURRENT_SCHEMA_VERSION) return false
        if (currentCameraCount != null && cached.cameras.size != currentCameraCount) return false
        return true
    }

    fun needsReprofile(
        cached: DeviceProfile,
        currentFingerprint: String,
        currentCameraCount: Int?,
    ): Boolean = !isValid(cached, currentFingerprint, currentCameraCount)
}
