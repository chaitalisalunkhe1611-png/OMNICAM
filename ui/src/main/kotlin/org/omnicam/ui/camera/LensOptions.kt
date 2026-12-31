package org.omnicam.ui.camera

import org.omnicam.camera.CameraLensFacing
import org.omnicam.camera.toCameraLensFacing
import org.omnicam.profiler.model.CameraSensorProfile
import org.omnicam.profiler.model.DeviceProfile
import org.omnicam.profiler.model.LensLabel
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** How the active lens was reached (drives the on-screen caption). */
enum class LensBackend {
    /** Bound the exact physical/logical camera ID. */
    PHYSICAL,

    /** Bound the facing's default camera and emulated the lens with digital zoom. */
    ZOOM_FALLBACK,
}

/**
 * One switchable lens pill (DESIGN.md section 6: `0.6x | 1x | 3x`), derived
 * from a verified [DeviceProfile] camera.
 */
data class CameraLensOption(
    val cameraId: String,
    val facing: CameraLensFacing,
    val lensLabel: LensLabel,
    /** 35 mm-equivalent focal length from the profile. */
    val focalLength35mmEq: Double,
    /** Focal length relative to the main lens (1.0 = main). */
    val zoomRatio: Float,
    /** Pill caption, e.g. `"0.6x"`, `"1x"`, `"3x"`. */
    val pillLabel: String,
    /** True when [cameraId] fronts multiple physical sensors. */
    val isLogical: Boolean,
    /** True for the reference (main) lens of its facing. */
    val isMain: Boolean,
)

/**
 * Derives the switchable lens pills for [facing] from [profile]
 * (DESIGN.md M7: "dynamically populated only with verified lenses").
 *
 * Rules:
 * - Only profile cameras for [facing] with a known focal length qualify.
 * - One pill per lens label; physical entries win over logical duplicates.
 * - The main lens is the `WIDE` entry (or the focal closest to 24 mm);
 *   zoom ratios are relative to it.
 * - Pills with identical captions are de-duplicated (main/non-macro win).
 *
 * Returns an empty list when the profile is unavailable or has no verified
 * lens for [facing].
 */
fun lensOptionsFor(
    profile: DeviceProfile?,
    facing: CameraLensFacing,
): List<CameraLensOption> {
    if (profile == null) return emptyList()

    val candidates = profile.cameras.filter { camera ->
        camera.facing.toCameraLensFacing() == facing && camera.focalLength35mmEq > 0.0
    }
    if (candidates.isEmpty()) return emptyList()

    // One entry per lens label: prefer physical cameras, then lowest ID.
    val perLabel = candidates
        .groupBy { it.lensLabel }
        .values
        .map { group -> group.minWithOrNull(PHYSICAL_FIRST)!! }

    val main = perLabel.firstOrNull { it.lensLabel == LensLabel.WIDE }
        ?: perLabel.minByOrNull { abs(it.focalLength35mmEq - MAIN_FOCAL_REFERENCE_MM) }
        ?: return emptyList()

    val options = perLabel.map { camera ->
        val ratio = (camera.focalLength35mmEq / main.focalLength35mmEq).toFloat()
        val isMain = camera.id == main.id
        CameraLensOption(
            cameraId = camera.id,
            facing = facing,
            lensLabel = camera.lensLabel,
            focalLength35mmEq = camera.focalLength35mmEq,
            zoomRatio = ratio,
            pillLabel = if (isMain) "1x" else pillLabelFor(ratio),
            isLogical = camera.isLogical,
            isMain = isMain,
        )
    }

    // De-duplicate identical captions (e.g. a 13 mm macro next to a 13 mm UW):
    // main first, then non-macro, then physical, then shortest focal.
    return options
        .groupBy { it.pillLabel }
        .values
        .map { group -> group.minWithOrNull(PILL_PRIORITY)!! }
        .sortedBy { it.focalLength35mmEq }
}

/** The pill selected when a facing becomes active (main lens, else first). */
fun List<CameraLensOption>.mainOrFirst(): CameraLensOption? =
    firstOrNull { it.isMain } ?: firstOrNull()

/**
 * Home-screen camera-card description derived from the hardware-detected
 * lenses in [profile] (never a hardcoded `0.6x/1x/3x` claim — single-lens
 * and dual-lens devices must not advertise lenses they do not have).
 * Returns a generic line until the audit has run.
 */
fun lensPillsDescription(profile: DeviceProfile?): String {
    if (profile == null) {
        return "Live viewfinder with lens pills for the lenses detected on this device, " +
            "tap-to-focus, pinch-to-zoom, flash control and one-tap photo/video capture."
    }
    val backOptions = lensOptionsFor(profile, CameraLensFacing.BACK)
    return when {
        backOptions.isEmpty() ->
            "Live viewfinder with tap-to-focus, pinch-to-zoom, flash control and " +
                "one-tap photo/video capture."
        backOptions.size == 1 ->
            "Live viewfinder with a single ${backOptions.single().pillLabel} lens detected " +
                "on this device, tap-to-focus, pinch-to-zoom, flash control and " +
                "one-tap photo/video capture."
        else -> {
            val pills = backOptions.joinToString("/") { it.pillLabel }
            "Live viewfinder with lens pills ($pills) for the ${backOptions.size} lenses " +
                "detected on this device, tap-to-focus, pinch-to-zoom, flash control and " +
                "one-tap photo/video capture."
        }
    }
}

/** Formats a zoom ratio as a pill caption: `0.6x`, `1x`, `2.5x`, `3x`. */
internal fun pillLabelFor(zoomRatio: Float): String {
    val rounded = zoomRatio.roundToInt()
    if (abs(zoomRatio - rounded) < 0.05f) {
        return "${rounded}x"
    }
    return String.format(Locale.US, "%.1fx", zoomRatio)
}

/** Physical (non-logical) cameras first, then lowest camera ID. */
private val PHYSICAL_FIRST = compareBy<CameraSensorProfile>(
    { it.isLogical },
    { it.id },
)

/** De-dup priority within one pill caption: lower wins. */
private val PILL_PRIORITY = compareBy<CameraLensOption>(
    { !it.isMain },
    { it.lensLabel == LensLabel.MACRO },
    { it.isLogical },
    { it.focalLength35mmEq },
)

private const val MAIN_FOCAL_REFERENCE_MM = 24.0
