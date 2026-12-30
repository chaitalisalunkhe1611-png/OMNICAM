package org.omnicam.ui.camera

import androidx.camera.core.SurfaceRequest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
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
import org.omnicam.profiler.DeviceProfileBuildPhase
import org.omnicam.profiler.DeviceProfilerRepository
import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.profiler.model.HardwareLevel
import org.omnicam.profiler.model.LensFacing
import org.omnicam.profiler.model.LensLabel
import org.omnicam.profiler.model.SystemInfo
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
        override val flashMode = MutableStateFlow(CaptureFlashMode.AUTO)
        override val hasFlashUnit = MutableStateFlow(true)
        override val exposureIndex = MutableStateFlow(0)
        override val exposureRange = MutableStateFlow(0..0)
        override val exposureStep = MutableStateFlow(0.33f)
        override val torchEnabled = MutableStateFlow(false)

        var boundFacing: CameraLensFacing? = null
        var bindCount = 0
        var failBind = false
        var boundCameraId: String? = null
        var bindByIdSucceeds = true
        var lastSetZoomRatio: Float? = null
        var flashModesSet = mutableListOf<CaptureFlashMode>()
        var jpegBytes: ByteArray = byteArrayOf(1, 2, 3)
        var captureFailure: Throwable? = null
        var released = false

        override suspend fun bind(
            lifecycleOwner: LifecycleOwner,
            facing: CameraLensFacing,
            targetRotation: Int,
        ) {
            bindCount += 1
            if (failBind) throw IllegalStateException("no camera")
            boundFacing = facing
            activeFacing.value = facing
            isBound.value = true
        }

        override suspend fun bindToCameraId(
            lifecycleOwner: LifecycleOwner,
            cameraId: String,
            facing: CameraLensFacing,
            targetRotation: Int,
        ): Boolean {
            if (!bindByIdSucceeds) return false
            boundCameraId = cameraId
            boundFacing = facing
            activeFacing.value = facing
            isBound.value = true
            return true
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

        override fun release() {
            released = true
            isBound.value = false
            activeFacing.value = null
        }
    }

    private class FakeMediaStoreWriter : MediaStoreWriter {
        var saved: JpegToSave? = null
        var saveCount = 0
        var failure: Throwable? = null

        override suspend fun saveJpeg(jpeg: JpegToSave): SavedPhoto {
            saveCount += 1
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
    ) = CameraSensorProfile(
        id = id,
        isLogical = isLogical,
        facing = facing,
        hardwareLevel = HardwareLevel.LEVEL_3,
        focalLength35mmEq = focal,
        lensLabel = label,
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

    private fun viewModel(
        controller: FakeCameraController = FakeCameraController(),
        writer: FakeMediaStoreWriter = FakeMediaStoreWriter(),
        repository: FakeRepository = FakeRepository(),
    ): Triple<CameraViewModel, FakeCameraController, FakeMediaStoreWriter> =
        Triple(CameraViewModel(controller, writer, repository), controller, writer)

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
}
