package org.omnicam.ui.scanning

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.omnicam.profiler.DeviceProfileBuildPhase
import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.profiler.model.HardwareLevel
import org.omnicam.profiler.model.LensFacing
import org.omnicam.profiler.model.LensLabel
import org.omnicam.profiler.model.OemExtension
import org.omnicam.profiler.model.ProfileMath
import org.omnicam.profiler.model.RawFormat
import org.omnicam.profiler.model.SystemInfo
import org.omnicam.ui.flavor.FlavorInfo
import org.omnicam.ui.skeleton.SkeletonUiState
import org.omnicam.ui.theme.OmniCamTheme

/**
 * First-launch onboarding (DESIGN.md section 6.1): live step labels follow the
 * repository's build phases — sensor audit, storage probe, profile build —
 * then a one-line summary auto-advances to HOME after 1.5 s (or on tap).
 */
@Composable
fun ScanningScreen(
    uiState: SkeletonUiState,
    onFinished: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val profile = uiState.profile

    LaunchedEffect(profile?.profiledAtEpochMs) {
        if (profile != null) {
            delay(1_500L)
            onFinished()
        }
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Icon(
                imageVector = Icons.Default.CameraAlt,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(72.dp),
            )
            Text(
                text = "Scanning your camera…",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
            )

            when {
                profile != null -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                        ),
                    ) {
                        Text(
                            text = summaryText(profile),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                    Button(onClick = onFinished) {
                        Text("Start Shooting")
                    }
                }
                uiState.profileError != null -> {
                    Text(
                        text = uiState.profileError,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = onRetry) {
                        Text("Retry")
                    }
                }
                else -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(128.dp),
                        strokeWidth = 6.dp,
                    )
                    Text(
                        text = stepLabel(uiState.buildPhase),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

private fun stepLabel(phase: DeviceProfileBuildPhase): String = when (phase) {
    DeviceProfileBuildPhase.READING_SENSORS -> "Reading sensor capabilities…"
    DeviceProfileBuildPhase.TESTING_STORAGE -> "Testing storage speed…"
    DeviceProfileBuildPhase.BUILDING_PROFILE -> "Building your optimal profile…"
    DeviceProfileBuildPhase.DONE -> "Building your optimal profile…"
    DeviceProfileBuildPhase.IDLE -> "Reading sensor capabilities…"
}

internal fun summaryText(profile: DeviceProfile): String {
    val highlights = profileHighlights(profile)
    val base = "Ready! Detected: Tier ${profile.deviceTier} " +
        "(${ProfileMath.tierLabel(profile.deviceTier)}) • ${profile.cameras.size} Lenses"
    return if (highlights.isEmpty()) base else "$base • ${highlights.joinToString(" • ")}"
}

internal fun profileHighlights(profile: DeviceProfile): List<String> = buildList {
    if (profile.cameras.any { it.supportsUltraHdr }) add("Ultra HDR")
    if (profile.cameras.any { it.supportsRaw }) add("RAW")
    if (profile.cameras.any { OemExtension.NIGHT in it.extensions }) add("Night mode")
    if (profile.cameras.any { it.supportsTenBitHlg }) add("10-bit HLG")
}

@Preview(showBackground = true)
@Composable
private fun ScanningScreenPreview() {
    OmniCamTheme {
        ScanningScreen(
            uiState = SkeletonUiState(
                flavor = FlavorInfo("foss", "FOSS", false, false),
                profile = DeviceProfile(
                    buildFingerprint = "google/tegu/tegu:17/XYZ/123:user/release-keys",
                    profiledAtEpochMs = 1_700_000_000_000L,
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
                            supportsRaw = true,
                            preferredRawFormat = RawFormat.RAW10,
                            supportsUltraHdr = true,
                            extensions = listOf(OemExtension.AUTO, OemExtension.NIGHT),
                        ),
                    ),
                ),
                buildPhase = DeviceProfileBuildPhase.DONE,
            ),
            onFinished = {},
            onRetry = {},
        )
    }
}
