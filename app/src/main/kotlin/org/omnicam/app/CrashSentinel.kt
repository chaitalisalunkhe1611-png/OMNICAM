package org.omnicam.app

import android.content.Context
import android.content.SharedPreferences

/**
 * Synchronous crash sentinel for risky probes (see DESIGN.md section 7.3).
 * A probe writes its id with commit() before starting and clears it on success.
 * If the id is still present on the next launch, the probe can be blacklisted.
 */
class CrashSentinel(preferences: SharedPreferences) {
    fun beginProbe(probeId: String) {
        preferences.edit().putString(KEY_PENDING_PROBE, probeId).commit()
    }

    fun clear() {
        preferences.edit().remove(KEY_PENDING_PROBE).commit()
    }

    fun pendingProbe(): String? = preferences.getString(KEY_PENDING_PROBE, null)

    companion object {
        private const val PREFS_NAME = "omnicam_crash_sentinel"
        private const val KEY_PENDING_PROBE = "pending_probe"

        fun from(context: Context): CrashSentinel =
            CrashSentinel(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
    }
}
