package org.omnicam.profiler

import android.app.ActivityManager
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.CamcorderProfile
import android.media.EncoderProfiles
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.omnicam.profiler.model.BenchmarkResults
import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.profiler.model.DeviceTierCalculator
import org.omnicam.profiler.model.HardwareLevel
import org.omnicam.profiler.model.LensFacing
import org.omnicam.profiler.model.OemExtension
import org.omnicam.profiler.model.ProfileMath
import org.omnicam.profiler.model.RawFormat
import org.omnicam.profiler.model.SystemInfo
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reads the safe `CameraCharacteristics` keys listed in DESIGN.md section 3
 * for every camera ID, cross-checked with capabilities, and assembles a
 * [DeviceProfile]. Every single read is null-safe and wrapped so one broken
 * HAL key can never abort the audit; unknown values fall back conservatively
 * and are logged. The finished profile is printed to logcat as pretty JSON
 * (tag `OmniCamProfiler`) — the M2 verification step.
 *
 * Benchmark fields stay at their defaults here: the storage probe and the
 * on-disk JSON cache land in M3, the quirks database in M4.
 */
@Singleton
class AndroidDeviceCapabilityProfiler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val environmentProvider: DeviceEnvironmentProvider,
    private val quirksLoader: QuirksLoader,
) : DeviceCapabilityProfiler {

    private val profileJson = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    override suspend fun profile(): DeviceProfile {
        val environment = runCatching { environmentProvider.read() }.getOrNull()
        val cameraManager = runCatching {
            context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        }.getOrNull()
        if (cameraManager == null) {
            Log.e(TAG, "CameraManager unavailable; returning a camera-less profile.")
        }

        val cameraIds = cameraManager?.let { manager ->
            runCatching { manager.cameraIdList.toList() }.getOrDefault(emptyList())
        } ?: emptyList()

        val extensionsById = probeExtensions(cameraIds)
        val cameras = cameraIds.mapNotNull { id ->
            cameraManager?.let { auditCamera(it, id, extensionsById[id].orEmpty()) }
        }

        // M4: apply the offline quirks database (extension disabling + audit trail).
        val quirks = runCatching { quirksLoader.loadQuirks() }.getOrDefault(emptyList())
        val finalCameras = if (quirks.isEmpty() || environment == null) {
            cameras
        } else {
            QuirkApplier.apply(cameras, quirks, environment)
        }

        val system = SystemInfo(
            apiLevel = environment?.apiLevel ?: Build.VERSION.SDK_INT,
            mediaPerformanceClass = environment?.mediaPerformanceClass ?: 0,
            totalRamMb = environment?.totalRamMb ?: 0,
            // Unknown RAM state is treated as low-RAM so the tier stays conservative.
            isLowRamDevice = environment?.isLowRamDevice ?: true,
            hadMemoryLimiterKill = detectMemoryLimiterKill(),
        )

        val profile = DeviceProfile(
            buildFingerprint = environment?.fingerprint?.takeIf { it.isNotBlank() }
                ?: Build.FINGERPRINT.orEmpty(),
            profiledAtEpochMs = System.currentTimeMillis(),
            deviceTier = DeviceTierCalculator.compute(
                cameras = finalCameras,
                totalRamMb = system.totalRamMb,
                isLowRamDevice = system.isLowRamDevice,
                mediaPerformanceClass = system.mediaPerformanceClass,
                // M3 measures storage and recomputes the tier with the real value.
                storageWriteMBps = null,
            ),
            system = system,
            benchmarks = BenchmarkResults(),
            cameras = finalCameras,
        )
        logProfileJson(profile)
        return profile
    }

    /** Audits one camera ID; returns null (and logs) when its characteristics cannot be read. */
    private fun auditCamera(
        manager: CameraManager,
        cameraId: String,
        extensions: List<OemExtension>,
    ): CameraSensorProfile? {
        val chars = runCatching { manager.getCameraCharacteristics(cameraId) }.getOrNull()
            ?: run {
                Log.w(TAG, "Camera $cameraId: characteristics unavailable, skipping.")
                return null
            }

        fun <T> safe(key: CameraCharacteristics.Key<T>): T? =
            runCatching { chars.get(key) }.getOrNull()

        val facing = when (
            val facingValue = safe(CameraCharacteristics.LENS_FACING)
                ?: CameraCharacteristics.LENS_FACING_BACK
        ) {
            CameraCharacteristics.LENS_FACING_FRONT -> LensFacing.FRONT
            CameraCharacteristics.LENS_FACING_EXTERNAL -> LensFacing.EXTERNAL
            CameraCharacteristics.LENS_FACING_BACK -> LensFacing.BACK
            else -> {
                Log.w(TAG, "Camera $cameraId: unknown LENS_FACING=$facingValue, assuming BACK.")
                LensFacing.BACK
            }
        }

        val hardwareLevel = when (
            val levelValue = safe(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
                ?: CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED
        ) {
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> HardwareLevel.LEGACY
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> HardwareLevel.FULL
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> HardwareLevel.LEVEL_3
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> HardwareLevel.EXTERNAL
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> HardwareLevel.LIMITED
            else -> {
                Log.w(TAG, "Camera $cameraId: unknown hardware level=$levelValue, assuming LIMITED.")
                HardwareLevel.LIMITED
            }
        }

        val capabilities: Set<Int> =
            safe(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toSet() ?: emptySet()

        val physicalIds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { chars.physicalCameraIds.toList() }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val focalLengths = safe(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            ?.toList() ?: emptyList()
        val focalLengthMm = focalLengths.firstOrNull()?.toDouble() ?: 0.0
        val sensorWidthMm = safe(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            ?.width?.toDouble() ?: 0.0
        val focalLength35mmEq = ProfileMath.focalLength35mmEquivalent(focalLengthMm, sensorWidthMm)
        val minFocusDistance = safe(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
            ?.toDouble() ?: 0.0

        val streamMap = safe(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        fun sizesFor(format: Int): List<Pair<Int, Int>> {
            val sizes: Array<Size>? =
                runCatching { streamMap?.getOutputSizes(format) }.getOrNull()
            return sizes?.map { it.width to it.height } ?: emptyList()
        }

        /** Encoder output sizes for a sink class (e.g. [MediaRecorder]). */
        fun sizesForClass(sink: Class<*>): List<Pair<Int, Int>> {
            val sizes: Array<Size>? =
                runCatching { streamMap?.getOutputSizes(sink) }.getOrNull()
            return sizes?.map { it.width to it.height } ?: emptyList()
        }

        // Real video encoder dimensions come from the MediaRecorder sink,
        // cross-checked with EncoderProfiles (API 31+) / CamcorderProfile.
        // YUV_420_888 sizes are 4:3 still buffers and are only a fallback.
        val encoderVideoSizes = sizesForClass(MediaRecorder::class.java) +
            encoderProfileVideoSizes() +
            camcorderProfileVideoSizes()
        val maxVideoResolution = ProfileMath.pickMaxVideoResolution(
            encoderSizes = encoderVideoSizes,
            fallbackSizes = sizesFor(ImageFormat.YUV_420_888),
        )
        val supportedVideoFps = ProfileMath.mergeVideoFps(
            aeRangeUppers = safe(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                ?.map { it.upper } ?: emptyList(),
            highSpeedRangeUppers = runCatching {
                streamMap?.highSpeedVideoFpsRanges?.map { it.upper } ?: emptyList()
            }.getOrDefault(emptyList()),
            encoderFrameRates = encoderProfileFrameRates() + camcorderProfileFrameRates(),
        )

        val rawFormats = buildSet {
            if (sizesFor(ImageFormat.RAW12).isNotEmpty()) add(RawFormat.RAW12)
            if (sizesFor(ImageFormat.RAW10).isNotEmpty()) add(RawFormat.RAW10)
            if (sizesFor(ImageFormat.RAW_SENSOR).isNotEmpty()) add(RawFormat.RAW_SENSOR)
        }
        val preferredRaw = ProfileMath.preferredRawFormat(rawFormats)
        val stallFormat: Int? = when (preferredRaw) {
            RawFormat.RAW12 -> ImageFormat.RAW12
            RawFormat.RAW10 -> ImageFormat.RAW10
            RawFormat.RAW_SENSOR -> ImageFormat.RAW_SENSOR
            RawFormat.NONE -> null
        }
        val rawStallMs = if (stallFormat == null) {
            0
        } else {
            ProfileMath.stallDurationMs(
                runCatching { streamMap?.getOutputStallDuration(stallFormat) ?: 0L }
                    .getOrDefault(0L)
            )
        }

        val aeModes = safe(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)
        val videoStabModes = safe(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)

        logCameraExtras(chars, cameraId)

        return CameraSensorProfile(
            id = cameraId,
            isLogical = physicalIds.size > 1,
            physicalIds = physicalIds,
            facing = facing,
            hardwareLevel = hardwareLevel,
            focalLength35mmEq = focalLength35mmEq,
            lensLabel = ProfileMath.lensLabel(facing, focalLength35mmEq, minFocusDistance),
            supportsManualSensor = capabilities.contains(
                CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR
            ),
            supportsRaw = capabilities.contains(
                CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW
            ) || rawFormats.isNotEmpty(),
            preferredRawFormat = preferredRaw,
            rawStallDurationMs = rawStallMs,
            supportsUltraHdr = sizesFor(ImageFormat.JPEG_R).isNotEmpty(),
            // The DYNAMIC_RANGE_TEN_BIT capability is the portable signal that
            // 10-bit dynamic-range profiles (incl. HLG10) are available.
            supportsTenBitHlg = capabilities.contains(
                CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT
            ),
            supportsOis = safe(
                CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION
            )?.contains(CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON) == true,
            supportsPreviewStab = videoStabModes?.contains(
                CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_ON
            ) == true,
            supportsHardwareLlb = aeModes?.contains(
                CameraCharacteristics.CONTROL_AE_MODE_ON_LOW_LIGHT_BOOST_BRIGHTNESS_PRIORITY
            ) == true,
            isoRange = safe(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
                ?.let { listOf(it.lower, it.upper) } ?: listOf(0, 0),
            maxAnalogIso = safe(CameraCharacteristics.SENSOR_MAX_ANALOG_SENSITIVITY) ?: 0,
            exposureRangeNs = safe(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
                ?.let { listOf(it.lower, it.upper) } ?: listOf(0L, 0L),
            minFocusDistanceDiopters = minFocusDistance,
            zoomRatioRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                safe(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
                    ?.let { listOf(it.lower.toDouble(), it.upper.toDouble()) }
                    ?: listOf(1.0, 1.0)
            } else {
                listOf(1.0, 1.0)
            },
            maxJpegResolution = ProfileMath.largestResolution(sizesFor(ImageFormat.JPEG)),
            maxVideoResolution = maxVideoResolution,
            supportedVideoFps = supportedVideoFps,
            extensions = extensions,
        )
    }

    /**
     * Video sizes advertised by `EncoderProfiles` (API 31+). Empty on older
     * APIs or when the HAL exposes no profiles; never throws.
     */
    private fun encoderProfileVideoSizes(): List<Pair<Int, Int>> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return emptyList()
        return runCatching {
            EncoderProfiles.getSupportedProfiles().flatMap { profile ->
                profile.videoCodecs.map { it.width to it.height }
            }
        }.getOrDefault(emptyList())
    }

    /** Frame rates advertised by `EncoderProfiles` (API 31+); empty below API 31. */
    private fun encoderProfileFrameRates(): List<Int> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return emptyList()
        return runCatching {
            EncoderProfiles.getSupportedProfiles().flatMap { profile ->
                profile.videoCodecs.flatMap { it.frameRates.toList() }
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Video sizes from the legacy `CamcorderProfile` quality ladder
     * (device-wide fallback when `EncoderProfiles` is unavailable).
     * [CamcorderProfile] exposes no per-quality size list, so the ladder
     * contributes frame rates only; sizes stay empty here by design.
     */
    private fun camcorderProfileVideoSizes(): List<Pair<Int, Int>> = emptyList()

    /** Frame rates from the legacy `CamcorderProfile` quality ladder. */
    private fun camcorderProfileFrameRates(): List<Int> = runCatching {
        CAMCORDER_QUALITIES.flatMap { quality ->
            runCatching { CamcorderProfile.getProfile(quality)?.videoFrameRate }
                .getOrNull()?.let { listOf(it) } ?: emptyList()
        }
    }.getOrDefault(emptyList())

    /**
     * Reads the remaining §3 keys that have no field in the v1 schema and logs
     * them at debug level, so field reports keep the full audit trail without
     * breaking the persisted JSON contract.
     */
    private fun logCameraExtras(
        chars: CameraCharacteristics,
        cameraId: String,
    ) {
        fun <T> read(key: CameraCharacteristics.Key<T>): T? =
            runCatching { chars.get(key) }.getOrNull()

        val apertures = read(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.toList()
        val orientation = read(CameraCharacteristics.SENSOR_ORIENTATION)
        val flashAvailable = read(CameraCharacteristics.FLASH_INFO_AVAILABLE)
        val faceModes = read(
            CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES
        )?.toList()
        val tonemapModes = read(
            CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES
        )?.toList()
        val aeCompensationRange = read(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        val aePriorityModes = if (Build.VERSION.SDK_INT >= 36) {
            read(CameraCharacteristics.CONTROL_AE_AVAILABLE_PRIORITY_MODES)?.toList()
        } else {
            null
        }
        val colorCorrectionModes = if (Build.VERSION.SDK_INT >= 36) {
            read(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_MODES)?.toList()
        } else {
            null
        }

        Log.d(
            TAG,
            "camera $cameraId extras: orientation=$orientation apertures=$apertures " +
                "flash=$flashAvailable faceModes=$faceModes tonemapModes=$tonemapModes " +
                "aeCompRange=$aeCompensationRange aePriorityModes=$aePriorityModes " +
                "colorCorrectionModes=$colorCorrectionModes"
        )
    }

    /** OEM Extensions availability per camera ID; any failure degrades to "unknown". */
    private suspend fun probeExtensions(
        cameraIds: List<String>,
    ): Map<String, List<OemExtension>> {
        if (cameraIds.isEmpty()) return emptyMap()
        return try {
            val provider = ProcessCameraProvider.awaitInstance(context)
            val manager = ExtensionsManager.getInstance(context, provider)
            cameraIds.associateWith { id -> probeCameraExtensions(manager, id) }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "OEM extensions probe failed; continuing without extension data.", t)
            emptyMap()
        }
    }

    private fun probeCameraExtensions(
        manager: ExtensionsManager,
        cameraId: String,
    ): List<OemExtension> = runCatching {
        val selector = CameraSelector.Builder()
            .addCameraFilter { infos -> infos.filter { it.cameraId == cameraId } }
            .build()
        OemExtension.entries.filter { extension ->
            runCatching {
                manager.isExtensionAvailable(selector, extension.toExtensionMode())
            }.getOrDefault(false)
        }
    }.getOrDefault(emptyList())

    private fun OemExtension.toExtensionMode(): Int = when (this) {
        OemExtension.AUTO -> ExtensionMode.AUTO
        OemExtension.NIGHT -> ExtensionMode.NIGHT
        OemExtension.HDR -> ExtensionMode.HDR
        OemExtension.BOKEH -> ExtensionMode.BOKEH
        OemExtension.FACE_RETOUCH -> ExtensionMode.FACE_RETOUCH
    }

    /** API 37 "MemoryLimiter:AnonSwap" exit check (DESIGN.md §3 item 5), gated to API 30+. */
    private fun detectMemoryLimiterKill(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return runCatching {
            val activityManager = context
                .getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return false
            activityManager.getHistoricalProcessExitReasons(context.packageName)
                .any { it.description?.contains("MemoryLimiter") == true }
        }.getOrDefault(false)
    }

    private fun logProfileJson(profile: DeviceProfile) {
        val json = runCatching { profileJson.encodeToString(profile) }.getOrNull()
        if (json == null) {
            Log.e(TAG, "Failed to serialize DeviceProfile; see profiler logs above.")
            return
        }
        val chunks = chunkForLogcat(json)
        Log.i(TAG, "===== DeviceProfile JSON (${json.length} chars, ${chunks.size} chunk(s)) =====")
        chunks.forEachIndexed { index, chunk ->
            Log.i(TAG, "[${index + 1}/${chunks.size}] $chunk")
        }
        Log.i(TAG, "===== End DeviceProfile JSON =====")
    }

    private companion object {
        const val TAG = "OmniCamProfiler"

        /** Legacy camcorder quality ladder probed for frame rates. */
        val CAMCORDER_QUALITIES = listOf(
            CamcorderProfile.QUALITY_2160P,
            CamcorderProfile.QUALITY_1080P,
            CamcorderProfile.QUALITY_720P,
            CamcorderProfile.QUALITY_480P,
            CamcorderProfile.QUALITY_LOW,
        )
    }
}

/**
 * Splits [text] into ≤ [maxChars] chunks on line boundaries when possible
 * (logcat drops entries longer than ~4 KB). Pure and JVM-testable; joining the
 * chunks reproduces the input exactly.
 */
internal fun chunkForLogcat(text: String, maxChars: Int = 3500): List<String> {
    require(maxChars > 0) { "maxChars must be positive, was $maxChars" }
    if (text.isEmpty()) return listOf("")

    val chunks = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
        var end = minOf(start + maxChars, text.length)
        if (end < text.length) {
            val newline = text.lastIndexOf('\n', end - 1)
            if (newline > start) end = newline + 1
        }
        chunks.add(text.substring(start, end))
        start = end
    }
    return chunks
}
