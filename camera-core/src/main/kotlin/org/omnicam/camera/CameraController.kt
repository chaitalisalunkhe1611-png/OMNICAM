package org.omnicam.camera

import android.content.Context
import android.util.Log
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExposureState
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.ProcessCameraProvider
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.TorchState
import androidx.camera.core.ZoomState
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Thrown when a still capture fails (CameraX reports the cause). */
class CameraCaptureException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

/** Domain flash mode for still capture (maps to `ImageCapture.FLASH_MODE_*`). */
enum class CaptureFlashMode {
    OFF,
    AUTO,
    ON,
}

/**
 * Owns the CameraX preview + still-capture pipeline for the auto-photo
 * screen: lifecycle binding (by facing or by exact camera ID for physical
 * lens switching), the [SurfaceRequest] stream the Compose viewfinder
 * renders, tap-to-focus metering, pinch zoom, flash cycling, exposure
 * compensation, torch state, and in-memory JPEG capture (bytes are handed
 * to `:storage` for the MediaStore write).
 */
interface CameraController {
    /** Latest preview surface request; null until the camera is bound. */
    val surfaceRequests: StateFlow<SurfaceRequest?>

    /** Current zoom ratio (1.0 = optical wide). */
    val zoomRatio: StateFlow<Float>

    /** Minimum zoom ratio the active camera supports. */
    val minZoomRatio: StateFlow<Float>

    /** Maximum zoom ratio the active camera supports. */
    val maxZoomRatio: StateFlow<Float>

    /** True between a successful bind and [release]. */
    val isBound: StateFlow<Boolean>

    /** Lens facing of the currently bound camera, or null while unbound. */
    val activeFacing: StateFlow<CameraLensFacing?>

    /** Current still-capture flash mode. */
    val flashMode: StateFlow<CaptureFlashMode>

    /** Whether the bound camera has a flash/torch unit. */
    val hasFlashUnit: StateFlow<Boolean>

    /** Current exposure compensation index (0 = neutral). */
    val exposureIndex: StateFlow<Int>

    /** Supported exposure compensation index range of the bound camera. */
    val exposureRange: StateFlow<IntRange>

    /** Exposure compensation step in EV per index step. */
    val exposureStep: StateFlow<Float>

    /** Whether the torch is currently on. */
    val torchEnabled: StateFlow<Boolean>

    /**
     * Binds Preview + ImageCapture for [facing] to [lifecycleOwner].
     * Re-binding unbinds the previous camera first. Must be called from the
     * main thread (enforced internally).
     * @throws IllegalStateException when no camera matches [facing]
     */
    suspend fun bind(lifecycleOwner: LifecycleOwner, facing: CameraLensFacing, targetRotation: Int)

    /**
     * Binds the exact camera [cameraId] (physical lens switching, M7).
     * Returns false — without throwing — when CameraX cannot resolve that ID
     * (aux lens blocked by the OEM, ID not enumerated); the caller is
     * expected to fall back to [bind] by facing plus a zoom ratio.
     */
    suspend fun bindToCameraId(
        lifecycleOwner: LifecycleOwner,
        cameraId: String,
        facing: CameraLensFacing,
        targetRotation: Int,
    ): Boolean

    /** Updates the target rotation (a `Surface.ROTATION_*` constant) of both use cases. */
    fun setTargetRotation(rotation: Int)

    /**
     * Focuses/meters at surface coordinates ([x], [y]) in a frame of
     * [widthPx] x [heightPx] — typically the transformed tap position and the
     * bound [SurfaceRequest] resolution.
     */
    fun tapToFocus(x: Float, y: Float, widthPx: Float, heightPx: Float)

    /** Sets the zoom ratio, clamped to the active camera's range. */
    fun setZoomRatio(ratio: Float)

    /** Sets the still-capture flash mode. */
    fun setFlashMode(mode: CaptureFlashMode)

    /** Sets the exposure compensation index, clamped to the camera's range. */
    fun setExposureCompensationIndex(index: Int)

    /** Turns the torch on/off (meaningful when [hasFlashUnit] is true). */
    fun setTorchEnabled(enabled: Boolean)

    /**
     * Captures one JPEG into memory and returns its bytes (already upright;
     * CameraX applies rotation to the encoded stream).
     * @throws CameraCaptureException when the capture fails
     */
    suspend fun captureJpegBytes(): ByteArray

    /** Unbinds all use cases and stops control-state observation. Idempotent. */
    fun release()
}

