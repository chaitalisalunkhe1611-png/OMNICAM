package org.omnicam.profiler.model

/**
 * OS-level facts collected on launch. M2 extends the profiler with per-camera
 * CameraCharacteristics data and the cached DeviceProfile JSON schema.
 */
data class DeviceEnvironment(
    val fingerprint: String,
    val manufacturer: String,
    val model: String,
    val device: String,
    val apiLevel: Int,
    val totalRamMb: Int,
    val mediaPerformanceClass: Int,
    val isLowRamDevice: Boolean,
    val hasCameraHardware: Boolean,
) {
    val summary: String
        get() = "$model • API $apiLevel • ${totalRamMb} MB RAM"
}

/** Pure mapper so environment normalization is unit-testable without an Android device. */
object DeviceEnvironmentFactory {
    const val MEDIA_PERFORMANCE_CLASS_API = 35
    private const val BYTES_PER_MB = 1024L * 1024L

    fun create(
        fingerprint: String,
        manufacturer: String,
        model: String,
        device: String,
        apiLevel: Int,
        totalMemBytes: Long,
        isLowRamDevice: Boolean,
        hasCameraHardware: Boolean,
        mediaPerformanceClass: Int,
    ): DeviceEnvironment = DeviceEnvironment(
        fingerprint = fingerprint.trim(),
        manufacturer = manufacturer.trim().ifEmpty { "unknown" },
        model = model.trim().ifEmpty { "unknown" },
        device = device.trim().ifEmpty { "unknown" },
        apiLevel = apiLevel,
        totalRamMb = (totalMemBytes / BYTES_PER_MB)
            .coerceIn(0L, Int.MAX_VALUE.toLong())
            .toInt(),
        mediaPerformanceClass = if (apiLevel >= MEDIA_PERFORMANCE_CLASS_API) {
            mediaPerformanceClass.coerceAtLeast(0)
        } else {
            0
        },
        isLowRamDevice = isLowRamDevice,
        hasCameraHardware = hasCameraHardware,
    )
}
