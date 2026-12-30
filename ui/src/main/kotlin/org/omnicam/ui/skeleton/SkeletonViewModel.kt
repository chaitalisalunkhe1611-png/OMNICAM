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

@HiltViewModel
class SkeletonViewModel @Inject constructor(
    flavorInfo: FlavorInfo,
    private val environmentProvider: DeviceEnvironmentProvider,
    private val profilerRepository: DeviceProfilerRepository,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SkeletonUiState(flavor = flavorInfo))
    val uiState: StateFlow<SkeletonUiState> = _uiState.asStateFlow()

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
     * run and the merged result is cached for the next launch. Failures show
     * an honest error line instead of crashing.
     */
    fun loadDeviceProfile() {
        _uiState.update { it.copy(isProfiling = true, profileError = null) }
        viewModelScope.launch(ioDispatcher) {
            try {
                val profile = profilerRepository.loadProfile()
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

    fun setCameraPermissionGranted(granted: Boolean) {
        _uiState.update { it.copy(cameraPermissionGranted = granted) }
    }
}
