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
import org.omnicam.profiler.DeviceProfileBuildPhase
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
        private val loadResult: DeviceProfile?,
        private val cachedResult: DeviceProfile? = loadResult,
        phase: DeviceProfileBuildPhase = DeviceProfileBuildPhase.IDLE,
    ) : DeviceProfilerRepository {
        override val profileFlow: StateFlow<DeviceProfile?> = MutableStateFlow(loadResult)
        override val buildPhaseFlow: StateFlow<DeviceProfileBuildPhase> =
            MutableStateFlow(phase)

        override suspend fun cachedProfileIfValid(): DeviceProfile? = cachedResult

        override suspend fun loadProfile(forceRefresh: Boolean): DeviceProfile =
            loadResult ?: throw IllegalStateException("repository failure")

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
    fun `initial state is unresolved scanning with no profile`() {
        val state = viewModel().uiState.value
        assertEquals(AppScreen.SCANNING, state.screen)
        assertFalse(state.startResolved)
        assertNull(state.profile)
        assertFalse(state.isProfiling)
    }

    @Test
    fun `valid cache on startup lands on home with profile`() = runTest(testDispatcher.scheduler) {
        val viewModel = viewModel()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.startResolved)
        assertEquals(AppScreen.HOME, state.screen)
        assertEquals(sampleProfile(), state.profile)
    }

    @Test
    fun `missing cache stays on scanning after resolution`() = runTest(testDispatcher.scheduler) {
        val viewModel = viewModel(repository = FakeRepository(null, cachedResult = null))
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.startResolved)
        assertEquals(AppScreen.SCANNING, state.screen)
        assertNull(state.profile)
    }

    @Test
    fun `build phase flows into ui state`() = runTest(testDispatcher.scheduler) {
        val viewModel = viewModel(
            repository = FakeRepository(
                loadResult = sampleProfile(),
                phase = DeviceProfileBuildPhase.TESTING_STORAGE,
            ),
        )
        advanceUntilIdle()

        assertEquals(
            DeviceProfileBuildPhase.TESTING_STORAGE,
            viewModel.uiState.value.buildPhase,
        )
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
    fun `loadDeviceProfile force refresh bypasses loaded profile guard`() =
        runTest(testDispatcher.scheduler) {
            val viewModel = viewModel()
            advanceUntilIdle()
            assertEquals(sampleProfile(), viewModel.uiState.value.profile)

            viewModel.loadDeviceProfile(forceRefresh = true)
            advanceUntilIdle()

            assertEquals(sampleProfile(), viewModel.uiState.value.profile)
            assertFalse(viewModel.uiState.value.isProfiling)
        }

    @Test
    fun `loadDeviceProfile failure leaves screen usable`() = runTest(testDispatcher.scheduler) {
        val viewModel = viewModel(repository = FakeRepository(null, cachedResult = null))
        viewModel.loadDeviceProfile()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNull(state.profile)
        assertFalse(state.isProfiling)
        assertNotNull(state.profileError)
    }

    @Test
    fun `diagnostics navigation toggles screen`() = runTest(testDispatcher.scheduler) {
        val viewModel = viewModel()
        advanceUntilIdle()

        viewModel.openDiagnostics()
        assertEquals(AppScreen.DIAGNOSTICS, viewModel.uiState.value.screen)

        viewModel.closeDiagnostics()
        assertEquals(AppScreen.HOME, viewModel.uiState.value.screen)
    }

    @Test
    fun `requestRebenchmark returns to scanning with pending refresh`() =
        runTest(testDispatcher.scheduler) {
            val viewModel = viewModel()
            advanceUntilIdle()
            assertEquals(AppScreen.HOME, viewModel.uiState.value.screen)

            viewModel.requestRebenchmark()

            val state = viewModel.uiState.value
            assertEquals(AppScreen.SCANNING, state.screen)
            assertTrue(state.pendingForceRefresh)
            assertNull(state.profile)
        }

    @Test
    fun `scanning finished moves to home only from scanning`() = runTest(testDispatcher.scheduler) {
        val viewModel = viewModel(repository = FakeRepository(null, cachedResult = null))
        advanceUntilIdle()
        assertEquals(AppScreen.SCANNING, viewModel.uiState.value.screen)

        viewModel.onScanningFinished()
        assertEquals(AppScreen.HOME, viewModel.uiState.value.screen)

        viewModel.onScanningFinished()
        assertEquals(AppScreen.HOME, viewModel.uiState.value.screen)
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

    @Test
    fun `open camera moves home to camera`() = runTest(testDispatcher.scheduler) {
        val viewModel = viewModel()
        advanceUntilIdle()
        assertEquals(AppScreen.HOME, viewModel.uiState.value.screen)

        viewModel.openCamera()
        assertEquals(AppScreen.CAMERA, viewModel.uiState.value.screen)
    }

    @Test
    fun `close camera returns to home only from camera`() = runTest(testDispatcher.scheduler) {
        val viewModel = viewModel()
        advanceUntilIdle()

        // No-op while on HOME.
        viewModel.closeCamera()
        assertEquals(AppScreen.HOME, viewModel.uiState.value.screen)

        viewModel.openCamera()
        viewModel.closeCamera()
        assertEquals(AppScreen.HOME, viewModel.uiState.value.screen)
    }
}
