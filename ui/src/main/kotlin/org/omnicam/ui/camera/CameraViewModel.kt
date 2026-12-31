package org.omnicam.ui.camera

import androidx.camera.core.SurfaceRequest
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.omnicam.camera.CameraCaptureException
import org.omnicam.camera.CameraController
import org.omnicam.camera.CameraLensFacing
import org.omnicam.camera.CameraVideoException
import org.omnicam.camera.CaptureFlashMode
import org.omnicam.camera.ManualControlState
import org.omnicam.camera.VendorExtension
import org.omnicam.camera.VideoPlanConfig
import org.omnicam.camera.VideoQualitySetting
import org.omnicam.camera.toCameraLensFacing
import org.omnicam.profiler.DeviceProfilerRepository
import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.profiler.model.HardwareLevel
import org.omnicam.settings.MemorySampler
import org.omnicam.settings.SettingsEngine
import org.omnicam.settings.ThermalGovernor
import org.omnicam.settings.memoryStateFor
import org.omnicam.settings.model.CaptureMode
import org.omnicam.settings.model.CapturePlan
import org.omnicam.settings.model.ExtensionMode
import org.omnicam.settings.model.MemoryState
import org.omnicam.settings.model.OutputFormat
import org.omnicam.settings.model.SceneContext
import org.omnicam.settings.model.ThermalState
import org.omnicam.settings.model.VideoCodec
import org.omnicam.storage.InsufficientStorageException
import org.omnicam.storage.JpegToSave
import org.omnicam.storage.MediaStoreWriter
import org.omnicam.storage.SavedPhoto
import org.omnicam.storage.StorageWriteException
import java.util.Locale
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToLong

/** Capture mode tab (DESIGN.md section 6 mode strip). */
enum class CameraScreenMode {
    PHOTO,
    VIDEO,
    PRO,
}

/** Pro parameter chips (DESIGN.md section 6 Pro Mode parameter bar). */
enum class ProParam {
    ISO,
    SHUTTER,
    EV,
    FOCUS,
    WB,
}

/** UI state for the camera screen (M6–M10). */
data class CameraUiState(
    val facing: CameraLensFacing = CameraLensFacing.BACK,
    val isBinding: Boolean = false,
    val bindError: String? = null,
    val isCapturing: Boolean = false,
    /** Most recent successful save (kept for the confirmation line). */
    val lastSavedPhoto: SavedPhoto? = null,
    /** Transient capture/save failure shown until dismissed. */
    val errorMessage: String? = null,
    /** Transient success notice (e.g. burst/video/RAW completion). */
    val noticeMessage: String? = null,
    /** Live capture progress ("Capturing 3/8") while a burst runs. */
    val burstStatus: String? = null,
    /** Verified lens pills for the current facing (empty until profiled). */
    val lensOptions: List<CameraLensOption> = emptyList(),
    /** Currently selected lens pill, or null while unknown. */
    val activeLens: CameraLensOption? = null,
    /** How [activeLens] was reached (exact ID vs zoom emulation). */
    val lensBackend: LensBackend = LensBackend.ZOOM_FALLBACK,
    /** Latest settings-engine plan for the active camera (drives the status pill). */
    val activePlan: CapturePlan? = null,
    /** Manual extension override (M8 device-test groundwork); null = engine AUTO. */
    val extensionOverride: ExtensionMode? = null,
    /** Active mode tab. */
    val screenMode: CameraScreenMode = CameraScreenMode.PHOTO,
    /** RECORD_AUDIO grant state (drives whether recordings carry audio). */
    val audioPermissionGranted: Boolean = false,
    // ---- Pro mode (M10) ----
    /** Whether PRO is available on the active camera (hidden on LEGACY). */
    val proAvailable: Boolean = false,
    /** Whether the active camera can produce RAW (RAW toggle visibility). */
    val proRawAvailable: Boolean = false,
    /** Supported Pro chips for the active camera (unsupported omitted). */
    val proChips: List<ProParam> = emptyList(),
    /** Currently open Pro dial, or null when the parameter bar is closed. */
    val selectedProParam: ProParam? = null,
    /** Profile ISO range, or null when unreported. */
    val proIsoRange: IntRange? = null,
    /** Profile exposure-time range (ns), or null when unreported. */
    val proShutterRangeNs: LongRange? = null,
    /** Profile minimum focus distance in diopters (0 = fixed focus). */
    val proMinFocusDistance: Float = 0f,
    /** True once ISO or shutter is pinned (AE off via interop). */
    val manualExposure: Boolean = false,
    val manualIso: Int = 100,
    val manualShutterNs: Long = 8_000_000L,
    /** True once focus distance is pinned (AF off via interop). */
    val manualFocus: Boolean = false,
    val manualFocusDistance: Float = 0f,
    /** True once WB gains are pinned (AWB off via interop). */
    val manualWb: Boolean = false,
    val manualWbKelvin: Int = 5500,
    /** RAW toggle: next PRO capture also writes a DNG. */
    val proRawEnabled: Boolean = false,
)

