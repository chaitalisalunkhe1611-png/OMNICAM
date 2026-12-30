package org.omnicam.ui.skeleton

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Collects [SkeletonViewModel] state lifecycle-aware and renders [SkeletonScreen].
 * Kept in :ui so `collectAsStateWithLifecycle` stays on the UI module's classpath.
 */
@Composable
fun SkeletonRoute(
    viewModel: SkeletonViewModel,
    onRequestCameraPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    SkeletonScreen(
        uiState = uiState,
        onRequestCameraPermission = onRequestCameraPermission,
        modifier = modifier,
    )
}