@Singleton
class AndroidCameraController @Inject constructor(
    @ApplicationContext private val context: Context,
) : CameraController {

    private val _surfaceRequests = MutableStateFlow<SurfaceRequest?>(null)
    override val surfaceRequests: StateFlow<SurfaceRequest?> = _surfaceRequests.asStateFlow()

    private val _zoomRatio = MutableStateFlow(1.0f)
    override val zoomRatio: StateFlow<Float> = _zoomRatio.asStateFlow()

    private val _minZoomRatio = MutableStateFlow(1.0f)
    override val minZoomRatio: StateFlow<Float> = _minZoomRatio.asStateFlow()

    private val _maxZoomRatio = MutableStateFlow(1.0f)
    override val maxZoomRatio: StateFlow<Float> = _maxZoomRatio.asStateFlow()

    private val _isBound = MutableStateFlow(false)
    override val isBound: StateFlow<Boolean> = _isBound.asStateFlow()

    private val _activeFacing = MutableStateFlow<CameraLensFacing?>(null)
    override val activeFacing: StateFlow<CameraLensFacing?> = _activeFacing.asStateFlow()

    private val _flashMode = MutableStateFlow(CaptureFlashMode.AUTO)
    override val flashMode: StateFlow<CaptureFlashMode> = _flashMode.asStateFlow()

    private val _hasFlashUnit = MutableStateFlow(false)
    override val hasFlashUnit: StateFlow<Boolean> = _hasFlashUnit.asStateFlow()

    private val _exposureIndex = MutableStateFlow(0)
    override val exposureIndex: StateFlow<Int> = _exposureIndex.asStateFlow()

    private val _exposureRange = MutableStateFlow(0..0)
    override val exposureRange: StateFlow<IntRange> = _exposureRange.asStateFlow()

    private val _exposureStep = MutableStateFlow(0f)
    override val exposureStep: StateFlow<Float> = _exposureStep.asStateFlow()

    private val _torchEnabled = MutableStateFlow(false)
    override val torchEnabled: StateFlow<Boolean> = _torchEnabled.asStateFlow()

    private val preview: Preview = Preview.Builder().build().apply {
        // CameraXViewfinder completes each SurfaceRequest we publish here.
        setSurfaceProvider { request -> _surfaceRequests.value = request }
    }

    private val imageCapture: ImageCapture = ImageCapture.Builder()
        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
        .setFlashMode(ImageCapture.FLASH_MODE_AUTO)
        .build()

    private var boundCamera: Camera? = null
    private var cameraProvider: ProcessCameraProvider? = null

    private val zoomObserver = Observer<ZoomState> { state ->
        if (state != null) {
            _zoomRatio.value = state.zoomRatio
            _minZoomRatio.value = state.minZoomRatio
            _maxZoomRatio.value = state.maxZoomRatio
        }
    }

    private val exposureObserver = Observer<ExposureState> { state ->
        if (state != null) {
            _exposureIndex.value = state.exposureCompensationIndex
            val range = state.exposureCompensationRange
            _exposureRange.value = range.lower..range.upper
            // CameraX types the step as a floating-point EV value.
            _exposureStep.value = (state.compensationStep as Number).toFloat()
        }
    }

    private val torchObserver = Observer<Int> { state ->
        _torchEnabled.value = state == TorchState.ON
    }

    override suspend fun bind(
        lifecycleOwner: LifecycleOwner,
        facing: CameraLensFacing,
        targetRotation: Int,
    ) {
        withContext(Dispatchers.Main) {
            val provider = awaitCameraProvider()
            cameraProvider = provider
            val selector = facing.toCameraSelector()
            val available = runCatching { provider.hasCamera(selector) }
                .getOrElse {
                    Log.w(TAG, "hasCamera check failed for $facing", it)
                    false
                }
            if (!available) {
                throw IllegalStateException("No camera available for facing $facing")
            }
            bindLocked(provider, lifecycleOwner, selector, facing, targetRotation)
        }
    }

    override suspend fun bindToCameraId(
        lifecycleOwner: LifecycleOwner,
        cameraId: String,
        facing: CameraLensFacing,
        targetRotation: Int,
    ): Boolean = withContext(Dispatchers.Main) {
        val provider = awaitCameraProvider()
        cameraProvider = provider
        val known = runCatching { provider.availableCameraInfos }.getOrDefault(emptyList())
        if (known.none { it.cameraId == cameraId }) {
            Log.d(TAG, "Camera id $cameraId not enumerated by CameraX; caller falls back.")
            false
        } else {
            val selector = CameraSelector.Builder()
                .addCameraFilter { infos -> infos.filter { it.cameraId == cameraId } }
                .build()
            runCatching { bindLocked(provider, lifecycleOwner, selector, facing, targetRotation) }
                .onFailure {
                    Log.w(TAG, "Binding camera id $cameraId failed; caller falls back.", it)
                }
                .isSuccess
        }
    }

    /** Main-thread bind shared by facing and camera-ID selectors. */
    private fun bindLocked(
        provider: ProcessCameraProvider,
        lifecycleOwner: LifecycleOwner,
        selector: CameraSelector,
        facing: CameraLensFacing,
        targetRotation: Int,
    ) {
        stopObservingControls()
        provider.unbindAll()
        preview.targetRotation = targetRotation
        imageCapture.targetRotation = targetRotation
        val camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, imageCapture)
        boundCamera = camera
        camera.cameraInfo.zoomState.observeForever(zoomObserver)
        camera.cameraInfo.exposureState.observeForever(exposureObserver)
        camera.cameraInfo.torchState.observeForever(torchObserver)
        _hasFlashUnit.value = camera.cameraInfo.hasFlashUnit()
        _activeFacing.value = facing
        _isBound.value = true
        Log.d(TAG, "Bound camera facing=$facing rotation=$targetRotation")
    }

    override fun setTargetRotation(rotation: Int) {
        preview.targetRotation = rotation
        imageCapture.targetRotation = rotation
    }

    override fun tapToFocus(x: Float, y: Float, widthPx: Float, heightPx: Float) {
        val camera = boundCamera ?: return
        val factory = SurfaceOrientedMeteringPointFactory(widthPx, heightPx)
        val point = factory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE,
        )
            .setAutoCancelDuration(3, TimeUnit.SECONDS)
            .build()
        camera.cameraControl.startFocusAndMetering(action)
    }

    override fun setZoomRatio(ratio: Float) {
        val camera = boundCamera ?: return
        val clamped = ratio.coerceIn(minZoomRatio.value, maxZoomRatio.value)
        camera.cameraControl.setZoomRatio(clamped)
    }

    override fun setFlashMode(mode: CaptureFlashMode) {
        _flashMode.value = mode
        imageCapture.flashMode = when (mode) {
            CaptureFlashMode.OFF -> ImageCapture.FLASH_MODE_OFF
            CaptureFlashMode.AUTO -> ImageCapture.FLASH_MODE_AUTO
            CaptureFlashMode.ON -> ImageCapture.FLASH_MODE_ON
        }
    }

    override fun setExposureCompensationIndex(index: Int) {
        val camera = boundCamera ?: return
        val range = _exposureRange.value
        camera.cameraControl.setExposureCompensationIndex(index.coerceIn(range.first, range.last))
    }

    override fun setTorchEnabled(enabled: Boolean) {
        boundCamera?.cameraControl?.enableTorch(enabled)
    }

    override suspend fun captureJpegBytes(): ByteArray {
        if (!_isBound.value) {
            throw CameraCaptureException("Camera is not bound; cannot capture.")
        }
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                val callback = object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val bytes = image.use { proxy ->
                            val buffer = proxy.planes[0].buffer
                            ByteArray(buffer.remaining()).also { buffer.get(it) }
                        }
                        if (continuation.isActive) {
                            continuation.resume(bytes)
                        }
                    }

                    override fun onError(exception: ImageCaptureException) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(
                                CameraCaptureException(
                                    "Capture failed: ${exception.message}",
                                    exception,
                                ),
                            )
                        }
                    }
                }
                imageCapture.takePicture(
                    ContextCompat.getMainExecutor(context),
                    callback,
                )
            }
        }
    }

    override fun release() {
        stopObservingControls()
        cameraProvider?.unbindAll()
        boundCamera = null
        _surfaceRequests.value = null
        _activeFacing.value = null
        _isBound.value = false
        _hasFlashUnit.value = false
        _torchEnabled.value = false
    }

    private fun stopObservingControls() {
        val info = boundCamera?.cameraInfo
        info?.zoomState?.removeObserver(zoomObserver)
        info?.exposureState?.removeObserver(exposureObserver)
        info?.torchState?.removeObserver(torchObserver)
        boundCamera = null
    }

    /**
     * Awaits the process-wide [ProcessCameraProvider] singleton. Implemented
     * on the ListenableFuture directly (no coroutines-guava dependency).
     */
    private suspend fun awaitCameraProvider(): ProcessCameraProvider {
        val future = ProcessCameraProvider.getInstance(context)
        return suspendCancellableCoroutine { continuation ->
            future.addListener(
                {
                    if (continuation.isActive) {
                        runCatching { future.get() }.fold(
                            onSuccess = { continuation.resume(it) },
                            onFailure = { continuation.resumeWithException(it) },
                        )
                    }
                },
                ContextCompat.getMainExecutor(context),
            )
        }
    }

    private companion object {
        const val TAG = "OmniCamCamera"
    }
}
