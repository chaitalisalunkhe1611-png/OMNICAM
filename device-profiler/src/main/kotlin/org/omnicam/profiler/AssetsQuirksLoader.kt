package org.omnicam.profiler

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reads the bundled `assets/device_quirks.json` (merged into the APK from
 * this library module). Any failure — missing asset, malformed JSON — logs
 * and degrades to an empty quirk list so profiling continues unaffected.
 */
@Singleton
class AssetsQuirksLoader @Inject constructor(
    @ApplicationContext private val context: Context,
) : QuirksLoader {

    override fun loadQuirks(): List<DeviceQuirk> {
        val text = runCatching {
            context.assets.open(ASSET_NAME).bufferedReader().use { it.readText() }
        }.onFailure {
            Log.w(TAG, "Failed to read $ASSET_NAME; continuing without quirks.", it)
        }.getOrNull() ?: return emptyList()

        return runCatching { parseQuirksJson(text) }
            .onFailure {
                Log.w(TAG, "Failed to parse $ASSET_NAME; continuing without quirks.", it)
            }
            .getOrDefault(emptyList())
    }

    private companion object {
        const val TAG = "OmniCamProfiler"
        const val ASSET_NAME = "device_quirks.json"
    }
}
