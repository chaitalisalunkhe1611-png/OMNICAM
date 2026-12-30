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
import androidx.compose.material3.OutlinedButton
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
import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceEnvironment
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.profiler.model.HardwareLevel
import org.omnicam.profiler.model.LensFacing
import org.omnicam.profiler.model.LensLabel
import org.omnicam.profiler.model.OemExtension
import org.omnicam.profiler.model.ProfileMath
import org.omnicam.profiler.model.RawFormat
import org.omnicam.profiler.model.SystemInfo
import org.omnicam.ui.flavor.FlavorInfo
import org.omnicam.ui.theme.OmniCamTheme

/** M1 landing screen: verifies Hilt, flavors, device environment reads and permissions. */
@Composable
fun SkeletonScreen(
    uiState: SkeletonUiState,
    onRequestCameraPermission: () -> Unit,
    onOpenCamera: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onRebenchmark: () -> Unit,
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
                text = "M1–M6 · Profiler, Diagnostics & Camera",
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

            CameraAuditCard(uiState = uiState)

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
                                text = "Granted. The capability audit above works with or without this permission.",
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
                        text = "Camera",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Live viewfinder with lens pills (0.6x/1x/3x), tap-to-focus, pinch-to-zoom, flash control and one-tap photo/video capture.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = onOpenCamera,
                        enabled = uiState.cameraPermissionGranted,
                    ) {
                        Text("Open Camera")
                    }
                    if (!uiState.cameraPermissionGranted) {
                        Text(
                            text = "Grant camera access above to enable capture.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                        text = "Diagnostics",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "Full hardware report for every audited camera, with JSON export.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = onOpenDiagnostics) {
                        Text("Camera Hardware Report")
                    }
                    OutlinedButton(onClick = onRebenchmark) {
                        Text("Re-Benchmark Device")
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
                        text = "Settings-engine decisions, RAW/Ultra HDR and the processing pipeline arrive in M7+.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}


/** M2 hardware-audit results: tier badge plus one block per audited camera ID. */
@Composable
private fun CameraAuditCard(uiState: SkeletonUiState) {
    val profile = uiState.profile
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Camera audit",
                    style = MaterialTheme.typography.titleMedium,
                )
                if (profile != null) {
                    Text(
                        text = "Tier ${profile.deviceTier} · ${ProfileMath.tierLabel(profile.deviceTier)}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            when {
                uiState.isProfiling -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = "Reading camera capabilities…",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                uiState.profileError != null -> {
                    Text(
                        text = uiState.profileError,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                profile == null -> {
                    Text(
                        text = "Audit has not run yet.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                profile.cameras.isEmpty() -> {
                    Text(
                        text = "No cameras were reported by CameraManager on this device.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                else -> {
                    Text(
                        text = "${profile.cameras.size} camera(s) detected · " +
                            "complete JSON is in logcat (OmniCamProfiler) · cached to omnicam_device_profile.json",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    profile.cameras.forEach { camera ->
                        CameraProfileRows(camera)
                    }
                }
            }
        }
    }
}

@Composable
private fun CameraProfileRows(camera: CameraSensorProfile) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "Camera ${camera.id} · ${camera.facing} · ${camera.lensLabel}",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        InfoLine(
            "Hardware level",
            camera.hardwareLevel.name + if (camera.isLogical) " (logical)" else "",
        )
        InfoLine("Focal length (35mm eq)", "${camera.focalLength35mmEq} mm")
        InfoLine(
            "RAW",
            if (camera.supportsRaw) camera.preferredRawFormat.name else "Not supported",
        )
        InfoLine("Manual sensor", yesNo(camera.supportsManualSensor))
        InfoLine("Ultra HDR (JPEG_R)", yesNo(camera.supportsUltraHdr))
        InfoLine(
            "OIS / HW Low-Light Boost",
            "${yesNo(camera.supportsOis)} / ${yesNo(camera.supportsHardwareLlb)}",
        )
        InfoLine("Max JPEG", camera.maxJpegResolution ?: "—")
        InfoLine(
            "Extensions",
            camera.extensions.joinToString(", ") { it.name }.ifEmpty { "None" },
        )
    }
}

private fun yesNo(supported: Boolean): String = if (supported) "Supported" else "—"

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
                profile = DeviceProfile(
                    buildFingerprint = "google/tegu/tegu:17/XYZ/123:user/release-keys",
                    profiledAtEpochMs = 0L,
                    deviceTier = 2,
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
                            supportsManualSensor = true,
                            supportsRaw = true,
                            preferredRawFormat = RawFormat.RAW10,
                            supportsUltraHdr = true,
                            supportsOis = true,
                            maxJpegResolution = "4080x3060",
                            extensions = listOf(OemExtension.AUTO, OemExtension.NIGHT),
                        ),
                        CameraSensorProfile(
                            id = "1",
                            facing = LensFacing.FRONT,
                            hardwareLevel = HardwareLevel.FULL,
                            focalLength35mmEq = 24.0,
                            lensLabel = LensLabel.FRONT,
                        ),
                    ),
                ),
            ),
            onRequestCameraPermission = {},
            onOpenCamera = {},
            onOpenDiagnostics = {},
            onRebenchmark = {},
        )
    }
}
