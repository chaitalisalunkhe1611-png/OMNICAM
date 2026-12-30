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
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionSessionConfig
import androidx.camera.extensions.ExtensionsManager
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

/** OEM vendor extension to engage for the bound session (M8). */
enum class VendorExtension {
    NONE,
    NIGHT,
    HDR,
    BOKEH,
}

/**
 * Owns the CameraX preview + still-capture pipeline for the auto-photo
 * screen: lifecycle binding (by facing or by exact camera ID for physical
 * lens switching), optional OEM extension sessions and Ultra HDR output
 * (M8), the [SurfaceRequest] stream the Compose viewfinder renders,
 * tap-to-focus metering, pinch zoom, flash cycling, exposure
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

    /** Extension actually engaged by the last bind (NONE for plain sessions). */
    val activeExtension: StateFlow<VendorExtension>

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
     * Binds Preview + ImageCapture for [facing] to [lifecycleOwner],
     * optionally inside an OEM [extension] session and/or with Ultra HDR
     * output (both degrade gracefully when unsupported). Re-binding unbinds
     * the previous camera first. Must be called from the main thread
     * (enforced internally).
     * @throws IllegalStateException when no camera matches [facing]
     */
    suspend fun bind(
        lifecycleOwner: LifecycleOwner,
        facing: CameraLensFacing,
        targetRotation: Int,
        extension: VendorExtension = VendorExtension.NONE,
        ultraHdr: Boolean = false,
    )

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
        extension: VendorExtension = VendorExtension.NONE,
        ultraHdr: Boolean = false,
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
     * CameraX applies rotation to the encoded stream). With Ultra HDR
     * output the bytes carry the JPEG_R gainmap.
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

    private val _activeExtension = MutableStateFlow(VendorExtension.NONE)
    override val activeExtension: StateFlow<VendorExtension> = _activeExtension.asStateFlow()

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

    /** Rebuilt on every bind (output format / flash mode are build-time). */
    private var imageCapture: ImageCapture = buildImageCapture(ImageCapture.OUTPUT_FORMAT_JPEG)

    private var boundCamera: Camera? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null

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
        extension: VendorExtension,
        ultraHdr: Boolean,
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
            val manager = if (extension != VendorExtension.NONE) {
                awaitExtensionsManager(provider)
            } else {
                null
            }
            bindLocked(provider, lifecycleOwner, selector, facing, targetRotation, extension, ultraHdr, manager)
        }
    }

    override suspend fun bindToCameraId(
        lifecycleOwner: LifecycleOwner,
        cameraId: String,
        facing: CameraLensFacing,
        targetRotation: Int,
        extension: VendorExtension,
        ultraHdr: Boolean,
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
            val manager = if (extension != VendorExtension.NONE) {
                awaitExtensionsManager(provider)
            } else {
                null
            }
            runCatching {
                bindLocked(provider, lifecycleOwner, selector, facing, targetRotation, extension, ultraHdr, manager)
            }.onFailure {
                Log.w(TAG, "Binding camera id $cameraId failed; caller falls back.", it)
            }.isSuccess
        }
    }

    /** Main-thread bind shared by facing and camera-ID selectors. */
    private fun bindLocked(
        provider: ProcessCameraProvider,
        lifecycleOwner: LifecycleOwner,
        selector: CameraSelector,
        facing: CameraLensFacing,
        targetRotation: Int,
        extension: VendorExtension,
        ultraHdr: Boolean,
        extensionsManager: ExtensionsManager?,
    ) {
        stopObservingControls()
        provider.unbindAll()

        val useUltraHdr = ultraHdr && isUltraHdrSupported(provider, selector)
        if (ultraHdr && !useUltraHdr) {
            Log.d(TAG, "Ultra HDR requested but not supported for selector; plain JPEG.")
        }
        imageCapture = buildImageCapture(
            if (useUltraHdr) ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR
            else ImageCapture.OUTPUT_FORMAT_JPEG,
        )
        preview.targetRotation = targetRotation
        imageCapture.targetRotation = targetRotation

        var boundExtension = VendorExtension.NONE
        val extensionCamera = if (extension != VendorExtension.NONE && extensionsManager != null) {
            val modeConstant = extensionConstant(extension)
            val available = runCatching {
                extensionsManager.isExtensionAvailable(selector, modeConstant)
            }.getOrDefault(false)
            if (available) {
                runCatching {
                    val config = ExtensionSessionConfig(
                        modeConstant,
                        extensionsManager,
                        preview,
                        imageCapture,
                    )
                    provider.bindToLifecycle(lifecycleOwner, selector, config)
                }.onSuccess { boundExtension = extension }
                    .onFailure {
                        Log.w(TAG, "Extension $extension session failed; plain bind.", it)
                    }
                    .getOrNull()
            } else {
                Log.d(TAG, "Extension $extension not available for selector; plain bind.")
                null
            }
        } else {
            null
        }

        val camera = extensionCamera
            ?: provider.bindToLifecycle(lifecycleOwner, selector, preview, imageCapture)
        boundCamera = camera
        camera.cameraInfo.zoomState.observeForever(zoomObserver)
        camera.cameraInfo.exposureState.observeForever(exposureObserver)
        camera.cameraInfo.torchState.observeForever(torchObserver)
        _hasFlashUnit.value = camera.cameraInfo.hasFlashUnit()
        _activeExtension.value = boundExtension
        _activeFacing.value = facing
        _isBound.value = true
        Log.d(
            TAG,
            "Bound camera facing=$facing rotation=$targetRotation " +
                "extension=$boundExtension ultraHdr=$useUltraHdr",
        )
    }

    private fun buildImageCapture(outputFormat: Int): ImageCapture =
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setFlashMode(flashConstant(_flashMode.value))
            .setOutputFormat(outputFormat)
            .build()

    /** Whether this camera can emit JPEG_R Ultra HDR stills (CameraX 1.4+). */
    private fun isUltraHdrSupported(
        provider: ProcessCameraProvider,
        selector: CameraSelector,
    ): Boolean = runCatching {
        val info = provider.getCameraInfo(selector)
        ImageCapture.getImageCaptureCapabilities(info)
            .supportedOutputFormats
            .contains(ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR)
    }.getOrDefault(false)

    /** Process-wide ExtensionsManager (suspend getInstance, cached). */
    private suspend fun awaitExtensionsManager(
        provider: ProcessCameraProvider,
    ): ExtensionsManager? {
        extensionsManager?.let { return it }
        return runCatching { ExtensionsManager.getInstance(context, provider) }
            .onFailure { Log.w(TAG, "ExtensionsManager unavailable; plain binds only.", it) }
            .getOrNull()
            ?.also { extensionsManager = it }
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
        imageCapture.flashMode = flashConstant(mode)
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
        _activeExtension.value = VendorExtension.NONE
    }

    private fun stopObservingControls() {
        val info = boundCamera?.cameraInfo
        info?.zoomState?.removeObserver(zoomObserver)
        info?.exposureState?.removeObserver(exposureObserver)
        info?.torchState?.removeObserver(torchObserver)
        boundCamera = null
    }

    private fun flashConstant(mode: CaptureFlashMode): Int = when (mode) {
        CaptureFlashMode.OFF -> ImageCapture.FLASH_MODE_OFF
        CaptureFlashMode.AUTO -> ImageCapture.FLASH_MODE_AUTO
        CaptureFlashMode.ON -> ImageCapture.FLASH_MODE_ON
    }

    private fun extensionConstant(extension: VendorExtension): Int = when (extension) {
        VendorExtension.NONE -> ExtensionMode.AUTO
        VendorExtension.NIGHT -> ExtensionMode.NIGHT
        VendorExtension.HDR -> ExtensionMode.HDR
        VendorExtension.BOKEH -> ExtensionMode.BOKEH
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
