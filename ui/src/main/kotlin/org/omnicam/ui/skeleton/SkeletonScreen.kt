package org.omnicam.ui.skeleton

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import org.omnicam.profiler.model.DeviceEnvironment
import org.omnicam.ui.flavor.FlavorInfo
import org.omnicam.ui.theme.OmniCamTheme

/** M1 landing screen: verifies Hilt, flavors, device environment reads and permissions. */
@Composable
fun SkeletonScreen(
    uiState: SkeletonUiState,
    onRequestCameraPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(
                imageVector = Icons.Default.CameraAlt,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(72.dp),
            )
            Text(
                text = "OmniCam",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = "Milestone 1 · Project Skeleton & Flavors",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary),
            ) {
                Text(
                    text = "Build flavor: ${uiState.flavor.displayName}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Device environment",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (uiState.isLoadingEnvironment) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    val env = uiState.environment
                    if (env == null) {
                        Text(
                            text = "Reading device information…",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        InfoLine("Model", "${env.manufacturer} ${env.model}")
                        InfoLine("Android", "API ${env.apiLevel}")
                        InfoLine(
                            "RAM",
                            "${env.totalRamMb} MB" + if (env.isLowRamDevice) " (low-RAM)" else "",
                        )
                        InfoLine(
                            "Performance class",
                            if (env.mediaPerformanceClass > 0) {
                                "MPC ${env.mediaPerformanceClass}"
                            } else {
                                "Not reported on this API level"
                            },
                        )
                        InfoLine(
                            "Camera hardware",
                            if (env.hasCameraHardware) "Detected" else "Not available",
                        )
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Camera permission",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    when {
                        uiState.environment?.hasCameraHardware == false -> {
                            Text(
                                text = "No camera hardware was reported. Capture features stay disabled on this device.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        uiState.cameraPermissionGranted -> {
                            Text(
                                text = "Granted. Ready for the CameraX hardware profiler in M2.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        else -> {
                            Text(
                                text = "Camera access is needed before profiling and taking photos.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Button(onClick = onRequestCameraPermission) {
                                Text("Grant camera access")
                            }
                        }
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Modules wired",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = ":app · :ui · :camera-core · :settings-engine · :storage · :device-profiler · :processing-pipeline · :ml",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Camera capture, profiling and settings decisions arrive in M2–M12.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.End,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SkeletonScreenPreview() {
    OmniCamTheme {
        SkeletonScreen(
            uiState = SkeletonUiState(
                flavor = FlavorInfo("foss", "FOSS", false, false),
                environment = DeviceEnvironment(
                    fingerprint = "google/pixel",
                    manufacturer = "Google",
                    model = "Pixel 9",
                    device = "pixel",
                    apiLevel = 36,
                    totalRamMb = 12288,
                    mediaPerformanceClass = 35,
                    isLowRamDevice = false,
                    hasCameraHardware = true,
                ),
                cameraPermissionGranted = true,
            ),
            onRequestCameraPermission = {},
        )
    }
}
