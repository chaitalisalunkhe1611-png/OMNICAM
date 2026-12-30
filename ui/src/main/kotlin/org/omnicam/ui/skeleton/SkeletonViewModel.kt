package org.omnicam.ui.skeleton

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.omnicam.profiler.DeviceEnvironmentProvider
import org.omnicam.ui.di.IoDispatcher
import org.omnicam.ui.flavor.FlavorInfo
import javax.inject.Inject

@HiltViewModel
class SkeletonViewModel @Inject constructor(
    flavorInfo: FlavorInfo,
    private val environmentProvider: DeviceEnvironmentProvider,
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

    fun setCameraPermissionGranted(granted: Boolean) {
        _uiState.update { it.copy(cameraPermissionGranted = granted) }
    }
}
