package org.omnicam.camera

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.RggbChannelVector
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.camera.camera2.interop.applyCamera2Interop
import androidx.camera.camera2.interop.cameraId
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExposureState
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.SessionConfig
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.TorchState
import androidx.camera.core.ZoomState
import androidx.camera.core.featuregroup.GroupableFeature
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionSessionConfig
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.OutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Thrown when a still capture fails (CameraX reports the cause). */
class CameraCaptureException(
    message: String,
    cause: Throwable? = null,
    /** True when the 10 s capture watchdog fired (HAL hang) and the session was reset. */
    val isWatchdogTimeout: Boolean = false,
) : Exception(message, cause)

/** Thrown when recording cannot start (not bound, already recording, ...). */
class CameraVideoException(message: String, cause: Throwable? = null) :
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

/** Video resolution tier requested from the settings-engine plan (M9). */
enum class VideoQualitySetting {
    UHD,
    FHD,
    HD,
    SD,
}

/**
 * Video session decisions derived from a settings-engine VIDEO plan:
 * target quality, frame rate (60 requests the FPS_60 feature group),
 * 10-bit HLG output, and preview stabilization — all requested as
 * *preferred* FeatureGroup features so unsupported combinations degrade
 * gracefully instead of failing the bind.
 */
data class VideoPlanConfig(
    val quality: VideoQualitySetting,
    val frameRate: Int,
    val enableHlg10Bit: Boolean,
    val enablePreviewStabilization: Boolean,
)

/**
 * Result of a Pro-mode simultaneous capture (M10): [jpegBytes] is null only
 * when the bound format was RAW-only; [rawDngBytes] is null unless the
 * bound camera produced a DNG alongside (or instead of) the JPEG.
 */
data class ProCaptureResult(
    val jpegBytes: ByteArray?,
    val rawDngBytes: ByteArray?,
)

