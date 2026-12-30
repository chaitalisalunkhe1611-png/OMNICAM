package org.omnicam.ui.camera

import android.app.Activity
import android.view.Surface
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.compose.MutableCoordinateTransformer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.text.font.FontWeight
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
import kotlin.math.roundToInt

/**
 * Auto-photo screen (DESIGN.md section 6): full-bleed [CameraXViewfinder]
 * with tap-to-focus and pinch-to-zoom (own gesture detectors over the
 * surface), a flash-cycle pill (top-left), exposure-compensation slider,
 * profile-driven lens pills above the shutter deck, and a shutter button
 * that captures a JPEG into the gallery.
 */
@Composable
fun CameraScreen(
    viewModel: CameraViewModel,
    onBack: () -> Unit,
    onRequestAudioPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val surfaceRequest by viewModel.surfaceRequests.collectAsStateWithLifecycle()
    val zoomRatio by viewModel.zoomRatio.collectAsStateWithLifecycle()
    val minZoomRatio by viewModel.minZoomRatio.collectAsStateWithLifecycle()
    val maxZoomRatio by viewModel.maxZoomRatio.collectAsStateWithLifecycle()
    val flashMode by viewModel.flashMode.collectAsStateWithLifecycle()
    val hasFlashUnit by viewModel.hasFlashUnit.collectAsStateWithLifecycle()
    val exposureIndex by viewModel.exposureIndex.collectAsStateWithLifecycle()
    val exposureRange by viewModel.exposureRange.collectAsStateWithLifecycle()
    val exposureStep by viewModel.exposureStep.collectAsStateWithLifecycle()
    val activeExtension by viewModel.activeExtension.collectAsStateWithLifecycle()
    val isRecording by viewModel.isRecording.collectAsStateWithLifecycle()
    val recordingDurationMs by viewModel.recordingDurationMs.collectAsStateWithLifecycle()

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
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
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

        // Top bar (DESIGN.md §6): flash cycle left, readout center, and the
        // back button in the right slot (reserved later for the settings gear).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasFlashUnit) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50.dp))
                        .background(Color.White.copy(alpha = 0.25f))
                        .clickable { viewModel.cycleFlash() }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = flashMode.name,
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            } else {
                Box(modifier = Modifier.size(48.dp))
            }
            val pillText = when {
                uiState.screenMode == CameraScreenMode.VIDEO ->
                    if (isRecording) formatRecordingTime(recordingDurationMs) else "VIDEO"
                uiState.activePlan != null || uiState.extensionOverride != null ->
                    planStatusText(uiState.activePlan, uiState.extensionOverride, activeExtension)
                else -> null
            }
            Text(
                text = readoutText(zoomRatio, uiState, pillText),
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .clip(RoundedCornerShape(50.dp))
                    .background(Color.White.copy(alpha = 0.25f))
                    .clickable(enabled = uiState.screenMode == CameraScreenMode.PHOTO) {
                        viewModel.cycleExtensionOverride(lifecycleOwner, currentRotation())
                    }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = Color.White,
                )
            }
        }

        // Bottom stack: status, EV slider, zoom-fallback caption, lens pills, controls.
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val recordingStatus = if (isRecording) {
                "Recording " + formatRecordingTime(recordingDurationMs)
            } else {
                null
            }
            val statusText = uiState.errorMessage
                ?: recordingStatus
                ?: uiState.burstStatus
                ?: uiState.noticeMessage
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
                        .clickable { viewModel.clearError() }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }

            // Exposure-compensation groundwork (full Pro sliders are M10):
            // shown only when the bound camera exposes a non-degenerate range.
            if (request != null && exposureRange.first < exposureRange.last) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "EV " + formatEv(exposureIndex * exposureStep),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Slider(
                        value = exposureIndex.toFloat(),
                        onValueChange = { viewModel.setExposureIndex(it.roundToInt()) },
                        valueRange = exposureRange.first.toFloat()..exposureRange.last.toFloat(),
                        steps = (exposureRange.last - exposureRange.first - 1).coerceAtLeast(0),
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.White,
                            inactiveTrackColor = Color.White.copy(alpha = 0.4f),
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            val activeLens = uiState.activeLens
            if (uiState.lensBackend == LensBackend.ZOOM_FALLBACK &&
                activeLens != null && !activeLens.isMain
            ) {
                Text(
                    text = "${activeLens.pillLabel} digital zoom",
                    color = Color.White.copy(alpha = 0.8f),
                    style = MaterialTheme.typography.labelSmall,
                )
            }

            if (uiState.screenMode == CameraScreenMode.PHOTO && uiState.lensOptions.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    uiState.lensOptions.forEach { option ->
                        val selected = activeLens?.cameraId == option.cameraId
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50.dp))
                                .background(
                                    if (selected) Color.White
                                    else Color.White.copy(alpha = 0.25f),
                                )
                                .clickable(enabled = !uiState.isBinding) {
                                    viewModel.selectLens(
                                        option,
                                        lifecycleOwner,
                                        currentRotation(),
                                    )
                                }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = option.pillLabel,
                                color = if (selected) Color.Black else Color.White,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }

            // Mode strip (VIDEO | PHOTO; the PRO tab lands with M10).
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeTab(
                    label = "VIDEO",
                    selected = uiState.screenMode == CameraScreenMode.VIDEO,
                ) {
                    viewModel.selectMode(CameraScreenMode.VIDEO, lifecycleOwner, currentRotation())
                    if (!uiState.audioPermissionGranted) onRequestAudioPermission()
                }
                ModeTab(
                    label = "PHOTO",
                    selected = uiState.screenMode == CameraScreenMode.PHOTO,
                ) {
                    viewModel.selectMode(CameraScreenMode.PHOTO, lifecycleOwner, currentRotation())
                }
            }

            // Main row: flip | shutter/record | spacer (thumbnail slot lands later).
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = { viewModel.flipCamera(lifecycleOwner, currentRotation()) },
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.25f)),
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Flip camera",
                        tint = Color.White,
                    )
                }
                val isVideoMode = uiState.screenMode == CameraScreenMode.VIDEO
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(if (isVideoMode) Color.Transparent else Color.White)
                        .border(4.dp, if (isVideoMode) Color.White else Color.Gray, CircleShape)
                        .clickable(
                            enabled = request != null && !uiState.isBinding &&
                                (isVideoMode || !uiState.isCapturing),
                        ) {
                            if (isVideoMode) viewModel.toggleRecording() else viewModel.takePhoto()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        !isVideoMode && uiState.isCapturing ->
                            CircularProgressIndicator(modifier = Modifier.size(32.dp))
                        isVideoMode && isRecording ->
                            Box(
                                Modifier
                                    .size(26.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color.White),
                            )
                        isVideoMode ->
                            Box(
                                Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(Color.Red),
                            )
                        else -> Unit
                    }
                }
                Box(modifier = Modifier.size(48.dp))
            }
        }
    }
}

