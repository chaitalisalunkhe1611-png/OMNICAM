package org.omnicam.ui.skeleton

import app.cash.turbine.test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.omnicam.profiler.DeviceEnvironmentProvider
import org.omnicam.profiler.model.DeviceEnvironment
import org.omnicam.ui.flavor.FlavorInfo

@OptIn(ExperimentalCoroutinesApi::class)
class SkeletonViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeProvider(
        private val environment: DeviceEnvironment?,
    ) : DeviceEnvironmentProvider {
        override fun read(): DeviceEnvironment =
            environment ?: throw IllegalStateException("provider failure")
    }

    private fun sampleEnvironment() = DeviceEnvironment(
        fingerprint = "google/tegu/tegu:17/XYZ/123:user/release-keys",
        manufacturer = "Google",
        model = "Pixel 9",
        device = "tegu",
        apiLevel = 36,
        totalRamMb = 12288,
        mediaPerformanceClass = 35,
        isLowRamDevice = false,
        hasCameraHardware = true,
    )

    private fun viewModel(provider: DeviceEnvironmentProvider = FakeProvider(sampleEnvironment())) =
        SkeletonViewModel(
            flavorInfo = FlavorInfo(
                id = "foss",
                displayName = "FOSS",
                lowLightBoostAvailable = false,
                internetPermissionAllowed = false,
            ),
            environmentProvider = provider,
            ioDispatcher = testDispatcher,
        )

    @Test
    fun `initial state has no environment and is not loading`() = runTest(testDispatcher.scheduler) {
        val state = viewModel().uiState.value
        assertNull(state.environment)
        assertFalse(state.isLoadingEnvironment)
        assertFalse(state.cameraPermissionGranted)
    }

    @Test
    fun `loadEnvironment populates device environment`() = runTest(testDispatcher.scheduler) {
        val viewModel = viewModel()
        viewModel.loadEnvironment()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(sampleEnvironment(), state.environment)
        assertFalse(state.isLoadingEnvironment)
    }

    @Test
    fun `loadEnvironment failure leaves screen usable`() = runTest(testDispatcher.scheduler) {
        val viewModel = viewModel(FakeProvider(null))
        viewModel.loadEnvironment()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNull(state.environment)
        assertFalse(state.isLoadingEnvironment)
    }

    @Test
    fun `permission flag flows to state`() = runTest(testDispatcher.scheduler) {
        val viewModel = viewModel()
        viewModel.setCameraPermissionGranted(true)

        viewModel.uiState.test {
            assertTrue(awaitItem().cameraPermissionGranted)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
