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
import org.omnicam.profiler.DeviceProfilerRepository
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.storage.InsufficientStorageException
import org.omnicam.storage.JpegToSave
import org.omnicam.storage.MediaStoreWriter
import org.omnicam.storage.SavedPhoto
import org.omnicam.storage.StorageWriteException
import javax.inject.Inject

/** UI state for the auto-photo screen (M6 capture + M7 lens/flash). */
data class CameraUiState(
    val facing: CameraLensFacing = CameraLensFacing.BACK,
    val isBinding: Boolean = false,
    val bindError: String? = null,
    val isCapturing: Boolean = false,
    /** Most recent successful save (kept for the confirmation line). */
    val lastSavedPhoto: SavedPhoto? = null,
    /** Transient capture/save failure shown until dismissed. */
    val errorMessage: String? = null,
    /** Verified lens pills for the current facing (empty until profiled). */
    val lensOptions: List<CameraLensOption> = emptyList(),
    /** Currently selected lens pill, or null while unknown. */
    val activeLens: CameraLensOption? = null,
    /** How [activeLens] was reached (exact ID vs zoom emulation). */
    val lensBackend: LensBackend = LensBackend.ZOOM_FALLBACK,
)

/**
 * Drives the auto-photo screen: binds the [CameraController] to the screen's
 * lifecycle owner, switches physical lenses from the device profile
 * (falling back to digital zoom when a lens ID cannot be bound), cycles the
 * flash mode, adjusts exposure compensation, and runs the
 * capture → MediaStore-save pipeline on shutter presses.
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

    private var latestProfile: DeviceProfile? = null

    init {
        viewModelScope.launch {
            profilerRepository.profileFlow.collect { profile ->
                latestProfile = profile
                _uiState.update { state ->
                    val options = lensOptionsFor(profile, state.facing)
                    state.copy(
                        lensOptions = options,
                        activeLens = state.activeLens?.takeIf { active ->
                            options.any { it.cameraId == active.cameraId }
                        } ?: options.mainOrFirst(),
                    )
                }
            }
        }
    }

    /**
     * Binds (or rebinds) the camera for the current facing via the default
     * CameraX selector. Safe to call on every screen entry; duplicate
     * in-flight binds are ignored.
     */
    fun bindCamera(lifecycleOwner: LifecycleOwner, targetRotation: Int) {
        if (_uiState.value.isBinding) return
        val facing = _uiState.value.facing
        _uiState.update { it.copy(isBinding = true, bindError = null) }
        viewModelScope.launch {
            try {
                cameraController.bind(lifecycleOwner, facing, targetRotation)
                _uiState.update { state ->
                    state.copy(
                        isBinding = false,
                        bindError = null,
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
        _uiState.update { it.copy(isBinding = true, bindError = null, errorMessage = null) }
        viewModelScope.launch {
            try {
                val boundById = cameraController.bindToCameraId(
                    lifecycleOwner = lifecycleOwner,
                    cameraId = option.cameraId,
                    facing = option.facing,
                    targetRotation = targetRotation,
                )
                val backend = if (boundById) {
                    cameraController.setZoomRatio(1.0f)
                    LensBackend.PHYSICAL
                } else {
                    cameraController.bind(lifecycleOwner, option.facing, targetRotation)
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
            selectLens(defaultOption, lifecycleOwner, targetRotation)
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
     * Shutter press: captures JPEG bytes in memory, then persists them via
     * [MediaStoreWriter]. Extra presses while a capture is in flight are
     * ignored.
     */
    fun takePhoto() {
        if (_uiState.value.isCapturing) return
        _uiState.update { it.copy(isCapturing = true, errorMessage = null) }
        viewModelScope.launch {
            try {
                val isFront = _uiState.value.facing == CameraLensFacing.FRONT
                val bytes = cameraController.captureJpegBytes()
                val saved = mediaStoreWriter.saveJpeg(
                    JpegToSave(
                        bytes = bytes,
                        capturedAtEpochMs = System.currentTimeMillis(),
                        isFrontCamera = isFront,
                    ),
                )
                _uiState.update {
                    it.copy(isCapturing = false, lastSavedPhoto = saved, errorMessage = null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: InsufficientStorageException) {
                _uiState.update {
                    it.copy(
                        isCapturing = false,
                        errorMessage = e.message ?: "Not enough free space to save the photo.",
                    )
                }
            } catch (e: StorageWriteException) {
                _uiState.update {
                    it.copy(isCapturing = false, errorMessage = "Could not save the photo to the gallery.")
                }
            } catch (e: CameraCaptureException) {
                _uiState.update {
                    it.copy(isCapturing = false, errorMessage = "Capture failed. Try again.")
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(isCapturing = false, errorMessage = "Unexpected camera error. See logcat (OmniCamCamera).")
                }
            }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    /** Releases the camera (screen disposed or ViewModel cleared). */
    fun releaseCamera() {
        cameraController.release()
    }

    override fun onCleared() {
        cameraController.release()
        super.onCleared()
    }
}
