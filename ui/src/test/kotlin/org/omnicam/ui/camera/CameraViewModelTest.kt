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
import org.omnicam.storage.InsufficientStorageException
import org.omnicam.storage.JpegToSave
import org.omnicam.storage.MediaStoreWriter
import org.omnicam.storage.SavedPhoto
import org.omnicam.storage.StorageWriteException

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

        var boundFacing: CameraLensFacing? = null
        var bindCount = 0
        var failBind = false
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

        override fun setTargetRotation(rotation: Int) = Unit

        override fun tapToFocus(x: Float, y: Float, widthPx: Float, heightPx: Float) = Unit

        override fun setZoomRatio(ratio: Float) {
            zoomRatio.value = ratio.coerceIn(minZoomRatio.value, maxZoomRatio.value)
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

    private fun viewModel(
        controller: FakeCameraController = FakeCameraController(),
        writer: FakeMediaStoreWriter = FakeMediaStoreWriter(),
    ): Triple<CameraViewModel, FakeCameraController, FakeMediaStoreWriter> =
        Triple(CameraViewModel(controller, writer), controller, writer)

    @Test
    fun bindCamera_bindsBackCameraByDefault() = runTest {
        val (viewModel, controller, _) = viewModel()
        viewModel.bindCamera(FakeLifecycleOwner(), targetRotation = 0)
        advanceUntilIdle()

        assertEquals(CameraLensFacing.BACK, controller.boundFacing)
        assertEquals(1, controller.bindCount)
        assertFalse(viewModel.uiState.value.isBinding)
        assertNull(viewModel.uiState.value.bindError)
    }

    @Test
    fun bindCamera_failure_setsBindError() = runTest {
        val controller = FakeCameraController().apply { failBind = true }
        val (viewModel, _, _) = viewModel(controller = controller)

        viewModel.bindCamera(FakeLifecycleOwner(), targetRotation = 0)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isBinding)
        assertNotNull(viewModel.uiState.value.bindError)
    }

    @Test
    fun flipCamera_switchesToFrontAndRebinds() = runTest {
        val (viewModel, controller, _) = viewModel()
        val owner = FakeLifecycleOwner()

        viewModel.bindCamera(owner, targetRotation = 0)
        advanceUntilIdle()
        viewModel.flipCamera(owner, targetRotation = 0)
        advanceUntilIdle()

        assertEquals(CameraLensFacing.FRONT, viewModel.uiState.value.facing)
        assertEquals(CameraLensFacing.FRONT, controller.boundFacing)
    }

    @Test
    fun takePhoto_success_savesBytesAndReportsPhoto() = runTest {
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
    fun takePhoto_captureFailure_setsErrorAndSkipsSave() = runTest {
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
    fun takePhoto_insufficientStorage_surfacesMessage() = runTest {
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
    fun takePhoto_storageWriteFailure_setsError() = runTest {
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
    fun takePhoto_doubleShutterPress_savesOnce() = runTest {
        val (viewModel, _, writer) = viewModel()

        viewModel.takePhoto()
        viewModel.takePhoto()
        advanceUntilIdle()

        assertEquals(1, writer.saveCount)
    }

    @Test
    fun releaseCamera_releasesController() = runTest {
        val (viewModel, controller, _) = viewModel()

        viewModel.releaseCamera()

        assertTrue(controller.released)
    }
}
