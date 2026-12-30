package org.omnicam.profiler

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.omnicam.profiler.model.DeviceProfile
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Stores the profile as pretty JSON in `filesDir/omnicam_device_profile.json`
 * (DESIGN.md section 3). Writes are atomic: serialize to a temp file in the
 * same directory, flush + fsync (`channel.force(true)`), then rename over the
 * target — a crash mid-write can never leave a truncated cache behind.
 * The primary constructor takes a plain [File] directory so the whole cache
 * is JVM-unit-testable without Android.
 */
@Singleton
class FileDeviceProfileCache internal constructor(
    private val directory: File,
) : DeviceProfileCache {

    @Inject
    constructor(@ApplicationContext context: Context) : this(File(context.filesDir))

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private val cacheFile: File get() = File(directory, FILE_NAME)
    private val tempFile: File get() = File(directory, TEMP_FILE_NAME)

    override fun load(): DeviceProfile? {
        val file = cacheFile
        if (!file.exists()) return null
        return runCatching {
            json.decodeFromString<DeviceProfile>(file.readText(Charsets.UTF_8))
        }.onFailure {
            Log.w(TAG, "Cached DeviceProfile unreadable; treating as missing.", it)
        }.getOrNull()
    }

    override fun save(profile: DeviceProfile): Boolean = runCatching {
        if (!directory.exists()) directory.mkdirs()
        val bytes = json.encodeToString(profile).toByteArray(Charsets.UTF_8)
        tempFile.outputStream().use { output ->
            output.write(bytes)
            output.flush()
            output.channel.force(true)
        }
        moveIntoPlace()
    }.onFailure {
        Log.w(TAG, "Failed to persist DeviceProfile cache.", it)
    }.getOrDefault(false)

    override fun clear() {
        runCatching {
            if (cacheFile.exists()) cacheFile.delete()
            if (tempFile.exists()) tempFile.delete()
        }
    }

    private fun moveIntoPlace(): Boolean {
        val target = cacheFile
        if (tempFile.renameTo(target)) return true
        // renameTo cannot overwrite an existing target on every filesystem;
        // fall back to delete-then-rename (still within the same directory).
        if (target.exists()) target.delete()
        return tempFile.renameTo(target)
    }

    private companion object {
        const val TAG = "OmniCamProfiler"
        const val FILE_NAME = "omnicam_device_profile.json"
        const val TEMP_FILE_NAME = "omnicam_device_profile.json.tmp"
    }
}