/** Mode-strip tab (VIDEO/PHOTO); selected tab is white + bold. */
@Composable
private fun ModeTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text = label,
        color = if (selected) Color.White else Color.White.copy(alpha = 0.55f),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/** Formats a recording duration as `m:ss`. */
private fun formatRecordingTime(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000).toInt()
    return String.format(Locale.US, "%d:%02d", totalSeconds / 60, totalSeconds % 60)
}

private fun readoutText(
    zoomRatio: Float,
    uiState: CameraUiState,
    statusText: String?,
): String {
    // §6 center pill shows the plan status when known; facing otherwise.
    val parts = mutableListOf(if (statusText != null) statusText else uiState.facing.name)
    parts += String.format(Locale.US, "%.1f", zoomRatio) + "x"
    uiState.activeLens?.let { lens ->
        parts += if (lens.focalLength35mmEq >= 10.0) {
            "${lens.focalLength35mmEq.roundToInt()}mm"
        } else {
            String.format(Locale.US, "%.1fmm", lens.focalLength35mmEq)
        }
    }
    return parts.joinToString(" · ")
}

private fun formatEv(ev: Float): String =
    String.format(Locale.US, "%+.1f", ev)

private val FOCUS_RING_SIZE = 72.dp
private const val FOCUS_RING_VISIBLE_MS = 1_200L
