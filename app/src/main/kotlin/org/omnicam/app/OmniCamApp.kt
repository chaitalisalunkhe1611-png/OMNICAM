package org.omnicam.app

import android.app.Application
import android.util.Log
import dagger.hilt.android.HiltAndroidApp
import org.omnicam.camera.CrashSentinel

@HiltAndroidApp
class OmniCamApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Crash-sentinel guard (DESIGN.md section 7.3): a still-pending probe
        // means the previous process died inside a risky operation; blacklist
        // that feature for this build fingerprint so it is skipped from now on.
        CrashSentinel.from(this).resolvePendingProbe()?.let { probe ->
            Log.w(TAG, "Previous launch crashed during '$probe'; blacklisted for this fingerprint.")
        }
    }

    private companion object {
        const val TAG = "OmniCamApp"
    }
}
