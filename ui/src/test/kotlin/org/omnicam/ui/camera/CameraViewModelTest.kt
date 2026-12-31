package org.omnicam.ui.camera

import androidx.camera.core.SurfaceRequest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.omnicam.camera.CameraCaptureException
import org.omnicam.camera.CameraController
import org.omnicam.camera.CameraLensFacing
import org.omnicam.camera.CaptureFlashMode
import org.omnicam.camera.ManualControlState
import org.omnicam.camera.ProCaptureResult
import org.omnicam.camera.CameraVideoException
import org.omnicam.camera.VendorExtension
import org.omnicam.camera.VideoPlanConfig
import org.omnicam.camera.VideoQualitySetting
import org.omnicam.profiler.DeviceProfileBuildPhase
import org.omnicam.profiler.DeviceProfilerRepository
import org.omnicam.profiler.model.BenchmarkResults
import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.profiler.model.HardwareLevel
import org.omnicam.profiler.model.LensFacing
import org.omnicam.profiler.model.LensLabel
import org.omnicam.profiler.model.SystemInfo
import org.omnicam.settings.model.CaptureEngine
import org.omnicam.settings.model.CapturePlan
import org.omnicam.settings.model.ExtensionMode
import org.omnicam.settings.MemorySample
import org.omnicam.settings.MemorySampler
import org.omnicam.settings.ThermalGovernor
import org.omnicam.settings.ThermalSample
import org.omnicam.settings.ThermalSampler
import org.omnicam.settings.model.OutputFormat
import org.omnicam.storage.InsufficientStorageException
import org.omnicam.storage.JpegToSave
import org.omnicam.storage.MediaStoreWriter
import org.omnicam.storage.SavedPhoto
import org.omnicam.storage.StorageWriteException
import kotlin.math.abs

