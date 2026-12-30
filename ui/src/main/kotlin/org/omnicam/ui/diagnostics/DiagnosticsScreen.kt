package org.omnicam.ui.diagnostics

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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
import org.omnicam.ui.skeleton.SkeletonUiState
import org.omnicam.ui.theme.OmniCamTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val diagnosticsJson = Json {
    prettyPrint = true
    encodeDefaults = true
    ignoreUnknownKeys = true
}

/**
 * Hardware transparency report (DESIGN.md section 6.5): tier, system facts,
 * an expandable card per camera, honest "why is a feature unavailable?"
 * explanations derived from the profile, JSON export (via the system share
 * sheet, handled by the caller) and manual re-benchmark.
 */
@Composable
fun DiagnosticsScreen(
    uiState: SkeletonUiState,
    onBack: () -> Unit,
    onExportJson: (String) -> Unit,
    onRebenchmark: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val profile = uiState.profile
    val profileJson = remember(profile) {
        profile?.let { runCatching { diagnosticsJson.encodeToString(it) }.getOrNull() }
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                    )
                }
                Text(
                    text = "Camera Hardware Report",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }

            if (profile == null) {
                Text(
                    text = "No hardware profile yet. Run the device scan to build one.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(onClick = onRebenchmark) {
                    Text("Run device scan")
                }
            } else {
                TierSummaryCard(profile = profile, environment = uiState.environment)

                Text(
                    text = "Cameras",
                    style = MaterialTheme.typography.titleMedium,
                )
                if (profile.cameras.isEmpty()) {
                    Text(
                        text = "No cameras were reported by CameraManager on this device.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    profile.cameras.forEach { camera ->
                        CameraReportCard(camera)
                    }
                }

                Text(
                    text = "Why is a feature unavailable?",
                    style = MaterialTheme.typography.titleMedium,
                )
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        unavailableReasons(profile).forEach { reason ->
                            Text(
                                text = "• $reason",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                Button(
                    onClick = { profileJson?.let(onExportJson) },
                    enabled = profileJson != null,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Export JSON")
                }
                OutlinedButton(
                    onClick = onRebenchmark,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Re-Benchmark Device")
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun TierSummaryCard(profile: DeviceProfile, environment: DeviceEnvironment?) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Tier ${profile.deviceTier} · ${ProfileMath.tierLabel(profile.deviceTier)}",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            if (environment != null) {
                DiagnosticInfoLine(
                    "Device",
                    "${environment.manufacturer} ${environment.model}",
                )
            }
            DiagnosticInfoLine("Android", "API ${profile.system.apiLevel}")
            DiagnosticInfoLine(
                "RAM",
                "${profile.system.totalRamMb} MB" +
                    if (profile.system.isLowRamDevice) " (low-RAM)" else "",
            )
            DiagnosticInfoLine(
                "Performance class",
                if (profile.system.mediaPerformanceClass > 0) {
                    "MPC ${profile.system.mediaPerformanceClass}"
                } else {
                    "Not reported on this API level"
                },
            )
            DiagnosticInfoLine("Storage write", formatStorage(profile.benchmarks.storageWriteMBps))
            DiagnosticInfoLine("MemoryLimiter kill seen", yesNoWord(profile.system.hadMemoryLimiterKill))
            DiagnosticInfoLine("Profiled at", formatEpochMs(profile.profiledAtEpochMs))
            DiagnosticInfoLine("Build fingerprint", profile.buildFingerprint)
        }
    }
}


@Composable
private fun CameraReportCard(camera: CameraSensorProfile) {
    var expanded by remember(camera.id) { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Camera ${camera.id} · ${camera.facing} · ${camera.lensLabel}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = if (expanded) "–" else "+",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (expanded) {
                DiagnosticInfoLine(
                    "Hardware level",
                    camera.hardwareLevel.name + if (camera.isLogical) " (logical)" else "",
                )
                DiagnosticInfoLine(
                    "Physical camera IDs",
                    camera.physicalIds.joinToString(", ").ifEmpty { "—" },
                )
                DiagnosticInfoLine("Focal length (35mm eq)", "${camera.focalLength35mmEq} mm")
                DiagnosticInfoLine(
                    "RAW",
                    if (camera.supportsRaw) {
                        "${camera.preferredRawFormat.name} · stall ${camera.rawStallDurationMs} ms"
                    } else {
                        "Not supported"
                    },
                )
                DiagnosticInfoLine("Manual sensor", supportedWord(camera.supportsManualSensor))
                DiagnosticInfoLine("Ultra HDR (JPEG_R)", supportedWord(camera.supportsUltraHdr))
                DiagnosticInfoLine("Optical stabilization", supportedWord(camera.supportsOis))
                DiagnosticInfoLine("Preview stabilization", supportedWord(camera.supportsPreviewStab))
                DiagnosticInfoLine("HW Low Light Boost", supportedWord(camera.supportsHardwareLlb))
                DiagnosticInfoLine("10-bit HLG video", supportedWord(camera.supportsTenBitHlg))
                DiagnosticInfoLine("ISO range", formatRange(camera.isoRange))
                DiagnosticInfoLine("Max analog ISO", camera.maxAnalogIso.toString())
                DiagnosticInfoLine(
                    "Exposure range",
                    formatExposureRange(camera.exposureRangeNs),
                )
                DiagnosticInfoLine(
                    "Min focus distance",
                    "${camera.minFocusDistanceDiopters} diopters",
                )
                DiagnosticInfoLine("Zoom ratio", formatZoomRange(camera.zoomRatioRange))
                DiagnosticInfoLine("Max JPEG", camera.maxJpegResolution ?: "—")
                DiagnosticInfoLine("Max video", camera.maxVideoResolution ?: "—")
                DiagnosticInfoLine(
                    "Video FPS",
                    camera.supportedVideoFps.joinToString(", ").ifEmpty { "—" },
                )
                DiagnosticInfoLine(
                    "Extensions",
                    camera.extensions.joinToString(", ") { it.name }.ifEmpty { "None" },
                )
                DiagnosticInfoLine(
                    "Applied quirks",
                    camera.appliedQuirks.joinToString(", ").ifEmpty { "None" },
                )
            }
        }
    }
}