/** Maps the settings-engine extension decision onto the camera-core domain enum. */
internal fun ExtensionMode.toVendorExtension(): VendorExtension = when (this) {
    ExtensionMode.NONE -> VendorExtension.NONE
    ExtensionMode.NIGHT -> VendorExtension.NIGHT
    ExtensionMode.HDR -> VendorExtension.HDR
    ExtensionMode.BOKEH -> VendorExtension.BOKEH
}

/**
 * Center status-pill text (DESIGN.md section 6): engine/override mode plus
 * output format, e.g. `"AUTO • JPEG"`, `"NIGHT • JPEG"`, `"AUTO • ULTRA HDR"`.
 * With an override active, the actually-bound extension ([actualExtension])
 * is shown so unavailable extensions read back as AUTO.
 */
internal fun planStatusText(
    plan: CapturePlan?,
    override: ExtensionMode?,
    actualExtension: VendorExtension,
): String {
    val modeLabel = if (override != null) {
        when (actualExtension) {
            VendorExtension.NIGHT -> "NIGHT"
            VendorExtension.HDR -> "HDR"
            VendorExtension.BOKEH -> "BOKEH"
            VendorExtension.NONE -> "AUTO"
        }
    } else {
        when (plan?.extensionMode) {
            ExtensionMode.NIGHT -> "NIGHT"
            ExtensionMode.HDR -> "HDR"
            ExtensionMode.BOKEH -> "BOKEH"
            else -> "AUTO"
        }
    }
    val outputLabel = when (plan?.outputFormat) {
        OutputFormat.JPEG_ULTRA_HDR -> "ULTRA HDR"
        OutputFormat.RAW_PLUS_JPEG -> "RAW+JPEG"
        else -> "JPEG"
    }
    return "$modeLabel • $outputLabel"
}

/**
 * Maps a settings-engine VIDEO plan onto the camera-core video session
 * config. Codec/bitrate intent from the plan is honored where CameraX
 * exposes it (HLG10 via FeatureGroup, 60 fps via FPS_60); the chosen
 * encoder/bitrate itself is selected by CameraX per quality.
 */
internal fun videoConfigFor(plan: CapturePlan): VideoPlanConfig {
    val quality = when (plan.resolution) {
        RES_4K -> VideoQualitySetting.UHD
        RES_1080P -> VideoQualitySetting.FHD
        else -> VideoQualitySetting.HD
    }
    return VideoPlanConfig(
        quality = quality,
        frameRate = plan.videoFps,
        enableHlg10Bit = plan.videoCodec == VideoCodec.HEVC_10BIT_HLG,
        enablePreviewStabilization = plan.enablePreviewStabilization,
    )
}

private const val RES_4K = "3840x2160"
private const val RES_1080P = "1920x1080"

/** Fallback video config when no profile is available yet. */
private val DEFAULT_VIDEO_CONFIG = VideoPlanConfig(
    quality = VideoQualitySetting.FHD,
    frameRate = 30,
    enableHlg10Bit = false,
    enablePreviewStabilization = false,
)

/**
 * Pro capability gate (DESIGN.md section 6): PRO exists only on
 * FULL/LEVEL_3 (or EXTERNAL) hardware or sensors reporting manual-sensor
 * capability; it is auto-hidden on LEGACY.
 */
internal fun proAvailableFor(camera: CameraSensorProfile?): Boolean =
    camera != null && (
        camera.hardwareLevel == HardwareLevel.LEVEL_3 ||
            camera.hardwareLevel == HardwareLevel.FULL ||
            camera.hardwareLevel == HardwareLevel.EXTERNAL ||
            camera.supportsManualSensor
        )

/**
 * Supported Pro chips for [camera] (DESIGN.md section 6: unsupported
 * parameters are omitted cleanly). [evMin]/[evMax] are the bound camera's
 * exposure-compensation index range.
 */
internal fun proChipsFor(
    camera: CameraSensorProfile?,
    evMin: Int,
    evMax: Int,
): List<ProParam> {
    if (camera == null) return emptyList()
    val chips = mutableListOf<ProParam>()
    if (camera.isoRange.size == 2 && camera.isoRange[0] > 0 && camera.isoRange[1] > camera.isoRange[0]) {
        chips += ProParam.ISO
    }
    if (camera.exposureRangeNs.size == 2 &&
        camera.exposureRangeNs[0] > 0 &&
        camera.exposureRangeNs[1] > camera.exposureRangeNs[0]
    ) {
        chips += ProParam.SHUTTER
    }
    if (evMax > evMin) chips += ProParam.EV
    if (camera.minFocusDistanceDiopters > 0.0) chips += ProParam.FOCUS
    if (camera.supportsManualSensor) chips += ProParam.WB
    return chips
}

/** Formats an exposure time for the shutter dial: `"1/125"`, `"2s"`, `"1.5s"`. */
internal fun shutterLabelForNs(ns: Long): String {
    val seconds = ns.coerceAtLeast(1L) / 1_000_000_000.0
    return if (seconds >= 1.0) {
        val whole = seconds.toInt()
        if (abs(seconds - whole) < 0.05) "${whole}s"
        else String.format(Locale.US, "%.1fs", seconds)
    } else {
        val denominator = (1.0 / seconds).roundToLong().coerceAtLeast(1)
        "1/$denominator"
    }
}