@OptIn(ExperimentalCoroutinesApi::class)
class CameraViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeLifecycleOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle
            get() = registry
    }

    private class FakeCameraController : CameraController {
        override val surfaceRequests = MutableStateFlow<SurfaceRequest?>(null)
        override val zoomRatio = MutableStateFlow(1.0f)
        override val minZoomRatio = MutableStateFlow(1.0f)
        override val maxZoomRatio = MutableStateFlow(10.0f)
        override val isBound = MutableStateFlow(false)
        override val activeFacing = MutableStateFlow<CameraLensFacing?>(null)
        override val activeExtension = MutableStateFlow(VendorExtension.NONE)
        override val flashMode = MutableStateFlow(CaptureFlashMode.AUTO)
        override val hasFlashUnit = MutableStateFlow(true)
        override val exposureIndex = MutableStateFlow(0)
        override val exposureRange = MutableStateFlow(0..0)
        override val exposureStep = MutableStateFlow(0.33f)
        override val torchEnabled = MutableStateFlow(false)
        override val isRecording = MutableStateFlow(false)
        override val recordingDurationMs = MutableStateFlow(0L)
        override val lastVideoUri = MutableStateFlow<String?>(null)
        override val videoError = MutableStateFlow<String?>(null)

        var boundFacing: CameraLensFacing? = null
        var bindCount = 0
        var failBind = false
        var boundCameraId: String? = null
        var bindByIdSucceeds = true
        var extensionAvailable = true
        var lastExtension: VendorExtension = VendorExtension.NONE
        var lastUltraHdr = false
        var lastRawCapture = false
        var lastManualState: ManualControlState? = null
        var applyManualCount = 0
        var proPairResult: ProCaptureResult? = null
        var proPairFailure: Throwable? = null
        var lastVideoPlan: VideoPlanConfig? = null
        var bindForVideoCount = 0
        var videoBound = false
        var startAudioEnabled: Boolean? = null
        var startFailure: Throwable? = null
        var lastSetZoomRatio: Float? = null
        var flashModesSet = mutableListOf<CaptureFlashMode>()
        var jpegBytes: ByteArray = byteArrayOf(1, 2, 3)
        var captureFailure: Throwable? = null
        var released = false

        override suspend fun bind(
            lifecycleOwner: LifecycleOwner,
            facing: CameraLensFacing,
            targetRotation: Int,
            extension: VendorExtension,
            ultraHdr: Boolean,
            rawCapture: Boolean,
        ) {
            bindCount += 1
            videoBound = false
            lastExtension = extension
            lastUltraHdr = ultraHdr
            lastRawCapture = rawCapture
            if (failBind) throw IllegalStateException("no camera")
            boundFacing = facing
            activeFacing.value = facing
            activeExtension.value =
                if (extension != VendorExtension.NONE && extensionAvailable) extension
                else VendorExtension.NONE
            isBound.value = true
        }

        override suspend fun bindToCameraId(
            lifecycleOwner: LifecycleOwner,
            cameraId: String,
            facing: CameraLensFacing,
            targetRotation: Int,
            extension: VendorExtension,
            ultraHdr: Boolean,
            rawCapture: Boolean,
        ): Boolean {
            lastExtension = extension
            lastUltraHdr = ultraHdr
            lastRawCapture = rawCapture
            videoBound = false
            if (!bindByIdSucceeds) return false
            boundCameraId = cameraId
            boundFacing = facing
            activeFacing.value = facing
            activeExtension.value =
                if (extension != VendorExtension.NONE && extensionAvailable) extension
                else VendorExtension.NONE
            isBound.value = true
            return true
        }

        override suspend fun bindForVideo(
            lifecycleOwner: LifecycleOwner,
            facing: CameraLensFacing,
            targetRotation: Int,
            plan: VideoPlanConfig,
        ) {
            bindForVideoCount += 1
            lastVideoPlan = plan
            boundFacing = facing
            activeFacing.value = facing
            activeExtension.value = VendorExtension.NONE
            isBound.value = true
            videoBound = true
        }

        override fun startRecording(audioEnabled: Boolean) {
            startFailure?.let { throw it }
            if (!videoBound) {
                throw CameraVideoException("Video is not bound. Switch to VIDEO mode first.")
            }
            startAudioEnabled = audioEnabled
            isRecording.value = true
        }

        override fun stopRecording() {
            if (isRecording.value) {
                isRecording.value = false
                lastVideoUri.value = "content://media/external/video/media/7"
            }
        }

        override fun clearVideoError() {
            videoError.value = null
        }

        override fun setTargetRotation(rotation: Int) = Unit

        override fun tapToFocus(x: Float, y: Float, widthPx: Float, heightPx: Float) = Unit

        override fun setZoomRatio(ratio: Float) {
            lastSetZoomRatio = ratio.coerceIn(minZoomRatio.value, maxZoomRatio.value)
            zoomRatio.value = lastSetZoomRatio!!
        }

        override fun setFlashMode(mode: CaptureFlashMode) {
            flashModesSet += mode
            flashMode.value = mode
        }

        override fun setExposureCompensationIndex(index: Int) {
            exposureIndex.value = index.coerceIn(exposureRange.value.first, exposureRange.value.last)
        }

        override fun setTorchEnabled(enabled: Boolean) {
            torchEnabled.value = enabled
        }

        override suspend fun captureJpegBytes(): ByteArray {
            captureFailure?.let { throw it }
            return jpegBytes
        }

        override suspend fun applyManualControls(state: ManualControlState) {
            lastManualState = state
            applyManualCount += 1
        }

        override suspend fun captureProPair(): ProCaptureResult {
            proPairFailure?.let { throw it }
            return proPairResult
                ?: ProCaptureResult(jpegBytes = jpegBytes, rawDngBytes = byteArrayOf(9, 9, 9))
        }

        override fun release() {
            released = true
            isRecording.value = false
            isBound.value = false
            activeFacing.value = null
        }
    }

    private class FakeMediaStoreWriter : MediaStoreWriter {
        var saved: JpegToSave? = null
        val savedAll = mutableListOf<JpegToSave>()
        var saveCount = 0
        var failure: Throwable? = null

        override suspend fun saveJpeg(jpeg: JpegToSave): SavedPhoto {
            saveCount += 1
            savedAll += jpeg
            failure?.let { throw it }
            saved = jpeg
            return SavedPhoto(
                uri = "content://media/external/images/media/42",
                widthPx = 4000,
                heightPx = 3000,
                capturedAtEpochMs = jpeg.capturedAtEpochMs,
            )
        }
    }

    private class FakeRepository(
        profile: DeviceProfile? = null,
    ) : DeviceProfilerRepository {
        override val profileFlow: StateFlow<DeviceProfile?> = MutableStateFlow(profile)
        override val buildPhaseFlow: StateFlow<DeviceProfileBuildPhase> =
            MutableStateFlow(DeviceProfileBuildPhase.DONE)

        override suspend fun cachedProfileIfValid(): DeviceProfile? = profileFlow.value

        override suspend fun loadProfile(forceRefresh: Boolean): DeviceProfile =
            profileFlow.value ?: throw IllegalStateException("no profile")

        override suspend fun refresh(): DeviceProfile = loadProfile(forceRefresh = true)
    }

    private fun camera(
        id: String,
        facing: LensFacing = LensFacing.BACK,
        label: LensLabel = LensLabel.WIDE,
        focal: Double = 24.0,
        isLogical: Boolean = false,
        hardwareLevel: HardwareLevel = HardwareLevel.LEVEL_3,
        supportsUltraHdr: Boolean = false,
        supportsRaw: Boolean = false,
        supportsTenBitHlg: Boolean = false,
        supportsPreviewStab: Boolean = false,
        maxVideoResolution: String? = null,
        supportedVideoFps: List<Int> = emptyList(),
        supportsManualSensor: Boolean = false,
        isoRange: List<Int> = listOf(0, 0),
        exposureRangeNs: List<Long> = listOf(0L, 0L),
        minFocusDistanceDiopters: Double = 0.0,
    ) = CameraSensorProfile(
        id = id,
        isLogical = isLogical,
        facing = facing,
        hardwareLevel = hardwareLevel,
        focalLength35mmEq = focal,
        lensLabel = label,
        supportsUltraHdr = supportsUltraHdr,
        supportsRaw = supportsRaw,
        supportsTenBitHlg = supportsTenBitHlg,
        supportsPreviewStab = supportsPreviewStab,
        maxVideoResolution = maxVideoResolution,
        supportedVideoFps = supportedVideoFps,
        supportsManualSensor = supportsManualSensor,
        isoRange = isoRange,
        exposureRangeNs = exposureRangeNs,
        minFocusDistanceDiopters = minFocusDistanceDiopters,
    )

    private fun profileWithTripleBackAndFront() = DeviceProfile(
        buildFingerprint = "google/tegu/tegu:17/XYZ/123:user/release-keys",
        profiledAtEpochMs = 1_700_000_000_000L,
        deviceTier = 3,
        system = SystemInfo(
            apiLevel = 36,
            mediaPerformanceClass = 35,
            totalRamMb = 12288,
            isLowRamDevice = false,
        ),
        cameras = listOf(
            camera(id = "0", label = LensLabel.UW, focal = 13.0),
            camera(id = "1", label = LensLabel.WIDE, focal = 24.0),
            camera(id = "2", label = LensLabel.TELE, focal = 72.0),
            camera(id = "5", facing = LensFacing.FRONT, label = LensLabel.FRONT, focal = 25.0),
        ),
    )

    private fun pixelProfile() = DeviceProfile(
        buildFingerprint = "google/tegu/tegu:17/XYZ/123:user/release-keys",
        profiledAtEpochMs = 1_700_000_000_000L,
        deviceTier = 3,
        system = SystemInfo(
            apiLevel = 36,
            mediaPerformanceClass = 35,
            totalRamMb = 12288,
            isLowRamDevice = false,
        ),
        benchmarks = BenchmarkResults(storageWriteMBps = 400.0),
        cameras = listOf(
            camera(
                id = "1",
                label = LensLabel.WIDE,
                focal = 24.0,
                supportsUltraHdr = true,
                supportsRaw = true,
            ),
        ),
    )

    private fun legacyProfile() = DeviceProfile(
        buildFingerprint = "motorola/ellis/ellis:11/RT/123:user/release-keys",
        profiledAtEpochMs = 1_700_000_000_000L,
        deviceTier = 0,
        system = SystemInfo(
            apiLevel = 30,
            mediaPerformanceClass = 0,
            totalRamMb = 2048,
            isLowRamDevice = true,
        ),
        cameras = listOf(
            camera(
                id = "0",
                label = LensLabel.WIDE,
                focal = 26.0,
                hardwareLevel = HardwareLevel.LEGACY,
            ),
        ),
    )

    private fun burstProfile() = pixelProfile().copy(
        benchmarks = BenchmarkResults(storageWriteMBps = 400.0, useVulkanCompute = true),
    )

    private fun pixelVideoProfile() = DeviceProfile(
        buildFingerprint = "google/tegu/tegu:17/XYZ/123:user/release-keys",
        profiledAtEpochMs = 1_700_000_000_000L,
        deviceTier = 3,
        system = SystemInfo(
            apiLevel = 36,
            mediaPerformanceClass = 35,
            totalRamMb = 12288,
            isLowRamDevice = false,
        ),
        cameras = listOf(
            camera(
                id = "1",
                label = LensLabel.WIDE,
                focal = 24.0,
                supportsTenBitHlg = true,
                supportsPreviewStab = true,
                maxVideoResolution = "3840x2160",
                supportedVideoFps = listOf(30, 60),
            ),
        ),
    )

    private class FakeThermalSampler(
        var sample: ThermalSample = ThermalSample(headroom = 0f, status = 0),
    ) : ThermalSampler {
        override fun sample(): ThermalSample = this.sample
    }

    private class FakeMemorySampler(
        var sample: MemorySample = MemorySample(availableMemoryMb = 8000, totalMemoryMb = 12000),
    ) : MemorySampler {
        override fun sample(): MemorySample = this.sample
    }

    private lateinit var fakeThermalSampler: FakeThermalSampler
    private lateinit var fakeMemorySampler: FakeMemorySampler
    private lateinit var thermalGovernor: ThermalGovernor

    private fun viewModel(
        controller: FakeCameraController = FakeCameraController(),
        writer: FakeMediaStoreWriter = FakeMediaStoreWriter(),
        repository: FakeRepository = FakeRepository(),
    ): Triple<CameraViewModel, FakeCameraController, FakeMediaStoreWriter> {
        fakeThermalSampler = FakeThermalSampler()
        fakeMemorySampler = FakeMemorySampler()
        thermalGovernor = ThermalGovernor(
            sampler = fakeThermalSampler,
            scope = CoroutineScope(testDispatcher),
        )
        val vm = CameraViewModel(controller, writer, repository, thermalGovernor, fakeMemorySampler)
        // Stop the 10 s poll loop right away: advanceUntilIdle() would never
        // terminate against a self-rescheduling loop. Thermal tests restart it.
        thermalGovernor.stop()
        return Triple(vm, controller, writer)
    }

    @Test
    fun bindCamera_bindsBackCameraByDefault() = runTest(testDispatcher.scheduler) {
        val (viewModel, controller, _) = viewModel()
        viewModel.bindCamera(FakeLifecycleOwner(), targetRotation = 0)
        advanceUntilIdle()

        assertEquals(CameraLensFacing.BACK, controller.boundFacing)
        assertEquals(1, controller.bindCount)
        assertFalse(viewModel.uiState.value.isBinding)
        assertNull(viewModel.uiState.value.bindError)
    }

    @Test
    fun bindCamera_failure_setsBindError() = runTest(testDispatcher.scheduler) {
        val controller = FakeCameraController().apply { failBind = true }
        val (viewModel, _, _) = viewModel(controller = controller)

        viewModel.bindCamera(FakeLifecycleOwner(), targetRotation = 0)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isBinding)
        assertNotNull(viewModel.uiState.value.bindError)
    }

    @Test
    fun profilePopulatesBackLensPillsWithMainSelected() = runTest(testDispatcher.scheduler) {
        val (viewModel, _, _) = viewModel(
            repository = FakeRepository(profileWithTripleBackAndFront()),
        )
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(listOf("0.5x", "1x", "3x"), state.lensOptions.map { it.pillLabel })
        assertEquals("1", state.activeLens?.cameraId)
        assertTrue(state.activeLens?.isMain == true)
    }

    @Test
    fun selectLens_physicalBindSuccess_usesPhysicalBackend() = runTest(testDispatcher.scheduler) {
        val (viewModel, controller, _) = viewModel(
            repository = FakeRepository(profileWithTripleBackAndFront()),
        )
        advanceUntilIdle()
        val tele = viewModel.uiState.value.lensOptions.first { it.lensLabel == LensLabel.TELE }

        viewModel.selectLens(tele, FakeLifecycleOwner(), targetRotation = 0)
        advanceUntilIdle()

        assertEquals("2", controller.boundCameraId)
        assertEquals(LensBackend.PHYSICAL, viewModel.uiState.value.lensBackend)
        assertEquals("2", viewModel.uiState.value.activeLens?.cameraId)
        assertEquals(1.0f, controller.lastSetZoomRatio)
    }

    @Test
    fun selectLens_physicalBindFails_fallsBackToZoomOnLogicalCamera() = runTest(testDispatcher.scheduler) {
        val controller = FakeCameraController().apply { bindByIdSucceeds = false }
        val (viewModel, _, _) = viewModel(
            controller = controller,
            repository = FakeRepository(profileWithTripleBackAndFront()),
        )
        advanceUntilIdle()
        val tele = viewModel.uiState.value.lensOptions.first { it.lensLabel == LensLabel.TELE }

        viewModel.selectLens(tele, FakeLifecycleOwner(), targetRotation = 0)
        advanceUntilIdle()

        assertEquals(LensBackend.ZOOM_FALLBACK, viewModel.uiState.value.lensBackend)
        assertEquals("2", viewModel.uiState.value.activeLens?.cameraId)
        assertEquals(CameraLensFacing.BACK, controller.boundFacing)
        assertTrue(abs((controller.lastSetZoomRatio ?: -1f) - 3.0f) < 0.001f)
    }

    @Test
    fun flipCamera_switchesToFrontLensOptions() = runTest(testDispatcher.scheduler) {
        val (viewModel, controller, _) = viewModel(
            repository = FakeRepository(profileWithTripleBackAndFront()),
        )
        val owner = FakeLifecycleOwner()
        advanceUntilIdle()

        viewModel.flipCamera(owner, targetRotation = 0)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(CameraLensFacing.FRONT, state.facing)
        assertEquals(1, state.lensOptions.size)
        assertEquals("5", state.activeLens?.cameraId)
        assertEquals(CameraLensFacing.FRONT, controller.boundFacing)
    }

    @Test
    fun cycleFlash_rotatesOffAutoOn() = runTest(testDispatcher.scheduler) {
        val (viewModel, controller, _) = viewModel()
        assertEquals(CaptureFlashMode.AUTO, viewModel.flashMode.value)

        viewModel.cycleFlash()
        assertEquals(CaptureFlashMode.ON, viewModel.flashMode.value)

        viewModel.cycleFlash()
        assertEquals(CaptureFlashMode.OFF, viewModel.flashMode.value)

        viewModel.cycleFlash()
        assertEquals(CaptureFlashMode.AUTO, viewModel.flashMode.value)
        assertEquals(
            listOf(CaptureFlashMode.ON, CaptureFlashMode.OFF, CaptureFlashMode.AUTO),
            controller.flashModesSet,
        )
    }

    @Test
    fun takePhoto_success_savesBytesAndReportsPhoto() = runTest(testDispatcher.scheduler) {
        val controller = FakeCameraController().apply { jpegBytes = byteArrayOf(9, 8, 7) }
        val (viewModel, _, writer) = viewModel(controller = controller)

        viewModel.takePhoto()
        advanceUntilIdle()

        assertEquals(1, writer.saveCount)
        assertTrue(writer.saved?.bytes?.contentEquals(byteArrayOf(9, 8, 7)) == true)
        assertEquals(CameraLensFacing.BACK, viewModel.uiState.value.facing)
        assertEquals(4000, viewModel.uiState.value.lastSavedPhoto?.widthPx)
        assertFalse(viewModel.uiState.value.isCapturing)
        assertNull(viewModel.uiState.value.errorMessage)
    }

    @Test
    fun takePhoto_captureFailure_setsErrorAndSkipsSave() = runTest(testDispatcher.scheduler) {
        val controller = FakeCameraController().apply {
            captureFailure = CameraCaptureException("boom")
        }
        val (viewModel, _, writer) = viewModel(controller = controller)

        viewModel.takePhoto()
        advanceUntilIdle()

        assertEquals(0, writer.saveCount)
        assertEquals("Capture failed. Try again.", viewModel.uiState.value.errorMessage)
        assertFalse(viewModel.uiState.value.isCapturing)
    }

    @Test
    fun takePhoto_insufficientStorage_surfacesMessage() = runTest(testDispatcher.scheduler) {
        val writer = FakeMediaStoreWriter().apply {
            failure = InsufficientStorageException("Only 12 MB free; need at least 100 MB to save a photo.")
        }
        val (viewModel, _, _) = viewModel(writer = writer)

        viewModel.takePhoto()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.errorMessage?.contains("MB free") == true)
        assertFalse(viewModel.uiState.value.isCapturing)
    }

    @Test
    fun takePhoto_storageWriteFailure_setsError() = runTest(testDispatcher.scheduler) {
        val writer = FakeMediaStoreWriter().apply {
            failure = StorageWriteException("nope")
        }
        val (viewModel, _, _) = viewModel(writer = writer)

        viewModel.takePhoto()
        advanceUntilIdle()

        assertEquals(
            "Could not save the photo to the gallery.",
            viewModel.uiState.value.errorMessage,
        )
    }

    @Test
    fun takePhoto_doubleShutterPress_savesOnce() = runTest(testDispatcher.scheduler) {
        val (viewModel, _, writer) = viewModel()

        viewModel.takePhoto()
        viewModel.takePhoto()
        advanceUntilIdle()

        assertEquals(1, writer.saveCount)
    }

    @Test
    fun releaseCamera_releasesController() = runTest(testDispatcher.scheduler) {
        val (viewModel, controller, _) = viewModel()

        viewModel.releaseCamera()

        assertTrue(controller.released)
    }

    @Test
    fun bindCamera_pixelProfile_appliesUltraHdrPlan() = runTest(testDispatcher.scheduler) {
        val (viewModel, controller, _) = viewModel(
            repository = FakeRepository(pixelProfile()),
        )
        advanceUntilIdle()

        viewModel.bindCamera(FakeLifecycleOwner(), targetRotation = 0)
        advanceUntilIdle()

        assertTrue(controller.lastUltraHdr)
        assertEquals(VendorExtension.NONE, controller.lastExtension)
        assertEquals(
            OutputFormat.JPEG_ULTRA_HDR,
            viewModel.uiState.value.activePlan?.outputFormat,
        )
        assertEquals(
            "AUTO \u2022 ULTRA HDR",
            planStatusText(
                viewModel.uiState.value.activePlan,
                viewModel.uiState.value.extensionOverride,
                controller.activeExtension.value,
            ),
        )
    }

    @Test
    fun bindCamera_legacyProfile_staysPlainJpeg() = runTest(testDispatcher.scheduler) {
        val (viewModel, controller, _) = viewModel(
            repository = FakeRepository(legacyProfile()),
        )
        advanceUntilIdle()

        viewModel.bindCamera(FakeLifecycleOwner(), targetRotation = 0)
        advanceUntilIdle()

        assertFalse(controller.lastUltraHdr)
        assertEquals(OutputFormat.JPEG, viewModel.uiState.value.activePlan?.outputFormat)
    }

    @Test
    fun cycleExtensionOverride_rebindsActiveLensWithForcedExtension() =
        runTest(testDispatcher.scheduler) {
            val (viewModel, controller, _) = viewModel(
                repository = FakeRepository(pixelProfile()),
            )
            val owner = FakeLifecycleOwner()
            advanceUntilIdle()
            assertNull(viewModel.uiState.value.extensionOverride)

            viewModel.cycleExtensionOverride(owner, targetRotation = 0)
            advanceUntilIdle()
            assertEquals(ExtensionMode.NIGHT, viewModel.uiState.value.extensionOverride)
            assertEquals(VendorExtension.NIGHT, controller.lastExtension)
            assertEquals(VendorExtension.NIGHT, controller.activeExtension.value)

            viewModel.cycleExtensionOverride(owner, targetRotation = 0)
            advanceUntilIdle()
            assertEquals(ExtensionMode.HDR, viewModel.uiState.value.extensionOverride)

            viewModel.cycleExtensionOverride(owner, targetRotation = 0)
            advanceUntilIdle()
            assertEquals(ExtensionMode.BOKEH, viewModel.uiState.value.extensionOverride)

            viewModel.cycleExtensionOverride(owner, targetRotation = 0)
            advanceUntilIdle()
            assertNull(viewModel.uiState.value.extensionOverride)
            assertEquals(VendorExtension.NONE, controller.lastExtension)
        }

    @Test
    fun takePhoto_ultraHdrPlan_marksBytesVerbatim() = runTest(testDispatcher.scheduler) {
        val (viewModel, _, writer) = viewModel(
            repository = FakeRepository(pixelProfile()),
        )
        advanceUntilIdle()

        viewModel.takePhoto()
        advanceUntilIdle()

        assertEquals(1, writer.saveCount)
        assertTrue(writer.saved?.isUltraHdr == true)
        assertNull(writer.saved?.burstIndex)
    }

    @Test
    fun takePhoto_burstPlan_capturesEveryFrame() = runTest(testDispatcher.scheduler) {
        val (viewModel, _, writer) = viewModel(
            repository = FakeRepository(burstProfile()),
        )
        advanceUntilIdle()

        viewModel.takePhoto()
        advanceUntilIdle()

        assertEquals(8, writer.saveCount)
        assertEquals(8, writer.saved?.burstIndex)
        assertEquals("Saved 8 photos", viewModel.uiState.value.noticeMessage)
        assertFalse(viewModel.uiState.value.isCapturing)
    }

    @Test
    fun planStatusText_formatsModeAndOutput() {
        fun plan(extension: ExtensionMode, output: OutputFormat) = CapturePlan(
            engine = CaptureEngine.CAMERAX,
            extensionMode = extension,
            resolution = null,
            outputFormat = output,
            burstFrameCount = 1,
            capIsoAtAnalogMax = false,
            disableImageAnalysis = false,
        )

        assertEquals(
            "AUTO \u2022 JPEG",
            planStatusText(plan(ExtensionMode.NONE, OutputFormat.JPEG), null, VendorExtension.NONE),
        )
        assertEquals(
            "AUTO \u2022 ULTRA HDR",
            planStatusText(
                plan(ExtensionMode.NONE, OutputFormat.JPEG_ULTRA_HDR),
                null,
                VendorExtension.NONE,
            ),
        )
        assertEquals(
            "HDR \u2022 JPEG",
            planStatusText(plan(ExtensionMode.HDR, OutputFormat.JPEG), null, VendorExtension.HDR),
        )
        assertEquals(
            "NIGHT \u2022 JPEG",
            planStatusText(
                plan(ExtensionMode.NONE, OutputFormat.JPEG),
                ExtensionMode.NIGHT,
                VendorExtension.NIGHT,
            ),
        )
        assertEquals(
            "AUTO \u2022 JPEG",
            planStatusText(
                plan(ExtensionMode.NONE, OutputFormat.JPEG),
                ExtensionMode.NIGHT,
                VendorExtension.NONE,
            ),
        )
        assertEquals(
            "AUTO \u2022 RAW+JPEG",
            planStatusText(
                plan(ExtensionMode.NONE, OutputFormat.RAW_PLUS_JPEG),
                null,
                VendorExtension.NONE,
            ),
        )
    }

    @Test
    fun selectMode_video_bindsPlanDerivedConfig() = runTest(testDispatcher.scheduler) {
        val (viewModel, controller, _) = viewModel(
            repository = FakeRepository(pixelVideoProfile()),
        )
        advanceUntilIdle()

        viewModel.selectMode(CameraScreenMode.VIDEO, FakeLifecycleOwner(), targetRotation = 0)
        advanceUntilIdle()

        assertEquals(CameraScreenMode.VIDEO, viewModel.uiState.value.screenMode)
        assertEquals(1, controller.bindForVideoCount)
        assertEquals(
            VideoPlanConfig(
                quality = VideoQualitySetting.UHD,
                frameRate = 60,
                enableHlg10Bit = true,
                enablePreviewStabilization = true,
            ),
            controller.lastVideoPlan,
        )
        assertEquals("3840x2160", viewModel.uiState.value.activePlan?.resolution)
    }

    @Test
    fun toggleRecording_audioGranted_startsWithAudioAndStopsToNotice() =
        runTest(testDispatcher.scheduler) {
            val (viewModel, controller, _) = viewModel(
                repository = FakeRepository(pixelVideoProfile()),
            )
            advanceUntilIdle()
            viewModel.setAudioPermissionGranted(true)
            viewModel.selectMode(CameraScreenMode.VIDEO, FakeLifecycleOwner(), targetRotation = 0)
            advanceUntilIdle()

            viewModel.toggleRecording()
            advanceUntilIdle()
            assertTrue(controller.isRecording.value)
            assertEquals(true, controller.startAudioEnabled)

            viewModel.toggleRecording()
            advanceUntilIdle()
            assertFalse(controller.isRecording.value)
            assertEquals("Video saved to gallery", viewModel.uiState.value.noticeMessage)
        }

    @Test
    fun toggleRecording_audioDenied_startsSilent() = runTest(testDispatcher.scheduler) {
        val (viewModel, controller, _) = viewModel(
            repository = FakeRepository(pixelVideoProfile()),
        )
        advanceUntilIdle()
        viewModel.selectMode(CameraScreenMode.VIDEO, FakeLifecycleOwner(), targetRotation = 0)
        advanceUntilIdle()

        viewModel.toggleRecording()
        advanceUntilIdle()

        assertEquals(false, controller.startAudioEnabled)
        assertTrue(controller.isRecording.value)
    }

    @Test
    fun toggleRecording_startFailure_setsError() = runTest(testDispatcher.scheduler) {
        val controller = FakeCameraController().apply {
            startFailure = CameraVideoException("nope")
        }
        val (viewModel, _, _) = viewModel(
            controller = controller,
            repository = FakeRepository(pixelVideoProfile()),
        )
        advanceUntilIdle()
        viewModel.selectMode(CameraScreenMode.VIDEO, FakeLifecycleOwner(), targetRotation = 0)
        advanceUntilIdle()

        viewModel.toggleRecording()
        advanceUntilIdle()

        assertEquals("nope", viewModel.uiState.value.errorMessage)
    }

    @Test
    fun videoErrorFlow_surfacesMessageAndClears() = runTest(testDispatcher.scheduler) {
        val (viewModel, controller, _) = viewModel()
        advanceUntilIdle()

        controller.videoError.value = "Recording failed (error 2)."
        advanceUntilIdle()

        assertEquals("Recording failed (error 2).", viewModel.uiState.value.errorMessage)
        assertNull(controller.videoError.value)
    }

    @Test
    fun selectMode_backToPhoto_rebindsPhotoLens() = runTest(testDispatcher.scheduler) {
        val (viewModel, controller, _) = viewModel(
            repository = FakeRepository(pixelVideoProfile()),
        )
        val owner = FakeLifecycleOwner()
        advanceUntilIdle()

        viewModel.selectMode(CameraScreenMode.VIDEO, owner, targetRotation = 0)
        advanceUntilIdle()
        viewModel.selectMode(CameraScreenMode.PHOTO, owner, targetRotation = 0)
        advanceUntilIdle()

        assertEquals(CameraScreenMode.PHOTO, viewModel.uiState.value.screenMode)
        assertEquals("1", controller.boundCameraId)
    }

    // ---- M10 Pro mode ----

    private fun proProfile() = DeviceProfile(
        buildFingerprint = "google/tegu/tegu:17/XYZ/123:user/release-keys",
        profiledAtEpochMs = 1_700_000_000_000L,
        deviceTier = 3,
        system = SystemInfo(
            apiLevel = 36,
            mediaPerformanceClass = 35,
            totalRamMb = 12288,
            isLowRamDevice = false,
        ),
        cameras = listOf(
            camera(
                id = "1",
                label = LensLabel.WIDE,
                focal = 24.0,
                supportsRaw = true,
                supportsManualSensor = true,
                isoRange = listOf(50, 12800),
                exposureRangeNs = listOf(1_000_000L, 2_000_000_000L),
                minFocusDistanceDiopters = 10.0,
            ),
            camera(
                id = "5",
                facing = LensFacing.FRONT,
                label = LensLabel.FRONT,
                focal = 25.0,
                hardwareLevel = HardwareLevel.LEGACY,
            ),
        ),
    )

    @Test
    fun proAvailableFor_legacySensor_hidesPro() {
        assertFalse(proAvailableFor(camera(id = "0", hardwareLevel = HardwareLevel.LEGACY)))
        assertTrue(proAvailableFor(camera(id = "1", hardwareLevel = HardwareLevel.LEVEL_3)))
        assertTrue(proAvailableFor(camera(id = "2", hardwareLevel = HardwareLevel.FULL)))
        assertTrue(
            proAvailableFor(
                camera(
                    id = "3",
                    hardwareLevel = HardwareLevel.LEGACY,
                    supportsManualSensor = true,
                ),
            ),
        )
        assertFalse(proAvailableFor(null))
    }

    @Test
    fun proChipsFor_omitsUnsupportedParameters() {
        val bare = camera(id = "1")
        assertEquals(listOf(ProParam.EV), proChipsFor(bare, evMin = -2, evMax = 2))
        assertTrue(proChipsFor(bare, evMin = 0, evMax = 0).isEmpty())

        val full = camera(
            id = "1",
            supportsManualSensor = true,
            isoRange = listOf(50, 12800),
            exposureRangeNs = listOf(1_000_000L, 2_000_000_000L),
            minFocusDistanceDiopters = 5.0,
        )
        assertEquals(
            listOf(ProParam.ISO, ProParam.SHUTTER, ProParam.EV, ProParam.FOCUS, ProParam.WB),
            proChipsFor(full, evMin = -4, evMax = 4),
        )
    }

    @Test
    fun shutterHelpers_roundTripAndLabel() {
        assertEquals("1/125", shutterLabelForNs(8_000_000L))
        assertEquals("2s", shutterLabelForNs(2_000_000_000L))
        assertEquals("1/2", shutterLabelForNs(500_000_000L))
        val minNs = 1_000_000L
        val maxNs = 2_000_000_000L
        for (fraction in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            val ns = shutterNsForFraction(fraction, minNs, maxNs)
            val back = shutterFractionForNs(ns, minNs, maxNs)
            assertTrue("fraction $fraction round-tripped to $back", abs(back - fraction) < 0.01f)
        }
    }

    @Test
    fun proMode_fullSensor_exposesChipsRangesAndRaw() = runTest(testDispatcher.scheduler) {
        val (viewModel, controller, _) = viewModel(repository = FakeRepository(proProfile()))
        controller.exposureRange.value = -4..4
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.proAvailable)
        assertTrue(state.proRawAvailable)
        assertEquals(
            listOf(ProParam.ISO, ProParam.SHUTTER, ProParam.EV, ProParam.FOCUS, ProParam.WB),
            state.proChips,
        )
        assertEquals(50..12800, state.proIsoRange)
        assertEquals(1_000_000L..2_000_000_000L, state.proShutterRangeNs)
        assertEquals(10.0f, state.proMinFocusDistance)
    }

    @Test
    fun setManualIso_pinsExposureAndAppliesToController() = runTest(testDispatcher.scheduler) {
        val (viewModel, controller, _) = viewModel(repository = FakeRepository(proProfile()))
        val owner = FakeLifecycleOwner()
        advanceUntilIdle()

        viewModel.selectMode(CameraScreenMode.PRO, owner, targetRotation = 0)
        advanceUntilIdle()
        viewModel.setManualIso(400)
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.manualExposure)
        assertEquals(400, viewModel.uiState.value.manualIso)
        val applied = controller.lastManualState
        assertNotNull(applied)
        assertTrue(applied!!.exposureManual)
        assertEquals(400, applied.iso)
    }

    @Test
    fun resetProParam_releasesManualExposure() = runTest(testDispatcher.scheduler) {
        val (viewModel, controller, _) = viewModel(repository = FakeRepository(proProfile()))
        val owner = FakeLifecycleOwner()
        advanceUntilIdle()

        viewModel.selectMode(CameraScreenMode.PRO, owner, targetRotation = 0)
        advanceUntilIdle()
        viewModel.setManualShutter(16_000_000L)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.manualExposure)

        viewModel.resetProParam(ProParam.ISO)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.manualExposure)
        assertFalse(controller.lastManualState!!.exposureManual)
    }

    @Test
    fun setProRawEnabled_rebindsWithRawCapture() = runTest(testDispatcher.scheduler) {
        val (viewModel, controller, _) = viewModel(repository = FakeRepository(proProfile()))
        val owner = FakeLifecycleOwner()
        advanceUntilIdle()

        viewModel.selectMode(CameraScreenMode.PRO, owner, targetRotation = 0)
        advanceUntilIdle()
        assertFalse(controller.lastRawCapture)

        viewModel.setProRawEnabled(true, owner, targetRotation = 0)
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.proRawEnabled)
        assertTrue(controller.lastRawCapture)
    }

    @Test
    fun proCapture_rawPlusJpeg_savesBothFiles() = runTest(testDispatcher.scheduler) {
        val (viewModel, controller, writer) = viewModel(repository = FakeRepository(proProfile()))
        val owner = FakeLifecycleOwner()
        advanceUntilIdle()
        viewModel.selectMode(CameraScreenMode.PRO, owner, targetRotation = 0)
        advanceUntilIdle()
        viewModel.setProRawEnabled(true, owner, targetRotation = 0)
        advanceUntilIdle()

        controller.proPairResult = ProCaptureResult(
            jpegBytes = byteArrayOf(1, 1),
            rawDngBytes = byteArrayOf(2, 2),
        )
        viewModel.takePhoto()
        advanceUntilIdle()

        assertEquals(2, writer.saveCount)
        assertEquals("image/dng", writer.savedAll[0].mimeType)
        assertEquals("dng", writer.savedAll[0].fileExtension)
        assertEquals("image/jpeg", writer.savedAll[1].mimeType)
        assertEquals("RAW + JPEG saved to gallery", viewModel.uiState.value.noticeMessage)
        assertFalse(viewModel.uiState.value.isCapturing)
    }

    @Test
    fun proCapture_rawOnly_savesSingleDng() = runTest(testDispatcher.scheduler) {
        val (viewModel, controller, writer) = viewModel(repository = FakeRepository(proProfile()))
        val owner = FakeLifecycleOwner()
        advanceUntilIdle()
        viewModel.selectMode(CameraScreenMode.PRO, owner, targetRotation = 0)
        advanceUntilIdle()
        viewModel.setProRawEnabled(true, owner, targetRotation = 0)
        advanceUntilIdle()

        controller.proPairResult = ProCaptureResult(
            jpegBytes = null,
            rawDngBytes = byteArrayOf(2, 2),
        )
        viewModel.takePhoto()
        advanceUntilIdle()

        assertEquals(1, writer.saveCount)
        assertEquals("image/dng", writer.savedAll[0].mimeType)
        assertEquals("RAW saved to gallery", viewModel.uiState.value.noticeMessage)
    }

    @Test
    fun flipToLegacyFrontCamera_leavesProModeAndResetsControls() =
        runTest(testDispatcher.scheduler) {
            val (viewModel, controller, _) = viewModel(repository = FakeRepository(proProfile()))
            val owner = FakeLifecycleOwner()
            advanceUntilIdle()

            viewModel.selectMode(CameraScreenMode.PRO, owner, targetRotation = 0)
            advanceUntilIdle()
            viewModel.setManualWb(3200)
            advanceUntilIdle()
            assertTrue(controller.lastManualState!!.wbManual)

            viewModel.flipCamera(owner, targetRotation = 0)
            advanceUntilIdle()

            assertEquals(CameraScreenMode.PHOTO, viewModel.uiState.value.screenMode)
            assertFalse(viewModel.uiState.value.proAvailable)
            val applied = controller.lastManualState
            assertNotNull(applied)
            assertFalse(applied!!.wbManual)
            assertFalse(applied.exposureManual)
            assertFalse(applied.focusManual)
        }

    // ---- M11 thermal/memory governor + watchdog ----

    @Test
    fun thermalCrossing_showsStepDownToast() = runTest(testDispatcher.scheduler) {
        val (viewModel, _, _) = viewModel(repository = FakeRepository(pixelProfile()))
        advanceUntilIdle()
        assertNull(viewModel.uiState.value.noticeMessage)

        fakeThermalSampler.sample = ThermalSample(headroom = 0.97f, status = 3)
        thermalGovernor.start()
        advanceTimeBy(10)
        runCurrent()

        assertEquals(
            "Thermal limit: stepping down settings",
            viewModel.uiState.value.noticeMessage,
        )
        thermalGovernor.stop()
    }

    @Test
    fun thermalHot_videoPlanStepsDownToTier0() = runTest(testDispatcher.scheduler) {
        val (viewModel, controller, _) = viewModel(repository = FakeRepository(pixelVideoProfile()))
        advanceUntilIdle()

        fakeThermalSampler.sample = ThermalSample(headroom = 1.05f, status = 4)
        thermalGovernor.start()
        advanceTimeBy(10)
        runCurrent()

        viewModel.selectMode(CameraScreenMode.VIDEO, FakeLifecycleOwner(), targetRotation = 0)
        runCurrent()

        val plan = controller.lastVideoPlan
        assertNotNull(plan)
        assertEquals(VideoQualitySetting.FHD, plan!!.quality)
        assertEquals(30, plan.frameRate)
        thermalGovernor.stop()
    }

    @Test
    fun memoryLimiterKillProfile_stepsDownPhotoPlan() = runTest(testDispatcher.scheduler) {
        val profile = pixelProfile().copy(
            system = pixelProfile().system.copy(hadMemoryLimiterKill = true),
        )
        val (viewModel, _, _) = viewModel(repository = FakeRepository(profile))
        advanceUntilIdle()

        // Tier 3 + Ultra HDR normally selects JPEG_ULTRA_HDR; a past
        // MemoryLimiter kill forces tier 0 -> plain JPEG.
        assertEquals(OutputFormat.JPEG, viewModel.uiState.value.activePlan?.outputFormat)
    }

    @Test
    fun lowAvailableMemory_stepsDownPhotoPlan() = runTest(testDispatcher.scheduler) {
        val (viewModel, _, _) = viewModel(repository = FakeRepository(pixelProfile()))
        fakeMemorySampler.sample = MemorySample(availableMemoryMb = 200, totalMemoryMb = 12000)
        advanceUntilIdle()

        assertEquals(OutputFormat.JPEG, viewModel.uiState.value.activePlan?.outputFormat)
    }

    @Test
    fun watchdogTimeoutCapture_showsSessionResetMessage() = runTest(testDispatcher.scheduler) {
        val controller = FakeCameraController().apply {
            captureFailure = CameraCaptureException("timed out", isWatchdogTimeout = true)
        }
        val (viewModel, _, _) = viewModel(controller = controller)
        advanceUntilIdle()

        viewModel.takePhoto()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isCapturing)
        assertEquals(
            "Camera timed out and the session was reset. Please try again.",
            viewModel.uiState.value.errorMessage,
        )
    }
}
