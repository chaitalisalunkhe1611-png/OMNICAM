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
import org.omnicam.camera.CaptureFlashMode
import org.omnicam.camera.VendorExtension
import org.omnicam.camera.toCameraLensFacing
import org.omnicam.profiler.DeviceProfilerRepository
import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.settings.SettingsEngine
import org.omnicam.settings.model.CaptureMode
import org.omnicam.settings.model.CapturePlan
import org.omnicam.settings.model.ExtensionMode
import org.omnicam.settings.model.MemoryState
import org.omnicam.settings.model.OutputFormat
import org.omnicam.settings.model.SceneContext
import org.omnicam.settings.model.ThermalState
import org.omnicam.storage.InsufficientStorageException
import org.omnicam.storage.JpegToSave
import org.omnicam.storage.MediaStoreWriter
import org.omnicam.storage.SavedPhoto
import org.omnicam.storage.StorageWriteException
import javax.inject.Inject

/** UI state for the auto-photo screen (M6 capture + M7 lens/flash + M8 plan). */
data class CameraUiState(
    val facing: CameraLensFacing = CameraLensFacing.BACK,
    val isBinding: Boolean = false,
    val bindError: String? = null,
    val isCapturing: Boolean = false,
    /** Most recent successful save (kept for the confirmation line). */
    val lastSavedPhoto: SavedPhoto? = null,
    /** Transient capture/save failure shown until dismissed. */
    val errorMessage: String? = null,
    /** Transient success notice (e.g. burst completion), mutually exclusive-ish with errors. */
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
 * Neutral daylight scene used until real scene inputs exist (lux sensor /
 * ML scene tags are later milestones). Deliberately conservative: the
 * engine stays in plain AUTO/JPEG (+ Ultra HDR where the tier qualifies)
 * and never fabricates night/burst conditions. The manual extension
 * override exists so OEM extension sessions remain device-testable.
 */
private val NEUTRAL_SCENE = SceneContext(lux = NEUTRAL_LUX)

private const val NEUTRAL_LUX = 300f

/**
 * Drives the auto-photo screen: binds the [CameraController] to the screen's
 * lifecycle owner, switches physical lenses from the device profile
 * (falling back to digital zoom when a lens ID cannot be bound), computes a
 * settings-engine [CapturePlan] per camera and applies its extension /
 * Ultra HDR decisions at bind time, cycles flash, adjusts exposure
 * compensation, and runs capture → save (honoring plan burst counts) on
 * shutter presses.
 */
@HiltViewModel
class CameraViewModel @Inject constructor(
    private val cameraController: CameraController,
    private val mediaStoreWriter: MediaStoreWriter,
    private val profilerRepository: DeviceProfilerRepository,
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

    private var latestProfile: DeviceProfile? = null

    init {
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
            }
        }
    }

    /**
     * Binds (or rebinds) the camera for the current facing via the default
     * CameraX selector, applying the current plan's extension/Ultra HDR
     * decisions. Safe to call on every screen entry; duplicate in-flight
     * binds are ignored.
     */
    fun bindCamera(lifecycleOwner: LifecycleOwner, targetRotation: Int) {
        if (_uiState.value.isBinding) return
        val facing = _uiState.value.facing
        val plan = computeActivePlan()
        _uiState.update { it.copy(isBinding = true, bindError = null) }
        viewModelScope.launch {
            try {
                cameraController.bind(
                    lifecycleOwner = lifecycleOwner,
                    facing = facing,
                    targetRotation = targetRotation,
                    extension = effectiveExtension(plan),
                    ultraHdr = effectiveUltraHdr(plan),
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
                ?.let { camera -> computePlan(profile, camera) }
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
     */
    fun cycleExtensionOverride(lifecycleOwner: LifecycleOwner, targetRotation: Int) {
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

    /** Switches BACK <-> FRONT, selecting that facing's main verified lens. */
    fun flipCamera(lifecycleOwner: LifecycleOwner, targetRotation: Int) {
        val nextFacing = if (_uiState.value.facing == CameraLensFacing.BACK) {
            CameraLensFacing.FRONT
        } else {
            CameraLensFacing.BACK
        }
        val options = lensOptionsFor(latestProfile, nextFacing)
        _uiState.update {
            it.copy(facing = nextFacing, lensOptions = options, activeLens = null, errorMessage = null)
        }
        val defaultOption = options.mainOrFirst()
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

    /**
     * Shutter press: computes a fresh plan for the active camera, captures
     * `plan.burstFrameCount` JPEGs (1 in MVP — the Vulkan burst gate stays
     * inert until the v2 profiler), and persists each via [MediaStoreWriter]
     * (Ultra HDR bytes verbatim when the plan selects JPEG_R). Extra presses
     * while a capture is in flight are ignored.
     */
    fun takePhoto() {
        if (_uiState.value.isCapturing) return
        val plan = computeActivePlan() ?: _uiState.value.activePlan
        val frameCount = (plan?.burstFrameCount ?: 1).coerceAtLeast(1)
        val ultraHdr = effectiveUltraHdr(plan)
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
            try {
                val isFront = _uiState.value.facing == CameraLensFacing.FRONT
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
                _uiState.update {
                    it.copy(
                        isCapturing = false,
                        burstStatus = null,
                        lastSavedPhoto = lastSaved,
                        noticeMessage = if (frameCount > 1) "Saved $frameCount photos" else null,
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
                        errorMessage = "Capture failed. Try again.",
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
        cameraController.release()
        super.onCleared()
    }

    // ---- plan plumbing ----

    private fun computePlan(profile: DeviceProfile, camera: CameraSensorProfile): CapturePlan =
        SettingsEngine.computeCapturePlan(
            profile = profile,
            camera = camera,
            scene = NEUTRAL_SCENE,
            thermal = ThermalState(),
            memory = MemoryState(),
            mode = CaptureMode.AUTO_PHOTO,
        )

    /** Plan for the currently active camera (by lens ID, then facing). */
    private fun computeActivePlan(): CapturePlan? {
        val profile = latestProfile ?: return null
        val camera = activeCameraProfile() ?: return null
        return computePlan(profile, camera)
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
        return computePlan(profile, camera)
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

    /** Extension to bind: manual override wins over the engine decision. */
    private fun effectiveExtension(plan: CapturePlan?): VendorExtension =
        (_uiState.value.extensionOverride ?: plan?.extensionMode ?: ExtensionMode.NONE)
            .toVendorExtension()

    private fun effectiveUltraHdr(plan: CapturePlan?): Boolean =
        plan?.outputFormat == OutputFormat.JPEG_ULTRA_HDR
}
