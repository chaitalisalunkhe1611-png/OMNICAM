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
import org.omnicam.storage.InsufficientStorageException
import org.omnicam.storage.JpegToSave
import org.omnicam.storage.MediaStoreWriter
import org.omnicam.storage.SavedPhoto
import org.omnicam.storage.StorageWriteException
import javax.inject.Inject

/** UI state for the M6 auto-photo screen. */
data class CameraUiState(
    val facing: CameraLensFacing = CameraLensFacing.BACK,
    val isBinding: Boolean = false,
    val bindError: String? = null,
    val isCapturing: Boolean = false,
    /** Most recent successful save (kept for the confirmation line). */
    val lastSavedPhoto: SavedPhoto? = null,
    /** Transient capture/save failure shown until dismissed. */
    val errorMessage: String? = null,
)

/**
 * Drives the M6 camera screen: binds the [CameraController] to the screen's
 * lifecycle owner, flips between front/back cameras, and runs the
 * capture → MediaStore-save pipeline on shutter presses.
 */
@HiltViewModel
class CameraViewModel @Inject constructor(
    private val cameraController: CameraController,
    private val mediaStoreWriter: MediaStoreWriter,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CameraUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    /** Preview surface requests for the viewfinder (null until bound). */
    val surfaceRequests: StateFlow<SurfaceRequest?> = cameraController.surfaceRequests

    val zoomRatio: StateFlow<Float> = cameraController.zoomRatio
    val minZoomRatio: StateFlow<Float> = cameraController.minZoomRatio
    val maxZoomRatio: StateFlow<Float> = cameraController.maxZoomRatio

    /**
     * Binds (or rebinds) the camera for the current facing. Safe to call on
     * every screen entry; duplicate in-flight binds are ignored.
     */
    fun bindCamera(lifecycleOwner: LifecycleOwner, targetRotation: Int) {
        if (_uiState.value.isBinding) return
        val facing = _uiState.value.facing
        _uiState.update { it.copy(isBinding = true, bindError = null) }
        viewModelScope.launch {
            try {
                cameraController.bind(lifecycleOwner, facing, targetRotation)
                _uiState.update { it.copy(isBinding = false, bindError = null) }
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

    /** Switches BACK <-> FRONT and rebinds immediately. */
    fun flipCamera(lifecycleOwner: LifecycleOwner, targetRotation: Int) {
        val next = if (_uiState.value.facing == CameraLensFacing.BACK) {
            CameraLensFacing.FRONT
        } else {
            CameraLensFacing.BACK
        }
        _uiState.update { it.copy(facing = next, errorMessage = null) }
        bindCamera(lifecycleOwner, targetRotation)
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
