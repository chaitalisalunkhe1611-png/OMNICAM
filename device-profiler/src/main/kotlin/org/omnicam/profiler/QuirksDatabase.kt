package org.omnicam.profiler

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceEnvironment
import org.omnicam.profiler.model.LensFacing
import org.omnicam.profiler.model.LensLabel
import org.omnicam.profiler.model.OemExtension

/** Loads the bundled offline quirks database (DESIGN.md section 7). */
interface QuirksLoader {
    fun loadQuirks(): List<DeviceQuirk>
}

@Serializable
data class QuirksFile(
    val version: Int,
    val quirks: List<DeviceQuirk>,
)

@Serializable
data class DeviceQuirk(
    val id: String,
    val match: QuirkMatch,
    val actions: QuirkActions,
    val reason: String,
)

@Serializable
data class QuirkMatch(
    val manufacturer: String? = null,
    val models: List<String>? = null,
    val device: String? = null,
    val minApi: Int? = null,
    val maxApi: Int? = null,
    val cameraFacing: LensFacing? = null,
    val lensLabel: LensLabel? = null,
) {
    /** True when this quirk targets specific cameras rather than the whole device. */
    val isCameraScoped: Boolean
        get() = cameraFacing != null || lensLabel != null
}

@Serializable
data class QuirkActions(
    /** OEM extensions to strip from affected cameras (applied during profiling). */
    val disableExtensions: List<OemExtension> = emptyList(),
    /** Consumed by the capture engine (M8); MVP is CameraX-only by construction. */
    val forceCameraXOnly: Boolean = false,
    /** Consumed by the storage writer (M5) when trimming padded JPEG buffers. */
    val stripTrailingJpegZeroBytes: Boolean = false,
    /** Surfaced to the user before RAW capture on affected lenses (M10). */
    val warnOnRawCapture: Boolean = false,
)

private val quirksJson = Json { ignoreUnknownKeys = true }

/** Parses `device_quirks.json` content. Throws on malformed JSON; callers wrap. */
fun parseQuirksJson(jsonText: String): List<DeviceQuirk> =
    quirksJson.decodeFromString<QuirksFile>(jsonText).quirks

/**
 * Pure matching of quirks against device facts and camera profiles
 * (DESIGN.md section 7: manufacturer, model, device codename, API level,
 * plus optional per-camera facing/label scoping).
 */
object QuirkMatcher {

    fun matchesDevice(quirk: DeviceQuirk, environment: DeviceEnvironment): Boolean {
        val match = quirk.match
        if (
            match.manufacturer != null &&
            !match.manufacturer.equals(environment.manufacturer, ignoreCase = true)
        ) {
            return false
        }
        if (!match.models.isNullOrEmpty() && environment.model !in match.models) {
            return false
        }
        if (
            match.device != null &&
            !match.device.equals(environment.device, ignoreCase = true)
        ) {
            return false
        }
        if (match.minApi != null && environment.apiLevel < match.minApi) return false
        if (match.maxApi != null && environment.apiLevel > match.maxApi) return false
        return true
    }

    fun matchesCamera(quirk: DeviceQuirk, camera: CameraSensorProfile): Boolean {
        val match = quirk.match
        if (match.cameraFacing != null && match.cameraFacing != camera.facing) return false
        if (match.lensLabel != null && match.lensLabel != camera.lensLabel) return false
        return true
    }
}

/**
 * Applies matched quirks to audited cameras. Device-level quirks apply to
 * every camera; camera-scoped quirks only to cameras passing
 * [QuirkMatcher.matchesCamera]. `disableExtensions` are stripped immediately;
 * every applied quirk ID is recorded in the camera's `appliedQuirks` so later
 * milestones (storage trimming, RAW warnings, extension gating) can see why.
 */
object QuirkApplier {

    fun apply(
        cameras: List<CameraSensorProfile>,
        quirks: List<DeviceQuirk>,
        environment: DeviceEnvironment,
    ): List<CameraSensorProfile> {
        if (quirks.isEmpty()) return cameras
        val deviceQuirks = quirks.filter { QuirkMatcher.matchesDevice(it, environment) }
        if (deviceQuirks.isEmpty()) return cameras

        return cameras.map { camera ->
            val relevant = deviceQuirks.filter { quirk ->
                !quirk.match.isCameraScoped || QuirkMatcher.matchesCamera(quirk, camera)
            }
            if (relevant.isEmpty()) {
                camera
            } else {
                val disabled = relevant
                    .flatMap { it.actions.disableExtensions }
                    .toSet()
                camera.copy(
                    extensions = camera.extensions.filter { it !in disabled },
                    appliedQuirks = (camera.appliedQuirks + relevant.map { it.id }).distinct(),
                )
            }
        }
    }
}
