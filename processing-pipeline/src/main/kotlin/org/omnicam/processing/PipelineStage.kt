package org.omnicam.processing

/**
 * Ordered post-capture processing stages (M7). Declaration order is execution
 * order: denoise first (cheapest wins on noisy frames), HDR merge, optional
 * super-resolution, then final color tone mapping before save.
 */
enum class PipelineStage {
    DENOISE,
    HDR_MERGE,
    SUPER_RESOLUTION,
    COLOR_TONEMAP,
}
