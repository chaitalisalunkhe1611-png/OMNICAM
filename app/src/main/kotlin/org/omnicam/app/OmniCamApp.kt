package org.omnicam.app

import android.app.Application
import android.util.Log
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class OmniCamApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashSentinel.from(this).pendingProbe()?.let { probe ->
            Log.w(TAG, "Previous launch ended during probe '$probe'; feature can be blacklisted in M11.")
        }
    }

    private companion object {
        const val TAG = "OmniCamApp"
    }
}
