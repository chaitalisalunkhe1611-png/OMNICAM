package org.omnicam.ui.skeleton

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.omnicam.profiler.DeviceEnvironmentProvider
import org.omnicam.profiler.DeviceProfilerRepository
import org.omnicam.ui.di.IoDispatcher
import org.omnicam.ui.flavor.FlavorInfo
import javax.inject.Inject

/**
 * App-level ViewModel for the M5 skeleton period (becomes `CameraViewModel`
 * when the camera screen lands in M6). Owns cold-start routing: a valid
 * cached profile skips scanning straight to HOME; otherwise the scanning
 * screen runs the audit + storage probe via the repository.
 */
@HiltViewModel
class SkeletonViewModel @Inject constructor(
    flavorInfo: FlavorInfo,
    private val environmentProvider: DeviceEnvironmentProvider,
    private val profilerRepository: DeviceProfilerRepository,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SkeletonUiState(flavor = flavorInfo))
    val uiState: StateFlow<SkeletonUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch(ioDispatcher) {
            profilerRepository.buildPhaseFlow.collect { phase ->
                _uiState.update { it.copy(buildPhase = phase) }
            }
        }
        viewModelScope.launch(ioDispatcher) {
            val cached = runCatching { profilerRepository.cachedProfileIfValid() }.getOrNull()
            _uiState.update { state ->
                if (cached != null) {
                    state.copy(
                        profile = cached,
                        screen = AppScreen.HOME,
                        startResolved = true,
                    )
                } else {
                    state.copy(startResolved = true)
                }
            }
        }
    }

    /** Reads OS facts off the main thread; a failed read leaves the UI usable. */
    fun loadEnvironment() {
        _uiState.update { it.copy(isLoadingEnvironment = true) }
        viewModelScope.launch(ioDispatcher) {
            val environment = runCatching { environmentProvider.read() }.getOrNull()
            _uiState.update {
                it.copy(environment = environment, isLoadingEnvironment = false)
            }
        }
    }

    /**
     * Loads the device profile through the repository (M3): a valid cached
     * profile returns almost instantly; otherwise the audit + storage probe
     * run and the merged result is cached for the next launch. Duplicate
     * triggers (recomposition, rotation) are ignored while a load is running
     * or a profile is already present (unless [forceRefresh]).
     */
    fun loadDeviceProfile(forceRefresh: Boolean = false) {
        val state = _uiState.value
        if (state.isProfiling) return
        if (!forceRefresh && state.profile != null) return
        _uiState.update {
            it.copy(isProfiling = true, profileError = null, pendingForceRefresh = false)
        }
        viewModelScope.launch(ioDispatcher) {
            try {
                val profile = profilerRepository.loadProfile(forceRefresh = forceRefresh)
                _uiState.update { it.copy(profile = profile, isProfiling = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isProfiling = false,
                        profileError = "Camera audit failed. Details are in logcat (OmniCamProfiler).",
                    )
                }
            }
        }
    }

    /** Leaves the scanning screen for HOME (summary tap or 1.5 s auto-advance). */
    fun onScanningFinished() {
        _uiState.update { state ->
            if (state.screen == AppScreen.SCANNING) {
                state.copy(screen = AppScreen.HOME)
            } else {
                state
            }
        }
    }

    fun openDiagnostics() {
        _uiState.update { it.copy(screen = AppScreen.DIAGNOSTICS) }
    }

    fun closeDiagnostics() {
        _uiState.update { it.copy(screen = AppScreen.HOME) }
    }

    /** HOME -> CAMERA (M6 auto-photo screen). */
    fun openCamera() {
        _uiState.update { it.copy(screen = AppScreen.CAMERA) }
    }

    /** CAMERA -> HOME. */
    fun closeCamera() {
        _uiState.update { state ->
            if (state.screen == AppScreen.CAMERA) {
                state.copy(screen = AppScreen.HOME)
            } else {
                state
            }
        }
    }

    /** "Re-Benchmark Device": replays the scanning flow with a forced refresh. */
    fun requestRebenchmark() {
        _uiState.update {
            it.copy(
                screen = AppScreen.SCANNING,
                pendingForceRefresh = true,
                profile = null,
                profileError = null,
            )
        }
    }

    fun setCameraPermissionGranted(granted: Boolean) {
        _uiState.update { it.copy(cameraPermissionGranted = granted) }
    }
}