@Composable
private fun DiagnosticInfoLine(label: String, value: String) {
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

/**
 * Honest, profile-derived explanations for missing features (DESIGN.md
 * section 6.5), including the platform limits third-party apps cannot cross.
 */
internal fun unavailableReasons(profile: DeviceProfile): List<String> {
    val reasons = mutableListOf<String>()
    val backCameras = profile.cameras.filter { it.facing == LensFacing.BACK }

    reasons += "Some lenses may be hidden by OEM firmware (SYSTEM_CAMERA tag or a " +
        "package allowlist). Third-party apps cannot reach them without root."

    if (profile.cameras.any { it.hardwareLevel == HardwareLevel.LEGACY }) {
        reasons += "LEGACY cameras ignore manual exposure/ISO requests and cannot " +
            "deliver RAW — the HAL overrides them, so Pro controls stay hidden there."
    }
    if (profile.cameras.none { it.supportsRaw }) {
        reasons += "No camera on this device advertises RAW output, so DNG capture " +
            "is unavailable."
    }
    if (profile.cameras.none { it.extensions.isNotEmpty() }) {
        reasons += "OEM extensions (Night, HDR, Bokeh) are not offered on this device."
    }
    if (backCameras.isNotEmpty() && backCameras.none { it.supportsUltraHdr }) {
        reasons += "Ultra HDR (JPEG_R) is not advertised by the rear cameras."
    }
    if (backCameras.isNotEmpty() && backCameras.none { it.supportsTenBitHlg }) {
        reasons += "10-bit HLG video is not advertised by the rear cameras."
    }
    if (backCameras.isNotEmpty() && backCameras.none { it.supportsHardwareLlb }) {
        reasons += "Hardware Low Light Boost (Android 16+) is not advertised, so " +
            "low-light video uses standard auto-exposure."
    }
    if (profile.cameras.none { it.supportsManualSensor }) {
        reasons += "Manual ISO/shutter/focus controls are not advertised " +
            "(no MANUAL_SENSOR capability)."
    }
    return reasons
}

private fun supportedWord(supported: Boolean): String = if (supported) "Supported" else "—"

private fun yesNoWord(value: Boolean): String = if (value) "Yes" else "No"

private fun formatStorage(mbps: Double): String =
    if (mbps > 0.0) String.format(Locale.US, "%.0f MB/s", mbps) else "Not measured"

private fun formatEpochMs(epochMs: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(epochMs))

private fun formatRange(range: List<Int>): String =
    if (range.size == 2) "${range[0]}–${range[1]}" else "—"

private fun formatZoomRange(range: List<Double>): String =
    if (range.size == 2) "${range[0]}x – ${range[1]}x" else "—"

private fun formatExposureRange(rangeNs: List<Long>): String =
    if (rangeNs.size == 2) {
        "${formatDurationNs(rangeNs[0])} – ${formatDurationNs(rangeNs[1])}"
    } else {
        "—"
    }

private fun formatDurationNs(ns: Long): String = when {
    ns <= 0L -> "—"
    ns >= 1_000_000_000L -> {
        val seconds = ns / 1_000_000_000.0
        if (seconds % 1.0 == 0.0) {
            "${seconds.toLong()} s"
        } else {
            String.format(Locale.US, "%.2f s", seconds)
        }
    }
    ns >= 1_000_000L -> "${ns / 1_000_000} ms"
    else -> "$ns ns"
}

@Preview(showBackground = true)
@Composable
private fun DiagnosticsScreenPreview() {
    OmniCamTheme {
        DiagnosticsScreen(
            uiState = SkeletonUiState(
                flavor = FlavorInfo("foss", "FOSS", false, false),
                environment = DeviceEnvironment(
                    fingerprint = "google/tegu/tegu:17/XYZ/123:user/release-keys",
                    manufacturer = "Google",
                    model = "Pixel 9",
                    device = "tegu",
                    apiLevel = 36,
                    totalRamMb = 12288,
                    mediaPerformanceClass = 35,
                    isLowRamDevice = false,
                    hasCameraHardware = true,
                ),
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
                            supportsManualSensor = true,
                            supportsRaw = true,
                            preferredRawFormat = RawFormat.RAW10,
                            supportsUltraHdr = true,
                            extensions = listOf(OemExtension.AUTO, OemExtension.NIGHT),
                        ),
                    ),
                ),
            ),
            onBack = {},
            onExportJson = {},
            onRebenchmark = {},
        )
    }
}