/**
 * Owns the CameraX preview + capture pipeline for the camera screen:
 * lifecycle binding (by facing or by exact camera ID for physical lens
 * switching), optional OEM extension sessions and Ultra HDR output (M8),
 * video recording with FeatureGroup sessions (M9), Pro manual controls
 * via Camera2Interop V2 and RAW/DNG capture (M10), the [SurfaceRequest]
 * stream the Compose viewfinder renders, tap-to-focus metering, pinch
 * zoom, flash cycling, exposure compensation, torch state, and in-memory
 * JPEG capture (bytes are handed to `:storage` for the MediaStore write).
 * Videos record straight into the system gallery (MediaStore).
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

    /** True while a video recording is running. */
    val isRecording: StateFlow<Boolean>

    /** Elapsed recording time in milliseconds (0 while idle). */
    val recordingDurationMs: StateFlow<Long>

    /** Gallery URI (string form) of the most recently finalized video. */
    val lastVideoUri: StateFlow<String?>

    /** Last recording finalize failure, cleared via [clearVideoError]. */
    val videoError: StateFlow<String?>

    /**
     * Binds Preview + ImageCapture for [facing] to [lifecycleOwner],
     * optionally inside an OEM [extension] session and/or with Ultra HDR
     * output (both degrade gracefully when unsupported). [rawCapture]
     * selects a RAW-capable output format (RAW_JPEG preferred, else RAW,
     * else JPEG). Re-binding unbinds the previous camera first. Must be
     * called from the main thread (enforced internally).
     * @throws IllegalStateException when no camera matches [facing]
     */
    suspend fun bind(
        lifecycleOwner: LifecycleOwner,
        facing: CameraLensFacing,
        targetRotation: Int,
        extension: VendorExtension = VendorExtension.NONE,
        ultraHdr: Boolean = false,
        rawCapture: Boolean = false,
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
        rawCapture: Boolean = false,
    ): Boolean

    /**
     * Binds Preview + VideoCapture for [facing] with the M9 [plan]
     * (quality + preferred FeatureGroup features). Any in-flight recording
     * is stopped first.
     * @throws IllegalStateException when no camera matches [facing]
     */
    suspend fun bindForVideo(
        lifecycleOwner: LifecycleOwner,
        facing: CameraLensFacing,
        targetRotation: Int,
        plan: VideoPlanConfig,
    )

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
     * Applies Pro manual controls (M10) to the running session via
     * Camera2Interop V2. Suspends until the repeating request carries the
     * new keys; superseded calls are cancelled by CameraX (logged, not
     * thrown). Never throws except [CancellationException].
     */
    suspend fun applyManualControls(state: ManualControlState)

    /**
     * Starts recording into the gallery (`Movies/OmniCam`). Call from the
     * main thread. [isRecording] flips true on the Start event; completion
     * surfaces via [lastVideoUri] / [videoError].
     * @throws CameraVideoException when video is not bound or already recording
     */
    fun startRecording(audioEnabled: Boolean)

    /** Stops the in-flight recording (finalize arrives asynchronously). */
    fun stopRecording()

    /** Clears a previously reported [videoError]. */
    fun clearVideoError()

    /**
     * Captures one JPEG into memory and returns its bytes (already upright;
     * CameraX applies rotation to the encoded stream). With Ultra HDR
     * output the bytes carry the JPEG_R gainmap.
     * @throws CameraCaptureException when the capture fails
     */
    suspend fun captureJpegBytes(): ByteArray

    /**
     * Pro-mode capture (M10): with a RAW_JPEG-bound camera, captures DNG +
     * JPEG simultaneously to temp files and returns their bytes; with a
     * RAW-only binding returns just the DNG; otherwise (plain JPEG bound)
     * falls back to a single JPEG. Temp files are always deleted.
     * @throws CameraCaptureException when the capture fails
     */
    suspend fun captureProPair(): ProCaptureResult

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

    private val _isRecording = MutableStateFlow(false)
    override val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _recordingDurationMs = MutableStateFlow(0L)
    override val recordingDurationMs: StateFlow<Long> = _recordingDurationMs.asStateFlow()

    private val _lastVideoUri = MutableStateFlow<String?>(null)
    override val lastVideoUri: StateFlow<String?> = _lastVideoUri.asStateFlow()

    private val _videoError = MutableStateFlow<String?>(null)
    override val videoError: StateFlow<String?> = _videoError.asStateFlow()

    private val preview: Preview = Preview.Builder().build().apply {
        // CameraXViewfinder completes each SurfaceRequest we publish here.
        setSurfaceProvider { request -> _surfaceRequests.value = request }
    }

    /** Rebuilt on every photo bind (output format / flash mode are build-time). */
    private var imageCapture: ImageCapture = buildImageCapture(ImageCapture.OUTPUT_FORMAT_JPEG)

    /** Output format of the currently built [imageCapture] (drives RAW paths). */
    private var boundOutputFormat: Int = ImageCapture.OUTPUT_FORMAT_JPEG

    /** Rebuilt on every video bind (quality is build-time). */
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null

    private var boundCamera: Camera? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var extensionsManager: ExtensionsManager? = null

    private val watchdog = CaptureWatchdog()

    private val sentinel: CrashSentinel by lazy { CrashSentinel.from(context) }

    /** Parameters of the latest photo bind, reused for watchdog session resets. */
    private var boundSession: BoundSession? = null

    private data class BoundSession(
        val lifecycleOwner: LifecycleOwner,
        val selector: CameraSelector,
        val facing: CameraLensFacing,
        val targetRotation: Int,
        val extension: VendorExtension,
        val ultraHdr: Boolean,
        val rawCapture: Boolean,
        val extensionsManager: ExtensionsManager?,
    )

    private val zoomObserver = Observer<ZoomState> { state ->
        if (state != null) {
            _zoomRatio.value = state.zoomRatio
            _minZoomRatio.value = state.minZoomRatio
            _maxZoomRatio.value = state.maxZoomRatio
        }
    }

    private fun updateExposureState(state: ExposureState?) {
        if (state != null) {
            _exposureIndex.value = state.exposureCompensationIndex
            val range = state.exposureCompensationRange
            _exposureRange.value = range.lower..range.upper
            // CameraX exposes exposureCompensationStep as a Rational EV step.
            _exposureStep.value = state.exposureCompensationStep.toFloat()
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
        rawCapture: Boolean,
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
            bindLocked(
                provider, lifecycleOwner, selector, facing, targetRotation,
                extension, ultraHdr, rawCapture, manager,
            )
        }
    }

    override suspend fun bindToCameraId(
        lifecycleOwner: LifecycleOwner,
        cameraId: String,
        facing: CameraLensFacing,
        targetRotation: Int,
        extension: VendorExtension,
        ultraHdr: Boolean,
        rawCapture: Boolean,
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
                bindLocked(
                    provider, lifecycleOwner, selector, facing, targetRotation,
                    extension, ultraHdr, rawCapture, manager,
                )
            }.onFailure {
                Log.w(TAG, "Binding camera id $cameraId failed; caller falls back.", it)
            }.isSuccess
        }
    }

    override suspend fun bindForVideo(
        lifecycleOwner: LifecycleOwner,
        facing: CameraLensFacing,
        targetRotation: Int,
        plan: VideoPlanConfig,
    ) {
        withContext(Dispatchers.Main) {
            stopRecordingInternal()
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

            stopObservingControls()
            provider.unbindAll()

            val recorder = Recorder.Builder()
                .setQualitySelector(qualitySelectorFor(plan.quality))
                .build()
            val capture = VideoCapture.withOutput(recorder)
            videoCapture = capture
            boundSession = null
            preview.targetRotation = targetRotation
            capture.targetRotation = targetRotation

            // Preferred (best-effort) features in priority order: HLG > 60fps > stab.
            val features = mutableListOf<GroupableFeature>()
            if (plan.enableHlg10Bit) features += GroupableFeature.HDR_HLG10
            if (plan.frameRate >= 60) features += GroupableFeature.FPS_60
            if (plan.enablePreviewStabilization) features += GroupableFeature.PREVIEW_STABILIZATION

            val camera = if (features.isEmpty()) {
                provider.bindToLifecycle(lifecycleOwner, selector, preview, capture)
            } else {
                val sessionConfig = SessionConfig(
                    useCases = listOf(preview, capture),
                    preferredFeatureGroup = features,
                )
                sessionConfig.setFeatureSelectionListener(
                    ContextCompat.getMainExecutor(context),
                ) { selected ->
                    Log.d(TAG, "Video session features selected: $selected")
                }
                runCatching {
                    provider.bindToLifecycle(lifecycleOwner, selector, sessionConfig)
                }.onFailure {
                    Log.w(TAG, "FeatureGroup video session failed; plain bind.", it)
                }.getOrNull() ?: provider.bindToLifecycle(lifecycleOwner, selector, preview, capture)
            }

            boundCamera = camera
            camera.cameraInfo.zoomState.observeForever(zoomObserver)
            updateExposureState(camera.cameraInfo.exposureState)
            camera.cameraInfo.torchState.observeForever(torchObserver)
            _hasFlashUnit.value = camera.cameraInfo.hasFlashUnit()
            _activeExtension.value = VendorExtension.NONE
            _activeFacing.value = facing
            _isBound.value = true
            Log.d(
                TAG,
                "Bound video camera facing=$facing rotation=$targetRotation " +
                    "quality=${plan.quality} fps=${plan.frameRate} " +
                    "hlg=${plan.enableHlg10Bit} stab=${plan.enablePreviewStabilization}",
            )
        }
    }

    /** Ordered quality fallback chain starting at the plan's target tier. */
    private fun qualitySelectorFor(target: VideoQualitySetting): QualitySelector {
        val ordered = when (target) {
            VideoQualitySetting.UHD ->
                listOf(Quality.UHD, Quality.QHD, Quality.FHD, Quality.HD, Quality.SD)
            VideoQualitySetting.FHD ->
                listOf(Quality.FHD, Quality.HD, Quality.SD)
            VideoQualitySetting.HD ->
                listOf(Quality.HD, Quality.SD)
            VideoQualitySetting.SD ->
                listOf(Quality.SD)
        }
        return QualitySelector.fromOrderedList(
            ordered,
            FallbackStrategy.lowerQualityOrHigherThan(Quality.SD),
        )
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
        rawCapture: Boolean,
        extensionsManager: ExtensionsManager?,
    ) {
        boundSession = BoundSession(
            lifecycleOwner, selector, facing, targetRotation,
            extension, ultraHdr, rawCapture, extensionsManager,
        )
        stopObservingControls()
        provider.unbindAll()
        // Photo binds never keep a stale video use case around.
        videoCapture = null

        val outputFormat = selectOutputFormat(provider, selector, ultraHdr, rawCapture)
        boundOutputFormat = outputFormat
        imageCapture = buildImageCapture(outputFormat)
        preview.targetRotation = targetRotation
        imageCapture.targetRotation = targetRotation

        var boundExtension = VendorExtension.NONE
        val extensionCamera = if (extension != VendorExtension.NONE && extensionsManager != null) {
            val modeConstant = extensionConstant(extension)
            val probeId = PROBE_EXTENSION_PREFIX + extension.name
            val available = runCatching {
                extensionsManager.isExtensionAvailable(selector, modeConstant)
            }.getOrDefault(false)
            when {
                !available -> {
                    Log.d(TAG, "Extension $extension not available for selector; plain bind.")
                    null
                }
                sentinel.isBlacklisted(probeId) -> {
                    // Crashed inside this extension session before (DESIGN.md
                    // section 7.3): never attempt it again on this fingerprint.
                    Log.w(TAG, "Extension $extension blacklisted by crash sentinel; plain bind.")
                    null
                }
                else -> {
                    sentinel.beginProbe(probeId)
                    try {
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
                    } finally {
                        sentinel.clear()
                    }
                }
            }
        } else {
            null
        }

        val camera = extensionCamera
            ?: provider.bindToLifecycle(lifecycleOwner, selector, preview, imageCapture)
        boundCamera = camera
        camera.cameraInfo.zoomState.observeForever(zoomObserver)
        updateExposureState(camera.cameraInfo.exposureState)
        camera.cameraInfo.torchState.observeForever(torchObserver)
        _hasFlashUnit.value = camera.cameraInfo.hasFlashUnit()
        _activeExtension.value = boundExtension
        _activeFacing.value = facing
        _isBound.value = true
        Log.d(
            TAG,
            "Bound camera facing=$facing rotation=$targetRotation " +
                "extension=$boundExtension outputFormat=$outputFormat",
        )
    }

    /** Picks the ImageCapture output format for this bind (RAW > UltraHDR > JPEG). */
    private fun selectOutputFormat(
        provider: ProcessCameraProvider,
        selector: CameraSelector,
        ultraHdr: Boolean,
        rawCapture: Boolean,
    ): Int {
        if (rawCapture && sentinel.isBlacklisted(PROBE_RAW_CAPTURE)) {
            Log.w(TAG, "RAW blacklisted by crash sentinel; JPEG instead.")
            return ImageCapture.OUTPUT_FORMAT_JPEG
        }
        if (rawCapture) {
            if (isFormatSupported(provider, selector, ImageCapture.OUTPUT_FORMAT_RAW_JPEG)) {
                return ImageCapture.OUTPUT_FORMAT_RAW_JPEG
            }
            if (isFormatSupported(provider, selector, ImageCapture.OUTPUT_FORMAT_RAW)) {
                return ImageCapture.OUTPUT_FORMAT_RAW
            }
            Log.d(TAG, "RAW requested but unsupported for selector; JPEG.")
            return ImageCapture.OUTPUT_FORMAT_JPEG
        }
        if (ultraHdr && isFormatSupported(provider, selector, ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR)) {
            return ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR
        }
        if (ultraHdr) {
            Log.d(TAG, "Ultra HDR requested but not supported for selector; plain JPEG.")
        }
        return ImageCapture.OUTPUT_FORMAT_JPEG
    }

    /** Whether this camera advertises an ImageCapture output format. */
    private fun isFormatSupported(
        provider: ProcessCameraProvider,
        selector: CameraSelector,
        format: Int,
    ): Boolean = runCatching {
        val info = provider.getCameraInfo(selector)
        ImageCapture.getImageCaptureCapabilities(info)
            .supportedOutputFormats
            .contains(format)
    }.getOrDefault(false)

    private fun buildImageCapture(outputFormat: Int): ImageCapture =
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setFlashMode(flashConstant(_flashMode.value))
            .setOutputFormat(outputFormat)
            .build()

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
        videoCapture?.targetRotation = rotation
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
        val clamped = index.coerceIn(range.first, range.last)
        camera.cameraControl.setExposureCompensationIndex(clamped)
        _exposureIndex.value = clamped
    }

    override fun setTorchEnabled(enabled: Boolean) {
        boundCamera?.cameraControl?.enableTorch(enabled)
    }

    override suspend fun applyManualControls(state: ManualControlState) {
        val camera = boundCamera ?: return
        try {
            camera.cameraControl.applyCamera2Interop {
                if (state.exposureManual) {
                    captureRequest[CaptureRequest.CONTROL_AE_MODE] =
                        CaptureRequest.CONTROL_AE_MODE_OFF
                    captureRequest[CaptureRequest.SENSOR_SENSITIVITY] = state.iso
                    captureRequest[CaptureRequest.SENSOR_EXPOSURE_TIME] = state.shutterNs
                } else {
                    captureRequest[CaptureRequest.CONTROL_AE_MODE] =
                        CaptureRequest.CONTROL_AE_MODE_ON
                    clearCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY)
                    clearCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME)
                }
                if (state.focusManual) {
                    captureRequest[CaptureRequest.CONTROL_AF_MODE] =
                        CaptureRequest.CONTROL_AF_MODE_OFF
                    captureRequest[CaptureRequest.LENS_FOCUS_DISTANCE] =
                        state.focusDistanceDiopters
                } else {
                    captureRequest[CaptureRequest.CONTROL_AF_MODE] =
                        if (videoCapture != null) {
                            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                        } else {
                            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                        }
                    clearCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE)
                }
                if (state.wbManual) {
                    val gains = kelvinToCorrectionGains(state.wbKelvin)
                    captureRequest[CaptureRequest.CONTROL_AWB_MODE] =
                        CaptureRequest.CONTROL_AWB_MODE_OFF
                    captureRequest[CaptureRequest.COLOR_CORRECTION_GAINS] =
                        RggbChannelVector(gains[0], gains[1], gains[2], gains[3])
                    captureRequest[CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE] =
                        CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_OFF
                } else {
                    captureRequest[CaptureRequest.CONTROL_AWB_MODE] =
                        CaptureRequest.CONTROL_AWB_MODE_AUTO
                    clearCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_GAINS)
                    clearCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // Superseded updates (OperationCanceledException) are expected
            // while dragging sliders; anything else is logged and dropped.
            Log.d(TAG, "applyManualControls ignored: ${t.message}")
        }
    }

    override fun startRecording(audioEnabled: Boolean) {
        val capture = videoCapture
            ?: throw CameraVideoException("Video is not bound. Switch to VIDEO mode first.")
        if (activeRecording != null) {
            throw CameraVideoException("A recording is already in progress.")
        }
        _videoError.value = null
        val pending = when (val outputOptions = createVideoOutputOptions()) {
            is MediaStoreOutputOptions -> capture.output.prepareRecording(context, outputOptions)
            is FileOutputOptions -> capture.output.prepareRecording(context, outputOptions)
            else -> throw CameraVideoException("Unsupported video output options: $outputOptions")
        }
        if (audioEnabled &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            pending.withAudioEnabled()
        } else if (audioEnabled) {
            Log.w(TAG, "RECORD_AUDIO permission missing; recording video without audio.")
        }
        activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
            onVideoEvent(event)
        }
        Log.d(TAG, "Recording requested (audio=$audioEnabled).")
    }

    override fun stopRecording() {
        stopRecordingInternal()
    }

    override fun clearVideoError() {
        _videoError.value = null
    }

    private fun stopRecordingInternal() {
        val recording = activeRecording ?: run {
            _isRecording.value = false
            return
        }
        runCatching { recording.stop() }
            .onFailure { Log.w(TAG, "stop() failed during teardown.", it) }
        // Finalize event (if any) arrives asynchronously and clears state.
    }

    private fun onVideoEvent(event: VideoRecordEvent) {
        when (event) {
            is VideoRecordEvent.Start -> {
                _isRecording.value = true
                _recordingDurationMs.value = 0L
                Log.d(TAG, "Recording started.")
            }
            is VideoRecordEvent.Status -> {
                _recordingDurationMs.value = event.recordingStats.recordedDurationNanos / 1_000_000L
            }
            is VideoRecordEvent.Finalize -> {
                activeRecording?.let { runCatching { it.close() } }
                activeRecording = null
                _isRecording.value = false
                _recordingDurationMs.value = 0L
                if (event.hasError()) {
                    _videoError.value = "Recording failed (error ${event.error})."
                    Log.w(TAG, "Recording finalize error: ${event.error}")
                } else {
                    val uri = event.outputResults.outputUri
                    when {
                        uri == Uri.EMPTY -> {
                            _videoError.value = "Recording finished without an output."
                            Log.w(TAG, "Recording finalize carried no output.")
                        }
                        uri.scheme == "file" -> {
                            val file = uri.path?.let(::File)
                            if (file != null) {
                                scanVideoFile(file)
                            } else {
                                _lastVideoUri.value = uri.toString()
                            }
                        }
                        else -> {
                            _lastVideoUri.value = uri.toString()
                            Log.d(TAG, "Video saved: $uri")
                        }
                    }
                }
            }
        }
    }

    /** Pre-API-29 path: index the file we recorded to `getExternalFilesDir`. */
    private fun scanVideoFile(file: File) {
        MediaScannerConnection.scanFile(
            context,
            arrayOf(file.absolutePath),
            arrayOf("video/mp4"),
        ) { _, scannedUri ->
            _lastVideoUri.value = scannedUri?.toString() ?: file.absolutePath
            Log.d(TAG, "Video file indexed: $file")
        }
    }

    private fun createVideoOutputOptions(): OutputOptions {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, videoFileName())
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/OmniCam")
            }
            MediaStoreOutputOptions.Builder(
                context.contentResolver,
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            )
                .setContentValues(values)
                .build()
        } else {
            val directory = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
                ?: File(context.cacheDir, "movies")
            directory.mkdirs()
            FileOutputOptions.Builder(File(directory, videoFileName())).build()
        }
    }

    private fun videoFileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "omnicam_VID_$stamp.mp4"
    }

    override suspend fun captureJpegBytes(): ByteArray {
        if (!_isBound.value) {
            throw CameraCaptureException("Camera is not bound; cannot capture.")
        }
        return runCaptureWithWatchdog { captureJpegBytesOnMain() }
    }

    /** Raw in-memory JPEG capture on the main thread (watchdog lives in [captureJpegBytes]). */
    private suspend fun captureJpegBytesOnMain(): ByteArray =
        withContext(Dispatchers.Main) {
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

    override suspend fun captureProPair(): ProCaptureResult {
        if (!_isBound.value) {
            throw CameraCaptureException("Camera is not bound; cannot capture.")
        }
        return runCaptureWithWatchdog { captureProPairOnMain() }
    }

    private suspend fun captureProPairOnMain(): ProCaptureResult =
        withContext(Dispatchers.Main) {
            when (boundOutputFormat) {
                ImageCapture.OUTPUT_FORMAT_RAW_JPEG -> captureRawWithSentinel(dual = true)
                ImageCapture.OUTPUT_FORMAT_RAW -> ProCaptureResult(
                    jpegBytes = null,
                    rawDngBytes = captureRawWithSentinel(dual = false).rawDngBytes,
                )
                else -> ProCaptureResult(
                    jpegBytes = captureJpegBytesOnMain(),
                    rawDngBytes = null,
                )
            }
        }

    /**
     * Sentinel-guarded RAW capture (DESIGN.md section 7.3): the probe id is
     * committed before the HAL file capture and cleared after; a crash in
     * between blacklists RAW for this fingerprint on next launch.
     */
    private suspend fun captureRawWithSentinel(dual: Boolean): ProCaptureResult {
        sentinel.beginProbe(PROBE_RAW_CAPTURE)
        try {
            return captureFilesToPair(dual)
        } finally {
            sentinel.clear()
        }
    }

    /**
     * Runs a capture under the 10 s watchdog (DESIGN.md section 7.4). On
     * timeout the camera session is reset (rebind with the stored bind
     * parameters) before the timeout exception propagates to the caller.
     */
    private suspend fun <T> runCaptureWithWatchdog(block: suspend () -> T): T {
        try {
            return watchdog.run { block() }
        } catch (e: CameraCaptureException) {
            if (e.isWatchdogTimeout) {
                resetSessionAfterWatchdog()
            }
            throw e
        }
    }

    private suspend fun resetSessionAfterWatchdog() {
        val session = boundSession
        val provider = cameraProvider
        if (session == null || provider == null) {
            Log.w(TAG, "Watchdog timeout but no stored session/provider to reset with.")
            return
        }
        withContext(Dispatchers.Main) {
            runCatching {
                bindLocked(
                    provider,
                    session.lifecycleOwner,
                    session.selector,
                    session.facing,
                    session.targetRotation,
                    session.extension,
                    session.ultraHdr,
                    session.rawCapture,
                    session.extensionsManager,
                )
            }.onFailure {
                Log.w(TAG, "Session reset after watchdog timeout failed.", it)
            }
        }
        Log.w(TAG, "Watchdog timeout: camera session was reset.")
    }

    /**
     * Captures via file output(s) into temp cache files and reads the bytes
     * back. [dual]=true uses the simultaneous RAW+JPEG overload (callback
     * fires twice; order-independent since we read both files after).
     */
    private suspend fun captureFilesToPair(dual: Boolean): ProCaptureResult {
        val stamp = System.currentTimeMillis()
        val rawFile = File(context.cacheDir, "omnicam_raw_$stamp.dng")
        val jpegFile = File(context.cacheDir, "omnicam_jpeg_$stamp.jpg")
        try {
            suspendCancellableCoroutine<Unit> { continuation ->
                var remaining = if (dual) 2 else 1
                val callback = object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(results: ImageCapture.OutputFileResults) {
                        remaining -= 1
                        if (remaining == 0 && continuation.isActive) {
                            continuation.resume(Unit)
                        }
                    }

                    override fun onError(exception: ImageCaptureException) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(
                                CameraCaptureException(
                                    "Pro capture failed: ${exception.message}",
                                    exception,
                                ),
                            )
                        }
                    }
                }
                val executor = ContextCompat.getMainExecutor(context)
                if (dual) {
                    imageCapture.takePicture(
                        ImageCapture.OutputFileOptions.Builder(rawFile).build(),
                        ImageCapture.OutputFileOptions.Builder(jpegFile).build(),
                        executor,
                        callback,
                    )
                } else {
                    imageCapture.takePicture(
                        ImageCapture.OutputFileOptions.Builder(rawFile).build(),
                        executor,
                        callback,
                    )
                }
            }
            return withContext(Dispatchers.IO) {
                ProCaptureResult(
                    jpegBytes = if (dual) readTempBytes(jpegFile, "JPEG") else null,
                    rawDngBytes = readTempBytes(rawFile, "RAW"),
                )
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                rawFile.delete()
                jpegFile.delete()
            }
        }
    }

    private fun readTempBytes(file: File, label: String): ByteArray {
        if (!file.exists() || file.length() == 0L) {
            throw CameraCaptureException("Pro capture produced no $label output.")
        }
        return file.readBytes()
    }

    override fun release() {
        stopRecordingInternal()
        activeRecording?.let { runCatching { it.close() } }
        activeRecording = null
        val cameraToUnbind = cameraProvider
        val infoToUnobserve = boundCamera?.cameraInfo
        boundCamera = null
        if (Looper.myLooper() == Looper.getMainLooper()) {
            infoToUnobserve?.zoomState?.removeObserver(zoomObserver)
            infoToUnobserve?.torchState?.removeObserver(torchObserver)
            cameraToUnbind?.unbindAll()
        } else {
            Handler(Looper.getMainLooper()).post {
                infoToUnobserve?.zoomState?.removeObserver(zoomObserver)
                infoToUnobserve?.torchState?.removeObserver(torchObserver)
                cameraToUnbind?.unbindAll()
            }
        }
        videoCapture = null
        boundSession = null
        _surfaceRequests.value = null
        _activeFacing.value = null
        _isBound.value = false
        _hasFlashUnit.value = false
        _exposureIndex.value = 0
        _exposureRange.value = 0..0
        _exposureStep.value = 0f
        _torchEnabled.value = false
        _activeExtension.value = VendorExtension.NONE
        _isRecording.value = false
        _recordingDurationMs.value = 0L
    }

    private fun stopObservingControls() {
        val info = boundCamera?.cameraInfo
        if (info != null) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                info.zoomState.removeObserver(zoomObserver)
                info.torchState.removeObserver(torchObserver)
            } else {
                Handler(Looper.getMainLooper()).post {
                    info.zoomState.removeObserver(zoomObserver)
                    info.torchState.removeObserver(torchObserver)
                }
            }
        }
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

        /** Crash-sentinel probe ids (DESIGN.md section 7.3). */
        const val PROBE_RAW_CAPTURE = "raw_capture"
        const val PROBE_EXTENSION_PREFIX = "extension_"
    }
}