/** Log-scale slider fraction → exposure time (ns), clamped to the range. */
internal fun shutterNsForFraction(fraction: Float, minNs: Long, maxNs: Long): Long {
    val f = fraction.coerceIn(0f, 1f)
    val logMin = ln(minNs.toDouble())
    val logMax = ln(maxNs.toDouble())
    return exp(logMin + (logMax - logMin) * f).roundToLong().coerceIn(minNs, maxNs)
}

/** Exposure time (ns) → log-scale slider fraction, clamped to [0,1]. */
internal fun shutterFractionForNs(ns: Long, minNs: Long, maxNs: Long): Float {
    if (maxNs <= minNs) return 0f
    val logMin = ln(minNs.toDouble())
    val logMax = ln(maxNs.toDouble())
    val value = (ln(ns.coerceIn(minNs, maxNs).toDouble()) - logMin) / (logMax - logMin)
    return value.toFloat().coerceIn(0f, 1f)
}

/**
 * Neutral daylight scene used until real scene inputs exist (lux sensor /
 * ML scene tags are later milestones). Deliberately conservative: the
 * engine stays in plain AUTO/JPEG (+ Ultra HDR where the tier qualifies)
 * and never fabricates night/burst conditions. The manual extension
 * override exists so OEM extension sessions remain device-testable.
 */
private val NEUTRAL_SCENE = SceneContext(lux = NEUTRAL_LUX)

private const val NEUTRAL_LUX = 300f

/**
 * Drives the camera screen: binds the [CameraController] to the screen's
 * lifecycle owner in PHOTO/VIDEO/PRO mode, switches physical lenses from
 * the device profile (zoom fallback when a lens ID cannot be bound),
 * computes settings-engine plans per camera (photo extensions/Ultra HDR
 * at bind time; video quality/feature groups; RAW+JPEG in PRO), cycles
 * flash, adjusts exposure compensation, applies Pro manual controls via
 * Camera2Interop, and runs capture → save (honoring plan burst counts,
 * RAW+JPEG in PRO) or record → gallery on shutter presses.
 */
