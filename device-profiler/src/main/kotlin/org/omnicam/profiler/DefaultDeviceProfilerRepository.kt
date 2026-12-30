package org.omnicam.profiler

import android.content.Context
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.profiler.model.DeviceTierCalculator
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Cache-first profile loading. A valid cache hit returns in a few
 * milliseconds (file read + JSON parse) with no camera audit and no
 * benchmark; a miss runs the M2 audit, measures storage write speed,
 * recomputes the tier with the real measurement, then atomically caches
 * the merged profile. When the storage probe fails, the stored value stays
 * `0.0` and the tier keeps its provisional (hardware-only) assignment.
 * [buildPhaseFlow] tracks each stage for the M5 scanning UI.
 *
 * The primary constructor takes plain collaborators plus a camera-count
 * provider lambda so the merge policy is JVM-unit-testable; the `@Inject`
 * secondary constructor wires the real `CameraManager` count for Android.
 */
@Singleton
class DefaultDeviceProfilerRepository internal constructor(
    private val profiler: DeviceCapabilityProfiler,
    private val cache: DeviceProfileCache,
    private val storageBenchmark: StorageBenchmark,
    private val environmentProvider: DeviceEnvironmentProvider,
    private val currentCameraCountProvider: () -> Int?,
) : DeviceProfilerRepository {

    @Inject
    constructor(
        profiler: DeviceCapabilityProfiler,
        cache: DeviceProfileCache,
        storageBenchmark: StorageBenchmark,
        environmentProvider: DeviceEnvironmentProvider,
        @ApplicationContext context: Context,
    ) : this(
        profiler = profiler,
        cache = cache,
        storageBenchmark = storageBenchmark,
        environmentProvider = environmentProvider,
        currentCameraCountProvider = { queryCameraCount(context) },
    )

    private val _profileFlow = MutableStateFlow<DeviceProfile?>(null)
    override val profileFlow: StateFlow<DeviceProfile?> = _profileFlow.asStateFlow()

    private val _buildPhaseFlow =
        MutableStateFlow(DeviceProfileBuildPhase.IDLE)
    override val buildPhaseFlow: StateFlow<DeviceProfileBuildPhase> =
        _buildPhaseFlow.asStateFlow()

    override suspend fun cachedProfileIfValid(): DeviceProfile? =
        withContext(Dispatchers.IO) {
            val cached = runCatching { cache.load() }.getOrNull() ?: return@withContext null
            if (isCacheValid(cached)) {
                _profileFlow.value = cached
                _buildPhaseFlow.value = DeviceProfileBuildPhase.DONE
                cached
            } else {
                null
            }
        }

    override suspend fun loadProfile(forceRefresh: Boolean): DeviceProfile =
        withContext(Dispatchers.IO) {
            val startedNs = System.nanoTime()

            val cached = if (forceRefresh) {
                null
            } else {
                runCatching { cache.load() }.getOrNull()
            }
            if (cached != null && isCacheValid(cached)) {
                val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000
                Log.d(
                    TAG,
                    "Loaded cached DeviceProfile in ${elapsedMs} ms " +
                        "(${cached.cameras.size} cameras, tier ${cached.deviceTier})."
                )
                _profileFlow.value = cached
                _buildPhaseFlow.value = DeviceProfileBuildPhase.DONE
                return@withContext cached
            }
            if (!forceRefresh) {
                Log.d(TAG, "No valid cached DeviceProfile; running fresh audit + storage probe.")
            }

            _buildPhaseFlow.value = DeviceProfileBuildPhase.READING_SENSORS
            val audited = profiler.profile()

            _buildPhaseFlow.value = DeviceProfileBuildPhase.TESTING_STORAGE
            val storageMBps = runCatching { storageBenchmark.measureWriteSpeedMBps() }
                .getOrNull()
                ?.takeIf { it > 0.0 }

            _buildPhaseFlow.value = DeviceProfileBuildPhase.BUILDING_PROFILE
            val merged = audited.copy(
                benchmarks = audited.benchmarks.copy(
                    storageWriteMBps = storageMBps ?: 0.0,
                ),
                deviceTier = DeviceTierCalculator.compute(
                    cameras = audited.cameras,
                    totalRamMb = audited.system.totalRamMb,
                    isLowRamDevice = audited.system.isLowRamDevice,
                    mediaPerformanceClass = audited.system.mediaPerformanceClass,
                    storageWriteMBps = storageMBps,
                ),
            )
            runCatching { cache.save(merged) }
            _profileFlow.value = merged
            _buildPhaseFlow.value = DeviceProfileBuildPhase.DONE
            val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000
            Log.d(TAG, "Fresh DeviceProfile built in ${elapsedMs} ms and cached (tier ${merged.deviceTier}).")
            merged
        }

    override suspend fun refresh(): DeviceProfile = loadProfile(forceRefresh = true)

    private fun isCacheValid(cached: DeviceProfile): Boolean =
        DeviceProfileCachePolicy.isValid(
            cached = cached,
            currentFingerprint = currentFingerprint(),
            currentCameraCount = currentCameraCountProvider(),
        )

    private fun currentFingerprint(): String =
        runCatching { environmentProvider.read().fingerprint }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: Build.FINGERPRINT.orEmpty()

    private companion object {
        const val TAG = "OmniCamProfiler"

        fun queryCameraCount(context: Context): Int? {
            val manager = runCatching {
                context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            }.getOrNull() ?: return null
            return runCatching { manager.cameraIdList.size }.getOrNull()
        }
    }
}
