package org.omnicam.profiler

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import org.omnicam.profiler.model.DeviceEnvironment
import org.omnicam.profiler.model.DeviceEnvironmentFactory
import javax.inject.Inject
import javax.inject.Singleton

/** Null-safe, API-gated reader for OS facts. Never throws on missing hardware or services. */
@Singleton
class AndroidDeviceEnvironmentProvider @Inject constructor(
    @ApplicationContext private val context: Context,
) : DeviceEnvironmentProvider {

    override fun read(): DeviceEnvironment {
        val activityManager = runCatching {
            context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        }.getOrNull()

        val memoryInfo = ActivityManager.MemoryInfo().also { info ->
            runCatching { activityManager?.getMemoryInfo(info) }
        }

        val mediaPerformanceClass = if (
            Build.VERSION.SDK_INT >= DeviceEnvironmentFactory.MEDIA_PERFORMANCE_CLASS_API
        ) {
            Build.VERSION.MEDIA_PERFORMANCE_CLASS
        } else {
            0
        }

        val hasCamera = runCatching {
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        }.getOrDefault(false)

        val isLowRamDevice = runCatching {
            activityManager?.isLowRamDevice
        }.getOrNull() ?: false

        return DeviceEnvironmentFactory.create(
            fingerprint = Build.FINGERPRINT.orEmpty(),
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            device = Build.DEVICE.orEmpty(),
            apiLevel = Build.VERSION.SDK_INT,
            totalMemBytes = memoryInfo.totalMem,
            isLowRamDevice = isLowRamDevice,
            hasCameraHardware = hasCamera,
            mediaPerformanceClass = mediaPerformanceClass,
        )
    }
}
