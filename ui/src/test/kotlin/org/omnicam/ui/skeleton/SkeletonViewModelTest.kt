package org.omnicam.ui.skeleton

import app.cash.turbine.test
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
import org.omnicam.profiler.DeviceEnvironmentProvider
import org.omnicam.profiler.DeviceProfilerRepository
import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceEnvironment
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.profiler.model.HardwareLevel
import org.omnicam.profiler.model.LensFacing
import org.omnicam.profiler.model.LensLabel
import org.omnicam.profiler.model.SystemInfo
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

    private class FakeRepository(
        private val result: DeviceProfile?,
    ) : DeviceProfilerRepository {
        override val profileFlow: StateFlow<DeviceProfile?> = MutableStateFlow(result)

        override suspend fun loadProfile(forceRefresh: Boolean): DeviceProfile =
            result ?: throw IllegalStateException("repository failure")

        override suspend fun refresh(): DeviceProfile = loadProfile(forceRefresh = true)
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

    private fun sampleProfile() = DeviceProfile(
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
            CameraSensorProfile(
                id = "0",
                facing = LensFacing.BACK,
                hardwareLevel = HardwareLevel.LEVEL_3,
                focalLength35mmEq = 24.0,
                lensLabel = LensLabel.WIDE,
            ),
        ),
    )

    private fun viewModel(
        provider: DeviceEnvironmentProvider = FakeProvider(sampleEnvironment()),
        repository: DeviceProfilerRepository = FakeRepository(sampleProfile()),
    ) = SkeletonViewModel(
        flavorInfo = FlavorInfo(
            id = "foss",
            displayName = "FOSS",
            lowLightBoostAvailable = false,
            internetPermissionAllowed = false,
        ),
        environmentProvider = provider,
        profilerRepository = repository,
        ioDispatcher = testDispatcher,
    )

    @Test
    fun `initial state has no environment and is not loading`() = runTest(testDispatcher.scheduler) {
        val state = viewModel().uiState.value
        assertNull(state.environment)
        assertFalse(state.isLoadingEnvironment)
        assertFalse(state.cameraPermissionGranted)
        assertNull(state.profile)
        assertFalse(state.isProfiling)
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
    fun `loadDeviceProfile populates camera audit`() = runTest(testDispatcher.scheduler) {
        val viewModel = viewModel()
        viewModel.loadDeviceProfile()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(sampleProfile(), state.profile)
        assertFalse(state.isProfiling)
        assertNull(state.profileError)
    }

    @Test
    fun `loadDeviceProfile failure leaves screen usable`() = runTest(testDispatcher.scheduler) {
        val viewModel = viewModel(repository = FakeRepository(null))
        viewModel.loadDeviceProfile()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNull(state.profile)
        assertFalse(state.isProfiling)
        assertNotNull(state.profileError)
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
