package org.omnicam.camera

import android.app.ActivityManager
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import org.omnicam.settings.MemorySample
import org.omnicam.settings.MemorySampler
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android [MemorySampler] backed by `ActivityManager.getMemoryInfo()`
 * (values in MB; `availMem` includes reclaimable cache, which
 * the governor's low-memory ratio accounts for).
 */
@Singleton
class AndroidMemorySampler @Inject constructor(
    @ApplicationContext private val context: Context,
) : MemorySampler {

    override fun sample(): MemorySample {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return MemorySample(availableMemoryMb = 0, totalMemoryMb = 0)
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        return MemorySample(
            availableMemoryMb = (info.availMem / BYTES_PER_MB).toInt(),
            totalMemoryMb = (info.totalMem / BYTES_PER_MB).toInt(),
        )
    }

    private companion object {
        const val BYTES_PER_MB = 1024L * 1024L
    }
}
