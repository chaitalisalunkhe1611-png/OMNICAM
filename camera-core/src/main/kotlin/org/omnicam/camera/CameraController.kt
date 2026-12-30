package org.omnicam.camera

import android.content.Context
import android.util.Log
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.ProcessCameraProvider
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.SurfaceRequest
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

/**
 * Owns the CameraX preview + still-capture pipeline for the M6 auto-photo
 * screen: lifecycle binding, the [SurfaceRequest] stream the Compose
 * viewfinder renders, tap-to-focus metering, pinch zoom, and in-memory JPEG
 * capture (bytes are handed to `:storage` for the MediaStore write).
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

    /** True between a successful [bind] and [release]. */
    val isBound: StateFlow<Boolean>

    /** Lens facing of the currently bound camera, or null while unbound. */
    val activeFacing: StateFlow<CameraLensFacing?>

    /**
     * Binds Preview + ImageCapture for [facing] to [lifecycleOwner].
     * Re-binding unbinds the previous camera first. Must be called from the
     * main thread (enforced internally).
     * @throws IllegalStateException when no camera matches [facing]
     */
    suspend fun bind(lifecycleOwner: LifecycleOwner, facing: CameraLensFacing, targetRotation: Int)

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

    /**
     * Captures one JPEG into memory and returns its bytes (already upright;
     * CameraX applies rotation to the encoded stream).
     * @throws CameraCaptureException when the capture fails
     */
    suspend fun captureJpegBytes(): ByteArray

    /** Unbinds all use cases and stops zoom observation. Idempotent. */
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

            stopObservingZoom()
            provider.unbindAll()
            preview.targetRotation = targetRotation
            imageCapture.targetRotation = targetRotation
            val camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, imageCapture)
            boundCamera = camera
            camera.cameraInfo.zoomState.observeForever(zoomObserver)
            _activeFacing.value = facing
            _isBound.value = true
            Log.d(TAG, "Bound camera facing=$facing rotation=$targetRotation")
        }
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
        stopObservingZoom()
        cameraProvider?.unbindAll()
        boundCamera = null
        _surfaceRequests.value = null
        _activeFacing.value = null
        _isBound.value = false
    }

    private fun stopObservingZoom() {
        boundCamera?.cameraInfo?.zoomState?.removeObserver(zoomObserver)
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
