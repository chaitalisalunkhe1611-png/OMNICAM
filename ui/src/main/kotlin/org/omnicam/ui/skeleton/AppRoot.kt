package org.omnicam.ui.skeleton

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.omnicam.ui.camera.CameraScreen
import org.omnicam.ui.camera.CameraViewModel
import org.omnicam.ui.diagnostics.DiagnosticsScreen
import org.omnicam.ui.scanning.ScanningScreen

/**
 * Root destination switcher (DESIGN.md section 6 navigation graph, M5 slice):
 * SCANNING on first launch → HOME (skeleton, becomes CameraScreen in M6) →
 * DIAGNOSTICS. The scanning load is triggered here exactly once per entry;
 * the ViewModel additionally guards against duplicate loads.
 */
@Composable
fun OmniCamRoot(
    viewModel: SkeletonViewModel,
    cameraViewModel: CameraViewModel,
    onRequestCameraPermission: () -> Unit,
    onRequestAudioPermission: () -> Unit,
    onExportProfileJson: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.screen, uiState.startResolved) {
        if (uiState.screen == AppScreen.SCANNING && uiState.startResolved) {
            viewModel.loadDeviceProfile(forceRefresh = uiState.pendingForceRefresh)
        }
    }

    when (uiState.screen) {
        AppScreen.SCANNING -> ScanningScreen(
            uiState = uiState,
            onFinished = viewModel::onScanningFinished,
            onRetry = { viewModel.loadDeviceProfile(forceRefresh = true) },
            modifier = modifier,
        )
        AppScreen.HOME -> SkeletonScreen(
            uiState = uiState,
            onRequestCameraPermission = onRequestCameraPermission,
            onOpenCamera = viewModel::openCamera,
            onOpenDiagnostics = viewModel::openDiagnostics,
            onRebenchmark = viewModel::requestRebenchmark,
            modifier = modifier,
        )
        AppScreen.CAMERA -> CameraScreen(
            viewModel = cameraViewModel,
            onBack = viewModel::closeCamera,
            onRequestAudioPermission = onRequestAudioPermission,
            modifier = modifier,
        )
        AppScreen.DIAGNOSTICS -> DiagnosticsScreen(
            uiState = uiState,
            onBack = viewModel::closeDiagnostics,
            onExportJson = onExportProfileJson,
            onRebenchmark = viewModel::requestRebenchmark,
            modifier = modifier,
        )
    }
}
