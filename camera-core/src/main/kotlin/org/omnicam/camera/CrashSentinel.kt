package org.omnicam.camera

import android.content.Context
import android.content.SharedPreferences
import android.os.Build

/**
 * Synchronous crash sentinel for risky operations (DESIGN.md section 7.3).
 * A risky path writes its probe id with `commit()` before starting and
 * clears it on success. If the id is still present on the next launch the
 * process died inside that operation, so [resolvePendingProbe] permanently
 * blacklists the feature **for the current `Build.FINGERPRINT`** — OTA
 * updates can re-enable it. Blacklisted paths are skipped gracefully.
 */
class CrashSentinel(private val preferences: SharedPreferences) {

    fun beginProbe(probeId: String) {
        preferences.edit().putString(KEY_PENDING_PROBE, probeId).commit()
    }

    fun clear() {
        preferences.edit().remove(KEY_PENDING_PROBE).commit()
    }

    fun pendingProbe(): String? = preferences.getString(KEY_PENDING_PROBE, null)

    /** Permanently disables [probeId] for [fingerprint] (default: this build). */
    fun blacklist(probeId: String, fingerprint: String = currentFingerprint()) {
        preferences.edit().putBoolean(blacklistKey(probeId, fingerprint), true).commit()
    }

    /** True when [probeId] crashed before on [fingerprint] and must be skipped. */
    fun isBlacklisted(probeId: String, fingerprint: String = currentFingerprint()): Boolean =
        preferences.getBoolean(blacklistKey(probeId, fingerprint), false)

    /**
     * Launch-time recovery: if a probe was still pending, the previous
     * process died inside it — blacklist it for this fingerprint and clear
     * the pending marker. Returns the blacklisted probe id, or null.
     */
    fun resolvePendingProbe(fingerprint: String = currentFingerprint()): String? {
        val pending = pendingProbe() ?: return null
        blacklist(pending, fingerprint)
        clear()
        return pending
    }

    companion object {
        private const val PREFS_NAME = "omnicam_crash_sentinel"
        private const val KEY_PENDING_PROBE = "pending_probe"
        private const val KEY_BLACKLIST_PREFIX = "blacklisted_"

        fun from(context: Context): CrashSentinel =
            CrashSentinel(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))

        fun currentFingerprint(): String = Build.FINGERPRINT.orEmpty()

        /** Storage key for a (probe, fingerprint) blacklist entry. */
        internal fun blacklistKey(probeId: String, fingerprint: String): String =
            KEY_BLACKLIST_PREFIX + probeId + "_" + fingerprint
    }
}