@HiltViewModel
class CameraViewModel @Inject constructor(
    private val cameraController: CameraController,
    private val mediaStoreWriter: MediaStoreWriter,
    private val profilerRepository: DeviceProfilerRepository,
    private val thermalGovernor: ThermalGovernor,
    private val memorySampler: MemorySampler,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CameraUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    /** Preview surface requests for the viewfinder (null until bound). */
    val surfaceRequests: StateFlow<SurfaceRequest?> = cameraController.surfaceRequests

    val zoomRatio: StateFlow<Float> = cameraController.zoomRatio
    val minZoomRatio: StateFlow<Float> = cameraController.minZoomRatio
    val maxZoomRatio: StateFlow<Float> = cameraController.maxZoomRatio
    val flashMode: StateFlow<CaptureFlashMode> = cameraController.flashMode
    val hasFlashUnit: StateFlow<Boolean> = cameraController.hasFlashUnit
    val exposureIndex: StateFlow<Int> = cameraController.exposureIndex
    val exposureRange: StateFlow<IntRange> = cameraController.exposureRange
    val exposureStep: StateFlow<Float> = cameraController.exposureStep

    /** Extension actually engaged by the bound session (status-pill truth). */
    val activeExtension: StateFlow<VendorExtension> = cameraController.activeExtension

    /** True while a video recording runs (M9). */
    val isRecording: StateFlow<Boolean> = cameraController.isRecording

    /** Elapsed recording time while recording (M9). */
    val recordingDurationMs: StateFlow<Long> = cameraController.recordingDurationMs

    /** Uri string of the most recently finalized video (M9). */
    val lastVideoUri: StateFlow<String?> = cameraController.lastVideoUri

    private var latestProfile: DeviceProfile? = null
    private var seenVideoUri: String? = null
    private var latestThermal: ThermalState = ThermalState()
    private var thermalStepDownActive = false

    init {
        thermalGovernor.start()
        viewModelScope.launch {
            thermalGovernor.thermalState.collect { thermal ->
                latestThermal = thermal
                val stepDown = thermal.headroom > HEADROOM_TOAST_THRESHOLD
                val crossedUp = stepDown && !thermalStepDownActive
                thermalStepDownActive = stepDown
                _uiState.update { state ->
                    state.copy(
                        activePlan = computeActivePlan(currentCaptureMode()) ?: state.activePlan,
                        noticeMessage = if (crossedUp) THERMAL_STEP_DOWN_TOAST else state.noticeMessage,
                    )
                }
            }
        }
        viewModelScope.launch {
            profilerRepository.profileFlow.collect { profile ->
                latestProfile = profile
                _uiState.update { state ->
                    val options = lensOptionsFor(profile, state.facing)
                    val activeLens = state.activeLens?.takeIf { active ->
                        options.any { it.cameraId == active.cameraId }
                    } ?: options.mainOrFirst()
                    state.copy(
                        lensOptions = options,
                        activeLens = activeLens,
                        activePlan = computePlanForActive(profile, activeLens, state.facing),
                    )
                }
                refreshProCapabilities()
            }
        }
        viewModelScope.launch {
            cameraController.exposureRange.collect {
                refreshProCapabilities()
            }
        }
        viewModelScope.launch {
            cameraController.videoError.collect { error ->
                if (error != null) {
                    _uiState.update { it.copy(errorMessage = error) }
                    cameraController.clearVideoError()
                }
            }
        }
        viewModelScope.launch {
            cameraController.lastVideoUri.collect { uri ->
                if (uri != null && uri != seenVideoUri) {
                    seenVideoUri = uri
                    _uiState.update { it.copy(noticeMessage = "Video saved to gallery") }
                }
            }
        }
    }

    /**
     * Binds (or rebinds) the camera for the current facing via the default
     * CameraX selector, applying the current plan's extension/Ultra HDR
     * decisions (plain session in PRO). Safe to call on every screen entry;
     * duplicate in-flight binds are ignored.
     */
    fun bindCamera(lifecycleOwner: LifecycleOwner, targetRotation: Int) {
        if (_uiState.value.isBinding) return
        val facing = _uiState.value.facing
        val plan = computeActivePlan(currentCaptureMode())
        _uiState.update { it.copy(isBinding = true, bindError = null) }
        viewModelScope.launch {
            try {
                cameraController.bind(
                    lifecycleOwner = lifecycleOwner,
                    facing = facing,
                    targetRotation = targetRotation,
                    extension = effectiveExtension(plan),
                    ultraHdr = effectiveUltraHdr(plan),
                    rawCapture = effectiveRawCapture(),
                )
                _uiState.update { state ->
                    state.copy(
                        isBinding = false,
                        bindError = null,
                        activePlan = plan,
                        activeLens = state.lensOptions.mainOrFirst(),
                        lensBackend = LensBackend.ZOOM_FALLBACK,
                    )
                }
                refreshProCapabilities()
                maybeApplyProControls()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isBinding = false,
                        bindError = "Could not open the ${facing.name.lowercase()} camera. " +
                            "It may be in use by another app.",
                    )
                }
            }
        }
    }

    /**
     * Selects a lens pill: tries to bind the exact camera ID first; when
     * CameraX cannot resolve it (OEM-blocked aux lens), falls back to the
     * facing's default camera at the lens's equivalent zoom ratio.
     */
    fun selectLens(option: CameraLensOption, lifecycleOwner: LifecycleOwner, targetRotation: Int) {
        val state = _uiState.value
        if (state.isBinding) return
        if (state.activeLens?.cameraId == option.cameraId) return
        bindLensInternal(option, lifecycleOwner, targetRotation)
    }

    /** Binds [option] (exact ID first, zoom fallback) with its computed plan. */
    private fun bindLensInternal(
        option: CameraLensOption,
        lifecycleOwner: LifecycleOwner,
        targetRotation: Int,
    ) {
        if (_uiState.value.isBinding) return
        val plan = latestProfile?.let { profile ->
            profile.cameras.firstOrNull { it.id == option.cameraId }
                ?.let { camera -> computePlan(profile, camera, currentCaptureMode()) }
        }
        _uiState.update { it.copy(isBinding = true, bindError = null, errorMessage = null) }
        viewModelScope.launch {
            try {
                val boundById = cameraController.bindToCameraId(
                    lifecycleOwner = lifecycleOwner,
                    cameraId = option.cameraId,
                    facing = option.facing,
                    targetRotation = targetRotation,
                    extension = effectiveExtension(plan),
                    ultraHdr = effectiveUltraHdr(plan),
                    rawCapture = effectiveRawCapture(),
                )
                val backend = if (boundById) {
                    cameraController.setZoomRatio(1.0f)
                    LensBackend.PHYSICAL
                } else {
                    cameraController.bind(
                        lifecycleOwner = lifecycleOwner,
                        facing = option.facing,
                        targetRotation = targetRotation,
                        extension = effectiveExtension(plan),
                        ultraHdr = effectiveUltraHdr(plan),
                        rawCapture = effectiveRawCapture(),
                    )
                    cameraController.setZoomRatio(option.zoomRatio)
                    LensBackend.ZOOM_FALLBACK
                }
                _uiState.update {
                    it.copy(
                        isBinding = false,
                        bindError = null,
                        facing = option.facing,
                        activeLens = option,
                        lensBackend = backend,
                        activePlan = plan,
                    )
                }
                refreshProCapabilities()
                maybeApplyProControls()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isBinding = false,
                        bindError = "Could not switch to the ${option.pillLabel} lens.",
                    )
                }
            }
        }
    }

    /**
     * Cycles the manual extension override AUTO → NIGHT → HDR → BOKEH → AUTO
     * (M8 groundwork so extension sessions are device-testable before real
     * scene inputs exist) and rebinds the active lens with the new decision.
     * PHOTO mode only (PRO always binds plain).
     */
    fun cycleExtensionOverride(lifecycleOwner: LifecycleOwner, targetRotation: Int) {
        if (_uiState.value.screenMode != CameraScreenMode.PHOTO) return
        val next = when (_uiState.value.extensionOverride) {
            null -> ExtensionMode.NIGHT
            ExtensionMode.NIGHT -> ExtensionMode.HDR
            ExtensionMode.HDR -> ExtensionMode.BOKEH
            ExtensionMode.BOKEH -> null
            ExtensionMode.NONE -> ExtensionMode.NIGHT
        }
        _uiState.update { it.copy(extensionOverride = next) }
        val activeLens = _uiState.value.activeLens
        if (activeLens != null) {
            bindLensInternal(activeLens, lifecycleOwner, targetRotation)
        } else {
            bindCamera(lifecycleOwner, targetRotation)
        }
    }

    /** Switches the mode tab: stops recording, resets Pro keys when leaving PRO, rebinds. */
    fun selectMode(mode: CameraScreenMode, lifecycleOwner: LifecycleOwner, targetRotation: Int) {
        val state = _uiState.value
        if (mode == state.screenMode && cameraController.isBound.value) return
        if (cameraController.isRecording.value) {
            cameraController.stopRecording()
        }
        val leavingPro = state.screenMode == CameraScreenMode.PRO && mode != CameraScreenMode.PRO
        _uiState.update {
            it.copy(
                screenMode = mode,
                errorMessage = null,
                noticeMessage = null,
                burstStatus = null,
                selectedProParam = if (mode == CameraScreenMode.PRO) it.selectedProParam else null,
            )
        }
        if (leavingPro) {
            resetManualControls()
        }
        when (mode) {
            CameraScreenMode.VIDEO -> bindVideoInternal(lifecycleOwner, targetRotation)
            CameraScreenMode.PHOTO, CameraScreenMode.PRO -> {
                val activeLens = _uiState.value.activeLens
                if (activeLens != null) {
                    bindLensInternal(activeLens, lifecycleOwner, targetRotation)
                } else {
                    bindCamera(lifecycleOwner, targetRotation)
                }
            }
        }
    }

    /** Binds the video session for the current facing with its computed plan. */
    private fun bindVideoInternal(lifecycleOwner: LifecycleOwner, targetRotation: Int) {
        if (_uiState.value.isBinding) return
        val facing = _uiState.value.facing
        val plan = computeVideoPlan()
        val config = plan?.let(::videoConfigFor) ?: DEFAULT_VIDEO_CONFIG
        _uiState.update { it.copy(isBinding = true, bindError = null) }
        viewModelScope.launch {
            try {
                cameraController.bindForVideo(
                    lifecycleOwner = lifecycleOwner,
                    facing = facing,
                    targetRotation = targetRotation,
                    plan = config,
                )
                _uiState.update {
                    it.copy(isBinding = false, bindError = null, activePlan = plan)
                }
                refreshProCapabilities()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isBinding = false,
                        bindError = "Could not open the ${facing.name.lowercase()} camera for video. " +
                            "It may be in use by another app.",
                    )
                }
            }
        }
    }

    /** Switches BACK <-> FRONT (mode-aware; PRO falls back to PHOTO when unsupported). */
    fun flipCamera(lifecycleOwner: LifecycleOwner, targetRotation: Int) {
        val nextFacing = if (_uiState.value.facing == CameraLensFacing.BACK) {
            CameraLensFacing.FRONT
        } else {
            CameraLensFacing.BACK
        }
        if (_uiState.value.screenMode == CameraScreenMode.VIDEO) {
            _uiState.update { it.copy(facing = nextFacing, activeLens = null, errorMessage = null) }
            bindVideoInternal(lifecycleOwner, targetRotation)
            return
        }
        val options = lensOptionsFor(latestProfile, nextFacing)
        val defaultOption = options.mainOrFirst()
        val nextCamera = defaultOption?.let { option ->
            latestProfile?.cameras?.firstOrNull { it.id == option.cameraId }
        } ?: latestProfile?.cameras?.firstOrNull {
            it.facing.toCameraLensFacing() == nextFacing
        }
        val leavePro = _uiState.value.screenMode == CameraScreenMode.PRO &&
            !proAvailableFor(nextCamera)
        _uiState.update {
            it.copy(
                facing = nextFacing,
                lensOptions = options,
                activeLens = null,
                errorMessage = null,
                screenMode = if (leavePro) CameraScreenMode.PHOTO else it.screenMode,
                selectedProParam = if (leavePro) null else it.selectedProParam,
                noticeMessage = if (leavePro) "PRO is not available on this lens" else it.noticeMessage,
            )
        }
        if (leavePro) {
            resetManualControls()
        }
        if (defaultOption != null) {
            bindLensInternal(defaultOption, lifecycleOwner, targetRotation)
        } else {
            bindCamera(lifecycleOwner, targetRotation)
        }
    }

    /** Pushes a new display rotation (orientation change) into the use cases. */
    fun setTargetRotation(rotation: Int) {
        cameraController.setTargetRotation(rotation)
    }

    /** Tap-to-focus at already-transformed surface coordinates. */
    fun tapToFocus(x: Float, y: Float, widthPx: Float, heightPx: Float) {
        cameraController.tapToFocus(x, y, widthPx, heightPx)
    }

    /** Pinch-to-zoom target ratio (clamped by the controller). */
    fun setZoomRatio(ratio: Float) {
        cameraController.setZoomRatio(ratio)
    }

    /** Cycles the flash OFF -> AUTO -> ON -> OFF (DESIGN.md M7). */
    fun cycleFlash() {
        val next = when (cameraController.flashMode.value) {
            CaptureFlashMode.OFF -> CaptureFlashMode.AUTO
            CaptureFlashMode.AUTO -> CaptureFlashMode.ON
            CaptureFlashMode.ON -> CaptureFlashMode.OFF
        }
        cameraController.setFlashMode(next)
    }

    /** Exposure compensation (EV) index; clamped by the controller. */
    fun setExposureIndex(index: Int) {
        cameraController.setExposureCompensationIndex(index)
    }

    /** Records the RECORD_AUDIO grant state (video audio on/off). */
    fun setAudioPermissionGranted(granted: Boolean) {
        _uiState.update { it.copy(audioPermissionGranted = granted) }
    }

    // ---- Pro controls (M10) ----

    /** Opens/closes a Pro dial (tapping the open chip closes it). */
    fun selectProParam(param: ProParam?) {
        _uiState.update { state ->
            state.copy(selectedProParam = if (param == state.selectedProParam) null else param)
        }
    }

    /** Pins ISO (and shutter at its current value): AE goes off. */
    fun setManualIso(iso: Int) {
        val range = _uiState.value.proIsoRange ?: FALLBACK_ISO_RANGE
        _uiState.update {
            it.copy(manualExposure = true, manualIso = iso.coerceIn(range.first, range.last))
        }
        applyProControls()
    }

    /** Pins shutter speed (and ISO at its current value): AE goes off. */
    fun setManualShutter(ns: Long) {
        val range = _uiState.value.proShutterRangeNs ?: FALLBACK_SHUTTER_RANGE_NS
        _uiState.update {
            it.copy(manualExposure = true, manualShutterNs = ns.coerceIn(range.first, range.last))
        }
        applyProControls()
    }

    /** Pins focus distance (diopters): AF goes off. */
    fun setManualFocus(diopters: Float) {
        val max = _uiState.value.proMinFocusDistance
        _uiState.update {
            it.copy(manualFocus = true, manualFocusDistance = diopters.coerceIn(0f, max))
        }
        applyProControls()
    }

    /** Pins white balance to an assumed illuminant temperature: AWB goes off. */
    fun setManualWb(kelvin: Int) {
        _uiState.update {
            it.copy(manualWb = true, manualWbKelvin = kelvin.coerceIn(MIN_WB_KELVIN, MAX_WB_KELVIN))
        }
        applyProControls()
    }

    /**
     * AUTO reset for one dial (DESIGN.md section 6): ISO/shutter together
     * release manual exposure (AE on), EV zeroes compensation, focus/WB
     * re-enable AF/AWB.
     */
    fun resetProParam(param: ProParam) {
        when (param) {
            ProParam.ISO, ProParam.SHUTTER -> {
                _uiState.update { it.copy(manualExposure = false) }
                applyProControls()
            }
            ProParam.EV -> setExposureCompensationIndex(0)
            ProParam.FOCUS -> {
                _uiState.update { it.copy(manualFocus = false) }
                applyProControls()
            }
            ProParam.WB -> {
                _uiState.update { it.copy(manualWb = false) }
                applyProControls()
            }
        }
    }

    /** RAW toggle: rebinds the active lens with/without RAW output. */
    fun setProRawEnabled(enabled: Boolean, lifecycleOwner: LifecycleOwner, targetRotation: Int) {
        if (_uiState.value.proRawEnabled == enabled) return
        _uiState.update { it.copy(proRawEnabled = enabled) }
        val activeLens = _uiState.value.activeLens
        if (activeLens != null) {
            bindLensInternal(activeLens, lifecycleOwner, targetRotation)
        } else {
            bindCamera(lifecycleOwner, targetRotation)
        }
    }

    private fun currentManualState(): ManualControlState {
        val state = _uiState.value
        return ManualControlState(
            exposureManual = state.manualExposure,
            iso = state.manualIso,
            shutterNs = state.manualShutterNs,
            focusManual = state.manualFocus,
            focusDistanceDiopters = state.manualFocusDistance,
            wbManual = state.manualWb,
            wbKelvin = state.manualWbKelvin,
        )
    }

    private fun applyProControls() {
        val state = currentManualState()
        viewModelScope.launch {
            cameraController.applyManualControls(state)
        }
    }

    /** Re-applies manual keys after a (re)bind when PRO is active. */
    private fun maybeApplyProControls() {
        if (_uiState.value.screenMode == CameraScreenMode.PRO) {
            applyProControls()
        }
    }

    /** Clears all manual keys (AE/AF/AWB back on) when leaving PRO. */
    private fun resetManualControls() {
        viewModelScope.launch {
            cameraController.applyManualControls(ManualControlState())
        }
    }

    /**
     * Record button: starts recording (with audio iff permission granted)
     * or stops the in-flight recording. VIDEO mode only.
     */
    fun toggleRecording() {
        if (_uiState.value.screenMode != CameraScreenMode.VIDEO) return
        if (cameraController.isRecording.value) {
            cameraController.stopRecording()
            return
        }
        val audioEnabled = _uiState.value.audioPermissionGranted
        _uiState.update { it.copy(errorMessage = null, noticeMessage = null) }
        viewModelScope.launch {
            try {
                cameraController.startRecording(audioEnabled = audioEnabled)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CameraVideoException) {
                _uiState.update {
                    it.copy(errorMessage = e.message ?: "Could not start recording.")
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(errorMessage = "Could not start recording. See logcat (OmniCamCamera).")
                }
            }
        }
    }

    /**
     * Shutter press (PHOTO/PRO): computes a fresh plan for the active
     * camera; in PRO with RAW on captures DNG (+JPEG sibling) via
     * [CameraController.captureProPair], otherwise captures
     * `plan.burstFrameCount` JPEGs (1 in MVP — the Vulkan burst gate
     * stays inert until the v2 profiler) and persists each via
     * [MediaStoreWriter] (Ultra HDR bytes verbatim when selected).
     * Extra presses while a capture is in flight are ignored.
     */
    fun takePhoto() {
        if (_uiState.value.isCapturing) return
        val state = _uiState.value
        val planMode = if (state.screenMode == CameraScreenMode.PRO) {
            CaptureMode.PRO_PHOTO
        } else {
            CaptureMode.AUTO_PHOTO
        }
        val plan = computeActivePlan(planMode) ?: state.activePlan
        val frameCount = (plan?.burstFrameCount ?: 1).coerceAtLeast(1)
        val ultraHdr = effectiveUltraHdr(plan)
        val useProPair = state.screenMode == CameraScreenMode.PRO && state.proRawEnabled
        _uiState.update {
            it.copy(
                isCapturing = true,
                errorMessage = null,
                noticeMessage = null,
                burstStatus = null,
                activePlan = plan,
            )
        }
        viewModelScope.launch {
            var lastSaved: SavedPhoto? = null
            var proNotice: String? = null
            try {
                val isFront = _uiState.value.facing == CameraLensFacing.FRONT
                if (useProPair) {
                    val pair = cameraController.captureProPair()
                    pair.rawDngBytes?.let { dng ->
                        lastSaved = mediaStoreWriter.saveJpeg(
                            JpegToSave(
                                bytes = dng,
                                capturedAtEpochMs = System.currentTimeMillis(),
                                isFrontCamera = isFront,
                                mimeType = MIME_DNG,
                                fileExtension = EXT_DNG,
                            ),
                        )
                    }
                    pair.jpegBytes?.let { jpeg ->
                        lastSaved = mediaStoreWriter.saveJpeg(
                            JpegToSave(
                                bytes = jpeg,
                                capturedAtEpochMs = System.currentTimeMillis(),
                                isFrontCamera = isFront,
                            ),
                        )
                    }
                    proNotice = when {
                        pair.rawDngBytes != null && pair.jpegBytes != null -> "RAW + JPEG saved to gallery"
                        pair.rawDngBytes != null -> "RAW saved to gallery"
                        else -> null
                    }
                } else {
                    for (frame in 1..frameCount) {
                        if (frameCount > 1) {
                            _uiState.update { it.copy(burstStatus = "Capturing $frame/$frameCount") }
                        }
                        val bytes = cameraController.captureJpegBytes()
                        lastSaved = mediaStoreWriter.saveJpeg(
                            JpegToSave(
                                bytes = bytes,
                                capturedAtEpochMs = System.currentTimeMillis(),
                                isFrontCamera = isFront,
                                isUltraHdr = ultraHdr,
                                burstIndex = if (frameCount > 1) frame else null,
                            ),
                        )
                    }
                }
                _uiState.update {
                    it.copy(
                        isCapturing = false,
                        burstStatus = null,
                        lastSavedPhoto = lastSaved,
                        noticeMessage = proNotice
                            ?: if (frameCount > 1) "Saved $frameCount photos" else null,
                        errorMessage = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: InsufficientStorageException) {
                _uiState.update {
                    it.copy(
                        isCapturing = false,
                        burstStatus = null,
                        lastSavedPhoto = lastSaved,
                        errorMessage = e.message ?: "Not enough free space to save the photo.",
                    )
                }
            } catch (e: StorageWriteException) {
                _uiState.update {
                    it.copy(
                        isCapturing = false,
                        burstStatus = null,
                        lastSavedPhoto = lastSaved,
                        errorMessage = "Could not save the photo to the gallery.",
                    )
                }
            } catch (e: CameraCaptureException) {
                _uiState.update {
                    it.copy(
                        isCapturing = false,
                        burstStatus = null,
                        lastSavedPhoto = lastSaved,
                        errorMessage = if (e.isWatchdogTimeout) {
                            "Camera timed out and the session was reset. Please try again."
                        } else {
                            "Capture failed. Try again."
                        },
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isCapturing = false,
                        burstStatus = null,
                        lastSavedPhoto = lastSaved,
                        errorMessage = "Unexpected camera error. See logcat (OmniCamCamera).",
                    )
                }
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null, noticeMessage = null) }
    }

    /** Releases the camera (screen disposed or ViewModel cleared). */
    fun releaseCamera() {
        cameraController.release()
    }

    override fun onCleared() {
        thermalGovernor.stop()
        cameraController.release()
        super.onCleared()
    }

    // ---- plan plumbing ----

    private fun computePlan(
        profile: DeviceProfile,
        camera: CameraSensorProfile,
        mode: CaptureMode,
    ): CapturePlan =
        SettingsEngine.computeCapturePlan(
            profile = profile,
            camera = camera,
            scene = NEUTRAL_SCENE,
            thermal = latestThermal,
            memory = currentMemoryState(),
            mode = mode,
        )

    /**
     * Live memory state for the engine: sampler snapshot plus the profile's
     * MemoryLimiter-kill flag (DESIGN.md section 3 item 5 / M11 governor).
     */
    private fun currentMemoryState(): MemoryState =
        memoryStateFor(
            sample = memorySampler.sample(),
            hadMemoryLimiterKill = latestProfile?.system?.hadMemoryLimiterKill == true,
        )

    /** Plan for the currently active camera (by lens ID, then facing). */
    private fun computeActivePlan(mode: CaptureMode = CaptureMode.AUTO_PHOTO): CapturePlan? {
        val profile = latestProfile ?: return null
        val camera = activeCameraProfile() ?: return null
        return computePlan(profile, camera, mode)
    }

    /** VIDEO-mode plan for the currently active camera, if one can be built. */
    private fun computeVideoPlan(): CapturePlan? {
        val profile = latestProfile ?: return null
        val camera = activeCameraProfile() ?: return null
        return computePlan(profile, camera, CaptureMode.VIDEO)
    }

    private fun computePlanForActive(
        profile: DeviceProfile?,
        activeLens: CameraLensOption?,
        facing: CameraLensFacing,
    ): CapturePlan? {
        if (profile == null) return null
        val camera = profile.cameras.firstOrNull { it.id == activeLens?.cameraId }
            ?: profile.cameras.firstOrNull { it.facing.toCameraLensFacing() == facing }
            ?: return null
        return computePlan(profile, camera, CaptureMode.AUTO_PHOTO)
    }

    private fun activeCameraProfile(): CameraSensorProfile? {
        val profile = latestProfile ?: return null
        val state = _uiState.value
        return profile.cameras.firstOrNull { it.id == state.activeLens?.cameraId }
            ?: profile.cameras.firstOrNull { it.facing.toCameraLensFacing() == state.facing }
            ?: profile.cameras.firstOrNull {
                it.facing.toCameraLensFacing() == CameraLensFacing.BACK
            }
            ?: profile.cameras.firstOrNull()
    }

    /** Recomputes Pro capability fields from the active camera + EV range. */
    private fun refreshProCapabilities() {
        val camera = activeCameraProfile()
        val range = cameraController.exposureRange.value
        val available = proAvailableFor(camera)
        _uiState.update {
            it.copy(
                proAvailable = available,
                proRawAvailable = available && camera?.supportsRaw == true,
                proChips = if (available) proChipsFor(camera, range.first, range.last) else emptyList(),
                proIsoRange = camera?.isoRange?.let { r ->
                    if (r.size == 2 && r[1] > r[0]) r[0]..r[1] else null
                },
                proShutterRangeNs = camera?.exposureRangeNs?.let { r ->
                    if (r.size == 2 && r[1] > r[0]) r[0]..r[1] else null
                },
                proMinFocusDistance = camera?.minFocusDistanceDiopters?.toFloat() ?: 0f,
            )
        }
    }

    /** Settings-engine mode matching the current screen tab. */
    private fun currentCaptureMode(): CaptureMode =
        if (_uiState.value.screenMode == CameraScreenMode.PRO) {
            CaptureMode.PRO_PHOTO
        } else {
            CaptureMode.AUTO_PHOTO
        }

    /** Extension to bind: none in PRO (manual controls own the session). */
    private fun effectiveExtension(plan: CapturePlan?): VendorExtension {
        if (_uiState.value.screenMode == CameraScreenMode.PRO) {
            return VendorExtension.NONE
        }
        return (_uiState.value.extensionOverride ?: plan?.extensionMode ?: ExtensionMode.NONE)
            .toVendorExtension()
    }

    private fun effectiveUltraHdr(plan: CapturePlan?): Boolean =
        plan?.outputFormat == OutputFormat.JPEG_ULTRA_HDR

    /** RAW output binds only in PRO with the RAW toggle on. */
    private fun effectiveRawCapture(): Boolean =
        _uiState.value.screenMode == CameraScreenMode.PRO && _uiState.value.proRawEnabled

    private companion object {
        /** Mirrors the engine's HEADROOM_HIGH: above this the tier steps down. */
        const val HEADROOM_TOAST_THRESHOLD = 0.95f
        const val THERMAL_STEP_DOWN_TOAST = "Thermal limit: stepping down settings"
        const val MIME_DNG = "image/dng"
        const val EXT_DNG = "dng"
        const val MIN_WB_KELVIN = 2500
        const val MAX_WB_KELVIN = 8000
        val FALLBACK_ISO_RANGE = 100..12800
        val FALLBACK_SHUTTER_RANGE_NS = 1_000_000L..2_000_000_000L
    }
}
