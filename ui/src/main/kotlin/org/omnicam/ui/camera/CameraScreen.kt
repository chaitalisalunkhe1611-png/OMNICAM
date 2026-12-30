package org.omnicam.ui.camera

import android.app.Activity
import android.view.Surface
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.compose.MutableCoordinateTransformer
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * M6 auto-photo screen: full-bleed [CameraXViewfinder] with tap-to-focus and
 * pinch-to-zoom (own gesture detectors over the viewfinder surface), a
 * shutter button that captures a JPEG and saves it to the gallery, and a
 * front/back flip control.
 */
@Composable
fun CameraScreen(
    viewModel: CameraViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val surfaceRequest by viewModel.surfaceRequests.collectAsStateWithLifecycle()
    val zoomRatio by viewModel.zoomRatio.collectAsStateWithLifecycle()
    val minZoomRatio by viewModel.minZoomRatio.collectAsStateWithLifecycle()
    val maxZoomRatio by viewModel.maxZoomRatio.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val configuration = LocalConfiguration.current

    val coordinateTransformer = remember { MutableCoordinateTransformer() }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var focusRequestId by remember { mutableIntStateOf(0) }

    fun currentRotation(): Int =
        (context as? Activity)?.windowManager?.defaultDisplay?.rotation ?: Surface.ROTATION_0

    LaunchedEffect(lifecycleOwner) {
        viewModel.bindCamera(lifecycleOwner, currentRotation())
    }
    LaunchedEffect(configuration.orientation) {
        viewModel.setTargetRotation(currentRotation())
    }
    DisposableEffect(lifecycleOwner) {
        onDispose { viewModel.releaseCamera() }
    }
    LaunchedEffect(focusRequestId) {
        if (focusRequestId > 0) {
            delay(FOCUS_RING_VISIBLE_MS)
            focusPoint = null
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val request = surfaceRequest
        if (request != null) {
            val currentZoom by rememberUpdatedState(zoomRatio)
            val minZoom by rememberUpdatedState(minZoomRatio)
            val maxZoom by rememberUpdatedState(maxZoomRatio)
            CameraXViewfinder(
                surfaceRequest = request,
                coordinateTransformer = coordinateTransformer,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(request) {
                        detectTapGestures { tapOffset ->
                            val surfaceCoords =
                                with(coordinateTransformer) { tapOffset.transform() }
                            viewModel.tapToFocus(
                                surfaceCoords.x,
                                surfaceCoords.y,
                                request.resolution.width.toFloat(),
                                request.resolution.height.toFloat(),
                            )
                            focusPoint = tapOffset
                            focusRequestId += 1
                        }
                    }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, zoomChange, _, _ ->
                            if (zoomChange != 1f) {
                                val target = (currentZoom * zoomChange)
                                    .coerceIn(minZoom, maxZoom)
                                viewModel.setZoomRatio(target)
                            }
                        }
                    },
            )
        } else {
            ColumnCentered(modifier = Modifier.fillMaxSize()) {
                if (uiState.bindError == null) {
                    CircularProgressIndicator(color = Color.White)
                    Text(
                        text = "Starting camera…",
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                } else {
                    Text(
                        text = uiState.bindError ?: "Camera unavailable.",
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 32.dp),
                    )
                }
            }
        }

        // Tap-to-focus indicator ring at the last tap position.
        val point = focusPoint
        if (point != null && request != null) {
            val ringSizePx = with(LocalDensity.current) { FOCUS_RING_SIZE.roundToPx() }
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = point.x.toInt() - ringSizePx / 2,
                            y = point.y.toInt() - ringSizePx / 2,
                        )
                    }
                    .size(FOCUS_RING_SIZE)
                    .border(2.dp, Color.Yellow, CircleShape),
            )
        }

        // Top bar: back + live zoom/facing readout.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = Color.White,
                )
            }
            Text(
                text = "${String.format(Locale.US, "%.1f", zoomRatio)}x · ${uiState.facing.name}",
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
            )
            Box(modifier = Modifier.size(48.dp))
        }

        // Bottom status line (save confirmation / transient errors).
        val statusText = uiState.errorMessage
            ?: uiState.lastSavedPhoto?.let { saved ->
                "Saved to gallery · ${saved.widthPx}×${saved.heightPx}"
            }
        if (statusText != null) {
            Text(
                text = statusText,
                color = if (uiState.errorMessage != null) {
                    MaterialTheme.colorScheme.error
                } else {
                    Color.White
                },
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 124.dp)
                    .clickable { viewModel.clearError() }
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }

        // Bottom controls: flip | shutter | spacer.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(horizontal = 32.dp, vertical = 32.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = { viewModel.flipCamera(lifecycleOwner, currentRotation()) },
                modifier = Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.25f)),
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Flip camera",
                    tint = Color.White,
                )
            }
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .border(4.dp, Color.Gray, CircleShape)
                    .clickable(enabled = !uiState.isCapturing && request != null) {
                        viewModel.takePhoto()
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (uiState.isCapturing) {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp))
                }
            }
            Box(modifier = Modifier.size(48.dp))
        }
    }
}

@Composable
private fun ColumnCentered(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        androidx.compose.foundation.layout.Column(
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            content()
        }
    }
}

private val FOCUS_RING_SIZE = 72.dp
private const val FOCUS_RING_VISIBLE_MS = 1_200L
